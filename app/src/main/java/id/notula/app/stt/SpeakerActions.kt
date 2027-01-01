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

    /** Perbarui transkrip yang sedang berjalan; target harus masih ada. */
    suspend fun applyLive(line: TranscriptLine, name: String): Int {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return 0
        val target = SessionBus.lines.value.firstOrNull { it.id == line.id } ?: return 0
        val emb = VoiceStore.decodeEmb(target.speakerEmb)
        val outcome = History.voices.saveOutcome(
            target.speakerProfileId, clean, target.speakerGender ?: "?", emb
        )
        if (outcome.failed) return 0
        val profile = outcome.profile
        val display = profile?.name ?: clean
        if (SessionBus.lines.value.none { it.id == target.id }) return 0
        target.speakerProfileId?.let { ClusterNames.put(it, display to profile?.id) }
        var changed = 0
        SessionBus.updateLines { lines ->
            changed = 0
            lines.map { l ->
                val same = l.id == target.id ||
                    (target.speakerProfileId != null && l.speakerProfileId == target.speakerProfileId) ||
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
     * Perbarui satu sesi tersimpan terhadap snapshot terbaru di store. Target
     * dan penyimpanan profil divalidasi di dalam lock sebelum perubahan baris.
     */
    suspend fun applySession(session: Session, line: TranscriptLine, name: String): Session? =
        applySessionById(session.id, line, name)

    suspend fun applySessionById(sessionId: String, line: TranscriptLine, name: String): Session? {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return null
        return History.store.updateSession(sessionId) { current ->
            val target = current.lines.firstOrNull { it.id == line.id } ?: return@updateSession null
            val emb = VoiceStore.decodeEmb(target.speakerEmb)
            val outcome = History.voices.saveOutcome(
                target.speakerProfileId, clean, target.speakerGender ?: "?", emb
            )
            if (outcome.failed) return@updateSession null
            val profile = outcome.profile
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
