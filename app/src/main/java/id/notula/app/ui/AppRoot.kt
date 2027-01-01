package id.notula.app.ui

import id.notula.app.core.UiText
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import androidx.core.net.toUri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.notula.app.capture.Tracker
import id.notula.app.core.CaptureMode
import id.notula.app.core.CaptureStatus
import id.notula.app.core.Engine
import id.notula.app.core.EngineResolver
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.SessionBus
import id.notula.app.core.SessionGuard
import id.notula.app.service.CaptureService
import id.notula.app.overlay.OverlayService
import id.notula.app.overlay.OverlayState
import id.notula.app.stt.FileJob
import id.notula.app.stt.ModelManager
import id.notula.app.stt.QwenManager
import id.notula.app.update.UpdateChecker
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Mint
import id.notula.app.ui.theme.Surface1
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import java.io.File
import id.notula.app.core.UiStrings

private const val TAB_LIVE = 0
private const val TAB_HISTORY = 1
private const val TAB_SETTINGS = 2
private const val MAX_CUSTOM_MODEL_BYTES = 2_000_000_000L
private const val GGML_FILE_MAGIC = 0x67676d6c

@Composable
fun AppRoot(onKeepScreenOn: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val prefs by History.prefs.state.collectAsStateWithLifecycle()
    val status by SessionBus.status.collectAsStateWithLifecycle()
    val modelProgress by ModelManager.progress.collectAsStateWithLifecycle()

    var tab by remember { mutableIntStateOf(TAB_LIVE) }
    var settingsScrollRequest by remember { mutableIntStateOf(0) }
    var showApps by remember { mutableStateOf(false) }
    var showFont by remember { mutableStateOf(false) }
    var showOverlay by remember { mutableStateOf(false) }
    var pendingStart by remember { mutableStateOf(false) }
    val overlayActive by OverlayState.active.collectAsStateWithLifecycle()
    var overlayPermitted by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    var permTick by remember { mutableIntStateOf(0) }
    var lastPermRequest by remember { mutableLongStateOf(0L) }
    val fixPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permTick++ }

    fun missingPermissions(): Array<String> {
        val list = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) list += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) list += Manifest.permission.POST_NOTIFICATIONS
        return list.toTypedArray()
    }

    fun requestMissingPermissions() {
        val missing = missingPermissions()
        if (missing.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now - lastPermRequest < 1500) return
        lastPermRequest = now
        fixPermLauncher.launch(missing)
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayPermitted = Settings.canDrawOverlays(ctx)
                permTick++
                // Selama wizard pertama jalan, izin diminta dari langkah Izinnya.
                if (History.prefs.prefs.onboardingDone) requestMissingPermissions()
                if (id.notula.app.core.ModelPaths.isPublicActive()) {
                    kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                        try { id.notula.app.core.ModelPaths.migrateToPublic(ctx) } catch (_: Throwable) {}
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun toast(msg: String) {
        scope.launch { snackbar.showSnackbar(msg) }
    }

    LaunchedEffect(Unit) {
        runCatching { History.store.load() }.onFailure { toast(it.message ?: "History load failed") }
        when (History.store.legacyIssue.value) {
            id.notula.app.core.SessionStore.LegacyIssue.MALFORMED -> toast(UiText.legacyHistoryMalformed)
            id.notula.app.core.SessionStore.LegacyIssue.CLEANUP_FAILED -> toast(UiText.legacyHistoryCleanup)
            id.notula.app.core.SessionStore.LegacyIssue.CLEANUP_FAILED_DISCARDED -> toast(UiText.legacyHistoryCleanupDiscarded)
            null -> Unit
        }
        if (prefs.onboardingDone && !id.notula.app.BuildConfig.PLAY_BUILD) {
            val version = runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
            }.getOrNull() ?: "1.0"
            UpdateChecker.check(version).onSuccess { info ->
                if (info != null) toast(UiText.updateAvailable(info.version))
            }
        }
    }

    // Unduh model sesuai profil perangkat (tanpa uji kecepatan yang lama).
    LaunchedEffect(prefs.autoDownloadLocal) {
        if (!prefs.autoDownloadLocal) return@LaunchedEffect
        if (!prefs.onboardingDone) return@LaunchedEffect
        if (LocalModels.ALL.any { ModelManager.isInstalled(ctx, it.id) }) return@LaunchedEffect
        if (ModelManager.progress.value.active) return@LaunchedEffect
        if (!isUnmetered(ctx)) return@LaunchedEffect
        ModelManager.download(ctx, LocalModels.recommended(ctx).id)
    }

    LaunchedEffect(prefs.keepScreenOn, status) {
        onKeepScreenOn(prefs.keepScreenOn && status == CaptureStatus.RUNNING)
    }

    LaunchedEffect(modelProgress.done) {
        if (modelProgress.done) {
            if (modelProgress.manual) {
                History.prefs.update {
                    it.copy(
                        localModelId = modelProgress.modelId.ifBlank { it.localModelId },
                        autoModel = false
                    )
                }
                toast(UiStrings.s198)
            }
            ModelManager.clearMessage()
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            CaptureService.start(ctx, result.resultCode, data)
        } else {
            toast(UiStrings.s120)
        }
    }

    fun launchCapture() {
        if (prefs.overlayEnabled && Settings.canDrawOverlays(ctx) && !OverlayState.active.value) {
            OverlayService.start(ctx)
        }
        val needsDevice = prefs.mode != CaptureMode.MIC
        if (needsDevice && prefs.filterApps && prefs.selectedApps.isEmpty()) {
            toast(UiText.noAppsSelected)
            return
        }
        if (needsDevice) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                toast(UiStrings.s016)
                return
            }
            val mgr = ctx.getSystemService(MediaProjectionManager::class.java)
            if (mgr == null) {
                toast(UiStrings.s222)
                return
            }
            runCatching { projectionLauncher.launch(mgr.createScreenCaptureIntent()) }
                .onFailure { toast(UiText.cannotOpenCapturePermission(it.message)) }
        } else {
            CaptureService.start(ctx)
        }
    }

    fun engineReady(engine: Engine = prefs.engine): Boolean = when (engine) {
        Engine.LOCAL -> History.prefs.modelPath(Engine.LOCAL) != null
        Engine.QWEN -> QwenManager.isInstalled(ctx)
        Engine.ANDROID -> EngineResolver.isOfflineAndroidAvailable(ctx)
        Engine.CUSTOM -> prefs.customBaseUrl.isNotBlank() && prefs.keyOf(Engine.CUSTOM).isNotBlank()
        else -> prefs.keyOf(engine).isNotBlank()
    }

    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        overlayPermitted = Settings.canDrawOverlays(ctx)
        if (overlayPermitted) {
            History.prefs.update { it.copy(overlayEnabled = true) }
            OverlayService.start(ctx)
        } else {
            toast(UiStrings.s123)
        }
    }

    fun toggleOverlay() {
        if (OverlayState.active.value) {
            History.prefs.update { it.copy(overlayEnabled = false) }
            OverlayService.stop(ctx)
            return
        }
        if (Settings.canDrawOverlays(ctx)) {
            overlayPermitted = true
            History.prefs.update { it.copy(overlayEnabled = true) }
            OverlayService.start(ctx)
            if (SessionBus.status.value == CaptureStatus.IDLE) {
                pendingStart = true
            }
        } else {
            runCatching {
                overlayLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, ("package:" + ctx.packageName).toUri())
                )
            }.onFailure { toast(UiText.cannotOpenOverlayPermission(it.message)) }
        }
    }

    LaunchedEffect(Unit) {
        if (prefs.overlayEnabled && Settings.canDrawOverlays(ctx) && !OverlayState.active.value) {
            OverlayService.start(ctx)
        }
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (!prefs.onboardingDone) return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) launchCapture()
        else toast(UiStrings.s122)
    }

    fun start() {
        if (SessionGuard.isBusy()) {
            if (SessionGuard.owned.value) toast(UiText.waitPreviousSession)
            return
        }
        FileJob.clear()
        // Fallback: online → lokal → Android built-in. Hanya berhenti bila tidak ada
        // mesin yang benar-benar siap.
        val choice = EngineResolver.resolve(ctx, prefs)
        if (choice.engine == prefs.engine && !engineReady(choice.engine)) {
            tab = TAB_SETTINGS
            toast(
                when (prefs.engine) {
                    Engine.LOCAL -> UiStrings.s323
                    Engine.QWEN -> UiStrings.s322
                    Engine.ANDROID -> UiText.androidSttUnavailable
                    else -> UiText.fillApiKeyFirst(UiText.engineTitle(prefs.engine))
                }
            )
            return
        }
        choice.message?.let { toast(it) }
        if (prefs.engine == Engine.ANDROID && prefs.mode != CaptureMode.MIC) {
            toast(UiStrings.s076)
            tab = TAB_SETTINGS
            return
        }
        val toAsk = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toAsk += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            toAsk += Manifest.permission.POST_NOTIFICATIONS
        }
        if (toAsk.isEmpty()) launchCapture() else permissionLauncher.launch(toAsk.toTypedArray())
    }

    LaunchedEffect(pendingStart) {
        if (pendingStart) {
            pendingStart = false
            start()
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val name = runCatching {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull() ?: UiStrings.s336
        FileJob.start(ctx, uri, name)
        tab = TAB_LIVE
    }

    fun importAudio() {
        if (id.notula.app.core.SessionGuard.isBusy()) {
            toast(UiStrings.s365)
            return
        }
        importLauncher.launch(arrayOf("audio/*"))
    }

    val modelImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            var error: String? = null
            val ok = withContext(Dispatchers.IO) {
                val dir = File(ctx.filesDir, "models").apply { mkdirs() }
                val stamp = System.currentTimeMillis()
                val target = File(dir, "custom-$stamp.bin")
                val temp = File(dir, "custom-$stamp.tmp")
                try {
                    val input = ctx.contentResolver.openInputStream(uri)
                        ?: error(UiText.customModelInvalid)
                    input.use { source ->
                        temp.outputStream().use { out ->
                            val buf = ByteArray(1 shl 20)
                            var total = 0L
                            while (true) {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                val read = source.read(buf)
                                if (read < 0) break
                                total += read
                                if (total > MAX_CUSTOM_MODEL_BYTES) error(UiText.customModelTooLarge)
                                out.write(buf, 0, read)
                            }
                        }
                    }
                    if (temp.length() <= 5_000_000L) error(UiText.customModelTooSmall)
                    val magic = temp.inputStream().use { input ->
                        val bytes = ByteArray(4)
                        if (input.read(bytes) != 4) null
                        else (bytes[0].toInt() and 0xFF) or
                            ((bytes[1].toInt() and 0xFF) shl 8) or
                            ((bytes[2].toInt() and 0xFF) shl 16) or
                            ((bytes[3].toInt() and 0xFF) shl 24)
                    }
                    if (magic != GGML_FILE_MAGIC) error(UiText.customModelInvalid)
                    try {
                        java.nio.file.Files.move(
                            temp.toPath(), target.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                            java.nio.file.StandardCopyOption.ATOMIC_MOVE
                        )
                    } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                        java.nio.file.Files.move(
                            temp.toPath(), target.toPath(),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING
                        )
                    }
                    History.prefs.update {
                        it.copy(
                            customModelPath = target.absolutePath,
                            localModelId = "custom",
                            autoModel = false,
                            engine = Engine.LOCAL
                        )
                    }
                    true
                } catch (t: Throwable) {
                    temp.delete()
                    error = (t as? kotlinx.coroutines.CancellationException)?.let { throw it }
                        ?: t.message ?: UiText.customModelInvalid
                    false
                }
            }
            toast(if (ok) UiStrings.s195 else error ?: UiStrings.s087)
        }
    }

    fun pickCustomModel() {
        if (id.notula.app.core.SessionGuard.isBusy()) {
            toast(UiStrings.s107)
            return
        }
        modelImportLauncher.launch(arrayOf("*/*"))
    }

    Box(Modifier.fillMaxSize()) {
        if (!prefs.onboardingDone) {
            OnboardingWizard(
                prefs = prefs,
                permTick = permTick,
                onRequestPermissions = { requestMissingPermissions() },
                onOpenApps = { showApps = true },
                onPickModel = { pickCustomModel() },
                onDownloadModel = { id -> ModelManager.download(ctx, id) }
            )
        } else {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    TAB_LIVE -> LiveScreen(
                        prefs = prefs,
                        onStart = { start() },
                        onStop = { CaptureService.stop(ctx) },
                        onOpenSettings = { tab = TAB_SETTINGS },
                        onOpenLanguage = {
                            settingsScrollRequest++
                            tab = TAB_SETTINGS
                        },
                        onOpenApps = { showApps = true },
                        onOpenFont = { showFont = true },
                        onImportFile = { importAudio() },
                        onToggleOverlay = { toggleOverlay() },
                        overlayActive = overlayActive,
                        onRequestPermissions = { requestMissingPermissions() },
                        permTick = permTick,

                        onDownloadModel = {
                            ModelManager.download(ctx, prefs.localModelId)
                            tab = TAB_SETTINGS
                        }
                    )

                    TAB_HISTORY -> HistoryScreen(onBack = { tab = TAB_LIVE })

                    else -> SettingsScreen(
                        prefs = prefs,
                        scrollRequest = settingsScrollRequest,
                        onOpenFont = { showFont = true },
                        onOpenApps = { showApps = true },
                        onToggleOverlay = { toggleOverlay() },
                        onRequestPermissions = { requestMissingPermissions() },
                        onOpenOverlay = { showOverlay = true },
                        overlayActive = overlayActive,
                        overlayPermitted = overlayPermitted,
                        onPickModel = { pickCustomModel() },
                        onDownloadModel = { id -> ModelManager.download(ctx, id) },
                        onBack = { tab = TAB_LIVE }
                    )
                }
            }
            BottomNav(current = tab, onSelect = { tab = it })
        }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 84.dp, start = 16.dp, end = 16.dp)
        )

        if (showApps) {
            AppPickerSheet(prefs = prefs, onDismiss = { showApps = false })
        }
        if (showFont) {
            FontSheet(prefs = prefs, onDismiss = { showFont = false })
        }
        if (showOverlay) {
            OverlaySheet(prefs = prefs, onDismiss = { showOverlay = false })
        }
    }
}

private fun hasNetwork(context: android.content.Context): Boolean = runCatching {
    val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
}.getOrDefault(false)

private fun isUnmetered(context: android.content.Context): Boolean = runCatching {
    val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}.getOrDefault(false)

@Composable
private fun BottomNav(current: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        Triple(TAB_LIVE, UiStrings.s308, Icons.Rounded.Mic),
        Triple(TAB_HISTORY, UiStrings.s252, Icons.Rounded.History),
        Triple(TAB_SETTINGS, UiStrings.s014, Icons.Rounded.Settings)
    )
    Row(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Surface1.copy(alpha = 0.94f))
            .border(1.dp, Line.copy(alpha = 0.7f), RoundedCornerShape(20.dp))
            .padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items.forEach { (index, label, icon) ->
            val active = current == index
            Row(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(15.dp))
                    .background(if (active) Violet.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    icon, label,
                    tint = if (active) VioletSoft else TextLow,
                    modifier = Modifier.size(19.dp)
                )
                if (active) {
                    Spacer(Modifier.width(7.dp))
                    Text(label, color = TextHigh, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
