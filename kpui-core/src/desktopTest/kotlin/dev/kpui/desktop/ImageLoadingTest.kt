package dev.kpui.desktop

import dev.kpui.ColorMatrix
import dev.kpui.DrawOp
import dev.kpui.Element
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.Kpui
import dev.kpui.Scene
import dev.kpui.View
import dev.kpui.VirtualClock
import dev.kpui.bg
import dev.kpui.div
import dev.kpui.img
import dev.kpui.list
import dev.kpui.px
import dev.kpui.rgb
import dev.kpui.size
import dev.kpui.Entity
import dev.kpui.flex1
import dev.kpui.col
import dev.kpui.h
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.skia.Surface

/** K8 of APPS-ROADMAP.md: pictures loaded when shown, at their size, kept within a limit. */
class ImageLoadingTest {
    private var host: HeadlessWindow? = null

    /** Every load asked of the made-up pictures, in order: key and size. */
    private val loads = ArrayList<String>()
    private val cancelled = ArrayList<String>()
    private val waiting = HashMap<String, CompletableDeferred<Image?>>()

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
        Kpui.images.clear()
    }

    private fun picture(width: Int, height: Int): Image {
        val surface = Surface.makeRasterN32Premul(width, height)
        surface.canvas.clear(0xFF3366CC.toInt())
        return Image(width, height, surface.makeImageSnapshot())
    }

    /** A picture that comes when the test says so, through [deliver]. */
    private inner class Made(override val key: String) : ImageRequest() {
        override suspend fun load(width: Int, height: Int): Image? {
            loads += "$key ${width}x$height"
            val deferred = CompletableDeferred<Image?>()
            waiting[key] = deferred
            try {
                return deferred.await()
            } catch (e: CancellationException) {
                cancelled += key
                throw e
            }
        }
    }

    private fun deliver(key: String, image: Image?) {
        waiting.remove(key)!!.complete(image)
    }

    /** Draws a frame and runs what it started: the loads begin right after the frame, as on a UI thread. */
    private fun HeadlessWindow.frame(): Scene {
        val scene = renderFrame()
        advance(0)
        return scene
    }

    private fun Scene.pictures(): List<DrawOp.Picture> = ops.filterIsInstance<DrawOp.Picture>()

    private class Shown : Entity() {
        var keys by state(listOf("a"))
    }

    private fun open(shown: Shown, scale: Float = 1f, side: Int = 100): HeadlessWindow {
        val window = HeadlessWindow(400, 400, scale = scale, clock = VirtualClock()) {
            object : View() {
                override fun render(): Element = div {
                    for (key in shown.keys) img(Made(key)) { size(side.px); bg(rgb(0xDDDDDD)) }
                }
            }
        }
        host = window
        return window
    }

    @Test
    fun aPictureThatCannotBeReadIsNotAskedForAgainOnEveryFrame() {
        // Seen on a phone: a file the app may not read was loaded about 140 times a second, as
        // each failure drew the element again and the frame asked for it again.
        val shown = Shown()
        val window = open(shown)
        window.frame()
        deliver("a", null)
        window.advance(0)
        repeat(5) { window.frame() }
        assertEquals(listOf("a 100x100"), loads, "asked once")
        assertTrue(Kpui.images.hasFailed("a"))
        assertEquals(emptyList(), window.frame().pictures(), "the placeholder stays")
        assertEquals(0, Kpui.images.pendingCount)
        // Forgotten (the app may read it now): tried again when shown.
        Kpui.images.forget("a")
        shown.keys = emptyList()
        window.frame()
        shown.keys = listOf("a")
        window.frame()
        assertEquals(2, loads.size)
        deliver("a", picture(100, 100))
        window.advance(0)
        assertEquals(1, window.frame().pictures().size)
    }

    @Test
    fun thePlaceholderShowsUntilThePictureComesAtTheSizeItIsShownAt() {
        val window = open(Shown(), scale = 2f)
        assertEquals(emptyList(), window.frame().pictures())
        assertEquals(listOf("a 200x200"), loads, "in device pixels")
        deliver("a", picture(300, 200))
        window.advance(0)
        val drawn = window.frame().pictures().single()
        assertEquals(100f, drawn.bounds.width)
        // Cut to fill: the middle 200 of 300 pixels.
        assertEquals(50f, drawn.source.x)
        // Drawn again later from what is kept, without loading.
        window.frame()
        assertEquals(1, loads.size)
    }

    @Test
    fun twoElementsWithOnePictureLoadItOnce() {
        val window = open(Shown().apply { keys = listOf("a", "a") })
        window.frame()
        assertEquals(listOf("a 100x100"), loads)
        deliver("a", picture(100, 100))
        window.advance(0)
        assertEquals(2, window.frame().pictures().size)
    }

    @Test
    fun aLoadedPictureIsDrawnThroughItsColourFilter() {
        val window = HeadlessWindow(400, 400, clock = VirtualClock()) {
            object : View() {
                override fun render(): Element = div {
                    img(Made("a")) { size(100.px); colorFilter(ColorMatrix.Grayscale) }
                }
            }
        }
        host = window
        window.frame()
        deliver("a", picture(100, 100))
        window.advance(0)
        assertEquals(listOf<ColorMatrix?>(ColorMatrix.Grayscale), window.frame().pictures().map { it.filter })
    }

    @Test
    fun theLastAskedLoadFirstAndOnlyAsManyAsAllowed() {
        Kpui.images.parallel = 2
        val window = open(Shown().apply { keys = listOf("a", "b", "c", "d", "e") }, side = 20)
        window.frame()
        // Painted a to e, so e and d were asked for last.
        assertEquals(listOf("e 20x20", "d 20x20"), loads)
        deliver("e", picture(20, 20))
        window.advance(0)
        assertEquals("c 20x20", loads.last())
    }

    @Test
    fun aPictureNoLongerShownStopsLoading() {
        val shown = Shown().apply { keys = listOf("a", "b") }
        val window = open(shown)
        window.frame()
        assertEquals(2, loads.size)
        shown.keys = listOf("b")
        window.frame()
        window.frame()
        assertEquals(listOf("a"), cancelled)
        assertEquals(1, Kpui.images.pendingCount)
    }

    @Test
    fun aRowScrolledAwayStopsItsLoad() {
        Kpui.images.parallel = 100
        val window = HeadlessWindow(200, 200, clock = VirtualClock()) {
            object : View() {
                override fun render(): Element = div {
                    size(200.px); col()
                    list(count = 100, key = { it }, estimatedHeight = 50.px, block = { flex1() }) { index ->
                        h(50.px)
                        img(Made("row$index")) { size(50.px) }
                    }
                }
            }
        }
        host = window
        window.frame()
        assertTrue("row0 50x50" in loads)
        assertTrue(loads.size < 10, "only the rows in view: $loads")
        window.window.scroll(100f, 100f, 0f, 2000f)
        window.frame()
        window.frame()
        assertTrue("row0" in cancelled, "cancelled: $cancelled, loads: $loads")
    }

    @Test
    fun aPictureSmallerThanItsBoxIsLoadedOnce() {
        val window = open(Shown())
        window.frame()
        deliver("a", picture(40, 30))
        window.advance(0)
        repeat(3) { window.frame() }
        assertEquals(1, loads.size)
        assertEquals(1, window.frame().pictures().size)
    }

    @Test
    fun aLargerBoxLoadsALargerOneAndShowsTheSmallMeanwhile() {
        val shown = Shown()
        var side = 50
        val window = HeadlessWindow(400, 400, clock = VirtualClock()) {
            object : View() {
                override fun render(): Element = div {
                    for (key in shown.keys) img(Made(key)) { size(side.px) }
                }
            }
        }
        host = window
        window.frame()
        deliver("a", picture(50, 50))
        window.advance(0)
        side = 200
        shown.keys = listOf("a")
        shown.notify()
        val scene = window.frame()
        assertEquals(listOf("a 50x50", "a 200x200"), loads)
        assertEquals(1, scene.pictures().size, "the small one, stretched, while the large one loads")
        deliver("a", picture(200, 200))
        window.advance(0)
        assertEquals(200, window.frame().pictures().single().image.width)
    }

    @Test
    fun thePicturesUsedLongestAgoGoFirstPastTheLimit() {
        // Room for two pictures of 100 × 100.
        Kpui.images.maxBytes = 2L * 100 * 100 * 4
        val shown = Shown().apply { keys = listOf("a", "b", "c") }
        val window = open(shown)
        window.frame()
        for (key in listOf("a", "b", "c")) deliver(key, picture(100, 100))
        window.advance(0)
        assertEquals(2, Kpui.images.keptCount)
        assertTrue(Kpui.images.keptBytes <= Kpui.images.maxBytes)
    }

    @Test
    fun picturesShownTogetherDoNotDriveEachOtherOut() {
        // Seen on a phone: a zoomed photo and the two beside it took more than the limit. Each
        // one that came drove out another, which was loaded again, and the photo flickered.
        Kpui.images.maxBytes = 2L * 100 * 100 * 4
        val shown = Shown().apply { keys = listOf("a", "b", "c") }
        val window = open(shown)
        window.frame()
        for (key in listOf("a", "b", "c")) {
            deliver(key, picture(100, 100))
            window.advance(0)
            window.frame()
        }
        for (k in 1..5) {
            shown.notify()
            assertEquals(3, window.frame().pictures().size, "frame $k")
        }
        assertEquals(3, loads.size, "each was loaded once")
        // Out of sight they count as before: the next ones that come drive them out.
        shown.keys = listOf("d", "e")
        window.frame()
        window.frame()
        for (key in listOf("d", "e")) {
            deliver(key, picture(100, 100))
            window.advance(0)
            window.frame()
        }
        assertEquals(2, Kpui.images.keptCount)
        assertNotNull(Kpui.images.cached("d"))
        assertNotNull(Kpui.images.cached("e"))
    }

    @Test
    fun aPictureThatComesSmallerThanBeforeIsNotAskedForInEveryFrame() {
        var side = 100
        val shown = Shown()
        val window = HeadlessWindow(400, 400, clock = VirtualClock()) {
            object : View() {
                override fun render(): Element = div {
                    for (key in shown.keys) img(Made(key)) { size(side.px) }
                }
            }
        }
        host = window
        window.frame()
        deliver("a", picture(100, 100))
        window.advance(0)
        // Larger than its loader gives: it comes a little smaller than what is there.
        side = 300
        shown.notify()
        window.frame()
        deliver("a", picture(98, 98))
        window.advance(0)
        repeat(3) {
            shown.notify()
            assertEquals(100, window.frame().pictures().single().image.width)
        }
        assertEquals(listOf("a 100x100", "a 300x300"), loads)
    }

    @Test
    fun anAppThatIsLeftKeepsWhatItShowedLastAndForgetsTheRest() {
        val shown = Shown().apply { keys = listOf("a", "b") }
        val window = open(shown)
        window.frame()
        for (key in listOf("a", "b")) deliver(key, picture(100, 100))
        window.advance(0)
        window.frame()
        shown.keys = listOf("c")
        window.frame()
        deliver("c", picture(100, 100))
        window.advance(0)
        window.frame()
        assertEquals(3, Kpui.images.keptCount)

        Kpui.images.shrinkTo(100L * 100 * 4)
        assertEquals(100L * 100 * 4, Kpui.images.keptBytes)
        assertNotNull(Kpui.images.cached("c"))
        // Back in the app: there at once, without a load.
        assertEquals(1, window.frame().pictures().size)
        assertEquals(3, loads.size)
        // What was scrolled past comes again when it is shown again.
        shown.keys = listOf("a")
        window.frame()
        assertEquals("a 100x100", loads.last())
        assertEquals(4, loads.size)
    }

    @Test
    fun aPhotoLargerThanWhatMayStayIsKeptAlone() {
        val shown = Shown().apply { keys = listOf("a") }
        val window = open(shown)
        window.frame()
        deliver("a", picture(100, 100))
        window.advance(0)
        Kpui.images.shrinkTo(1)
        assertNotNull(Kpui.images.cached("a"))
        assertEquals(1, Kpui.images.keptCount)
    }

    @Test
    fun aPictureLargerThanTheLimitIsKeptRatherThanLoadedOverAndOver() {
        // Trimmed away as it came, it drew its element again, which asked for it again: a
        // decode on every frame for as long as it was shown.
        Kpui.images.maxBytes = 100L * 100 * 4 - 1
        val window = open(Shown())
        window.frame()
        deliver("a", picture(100, 100))
        window.advance(0)
        repeat(3) { window.frame() }
        assertEquals(listOf("a 100x100"), loads)
        assertEquals(1, window.frame().pictures().size)
        assertEquals(0, Kpui.images.pendingCount)
    }

    @Test
    fun anElementThatNowShowsAKeptPictureStopsTheLoadItWaitedFor() {
        // A reused row: it waited for "a", then showed "b", which was kept already, so it never
        // asked again and "a" went on loading for nobody.
        val shown = Shown().apply { keys = listOf("b") }
        val window = open(shown)
        window.frame()
        deliver("b", picture(100, 100))
        window.advance(0)
        window.frame()
        shown.keys = listOf("a")
        window.frame()
        assertEquals(listOf("b 100x100", "a 100x100"), loads)
        shown.keys = listOf("b")
        window.frame()
        window.frame()
        assertEquals(listOf("a"), cancelled)
        assertEquals(0, Kpui.images.pendingCount)
    }

    @Test
    fun aPictureThatCannotBeReadKeepsItsPlaceholder() {
        val window = open(Shown().apply { keys = listOf("a", "b") })
        window.frame()
        waiting.remove("a")!!.completeExceptionally(IllegalStateException("not a picture"))
        deliver("b", picture(100, 100))
        window.advance(0)
        assertEquals(1, window.frame().pictures().size)
    }

    @Test
    fun aWindowClosedBeforeItsLoadsStartedDoesNotStopTheNextOnes() {
        // Painted, then closed before its dispatcher ran the start: the loader is shared.
        open(Shown()).renderFrame()
        host!!.dispose()
        val window = open(Shown().apply { keys = listOf("b") })
        window.frame()
        assertEquals(listOf("b 100x100"), loads)
    }

    @Test
    fun aFileIsDecodedAtTheSizeItIsShownAt() = kotlinx.coroutines.runBlocking {
        val file = kotlin.io.path.createTempFile(suffix = ".png").toFile()
        try {
            val surface = Surface.makeRasterN32Premul(800, 600)
            surface.canvas.clear(0xFF00AA66.toInt())
            file.writeBytes(surface.makeImageSnapshot().encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
            val small = FileImage(file).load(100, 100)!!
            // Covers 100 × 100 with the aspect ratio kept.
            assertEquals(133, small.width)
            assertEquals(100, small.height)
            assertEquals(800, FileImage(file).load(2000, 10)!!.width, "never larger than the picture")
            assertEquals(null, FileImage(java.io.File(file.path + ".missing")).load(10, 10))
        } finally {
            file.delete()
        }
    }
}
