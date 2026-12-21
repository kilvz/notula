package id.notula.app.ui

import id.notula.app.core.UiText
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.content.Intent
import android.os.Build
import android.net.Uri
import android.provider.Settings
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.notula.app.BuildConfig
import id.notula.app.core.Engine
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.MemoryGuard
import id.notula.app.core.ModelPaths
import id.notula.app.core.Prefs
import id.notula.app.stt.ModelManager
import id.notula.app.stt.QwenManager
import id.notula.app.ui.theme.Amber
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt
import id.notula.app.core.UiStrings

/**
 * Isi kartu UiStrings.s158 di Pengaturan: model Whisper + Qwen3-ASR dalam satu tempat,
 * muncul saat mesin Lokal (atau Qwen) dipilih.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LocalModelsCard(
    prefs: Prefs,
    onDownloadModel: (String) -> Unit,
    onPickModel: () -> Unit
) {
    val ctx = LocalContext.current
    val progress by ModelManager.progress.collectAsStateWithLifecycle()
    val qwen by QwenManager.progress.collectAsStateWithLifecycle()
    val importingCustom by CustomModelImportState.importing.collectAsStateWithLifecycle()

    var deleteRequest by remember { mutableStateOf<LocalModels.Model?>(null) }
    var customDelete by remember { mutableStateOf(false) }
    var modelsRev by remember { mutableIntStateOf(0) }
    var confirmQwenDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var publicStorage by remember { mutableStateOf(false) }
    var safScanMsg by remember { mutableStateOf<String?>(null) }
    // Operasi yang mengubah berkas model saat sesi berjalan bisa membuat
    // engine native crash (berkas dipakai/diganti). Minta berhenti dulu.
    fun guarded(action: () -> Unit) {
        if (id.notula.app.core.SessionGuard.isBusy()) {
            Toast.makeText(
                ctx,
                if (id.notula.app.core.SessionGuard.isLocalTaskActive())
                    UiText.modelTaskBusy else UiStrings.s108,
                Toast.LENGTH_SHORT
            ).show()
        } else {
            action()
        }
    }
    fun downloadsActive(): Boolean =
        ModelManager.progress.value.active || QwenManager.progress.value.active ||
            id.notula.app.stt.DenoiseModel.progress.value.active ||
            id.notula.app.stt.SpeakerModel.progress.value.active
    fun guardedStorage(action: () -> Unit) {
        if (id.notula.app.core.SessionGuard.isBusy()) {
            Toast.makeText(
                ctx,
                if (id.notula.app.core.SessionGuard.isLocalTaskActive())
                    UiText.modelTaskBusy else UiStrings.s108,
                Toast.LENGTH_SHORT
            ).show()
        } else if (downloadsActive()) {
            Toast.makeText(
                ctx,
                if (UiStrings.isEnglish)
                    "Wait for the active download to finish or cancel it first"
                else "Tunggu unduhan selesai atau batalkan dulu",
                Toast.LENGTH_LONG
            ).show()
        } else action()
    }
    // Batalkan unduhan hanya bila model yang sedang diunduh memang sudah
    // ditemukan terpasang di folder SAF (bukan model lain).
    suspend fun cancelDownloadIfAdopted(found: Int) {
        if (found <= 0) return
        val live = ModelManager.progress.value
        val downloadingId = live.modelId
        if (live.active && downloadingId.isNotBlank()) {
            val adopted = withContext(Dispatchers.IO) {
                runCatching { ModelManager.isInstalled(ctx, downloadingId) }.getOrDefault(false)
            }
            if (adopted) runCatching { ModelManager.cancel() }
        }
        val qlive = QwenManager.progress.value
        if (qlive.active && withContext(Dispatchers.IO) {
                runCatching { QwenManager.isInstalled(ctx) }.getOrDefault(false)
            }
        ) {
            runCatching { QwenManager.cancel() }
        }
    }
    val safFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            if (id.notula.app.core.SessionGuard.isBusy()) {
                Toast.makeText(
                    ctx,
                    if (id.notula.app.core.SessionGuard.isLocalTaskActive())
                        UiText.modelTaskBusy else UiStrings.s108,
                    Toast.LENGTH_SHORT
                ).show()
            } else if (downloadsActive()) {
                Toast.makeText(
                    ctx,
                    if (UiStrings.isEnglish)
                        "Wait for the active download to finish or cancel it first"
                    else "Tunggu unduhan selesai atau batalkan dulu",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                val persisted = runCatching {
                    ctx.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }.isSuccess
                if (!persisted) {
                    Toast.makeText(ctx, UiText.safAccessLost, Toast.LENGTH_SHORT).show()
                } else {
                    val oldUri = History.prefs.prefs.storageTreeUri
                    History.prefs.update {
                        it.copy(storageChoice = "saf", storageTreeUri = uri.toString())
                    }
                    if (!oldUri.isNullOrBlank() && oldUri != uri.toString()) {
                        runCatching {
                            ctx.contentResolver.releasePersistableUriPermission(
                                Uri.parse(oldUri),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            )
                        }
                    }
                    scope.launch {
                        val found = withContext(Dispatchers.IO) {
                            runCatching { ModelPaths.adoptExistingSafModels(ctx) }.getOrDefault(0)
                        }
                        cancelDownloadIfAdopted(found)
                        modelsRev++
                        safScanMsg = if (found > 0) {
                            UiText.modelsFoundSkipDownload(found)
                        } else {
                            UiText.folderNoModels
                        }
                    }
                }
            }
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                modelsRev++
                scope.launch {
                    publicStorage = withContext(Dispatchers.IO) { ModelPaths.isPublicActive() }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(Unit) {
        publicStorage = withContext(Dispatchers.IO) { ModelPaths.isPublicActive() }
    }

    // Semua cek I/O/IPC (DocumentFile, safAccessValid, isInstalled/hasPartial
    // 8 model, Qwen, MemoryGuard) di IO; disegarkan saat unduhan selesai/
    // mulai, model dihapus (modelsRev), atau lokasi penyimpanan berubah.
    var uiState by remember { mutableStateOf(LocalModelsUiState()) }
    LaunchedEffect(
        modelsRev, progress.done, progress.active, progress.modelId,
        qwen.done, qwen.active,
        prefs.storageChoice, prefs.storageTreeUri, publicStorage,
        prefs.corruptModels, prefs.rejectedModels
    ) {
        uiState = withContext(Dispatchers.IO) {
            val folderName = prefs.storageTreeUri?.let { tree ->
                runCatching { DocumentFile.fromTreeUri(ctx, Uri.parse(tree))?.name }.getOrNull()
            }
            val modelStates = LocalModels.ALL.associate { m ->
                val installed = ModelManager.isInstalled(ctx, m.id)
                val downloading = progress.active && progress.modelId == m.id
                val partial = !installed && !downloading && ModelManager.hasPartial(ctx, m.id)
                m.id to LocalModelUiState(
                    installed = installed,
                    partial = partial,
                    partialBytes = if (partial) ModelManager.partialBytes(ctx, m.id) else 0L,
                    canLoad = !installed || MemoryGuard.canLoad(ctx, m.id)
                )
            }
            LocalModelsUiState(
                safFolderName = folderName,
                safAccessOk = if (prefs.storageChoice == "saf") {
                    ModelPaths.safAccessValid(ctx)
                } else true,
                models = modelStates,
                qwenInstalled = QwenManager.isInstalled(ctx),
                qwenPartial = QwenManager.isPartial(ctx),
                qwenVerified = QwenManager.isVerified(ctx),
                qwenBytes = QwenManager.installedBytes(ctx),
                qwenSupported = QwenManager.isSupported(ctx),
                qwenArm64 = QwenManager.isArm64()
            )
        }
    }
    val safFolderName = uiState.safFolderName
    val customExists by produceState<Boolean?>(
        initialValue = null,
        prefs.customModelPath, modelsRev, importingCustom
    ) {
        value = withContext(Dispatchers.IO) {
            prefs.customModelPath?.let { path ->
                java.io.File(path).let { it.isFile && it.length() > 0L }
            } ?: false
        }
    }

    val recommended by produceState(
        initialValue = LocalModels.byId("base") ?: LocalModels.ALL.first(),
        ctx
    ) {
        value = withContext(Dispatchers.IO) { LocalModels.recommended(ctx) }
    }
    val profile by produceState<id.notula.app.core.DeviceProfile?>(initialValue = null, ctx) {
        value = withContext(Dispatchers.IO) { id.notula.app.core.DeviceDetect.profile(ctx) }
    }

    SectionCard(
        title = UiStrings.s160,
        subtitle = UiStrings.s232,
        accent = Mint
    ) {
        Text(
            when {
                prefs.engine == Engine.QWEN && uiState.qwenInstalled -> UiStrings.s181
                prefs.engine == Engine.LOCAL -> {
                    val effectiveId = if (prefs.autoModel) {
                        prefs.bestModelId?.takeIf { it.isNotBlank() } ?: prefs.localModelId
                    } else prefs.localModelId
                    UiText.activeEngineWhisper(
                        if (effectiveId == "custom") UiText.whisperLocalLabel
                        else LocalModels.byId(effectiveId)?.title ?: effectiveId
                    )
                }
                else -> UiStrings.s182
            },
            color = Mint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))

        // ---------------- profil perangkat ----------------
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Surface2.copy(alpha = 0.5f))
                .padding(10.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(UiStrings.s223, color = TextHigh, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                Text(profile?.summary().orEmpty(), color = TextLow, fontSize = 10.sp, lineHeight = 14.sp)
                Text(profile?.reason().orEmpty(), color = Mint, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Surface2.copy(alpha = 0.4f))
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(UiStrings.s220, color = TextHigh, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    when {
                        publicStorage -> UiStrings.s241
                        BuildConfig.PLAY && prefs.storageChoice == "saf" ->
                            UiText.storageSafFolder(safFolderName ?: "—")
                        BuildConfig.PLAY && prefs.storageChoice == "external" ->
                            UiText.storageExternal
                        else -> UiText.storageInternal
                    },
                    color = if (publicStorage ||
                        (BuildConfig.PLAY && prefs.storageChoice != "internal")
                    ) Mint else Coral,
                    fontSize = 10.sp
                )
            }
            if (!publicStorage && !BuildConfig.PLAY && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Text(
                    UiStrings.s124,
                    color = VioletSoft, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Violet.copy(alpha = 0.14f))
                        .clickable {
                            runCatching {
                                ctx.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:" + ctx.packageName)
                                    )
                                )
                            }.onFailure {
                                runCatching {
                                    ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                }
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
        if (BuildConfig.PLAY) {
            Spacer(Modifier.height(10.dp))
            Text(UiStrings.s161, color = TextHigh, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            StorageChoiceRow(
                title = UiStrings.s117,
                subtitle = UiStrings.s070,
                selected = prefs.storageChoice == "internal"
            ) {
                guardedStorage { History.prefs.update { it.copy(storageChoice = "internal") } }
            }
            StorageChoiceRow(
                title = UiStrings.s134,
                subtitle = UiText.storageExternalRowSubtitle,
                selected = prefs.storageChoice == "external"
            ) {
                guardedStorage { History.prefs.update { it.copy(storageChoice = "external") } }
            }
            StorageChoiceRow(
                title = UiText.storageSafRowTitle,
                subtitle = safFolderName?.let { UiText.folderSelected(it) }
                    ?: UiText.storageSafRowSubtitle,
                selected = prefs.storageChoice == "saf"
            ) {
                guardedStorage {
                    runCatching { safFolderLauncher.launch(null) }.onFailure {
                        Toast.makeText(ctx, it.message ?: UiText.safAccessLost, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            if (prefs.storageChoice == "saf") {
                val accessOk = uiState.safAccessOk
                Spacer(Modifier.height(6.dp))
                if (!accessOk) {
                    Text(
                        UiText.safAccessLost,
                        color = Amber, fontSize = 10.sp, lineHeight = 14.sp
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        UiStrings.s234,
                        color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Mint.copy(alpha = 0.12f))
                            .clickable {
                                guarded {
                                    scope.launch {
                                        val found = withContext(Dispatchers.IO) {
                                            runCatching {
                                                ModelPaths.adoptExistingSafModels(ctx)
                                            }.getOrDefault(0)
                                        }
                                        cancelDownloadIfAdopted(found)
                                        modelsRev++
                                        safScanMsg = if (found > 0) UiText.modelsFound(found) else
                                            UiText.noModelsInFolder
                                    }
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    safScanMsg?.let { msg ->
                        Text(msg, color = TextLow, fontSize = 10.sp, lineHeight = 14.sp)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                UiText.safStagingNote,
                color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
            )
        }

        Spacer(Modifier.height(10.dp))

        // ---------------- unduh otomatis (tanpa uji kecepatan) ----------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(UiText.autoDownloadTitle, color = TextHigh, fontSize = 13.sp)
                Text(
                    UiText.recommendedModel(recommended.title, recommended.sizeMb, profile?.tierLabel ?: "—"),
                    color = TextLow, fontSize = 10.5.sp
                )
            }
            Switch(
                checked = prefs.autoDownloadLocal,
                onCheckedChange = { v -> History.prefs.update { it.copy(autoDownloadLocal = v) } },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF0B0B12),
                    checkedTrackColor = Mint,
                    uncheckedTrackColor = Surface2,
                    uncheckedBorderColor = Line
                )
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(Mint.copy(alpha = 0.10f))
                .clickable {
                    guarded {
                        if (downloadsActive()) {
                            Toast.makeText(
                                ctx,
                                if (UiStrings.isEnglish)
                                    "Wait for the active download to finish or cancel it first"
                                else "Tunggu unduhan selesai atau batalkan dulu",
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            scope.launch {
                                val target = withContext(Dispatchers.IO) {
                                    LocalModels.recommended(ctx)
                                }
                                if (id.notula.app.core.SessionGuard.isBusy() ||
                                    downloadsActive()
                                ) {
                                    Toast.makeText(
                                        ctx,
                                        if (UiStrings.isEnglish)
                                            "Wait for the active download to finish or cancel it first"
                                        else "Tunggu unduhan selesai atau batalkan dulu",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    return@launch
                                }
                                val recInstalled = withContext(Dispatchers.IO) {
                                    ModelManager.isInstalled(ctx, target.id)
                                }
                                if (!recInstalled) {
                                    if (!(ModelManager.progress.value.active &&
                                            ModelManager.progress.value.modelId == target.id)
                                    ) {
                                        onDownloadModel(target.id)
                                    }
                                    // Jangan pindah ke LOCAL sebelum model benar-
                                    // benar terpasang; unduhan berjalan di latar.
                                    return@launch
                                }
                                val saved = History.prefs.updateChecked {
                                    it.copy(
                                        engine = Engine.LOCAL,
                                        localModelId = target.id,
                                        autoModel = false
                                    )
                                }
                                if (!saved) {
                                    Toast.makeText(ctx, UiText.saveModelFailed, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Check, null, tint = Mint, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                UiText.useDeviceRecommendation,
                color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(10.dp))
        DividerLine()
        Spacer(Modifier.height(8.dp))

        Text(
            UiStrings.s144,
            color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
        )
        Spacer(Modifier.height(6.dp))

        // ---------------- daftar model Whisper ----------------
        LocalModels.ALL.forEach { m ->
            val modelState = uiState.models[m.id] ?: LocalModelUiState()
            val installed = modelState.installed
            val downloading = progress.active && progress.modelId == m.id
            val effectiveLocalId = if (prefs.autoModel) {
                prefs.bestModelId?.takeIf { it.isNotBlank() } ?: prefs.localModelId
            } else prefs.localModelId
            val corrupt = prefs.corruptModels.contains(m.id)
            val selected = installed && !corrupt && prefs.engine == Engine.LOCAL &&
                effectiveLocalId == m.id
            val verified = prefs.verifiedModels.contains(m.id)
            val partial = modelState.partial && !downloading

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (installed || downloading) {
                    RadioButton(
                        selected = selected,
                        onClick = {
                            if (!corrupt) guarded {
                                History.prefs.update {
                                    it.copy(engine = Engine.LOCAL, localModelId = m.id, autoModel = false)
                                }
                            }
                        },
                        enabled = installed && !downloading && !corrupt,
                        colors = RadioButtonDefaults.colors(
                            selectedColor = Violet,
                            unselectedColor = TextLow
                        ),
                        modifier = Modifier.size(36.dp)
                    )
                    Spacer(Modifier.width(2.dp))
                } else {
                    Spacer(Modifier.width(10.dp))
                }

                Column(
                    Modifier
                        .weight(1f)
                        .combinedClickable(
                            enabled = (installed || corrupt) && !downloading,
                            onClick = {
                                if (installed && !corrupt) guarded {
                                    History.prefs.update {
                                        it.copy(engine = Engine.LOCAL, localModelId = m.id, autoModel = false)
                                    }
                                }
                            },
                            onLongClick = {
                                if ((installed || corrupt) && !downloading) {
                                    guarded { deleteRequest = m }
                                }
                            }
                        )
                        .padding(vertical = 3.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(m.title, color = TextHigh, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(8.dp))
                        Text("${m.sizeMb} MB", color = TextLow, fontSize = 10.5.sp)
                        if (selected) {
                            Spacer(Modifier.width(7.dp))
                            Text(
                                UiStrings.s003,
                                color = Mint,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Mint.copy(alpha = 0.14f))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(UiText.localModelNote(m.id), color = TextLow, fontSize = 11.sp)
                    if (corrupt && !downloading) {
                        Text(UiStrings.s062, color = Coral, fontSize = 10.sp)
                    } else if (verified && installed) {
                        Text(UiStrings.s343, color = Mint, fontSize = 9.5.sp)
                    } else if (partial) {
                        Text(
                            UiText.partialDownload(mbCeil(modelState.partialBytes)),
                            color = Amber, fontSize = 10.sp
                        )
                    }
                    if (installed && !modelState.canLoad) {
                        Text(UiStrings.s245, color = Coral, fontSize = 10.sp)
                    }
                    if (downloading) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { progress.fraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = Violet,
                            trackColor = Surface2
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${(progress.fraction * 100).roundToInt()}% · ${mbText(progress.downloaded)} MB",
                            color = VioletSoft, fontSize = 10.5.sp
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))
                when {
                    downloading -> Text(
                        UiStrings.s029,
                        color = Coral,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { ModelManager.cancel() }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                    corrupt -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            UiStrings.s327,
                            color = Amber,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(Amber.copy(alpha = 0.12f))
                                .clickable { guarded { onDownloadModel(m.id) } }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            UiStrings.s099,
                            color = Coral,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(Coral.copy(alpha = 0.10f))
                                .clickable { guarded { deleteRequest = m } }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                    partial -> Text(
                        UiStrings.s150,
                        color = Amber,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Amber.copy(alpha = 0.12f))
                            .clickable { guarded { onDownloadModel(m.id) } }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                    installed -> Text(
                        UiStrings.s099,
                        color = Coral,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Coral.copy(alpha = 0.10f))
                            .clickable { guarded { deleteRequest = m } }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                    else -> Text(
                        UiStrings.s321,
                        color = VioletSoft,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Violet.copy(alpha = 0.12f))
                            .clickable { guarded { onDownloadModel(m.id) } }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
        }

        // ---------------- Qwen3-ASR sebagai salah satu pilihan model ----------------
        val qwenInstalled = uiState.qwenInstalled
        val qwenPartial = uiState.qwenPartial
        val qwenCorrupt = prefs.corruptModels.contains("qwen")
        val qwenVerified = prefs.verifiedModels.contains("qwen") || uiState.qwenVerified
        val qwenSelected = prefs.engine == Engine.QWEN && qwenInstalled && !qwenCorrupt
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val qwenSelectable = qwenInstalled && !qwen.active && !qwenCorrupt
            RadioButton(
                selected = qwenSelected,
                onClick = {
                    if (!qwenCorrupt) guarded {
                        History.prefs.update { it.copy(engine = Engine.QWEN) }
                    }
                },
                enabled = qwenSelectable,
                colors = RadioButtonDefaults.colors(selectedColor = Amber, unselectedColor = TextLow),
                modifier = Modifier.size(36.dp)
            )
            Spacer(Modifier.width(2.dp))
            Column(
                Modifier
                    .weight(1f)
                    .combinedClickable(
                        enabled = qwenInstalled && !qwen.active,
                        onClick = {
                            if (!qwenCorrupt) guarded {
                                History.prefs.update { it.copy(engine = Engine.QWEN) }
                            }
                        },
                        onLongClick = {
                            if (qwenInstalled && !qwen.active) {
                                guarded { confirmQwenDelete = true }
                            }
                        }
                    )
                    .padding(vertical = 3.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Qwen3-ASR", color = if (qwenInstalled) TextHigh else TextMid, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        UiStrings.s075,
                        color = Amber, fontSize = 8.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(Amber.copy(alpha = 0.13f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                    if (qwenSelected) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            UiStrings.s003,
                            color = Amber, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(Amber.copy(alpha = 0.14f))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    UiText.qwenModelNote,
                    color = TextLow, fontSize = 11.sp
                )
                if (qwenCorrupt) {
                    Text(UiStrings.s062, color = Coral, fontSize = 10.sp)
                } else if (qwenVerified && qwenInstalled) {
                    Text(UiStrings.s343, color = Mint, fontSize = 9.5.sp)
                }
                if (!qwenInstalled) {
                    val mb = uiState.qwenBytes / (1024L * 1024L)
                    val totalMb = QwenManager.totalBytes / (1024L * 1024L)
                    Text(
                        UiText.qwenProgress(mb, totalMb, uiState.qwenBytes > 0),
                        color = if (uiState.qwenBytes > 0) Amber else TextLow, fontSize = 10.sp
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            when {
                qwen.active -> Text(
                    "${(qwen.fraction * 100).roundToInt()}%",
                    color = Amber, fontSize = 11.5.sp
                )
                qwenCorrupt -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        UiStrings.s327,
                        color = Amber, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Amber.copy(alpha = 0.10f))
                            .clickable { guarded { QwenManager.download(ctx) } }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        UiStrings.s099,
                        color = Coral, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Coral.copy(alpha = 0.10f))
                            .clickable { guarded { confirmQwenDelete = true } }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
                qwenInstalled -> Text(
                    UiStrings.s099,
                    color = Coral, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Coral.copy(alpha = 0.10f))
                        .clickable { guarded { confirmQwenDelete = true } }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                uiState.qwenSupported -> Text(
                    if (qwenPartial) UiStrings.s150 else UiStrings.s321,
                    color = Amber, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Amber.copy(alpha = 0.10f))
                        .clickable { guarded { QwenManager.download(ctx) } }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                else -> Text(
                    if (!uiState.qwenArm64) UiStrings.s054 else UiStrings.s244,
                    color = TextLow, fontSize = 10.5.sp
                )
            }
            Spacer(Modifier.width(8.dp))
        }
        if (qwen.active) {
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { qwen.fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = Amber,
                trackColor = Surface2
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${mbText(qwen.downloaded)} / ${mbText(qwen.total)} MB" +
                        if (qwen.currentFile.isNotBlank()) " · ${qwen.currentFile}" else "",
                    color = TextLow, fontSize = 10.sp, modifier = Modifier.weight(1f)
                )
                Text(
                    UiStrings.s029, color = Coral, fontSize = 11.sp,
                    modifier = Modifier.clickable { QwenManager.cancel() }.padding(6.dp)
                )
            }
        }
        if (qwen.error != null) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(qwen.error ?: "", color = Coral, fontSize = 10.5.sp, modifier = Modifier.weight(1f))
                Text(
                    UiStrings.s315, color = VioletSoft, fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { QwenManager.clearMessage() }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        DividerLine()
        prefs.customModelPath?.let { customPath ->
            val customActive = prefs.engine == Engine.LOCAL &&
                (if (prefs.autoModel) {
                    prefs.bestModelId?.takeIf { it.isNotBlank() } ?: prefs.localModelId
                } else prefs.localModelId) == "custom"
            val customReady = customExists != false && !importingCustom
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .combinedClickable(
                        enabled = customReady,
                        onClick = {
                            guarded {
                                History.prefs.update {
                                    it.copy(engine = Engine.LOCAL, localModelId = "custom", autoModel = false)
                                }
                            }
                        },
                        onLongClick = { if (customReady) guarded { customDelete = true } }
                    )
                    .padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = customActive,
                    onClick = {
                        guarded {
                            History.prefs.update {
                                it.copy(engine = Engine.LOCAL, localModelId = "custom", autoModel = false)
                            }
                        }
                    },
                    enabled = customReady,
                    colors = RadioButtonDefaults.colors(
                        selectedColor = Violet, unselectedColor = TextLow
                    ),
                    modifier = Modifier.size(36.dp)
                )
                Spacer(Modifier.width(2.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            UiText.customModelTitle, color = TextHigh,
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                        )
                        if (customActive) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                UiStrings.s003,
                                color = Mint, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(Mint.copy(alpha = 0.14f))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(
                        if (customExists == false) UiText.customFileMissing
                        else customPath.substringAfterLast('/'),
                        color = if (customExists == false) Coral else TextLow,
                        fontSize = 10.5.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    UiStrings.s099,
                    color = Coral, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Coral.copy(alpha = 0.10f))
                        .clickable { guarded { customDelete = true } }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { guarded { onPickModel() } }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.UploadFile, null, tint = Mint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                Text(UiStrings.s114, color = TextHigh, fontSize = 12.5.sp)
                Text(
                    when {
                        importingCustom -> UiText.importingCustomModel
                        prefs.customModelPath != null -> prefs.customModelPath!!.substringAfterLast('/')
                        else -> UiStrings.s083
                    },
                    color = TextLow, fontSize = 10.5.sp
                )
            }
        }
        if (customDelete) {
            AlertDialog(
                onDismissRequest = { customDelete = false },
                title = { Text(UiStrings.s099) },
                text = {
                    Text(
                        if (UiStrings.isEnglish) "Delete the imported custom model file?"
                        else "Hapus berkas model kustom yang diimpor?"
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (id.notula.app.core.SessionGuard.isBusy()) {
                            Toast.makeText(ctx, UiStrings.s108, Toast.LENGTH_SHORT).show()
                        } else {
                            customDelete = false
                            scope.launch {
                                withContext(NonCancellable) {
                                    val oldPath = History.prefs.prefs.customModelPath
                                    val deleted = withContext(Dispatchers.IO) {
                                        val f = oldPath?.let { java.io.File(it) }
                                        if (f == null || !f.exists()) true
                                        else {
                                            val allowed = runCatching {
                                                val nameOk = f.name.matches(
                                                    Regex("""custom-\d+\.bin(\.tmp)?""")
                                                )
                                                val roots = id.notula.app.core.ModelPaths
                                                    .candidates(ctx)
                                                    .map { it.canonicalFile }
                                                    .toSet()
                                                val parent = f.canonicalFile.parentFile
                                                nameOk && parent != null && parent in roots
                                            }.getOrDefault(false)
                                            allowed && f.delete()
                                        }
                                    }
                                    if (deleted) {
                                        val next = withContext(Dispatchers.IO) {
                                            LocalModels.ALL.firstOrNull {
                                                ModelManager.isInstalled(ctx, it.id)
                                            }?.id ?: "base"
                                        }
                                        History.prefs.update {
                                            it.copy(
                                                customModelPath = null,
                                                localModelId = if (it.localModelId == "custom") next
                                                else it.localModelId,
                                                autoModel = if (it.localModelId == "custom") false
                                                else it.autoModel
                                            )
                                        }
                                    } else {
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(
                                                ctx,
                                                if (UiStrings.isEnglish) "Could not delete the model file"
                                                else "Gagal menghapus berkas model",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                    }
                                }
                                modelsRev++
                            }
                        }
                    }) { Text(UiStrings.s099, color = Coral) }
                },
                dismissButton = {
                    TextButton(onClick = { customDelete = false }) { Text(UiStrings.s029) }
                },
                containerColor = Surface1
            )
        }
        if (progress.error != null) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(progress.error ?: "", color = Coral, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Text(
                    UiStrings.s315, color = VioletSoft, fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { ModelManager.clearMessage() }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }

    }

    deleteRequest?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteRequest = null },
            title = { Text(UiStrings.s364.format(target.title)) },
            text = {
                Text(UiStrings.s359.format(target.sizeMb))
            },
            confirmButton = {
                TextButton(onClick = {
                    if (id.notula.app.core.SessionGuard.isBusy()) {
                        Toast.makeText(
                            ctx,
                            if (id.notula.app.core.SessionGuard.isLocalTaskActive())
                                UiText.modelTaskBusy else UiStrings.s108,
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        deleteRequest = null
                        scope.launch {
                            withContext(NonCancellable) {
                                val deleted = withContext(Dispatchers.IO) {
                                    ModelManager.delete(ctx, target.id) &&
                                        !ModelManager.isInstalled(
                                            ctx, target.id, ignoreCorrupt = true
                                        )
                                }
                                if (deleted) {
                                    val next = withContext(Dispatchers.IO) {
                                        LocalModels.ALL.firstOrNull {
                                            it.id != target.id && ModelManager.isInstalled(ctx, it.id)
                                        }?.id
                                    }
                                    History.prefs.update {
                                        it.copy(
                                            localModelId = if (it.localModelId == target.id) {
                                                next ?: recommended.id
                                            } else it.localModelId,
                                            bestModelId = if (it.bestModelId == target.id) {
                                                null
                                            } else it.bestModelId,
                                            autoModel = if (
                                                it.localModelId == target.id ||
                                                it.bestModelId == target.id
                                            ) false else it.autoModel
                                        )
                                    }
                                } else {
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(
                                            ctx,
                                            if (UiStrings.isEnglish) "Could not delete the model file"
                                            else "Gagal menghapus berkas model",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                            modelsRev++
                        }
                    }
                }) { Text(UiStrings.s099, color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { deleteRequest = null }) { Text(UiStrings.s029) }
            },
            containerColor = id.notula.app.ui.theme.Surface1
        )
    }

    if (confirmQwenDelete) {
        AlertDialog(
            onDismissRequest = { confirmQwenDelete = false },
            title = { Text(UiStrings.s100) },
            text = { Text(UiStrings.s046) },
            confirmButton = {
                TextButton(onClick = {
                    if (id.notula.app.core.SessionGuard.isBusy()) {
                        Toast.makeText(
                            ctx,
                            if (id.notula.app.core.SessionGuard.isLocalTaskActive())
                                UiText.modelTaskBusy else UiStrings.s108,
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        confirmQwenDelete = false
                        scope.launch {
                            withContext(NonCancellable) {
                                val deleted = withContext(Dispatchers.IO) {
                                    QwenManager.delete(ctx) &&
                                        !QwenManager.isInstalled(ctx, ignoreCorrupt = true)
                                }
                                if (deleted) {
                                    History.prefs.update {
                                        if (it.engine == Engine.QWEN) it.copy(engine = Engine.LOCAL) else it
                                    }
                                } else {
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(
                                            ctx,
                                            if (UiStrings.isEnglish) "Could not delete the model files"
                                            else "Gagal menghapus berkas model",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                            modelsRev++
                        }
                    }
                }) { Text(UiStrings.s099, color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { confirmQwenDelete = false }) { Text(UiStrings.s029) }
            },
            containerColor = id.notula.app.ui.theme.Surface1
        )
    }
}


@Composable
private fun StorageChoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Violet.copy(alpha = 0.12f) else Surface2.copy(alpha = 0.5f))
            .border(
                1.dp,
                if (selected) Violet.copy(alpha = 0.5f) else Line.copy(alpha = 0.5f),
                RoundedCornerShape(12.dp)
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = if (selected) VioletSoft else TextLow
            )
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextHigh, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = TextLow, fontSize = 10.sp, lineHeight = 14.sp)
        }
    }
    Spacer(Modifier.height(6.dp))
}

/** Snapshot status model dari IO agar komposisi tidak menyentuh disk/SAF/IPC. */
private data class LocalModelUiState(
    val installed: Boolean = false,
    val partial: Boolean = false,
    val partialBytes: Long = 0L,
    val canLoad: Boolean = true
)

private data class LocalModelsUiState(
    val safFolderName: String? = null,
    val safAccessOk: Boolean = true,
    val models: Map<String, LocalModelUiState> = emptyMap(),
    val qwenInstalled: Boolean = false,
    val qwenPartial: Boolean = false,
    val qwenVerified: Boolean = false,
    val qwenBytes: Long = 0L,
    // true sampai snapshot pertama tiba: jangan tampilkan peringatan RAM palsu.
    val qwenSupported: Boolean = true,
    val qwenArm64: Boolean = true
)

/** MB satu desimal: unduhan <1 MB / total 0 tidak lagi tampil "0 / 0 MB". */
private fun mbText(bytes: Long): String =
    String.format(Locale.US, "%.1f", bytes.coerceAtLeast(0L) / 1048576.0)

/** MB bulat ke atas untuk label yang menerima Long (0 tetap 0). */
private fun mbCeil(bytes: Long): Long =
    if (bytes <= 0L) 0L else (bytes + 1048575L) / 1048576L
