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
        val profile = History.voices.save(line.speakerProfileId, clean, line.speakerGender ?: "?", emb)
        val display = profile?.name ?: clean
        line.speakerProfileId?.let { ClusterNames.put(it, display to profile?.id) }
        var changed = 0
        SessionBus.updateLines { lines ->
            changed = 0
            lines.map { l ->
            val same = l.id == line.id ||
                (line.speakerProfileId != null && l.speakerProfileId == line.speakerProfileId) ||
                (profile != null &&
                    (l.speakerProfileId == profile.id ||
                        VoiceStore.sameSpeaker(emb, VoiceStore.decodeEmb(l.speakerEmb))))
            if (!same) l else {
                changed++
                l.copy(
                    speaker = display,
                    speakerProfileId = profile?.id ?: l.speakerProfileId,
                    speakerGender = profile?.gender?.takeIf { it != "?" } ?: l.speakerGender
                )
            }
        }
        }
        return changed
    }

    /**
     * Perbarui satu sesi tersimpan di riwayat terhadap snapshot terbaru di
     * store, sehingga rename dari detail sheet yang terbuka tidak menimpa
     * checkpoint atau baris yang lebih baru. Null bila sesi aktif/terhapus.
     */
    suspend fun applySession(session: Session, line: TranscriptLine, name: String): Session? {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return session
        return History.store.updateSession(session.id) { current ->
            // Validate the target against the current stored session inside the
            // store lock before mutating voice profiles or cluster mappings.
            val target = current.lines.firstOrNull { it.id == line.id } ?: return@updateSession current
            val emb = VoiceStore.decodeEmb(target.speakerEmb)
            val profile = History.voices.save(target.speakerProfileId, clean, target.speakerGender ?: "?", emb)
            val display = profile?.name ?: clean
            target.speakerProfileId?.let { ClusterNames.put(it, display to profile?.id) }
            val lines = current.lines.map { l ->
                val same = l.id == target.id ||
                    (target.speakerProfileId != null && l.speakerProfileId == target.speakerProfileId) ||
                    (profile != null &&
                        (l.speakerProfileId == profile.id ||
                            VoiceStore.sameSpeaker(emb, VoiceStore.decodeEmb(l.speakerEmb))))
                if (!same) l else l.copy(
                    speaker = display,
                    speakerProfileId = profile?.id ?: l.speakerProfileId,
                    speakerGender = profile?.gender?.takeIf { it != "?" } ?: l.speakerGender
                )
            }
            current.copy(lines = lines)
        }
    }
}
