package id.notula.app.ui

import id.notula.app.core.UiText
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.notula.app.core.CaptureMode
import id.notula.app.core.Prefs
import id.notula.app.core.TranscriptLine
import id.notula.app.ui.theme.Amber
import id.notula.app.ui.theme.Coral
import id.notula.app.ui.theme.Ink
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
import id.notula.app.util.Fmt
import kotlin.math.sin
import id.notula.app.core.UiStrings

@Composable
fun NotulaBackground(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF15102A), Color(0xFF0C0B14), Ink)
                )
            )
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(360.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Violet.copy(alpha = 0.30f), Color.Transparent),
                        center = Offset(220f, 40f),
                        radius = 700f
                    )
                )
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(420.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Mint.copy(alpha = 0.10f), Color.Transparent),
                        center = Offset(40f, 260f),
                        radius = 620f
                    )
                )
        )
        content()
    }
}

@Composable
fun LiveDot(active: Boolean, color: Color = Mint, size: Dp = 9.dp) {
    // Transisi tak berujung hanya saat aktif; saat diam tidak ada animasi berjalan.
    val pulse = if (active) {
        val transition = rememberInfiniteTransition(label = "dot")
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
            label = "pulse"
        ).value
    } else 0.5f
    Box(
        Modifier
            .size(size)
            .alpha(if (active) pulse else 0.5f)
            .background(color, CircleShape)
    )
}

@Composable
fun StatusPill(text: String, active: Boolean, tone: Color = Mint) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(tone.copy(alpha = 0.10f))
            .border(1.dp, tone.copy(alpha = 0.30f), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LiveDot(active = active, color = tone, size = 7.dp)
        Spacer(Modifier.width(7.dp))
        Text(text, color = tone, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    accent: Color = Violet,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Surface1.copy(alpha = 0.86f))
            .border(1.dp, Line.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
            .padding(16.dp)
    ) {
        if (title != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(6.dp)
                        .background(accent, CircleShape)
                )
                Spacer(Modifier.width(8.dp))
                Text(title, color = TextHigh, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, color = TextLow, fontSize = 12.sp, lineHeight = 17.sp)
                Spacer(Modifier.height(12.dp))
            } else {
                Spacer(Modifier.height(12.dp))
            }
        }
        content()
    }
}

@Composable
fun Waveform(active: Boolean, modifier: Modifier = Modifier, color: Color = Mint) {
    val bars = 46
    val levels = remember { FloatArray(bars) }
    val shown = remember { FloatArray(bars) }
    val frame = remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    var clock by remember { mutableFloatStateOf(0f) }

    // Selama merekam, gambar ulang tiap frame (~60 fps) dari level audio terbaru
    // (ring buffer SessionBus): bar bergerak mengikuti suara tanpa delay, dan
    // tetap beranimasi lembut saat sunyi.
    LaunchedEffect(active) {
        if (!active) {
            for (i in shown.indices) shown[i] = 0f
            frame.longValue++
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                last = now
                clock += dt
                id.notula.app.core.SessionBus.copyWave(levels, now)
                // Serang cepat, lepas agak lambat: responsif tapi tidak kaku.
                val attack = 1f - kotlin.math.exp(-dt * 32f)
                val release = 1f - kotlin.math.exp(-dt * 7.5f)
                for (i in shown.indices) {
                    val target = levels[i]
                    val cur = shown[i]
                    shown[i] = if (target > cur) cur + (target - cur) * attack
                    else cur + (target - cur) * release
                }
                frame.longValue++
            }
        }
    }

    androidx.compose.foundation.Canvas(modifier) {
        // Baca state frame agar Canvas digambar ulang setiap frame tanpa recompose.
        val f = frame.longValue
        val t = clock
        val ratio = 1.35f
        val gap = size.width / (bars * ratio + (bars - 1))
        val barWidth = gap * ratio
        val midY = size.height / 2f
        val maxH = size.height * 0.9f
        for (i in 0 until bars) {
            if (active) {
                val seedRaw = sin(i * 0.45f + t * 2.6f) * 0.65f + sin(i * 0.21f - t * 2.1f) * 0.35f
                val seed = (seedRaw * 0.5f + 0.5f).coerceIn(0f, 1f)
                // Saat sunyi: gelombang idle yang bergerak pelan.
                val idle = 0.13f + 0.20f * seed
                // Saat ada suara: tinggi bar mengikuti level potongan audio itu.
                val lvl = ((shown[i] - 0.025f) / 0.975f).coerceIn(0f, 1f)
                val sound = (0.22f + 1.05f * kotlin.math.sqrt(lvl)) * (0.45f + 0.55f * seed)
                val target = maxOf(idle, sound).coerceAtMost(1f)
                val h = (target * maxH).coerceAtLeast(5f).coerceAtMost(size.height)
                drawRoundRect(
                    color = color.copy(alpha = (0.34f + 0.55f * lvl + 0.20f * seed).coerceIn(0f, 1f)),
                    topLeft = Offset(i * (barWidth + gap), midY - h / 2),
                    size = androidx.compose.ui.geometry.Size(barWidth, h),
                    cornerRadius = CornerRadius(barWidth / 2, barWidth / 2)
                )
            } else {
                val wave = sin(i * 0.45f) * 0.65f + sin(i * 0.21f) * 0.35f
                val seed = (wave * 0.5f + 0.5f).coerceIn(0f, 1f)
                val target = 0.18f + 0.22f * seed
                val h = (target.coerceIn(0.08f, 1f) * maxH).coerceAtLeast(6f)
                drawRoundRect(
                    color = color.copy(alpha = 0.30f + 0.2f * seed),
                    topLeft = Offset(i * (barWidth + gap), midY - h / 2),
                    size = androidx.compose.ui.geometry.Size(barWidth, h),
                    cornerRadius = CornerRadius(barWidth / 2, barWidth / 2)
                )
            }
        }
    }
}

