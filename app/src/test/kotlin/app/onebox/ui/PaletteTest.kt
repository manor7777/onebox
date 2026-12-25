package app.onebox.ui

import org.junit.Assert.*
import org.junit.Test

/** Every accent has to stay readable in every theme, since the person can pick any colour. */
class PaletteTest {
    private val seeds = AccentPresets.map { it.second } + listOf("#FFFFFF", "#000000", "#808080", "#FFFF00", "#00FF00", "#00FFFF", "#0000FF", "#FF00FF")
    private fun rgb(hex: String) = hex.drop(1).toInt(16) or (0xFF shl 24)

    @Test fun textIsReadableInEveryAccentAndTheme() {
        for (hex in seeds) for ((dark, black) in listOf(false to false, true to false, true to true)) {
            val p = Palette(rgb(hex), dark, black)
            fun check(what: String, fg: Int, bg: Int, min: Double) {
                val c = Palette.contrast(fg, bg)
                assertTrue("$hex dark=$dark black=$black $what: $c", c >= min)
            }
            for (bg in listOf(p.background, p.panel, p.control, p.bar)) {
                check("text", p.text, bg, 7.0)
                check("muted", p.muted, bg, 4.5)
                check("accent", p.accent, bg, 4.5)
            }
            check("outline", p.outline, p.background, 3.0)
            check("on accent", p.onAccent, p.accent, 4.5)
        }
    }

    @Test fun blackThemeIsPureBlack() = assertEquals(Palette.BLACK, Palette(rgb(DEFAULT_ACCENT), dark = true, black = true).background)

    @Test fun greyAccentTintsNothing() {
        val c = Palette(rgb("#808080"), dark = true).panel
        assertEquals(c and 0xFF, c shr 8 and 0xFF)
        assertEquals(c and 0xFF, c shr 16 and 0xFF)
    }

    @Test fun hsvMatchesKnownColours() {
        assertEquals(rgb("#FF0000"), Palette.hsv(0f, 1f, 1f))
        assertEquals(rgb("#00FF00"), Palette.hsv(120f, 1f, 1f))
        assertEquals(rgb("#0000FF"), Palette.hsv(240f, 1f, 1f))
        assertEquals(rgb("#FFFFFF"), Palette.hsv(200f, 0f, 1f))
    }
}
