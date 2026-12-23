package dev.kpui.desktop

import dev.kpui.*
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Surface

/** Pictures by request that move: `img(request) { play() }` (roadmap K17), and what stands in for one that loads. */
class AnimatedRequestTest {
    private var host: HeadlessWindow? = null
    private val asked = ArrayList<String>()
    private val cancelled = ArrayList<String>()
    private val waiting = HashMap<String, CompletableDeferred<AnimatedImage?>>()
    private val stills = HashMap<String, Image?>()

    @BeforeTest
    fun fresh() {
        Kpui.images.clear()
        Kpui.images.maxBytes = 64L * 1024 * 1024
        Kpui.images.parallel = 4
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        assertEquals(0, Kpui.images.pendingCount, "a disposed window leaves no load behind")
        assertEquals(0, Kpui.images.playingCount, "nor an animation")
        Kpui.images.clear()
    }

    /** A request whose still picture is there at once, and whose animation comes through [deliver]. */
    private inner class Made(override val key: String) : ImageRequest() {
        override suspend fun load(width: Int, height: Int): Image? {
            asked += key
            return if (key in stills) stills[key] else picture().also { stills[key] = it }
        }

        override suspend fun loadAnimation(): AnimatedImage? {
            asked += "$key moving"
            val deferred = CompletableDeferred<AnimatedImage?>()
            waiting[key] = deferred
            try {
                return deferred.await()
            } catch (e: CancellationException) {
                cancelled += key
                throw e
            }
        }
    }

    private fun picture(): Image {
        val surface = Surface.makeRasterN32Premul(100, 100)
        surface.canvas.clear(0xFF3366CC.toInt())
        return Image(100, 100, surface.makeImageSnapshot())
    }

    private fun ball() = AnimatedImage.gif(Base64.decode(GifSamples.ball))

    private inner class Page : View() {
        var keys by state(listOf("a"))
        var plays by state(true)
        var playing by state(true)
        var placeholder by state<String?>(null)

        override fun render(): Element = div {
            for (key in keys) {
                img(Made(key)) {
                    size(100.px)
                    if (plays) play(playing)
                    this@Page.placeholder?.let { placeholder(Made(it)) }
                }
            }
        }
    }

    private fun open(page: Page): HeadlessWindow = HeadlessWindow(400, 400, clock = VirtualClock()) { page }.also { host = it }

    /** Draws a frame and runs what it started. */
    private fun HeadlessWindow.shown(): List<Image> {
        val scene = renderFrame()
        advance(0)
        return scene.ops.filterIsInstance<DrawOp.Picture>().map { it.image }
    }

    private fun HeadlessWindow.deliver(key: String, animation: AnimatedImage?) {
        waiting.remove(key)!!.complete(animation)
        advance(0)
    }

    @Test
    fun theStillPictureShowsUntilTheFramesAreThereAndThenItPlays() {
        val window = open(Page())
        assertEquals(emptyList(), window.shown())
        assertSame(stills["a"], window.shown().single(), "its first frame, as a still picture")
        val ball = ball()
        window.deliver("a", ball)
        assertSame(ball.frame(0), window.shown().single(), "it starts when it has come")
        window.advance(90)
        assertSame(ball.frame(1), window.shown().single())
        window.advance(80)
        assertSame(ball.frame(2), window.shown().single())
        assertEquals(listOf("a", "a moving"), asked.sorted(), "each asked for once")
    }

    @Test
    fun aPictureThatIsNotPlayedIsNeverReadForItsFrames() {
        val page = Page().apply { plays = false }
        val window = open(page)
        repeat(3) { window.shown() }
        page.plays = true
        page.playing = false
        repeat(3) { window.shown() }
        assertEquals(listOf("a"), asked, "stopped before it began")
        page.playing = true
        window.shown()
        assertEquals(listOf("a", "a moving"), asked)
    }

    @Test
    fun oneThatStandsStillIsAskedOnce() {
        val window = open(Page())
        repeat(2) { window.shown() }
        window.deliver("a", null)
        repeat(5) { window.shown() }
        assertSame(stills["a"], window.shown().single())
        assertEquals(2, asked.size, "$asked")
        // A damaged file is no different.
        val damaged = open(Page().apply { keys = listOf("b") }.also { host!!.dispose() })
        repeat(2) { damaged.shown() }
        waiting.remove("b")!!.completeExceptionally(IllegalArgumentException("This GIF cannot be read"))
        repeat(5) { damaged.shown() }
        assertSame(stills["b"], damaged.shown().single())
        assertEquals(1, asked.count { it == "b moving" })
    }

