package id.notula.app.ui

import android.Manifest
import android.app.AppOpsManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import id.notula.app.BuildConfig
import id.notula.app.capture.Tracker
import id.notula.app.core.Engine
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.Prefs
import id.notula.app.ui.theme.Amber
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Mint
import id.notula.app.ui.theme.Surface2
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.VioletSoft
import java.util.Locale

private val AUDIO_LANGS = listOf(
    "auto", "id", "en", "ms", "ar", "zh", "ja", "ko", "es", "fr",
    "de", "pt", "ru", "hi", "th", "vi", "tr", "nl", "it", "fil", "jv", "su"
)

private val STEP_TITLES = listOf(
    "Bahasa audio",
    "Bahasa output",
    "Mesin transkripsi",
    "Model & API key",
    "Sumber suara",
    "Izin aplikasi",
    "Fitur & tampilan",
    "Ringkasan"
)

private val STEP_SUBTITLES = listOf(
    "Bahasa yang akan kamu ucapkan. Ini dipaksa ke model (Whisper, Qwen, dan API) supaya kata pendek tidak salah deteksi.",
    "Bahasa teks transkrip yang kamu baca. Transkrip bisa otomatis diterjemahkan ke sini.",
    "Lokal berjalan penuh di HP; API memakai internet. Semua bisa diganti kapan saja di tab Atur.",
    "Unduh model lokal sekarang, atau tempel API key milikmu. Bisa juga dilewati dan diatur nanti.",
    "Dari mana suara ditangkap: mikrofon, audio aplikasi lain, atau keduanya.",
    "Mikrofon wajib untuk transkrip. Izin lain bisa diberikan sekarang atau nanti di Pengaturan.",
    "Deteksi bunyi, pengenalan pembicara, overlay, dan tampilan transkrip.",
    "Periksa pilihanmu. Semua bisa diubah kapan saja di tab Atur."
)

/**
 * Wizard pertama kali jalan: pengguna menyetel semua pengaturan utama
 * (dimulai dari bahasa) sebelum masuk ke layar utama. Muncul hanya bila
 * `prefs.onboardingDone == false` (instalasi bersih, atau dijalankan ulang
 * dari Pengaturan > Tentang).
 */
