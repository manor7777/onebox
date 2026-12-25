package app.onebox.ui

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import app.onebox.R

fun parseAccent(hex: String): Color? = runCatching {
    Color(android.graphics.Color.parseColor(if (hex.startsWith("#")) hex else "#$hex"))
}.getOrNull()

val Inter = FontFamily(
    Font(R.font.inter_light, FontWeight.Light), Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium), Font(R.font.inter_semibold, FontWeight.SemiBold),
)

/** Colours Material has no name for (bars, the accent over photos). Everything else comes from MaterialTheme.colorScheme. */
val LocalPalette = staticCompositionLocalOf { Palette(0xFF9FC1D6.toInt(), dark = true) }

private fun scheme(p: Palette): ColorScheme {
    fun c(v: Int) = Color(v)
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = c(p.accent), onPrimary = c(p.onAccent), primaryContainer = c(p.raised), onPrimaryContainer = c(p.accent),
        inversePrimary = c(p.accent), secondary = c(p.accent), onSecondary = c(p.onAccent),
        secondaryContainer = c(p.raised), onSecondaryContainer = c(p.text),
        tertiary = c(p.accent), onTertiary = c(p.onAccent), tertiaryContainer = c(p.raised), onTertiaryContainer = c(p.text),
        background = c(p.background), onBackground = c(p.text), surface = c(p.background), onSurface = c(p.text),
        surfaceVariant = c(p.raised), onSurfaceVariant = c(p.muted), surfaceTint = c(p.background),
        surfaceBright = c(p.raised), surfaceDim = c(p.background),
        surfaceContainerLowest = c(p.background), surfaceContainerLow = c(p.panel), surfaceContainer = c(p.panel),
        surfaceContainerHigh = c(p.control), surfaceContainerHighest = c(p.raised),
        outline = c(p.outline), outlineVariant = c(p.line),
        // Deleting: the same brick red in every accent.
        errorContainer = Color(0xFFB3372C), onErrorContainer = Color.White,
    )
}

/** Material's type sizes in Inter: big titles are light, labels medium. */
private fun type(): Typography {
    val t = Typography()
    fun TextStyle.inter(w: FontWeight? = null) = copy(fontFamily = Inter, fontWeight = w ?: fontWeight)
    return Typography(
        t.displayLarge.inter(FontWeight.Light), t.displayMedium.inter(FontWeight.Light), t.displaySmall.inter(FontWeight.Light),
        t.headlineLarge.inter(FontWeight.Light), t.headlineMedium.inter(FontWeight.Light), t.headlineSmall.inter(FontWeight.Light),
        t.titleLarge.inter(FontWeight.Normal), t.titleMedium.inter(FontWeight.Medium), t.titleSmall.inter(FontWeight.Medium),
        t.bodyLarge.inter(), t.bodyMedium.inter(), t.bodySmall.inter(), t.labelLarge.inter(), t.labelMedium.inter(), t.labelSmall.inter(),
    )
}

/** Card corners: "square" (a hair of rounding) or "soft". Every card, button, field and dialog uses the one radius. */
const val CORNERS_SQUARE = "square"
const val CORNERS_SOFT = "soft"

/**
 * [accent] is a hex colour or "dynamic" (the wallpaper's colour). [mode] is "system", "light", "dark" or "black" (dark on pure black, for
 * OLED screens). [corners] is [CORNERS_SQUARE] or [CORNERS_SOFT].
 */
@Composable
fun OneboxTheme(accent: String = DEFAULT_ACCENT, mode: String = "system", corners: String = CORNERS_SQUARE, content: @Composable () -> Unit) {
    val dark = when (mode) { "dark", "black" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val ctx = LocalContext.current
    // Material You gives the hue; the surfaces are still ours. (Android 12, the app's minimum, always has wallpaper colours.)
    val seed = if (accent == "dynamic") (if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)).primary
    else parseAccent(accent) ?: parseAccent(DEFAULT_ACCENT)!!
    val palette = remember(seed, dark, mode) { Palette(seed.toArgb(), dark, black = mode == "black") }
    val colours = remember(palette) { scheme(palette) }
    val typography = remember { type() }
    val r = RoundedCornerShape(if (corners == CORNERS_SOFT) 12.dp else 2.dp)
    // The theme chosen here can differ from the system's, so the status and navigation bar icons follow ours.
    val view = LocalView.current
    SideEffect {
        (view.context as? Activity)?.window?.let { w ->
            WindowCompat.getInsetsController(w, view).apply { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark }
        }
    }
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = colours, typography = typography, shapes = Shapes(r, r, r, r, r)) {
            // Without this, text that names no colour is black, even on the dark page.
            CompositionLocalProvider(LocalContentColor provides colours.onSurface, content = content)
        }
    }
}