@Composable
fun RecordButton(
    recording: Boolean,
    busy: Boolean = false,
    stopping: Boolean = false,
    starting: Boolean = false,
    startingLabel: String = UiText.preparingSession,
    onClick: () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        label = "press"
    )
    // Denyut hanya saat merekam/berhenti; saat idle tidak perlu 60 fps terus.
    val glow = if (recording || busy || stopping || starting) {
        val transition = rememberInfiniteTransition(label = "glow")
        transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 0.75f,
            animationSpec = infiniteRepeatable(tween(1400), RepeatMode.Reverse),
            label = "glow"
        ).value
    } else 0.35f
    val ring = if (recording || stopping) Coral else if (starting) Mint else Violet
    Box(
        Modifier
            .scale(scale)
            .size(96.dp)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    listOf(
                        ring.copy(alpha = if (recording || busy || stopping || starting) glow else 0.55f),
                        Mint.copy(alpha = 0.35f)
                    )
                )
            )
            .padding(5.dp)
            .semantics {
                if (stopping) contentDescription = UiText.stopping
                else if (starting) contentDescription = startingLabel
                else if (busy) contentDescription = UiText.busy
            }
            .clickable(
                interactionSource = source, indication = null,
                enabled = !busy && !starting, role = Role.Button, onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFF1B1729), Color(0xFF15131F))))
                .border(1.dp, ring.copy(alpha = 0.5f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (busy || starting) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    color = Coral,
                    strokeWidth = 2.5.dp
                )
            } else {
                Icon(
                    imageVector = if (recording || stopping) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = if (stopping || busy || starting) null
                    else if (recording) UiStrings.s038 else UiStrings.s203,
                    tint = if (recording || stopping) Coral else TextHigh,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
    }
}

