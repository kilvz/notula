package id.notula.app.stt

import id.notula.app.core.History
import id.notula.app.core.Session
import id.notula.app.core.SessionBus
import id.notula.app.core.SessionGuard
import id.notula.app.core.TranscriptLine
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Saat pengguna mengganti nama pembicara pada satu baris transkrip, aplikasi
 * "belajar": embedding baris itu disimpan sebagai profil suara, dan baris lain
 * yang suaranya mirip ikut diperbarui.
 */
object SpeakerActions {

    private fun updatedLines(
        lines: List<TranscriptLine>,
        target: TranscriptLine,
        profile: VoiceProfile?,
        emb: FloatArray?,
        display: String
    ): List<TranscriptLine> = lines.map { l ->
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

    /** Perbarui transkrip yang sedang berjalan; target harus masih ada. */
    suspend fun applyLive(line: TranscriptLine, name: String): Int {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return 0
        val target = SessionBus.lines.value.firstOrNull { it.id == line.id } ?: return 0
        val sessionId = SessionBus.historySessionId.value
        val emb = VoiceStore.decodeEmb(target.speakerEmb)
        val outcome = History.voices.saveOutcome(
            target.speakerProfileId, clean, target.speakerGender ?: "?", emb
        )
        if (outcome.failed) return 0
        val profile = outcome.profile
        val display = profile?.name ?: clean
        if (SessionBus.lines.value.none { it.id == target.id }) return 0
        var changed = 0
        SessionBus.updateLines { lines ->
            val updated = updatedLines(lines, target, profile, emb, display)
            changed = (0 until updated.size).count { updated[it] != lines[it] }
            updated
        }
        target.speakerProfileId?.let { ClusterNames.put(it, display to profile?.id) }

        if (sessionId != null) {
            suspend fun persistLiveRename(): Session? = History.store.updateSession(sessionId) { current ->
                val currentTarget = current.lines.firstOrNull { it.id == target.id }
                    ?: return@updateSession null
                current.copy(
                    lines = updatedLines(current.lines, currentTarget, profile, emb, display)
                )
            }
            var persisted = persistLiveRename()
            if (persisted == null && SessionGuard.owned.value &&
                SessionBus.status.value != id.notula.app.core.CaptureStatus.RUNNING &&
                SessionBus.status.value != id.notula.app.core.CaptureStatus.STARTING
            ) {
                // Stop may have happened while profile persistence was running;
                // wait for the writer to release, then update the completed row.
                withTimeoutOrNull(5_000) {
                    while (SessionGuard.owned.value) delay(50)
                }
                persistLiveRename()
            }
        }
        return changed
    }

    /**
     * Perbarui satu sesi tersimpan terhadap snapshot terbaru di store. Target
     * dan penyimpanan profil divalidasi di dalam lock sebelum perubahan baris.
     * If the SQLite transaction fails after profile save, best-effort rollback
     * restores the previous encrypted profile snapshot.
     */
    suspend fun applySession(session: Session, line: TranscriptLine, name: String): Session? =
        applySessionById(session.id, line, name)

    suspend fun applySessionById(sessionId: String, line: TranscriptLine, name: String): Session? {
        val clean = name.trim().take(40)
        if (clean.isBlank()) return null
        val voicesBefore = History.voices.profiles.value
        var clusterId: String? = null
        var clusterValue: Pair<String, String?>? = null
        try {
            val updated = History.store.updateSession(sessionId) { current ->
                val target = current.lines.firstOrNull { it.id == line.id } ?: return@updateSession null
                val emb = VoiceStore.decodeEmb(target.speakerEmb)
                val outcome = History.voices.saveOutcome(
                    target.speakerProfileId, clean, target.speakerGender ?: "?", emb
                )
                if (outcome.failed) return@updateSession null
                val profile = outcome.profile
                val display = profile?.name ?: clean
                clusterId = target.speakerProfileId
                clusterValue = display to profile?.id
                current.copy(lines = updatedLines(current.lines, target, profile, emb, display))
            }
            if (updated != null) {
                val id = clusterId
                val value = clusterValue
                if (id != null && value != null) ClusterNames.put(id, value)
            }
            return updated
        } catch (t: Throwable) {
            if (History.voices.profiles.value != voicesBefore) {
                try { History.voices.replaceSnapshot(voicesBefore) } catch (_: Throwable) {}
            }
            throw t
        }
    }
}
