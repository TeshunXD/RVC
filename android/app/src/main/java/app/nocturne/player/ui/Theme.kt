package app.nocturne.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.nocturne.player.R

/** Dark system palette: true-black backgrounds, layered greys, grey secondary text, one red accent. */
object N {
    val bg = Color(0xFF000000)
    val panel = Color(0xFF1C1C1E)      // grouped / raised surfaces
    val elev = Color(0xFF1C1C1E)
    val elev2 = Color(0xFF2C2C2E)
    val elev3 = Color(0xFF3A3A3C)
    val text = Color.White
    val sub = Color(0xFF98989F)        // secondary label
    val muted = Color(0xFF6E6E73)      // tertiary label
    val line = Color(0xFF38383A)       // hairline separators
    val fill = Color(0x3D787880)       // translucent control fill
    val bar = Color(0xF7242426)        // floating bars (translucent)
    val defaultAccent = Color(0xFFFA2D48)
    val accents = listOf("#fa2d48", "#ff9f0a", "#30d158", "#0a84ff", "#bf5af2", "#ff375f", "#64d2ff")
}

val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)
val InterDisplay = FontFamily(Font(R.font.inter_display_bold, FontWeight.Bold))

/** Text styles, sized like the platform's type ramp (large title 34, title 2 22, headline 17, body 17, subhead 15, footnote 13). */
object T {
    val largeTitle = TextStyle(fontFamily = InterDisplay, fontWeight = FontWeight.Bold, fontSize = 34.sp, lineHeight = 41.sp, letterSpacing = (-0.4).sp)
    val title1 = TextStyle(fontFamily = InterDisplay, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.3).sp)
    val title2 = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Bold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.35).sp)
    val title3 = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 25.sp, letterSpacing = (-0.3).sp)
    val headline = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.4).sp)
    val body = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.4).sp)
    val row = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = (-0.3).sp)
    val callout = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = (-0.3).sp)
    val subhead = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.2).sp)
    val footnote = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = (-0.1).sp)
    val caption = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp)
    val tab = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 10.sp, lineHeight = 12.sp)
}

val LocalAccent = staticCompositionLocalOf { N.defaultAccent }

fun parseColor(hex: String?, fallback: Color = N.defaultAccent): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

@Composable
fun NocturneTheme(accent: Color, content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = accent, onPrimary = Color.White, secondary = accent,
        background = N.bg, onBackground = N.text, surface = N.panel, onSurface = N.text,
        surfaceVariant = N.elev2, onSurfaceVariant = N.sub, surfaceContainer = N.elev, surfaceContainerHigh = N.elev2,
        surfaceContainerHighest = N.elev3, surfaceContainerLow = N.panel, outline = N.muted, outlineVariant = N.line,
    )
    val type = Typography(
        displayLarge = T.largeTitle, headlineLarge = T.largeTitle, headlineMedium = T.title1, headlineSmall = T.title2,
        titleLarge = T.title2, titleMedium = T.headline, titleSmall = T.subhead,
        bodyLarge = T.body, bodyMedium = T.subhead.copy(color = N.sub), bodySmall = T.footnote,
        labelLarge = T.headline.copy(fontSize = 15.sp), labelMedium = T.footnote, labelSmall = T.tab,
    )
    androidx.compose.runtime.CompositionLocalProvider(LocalAccent provides accent) {
        MaterialTheme(colorScheme = scheme, typography = type) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides N.text, androidx.compose.material3.LocalTextStyle provides T.body, content = content)
        }
    }
}
