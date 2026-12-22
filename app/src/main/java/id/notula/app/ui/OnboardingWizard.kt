package id.notula.app.ui

import id.notula.app.core.UiText
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Key
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import id.notula.app.BuildConfig
import id.notula.app.capture.Tracker
import id.notula.app.capture.UsageTracker
import id.notula.app.core.Engine
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.Prefs
import id.notula.app.stt.QwenManager
import java.io.File
import id.notula.app.ui.theme.Amber
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Mint
import id.notula.app.ui.theme.Surface2
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.VioletSoft
import java.util.Locale
import kotlin.math.roundToInt
import android.widget.Toast
import id.notula.app.core.UiStrings

private val AUDIO_LANGS = listOf(
    "auto", "id", "en", "ms", "ar", "zh", "ja", "ko", "es", "fr",
    "de", "pt", "ru", "hi", "th", "vi", "tr", "nl", "it", "fil", "jv", "su"
)

// Getter, bukan val statis: judul mengikuti bahasa tampilan yang dipilih
// di langkah pertama, tidak membeku di bahasa saat file pertama dimuat.
private val STEP_TITLES: List<String> get() = listOf(
    UiStrings.s021,
    UiStrings.s023,
    UiStrings.s184,
    UiStrings.s192,
    UiStrings.s287,
    UiStrings.s119,
    UiStrings.s080,
    UiStrings.s251
)

/** Nama bahasa tujuan terjemahan yang konsisten dengan outputLanguage. */
private fun translateToFor(outputLanguage: String): String = when (outputLanguage) {
    "en" -> "English"
    "ms" -> "Melayu"
    "id" -> "Indonesia"
    else -> ""
}

