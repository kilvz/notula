package id.notula.app.core

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SessionStoreTest {
    // Use unique test-only filenames in the target sandbox. Never touch live history.
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private suspend fun isolated(test: suspend (String, File) -> Unit) {
        val token = UUID.randomUUID().toString()
        val name = "test-$token.db"
        val legacy = File(context.cacheDir, "test-$token.json")
        try { test(name, legacy) }
        finally {
            context.deleteDatabase(name)
            legacy.delete()
        }
    }

    @Test fun checkpointsSurviveReopenAndDelete() = runBlocking {
        isolated { name, legacy ->
            val first = TranscriptLine(1, "hello", 10, 0, null, "test")
            val second = first.copy(id = 2, text = "goodbye", offsetMs = 1000)
            val session = Session("checkpoint", 0, 10, listOf(first))
            SessionStore(context, name, legacy).use { store ->
                store.save(session)
                store.save(session.copy(lines = listOf(first, second), endedAt = 20))
                store.save(session.copy(lines = listOf(second), endedAt = 30))
            }
            SessionStore(context, name, legacy).use { reopened ->
                reopened.load()
                assertEquals(listOf(second), reopened.sessions.value.single().lines)
                reopened.delete(session.id)
            }
            SessionStore(context, name, legacy).use { afterDelete ->
                afterDelete.load()
                assertTrue(afterDelete.sessions.value.isEmpty())
            }
        }
    }

    @Test fun migratedLegacyDataDoesNotResurrectAfterDeletion() = runBlocking {
        isolated { name, legacy ->
            val input = JSONArray().put(JSONObject().put("id", "old").put("startedAt", 1)
                .put("endedAt", 10).put("lines", JSONArray().put(JSONObject().put("id", 3)
                    .put("text", "legacy test").put("timeMs", 5).put("offsetMs", 4)
                    .put("engine", "test")))).toString()
            legacy.writeText(input)
            SessionStore(context, name, legacy).use { store ->
                store.load()
                assertEquals("legacy test", store.sessions.value.single().lines.single().text)
                assertFalse(legacy.exists())
                store.delete("old")
            }
            // Simulate the old JSON being left behind after an already committed migration.
            legacy.writeText(input)
            SessionStore(context, name, legacy).use { reopened ->
                reopened.load()
                assertTrue(reopened.sessions.value.isEmpty())
                assertFalse(legacy.exists())
            }
        }
    }

    @Test fun malformedLegacyFileIsPreserved() = runBlocking {
        isolated { name, legacy ->
            legacy.writeText("not valid json")
            SessionStore(context, name, legacy).use { store ->
                assertTrue(runCatching { store.load() }.isFailure)
                assertEquals("not valid json", legacy.readText())
            }
        }
    }

    @Test fun voiceEmbeddingsAreEncryptedInDatabase() = runBlocking {
        isolated { name, legacy ->
            val synthetic = "test-only-embedding"
            val line = TranscriptLine(1, "hello", 10, 0, null, "test", speakerEmb = synthetic)
            SessionStore(context, name, legacy).use {
                it.save(Session("encrypted", 0, 10, listOf(line)))
            }
            SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READONLY)
                .use { db ->
                    db.rawQuery("SELECT payload FROM lines", null).use { cursor ->
                        assertTrue(cursor.moveToFirst())
                        val payload = JSONObject(cursor.getString(0))
                        assertFalse(payload.toString().contains(synthetic))
                        assertTrue(payload.getString("speakerEmb").startsWith("enc:v1:"))
                    }
                }
            SessionStore(context, name, legacy).use { reopened ->
                reopened.load()
                assertEquals(synthetic, reopened.sessions.value.single().lines.single().speakerEmb)
            }
        }
    }
}
