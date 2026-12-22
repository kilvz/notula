package id.notula.app.ui

import id.notula.app.core.UiText
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import android.provider.Settings as AndroidSettings
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowOutward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.notula.app.capture.Tracker
import id.notula.app.capture.UsageTracker
import id.notula.app.core.CaptureMode
import id.notula.app.core.Changelog
import android.widget.Toast
import id.notula.app.BuildConfig
import id.notula.app.NotulaApp
import id.notula.app.update.UpdateChecker
import id.notula.app.update.UpdateState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt
import id.notula.app.core.DeviceDetect
import id.notula.app.core.Diagnostics
import id.notula.app.util.Fmt
import id.notula.app.core.Engine
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.MemoryGuard
import id.notula.app.core.Prefs
import id.notula.app.core.SessionBus
import id.notula.app.core.ModelPaths
import id.notula.app.stt.DenoiseModel
import id.notula.app.stt.SpeakerModel
import id.notula.app.ui.theme.Amber
import id.notula.app.ui.theme.Coral
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Mint
import id.notula.app.ui.theme.Surface1
import id.notula.app.ui.theme.Surface2
import id.notula.app.ui.theme.Surface3
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft
import id.notula.app.core.UiStrings

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
    prefs: Prefs,
    onOpenFont: () -> Unit,
    onOpenApps: () -> Unit,
    onPickModel: () -> Unit,
    onDownloadModel: (String) -> Unit,
    onBack: () -> Unit,
    scrollRequest: Int = 0,
    onScrollHandled: () -> Unit = {},
    onToggleOverlay: () -> Unit = {},
    onOpenOverlay: () -> Unit = {},
    overlayActive: Boolean = false,
    onRequestPermissions: () -> Unit = {},
    onRequestPermission: (String) -> Unit = { onRequestPermissions() },
    permTick: Int = 0
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmReset by rememberSaveable { mutableStateOf(false) }
    var showModelPicker by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    var customUrlDraft by rememberSaveable(prefs.engine) {
        mutableStateOf(if (prefs.engine == Engine.CUSTOM) prefs.customBaseUrl else "")
    }
    var customUrlFocused by remember { mutableStateOf(false) }
    var suppressUrlCommit by remember { mutableStateOf(false) }
    var urlCommitJob by remember { mutableStateOf<Job?>(null) }
    var modelPickerBusy by remember { mutableStateOf(false) }
    val appCtx = remember(ctx) { ctx.applicationContext }
    LaunchedEffect(prefs.engine, prefs.customBaseUrl) {
        if (!customUrlFocused && !modelPickerBusy &&
            prefs.customBaseUrl != customUrlDraft
        ) {
            customUrlDraft = prefs.customBaseUrl
        }
    }
    LaunchedEffect(prefs.engine) { showModelPicker = false }
    var showSpeakers by rememberSaveable { mutableStateOf(false) }
    var showLicenses by rememberSaveable { mutableStateOf(false) }
    var enginesExpanded by rememberSaveable { mutableStateOf(false) }
    var switchJob by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(Unit) { onDispose { switchJob?.cancel() } }
    var appVer by remember { mutableStateOf("—") }
    LaunchedEffect(Unit) { appVer = withContext(Dispatchers.IO) { appVersion(ctx) } }
    var diagRev by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var diagReport by remember { mutableStateOf<Diagnostics.Report?>(null) }
    LaunchedEffect(diagRev, prefs.uiLanguage) {
        diagReport = withContext(Dispatchers.IO) { Diagnostics.collect(ctx) }
    }
    val speakerProgress by SpeakerModel.progress.collectAsStateWithLifecycle()
    val denoiseProgress by DenoiseModel.progress.collectAsStateWithLifecycle()
    val voiceCount by History.voices.profiles.collectAsStateWithLifecycle()

    // Status izin (storage/tracker/dll.) disegarkan tiap kembali ke layar ini,
    // mis. setelah memberi izin di Pengaturan sistem.
    var permRev by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permRev++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val overlayOk = remember(permRev, permTick) { AndroidSettings.canDrawOverlays(ctx) }

    suspend fun joinJob(job: Job?) {
        if (job == null) return
        try {
            job.join()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }
    suspend fun applyCustomBaseUrlNow(
        draftRaw: String,
        editGen: Long = apiKeyEditGeneration(Engine.CUSTOM)
    ): Triple<Boolean, Boolean, Boolean> {
        val draft = draftRaw.trim { it == ' ' }
        // Setelah URL mulai dipersist, jangan biarkan pembatalan komposisi
        // melewati pembersihan/pengikatan ulang draf key.
        return withContext(NonCancellable) {
            val originWillChange = customUrlOrigin(History.prefs.prefs.customBaseUrl) !=
                customUrlOrigin(draft)
            if (originWillChange) markOriginChangeInFlight(Engine.CUSTOM)
            val (ok, cleared) = commitCustomBaseUrl(Engine.CUSTOM, draft)
            var keyOk = true
            if (ok && cleared) {
                val needFlush = withContext(Dispatchers.Main.immediate) {
                    if (apiKeyEditGeneration(Engine.CUSTOM) == editGen) {
                        clearApiKeyDraftSync(Engine.CUSTOM)
                        false
                    } else {
                        // Pengguna mengetik key baru saat origin berubah: draf
                        // itu untuk origin baru; ikat ulang lalu simpan.
                        rebindApiKeyDraftEpoch(Engine.CUSTOM)
                        true
                    }
                }
                if (needFlush) {
                    keyOk = withContext(Dispatchers.IO) {
                        runCatching { flushApiKey(Engine.CUSTOM) }.getOrDefault(false)
                    }
                }
            } else if (originWillChange) {
                // URL gagal/tidak berubah: pulihkan epoch draf agar tidak basi.
                withContext(Dispatchers.Main.immediate) {
                    rebindApiKeyDraftEpoch(Engine.CUSTOM)
                }
            }
            Triple(ok, ok && cleared, keyOk)
        }
    }
    fun scheduleUrlCommit(useAppScope: Boolean = false, force: Boolean = false) {
        if (prefs.engine != Engine.CUSTOM) return
        if (!force && suppressUrlCommit) return
        val draft = customUrlDraft.trim { it == ' ' }
        if (customBaseUrlError(draft) != null) return
        val launchScope = if (useAppScope) NotulaApp.appScope else scope
        val prev = urlCommitJob
        if (prev == null && draft == History.prefs.prefs.customBaseUrl) return
        // Diambil saat dijadwalkan: ketikan key selama menunggu prev/IO
        // terdeteksi sebagai draf baru yang harus diikat ke origin baru.
        val editGenAtSchedule = apiKeyEditGeneration(Engine.CUSTOM)
        urlCommitJob = launchScope.launch {
            joinJob(prev)
            // Draft bisa saja dikembalikan ke URL tersimpan selama prev antre.
            if (draft == History.prefs.prefs.customBaseUrl) return@launch
            val (ok, _, keyOk) = applyCustomBaseUrlNow(draft, editGenAtSchedule)
            if (!ok || !keyOk) withContext(Dispatchers.Main) {
                Toast.makeText(
                    appCtx,
                    if (!ok) UiText.saveModelFailed else UiText.couldNotStoreApiKey,
                    if (!ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                ).show()
            }
        }
    }
    DisposableEffect(prefs.engine, lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && prefs.engine == Engine.CUSTOM) {
                scheduleUrlCommit(useAppScope = true, force = true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            if (prefs.engine == Engine.CUSTOM) {
                scheduleUrlCommit(useAppScope = true, force = true)
            }
        }
    }
    val usageOk by produceState(
        initialValue = false, permRev, permTick
    ) {
        value = withContext(Dispatchers.IO) {
            UsageTracker.hasAccess(ctx, allowNudge = false)
        }
    }

    // Cek terpasang = I/O disk/SAF: di IO, hanya ulang saat model/status
    // unduhan/lokasi penyimpanan berubah (bukan tiap recomposition/progres).
    val denoiseInstalledState by produceState<Boolean?>(
        initialValue = null,
        prefs.denoiseModel, denoiseProgress.done, prefs.storageChoice, prefs.storageTreeUri, permRev, permTick
    ) {
        value = null
        value = withContext(Dispatchers.IO) { DenoiseModel.installed(ctx, prefs.denoiseModel) }
    }
    val speakerInstalledState by produceState<Boolean?>(
        initialValue = null,
        speakerProgress.done, prefs.storageChoice, prefs.storageTreeUri, permRev, permTick
    ) {
        value = null
        value = withContext(Dispatchers.IO) { SpeakerModel.installed(ctx) }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(scrollRequest) {
        // 0 header, 1 mesin, 2 konfigurasi mesin, 3 bahasa aplikasi, 4 bahasa audio
        if (scrollRequest > 0) {
            runCatching { listState.animateScrollToItem(4) }
            onScrollHandled()
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(UiStrings.s219, color = TextHigh, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
        }

        // ------------------------------------------------------ engine
        item {
            SectionCard(
                title = UiStrings.s184,
                subtitle = UiStrings.s159
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (enginesExpanded) UiStrings.s272 else UiStrings.s180,
                        color = TextLow, fontSize = 11.sp
                    )
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(role = Role.Button) { enginesExpanded = !enginesExpanded }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (enginesExpanded) UiStrings.s316 else UiStrings.s091,
                            color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                val allEngines = Engine.entries.filter { it != Engine.QWEN }
                val visibleEngines = if (enginesExpanded) allEngines else allEngines.filter { engine ->
                    engine == prefs.engine || (engine == Engine.LOCAL && prefs.engine == Engine.QWEN)
                }
                Column(Modifier.selectableGroup()) {
                visibleEngines.forEach { engine ->
                    EngineRow(
                        engine = engine,
                        prefs = prefs,
                        selected = prefs.engine == engine ||
                            (engine == Engine.LOCAL && prefs.engine == Engine.QWEN),
                        onSelect = {
                            if (!enginesExpanded) {
                                enginesExpanded = true
                            } else if (id.notula.app.core.SessionGuard.isBusy()) {
                                Toast.makeText(ctx, UiStrings.s108, Toast.LENGTH_SHORT).show()
                            } else if (engine == Engine.LOCAL) {
                                enginesExpanded = false
                                // Qwen3-ASR/LOCAL yang sudah aktif: tap baris hanya
                                // menutup dropdown, jangan reset model/engine.
                                if (prefs.engine != Engine.LOCAL && prefs.engine != Engine.QWEN) {
                                    switchJob?.cancel()
                                    val currentEngine = prefs.engine
                                    val current = prefs.localModelId
                                    val customPath = prefs.customModelPath
                                    switchJob = scope.launch {
                                        val customOk = current == "custom" && customPath != null &&
                                            withContext(Dispatchers.IO) {
                                                java.io.File(customPath).let { it.isFile && it.length() > 0L }
                                            }
                                        val fallback = if (customOk) "custom" else withContext(Dispatchers.IO) {
                                            if (LocalModels.isInstalled(ctx, current)) current else {
                                                val rec = LocalModels.recommended(ctx).id
                                                if (LocalModels.isInstalled(ctx, rec)) rec
                                                else LocalModels.ALL.firstOrNull {
                                                    LocalModels.isInstalled(ctx, it.id)
                                                }?.id ?: current
                                            }
                                        }
                                        if (!id.notula.app.core.SessionGuard.isBusy()) {
                                            History.prefs.update {
                                                if (it.engine != currentEngine ||
                                                    it.localModelId != current ||
                                                    it.customModelPath != customPath
                                                ) it
                                                else it.copy(engine = Engine.LOCAL, localModelId = fallback)
                                            }
                                        } else {
                                            Toast.makeText(ctx, UiStrings.s108, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            } else {
                                switchJob?.cancel()
                                History.prefs.update { it.copy(engine = engine) }
                                enginesExpanded = false
                            }
                        }
                    )
                }
                }
            }
        }

        // ------------------------------------------------------ engine config
        item {
            val engine = prefs.engine
            if (engine == Engine.LOCAL || engine == Engine.QWEN) {
                LocalModelsCard(
                    prefs = prefs,
                    onDownloadModel = onDownloadModel,
                    onPickModel = onPickModel
                )
            } else if (engine != Engine.ANDROID) {
                SectionCard(
                    title = UiText.engineConfigTitle(UiText.engineTitle(engine)),
                    subtitle = when {
                        engine == Engine.GROQ ->
                            UiStrings.s240
                        engine.needsKey ->
                            UiStrings.s055
                        else -> UiStrings.s194
                    }
                ) {
                    if (engine == Engine.CUSTOM) {
                        val urlError = customBaseUrlError(customUrlDraft)
                        OutlinedTextField(
                            value = customUrlDraft,
                            onValueChange = { customUrlDraft = it },
                            label = { Text("Base URL", fontSize = 12.sp) },
                            placeholder = { Text(UiText.customUrlPlaceholder, fontSize = 12.sp) },
                            singleLine = true,
                            isError = urlError != null,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                focusManager.clearFocus()
                            }),
                            enabled = !modelPickerBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged {
                                    customUrlFocused = it.isFocused
                                    if (!it.isFocused && !suppressUrlCommit) scheduleUrlCommit()
                                }
                        )
                        if (urlError != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(urlError, color = Coral, fontSize = 10.5.sp)
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    if (engine.needsKey) {
                        ApiKeyField(engine = engine, prefs = prefs, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(10.dp))
                    }
                    if (engine.needsKey) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Surface2.copy(alpha = 0.55f))
                                .border(1.dp, Line.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                                .heightIn(min = 48.dp)
                                .clickable(enabled = !modelPickerBusy, role = Role.Button) {
                                    // Flush Base URL + API key sebelum request katalog
                                    // agar key lama tidak terkirim ke host baru.
                                    if (modelPickerBusy) return@clickable
                                    if (engine == Engine.CUSTOM &&
                                        customBaseUrlError(customUrlDraft) != null
                                    ) {
                                        Toast.makeText(
                                            ctx, UiText.customUrlInvalid, Toast.LENGTH_SHORT
                                        ).show()
                                        return@clickable
                                    }
                                    modelPickerBusy = true
                                    // Snapshot SEBELUM clearFocus memicu sinkronisasi/
                                    // commit Base URL yang bisa menimpa draf.
                                    val draftAtTap = customUrlDraft
                                    val editGenAtTap = apiKeyEditGeneration(Engine.CUSTOM)
                                    // Cegah onFocusChanged memicu commit paralel yang
                                    // bisa membuat flush key membaca state lama.
                                    suppressUrlCommit = true
                                    focusManager.clearFocus()
                                    val pending = urlCommitJob
                                    val pickerJob = scope.launch {
                                      try {
                                        joinJob(pending)
                                        if (!currentCoroutineContext().isActive) return@launch
                                        var clearedKey = false
                                        if (engine == Engine.CUSTOM) {
                                            val (ok, cleared, keyOk) =
                                                applyCustomBaseUrlNow(draftAtTap, editGenAtTap)
                                            if (!ok) {
                                                Toast.makeText(
                                                    appCtx, UiText.saveModelFailed,
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                return@launch
                                            }
                                            if (!keyOk) {
                                                Toast.makeText(
                                                    appCtx,
                                                    UiText.couldNotStoreApiKey,
                                                    Toast.LENGTH_LONG
                                                ).show()
                                                return@launch
                                            }
                                            clearedKey = cleared
                                        }
                                        if (!clearedKey) {
                                            val ok = withContext(Dispatchers.IO) {
                                                runCatching { flushApiKey(engine) }
                                                    .getOrDefault(false)
                                            }
                                            if (!ok) {
                                                Toast.makeText(
                                                    appCtx,
                                                    UiText.couldNotStoreApiKey,
                                                    Toast.LENGTH_LONG
                                                ).show()
                                                return@launch
                                            }
                                        }
                                        if (History.prefs.prefs.engine == engine) {
                                            showModelPicker = true
                                        }
                                      } finally {
                                        suppressUrlCommit = false
                                        modelPickerBusy = false
                                      }
                                    }
                                    urlCommitJob = pickerJob
                                }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(UiStrings.s191, color = TextLow, fontSize = 10.5.sp)
                                Text(
                                    prefs.displayModelOf(engine),
                                    color = TextHigh, fontSize = 12.5.sp, fontWeight = FontWeight.Medium
                                )
                            }
                            Text(UiStrings.s226, color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Rounded.ChevronRight, null, tint = VioletSoft, modifier = Modifier.size(16.dp))
                        }
                    }
                    if (engine.docsUrl.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Button) {
                                    runCatching {
                                        ctx.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(engine.docsUrl))
                                        )
                                    }.onFailure {
                                        Toast.makeText(
                                            ctx, UiText.settingsOpenFailed, Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.ArrowOutward, null, tint = VioletSoft, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(UiText.getApiKeyAt(UiText.engineTitle(engine)), color = VioletSoft, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // ------------------------------------------------------ app language
        item {
            SectionCard(
                title = UiText.uiLangTitle,
                subtitle = UiText.uiLangSubtitle,
                accent = Mint
            ) {
                FlowRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    listOf(
                        "auto" to UiText.uiLangSystem,
                        "en" to "English",
                        "id" to "Indonesia"
                    ).forEach { (code, label) ->
                        val active = prefs.uiLanguage == code
                        Row(
                            Modifier
                                .padding(vertical = 4.dp)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Mint.copy(alpha = 0.16f) else Surface2)
                                .border(
                                    1.dp,
                                    if (active) Mint.copy(alpha = 0.5f) else Line.copy(alpha = 0.6f),
                                    RoundedCornerShape(10.dp)
                                )
                                .selectable(selected = active, role = Role.RadioButton) {
                                    History.prefs.update { it.copy(uiLanguage = code) }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                label,
                                color = if (active) Mint else TextMid,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }

        // ------------------------------------------------------ language
        item {
            SectionCard(
                title = UiStrings.s021,
                subtitle = UiStrings.s026,
                accent = Mint
            ) {
                FlowRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    val langs = listOf(
                        "auto", "id", "en", "ms", "ar", "zh", "ja", "ko", "es", "fr",
                        "de", "pt", "ru", "hi", "th", "vi", "tr", "nl", "it", "fil", "jv", "su"
                    )
                    langs.forEach { code ->
                        val active = prefs.language == code
                        Row(
                            Modifier
                                .padding(vertical = 4.dp)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Mint.copy(alpha = 0.16f) else Surface2)
                                .border(
                                    1.dp,
                                    if (active) Mint.copy(alpha = 0.5f) else Line.copy(alpha = 0.6f),
                                    RoundedCornerShape(10.dp)
                                )
                                .selectable(selected = active, role = Role.RadioButton) {
                                    History.prefs.update { it.copy(language = code) }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                languageLabel(code),
                                color = if (active) Mint else TextMid,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    UiStrings.s334,
                    color = TextLow, fontSize = 10.5.sp
                )
            }
        }

        // ------------------------------------------------------ output language
        item {
            SectionCard(
                title = UiStrings.s023,
                subtitle = UiStrings.s310,
                accent = Mint
            ) {
                val langs = listOf("same" to UiStrings.s258, "id" to "Indonesia", "en" to "English", "ms" to "Melayu")
                FlowRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    langs.forEach { (code, label) ->
                        val active = prefs.outputLanguage == code
                        Row(
                            Modifier
                                .padding(vertical = 4.dp)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Mint.copy(alpha = 0.16f) else Surface2)
                                .border(
                                    1.dp,
                                    if (active) Mint.copy(alpha = 0.5f) else Line.copy(alpha = 0.6f),
                                    RoundedCornerShape(10.dp)
                                )
                                .selectable(selected = active, role = Role.RadioButton) {
                                    History.prefs.update {
                                        it.copy(
                                            outputLanguage = code,
                                            translateTo = when (code) {
                                                "en" -> "English"
                                                "ms" -> "Melayu"
                                                "id" -> "Indonesia"
                                                else -> ""
                                            }
                                        )
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                label,
                                color = if (active) Mint else TextMid,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
                if (prefs.outputLanguage != "same" && prefs.language == "auto") {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        UiStrings.s022 +
                            UiStrings.s002 +
                            UiStrings.s215,
                        color = Amber, fontSize = 10.5.sp, lineHeight = 15.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Mint.copy(alpha = 0.12f))
                            .clickable(role = Role.Button) {
                                History.prefs.update { cur ->
                                    val target = cur.outputLanguage
                                    if (target !in setOf("id", "en", "ms")) cur
                                    else cur.copy(language = target)
                                }
                            }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            UiStrings.s216 + when (prefs.outputLanguage) {
                                "en" -> "English"
                                "ms" -> "Melayu"
                                else -> "Indonesia"
                            },
                            color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                if (prefs.outputLanguage != "same") {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(value = prefs.translateAlways, role = Role.Switch) { v ->
                                History.prefs.update { it.copy(translateAlways = v) }
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(UiStrings.s265, color = TextHigh, fontSize = 12.5.sp)
                            Text(
                                UiStrings.s133,
                                color = TextLow, fontSize = 10.5.sp
                            )
                        }
                        Switch(
                            checked = prefs.translateAlways,
                            onCheckedChange = null,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF0B0B12),
                                checkedTrackColor = Mint,
                                uncheckedTrackColor = Surface2,
                                uncheckedBorderColor = Line
                            )
                        )
                    }
                }
                if (prefs.outputLanguage != "same" || prefs.language != "auto") {
                    Spacer(Modifier.height(10.dp))
                    Text(UiStrings.s183, color = TextMid, fontSize = 11.5.sp)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        modifier = Modifier.selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        listOf(
                            "google" to UiText.translationEngineGoogle,
                            "mlkit" to UiText.translationEngineLocal
                        ).forEach { (id, label) ->
                            val active = prefs.translationEngine == id
                            Box(
                                Modifier
                                    .padding(vertical = 2.dp)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) Violet.copy(alpha = 0.16f) else Surface2)
                                    .border(
                                        1.dp,
                                        if (active) Violet.copy(alpha = 0.55f) else Line.copy(alpha = 0.6f),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .selectable(selected = active, role = Role.RadioButton) {
                                        History.prefs.update { it.copy(translationEngine = id) }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    label,
                                    color = if (active) VioletSoft else TextMid,
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        UiText.translationEngineNoteLong,
                        color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
                    )
                }
            }
        }

        // ------------------------------------------------------ sources
        item {
            SectionCard(
                title = UiStrings.s287,
                subtitle = UiStrings.s186
            ) {
                ModeChips(
                    selected = prefs.mode,
                    onSelect = { m ->
                        if (id.notula.app.core.SessionGuard.isBusy()) {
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
                Spacer(Modifier.height(6.dp))
                Text(prefs.mode.tagline, color = TextLow, fontSize = 11.sp)
                if (prefs.engine == Engine.ANDROID && prefs.mode != CaptureMode.MIC) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        UiText.androidSttMicOnly,
                        color = Amber, fontSize = 10.5.sp
                    )
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = prefs.filterApps, role = Role.Switch) { v ->
                            History.prefs.update { it.copy(filterApps = v) }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(UiStrings.s030, color = TextHigh, fontSize = 13.sp)
                        Text(
                            UiStrings.s098,
                            color = TextLow, fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = prefs.filterApps,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF0B0B12),
                            checkedTrackColor = Mint,
                            uncheckedTrackColor = Surface2,
                            uncheckedBorderColor = Line
                        )
                    )
                }
                if (prefs.filterApps) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Surface2.copy(alpha = 0.6f))
                            .clickable { onOpenApps() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Language, null, tint = VioletSoft, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (prefs.selectedApps.isEmpty()) UiStrings.s271
                            else UiText.appsSelected(prefs.selectedApps.size, period = false),
                            color = TextHigh, fontSize = 12.5.sp, modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Rounded.ArrowOutward, null, tint = TextLow, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    val detectOn = usageOk
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (detectOn) Mint.copy(alpha = 0.08f) else Amber.copy(alpha = 0.08f))
                            .border(
                                1.dp,
                                if (detectOn) Mint.copy(alpha = 0.25f) else Amber.copy(alpha = 0.25f),
                                RoundedCornerShape(12.dp)
                            )
                            .clickable(role = Role.Button) {
                                // Nudge pendaftaran daftar Usage Access hanya
                                // saat pengguna membuka halaman tersebut (off-main).
                                scope.launch {
                                    withContext(Dispatchers.IO) { UsageTracker.hasAccess(ctx) }
                                    runCatching {
                                        ctx.startActivity(
                                            Intent(AndroidSettings.ACTION_USAGE_ACCESS_SETTINGS)
                                        )
                                    }.onFailure {
                                        Toast.makeText(
                                            ctx, UiText.settingsOpenFailed,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .background(if (detectOn) Mint else Amber, CircleShape)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (detectOn) UiStrings.s067 else UiStrings.s008,
                                color = if (detectOn) Mint else Amber, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                if (detectOn) UiStrings.s007 else UiStrings.s209,
                                color = TextLow, fontSize = 10.5.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                InfoBanner(
                    title = UiStrings.s140,
                    body = UiText.appAudioLimitNote,
                    tone = Amber
                )
            }
        }

        // ------------------------------------------------------ permissions
        item {
            SectionCard(
                title = UiStrings.s119,
                subtitle = UiStrings.s211,
                accent = Coral
            ) {
                val micOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                val notifOk = Build.VERSION.SDK_INT < 33 ||
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                val storageOk by produceState(
                    initialValue = false, permRev, permTick
                ) {
                    value = if (!BuildConfig.PLAY &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ) withContext(Dispatchers.IO) { ModelPaths.isPublicActive() } else false
                }

                PermissionRow(
                    title = UiText.microphone,
                    granted = micOk,
                    onAction = { onRequestPermission(Manifest.permission.RECORD_AUDIO) }
                )
                if (Build.VERSION.SDK_INT >= 33) PermissionRow(
                    title = UiStrings.s208,
                    granted = notifOk,
                    onAction = { onRequestPermission(Manifest.permission.POST_NOTIFICATIONS) }
                )
                PermissionRow(
                    title = UiStrings.s289,
                    granted = overlayOk,
                    onAction = {
                        runCatching {
                            ctx.startActivity(
                                Intent(
                                    AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:" + ctx.packageName)
                                )
                            )
                        }
                    }
                )
                if (!BuildConfig.PLAY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) PermissionRow(
                    title = UiStrings.s221,
                    granted = storageOk,
                    onAction = {
                        runCatching {
                            ctx.startActivity(
                                Intent(
                                    AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    Uri.parse("package:" + ctx.packageName)
                                )
                            )
                        }.onFailure {
                            runCatching {
                                ctx.startActivity(
                                    Intent(AndroidSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                )
                            }
                        }
                    }
                )
                PermissionRow(
                    title = UiStrings.s065,
                    granted = usageOk,
                    onAction = {
                        scope.launch {
                            withContext(Dispatchers.IO) { UsageTracker.hasAccess(ctx) }
                            runCatching {
                                ctx.startActivity(
                                    Intent(AndroidSettings.ACTION_USAGE_ACCESS_SETTINGS)
                                )
                            }.onFailure {
                                Toast.makeText(
                                    ctx, UiText.settingsOpenFailed, Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                )
            }
        }

        // ------------------------------------------------------ microphone sensitivity
        item {
            SectionCard(
                title = UiText.micSensitivityTitle,
                subtitle = UiText.micSensitivitySubtitle,
                accent = Mint
            ) {
                val micGainSafe = if (prefs.micGain.isFinite())
                    prefs.micGain.coerceIn(0.5f, 3f) else 1f
                SliderRow(
                    label = UiText.micSensitivityTitle,
                    value = micGainSafe,
                    range = 0.5f..3f,
                    valueText = "${(micGainSafe * 100).roundToInt()}%"
                ) { v ->
                    if (v.isFinite()) {
                        History.prefs.update { it.copy(micGain = v.coerceIn(0.5f, 3f)) }
                    }
                }
            }
        }

        // ------------------------------------------------------ sound events
        item {
            SectionCard(
                title = UiStrings.s069,
                subtitle = UiText.soundEventsSubtitle,
                accent = Amber
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = prefs.soundDetection, role = Role.Switch) { v ->
                            History.prefs.update { it.copy(soundDetection = v) }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(UiStrings.s009, color = TextHigh, fontSize = 13.sp)
                        Text(
                            UiStrings.s043,
                            color = TextLow, fontSize = 10.5.sp
                        )
                    }
                    Switch(
                        checked = prefs.soundDetection,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF0B0B12),
                            checkedTrackColor = Amber,
                            uncheckedTrackColor = Surface2,
                            uncheckedBorderColor = Line
                        )
                    )
                }
                if (prefs.soundDetection) {
                    Spacer(Modifier.height(6.dp))
                    val soundThresholdSafe = if (prefs.soundThreshold.isFinite())
                        prefs.soundThreshold.coerceIn(0.2f, 0.7f) else 0.35f
                    SliderRow(
                        label = UiStrings.s273,
                        value = soundThresholdSafe,
                        range = 0.2f..0.7f,
                        valueText = "${(soundThresholdSafe * 100).roundToInt()}%"
                    ) { v ->
                        if (v.isFinite()) History.prefs.update {
                            it.copy(soundThreshold = v.coerceIn(0.2f, 0.7f))
                        }
                    }
                    Text(
                        UiStrings.s269,
                        color = TextLow, fontSize = 10.sp
                    )
                }
            }
        }

        // ------------------------------------------------------ noise reduction (experimental)
        item {
            val denoiseModel = prefs.denoiseModel
            val denoiseSpec = DenoiseModel.spec(denoiseModel)
            SectionCard(
                title = UiText.denoiseTitle,
                subtitle = UiText.denoiseSubtitle,
                accent = Mint
            ) {
                val denoiseInstalled = denoiseInstalledState
                val denoiseDownloadingThis = denoiseProgress.active &&
                    denoiseProgress.modelId == denoiseModel
                val denoiseDownloadingOther = denoiseProgress.active &&
                    denoiseProgress.modelId.isNotBlank() &&
                    denoiseProgress.modelId != denoiseModel
                val denoiseError = denoiseProgress.error?.takeIf {
                    denoiseProgress.modelId.isBlank() || denoiseProgress.modelId == denoiseModel
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = prefs.denoise, role = Role.Switch) { v ->
                            History.prefs.update { it.copy(denoise = v) }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(UiText.denoiseSwitch, color = TextHigh, fontSize = 13.sp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                UiStrings.s075,
                                color = Amber,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Amber.copy(alpha = 0.13f))
                                    .padding(horizontal = 5.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            UiText.denoiseInfo,
                            color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp
                        )
                    }
                    Switch(
                        checked = prefs.denoise,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF0B0B12),
                            checkedTrackColor = Mint,
                            uncheckedTrackColor = Surface2,
                            uncheckedBorderColor = Line
                        )
                    )
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    DenoiseModel.ALL.forEach { spec ->
                        val active = denoiseModel == spec.id
                        Row(
                            Modifier
                                .padding(vertical = 2.dp)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) Mint.copy(alpha = 0.16f) else Surface2)
                                .border(
                                    1.dp,
                                    if (active) Mint.copy(alpha = 0.5f) else Line.copy(alpha = 0.6f),
                                    RoundedCornerShape(10.dp)
                                )
                                .selectable(selected = active, role = Role.RadioButton) {
                                    if (prefs.denoiseModel != spec.id) {
                                        if (id.notula.app.core.SessionGuard.isBusy()) {
                                            val msg = if (id.notula.app.core.SessionGuard.isLocalTaskActive())
                                                UiText.busyWaiting else UiStrings.s108
                                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                                        } else {
                                            History.prefs.update { it.copy(denoiseModel = spec.id) }
                                        }
                                    }
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                UiText.denoiseModelChip(spec.id),
                                color = if (active) Mint else TextMid,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    UiText.denoiseModelDesc(denoiseModel),
                    color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Surface2.copy(alpha = 0.6f))
                        .clickable(enabled = denoiseProgress.active || denoiseInstalled == false) {
                            // Batal selalu bisa diklik, walau model terpilih sudah
                            // terpasang dan yang diunduh model lain.
                            if (denoiseProgress.active) DenoiseModel.cancel()
                            else if (id.notula.app.core.SessionGuard.isBusy()) {
                                Toast.makeText(ctx, UiStrings.s366, Toast.LENGTH_SHORT).show()
                            } else DenoiseModel.download(ctx, denoiseModel)
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.GraphicEq, null, tint = Mint, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            when {
                                denoiseDownloadingThis && denoiseProgress.extracting ->
                                    UiText.extractingModel
                                denoiseDownloadingThis ->
                                    UiText.downloadingModel((denoiseProgress.fraction.coerceIn(0f, 1f) * 100).roundToInt())
                                denoiseDownloadingOther && denoiseProgress.extracting ->
                                    UiText.extractingModel + " · " +
                                        DenoiseModel.spec(denoiseProgress.modelId).label
                                denoiseDownloadingOther ->
                                    UiText.downloadingModel((denoiseProgress.fraction.coerceIn(0f, 1f) * 100).roundToInt()) +
                                        " · " + DenoiseModel.spec(denoiseProgress.modelId).label
                                denoiseError != null -> denoiseError
                                denoiseInstalled == true -> UiText.denoiseModelReady(denoiseSpec.label)
                                denoiseInstalled == false -> UiText.denoiseDownloadLabel(denoiseSpec.label)
                                else -> ""
                            },
                            color = if (denoiseError != null && !denoiseProgress.active) Coral else TextHigh,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (denoiseProgress.active) {
                            Spacer(Modifier.height(4.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Surface3)
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(denoiseProgress.fraction.coerceIn(0f, 1f))
                                        .height(4.dp)
                                        .background(Mint)
                                )
                            }
                        }
                    }
                    if (denoiseProgress.active || denoiseInstalled == false) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (denoiseProgress.active) UiText.cancel else UiText.downloadAction,
                            color = Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // ------------------------------------------------------ speaker
        item {
            val installed = speakerInstalledState
            SectionCard(
                title = UiStrings.s218,
                subtitle = UiText.speakerSectionSubtitle,
                accent = Mint
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = prefs.speakerId, role = Role.Switch) { v ->
                            History.prefs.update {
                                it.copy(speakerId = v, diarize = if (v) it.diarize else false)
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(UiStrings.s139, color = TextHigh, fontSize = 13.sp)
                        Text(
                            UiStrings.s147,
                            color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp
                        )
                    }
                    Switch(
                        checked = prefs.speakerId,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF0B0B12),
                            checkedTrackColor = Mint,
                            uncheckedTrackColor = Surface2,
                            uncheckedBorderColor = Line
                        )
                    )
                }
                if (prefs.speakerId) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .toggleable(value = prefs.diarize, role = Role.Switch) { v ->
                                History.prefs.update { it.copy(diarize = v) }
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(UiStrings.s136, color = TextHigh, fontSize = 13.sp)
                            Text(
                                UiStrings.s040,
                                color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp
                            )
                        }
                        Switch(
                            checked = prefs.diarize,
                            onCheckedChange = null,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF0B0B12),
                                checkedTrackColor = Mint,
                                uncheckedTrackColor = Surface2,
                                uncheckedBorderColor = Line
                            )
                        )
                    }
                }
                if (prefs.speakerId && prefs.diarize) {
                    Spacer(Modifier.height(8.dp))
                    val diarizeSafe = if (prefs.diarizeThreshold.isFinite())
                        prefs.diarizeThreshold.coerceIn(0.25f, 0.65f) else 0.42f
                    SliderRow(
                        label = UiStrings.s141,
                        value = diarizeSafe,
                        range = 0.25f..0.65f,
                        valueText = "${(diarizeSafe * 100).roundToInt()}%"
                    ) { v ->
                        if (v.isFinite()) History.prefs.update {
                            it.copy(diarizeThreshold = v.coerceIn(0.25f, 0.65f))
                        }
                    }
                    Text(
                        UiText.diarizeThresholdHint,
                        color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Surface2.copy(alpha = 0.6f))
                        .clickable(role = Role.Button) { showSpeakers = true }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Person, null, tint = Mint, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(UiStrings.s237, color = TextHigh, fontSize = 12.5.sp)
                        Text(
                            when {
                                speakerProgress.active ->
                                    UiText.downloadingModel((speakerProgress.fraction.coerceIn(0f, 1f) * 100).roundToInt())
                                installed == true && voiceCount.isNotEmpty() ->
                                    UiText.profilesReady(voiceCount.size)
                                installed == true -> UiStrings.s200
                                installed == false -> UiStrings.s324
                                else -> ""
                            },
                            color = TextLow, fontSize = 10.5.sp
                        )
                    }
                    Text(UiStrings.s014, color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(7.dp))
                Text(
                    UiText.speakerProfileNote,
                    color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
                )
            }
        }

        // ------------------------------------------------------ overlay
        item {
            SectionCard(
                title = UiStrings.s058,
                subtitle = UiStrings.s292,
                accent = Mint
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = overlayActive, role = Role.Switch) {
                            onToggleOverlay()
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(UiStrings.s010, color = TextHigh, fontSize = 13.sp)
                        Text(
                            when {
                                overlayActive -> UiStrings.s044
                                !overlayOk ->
                                    UiText.overlayPermissionNote
                                else -> UiStrings.s092
                            },
                            color = if (overlayActive) Mint else TextLow,
                            fontSize = 10.5.sp
                        )
                    }
                    Switch(
                        checked = overlayActive,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color(0xFF0B0B12),
                            checkedTrackColor = Mint,
                            uncheckedTrackColor = Surface2,
                            uncheckedBorderColor = Line
                        )
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Surface2.copy(alpha = 0.6f))
                        .clickable(role = Role.Button) { onOpenOverlay() }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.TextFields, null, tint = VioletSoft, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text(UiStrings.s015, color = TextHigh, fontSize = 12.5.sp)
                        Text(
                            "${Fonts.titleOf(prefs.overlayFontId)} · " +
                                "${(if (prefs.overlayFontSize.isFinite()) prefs.overlayFontSize.coerceIn(10f, 40f) else 17f).roundToInt()} sp · " +
                                UiText.overlayLines(prefs.overlayLines),
                            color = TextLow, fontSize = 10.5.sp
                        )
                    }
                    Text(UiStrings.s014, color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // ------------------------------------------------------ appearance
        item {
            SectionCard(
                title = UiStrings.s291,
                accent = Violet
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Surface2.copy(alpha = 0.6f))
                        .clickable(role = Role.Button) { onOpenFont() }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.TextFields, null, tint = VioletSoft, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(UiStrings.s130, color = TextHigh, fontSize = 13.sp)
                        Text(
                            Fonts.titleOf(prefs.fontId),
                            color = TextLow, fontSize = 11.sp
                        )
                    }
                    Text(
                        UiStrings.s090,
                        color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(12.dp))
                val fontSizeSafe = if (prefs.fontSize.isFinite())
                    prefs.fontSize.coerceIn(13f, 40f) else 21f
                val fontWeightSafe = prefs.fontWeight.coerceIn(300, 700)
                val letterSpacingSafe = if (prefs.letterSpacing.isFinite())
                    prefs.letterSpacing.coerceIn(-0.5f, 2.5f) else 0f
                val lineHeightSafe = if (prefs.lineHeight.isFinite())
                    prefs.lineHeight.coerceIn(1f, 2f) else 1.35f
                SliderRow(
                    label = UiStrings.s319,
                    value = fontSizeSafe,
                    range = 13f..40f,
                    valueText = "${fontSizeSafe.roundToInt()} sp"
                ) { v ->
                    if (v.isFinite()) History.prefs.update {
                        it.copy(fontSize = v.coerceIn(13f, 40f).roundToInt().toFloat())
                    }
                }
                SliderRow(
                    label = UiStrings.s143,
                    value = fontWeightSafe.toFloat(),
                    range = 300f..700f,
                    valueText = when {
                        fontWeightSafe <= 350 -> UiStrings.s306
                        fontWeightSafe <= 450 -> UiStrings.s207
                        fontWeightSafe <= 550 -> UiStrings.s165
                        fontWeightSafe <= 650 -> UiStrings.s270
                        else -> UiStrings.s050
                    }
                ) { v ->
                    if (v.isFinite()) History.prefs.update {
                        it.copy(
                            fontWeight = ((v / 100f).roundToInt() * 100)
                                .coerceIn(300, 700)
                        )
                    }
                }
                SliderRow(
                    label = UiStrings.s127,
                    value = letterSpacingSafe,
                    range = -0.5f..2.5f,
                    valueText = String.format(Locale.US, "%.1f", letterSpacingSafe)
                ) { v ->
                    if (v.isFinite()) History.prefs.update {
                        it.copy(
                            letterSpacing = ((v.coerceIn(-0.5f, 2.5f) * 10f)
                                .roundToInt() / 10f)
                        )
                    }
                }
                SliderRow(
                    label = UiStrings.s305,
                    value = lineHeightSafe,
                    range = 1.0f..2.0f,
                    valueText = String.format(Locale.US, "%.2f", lineHeightSafe)
                ) { v ->
                    if (v.isFinite()) History.prefs.update {
                        it.copy(
                            lineHeight = ((v.coerceIn(1f, 2f) * 100f)
                                .roundToInt() / 100f)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                ToggleRow(
                    title = UiStrings.s294,
                    subtitle = UiStrings.s282,
                    checked = prefs.showTimestamps
                ) { v -> History.prefs.update { it.copy(showTimestamps = v) } }
                ToggleRow(
                    title = UiStrings.s096,
                    subtitle = UiStrings.s264,
                    checked = prefs.autoScroll
                ) { v -> History.prefs.update { it.copy(autoScroll = v) } }
                ToggleRow(
                    title = UiStrings.s152,
                    subtitle = UiStrings.s255,
                    checked = prefs.keepScreenOn
                ) { v -> History.prefs.update { it.copy(keepScreenOn = v) } }
            }
        }

        // ------------------------------------------------------ diagnostics
        item {
            SectionCard(
                title = UiStrings.s071,
                subtitle = UiStrings.s061,
                accent = Coral
            ) {
                val report = diagReport
                val exit = report?.lastExit
                if (report == null) {
                    Text(
                        UiStrings.s167,
                        color = TextLow, fontSize = 11.sp, lineHeight = 16.sp
                    )
                } else if (!report.hasContent) {
                    Text(
                        UiText.diagEmptyNote,
                        color = TextLow, fontSize = 11.sp, lineHeight = 16.sp
                    )
                } else {
                    if (exit != null) {
                        Text(
                            "${exit.reason} · ${Fmt.fullStamp(exit.at)}",
                            color = Coral, fontSize = 12.sp, fontWeight = FontWeight.Medium
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(exit.description, color = TextMid, fontSize = 10.5.sp, lineHeight = 15.sp)
                    }
                    if (!report.crashLog.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            UiStrings.s006,
                            color = TextMid, fontSize = 10.5.sp
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(Violet.copy(alpha = 0.14f))
                            .border(1.dp, Violet.copy(alpha = 0.4f), RoundedCornerShape(11.dp))
                            .clickable(enabled = report != null, role = Role.Button) {
                                val rpt = diagReport ?: return@clickable
                                runCatching {
                                    val cm = ctx.getSystemService(ClipboardManager::class.java)
                                        ?: error("clipboard")
                                    val clip = ClipData.newPlainText(
                                        "Notula diagnostics", rpt.asText()
                                    )
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        clip.description.extras = PersistableBundle().apply {
                                            putBoolean(
                                                ClipDescription.EXTRA_IS_SENSITIVE, true
                                            )
                                        }
                                    }
                                    cm.setPrimaryClip(clip)
                                }
                                    .onSuccess {
                                        Toast.makeText(
                                            ctx,
                                            UiText.reportCopied,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                    .onFailure {
                                        Toast.makeText(
                                            ctx,
                                            UiText.copyFailed,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                            }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            UiStrings.s257,
                            color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium
                        )
                    }
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(Surface2)
                            .clickable(role = Role.Button) { diagRev++ }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(UiStrings.s202, color = TextMid, fontSize = 12.sp)
                    }
                }
            }
        }

        // ------------------------------------------------------ about
        item {
            SectionCard(title = UiStrings.s299, accent = Mint) {
                Text(
                    if (BuildConfig.PLAY) UiText.aboutTextPlay else UiText.aboutText,
                    color = TextMid, fontSize = 12.sp, lineHeight = 18.sp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    UiText.androidLimits,
                    color = TextLow, fontSize = 11.sp, lineHeight = 17.sp
                )
                Spacer(Modifier.height(12.dp))
                DividerLine()
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) { confirmReset = true }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Delete, null, tint = Coral, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(UiStrings.s102, color = Coral, fontSize = 12.5.sp)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Notula $appVer · Whisper.cpp + sherpa-onnx + Compose",
                    color = TextLow, fontSize = 10.sp
                )
                if (!BuildConfig.PLAY) {
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) {
                            openGithubUrl(
                                ctx,
                                "https://github.com/${BuildConfig.GITHUB_OWNER}/" +
                                    "${BuildConfig.GITHUB_REPO}/stargazers"
                            )
                        },
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        UiText.starGithubNote,
                        color = VioletSoft, fontSize = 11.sp, fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(2.dp))
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) {
                            openGithubUrl(
                                ctx,
                                "https://github.com/${BuildConfig.GITHUB_OWNER}/" +
                                    "${BuildConfig.GITHUB_REPO}/issues"
                            )
                        },
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(UiText.reportIssueLink, color = TextLow, fontSize = 11.sp)
                }
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Violet.copy(alpha = 0.12f))
                        .clickable(role = Role.Button) { showLicenses = true }
                        .padding(horizontal = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        UiStrings.s156,
                        color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Violet.copy(alpha = 0.12f))
                        .clickable(role = Role.Button) {
                            if (id.notula.app.core.SessionGuard.isBusy()) {
                                Toast.makeText(ctx, UiStrings.s106, Toast.LENGTH_SHORT).show()
                            } else {
                                History.prefs.update { it.copy(onboardingDone = false) }
                            }
                        }
                        .padding(horizontal = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        UiStrings.s125,
                        color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium
                    )
                }

                Spacer(Modifier.height(12.dp))
                DividerLine()
                Spacer(Modifier.height(10.dp))
                Text(UiStrings.s253, color = TextHigh, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Changelog.entries.take(6).forEach { entry ->
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text(
                            "v${entry.version}",
                            color = VioletSoft, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.width(44.dp)
                        )
                        Column(Modifier.weight(1f)) {
                            entry.notes.forEach { n ->
                                Text("• $n", color = TextLow, fontSize = 10.sp, lineHeight = 14.sp)
                            }
                        }
                    }
                }

                if (BuildConfig.PLAY) {
                    Spacer(Modifier.height(12.dp))
                    DividerLine()
                    Spacer(Modifier.height(10.dp))
                    Text(UiStrings.s217, color = TextHigh, fontSize = 12.5.sp)
                    Text(
                        UiStrings.s329,
                        color = TextLow, fontSize = 10.5.sp
                    )
                } else {
                Spacer(Modifier.height(12.dp))
                DividerLine()
                Spacer(Modifier.height(10.dp))
                val update by UpdateState.available.collectAsStateWithLifecycle()
                val checking by UpdateState.checking.collectAsStateWithLifecycle()
                val updateMsg by UpdateState.message.collectAsStateWithLifecycle()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(UiStrings.s217, color = TextHigh, fontSize = 12.5.sp)
                        Text(
                            updateMsg ?: "Notula $appVer",
                            color = TextLow, fontSize = 10.5.sp
                        )
                    }
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(Mint.copy(alpha = 0.10f))
                            .clickable(enabled = !checking, role = Role.Button) {
                                scope.launch {
                                    val ver = if (appVer == "—") {
                                        withContext(Dispatchers.IO) { appVersion(ctx) }
                                    } else appVer
                                    if (ver.isBlank() || ver == "—") {
                                        Toast.makeText(
                                            ctx,
                                            UiText.appVersionReadFailed,
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        appVer = ver
                                        UpdateChecker.check(ver)
                                    }
                                }
                            }
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (checking) UiStrings.s167 else UiStrings.s224,
                            color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                update?.let { info ->
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Violet.copy(alpha = 0.12f))
                            .clickable(role = Role.Button) {
                                val url = info.apkUrl ?: info.pageUrl
                                if (!url.isNullOrBlank()) openGithubUrl(ctx, url)
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(UiText.updateAvailableShort(info.version), color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            if (info.notes.isNotBlank()) {
                                Text(info.notes, color = TextLow, fontSize = 9.5.sp, maxLines = 3, lineHeight = 13.sp)
                            }
                        }
                        Text(UiStrings.s321, color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
                }
            }
        }
    }

    if (showModelPicker && prefs.engine.needsKey) {
        val engine = prefs.engine
        ModelPickerSheet(
            engine = engine,
            apiKey = prefs.keyOf(engine),
            baseUrl = prefs.customBaseUrl,
            current = prefs.modelOf(engine),
            onSelect = { History.prefs.setModel(engine, it) },
            onDismiss = { showModelPicker = false }
        )
    }

    if (showSpeakers) {
        SpeakerSheet(
            onDismiss = { showSpeakers = false },
            onRequestPermission = onRequestPermission
        )
    }

    if (showLicenses) {
        val licensesText by produceState<String?>(
            initialValue = null,
            showLicenses
        ) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.assets.open("licenses.txt").bufferedReader().use { it.readText() }
                }.getOrDefault(UiStrings.s157)
            }
        }
        AlertDialog(
            onDismissRequest = { showLicenses = false },
            title = { Text(UiStrings.s156) },
            text = {
                Text(
                    licensesText ?: "…",
                    color = TextMid, fontSize = 10.5.sp, lineHeight = 15.sp,
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(androidx.compose.foundation.rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = { showLicenses = false }) { Text(UiStrings.s315, color = VioletSoft) }
            },
            containerColor = Surface1
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(UiStrings.s103) },
            text = { Text(UiStrings.s268) },
            confirmButton = {
                TextButton(onClick = {
                    if (id.notula.app.core.SessionGuard.isBusy()) {
                        confirmReset = false
                        Toast.makeText(
                            ctx, UiText.stopTranscriptionToDeleteHistory, Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        confirmReset = false
                        scope.launch {
                            withContext(NonCancellable) {
                                val entered = withContext(Dispatchers.IO) {
                                    id.notula.app.core.SessionGuard.tryEnterLocal()
                                }
                                if (!entered) {
                                    Toast.makeText(
                                        ctx, UiText.stopTranscriptionToDeleteHistory,
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    return@withContext
                                }
                                try {
                                    val epoch = SessionBus.currentEpoch()
                                    // Hanya hapus riwayat transkrip; JANGAN sentuh
                                    // API key, pengaturan mesin/model, atau onboarding.
                                    val ok = withContext(Dispatchers.IO) {
                                        History.store.clearAllSync()
                                    }
                                    if (ok) {
                                        SessionBus.clearLines(token = epoch)
                                        id.notula.app.stt.FileJob.clear()
                                    } else {
                                        Toast.makeText(
                                            ctx, UiText.historyDeleteFailed,
                                            Toast.LENGTH_SHORT
                                        ).show()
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
                TextButton(onClick = { confirmReset = false }) { Text(UiStrings.s029) }
            },
            containerColor = Surface1
        )
    }
}


/** URL kustom wajib https; http hanya untuk loopback lokal. Null = valid/kosong. */
private fun customBaseUrlError(raw: String): String? {
    val url = raw.trim { it == ' ' }
    if (url.isEmpty()) return null
    val ok = id.notula.app.stt.Http.isAllowedBaseUrl(url)
    if (ok) return null
    return UiText.customUrlHttpsNote
}

/** Origin (scheme://host:port) atau null bila URL belum lengkap. */
private fun customUrlOrigin(raw: String): String? = runCatching {
    val uri = Uri.parse(raw.trim { it == ' ' })
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    val port = when {
        uri.port != -1 -> uri.port
        scheme == "https" -> 443
        scheme == "http" -> 80
        else -> -1
    }
    "$scheme://$host:$port"
}.getOrNull()

private suspend fun commitCustomBaseUrl(
    engine: Engine,
    draft: String
): Pair<Boolean, Boolean> {
    var cleared = false
    val ok = withContext(Dispatchers.IO) {
        History.prefs.updateChecked { cur ->
            if (draft == cur.customBaseUrl) {
                cleared = false
                cur
            } else {
                val oldOrigin = customUrlOrigin(cur.customBaseUrl)
                val newOrigin = customUrlOrigin(draft)
                // Setiap perubahan origin (termasuk ke URL kosong/malformed)
                // mencabut key lama agar tidak terbawa ke host baru.
                cleared = cur.customBaseUrl.trim { it == ' ' }.isNotEmpty() &&
                    oldOrigin != newOrigin
                if (cleared) cur.copy(
                    customBaseUrl = draft,
                    keys = cur.keys - engine.name
                ) else cur.copy(customBaseUrl = draft)
            }
        }
    }
    return ok to (ok && cleared)
}

private fun isSafeGithubPage(url: String): Boolean = runCatching {
    val uri = Uri.parse(url.trim())
    val seg = uri.pathSegments
    uri.userInfo == null &&
    uri.scheme.equals("https", true) &&
        uri.host.equals("github.com", true) &&
        (uri.port == -1 || uri.port == 443) &&
        seg.size == 3 &&
        seg[0] == BuildConfig.GITHUB_OWNER &&
        seg[1] == BuildConfig.GITHUB_REPO &&
        seg[2] in setOf("stargazers", "issues")
}.getOrDefault(false)

/** Buka URL eksternal hanya bila rilis tervalidasi atau halaman repo resmi. */
private fun openGithubUrl(ctx: android.content.Context, url: String) {
    if (!id.notula.app.update.UpdateChecker.isSafeUrl(url) && !isSafeGithubPage(url)) return
    val uri = runCatching { Uri.parse(url.trim()) }.getOrNull() ?: return
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
        .onFailure { Toast.makeText(ctx, it.message ?: "GitHub", Toast.LENGTH_SHORT).show() }
}

private fun appVersion(context: android.content.Context): String = runCatching {
    val pi = if (Build.VERSION.SDK_INT >= 33) {
        context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(0L)
        )
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0)
    }
    pi.versionName
}.getOrNull() ?: "—"

@Composable
private fun EngineRow(engine: Engine, prefs: Prefs, selected: Boolean, onSelect: () -> Unit) {
    val configured by produceState(
        initialValue = !engine.needsKey,
        engine, prefs.engine, prefs.localModelId, prefs.models, prefs.keys,
        prefs.customBaseUrl, prefs.storageChoice, prefs.storageTreeUri,
        prefs.corruptModels, prefs.verifiedModels
    ) {
        value = if (!engine.needsKey) true
        else withContext(Dispatchers.IO) { History.prefs.isConfigured(engine) }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Violet.copy(alpha = 0.14f) else Color.Transparent)
            .border(
                1.dp,
                if (selected) Violet.copy(alpha = 0.45f) else Line.copy(alpha = 0.5f),
                RoundedCornerShape(14.dp)
            )
            .selectable(selected = selected, role = Role.RadioButton) { onSelect() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(18.dp)
                .clip(CircleShape)
                .border(2.dp, if (selected) Violet else TextLow, CircleShape)
                .background(if (selected) Violet else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Icon(Icons.Rounded.Check, null, tint = Color(0xFF0B0B12), modifier = Modifier.size(12.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(UiText.engineTitle(engine), color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                if (engine.experimental) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        UiStrings.s075,
                        color = Amber,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(Amber.copy(alpha = 0.13f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
                if (UiText.engineFreeTier(engine) != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        UiText.engineFreeTier(engine) ?: "",
                        color = Mint,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(Mint.copy(alpha = 0.13f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
                if (engine.needsKey && configured) {
                    Spacer(Modifier.width(6.dp))
                    Box(Modifier.size(5.dp).background(Mint, CircleShape))
                }
            }
            Text(UiText.engineBlurb(engine), color = TextLow, fontSize = 10.5.sp, maxLines = 2)
        }
        if (engine == Engine.ANDROID) {
            Icon(Icons.Rounded.PhoneInTalk, null, tint = TextLow, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch) { onChange(it) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextHigh, fontSize = 12.5.sp)
            Text(subtitle, color = TextLow, fontSize = 10.5.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0B0B12),
                checkedTrackColor = Violet,
                uncheckedTrackColor = Surface2,
                uncheckedBorderColor = Line
            )
        )
    }
}


@Composable
private fun PermissionRow(title: String, granted: Boolean, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(7.dp).background(if (granted) Mint else Coral, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(title, color = TextHigh, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(
            if (granted) UiStrings.s072 else UiStrings.s032,
            color = if (granted) Mint else Coral,
            fontSize = 10.5.sp
        )
        Spacer(Modifier.width(8.dp))
        if (!granted) {
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Violet.copy(alpha = 0.14f))
                    .clickable(role = Role.Button) { onAction() }
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    UiStrings.s188,
                    color = VioletSoft, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
