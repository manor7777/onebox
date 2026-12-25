package app.onebox.ui

import kotlin.math.max
import kotlin.math.min

/**
 * The app's colours, all derived from one accent (the same formulas as Foyer and Larder): warm or cool near-black
 * (or ivory) surfaces carry a faint tint of the accent's hue, and text and hairlines follow. Colours are ARGB ints and this file
 * uses nothing from Android, so it can be unit-tested off-device.
 */
class Palette(seed: Int, val dark: Boolean, black: Boolean = false) {
    private val hue: Float
    private val sat: Float

    init {
        val r = (seed shr 16 and 0xFF) / 255f; val g = (seed shr 8 and 0xFF) / 255f; val b = (seed and 0xFF) / 255f
        val hi = max(r, max(g, b)); val d = hi - min(r, min(g, b))
        hue = when {
            d == 0f -> 0f
            hi == r -> (60f * ((g - b) / d) + 360f) % 360f
            hi == g -> 60f * ((b - r) / d) + 120f
            else -> 60f * ((r - g) / d) + 240f
        }
        sat = if (hi == 0f) 0f else d / hi
    }

    /** A grey accent stays grey: no tint anywhere. */
    private val tint = if (sat < 0.08f) 0f else 1f
    /** Blues, purples and reds stay dark however bright they are, so they are paled until they read as text on a dark surface. */
    private val accentSat = if (sat < 0.08f) 0f else {
        var s = sat.coerceIn(0.35f, 0.60f)
        while (s > 0.1f && contrast(hsv(hue, s, 0.84f), hsv(hue, 0.07f, 0.125f)) < 4.7) s -= 0.02f
        s
    }

    /** Light theme: hues that look brighter at the same value (yellows, greens, cyans) are darkened until accent text is readable. */
    private val lightValue = when {
        tint == 0f -> 0.42f
        hue < 15f -> 0.62f - 0.02f * (hue / 15f)
        hue < 45f -> 0.60f - 0.11f * ((hue - 15f) / 30f)
        hue < 60f -> 0.49f - 0.04f * ((hue - 45f) / 15f)
        hue < 180f -> 0.45f
        hue < 225f -> 0.47f + 0.15f * ((hue - 180f) / 45f)
        else -> 0.62f
    }

    private fun t(s: Float, v: Float) = hsv(hue, s * tint, v)

    /** The page. */
    val background = if (black) BLACK else if (dark) t(0.20f, 0.065f) else t(0.05f, 0.97f)
    /** Cards and grouped settings. */
    val panel = if (black) t(0.10f, 0.070f) else if (dark) t(0.10f, 0.095f) else WHITE
    /** Fields, quiet buttons, dialogs. */
    val control = if (dark) t(0.07f, 0.125f) else WHITE
    /** A pressed or raised surface. */
    val raised = if (dark) t(0.07f, 0.165f) else t(0.06f, 0.94f)
    /** Docked bars and the pull panel: matte, never see-through. */
    val bar = if (black) BLACK else if (dark) t(0.16f, 0.09f) else t(0.05f, 0.98f)
    /** Hairlines round cards and between areas. */
    val line = if (dark) t(0.12f, 0.24f) else t(0.10f, 0.86f)
    /** Outlines of buttons, fields and chips: at least 3:1 against the page. */
    val outline = t(0.10f, 0.48f)
    val text = if (dark) t(0.10f, 0.95f) else 0xFF1B1A17.toInt()
    val muted = if (dark) t(0.10f, 0.68f) else t(0.12f, 0.38f)
    val accent = if (dark) hsv(hue, accentSat, 0.84f) else hsv(hue, if (tint == 0f) 0f else sat.coerceIn(0.55f, 0.95f), lightValue)
    val onAccent = if (dark) t(0.50f, 0.07f) else WHITE
    /** The accent over a photo with a dark fade: always the bright version. */
    val accentOnImage = hsv(hue, accentSat, 0.84f)

    companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()

        fun hsv(h: Float, s: Float, v: Float): Int {
            fun ch(n: Float): Int { val k = (n + h / 60f) % 6f; return ((v - v * s * max(0f, min(k, min(4f - k, 1f)))) * 255f + 0.5f).toInt() }
            return (0xFF shl 24) or (ch(5f) shl 16) or (ch(3f) shl 8) or ch(1f)
        }

        /** WCAG contrast ratio of two opaque colours. */
        fun contrast(a: Int, b: Int): Double {
            fun lum(c: Int): Double {
                fun lin(x: Int): Double { val f = x / 255.0; return if (f <= 0.03928) f / 12.92 else Math.pow((f + 0.055) / 1.055, 2.4) }
                return 0.2126 * lin(c shr 16 and 0xFF) + 0.7152 * lin(c shr 8 and 0xFF) + 0.0722 * lin(c and 0xFF)
            }
            val x = lum(a); val y = lum(b)
            return (max(x, y) + 0.05) / (min(x, y) + 0.05)
        }
    }
}

/** The accent used until another is chosen. */
const val DEFAULT_ACCENT = "#9FC1D6"

/** Accent presets (name to hex). "dynamic" (not listed) means the wallpaper's colour, Material You. */
val AccentPresets = listOf(
    "Slate blue" to DEFAULT_ACCENT, "Brass" to "#C9A96A", "Sage" to "#A8BC9A", "Rose" to "#D4A49A", "Vermilion" to "#D0604A",
    "Indigo" to "#3B3FA8", "Blue" to "#1565C0", "Teal" to "#00796B", "Green" to "#2E7D32",
    "Orange" to "#E65100", "Red" to "#C62828", "Pink" to "#AD1457", "Purple" to "#6A1B9A",
)
