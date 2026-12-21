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

    private val _sessions = MutableStateFlow<List<Session>>(emptyList())
    val sessions: StateFlow<List<Session>> = _sessions.asStateFlow()

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        if (!file.exists() && !backup.exists()) return
        val main = readFile(file)
        val list = main ?: readFile(backup)
        if (list != null) {
            _sessions.value = list.sortedByDescending { it.startedAt }
            if (main == null || !looksEncrypted(file)) runCatching { persistLocked() }
            if (looksEncrypted(file) && backup.exists() && !looksEncrypted(backup)) {
                runCatching { backup.delete() }
            }
        } else {
            // Keduanya ada tetapi gagal didekripsi/parse (mis. keystore
            // sementara error). Jangan langsung timpa; karantina salinan
            // sebelum penulisan berikutnya.
            quarantinePending = true
        }
    }

    /** Simpan salinan berkas tak terbaca sebelum menulis riwayat baru. */
    private fun quarantineUnreadableLocked() {
        if (!quarantinePending) return
        quarantinePending = false
        val stamp = System.currentTimeMillis()
        file.takeIf { it.exists() }?.let { f ->
            runCatching {
                f.copyTo(File(context.filesDir, "sessions.json.corrupt-$stamp"), overwrite = false)
            }
        }
        backup.takeIf { it.exists() }?.let { f ->
            runCatching {
                f.copyTo(File(context.filesDir, "sessions.json.bak.corrupt-$stamp"), overwrite = false)
            }
        }
    }

    suspend fun load() = withContext(Dispatchers.IO) {
        synchronized(lock) {
            ensureLoadedLocked()
        }
    }

    suspend fun save(session: Session) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            ensureLoadedLocked()
            val current = _sessions.value.filterNot { it.id == session.id }
            _sessions.value = (current + session).sortedByDescending { it.startedAt }
            persistLocked()
        }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            ensureLoadedLocked()
            _sessions.value = _sessions.value.filterNot { it.id == id }
            persistLocked()
        }
    }

    fun clearAllSync() = synchronized(lock) {
        loaded = true
        quarantinePending = false
        _sessions.value = emptyList()
        runCatching { file.delete() }
        runCatching { backup.delete() }
        runCatching { tmp.delete() }
    }

    private fun looksEncrypted(f: File): Boolean = runCatching {
        if (!f.isFile) return@runCatching false
        val buf = ByteArray(PREFIX.length)
        val n = java.io.FileInputStream(f).use { it.read(buf) }
        n == PREFIX.length && String(buf, Charsets.US_ASCII) == PREFIX
    }.getOrDefault(false)

    private fun readFile(f: File): List<Session>? {
        if (!f.exists()) return null
        return runCatching {
            val raw = f.readText()
            val jsonText = if (raw.startsWith(PREFIX)) {
                KeystoreCrypto.decryptText(raw.removePrefix(PREFIX)) ?: error("decrypt failed")
            } else raw
            decode(jsonText)
        }.getOrNull()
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

    private fun persistLocked() {
        runCatching {
            quarantineUnreadableLocked()
            val arr = JSONArray()
            _sessions.value.forEach { s ->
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
            val cipher = KeystoreCrypto.encryptText(arr.toString()) ?: return@runCatching
            val bytes = (PREFIX + cipher).toByteArray(Charsets.UTF_8)
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.flush()
                runCatching { out.fd.sync() }
            }
            // Simpan versi baik sebelumnya sebagai cadangan HANYA bila sudah
            // terenkripsi; berkas plaintext lama langsung dibuang.
            if (file.exists()) {
                if (looksEncrypted(file)) {
                    runCatching { backup.delete() }
                    runCatching { file.renameTo(backup) }
                }
                // Plaintext lama tidak dihapus sebelum tmp siap menggantikannya
                // (rename menimpa secara atomik di POSIX).
            }
            if (!tmp.renameTo(file)) {
                // Gagal memindahkan: coba pulihkan cadangan.
                if (!file.exists() && backup.exists()) runCatching { backup.renameTo(file) }
                error("rename sessions tmp failed")
            }
        }
    }

    companion object {
        private const val PREFIX = "ENC1:"
    }
}
