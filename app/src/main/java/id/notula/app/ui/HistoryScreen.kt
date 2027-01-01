package id.notula.app.ui

import id.notula.app.core.UiText
import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.notula.app.core.History
import id.notula.app.core.CaptureStatus
import id.notula.app.core.Session
import id.notula.app.core.SessionBus
import id.notula.app.core.TranscriptLine
import id.notula.app.stt.SpeakerActions
import id.notula.app.ui.theme.Coral
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Mint
import id.notula.app.ui.theme.Surface1
import id.notula.app.ui.theme.Surface2
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft
import id.notula.app.util.Fmt
import kotlinx.coroutines.launch
import id.notula.app.core.UiStrings

@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val sessions by History.store.sessions.collectAsStateWithLifecycle()
    val activeIds by History.store.activeSessionIds.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<Session?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(UiStrings.s252, color = TextHigh, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text("${sessions.size} sesi", color = TextLow, fontSize = 12.sp)
        }

        if (sessions.isEmpty()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    Modifier
                        .size(70.dp)
                        .clip(CircleShape)
                        .background(Violet.copy(alpha = 0.12f))
                        .border(1.dp, Violet.copy(alpha = 0.3f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.History, null, tint = VioletSoft, modifier = Modifier.size(30.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text(UiStrings.s035, color = TextHigh, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(5.dp))
                Text(
                    UiStrings.s277,
                    color = TextMid, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp, end = 16.dp, top = 4.dp, bottom = 100.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(sessions, key = { it.id }) { s ->
                    SessionCard(s) { selected = s }
                }
            }
        }
    }

    selected?.let { selectedSession ->
        // Resolve against the live store snapshot so checkpoint lines appear
        // while a session is still being written, and close stale details when
        // the session was deleted or discarded.
        val live = sessions.firstOrNull { it.id == selectedSession.id }
        if (live == null) {
            LaunchedEffect(selectedSession.id) { selected = null }
        } else {
            SessionDetail(
                session = live,
                active = live.id in activeIds,
                onDismiss = { selected = null },
                onUpdated = { selected = it }
            )
        }
    }
}

@Composable
private fun SessionCard(session: Session, onClick: () -> Unit) {
    val duration = (session.endedAt - session.startedAt).coerceAtLeast(0)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Surface1.copy(alpha = 0.8f))
            .border(1.dp, Line.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Fmt.dayLabel(session.startedAt), color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(Fmt.clock(session.startedAt), color = TextLow, fontSize = 11.sp)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${session.lines.size} baris", color = VioletSoft, fontSize = 11.sp)
            Text(" · ", color = TextLow, fontSize = 11.sp)
            Text(Fmt.duration(duration), color = TextLow, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            Text(UiStrings.s051, color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            session.lines.take(2).joinToString(" ") { it.text },
            color = TextMid,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionDetail(
    session: Session,
    active: Boolean,
    onDismiss: () -> Unit,
    onUpdated: (Session) -> Unit = {}
) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    var renameLine by remember { mutableStateOf<TranscriptLine?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = TextHigh
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(Fmt.fullStamp(session.startedAt), color = TextHigh, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                "${session.lines.size} baris · ${Fmt.duration(session.endedAt - session.startedAt)}",
                color = TextLow, fontSize = 11.5.sp
            )
            if (active) {
                Spacer(Modifier.height(6.dp))
                Text(
                    UiText.sessionActiveReadOnly,
                    color = VioletSoft, fontSize = 11.sp, lineHeight = 16.sp
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionPill(UiStrings.s256, Icons.Rounded.ContentCopy, VioletSoft) {
                    scope.launch {
                        clipboard.setClipEntry(
                            ClipEntry(ClipData.newPlainText("transcript", session.plainText))
                        )
                    }
                }
                ActionPill(UiStrings.s018, Icons.Rounded.Share, Mint) {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, UiText.transcriptSubject(Fmt.fullStamp(session.startedAt)))
                        putExtra(Intent.EXTRA_TEXT, session.plainText)
                    }
                    ctx.startActivity(Intent.createChooser(send, UiStrings.s019))
                }
                ActionPill(UiStrings.s099, Icons.Rounded.Delete, Coral, enabled = !active) {
                    scope.launch {
                        if (History.store.delete(session.id)) {
                            if (SessionBus.status.value == CaptureStatus.IDLE) SessionBus.clearLines()
                            onDismiss()
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(session.lines, key = { it.id }) { line ->
                    if (line.isSound) {
                        // Bunyi non-ucapan: tandai jelas agar tidak terbaca sebagai ucapan.
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 6.dp, top = 2.dp, bottom = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("\u266A", color = TextLow, fontSize = 11.sp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                line.text,
                                color = TextMid,
                                fontSize = (History.prefs.prefs.fontSize * 0.8f).sp,
                                fontFamily = Fonts.family(History.prefs.prefs.fontId),
                                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                UiStrings.s053,
                                color = TextLow, fontSize = 9.5.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(TextLow.copy(alpha = 0.10f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(Fmt.duration(line.offsetMs), color = TextLow, fontSize = 9.5.sp)
                        }
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(Fmt.duration(line.offsetMs), color = TextLow, fontSize = 10.5.sp)
                                line.source?.let {
                                    Spacer(Modifier.width(8.dp))
                                    Text(it.label.ifBlank { UiText.microphone }, color = Mint, fontSize = 10.sp)
                                }
                                line.speaker?.let { spk ->
                                    Spacer(Modifier.width(8.dp))
                                    SpeakerBadge(
                                        spk, line.speakerGender,
                                        if (active) null else ({ renameLine = line })
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                line.text,
                                color = TextHigh,
                                fontSize = History.prefs.prefs.fontSize.sp,
                                fontFamily = Fonts.family(History.prefs.prefs.fontId),
                                lineHeight = (History.prefs.prefs.fontSize * History.prefs.prefs.lineHeight).sp,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                    }
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }

    renameLine?.let { line ->
        SpeakerRenameDialog(
            initial = line.speaker.orEmpty(),
            genderHint = line.speakerGender,
            hasVoiceSample = line.speakerEmb != null,
            onDismiss = { renameLine = null },
            onConfirm = { name ->
                renameLine = null
                if (!active) {
                    scope.launch {
                        val updated = runCatching { SpeakerActions.applySession(session, line, name) }.getOrNull()
                        if (updated != null) onUpdated(updated)
                        else android.widget.Toast.makeText(
                            ctx, UiText.speakerRenameFailed, android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        )
    }
}

@Composable
private fun ActionPill(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tone: Color,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(11.dp))
            .background(tone.copy(alpha = 0.10f))
            .border(1.dp, tone.copy(alpha = 0.28f), RoundedCornerShape(11.dp))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tone, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = tone, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
