package dev.kpui

import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Animated GIFs (K17): the files are made by a real encoder and each frame is held against what
 * that encoder's own decoder shows (`kpui-core/scripts/gif_samples.py`), then how an animation
 * keeps time and how `img` plays it.
 */
class AnimatedImageTest {
    private fun bytes(sample: String): ByteArray = Base64.decode(sample)

    // The sum gif_samples.py forms of a frame.
    private fun sum(argb: IntArray): Int {
        var h = 0
        for (pixel in argb) h = h * 31 + pixel
        return h
    }

    private fun assertFrames(name: String, sample: String, sums: IntArray): AnimatedImage {
        val animation = AnimatedImage.gif(bytes(sample))
        assertEquals(sums.size, animation.frameCount, "$name: frames")
        for (frame in sums.indices) assertEquals(sums[frame], sum(animation.pixels(frame)), "$name: frame $frame")
        return animation
    }

    // -----------------------------------------------------------------------------------------
    // The file
    // -----------------------------------------------------------------------------------------

    @Test
    fun framesCutDownToWhatChangedAreDrawnOverTheLast() {
        val ball = assertFrames("ball", GifSamples.ball, GifSamples.ballFrames)
        assertEquals(40, ball.width)
        assertEquals(30, ball.height)
        // Back to an earlier frame: it starts over, since each frame builds on the one before.
        assertEquals(GifSamples.ballFrames[1], sum(ball.pixels(1)))
        assertEquals(GifSamples.ballFrames[5], sum(ball.pixels(5)))
    }

    @Test
    fun clearPixelsStayClearAndAFrameCanBeClearedAway() {
        val sticker = assertFrames("sticker", GifSamples.sticker, GifSamples.stickerFrames)
        val first = sticker.pixels(0)
        assertEquals(0, first[0], "a corner of the sticker is clear")
        assertTrue(first.any { it ushr 24 == 0xFF }, "and its shape is not")
    }

    @Test
    fun aFrameCanBeTakenBackToWhatWasThere() {
        assertFrames("restored", GifSamples.restored, GifSamples.restoredFrames)
    }

    @Test
    fun interlacedRowsAndAFullCodeTableAreRead() {
        val noise = assertFrames("noise", GifSamples.noise, GifSamples.noiseFrames)
        assertEquals(1, noise.frameCount)
        assertEquals(1, noise.loops)
    }

    @Test
    fun whatIsNoGifIsRefusedInWords() {
        fun refused(bytes: ByteArray, word: String) {
            val error = assertFailsWith<IllegalArgumentException> { AnimatedImage.gif(bytes) }
            assertTrue(word in error.message!!, "\"$word\" in: ${error.message}")
        }
        refused(ByteArray(0), "GIF")
        refused("PNG, really, and long enough".encodeToByteArray(), "does not start")
        val ball = bytes(GifSamples.ball)
        refused(ball.copyOf(60), "first picture")
        // The header of a picture of 5000 pixels a side.
        val huge = ball.copyOf()
        huge[6] = 0x88.toByte()
        huge[7] = 0x13
        refused(huge, "4096")
    }

    @Test
    fun aFileCutOffPlaysTheFramesThatAreWhole() {
        val ball = bytes(GifSamples.ball)
        val cut = AnimatedImage.gif(ball.copyOf(ball.size - 60))
        assertTrue(cut.frameCount in 1..5, "${cut.frameCount} frames")
        for (frame in 0 until cut.frameCount) assertEquals(GifSamples.ballFrames[frame], sum(cut.pixels(frame)))
    }

    @Test
    fun aDamagedFileIsRefusedOrPlayedAndNothingElse() {
        val random = Random(5)
        var refused = 0
        var read = 0
        for (sample in listOf(GifSamples.ball, GifSamples.sticker, GifSamples.noise, GifSamples.restored)) {
            val whole = bytes(sample)
            repeat(600) { round ->
                val copy = whole.copyOf()
                repeat(1 + random.nextInt(4)) { copy[random.nextInt(copy.size)] = random.nextInt(256).toByte() }
                val damaged = if (round % 3 == 0) copy.copyOf(random.nextInt(copy.size)) else copy
                try {
                    val animation = AnimatedImage.gif(damaged)
                    for (frame in 0 until minOf(animation.frameCount, 40)) animation.pixels(frame)
                    animation.frameAt(123_456L)
                    read++
                } catch (e: IllegalArgumentException) {
                    refused++
                }
            }
        }
        assertTrue(refused > 100 && read > 100, "$refused refused, $read read")
    }

    // -----------------------------------------------------------------------------------------
    // Time
    // -----------------------------------------------------------------------------------------

