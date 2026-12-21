package id.notula.app.stt

import id.notula.app.core.History
import id.notula.app.core.Session
import id.notula.app.core.SessionBus
import id.notula.app.core.TranscriptLine
import id.notula.app.core.UiText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Saat pengguna mengganti nama pembicara pada satu baris transkrip, aplikasi
 * "belajar": embedding baris itu disimpan sebagai profil suara, dan baris lain
 * yang suaranya mirip ikut diperbarui.
 */
object SpeakerActions {

    /** Perbarui transkrip yang sedang berjalan. */
    suspend fun applyLive(line: TranscriptLine, name: String): Int {
        // Snapshot epoch SEBELUM I/O: hasil rename sesi lama tidak boleh
        // menimpa baris sesi baru yang sudah mulai.
        val epoch = SessionBus.currentEpoch()
        return withContext(Dispatchers.IO) {
            val clean = name.trim().take(40)
            if (clean.isBlank()) return@withContext 0
            val emb = VoiceStore.decodeEmb(line.speakerEmb)
            val resolved = resolveProfile(line, clean, emb)
            val profile = resolved.profile
            val display = profile?.name ?: clean
            if (epoch != SessionBus.currentEpoch()) return@withContext 0
            // Koreksi satu baris dari profil terdaftar A ke B tidak boleh
            // mengubah override nama seluruh klaster live milik A.
            if (!resolved.reassignOther) {
                line.speakerProfileId?.let { ClusterNames.put(it, display to profile?.id) }
            }
            SessionBus.updateLines({ current ->
                remap(current, line, emb, profile, display, resolved.reassignOther)
            }, token = epoch)
        }
    }

    /** Perbarui satu sesi tersimpan di riwayat. */
    suspend fun applySession(session: Session, line: TranscriptLine, name: String): Session =
        withContext(Dispatchers.IO) {
            val clean = name.trim().take(40)
            if (clean.isBlank()) return@withContext session
            val emb = VoiceStore.decodeEmb(line.speakerEmb)
            val resolved = resolveProfile(line, clean, emb)
            val profile = resolved.profile
            val display = profile?.name ?: clean
            // Sengaja TIDAK menyentuh ClusterNames: menyunting riwayat lama
            // tidak boleh mencemari pemetaan nama sesi live yang sedang jalan.
            val (lines, _) = remap(
                session.lines, line, emb, profile, display, resolved.reassignOther
            )
            val updated = session.copy(lines = lines)
            if (!History.store.save(updated)) throw IllegalStateException(UiText.historySaveFailed)
            updated
        }

    private data class Resolved(val profile: VoiceProfile?, val reassignOther: Boolean)

    private fun isClusterId(id: String): Boolean =
        id.startsWith("cluster:") || (id.length == 9 && id.startsWith("c"))

    /**
     * Tentukan profil tujuan:
     * - Koreksi ke nama yang sudah dimiliki profil terdaftar lain: hanya
     *   baris ini pindah ke pemilik nama; profil lama tetap utuh (tidak
     *   digabung/dihapus dan override klaster live tidak diubah).
     * - Nama baru untuk profil terdaftar: ganti nama profil tersebut (tanpa
     *   menambah/mengaburkan centroid dengan embedding baris yang sama).
     * - Nama baru untuk klaster/anonymous: buat/gabung profil dengan
     *   embedding baris agar bisa dikenali di sesi berikutnya.
     */
    private suspend fun resolveProfile(
        line: TranscriptLine,
        clean: String,
        emb: FloatArray?
    ): Resolved {
        val gender = line.speakerGender ?: "?"
        val owner = History.voices.byName(clean)
        val oldId = line.speakerProfileId
        val oldProfile = oldId?.let { History.voices.byId(it) }
        val wasRegistered = oldId != null && oldProfile != null && !isClusterId(oldId)
        if (oldId != null && owner != null && owner.id != oldId && oldProfile != null) {
            // Nama sudah milik profil lain: JANGAN gabung/hapus profil lama
            // hanya karena satu baris dikoreksi. Baris ini saja dipindahkan
            // ke pemilik nama; profil lama tetap utuh untuk baris lainnya.
            return Resolved(owner, reassignOther = wasRegistered)
        }
        // Profil terdaftar yang diganti nama tidak perlu "belajar" ulang dari
        // baris ini; klaster/anonymous tetap menyumbang embedding sampel.
        val learnedEmb = if (oldProfile != null) null else emb
        return Resolved(History.voices.save(oldId, clean, gender, learnedEmb), reassignOther = false)
    }

    /**
     * Petakan baris-baris pembicara yang sama ke nama/profil baru.
     * decodeEmb di-cache per string embedding unik, bukan per baris.
     * @return daftar baru + jumlah baris berubah.
     */
    private fun remap(
        lines: List<TranscriptLine>,
        line: TranscriptLine,
        emb: FloatArray?,
        profile: VoiceProfile?,
        display: String,
        reassignToOtherProfile: Boolean
    ): Pair<List<TranscriptLine>, Int> {
        val decodeCache = HashMap<String?, FloatArray?>()
        fun decoded(s: String?): FloatArray? =
            if (decodeCache.containsKey(s)) decodeCache[s]
            else VoiceStore.decodeEmb(s).also { decodeCache[s] = it }

        var changed = 0
        val updated = lines.map { l ->
            val canPropagateByEmb = l.speakerProfileId == null ||
                isClusterId(l.speakerProfileId)
            val same = if (reassignToOtherProfile) {
                // Koreksi satu baris ke profil terdaftar lain: jangan seret
                // seluruh baris pembicara lama ke profil tujuan.
                l.id == line.id
            } else {
                l.id == line.id ||
                    (line.speakerProfileId != null && l.speakerProfileId == line.speakerProfileId) ||
                    (profile != null &&
                        (l.speakerProfileId == profile.id ||
                            (canPropagateByEmb && VoiceStore.sameSpeaker(emb, decoded(l.speakerEmb)))))
            }
            if (!same) l else {
                val next = l.copy(
                    speaker = display,
                    speakerProfileId = profile?.id ?: l.speakerProfileId,
                    speakerGender = VoiceStore.normalizeGender(profile?.gender)
                        ?: l.speakerGender
                )
                if (next != l) changed++
                next
            }
        }
        return updated to changed
    }
}
