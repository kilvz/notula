package id.notula.app.stt

import id.notula.app.core.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionDiarizerTest {

    private fun vec(vararg parts: Float) = parts

    /** Vektor 2D dengan cosine tertentu terhadap [1,0]. */
    private fun atCos(c: Float): FloatArray {
        val s = kotlin.math.sqrt((1f - c * c).coerceAtLeast(0f))
        return floatArrayOf(c, s)
    }

    private fun guess(emb: FloatArray?, gender: String? = null, profile: VoiceProfile? = null) =
        SpeakerGuess(profile = profile, gender = gender, emb = emb)

    @Test
    fun sameVoiceKeepsOneLabel() {
        val d = SessionDiarizer(0.42f)
        val a = d.assign(guess(vec(1f, 0f), "M"))
        val b = d.assign(guess(vec(0.99f, 0.05f), "M"))
        assertEquals(a.profileId, b.profileId)
        assertEquals(a.name, b.name)
    }

    @Test
    fun differentGendersStaySeparate() {
        val d = SessionDiarizer(0.42f)
        val m = d.assign(guess(vec(1f, 0f), "M"))
        val w = d.assign(guess(vec(1f, 0f), "W"))
        assertNotEquals(m.profileId, w.profileId)
        assertEquals(UiText.diarizerLabel("M", 1), m.name)
        assertEquals(UiText.diarizerLabel("W", 1), w.name)
    }

    @Test
    fun registeredProfileNeedsHighConfidence() {
        val d = SessionDiarizer(0.42f)
        val reg = VoiceProfile(
            id = "p1", name = "Budi", gender = "M", samples = 1,
            emb = vec(1f, 0f)
        )
        val first = d.assign(guess(vec(1f, 0f), "M", reg))
        assertEquals("Budi", first.name)
        // cosine 0.50 ke profil: cukup untuk klaster anonim, TIDAK cukup untuk Budi
        val similar = d.assign(guess(atCos(0.50f), "M"))
        assertNotEquals("Budi", similar.name)
        // cosine 0.95: tetap Budi
        val veryClose = d.assign(guess(atCos(0.95f), "M"))
        assertEquals("Budi", veryClose.name)
    }

    @Test
    fun clusterCountIsCapped() {
        val d = SessionDiarizer(0.42f)
        val ids = HashSet<String>()
        val n = SessionDiarizer.MAX_CLUSTERS + 10
        // Vektor one-hot ortogonal (cosine 0 < 0.42) memaksa klaster baru
        // sampai batas, lalu sisanya dipaksa menempel ke klaster anonim.
        for (i in 0 until n) {
            val emb = FloatArray(n) { j -> if (j == i) 1f else 0f }
            val turn = d.assign(guess(emb, "M"))
            assertTrue("turn $i must have profileId", turn.profileId != null)
            ids += turn.profileId!!
        }
        assertEquals(SessionDiarizer.MAX_CLUSTERS, ids.size)
    }

    @Test
    fun renameUpdatesSubsequentSegments() {
        val d = SessionDiarizer(0.42f)
        val first = d.assign(guess(vec(1f, 0f), "M"))
        d.rename(first.profileId, "Rina", "p2")
        val next = d.assign(guess(vec(1f, 0.02f), "M"))
        assertEquals("Rina", next.name)
    }

    @Test
    fun nullEmbeddingFallsBackToGenderLabel() {
        val d = SessionDiarizer(0.42f)
        val t = d.assign(guess(null, "W"))
        assertEquals(UiText.voiceFemale, t.name)
        assertEquals(null, t.profileId)
    }
}
