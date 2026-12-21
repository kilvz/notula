package id.notula.app.ui

import id.notula.app.core.UiText
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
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
import id.notula.app.core.UiStrings
import kotlin.math.roundToInt

private val swatches: List<Pair<String, Int>>
    get() = listOf(
    UiStrings.s243 to 0xFFFFFFFF.toInt(),
    "Mint" to 0xFF6EE7C8.toInt(),
    UiStrings.s146 to 0xFFFFD166.toInt(),
    UiStrings.s331 to 0xFFB9A6FF.toInt(),
    "Coral" to 0xFFFF7A9A.toInt(),
    UiStrings.s049 to 0xFF8FD6FF.toInt(),
    UiStrings.s113 to 0xFF111118.toInt()
)

private val bgSwatches: List<Pair<String, Int>>
    get() = listOf(
    UiStrings.s113 to 0xFF08080E.toInt(),
    UiStrings.s205 to 0xFF101A33.toInt(),
    UiStrings.s328 to 0xFF1B1030.toInt(),
    UiStrings.s164 to 0xFF2A1018.toInt(),
    UiStrings.s111 to 0xFF0C241C.toInt(),
    UiStrings.s005 to 0xFF1C1C24.toInt(),
    UiStrings.s243 to 0xFFF2F2F7.toInt()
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
                .heightIn(max = 660.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(UiStrings.s290, color = TextHigh, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                    Text(UiStrings.s059, color = TextLow, fontSize = 11.5.sp)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.Close, UiStrings.s315, tint = TextMid, modifier = Modifier.size(20.dp))
                }
            }

            Spacer(Modifier.height(14.dp))
            // pratinjau
            Column(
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
                            Color(prefs.overlayBgColor).copy(alpha = prefs.overlayBgAlpha.coerceIn(0.2f, 1f))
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
                        (if (prefs.overlayShowTime) "00:03  " else "") + UiStrings.s116,
                        color = Color(prefs.overlayTextColor),
                        fontSize = prefs.overlayFontSize.coerceIn(10f, 40f).sp,
                        fontFamily = Fonts.family(prefs.overlayFontId),
                        fontWeight = FontWeight(prefs.overlayFontWeight.coerceIn(100, 900)),
                        lineHeight = (prefs.overlayFontSize.coerceIn(10f, 40f) * 1.35f).sp,
                        maxLines = prefs.overlayLines.coerceIn(1, 4),
                        textAlign = if (prefs.overlayCenter) androidx.compose.ui.text.style.TextAlign.Center
                        else androidx.compose.ui.text.style.TextAlign.Start,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF6EE7C8).copy(alpha = prefs.overlayBubbleAlpha.coerceIn(0.15f, 1f))),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Aa", color = Color(0xFF0B0B12), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(UiStrings.s130, color = TextMid, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Fonts.choices.forEach { font ->
                    val active = prefs.overlayFontId == font.id
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (active) Violet.copy(alpha = 0.18f) else Surface2.copy(alpha = 0.6f))
                            .border(
                                1.dp,
                                if (active) Violet.copy(alpha = 0.6f) else Line.copy(alpha = 0.5f),
                                RoundedCornerShape(9.dp)
                            )
                            .selectable(selected = active, role = Role.RadioButton) {
                                History.prefs.update { it.copy(overlayFontId = font.id) }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            font.title,
                            color = if (active) VioletSoft else TextMid,
                            fontSize = 11.5.sp,
                            fontFamily = Fonts.family(font.id)
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            SliderRow(
                label = UiStrings.s319,
                value = prefs.overlayFontSize,
                range = 10f..40f,
                valueText = "${prefs.overlayFontSize.roundToInt()} sp"
            ) { v ->
                if (v.isFinite()) History.prefs.update {
                    it.copy(overlayFontSize = v.roundToInt().coerceIn(10, 40).toFloat())
                }
            }
            SliderRow(
                label = UiStrings.s143,
                value = prefs.overlayFontWeight.toFloat(),
                range = 300f..700f,
                valueText = "${prefs.overlayFontWeight}"
            ) { v ->
                if (v.isFinite()) History.prefs.update {
                    it.copy(overlayFontWeight = ((v / 100f).roundToInt() * 100).coerceIn(300, 700))
                }
            }
            SliderRow(
                label = UiStrings.s028,
                value = prefs.overlayLines.toFloat(),
                range = 1f..4f,
                valueText = UiText.overlayLines(prefs.overlayLines)
            ) { v ->
                if (v.isFinite()) History.prefs.update {
                    it.copy(overlayLines = v.roundToInt().coerceIn(1, 4))
                }
            }
            SliderRow(
                label = UiStrings.s312,
                value = prefs.overlayBubbleAlpha,
                range = 0.15f..1f,
                valueText = "${(prefs.overlayBubbleAlpha * 100).roundToInt()}%"
            ) { v -> if (v.isFinite()) History.prefs.update { it.copy(overlayBubbleAlpha = v.coerceIn(0.15f, 1f)) } }
            SliderRow(
                label = UiStrings.s142,
                value = prefs.overlayBgAlpha,
                range = 0.2f..1f,
                valueText = "${(prefs.overlayBgAlpha * 100).roundToInt()}%"
            ) { v -> if (v.isFinite()) History.prefs.update { it.copy(overlayBgAlpha = v.coerceIn(0.2f, 1f)) } }

            Spacer(Modifier.height(6.dp))
            Text(UiStrings.s333, color = TextMid, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                swatches.forEach { (name, color) ->
                    val active = prefs.overlayTextColor == color
                    Box(
                        Modifier
                            .semantics { contentDescription = name }
                            .size(44.dp)
                            .clip(CircleShape)
                            .selectable(selected = active, role = Role.RadioButton) {
                                History.prefs.update { it.copy(overlayTextColor = color) }
                            },
                        contentAlignment = Alignment.Center
                    ) {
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
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(UiStrings.s332, color = TextMid, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                bgSwatches.forEach { (name, color) ->
                    val active = prefs.overlayBgColor == color
                    Box(
                        Modifier
                            .semantics { contentDescription = name }
                            .size(44.dp)
                            .clip(CircleShape)
                            .selectable(selected = active, role = Role.RadioButton) {
                                History.prefs.update {
                                    it.copy(
                                        overlayBgColor = color,
                                        overlayTextColor = when {
                                            color == 0xFFF2F2F7.toInt() -> 0xFF111118.toInt()
                                            // Kembali dari latar putih ke gelap: teks hitam
                                            // yang dipasang untuk latar putih dipulihkan putih.
                                            it.overlayBgColor == 0xFFF2F2F7.toInt() &&
                                                it.overlayTextColor == 0xFF111118.toInt() ->
                                                0xFFFFFFFF.toInt()
                                            else -> it.overlayTextColor
                                        }
                                    )
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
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
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            ToggleRow(
                title = UiStrings.s246,
                subtitle = UiStrings.s057,
                checked = prefs.overlayCenter
            ) { v -> History.prefs.update { it.copy(overlayCenter = v) } }
            ToggleRow(
                title = UiStrings.s294,
                subtitle = UiStrings.s283,
                checked = prefs.overlayShowTime
            ) { v -> History.prefs.update { it.copy(overlayShowTime = v) } }

            Spacer(Modifier.height(4.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Surface2.copy(alpha = 0.6f))
                    .clickable {
                        History.prefs.update { it.copy(overlayWidth = 0, overlayHeight = 0) }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(UiStrings.s138, color = VioletSoft, fontSize = 11.5.sp)
            }

            Spacer(Modifier.height(10.dp))
            Text(
                UiText.overlayInstructions,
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
