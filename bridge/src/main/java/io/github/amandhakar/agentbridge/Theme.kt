package io.github.amandhakar.agentbridge

import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.amandhakar.agenttools.R as SdkR

// The app design guide: shared neutrals, one accent per app (Agent Bridge is a deep teal), Outfit for titles and
// Manrope for everything else (both bundled with the SDK), cards at 16, fields at 12, sheets and dialogs at 28.

/** Colours Material has no role for. */
data class StateColors(val ok: Color, val warn: Color)

val LocalStateColors = staticCompositionLocalOf { StateColors(Color(0xFF187044), Color(0xFF8A4B00)) }

/** The guide's move spring, for what crosses or grows on screen. */
fun <T> moveSpring() = spring<T>(dampingRatio = 0.8f, stiffness = 200f)

/** The guide's press spring, for what answers a touch. */
fun <T> pressSpring() = spring<T>(dampingRatio = 0.6f, stiffness = 800f)

private val Outfit = FontFamily(Font(SdkR.font.agent_tools_outfit_bold, FontWeight.Bold))
private val Manrope = FontFamily(
    Font(SdkR.font.agent_tools_manrope_regular, FontWeight.Normal),
    Font(SdkR.font.agent_tools_manrope_semibold, FontWeight.SemiBold),
    Font(SdkR.font.agent_tools_manrope_bold, FontWeight.Bold),
)

private fun title(size: Int, line: Int) =
    TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = size.sp, lineHeight = line.sp)

private fun body(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Manrope, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

private val BridgeType = Typography(
    displaySmall = title(32, 40),
    headlineMedium = title(32, 40),
    headlineSmall = title(24, 32),
    titleLarge = title(20, 28),
    titleMedium = body(16, 24, FontWeight.Bold),
    titleSmall = body(14, 20, FontWeight.Bold),
    bodyLarge = body(16, 24),
    bodyMedium = body(14, 20),
    bodySmall = body(12, 18),
    labelLarge = body(14, 20, FontWeight.Bold),
    labelMedium = body(12, 16, FontWeight.SemiBold),
    labelSmall = body(12, 16, FontWeight.SemiBold),
)

private val BridgeShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun colors(dark: Boolean) = run {
    val accent = Color(if (dark) 0xFF7DD0F0 else 0xFF006685)
    val onAccent = Color(if (dark) 0xFF0F1118 else 0xFFFFFFFF)
    val bg = Color(if (dark) 0xFF0F1118 else 0xFFF7F7FA)
    val surface = Color(if (dark) 0xFF181B24 else 0xFFFFFFFF)
    val c1 = Color(if (dark) 0xFF1F2330 else 0xFFF0F0F5)
    val c2 = Color(if (dark) 0xFF272B3A else 0xFFE9E9F0)
    val on = Color(if (dark) 0xFFF2F1F7 else 0xFF1A1B22)
    val dim = Color(if (dark) 0xFFA8ACBD else 0xFF4B4E5C)
    val outline = Color(if (dark) 0xFF7A8096 else 0xFF767A8C)
    val divider = Color(if (dark) 0xFF2C3040 else 0xFFDCDDE5)
    val error = Color(if (dark) 0xFFFF8A8A else 0xFFBA1A1A)
    val tonal = accent.copy(alpha = 0.18f).compositeOver(surface)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    base.copy(
        primary = accent, onPrimary = onAccent, primaryContainer = tonal, onPrimaryContainer = on,
        secondary = accent, onSecondary = onAccent, secondaryContainer = tonal, onSecondaryContainer = on,
        background = bg, onBackground = on, surface = surface, onSurface = on,
        surfaceVariant = c1, onSurfaceVariant = dim, surfaceTint = accent,
        surfaceContainerLowest = surface, surfaceContainerLow = c1, surfaceContainer = surface,
        surfaceContainerHigh = c2, surfaceContainerHighest = c2,
        outline = outline, outlineVariant = divider, error = error, onError = onAccent,
        inverseSurface = on, inverseOnSurface = bg, inversePrimary = tonal,
    )
}

@Composable
fun BridgeTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val states = if (dark) StateColors(Color(0xFF5FD39A), Color(0xFFFFC77A)) else StateColors(Color(0xFF187044), Color(0xFF8A4B00))
    CompositionLocalProvider(LocalStateColors provides states) {
        MaterialTheme(colorScheme = colors(dark), typography = BridgeType, shapes = BridgeShapes, content = content)
    }
}
