package id.notula.app.ui

import id.notula.app.core.UiText
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import android.os.Build
import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.notula.app.core.History
import id.notula.app.core.Session
import id.notula.app.core.TranscriptLine
import id.notula.app.stt.SpeakerActions
import id.notula.app.ui.theme.Coral
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Mint
import id.notula.app.ui.theme.Surface1
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft
import id.notula.app.util.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import id.notula.app.core.UiStrings

@Suppress("UNUSED_PARAMETER") // onBack dipertahankan: API publik dipanggil AppRoot (tab bar menangani navigasi).
@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val sessions by History.store.sessions.collectAsStateWithLifecycle()
    // Simpan id saja agar detail selalu sinkron dengan daftar sessions terbaru.
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = sessions.firstOrNull { it.id == selectedId }
    // Scope milik layar (bukan sheet): penghapusan tidak mati saat sheet ditutup.
    val deleteScope = rememberCoroutineScope()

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
            Text(UiText.sessionCount(sessions.size), color = TextLow, fontSize = 12.sp)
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
                    SessionCard(s) { selectedId = s.id }
                }
            }
        }
    }

    selected?.let { session ->
        SessionDetail(
            session = session,
            onDismiss = { selectedId = null },
            scope = deleteScope,
            onUpdated = { },
            onDelete = { id ->
                // NonCancellable: delete tetap selesai walau sheet/layar ditutup.
                deleteScope.launch {
                    val ok = withContext(Dispatchers.IO + NonCancellable) {
                        runCatching { History.store.delete(id) }.getOrDefault(false)
                    }
                    if (!ok) {
                        Toast.makeText(
                            appCtx, UiText.historyDeleteFailed, Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                selectedId = null
            }
        )
    }
}

private fun safeFontSize(v: Float): Float =
    if (v.isFinite()) v.coerceIn(10f, 40f) else 21f
private fun safeLetterSpacing(v: Float): Float =
    if (v.isFinite()) v.coerceIn(-0.5f, 2.5f) else 0f
private fun safeLineHeight(v: Float): Float =
    if (v.isFinite()) v.coerceIn(1f, 2f) else 1.35f
private fun safeFontWeight(v: Int): Int = v.coerceIn(100, 900)

private fun safeTake(text: String, max: Int): String {
    if (text.length <= max) return text
    val end = if (max > 0 && Character.isHighSurrogate(text[max - 1])) max - 1 else max
    return text.take(end)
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
            .clickable(role = Role.Button) { onClick() }
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(Fmt.dayLabel(session.startedAt), color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(Fmt.clock(session.startedAt), color = TextLow, fontSize = 11.sp)
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(UiText.lineCount(session.lines.size), color = VioletSoft, fontSize = 11.sp)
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
    onDismiss: () -> Unit,
    scope: CoroutineScope,
    onUpdated: (Session) -> Unit = {},
    onDelete: (String) -> Unit = {}
) {
    val prefs by History.prefs.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val clipboard = LocalClipboardManager.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val actionScope = rememberCoroutineScope()
    var renameLine by remember { mutableStateOf<TranscriptLine?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = TextHigh
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(Fmt.fullStamp(session.startedAt), color = TextHigh, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                UiText.lineCount(session.lines.size) +
                    " · ${Fmt.duration((session.endedAt - session.startedAt).coerceAtLeast(0))}",
                color = TextLow, fontSize = 11.5.sp
            )
            Spacer(Modifier.height(12.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                ActionPill(UiStrings.s256, Icons.Rounded.ContentCopy, VioletSoft) {
                    actionScope.launch {
                        val full = withContext(Dispatchers.Default) { session.plainText }
                        val clipped = full.length > 100_000
                        val text = if (clipped) safeTake(full, 100_000) + "\u2026" else full
                        runCatching { clipboard.setText(AnnotatedString(text)) }
                            .onSuccess {
                                if (Build.VERSION.SDK_INT < 33 || clipped) {
                                    val msg = if (clipped) UiText.copiedTruncated else UiText.copied
                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                            .onFailure {
                                Toast.makeText(appCtx, UiText.copyFailed, Toast.LENGTH_SHORT).show()
                            }
                    }
                }
                ActionPill(UiStrings.s018, Icons.Rounded.Share, Mint) {
                    actionScope.launch {
                        val full = withContext(Dispatchers.Default) { session.plainText }
                        val truncated = full.length > 100_000
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, UiText.transcriptSubject(Fmt.fullStamp(session.startedAt)))
                            // Batas aman Binder: teks sangat besar dipotong agar tidak
                            // TransactionTooLargeException (belum ada FileProvider di app).
                            putExtra(
                                Intent.EXTRA_TEXT,
                                if (truncated) safeTake(full, 100_000) + "\u2026" else full
                            )
                        }
                        runCatching { ctx.startActivity(Intent.createChooser(send, UiStrings.s019)) }
                            .onSuccess {
                                if (truncated) {
                                    Toast.makeText(
                                        appCtx,
                                        UiText.sharedTruncated,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                            .onFailure {
                                Toast.makeText(
                                    appCtx,
                                    UiText.shareFailed,
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                    }
                }
                ActionPill(UiStrings.s099, Icons.Rounded.Delete, Coral) {
                    confirmDelete = true
                }
            }
            Spacer(Modifier.height(14.dp))
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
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
                            Text(
                                "\u266A", color = TextLow, fontSize = 11.sp,
                                modifier = Modifier.clearAndSetSemantics {}
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                line.text,
                                color = TextMid,
                                fontSize = (safeFontSize(prefs.fontSize) * 0.8f).sp,
                                fontFamily = Fonts.family(prefs.fontId),
                                fontWeight = FontWeight(safeFontWeight(prefs.fontWeight)),
                                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                letterSpacing = safeLetterSpacing(prefs.letterSpacing).sp,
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
                            if (prefs.showTimestamps) {
                                Spacer(Modifier.width(6.dp))
                                Text(Fmt.duration(line.offsetMs), color = TextLow, fontSize = 9.5.sp)
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (prefs.showTimestamps) {
                                    Text(Fmt.duration(line.offsetMs), color = TextLow, fontSize = 10.5.sp)
                                }
                                line.source?.let {
                                    if (prefs.showTimestamps) Spacer(Modifier.width(8.dp))
                                    Text(
                                        it.label.ifBlank { UiText.microphone },
                                        color = Mint, fontSize = 10.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                                line.speaker?.let { spk ->
                                    Spacer(Modifier.width(8.dp))
                                    SpeakerBadge(
                                        spk, line.speakerGender,
                                        onClick = { renameLine = line },
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                line.text,
                                color = TextHigh,
                                fontSize = safeFontSize(prefs.fontSize).sp,
                                fontFamily = Fonts.family(prefs.fontId),
                                fontWeight = FontWeight(safeFontWeight(prefs.fontWeight)),
                                letterSpacing = safeLetterSpacing(prefs.letterSpacing).sp,
                                lineHeight = (safeFontSize(prefs.fontSize) * safeLineHeight(prefs.lineHeight)).sp,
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
            hasLinkedProfile = line.speakerProfileId != null,
            onDismiss = { renameLine = null },
            onConfirm = { name ->
                renameLine = null
                scope.launch {
                    val result = withContext(Dispatchers.IO + NonCancellable) {
                        runCatching {
                            SpeakerActions.applySession(session.id, line.id, name)
                        }
                    }
                    result.onSuccess { updated ->
                        if (updated != null) onUpdated(updated)
                        else Toast.makeText(
                            appCtx, UiStrings.s088, Toast.LENGTH_SHORT
                        ).show()
                    }.onFailure { e ->
                        Toast.makeText(
                            appCtx,
                            e.message ?: UiText.historySaveFailed,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(UiStrings.s099) },
            text = {
                Text(UiText.deleteSessionConfirm)
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    // Jangan sentuh SessionBus: menghapus riwayat lama tidak boleh
                    // mengosongkan transkrip yang sedang tampil di layar Live.
                    onDelete(session.id)
                }) { Text(UiStrings.s099, color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(UiStrings.s029) }
            },
            containerColor = Surface1
        )
    }
}

@Composable
private fun ActionPill(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tone: Color,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(11.dp))
            .background(tone.copy(alpha = 0.10f))
            .border(1.dp, tone.copy(alpha = 0.28f), RoundedCornerShape(11.dp))
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = tone, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, color = tone, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