    @Test
    fun itKnowsWhichFrameShowsWhen() {
        val ball = AnimatedImage.gif(bytes(GifSamples.ball))
        assertEquals(0, ball.loops, "for ever")
        assertEquals(800, ball.durationMillis)
        assertEquals(80, ball.frameMillis(0))
        assertEquals(400, ball.frameMillis(5))
        assertEquals(0, ball.frameAt(0))
        assertEquals(0, ball.frameAt(79))
        assertEquals(1, ball.frameAt(80))
        assertEquals(5, ball.frameAt(799))
        assertEquals(0, ball.frameAt(800), "and around again")
        assertEquals(2, ball.frameAt(800 * 1000L + 170))
        assertEquals(80, ball.millisLeft(0))
        assertEquals(350, ball.millisLeft(450))
        assertFalse(ball.isOver(1_000_000_000L))
    }

    @Test
    fun itStopsOnItsLastFrameWhenItHasPlayedAsOftenAsItSays() {
        val sticker = AnimatedImage.gif(bytes(GifSamples.sticker))
        // The file asks for three repeats, so it plays four times.
        assertEquals(4, sticker.loops)
        // 50 and 120 as written, a frame that asks for no time gets a tenth of a second, 250.
        assertEquals(listOf(50, 120, 100, 250), (0 until 4).map { sticker.frameMillis(it) })
        assertEquals(520, sticker.durationMillis)
        assertEquals(1, sticker.frameAt(520 * 2 + 60L))
        assertFalse(sticker.isOver(2079))
        assertEquals(1L, sticker.millisLeft(2079))
        assertTrue(sticker.isOver(2080))
        assertEquals(Long.MAX_VALUE, sticker.millisLeft(2080))
        assertEquals(3, sticker.frameAt(2080))
        assertEquals(3, sticker.frameAt(99_999))
        // Without a word on repeating, an animation plays once.
        assertEquals(1, AnimatedImage.gif(bytes(GifSamples.restored)).loops)
    }

    @Test
    fun aFileWithTooManyPixelsPlaysWithFewerFrames() {
        // Room for three of the ball's six frames: every second one, for the time of two.
        val ball = AnimatedImage.gif(bytes(GifSamples.ball), maxBytes = 40 * 30 * 4 * 3)
        assertEquals(3, ball.frameCount)
        assertEquals(listOf(160, 160, 480), (0 until 3).map { ball.frameMillis(it) })
        assertEquals(800, ball.durationMillis)
        assertEquals(GifSamples.ballFrames[2], sum(ball.pixels(1)))
        assertEquals(GifSamples.ballFrames[4], sum(ball.pixels(2)))
    }

    // -----------------------------------------------------------------------------------------
    // Playing
    // -----------------------------------------------------------------------------------------

    private class Player(val animation: AnimatedImage) : View() {
        var playing by state(true)
        var wide by state(false)

        override fun render(): Element = div {
            size(200.px)
            img(animation, playing) {
                id("picture")
                if (wide) w(80.px)
                onClick { }
            }
        }
    }

    /** A [FakeHost] that keeps in how many milliseconds the window last asked for a frame, or -1. */
    private class TimedHost(inner: FakeHost = FakeHost()) : WindowHost by inner {
        var frameAfter = -1L
        override fun requestFrameAfter(delayMillis: Long) { frameAfter = delayMillis }
    }

    private class Sticker(val animation: AnimatedImage) : View() {
        override fun render(): Element = div { img(animation) }
    }

    /** A list of 100 pixels that has the picture, in a view of its own, 300 pixels down. */
    private class Chat(animation: AnimatedImage) : View() {
        val sticker = Sticker(animation)

        override fun render(): Element = div {
            size(100.px); overflowYScroll()
            div { h(300.px) }
            child(sticker)
            div { h(300.px) }
        }
    }

    private fun shown(window: Window): Image = window.scene.ops.filterIsInstance<DrawOp.Picture>().single().image

    @Test
    fun everyFrameIsDrawnThroughTheColourFilter() {
        val animation = AnimatedImage.gif(bytes(GifSamples.ball))
        val window = Window(FakeHost(), object : View() {
            override fun render(): Element = div { img(animation) { colorFilter(ColorMatrix.Sepia) } }
        })
        window.draw(200f, 200f, timeNanos = 1_000_000_000L)
        val first = window.scene.ops.filterIsInstance<DrawOp.Picture>().single()
        window.draw(200f, 200f, timeNanos = 1_000_000_000L + animation.frameMillis(0) * 1_000_000L)
        val second = window.scene.ops.filterIsInstance<DrawOp.Picture>().single()
        assertTrue(first.image !== second.image)
        assertEquals(listOf(ColorMatrix.Sepia, ColorMatrix.Sepia), listOf(first.filter, second.filter))
        window.dispose()
    }

