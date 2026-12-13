package id.notula.app.ui

import android.content.Intent
import android.os.Build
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.notula.app.capture.Tracker
import id.notula.app.capture.UsageTracker
import id.notula.app.core.CaptureMode
import id.notula.app.core.Changelog
import android.widget.Toast
import id.notula.app.BuildConfig
import id.notula.app.update.UpdateChecker
import id.notula.app.update.UpdateState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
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
import id.notula.app.stt.LocalAutoTuner
import id.notula.app.stt.LocalBench
import id.notula.app.stt.ModelManager
import id.notula.app.stt.QwenManager
import id.notula.app.stt.SpeakerModel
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
    onToggleOverlay: () -> Unit = {},
    onOpenOverlay: () -> Unit = {},
    overlayActive: Boolean = false,
    overlayPermitted: Boolean = true,
    onRequestPermissions: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val modelProgress by ModelManager.progress.collectAsStateWithLifecycle()
    val bench by LocalBench.state.collectAsStateWithLifecycle()
    val tuner by LocalAutoTuner.state.collectAsStateWithLifecycle()
    val qwen by QwenManager.progress.collectAsStateWithLifecycle()
    val a11yEnabled by Tracker.enabled.collectAsStateWithLifecycle()
    var confirmReset by remember { mutableStateOf(false) }
    var showModelPicker by remember { mutableStateOf(false) }
    var deleteRequest by remember { mutableStateOf<LocalModels.Model?>(null) }
    var modelsRev by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var showSpeakers by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }
    var enginesExpanded by remember { mutableStateOf(false) }
    var diagRev by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val diagReport = remember(diagRev) { Diagnostics.collect(ctx) }
    val clipboard = LocalClipboardManager.current
    val speakerProgress by SpeakerModel.progress.collectAsStateWithLifecycle()
    val captureStatus by SessionBus.status.collectAsStateWithLifecycle()
    val fileJobState by id.notula.app.stt.FileJob.state.collectAsStateWithLifecycle()
    val voiceCount by History.voices.profiles.collectAsStateWithLifecycle()

    val a11yOn = a11yEnabled || remember { Tracker.isServiceEnabled(ctx) }

    val listState = rememberLazyListState()
    LaunchedEffect(scrollRequest) {
        // 0 header, 1 mesin, 2 konfigurasi mesin, 3 kartu Bahasa audio
        if (scrollRequest > 0) {
            runCatching { listState.animateScrollToItem(3) }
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
                Text("Pengaturan", color = TextHigh, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            }
        }

        // ------------------------------------------------------ engine
        item {
            SectionCard(
                title = "Mesin transkripsi",
                subtitle = "Lokal untuk privasi penuh, API untuk akurasi tertinggi."
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (enginesExpanded) "Semua mesin" else "Mesin aktif",
                        color = TextLow, fontSize = 11.sp
                    )
                    Text(
                        if (enginesExpanded) "Tutup \u25B2" else "Ganti mesin \u25BC",
                        color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { enginesExpanded = !enginesExpanded }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    )
                }
                Spacer(Modifier.height(6.dp))
                val allEngines = Engine.entries.filter { it != Engine.QWEN }
                val visibleEngines = if (enginesExpanded) allEngines else allEngines.filter { engine ->
                    engine == prefs.engine || (engine == Engine.LOCAL && prefs.engine == Engine.QWEN)
                }
                visibleEngines.forEach { engine ->
                    EngineRow(
                        engine = engine,
                        prefs = prefs,
                        selected = prefs.engine == engine ||
                            (engine == Engine.LOCAL && prefs.engine == Engine.QWEN),
                        onSelect = {
                            if (!enginesExpanded) {
                                enginesExpanded = true
                            } else if (engine == Engine.LOCAL) {
                                val current = prefs.localModelId
                                val currentOk = LocalModels.isInstalled(ctx, current)
                                val fallback = if (currentOk) current else {
                                    val rec = LocalModels.recommended(ctx).id
                                    if (LocalModels.isInstalled(ctx, rec)) rec
                                    else LocalModels.ALL.firstOrNull {
                                        LocalModels.isInstalled(ctx, it.id)
                                    }?.id ?: current
                                }
                                History.prefs.update { it.copy(engine = engine, localModelId = fallback) }
                                enginesExpanded = false
                            } else {
                                History.prefs.update { it.copy(engine = engine) }
                                enginesExpanded = false
                            }
                        }
                    )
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
                    title = "${engine.title} — konfigurasi",
                    subtitle = when {
                        engine == Engine.GROQ ->
                            "Provider API Groq. Tempel API key milikmu untuk memakai kuotamu sendiri."
                        engine == Engine.QWEN ->
                            "Mesin eksperimental. Model ±940 MB, butuh RAM besar. Unduh di bagian Qwen di bawah."
                        engine.needsKey ->
                            "Butuh internet. Kunci disimpan hanya di HP kamu dan hanya dikirim ke penyedia API."
                        else -> "Model berjalan sepenuhnya di perangkat."
                    }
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
                        Spacer(Modifier.height(10.dp))
                    }
                    if (engine.needsKey) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Surface2.copy(alpha = 0.55f))
                                .border(1.dp, Line.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                                .clickable { showModelPicker = true }
                                .padding(horizontal = 12.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Model", color = TextLow, fontSize = 10.5.sp)
                                Text(
                                    prefs.displayModelOf(engine),
                                    color = TextHigh, fontSize = 12.5.sp, fontWeight = FontWeight.Medium
                                )
                            }
                            Text("Pilih", color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Rounded.ChevronRight, null, tint = VioletSoft, modifier = Modifier.size(16.dp))
                        }
                    }
                    if (engine.docsUrl.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.clickable {
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(engine.docsUrl)))
                                }
                            },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.ArrowOutward, null, tint = VioletSoft, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Dapatkan API key di ${engine.title}", color = VioletSoft, fontSize = 12.sp)
                        }
                    }
                    if (engine == Engine.LOCAL) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Model aktif: ${prefs.localModelId}. Atur di bagian model lokal di bawah.",
                            color = TextLow, fontSize = 11.5.sp
                        )
                    }
                }
            }
        }

        // ------------------------------------------------------ language
        item {
            SectionCard(
                title = "Bahasa audio",
                subtitle = "Bahasa yang diucapkan. Otomatis mendeteksi; pilih manual jika hasilnya melenceng.",
                accent = Mint
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    val langs = listOf(
                        "auto", "id", "en", "ms", "ar", "zh", "ja", "ko", "es", "fr",
                        "de", "pt", "ru", "hi", "th", "vi", "tr", "nl", "it", "fil", "jv", "su"
                    )
                    langs.forEach { code ->
                        val active = prefs.language == code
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
                                .clickable { History.prefs.update { it.copy(language = code) } }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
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
                    "Whisper mendukung 99 bahasa; API pihak ketiga mengikuti kemampuan masing-masing model.",
                    color = TextLow, fontSize = 10.5.sp
                )
            }
        }

        // ------------------------------------------------------ output language
        item {
            SectionCard(
                title = "Bahasa aplikasi (output)",
                subtitle = "Transkrip diterjemahkan ke bahasa ini. Teks Cina/Rusia/Arab otomatis jadi huruf Latin.",
                accent = Mint
            ) {
                val langs = listOf("same" to "Sama dengan audio", "id" to "Indonesia", "en" to "English", "ms" to "Melayu")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    langs.forEach { (code, label) ->
                        val active = prefs.outputLanguage == code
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
                                .clickable { History.prefs.update { it.copy(outputLanguage = code) } }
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
                }
                if (prefs.outputLanguage != "same" && prefs.language == "auto") {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Bahasa audio masih Otomatis — model bisa salah deteksi pada kata pendek " +
                            "(mis. \u201Ctolong\u201D terbaca sebagai aksara lain lalu diterjemahkan keliru). " +
                            "Paksa bahasa audio sesuai bahasa yang Anda ucapkan:",
                        color = Amber, fontSize = 10.5.sp, lineHeight = 15.sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Paksa bahasa audio: " + when (prefs.outputLanguage) {
                            "en" -> "English"
                            "ms" -> "Melayu"
                            else -> "Indonesia"
                        },
                        color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Mint.copy(alpha = 0.12f))
                            .clickable {
                                History.prefs.update { it.copy(language = prefs.outputLanguage) }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                if (prefs.outputLanguage != "same") {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Selalu terjemahkan", color = TextHigh, fontSize = 12.5.sp)
                            Text(
                                "Jika mati: hanya aksara non-Latin yang diterjemahkan",
                                color = TextLow, fontSize = 10.5.sp
                            )
                        }
                        Switch(
                            checked = prefs.translateAlways,
                            onCheckedChange = { v -> History.prefs.update { it.copy(translateAlways = v) } },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF0B0B12),
                                checkedTrackColor = Mint,
                                uncheckedTrackColor = Surface2,
                                uncheckedBorderColor = Line
                            )
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Mesin terjemahan", color = TextMid, fontSize = 11.5.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf(
                        "auto" to "Otomatis",
                        "google" to "Google (online)",
                        "mlkit" to "ML Kit (offline)"
                    ).forEach { (id, label) ->
                        val active = prefs.translationEngine == id
                        Text(
                            label,
                            color = if (active) VioletSoft else TextMid,
                            fontSize = 10.5.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (active) Violet.copy(alpha = 0.16f) else Surface2)
                                .border(
                                    1.dp,
                                    if (active) Violet.copy(alpha = 0.55f) else Line.copy(alpha = 0.6f),
                                    RoundedCornerShape(9.dp)
                                )
                                .clickable { History.prefs.update { it.copy(translationEngine = id) } }
                                .padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Otomatis: Google Translate (lebih natural, butuh internet) lalu ML Kit offline bila gagal. " +
                        "Teks saja yang dikirim, bukan audio.",
                    color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
                )
            }
        }

        // ------------------------------------------------------ sources
        item {
            SectionCard(
                title = "Sumber suara",
                subtitle = "Mic, audio aplikasi lain, atau keduanya."
            ) {
                ModeChips(
                    selected = prefs.mode,
                    onSelect = { m ->
                        val busy = captureStatus == id.notula.app.core.CaptureStatus.RUNNING ||
                            captureStatus == id.notula.app.core.CaptureStatus.STARTING ||
                            fileJobState.active
                        if (busy) {
                            Toast.makeText(
                                ctx,
                                "Hentikan transkripsi dulu untuk berpindah mode.",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            History.prefs.update { it.copy(mode = m) }
                        }
                    }
                )
                Spacer(Modifier.height(6.dp))
                Text(prefs.mode.tagline, color = TextLow, fontSize = 11.sp)

                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Batasi ke aplikasi tertentu", color = TextHigh, fontSize = 13.sp)
                        Text(
                            "Hanya transkrip audio dari aplikasi yang dipilih.",
                            color = TextLow, fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = prefs.filterApps,
                        onCheckedChange = { v -> History.prefs.update { it.copy(filterApps = v) } },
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
                            if (prefs.selectedApps.isEmpty()) "Semua aplikasi (belum dibatasi)"
                            else "${prefs.selectedApps.size} aplikasi dipilih",
                            color = TextHigh, fontSize = 12.5.sp, modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Rounded.ArrowOutward, null, tint = TextLow, modifier = Modifier.size(15.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    val detectOn = if (BuildConfig.PLAY) UsageTracker.hasAccess(ctx) else a11yOn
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
                            .clickable {
                                runCatching {
                                    ctx.startActivity(
                                        Intent(
                                            if (BuildConfig.PLAY) {
                                                AndroidSettings.ACTION_USAGE_ACCESS_SETTINGS
                                            } else {
                                                Settings.ACTION_ACCESSIBILITY_SETTINGS
                                            }
                                        )
                                    )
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
                                if (detectOn) "Deteksi aplikasi aktif" else "Aktifkan deteksi aplikasi",
                                color = if (detectOn) Mint else Amber, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                if (detectOn) {
                                    if (BuildConfig.PLAY) "Akses penggunaan aktif (tanpa layanan aksesibilitas)."
                                    else "Layanan aksesibilitas berjalan."
                                } else "Notula butuh ini untuk tahu aplikasi mana yang sedang berbunyi.",
                                color = TextLow, fontSize = 10.5.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                InfoBanner(
                    title = "Kenapa sebagian suara kosong?",
                    body = "Android hanya mengizinkan rekaman audio media (video, musik, voice note) dan aplikasi bisa menolaknya. Panggilan suara & audio ber-DRM umumnya terkunci — untuk panggilan, pakai mode Mikrofon + speaker.",
                    tone = Amber
                )
            }
        }

        // ------------------------------------------------------ permissions
        item {
            SectionCard(
                title = "Izin aplikasi",
                subtitle = "Notula mengecek izin saat dibuka dan meminta kembali jika dicabut.",
                accent = Coral
            ) {
                val micOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                val notifOk = Build.VERSION.SDK_INT < 33 ||
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                val overlayOk = AndroidSettings.canDrawOverlays(ctx)
                val storageOk = remember { ModelPaths.isPublicActive() }
                val a11yOk = Tracker.isServiceEnabled(ctx)

                PermissionRow(
                    title = "Mikrofon",
                    granted = micOk,
                    onAction = onRequestPermissions
                )
                PermissionRow(
                    title = "Notifikasi",
                    granted = notifOk,
                    onAction = onRequestPermissions
                )
                PermissionRow(
                    title = "Tampil di atas aplikasi (overlay)",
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
                if (!BuildConfig.PLAY) PermissionRow(
                    title = "Penyimpanan model (/Notula)",
                    granted = storageOk,
                    onAction = {
                        runCatching {
                            ctx.startActivity(
                                Intent(
                                    AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    Uri.parse("package:" + ctx.packageName)
                                )
                            )
                        }
                    }
                )
                if (BuildConfig.PLAY) PermissionRow(
                    title = "Deteksi aplikasi (akses penggunaan)",
                    granted = UsageTracker.hasAccess(ctx),
                    onAction = {
                        runCatching {
                            ctx.startActivity(Intent(AndroidSettings.ACTION_USAGE_ACCESS_SETTINGS))
                        }
                    }
                )
                if (!BuildConfig.PLAY) PermissionRow(
                    title = "Deteksi aplikasi (aksesibilitas)",
                    granted = a11yOk,
                    onAction = {
                        runCatching {
                            ctx.startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
                        }
                    }
                )
            }
        }

        // ------------------------------------------------------ sound events
        item {
            SectionCard(
                title = "Deteksi bunyi (eksperimental)",
                subtitle = "Tampilkan bunyi non-ucapan (hujan, benturan, tepuk tangan) sebagai teks kecil sesuai waktunya.",
                accent = Amber
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Aktifkan deteksi bunyi", color = TextHigh, fontSize = 13.sp)
                        Text(
                            "Berjalan di perangkat (YAMNet). Bisa dimatikan kapan saja.",
                            color = TextLow, fontSize = 10.5.sp
                        )
                    }
                    Switch(
                        checked = prefs.soundDetection,
                        onCheckedChange = { v -> History.prefs.update { it.copy(soundDetection = v) } },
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
                    SliderRow(
                        label = "Sensitivitas",
                        value = prefs.soundThreshold,
                        range = 0.2f..0.7f,
                        valueText = "${(prefs.soundThreshold * 100).toInt()}%"
                    ) { v -> History.prefs.update { it.copy(soundThreshold = v) } }
                    Text(
                        "Semakin tinggi = semakin sedikit bunyi yang ditampilkan.",
                        color = TextLow, fontSize = 10.sp
                    )
                }
            }
        }

        // ------------------------------------------------------ speaker
        item {
            val installed = SpeakerModel.installed(ctx)
            SectionCard(
                title = "Pembicara",
                subtitle = "Kenali pria/wanita, bedakan pembicara tak dikenal, dan simpan nama suara (kamu, teman, rekan rapat).",
                accent = Mint
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Kenali pembicara", color = TextHigh, fontSize = 13.sp)
                        Text(
                            "Label suara pria/wanita dari pitch. Nama muncul bila profilnya tersimpan.",
                            color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp
                        )
                    }
                    Switch(
                        checked = prefs.speakerId,
                        onCheckedChange = { v -> History.prefs.update { it.copy(speakerId = v) } },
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Kelompokkan pembicara tak dikenal", color = TextHigh, fontSize = 13.sp)
                            Text(
                                "Beri label Pria 1, Wanita 2, … agar bisa dibedakan lalu dinamai.",
                                color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp
                            )
                        }
                        Switch(
                            checked = prefs.diarize,
                            onCheckedChange = { v -> History.prefs.update { it.copy(diarize = v) } },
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
                    SliderRow(
                        label = "Kepekaan pengelompokan",
                        value = prefs.diarizeThreshold,
                        range = 0.25f..0.65f,
                        valueText = "${(prefs.diarizeThreshold * 100).toInt()}%"
                    ) { v -> History.prefs.update { it.copy(diarizeThreshold = v) } }
                    Text(
                        "Turunkan kalau satu orang terpecah jadi beberapa label; naikkan kalau " +
                            "orang berbeda malah tergabung.",
                        color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Surface2.copy(alpha = 0.6f))
                        .clickable { showSpeakers = true }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Person, null, tint = Mint, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Profil suara", color = TextHigh, fontSize = 12.5.sp)
                        Text(
                            when {
                                speakerProgress.active ->
                                    "Mengunduh model… ${(speakerProgress.fraction * 100).toInt()}%"
                                installed && voiceCount.isNotEmpty() ->
                                    "${voiceCount.size} profil · model siap"
                                installed -> "Model siap · belum ada profil"
                                else -> "Unduh model pengenal (30 MB) · sekali saja"
                            },
                            color = TextLow, fontSize = 10.5.sp
                        )
                    }
                    Text("Atur", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(7.dp))
                Text(
                    "Saat kamu mengganti nama pembicara di transkrip, sampel suara baris itu " +
                        "disimpan sebagai profil agar dikenali lain kali. Embedding tetap di HP.",
                    color = TextLow, fontSize = 10.sp, lineHeight = 14.sp
                )
            }
        }

        // ------------------------------------------------------ overlay
        item {
            SectionCard(
                title = "Caption mengambang (overlay)",
                subtitle = "Tampilkan transkrip di atas film, video, atau aplikasi lain.",
                accent = Mint
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Aktifkan overlay", color = TextHigh, fontSize = 13.sp)
                        Text(
                            when {
                                overlayActive -> "Berjalan — gelembung bisa digeser di layar."
                                !overlayPermitted -> "Butuh izin \"tampil di atas aplikasi lain\"."
                                else -> "Gelembung kecil + panel caption yang bisa diatur."
                            },
                            color = if (overlayActive) Mint else TextLow,
                            fontSize = 10.5.sp
                        )
                    }
                    Switch(
                        checked = overlayActive,
                        onCheckedChange = { onToggleOverlay() },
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
                        .clip(RoundedCornerShape(12.dp))
                        .background(Surface2.copy(alpha = 0.6f))
                        .clickable { onOpenOverlay() }
                        .padding(horizontal = 12.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.TextFields, null, tint = VioletSoft, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(9.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Atur tampilan overlay", color = TextHigh, fontSize = 12.5.sp)
                        Text(
                            "${Fonts.choices.firstOrNull { it.id == prefs.overlayFontId }?.title ?: "Inter"} · " +
                                "${prefs.overlayFontSize.toInt()} sp · ${prefs.overlayLines} baris",
                            color = TextLow, fontSize = 10.5.sp
                        )
                    }
                    Text("Atur", color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // ------------------------------------------------------ appearance
        item {
            SectionCard(
                title = "Tampilan transkrip",
                accent = Violet
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Surface2.copy(alpha = 0.6f))
                        .clickable { onOpenFont() }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.TextFields, null, tint = VioletSoft, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Jenis huruf", color = TextHigh, fontSize = 13.sp)
                        Text(
                            Fonts.choices.firstOrNull { it.id == prefs.fontId }?.title ?: "Inter",
                            color = TextLow, fontSize = 11.sp
                        )
                    }
                    Text(
                        "Ganti",
                        color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.height(12.dp))
                SliderRow(
                    label = "Ukuran huruf",
                    value = prefs.fontSize,
                    range = 13f..40f,
                    valueText = "${prefs.fontSize.toInt()} sp"
                ) { v -> History.prefs.update { it.copy(fontSize = v) } }
                SliderRow(
                    label = "Ketebalan",
                    value = prefs.fontWeight.toFloat(),
                    range = 300f..700f,
                    valueText = when {
                        prefs.fontWeight <= 350 -> "Tipis"
                        prefs.fontWeight <= 450 -> "Normal"
                        prefs.fontWeight <= 550 -> "Medium"
                        prefs.fontWeight <= 650 -> "Semi"
                        else -> "Bold"
                    }
                ) { v -> History.prefs.update { it.copy(fontWeight = (v / 50).toInt() * 50) } }
                SliderRow(
                    label = "Jarak antar huruf",
                    value = prefs.letterSpacing,
                    range = -0.5f..2.5f,
                    valueText = String.format("%.1f", prefs.letterSpacing)
                ) { v -> History.prefs.update { it.copy(letterSpacing = v) } }
                SliderRow(
                    label = "Tinggi baris",
                    value = prefs.lineHeight,
                    range = 1.0f..2.0f,
                    valueText = String.format("%.2f", prefs.lineHeight)
                ) { v -> History.prefs.update { it.copy(lineHeight = v) } }
                Spacer(Modifier.height(4.dp))
                ToggleRow(
                    title = "Tampilkan waktu",
                    subtitle = "Stempel waktu di setiap baris transkrip",
                    checked = prefs.showTimestamps
                ) { v -> History.prefs.update { it.copy(showTimestamps = v) } }
                ToggleRow(
                    title = "Gulir otomatis",
                    subtitle = "Selalu ikuti baris terbaru",
                    checked = prefs.autoScroll
                ) { v -> History.prefs.update { it.copy(autoScroll = v) } }
                ToggleRow(
                    title = "Layar tetap menyala",
                    subtitle = "Saat merekam berlangsung",
                    checked = prefs.keepScreenOn
                ) { v -> History.prefs.update { it.copy(keepScreenOn = v) } }
            }
        }

        // ------------------------------------------------------ diagnostics
        item {
            SectionCard(
                title = "Diagnostik",
                subtitle = "Catatan lokal mengapa aplikasi terakhir tertutup. Tidak dikirim ke mana pun.",
                accent = Coral
            ) {
                val exit = diagReport.lastExit
                if (!diagReport.hasContent) {
                    Text(
                        "Belum ada catatan. Kalau aplikasi tiba-tiba tertutup, buka layar ini lagi " +
                            "lalu salin laporannya.",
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
                    if (!diagReport.crashLog.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Ada exception terakhir yang tercatat.",
                            color = TextMid, fontSize = 10.5.sp
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Salin laporan",
                        color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(11.dp))
                            .background(Violet.copy(alpha = 0.14f))
                            .border(1.dp, Violet.copy(alpha = 0.4f), RoundedCornerShape(11.dp))
                            .clickable {
                                clipboard.setText(AnnotatedString(diagReport.asText()))
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                    Text(
                        "Muat ulang",
                        color = TextMid, fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(11.dp))
                            .background(Surface2)
                            .clickable { diagRev++ }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        // ------------------------------------------------------ about
        item {
            SectionCard(title = "Tentang Notula", accent = Mint) {
                Text(
                    if (BuildConfig.PLAY) {
                        "Notula mengubah suara menjadi teks secara langsung, termasuk caption mengambang di atas " +
                            "film atau video. Pilih mesin lokal yang berjalan offline di HP, atau API cloud " +
                            "(Gemini, OpenAI, ElevenLabs, Deepgram, server sendiri) dengan kunci API milikmu " +
                            "untuk akurasi terbaik di banyak bahasa. Termasuk deteksi bunyi non-ucapan, " +
                            "pengenalan pembicara, dan wizard pengaturan awal — tanpa akun, tanpa iklan."
                    } else {
                        "Notula mengubah suara menjadi teks secara langsung, termasuk caption mengambang di atas " +
                            "film atau video. Pilih mesin lokal (Whisper/Qwen, offline), Android bawaan, atau API cloud " +
                            "(Groq, Gemini, OpenAI, ElevenLabs, Deepgram, server sendiri) dengan kunci API milikmu " +
                            "untuk akurasi terbaik di 99 bahasa. Termasuk deteksi bunyi non-ucapan, " +
                            "pengenalan pembicara, dan wizard pengaturan awal — tanpa akun, tanpa iklan."
                    },
                    color = TextMid, fontSize = 12.sp, lineHeight = 18.sp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "Batasan sistem Android:\n• Audio aplikasi lain butuh Android 10+ dan izin tangkapan layar.\n" +
                        "• Aplikasi boleh menolak dibagikan audionya (WhatsApp voice note, audio DRM).\n" +
                        "• Panggilan suara tidak bisa direkam langsung; gunakan mode Mic + speaker.\n" +
                        "• Transkripsi lokal tetap di HP. Mode API mengirim potongan audio ke penyedia pilihanmu.",
                    color = TextLow, fontSize = 11.sp, lineHeight = 17.sp
                )
                Spacer(Modifier.height(12.dp))
                DividerLine()
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { confirmReset = true }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Delete, null, tint = Coral, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Hapus semua riwayat transkrip", color = Coral, fontSize = 12.5.sp)
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Notula ${appVersion(ctx)} · Whisper.cpp + sherpa-onnx + Compose",
                    color = TextLow, fontSize = 10.sp
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Jika Notula membantu Anda, beri bintang di GitHub: github.com/kilvz/notula",
                    color = VioletSoft, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clickable {
                            runCatching {
                                ctx.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/kilvz/notula/stargazers"))
                                )
                            }
                        }
                        .padding(vertical = 4.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Lisensi komponen",
                    color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Violet.copy(alpha = 0.12f))
                        .clickable { showLicenses = true }
                        .padding(horizontal = 11.dp, vertical = 7.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Jalankan wizard awal lagi",
                    color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Violet.copy(alpha = 0.12f))
                        .clickable {
                            if (id.notula.app.core.SessionGuard.isBusy()) {
                                Toast.makeText(ctx, "Hentikan transkripsi dulu untuk membuka wizard.", Toast.LENGTH_SHORT).show()
                            } else {
                                History.prefs.update { it.copy(onboardingDone = false) }
                            }
                        }
                        .padding(horizontal = 11.dp, vertical = 7.dp)
                )

                Spacer(Modifier.height(12.dp))
                DividerLine()
                Spacer(Modifier.height(10.dp))
                Text("Riwayat perubahan", color = TextHigh, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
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
                    Text("Pembaruan", color = TextHigh, fontSize = 12.5.sp)
                    Text(
                        "Versi ini diperbarui otomatis melalui Google Play.",
                        color = TextLow, fontSize = 10.5.sp
                    )
                } else {
                Spacer(Modifier.height(12.dp))
                DividerLine()
                Spacer(Modifier.height(10.dp))
                val scope = rememberCoroutineScope()
                val update by UpdateState.available.collectAsStateWithLifecycle()
                val checking by UpdateState.checking.collectAsStateWithLifecycle()
                val updateMsg by UpdateState.message.collectAsStateWithLifecycle()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Pembaruan", color = TextHigh, fontSize = 12.5.sp)
                        Text(
                            updateMsg ?: "Notula ${appVersion(ctx)}",
                            color = TextLow, fontSize = 10.5.sp
                        )
                    }
                    Text(
                        if (checking) "Memeriksa…" else "Periksa",
                        color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(Mint.copy(alpha = 0.10f))
                            .clickable(enabled = !checking) {
                                scope.launch { UpdateChecker.check(appVersion(ctx)) }
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
                update?.let { info ->
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Violet.copy(alpha = 0.12f))
                            .clickable {
                                val url = info.apkUrl ?: info.pageUrl
                                if (!url.isNullOrBlank()) {
                                    runCatching {
                                        ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                                    }
                                }
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Versi ${info.version} tersedia", color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            if (info.notes.isNotBlank()) {
                                Text(info.notes, color = TextLow, fontSize = 9.5.sp, maxLines = 3, lineHeight = 13.sp)
                            }
                        }
                        Text("Unduh", color = Mint, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
                }
            }
        }
    }

    if (showModelPicker) {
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
            containerColor = Surface1
        )
    }

    if (showSpeakers) {
        SpeakerSheet(onDismiss = { showSpeakers = false })
    }

    if (showLicenses) {
        val licensesText = remember {
            runCatching {
                ctx.assets.open("licenses.txt").bufferedReader().use { it.readText() }
            }.getOrDefault("Lisensi tidak tersedia.")
        }
        AlertDialog(
            onDismissRequest = { showLicenses = false },
            title = { Text("Lisensi komponen") },
            text = {
                Text(
                    licensesText,
                    color = TextMid, fontSize = 10.5.sp, lineHeight = 15.sp,
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(androidx.compose.foundation.rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = { showLicenses = false }) { Text("Tutup", color = VioletSoft) }
            },
            containerColor = Surface1
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Hapus semua riwayat?") },
            text = { Text("Seluruh sesi transkrip akan dihapus permanen dari perangkat ini.") },
            confirmButton = {
                TextButton(onClick = {
                    History.store.clearAllSync()
                    SessionBus.clearLines()
                    confirmReset = false
                }) { Text("Hapus", color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) { Text("Batal") }
            },
            containerColor = Surface1
        )
    }
}

private fun appVersion(context: android.content.Context): String = runCatching {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName
}.getOrNull() ?: "—"

@Composable
private fun EngineRow(engine: Engine, prefs: Prefs, selected: Boolean, onSelect: () -> Unit) {
    val configured = History.prefs.isConfigured(engine)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Violet.copy(alpha = 0.14f) else Color.Transparent)
            .border(
                1.dp,
                if (selected) Violet.copy(alpha = 0.45f) else Line.copy(alpha = 0.5f),
                RoundedCornerShape(14.dp)
            )
            .clickable { onSelect() }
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
                Text(engine.title, color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                if (engine.experimental) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Eksperimental",
                        color = Amber,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(Amber.copy(alpha = 0.13f))
                            .padding(horizontal = 5.dp, vertical = 2.dp)
                    )
                }
                if (engine.freeTier != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        engine.freeTier,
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
            Text(engine.blurb, color = TextLow, fontSize = 10.5.sp, maxLines = 2)
        }
        if (engine == Engine.ANDROID) {
            Icon(Icons.Rounded.PhoneInTalk, null, tint = TextLow, modifier = Modifier.size(15.dp))
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextHigh, fontSize = 12.5.sp)
            Text(subtitle, color = TextLow, fontSize = 10.5.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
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
            if (granted) "Diberikan" else "Belum",
            color = if (granted) Mint else Coral,
            fontSize = 10.5.sp
        )
        Spacer(Modifier.width(8.dp))
        if (!granted) {
            Text(
                "Minta",
                color = VioletSoft, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(Violet.copy(alpha = 0.14f))
                    .clickable { onAction() }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
            )
        }
    }
}
