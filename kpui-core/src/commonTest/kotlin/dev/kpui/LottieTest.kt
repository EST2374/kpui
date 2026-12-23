package dev.kpui

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Lottie (K17): reading, the time of a frame, easing, and how `lottie` plays an animation. What
 * the frames look like is held against Skia's own Lottie player in `LottieSkottieTest`.
 */
class LottieTest {
    /** A square that moves from x 10 to x 90 in frames 0 to 30, eased, at [fps]. */
    private fun mover(fps: Int = 30, end: Int = 30, extra: String = "") = """
        {"v":"5.7.4","fr":$fps,"ip":0,"op":$end,"w":100,"h":50,"layers":[
          {"ty":4,"ind":1,"ip":0,"op":$end,"st":0,"ks":{
             "p":{"a":1,"k":[{"t":0,"s":[10,25],"o":{"x":[0.42],"y":[0]},"i":{"x":[0.58],"y":[1]}},{"t":30,"s":[90,25]}]},
             "a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}},
           "shapes":[{"ty":"gr","it":[
             {"ty":"rc","d":1,"p":{"a":0,"k":[0,0]},"s":{"a":0,"k":[10,10]},"r":{"a":0,"k":0}},
             {"ty":"fl","c":{"a":0,"k":[1,0,0,1]},"o":{"a":0,"k":100}},
             {"ty":"tr","p":{"a":0,"k":[0,0]},"a":{"a":0,"k":[0,0]},"s":{"a":0,"k":[100,100]},"r":{"a":0,"k":0},"o":{"a":0,"k":100}}]}]}
          $extra]}
    """.trimIndent()

    private fun vectors(animation: Lottie, frame: Float, w: Float = 100f, h: Float = 50f): List<DrawOp.Vector> {
        val scene = Scene()
        animation.paint(scene, frame, 0f, 0f, w, h)
        return scene.ops.filterIsInstance<DrawOp.Vector>()
    }

    // The middle of the square: its curves' points, averaged (the start comes again at the end).
    private fun middleX(op: DrawOp.Vector): Float {
        var sum = 0f
        var n = 0
        for (i in 2 until op.path.coordinateCount step 2) { sum += op.path.coordinate(i); n++ }
        return sum / n
    }

    @Test
    fun itReadsTheStageTheRateAndTheLength() {
        val animation = Lottie.parse(mover())
        assertEquals(100, animation.width)
        assertEquals(50, animation.height)
        assertEquals(30f, animation.frameRate)
        assertEquals(1000L, animation.durationMillis)
        assertEquals(Lottie.parse(mover()).toString(), Lottie.read(mover().encodeToByteArray()).toString())
    }

    @Test
    fun aKeyframeIsEasedAsItsHandlesSay() {
        val animation = Lottie.parse(mover())
        assertEquals(10f, middleX(vectors(animation, 0f).single()), 0.01f)
        assertEquals(50f, middleX(vectors(animation, 15f).single()), 0.01f, "halfway, as the easing is even")
        // Ease in and out: a sixth of the time gets less than a sixth of the way.
        val early = middleX(vectors(animation, 5f).single())
        assertTrue(early < 10f + 80f / 6f && early > 10f, "slow at first: $early")
        assertEquals(90f, middleX(vectors(animation, 29.999f).single()), 0.05f)
    }

    @Test
    fun easingIsCssCubicBezier() {
        assertEquals(0.5f, cubicEase(0.42f, 0f, 0.58f, 1f, 0.5f), 1e-4f)
        // ease-in-out at a quarter: 0.129 by the browsers' tables.
        assertEquals(0.1291f, cubicEase(0.42f, 0f, 0.58f, 1f, 0.25f), 2e-3f)
        assertEquals(0.3f, cubicEase(0f, 0f, 1f, 1f, 0.3f), 1e-6f, "linear")
        // A handle above 1 overshoots.
        assertTrue(cubicEase(0.3f, 1.6f, 0.7f, 1f, 0.6f) > 1f)
    }

    @Test
    fun itIsDrawnAsLargeAsFitsInTheMiddleOfItsBox() {
        val animation = Lottie.parse(mover())
        // A box twice as wide and four times as high: twice as large, moved down to the middle.
        val square = vectors(animation, 15f, 200f, 200f).single()
        assertEquals(100f, middleX(square), 0.01f)
        var top = Float.MAX_VALUE
        for (i in 1 until square.path.coordinateCount step 2) top = minOf(top, square.path.coordinate(i))
        assertEquals(50f + 25f * 2f - 10f, top, 0.01f)
    }

