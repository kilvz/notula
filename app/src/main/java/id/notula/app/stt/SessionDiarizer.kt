package id.notula.app.stt

import id.notula.app.core.UiText
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Diarization ringan per sesi: mengelompokkan segmen suara yang belum dikenal
 * menjadi "Pria 1", "Wanita 1", "Orang 1", dst. Tidak butuh model tambahan —
 * memakai embedding yang sama dengan pengenal pembicara.
 *
 * Satu segmen dianggap satu pembicara (belum memisah pembicara yang
 * berbicara bersamaan).
 *
 * Override nama (hasil rename pengguna) disimpan PER INSTANCE: sesi baru
 * selalu mulai bersih dan tidak mewarisi nama dari sesi sebelumnya.
 */
class SessionDiarizer(private val threshold: Float = 0.42f) {

    private data class Cluster(
        var label: String,
        var gender: String?,
        var centroid: FloatArray,
        var samples: Int,
        var profileId: String?,
        val vectors: MutableList<FloatArray> = ArrayList(),
        /** Klaster milik profil terdaftar: hanya boleh cocok dengan ambang tinggi. */
        var registered: Boolean = false
    ) {
        // FloatArray di data class: equals/hashCode struktural eksplisit.
        override fun equals(other: Any?): Boolean =
            other is Cluster && label == other.label && gender == other.gender &&
                centroid.contentEquals(other.centroid) && samples == other.samples &&
                profileId == other.profileId && registered == other.registered

        override fun hashCode(): Int {
            var h = label.hashCode()
            h = h * 31 + (gender?.hashCode() ?: 0)
            h = h * 31 + centroid.contentHashCode()
            h = h * 31 + samples
            h = h * 31 + (profileId?.hashCode() ?: 0)
            h = h * 31 + registered.hashCode()
            return h
        }
    }

    private val clusters = ArrayList<Cluster>()
    private val byProfile = HashMap<String, Int>()
    private var maleCount = 0
    private var femaleCount = 0
    private var otherCount = 0
    private val lock = Any()

    /** Override nama sesi ini saja: clusterId/profileId -> (nama, profileId). */
    private val nameOverrides = ConcurrentHashMap<String, Pair<String, String?>>()

    init {
        ClusterNames.register(this)
    }

    /** Hasil penugasan satu segmen. */
    data class Turn(
        val name: String?,
        val gender: String?,
        val profileId: String?,
        val emb: FloatArray?
    ) {
        override fun equals(other: Any?): Boolean =
            other is Turn && name == other.name && gender == other.gender &&
                profileId == other.profileId &&
                ((emb == null && other.emb == null) ||
                    (emb != null && other.emb != null && emb.contentEquals(other.emb)))

        override fun hashCode(): Int {
            var h = name?.hashCode() ?: 0
            h = h * 31 + (gender?.hashCode() ?: 0)
            h = h * 31 + (profileId?.hashCode() ?: 0)
            h = h * 31 + (emb?.contentHashCode() ?: 0)
            return h
        }
    }

    /** Klaster anonim yang sudah diikat ke profil terdaftar lewat rename live. */
    private fun isBoundToRegistered(c: Cluster): Boolean =
        c.registered || (c.profileId?.let { nameOverrides[it]?.second } != null)

