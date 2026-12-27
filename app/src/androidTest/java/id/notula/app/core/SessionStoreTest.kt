package id.notula.app.core

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SessionStoreTest {
    @Test fun checkpointsSurviveReopenAndDelete() = runBlocking {
        // Instrumentation app storage, not the user's target app data.
        val context = InstrumentationRegistry.getInstrumentation().context
        context.deleteDatabase("sessions.db")
        File(context.filesDir, "sessions.json").delete()
        val first = TranscriptLine(1, "hello", 10, 0, null, "test")
        val second = first.copy(id = 2, text = "goodbye", offsetMs = 1000)
        val session = Session("checkpoint", 0, 10, listOf(first))
        val store = SessionStore(context)
        store.save(session)
        store.save(session.copy(lines = listOf(first, second), endedAt = 20))
        store.save(session.copy(lines = listOf(second), endedAt = 30))
        val reopened = SessionStore(context)
        reopened.load()
        assertEquals(listOf(second), reopened.sessions.value.single().lines)
        reopened.delete(session.id)
        val afterDelete = SessionStore(context)
        afterDelete.load()
        assertTrue(afterDelete.sessions.value.isEmpty())
    }
}
