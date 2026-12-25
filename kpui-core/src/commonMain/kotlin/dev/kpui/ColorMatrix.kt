package dev.kpui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A change of all colours of a picture at once: what a photo app's filters and its sliders for
 * light and colour are. `img(photo) { colorFilter(ColorMatrix.Sepia) }` draws a picture through
 * one; the renderer does it while drawing, so a slider that makes a new matrix for each of its
 * steps needs no new pixels.
 *
 * It is four rows of five numbers, for the red, green, blue and alpha that come out: how much of
 * the red, green, blue and alpha that go in each is made of, and what is added at the end. All of
 * them count from 0 to 1, the last column too (Android's own matrix counts that one to 255). The
 * colours are the plain ones, not multiplied with their alpha, and what comes out below 0 or above
 * 1 is cut off there.
 *
 * Every pixel is changed on its own and in the same way wherever it is. What needs its
 * neighbours (sharpness, blur) or treats light and dark differently (highlights, shadows) is no
 * matrix.
 *
 * Two matrices with the same numbers are equal.
 */
class ColorMatrix(values: FloatArray) {
    internal val values: FloatArray = values.copyOf()

    init {
        require(values.size == SIZE) { "A colour matrix has $SIZE numbers, four rows of five, not ${values.size}" }
        require(values.all { it.isFinite() }) { "A colour matrix takes finite numbers only: ${values.joinToString()}" }
    }

    /** The number in [row] (0..3, what comes out) and [column] (0..3 what goes in, 4 what is added). */
    operator fun get(row: Int, column: Int): Float {
        require(row in 0..3 && column in 0..4) { "A colour matrix has rows 0..3 and columns 0..4, not ($row, $column)" }
        return values[row * 5 + column]
    }

    /** The twenty numbers, row by row, in an array of the caller's own. */
    fun toFloatArray(): FloatArray = values.copyOf()

    /**
     * This change and then [next], as one matrix. What the first would cut off at 0 or 1 is not
     * lost in between: `brightness(0.5f).then(brightness(-0.5f))` changes nothing.
     */
    fun then(next: ColorMatrix): ColorMatrix {
        val a = values
        val b = next.values
        return ColorMatrix(FloatArray(SIZE) { i ->
            val row = i / 5 * 5
            val column = i % 5
            val sum = b[row] * a[column] + b[row + 1] * a[5 + column] + b[row + 2] * a[10 + column] + b[row + 3] * a[15 + column]
            if (column == 4) sum + b[row + 4] else sum
        })
    }

    /**
     * This change at [strength]: 0 leaves the colours as they are, 1 is the whole of it, and
     * between them it is mixed in, as the slider under a photo app's filter does. Above 1 it goes
     * further than the filter itself.
     */
    fun fade(strength: Float): ColorMatrix =
        ColorMatrix(FloatArray(SIZE) { i -> Identity.values[i] + (values[i] - Identity.values[i]) * strength })

    /** [color] as it comes out: for a picture's own pixels, or a colour that has to match one drawn through this. */
    fun apply(color: Color): Color {
        val r = color.red / 255f
        val g = color.green / 255f
        val b = color.blue / 255f
        val a = color.alpha / 255f
        fun channel(row: Int): Int {
            val m = values
            val sum = m[row] * r + m[row + 1] * g + m[row + 2] * b + m[row + 3] * a + m[row + 4]
            return (sum.coerceIn(0f, 1f) * 255f).roundToInt()
        }
        return Color((channel(15) shl 24) or (channel(0) shl 16) or (channel(5) shl 8) or channel(10))
    }

    override fun equals(other: Any?): Boolean = other is ColorMatrix && values.contentEquals(other.values)

    override fun hashCode(): Int = values.contentHashCode()

    override fun toString(): String = "ColorMatrix(${values.joinToString()})"

    companion object {
        private const val SIZE = 20

        // How much each colour adds to how bright a pixel looks (ITU-R BT.709).
        private const val RED = 0.2126f
        private const val GREEN = 0.7152f
        private const val BLUE = 0.0722f

        /** Changes nothing. */
        val Identity: ColorMatrix = colors(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        /** Black, white and the greys between, each as bright as the colour it was. */
        val Grayscale: ColorMatrix = colors(RED, GREEN, BLUE, RED, GREEN, BLUE, RED, GREEN, BLUE)

        /** The brown tones of an old photograph. */
        val Sepia: ColorMatrix = colors(0.393f, 0.769f, 0.189f, 0.349f, 0.686f, 0.168f, 0.272f, 0.534f, 0.131f)

        /** The negative: every colour becomes its opposite, black white. */
        val Invert: ColorMatrix = colors(-1f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, -1f, 1f)

        /** Lighter (up to 1, where all is white) or darker (down to -1, all black) by [amount]; 0 changes nothing. */
        fun brightness(amount: Float): ColorMatrix = colors(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, amount)

        /** Light and dark further apart ([amount] above 0) or closer together (down to -1, all one grey); 0 changes nothing. */
        fun contrast(amount: Float): ColorMatrix {
            val k = 1f + amount
            return colors(k, 0f, 0f, 0f, k, 0f, 0f, 0f, k, (1f - k) / 2f)
        }

        /** Stronger colours ([amount] above 0) or paler ones (down to -1, which is [Grayscale]); 0 changes nothing. */
        fun saturation(amount: Float): ColorMatrix {
            val s = 1f + amount
            val r = RED * (1f - s)
            val g = GREEN * (1f - s)
            val b = BLUE * (1f - s)
            return colors(r + s, g, b, r, g + s, b, r, g, b + s)
        }

        /** Warmer, towards the light of an evening ([amount] up to 1), or colder, towards blue (down to -1); 0 changes nothing. */
        fun warmth(amount: Float): ColorMatrix =
            colors(1f + 0.2f * amount, 0f, 0f, 0f, 1f + 0.03f * amount, 0f, 0f, 0f, 1f - 0.25f * amount)

        /** All colours turned around the colour wheel by [degrees], red towards green, about as bright as before; greys stay. */
        fun hue(degrees: Float): ColorMatrix {
            val angle = degrees * (PI / 180.0)
            val c = cos(angle).toFloat()
            val s = sin(angle).toFloat()
            // The turn CSS and SVG call hue-rotate, with their numbers.
            return colors(
                0.213f + 0.787f * c - 0.213f * s, 0.715f - 0.715f * c - 0.715f * s, 0.072f - 0.072f * c + 0.928f * s,
                0.213f - 0.213f * c + 0.143f * s, 0.715f + 0.285f * c + 0.140f * s, 0.072f - 0.072f * c - 0.283f * s,
                0.213f - 0.213f * c - 0.787f * s, 0.715f - 0.715f * c + 0.715f * s, 0.072f + 0.928f * c + 0.072f * s,
            )
        }

        /** A matrix that leaves alpha alone: three rows for red, green and blue, and [offset] added to each. */
        private fun colors(
            rr: Float, rg: Float, rb: Float,
            gr: Float, gg: Float, gb: Float,
            br: Float, bg: Float, bb: Float,
            offset: Float = 0f,
        ): ColorMatrix = ColorMatrix(
            floatArrayOf(
                rr, rg, rb, 0f, offset,
                gr, gg, gb, 0f, offset,
                br, bg, bb, 0f, offset,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }
}
