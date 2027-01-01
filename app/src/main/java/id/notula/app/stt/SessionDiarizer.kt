package id.notula.app.stt

import id.notula.app.core.UiText
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Diarization ringan per sesi: mengelompokkan segmen suara yang belum dikenal
 * menjadi "Pria 1", "Wanita 1", "Orang 1", dst. Tidak butuh model tambahan —
 * memakai embedding yang sama dengan pengenal pembicara.
 *
 * Satu segmen dianggap satu pembicara (belum memisah pembicara yang
 * berbicara bersamaan).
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
        val registered: Boolean = false
    )

    private val clusters = ArrayList<Cluster>()
    private val byProfile = HashMap<String, Int>()
    private var maleCount = 0
    private var femaleCount = 0
    private var otherCount = 0
    private val lock = Any()

    /** Hasil penugasan satu segmen. */
    data class Turn(
        val name: String?,
        val gender: String?,
        val profileId: String?,
        val emb: FloatArray?
    )

    fun assign(guess: SpeakerGuess): Turn = synchronized(lock) {
        val emb = guess.emb
        val profile = guess.profile

        val guessGender = guess.gender?.uppercase()?.takeIf { it == "M" || it == "W" }

        // 1. Cocok dengan profil terdaftar → pakai nama profil.
        if (profile != null && emb != null) {
            val idx = byProfile[profile.id] ?: run {
                clusters += Cluster(
                    label = profile.name,
                    gender = profile.gender.uppercase().takeIf { it == "M" || it == "W" },
                    centroid = VoiceStore.normalize(emb.copyOf()),
                    samples = 1,
                    profileId = profile.id,
                    registered = true
                ).also { it.vectors += VoiceStore.normalize(emb.copyOf()) }
                byProfile[profile.id] = clusters.lastIndex
                clusters.lastIndex
            }
            val c = clusters[idx]
            updateCentroid(c, emb)
            val override = ClusterNames.get(profile.id)
            return Turn(
                name = override?.first ?: profile.name,
                gender = profile.gender.uppercase().takeIf { it == "M" || it == "W" } ?: guessGender,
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
        var bestIdx = -1
        var bestScore = 0f
        for (i in clusters.indices) {
            // jangan satukan pria dan wanita yang jelas berbeda
            val c = clusters[i]
            val cg = c.gender?.uppercase()?.takeIf { it == "M" || it == "W" }
            if (guessGender != null && cg != null && guessGender != cg) continue
            var s = VoiceStore.dotUnit(unit, c.centroid)
            for (v in c.vectors) {
                val x = VoiceStore.dotUnit(unit, v)
                if (x > s) s = x
            }
            if (s > bestScore) {
                bestScore = s
                bestIdx = i
            }
        }
        debugLog("Diarizer") {
            "assign score=${(bestScore * 100).toInt()}% clusters=${clusters.size} " +
                "gender=$guessGender idx=$bestIdx"
        }

        val base = if (guessGender == null) (threshold + 0.06f) else threshold
        // Nama orang terdaftar tidak boleh muncul dari kemiripan biasa (0.42);
        // hanya bila sangat yakin. Klaster anonim tetap memakai ambang normal.
        val matchedIsRegistered = bestIdx >= 0 && clusters[bestIdx].registered
        val limit = if (matchedIsRegistered) maxOf(base, PROFILE_THRESHOLD) else base
        if (bestIdx >= 0 && bestScore >= limit) {
            val c = clusters[bestIdx]
            updateCentroid(c, emb)
            if ((c.gender?.uppercase()?.takeIf { it == "M" || it == "W" } == null) &&
                guessGender != null
            ) {
                c.gender = guessGender
            }
            val override = c.profileId?.let { ClusterNames.get(it) }
            return Turn(
                name = override?.first ?: c.label,
                gender = c.gender?.uppercase()?.takeIf { it == "M" || it == "W" } ?: guessGender,
                profileId = override?.second ?: c.profileId,
                emb = emb
            )
        }

        // 4. Klaster baru — dibatasi agar label tidak meledak dan biaya
        //    pencocokan tidak tumbuh tanpa batas pada sesi panjang.
        if (clusters.size >= MAX_CLUSTERS) {
            // Batas tercapai: tetap tempelkan ke klaster terdekat, walaupun
            // skornya di bawah ambang atau berbeda gender. Tanpa ini, sesi
            // panjang (banyak suara mirip) bisa terus membuat klaster baru.
            var idx = bestIdx
            if (idx < 0) {
                var best = -1f
                for (i in clusters.indices) {
                    val s = VoiceStore.dotUnit(unit, clusters[i].centroid)
                    if (s > best) { best = s; idx = i }
                }
            }
            if (idx >= 0) {
                val c = clusters[idx]
                updateCentroid(c, emb)
                return Turn(
                    name = c.label,
                    gender = c.gender?.uppercase()?.takeIf { it == "M" || it == "W" } ?: guessGender,
                    profileId = c.profileId,
                    emb = emb
                )
            }
        }
        val gender = guessGender
        val id = "c" + UUID.randomUUID().toString().take(8)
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
    fun rename(clusterId: String?, name: String, profileId: String?) {
        synchronized(lock) {
            if (clusterId == null) return@synchronized
            ClusterNames.put(clusterId, name to profileId)
            clusters.filter { it.profileId == clusterId }.forEach { it.label = name }
        }
    }

    private fun updateCentroid(c: Cluster, emb: FloatArray) {
        if (emb.size != c.centroid.size) return
        val unit = VoiceStore.normalize(emb.copyOf())
        if (c.vectors.size < 8) c.vectors += unit
        val w = c.samples.coerceAtMost(8).toFloat()
        val avg = FloatArray(c.centroid.size) { i -> (c.centroid[i] * w + unit[i]) / (w + 1f) }
        c.centroid = VoiceStore.normalize(avg)
        c.samples = (c.samples + 1).coerceAtMost(9)
    }

    private fun nextLabel(gender: String?): String = when (gender?.uppercase()) {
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

/** Nama klaster yang diubah pengguna, agar segmen berikutnya ikut berubah. */
internal object ClusterNames {
    private val map = ConcurrentHashMap<String, Pair<String, String?>>()

    fun put(clusterId: String, value: Pair<String, String?>) {
        map[clusterId] = value
    }

    fun get(clusterId: String): Pair<String, String?>? = map[clusterId]

    fun remove(clusterId: String) {
        map.remove(clusterId)
    }

    fun clear() = map.clear()
}