    @Test
    fun itKnowsWhichFrameIsShownWhen() {
        val animation = Lottie.parse(mover())
        assertEquals(0f, animation.frameAt(0))
        assertEquals(15f, animation.frameAt(500), 1e-3f)
        assertEquals(15f, animation.frameAt(1500), 1e-3f, "for ever: round again")
        assertTrue(animation.frameAt(1500, loops = 1) > 29.99f, "once: it stays on its last frame")
        assertTrue(animation.isOver(1000, loops = 1))
        assertTrue(!animation.isOver(1_000_000, loops = 0))
    }

    @Test
    fun layersAreDrawnBottomFirstAndOnlyBetweenTheirFrames() {
        val background = """,{"ty":1,"ind":2,"ip":0,"op":30,"st":0,"sc":"#204060","sw":100,"sh":50,"ks":{}},
            {"ty":1,"ind":3,"ip":10,"op":20,"st":0,"sc":"#ffffff","sw":10,"sh":10,"ks":{}}"""
        val animation = Lottie.parse(mover(extra = background))
        val early = vectors(animation, 5f)
        assertEquals(listOf(0xFF204060.toInt(), 0xFFFF0000.toInt()), early.map { it.fill?.argb }, "the solid under the square")
        assertEquals(3, vectors(animation, 15f).size, "the small solid only in frames 10 to 20")
    }

    private class Player(val animation: Lottie) : View() {
        var playing by state(true)
        override fun render(): Element = div { size(200.px); lottie(animation, playing) { id("player"); onClick { } } }
    }

    private class TimedHost(inner: FakeHost = FakeHost()) : WindowHost by inner {
        var frameAfter = -1L
        override fun requestFrameAfter(delayMillis: Long) { frameAfter = delayMillis }
    }

    @Test
    fun lottiePlaysAtTheFilesOwnRateAndStopsWhenStopped() {
        val animation = Lottie.parse(mover(fps = 25))
        val host = TimedHost()
        val view = Player(animation)
        val window = Window(host, view)
        var now = 2_000_000_000L
        fun frame() = window.draw(200f, 200f, timeNanos = now)

        frame()
        assertEquals(40L, host.frameAfter, "25 frames a second: the next in 40 ms")
        assertEquals(100f, window.boundsOf("player").width, "as large as its stage")
        now += 30_000_000L
        frame()
        assertEquals(10L, host.frameAfter)
        val before = middleX(window.scene.ops.filterIsInstance<DrawOp.Vector>().single())

        view.playing = false
        host.frameAfter = -1L
        frame()
        now += 500_000_000L
        frame()
        assertEquals(-1L, host.frameAfter, "stopped, it asks for nothing")
        assertEquals(before, middleX(window.scene.ops.filterIsInstance<DrawOp.Vector>().single()), "and stays where it was")
    }

    @Test
    fun whatIsNoLottieIsRefusedInWords() {
        fun refused(json: String, word: String) {
            val message = assertFailsWith<IllegalArgumentException> { Lottie.parse(json) }.message!!
            assertTrue("Lottie" in message && word in message, message)
        }
        refused("[1, 2]", "JSON object")
        refused("{\"w\": 10", "JSON")
        refused("""{"w":10,"h":10,"fr":30,"ip":0,"op":10}""", "layers")
        refused("""{"w":10,"h":10,"fr":30,"ip":10,"op":5,"layers":[]}""", "before")
        refused("""{"w":10,"h":10,"fr":0,"ip":0,"op":5,"layers":[]}""", "frame rate")
        refused(
            """{"w":10,"h":10,"fr":30,"ip":0,"op":5,"assets":[{"id":"a","layers":[{"ty":0,"refId":"a"}]}],"layers":[{"ty":0,"refId":"a"}]}""",
            "holds itself",
        )
    }

    @Test
    fun whatIsNotDrawnYetIsReadAndLeftOut() {
        // An image layer, a text layer, a merge and a mask: read, and nothing drawn for them.
        val extra = """,{"ty":2,"ind":5,"ip":0,"op":30,"st":0,"refId":"img","ks":{}},
            {"ty":5,"ind":6,"ip":0,"op":30,"st":0,"ks":{},"t":{}}"""
        val animation = Lottie.parse(mover(extra = extra))
        assertEquals(1, vectors(animation, 3f).size)
    }

    private fun assertEquals(expected: Float, actual: Float, within: Float, message: String? = null) =
        assertTrue(abs(expected - actual) <= within, (message?.let { "$it: " } ?: "") + "$actual, not $expected")
}
