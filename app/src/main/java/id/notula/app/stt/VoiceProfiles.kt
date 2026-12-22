package id.notula.app.stt

import id.notula.app.core.KeystoreCrypto
import id.notula.app.core.UiText
import id.notula.app.core.replaceModelFile
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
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

    override fun hashCode(): Int {
        var h = id.hashCode()
        h = h * 31 + name.hashCode()
        h = h * 31 + gender.hashCode()
        h = h * 31 + samples
        h = h * 31 + emb.contentHashCode()
        return h
    }
}

/**
 * Daftar profil suara (embedding, bukan rekaman mentah) yang disimpan lokal.
 * Dipakai untuk mencocokkan segmen baru dan untuk "belajar" saat pengguna
 * mengganti nama pembicara pada transkrip.
 *
 * Semua operasi read-modify-write dilindungi satu [Mutex] dan persistensi
 * ditulis atomik (tmp + fsync + rename, dengan salinan .bak), agar panggilan
 * konkuren atau crash di tengah tulis tidak menghilangkan seluruh profil.
 * Profil nama-saja (emb kosong, samples 0) sah: tersimpan dan tampil, hanya
 * tidak bisa dicocokkan sampai ada sampel suara.
 */
class VoiceStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "voice_profiles.json")
    private val tmpFile = File(file.parentFile, file.name + ".tmp")
    private val bakFile = File(file.parentFile, file.name + ".bak")

    private val mutex = Mutex()
    @Volatile private var loaded = false
    private var preserveCorrupt = false
    /** True hanya bila voice_profiles.json terverifikasi OK+terenkripsi. */
    private var mainUsable = false
    /** Berkas utama masih plaintext lama dan perlu dienkripsi ulang. */
    @Volatile private var legacyPlaintext = false

    private enum class ReadState { OK, MISSING, TRANSIENT, CORRUPT }
    private data class ReadResult(
        val state: ReadState,
        val profiles: List<VoiceProfile>? = null,
        val encrypted: Boolean = false
    )

    private val _profiles = MutableStateFlow<List<VoiceProfile>>(emptyList())
    val profiles: StateFlow<List<VoiceProfile>> = _profiles.asStateFlow()

    suspend fun load(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!ensureLoadedLocked()) return@withLock false
            if (legacyPlaintext && persistLocked()) {
                legacyPlaintext = false
                // Setelah migrasi berhasil, buang sisa file plaintext lama
                // (.bak/.tmp/.bak.tmp/.corrupt-*) agar data biometrik tidak
                // tertinggal tanpa enkripsi.
                file.parentFile?.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.startsWith(file.name) &&
                        f.absolutePath != file.absolutePath && !looksEncrypted(f)
                    ) {
                        runCatching { f.delete() }
                    }
                }
            }
            true
        }
    }

    /**
     * Muat sekali. Mengembalikan false pada kegagalan sementara (mis. Keystore
     * IPC sibuk): loaded tetap false dan mutasi wajib dibatalkan agar berkas
     * sehat tidak ditimpa daftar kosong.
     */
    @Synchronized
    private fun ensureLoadedLocked(): Boolean {
        if (loaded) return true
        val main = readFile(file)
        if (main.state == ReadState.TRANSIENT) return false
        val bak = if (main.state == ReadState.OK) null else readFile(bakFile)
        val chosen = when {
            main.state == ReadState.OK -> main
            bak?.state == ReadState.OK -> bak
            else -> null
        }
        if (chosen != null) {
            loaded = true
            preserveCorrupt = false
            mainUsable = main.state == ReadState.OK && main.encrypted
            _profiles.value = chosen.profiles.orEmpty()
            return true
        }
        if (main.state == ReadState.TRANSIENT || bak?.state == ReadState.TRANSIENT) {
            // Jangan tandai loaded / corrupt: coba lagi setelah Keystore pulih.
            return false
        }
        loaded = true
        mainUsable = false
        if (main.state == ReadState.CORRUPT || bak?.state == ReadState.CORRUPT ||
            file.exists() || bakFile.exists()
        ) {
            // Keduanya rusak permanen: jangan timpa; simpan salinan terenkripsi.
            preserveCorrupt = true
        } else {
            preserveCorrupt = false
        }
        _profiles.value = emptyList()
        return true
    }

    /** Simpan salinan terenkripsi berkas rusak; true hanya bila semua sukses. */
    private fun preserveCorruptLocked(): Boolean {
        if (!preserveCorrupt) return true
        val stamp = System.currentTimeMillis()
        var ok = true
        fun preserve(src: File, dst: File) {
            if (!src.exists()) return
            val success = runCatching {
                val raw = src.readText(Charsets.UTF_8)
                val encrypted = if (raw.startsWith(PREFIX)) raw
                else KeystoreCrypto.encryptText(raw)?.let { PREFIX + it }
                    ?: return@runCatching false
                val tmp = File(dst.parentFile, dst.name + ".tmp")
                FileOutputStream(tmp).use { out ->
                    out.write(encrypted.toByteArray(Charsets.UTF_8))
                    out.flush()
                    runCatching { out.fd.sync() }
                }
                if (!replaceModelFile(tmp, dst)) {
                    runCatching { tmp.delete() }
                    false
                } else true
            }.getOrDefault(false)
            if (!success) ok = false
        }
        preserve(file, File(file.parentFile, "${file.name}.corrupt-$stamp"))
        preserve(bakFile, File(bakFile.parentFile, "${bakFile.name}.corrupt-$stamp"))
        if (ok) preserveCorrupt = false
        return ok
    }

    private fun readFile(f: File): ReadResult {
        if (!f.exists()) return ReadResult(ReadState.MISSING)
        val raw = try {
            f.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return ReadResult(ReadState.TRANSIENT)
        }
        val json = if (raw.startsWith(PREFIX)) {
            when (val r = KeystoreCrypto.decryptTextResult(raw.removePrefix(PREFIX))) {
                is KeystoreCrypto.DecryptResult.Ok -> r.value
                KeystoreCrypto.DecryptResult.TransientFailure -> {
                    debugLog("VoiceStore") { "dekripsi ${f.name} sementara gagal" }
                    return ReadResult(ReadState.TRANSIENT)
                }
                KeystoreCrypto.DecryptResult.PermanentFailure -> {
                    debugLog("VoiceStore") { "dekripsi ${f.name} gagal permanen" }
                    return ReadResult(ReadState.CORRUPT)
                }
            }
        } else {
            legacyPlaintext = true
            raw
        }
        val list = parseJson(json) ?: return ReadResult(ReadState.CORRUPT)
        return ReadResult(ReadState.OK, list, raw.startsWith(PREFIX))
    }

    private fun parseJson(json: String): List<VoiceProfile>? {
        return try {
            val arr = JSONArray(json)
            val list = ArrayList<VoiceProfile>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val rawEmb = decodeEmb(o.optString("emb")) ?: FloatArray(0)
                val emb = if (rawEmb.isEmpty() || rawEmb.all { it == 0f }) FloatArray(0) else rawEmb
                list += VoiceProfile(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                    name = o.optString("name").ifBlank { UiText.unnamed },
                    gender = normalizeGender(o.optString("gender", "?")) ?: "?",
                    samples = if (emb.isEmpty()) 0
                    else o.optInt("samples", 1).coerceAtLeast(1),
                    emb = emb
                )
            }
            list
        } catch (e: Exception) {
            debugLog("VoiceStore") { "parse gagal: ${e.message}" }
            null
        }
    }

    /** Profil paling mirip di atas ambang, atau null. */
    fun match(
        emb: FloatArray,
        threshold: Float = MATCH_THRESHOLD,
        genderHint: String? = null
    ): VoiceProfile? {
        ensureLoadedLocked()
        val g = normalizeGender(genderHint)
        var best: VoiceProfile? = null
        var bestEffective = threshold
        for (profile in _profiles.value) {
            if (profile.emb.isEmpty()) continue
            val pg = normalizeGender(profile.gender)
            val score = cosine(emb, profile.emb)
            // Penalti gender berlawanan dihitung per kandidat (bukan
            // ditambahkan ke skor pemenang) agar tidak bergantung urutan.
            val opposite = g != null && pg != null && pg != g
            val effective = if (opposite) score - 0.08f else score
            if (effective >= threshold && (best == null || effective > bestEffective)) {
                bestEffective = effective
                best = profile
            }
        }
        return best
    }

    /** Skor profil terbaik untuk embedding (diagnostik/pencocokan lembut). */
    fun bestScore(emb: FloatArray): Float {
        ensureLoadedLocked()
        return _profiles.value.asSequence()
            .filter { it.emb.isNotEmpty() }
            .maxOfOrNull { cosine(emb, it.emb) } ?: 0f
    }

    fun byName(name: String): VoiceProfile? {
        ensureLoadedLocked()
        return _profiles.value.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
    }

    fun byId(id: String): VoiceProfile? {
        ensureLoadedLocked()
        return _profiles.value.firstOrNull { it.id == id }
    }

    /**
     * Tambahkan sampel ke profil dengan nama tersebut (atau buat baru).
     * Embedding dirata-rata lalu dinormalisasi agar makin lama makin stabil.
     * Embedding kosong membuat/memperbarui profil nama-saja.
     * @return profil hasil, atau null bila nama kosong / embedding tidak valid.
     */
    suspend fun enroll(
        name: String,
        gender: String,
        emb: FloatArray
    ): VoiceProfile? = withContext(Dispatchers.IO) {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return@withContext null
        mutex.withLock {
            if (!ensureLoadedLocked()) return@withLock null
            enrollLocked(clean, normalizeGender(gender), emb)
        }
    }

    /** Harus dipanggil sambil memegang [mutex]. */
    private fun validEmbedding(emb: FloatArray?): FloatArray? {
        if (emb == null || emb.isEmpty() || emb.any { !it.isFinite() }) return null
        val unit = normalize(emb.copyOf())
        if (unit.all { it == 0f }) return null
        return emb
    }

    private fun enrollLocked(clean: String, g: String?, emb: FloatArray?): VoiceProfile? {
        val validEmb = validEmbedding(emb)
        val existing = byName(clean)
        val updated = when {
            existing != null && validEmb != null &&
                existing.emb.isNotEmpty() && validEmb.size == existing.emb.size -> {
                val unit = normalize(validEmb!!.copyOf())
                val wOld = existing.samples.coerceIn(1, 12).toFloat()
                val merged = FloatArray(existing.emb.size) { i ->
                    (existing.emb[i] * wOld + unit[i]) / (wOld + 1f)
                }
                existing.copy(
                    name = clean,
                    gender = normalizeGender(existing.gender) ?: g ?: existing.gender,
                    samples = (existing.samples + 1).coerceAtMost(12),
                    emb = normalize(merged)
                ).let { if (it.emb.all { v -> v == 0f }) it.copy(emb = FloatArray(0), samples = 0) else it }
            }
            existing != null && validEmb != null -> {
                // Profil nama-saja atau dimensi embedding berubah (model
                // diganti): mulai centroid baru dari sampel ini.
                existing.copy(
                    name = clean,
                    gender = normalizeGender(existing.gender) ?: g ?: existing.gender,
                    samples = 1,
                    emb = normalize(validEmb!!.copyOf()).let { v ->
                        if (v.all { it == 0f }) FloatArray(0) else v
                    }
                )
            }
            existing != null -> existing.copy(
                name = clean,
                gender = g ?: existing.gender
            )
            validEmb != null -> VoiceProfile(
                id = UUID.randomUUID().toString(),
                name = clean,
                gender = g ?: "?",
                samples = 1,
                emb = normalize(validEmb!!.copyOf())
            )
            else -> VoiceProfile(
                id = UUID.randomUUID().toString(),
                name = clean,
                gender = g ?: "?",
                samples = 0,
                emb = FloatArray(0)
            )
        }
        val before = _profiles.value
        _profiles.value = if (existing != null) {
            before.map { if (it.id == updated.id) updated else it }
        } else {
            before + updated
        }
        if (!persistLocked()) {
            _profiles.value = before
            return null
        }
        return updated
    }

    /**
     * Simpan nama dari transkrip: perbarui profil yang sudah dikenali (id),
     * atau daftarkan sampel baru. Menghindari profil duplikat saat mengganti
     * nama. Tanpa embedding: profil nama-saja dibuat/diperbarui.
     */
    suspend fun save(
        profileId: String?,
        name: String,
        gender: String,
        emb: FloatArray?
    ): VoiceProfile? {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return null
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!ensureLoadedLocked()) return@withLock null
                saveLocked(profileId, clean, gender, emb)
            }
        }
    }

    /** Harus dipanggil sambil memegang [mutex] (loaded sudah terjamin). */
    private fun saveLocked(
        profileId: String?,
        clean: String,
        gender: String,
        emb: FloatArray?
    ): VoiceProfile? {
        val g = normalizeGender(gender)
        val validEmb = validEmbedding(emb)
        val existing = profileId?.let { byId(it) }
        val nameOwner = byName(clean)
        return when {
            existing != null && nameOwner != null && nameOwner.id != existing.id -> {
                // Nama sudah dipakai profil LAIN: gabungkan sampel ini ke
                // pemilik nama. Kegagalan persist harus dilaporkan null, bukan
                // dikamuflase sebagai nameOwner yang seolah berhasil.
                enrollLocked(clean, g, validEmb)
            }
            existing != null -> {
                val sameDim = validEmb != null &&
                    existing.emb.isNotEmpty() && validEmb.size == existing.emb.size
                val merged = when {
                    sameDim -> {
                        val unit = normalize(validEmb!!.copyOf())
                        val w = existing.samples.coerceIn(1, 12).toFloat()
                        normalize(FloatArray(existing.emb.size) { i ->
                            (existing.emb[i] * w + unit[i]) / (w + 1f)
                        })
                    }
                    validEmb != null -> normalize(validEmb!!.copyOf())
                    else -> existing.emb
                }
                val updated = existing.copy(
                    name = clean,
                    gender = normalizeGender(existing.gender) ?: g ?: existing.gender,
                    samples = when {
                        sameDim -> (existing.samples + 1).coerceAtMost(12)
                        validEmb != null -> 1
                        else -> existing.samples
                    },
                    emb = merged
                )
                val before = _profiles.value
                _profiles.value = before.map { if (it.id == updated.id) updated else it }
                if (!persistLocked()) {
                    _profiles.value = before
                    null
                } else updated
            }
            else -> enrollLocked(clean, g, validEmb)
        }
    }

    data class SpeakerResolution(val profile: VoiceProfile, val reassignOther: Boolean)

    /**
     * Tentukan profil tujuan dan simpan secara atomik di bawah [mutex] yang
     * sama dengan save/rename, sehingga keputusan "nama milik profil lain"
     * tidak bisa didahului mutasi konkuren.
     */
    data class TrackedResolution(
        val resolution: SpeakerResolution?,
        val before: List<VoiceProfile>,
        val after: List<VoiceProfile>
    )

    suspend fun resolveSpeakerAssignment(
        oldId: String?,
        name: String,
        gender: String,
        emb: FloatArray?
    ): SpeakerResolution? = resolveSpeakerAssignmentTracked(oldId, name, gender, emb)
        ?.resolution

    /**
     * Seperti [resolveSpeakerAssignment], tetapi mengembalikan snapshot
     * sebelum/sesudah yang diambil DI DALAM mutex agar rollback tidak
     * menimpa atau menghapus mutasi profil konkuren.
     */
    suspend fun resolveSpeakerAssignmentTracked(
        oldId: String?,
        name: String,
        gender: String,
        emb: FloatArray?
    ): TrackedResolution? {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return null
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                if (!ensureLoadedLocked()) return@withLock null
                val before = _profiles.value
                val oldProfile = oldId?.let { byId(it) }
                val owner = byName(clean)
                val wasRegistered = oldId != null && oldProfile != null &&
                    !isClusterId(oldId)
                if (oldId != null && owner != null && owner.id != oldId && oldProfile != null) {
                    return@withLock TrackedResolution(
                        SpeakerResolution(owner, reassignOther = wasRegistered),
                        before, _profiles.value
                    )
                }
                val learnedEmb = if (oldProfile != null) null else emb
                // Profil terdaftar yang diganti nama tidak boleh mengubah
                // gender tersimpan hanya dari satu baris transkrip.
                val effectiveGender = if (oldProfile != null) "?" else gender
                val profile = saveLocked(oldId, clean, effectiveGender, learnedEmb)
                TrackedResolution(
                    profile?.let { SpeakerResolution(it, reassignOther = false) },
                    before, _profiles.value
                )
            }
        }
    }

    /**
     * Rollback hanya bila state saat ini masih sama dengan hasil perubahan
     * kita; perubahan profil konkuren lain tidak boleh ikut tertimpa.
     */
    suspend fun restoreIfCurrent(
        expected: List<VoiceProfile>,
        fallback: List<VoiceProfile>
    ): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!ensureLoadedLocked()) return@withLock false
            if (_profiles.value != expected) return@withLock false
            val before = _profiles.value
            _profiles.value = fallback
            if (!persistLocked()) {
                _profiles.value = before
                false
            } else true
        }
    }

    /** Pulihkan snapshot profil (dipakai rollback bila simpan riwayat gagal). */
    suspend fun restore(profiles: List<VoiceProfile>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!ensureLoadedLocked()) return@withLock
            val before = _profiles.value
            _profiles.value = profiles
            if (!persistLocked()) _profiles.value = before
        }
    }

    suspend fun rename(id: String, name: String) = withContext(Dispatchers.IO) {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return@withContext
        mutex.withLock {
            if (!ensureLoadedLocked()) return@withLock
            val source = byId(id) ?: return@withLock
            val beforeRename = _profiles.value
            val target = byName(clean)
            if (target != null && target.id != id) {
                // Gabungkan centroid sumber ke profil pemilik nama, lalu
                // hapus sumber. Beda dimensi / sumber nama-saja: centroid
                // target dipertahankan dan samples TIDAK ikut naik.
                val sameDim = target.emb.isNotEmpty() && source.emb.isNotEmpty() &&
                    target.emb.size == source.emb.size
                val merged = when {
                    sameDim -> {
                        val wT = target.samples.coerceIn(1, 12).toFloat()
                        val wS = source.samples.coerceIn(1, 12).toFloat()
                        target.copy(
                            emb = normalize(FloatArray(target.emb.size) { i ->
                                (target.emb[i] * wT + source.emb[i] * wS) / (wT + wS)
                            }),
                            samples = (target.samples + source.samples).coerceAtMost(12)
                        )
                    }
                    target.emb.isEmpty() && source.emb.isNotEmpty() ->
                        target.copy(emb = source.emb, samples = source.samples)
                    else -> target
                }.copy(
                    gender = normalizeGender(target.gender)
                        ?: normalizeGender(source.gender) ?: "?"
                )
                _profiles.value = beforeRename.filterNot { it.id == id }
                    .map { if (it.id == merged.id) merged else it }
                if (!persistLocked()) {
                    _profiles.value = beforeRename
                    return@withLock
                }
                ClusterNames.redirect(id, merged.name, merged.id)
            } else {
                _profiles.value =
                    beforeRename.map { if (it.id == id) it.copy(name = clean) else it }
                if (!persistLocked()) {
                    _profiles.value = beforeRename
                    return@withLock
                }
                ClusterNames.put(id, clean to id)
            }
        }
    }

    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!ensureLoadedLocked()) return@withLock false
            val beforeDelete = _profiles.value
            _profiles.value = beforeDelete.filterNot { it.id == id }
            if (!persistLocked()) {
                _profiles.value = beforeDelete
                return@withLock false
            }
            ClusterNames.remove(id)
            true
        }
    }

    suspend fun clear(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            var ok = true
            // Sinkron dengan ensureLoadedLocked(): thread yang sedang memuat
            // berkas lama tidak boleh mengisi ulang _profiles setelah clear.
            synchronized(this@VoiceStore) {
                // Hapus SEMUA varian: utama, .tmp, .bak, .bak.tmp, .corrupt-*.
                file.parentFile?.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.startsWith(file.name)) {
                        val deleted = runCatching { f.delete() }.getOrDefault(false)
                        if (!deleted && f.exists()) ok = false
                    }
                }
                if (ok) {
                    loaded = true
                    preserveCorrupt = false
                    mainUsable = false
                    legacyPlaintext = false
                    _profiles.value = emptyList()
                    ClusterNames.clear()
                }
            }
            ok
        }
    }

    /** Harus dipanggil sambil memegang [mutex]. Tulis atomik + .bak. */
    private fun persistLocked(): Boolean {
        try {
            val arr = JSONArray()
            _profiles.value.forEach { p ->
                arr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("name", p.name)
                        .put("gender", normalizeGender(p.gender) ?: "?")
                        .put("samples", p.samples)
                        .put("emb", encodeEmb(p.emb))
                )
            }
            val encrypted = KeystoreCrypto.encryptText(arr.toString())
                ?: error("enkripsi voice_profiles gagal")
            // Enkripsi payload baru dulu, baru salin berkas rusak; jangan
            // pernah menghapus/menimpa .bak sehat dengan berkas utama rusak.
            if (!preserveCorruptLocked()) error("gagal mengamankan berkas rusak")
            FileOutputStream(tmpFile).use { out ->
                out.write((PREFIX + encrypted).toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (file.exists()) {
                if (mainUsable && looksEncrypted(file)) {
                    try {
                        val bakTmp = File(file.parentFile, bakFile.name + ".tmp")
                        file.inputStream().use { input ->
                            FileOutputStream(bakTmp).use { out ->
                                input.copyTo(out)
                                out.flush()
                                runCatching { out.fd.sync() }
                            }
                        }
                        if (!replaceModelFile(bakTmp, bakFile)) {
                            runCatching { bakTmp.delete() }
                            debugLog("VoiceStore") { "replace .bak gagal" }
                        }
                    } catch (e: Exception) {
                        runCatching { File(file.parentFile, bakFile.name + ".tmp").delete() }
                        debugLog("VoiceStore") { "salin .bak gagal: ${e.message}" }
                    }
                } else if (!looksEncrypted(file)) {
                    // File lama plaintext: jangan pernah menyalinnya ke .bak.
                    runCatching { bakFile.delete() }
                }
                // main tidak usable (rusak/header palsu) -> biarkan .bak sehat.
            }
            if (!replaceModelFile(tmpFile, file)) {
                error("replace voice_profiles gagal")
            }
            mainUsable = true
            legacyPlaintext = false
            return true
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            runCatching { File(file.parentFile, bakFile.name + ".tmp").delete() }
            debugLog("VoiceStore") { "persist gagal: ${t.message}" }
            return false
        }
    }

    private fun looksEncrypted(f: File): Boolean = runCatching {
        java.io.FileInputStream(f).use { inp ->
            val head = ByteArray(PREFIX.length)
            inp.read(head) == PREFIX.length &&
                String(head, Charsets.UTF_8) == PREFIX
        }
    }.getOrDefault(false)

    companion object {
        private const val PREFIX = "enc1:"
        const val MATCH_THRESHOLD = 0.55f
        private const val SAME_LINE_THRESHOLD = 0.48f
        fun isClusterId(id: String): Boolean =
            id.startsWith("cluster:") || (id.length == 9 && id.startsWith("c"))

        /**
         * Normalisasi gender ke "M"/"W", atau null bila tidak dikenal.
         * Menerima "M"/"W"/"F", "pria"/"male"/"laki-laki",
         * "wanita"/"female"/"perempuan" (tidak peka huruf besar/kecil).
         */
        fun normalizeGender(raw: String?): String? =
            when (raw?.trim()?.lowercase(Locale.ROOT)) {
                "m", "male", "pria", "laki-laki", "laki" -> "M"
                "w", "f", "female", "wanita", "perempuan" -> "W"
                else -> null
            }

        fun label(gender: String?): String? = when (normalizeGender(gender)) {
            "W" -> UiText.voiceFemale
            "M" -> UiText.voiceMale
            else -> null
        }

        fun cosine(a: FloatArray, b: FloatArray): Float {
            // dimensi berbeda = ruang embedding berbeda; jangan bandingkan sebagian
            if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
            var dot = 0f
            var na = 0f
            var nb = 0f
            for (i in a.indices) {
                if (!a[i].isFinite() || !b[i].isFinite()) return 0f
                dot += a[i] * b[i]
                na += a[i] * a[i]
                nb += b[i] * b[i]
            }
            if (na <= 0f || nb <= 0f || !na.isFinite() || !nb.isFinite()) return 0f
            val r = dot / (sqrt(na) * sqrt(nb))
            return if (r.isFinite()) r.coerceIn(-1f, 1f) else 0f
        }

        /** Dot product untuk dua vektor yang SUDAH dinormalisasi (= cosine cepat). */
        fun dotUnit(a: FloatArray, b: FloatArray): Float {
            if (a.isEmpty() || a.size != b.size) return 0f
            var d = 0f
            for (i in a.indices) {
                if (!a[i].isFinite() || !b[i].isFinite()) return 0f
                d += a[i] * b[i]
            }
            return if (d.isFinite()) d.coerceIn(-1f, 1f) else 0f
        }

        fun normalize(v: FloatArray): FloatArray {
            if (v.any { !it.isFinite() }) return FloatArray(v.size)
            var sum = 0f
            for (x in v) sum += x * x
            val len = sqrt(sum)
            if (len <= 0f || !len.isFinite()) return FloatArray(v.size)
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
                val x = if (v[i].isFinite()) v[i] else 0f
                val q = (x.coerceIn(-1f, 1f) * 127f).roundToInt().coerceIn(-127, 127)
                bytes[i] = q.toByte()
            }
            return android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        }

        fun decodeEmb(s: String?): FloatArray? {
            if (s.isNullOrBlank()) return null
            return try {
                val bytes = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)
                val out = FloatArray(bytes.size)
                for (i in out.indices) out[i] = bytes[i] / 127f
                normalize(out)
            } catch (e: Exception) {
                null
            }
        }
    }
}
