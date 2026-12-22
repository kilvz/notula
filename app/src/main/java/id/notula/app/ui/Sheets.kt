package id.notula.app.ui

import android.content.Intent
import android.os.Build
import id.notula.app.BuildConfig
import android.content.pm.PackageManager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.notula.app.core.History
import id.notula.app.core.Prefs
import id.notula.app.ui.theme.Line
import id.notula.app.ui.theme.Mint
import id.notula.app.ui.theme.Surface1
import id.notula.app.ui.theme.Surface2
import id.notula.app.ui.theme.TextHigh
import id.notula.app.ui.theme.TextLow
import id.notula.app.ui.theme.TextMid
import id.notula.app.ui.theme.Violet
import id.notula.app.ui.theme.VioletSoft
import id.notula.app.util.toImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import id.notula.app.core.UiStrings
import id.notula.app.core.UiText
import java.util.Locale
import kotlin.math.roundToInt

data class InstalledApp(val pkg: String, val label: String)

suspend fun loadInstalledApps(context: android.content.Context): List<InstalledApp> =
    withContext(Dispatchers.IO) {
        val pm = context.packageManager
        fun queryInfos(intent: Intent, flags: Int): List<android.content.pm.ApplicationInfo> =
            if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(flags.toLong())
                ).map { it.activityInfo.applicationInfo }
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, flags).map { it.activityInfo.applicationInfo }
            }

        val appInfos = LinkedHashMap<String, android.content.pm.ApplicationInfo>()
        var anySuccess = false
        var firstError: Throwable? = null
        fun tryQuery(block: () -> List<android.content.pm.ApplicationInfo>) {
            try {
                val list = block()
                anySuccess = true
                list.forEach { info -> appInfos.putIfAbsent(info.packageName, info) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (firstError == null) firstError = t
            }
        }
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        tryQuery { queryInfos(launcherIntent, 0) }
        tryQuery { queryInfos(Intent(Intent.ACTION_MAIN), 0) }
        // Varian Play: tanpa QUERY_ALL_PACKAGES. Daftar hanya dari kueri
        // MAIN/LAUNCHER yang dideklarasikan di <queries> manifest.
        if (!BuildConfig.PLAY) {
            tryQuery {
                if (Build.VERSION.SDK_INT >= 33) {
                    pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstalledApplications(0)
                }
            }
        }
        if (!anySuccess && firstError != null) throw firstError
        appInfos.remove(context.packageName)

        val apps = appInfos.values.mapNotNull { info ->
            currentCoroutineContext().ensureActive()
            runCatching {
                val label = pm.getApplicationLabel(info).toString()
                InstalledApp(info.packageName, label.ifBlank { info.packageName })
            }.getOrNull()
        }.sortedBy { it.label.lowercase(Locale.getDefault()) }
        apps
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPickerSheet(prefs: Prefs, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val appCtx = remember(ctx) { ctx.applicationContext }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var apps by remember { mutableStateOf<List<InstalledApp>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reload by rememberSaveable { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(reload) {
        apps = null
        loadError = null
        try {
            apps = loadInstalledApps(appCtx)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            loadError = t.message?.takeIf { m -> m.isNotBlank() }
                ?: UiText.loadAppsFailed
            apps = emptyList()
        }
    }
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(apps, query) {
        val list = apps ?: emptyList()
        val q = query.trim()
        if (q.isEmpty()) list
        else list.filter { it.label.contains(q, true) || it.pkg.contains(q, true) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = TextHigh
    ) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .imePadding()
        ) {
            Text(UiStrings.s286, color = TextHigh, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(
                UiStrings.s228,
                color = TextLow, fontSize = 11.5.sp
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(UiStrings.s060, fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = TextLow, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Violet,
                    unfocusedBorderColor = Line,
                    focusedContainerColor = Surface2,
                    unfocusedContainerColor = Surface2
                )
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    UiText.appsSelected(prefs.selectedApps.size, period = false),
                    color = VioletSoft, fontSize = 12.sp, modifier = Modifier.weight(1f)
                )
                if (prefs.selectedApps.isNotEmpty()) {
                    Box(
                        Modifier
                            .heightIn(min = 48.dp)
                            .widthIn(min = 48.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .clickable(role = Role.Button) {
                                History.prefs.update { it.copy(selectedApps = emptySet()) }
                            }
                            .padding(horizontal = 10.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(UiStrings.s047, color = TextMid, fontSize = 12.sp)
                    }
                }
            }
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .heightIn(max = 420.dp)
            ) {
                if (apps == null) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 24.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = VioletSoft, trackColor = Surface2, strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(UiText.loadingApps, color = TextLow, fontSize = 12.sp)
                        }
                    }
                } else if (filtered.isEmpty()) {
                    item {
                        if (loadError != null) {
                            Column(Modifier.fillMaxWidth().padding(vertical = 18.dp)) {
                                Text(loadError.orEmpty(), color = TextLow, fontSize = 12.sp)
                                Spacer(Modifier.height(8.dp))
                                Box(
                                    Modifier.heightIn(min = 48.dp)
                                        .widthIn(min = 48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Surface2)
                                        .clickable(role = Role.Button) { reload++ }
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.Center
                                ) { Text(UiStrings.s202, color = VioletSoft, fontSize = 12.sp) }
                            }
                        } else Text(
                            UiText.noAppsFound,
                            color = TextLow, fontSize = 12.sp,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp)
                        )
                    }
                }
                items(filtered, key = { it.pkg }) { app ->
                    val selected = prefs.selectedApps.contains(app.pkg)
                    // Decode ikon di IO (bukan main thread) + cache antar-buka sheet.
                    val icon by produceState<ImageBitmap?>(
                        initialValue = appIconCache.get(app.pkg),
                        app.pkg
                    ) {
                        if (value == null) {
                            value = appIconCache.get(app.pkg) ?: withContext(Dispatchers.IO) {
                                runCatching {
                                    appCtx.packageManager.getApplicationIcon(app.pkg)
                                        .toImageBitmap(96)
                                }.getOrNull()?.also { appIconCache.put(app.pkg, it) }
                            }
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .toggleable(value = selected, role = Role.Checkbox) { checked ->
                                History.prefs.update {
                                    it.copy(
                                        selectedApps = if (checked)
                                            it.selectedApps + app.pkg
                                        else it.selectedApps - app.pkg
                                    )
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val iconBitmap = icon
                        if (iconBitmap != null) {
                            androidx.compose.foundation.Image(
                                iconBitmap, null,
                                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(9.dp))
                            )
                        } else {
                            Box(Modifier.size(32.dp).background(Surface2, RoundedCornerShape(9.dp)))
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                app.label, color = TextHigh, fontSize = 13.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                app.pkg, color = TextLow, fontSize = 10.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(if (selected) Mint else Color.Transparent)
                                .border(1.5.dp, if (selected) Mint else Line, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.onSecondary, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FontSheet(prefs: Prefs, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val safeFontSize = prefs.fontSize.takeIf { it.isFinite() }?.coerceIn(13f, 40f) ?: 21f
    val safeFontWeight = prefs.fontWeight.coerceIn(300, 700)
    val safeLetterSpacing = prefs.letterSpacing.takeIf { it.isFinite() }?.coerceIn(-0.5f, 2.5f) ?: 0f
    val safeLineHeight = prefs.lineHeight.takeIf { it.isFinite() }?.coerceIn(1f, 2f) ?: 1.35f
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = TextHigh
    ) {
        Column(
            Modifier
                .padding(horizontal = 16.dp)
                .heightIn(max = 690.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(UiStrings.s307, color = TextHigh, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(UiStrings.s229, color = TextLow, fontSize = 11.5.sp)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.Close, UiStrings.s315, tint = TextMid, modifier = Modifier.size(20.dp))
                }
            }

            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Surface2.copy(alpha = 0.7f))
                    .border(1.dp, Line.copy(alpha = 0.6f), RoundedCornerShape(18.dp))
                    .padding(16.dp)
            ) {
                val previewSize = safeFontSize
                Text(
                    UiStrings.s097,
                    color = TextHigh,
                    fontSize = previewSize.sp,
                    fontFamily = Fonts.family(prefs.fontId),
                    fontWeight = FontWeight(safeFontWeight),
                    letterSpacing = safeLetterSpacing.sp,
                    lineHeight = (previewSize * safeLineHeight).sp
                )
            }

            Spacer(Modifier.height(14.dp))
            Column(
                Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Fonts.choices.chunked(2).forEach { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        row.forEach { font ->
                            val active = prefs.fontId == font.id
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (active) Violet.copy(alpha = 0.16f) else Surface2.copy(alpha = 0.6f))
                                    .border(
                                        1.5.dp,
                                        if (active) Violet.copy(alpha = 0.7f) else Line.copy(alpha = 0.6f),
                                        RoundedCornerShape(14.dp)
                                    )
                                    .selectable(selected = active, role = Role.RadioButton) {
                                        History.prefs.update { it.copy(fontId = font.id) }
                                    }
                                    .padding(12.dp)
                            ) {
                                Text(
                                    "Aa Bb",
                                    color = TextHigh,
                                    fontSize = 18.sp,
                                    fontFamily = Fonts.family(font.id)
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    font.title,
                                    color = if (active) VioletSoft else TextMid,
                                    fontSize = 11.sp,
                                    fontFamily = Fonts.family(font.id),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            SliderRow(
                label = UiStrings.s318,
                value = safeFontSize,
                range = 13f..40f,
                valueText = "${safeFontSize.roundToInt()} sp"
            ) { v ->
                if (v.isFinite()) History.prefs.update {
                    it.copy(fontSize = v.roundToInt().coerceIn(13, 40).toFloat())
                }
            }
            SliderRow(
                label = UiStrings.s143,
                value = safeFontWeight.toFloat(),
                range = 300f..700f,
                valueText = "$safeFontWeight"
            ) { v ->
                if (v.isFinite()) History.prefs.update {
                    it.copy(fontWeight = ((v / 100f).roundToInt() * 100).coerceIn(300, 700))
                }
            }
            SliderRow(
                label = UiStrings.s128,
                value = safeLetterSpacing,
                range = -0.5f..2.5f,
                valueText = String.format(Locale.US, "%.1f", safeLetterSpacing)
            ) { v ->
                if (v.isFinite()) History.prefs.update {
                    it.copy(letterSpacing = ((v * 10f).roundToInt() / 10f).coerceIn(-0.5f, 2.5f))
                }
            }
            SliderRow(
                label = UiStrings.s305,
                value = safeLineHeight,
                range = 1.0f..2.0f,
                valueText = String.format(Locale.US, "%.2f", safeLineHeight)
            ) { v ->
                if (v.isFinite()) History.prefs.update {
                    it.copy(lineHeight = ((v * 100f).roundToInt() / 100f).coerceIn(1f, 2f))
                }
            }
            Spacer(Modifier.height(20.dp))
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}