    fun assign(guess: SpeakerGuess): Turn = synchronized(lock) {
        val emb = guess.emb
        val profile = guess.profile

        val guessGender = VoiceStore.normalizeGender(guess.gender)

        // 1. Cocok dengan profil terdaftar → pakai nama profil.
        if (profile != null && emb != null) {
            val profileGender = VoiceStore.normalizeGender(profile.gender)
            var created = false
            val idx = byProfile[profile.id] ?: run {
                created = true
                val seed = profile.emb.takeIf {
                    it.isNotEmpty() && it.size == emb.size &&
                        it.all { v -> v.isFinite() } && it.any { v -> v != 0f }
                } ?: emb
                val unit = VoiceStore.normalize(seed.copyOf())
                clusters += Cluster(
                    label = profile.name,
                    gender = profileGender,
                    centroid = unit.copyOf(),
                    samples = 1,
                    profileId = profile.id,
                    registered = true
                ).also { it.vectors += unit }
                byProfile[profile.id] = clusters.lastIndex
                clusters.lastIndex
            }
            val c = clusters[idx]
            // Sampel pertama sudah menjadi centroid+vektor saat klaster
            // dibuat; updateCentroid di sini akan menghitungnya dua kali.
            // Klaster terdaftar hanya belajar dari kecocokan sangat yakin
            // agar centroid-nya tidak teracuni suara orang lain (drift).
            if (!created) {
                val score = VoiceStore.dotUnit(
                    VoiceStore.normalize(emb.copyOf()), c.centroid
                )
                if (score >= PROFILE_THRESHOLD) updateCentroid(c, emb)
            }
            val override = nameOverrides[profile.id]
            return Turn(
                name = override?.first ?: profile.name,
                gender = profileGender ?: guessGender,
                profileId = override?.second ?: profile.id,
                emb = emb
            )
        }

        // 2. Tanpa embedding: hanya label gender (mis. model belum diunduh).
        if (emb == null) {
            return Turn(
                name = VoiceStore.label(guessGender),
                gender = guessGender,
                profileId = null,
                emb = null
            )
        }

        // 3. Cari klaster yang mirip. Embedding dinormalisasi sekali, lalu
        //    dibandingkan dengan dot product (centroid & vektor sudah unit).
        val unit = VoiceStore.normalize(emb.copyOf())
        val base = (if (guessGender == null) threshold + 0.06f else threshold)
            .coerceAtMost(1f)
        val regLimit = maxOf(base, PROFILE_THRESHOLD).coerceAtMost(1f)
        var bestIdx = -1
        var bestScore = Float.NEGATIVE_INFINITY
        for (i in clusters.indices) {
            // jangan satukan pria dan wanita yang jelas berbeda
            val c = clusters[i]
            val cg = VoiceStore.normalizeGender(c.gender)
            if (guessGender != null && cg != null && guessGender != cg) continue
            var s = VoiceStore.dotUnit(unit, c.centroid)
            // Single-linkage hanya untuk klaster anonim; klaster terdaftar
            // dinilai dari centroid saja.
            if (!isBoundToRegistered(c)) {
                for (v in c.vectors) {
                    val x = VoiceStore.dotUnit(unit, v)
                    if (x > s) s = x
                }
            }
            // Setiap klaster diuji terhadap ambangnya SENDIRI, agar klaster
            // terdaftar yang ditolak tidak menutupi klaster anonim yang lolos.
            val minNeeded = if (isBoundToRegistered(c)) regLimit else base
            if (s >= minNeeded && s > bestScore) {
                bestScore = s
                bestIdx = i
            }
        }
        debugLog("Diarizer") {
            "assign score=${if (bestScore == Float.NEGATIVE_INFINITY) 0 else (bestScore * 100).toInt()}% " +
                "clusters=${clusters.size} gender=$guessGender idx=$bestIdx"
        }
        if (bestIdx >= 0) {
            val c = clusters[bestIdx]
            // Klaster terdaftar yang cocok di ambang tinggi boleh belajar;
            // di bawah itu centroid-nya tidak disentuh (sudah dijaga limit).
            updateCentroid(c, emb)
            if (VoiceStore.normalizeGender(c.gender) == null && guessGender != null) {
                c.gender = guessGender
            }
            val override = c.profileId?.let { nameOverrides[it] }
            return Turn(
                name = override?.first ?: c.label,
                gender = VoiceStore.normalizeGender(c.gender) ?: guessGender,
                profileId = override?.second ?: c.profileId,
                emb = emb
            )
        }

        // 4. Klaster baru — dibatasi agar label tidak meledak dan biaya
        //    pencocokan tidak tumbuh tanpa batas pada sesi panjang.
        //    Batas hanya menghitung klaster ANONIM (sesuai MAX_CLUSTERS).
        val anonymousCount = clusters.count { !isBoundToRegistered(it) }
        if (anonymousCount >= MAX_CLUSTERS) {
            // Batas tercapai: tempelkan ke klaster ANONIM terdekat yang
            // gendernya cocok/tidak diketahui. Suara asing tidak pernah
            // dipaksa masuk profil terdaftar (nama dicatut + centroid
            // teracuni), dan centroid tidak diperbarui pada skor rendah.
            var idx = -1
            var best = Float.NEGATIVE_INFINITY
            for (i in clusters.indices) {
                val c = clusters[i]
                if (isBoundToRegistered(c)) continue
                val cg = VoiceStore.normalizeGender(c.gender)
                if (guessGender != null && cg != null && guessGender != cg) continue
                val s = VoiceStore.dotUnit(unit, c.centroid)
                if (s > best) { best = s; idx = i }
            }
            if (idx >= 0) {
                val c = clusters[idx]
                val override = c.profileId?.let { nameOverrides[it] }
                return Turn(
                    name = override?.first ?: c.label,
                    gender = VoiceStore.normalizeGender(c.gender) ?: guessGender,
                    profileId = override?.second ?: c.profileId,
                    emb = emb
                )
            }
            // Tidak ada klaster anonim yang cocok gendernya: label gender
            // generik tanpa profileId, bukan memaksa ke profil orang lain.
            return Turn(
                name = VoiceStore.label(guessGender),
                gender = guessGender,
                profileId = null,
                emb = emb
            )
        }
        val gender = guessGender
        val id = "cluster:" + UUID.randomUUID().toString().take(8)
        val c = Cluster(
            label = nextLabel(gender),
            gender = gender,
            centroid = unit.copyOf(),
            samples = 1,
            profileId = id
        ).also { it.vectors += unit.copyOf() }
        clusters += c
        return Turn(name = c.label, gender = c.gender, profileId = c.profileId, emb = emb)
    }