@Composable
fun OnboardingWizard(
    prefs: Prefs,
    permTick: Int,
    onRequestPermissions: () -> Unit,
    onOpenApps: () -> Unit,
    onPickModel: () -> Unit,
    onDownloadModel: (String) -> Unit
) {
    val ctx = LocalContext.current
    var step by remember { mutableIntStateOf(0) }
    val total = STEP_TITLES.size

    // Praseleksi bahasa audio dari bahasa perangkat bila didukung.
    LaunchedEffect(Unit) {
        if (prefs.language == "auto") {
            val dev = Locale.getDefault().language.lowercase().let { lang ->
                when (lang) {
                    "in" -> "id"
                    "tl" -> "fil"
                    else -> lang
                }
            }
            if (dev in AUDIO_LANGS) {
                History.prefs.update { it.copy(language = dev) }
            }
        }
    }

    fun finish() {
        if (prefs.engine == Engine.LOCAL &&
            !LocalModels.isComplete(LocalModels.fileFor(ctx, prefs.localModelId), prefs.localModelId)
        ) {
            onDownloadModel(prefs.localModelId)
        }
        History.prefs.update { it.copy(onboardingDone = true) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Selamat datang di Notula", color = VioletSoft, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (step < total - 1) {
                Text(
                    "Lewati wizard",
                    color = TextLow,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { History.prefs.update { it.copy(onboardingDone = true) } }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(STEP_TITLES[step], color = TextHigh, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(5.dp))
        Text(STEP_SUBTITLES[step], color = TextMid, fontSize = 12.5.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(12.dp))
        // Progress bar
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Surface2)
        ) {
            Box(
                Modifier
                    .fillMaxWidth((step + 1).toFloat() / total)
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Mint)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text("Langkah ${step + 1} dari $total", color = TextLow, fontSize = 11.sp)

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (step) {
                0 -> AudioLanguageStep(prefs)
                1 -> OutputLanguageStep(prefs)
                2 -> EngineStep(prefs)
                3 -> ModelStep(
                    prefs = prefs,
                    onDownloadModel = onDownloadModel,
                    onPickModel = onPickModel
                )
                4 -> SourceStep(prefs = prefs, onOpenApps = onOpenApps)
                5 -> PermissionStep(
                    permTick = permTick,
                    onRequestPermissions = onRequestPermissions
                )
                6 -> FeaturesStep(prefs)
                else -> SummaryStep(prefs)
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (step > 0) {
                Text(
                    "Kembali",
                    color = TextMid,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface2)
                        .border(1.dp, Line.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                        .clickable { step-- }
                        .padding(horizontal = 18.dp, vertical = 13.dp)
                )
                Spacer(Modifier.width(10.dp))
            }
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Mint)
                    .clickable {
                        if (step == total - 1) finish() else step++
                    }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (step == total - 1) "Selesai — mulai menggunakan Notula" else "Lanjut",
                    color = Color(0xFF0B0B12),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AudioLanguageStep(prefs: Prefs) {
    SectionCard(title = "Bahasa yang diucapkan", accent = Mint) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            AUDIO_LANGS.forEach { code ->
                WizardChip(
                    label = languageLabel(code),
                    active = prefs.language == code,
                    onClick = { History.prefs.update { it.copy(language = code) } }
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Pemilihan manual lebih akurat untuk kata pendek (mis. “tolong”). “Otomatis” membiarkan model menebak sendiri.",
            color = TextLow, fontSize = 11.sp, lineHeight = 16.sp
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OutputLanguageStep(prefs: Prefs) {
    SectionCard(title = "Bahasa teks transkrip", subtitle = "Transkrip diterjemahkan ke bahasa ini.", accent = Mint) {
        val langs = listOf(
            "same" to "Sama dengan audio",
            "id" to "Indonesia",
            "en" to "English",
            "ms" to "Melayu"
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            langs.forEach { (code, label) ->
                WizardChip(
                    label = label,
                    active = prefs.outputLanguage == code,
                    onClick = { History.prefs.update { it.copy(outputLanguage = code) } }
                )
            }
        }
        if (prefs.outputLanguage != "same") {
            Spacer(Modifier.height(12.dp))
            WizardSwitchRow(
                title = "Selalu terjemahkan",
                subtitle = "Jika mati: hanya aksara non-Latin yang diterjemahkan",
                checked = prefs.translateAlways,
                onChange = { v -> History.prefs.update { it.copy(translateAlways = v) } }
            )
            Spacer(Modifier.height(10.dp))
            Text("Mesin terjemahan", color = TextMid, fontSize = 11.5.sp)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                listOf(
                    "auto" to "Otomatis",
                    "google" to "Google (online)",
                    "mlkit" to "ML Kit (offline)"
                ).forEach { (id, label) ->
                    WizardChip(
                        label = label,
                        active = prefs.translationEngine == id,
                        onClick = { History.prefs.update { it.copy(translationEngine = id) } }
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "Otomatis: Google Translate (butuh internet) lalu ML Kit offline bila gagal. Hanya teks yang dikirim, bukan audio.",
                color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp
            )
        }
        if (prefs.outputLanguage != "same" && prefs.language == "auto") {
            Spacer(Modifier.height(12.dp))
            Text(
                "Bahasa audio masih Otomatis — model bisa salah deteksi pada kata pendek. Paksa bahasa audio sesuai bahasa output:",
                color = Amber, fontSize = 11.sp, lineHeight = 16.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Paksa bahasa audio: " + when (prefs.outputLanguage) {
                    "en" -> "English"
                    "ms" -> "Melayu"
                    else -> "Indonesia"
                },
                color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(Mint.copy(alpha = 0.12f))
                    .clickable { History.prefs.update { it.copy(language = prefs.outputLanguage) } }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun EngineStep(prefs: Prefs) {
    SectionCard(title = "Pilih mesin transkripsi", accent = Mint) {
        val engines = Engine.entries.filter {
            it != Engine.QWEN &&
                (it != Engine.BUILTIN || (BuildConfig.PUBLIC_BUILD && BuildConfig.GROQ_API_KEY.isNotBlank()))
        }
        engines.forEach { engine ->
            val active = prefs.engine == engine || (engine == Engine.LOCAL && prefs.engine == Engine.QWEN)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (active) Mint.copy(alpha = 0.12f) else Surface2.copy(alpha = 0.55f))
                    .border(
                        1.dp,
                        if (active) Mint.copy(alpha = 0.5f) else Line.copy(alpha = 0.6f),
                        RoundedCornerShape(14.dp)
                    )
                    .clickable { History.prefs.update { it.copy(engine = engine) } }
                    .padding(horizontal = 13.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(engine.title, color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(engine.blurb, color = TextLow, fontSize = 11.sp)
                }
                if (active) {
                    Text("Dipakai", color = Mint, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Rekomendasi: mulai dengan Lokal (privasi penuh, sekali unduh). Mesin API butuh kunci API sendiri di langkah berikutnya.",
            color = TextLow, fontSize = 11.sp, lineHeight = 16.sp
        )
    }
}

@Composable
private fun ModelStep(
    prefs: Prefs,
    onDownloadModel: (String) -> Unit,
    onPickModel: () -> Unit
) {
    val ctx = LocalContext.current
    val engine = prefs.engine
    if (engine == Engine.LOCAL || engine == Engine.QWEN) {
        LocalModelsCard(
            prefs = prefs,
            onDownloadModel = onDownloadModel,
            onPickModel = onPickModel
        )
    } else if (engine == Engine.ANDROID) {
        SectionCard(title = "Android on-device", accent = Mint) {
            Text(
                "Mesin bawaan Android: instan dan gratis, tanpa unduhan. Hanya bekerja untuk mode Mikrofon (tidak untuk audio aplikasi).",
                color = TextMid, fontSize = 12.sp, lineHeight = 17.sp
            )
        }
    } else if (engine == Engine.BUILTIN) {
        SectionCard(title = engine.title, accent = Mint) {
            Text(
                "Model bawaan aplikasi (Groq). Butuh internet, tanpa API key — langsung bisa dipakai.",
                color = TextMid, fontSize = 12.sp, lineHeight = 17.sp
            )
        }
    } else {
        SectionCard(
            title = "${engine.title} — API key",
            subtitle = "Kunci disimpan hanya di HP kamu dan hanya dikirim ke penyedia API. Boleh dikosongkan dulu dan diisi nanti di tab Atur.",
            accent = Mint
        ) {
            if (engine == Engine.CUSTOM) {
                OutlinedTextField(
                    value = prefs.customBaseUrl,
                    onValueChange = { v -> History.prefs.update { it.copy(customBaseUrl = v) } },
                    label = { Text("Base URL", fontSize = 12.sp) },
                    placeholder = { Text("https://server-kamu/v1", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
            }
            if (engine.needsKey) {
                OutlinedTextField(
                    value = prefs.keyOf(engine),
                    onValueChange = { v -> History.prefs.setKey(engine, v) },
                    label = { Text("API key", fontSize = 12.sp) },
                    placeholder = { Text(engine.keyHint, fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Key, null, tint = TextLow, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (engine.docsUrl.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "Dapatkan API key di ${engine.title}",
                    color = VioletSoft, fontSize = 12.sp,
                    modifier = Modifier.clickable {
                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(engine.docsUrl))) }
                    }
                )
            }
        }
    }
}

@Composable
private fun SourceStep(prefs: Prefs, onOpenApps: () -> Unit) {
    val ctx = LocalContext.current
    SectionCard(title = "Sumber suara", subtitle = "Mic, audio aplikasi lain, atau keduanya.", accent = Mint) {
        ModeChips(
            selected = prefs.mode,
            onSelect = { m -> History.prefs.update { it.copy(mode = m) } }
        )
        Spacer(Modifier.height(6.dp))
        Text(prefs.mode.tagline, color = TextLow, fontSize = 11.sp)
        Spacer(Modifier.height(14.dp))
        WizardSwitchRow(
            title = "Batasi ke aplikasi tertentu",
            subtitle = "Hanya transkripsikan audio dari aplikasi yang dipilih",
            checked = prefs.filterApps,
            onChange = { v -> History.prefs.update { it.copy(filterApps = v) } }
        )
        if (prefs.filterApps) {
            Spacer(Modifier.height(8.dp))
            Text(
                if (prefs.selectedApps.isEmpty()) "Belum ada aplikasi dipilih — semua aplikasi ditranskripsikan."
                else "${prefs.selectedApps.size} aplikasi dipilih.",
                color = TextLow, fontSize = 11.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Pilih aplikasi",
                color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(Mint.copy(alpha = 0.12f))
                    .clickable { onOpenApps() }
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }
        Spacer(Modifier.height(12.dp))
        val detectGranted = if (BuildConfig.PLAY) usageAccessGranted(ctx) else Tracker.isServiceEnabled(ctx)
        Text(
            if (detectGranted) "Deteksi aplikasi aktif."
            else if (BuildConfig.PLAY) "Deteksi aplikasi butuh Akses Penggunaan (Usage Access) — opsional, bisa diberikan nanti."
            else "Deteksi aplikasi butuh layanan aksesibilitas Notula — opsional, bisa diberikan nanti.",
            color = if (detectGranted) Mint else TextLow,
            fontSize = 11.sp, lineHeight = 16.sp
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Buka pengaturan deteksi aplikasi",
            color = VioletSoft, fontSize = 12.sp,
            modifier = Modifier.clickable {
                runCatching {
                    ctx.startActivity(
                        Intent(
                            if (BuildConfig.PLAY) Settings.ACTION_USAGE_ACCESS_SETTINGS
                            else Settings.ACTION_ACCESSIBILITY_SETTINGS
                        )
                    )
                }
            }
        )
    }
}

@Composable
private fun PermissionStep(permTick: Int, onRequestPermissions: () -> Unit) {
    val ctx = LocalContext.current
    // permTick dibaca agar status izin segar setiap kembali dari Pengaturan sistem.
    val tick = permTick
    val micGranted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    val notifGranted = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    val overlayGranted = Settings.canDrawOverlays(ctx)

    SectionCard(title = "Izin aplikasi", subtitle = "Mikrofon wajib. Izin lain bersifat opsional.", accent = Mint) {
        WizardPermRow(
            title = "Mikrofon",
            granted = micGranted,
            actionLabel = "Berikan",
            onAction = onRequestPermissions
        )
        if (Build.VERSION.SDK_INT >= 33) {
            WizardPermRow(
                title = "Notifikasi",
                granted = notifGranted,
                actionLabel = "Berikan",
                onAction = onRequestPermissions
            )
        }
        WizardPermRow(
            title = "Tampil di atas aplikasi (overlay)",
            granted = overlayGranted,
            actionLabel = "Berikan",
            onAction = {
                runCatching {
                    ctx.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + ctx.packageName)
                        )
                    )
                }
            }
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "Overlay hanya perlu bila kamu ingin caption mengambang di atas aplikasi lain. Semua izin bisa diubah kapan saja di tab Atur.",
            color = TextLow, fontSize = 11.sp, lineHeight = 16.sp
        )
        if (tick < 0) Text("") // cegah warning parameter tak terpakai
    }
}

@Composable
private fun FeaturesStep(prefs: Prefs) {
    SectionCard(title = "Deteksi bunyi", accent = Amber) {
        WizardSwitchRow(
            title = "Aktifkan deteksi bunyi",
            subtitle = "Berjalan di perangkat (YAMNet): hujan, benturan, tepuk tangan ditandai sebagai bunyi non-ucapan.",
            checked = prefs.soundDetection,
            accent = Amber,
            onChange = { v -> History.prefs.update { it.copy(soundDetection = v) } }
        )
        if (prefs.soundDetection) {
            Spacer(Modifier.height(6.dp))
            SliderRow(
                label = "Sensitivitas",
                value = prefs.soundThreshold,
                range = 0.2f..0.7f,
                valueText = "${(prefs.soundThreshold * 100).toInt()}%"
            ) { v -> History.prefs.update { it.copy(soundThreshold = v) } }
        }
    }
    SectionCard(title = "Pembicara", accent = Mint) {
        WizardSwitchRow(
            title = "Kenali pembicara",
            subtitle = "Label suara pria/wanita dari pitch; nama muncul bila profilnya tersimpan.",
            checked = prefs.speakerId,
            onChange = { v -> History.prefs.update { it.copy(speakerId = v) } }
        )
        if (prefs.speakerId) {
            Spacer(Modifier.height(10.dp))
            WizardSwitchRow(
                title = "Kelompokkan pembicara tak dikenal",
                subtitle = "Beri label Pria 1, Wanita 2, … agar bisa dibedakan lalu dinamai.",
                checked = prefs.diarize,
                onChange = { v -> History.prefs.update { it.copy(diarize = v) } }
            )
        }
        if (prefs.speakerId && prefs.diarize) {
            Spacer(Modifier.height(8.dp))
            SliderRow(
                label = "Kepekaan pengelompokan",
                value = prefs.diarizeThreshold,
                range = 0.25f..0.65f,
                valueText = "${(prefs.diarizeThreshold * 100).toInt()}%"
            ) { v -> History.prefs.update { it.copy(diarizeThreshold = v) } }
        }
    }
    SectionCard(title = "Overlay & tampilan", accent = Mint) {
        WizardSwitchRow(
            title = "Caption mengambang (overlay)",
            subtitle = "Tampilkan transkrip di atas film, video, atau aplikasi lain. Butuh izin overlay.",
            checked = prefs.overlayEnabled,
            onChange = { v -> History.prefs.update { it.copy(overlayEnabled = v) } }
        )
        Spacer(Modifier.height(10.dp))
        WizardSwitchRow(
            title = "Tampilkan waktu",
            subtitle = "Stempel waktu di setiap baris transkrip",
            checked = prefs.showTimestamps,
            onChange = { v -> History.prefs.update { it.copy(showTimestamps = v) } }
        )
        Spacer(Modifier.height(10.dp))
        WizardSwitchRow(
            title = "Gulir otomatis",
            subtitle = "Selalu ikuti baris terbaru",
            checked = prefs.autoScroll,
            onChange = { v -> History.prefs.update { it.copy(autoScroll = v) } }
        )
        Spacer(Modifier.height(10.dp))
        WizardSwitchRow(
            title = "Layar tetap menyala",
            subtitle = "Saat merekam berlangsung",
            checked = prefs.keepScreenOn,
            onChange = { v -> History.prefs.update { it.copy(keepScreenOn = v) } }
        )
    }
}

@Composable
private fun SummaryStep(prefs: Prefs) {
    val ctx = LocalContext.current
    SectionCard(title = "Pilihanmu", accent = Mint) {
        val rows = listOf(
            "Bahasa audio" to languageLabel(prefs.language),
            "Bahasa output" to when (prefs.outputLanguage) {
                "same" -> "Sama dengan audio"
                "en" -> "English"
                "ms" -> "Melayu"
                else -> "Indonesia"
            },
            "Mesin" to prefs.engine.title,
            "Model lokal" to if (prefs.engine == Engine.LOCAL || prefs.engine == Engine.QWEN) {
                if (prefs.engine == Engine.QWEN) "Qwen3-ASR" else prefs.localModelLabel
            } else "—",
            "Sumber suara" to prefs.mode.label,
            "Filter aplikasi" to if (prefs.filterApps) {
                if (prefs.selectedApps.isEmpty()) "Aktif (semua aplikasi)" else "Aktif (${prefs.selectedApps.size} aplikasi)"
            } else "Nonaktif",
            "Deteksi bunyi" to if (prefs.soundDetection) "Aktif" else "Nonaktif",
            "Kenali pembicara" to if (prefs.speakerId) "Aktif" else "Nonaktif",
            "Overlay" to if (prefs.overlayEnabled) "Aktif" else "Nonaktif"
        )
        rows.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text(label, color = TextLow, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(value, color = TextHigh, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(8.dp))
        val localReady = prefs.engine != Engine.LOCAL ||
            LocalModels.isComplete(LocalModels.fileFor(ctx, prefs.localModelId), prefs.localModelId)
        Text(
            when {
                prefs.engine == Engine.LOCAL && !localReady ->
                    "Model lokal belum terunduh — pengunduhan dimulai otomatis setelah wizard selesai."
                prefs.engine.needsKey && prefs.keyOf(prefs.engine).isBlank() ->
                    "API key ${prefs.engine.title} belum diisi — kamu akan diarahkan ke Pengaturan bila mencoba merekam."
                else -> "Semuanya siap. Tekan tombol di bawah untuk mulai."
            },
            color = TextMid, fontSize = 11.5.sp, lineHeight = 17.sp
        )
    }
}

@Composable
private fun WizardChip(label: String, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) Mint.copy(alpha = 0.16f) else Surface2)
            .border(
                1.dp,
                if (active) Mint.copy(alpha = 0.5f) else Line.copy(alpha = 0.6f),
                RoundedCornerShape(10.dp)
            )
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            label,
            color = if (active) Mint else TextMid,
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@Composable
private fun WizardSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: Color = Mint,
    onChange: (Boolean) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextHigh, fontSize = 13.sp)
            Text(subtitle, color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF0B0B12),
                checkedTrackColor = accent,
                uncheckedTrackColor = Surface2,
                uncheckedBorderColor = Line
            )
        )
    }
}

@Composable
private fun WizardPermRow(title: String, granted: Boolean, actionLabel: String, onAction: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (granted) Mint.copy(alpha = 0.08f) else Amber.copy(alpha = 0.08f))
            .border(
                1.dp,
                if (granted) Mint.copy(alpha = 0.25f) else Amber.copy(alpha = 0.25f),
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextHigh, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            Text(
                if (granted) "Diberikan" else "Belum diberikan",
                color = if (granted) Mint else Amber,
                fontSize = 11.sp
            )
        }
        if (!granted) {
            Text(
                actionLabel,
                color = VioletSoft,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(VioletSoft.copy(alpha = 0.14f))
                    .clickable { onAction() }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
    }
}

/** Cek Usage Access tanpa bergantung pada UsageTracker (agar file ini tetap
 *  kompak); pola yang sama dengan UsageTracker.hasAccess. */
private fun usageAccessGranted(context: android.content.Context): Boolean = runCatching {
    val ops = context.getSystemService(android.content.Context.APP_OPS_SERVICE) as AppOpsManager
    ops.checkOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS,
        Process.myUid(),
        context.packageName
    ) == AppOpsManager.MODE_ALLOWED
}.getOrDefault(false)
