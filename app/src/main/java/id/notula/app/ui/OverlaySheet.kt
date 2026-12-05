package id.notula.app.ui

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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

private val swatches = listOf(
    "Putih" to 0xFFFFFFFF.toInt(),
    "Mint" to 0xFF6EE7C8.toInt(),
    "Kuning" to 0xFFFFD166.toInt(),
    "Violet" to 0xFFB9A6FF.toInt(),
    "Coral" to 0xFFFF7A9A.toInt(),
    "Biru" to 0xFF8FD6FF.toInt(),
    "Hitam" to 0xFF111118.toInt()
)

private val bgSwatches = listOf(
    "Hitam" to 0xFF08080E.toInt(),
    "Navy" to 0xFF101A33.toInt(),
    "Ungu" to 0xFF1B1030.toInt(),
    "Marun" to 0xFF2A1018.toInt(),
    "Hijau" to 0xFF0C241C.toInt(),
    "Abu" to 0xFF1C1C24.toInt(),
    "Putih" to 0xFFF2F2F7.toInt()
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OverlaySheet(prefs: Prefs, onDismiss: () -> Unit) {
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
                .height(660.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tampilan overlay", color = TextHigh, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text("Caption yang muncul di atas film atau video.", color = TextLow, fontSize = 11.5.sp)
                }
                Icon(
                    Icons.Rounded.Close, "Tutup", tint = TextMid,
                    modifier = Modifier
                        .size(20.dp)
                        .clickable { onDismiss() }
                )
            }

            Spacer(Modifier.height(14.dp))
            // pratinjau
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF12121C))
                    .border(1.dp, Line.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                    .padding(12.dp)
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Color(prefs.overlayBgColor).copy(alpha = prefs.overlayBgAlpha.coerceIn(0.15f, 1f))
                        )
                        .border(1.dp, Violet.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(Mint, CircleShape))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "NOTULA",
                            color = VioletSoft,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.3.sp
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Ini contoh caption yang mengambang di atas video.",
                        color = Color(prefs.overlayTextColor),
                        fontSize = prefs.overlayFontSize.sp,
                        fontFamily = Fonts.family(prefs.overlayFontId),
                        fontWeight = FontWeight(prefs.overlayFontWeight),
                        lineHeight = (prefs.overlayFontSize * 1.35f).sp,
                        maxLines = prefs.overlayLines
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("Jenis huruf", color = TextMid, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Fonts.choices.forEach { font ->
                    val active = prefs.overlayFontId == font.id
                    Text(
                        font.title,
                        color = if (active) VioletSoft else TextMid,
                        fontSize = 11.5.sp,
                        fontFamily = Fonts.family(font.id),
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (active) Violet.copy(alpha = 0.18f) else Surface2.copy(alpha = 0.6f))
                            .border(
                                1.dp,
                                if (active) Violet.copy(alpha = 0.6f) else Line.copy(alpha = 0.5f),
                                RoundedCornerShape(9.dp)
                            )
                            .clickable { History.prefs.update { it.copy(overlayFontId = font.id) } }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            SliderRow(
                label = "Ukuran huruf",
                value = prefs.overlayFontSize,
                range = 10f..40f,
                valueText = "${prefs.overlayFontSize.toInt()} sp"
            ) { v -> History.prefs.update { it.copy(overlayFontSize = v) } }
            SliderRow(
                label = "Ketebalan",
                value = prefs.overlayFontWeight.toFloat(),
                range = 300f..800f,
                valueText = "${prefs.overlayFontWeight}"
            ) { v -> History.prefs.update { it.copy(overlayFontWeight = (v / 50).toInt() * 50) } }
            SliderRow(
                label = "Baris maksimum",
                value = prefs.overlayLines.toFloat(),
                range = 1f..4f,
                valueText = "${prefs.overlayLines} baris"
            ) { v -> History.prefs.update { it.copy(overlayLines = v.toInt()) } }
            SliderRow(
                label = "Transparansi lingkaran",
                value = prefs.overlayBubbleAlpha,
                range = 0.15f..1f,
                valueText = "${(prefs.overlayBubbleAlpha * 100).toInt()}%"
            ) { v -> History.prefs.update { it.copy(overlayBubbleAlpha = v) } }
            SliderRow(
                label = "Kepekatan latar",
                value = prefs.overlayBgAlpha,
                range = 0.2f..1f,
                valueText = "${(prefs.overlayBgAlpha * 100).toInt()}%"
            ) { v -> History.prefs.update { it.copy(overlayBgAlpha = v) } }

            Spacer(Modifier.height(6.dp))
            Text("Warna teks", color = TextMid, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                swatches.forEach { (name, color) ->
                    val active = prefs.overlayTextColor == color
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(color))
                            .border(
                                if (active) 2.5.dp else 1.dp,
                                if (active) VioletSoft else Line,
                                CircleShape
                            )
                            .clickable { History.prefs.update { it.copy(overlayTextColor = color) } }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("Warna latar panel", color = TextMid, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                bgSwatches.forEach { (name, color) ->
                    val active = prefs.overlayBgColor == color
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(color))
                            .border(
                                if (active) 2.5.dp else 1.dp,
                                if (active) VioletSoft else Line,
                                CircleShape
                            )
                            .clickable {
                                History.prefs.update {
                                    it.copy(
                                        overlayBgColor = color,
                                        overlayTextColor = if (color == 0xFFF2F2F7.toInt())
                                            0xFF111118.toInt() else it.overlayTextColor
                                    )
                                }
                            }
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            ToggleRow(
                title = "Rata tengah",
                subtitle = "Caption di tengah seperti subtitle film",
                checked = prefs.overlayCenter
            ) { v -> History.prefs.update { it.copy(overlayCenter = v) } }
            ToggleRow(
                title = "Tampilkan waktu",
                subtitle = "Stempel waktu kecil sebelum teks",
                checked = prefs.overlayShowTime
            ) { v -> History.prefs.update { it.copy(overlayShowTime = v) } }

            Spacer(Modifier.height(4.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Surface2.copy(alpha = 0.6f))
                    .clickable {
                        History.prefs.update { it.copy(overlayWidth = 0, overlayHeight = 0, overlayLines = 3) }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Kembalikan ukuran panel otomatis", color = VioletSoft, fontSize = 11.5.sp)
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "Tarik sudut kanan-bawah panel untuk mengubah ukuran. Tombol A− / A+ / Aa di overlay " +
                    "mengatur besar huruf dan mengganti font. Gelembung bulat di layar bisa digeser; ketuk untuk sembunyikan/munculkan caption. " +
                    "Tarik panel caption untuk memindahkannya.",
                color = TextLow, fontSize = 10.5.sp, lineHeight = 15.sp
            )
            Spacer(Modifier.height(20.dp))
            Spacer(Modifier.navigationBarsPadding())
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
