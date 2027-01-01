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

    @Test fun malformedLegacyFileIsPreservedAndNewSavesWork() = runBlocking {
        isolated { name, legacy ->
            legacy.writeText("not valid json")
            SessionStore(context, name, legacy).use { store ->
                store.load()
                assertEquals(SessionStore.LegacyIssue.MALFORMED, store.legacyIssue.value)
                assertEquals("not valid json", legacy.readText())
                store.save(Session("new", 0, 10, listOf(
                    TranscriptLine(1, "new transcript", 10, 0, null, "test")
                )))
            }
            SessionStore(context, name, legacy).use { reopened ->
                reopened.load()
                assertEquals("new transcript", reopened.sessions.value.single().lines.single().text)
                assertEquals("not valid json", legacy.readText())
                assertEquals(SessionStore.LegacyIssue.MALFORMED, reopened.legacyIssue.value)
            }
        }
    }

    @Test fun legacyArrayWithBadRowIsPreservedAtomically() = runBlocking {
        isolated { name, legacy ->
            val input = JSONArray()
                .put(JSONObject().put("id", "good").put("startedAt", 1).put("endedAt", 2)
                    .put("lines", JSONArray()))
                .put("not an object")
            val bytes = input.toString()
            legacy.writeText(bytes)
            SessionStore(context, name, legacy).use { store ->
                store.load()
                assertEquals(SessionStore.LegacyIssue.MALFORMED, store.legacyIssue.value)
                assertTrue(store.sessions.value.isEmpty())
                assertEquals(bytes, legacy.readText())
                store.save(Session("new", 3, 4, listOf(
                    TranscriptLine(2, "still saved", 5, 0, null, "test")
                )))
            }
            SessionStore(context, name, legacy).use { reopened ->
                reopened.load()
                assertEquals(listOf("new"), reopened.sessions.value.map { it.id })
                assertEquals(bytes, legacy.readText())
            }
        }
    }

    @Test fun cleanupFailureAfterCommittedImportDoesNotDuplicateOrResurrect() = runBlocking {
        isolated { name, legacy ->
            val input = JSONArray().put(JSONObject().put("id", "old").put("startedAt", 1)
                .put("endedAt", 10).put("lines", JSONArray().put(JSONObject().put("id", 3)
                    .put("text", "legacy").put("timeMs", 5).put("offsetMs", 4)
                    .put("engine", "test")))).toString()
            legacy.writeText(input)
            SessionStore(context, name, legacy, deleteLegacy = { false }).use { store ->
                store.load()
                assertEquals(SessionStore.LegacyIssue.CLEANUP_FAILED, store.legacyIssue.value)
                assertTrue(legacy.exists())
                assertEquals("legacy", store.sessions.value.single().lines.single().text)
                store.save(Session("new", 20, 30, listOf(
                    TranscriptLine(4, "new line", 25, 0, null, "test")
                )))
                assertTrue(store.delete("old"))
            }
            // Even with the old plaintext file still present, the committed
            // marker prevents re-importing deleted sessions. Cleanup retries.
            SessionStore(context, name, legacy).use { reopened ->
                reopened.load()
                assertFalse(legacy.exists())
                assertEquals(listOf("new"), reopened.sessions.value.map { it.id })
                assertNull(reopened.legacyIssue.value)
            }
        }
    }

    @Test fun clearAllRemovesMalformedLegacyAndReportsComplete() = runBlocking {
        isolated { name, legacy ->
            legacy.writeText("not valid json")
            SessionStore(context, name, legacy).use { store ->
                store.load()
                assertEquals(SessionStore.LegacyIssue.MALFORMED, store.legacyIssue.value)
                store.save(Session("new", 0, 10, listOf(
                    TranscriptLine(1, "new", 10, 0, null, "test")
                )))
                val result = store.clearAll()
                assertTrue(result.complete)
                assertTrue(result.databaseCleared)
                assertTrue(result.legacyRemoved)
                assertFalse(legacy.exists())
                assertNull(store.legacyIssue.value)
                assertTrue(store.sessions.value.isEmpty())
            }
            SessionStore(context, name, legacy).use { reopened ->
                reopened.load()
                assertTrue(reopened.sessions.value.isEmpty())
                assertNull(reopened.legacyIssue.value)
            }
        }
    }

    @Test fun clearAllPartialFailurePreventsRepairImportAndCanRetry() = runBlocking {
        isolated { name, legacy ->
            fun legacyJson() = JSONArray().put(JSONObject().put("id", "old").put("startedAt", 1)
                .put("endedAt", 10).put("lines", JSONArray().put(JSONObject().put("id", 3)
                    .put("text", "legacy").put("timeMs", 5).put("offsetMs", 4)
                    .put("engine", "test")))).toString()
            legacy.writeText(legacyJson())
            SessionStore(context, name, legacy, deleteLegacy = { false }).use { store ->
                store.load()
                assertEquals(SessionStore.LegacyIssue.CLEANUP_FAILED, store.legacyIssue.value)
                store.save(Session("new", 20, 30, listOf(
                    TranscriptLine(4, "new", 25, 0, null, "test")
                )))
                val result = store.clearAll()
                assertTrue(result.databaseCleared)
                assertFalse(result.legacyRemoved)
                assertFalse(result.complete)
                assertEquals(SessionStore.LegacyIssue.CLEANUP_FAILED_DISCARDED, store.legacyIssue.value)
                assertTrue(legacy.exists())
                // Repairing/replacing the file later must not resurrect an import.
                legacy.writeText(legacyJson())
            }
            SessionStore(context, name, legacy, deleteLegacy = { false }).use { reopened ->
                reopened.load()
                assertTrue(reopened.sessions.value.isEmpty())
                assertTrue(legacy.exists())
                assertEquals(SessionStore.LegacyIssue.CLEANUP_FAILED_DISCARDED, reopened.legacyIssue.value)
            }
            SessionStore(context, name, legacy).use { fixed ->
                fixed.load()
                assertTrue(fixed.sessions.value.isEmpty())
                assertFalse(legacy.exists())
                assertNull(fixed.legacyIssue.value)
            }
        }
    }

    @Test fun malformedLegacyRepairedAfterFailedClearAllIsNotResurrected() = runBlocking {
        isolated { name, legacy ->
            fun validOldJson() = JSONArray().put(JSONObject().put("id", "old").put("startedAt", 1)
                .put("endedAt", 10).put("lines", JSONArray().put(JSONObject().put("id", 3)
                    .put("text", "resurrected").put("timeMs", 5).put("offsetMs", 4)
                    .put("engine", "test")))).toString()
            legacy.writeText("not valid json")
            SessionStore(context, name, legacy, deleteLegacy = { false }).use { store ->
                store.load()
                assertEquals(SessionStore.LegacyIssue.MALFORMED, store.legacyIssue.value)
                store.save(Session("new", 0, 10, listOf(
                    TranscriptLine(1, "new", 10, 0, null, "test")
                )))
                val result = store.clearAll()
                assertTrue(result.databaseCleared)
                assertFalse(result.legacyRemoved)
                assertFalse(result.complete)
                assertEquals(SessionStore.LegacyIssue.CLEANUP_FAILED_DISCARDED, store.legacyIssue.value)
                assertTrue(store.sessions.value.isEmpty())
                // User/another tool repairs the retained file into valid old JSON.
                legacy.writeText(validOldJson())
            }
            SessionStore(context, name, legacy, deleteLegacy = { false }).use { reopened ->
                reopened.load()
                assertTrue(reopened.sessions.value.isEmpty())
                assertEquals(SessionStore.LegacyIssue.CLEANUP_FAILED_DISCARDED, reopened.legacyIssue.value)
                assertTrue(legacy.exists())
            }
            SessionStore(context, name, legacy).use { fixed ->
                fixed.load()
                assertTrue(fixed.sessions.value.isEmpty())
                assertFalse(legacy.exists())
                assertNull(fixed.legacyIssue.value)
            }
        }
    }

    @Test fun clearAllWhileActiveIsBlockedAndDeletesNothing() = runBlocking {
        isolated { name, legacy ->
            val input = JSONArray().put(JSONObject().put("id", "old").put("startedAt", 1)
                .put("endedAt", 10).put("lines", JSONArray())).toString()
            legacy.writeText(input)
            SessionStore(context, name, legacy).use { store ->
                store.load()
                val activeLine = TranscriptLine(1, "active", 10, 0, null, "test")
                store.beginSession("active", "writer")
                store.save(Session("active", 20, 30, listOf(activeLine)), "writer")
                val before = store.sessions.value
                val result = store.clearAll()
                assertTrue(result.blockedByActiveSession)
                assertFalse(result.databaseCleared)
                assertFalse(result.legacyRemoved)
                assertEquals(before, store.sessions.value)
                store.endSession("active", "writer")
            }
        }
    }

    @Test fun rejectedSessionEditDoesNotRunTransform() = runBlocking {
        isolated { name, legacy ->
            SessionStore(context, name, legacy).use { store ->
                val line = TranscriptLine(1, "A", 10, 0, null, "test")
                store.beginSession("active", "writer")
                store.save(Session("active", 0, 10, listOf(line)), "writer")
                var called = false
                assertNull(store.updateSession("active") { called = true; it })
                assertFalse(called)
                assertNull(store.updateSession("missing") { called = true; it })
                assertFalse(called)
                store.endSession("active", "writer")
            }
        }
    }

    @Test fun activeWriterBlocksDeleteAndStaleEdits() = runBlocking {
        isolated { name, legacy ->
            val line = TranscriptLine(1, "A", 10, 0, null, "test")
            val session = Session("active", 0, 10, listOf(line))
            SessionStore(context, name, legacy).use { store ->
                store.beginSession(session.id, "writer")
                store.save(session, "writer")
                assertEquals(setOf(session.id), store.activeSessionIds.value)
                assertFalse(store.delete(session.id))
                assertNull(store.updateSession(session.id) { it.copy(lines = emptyList()) })
                assertTrue(runCatching { store.save(session.copy(endedAt = 11)) }.isFailure)
                store.save(session.copy(lines = listOf(line, line.copy(id = 2, text = "B", offsetMs = 100))), "writer")
                store.endSession(session.id, "writer")
                assertTrue(store.activeSessionIds.value.isEmpty())
                // A residual checkpoint from the old writer must not resurrect.
                assertTrue(runCatching { store.save(session, "writer") }.isFailure)
                assertTrue(store.delete(session.id))
            }
            SessionStore(context, name, legacy).use { reopened ->
                reopened.load()
                assertTrue(reopened.sessions.value.isEmpty())
            }
        }
    }

    @Test fun completedSessionEditUsesLatestStoredSnapshot() = runBlocking {
        isolated { name, legacy ->
            val first = TranscriptLine(1, "first", 10, 0, null, "test")
            val second = TranscriptLine(2, "second", 20, 1000, null, "test")
            SessionStore(context, name, legacy).use { store ->
                store.save(Session("done", 0, 20, listOf(first, second)))
                val updated = store.updateSession("done") { current ->
                    current.copy(lines = current.lines.map { it.copy(speaker = "Budi") })
                }
                assertNotNull(updated)
                assertEquals(2, updated!!.lines.size)
                assertEquals("Budi", updated.lines.first().speaker)
            }
            SessionStore(context, name, legacy).use { reopened ->
                reopened.load()
                val saved = reopened.sessions.value.single()
                assertEquals(listOf("first", "second"), saved.lines.map { it.text })
                assertTrue(saved.lines.all { it.speaker == "Budi" })
            }
        }
    }

    @Test fun appendOnlyCheckpointSurvivesReopen() = runBlocking {
        isolated { name, legacy ->
            val one = TranscriptLine(1, "one", 10, 0, null, "test")
            val two = one.copy(id = 2, text = "two", offsetMs = 500)
            SessionStore(context, name, legacy).use { store ->
                store.beginSession("import", "writer")
                store.appendLines("import", 0, 10, listOf(one), "writer")
                store.appendLines("import", 0, 20, listOf(two), "writer")
                store.endSession("import", "writer")
            }
            SessionStore(context, name, legacy).use { reopened ->
                reopened.load()
                val session = reopened.sessions.value.single()
                assertEquals(20L, session.endedAt)
                assertEquals(listOf("one", "two"), session.lines.map { it.text })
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