    @Test
    fun imgShowsTheFrameOfTheMomentAndAsksForTheNextWhenItIsDue() {
        val animation = AnimatedImage.gif(bytes(GifSamples.ball))
        val host = TimedHost()
        val view = Player(animation)
        val window = Window(host, view)
        var now = 5_000_000_000L
        fun frame() = window.draw(200f, 200f, timeNanos = now)

        frame()
        assertSame(animation.frame(0), shown(window), "it starts when it is first shown")
        assertEquals(80L, host.frameAfter)
        now += 30_000_000L
        frame()
        assertSame(animation.frame(0), shown(window))
        assertEquals(50L, host.frameAfter, "the rest of the first frame's time")
        now += 50_000_000L
        frame()
        assertSame(animation.frame(1), shown(window))
        now += 320_000_000L
        frame()
        assertSame(animation.frame(5), shown(window), "frames it had no time for are left out")
        assertEquals(400L, host.frameAfter)
        // A frame is one picture however often it is shown: a renderer keeps a picture for good.
        now += 800_000_000L
        frame()
        assertSame(animation.frame(5), shown(window))

        // Stopped, it stays where it is and asks for nothing; started, it goes on from there.
        view.playing = false
        host.frameAfter = -1L
        frame()
        now += 3_000_000_000L
        frame()
        assertSame(animation.frame(5), shown(window))
        assertEquals(-1L, host.frameAfter)
        view.playing = true
        frame()
        assertSame(animation.frame(5), shown(window))
        assertEquals(400L, host.frameAfter)
        now += 400_000_000L
        frame()
        assertSame(animation.frame(0), shown(window))
    }

    @Test
    fun aCanvasDrawsAFrameWhereItWantsIt() {
        val ball = AnimatedImage.gif(bytes(GifSamples.ball))
        val window = Window(FakeHost(), object : View() {
            override fun render(): Element = div {
                p(10.px)
                canvas({ size(100.px) }) {
                    image(ball.frame(5), Rect(-20f, 5f, 50f, 40f))
                    image(ball.frame(5), Rect(0f, 0f, 0f, 40f))
                }
            }
        })
        val drawn = window.draw(200f, 200f).ops.filterIsInstance<DrawOp.Picture>().single()
        assertSame(ball.frame(5), drawn.image)
        assertEquals(Rect(-10f, 15f, 50f, 40f), drawn.bounds)
    }

    @Test
    fun imgIsAsLargeAsThePictureOrKeepsItsProportions() {
        val animation = AnimatedImage.gif(bytes(GifSamples.ball))
        val view = Player(animation)
        val window = Window(FakeHost(), view)
        window.draw(200f, 200f)
        var box = window.boundsOf("picture")
        assertEquals(40f, box.width)
        assertEquals(30f, box.height)
        view.wide = true
        window.draw(200f, 200f)
        box = window.boundsOf("picture")
        assertEquals(80f, box.width)
        assertEquals(60f, box.height)
    }

    @Test
    fun anAnimationThatPlaysOnceStopsAskingForFrames() {
        val animation = AnimatedImage.gif(bytes(GifSamples.restored))
        val host = TimedHost()
        val window = Window(host, Player(animation))
        var now = 1_000_000_000L
        window.draw(200f, 200f, timeNanos = now)
        assertEquals(100L, host.frameAfter)
        now += 400_000_000L
        host.frameAfter = -1L
        window.draw(200f, 200f, timeNanos = now)
        assertSame(animation.frame(3), shown(window))
        assertEquals(-1L, host.frameAfter, "at its end it asks for nothing more")
    }

    @Test
    fun scrolledOutOfSightItAsksForNoFramesAndGoesOnWhenItIsBack() {
        val animation = AnimatedImage.gif(bytes(GifSamples.ball))
        val host = TimedHost()
        val window = Window(host, Chat(animation))
        var now = 1_000_000_000L
        fun frame() = window.draw(100f, 100f, timeNanos = now)

        frame()
        now += 100_000_000L
        frame()
        assertEquals(-1L, host.frameAfter, "below the list's edge it asks for nothing")
        // The scroll brings a frame, and the picture is asked again in it, though its own view
        // did not change: it shows what its time has come to and plays on.
        assertTrue(window.scroll(10f, 10f, 0f, 280f))
        now += 70_000_000L
        frame()
        assertSame(animation.frame(2), shown(window))
        assertEquals(70L, host.frameAfter)
        now += 70_000_000L
        frame()
        assertSame(animation.frame(3), shown(window))
        // And away again, above the list this time.
        window.scroll(10f, 10f, 0f, 200f)
        host.frameAfter = -1L
        frame()
        now += 500_000_000L
        frame()
        assertEquals(-1L, host.frameAfter)
    }
}
