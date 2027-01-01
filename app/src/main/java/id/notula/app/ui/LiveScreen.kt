package id.notula.app.ui

import id.notula.app.core.UiText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import androidx.compose.ui.draw.alpha
import id.notula.app.BuildConfig
import id.notula.app.capture.Tracker
import id.notula.app.core.CaptureMode
import id.notula.app.core.CaptureStatus
import id.notula.app.core.Engine
import id.notula.app.core.History
import id.notula.app.core.Prefs
import id.notula.app.core.SessionBus
import id.notula.app.core.SessionGuard
import id.notula.app.core.TranscriptLine
import id.notula.app.stt.SpeakerActions
import id.notula.app.service.CaptureService
import id.notula.app.ui.theme.Amber
import id.notula.app.ui.theme.Coral
import id.notula.app.ui.theme.Ink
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
import id.notula.app.util.toImageBitmap
import kotlinx.coroutines.launch
import id.notula.app.core.UiStrings

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveScreen(
    prefs: Prefs,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLanguage: () -> Unit = {},
    onOpenApps: () -> Unit,
    onOpenFont: () -> Unit,
    onImportFile: () -> Unit,
    onDownloadModel: () -> Unit,
    onToggleOverlay: () -> Unit = {},
    overlayActive: Boolean = false,
    tuningMessage: String? = null,
    onRequestPermissions: () -> Unit = {},
    permTick: Int = 0
) {
    val ctx = LocalContext.current
    val lines by SessionBus.lines.collectAsStateWithLifecycle()
    val status by SessionBus.status.collectAsStateWithLifecycle()
    val statusText by SessionBus.statusText.collectAsStateWithLifecycle()
    val interim by SessionBus.interim.collectAsStateWithLifecycle()
    val fallbackNote by SessionBus.fallbackNote.collectAsStateWithLifecycle()
    val fileJob by id.notula.app.stt.FileJob.state.collectAsStateWithLifecycle()
    val owned by SessionGuard.owned.collectAsStateWithLifecycle()
    val legacyIssue by History.store.legacyIssue.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var confirmClear by remember { mutableStateOf(false) }
    var confirmDiscardLegacy by remember { mutableStateOf(false) }
    var renameLine by remember { mutableStateOf<TranscriptLine?>(null) }
    val scope = rememberCoroutineScope()

    val running = status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING
    // Sesi sedang dibongkar: UI tetap responsif, tapi belum boleh mulai lagi.
    val stopping = status == CaptureStatus.STOPPING
    val fileBusy = fileJob.active
    val recording = running && !fileBusy
    // Cleanup ownership survives after status becomes ERROR/IDLE while native
    // work unwinds; keep starting disabled until the guard is truly released.
    val draining = owned && !running && !stopping && !fileBusy
    val modelReady = remember(prefs.engine, prefs.localModelId) {
        prefs.engine != Engine.LOCAL || History.prefs.modelPath(Engine.LOCAL) != null
    }
    val micGranted = remember(permTick) {
        androidx.core.content.ContextCompat.checkSelfPermission(
            ctx, android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val engineReady = when {
        prefs.engine == Engine.LOCAL -> modelReady
        prefs.engine == Engine.QWEN -> id.notula.app.stt.QwenManager.isInstalled(ctx)
        prefs.engine == Engine.ANDROID -> true
        prefs.engine == Engine.CUSTOM -> prefs.customBaseUrl.isNotBlank() && prefs.keyOf(Engine.CUSTOM).isNotBlank()
        else -> prefs.keyOf(prefs.engine).isNotBlank()
    }

    LaunchedEffect(lines.size) {
        if (prefs.autoScroll && lines.isNotEmpty()) {
            listState.animateScrollToItem(lines.lastIndex)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // ---------------------------------------------------------- header
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Brush.linearGradient(listOf(Violet, Mint)))
                    .padding(1.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0xFF131020)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Waves, null, tint = VioletSoft, modifier = Modifier.size(21.dp))
                }
            }
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Notula",
                    color = TextHigh,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp
                )
                Text(
                    UiStrings.s341,
                    color = TextLow,
                    fontSize = 11.sp
                )
            }
            StatusPill(
                text = when {
                    fileBusy -> UiStrings.s168
                    status == CaptureStatus.RUNNING -> UiStrings.s177
                    status == CaptureStatus.STARTING -> UiStrings.s173
                    status == CaptureStatus.STOPPING -> UiStrings.s367
                    status == CaptureStatus.ERROR -> UiStrings.s084
                    else -> UiStrings.s278
                },
                active = recording,
                tone = when {
                    fileBusy -> VioletSoft
                    status == CaptureStatus.ERROR -> Coral
                    status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING -> Mint
                    else -> TextMid
                }
            )
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, UiStrings.s219, tint = TextMid)
            }
        }

        // ---------------------------------------------------------- controls
        Column(Modifier.padding(horizontal = 16.dp)) {
            Box(Modifier.alpha(if (running || fileBusy) 0.55f else 1f)) {
                ModeChips(
                    selected = prefs.mode,
                    enabled = true,
                    onSelect = { m ->
                        if (running || fileBusy) {
                            Toast.makeText(
                                ctx,
                                UiStrings.s105,
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            History.prefs.update { it.copy(mode = m) }
                        }
                    }
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconChip(
                    text = when (prefs.engine) {
                        Engine.LOCAL -> "Whisper"
                        Engine.QWEN -> "Qwen"
                        Engine.ANDROID -> "Android"
                        else -> UiText.engineTitle(prefs.engine)
                    },
                    icon = Icons.Rounded.AutoAwesome,
                    tone = VioletSoft,
                    onClick = onOpenSettings,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                )
                IconChip(
                    text = if (prefs.language == "auto") "Auto" else prefs.language.uppercase(),
                    icon = Icons.Rounded.GraphicEq,
                    tone = Mint,
                    onClick = onOpenLanguage,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                )
                IconChip(
                    text = "File",
                    icon = Icons.Rounded.UploadFile,
                    tone = Mint,
                    onClick = onImportFile,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                )
                IconChip(
                    text = "Overlay",
                    icon = Icons.Rounded.Subtitles,
                    tone = if (overlayActive) Mint else VioletSoft,
                    onClick = onToggleOverlay,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                )
                IconChip(
                    text = UiStrings.s099,
                    icon = Icons.Rounded.Delete,
                    tone = Coral,
                    onClick = { confirmClear = true },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---------------------------------------------------------- warnings
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!micGranted) {
                InfoBanner(
                    title = UiStrings.s121,
                    body = UiStrings.s210,
                    tone = Coral,
                    actionLabel = UiStrings.s189,
                    onAction = onRequestPermissions
                )
            }
            if (!engineReady) {
                if (prefs.engine == Engine.QWEN) {
                    val mb = id.notula.app.stt.QwenManager.installedBytes(ctx) / 1024 / 1024
                    InfoBanner(
                        title = UiStrings.s193,
                        body = if (mb > 0)
                            UiStrings.s356.format(mb)
                        else
                            UiStrings.s033,
                        tone = Amber,
                        actionLabel = UiText.openSettings,
                        onAction = onOpenSettings
                    )
                } else if (prefs.engine == Engine.LOCAL) {
                    InfoBanner(
                        title = UiStrings.s344,
                        body = UiStrings.s345,
                        tone = Amber,
                        actionLabel = UiStrings.s346,
                        onAction = onDownloadModel
                    )
                } else {
                    InfoBanner(
                        title = UiStrings.s004,
                        body = UiText.engineNeedsKey(UiText.engineTitle(prefs.engine)),
                        tone = Amber,
                        actionLabel = UiText.openSettings,
                        onAction = onOpenSettings
                    )
                }
            }
            legacyIssue?.let { issue ->
                InfoBanner(
                    title = UiText.historyRecoveryTitle,
                    body = when (issue) {
                        id.notula.app.core.SessionStore.LegacyIssue.MALFORMED -> UiText.legacyHistoryMalformed
                        id.notula.app.core.SessionStore.LegacyIssue.CLEANUP_FAILED -> UiText.legacyHistoryCleanup
                        id.notula.app.core.SessionStore.LegacyIssue.CLEANUP_FAILED_DISCARDED -> UiText.legacyHistoryCleanupDiscarded
                    },
                    tone = Amber,
                    actionLabel = UiText.discardLegacyFile,
                    onAction = { confirmDiscardLegacy = true }
                )
            }
            if (status == CaptureStatus.ERROR && statusText.isNotBlank()) {
                InfoBanner(
                    title = UiStrings.s304,
                    body = statusText,
                    tone = Coral
                )
            }
            if (fallbackNote != null) {
                InfoBanner(
                    title = UiStrings.s190,
                    body = fallbackNote ?: "",
                    tone = Amber
                )
            }
            if (tuningMessage != null) {
                InfoBanner(
                    title = UiStrings.s176,
                    body = tuningMessage,
                    tone = VioletSoft
                )
            }
            if (fileJob.active) {
                InfoBanner(
                    title = UiStrings.s363.format(fileJob.fileName),
                    body = if (fileJob.total > 0) UiStrings.s357.format(fileJob.done, fileJob.total, statusText)
                    else statusText,
                    tone = VioletSoft
                )
            }
            if (fileJob.finished && !fileJob.active) {
                InfoBanner(
                    title = UiStrings.s077,
                    body = if (fileJob.soundOnly) UiText.soundLinesSaved(lines.size)
                    else UiText.linesSaved(lines.size),
                    tone = Mint
                )
            }
            if (fileJob.error != null && !fileJob.active) {
                InfoBanner(
                    title = UiStrings.s085,
                    body = fileJob.error ?: "",
                    tone = Coral
                )
            }
            if (prefs.mode != CaptureMode.MIC && prefs.filterApps && prefs.selectedApps.isEmpty() &&
                status == CaptureStatus.IDLE
            ) {
                InfoBanner(
                    title = UiStrings.s079,
                    body = UiText.appListEmptyNote,
                    tone = Amber,
                    actionLabel = UiStrings.s227,
                    onAction = onOpenApps
                )
            }
        }

        // ---------------------------------------------------------- transcript
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(top = 12.dp)
        ) {
            if (lines.isEmpty()) {
                EmptyTranscript(
                    running = running,
                    fileBusy = fileBusy,
                    fileDone = fileJob.done,
                    fileTotal = fileJob.total,
                    mode = prefs.mode,
                    statusText = statusText,
                    onOpenApps = onOpenApps
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(lines, key = { it.id }) { line ->
                        val icon = remember(line.source?.pkg) {
                            line.source?.pkg?.takeIf { it.isNotBlank() }?.let { pkg ->
                                runCatching {
                                    ctx.packageManager.getApplicationIcon(pkg).toImageBitmap()
                                }.getOrNull()
                            }
                        }
                        TranscriptRow(
                            line = line,
                            prefs = prefs,
                            appIcon = icon,
                            onSpeakerClick = { renameLine = line }
                        )
                    }
                }
            }
        }

        // ---------------------------------------------------------- live bar
        Column(
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Ink.copy(alpha = 0.92f), Ink)
                    )
                )
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Surface1.copy(alpha = 0.92f))
                    .border(1.dp, Line.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) {
                    LiveWaveform(active = running, error = status == CaptureStatus.ERROR)
                }
                Spacer(Modifier.width(12.dp))
                LiveElapsed(running = running)
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                QuickAction("Aa", Icons.Rounded.TextFields, UiStrings.s082, onOpenFont)
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    if (fileBusy) {
                        Box(
                            Modifier
                                .size(96.dp)
                                .semantics { contentDescription = UiText.cancelTranscription }
                                .clickable(
                                    onClickLabel = UiText.cancelTranscription
                                ) { id.notula.app.stt.FileJob.cancel() },
                            contentAlignment = Alignment.Center
                        ) {
                            androidx.compose.material3.CircularProgressIndicator(
                                progress = {
                                    if (fileJob.total > 0) fileJob.done.toFloat() / fileJob.total else 0.15f
                                },
                                modifier = Modifier.size(88.dp),
                                color = VioletSoft,
                                trackColor = id.notula.app.ui.theme.Surface3,
                                strokeWidth = 3.dp
                            )
                            Text(
                                if (fileJob.total > 0) "${(fileJob.done * 100 / fileJob.total)}%"
                                else "…",
                                color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else {
                        val busy = stopping || draining
                        RecordButton(
                            recording = running,
                            busy = busy,
                            enabled = !busy && (recording || !owned)
                        ) {
                            // Saat berhenti/menunggu cleanup, tombol tidak memulai sesi baru.
                            if (running) onStop() else if (!busy && !owned) onStart()
                        }
                    }
                }
                QuickAction("Apps", Icons.Rounded.Apps, UiStrings.s011, onOpenApps)
            }

            Text(
                when {
                    interim.isNotBlank() -> interim
                    fileBusy -> UiText.transcribingFile(fileJob.done, fileJob.total)
                    stopping -> statusText.ifBlank { UiStrings.s367 }
                    draining -> UiText.waitPreviousSession
                    running && statusText.isNotBlank() -> statusText
                    running -> UiStrings.s169
                    else -> prefs.mode.tagline
                },
                color = if (interim.isNotBlank()) TextHigh else TextLow,
                fontSize = 11.5.sp,
                maxLines = 2,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 10.dp)
            )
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
                scope.launch {
                    val activeCapture = SessionBus.status.value == CaptureStatus.STARTING ||
                        SessionBus.status.value == CaptureStatus.RUNNING ||
                        SessionBus.status.value == CaptureStatus.STOPPING ||
                        SessionGuard.owned.value || id.notula.app.stt.FileJob.state.value.active
                    if (activeCapture) {
                        val changed = runCatching { SpeakerActions.applyLive(line, name) }.getOrDefault(0)
                        if (changed == 0) Toast.makeText(ctx, UiText.speakerRenameFailed, Toast.LENGTH_SHORT).show()
                    } else {
                        val sessionId = SessionBus.historySessionId.value
                        if (sessionId != null) {
                            val updated = runCatching {
                                SpeakerActions.applySessionById(sessionId, line, name)
                            }.getOrNull()
                            if (updated != null) {
                                SessionBus.setLines(updated.lines)
                            } else {
                                Toast.makeText(ctx, UiText.speakerRenameFailed, Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            val changed = runCatching { SpeakerActions.applyLive(line, name) }.getOrDefault(0)
                            if (changed == 0) Toast.makeText(ctx, UiText.speakerRenameFailed, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(UiStrings.s104) },
            text = { Text(UiStrings.s153) },
            confirmButton = {
                TextButton(onClick = {
                    if (!SessionGuard.isBusy()) scope.launch {
                        runCatching { History.store.clearAll() }
                            .onSuccess { result ->
                                if (result.databaseCleared) SessionBus.clearLines()
                                if (result.blockedByActiveSession) {
                                    Toast.makeText(ctx, UiText.historyClearBlocked, Toast.LENGTH_LONG).show()
                                } else if (!result.complete) {
                                    Toast.makeText(ctx, UiText.historyClearIncomplete, Toast.LENGTH_LONG).show()
                                }
                            }
                            .onFailure { SessionBus.fail(it.message ?: "History deletion failed") }
                    }
                    confirmClear = false
                }) { Text(UiStrings.s099, color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(UiStrings.s029) }
            },
            containerColor = Surface1
        )
    }

    if (confirmDiscardLegacy) {
        AlertDialog(
            onDismissRequest = { confirmDiscardLegacy = false },
            title = { Text(UiText.discardLegacyTitle) },
            text = { Text(UiText.discardLegacyConfirm) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscardLegacy = false
                    scope.launch {
                        val ok = runCatching { History.store.discardLegacyFile() }.getOrDefault(false)
                        if (!ok) Toast.makeText(ctx, UiText.legacyDeleteFailed, Toast.LENGTH_LONG).show()
                    }
                }) { Text(UiStrings.s099, color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDiscardLegacy = false }) { Text(UiStrings.s029) }
            },
            containerColor = Surface1
        )
    }
}

@Composable
private fun QuickAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, hint: String, onClick: () -> Unit) {
    Column(
        Modifier
            .width(64.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, hint, tint = TextMid, modifier = Modifier.size(19.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = TextLow, fontSize = 10.5.sp, maxLines = 1)
    }
}

@Composable
private fun EmptyTranscript(
    running: Boolean,
    fileBusy: Boolean,
    fileDone: Int,
    fileTotal: Int,
    mode: CaptureMode,
    statusText: String,
    onOpenApps: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .size(74.dp)
                .clip(CircleShape)
                .background(Violet.copy(alpha = 0.12f))
                .border(1.dp, Violet.copy(alpha = 0.3f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.GraphicEq, null, tint = VioletSoft, modifier = Modifier.size(32.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(
            when {
                fileBusy -> UiStrings.s171
                running -> UiStrings.s172
                else -> UiStrings.s036
            },
            color = TextHigh,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            when {
                fileBusy -> if (fileTotal > 0) UiStrings.s358.format(fileDone, fileTotal) else UiStrings.s175
                running && statusText.isNotBlank() -> statusText
                running -> when (mode) {
                    CaptureMode.MIC -> UiStrings.s048
                    CaptureMode.DEVICE -> UiStrings.s242
                    CaptureMode.DUAL -> UiStrings.s185
                }
                else -> when (mode) {
                    CaptureMode.MIC -> UiStrings.s295
                    CaptureMode.DEVICE -> UiStrings.s296
                    CaptureMode.DUAL -> UiStrings.s248
                }
            },
            color = TextMid,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center
        )

    }
}

fun languageLabel(code: String): String = when (code) {
    "auto" -> UiStrings.s212
    "id" -> "Indonesia"
    "en" -> UiStrings.s115
    "ms" -> "Melayu"
    "ar" -> UiStrings.s012
    "zh" -> UiStrings.s163
    "ja" -> UiStrings.s131
    "ko" -> UiStrings.s145
    "es" -> UiStrings.s281
    "fr" -> UiStrings.s236
    "de" -> UiStrings.s132
    "pt" -> UiStrings.s235
    "ru" -> UiStrings.s254
    "hi" -> UiStrings.s112
    "th" -> UiStrings.s303
    "vi" -> UiStrings.s330
    "tr" -> UiStrings.s314
    "nl" -> UiStrings.s031
    "it" -> UiStrings.s118
    "fil" -> UiStrings.s078
    "jv" -> UiStrings.s129
    "su" -> UiStrings.s288
    else -> code.uppercase()
}

@androidx.compose.runtime.Composable
private fun LiveWaveform(active: Boolean, error: Boolean) {
    Waveform(
        active = active,
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp),
        color = if (error) Coral else Mint
    )
}

@androidx.compose.runtime.Composable
private fun LiveElapsed(running: Boolean) {
    val elapsed by SessionBus.elapsedMs.collectAsStateWithLifecycle()
    Text(
        Fmt.duration(elapsed),
        color = if (running) TextHigh else TextLow,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.width(48.dp),
        textAlign = TextAlign.End
    )
}
