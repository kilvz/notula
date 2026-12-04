package id.notula.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF0A0A10)
val Surface1 = Color(0xFF12121C)
val Surface2 = Color(0xFF1A1A28)
val Surface3 = Color(0xFF232334)
val Violet = Color(0xFF8B6CFF)
val VioletSoft = Color(0xFFB9A6FF)
val Mint = Color(0xFF6EE7C8)
val Coral = Color(0xFFFF7A9A)
val Amber = Color(0xFFFFC46B)
val TextHigh = Color(0xFFF4F3FA)
val TextMid = Color(0xFFA3A2BA)
val TextLow = Color(0xFF6E6D86)
val Line = Color(0xFF2A2A3D)

private val scheme = darkColorScheme(
    primary = Violet,
    onPrimary = Color(0xFF140F2E),
    primaryContainer = Color(0xFF2A2150),
    onPrimaryContainer = VioletSoft,
    secondary = Mint,
    onSecondary = Color(0xFF06251E),
    tertiary = Coral,
    background = Ink,
    onBackground = TextHigh,
    surface = Surface1,
    onSurface = TextHigh,
    surfaceVariant = Surface2,
    onSurfaceVariant = TextMid,
    outline = Line,
    outlineVariant = Color(0xFF1F1F2E),
    error = Coral
)

@Composable
fun NotulaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = scheme,
        typography = MaterialTheme.typography.copy(
            bodyLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 16.sp, lineHeight = 24.sp),
            labelLarge = TextStyle(fontFamily = FontFamily.Default, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        ),
        content = content
    )
}
