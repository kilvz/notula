package id.notula.app.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Transactions protect history; individual transcript lines are checkpointed incrementally. */
class SessionStore(
    context: Context,
    databaseName: String = "sessions.db",
    private val legacy: File = File(context.filesDir, "sessions.json")
) : java.io.Closeable {
    private val mutex = Mutex()
    private val db = object : SQLiteOpenHelper(context.applicationContext, databaseName, null, 1) {
        override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE sessions (id TEXT PRIMARY KEY NOT NULL, started INTEGER NOT NULL, ended INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE lines (session_id TEXT NOT NULL REFERENCES sessions(id) ON DELETE CASCADE, line_id INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY (session_id, line_id))")
            db.execSQL("CREATE TABLE metadata (name TEXT PRIMARY KEY NOT NULL)")
        }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            error("Unsupported history schema upgrade")
        }
    }
    private val _sessions = MutableStateFlow<List<Session>>(emptyList())
    val sessions: StateFlow<List<Session>> = _sessions.asStateFlow()
    private var loaded = false

    suspend fun load() = withContext(Dispatchers.IO) { mutex.withLock { ensureLoaded() } }

    suspend fun save(session: Session) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoaded()
            val previous = _sessions.value.firstOrNull { it.id == session.id }
            db.writableDatabase.transaction {
                writeSession(this, session, previous)
            }
            _sessions.value = (_sessions.value.filterNot { it.id == session.id } + session)
                .sortedByDescending { it.startedAt }
        }
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoaded()
            db.writableDatabase.delete("sessions", "id=?", arrayOf(id))
            _sessions.value = _sessions.value.filterNot { it.id == id }
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoaded()
            db.writableDatabase.delete("sessions", null, null)
            _sessions.value = emptyList()
        }
    }

    override fun close() { db.close() }

    private fun ensureLoaded() {
        if (loaded) return
        val database = db.writableDatabase
        if (legacy.exists()) {
            // The marker and import commit together. A crash before deleting the
            // legacy file cannot cause duplicate sessions or resurrect deletions.
            val migrated = database.rawQuery("SELECT name FROM metadata WHERE name='legacy_imported'", null)
                .use { it.moveToFirst() }
            if (!migrated) {
                val array = JSONArray(legacy.readText())
                database.transaction {
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        val lines = obj.optJSONArray("lines") ?: JSONArray()
                        val session = Session(obj.getString("id"), obj.optLong("startedAt"),
                            obj.optLong("endedAt"), List(lines.length()) { j -> readLine(lines.getJSONObject(j)) })
                        writeSession(this, session, null)
                    }
                    execSQL("INSERT INTO metadata(name) VALUES('legacy_imported')")
                }
            }
            // Keep the original intact if migration fails; never delete before commit.
            check(legacy.delete() || !legacy.exists()) { "Could not remove migrated history file" }
        }

        val sessions = ArrayList<Session>()
        database.rawQuery("SELECT id, started, ended FROM sessions ORDER BY started DESC", null).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val lines = ArrayList<TranscriptLine>()
                database.query("lines", arrayOf("payload"), "session_id=?", arrayOf(id), null, null, "line_id").use { lc ->
                    while (lc.moveToNext()) lines += readLine(JSONObject(lc.getString(0)))
                }
                sessions += Session(id, cursor.getLong(1), cursor.getLong(2), lines.sortedBy { it.offsetMs })
            }
        }
        _sessions.value = sessions
        loaded = true
    }

    private fun writeSession(database: SQLiteDatabase, session: Session, previous: Session?) {
        val values = ContentValues().apply {
            put("id", session.id); put("started", session.startedAt); put("ended", session.endedAt)
        }
        // REPLACE on the parent would cascade-delete its lines.
        if (database.update("sessions", values, "id=?", arrayOf(session.id)) == 0)
            database.insertOrThrow("sessions", null, values)
        val old = previous?.lines.orEmpty().associateBy { it.id }
        val current = session.lines.associateBy { it.id }
        for (id in old.keys - current.keys)
            database.delete("lines", "session_id=? AND line_id=?", arrayOf(session.id, id.toString()))
        for (line in session.lines) {
            if (line == old[line.id]) continue
            val row = ContentValues().apply {
                put("session_id", session.id)
                put("line_id", line.id)
                put("payload", serializeLine(line).toString())
            }
            check(database.insertWithOnConflict("lines", null, row, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
        }
    }

    private fun serializeLine(l: TranscriptLine): JSONObject = JSONObject().apply {
        put("id", l.id); put("text", l.text); put("timeMs", l.timeMs)
        put("offsetMs", l.offsetMs); put("engine", l.engine); put("isSound", l.isSound)
        l.speaker?.let { put("speaker", it) }
        l.speakerGender?.let { put("speakerGender", it) }
        // Store embeddings only encrypted. If Keystore is unavailable, do not
        // persist biometric samples, but still save the user's transcript.
        l.speakerEmb?.let { runCatching { KeystoreCrypto.seal(it) }.getOrNull()?.let { encrypted -> put("speakerEmb", encrypted) } }
        l.speakerProfileId?.let { put("speakerProfileId", it) }
        l.source?.let { put("source", JSONObject().put("pkg", it.pkg).put("label", it.label)) }
    }

    private fun readLine(l: JSONObject): TranscriptLine {
        fun string(key: String) = l.optString(key).takeIf { it.isNotBlank() }
        val emb = string("speakerEmb")?.let { value ->
            if (value.startsWith("enc:v1:")) runCatching { KeystoreCrypto.unseal(value) }.getOrNull()
            else value // legacy JSON, encrypted during migration
        }
        return TranscriptLine(l.optLong("id"), l.optString("text"), l.optLong("timeMs"),
            l.optLong("offsetMs"), l.optJSONObject("source")?.let { SourceApp(it.optString("pkg"), it.optString("label")) },
            l.optString("engine"), l.optBoolean("isSound"), string("speaker"), string("speakerGender"), emb, string("speakerProfileId"))
    }

    private inline fun SQLiteDatabase.transaction(block: SQLiteDatabase.() -> Unit) {
        beginTransaction()
        try { block(); setTransactionSuccessful() } finally { endTransaction() }
    }
}
