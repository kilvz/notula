package id.notula.app.ui

import id.notula.app.core.UiText
import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.os.StatFs
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.notula.app.NotulaApp
import id.notula.app.capture.Tracker
import id.notula.app.core.CaptureMode
import id.notula.app.core.CaptureStatus
import id.notula.app.core.Engine
import id.notula.app.core.EngineResolver
import id.notula.app.core.History
import id.notula.app.core.Prefs
import id.notula.app.core.LocalModels
import id.notula.app.core.SessionBus
import id.notula.app.service.CaptureService
import id.notula.app.overlay.OverlayService
import id.notula.app.overlay.OverlayState
import id.notula.app.stt.FileJob
import id.notula.app.stt.ModelManager
import id.notula.app.stt.QwenManager
import id.notula.app.update.UpdateChecker
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Surface1
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import id.notula.app.core.UiStrings

private val customModelImporting = java.util.concurrent.atomic.AtomicBoolean(false)
/** Status impor model kustom agar kartu model bisa menampilkan progres. */
internal object CustomModelImportState {
    val importing = kotlinx.coroutines.flow.MutableStateFlow(false)
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

private const val TAB_LIVE = 0
private const val TAB_HISTORY = 1
private const val TAB_SETTINGS = 2

@Composable
fun AppRoot(onKeepScreenOn: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val prefs by History.prefs.state.collectAsStateWithLifecycle()
    val status by SessionBus.status.collectAsStateWithLifecycle()
    val modelProgress by ModelManager.progress.collectAsStateWithLifecycle()
    val qwenProgress by QwenManager.progress.collectAsStateWithLifecycle()
    val speakerProgress by id.notula.app.stt.SpeakerModel.progress.collectAsStateWithLifecycle()
    val denoiseProgress by id.notula.app.stt.DenoiseModel.progress.collectAsStateWithLifecycle()
    val localCount by id.notula.app.core.SessionGuard.localCountFlow.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(TAB_LIVE) }
    var wasOnboarding by rememberSaveable { mutableStateOf(!prefs.onboardingDone) }
    var settingsScrollRequest by remember { mutableStateOf(0) }
    var showApps by rememberSaveable { mutableStateOf(false) }
    var showFont by rememberSaveable { mutableStateOf(false) }
    var showOverlay by rememberSaveable { mutableStateOf(false) }
    var pendingStart by rememberSaveable { mutableStateOf(false) }
    var pendingOverlayAutoStart by rememberSaveable { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var startNote by remember { mutableStateOf<String?>(null) }
    var lastStartAttempt by remember { mutableStateOf(0L) }
    // Setelah service meninggalkan IDLE, status STARTING/RUNNING sudah tampil.
    LaunchedEffect(status) {
        if (starting && status != CaptureStatus.IDLE) starting = false
    }
    val overlayActive by OverlayState.active.collectAsStateWithLifecycle()
    var overlayPermitted by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    var permTick by remember { mutableStateOf(0) }
    var lastPermRequest by remember { mutableStateOf(0L) }
    var networkTick by remember { mutableStateOf(0) }
    var autoErrorTick by remember { mutableStateOf(-1) }
    var lastSafToastKey by remember { mutableStateOf<String?>(null) }
    DisposableEffect(ctx) {
        val cm = runCatching {
            ctx.getSystemService(android.net.ConnectivityManager::class.java)
        }.getOrNull()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val netLock = Any()
        var lastUnmetered = isUnmetered(ctx)
        fun bumpIfChanged(now: Boolean) {
            val changed = synchronized(netLock) {
                if (lastUnmetered == now) false else { lastUnmetered = now; true }
            }
            if (changed) handler.post { networkTick++ }
        }
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(
                network: android.net.Network,
                caps: android.net.NetworkCapabilities
            ) {
                bumpIfChanged(
                    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                )
            }
            override fun onLost(network: android.net.Network) = bumpIfChanged(false)
        }
        if (cm != null) runCatching { cm.registerDefaultNetworkCallback(cb) }
        onDispose {
            handler.removeCallbacksAndMessages(null)
            if (cm != null) runCatching { cm.unregisterNetworkCallback(cb) }
        }
    }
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

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var toastJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    BackHandler(enabled = tab != TAB_LIVE) { tab = TAB_LIVE }

