package id.notula.app.core

import android.content.Context
import id.notula.app.stt.debugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Simpan riwayat sesi transkripsi sebagai JSON terenkripsi di internal storage.
 * - Tulis atomik (tmp + fsync + rename) dengan berkas cadangan .bak.
 * - Semua akses diserialisasi dengan lock agar tidak ada lost update/JSON rusak.
 * - Data (termasuk speakerEmb biometrik) dienkripsi AES-GCM via Android Keystore.
 */
class SessionStore(private val context: Context) {

    private val file = File(context.filesDir, "sessions.json")
    private val backup = File(context.filesDir, "sessions.json.bak")
    private val tmp = File(context.filesDir, "sessions.json.tmp")
    private val lock = Any()
    private var loaded = false
    private var quarantinePending = false
    /** Naik setiap daftar sesi berubah; dasar commit optimistik. */
    private var revision = 0L
    /** True hanya bila sessions.json saat ini terbukti OK+terenkripsi, boleh dijadikan .bak. */
    private var mainUsable = false

    private val _sessions = MutableStateFlow<List<Session>>(emptyList())
    val sessions: StateFlow<List<Session>> = _sessions.asStateFlow()

    /**
     * Muat riwayat dari disk. Mengembalikan false bila berkas ada tetapi gagal
     * dibaca/didekripsi sementara (mis. Keystore IPC error): pemanggil TIDAK
     * boleh menimpa berkas lama dalam kondisi ini. loaded tidak dikunci agar
     * percobaan berikutnya bisa berhasil setelah Keystore pulih.
     */
    private fun ensureLoadedLocked(): Boolean {
        if (loaded) return true
        if (!file.exists() && !backup.exists()) {
            loaded = true
            quarantinePending = false
            mainUsable = false
            return true
        }
        val main = readFile(file)
        // Kegagalan sementara pada berkas utama (IO/Keystore) tidak boleh
        // diganti backup lama: backup bisa kehilangan sesi terbaru.
        if (main is ReadResult.TransientFailure) return false
        val backupResult = if (main is ReadResult.Ok) null else readFile(backup)
        val chosen = when {
            main is ReadResult.Ok -> main
            backupResult is ReadResult.Ok -> backupResult
            else -> null
        }
        if (chosen != null) {
            loaded = true
            quarantinePending = false
            val sorted = chosen.sessions.sortedByDescending { it.startedAt }
            _sessions.value = sorted
            revision++
            mainUsable = main is ReadResult.Ok && main.encrypted
            if (!mainUsable) {
                // Migrasi plaintext/backup ke format terenkripsi. Bila gagal,
                // data tetap di memori dan percobaan tulis berikutnya mengulang.
                val migrated = runCatching { persistLocked(sorted) }.getOrNull()
                if (migrated != null) {
                    mainUsable = true
                    _sessions.value = migrated
                }
            }
            // Hapus backup plaintext HANYA setelah file utama terenkripsi dan
            // terbukti bisa dibaca; jangan pernah menghapus satu-satunya salinan.
            if (mainUsable && looksEncrypted(file) &&
                backup.exists() && !looksEncrypted(backup) &&
                readFile(file) is ReadResult.Ok
            ) {
                runCatching { backup.delete() }
            }
            return true
        }
        val transient = main is ReadResult.TransientFailure ||
            backupResult is ReadResult.TransientFailure
        if (transient) {
            // Jangan salin/karantina atau timpa: berkas lama masih bisa
            // dipulihkan saat Keystore/IO sementara pulih.
            return false
        }
        // Keduanya ada tetapi JSON rusak permanen: salin dulu ke .corrupt
        // sebelum penulisan berikutnya (lihat quarantineUnreadableLocked).
        loaded = true
        quarantinePending = true
        _sessions.value = emptyList()
        return true
    }

    /** Salin berkas tak terbaca sebelum menulis riwayat baru; false bila gagal. */
    private fun quarantineUnreadableLocked(): Boolean {
        if (!quarantinePending) return true
        val stamp = System.currentTimeMillis()
        var ok = true
        fun preserve(src: File, dst: File) {
            if (!src.exists()) return
            val success = runCatching {
                val raw = src.readText(Charsets.UTF_8)
                // Berkas legacy plaintext tidak boleh disalin mentah: enkripsi
                // dulu agar transkrip/embedding tidak tertinggal tanpa enkripsi.
                val outText = if (looksEncrypted(src)) raw
                else KeystoreCrypto.encryptText(raw)?.let { PREFIX + it }
                    ?: return@runCatching false
                dst.writeText(outText, Charsets.UTF_8)
                true
            }.getOrDefault(false)
            if (!success) ok = false
        }
        preserve(file, File(context.filesDir, "sessions.json.corrupt-$stamp"))
        preserve(backup, File(context.filesDir, "sessions.json.bak.corrupt-$stamp"))
        if (ok) quarantinePending = false
        return ok
    }