@Composable
fun ModeChips(selected: CaptureMode, enabled: Boolean = true, onSelect: (CaptureMode) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Surface1.copy(alpha = 0.7f))
            .border(1.dp, Line.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
            .selectableGroup()
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        CaptureMode.entries.forEach { mode ->
            val active = mode == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(13.dp))
                    .background(if (active) Violet.copy(alpha = 0.22f) else Color.Transparent)
                    .border(
                        1.dp,
                        if (active) Violet.copy(alpha = 0.6f) else Color.Transparent,
                        RoundedCornerShape(13.dp)
                    )
                    .heightIn(min = 48.dp)
                    .selectable(selected = active, enabled = enabled, role = Role.RadioButton) {
                        onSelect(mode)
                    }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    mode.label,
                    color = if (active) VioletSoft else TextMid,
                    fontSize = 12.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun SourceBadge(
    text: String,
    icon: ImageBitmap? = null,
    color: Color = Mint,
    modifier: Modifier = Modifier
) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.10f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Image(icon, contentDescription = null, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
        } else {
            Icon(Icons.Rounded.GraphicEq, null, tint = color, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, color = color, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SpeakerBadge(
    name: String,
    gender: String? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val color = when (gender?.uppercase(java.util.Locale.ROOT)) {
        "W" -> VioletSoft
        "M" -> Mint
        else -> TextMid
    }
    Box(
        modifier
            .then(
                if (onClick != null) {
                    Modifier
                        .heightIn(min = 48.dp)
                        .widthIn(min = 48.dp)
                        .clickable(role = Role.Button) { onClick() }
                } else Modifier
            ),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(color.copy(alpha = 0.10f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Rounded.Person, null, tint = color, modifier = Modifier.size(11.dp))
            Spacer(Modifier.width(4.dp))
            Text(name, color = color, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun uiFontSize(v: Float): Float =
    if (v.isFinite()) v.coerceIn(10f, 40f) else 21f
private fun uiLetterSpacing(v: Float): Float =
    if (v.isFinite()) v.coerceIn(-0.5f, 2.5f) else 0f
private fun uiLineHeight(v: Float): Float =
    if (v.isFinite()) v.coerceIn(1f, 2f) else 1.35f

@Composable
fun TranscriptRow(
    line: TranscriptLine,
    prefs: Prefs,
    appIcon: ImageBitmap? = null,
    onSpeakerClick: (() -> Unit)? = null
) {
    if (line.isSound) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, top = 1.dp, bottom = 1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "♪", color = TextLow, fontSize = 10.sp,
                modifier = Modifier.clearAndSetSemantics {}
            )
            Spacer(Modifier.width(5.dp))
            Text(
                line.text,
                color = TextMid,
                fontSize = (uiFontSize(prefs.fontSize) * 0.8f).sp,
                fontFamily = Fonts.family(prefs.fontId),
                fontWeight = FontWeight(prefs.fontWeight.coerceIn(100, 900)),
                fontStyle = FontStyle.Italic,
                letterSpacing = uiLetterSpacing(prefs.letterSpacing).sp,
                lineHeight = (uiFontSize(prefs.fontSize) * 0.8f * uiLineHeight(prefs.lineHeight)).sp,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (prefs.showTimestamps) {
                Spacer(Modifier.width(8.dp))
                Text(Fmt.duration(line.offsetMs), color = TextLow, fontSize = 9.sp)
            }
        }
        return
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Surface1.copy(alpha = 0.55f))
            .border(1.dp, Line.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (prefs.showTimestamps) {
                    Text(
                        Fmt.duration(line.offsetMs),
                        color = TextLow,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    line.source?.let { src ->
                        SourceBadge(
                            text = src.label.ifBlank { UiText.microphone },
                            icon = appIcon,
                            color = if (src.pkg.isBlank()) VioletSoft else Mint,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    line.speaker?.let { spk ->
                        SpeakerBadge(
                            spk, line.speakerGender, onSpeakerClick,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                }
                if (line.text.isNotBlank()) {
                    Icon(
                        Icons.Rounded.GraphicEq, null,
                        tint = TextLow, modifier = Modifier.size(12.dp)
                    )
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(
                text = line.text,
                color = TextHigh,
                fontSize = uiFontSize(prefs.fontSize).sp,
                fontFamily = Fonts.family(prefs.fontId),
                fontWeight = FontWeight(prefs.fontWeight.coerceIn(100, 900)),
                letterSpacing = uiLetterSpacing(prefs.letterSpacing).sp,
                lineHeight = (uiFontSize(prefs.fontSize) * uiLineHeight(prefs.lineHeight)).sp
            )
        }
}

@Composable
fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    onChange: (Float) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = TextMid, fontSize = 12.5.sp)
            Spacer(Modifier.weight(1f))
            Text(valueText, color = VioletSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = if (value.isFinite()) value.coerceIn(range.start, range.endInclusive)
            else range.start,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.semantics { stateDescription = valueText },
            colors = SliderDefaults.colors(
                thumbColor = VioletSoft,
                activeTrackColor = Violet,
                inactiveTrackColor = Surface3
            )
        )
    }
}

@Composable
fun InfoBanner(
    title: String,
    body: String,
    tone: Color = Amber,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(tone.copy(alpha = 0.08f))
            .border(1.dp, tone.copy(alpha = 0.25f), RoundedCornerShape(18.dp))
            .padding(14.dp)
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = tone, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(body, color = TextMid, fontSize = 12.sp, lineHeight = 17.sp)
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    actionLabel,
                    color = tone,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { onAction() }
                        .padding(horizontal = 8.dp, vertical = 12.dp)
                )
            }
        }
    }
}

@Composable
fun IconChip(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tone: Color = VioletSoft,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 7.dp)
) {
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Surface2.copy(alpha = 0.8f))
            .border(1.dp, Line.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .then(
                if (onClick != null) Modifier
                    .heightIn(min = 48.dp)
                    .widthIn(min = 48.dp)
                    .clickable(role = Role.Button) { onClick() }
                else Modifier
            )
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, tint = tone, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text,
            color = TextHigh,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false
        )
    }
}

@Composable
fun DividerLine() {
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Line.copy(alpha = 0.55f))
    )
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(java.util.Locale.ROOT),
        modifier = modifier.padding(start = 4.dp, bottom = 8.dp),
        color = TextLow,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.2.sp
    )
}