    /** Ganti nama klaster (dipakai saat pengguna menamai pembicara di transkrip). */
    fun rename(clusterId: String?, name: String, profileId: String?) = synchronized(lock) {
        if (clusterId == null) return
        // Klaster bisa dirujuk lewat id aslinya (c1234) maupun profileId
        // hasil rename sebelumnya (p1). Perbarui SEMUA klaster yang cocok;
        // label asli klaster tidak pernah diubah, override satu-satunya sumber.
        val keys = clusters.mapNotNull { c ->
            val pid = c.profileId ?: return@mapNotNull null
            when {
                pid == clusterId -> pid
                nameOverrides[pid]?.second == clusterId -> pid
                else -> null
            }
        }.distinct()
        if (keys.isEmpty()) {
            nameOverrides[clusterId] = name to profileId
        } else {
            keys.forEach { nameOverrides[it] = name to profileId }
        }
        if (profileId != null) {
            // Klaster anonim yang baru di-rename ke profil terdaftar harus
            // dikenali sebagai klaster profil itu (hindari duplikat).
            val boundIdx = clusters.indexOfFirst { c ->
                val pid = c.profileId
                pid == profileId || keys.any { it == pid }
            }
            if (boundIdx >= 0) byProfile.putIfAbsent(profileId, boundIdx)
        }
    }

    internal fun putNameOverride(clusterId: String, value: Pair<String, String?>) {
        // Jalur SpeakerActions.applyLive: sama seperti rename(), termasuk
        // resolusi id kanonis, agar segmen berikutnya ikut berubah.
        rename(clusterId, value.first, value.second)
    }

    internal fun removeNameOverride(clusterId: String) = synchronized(lock) {
        nameOverrides.remove(clusterId)
        // Juga entri yang menunjuk ke profil ini sebagai hasil rename.
        nameOverrides.entries.removeIf { it.value.second == clusterId }
        byProfile.remove(clusterId)
        // Klaster terdaftar milik profil yang dihapus kembali ke label generik
        // agar segmen baru tidak memakai nama/profilId yang sudah tidak ada.
        clusters.forEach { c ->
            if (c.profileId == clusterId) {
                c.profileId = null
                c.registered = false
                c.label = VoiceStore.label(c.gender) ?: c.label
            }
        }
    }

