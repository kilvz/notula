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

/** Thrown when a stale editor tries to change a session owned by the active writer. */
class ActiveSessionException(message: String) : IllegalStateException(message)

/** Transactions protect history; individual transcript lines are checkpointed incrementally. */
class SessionStore(
    context: Context,
    databaseName: String = "sessions.db",
    private val legacy: File = File(context.filesDir, "sessions.json"),
    private val deleteLegacy: (File) -> Boolean = { it.delete() }
) : java.io.Closeable {
    enum class LegacyIssue { MALFORMED, CLEANUP_FAILED, CLEANUP_FAILED_DISCARDED }

    private val mutex = Mutex()
    private val activeLock = Any()
    private val activeWriters = mutableMapOf<String, String>()
    private val _activeSessionIds = MutableStateFlow<Set<String>>(emptySet())
    val activeSessionIds: StateFlow<Set<String>> = _activeSessionIds.asStateFlow()

    private val _legacyIssue = MutableStateFlow<LegacyIssue?>(null)
    val legacyIssue: StateFlow<LegacyIssue?> = _legacyIssue.asStateFlow()

    /** Result of an explicit delete-all, including retained legacy-file cleanup. */
    data class ClearResult(
        val databaseCleared: Boolean,
        val legacyRemoved: Boolean,
        val blockedByActiveSession: Boolean = false
    ) {
        val complete: Boolean get() = databaseCleared && legacyRemoved
    }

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

    /**
     * Register the active writer for [sessionId]. While registered, only this
     * owner may checkpoint it; user edits and deletion are rejected so a
     * deleted active row cannot be resurrected by the next checkpoint.
     */
    fun beginSession(sessionId: String, owner: String) {
        synchronized(activeLock) {
            activeWriters[sessionId] = owner
            _activeSessionIds.value = activeWriters.keys.toSet()
        }
    }

    fun endSession(sessionId: String, owner: String) {
        synchronized(activeLock) {
            if (activeWriters[sessionId] == owner) {
                activeWriters.remove(sessionId)
                _activeSessionIds.value = activeWriters.keys.toSet()
            }
        }
    }

    suspend fun load() = withContext(Dispatchers.IO) { mutex.withLock { ensureLoaded() } }

    /** Save a full session snapshot. Active sessions require the matching writer [owner]. */
    suspend fun save(session: Session, owner: String? = null) = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoaded()
            val activeOwner = synchronized(activeLock) { activeWriters[session.id] }
            if (activeOwner != null && activeOwner != owner) {
                throw ActiveSessionException("Session ${session.id} is being recorded")
            }
            if (owner != null && activeOwner != owner) {
                throw ActiveSessionException("Session ${session.id} is no longer owned by this writer")
            }
            val previous = _sessions.value.firstOrNull { it.id == session.id }
            db.writableDatabase.transaction {
                writeSession(this, session, previous)
            }
            _sessions.value = (_sessions.value.filterNot { it.id == session.id } + session)
                .sortedByDescending { it.startedAt }
        }
    }

    /**
     * Append-only checkpoint for a growing import. Writes just [newLines] to
     * SQLite instead of diffing the full transcript on every segment; callers
     * fall back to [save] when existing lines were edited.
     */
    suspend fun appendLines(
        sessionId: String,
        startedAt: Long,
        endedAt: Long,
        newLines: List<TranscriptLine>,
        owner: String?
    ): Session = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoaded()
            val activeOwner = synchronized(activeLock) { activeWriters[sessionId] }
            if (activeOwner != null && activeOwner != owner) {
                throw ActiveSessionException("Session $sessionId is being recorded")
            }
            if (owner != null && activeOwner != owner) {
                throw ActiveSessionException("Session $sessionId is no longer owned by this writer")
            }
            val previous = _sessions.value.firstOrNull { it.id == sessionId }
            val values = ContentValues().apply {
                put("id", sessionId); put("started", startedAt); put("ended", endedAt)
            }
            db.writableDatabase.transaction {
                if (previous == null) {
                    insertOrThrow("sessions", null, values)
                } else {
                    update("sessions", values, "id=?", arrayOf(sessionId))
                }
                for (line in newLines) {
                    val row = ContentValues().apply {
                        put("session_id", sessionId)
                        put("line_id", line.id)
                        put("payload", serializeLine(line).toString())
                    }
                    check(insertWithOnConflict("lines", null, row, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
                }
            }
            val updated = if (previous == null) {
                Session(sessionId, startedAt, endedAt, newLines.sortedBy { it.offsetMs })
            } else {
                previous.copy(
                    startedAt = startedAt,
                    endedAt = endedAt,
                    lines = (previous.lines + newLines).sortedBy { it.offsetMs }
                )
            }
            _sessions.value = (_sessions.value.filterNot { it.id == sessionId } + updated)
                .sortedByDescending { it.startedAt }
            updated
        }
    }

    /** Delete a completed session. Returns false while an active writer owns it. */
    suspend fun delete(id: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoaded()
            if (synchronized(activeLock) { activeWriters.containsKey(id) }) return@withLock false
            db.writableDatabase.delete("sessions", "id=?", arrayOf(id))
            _sessions.value = _sessions.value.filterNot { it.id == id }
            true
        }
    }

    /**
     * Clear all history only when no active writer exists. Explicit deletion
     * also dispositions any retained legacy JSON (malformed or cleanup-pending)
     * and reports partial failure instead of falsely claiming complete deletion.
     */
    suspend fun clearAll(): ClearResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoaded()
            if (synchronized(activeLock) { activeWriters.isNotEmpty() }) {
                return@withLock ClearResult(false, false, blockedByActiveSession = true)
            }
            val database = db.writableDatabase
            // Delete rows and record the irreversible discard decision in one
            // SQLite transaction. A crash can leave either both or neither, so
            // a repaired legacy file can never resurrect deleted history.
            database.transaction {
                delete("sessions", null, null)
                delete("metadata", "name=?", arrayOf(MARKER_IMPORTED))
                execSQL("INSERT OR REPLACE INTO metadata(name) VALUES(?)", arrayOf(MARKER_DISCARDED))
            }
            _sessions.value = emptyList()
            if (!legacy.exists()) {
                _legacyIssue.value = null
                return@withLock ClearResult(true, true)
            }
            val deleted = runCatching { deleteLegacy(legacy) }.getOrDefault(false) || !legacy.exists()
            _legacyIssue.value = if (deleted) null else LegacyIssue.CLEANUP_FAILED_DISCARDED
            ClearResult(databaseCleared = true, legacyRemoved = deleted)
        }
    }

    /**
     * Explicitly discard the retained legacy JSON file (for example from the
     * persistent recovery banner) without deleting healthy SQLite history.
     */
    suspend fun discardLegacyFile(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            ensureLoaded()
            if (!legacy.exists()) {
                _legacyIssue.value = null
                return@withLock true
            }
            val database = db.writableDatabase
            database.transaction {
                delete("metadata", "name=?", arrayOf(MARKER_IMPORTED))
                execSQL("INSERT OR REPLACE INTO metadata(name) VALUES(?)", arrayOf(MARKER_DISCARDED))
            }
            val deleted = runCatching { deleteLegacy(legacy) }.getOrDefault(false) || !legacy.exists()
            _legacyIssue.value = if (deleted) null else LegacyIssue.CLEANUP_FAILED_DISCARDED
            deleted
        }
    }

    /**
     * Apply an edit against the latest stored session rather than a stale UI
     * snapshot. Returns null when the session is missing or currently active.
     */
    suspend fun updateSession(id: String, transform: suspend (Session) -> Session?): Session? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                ensureLoaded()
                if (synchronized(activeLock) { activeWriters.containsKey(id) }) return@withLock null
                val previous = _sessions.value.firstOrNull { it.id == id } ?: return@withLock null
                val updated = transform(previous) ?: return@withLock null
                require(updated.id == id) { "Session id cannot change" }
                db.writableDatabase.transaction {
                    writeSession(this, updated, previous)
                }
                _sessions.value = (_sessions.value.filterNot { it.id == id } + updated)
                    .sortedByDescending { it.startedAt }
                updated
            }
        }

    override fun close() { db.close() }

    private fun ensureLoaded() {
        if (loaded) return
        val database = db.writableDatabase
        recoverLegacy(database)
        val sessions = ArrayList<Session>()
        val cursor = database.rawQuery(
            "SELECT id, started, ended FROM sessions ORDER BY started DESC", null
        )
        try {
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val lines = ArrayList<TranscriptLine>()
                val lc = database.query(
                    "lines", arrayOf("payload"), "session_id=?", arrayOf(id),
                    null, null, "line_id"
                )
                try {
                    while (lc.moveToNext()) lines += readLine(JSONObject(lc.getString(0)))
                } finally {
                    lc.close()
                }
                sessions += Session(id, cursor.getLong(1), cursor.getLong(2), lines.sortedBy { it.offsetMs })
            }
        } finally {
            cursor.close()
        }
        _sessions.value = sessions
        loaded = true
    }

    /**
     * Import legacy JSON at most once. A malformed legacy file is preserved and
     * reported, but healthy SQLite storage remains usable for new transcripts.
     * A committed import is marked atomically; a later deletion failure only
     * leaves plaintext cleanup pending and never causes duplicate import.
     */
    private fun recoverLegacy(database: SQLiteDatabase) {
        if (!legacy.exists()) {
            _legacyIssue.value = null
            return
        }
        val imported = hasMarker(database, MARKER_IMPORTED)
        val discarded = hasMarker(database, MARKER_DISCARDED)
        if (!imported && !discarded) {
            val parsed = try {
                parseLegacy(legacy)
            } catch (t: Exception) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                _legacyIssue.value = LegacyIssue.MALFORMED
                return
            }
            // Import + marker commit together. A crash before commit leaves the
            // original intact; a committed migration is never re-imported.
            database.transaction {
                for (session in parsed) writeSession(this, session, null)
                execSQL("INSERT OR REPLACE INTO metadata(name) VALUES(?)", arrayOf(MARKER_IMPORTED))
            }
        }
        val deleted = runCatching { deleteLegacy(legacy) }.getOrDefault(false) || !legacy.exists()
        _legacyIssue.value = when {
            deleted -> null
            discarded -> LegacyIssue.CLEANUP_FAILED_DISCARDED
            else -> LegacyIssue.CLEANUP_FAILED
        }
    }

    private fun hasMarker(database: SQLiteDatabase, name: String): Boolean {
        val cursor = database.rawQuery("SELECT 1 FROM metadata WHERE name=?", arrayOf(name))
        return try {
            cursor.moveToFirst()
        } finally {
            cursor.close()
        }
    }

    private fun setMarker(database: SQLiteDatabase, name: String) {
        database.execSQL("INSERT OR REPLACE INTO metadata(name) VALUES(?)", arrayOf(name))
    }

    private fun parseLegacy(file: File): List<Session> {
        val array = JSONArray(file.readText())
        val result = ArrayList<Session>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val id = obj.getString("id")
            require(id.isNotBlank()) { "Legacy session id is blank" }
            val linesJson = when {
                !obj.has("lines") || obj.isNull("lines") -> JSONArray()
                else -> obj.getJSONArray("lines")
            }
            val lines = ArrayList<TranscriptLine>(linesJson.length())
            for (j in 0 until linesJson.length()) lines += readLine(linesJson.getJSONObject(j))
            result += Session(id, obj.optLong("startedAt"), obj.optLong("endedAt"), lines)
        }
        return result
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
            else value // legacy JSON, sealed by writeSession during migration
        }
        return TranscriptLine(l.optLong("id"), l.optString("text"), l.optLong("timeMs"),
            l.optLong("offsetMs"), l.optJSONObject("source")?.let { SourceApp(it.optString("pkg"), it.optString("label")) },
            l.optString("engine"), l.optBoolean("isSound"), string("speaker"), string("speakerGender"), emb, string("speakerProfileId"))
    }

    private inline fun SQLiteDatabase.transaction(block: SQLiteDatabase.() -> Unit) {
        beginTransaction()
        try { block(); setTransactionSuccessful() } finally { endTransaction() }
    }

    private companion object {
        const val MARKER_IMPORTED = "legacy_imported"
        const val MARKER_DISCARDED = "legacy_discarded"
    }
}
