package dev.kpui.desktop

import dev.kpui.Color
import dev.kpui.Div
import dev.kpui.Element
import dev.kpui.Px
import dev.kpui.View
import dev.kpui.bg
import dev.kpui.borderB
import dev.kpui.borderColor
import dev.kpui.borderL
import dev.kpui.borderR
import dev.kpui.borderT
import dev.kpui.div
import dev.kpui.ml
import dev.kpui.mt
import dev.kpui.px
import dev.kpui.rgb
import dev.kpui.rounded
import dev.kpui.size
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A border along one side of a box with square corners, which the renderer draws as a plain
 * rectangle: it has to lie where the outline between two boxes would.
 */
class RuleSkiaTest {
    private class Box(val border: Div.(Px) -> Unit) : View() {
        override fun render(): Element = div {
            bg(Color.White); size(60.px)
            // From (10, 10) to (50, 50) in a window of 60 by 60.
            div { ml(10.px); mt(10.px); size(40.px); bg(rgb(FILL)); borderColor(rgb(BORDER)); border(3.px) }
        }
    }

    private fun picture(scale: Float, border: Div.(Px) -> Unit): Bitmap {
        val window = HeadlessWindow(60, 60, scale) { Box(border) }
        try {
            return Bitmap.makeFromImage(Image.makeFromEncoded(window.renderPng()))
        } finally {
            window.dispose()
        }
    }

    /** Which pixels have the border's colour, as the box around them: left, top, right, bottom. */
    private fun Bitmap.ruled(): List<Int> {
        var left = width
        var top = height
        var right = 0
        var bottom = 0
        var count = 0
        for (y in 0 until height) for (x in 0 until width) {
            if (getColor(x, y) and 0xFFFFFF != BORDER) continue
            left = minOf(left, x)
            top = minOf(top, y)
            right = maxOf(right, x + 1)
            bottom = maxOf(bottom, y + 1)
            count++
        }
        assertEquals((right - left) * (bottom - top), count, "a full rectangle")
        return listOf(left, top, right, bottom)
    }

    @Test
    fun aBorderOnOneSideIsALineInsideTheBox() {
        for (scale in listOf(1f, 2f)) {
            fun at(vararg edges: Int) = edges.map { (it * scale).toInt() }
            assertEquals(at(10, 10, 50, 13), picture(scale) { borderT(it) }.ruled(), "top at $scale")
            assertEquals(at(47, 10, 50, 50), picture(scale) { borderR(it) }.ruled(), "right at $scale")
            assertEquals(at(10, 47, 50, 50), picture(scale) { borderB(it) }.ruled(), "bottom at $scale")
            assertEquals(at(10, 10, 13, 50), picture(scale) { borderL(it) }.ruled(), "left at $scale")
        }
    }

    @Test
    fun aRoundedBoxKeepsItsCurvedRule() {
        val bitmap = picture(1f) { borderB(it); rounded(12.px) }
        // The line ends where the corner turns, and its corner shows the page.
        assertEquals(BORDER, bitmap.getColor(30, 48) and 0xFFFFFF)
        assertEquals(0xFFFFFF, bitmap.getColor(10, 49) and 0xFFFFFF)
    }

    private companion object {
        const val FILL = 0xDDE8F3
        const val BORDER = 0xCF222E
    }
}
