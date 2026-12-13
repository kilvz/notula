package id.notula.app.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.content.Intent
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
import id.notula.app.ui.theme.Surface2
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Isi kartu "Lokal" di Pengaturan: model Whisper + Qwen3-ASR dalam satu tempat,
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

    var deleteRequest by remember { mutableStateOf<LocalModels.Model?>(null) }
    var modelsRev by remember { mutableIntStateOf(0) }
    var confirmQwenDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var publicStorage by remember { mutableStateOf(ModelPaths.isPublicActive()) }
    var safScanMsg by remember { mutableStateOf<String?>(null) }
    val captureStatus by id.notula.app.core.SessionBus.status.collectAsStateWithLifecycle()
    val fileJob by id.notula.app.stt.FileJob.state.collectAsStateWithLifecycle()
    val sessionBusy = captureStatus == id.notula.app.core.CaptureStatus.RUNNING ||
        captureStatus == id.notula.app.core.CaptureStatus.STARTING || fileJob.active
    // Operasi yang mengubah berkas model saat sesi berjalan bisa membuat
    // engine native crash (berkas dipakai/diganti). Minta berhenti dulu.
    fun guarded(action: () -> Unit) {
        if (sessionBusy) {
            Toast.makeText(ctx, "Hentikan transkripsi dulu untuk mengubah model.", Toast.LENGTH_SHORT).show()
        } else {
            action()
        }
    }
    val safFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            History.prefs.update {
                it.copy(storageChoice = "saf", storageTreeUri = uri.toString())
            }
            scope.launch {
                val found = withContext(Dispatchers.IO) {
                    runCatching { ModelPaths.adoptExistingSafModels(ctx) }.getOrDefault(0)
                }
                // Model sudah ada di folder: hentikan unduhan yang mungkin
                // sudah berjalan ke penyimpanan internal.
                if (found > 0) runCatching { ModelManager.cancel() }
                modelsRev++
                safScanMsg = if (found > 0) {
                    "Ditemukan $found model di folder — tidak perlu unduh ulang."
                } else {
                    "Folder dipilih. Belum ada model lengkap di dalamnya."
                }
            }
        }
    }
    val safFolderName = remember(prefs.storageTreeUri) {
        prefs.storageTreeUri?.let { tree ->
            runCatching {
                DocumentFile.fromTreeUri(ctx, Uri.parse(tree))?.name
            }.getOrNull()
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                publicStorage = ModelPaths.isPublicActive()
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    var verifying by remember { mutableStateOf(false) }
    var verifyMsg by remember { mutableStateOf<String?>(null) }

    val recommended = remember(ctx) { LocalModels.recommended(ctx) }
    val profile = remember(ctx) { id.notula.app.core.DeviceDetect.profile(ctx) }

    SectionCard(
        title = "Lokal · Whisper & Qwen",
        subtitle = "Pilih satu model (Whisper atau Qwen). Radio = dipakai, Hapus = buang berkas.",
        accent = Mint
    ) {
        Text(
            when {
                prefs.engine == Engine.QWEN && QwenManager.isInstalled(ctx) -> "Mesin aktif: Qwen3-ASR"
                prefs.engine == Engine.LOCAL -> "Mesin aktif: Whisper " +
                    (LocalModels.byId(prefs.localModelId)?.title ?: prefs.localModelId)
                else -> "Mesin lokal: pilih radio di bawah"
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
                Text("Perangkat terdeteksi", color = TextHigh, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                Text(profile.summary(), color = TextLow, fontSize = 10.sp, lineHeight = 14.sp)
                Text(profile.reason(), color = Mint, fontSize = 10.sp)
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
                Text("Penyimpanan model", color = TextHigh, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    when {
                        publicStorage -> "Publik: /Notula/models — aman saat update/reinstall"
                        BuildConfig.PLAY && prefs.storageChoice == "saf" ->
                            "Folder pilihan: ${safFolderName ?: "—"} — tetap ada saat uninstall"
                        BuildConfig.PLAY && prefs.storageChoice == "external" ->
                            "Kartu SD: Android/data — tetap saat update, hilang saat uninstall"
                        else -> "Internal aplikasi — hilang jika aplikasi di-uninstall"
                    },
                    color = if (publicStorage ||
                        (BuildConfig.PLAY && prefs.storageChoice != "internal")
                    ) Mint else Coral,
                    fontSize = 10.sp
                )
            }
            if (!publicStorage && !BuildConfig.PLAY) {
                Text(
                    "Izinkan",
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
            Text("Lokasi penyimpanan model", color = TextHigh, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            StorageChoiceRow(
                title = "Internal aplikasi",
                subtitle = "Di folder data aplikasi (default).",
                selected = prefs.storageChoice == "internal"
            ) {
                History.prefs.update { it.copy(storageChoice = "internal") }
            }
            StorageChoiceRow(
                title = "Kartu SD (folder aplikasi)",
                subtitle = "Di Android/data aplikasi ini — terlihat dari PC, tetap ada saat update (hilang bila di-uninstall).",
                selected = prefs.storageChoice == "external"
            ) {
                History.prefs.update { it.copy(storageChoice = "external") }
            }
            StorageChoiceRow(
                title = "Folder pilihan di SDcard",
                subtitle = safFolderName?.let { "Folder terpilih: $it" }
                    ?: "Pilih folder sendiri (mis. Notula) lewat pemilih sistem.",
                selected = prefs.storageChoice == "saf"
            ) {
                safFolderLauncher.launch(null)
            }
            if (prefs.storageChoice == "saf") {
                val accessOk = remember(prefs.storageTreeUri, modelsRev) {
                    ModelPaths.safAccessValid(ctx)
                }
                Spacer(Modifier.height(6.dp))
                if (!accessOk) {
                    Text(
                        "Izin folder hilang (mis. setelah uninstall). Pilih ulang folder di atas — " +
                            "model yang sudah ada akan langsung terdeteksi, tanpa unduh ulang.",
                        color = Amber, fontSize = 10.sp, lineHeight = 14.sp
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Pindai ulang folder",
                        color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Mint.copy(alpha = 0.12f))
                            .clickable {
                                scope.launch {
                                    val found = withContext(Dispatchers.IO) {
                                        runCatching { ModelPaths.adoptExistingSafModels(ctx) }.getOrDefault(0)
                                    }
                                    if (found > 0) runCatching { ModelManager.cancel() }
                                    modelsRev++
                                    safScanMsg = if (found > 0) "Ditemukan $found model di folder." else
                                        "Tidak ada model lengkap di folder ini."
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
                "Saat mengunduh dan memakai model dari folder pilihan, aplikasi menyiapkan salinan " +
                    "sementara di internal agar mesin dapat membacanya. Model yang sudah terunduh " +
                    "tetap terbaca dari lokasi sebelumnya (termasuk di subfolder models/).",
                color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
            )
        }

        Spacer(Modifier.height(10.dp))

        // ---------------- unduh otomatis (tanpa uji kecepatan) ----------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Unduh otomatis model sesuai HP", color = TextHigh, fontSize = 13.sp)
                Text(
                    "Rekomendasi: ${recommended.title} (${recommended.sizeMb} MB) · ${profile.tierLabel}",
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
                    History.prefs.update {
                        it.copy(engine = Engine.LOCAL, localModelId = recommended.id, autoModel = false)
                    }
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Check, null, tint = Mint, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                "Pakai rekomendasi perangkat",
                color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold
            )
        }
        if (progress.active) {
            Spacer(Modifier.height(8.dp))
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
                "${progress.downloaded / 1024 / 1024} / ${progress.total / 1024 / 1024} MB · ${progress.modelId}",
                color = TextLow, fontSize = 10.sp
            )
        }

        Spacer(Modifier.height(10.dp))
        DividerLine()
        Spacer(Modifier.height(8.dp))

        Text(
            "Ketuk radio untuk memilih model. Tahan baris atau ketuk Hapus untuk menghapus (ada konfirmasi).",
            color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
        )
        Spacer(Modifier.height(6.dp))

        // ---------------- daftar model Whisper ----------------
        LocalModels.ALL.forEach { m ->
            val installed = remember(m.id, modelsRev, progress.done) {
                ModelManager.isInstalled(ctx, m.id)
            }
            val downloading = progress.active && progress.modelId == m.id
            val selected = installed && prefs.engine == Engine.LOCAL &&
                prefs.localModelId == m.id && !prefs.autoModel
            val corrupt = prefs.corruptModels.contains(m.id)
            val verified = prefs.verifiedModels.contains(m.id)
            val partial = !installed && !downloading && ModelManager.hasPartial(ctx, m.id)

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
                            History.prefs.update {
                                it.copy(engine = Engine.LOCAL, localModelId = m.id, autoModel = false)
                            }
                        },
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
                            enabled = installed && !downloading,
                            onClick = {
                                History.prefs.update {
                                    it.copy(engine = Engine.LOCAL, localModelId = m.id, autoModel = false)
                                }
                            },
                            onLongClick = { if (installed && !downloading) guarded { deleteRequest = m } }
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
                                "AKTIF",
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
                    Text(m.note, color = TextLow, fontSize = 11.sp)
                    if (corrupt) {
                        Text("Checksum tidak cocok — unduh ulang", color = Coral, fontSize = 10.sp)
                    } else if (verified && installed) {
                        Text("✓ Terverifikasi (SHA-256)", color = Mint, fontSize = 9.5.sp)
                    } else if (partial) {
                        Text(
                            "Terputus: ${ModelManager.partialBytes(ctx, m.id) / 1024 / 1024} MB — bisa dilanjutkan",
                            color = Amber, fontSize = 10.sp
                        )
                    }
                    if (installed && !MemoryGuard.canLoad(ctx, m.id)) {
                        Text("RAM tidak cukup saat ini", color = Coral, fontSize = 10.sp)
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
                            "${(progress.fraction * 100).toInt()}% · ${progress.downloaded / 1024 / 1024} MB",
                            color = VioletSoft, fontSize = 10.5.sp
                        )
                    }
                }

                Spacer(Modifier.width(12.dp))
                when {
                    corrupt -> Text(
                        "Unduh ulang",
                        color = Amber,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Amber.copy(alpha = 0.12f))
                            .clickable { guarded { onDownloadModel(m.id) } }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                    partial -> Text(
                        "Lanjutkan",
                        color = Amber,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Amber.copy(alpha = 0.12f))
                            .clickable { guarded { onDownloadModel(m.id) } }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                    downloading -> Text(
                        "Batal",
                        color = Coral,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { ModelManager.cancel() }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                    installed -> Text(
                        "Hapus",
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
                        "Unduh",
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
        val qwenInstalled = QwenManager.isInstalled(ctx)
        val qwenPartial = QwenManager.isPartial(ctx)
        val qwenCorrupt = prefs.corruptModels.contains("qwen")
        val qwenVerified = prefs.verifiedModels.contains("qwen") || QwenManager.isVerified(ctx)
        val qwenSelected = prefs.engine == Engine.QWEN && qwenInstalled
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = qwenSelected,
                onClick = { History.prefs.update { it.copy(engine = Engine.QWEN) } },
                enabled = qwenInstalled,
                colors = RadioButtonDefaults.colors(selectedColor = Amber, unselectedColor = TextLow),
                modifier = Modifier.size(36.dp)
            )
            Spacer(Modifier.width(2.dp))
            Column(Modifier.weight(1f).padding(vertical = 3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Qwen3-ASR", color = if (qwenInstalled) TextHigh else TextMid, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Eksperimental",
                        color = Amber, fontSize = 8.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(Amber.copy(alpha = 0.13f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                    if (qwenSelected) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "AKTIF",
                            color = Amber, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(Amber.copy(alpha = 0.14f))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    "941 MB · lebih akurat, butuh arm64 & RAM ≥6 GB",
                    color = TextLow, fontSize = 11.sp
                )
                if (qwenCorrupt) {
                    Text("Checksum tidak cocok — unduh ulang", color = Coral, fontSize = 10.sp)
                } else if (qwenVerified && qwenInstalled) {
                    Text("✓ Terverifikasi (SHA-256)", color = Mint, fontSize = 9.5.sp)
                }
                if (qwenSelected) {
                    // badge AKTIF sudah ditampilkan di atas
                }
                if (!qwenInstalled) {
                    val mb = QwenManager.installedBytes(ctx) / 1024 / 1024
                    Text(
                        "${mb} / ${QwenManager.totalBytes / 1024 / 1024} MB terunduh" +
                            if (mb > 0) " — belum lengkap, tekan Lanjutkan" else "",
                        color = if (mb > 0) Amber else TextLow, fontSize = 10.sp
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            when {
                qwen.active -> Text(
                    "${(qwen.fraction * 100).toInt()}%",
                    color = Amber, fontSize = 11.5.sp
                )
                qwenCorrupt -> Text(
                    "Unduh ulang",
                    color = Amber, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Amber.copy(alpha = 0.10f))
                        .clickable { guarded { QwenManager.download(ctx) } }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
                qwenInstalled -> Text(
                    "Hapus",
                    color = Coral, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Coral.copy(alpha = 0.10f))
                        .clickable { guarded { confirmQwenDelete = true } }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                QwenManager.isSupported(ctx) -> Text(
                    if (qwenPartial) "Lanjutkan" else "Unduh",
                    color = Amber, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(Amber.copy(alpha = 0.10f))
                        .clickable { guarded { QwenManager.download(ctx) } }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                else -> Text(
                    if (!QwenManager.isArm64()) "Butuh arm64" else "RAM kurang",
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
                    "${qwen.downloaded / 1024 / 1024} / ${qwen.total / 1024 / 1024} MB" +
                        if (qwen.currentFile.isNotBlank()) " · ${qwen.currentFile}" else "",
                    color = TextLow, fontSize = 10.sp, modifier = Modifier.weight(1f)
                )
                Text(
                    "Batal", color = Coral, fontSize = 11.sp,
                    modifier = Modifier.clickable { QwenManager.cancel() }.padding(6.dp)
                )
            }
        }
        if (qwen.error != null) {
            Spacer(Modifier.height(4.dp))
            Text(qwen.error ?: "", color = Coral, fontSize = 10.5.sp)
        }

        Spacer(Modifier.height(6.dp))
        DividerLine()
        Spacer(Modifier.height(10.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable { onPickModel() }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.UploadFile, null, tint = Mint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                Text("Impor model .bin lain", color = TextHigh, fontSize = 12.5.sp)
                Text(
                    prefs.customModelPath?.let { "Aktif: ${it.substringAfterLast('/')}" }
                        ?: "GGML dari whisper.cpp, model fine-tune, dll.",
                    color = TextLow, fontSize = 10.5.sp
                )
            }
        }
        if (progress.error != null) {
            Spacer(Modifier.height(6.dp))
            Text(progress.error ?: "", color = Coral, fontSize = 11.sp)
        }

    }

    deleteRequest?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteRequest = null },
            title = { Text("Hapus model ${target.title}?") },
            text = {
                Text("Berkas ${target.sizeMb} MB akan dihapus dari HP. Kamu bisa mengunduhnya lagi kapan saja.")
            },
            confirmButton = {
                TextButton(onClick = {
                    ModelManager.delete(ctx, target.id)
                    if (prefs.localModelId == target.id || prefs.bestModelId == target.id) {
                        val next = LocalModels.ALL.firstOrNull {
                            it.id != target.id && ModelManager.isInstalled(ctx, it.id)
                        }?.id
                        History.prefs.update {
                            it.copy(
                                localModelId = next ?: it.localModelId,
                                bestModelId = if (it.bestModelId == target.id) null else it.bestModelId,
                                autoModel = false
                            )
                        }
                    }
                    deleteRequest = null
                    modelsRev++
                }) { Text("Hapus", color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { deleteRequest = null }) { Text("Batal") }
            },
            containerColor = id.notula.app.ui.theme.Surface1
        )
    }

    if (confirmQwenDelete) {
        AlertDialog(
            onDismissRequest = { confirmQwenDelete = false },
            title = { Text("Hapus model Qwen?") },
            text = { Text("Berkas ±941 MB akan dihapus. Kamu bisa mengunduhnya lagi nanti.") },
            confirmButton = {
                TextButton(onClick = {
                    QwenManager.delete(ctx)
                    if (prefs.engine == Engine.QWEN) {
                        History.prefs.update { it.copy(engine = Engine.LOCAL) }
                    }
                    confirmQwenDelete = false
                }) { Text("Hapus", color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { confirmQwenDelete = false }) { Text("Batal") }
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
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(
            selected = selected,
            onClick = onClick,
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
