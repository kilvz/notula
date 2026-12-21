package id.notula.app.core

import android.content.Context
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
            mainUsable = main is ReadResult.Ok && main.encrypted
            if (!mainUsable) {
                // Migrasi plaintext/backup ke format terenkripsi. Bila gagal,
                // data tetap di memori dan percobaan tulis berikutnya mengulang.
                val migrated = runCatching { persistLocked(sorted) }.getOrDefault(false)
                if (migrated) mainUsable = true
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
        file.takeIf { it.exists() }?.let { f ->
            runCatching {
                f.copyTo(File(context.filesDir, "sessions.json.corrupt-$stamp"), overwrite = false)
            }.onFailure { ok = false }
        }
        backup.takeIf { it.exists() }?.let { f ->
            runCatching {
                f.copyTo(File(context.filesDir, "sessions.json.bak.corrupt-$stamp"), overwrite = false)
            }.onFailure { ok = false }
        }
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
            if (!persistLocked(next)) return@synchronized false
            _sessions.value = next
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
            if (!persistLocked(next)) {
                throw IllegalStateException(UiText.historySaveFailed)
            }
            _sessions.value = next
            updated
        }
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        synchronized(lock) {
            if (!ensureLoadedLocked()) return@synchronized false
            val current = _sessions.value
            val next = current.filterNot { it.id == id }
            if (next.size == current.size) return@synchronized true
            if (!persistLocked(next)) return@synchronized false
            _sessions.value = next
            true
        }
    }

    fun clearAllSync(): Boolean = synchronized(lock) {
        var ok = true
        if (file.exists() && !runCatching { file.delete() }.getOrDefault(false)) ok = false
        if (backup.exists() && !runCatching { backup.delete() }.getOrDefault(false)) ok = false
        if (tmp.exists() && !runCatching { tmp.delete() }.getOrDefault(false)) ok = false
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

    private fun persistLocked(list: List<Session>): Boolean {
        return runCatching {
            // Enkripsi dulu SEBELUM menyentuh berkas/mengkarantina apa pun.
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
            // Jangan pernah menulis riwayat (biometrik speakerEmb) dalam plaintext.
            val cipher = KeystoreCrypto.encryptText(arr.toString()) ?: return@runCatching false
            if (!quarantineUnreadableLocked()) return@runCatching false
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
                return@runCatching false
            }
            mainUsable = true
            true
        }.onFailure { runCatching { tmp.delete() } }.getOrDefault(false)
    }

    companion object {
        private const val PREFIX = "ENC1:"
    }
}