private val STEP_SUBTITLES: List<String> get() = listOf(
    UiStrings.s347, UiStrings.s348, UiStrings.s349, UiStrings.s350,
    UiStrings.s351, UiStrings.s352, UiStrings.s353, UiStrings.s354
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
    onDownloadModel: (String) -> Unit,
    onRequestPermission: (String) -> Unit = { onRequestPermissions() }
) {
    val ctx = LocalContext.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    val total = STEP_TITLES.size
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    var finishing by remember { mutableStateOf(false) }
    LaunchedEffect(step) { scrollState.scrollTo(0) }
    BackHandler(enabled = step > 0) { step-- }

    // Praseleksi bahasa audio dari bahasa perangkat HANYA sekali (instalasi
    // baru). Membuka ulang wizard dari Settings tidak boleh menimpa pilihan
    // "auto" yang sengaja disimpan pengguna.
    LaunchedEffect(Unit) {
        val sp = ctx.getSharedPreferences("notula_prefs", android.content.Context.MODE_PRIVATE)
        if (prefs.language == "auto" && !sp.getBoolean("lang_auto_picked_v1", false)) {
            sp.edit().putBoolean("lang_auto_picked_v1", true).apply()
            val dev = Locale.getDefault().language.lowercase(Locale.ROOT).let { lang ->
                when (lang) {
                    "in" -> "id"
                    "tl" -> "fil"
                    else -> lang
                }
            }
            val outputUnset = !sp.contains("output_language")
            val seededOutput = when (dev) {
                "id" -> "id"
                "ms" -> "ms"
                "en" -> "en"
                else -> "same"
            }
            if (dev in AUDIO_LANGS || outputUnset) {
                History.prefs.update { cur ->
                    val nextLang = if (dev in AUDIO_LANGS) dev else cur.language
                    val nextOut = if (outputUnset) seededOutput else cur.outputLanguage
                    cur.copy(
                        language = nextLang,
                        outputLanguage = nextOut,
                        translateTo = translateToFor(nextOut)
                    )
                }
            }
        }
    }

    fun finish() {
        if (finishing) return
        finishing = true
        scope.launch {
            try {
                // Auto-download model dijalankan terpusat oleh AppRoot setelah
                // onboardingDone=true (menghormati engine pilihan, model efektif,
                // SAF, dan jaringan unmetered) — jangan mulai unduhan di sini.
                History.prefs.update {
                    it.copy(
                        onboardingDone = true,
                        translateTo = translateToFor(it.outputLanguage)
                    )
                }
            } finally {
                finishing = false
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(UiStrings.s266, color = VioletSoft, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (step < total - 1) {
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(enabled = !finishing, role = Role.Button) { finish() }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        UiStrings.s155,
                        color = TextLow,
                        fontSize = 12.sp
                    )
                }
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
        Text(UiText.stepOf(step + 1, total), color = TextLow, fontSize = 11.sp)

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(scrollState)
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
                4 -> SourceStep(prefs = prefs, permTick = permTick, onOpenApps = onOpenApps)
                5 -> PermissionStep(
                    permTick = permTick,
                    onRequestPermission = onRequestPermission
                )
                6 -> FeaturesStep(prefs, permTick)
                else -> SummaryStep(prefs, permTick)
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
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Surface2)
                        .border(1.dp, Line.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                        .clickable(role = Role.Button) { step-- }
                        .padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        UiStrings.s137,
                        color = TextMid,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Spacer(Modifier.width(10.dp))
            }
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Mint)
                    .clickable(
                        enabled = !(step == total - 1 && finishing),
                        role = Role.Button
                    ) {
                        if (step == total - 1) finish() else step++
                    }
                    .padding(vertical = 15.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (step == total - 1) UiStrings.s267 else UiStrings.s149,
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
    SectionCard(title = UiStrings.s025, accent = Mint) {
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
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
            UiText.audioLangNote,
            color = TextLow, fontSize = 11.sp, lineHeight = 16.sp
        )
    }
    Spacer(Modifier.height(12.dp))
    SectionCard(title = UiText.uiLangTitle, subtitle = UiText.uiLangSubtitle, accent = Mint) {
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            listOf(
                "auto" to UiText.uiLangSystem,
                "en" to "English",
                "id" to "Indonesia"
            ).forEach { (code, label) ->
                WizardChip(
                    label = label,
                    active = prefs.uiLanguage == code,
                    onClick = { History.prefs.update { it.copy(uiLanguage = code) } }
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OutputLanguageStep(prefs: Prefs) {
    SectionCard(title = UiStrings.s024, subtitle = UiStrings.s309, accent = Mint) {
        val langs = listOf(
            "same" to UiStrings.s258,
            "id" to "Indonesia",
            "en" to "English",
            "ms" to "Melayu"
        )
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            langs.forEach { (code, label) ->
                WizardChip(
                    label = label,
                    active = prefs.outputLanguage == code,
                    onClick = {
                        History.prefs.update {
                            it.copy(outputLanguage = code, translateTo = translateToFor(code))
                        }
                    }
                )
            }
        }
        if (prefs.outputLanguage != "same") {
            Spacer(Modifier.height(12.dp))
            WizardSwitchRow(
                title = UiStrings.s265,
                subtitle = UiStrings.s133,
                checked = prefs.translateAlways,
                onChange = { v -> History.prefs.update { it.copy(translateAlways = v) } }
            )
        }
        if (prefs.outputLanguage != "same" || prefs.language != "auto") {
            Spacer(Modifier.height(10.dp))
            Text(UiStrings.s183, color = TextMid, fontSize = 11.5.sp)
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                listOf(
                    "google" to UiText.translationEngineGoogle,
                    "mlkit" to UiText.translationEngineLocal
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
                UiText.translationEngineNote,
                color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp
            )
        }
        if (prefs.outputLanguage != "same" && prefs.language == "auto") {
            Spacer(Modifier.height(12.dp))
            Text(
                UiText.autoAudioWarning,
                color = Amber, fontSize = 11.sp, lineHeight = 16.sp
            )
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Mint.copy(alpha = 0.12f))
                    .clickable(role = Role.Button) {
                        History.prefs.update { it.copy(language = prefs.outputLanguage) }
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
                    color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun EngineStep(prefs: Prefs) {
    SectionCard(title = UiStrings.s230, accent = Mint) {
        val engines = Engine.entries.filter { it != Engine.QWEN }
        Column(Modifier.selectableGroup()) {
            engines.forEach { engine ->
                val active = prefs.engine == engine || (engine == Engine.LOCAL && prefs.engine == Engine.QWEN)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (active) Mint.copy(alpha = 0.12f) else Surface2.copy(alpha = 0.55f))
                        .border(
                            1.dp,
                            if (active) Mint.copy(alpha = 0.5f) else Line.copy(alpha = 0.6f),
                            RoundedCornerShape(14.dp)
                        )
                        .selectable(
                            selected = active,
                            role = Role.RadioButton
                        ) {
                            if (!active) History.prefs.update { it.copy(engine = engine) }
                        }
                        .padding(horizontal = 13.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(UiText.engineTitle(engine), color = TextHigh, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(UiText.engineBlurb(engine), color = TextLow, fontSize = 11.sp)
                    }
                    if (active) {
                        Text(UiStrings.s074, color = Mint, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            UiText.engineRecommendation,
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
        SectionCard(title = UiText.androidEngineTitle, accent = Mint) {
            Text(
                UiText.androidEngineNote,
                color = TextMid, fontSize = 12.sp, lineHeight = 17.sp
            )
        }
    } else {
        SectionCard(
            title = "${UiText.engineTitle(engine)} — API key",
            subtitle = UiText.apiKeyStorageNote,
            accent = Mint
        ) {
            if (engine == Engine.CUSTOM) {
                val urlError = wizardCustomBaseUrlError(prefs.customBaseUrl)
                OutlinedTextField(
                    value = prefs.customBaseUrl,
                    onValueChange = { v -> History.prefs.update { it.copy(customBaseUrl = v) } },
                    label = { Text("Base URL", fontSize = 12.sp) },
                    placeholder = { Text(UiText.customUrlPlaceholder, fontSize = 12.sp) },
                    singleLine = true,
                    isError = urlError != null,
                    modifier = Modifier.fillMaxWidth()
                )
                if (urlError != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(urlError, color = Amber, fontSize = 10.5.sp)
                }
                Spacer(Modifier.height(10.dp))
            }
            if (engine.needsKey) {
                ApiKeyField(engine = engine, prefs = prefs, modifier = Modifier.fillMaxWidth())
            }
            if (engine.docsUrl.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    UiText.getApiKeyAt(UiText.engineTitle(engine)),
                    color = VioletSoft, fontSize = 12.sp,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) {
                            runCatching {
                                ctx.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(engine.docsUrl))
                                )
                            }.onFailure {
                                Toast.makeText(ctx, UiText.settingsOpenFailed, Toast.LENGTH_SHORT).show()
                            }
                        }
                )
            }
        }
    }
}

@Composable
private fun SourceStep(prefs: Prefs, permTick: Int, onOpenApps: () -> Unit) {
    val ctx = LocalContext.current
    // permTick dibaca agar status izin deteksi segar setiap kembali dari
    // Pengaturan sistem (sama seperti PermissionStep).
    val tick = permTick
    SectionCard(title = UiStrings.s287, subtitle = UiStrings.s186, accent = Mint) {
        ModeChips(
            selected = prefs.mode,
            onSelect = { m -> History.prefs.update { it.copy(mode = m) } }
        )
        Spacer(Modifier.height(6.dp))
        Text(prefs.mode.tagline, color = TextLow, fontSize = 11.sp)
        Spacer(Modifier.height(14.dp))
        WizardSwitchRow(
            title = UiStrings.s030,
            subtitle = UiText.filterAppsSubtitle,
            checked = prefs.filterApps,
            onChange = { v -> History.prefs.update { it.copy(filterApps = v) } }
        )
        if (prefs.filterApps) {
            Spacer(Modifier.height(8.dp))
            Text(
                if (prefs.selectedApps.isEmpty()) UiText.noAppsSelected
                else UiText.appsSelected(prefs.selectedApps.size),
                color = TextLow, fontSize = 11.sp
            )
            Spacer(Modifier.height(6.dp))
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(Mint.copy(alpha = 0.12f))
                    .clickable(role = Role.Button) { onOpenApps() }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    UiStrings.s227,
                    color = Mint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        val detectGranted = tick >= 0 && UsageTracker.hasAccess(ctx, allowNudge = false)
        Text(
            if (detectGranted) UiText.appDetectOn
            else UiText.appDetectNeedsUsage,
            color = if (detectGranted) Mint else TextLow,
            fontSize = 11.sp, lineHeight = 16.sp
        )
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) {
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                        )
                    }.onFailure {
                        Toast.makeText(ctx, UiText.settingsOpenFailed, Toast.LENGTH_SHORT).show()
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(UiStrings.s052, color = VioletSoft, fontSize = 12.sp)
        }
    }
}

@Composable
private fun PermissionStep(permTick: Int, onRequestPermission: (String) -> Unit) {
    val ctx = LocalContext.current
    // permTick dibaca agar status izin segar setiap kembali dari Pengaturan sistem.
    val tick = permTick
    val micGranted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    val notifGranted = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
    val overlayGranted = Settings.canDrawOverlays(ctx)

    SectionCard(title = UiStrings.s119, subtitle = UiStrings.s187, accent = Mint) {
        WizardPermRow(
            title = UiText.microphone,
            granted = micGranted,
            actionLabel = UiStrings.s042,
            onAction = { onRequestPermission(Manifest.permission.RECORD_AUDIO) }
        )
        if (Build.VERSION.SDK_INT >= 33) {
            WizardPermRow(
                title = UiStrings.s208,
                granted = notifGranted,
                actionLabel = UiStrings.s042,
                onAction = { onRequestPermission(Manifest.permission.POST_NOTIFICATIONS) }
            )
        }
        WizardPermRow(
            title = UiStrings.s289,
            granted = overlayGranted,
            actionLabel = UiStrings.s042,
            onAction = {
                runCatching {
                    ctx.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + ctx.packageName)
                        )
                    )
                }.onFailure {
                    Toast.makeText(ctx, UiText.settingsOpenFailed, Toast.LENGTH_SHORT).show()
                }
            }
        )
        Spacer(Modifier.height(4.dp))
        Text(
            UiText.overlayOptionalNote,
            color = TextLow, fontSize = 11.sp, lineHeight = 16.sp
        )
        if (tick < 0) Text("") // cegah warning parameter tak terpakai
    }
}

@Composable
private fun FeaturesStep(prefs: Prefs, permTick: Int) {
    val ctx = LocalContext.current
    SectionCard(title = UiStrings.s068, accent = Amber) {
        WizardSwitchRow(
            title = UiStrings.s009,
            subtitle = UiText.soundDetectNote,
            checked = prefs.soundDetection,
            accent = Amber,
            onChange = { v -> History.prefs.update { it.copy(soundDetection = v) } }
        )
        if (prefs.soundDetection) {
            val safeSound = prefs.soundThreshold.takeIf { it.isFinite() }
                ?.coerceIn(0.2f, 0.7f) ?: 0.35f
            Spacer(Modifier.height(6.dp))
            SliderRow(
                label = UiStrings.s273,
                value = safeSound,
                range = 0.2f..0.7f,
                valueText = "${(safeSound * 100).roundToInt()}%"
            ) { v ->
                if (v.isFinite()) History.prefs.update {
                    it.copy(soundThreshold = v.coerceIn(0.2f, 0.7f))
                }
            }
        }
    }
    SectionCard(title = UiStrings.s218, accent = Mint) {
        WizardSwitchRow(
            title = UiStrings.s139,
            subtitle = UiStrings.s148,
            checked = prefs.speakerId,
            onChange = { v ->
                History.prefs.update {
                    it.copy(speakerId = v, diarize = if (v) it.diarize else false)
                }
            }
        )
        if (prefs.speakerId) {
            Spacer(Modifier.height(10.dp))
            WizardSwitchRow(
                title = UiStrings.s136,
                subtitle = UiStrings.s040,
                checked = prefs.diarize,
                onChange = { v -> History.prefs.update { it.copy(diarize = v) } }
            )
        }
        if (prefs.speakerId && prefs.diarize) {
            val safeDiar = prefs.diarizeThreshold.takeIf { it.isFinite() }
                ?.coerceIn(0.25f, 0.65f) ?: 0.42f
            Spacer(Modifier.height(8.dp))
            SliderRow(
                label = UiStrings.s141,
                value = safeDiar,
                range = 0.25f..0.65f,
                valueText = "${(safeDiar * 100).roundToInt()}%"
            ) { v ->
                if (v.isFinite()) History.prefs.update {
                    it.copy(diarizeThreshold = v.coerceIn(0.25f, 0.65f))
                }
            }
        }
    }
    SectionCard(title = UiStrings.s213, accent = Mint) {
        val overlayOk = remember(permTick) { Settings.canDrawOverlays(ctx) }
        WizardSwitchRow(
            title = UiStrings.s058,
            subtitle = UiStrings.s293,
            checked = prefs.overlayEnabled && overlayOk,
            onChange = { v ->
                if (v && !Settings.canDrawOverlays(ctx)) {
                    Toast.makeText(ctx, UiStrings.s056, Toast.LENGTH_SHORT).show()
                    runCatching {
                        ctx.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + ctx.packageName)
                            )
                        )
                    }.onFailure {
                        Toast.makeText(ctx, UiText.settingsOpenFailed, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    History.prefs.update { it.copy(overlayEnabled = v) }
                }
            }
        )
        Spacer(Modifier.height(10.dp))
        WizardSwitchRow(
            title = UiStrings.s294,
            subtitle = UiStrings.s282,
            checked = prefs.showTimestamps,
            onChange = { v -> History.prefs.update { it.copy(showTimestamps = v) } }
        )
        Spacer(Modifier.height(10.dp))
        WizardSwitchRow(
            title = UiStrings.s096,
            subtitle = UiStrings.s264,
            checked = prefs.autoScroll,
            onChange = { v -> History.prefs.update { it.copy(autoScroll = v) } }
        )
        Spacer(Modifier.height(10.dp))
        WizardSwitchRow(
            title = UiStrings.s152,
            subtitle = UiStrings.s255,
            checked = prefs.keepScreenOn,
            onChange = { v -> History.prefs.update { it.copy(keepScreenOn = v) } }
        )
    }
}

@Composable
private fun SummaryStep(prefs: Prefs, permTick: Int) {
    val ctx = LocalContext.current
    val modelProgress by id.notula.app.stt.ModelManager.progress.collectAsStateWithLifecycle()
    val qwenProgress by id.notula.app.stt.QwenManager.progress.collectAsStateWithLifecycle()
    val effectiveLocalId = if (prefs.autoModel) {
        prefs.bestModelId?.takeIf { it.isNotBlank() } ?: prefs.localModelId
    } else prefs.localModelId
    val localReady by produceState<Boolean?>(
        initialValue = null,
        prefs.localModelId, prefs.autoModel, prefs.bestModelId, prefs.customModelPath,
        prefs.storageChoice, prefs.storageTreeUri,
        prefs.corruptModels, prefs.rejectedModels, prefs.verifiedModels,
        modelProgress.done, modelProgress.active
    ) {
        value = withContext(Dispatchers.IO) {
            if (effectiveLocalId == "custom") {
                prefs.customModelPath?.let { File(it).let { f -> f.isFile && f.length() > 0L } } == true
            } else {
                LocalModels.isInstalled(ctx, effectiveLocalId)
            }
        }
    }
    val qwenInstalled by produceState<Boolean?>(
        initialValue = null,
        prefs.engine, prefs.storageChoice, prefs.storageTreeUri,
        prefs.corruptModels, prefs.verifiedModels,
        qwenProgress.done, qwenProgress.active
    ) {
        value = withContext(Dispatchers.IO) { QwenManager.isInstalled(ctx) }
    }
    SectionCard(title = UiStrings.s233, accent = Mint) {
        val overlayPerm = remember(permTick) { Settings.canDrawOverlays(ctx) }
        val rows = buildList {
            add(UiStrings.s021 to languageLabel(prefs.language))
            add(UiStrings.s023 to when (prefs.outputLanguage) {
                "same" -> UiStrings.s258
                "en" -> "English"
                "ms" -> "Melayu"
                else -> "Indonesia"
            })
            add(UiStrings.s179 to UiText.engineTitle(prefs.engine))
            add(UiStrings.s196 to if (prefs.engine == Engine.LOCAL || prefs.engine == Engine.QWEN) {
                if (prefs.engine == Engine.QWEN) "Qwen3-ASR"
                else LocalModels.byId(effectiveLocalId)?.title ?: effectiveLocalId
            } else "—")
            add(UiStrings.s287 to prefs.mode.label)
            add(UiText.filterAppsLabel to if (prefs.filterApps) {
                if (prefs.selectedApps.isEmpty()) UiText.onAllApps else UiText.onApps(prefs.selectedApps.size)
            } else UiText.off)
            add(UiStrings.s068 to if (prefs.soundDetection) UiText.on else UiText.off)
            add(UiStrings.s139 to if (prefs.speakerId) UiText.on else UiText.off)
            add(UiStrings.s058 to if (prefs.overlayEnabled && overlayPerm) {
                UiText.on
            } else UiText.off)
            add(UiStrings.s265 to if (prefs.outputLanguage != "same" && prefs.translateAlways) {
                UiText.on
            } else UiText.off)
            if (prefs.outputLanguage != "same" || prefs.language != "auto") {
                add(UiStrings.s183 to if (prefs.translationEngine == "google") {
                    UiText.translationEngineGoogle
                } else UiText.translationEngineLocal)
            }
        }
        rows.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text(label, color = TextLow, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Text(value, color = TextHigh, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            }
        }
        Spacer(Modifier.height(8.dp))
        val customUrlError = if (prefs.engine == Engine.CUSTOM) {
            wizardCustomBaseUrlError(prefs.customBaseUrl)
        } else null
        Text(
            when {
                prefs.engine == Engine.LOCAL && localReady == false &&
                    effectiveLocalId == "custom" -> UiText.wizardCustomModelMissing
                prefs.engine == Engine.LOCAL && localReady == false && prefs.autoDownloadLocal ->
                    UiStrings.s197
                prefs.engine == Engine.LOCAL && localReady == false ->
                    UiText.wizardLocalModelNotDownloaded
                prefs.engine == Engine.QWEN && qwenInstalled == false ->
                    UiText.wizardQwenNotDownloaded
                prefs.engine == Engine.CUSTOM && prefs.customBaseUrl.isBlank() ->
                    UiText.wizardCustomUrlEmpty
                customUrlError != null -> customUrlError
                prefs.engine.needsKey && prefs.keyOf(prefs.engine).isBlank() ->
                    UiText.apiKeyMissing(UiText.engineTitle(prefs.engine))
                else -> UiStrings.s355
            },
            color = TextMid, fontSize = 11.5.sp, lineHeight = 17.sp
        )
    }
}

@Composable
private fun WizardChip(label: String, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .padding(vertical = 2.dp)
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) Mint.copy(alpha = 0.16f) else Surface2)
            .border(
                1.dp,
                if (active) Mint.copy(alpha = 0.5f) else Line.copy(alpha = 0.6f),
                RoundedCornerShape(10.dp)
            )
            .selectable(selected = active, role = Role.RadioButton) { onClick() }
            .padding(horizontal = 10.dp, vertical = 8.dp),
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

@Composable
private fun WizardSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: Color = Mint,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Switch) { onChange(it) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = TextHigh, fontSize = 13.sp)
            Text(subtitle, color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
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
                if (granted) UiStrings.s072 else UiStrings.s037,
                color = if (granted) Mint else Amber,
                fontSize = 11.sp
            )
        }
        if (!granted) {
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(VioletSoft.copy(alpha = 0.14f))
                    .clickable(role = Role.Button) { onAction() }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    actionLabel,
                    color = VioletSoft,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/** URL kustom wajib https; http hanya untuk loopback lokal. Null = valid/kosong. */
private fun wizardCustomBaseUrlError(raw: String): String? {
    val url = raw.trim { it == ' ' }
    if (url.isEmpty()) return null
    val ok = id.notula.app.stt.Http.isAllowedBaseUrl(url)
    if (ok) return null
    return UiText.customUrlHttpsNote
}