    fun toast(msg: String) {
        if (msg.isBlank()) return
        toastJob?.cancel()
        toastJob = scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(msg)
        }
    }

    val permSp = remember {
        ctx.applicationContext.getSharedPreferences("notula_prefs", Context.MODE_PRIVATE)
    }
    fun permFlagKey(permission: String): String = when (permission) {
        Manifest.permission.RECORD_AUDIO -> "perm_requested_mic_v1"
        Manifest.permission.POST_NOTIFICATIONS -> "perm_requested_notif_v1"
        else -> "perm_requested_" + permission.hashCode()
    }
    fun wasPermRequested(permission: String): Boolean = runCatching {
        permSp.getBoolean(permFlagKey(permission), false)
    }.getOrDefault(false)
    fun markPermRequested(perms: Collection<String>) {
        runCatching {
            val e = permSp.edit()
            perms.forEach { e.putBoolean(permFlagKey(it), true) }
            e.apply()
        }
    }
    fun isPermPermanentlyDenied(permission: String): Boolean {
        if (ContextCompat.checkSelfPermission(ctx, permission) ==
            PackageManager.PERMISSION_GRANTED
        ) return false
        val activity = ctx.findActivity() ?: return false
        return wasPermRequested(permission) &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
    }
    fun openAppSettings() {
        runCatching {
            ctx.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + ctx.packageName)
                )
            )
        }.onFailure { toast(UiText.settingsOpenFailed) }
    }
    fun launchPermissionRequest(perms: Array<String>) {
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) return
        // Tolak permanen hanya menghalangi izin itu sendiri: izin opsional
        // (POST_NOTIFICATIONS) yang ditolak permanen tidak boleh mencegah
        // dialog RECORD_AUDIO. Buka Settings hanya bila tak ada yang bisa diminta.
        val ask = missing.filterNot { isPermPermanentlyDenied(it) }
        if (ask.isEmpty()) {
            openAppSettings()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastPermRequest < 1500) return
        lastPermRequest = now
        runCatching { fixPermLauncher.launch(ask.toTypedArray()) }
            .onSuccess { markPermRequested(ask) }
            .onFailure { toast(it.message ?: UiText.permissionRequestFailed) }
    }
    fun requestPermission(permission: String) = launchPermissionRequest(arrayOf(permission))
    fun requestMissingPermissions() = launchPermissionRequest(missingPermissions())

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayPermitted = Settings.canDrawOverlays(ctx)
                permTick++
                runCatching { trimIconCache() }
                // Migrasi model ke folder publik: sekali saja per sesi (guard
                // AtomicBoolean bersama di NotulaApp, jadi tidak balapan dengan
                // migrasi saat startup), di scope komposisi yang terkelola.
                val appCtx = ctx.applicationContext
                scope.launch(Dispatchers.IO) {
                    NotulaApp.migrateToPublicOnce(appCtx)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            History.store.load()
        }
    }
    LaunchedEffect(Unit) {
        launch { ModelManager.busyEvents.collect { toast(it) } }
        launch { QwenManager.busyEvents.collect { toast(it) } }
        launch { id.notula.app.stt.DenoiseModel.busyEvents.collect { toast(it) } }
        launch { id.notula.app.stt.SpeakerModel.busyEvents.collect { toast(it) } }
    }

    LaunchedEffect(prefs.onboardingDone) {
        if (!prefs.onboardingDone) {
            wasOnboarding = true
        } else if (wasOnboarding) {
            wasOnboarding = false
            tab = TAB_LIVE
        }
    }

    // Cek update GitHub: hanya build non-Play, dan dievaluasi ulang saat
    // onboarding selesai (bukan hanya komposisi pertama).
    LaunchedEffect(prefs.onboardingDone) {
        if (id.notula.app.BuildConfig.PLAY || !prefs.onboardingDone) return@LaunchedEffect
        val version = withContext(Dispatchers.IO) {
            runCatching {
                ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
            }.getOrNull()
        } ?: "1.0"
        UpdateChecker.check(version).onSuccess { info ->
            if (info != null) toast(UiText.updateAvailable(info.version))
        }
    }

    // Unduh model sesuai profil perangkat (tanpa uji kecepatan yang lama).
    // Satu-satunya tempat auto-download: hanya untuk engine LOCAL non-custom,
    // menghormati model efektif pilihan pengguna, SAF, dan jaringan unmetered.
    LaunchedEffect(
        prefs.autoDownloadLocal, prefs.engine, prefs.localModelId,
        prefs.autoModel, prefs.bestModelId,
        prefs.storageChoice, prefs.storageTreeUri, prefs.onboardingDone,
        networkTick, localCount, modelProgress.active, qwenProgress.active,
        speakerProgress.active, denoiseProgress.active
    ) {
        if (!prefs.autoDownloadLocal) return@LaunchedEffect
        if (!prefs.onboardingDone) return@LaunchedEffect
        if (prefs.engine != Engine.LOCAL || prefs.localModelId == "custom") return@LaunchedEffect
        val effective = if (prefs.autoModel) {
            prefs.bestModelId?.takeIf { it.isNotBlank() } ?: prefs.localModelId
        } else prefs.localModelId
        if (effective == "custom") return@LaunchedEffect
        if (localCount > 0 || modelProgress.active || qwenProgress.active ||
            speakerProgress.active || denoiseProgress.active
        ) return@LaunchedEffect
        if (SystemClock.elapsedRealtime() < id.notula.app.stt.ModelManager.manualStartGuardUntil) {
            return@LaunchedEffect
        }
        // Adopsi model yang sudah ada di folder pilihan sebelum memutuskan
        // untuk mengunduh (mis. setelah reinstall atau setelah folder dipilih).
        if (id.notula.app.BuildConfig.PLAY && prefs.storageChoice == "saf") {
            val accessOk = withContext(Dispatchers.IO) {
                runCatching { id.notula.app.core.ModelPaths.adoptExistingSafModels(ctx) }
                id.notula.app.core.ModelPaths.safAccessValid(ctx)
            }
            if (!accessOk) {
                // Izin folder hilang: jangan unduh diam-diam ke internal.
                val key = prefs.storageTreeUri
                if (lastSafToastKey != key) {
                    lastSafToastKey = key
                    toast(UiStrings.s081)
                }
                return@LaunchedEffect
            } else {
                lastSafToastKey = null
            }
        }
        val targetId = withContext(Dispatchers.IO) {
            val chosen = LocalModels.byId(effective)
            if (chosen != null && ModelManager.isInstalled(ctx, chosen.id)) {
                null
            } else {
                chosen?.id ?: LocalModels.recommended(ctx).id
            }
        } ?: return@LaunchedEffect
        // Jangan mengulang tanpa henti bila unduhan otomatis model ini gagal;
        // perubahan jaringan/aktivitas tugas lain akan memicu percobaan baru.
        if (modelProgress.error != null && modelProgress.modelId == targetId &&
            autoErrorTick == networkTick
        ) {
            return@LaunchedEffect
        }
        if (!withContext(Dispatchers.IO) { isUnmetered(ctx) }) return@LaunchedEffect
        autoErrorTick = networkTick
        ModelManager.download(ctx, targetId, manual = false)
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

    fun startOverlayIfEnabled() {
        if (prefs.overlayEnabled && Settings.canDrawOverlays(ctx) && !OverlayState.active.value) {
            OverlayService.start(ctx)
        }
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            CaptureService.start(ctx, result.resultCode, data)
                .onSuccess { startOverlayIfEnabled() }
                .onFailure { toast(it.message ?: UiText.startFailed) }
        } else {
            toast(UiStrings.s120)
        }
    }

    fun launchCapture(): Boolean {
        val needsDevice = prefs.mode != CaptureMode.MIC
        if (needsDevice) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                toast(UiStrings.s016)
                return false
            }
            val mgr = ctx.getSystemService(MediaProjectionManager::class.java)
            if (mgr == null) {
                toast(UiStrings.s222)
                return false
            }
            runCatching { projectionLauncher.launch(mgr.createScreenCaptureIntent()) }
                .onFailure { toast(UiText.cannotOpenCapturePermission(it.message)) }
            return false
        } else {
            val result = CaptureService.start(ctx)
                .onSuccess { startOverlayIfEnabled() }
                .onFailure { toast(it.message ?: UiText.startFailed) }
            return result.isSuccess
        }
    }

    // I/O berkas/SAF di dalamnya: hanya panggil dari Dispatchers.IO.
    fun engineReady(engine: Engine = prefs.engine, p: Prefs = prefs): Boolean = when (engine) {
        Engine.LOCAL -> History.prefs.modelPath(Engine.LOCAL) != null
        Engine.QWEN -> QwenManager.isInstalled(ctx)
        Engine.ANDROID -> id.notula.app.core.EngineResolver.isAndroidOnDeviceAvailable(ctx)
        Engine.CUSTOM ->
            id.notula.app.stt.Http.isAllowedBaseUrl(p.customBaseUrl) &&
                (p.keyOf(Engine.CUSTOM).isNotBlank() ||
                    id.notula.app.stt.Http.isLoopbackBaseUrl(p.customBaseUrl))
        else -> p.keyOf(engine).isNotBlank()
    }

    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        overlayPermitted = Settings.canDrawOverlays(ctx)
        val autoStart = pendingOverlayAutoStart
        pendingOverlayAutoStart = false
        if (overlayPermitted) {
            History.prefs.update { it.copy(overlayEnabled = true) }
            OverlayService.start(ctx)
            if (autoStart && SessionBus.status.value == CaptureStatus.IDLE) {
                pendingStart = true
            }
        } else {
            toast(UiStrings.s123)
        }
    }

    // autoStart=true hanya dari layar Live (tombol overlay = mulai merekam).
    // Dari Settings, menyalakan overlay tidak boleh ikut memulai rekaman.
    fun toggleOverlay(autoStart: Boolean = false) {
        val permitted = Settings.canDrawOverlays(ctx)
        if (OverlayState.active.value || (prefs.overlayEnabled && permitted)) {
            pendingOverlayAutoStart = false
            History.prefs.update { it.copy(overlayEnabled = false) }
            OverlayService.stop(ctx)
            return
        }
        if (permitted) {
            overlayPermitted = true
            History.prefs.update { it.copy(overlayEnabled = true) }
            OverlayService.start(ctx)
            if (autoStart && SessionBus.status.value == CaptureStatus.IDLE) {
                pendingStart = true
            }
        } else {
            pendingOverlayAutoStart = autoStart
            runCatching {
                overlayLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName))
                )
            }.onFailure { toast(UiText.cannotOpenOverlayPermission(it.message)) }
        }
    }

    LaunchedEffect(Unit) {
        if (prefs.overlayEnabled && Settings.canDrawOverlays(ctx) && !OverlayState.active.value) {
            OverlayService.start(ctx)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        permTick++
        // Bila hanya POST_NOTIFICATIONS yang diminta, grants tidak memuat
        // RECORD_AUDIO; cek izin sebenarnya, jangan peta hasil request.
        val micOk = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (micOk) {
            FileJob.clear()
            launchCapture()
        }
        else if (isPermPermanentlyDenied(Manifest.permission.RECORD_AUDIO)) {
            toast(UiText.permissionOpenSettings)
            openAppSettings()
        } else toast(UiStrings.s122)
    }

    fun start() {
        val now = SystemClock.elapsedRealtime()
        if (starting || now - lastStartAttempt < 1500L) return
        lastStartAttempt = now
        if (customModelImporting.get()) {
            toast(UiText.busyWaiting)
            return
        }
        if (FileJob.state.value.active) {
            toast(UiText.stopTranscriptionToRecord)
            return
        }
        if (id.notula.app.core.SessionGuard.isBusy()) {
            toast(UiText.modelTaskBusy)
            return
        }
        starting = true
        scope.launch {
            var handedOff = false
            try {
                // retryKeysIfNeeded menyentuh Keystore (IPC): lakukan di IO dan
                // ambil snapshot SETELAH pemulihan agar kunci tidak terbaca basi.
                val (prefsSnapshot, choice, ready) = withContext(Dispatchers.IO) {
                    runCatching { History.prefs.retryKeysIfNeeded() }
                    val snap = History.prefs.prefs
                    val resolved = EngineResolver.resolve(ctx, snap)
                    Triple(snap, resolved, engineReady(resolved.engine, snap))
                }
                if (!ready) {
                    tab = TAB_SETTINGS
                    val localOrQwen = prefsSnapshot.engine == Engine.LOCAL ||
                        prefsSnapshot.engine == Engine.QWEN
                    val missingStorageAccess = localOrQwen && !id.notula.app.BuildConfig.PLAY &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                        !id.notula.app.core.ModelPaths.hasPublicAccess()
                    if (missingStorageAccess) {
                        // Arahkan ke Settings; jangan paksa keluar aplikasi saat
                        // model memang belum diunduh / izin sengaja ditolak.
                        toast(UiText.storageAccessNeeded)
                    } else toast(
                        choice.message ?: when (choice.engine) {
                            Engine.LOCAL -> UiStrings.s323
                            Engine.QWEN -> UiStrings.s322
                            Engine.ANDROID -> UiText.androidUnavailable
                            Engine.CUSTOM -> {
                                if (!id.notula.app.stt.Http.isAllowedBaseUrl(
                                        prefsSnapshot.customBaseUrl
                                    )
                                ) UiText.customUrlInvalid
                                else UiText.fillApiKeyFirst(UiText.engineTitle(Engine.CUSTOM))
                            }
                            else -> UiText.fillApiKeyFirst(
                                UiText.engineTitle(choice.engine)
                            )
                        }
                    )
                    return@launch
                }
                choice.message?.let { toast(it) }
                // Mesin hasil fallback juga bisa ANDROID (bukan hanya pilihan
                // pengguna); mode audio perangkat tidak didukung mesin itu.
                if (choice.engine == Engine.ANDROID && prefsSnapshot.mode != CaptureMode.MIC) {
                    toast(UiStrings.s076)
                    tab = TAB_SETTINGS
                    return@launch
                }
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) !=
                        PackageManager.PERMISSION_GRANTED &&
                    isPermPermanentlyDenied(Manifest.permission.RECORD_AUDIO)
                ) {
                    toast(UiText.permissionOpenSettings)
                    openAppSettings()
                    return@launch
                }
                val toAsk = mutableListOf<String>()
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    toAsk += Manifest.permission.RECORD_AUDIO
                }
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                    !isPermPermanentlyDenied(Manifest.permission.POST_NOTIFICATIONS)
                ) {
                    toAsk += Manifest.permission.POST_NOTIFICATIONS
                }
                if (toAsk.isEmpty()) {
                    // Sesi lama masih membersihkan model native (mis. setelah
                    // panggilan telepon): tunggu di sini, jangan tampilkan error.
                    var waited = 0L
                    if (id.notula.app.service.CaptureService.isNativeCleanupActive()) {
                        startNote = UiText.waitPreviousModel
                    }
                    while (id.notula.app.service.CaptureService.isNativeCleanupActive()) {
                        if (waited >= 20_000L) {
                            startNote = null
                            toast(UiText.modelReleasing)
                            return@launch
                        }
                        delay(50)
                        waited += 50
                    }
                    startNote = null
                    FileJob.clear()
                    handedOff = launchCapture()
                } else {
                    runCatching { permissionLauncher.launch(toAsk.toTypedArray()) }
                        .onSuccess { markPermRequested(toAsk) }
                        .onFailure { toast(it.message ?: UiText.permissionRequestFailed) }
                }
            } finally {
                startNote = null
                if (handedOff) {
                    // Jangan hilangkan pesan "memulai…" sebelum status service
                    // tiba; timeout mencegah tombol terkunci bila service gagal.
                    scope.launch {
                        delay(3500)
                        if (starting) starting = false
                    }
                } else {
                    starting = false
                }
            }
        }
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
        scope.launch {
            val name = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.query(
                        uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                        null, null, null
                    )?.use { c ->
                        val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
                    }
                }.getOrNull()
            } ?: UiStrings.s336
            if (id.notula.app.core.SessionGuard.isBusy()) {
                toast(UiStrings.s365)
                return@launch
            }
            if (customModelImporting.get()) {
                toast(UiText.busyWaiting)
                return@launch
            }
            FileJob.start(ctx.applicationContext, uri, name)
            tab = TAB_LIVE
        }
    }

    fun importAudio() {
        if (customModelImporting.get()) {
            toast(UiText.busyWaiting)
            return
        }
        if (id.notula.app.core.SessionGuard.isBusy()) {
            toast(UiStrings.s365)
            return
        }
        runCatching { importLauncher.launch(arrayOf("audio/*")) }
            .onFailure {
                toast(UiText.filePickerOpenFailed(it.message))
            }
    }


    val modelImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (id.notula.app.core.SessionGuard.isBusy()) {
            toast(UiStrings.s108)
            return@rememberLauncherForActivityResult
        }
        if (!customModelImporting.compareAndSet(false, true)) {
            toast(UiText.busyWaiting)
            return@rememberLauncherForActivityResult
        }
        if (!id.notula.app.core.SessionGuard.tryEnterLocal()) {
            customModelImporting.set(false)
            toast(UiStrings.s108)
            return@rememberLauncherForActivityResult
        }
        CustomModelImportState.importing.value = true
        val appCtx = ctx.applicationContext
        // Proses-level appScope: rotasi/destruksi UI tidak membatalkan atau
        // mereset flag impor saat salinan NonCancellable masih berjalan.
        NotulaApp.appScope.launch {
            val result = withContext(Dispatchers.IO) {
                withContext(NonCancellable) {
                    try {
                    runCatching {
                        // Simpan model kustom di penyimpanan internal privat:
                        // path bersama (/sdcard) bisa diubah aplikasi lain dan
                        // dipakai langsung oleh engine tanpa verifikasi hash.
                        val dir = id.notula.app.core.ModelPaths.internalRoot(appCtx)
                        if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
                            error(UiText.saveModelFailed)
                        }
                        val stamp = System.currentTimeMillis()
                        val tmp = File(dir, "custom-$stamp.bin.tmp")
                        val target = File(dir, "custom-$stamp.bin")
                        var committed = false
                        try {
                            val sourceSize = runCatching {
                                appCtx.contentResolver.query(
                                    uri,
                                    arrayOf(android.provider.OpenableColumns.SIZE),
                                    null, null, null
                                )?.use { c ->
                                    val idx = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                                    if (idx >= 0 && c.moveToFirst() && !c.isNull(idx)) c.getLong(idx) else -1L
                                } ?: -1L
                            }.getOrDefault(-1L)
                            val free = runCatching { StatFs(dir.absolutePath).availableBytes }
                                .getOrElse {
                                    error(
                                        UiText.cannotCheckFreeStorage
                                    )
                                }
                            val reserve = 64L * 1024L * 1024L
                            val maxBytes = minOf(4L * 1024L * 1024L * 1024L, free - reserve)
                            if (free <= reserve + 1_000_000L ||
                                (sourceSize > 0 && sourceSize > maxBytes)
                            ) {
                                error(
                                    UiText.notEnoughStorageForModel
                                )
                            }
                            val input = appCtx.contentResolver.openInputStream(uri)
                                ?: error(UiStrings.s087)
                            input.use { stream ->
                                // Baca 4 byte pertama dulu: tolak file non-model
                                // sebelum menyalin seluruh isinya. Batasi 0-byte read.
                                val header = ByteArray(4)
                                var got = 0
                                var zeroReads = 0
                                while (got < 4) {
                                    val n = stream.read(header, got, 4 - got)
                                    if (n < 0) break
                                    if (n == 0) {
                                        if (++zeroReads >= 100) error(UiStrings.s087)
                                    } else {
                                        zeroReads = 0
                                        got += n
                                    }
                                }
                                val magic = if (got == 4) String(header, Charsets.US_ASCII) else ""
                                if (magic !in setOf("GGUF", "ggml", "lmgg", "ggjt", "tjgg",
                                        "ggmf", "fmgg")) {
                                    error(
                                        UiText.notGgmlModel
                                    )
                                }
                                tmp.outputStream().use { out ->
                                    out.write(header)
                                    val buf = ByteArray(256 * 1024)
                                    var total = 4L
                                    var zeroReads2 = 0
                                    while (true) {
                                        val n = stream.read(buf)
                                        if (n < 0) break
                                        if (n == 0) {
                                            if (++zeroReads2 >= 100) error(UiStrings.s087)
                                            continue
                                        }
                                        zeroReads2 = 0
                                        total += n
                                        if (total > maxBytes) {
                                            error(
                                                UiText.modelTooLargeImport
                                            )
                                        }
                                        out.write(buf, 0, n)
                                    }
                                    out.flush()
                                    runCatching { out.fd.sync() }
                                }
                            }
                            if (tmp.length() < 1_000_000) error(UiStrings.s045)
                            if (!tmp.renameTo(target)) error(UiStrings.s087)
                            committed = true
                            // Perbarui prefs DULU; berkas lama baru dihapus bila
                            // prefs benar-benar tersimpan (tidak ada data loss).
                            val saved = History.prefs.updateChecked {
                                it.copy(
                                    customModelPath = target.absolutePath,
                                    localModelId = "custom",
                                    autoModel = false,
                                    engine = Engine.LOCAL
                                )
                            }
                            if (!saved) {
                                runCatching { target.delete() }
                                committed = false
                                error(UiText.saveModelFailed)
                            }
                            // Bersihkan model kustom lama di SEMUA root kandidat
                            // (termasuk setelah pengguna mengganti lokasi simpan).
                            val targetCanonical = runCatching { target.canonicalFile }
                                .getOrDefault(target)
                            val roots = (id.notula.app.core.ModelPaths.candidates(appCtx) +
                                dir).mapNotNull { root ->
                                runCatching { root.canonicalFile }.getOrNull()
                            }.distinctBy { it.path }
                            roots.forEach { root ->
                                root.listFiles()?.forEach { old ->
                                    val oldCanonical = runCatching { old.canonicalFile }
                                        .getOrDefault(old)
                                    if (oldCanonical != targetCanonical &&
                                        old.name.startsWith("custom-") &&
                                        (old.name.endsWith(".bin") ||
                                            old.name.endsWith(".bin.tmp"))
                                    ) {
                                        runCatching { old.delete() }
                                    }
                                }
                            }
                        } catch (t: Throwable) {
                            runCatching { tmp.delete() }
                            if (!committed) runCatching { target.delete() }
                            throw t
                        }
                    }
                    } finally {
                        id.notula.app.core.SessionGuard.exitLocal()
                        customModelImporting.set(false)
                        CustomModelImportState.importing.value = false
                    }
                }
            }
            withContext(Dispatchers.Main) {
                val msg = result.fold(
                    onSuccess = { UiStrings.s195 },
                    onFailure = { t ->
                        t.message?.takeIf { it.isNotBlank() } ?: UiStrings.s087
                    }
                )
                runCatching {
                    android.widget.Toast.makeText(
                        appCtx, msg, android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    fun pickCustomModel() {
        if (id.notula.app.core.SessionGuard.isBusy() || customModelImporting.get()) {
            toast(UiStrings.s107)
            return
        }
        runCatching { modelImportLauncher.launch(arrayOf("*/*")) }
            .onFailure {
                toast(UiText.filePickerOpenFailed(it.message))
            }
    }

    Box(Modifier.fillMaxSize()) {
        if (!prefs.onboardingDone) {
            OnboardingWizard(
                prefs = prefs,
                permTick = permTick,
                onRequestPermissions = { requestMissingPermissions() },
                onRequestPermission = { perm -> requestPermission(perm) },
                onOpenApps = { showApps = true },
                onPickModel = { pickCustomModel() },
                onDownloadModel = { modelId ->
                    if (id.notula.app.core.SessionGuard.isBusy() ||
                        customModelImporting.get()
                    ) toast(UiText.busyWaiting)
                    else ModelManager.download(
                        ctx.applicationContext, modelId, manual = true
                    )
                }
            )
        } else {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    TAB_LIVE -> LiveScreen(
                        prefs = prefs,
                        starting = starting,
                        startingText = startNote ?: "",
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
                        onToggleOverlay = { toggleOverlay(autoStart = true) },
                        overlayActive = overlayActive,
                        onRequestPermissions = { requestMissingPermissions() },
                        onRequestPermission = { perm -> requestPermission(perm) },
                        permTick = permTick,

                        onDownloadModel = {
                            if (id.notula.app.core.SessionGuard.isBusy() ||
                                customModelImporting.get()
                            ) {
                                toast(UiStrings.s366)
                            } else {
                                scope.launch {
                                    val modelId = withContext(Dispatchers.IO) {
                                        val effective = if (prefs.autoModel) {
                                            prefs.bestModelId?.takeIf { it.isNotBlank() }
                                                ?: prefs.localModelId
                                        } else prefs.localModelId
                                        if (LocalModels.byId(effective) != null) {
                                            effective
                                        } else {
                                            LocalModels.recommended(ctx).id
                                        }
                                    }
                                    if (id.notula.app.core.SessionGuard.isBusy() ||
                                        customModelImporting.get()
                                    ) {
                                        toast(UiText.busyWaiting)
                                    } else {
                                        ModelManager.download(
                                            ctx.applicationContext, modelId, manual = true
                                        )
                                        tab = TAB_SETTINGS
                                    }
                                }
                            }
                        }
                    )

                    TAB_HISTORY -> HistoryScreen(onBack = { tab = TAB_LIVE })

                    else -> SettingsScreen(
                        prefs = prefs,
                        scrollRequest = settingsScrollRequest,
                        onScrollHandled = { settingsScrollRequest = 0 },
                        onOpenFont = { showFont = true },
                        onOpenApps = { showApps = true },
                        onToggleOverlay = { toggleOverlay() },
                        onRequestPermissions = { requestMissingPermissions() },
                        onRequestPermission = { perm -> requestPermission(perm) },
                        permTick = permTick,
                        onOpenOverlay = { showOverlay = true },
                        overlayActive = overlayActive,
                        onPickModel = { pickCustomModel() },
                        onDownloadModel = { modelId ->
                            if (id.notula.app.core.SessionGuard.isBusy() ||
                                customModelImporting.get()
                            ) toast(UiText.busyWaiting)
                            else ModelManager.download(
                                ctx.applicationContext, modelId, manual = true
                            )
                        },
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
                .padding(
                    bottom = if (prefs.onboardingDone) 84.dp else 16.dp,
                    start = 16.dp, end = 16.dp
                )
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

private fun isUnmetered(context: android.content.Context): Boolean = runCatching {
    val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return false
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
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
            .selectableGroup()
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
                    .selectable(selected = active, role = Role.Tab) { onSelect(index) }
                    .heightIn(min = 48.dp)
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    icon, if (active) null else label,
                    tint = if (active) VioletSoft else TextLow,
                    modifier = Modifier.size(19.dp)
                )
                if (active) {
                    Spacer(Modifier.width(7.dp))
                    Text(
                        label, color = TextHigh, fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