    suspend fun load() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            ensureLoadedLocked()
        }
    }

    /** true hanya bila riwayat benar-benar tersimpan ke disk. */
    suspend fun save(session: Session): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!ensureLoadedLocked()) return@synchronized false
            val next = (_sessions.value.filterNot { it.id == session.id } + session)
                .sortedByDescending { it.startedAt }
            val persisted = persistLocked(next) ?: return@synchronized false
            _sessions.value = persisted
            revision++
            true
        }
    }

    /**
     * Ubah sesi yang MASIH ada di disk secara atomik di bawah lock store.
     * Transform berjalan saat lock dipegang sehingga penghapusan/penyuntingan
     * konkuren tidak bisa dihidupkan ulang atau ditimpa snapshot lama.
     * Null bila sesi sudah tidak ada; melempar bila penyimpanan gagal.
     */
    suspend fun updateIfPresent(
        id: String,
        transform: (Session) -> Session?
    ): Session? = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!ensureLoadedLocked()) return@withContext null
            val current = _sessions.value.firstOrNull { it.id == id }
                ?: return@withContext null
            val updated = transform(current) ?: return@withContext null
            val next = (_sessions.value.filterNot { it.id == id } + updated)
                .sortedByDescending { it.startedAt }
            val persisted = persistLocked(next)
                ?: throw IllegalStateException(UiText.historySaveFailed)
            _sessions.value = persisted
            revision++
            updated
        }
    }

    data class Snapshot(val session: Session?, val revision: Long)

    sealed interface UpdateOutcome {
        data class Updated(val session: Session) : UpdateOutcome
        data object Missing : UpdateOutcome
        data object Conflict : UpdateOutcome
    }

    suspend fun snapshotSession(id: String): Snapshot = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!ensureLoadedLocked()) return@withContext Snapshot(null, revision)
            Snapshot(_sessions.value.firstOrNull { it.id == id }, revision)
        }
    }

    /**
     * Commit transform hanya bila revision daftar sesi belum berubah sejak
     * snapshot diambil; transform non-suspend agar tidak memegang lock lintas
     * pemanggilan Io/Keystore.
     */
    suspend fun updateIfRevision(
        id: String,
        expectedRevision: Long,
        transform: (Session) -> Session?
    ): UpdateOutcome = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!ensureLoadedLocked()) return@withContext UpdateOutcome.Missing
            if (revision != expectedRevision) return@withContext UpdateOutcome.Conflict
            val current = _sessions.value.firstOrNull { it.id == id }
                ?: return@withContext UpdateOutcome.Missing
            val updated = transform(current) ?: return@withContext UpdateOutcome.Missing
            val next = (_sessions.value.filterNot { it.id == id } + updated)
                .sortedByDescending { it.startedAt }
            val persisted = persistLocked(next)
                ?: throw IllegalStateException(UiText.historySaveFailed)
            _sessions.value = persisted
            revision++
            UpdateOutcome.Updated(updated)
        }
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!ensureLoadedLocked()) return@synchronized false
            val current = _sessions.value
            val next = current.filterNot { it.id == id }
            if (next.size == current.size) return@synchronized true
            val persisted = persistLocked(next) ?: return@synchronized false
            _sessions.value = persisted
            revision++
            true
        }
    }

    fun clearAllSync(): Boolean = synchronized(lock) {
        var ok = true
        if (file.exists() && !runCatching { file.delete() }.getOrDefault(false)) ok = false
        if (backup.exists() && !runCatching { backup.delete() }.getOrDefault(false)) ok = false
        if (tmp.exists() && !runCatching { tmp.delete() }.getOrDefault(false)) ok = false
        val backupTmp = File(backup.absolutePath + ".tmp")
        if (backupTmp.exists() &&
            !runCatching { backupTmp.delete() }.getOrDefault(false)
        ) ok = false
        // Hapus juga salinan karantina .corrupt-* (bisa berisi transkrip
        // plaintext lama / embedding biometrik) agar tidak tertinggal.
        val files = runCatching { context.filesDir.listFiles() }.getOrNull()
        if (files == null) {
            ok = false
        } else {
            files.forEach { f ->
                if (f.name.startsWith("sessions.json.corrupt-") ||
                    f.name.startsWith("sessions.json.bak.corrupt-")
                ) {
                    if (f.exists() && !runCatching { f.delete() }.getOrDefault(false)) ok = false
                }
            }
        }
        if (ok) {
            // Bersihkan UI hanya setelah disk benar-benar bersih.
            loaded = true
            quarantinePending = false
            mainUsable = false
            _sessions.value = emptyList()
            revision++
        }
        ok
    }

    private fun looksEncrypted(f: File): Boolean = runCatching {
        if (!f.isFile) return@runCatching false
        val buf = ByteArray(PREFIX.length)
        val n = java.io.FileInputStream(f).use { it.read(buf) }
        n == PREFIX.length && String(buf, Charsets.US_ASCII) == PREFIX
    }.getOrDefault(false)

    private sealed interface ReadResult {
        data object Missing : ReadResult
        data class Ok(val sessions: List<Session>, val encrypted: Boolean) : ReadResult
        data object TransientFailure : ReadResult
        data object Corrupt : ReadResult
    }

    private fun readFile(f: File): ReadResult {
        if (!f.exists()) return ReadResult.Missing
        if (f.length() > 64L * 1024L * 1024L) return ReadResult.TransientFailure
        val raw = try {
            f.readText()
        } catch (e: Exception) {
            return ReadResult.TransientFailure
        }
        val encrypted = raw.startsWith(PREFIX)
        val jsonText = if (encrypted) {
            when (val r = KeystoreCrypto.decryptTextResult(raw.removePrefix(PREFIX))) {
                is KeystoreCrypto.DecryptResult.Ok -> r.value
                // Kunci/data rusak permanen: karantina berkas lama lalu izinkan
                // sesi baru disimpan dengan kunci Keystore baru.
                KeystoreCrypto.DecryptResult.PermanentFailure -> return ReadResult.Corrupt
                // Gagal sementara: jangan sentuh/timpa berkas sampai pulih.
                KeystoreCrypto.DecryptResult.TransientFailure -> return ReadResult.TransientFailure
            }
        } else raw
        return try {
            ReadResult.Ok(decode(jsonText), encrypted)
        } catch (e: Exception) {
            ReadResult.Corrupt
        }
    }

    private fun decode(text: String): List<Session> {
        val arr = JSONArray(text)
        val list = ArrayList<Session>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val linesArr = o.optJSONArray("lines") ?: JSONArray()
            val lines = ArrayList<TranscriptLine>(linesArr.length())
            for (j in 0 until linesArr.length()) {
                val l = linesArr.getJSONObject(j)
                val src = l.optJSONObject("source")
                lines += TranscriptLine(
                    id = l.optLong("id"),
                    text = l.optString("text"),
                    timeMs = l.optLong("timeMs"),
                    offsetMs = l.optLong("offsetMs"),
                    source = src?.let { SourceApp(it.optString("pkg"), it.optString("label")) },
                    engine = l.optString("engine"),
                    isSound = l.optBoolean("isSound", false),
                    speaker = l.optString("speaker").takeIf { it.isNotBlank() },
                    speakerGender = l.optString("speakerGender").takeIf { it.isNotBlank() },
                    speakerEmb = l.optString("speakerEmb").takeIf { it.isNotBlank() },
                    speakerProfileId = l.optString("speakerProfileId").takeIf { it.isNotBlank() }
                )
            }
            list += Session(
                id = o.optString("id"),
                startedAt = o.optLong("startedAt"),
                endedAt = o.optLong("endedAt"),
                lines = lines
            )
        }
        return list
    }

    private fun encodeSessions(list: List<Session>): String {
        val arr = JSONArray()
        list.forEach { s ->
            val o = JSONObject()
            o.put("id", s.id)
            o.put("startedAt", s.startedAt)
            o.put("endedAt", s.endedAt)
            val la = JSONArray()
            s.lines.forEach { l ->
                val lo = JSONObject()
                lo.put("id", l.id)
                lo.put("text", l.text)
                lo.put("timeMs", l.timeMs)
                lo.put("offsetMs", l.offsetMs)
                lo.put("engine", l.engine)
                lo.put("isSound", l.isSound)
                l.speaker?.let { lo.put("speaker", it) }
                l.speakerGender?.let { lo.put("speakerGender", it) }
                l.speakerEmb?.let { lo.put("speakerEmb", it) }
                l.speakerProfileId?.let { lo.put("speakerProfileId", it) }
                l.source?.let { src ->
                    lo.put("source", JSONObject().put("pkg", src.pkg).put("label", src.label))
                }
                la.put(lo)
            }
            o.put("lines", la)
            arr.put(o)
        }
        return arr.toString()
    }

    private fun estimatedEncryptedBytes(json: String): Long {
        val plain = json.toByteArray(Charsets.UTF_8).size.toLong()
        // Prefix 5 + Base64(12 IV + plain + 16 tag), dibulatkan ke atas.
        return PREFIX.length + ((plain + 28L + 2L) / 3L) * 4L
    }

    /** Ringkas data lama (mulai embedding biometrik) agar muat batas baca. */
    private fun fitWithinBudget(list: List<Session>): List<Session> {
        val budget = 60L * 1024L * 1024L
        fun fits(candidate: List<Session>): Boolean =
            estimatedEncryptedBytes(encodeSessions(candidate)) <= budget

        if (fits(list)) return list
        // Urutkan indeks dari sesi terlama tanpa mengubah urutan daftar asli.
        val oldestFirst = list.indices.sortedBy { list[it].startedAt }
        val withEmb = oldestFirst.filter { list[it].lines.any { l -> l.speakerEmb != null } }
        fun stripPrefix(count: Int): List<Session> {
            if (count <= 0) return list
            val stripIdx = withEmb.take(count).toHashSet()
            return list.mapIndexed { idx, s ->
                if (idx in stripIdx && s.lines.any { it.speakerEmb != null }) {
                    s.copy(lines = s.lines.map { it.copy(speakerEmb = null) })
                } else s
            }
        }
        // Tahap 1: buang embedding pembicara dari sesi terlama satu per satu
        // (binary search karena ukuran mengecil monoton) sampai muat.
        var candidate = list
        if (withEmb.isNotEmpty()) {
            var lo = 1
            var hi = withEmb.size
            var best: List<Session>? = null
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val stripped = stripPrefix(mid)
                if (fits(stripped)) {
                    best = stripped
                    hi = mid - 1
                } else {
                    lo = mid + 1
                }
            }
            if (best != null) {
                debugLog("SessionStore") { "embedding sesi lama dikosongkan agar muat batas" }
                return best
            }
            candidate = stripPrefix(withEmb.size)
        }
        // Tahap 2: buang sesi terlama sampai muat, urutan input dipertahankan.
        var lo = 1
        var hi = oldestFirst.size
        var best: List<Session>? = emptyList()
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val dropIdx = oldestFirst.take(mid).toHashSet()
            val kept = candidate.filterIndexed { idx, _ -> idx !in dropIdx }
            if (fits(kept)) {
                best = kept
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        val result = best ?: emptyList()
        debugLog("SessionStore") {
            "riwayat terbesar dipangkas ${candidate.size - result.size} sesi terlama"
        }
        return result
    }

    /** @return daftar yang benar-benar dipersist (setelah dipangkas) atau null. */
    private fun persistLocked(list: List<Session>): List<Session>? {
        return runCatching {
            // Jaga ukuran hasil enkripsi (+33% Base64) tetap di bawah batas baca
            // 64 MB agar riwayat tidak terkunci permanen setelah restart.
            val safeList = fitWithinBudget(list)
            // Enkripsi dulu SEBELUM menyentuh berkas/mengkarantina apa pun.
            val json = encodeSessions(safeList)
            // Jangan pernah menulis riwayat (biometrik speakerEmb) dalam plaintext.
            val cipher = KeystoreCrypto.encryptText(json) ?: return@runCatching null
            if (!quarantineUnreadableLocked()) return@runCatching null
            val bytes = (PREFIX + cipher).toByteArray(Charsets.UTF_8)
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            // Simpan versi baik sebelumnya sebagai cadangan HANYA bila file
            // utama terverifikasi OK+terenkripsi (bukan korup/plaintext).
            if (file.exists()) {
                if (mainUsable && looksEncrypted(file)) {
                    // Salin (bukan pindahkan) berkas lama ke cadangan agar
                    // tidak ada jeda tanpa sessions.json bila proses mati.
                    runCatching {
                        val btmp = File(backup.absolutePath + ".tmp")
                        file.inputStream().use { inp ->
                            FileOutputStream(btmp).use { out ->
                                inp.copyTo(out, 256 * 1024)
                                out.flush()
                                runCatching { out.fd.sync() }
                            }
                        }
                        if (!btmp.renameTo(backup)) {
                            runCatching { backup.delete() }
                            if (!btmp.renameTo(backup)) runCatching { btmp.delete() }
                        }
                    }
                }
                // Plaintext lama tidak dihapus sebelum tmp siap menggantikannya
                // (rename menimpa secara atomik di POSIX).
            }
            if (!tmp.renameTo(file)) {
                // Gagal mengganti: berkas lama masih utuh di tempatnya.
                runCatching { tmp.delete() }
                return@runCatching null
            }
            mainUsable = true
            safeList
        }.onFailure { runCatching { tmp.delete() } }.getOrNull()
    }

    companion object {
        private const val PREFIX = "ENC1:"
    }
}
