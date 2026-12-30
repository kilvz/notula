package id.notula.app.stt

import id.notula.app.core.UiText
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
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
class VoiceStore(private val context: Context) {

    private val file = File(context.filesDir, "voice_profiles.json")
    private val atomic = android.util.AtomicFile(file)

    private val _profiles = MutableStateFlow<List<VoiceProfile>>(emptyList())
    val profiles: StateFlow<List<VoiceProfile>> = _profiles.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext
        runCatching {
            val stored = atomic.readFully().toString(Charsets.UTF_8)
            val arr = JSONArray(if (stored.startsWith("enc:v1:")) id.notula.app.core.KeystoreCrypto.unseal(stored) else stored)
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
            _profiles.value = list
            if (!stored.startsWith("enc:v1:")) persist()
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
                // jangan cocokkan profil pria dengan suara yang jelas wanita (dan sebaliknya)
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

    /**
     * Tambahkan sampel ke profil dengan nama tersebut (atau buat baru).
     * Embedding dirata-rata lalu dinormalisasi agar makin lama makin stabil.
     * @return profil hasil.
     */
    suspend fun enroll(
        name: String,
        gender: String,
        emb: FloatArray
    ): VoiceProfile? = withContext(Dispatchers.IO) {
        val clean = name.trim().take(40)
        if (clean.isBlank() || emb.isEmpty()) return@withContext null
        val g = gender.take(1).uppercase().let { if (it in listOf("W", "M")) it else "?" }
        val existing = byName(clean)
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
            // dimensi embedding berubah (model diganti): mulai centroid baru, jangan crash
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
        val list = _profiles.value.filterNot { it.id == updated.id } + updated
        _profiles.value = list
        persist()
        updated
    }

    /**
     * Simpan nama dari transkrip: perbarui profil yang sudah dikenali (id),
     * atau daftarkan sampel baru. Menghindari profil ganda saat mengganti nama.
     */
    suspend fun save(
        profileId: String?,
        name: String,
        gender: String,
        emb: FloatArray?
    ): VoiceProfile? {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return null
        val existing = profileId?.let { id -> _profiles.value.firstOrNull { it.id == id } }
        val nameOwner = byName(clean)
        if (existing != null && nameOwner != null && nameOwner.id != existing.id) {
            // Nama yang dipilih sudah dipakai profil LAIN: gabungkan sampel ini ke
            // profil pemilik nama, jangan buat profil duplikat dan jangan ubah profil lama.
            return emb?.let { enroll(clean, gender, it) } ?: nameOwner
        }
        if (existing != null) {
            return withContext(Dispatchers.IO) {
                val sameDim = emb != null && emb.size == existing.emb.size
                val merged = when {
                    sameDim -> {
                        val w = existing.samples.coerceAtMost(12).toFloat()
                        val avg = FloatArray(existing.emb.size) { i ->
                            (existing.emb[i] * w + emb[i]) / (w + 1f)
                        }
                        normalize(avg)
                    }
                    emb != null -> normalize(emb.copyOf())
                    else -> existing.emb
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
                _profiles.value = _profiles.value.map { if (it.id == updated.id) updated else it }
                persist()
                updated
            }
        }
        return emb?.let { enroll(clean, gender, it) }
            ?: withContext(Dispatchers.IO) {
                // tanpa sampel: cukup buat profil nama (tidak bisa dicocokkan)
                enroll(clean, gender, FloatArray(0))
            }
    }

    suspend fun rename(id: String, name: String) = withContext(Dispatchers.IO) {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return@withContext
        val source = _profiles.value.firstOrNull { it.id == id } ?: return@withContext
        val target = byName(clean)
        if (target != null && target.id != id) {
            // gabungkan centroid sumber ke profil pemilik nama, lalu hapus sumber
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
            _profiles.value = _profiles.value.filterNot { it.id == id }
                .map { if (it.id == merged.id) merged else it }
            ClusterNames.remove(id)
        } else {
            _profiles.value = _profiles.value.map { if (it.id == id) it.copy(name = clean) else it }
        }
        persist()
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        _profiles.value = _profiles.value.filterNot { it.id == id }
        ClusterNames.remove(id)
        persist()
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        _profiles.value = emptyList()
        atomic.delete()
    }

    private fun persist() {
        runCatching {
            val arr = JSONArray()
            _profiles.value.forEach { p ->
                arr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("name", p.name)
                        .put("gender", p.gender)
                        .put("samples", p.samples)
                        .put("emb", encodeEmb(p.emb))
                )
            }
            val encrypted = id.notula.app.core.KeystoreCrypto.seal(arr.toString())
            val stream = atomic.startWrite()
            try {
                stream.write(encrypted.toByteArray(Charsets.UTF_8))
                atomic.finishWrite(stream)
            } catch (e: Throwable) {
                atomic.failWrite(stream)
                throw e
            }
        }
    }

    companion object {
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
