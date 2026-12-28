package dev.kpui

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Blurs in one direction, in numbers; how they look is compared in `LottieSkottieTest`. */
class LottieSmearTest {
    private val stage = Rect(0f, 0f, 200f, 200f)

    private fun box(left: Float, top: Float, right: Float, bottom: Float, path: Path = Path()) =
        path.moveTo(left, top).lineTo(right, top).lineTo(right, bottom).lineTo(left, bottom).close()

    private fun made(path: Path?, smear: Smear, sigma: Float = 0f, clips: List<PathClip> = emptyList()): SmearedPicture =
        smeared(path, clips, Softness(sigma, smear), Color.Black, stage) { true }!!

    /** How much of it there is, and its middle and its spread across and down, before it is turned. */
    private fun SmearedPicture.measured(): List<Float> {
        val pixels = imagePixels(picture.image)!!
        val wide = picture.width / picture.image.width
        val high = picture.height / picture.image.height
        var sum = 0.0
        val first = DoubleArray(2)
        val second = DoubleArray(2)
        for ((i, argb) in pixels.withIndex()) {
            val much = (argb ushr 24) / 255.0 * wide * high
            val x = picture.left + (i % picture.image.width + 0.5) * wide
            val y = picture.top + (i / picture.image.width + 0.5) * high
            sum += much
            first[0] += much * x
            first[1] += much * y
            second[0] += much * x * x
            second[1] += much * y * y
        }
        // A cell is no point, and between the middles of large ones a renderer smooths.
        fun spread(i: Int, cell: Float) = sqrt(
            second[i] / sum - first[i] / sum * (first[i] / sum) + if (cell > 1f) cell * cell / 4.0 else 1.0 / 12.0,
        ).toFloat()
        return listOf(sum.toFloat(), (first[0] / sum).toFloat(), (first[1] / sum).toFloat(), spread(0, wide), spread(1, high))
    }

    private fun near(expected: List<Float>, actual: List<Float>, by: Float, message: String) {
        for (i in expected.indices) assertTrue(abs(expected[i] - actual[i]) <= maxOf(by, abs(expected[i]) * 0.02f), "$message: $actual, not $expected")
    }

    @Test
    fun aSmearSpreadsAShapeAlongItsLineOnly() {
        val shape = box(80.25f, 90.5f, 120.25f, 110.5f)
        val across = 40f / sqrt(12f)
        val down = 20f / sqrt(12f)
        for (sigma in listOf(1f, 4f, 13f)) {
            near(listOf(800f, 100.25f, 100.5f, sqrt(across * across + sigma * sigma), down), made(shape, Smear(sigma, 0f)).measured(), 0.3f, "level by $sigma")
            near(listOf(800f, 100.25f, 100.5f, across, sqrt(down * down + sigma * sigma)), made(shape, Smear(0f, -sigma)).measured(), 0.3f, "upright by $sigma")
        }
        assertEquals(0f, made(shape, Smear(4f, 0f)).degrees)
        assertEquals(0f, made(shape, Smear(0f, 4f)).degrees)
        val both = made(shape, Smear(8f, 0f), sigma = 3f).measured()
        near(listOf(800f, 100.25f, 100.5f, sqrt(across * across + 73f), sqrt(down * down + 9f)), both, 0.3f, "level by 8, all round by 3")
    }

    @Test
    fun aslantItIsAPictureThatIsTurned() {
        val shape = box(90f, 90f, 110f, 110f)
        for ((smear, degrees) in listOf(Smear(6f, 3f) to 26.565f, Smear(-3f, 6f) to 26.565f, Smear(3f, 6f) to -26.565f, Smear(-6f, -3f) to 26.565f)) {
            val made = made(shape, smear)
            assertEquals(degrees, made.degrees, 0.01f, "$smear")
            // Its middle comes back to where the shape's is.
            val (much, x, y) = made.measured()
            assertEquals(400f, much, 8f)
            val back = Matrix2D.rotate(made.degrees)
            assertEquals(100f, back.x(x, y), 0.3f, "$smear")
            assertEquals(100f, back.y(x, y), 0.3f, "$smear")
        }
    }