    /** Gabungkan nama profil lama ke profil baru secara atomik (VoiceStore.rename). */
    internal fun redirectNameOverride(oldProfileId: String, newName: String, newProfileId: String) =
        synchronized(lock) {
            for ((k, v) in nameOverrides.entries.toList()) {
                if (k == oldProfileId || v.second == oldProfileId) {
                    nameOverrides[k] = newName to newProfileId
                }
            }
            // Klaster terdaftar lama mungkin belum punya override; arahkan juga.
            nameOverrides[oldProfileId] = newName to newProfileId
            nameOverrides[newProfileId] = newName to newProfileId
            // Pindahkan ikatan byProfile dari id lama ke id baru agar tidak
            // membuat klaster duplikat setelah rename profil.
            val oldIdx = byProfile.remove(oldProfileId)
            val idx = oldIdx ?: clusters.indexOfFirst { it.profileId == oldProfileId }
            if (idx in clusters.indices) {
                clusters[idx].profileId = newProfileId
                byProfile.putIfAbsent(newProfileId, idx)
            }
            val newIdx = clusters.indexOfFirst { it.profileId == newProfileId }
            if (newIdx >= 0) byProfile.putIfAbsent(newProfileId, newIdx)
        }

    internal fun clearNameOverrides() = synchronized(lock) {
        nameOverrides.clear()
    }

    private fun updateCentroid(c: Cluster, emb: FloatArray) {
        if (emb.size != c.centroid.size) return
        val unit = VoiceStore.normalize(emb.copyOf())
        // Vektor klaster terdaftar tidak ditambah: mencegah single-linkage
        // drift; centroid-nya saja yang bergerak perlahan.
        if (!isBoundToRegistered(c) && c.vectors.size < 8) c.vectors += unit
        val w = c.samples.coerceAtMost(8).toFloat()
        val avg = FloatArray(c.centroid.size) { i -> (c.centroid[i] * w + unit[i]) / (w + 1f) }
        c.centroid = VoiceStore.normalize(avg)
        c.samples = (c.samples + 1).coerceAtMost(9)
    }

    private fun nextLabel(gender: String?): String = when (VoiceStore.normalizeGender(gender)) {
        "M" -> UiText.diarizerLabel("M", ++maleCount)
        "W" -> UiText.diarizerLabel("W", ++femaleCount)
        else -> UiText.diarizerLabel(null, ++otherCount)
    }

    companion object {
        /** Ambang bawaan; bisa diatur pengguna lewat pengaturan. */
        const val THRESHOLD = 0.42f
        /** Ambang untuk menempelkan segmen ke profil orang terdaftar. */
        const val PROFILE_THRESHOLD = 0.62f
        /** Batas klaster anonim per sesi (mencegah label meledak & biaya naik). */
        const val MAX_CLUSTERS = 12

        fun resetNames() = ClusterNames.clear()
    }
}

/**
 * Jembatan rename live -> diarizer yang SEDANG berjalan.
 *
 * Override nama sendiri hidup per instance [SessionDiarizer]; object ini
 * hanya meneruskan put/remove/clear ke instance yang masih hidup (referensi
 * lemah). Instance sesi berikutnya mulai dengan peta kosong, jadi nama dari
 * sesi lama tidak bocor. SpeakerActions tidak memegang referensi diarizer,
 * karena itu jembatan ini diperlukan untuk rename saat sesi berjalan.
 */
internal object ClusterNames {
    private val live = ArrayList<WeakReference<SessionDiarizer>>()

    @Synchronized
    fun register(diarizer: SessionDiarizer) {
        live.removeIf { it.get() == null }
        live += WeakReference(diarizer)
    }

    @Synchronized
    private fun instances(): List<SessionDiarizer> {
        live.removeIf { it.get() == null }
        return live.mapNotNull { it.get() }
    }

    fun put(clusterId: String, value: Pair<String, String?>) {
        instances().forEach { it.putNameOverride(clusterId, value) }
    }

    fun remove(clusterId: String) {
        instances().forEach { it.removeNameOverride(clusterId) }
    }

    fun redirect(oldProfileId: String, newName: String, newProfileId: String) {
        instances().forEach { it.redirectNameOverride(oldProfileId, newName, newProfileId) }
    }

    fun clear() {
        instances().forEach { it.clearNameOverrides() }
    }
}
