package id.notula.app.core

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PrefsMigrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun privacyMigrationResetsOnceAndPreservesOtherPrefs() {
        val name = "test-prefs-${UUID.randomUUID()}"
        val sp = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        try {
            sp.edit()
                .putString("translation_engine", "google")
                .putBoolean("speaker_id", true)
                .putFloat("font_size", 27f)
                .putString("local_model", "small-q5")
                .apply()

            val migrated = PrefsStore(context, name)
            assertEquals("mlkit", migrated.prefs.translationEngine)
            assertFalse(migrated.prefs.speakerId)
            assertEquals(27f, migrated.prefs.fontSize, 0f)
            assertEquals("small-q5", migrated.prefs.localModelId)
            assertEquals(1, sp.getInt("privacy_version", 0))

            // Deliberate post-migration opt-ins persist on later launches.
            migrated.update { it.copy(translationEngine = "google", speakerId = true) }
            val relaunched = PrefsStore(context, name)
            assertEquals("google", relaunched.prefs.translationEngine)
            assertTrue(relaunched.prefs.speakerId)
            assertEquals(27f, relaunched.prefs.fontSize, 0f)
            assertEquals("small-q5", relaunched.prefs.localModelId)
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    @Test fun cleanInstallDefaultsRemainPrivate() {
        val name = "test-prefs-${UUID.randomUUID()}"
        try {
            val clean = PrefsStore(context, name)
            assertEquals("mlkit", clean.prefs.translationEngine)
            assertFalse(clean.prefs.speakerId)
            assertEquals(1, context.getSharedPreferences(name, Context.MODE_PRIVATE)
                .getInt("privacy_version", 0))
        } finally {
            context.deleteSharedPreferences(name)
        }
    }
}
