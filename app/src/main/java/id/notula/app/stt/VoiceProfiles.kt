package id.notula.app.stt

import id.notula.app.core.UiText
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import id.notula.app.core.KeystoreCrypto
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.sqrt

/** Satu profil suara yang sudah didaftarkan pengguna. */
data class VoiceProfile(
    val id: String,
    val name: String,
    val gender: String, // "W" wanita, "M" pria, "?" tidak diketahui
    val samples: Int,
    val emb: FloatArray
) {
    override fun equals(other: Any?): Boolean =
        other is VoiceProfile && other.id == id && other.name == name &&
            other.gender == gender && other.samples == samples && other.emb.contentEquals(emb)

    override fun hashCode(): Int = id.hashCode() * 31 + name.hashCode()
}

/**
 * Daftar profil suara (embedding, bukan rekaman mentah) yang disimpan lokal.
 * Dipakai untuk mencocokkan segmen baru dan untuk "belajar" saat pengguna
 * mengganti nama pembicara pada transkrip.
 */
class VoiceStore(
    private val file: File,
    private val sealText: (String) -> String = { KeystoreCrypto.seal(it) },
    private val writeAtomic: (android.util.AtomicFile, ByteArray) -> Boolean = defaultWrite
) {
    constructor(
        context: Context,
        file: File = File(context.filesDir, "voice_profiles.json"),
        sealText: (String) -> String = { KeystoreCrypto.seal(it) },
        writeAtomic: (android.util.AtomicFile, ByteArray) -> Boolean = defaultWrite
    ) : this(file, sealText, writeAtomic)
    enum class Issue { LEGACY_MIGRATION_FAILED, DECRYPT_FAILED, WRITE_FAILED }
    data class SaveOutcome(val profile: VoiceProfile?, val failed: Boolean)
    private enum class LoadState { UNINITIALIZED, READY, RECOVERY_REQUIRED }

    private val atomic = android.util.AtomicFile(file)
    private val lock = Mutex()
    private var loadState = LoadState.UNINITIALIZED

    private val _profiles = MutableStateFlow<List<VoiceProfile>>(emptyList())
    val profiles: StateFlow<List<VoiceProfile>> = _profiles.asStateFlow()
    private val _issue = MutableStateFlow<Issue?>(null)
    val issue: StateFlow<Issue?> = _issue.asStateFlow()
    private val _ready = MutableStateFlow(false)
    /** True only when stored profiles were loaded successfully and writes are allowed. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock { loadLocked() }
    }

    private fun ensureLoadedLocked(): Boolean {
        if (loadState == LoadState.UNINITIALIZED) loadLocked()
        return loadState == LoadState.READY
    }

    private fun markRecovery(issue: Issue) {
        loadState = LoadState.RECOVERY_REQUIRED
        _ready.value = false
        _issue.value = issue
    }

    private fun markReady() {
        loadState = LoadState.READY
        _ready.value = true
        _issue.value = null
    }

    private fun loadLocked() {
        if (!file.exists()) {
            _profiles.value = emptyList()
            markReady()
            return
        }
        val stored = runCatching { atomic.readFully().toString(Charsets.UTF_8) }.getOrNull()
        if (stored == null) {
            markRecovery(Issue.DECRYPT_FAILED)
            return
        }
        val decoded = decodeStored(stored)
        if (decoded == null) {
            markRecovery(Issue.DECRYPT_FAILED)
            return
        }
        val (list, encrypted) = decoded
        if (encrypted) {
            _profiles.value = list
            markReady()
            return
        }
        // Persist an encrypted snapshot first; only then accept the migration.
        if (persistSnapshotLocked(list)) {
            _profiles.value = list
            markReady()
        } else {
            // Retained bytes stay untouched; mutations are blocked until an
            // explicit retry/discard because this is not an empty store.
            _profiles.value = list
            markRecovery(Issue.LEGACY_MIGRATION_FAILED)
        }
    }

    /** Retry loading/encrypting retained profiles after a key/storage failure. */
    suspend fun retryRecovery(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            loadLocked()
            _issue.value == null
        }
    }

    /** Explicitly delete stored voice-profile data (used for unrecoverable files). */
    suspend fun discardStoredProfiles(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (loadState == LoadState.UNINITIALIZED) loadLocked()
            try { atomic.delete() } catch (_: Throwable) {}
            if (file.exists()) {
                _issue.value = Issue.WRITE_FAILED
                false
            } else {
                _profiles.value = emptyList()
                ClusterNames.clear()
                markReady()
                true
            }
        }
    }

    private fun decodeStored(stored: String): Pair<List<VoiceProfile>, Boolean>? {
        return try {
            val encrypted = stored.startsWith("enc:v1:")
            val json = if (encrypted) KeystoreCrypto.unseal(stored) else stored
            val arr = JSONArray(json)
            val list = ArrayList<VoiceProfile>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val emb = decodeEmb(o.optString("emb"))
                if (emb == null || emb.isEmpty()) continue
                list += VoiceProfile(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    name = o.optString("name").ifBlank { UiText.unnamed },
                    gender = o.optString("gender", "?").take(1).uppercase().ifBlank { "?" },
                    samples = o.optInt("samples", 1).coerceAtLeast(1),
                    emb = emb
                )
            }
            list to encrypted
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
    }

    /** Profil paling mirip di atas ambang, atau null. */
    fun match(
        emb: FloatArray,
        threshold: Float = MATCH_THRESHOLD,
        genderHint: String? = null
    ): VoiceProfile? {
        val g = genderHint?.uppercase()?.takeIf { it == "M" || it == "W" }
        return _profiles.value
            .map { it to cosine(emb, it.emb) }
            .filter { (profile, _) ->
                val pg = profile.gender.uppercase()
                g == null || pg !in listOf("M", "W") || pg == g
            }
            .filter { it.second >= threshold }
            .maxByOrNull { it.second }
            ?.first
    }

    /** Skor profil terbaik untuk embedding (diagnostik/pencocokan lembut). */
    fun bestScore(emb: FloatArray): Float =
        _profiles.value.maxOfOrNull { cosine(emb, it.emb) } ?: 0f

    fun byName(name: String): VoiceProfile? =
        _profiles.value.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    suspend fun enroll(
        name: String,
        gender: String,
        emb: FloatArray
    ): VoiceProfile? = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!ensureLoadedLocked()) return@withLock null
            enrollLocked(name, gender, emb, existingProfile = null).profile
        }
    }

    private fun enrollLocked(
        name: String,
        gender: String,
        emb: FloatArray,
        existingProfile: VoiceProfile?
    ): SaveOutcome {
        val clean = name.trim().take(40)
        if (clean.isBlank() || emb.isEmpty()) return SaveOutcome(null, false)
        val list = _profiles.value
        val existing = existingProfile ?: list.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        val g = gender.take(1).uppercase().let { if (it in listOf("W", "M")) it else "?" }
        val updated = if (existing != null && emb.size == existing.emb.size) {
            val n = (existing.samples + 1).coerceAtMost(12)
            val merged = FloatArray(existing.emb.size)
            val wOld = (existing.samples.coerceAtMost(12) - 1).coerceAtLeast(1).toFloat()
            for (i in merged.indices) {
                merged[i] = (existing.emb[i] * wOld + emb[i]) / (wOld + 1f)
            }
            existing.copy(
                name = clean,
                gender = if (g != "?") g else existing.gender,
                samples = n,
                emb = normalize(merged)
            )
        } else if (existing != null) {
            existing.copy(
                name = clean,
                gender = if (g != "?") g else existing.gender,
                samples = 1,
                emb = normalize(emb.copyOf())
            )
        } else {
            VoiceProfile(
                id = UUID.randomUUID().toString(),
                name = clean,
                gender = g,
                samples = 1,
                emb = normalize(emb.copyOf())
            )
        }
        val newList = list.filterNot { it.id == updated.id } + updated
        if (!persistSnapshotLocked(newList)) {
            _issue.value = Issue.WRITE_FAILED
            return SaveOutcome(null, true)
        }
        if (_issue.value == Issue.WRITE_FAILED) _issue.value = null
        _profiles.value = newList
        return SaveOutcome(updated, false)
    }

    /** Explicitly distinguishes failed persistence from a no-profile result. */
    suspend fun saveOutcome(
        profileId: String?,
        name: String,
        gender: String,
        emb: FloatArray?
    ): SaveOutcome = withContext(Dispatchers.IO) {
        lock.withLock {
            val clean = name.trim().take(40)
            if (clean.isBlank()) return@withLock SaveOutcome(null, false)
            if (!ensureLoadedLocked()) return@withLock SaveOutcome(null, true)
            val list = _profiles.value
            val existing = profileId?.let { id -> list.firstOrNull { it.id == id } }
            val nameOwner = list.firstOrNull { it.name.equals(clean, ignoreCase = true) }
            if (existing != null && nameOwner != null && nameOwner.id != existing.id) {
                if (emb != null) return@withLock enrollLocked(clean, gender, emb, existingProfile = null)
                return@withLock SaveOutcome(nameOwner, false)
            }
            if (existing != null) {
                val sameDim = emb != null && emb.size == existing.emb.size
                val merged = if (emb != null && sameDim) {
                    val w = existing.samples.coerceAtMost(12).toFloat()
                    val avg = FloatArray(existing.emb.size) { i ->
                        (existing.emb[i] * w + emb[i]) / (w + 1f)
                    }
                    normalize(avg)
                } else if (emb != null) {
                    normalize(emb.copyOf())
                } else {
                    existing.emb
                }
                val updated = existing.copy(
                    name = clean,
                    gender = if (gender.take(1).uppercase() in listOf("W", "M")) gender.uppercase()
                    else existing.gender,
                    samples = when {
                        sameDim -> (existing.samples + 1).coerceAtMost(12)
                        emb != null -> 1
                        else -> existing.samples
                    },
                    emb = merged
                )
                val newList = list.map { if (it.id == updated.id) updated else it }
                if (!persistSnapshotLocked(newList)) {
                    _issue.value = Issue.WRITE_FAILED
                    return@withLock SaveOutcome(null, true)
                }
                if (_issue.value == Issue.WRITE_FAILED) _issue.value = null
                _profiles.value = newList
                return@withLock SaveOutcome(updated, false)
            }
            if (emb != null) enrollLocked(clean, gender, emb, existingProfile = null)
            else SaveOutcome(null, false)
        }
    }

    suspend fun save(
        profileId: String?,
        name: String,
        gender: String,
        emb: FloatArray?
    ): VoiceProfile? = saveOutcome(profileId, name, gender, emb).profile

    suspend fun rename(id: String, name: String): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!ensureLoadedLocked()) return@withLock false
            val clean = name.trim().take(40)
            if (clean.isBlank()) return@withLock false
            val list = _profiles.value
            val source = list.firstOrNull { it.id == id } ?: return@withLock false
            val target = list.firstOrNull { it.name.equals(clean, ignoreCase = true) }
            var removedId: String? = null
            val newList: List<VoiceProfile> = if (target != null && target.id != id) {
                val mergedEmb = if (target.emb.size == source.emb.size) {
                    val wT = target.samples.coerceAtMost(12).toFloat()
                    val wS = source.samples.coerceAtMost(12).toFloat()
                    normalize(FloatArray(target.emb.size) { i ->
                        (target.emb[i] * wT + source.emb[i] * wS) / (wT + wS)
                    })
                } else target.emb
                val merged = target.copy(
                    gender = if (target.gender == "?" && source.gender != "?") source.gender else target.gender,
                    samples = (target.samples + source.samples).coerceAtMost(12),
                    emb = mergedEmb
                )
                removedId = id
                list.filterNot { it.id == id }.map { if (it.id == merged.id) merged else it }
            } else {
                list.map { if (it.id == id) it.copy(name = clean) else it }
            }
            if (!persistSnapshotLocked(newList)) {
                _issue.value = Issue.WRITE_FAILED
                return@withLock false
            }
            if (_issue.value == Issue.WRITE_FAILED) _issue.value = null
            _profiles.value = newList
            removedId?.let { ClusterNames.remove(it) }
            true
        }
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!ensureLoadedLocked()) return@withLock false
            val list = _profiles.value
            if (list.none { it.id == id }) return@withLock true
            val newList = list.filterNot { it.id == id }
            if (!persistSnapshotLocked(newList)) {
                _issue.value = Issue.WRITE_FAILED
                return@withLock false
            }
            if (_issue.value == Issue.WRITE_FAILED) _issue.value = null
            _profiles.value = newList
            ClusterNames.remove(id)
            true
        }
    }

    suspend fun clear(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!ensureLoadedLocked()) return@withLock false
            try { atomic.delete() } catch (_: Throwable) {}
            if (file.exists()) {
                _issue.value = Issue.WRITE_FAILED
                false
            } else {
                _profiles.value = emptyList()
                ClusterNames.clear()
                markReady()
                true
            }
        }
    }

    /** Restore a previous snapshot during cross-store compensation. */
    suspend fun replaceSnapshot(list: List<VoiceProfile>): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!persistSnapshotLocked(list)) {
                _issue.value = Issue.WRITE_FAILED
                return@withLock false
            }
            _profiles.value = list
            markReady()
            true
        }
    }

    private fun persistSnapshotLocked(list: List<VoiceProfile>): Boolean {
        return try {
            val arr = JSONArray()
            list.forEach { p ->
                arr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("name", p.name)
                        .put("gender", p.gender)
                        .put("samples", p.samples)
                        .put("emb", encodeEmb(p.emb))
                )
            }
            val encrypted = sealText(arr.toString())
            check(encrypted.startsWith("enc:v1:")) { "Encrypted profile snapshot required" }
            writeAtomic(atomic, encrypted.toByteArray(Charsets.UTF_8))
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            false
        }
    }

    companion object {
        private val defaultWrite: (android.util.AtomicFile, ByteArray) -> Boolean = { file, bytes ->
            try {
                val stream = file.startWrite()
                try {
                    stream.write(bytes)
                    file.finishWrite(stream)
                    true
                } catch (t: Throwable) {
                    file.failWrite(stream)
                    false
                }
            } catch (t: Throwable) {
                false
            }
        }
        const val MATCH_THRESHOLD = 0.55f
        private const val SAME_LINE_THRESHOLD = 0.48f

        fun label(gender: String?): String? = when (gender?.uppercase()) {
            "W" -> UiText.voiceFemale
            "M" -> UiText.voiceMale
            else -> null
        }

        fun cosine(a: FloatArray, b: FloatArray): Float {
            // dimensi berbeda = ruang embedding berbeda; jangan bandingkan sebagian
            if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
            val n = a.size
            var dot = 0f
            var na = 0f
            var nb = 0f
            for (i in 0 until n) {
                dot += a[i] * b[i]
                na += a[i] * a[i]
                nb += b[i] * b[i]
            }
            if (na <= 0f || nb <= 0f) return 0f
            return dot / (sqrt(na) * sqrt(nb))
        }

        /** Dot product untuk dua vektor yang SUDAH dinormalisasi (= cosine cepat). */
        fun dotUnit(a: FloatArray, b: FloatArray): Float {
            if (a.isEmpty() || a.size != b.size) return 0f
            var d = 0f
            for (i in a.indices) d += a[i] * b[i]
            return d
        }

        fun normalize(v: FloatArray): FloatArray {
            var sum = 0f
            for (x in v) sum += x * x
            val len = sqrt(sum)
            if (len <= 0f) return v
            for (i in v.indices) v[i] /= len
            return v
        }

        /** Garis pada sesi yang sama yang kemungkinan pembicara yang sama. */
        fun sameSpeaker(a: FloatArray?, b: FloatArray?): Boolean {
            if (a == null || b == null) return false
            return cosine(a, b) >= SAME_LINE_THRESHOLD
        }

        // ---- embedding disimpan sebagai int8 base64 (ringkas, presisi cukup) ----

        fun encodeEmb(v: FloatArray): String {
            val bytes = ByteArray(v.size)
            for (i in v.indices) {
                val q = (v[i].coerceIn(-1f, 1f) * 127f).toInt().coerceIn(-127, 127)
                bytes[i] = q.toByte()
            }
            return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        }

        fun decodeEmb(s: String?): FloatArray? {
            if (s.isNullOrBlank()) return null
            return runCatching {
                val bytes = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)
                val out = FloatArray(bytes.size)
                for (i in out.indices) out[i] = bytes[i] / 127f
                out
            }.getOrNull()
        }
    }
}
