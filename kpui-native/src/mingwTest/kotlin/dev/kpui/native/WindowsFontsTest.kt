package dev.kpui.native

import dev.kpui.FontRun
import dev.kpui.FontWeight
import dev.kpui.gpu.GlyphBitmap
import kotlin.test.Test
import kotlin.test.assertTrue

/** Fonts as DirectWrite finds them on Windows. */
class WindowsFontsTest {
    private val fonts = FreeTypeFonts
    private val shaper = HarfBuzzShaper()

    /**
     * Windows' Cascadia Mono, which `monospace` maps to first, is a variable font: DirectWrite
     * lists its Bold as a font of its own in the same file, with the weight on an axis. FreeType
     * opens the file's default instance unless told the axis values, which drew bold code text
     * as regular.
     */
    @Test
    fun aBoldOfAVariableFontIsBold() {
        val regular = fonts.font("monospace", FontWeight.Normal, false)
        val bold = fonts.font("monospace", FontWeight.Bold, false)
        val regularInk = ink(regular)
        val boldInk = ink(bold)
        assertTrue(boldInk > regularInk * 1.2, "bold ink $boldInk, regular ink $regularInk")
        val light = fonts.font("monospace", FontWeight(300), false)
        assertTrue(ink(light) < regularInk, "light ink ${ink(light)}, regular ink $regularInk")
    }

    /**
     * Windows 11's Segoe UI Variable widens its letters with the weight. The advances are
     * HarfBuzz's, so this holds that HarfBuzz shapes the instance, not only FreeType draws it.
     * Older Windows (and its servers) lack the font.
     */
    @Test
    fun aVariableFontsInstanceReachesTheShaper() {
        val family = "Segoe UI Variable Text"
        if (findSystemFont(family, 400, false) == null) return
        val light = advance(fonts.font(family, FontWeight.Light, false))
        val regular = advance(fonts.font(family, FontWeight.Normal, false))
        val bold = advance(fonts.font(family, FontWeight.Bold, false))
        assertTrue(light < regular && regular * 1.05f < bold, "light $light, regular $regular, bold $bold")
    }

    private fun advance(font: dev.kpui.FontId): Float =
        shaper.shape("Hamburgefonstiv", 0, 15, listOf(FontRun(15, font)), 40f)[0].advance

    /** The coverage of "H" at 40 px, summed. */
    private fun ink(font: dev.kpui.FontId): Long {
        val glyph = shaper.shape("H", 0, 1, listOf(FontRun(1, font)), 40f)[0].glyphs[0]
        val into = GlyphBitmap()
        assertTrue(FreeTypeGlyphRasterizer().rasterize(font, glyph, 40f, 0f, 0, into))
        var sum = 0L
        for (b in into.pixels) sum += b.toInt() and 0xFF
        return sum
    }
}