    @Test
    fun aShapeIsFilledByItsRuleAndCutBeforeItIsSmeared() {
        fun much(path: Path?, vararg clips: PathClip) = made(path, Smear(2f, 0f), clips = clips.toList()).measured()[0]
        val rings = { box(60f, 60f, 140f, 140f).also { box(80f, 80f, 120f, 120f, it) } }
        assertEquals(6400f, much(rings()), 60f)
        assertEquals(4800f, much(rings().evenOdd()), 60f)
        // Not closed, which a filled path is all the same.
        assertEquals(800f, much(Path().moveTo(80f, 80f).lineTo(120f, 80f).lineTo(120f, 120f)), 20f)
        // A circle of four curves.
        assertEquals(2827f, much(Path().moveTo(130f, 100f).arcTo(30f, 30f, 0f, false, true, 70f, 100f).arcTo(30f, 30f, 0f, false, true, 130f, 100f).close()), 30f)
        val left = PathClip(listOf(box(0f, 0f, 100f, 200f)))
        val hole = PathClip(holes = listOf(box(60f, 60f, 140f, 100f)))
        assertEquals(3200f, much(rings(), left), 60f)
        assertEquals(1600f, much(rings(), left, hole), 60f)
        // Without a path all that the clips let through, softly too.
        assertEquals(1600f, much(null, PathClip(listOf(box(80f, 80f, 120f, 120f)))), 40f)
        assertEquals(1600f, much(null, PathClip(listOf(box(80f, 80f, 120f, 120f).blurred(10f)))), 40f)
    }

    @Test
    fun onlyWhatIsSeenIsWorkedOut() {
        val by = Softness(0f, Smear(4f, 0f))
        assertNull(smeared(box(300f, 0f, 400f, 50f), emptyList(), by, Color.Black, stage) { true })
        assertNotNull(smeared(box(205f, 0f, 400f, 50f), emptyList(), by, Color.Black, stage) { true })
        assertNull(smeared(box(0f, 0f, 50f, 50f), emptyList(), by, Color.Black, stage) { false })
        val wide = smeared(box(-1e9f, -1e9f, 1e9f, 1e9f), emptyList(), by, Color.Black, stage) { true }!!
        assertTrue(wide.picture.image.width * wide.picture.image.height < 200 * 200, "${wide.picture.image.width} by ${wide.picture.image.height}")
        assertNull(smeared(box(Float.NaN, 0f, Float.NaN, 9f), emptyList(), by, Color.Black, stage) { true })
        // Long and thin smears of a large stage keep to so many pixels.
        val large = smeared(null, emptyList(), Softness(0f, Smear(1f, 0f)), Color.Black, Rect(0f, 0f, 4000f, 4000f)) { true }!!
        assertTrue(large.picture.image.width * large.picture.image.height < 1_100_000)
    }

    @Test
    fun severalBlursAreOne() {
        assertEquals(Softness(5f, null), Softness(3f, null).and(4f))
        assertEquals(Softness(3f, Smear(4f, 0f)), Softness(3f, null).and(Smear(4f, 0f)))
        // Level and upright by as much is all round.
        val round = Softness.None.and(Smear(4f, 0f)).and(Smear(0f, 4f))
        assertEquals(4f, round.sigma, 0.001f)
        assertNull(round.smear)
        // Twice along the same line is further along it.
        val further = Softness.None.and(Smear(3f, 0f)).and(Smear(-4f, 0f))
        assertEquals(0f, further.sigma, 0.001f)
        assertEquals(5f, abs(further.smear!!.x), 0.001f)
        val ellipse = Softness.None.and(Smear(5f, 0f)).and(Smear(0f, 3f))
        assertEquals(3f, ellipse.sigma, 0.001f)
        assertEquals(4f, abs(ellipse.smear!!.x), 0.001f)
    }
}
