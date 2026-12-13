package app.nocturne.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** The website's colours (styles.css :root). */
object N {
    val bg = Color(0xFF000000)
    val panel = Color(0xFF121212)
    val elev = Color(0xFF1F1F1F)
    val elev2 = Color(0xFF2A2A2A)
    val text = Color.White
    val sub = Color(0xFFB3B3B3)
    val muted = Color(0xFF7A7A7A)
    val line = Color(0x1AFFFFFF)
    val defaultAccent = Color(0xFFFA2D48)
    val accents = listOf("#fa2d48", "#1ed760", "#4f8cff", "#b26bff", "#ff8a3d", "#ffd23f", "#2dd4bf")
}

fun parseColor(hex: String?, fallback: Color = N.defaultAccent): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

@Composable
fun NocturneTheme(accent: Color, content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = accent, onPrimary = Color.White, secondary = accent,
        background = N.bg, onBackground = N.text, surface = N.panel, onSurface = N.text,
        surfaceVariant = N.elev, onSurfaceVariant = N.sub, surfaceContainer = N.elev, surfaceContainerHigh = N.elev2,
        surfaceContainerHighest = N.elev2, surfaceContainerLow = N.panel, outline = N.muted, outlineVariant = N.line,
    )
    val base = Typography()
    val type = Typography(
        headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        bodyMedium = base.bodyMedium.copy(color = N.sub),
        labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium),
    )
    MaterialTheme(colorScheme = scheme, typography = type, content = content)
}
