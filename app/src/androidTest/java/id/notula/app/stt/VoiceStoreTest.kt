package id.notula.app.stt

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import id.notula.app.core.KeystoreCrypto
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class VoiceStoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun isolated(test: suspend (File) -> Unit) = runBlocking {
        val file = File(context.filesDir, "test-voice-${UUID.randomUUID()}.json")
        val backup = File(file.path + ".bak")
        try {
            test(file)
        } finally {
            file.delete()
            backup.delete()
        }
    }

    private fun legacyJson(name: String = "Budi"): String {
        val emb = VoiceStore.encodeEmb(floatArrayOf(0.6f, -0.8f))
        return JSONArray().put(
            JSONObject().put("id", "p1").put("name", name)
                .put("gender", "M").put("samples", 1).put("emb", emb)
        ).toString()
    }

    @Test fun legacyPlaintextMigratesToEncryptedSnapshot() = isolated { file ->
        file.writeText(legacyJson())
        val store = VoiceStore(context, file)
        store.load()
        assertEquals(null, store.issue.value)
        assertEquals(1, store.profiles.value.size)
        assertEquals("Budi", store.profiles.value.single().name)
        val stored = file.readText()
        assertTrue(stored.startsWith("enc:v1:"))
        assertFalse(stored.contains("Budi"))
        val decrypted = KeystoreCrypto.unseal(stored)
        assertTrue(decrypted.contains("Budi"))
    }

    @Test fun failedLegacyEncryptionKeepsOriginalAndReportsIssue() = isolated { file ->
        val original = legacyJson("Siti")
        file.writeText(original)
        val broken = VoiceStore(
            context, file,
            sealText = { throw IllegalStateException("keystore unavailable") }
        )
        broken.load()
        assertEquals(VoiceStore.Issue.LEGACY_MIGRATION_FAILED, broken.issue.value)
        assertFalse(broken.ready.value)
        assertEquals(original, file.readText())
        assertEquals("Siti", broken.profiles.value.single().name)
        assertNull(broken.enroll("Blocked", "W", floatArrayOf(0.2f, 0.3f)))
        assertEquals(original, file.readText())

        val working = VoiceStore(context, file)
        working.load()
        assertEquals(null, working.issue.value)
        assertTrue(file.readText().startsWith("enc:v1:"))
        assertEquals("Siti", working.profiles.value.single().name)
    }

    @Test fun failedDeleteKeepsProfileAndReportsFalseUntilStorageWorks() = isolated { file ->
        val seed = VoiceStore(context, file)
        val created = seed.enroll("Rina", "W", floatArrayOf(0.5f, 0.5f))
        assertTrue(created != null)
        val originalEncrypted = file.readText()

        val failing = VoiceStore(
            context, file,
            writeAtomic = { _, _ -> false }
        )
        failing.load()
        assertEquals(1, failing.profiles.value.size)
        assertFalse(failing.delete(created!!.id))
        assertEquals(1, failing.profiles.value.size)
        assertEquals(VoiceStore.Issue.WRITE_FAILED, failing.issue.value)
        assertEquals(originalEncrypted, file.readText())

        val reopen = VoiceStore(context, file)
        reopen.load()
        assertEquals(listOf("Rina"), reopen.profiles.value.map { it.name })
        assertTrue(reopen.delete(created.id))
        assertTrue(reopen.profiles.value.isEmpty())
        val third = VoiceStore(context, file)
        third.load()
        assertTrue(third.profiles.value.isEmpty())
    }

    @Test fun decryptFailureBlocksMutationsUntilExplicitDiscard() = isolated { file ->
        val original = "enc:v1:AAAA"
        file.writeText(original)
        val store = VoiceStore(context, file)
        store.load()
        assertEquals(VoiceStore.Issue.DECRYPT_FAILED, store.issue.value)
        assertFalse(store.ready.value)
        assertTrue(store.profiles.value.isEmpty())
        val emb = floatArrayOf(0.2f, 0.3f)

        assertNull(store.enroll("Blocked", "W", emb))
        assertTrue(store.saveOutcome(null, "Blocked", "W", emb).failed)
        assertFalse(store.rename("any", "Name"))
        assertFalse(store.delete("any"))
        assertFalse(store.clear())
        assertEquals(original, file.readText())
        assertNull(store.enroll("Blocked", "W", emb))
        assertEquals(original, file.readText())

        assertTrue(store.discardStoredProfiles())
        assertFalse(file.exists())
        assertEquals(null, store.issue.value)
        assertTrue(store.ready.value)
        assertTrue(store.enroll("Allowed", "W", emb) != null)
        val reopen = VoiceStore(context, file)
        reopen.load()
        assertEquals(listOf("Allowed"), reopen.profiles.value.map { it.name })
    }

    @Test fun mutationBeforeExplicitLoadPreservesExistingEncryptedProfiles() = isolated { file ->
        val seed = VoiceStore(context, file)
        assertTrue(seed.enroll("Existing", "W", floatArrayOf(0.4f, 0.6f)) != null)

        val early = VoiceStore(context, file)
        assertTrue(early.enroll("Added", "M", floatArrayOf(0.1f, 0.9f)) != null)
        assertEquals(setOf("Existing", "Added"), early.profiles.value.map { it.name }.toSet())

        val reopen = VoiceStore(context, file)
        reopen.load()
        assertEquals(setOf("Existing", "Added"), reopen.profiles.value.map { it.name }.toSet())
    }
}
