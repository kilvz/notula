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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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

data class InstalledApp(val pkg: String, val label: String)

suspend fun loadInstalledApps(context: android.content.Context): List<InstalledApp> =
    withContext(Dispatchers.IO) {
        val pm = context.packageManager
        fun queryPkgs(intent: Intent, flags: Int): List<String> =
            if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(flags.toLong())
                ).map { it.activityInfo.packageName }
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(intent, flags).map { it.activityInfo.packageName }
            }

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val fromLauncher = runCatching {
            queryPkgs(launcherIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrDefault(emptyList())
        val fromMain = runCatching {
            queryPkgs(Intent(Intent.ACTION_MAIN), 0)
        }.getOrDefault(emptyList())
        // Varian Play: tanpa QUERY_ALL_PACKAGES. Daftar hanya dari kueri
        // MAIN/LAUNCHER di atas (dideklarasikan di <queries> manifest),
        // itulah satu-satunya daftar aplikasi yang boleh terlihat.
        val fromInstalled = if (BuildConfig.PLAY) {
            emptyList()
        } else {
            runCatching {
                pm.getInstalledApplications(PackageManager.GET_META_DATA).map { it.packageName }
            }.getOrDefault(emptyList())
        }

        val packages = LinkedHashSet<String>()
        packages.addAll(fromLauncher)
        packages.addAll(fromMain)
        packages.addAll(fromInstalled)
        packages.remove(context.packageName)

        val apps = packages.mapNotNull { pkg ->
            runCatching {
                val info = pm.getApplicationInfo(pkg, 0)
                val label = pm.getApplicationLabel(info).toString()
                InstalledApp(pkg, label.ifBlank { pkg })
            }.getOrNull()
        }.sortedBy { it.label.lowercase() }

        android.util.Log.d(
            "NotulaApps",
            "launcher=${fromLauncher.size} main=${fromMain.size} installed=${fromInstalled.size} final=${apps.size}"
        )
        apps
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPickerSheet(prefs: Prefs, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val apps by produceState(initialValue = emptyList<InstalledApp>()) {
        value = loadInstalledApps(ctx)
    }
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter { it.label.contains(query, true) || it.pkg.contains(query, true) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Surface1,
        contentColor = TextHigh
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text("Sumber aplikasi", color = TextHigh, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(
                "Pilih aplikasi yang audionya ingin ditranskrip. Kosong = semua aplikasi.",
                color = TextLow, fontSize = 11.5.sp
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Cari aplikasi…", fontSize = 13.sp) },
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
                    "${prefs.selectedApps.size} dipilih",
                    color = VioletSoft, fontSize = 12.sp, modifier = Modifier.weight(1f)
                )
                if (prefs.selectedApps.isNotEmpty()) {
                    Text(
                        "Bersihkan",
                        color = TextMid, fontSize = 12.sp,
                        modifier = Modifier.clickable {
                            History.prefs.update { it.copy(selectedApps = emptySet()) }
                        }
                    )
                }
            }
            LazyColumn(
                Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .navigationBarsPadding()
            ) {
                items(filtered, key = { it.pkg }) { app ->
                    val selected = prefs.selectedApps.contains(app.pkg)
                    val icon = remember(app.pkg) {
                        runCatching { ctx.packageManager.getApplicationIcon(app.pkg).toImageBitmap(96) }.getOrNull()
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                val next = if (selected) prefs.selectedApps - app.pkg else prefs.selectedApps + app.pkg
                                History.prefs.update { it.copy(selectedApps = next) }
                            }
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (icon != null) {
                            androidx.compose.foundation.Image(
                                icon, null,
                                modifier = Modifier.size(32.dp).clip(RoundedCornerShape(9.dp))
                            )
                        } else {
                            Box(Modifier.size(32.dp).background(Surface2, RoundedCornerShape(9.dp)))
                        }
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(app.label, color = TextHigh, fontSize = 13.sp, maxLines = 1)
                            Text(app.pkg, color = TextLow, fontSize = 10.sp, maxLines = 1)
                        }
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(if (selected) Mint else Color.Transparent)
                                .border(1.5.dp, if (selected) Mint else Line, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) Icon(Icons.Rounded.Check, null, tint = Color(0xFF06251E), modifier = Modifier.size(14.dp))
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
                    Text("Tipografi transkrip", color = TextHigh, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text("Pilih huruf, atur ukuran dan spasinya.", color = TextLow, fontSize = 11.5.sp)
                }
                Icon(
                    Icons.Rounded.Close, "Tutup", tint = TextMid,
                    modifier = Modifier.size(20.dp).clickable { onDismiss() }
                )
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
                Text(
                    "Halo! Ini contoh transkrip suara kamu.",
                    color = TextHigh,
                    fontSize = prefs.fontSize.sp,
                    fontFamily = Fonts.family(prefs.fontId),
                    fontWeight = FontWeight(prefs.fontWeight),
                    letterSpacing = prefs.letterSpacing.sp,
                    lineHeight = (prefs.fontSize * prefs.lineHeight).sp
                )
            }

            Spacer(Modifier.height(14.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Fonts.choices.forEach { font ->
                    val active = prefs.fontId == font.id
                    Column(
                        Modifier
                            .fillMaxWidth(0.48f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (active) Violet.copy(alpha = 0.16f) else Surface2.copy(alpha = 0.6f))
                            .border(
                                1.5.dp,
                                if (active) Violet.copy(alpha = 0.7f) else Line.copy(alpha = 0.6f),
                                RoundedCornerShape(14.dp)
                            )
                            .clickable { History.prefs.update { it.copy(fontId = font.id) } }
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
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            SliderRow(
                label = "Ukuran",
                value = prefs.fontSize,
                range = 13f..40f,
                valueText = "${prefs.fontSize.toInt()} sp"
            ) { v -> History.prefs.update { it.copy(fontSize = v) } }
            SliderRow(
                label = "Ketebalan",
                value = prefs.fontWeight.toFloat(),
                range = 300f..700f,
                valueText = "${prefs.fontWeight}"
            ) { v -> History.prefs.update { it.copy(fontWeight = (v / 50).toInt() * 50) } }
            SliderRow(
                label = "Jarak huruf",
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
            Spacer(Modifier.height(20.dp))
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}