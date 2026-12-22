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
            val tracked = resolveTracked(line, clean, emb)
                ?: return@withContext 0
            val resolved = tracked.resolution ?: return@withContext 0
            val profile = resolved.profile
            val display = profile.name
            if (epoch != SessionBus.currentEpoch()) {
                runCatching {
                    History.voices.restoreIfCurrent(tracked.after, tracked.before)
                }
                return@withContext 0
            }
            val changed = SessionBus.updateLines({ current ->
                remap(current, line, emb, profile, display, resolved.reassignOther)
            }, token = epoch)
            if (epoch != SessionBus.currentEpoch()) {
                runCatching {
                    History.voices.restoreIfCurrent(tracked.after, tracked.before)
                }
                return@withContext 0
            }
            // Koreksi satu baris dari profil terdaftar A ke B tidak boleh
            // mengubah override nama seluruh klaster live milik A.
            if (!resolved.reassignOther) {
                line.speakerProfileId?.let { ClusterNames.put(it, display to profile.id) }
            }
            changed
        }
    }

    /**
     * Perbarui satu sesi tersimpan berdasarkan id di dalam lock SessionStore:
     * sesi yang sudah dihapus tidak dihidupkan ulang dan suntingan konkuren
     * tidak saling menimpa snapshot lama.
     */
    suspend fun applySession(sessionId: String, lineId: Long, name: String): Session? =
        withContext(Dispatchers.IO) {
            val clean = name.trim().take(40)
            if (clean.isBlank()) return@withContext null
            if (!History.voices.load()) return@withContext null
            repeat(3) {
                val snap = History.store.snapshotSession(sessionId)
                val session = snap.session ?: return@withContext null
                val line = session.lines.firstOrNull { it.id == lineId }
                    ?: return@withContext null
                val emb = VoiceStore.decodeEmb(line.speakerEmb)
                val tracked = resolveTracked(line, clean, emb)
                    ?: return@withContext null
                val resolved = tracked.resolution ?: return@withContext null
                val beforeProfiles = tracked.before
                val afterProfiles = tracked.after
                val outcome = try {
                    History.store.updateIfRevision(sessionId, snap.revision) { current ->
                        val curLine = current.lines.firstOrNull { it.id == lineId }
                            ?: return@updateIfRevision null
                        // Sengaja TIDAK menyentuh ClusterNames: menyunting
                        // riwayat lama tidak mencemari sesi live.
                        val (lines, _) = remap(
                            current.lines, curLine, emb, resolved.profile,
                            resolved.profile.name, resolved.reassignOther
                        )
                        current.copy(lines = lines)
                    }
                } catch (t: Throwable) {
                    runCatching {
                        History.voices.restoreIfCurrent(afterProfiles, beforeProfiles)
                    }
                    throw t
                }
                when (outcome) {
                    is id.notula.app.core.SessionStore.UpdateOutcome.Updated ->
                        return@withContext outcome.session
                    is id.notula.app.core.SessionStore.UpdateOutcome.Missing -> {
                        runCatching {
                            History.voices.restoreIfCurrent(afterProfiles, beforeProfiles)
                        }
                        return@withContext null
                    }
                    is id.notula.app.core.SessionStore.UpdateOutcome.Conflict -> {
                        val restored = runCatching {
                            History.voices.restoreIfCurrent(afterProfiles, beforeProfiles)
                        }.getOrDefault(false)
                        if (!restored) return@withContext null
                    }
                }
            }
            null
        }

    private suspend fun resolveTracked(
        line: TranscriptLine,
        clean: String,
        emb: FloatArray?
    ): VoiceStore.TrackedResolution? {
        val gender = line.speakerGender ?: "?"
        return History.voices.resolveSpeakerAssignmentTracked(
            line.speakerProfileId, clean, gender, emb
        )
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
                VoiceStore.isClusterId(l.speakerProfileId)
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
