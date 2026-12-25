package dev.kpui

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ColorMatrixTest {
    private val orange = rgb(0xE0802B)

    private fun Color.isNear(other: Color): Boolean =
        abs(red - other.red) <= 1 && abs(green - other.green) <= 1 && abs(blue - other.blue) <= 1 && alpha == other.alpha

    @Test
    fun nothingAskedForChangesNothing() {
        val still = listOf(
            ColorMatrix.Identity, ColorMatrix.brightness(0f), ColorMatrix.contrast(0f), ColorMatrix.saturation(0f),
            ColorMatrix.warmth(0f), ColorMatrix.hue(0f), ColorMatrix.hue(360f), ColorMatrix.Sepia.fade(0f),
        )
        for (matrix in still) assertTrue(matrix.apply(orange).isNear(orange), "$matrix")
        assertEquals(Color.White.withAlpha(0.5f), ColorMatrix.Identity.apply(Color.White.withAlpha(0.5f)))
    }

    @Test
    fun theReadyMadeOnesDoWhatTheirNamesSay() {
        assertEquals(rgb(0x1F7FD4), ColorMatrix.Invert.apply(orange))
        val grey = ColorMatrix.Grayscale.apply(orange)
        assertTrue(grey.red == grey.green && grey.green == grey.blue, "$grey")
        assertEquals(grey, ColorMatrix.saturation(-1f).apply(orange))
        assertTrue(ColorMatrix.brightness(0.2f).apply(orange).green > orange.green)
        assertEquals(Color.Black, ColorMatrix.brightness(-1f).apply(orange))
        assertEquals(rgb(0x808080), ColorMatrix.contrast(-1f).apply(orange))
        val harder = ColorMatrix.contrast(0.5f)
        assertTrue(harder.apply(rgb(0x404040)).red < 0x40 && harder.apply(rgb(0xC0C0C0)).red > 0xC0)
        val warm = ColorMatrix.warmth(1f).apply(rgb(0x808080))
        assertTrue(warm.red > 0x80 && warm.blue < 0x80, "$warm")
        // Red turned by a third of the wheel is a green, a grey stays what it is.
        val turned = ColorMatrix.hue(120f).apply(rgb(0xC02020))
        assertTrue(turned.green > turned.red && turned.green > turned.blue, "$turned")
        assertTrue(ColorMatrix.hue(77f).apply(rgb(0x808080)).isNear(rgb(0x808080)))
        val brown = ColorMatrix.Sepia.apply(rgb(0x808080))
        assertTrue(brown.red > brown.green && brown.green > brown.blue, "$brown")
    }

    @Test
    fun oneAfterTheOtherIsOneMatrix() {
        val pale = ColorMatrix.saturation(-0.6f)
        val warm = ColorMatrix.warmth(0.8f)
        assertTrue(pale.then(warm).apply(orange).isNear(warm.apply(pale.apply(orange))))
        val lighter = ColorMatrix.contrast(-0.2f)
        assertTrue(ColorMatrix.Invert.then(lighter).apply(orange).isNear(lighter.apply(ColorMatrix.Invert.apply(orange))))
        // What the first alone would cut off is still there for the second.
        assertTrue(ColorMatrix.brightness(0.5f).then(ColorMatrix.brightness(-0.5f)).apply(orange).isNear(orange))
        assertEquals(ColorMatrix.Sepia, ColorMatrix.Identity.then(ColorMatrix.Sepia))
    }

    @Test
    fun aFilterFadesIn() {
        val half = ColorMatrix.Grayscale.fade(0.5f).apply(orange)
        assertTrue(half.isNear(orange.mix(ColorMatrix.Grayscale.apply(orange), 0.5f)), "$half")
        assertTrue(ColorMatrix.Grayscale.fade(1f).apply(orange).isNear(ColorMatrix.Grayscale.apply(orange)))
    }

    @Test
    fun itIsAValueOfTwentyNumbers() {
        val numbers = FloatArray(20) { it.toFloat() }
        val matrix = ColorMatrix(numbers)
        assertEquals(listOf(0f, 4f, 7f, 19f), listOf(matrix[0, 0], matrix[0, 4], matrix[1, 2], matrix[3, 4]))
        // The caller's array, in and out, is the caller's.
        numbers[0] = 9f
        matrix.toFloatArray()[1] = 9f
        assertEquals(ColorMatrix(FloatArray(20) { it.toFloat() }), matrix)
        assertEquals(ColorMatrix(FloatArray(20) { it.toFloat() }).hashCode(), matrix.hashCode())
        assertNotEquals(ColorMatrix.Identity, matrix)
        assertFailsWith<IllegalArgumentException> { ColorMatrix(FloatArray(16)) }
        assertFailsWith<IllegalArgumentException> { ColorMatrix.brightness(Float.NaN) }
        assertFailsWith<IllegalArgumentException> { matrix[4, 0] }
    }
}
