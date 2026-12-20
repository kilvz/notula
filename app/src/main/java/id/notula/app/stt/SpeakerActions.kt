package id.notula.app.stt

import id.notula.app.core.History
import id.notula.app.core.Session
import id.notula.app.core.SessionBus
import id.notula.app.core.TranscriptLine

/**
 * Saat pengguna mengganti nama pembicara pada satu baris transkrip, aplikasi
 * "belajar": embedding baris itu disimpan sebagai profil suara, dan baris lain
 * yang suaranya mirip ikut diperbarui.
 */
object SpeakerActions {

    /** Perbarui transkrip yang sedang berjalan. */
    suspend fun applyLive(line: TranscriptLine, name: String): Int {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return 0
        val emb = VoiceStore.decodeEmb(line.speakerEmb)
        val profile = resolveProfile(line, clean, emb)
        val display = profile?.name ?: clean
        // Rename live diteruskan ke diarizer sesi yang sedang berjalan
        // (override per-instance; lihat ClusterNames).
        line.speakerProfileId?.let { ClusterNames.put(it, display to profile?.id) }

        // SessionBus belum menyediakan operasi update atomik (hanya
        // lines.value + setLines), jadi transformasi dihitung dari bacaan
        // terbaru dan diulang bila ada baris baru masuk selama perhitungan,
        // agar baris yang tiba selama save()/remap tidak tertimpa. Jendela
        // race tersisa hanya antara bacaan terakhir dan setLines; penutupan
        // penuh butuh SessionBus.updateLines { } (di luar kepemilikan C3).
        var changed = 0
        while (true) {
            val current = SessionBus.lines.value
            val (updated, count) = remap(current, line, emb, profile, display)
            changed = count
            if (count == 0) break
            if (SessionBus.lines.value === current) {
                SessionBus.setLines(updated)
                break
            }
            // Ada baris baru: hitung ulang dari daftar terbaru.
        }
        return changed
    }

    /** Perbarui satu sesi tersimpan di riwayat. */
    suspend fun applySession(session: Session, line: TranscriptLine, name: String): Session {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return session
        val emb = VoiceStore.decodeEmb(line.speakerEmb)
        val profile = resolveProfile(line, clean, emb)
        val display = profile?.name ?: clean
        // Sengaja TIDAK menyentuh ClusterNames: menyunting riwayat lama
        // tidak boleh mencemari pemetaan nama sesi live yang sedang jalan.
        val (lines, _) = remap(session.lines, line, emb, profile, display)
        val updated = session.copy(lines = lines)
        History.store.save(updated)
        return updated
    }

    /**
     * Tentukan profil tujuan secara sinkron dengan kebijakan merge:
     * bila nama baru sudah dimiliki profil lain dan baris ini berasal dari
     * profil terdaftar yang berbeda, profil lama DIGABUNG ke pemilik nama
     * (centroid+sampel menyatu, profil lama dihapus) — bukan ditinggalkan
     * hidup terpisah sementara baris-barisnya menunjuk ke target.
     */
    private suspend fun resolveProfile(
        line: TranscriptLine,
        clean: String,
        emb: FloatArray?
    ): VoiceProfile? {
        val gender = line.speakerGender ?: "?"
        val owner = History.voices.byName(clean)
        val oldId = line.speakerProfileId
        if (oldId != null && owner != null && owner.id != oldId &&
            History.voices.byId(oldId) != null
        ) {
            if (emb != null) History.voices.enroll(clean, gender, emb)
            History.voices.rename(oldId, clean)
            return History.voices.byName(clean) ?: owner
        }
        return History.voices.save(oldId, clean, gender, emb)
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
        display: String
    ): Pair<List<TranscriptLine>, Int> {
        val decodeCache = HashMap<String?, FloatArray?>()
        fun decoded(s: String?): FloatArray? =
            if (decodeCache.containsKey(s)) decodeCache[s]
            else VoiceStore.decodeEmb(s).also { decodeCache[s] = it }

        var changed = 0
        val updated = lines.map { l ->
            val same = l.id == line.id ||
                (line.speakerProfileId != null && l.speakerProfileId == line.speakerProfileId) ||
                (profile != null &&
                    (l.speakerProfileId == profile.id ||
                        VoiceStore.sameSpeaker(emb, decoded(l.speakerEmb))))
            if (!same) l else {
                changed++
                l.copy(
                    speaker = display,
                    speakerProfileId = profile?.id ?: l.speakerProfileId,
                    speakerGender = VoiceStore.normalizeGender(profile?.gender)
                        ?: l.speakerGender
                )
            }
        }
        return updated to changed
    }
}
