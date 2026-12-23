package dev.kpui.desktop

import dev.kpui.Color
import dev.kpui.Element
import dev.kpui.View
import dev.kpui.bg
import dev.kpui.div
import dev.kpui.h
import dev.kpui.ml
import dev.kpui.mt
import dev.kpui.opacity
import dev.kpui.px
import dev.kpui.rgb
import dev.kpui.rotate
import dev.kpui.size
import dev.kpui.w
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A turned element as Skia draws it, in pixels: `RotationTest` holds what goes into the scene
 * and where input lands, this that the picture is where the input is. The picture is in
 * `kpui-core/build/rotation/`.
 */
class RotationSkiaTest {
    private class Needle(val degrees: Float, val faded: Boolean = false) : View() {
        var presses = 0

        override fun render(): Element = div {
            bg(Color.White); size(200.px)
            // 100 by 20 px around the middle of the window.
            div {
                ml(50.px); mt(90.px); w(100.px); h(20.px); bg(rgb(0xD63B30))
                rotate(degrees)
                if (faded) opacity(0.5f)
                id("needle"); onClick { presses++ }
                // Its first fifth, which tells the ends apart.
                div { w(20.px); h(20.px); bg(rgb(0x2F6FEB)) }
            }
        }
    }

    private fun picture(view: Needle, name: String): Bitmap {
        val window = HeadlessWindow(200, 200) { view }
        try {
            val png = window.renderPng()
            File("build/rotation").apply { mkdirs() }.resolve("$name.png").writeBytes(png)
            return Bitmap.makeFromImage(Image.makeFromEncoded(png))
        } finally {
            window.dispose()
        }
    }

    private fun Bitmap.rgb(x: Int, y: Int) = getColor(x, y) and 0xFFFFFF

    @Test
    fun aQuarterTurnDrawsTheBoxOnItsSide() {
        val bitmap = picture(Needle(90f), "quarter")
        // Drawn from (90, 50) to (110, 150): the blue end on top, red below, white where the
        // layout has the box.
        assertEquals(0x2F6FEB, bitmap.rgb(100, 60))
        assertEquals(0xD63B30, bitmap.rgb(100, 100))
        assertEquals(0xD63B30, bitmap.rgb(100, 140))
        assertEquals(0xFFFFFF, bitmap.rgb(60, 100))
        assertEquals(0xFFFFFF, bitmap.rgb(140, 100))
        assertEquals(0xFFFFFF, bitmap.rgb(100, 45))
        assertEquals(0xFFFFFF, bitmap.rgb(100, 155))
    }

    @Test
    fun anyAngleTurnsClockwiseAroundTheMiddle() {
        val bitmap = picture(Needle(30f), "thirty")
        // The left end goes up, the right end down: 40 px from the middle along the needle is
        // (35, 20) from it.
        assertEquals(0x2F6FEB, bitmap.rgb(65, 80))
        assertEquals(0xD63B30, bitmap.rgb(135, 120))
        assertEquals(0xFFFFFF, bitmap.rgb(65, 120))
        assertEquals(0xFFFFFF, bitmap.rgb(135, 80))
        assertEquals(0xFFFFFF, bitmap.rgb(60, 100))
    }

    @Test
    fun aFadedTurnedElementIsFadedAsOne() {
        val bitmap = picture(Needle(90f, faded = true), "faded")
        // Half of the blue end over white; the box under it does not show through.
        val pixel = bitmap.rgb(100, 60)
        val red = pixel shr 16
        val green = (pixel shr 8) and 0xFF
        val blue = pixel and 0xFF
        assertTrue(red in 0x95..0x99 && green in 0xB5..0xB9 && blue in 0xF3..0xF7, "half blue: ${pixel.toString(16)}")
    }

    @Test
    fun aPressLandsOnWhatIsDrawn() {
        val view = Needle(30f)
        val window = HeadlessWindow(200, 200) { view }
        try {
            window.renderPng()
            window.click(65f, 80f)
            assertEquals(1, view.presses)
            window.click(65f, 120f)
            window.click(60f, 100f)
            assertEquals(1, view.presses)
            window.click("needle")
            assertEquals(2, view.presses)
        } finally {
            window.dispose()
        }
    }
}
