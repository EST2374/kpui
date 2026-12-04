package dev.kpui.web

import dev.kpui.FontWeight
import kotlinx.coroutines.test.runTest
import kotlin.test.Test

class HintProbeTest {
    @Test
    fun probe() = runTest {
        val fonts = machineFonts()
        val latin = fonts.font(null, FontWeight.Normal, false)
        val id = fonts.fallback(latin, 0x1F600)
        println("PROBE fallback $id families ${fonts.families}")
        val face = fonts.face(id!!)
        println("PROBE family ${face.family} color ${face.color} ppem ${face.strikePpem}")
        val glyph = face.font.glyph(0x1F600)?.toDouble()?.toInt() ?: 0
        val png = face.font.getGlyphColorPng(glyph)
        println("PROBE glyph $glyph png ${png?.toByteArray()?.size}")
        val pixels = png?.toByteArray()?.let { decodePng(it) }
        println("PROBE decoded ${pixels?.width}x${pixels?.height} mid ${pixels?.argb?.get(pixels.argb.size / 2)?.toUInt()?.toString(16)}")
        println("PROBE bearings ${face.bitmapBearings(glyph)}")
    }
}
