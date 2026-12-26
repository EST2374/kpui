package dev.kpui.native

import dev.kpui.native.dwrite.kpui_dw_fallback
import dev.kpui.native.dwrite.kpui_dw_font
import dev.kpui.native.dwrite.kpui_dw_match
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.wcstr

/*
 * Windows' fonts through DirectWrite (dwrite.def), which picks a family's face and a character's
 * fallback as Skia does there, so as the JVM's text on the same machine does.
 */

internal actual fun findSystemFont(family: String, weight: Int, italic: Boolean): FoundFont? = memScoped {
    val out = alloc<kpui_dw_font>()
    if (kpui_dw_match(family.wcstr, weight, if (italic) 1 else 0, out.ptr) == 0) null else found(out)
}

internal actual fun findFallbackFonts(codePoint: Int, weight: Int, italic: Boolean, emoji: Boolean): List<FoundFont> = memScoped {
    val out = alloc<kpui_dw_font>()
    if (kpui_dw_fallback(codePoint, weight, if (italic) 1 else 0, if (emoji) 1 else 0, out.ptr) == 0) emptyList() else listOf(found(out))
}

/** DWRITE_FONT_SIMULATIONS_BOLD and _OBLIQUE: what DirectWrite makes of a face the family lacks. */
private const val SIMULATED_BOLD = 1
private const val SIMULATED_OBLIQUE = 2

private fun found(font: kpui_dw_font): FoundFont {
    val simulations = font.simulations
    val oblique = simulations and SIMULATED_OBLIQUE != 0
    return FoundFont(
        path = font.path.toKString(),
        index = font.index,
        weight = font.weight,
        // DirectWrite calls a face it slants oblique; the file itself is upright.
        italic = font.italic != 0 && !oblique,
        embolden = simulations and SIMULATED_BOLD != 0,
        slant = oblique,
        variations = (0 until font.axes).associate { font.axisTags[it].toInt() to font.axisValues[it] },
    )
}
