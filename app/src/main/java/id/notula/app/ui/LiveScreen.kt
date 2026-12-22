package id.notula.app.ui

import id.notula.app.core.UiText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.AutoAwesome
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import androidx.compose.ui.draw.alpha
import id.notula.app.core.CaptureMode
import id.notula.app.core.CaptureStatus
import id.notula.app.core.Engine
import id.notula.app.core.History
import id.notula.app.core.Prefs
import id.notula.app.core.SessionBus
import id.notula.app.core.TranscriptLine
import id.notula.app.stt.SpeakerActions
import id.notula.app.ui.theme.Amber
import id.notula.app.ui.theme.Coral
import id.notula.app.ui.theme.Ink
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Mint
import id.notula.app.ui.theme.Surface1
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft
import id.notula.app.util.Fmt
import id.notula.app.util.toImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import id.notula.app.core.UiStrings

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveScreen(
    prefs: Prefs,
    starting: Boolean = false,
    startingText: String = "",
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
    onRequestPermissions: () -> Unit = {},
    onRequestPermission: (String) -> Unit = { onRequestPermissions() },
    permTick: Int = 0
 ) {
    val ctx = LocalContext.current
    val appCtx = ctx.applicationContext
    val lines by SessionBus.lines.collectAsStateWithLifecycle()
    val status by SessionBus.status.collectAsStateWithLifecycle()
    val statusText by SessionBus.statusText.collectAsStateWithLifecycle()
    val interim by SessionBus.interim.collectAsStateWithLifecycle()
    val fallbackNote by SessionBus.fallbackNote.collectAsStateWithLifecycle()
    val fileJob by id.notula.app.stt.FileJob.state.collectAsStateWithLifecycle()
    val localCount by id.notula.app.core.SessionGuard.localCountFlow.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var confirmClear by remember { mutableStateOf(false) }
    var renameLine by remember { mutableStateOf<TranscriptLine?>(null) }
    val scope = rememberCoroutineScope()

    val running = status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING
    // Sesi sedang dibongkar: UI tetap responsif, tapi belum boleh mulai lagi.
    val stopping = status == CaptureStatus.STOPPING
    val fileBusy = fileJob.active
    val recording = running && !fileBusy
    // Umpan balik instan sejak tombol ditekan, sebelum service/status tiba.
    val preparing = starting && !running && !stopping && !fileBusy
    val preparingLabel = startingText.ifBlank { UiText.preparingSession }
    // Pemeriksaan model menyentuh penyimpanan (di varian Play: query SAF +
    // listFiles): jalankan di IO dan segarkan saat unduhan selesai / impor /
    // pilihan penyimpanan berubah, bukan cache remember yang basi.
    val modelProgress by id.notula.app.stt.ModelManager.progress.collectAsStateWithLifecycle()
    val qwenProgress by id.notula.app.stt.QwenManager.progress.collectAsStateWithLifecycle()
    val modelReady by produceState(
        initialValue = true,
        prefs.engine, prefs.localModelId, prefs.storageChoice, prefs.storageTreeUri,
        prefs.customModelPath, modelProgress.done, modelProgress.active,
        prefs.autoModel, prefs.bestModelId, prefs.corruptModels, prefs.rejectedModels,
        prefs.verifiedModels
    ) {
        value = withContext(Dispatchers.IO) {
            prefs.engine != Engine.LOCAL || History.prefs.modelPath(Engine.LOCAL) != null
        }
    }
    val micGranted = remember(permTick) {
        androidx.core.content.ContextCompat.checkSelfPermission(
            ctx, android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val engineReady by produceState(
        initialValue = true,
        prefs.engine, modelReady, prefs.customBaseUrl, prefs.keys,
        prefs.storageChoice, prefs.storageTreeUri, prefs.customModelPath,
        prefs.corruptModels, prefs.verifiedModels, qwenProgress.done, qwenProgress.active
    ) {
        value = withContext(Dispatchers.IO) {
            when {
                prefs.engine == Engine.LOCAL -> modelReady
                prefs.engine == Engine.QWEN -> id.notula.app.stt.QwenManager.isInstalled(ctx)
                prefs.engine == Engine.ANDROID ->
                    id.notula.app.core.EngineResolver.isAndroidOnDeviceAvailable(ctx)
                prefs.engine == Engine.CUSTOM ->
                    id.notula.app.stt.Http.isAllowedBaseUrl(prefs.customBaseUrl) &&
                        (prefs.keyOf(Engine.CUSTOM).isNotBlank() ||
                            id.notula.app.stt.Http.isLoopbackBaseUrl(prefs.customBaseUrl))
                else -> prefs.keyOf(prefs.engine).isNotBlank()
            }
        }
    }
    // Ukuran Qwen terpasang juga I/O SAF: jangan baca di badan composable.
    val qwenInstalledMb by produceState(
        initialValue = 0L,
        prefs.engine, engineReady, prefs.storageChoice, prefs.storageTreeUri,
        qwenProgress.done, qwenProgress.active, qwenProgress.downloaded
    ) {
        value = if (prefs.engine == Engine.QWEN) withContext(Dispatchers.IO) {
            id.notula.app.stt.QwenManager.installedBytes(ctx) / 1024 / 1024
        } else 0L
    }

    LaunchedEffect(lines.size, lines.lastOrNull()?.id) {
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
                    preparing -> UiStrings.s173
                    fileBusy -> UiStrings.s168
                    status == CaptureStatus.RUNNING -> UiStrings.s177
                    status == CaptureStatus.STARTING -> UiStrings.s173
                    status == CaptureStatus.STOPPING -> UiStrings.s367
                    status == CaptureStatus.ERROR -> UiStrings.s084
                    else -> UiStrings.s278
                },
                active = recording || preparing,
                tone = when {
                    fileBusy -> VioletSoft
                    status == CaptureStatus.ERROR -> Coral
                    preparing || status == CaptureStatus.RUNNING ||
                        status == CaptureStatus.STARTING -> Mint
                    else -> TextMid
                }
            )
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, UiStrings.s219, tint = TextMid)
            }
        }

        // ---------------------------------------------------------- controls
        val modeLocked = running || stopping || fileBusy || preparing || localCount > 0 ||
            id.notula.app.core.SessionGuard.isBusy()
        Column(Modifier.padding(horizontal = 16.dp)) {
            Box(Modifier.alpha(if (modeLocked) 0.55f else 1f)) {
                ModeChips(
                    selected = prefs.mode,
                    enabled = true,
                    onSelect = { m ->
                        if (modeLocked || id.notula.app.core.SessionGuard.isBusy()) {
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
                    text = if (prefs.language == "auto") UiText.autoLanguage
                        else prefs.language.uppercase(java.util.Locale.ROOT),
                    icon = Icons.Rounded.GraphicEq,
                    tone = Mint,
                    onClick = onOpenLanguage,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                )
                IconChip(
                    text = UiText.fileImportShort,
                    icon = Icons.Rounded.UploadFile,
                    tone = Mint,
                    onClick = onImportFile,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 9.dp)
                )
                IconChip(
                    text = UiText.overlayShort,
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
        Column(
            Modifier
                .heightIn(max = 180.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!micGranted) {
                InfoBanner(
                    title = UiStrings.s121,
                    body = UiStrings.s210,
                    tone = Coral,
                    actionLabel = UiStrings.s189,
                    onAction = {
                        onRequestPermission(android.Manifest.permission.RECORD_AUDIO)
                    }
                )
            }
            if (!engineReady) {
                if (prefs.engine == Engine.QWEN) {
                    val mb = qwenInstalledMb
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
                } else if (prefs.engine == Engine.ANDROID) {
                    InfoBanner(
                        title = UiText.androidUnavailableTitle,
                        body = UiText.androidUnavailable,
                        tone = Amber,
                        actionLabel = UiText.openSettings,
                        onAction = onOpenSettings
                    )
                } else if (prefs.engine == Engine.CUSTOM &&
                    !id.notula.app.stt.Http.isAllowedBaseUrl(prefs.customBaseUrl)
                ) {
                    InfoBanner(
                        title = UiText.customUrlInvalidTitle,
                        body = UiText.customUrlInvalid,
                        tone = Amber,
                        actionLabel = UiText.openSettings,
                        onAction = onOpenSettings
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
            if (fileJob.active) {
                InfoBanner(
                    title = UiStrings.s363.format(fileJob.fileName),
                    body = if (fileJob.total > 0) UiStrings.s357.format(fileJob.done, fileJob.total, statusText)
                    else statusText,
                    tone = VioletSoft
                )
            }
            if (fileJob.finished && !fileJob.active) {
                val partial = fileJob.warning
                InfoBanner(
                    title = UiStrings.s077,
                    body = partial ?: UiText.linesSaved(fileJob.savedLines),
                    tone = if (partial != null) Amber else Mint,
                    actionLabel = UiStrings.s315,
                    onAction = { id.notula.app.stt.FileJob.clear() }
                )
            }
            if (fileJob.error != null && !fileJob.active) {
                InfoBanner(
                    title = UiStrings.s085,
                    body = fileJob.error ?: "",
                    tone = Coral,
                    actionLabel = UiStrings.s315,
                    onAction = { id.notula.app.stt.FileJob.clear() }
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
                    statusText = statusText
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
                        // Ikon app: cache bersama + muat async di IO, bukan IPC
                        // PackageManager di main thread per baris.
                        val pkg = line.source?.pkg?.takeIf { it.isNotBlank() }
                        val icon by produceState<ImageBitmap?>(
                            initialValue = pkg?.let { appIconCache.get(it) },
                            pkg
                        ) {
                            value = pkg?.let { p ->
                                appIconCache.get(p) ?: withContext(Dispatchers.IO) {
                                    runCatching {
                                        ctx.applicationContext.packageManager
                                            .getApplicationIcon(p).toImageBitmap(96)
                                    }.getOrNull()?.also { appIconCache.put(p, it) }
                                }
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
                    LiveWaveform(active = recording, error = status == CaptureStatus.ERROR)
                }
                Spacer(Modifier.width(12.dp))
                LiveElapsed(running = recording)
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
                        val cancelLabel = UiText.cancelTranscription
                        Box(
                            Modifier
                                .size(96.dp)
                                .clearAndSetSemantics {
                                    contentDescription = cancelLabel
                                    role = Role.Button
                                    onClick(label = cancelLabel) {
                                        id.notula.app.stt.FileJob.cancel()
                                        true
                                    }
                                }
                                .clickable(role = Role.Button) {
                                    id.notula.app.stt.FileJob.cancel()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            androidx.compose.material3.CircularProgressIndicator(
                                progress = {
                                    if (fileJob.total > 0) (fileJob.done.toFloat() / fileJob.total).coerceIn(0f, 1f) else 0.15f
                                },
                                modifier = Modifier.size(88.dp),
                                color = VioletSoft,
                                trackColor = id.notula.app.ui.theme.Surface3,
                                strokeWidth = 3.dp
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    if (fileJob.total > 0) "${(fileJob.done * 100 / fileJob.total).coerceIn(0, 100)}%"
                                    else "…",
                                    color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                                )
                                Text("✕", color = TextLow, fontSize = 11.sp)
                            }
                        }
                    } else {
                        val localBusy = localCount > 0
                        RecordButton(
                            recording = running,
                            busy = stopping || localBusy,
                            stopping = stopping,
                            starting = preparing,
                            startingLabel = preparingLabel
                        ) {
                            // Saat berhenti/tugas model aktif, tombol menunggu.
                            if (running) onStop()
                            else if (!stopping && !localBusy && !preparing) onStart()
                        }
                    }
                }
                QuickAction(UiStrings.s011, Icons.Rounded.Apps, null, onOpenApps)
            }

            Text(
                when {
                    interim.isNotBlank() -> interim
                    fileBusy -> UiText.transcribingFile(fileJob.done, fileJob.total)
                    stopping -> statusText.ifBlank { UiStrings.s367 }
                    preparing -> preparingLabel
                    running && statusText.isNotBlank() -> statusText
                    running -> UiStrings.s169
                    else -> prefs.mode.tagline
                },
                color = if (interim.isNotBlank()) TextHigh else TextLow,
                fontSize = 11.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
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
            hasLinkedProfile = line.speakerProfileId != null,
            onDismiss = { renameLine = null },
            onConfirm = { name ->
                renameLine = null
                scope.launch {
                    val result = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                        runCatching { SpeakerActions.applyLive(line, name) }
                    }
                    result.exceptionOrNull()?.let { e ->
                        Toast.makeText(
                            ctx,
                            e.message ?: UiText.historySaveFailed,
                            Toast.LENGTH_LONG
                        ).show()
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
                    if (id.notula.app.core.SessionGuard.isBusy()) {
                        // Jangan hapus riwayat saat rekaman/FileJob aktif.
                        Toast.makeText(appCtx, UiText.stopTranscriptionToDeleteHistory, Toast.LENGTH_SHORT).show()
                    } else {
                        confirmClear = false
                        scope.launch {
                            withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
                                // Ambil token lokal secara atomik: mencegah sesi
                                // baru mulai di sela cek busy dan penghapusan.
                                val entered = withContext(Dispatchers.IO) {
                                    id.notula.app.core.SessionGuard.tryEnterLocal()
                                }
                                if (!entered) {
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(
                                            appCtx,
                                            UiText.stopTranscriptionToDeleteHistory,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                    return@withContext
                                }
                                try {
                                    val ok = History.store.clearAllSync()
                                    if (ok) {
                                        withContext(Dispatchers.Main) {
                                            SessionBus.clearLines()
                                            id.notula.app.stt.FileJob.clear()
                                        }
                                    } else {
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(
                                                appCtx,
                                                UiText.historyDeleteFailed,
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                } finally {
                                    id.notula.app.core.SessionGuard.exitLocal()
                                }
                            }
                        }
                    }
                }) { Text(UiStrings.s099, color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(UiStrings.s029) }
            },
            containerColor = Surface1
        )
    }
}

@Composable
private fun QuickAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    hint: String?,
    onClick: () -> Unit
) {
    Column(
        Modifier
            .width(64.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClickLabel = hint) { onClick() }
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, null, tint = TextMid, modifier = Modifier.size(19.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, color = TextLow, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun EmptyTranscript(
    running: Boolean,
    fileBusy: Boolean,
    fileDone: Int,
    fileTotal: Int,
    mode: CaptureMode,
    statusText: String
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
    "auto" -> UiText.autoLanguage
    "id" -> UiText.languageIndonesian
    "en" -> UiStrings.s115
    "ms" -> UiText.languageMalay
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
    "he" -> UiText.languageHebrew
    else -> code.uppercase(java.util.Locale.ROOT)
}

/** Waveform membaca amplitude di scope-nya sendiri agar recomposition tidak
 *  menjalar ke seluruh layar transkrip. */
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

/** Timer juga di-scope sendiri: dulu setiap detik seluruh LiveScreen recompose. */
@androidx.compose.runtime.Composable
private fun LiveElapsed(running: Boolean) {
    val elapsed by SessionBus.elapsedMs.collectAsStateWithLifecycle()
    Text(
        Fmt.duration(elapsed),
        color = if (running) TextHigh else TextLow,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.widthIn(min = 48.dp),
        textAlign = TextAlign.End
    )
}
