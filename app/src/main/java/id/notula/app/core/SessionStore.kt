package id.notula.app.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Simpan riwayat sesi transkripsi sebagai JSON kecil di internal storage. */
class SessionStore(private val context: Context) {

    private val file = File(context.filesDir, "sessions.json")

    private val _sessions = MutableStateFlow<List<Session>>(emptyList())
    val sessions: StateFlow<List<Session>> = _sessions.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext
        runCatching {
            val arr = JSONArray(file.readText())
            val list = ArrayList<Session>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val linesArr = o.optJSONArray("lines") ?: JSONArray()
                val lines = ArrayList<TranscriptLine>(linesArr.length())
                for (j in 0 until linesArr.length()) {
                    val l = linesArr.getJSONObject(j)
                    val src = l.optJSONObject("source")
                    lines += TranscriptLine(
                        id = l.optLong("id"),
                        text = l.optString("text"),
                        timeMs = l.optLong("timeMs"),
                        offsetMs = l.optLong("offsetMs"),
                        source = src?.let { SourceApp(it.optString("pkg"), it.optString("label")) },
                        engine = l.optString("engine"),
                        isSound = l.optBoolean("isSound", false),
                        speaker = l.optString("speaker").takeIf { it.isNotBlank() },
                        speakerGender = l.optString("speakerGender").takeIf { it.isNotBlank() },
                        speakerEmb = l.optString("speakerEmb").takeIf { it.isNotBlank() },
                        speakerProfileId = l.optString("speakerProfileId").takeIf { it.isNotBlank() }
                    )
                }
                list += Session(
                    id = o.optString("id"),
                    startedAt = o.optLong("startedAt"),
                    endedAt = o.optLong("endedAt"),
                    lines = lines
                )
            }
            _sessions.value = list.sortedByDescending { it.startedAt }
        }
    }

    suspend fun save(session: Session) = withContext(Dispatchers.IO) {
        val current = _sessions.value.filterNot { it.id == session.id }
        _sessions.value = (current + session).sortedByDescending { it.startedAt }
        persist()
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        _sessions.value = _sessions.value.filterNot { it.id == id }
        persist()
    }

    fun clearAllSync() {
        _sessions.value = emptyList()
        runCatching { file.delete() }
    }

    private fun persist() {
        runCatching {
            val arr = JSONArray()
            _sessions.value.forEach { s ->
                val o = JSONObject()
                o.put("id", s.id)
                o.put("startedAt", s.startedAt)
                o.put("endedAt", s.endedAt)
                val la = JSONArray()
                s.lines.forEach { l ->
                    val lo = JSONObject()
                    lo.put("id", l.id)
                    lo.put("text", l.text)
                    lo.put("timeMs", l.timeMs)
                    lo.put("offsetMs", l.offsetMs)
                    lo.put("engine", l.engine)
                    lo.put("isSound", l.isSound)
                    l.speaker?.let { lo.put("speaker", it) }
                    l.speakerGender?.let { lo.put("speakerGender", it) }
                    l.speakerEmb?.let { lo.put("speakerEmb", it) }
                    l.speakerProfileId?.let { lo.put("speakerProfileId", it) }
                    l.source?.let { src ->
                        lo.put("source", JSONObject().put("pkg", src.pkg).put("label", src.label))
                    }
                    la.put(lo)
                }
                o.put("lines", la)
                arr.put(o)
            }
            file.writeText(arr.toString())
        }
    }
}
