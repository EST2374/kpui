package dev.kpui

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MainColorTest {
    /** Opaque pixels, so many of each colour. */
    private fun picture(vararg parts: Pair<Int, Int>): IntArray =
        parts.flatMap { (color, count) -> List(count) { 0xFF000000.toInt() or color } }.toIntArray()

    private fun strength(color: Color) = maxOf(color.red, color.green, color.blue) - minOf(color.red, color.green, color.blue)

    /** 0 to 360, as on a colour wheel. */
    private fun hue(color: Color?): Int {
        assertNotNull(color)
        val most = maxOf(color.red, color.green, color.blue)
        val sixth = when (most) {
            color.red -> (color.green - color.blue).toFloat() / strength(color) + 6
            color.green -> (color.blue - color.red).toFloat() / strength(color) + 2
            else -> (color.red - color.green).toFloat() / strength(color) + 4
        }
        return (sixth * 60).toInt() % 360
    }

    @Test
    fun theColourOfAPictureIsTheOneMostOfItHas() {
        // A blue sky with a small sun; then the sun over a grey town.
        assertTrue(hue(mainColor(picture(0x4C7FC0 to 800, 0xF0A030 to 60, 0x202020 to 300))) in 205..225)
        assertTrue(hue(mainColor(picture(0x707274 to 800, 0xF0A030 to 60, 0x202020 to 300))) in 30..40)
        // Shades of red on both sides of where the circle of hues begins belong together.
        assertTrue(hue(mainColor(picture(0xC02030 to 300, 0xC03020 to 300, 0x20A040 to 400))).let { it < 15 || it > 345 })
        // A dark blue is a colour, however close to black.
        assertTrue(hue(mainColor(picture(0x2E3440 to 900, 0xECEFF4 to 100))) in 210..230)
    }

    @Test
    fun aPalePictureGivesAColourOneCanSeeAndAGreyOneNone() {
        val color = assertNotNull(mainColor(picture(0xB0A890 to 500, 0xA09878 to 500)))
        assertTrue(strength(color) > 100, "$color")
        assertNull(mainColor(picture(0x101010 to 500, 0xE8E8EA to 500)))
        assertNull(mainColor(IntArray(0)))
    }

    @Test
    fun whatIsSeenThroughDoesNotCount() {
        // An app's icon: a small red sign on nothing, which some programs write as clear blue.
        val icon = IntArray(1000) { if (it < 100) 0xFFD03020.toInt() else 0x000000FF }
        assertTrue(hue(mainColor(icon)).let { it < 15 || it > 345 })
        assertNull(mainColor(IntArray(1000) { 0x10FF0000 }))
    }

    @Test
    fun aLargePictureGivesTheSameColourAsASmallOne() {
        // Two thirds sky over a third of grass, 1200 wide.
        val large = IntArray(1200 * 900) { if (it < 1200 * 600) 0xFF4C7FC0.toInt() else 0xFF6A8F4A.toInt() }
        val small = picture(0x4C7FC0 to 600, 0x6A8F4A to 300)
        val apart = hue(mainColor(large)) - hue(mainColor(small))
        assertTrue(apart in -3..3, "$apart degrees apart")
    }
}