    @Test
    fun stoppedItStaysWhereItIsAndGoesOnFromThere() {
        val page = Page()
        val window = open(page)
        window.shown()
        val ball = ball()
        window.deliver("a", ball)
        window.shown()
        window.advance(170)
        assertSame(ball.frame(2), window.shown().single())
        page.playing = false
        window.shown()
        window.advance(5_000)
        assertSame(ball.frame(2), window.shown().single())
        page.playing = true
        window.shown()
        window.advance(80)
        assertSame(ball.frame(3), window.shown().single())
    }

    @Test
    fun itsFramesAreHeldAsLongAsAnElementShowsThem() {
        val page = Page().apply { keys = listOf("a", "a") }
        val window = open(page)
        window.shown()
        window.deliver("a", ball())
        assertEquals(2, window.shown().size)
        assertEquals(1, asked.count { it == "a moving" }, "two elements share one")
        assertEquals(1, Kpui.images.playingCount)
        val kept = Kpui.images.keptBytes
        assertEquals(100L * 100 * 4, kept, "the frames do not count among the kept pictures")
        page.keys = listOf("a")
        repeat(3) { window.shown() }
        assertEquals(1, Kpui.images.playingCount)
        page.keys = emptyList()
        repeat(3) { window.shown() }
        assertEquals(0, Kpui.images.playingCount)
        // Shown again it is read again.
        page.keys = listOf("a")
        window.shown()
        assertEquals(2, asked.count { it == "a moving" })
    }

    @Test
    fun anElementThatShowsAnotherPictureLetsGoOfTheFirstAndStartsTheSecondAtItsBeginning() {
        val page = Page()
        val window = open(page)
        window.shown()
        window.deliver("a", ball())
        window.shown()
        window.advance(170)
        window.shown()
        page.keys = listOf("b")
        window.shown()
        assertEquals(0, Kpui.images.playingCount)
        window.shown()
        assertSame(stills["b"], window.shown().single())
        val other = ball()
        window.advance(100)
        window.deliver("b", other)
        assertSame(other.frame(0), window.shown().single())
    }

    @Test
    fun itsLoadIsCancelledWithTheElement() {
        val page = Page()
        val window = open(page)
        window.shown()
        page.keys = emptyList()
        repeat(2) { window.shown() }
        assertEquals(listOf("a"), cancelled)
    }

    @Test
    fun forgottenItIsReadAgainByTheNextElementWhileTheOldOnePlaysOn() {
        val page = Page()
        val window = open(page)
        window.shown()
        val old = ball()
        window.deliver("a", old)
        window.shown()
        Kpui.images.forget("a")
        assertSame(old.frame(0), window.shown().single())
        page.keys = listOf("a", "a")
        window.shown()
        val new = ball()
        window.deliver("a", new)
        assertEquals(listOf(old.frame(0), new.frame(0)), window.shown())
        page.keys = emptyList()
        repeat(3) { window.shown() }
        assertEquals(0, Kpui.images.playingCount)
    }

    @Test
    fun thePlaceholderShowsUntilThePictureComesAndNotUnderIt() {
        val page = Page().apply { plays = false; placeholder = "thumb" }
        val window = open(page)
        window.shown()
        // Both have come: only the picture is drawn.
        assertEquals(listOf(stills["a"]), window.shown())
        // One that cannot be read leaves its placeholder.
        stills["broken"] = null
        page.keys = listOf("broken")
        repeat(3) { window.shown() }
        assertEquals(listOf(stills["thumb"]), window.shown())
        assertEquals(1, asked.count { it == "thumb" })
        assertEquals(1, asked.count { it == "broken" })
    }

    private fun withFile(bytes: ByteArray, use: suspend (FileImage) -> Unit) = runBlocking {
        val file = File.createTempFile("picture", ".bin")
        try {
            file.writeBytes(bytes)
            use(FileImage(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun aFileMovesIfItHasMoreThanOneFrame() {
        withFile(Base64.decode(GifSamples.ball)) { assertEquals(6, assertNotNull(it.loadAnimation()).frameCount) }
        withFile(Base64.decode(WebpSamples.bounce)) { assertTrue(assertNotNull(it.loadAnimation()).frameCount > 1) }
        withFile(Base64.decode(WebpSamples.still)) { assertNull(it.loadAnimation()) }
        withFile(Base64.decode(ApngSamples.ball)) { assertTrue(assertNotNull(it.loadAnimation()).frameCount > 1) }
        withFile(Surface.makeRasterN32Premul(4, 4).makeImageSnapshot().encodeToData()!!.bytes) { assertNull(it.loadAnimation()) }
        withFile(ByteArray(0)) { assertNull(it.loadAnimation()) }
        withFile("GIF of a cat".encodeToByteArray()) { image ->
            assertTrue(runCatching { image.loadAnimation() }.exceptionOrNull() is IllegalArgumentException)
        }
    }
}
