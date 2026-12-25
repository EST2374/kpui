package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.MediaSource
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessageStore
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.mayMove
import dev.kpui.examples.apps.notes.markdown.Markdown
import dev.kpui.examples.apps.notes.markdown.MdLook
import dev.kpui.examples.apps.notes.markdown.markdown
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.jetbrains.skia.Surface

/** A GIF, a WebP or a PNG moves where it is looked at: the photo viewer, a note, a message's bubble. */
class MovingPicturesTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val dots = AnimatedImage.read(File("../desktop/viewer-samples/dots.gif").readBytes())
    private val frames = (0 until dots.frameCount).map { dots.frame(it) }
    private val still = Surface.makeRasterN32Premul(200, 200).let { Image(200, 200, it.makeImageSnapshot()) }
    private var readings = 0

    private val asker = object : PlatformAsker {
        override suspend fun <A> ask(request: PlatformRequest<A>): A = host!!.window.ask(request)
        override suspend fun openSettings() {}
    }

    @BeforeTest
    fun fresh() {
        Kpui.staleReadCheck = { staleReads.add(it) }
        Kpui.images.clear()
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        Kpui.images.clear()
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private inner class Dots(override val key: Any) : ImageRequest() {
        override suspend fun load(width: Int, height: Int): Image = still
        override suspend fun loadAnimation(): AnimatedImage = dots.also { readings++ }
    }

    private fun window(view: () -> View): HeadlessWindow =
        HeadlessWindow(390, 800, clock = VirtualClock(), root = view).also { host = it }

    /** Which frames of the dots are on the screen. */
    private fun HeadlessWindow.framesShown(): List<Int> =
        renderFrame().ops.filterIsInstance<DrawOp.Picture>().map { frames.indexOf(it.image) }.filter { it >= 0 }

    private fun HeadlessWindow.assertPlays() {
        // The picture loads after the frame that shows it first, its animation likewise.
        repeat(3) { renderFrame(); advance(0) }
        val before = framesShown().single()
        advance(dots.frameMillis(before).toLong())
        assertEquals((before + 1) % dots.frameCount, framesShown().single(), "the next frame when its time has come")
    }

    @Test
    fun thePhotoViewerPlaysThePhotoItShowsAndNotTheGrid() {
        val samples = SampleMedia(picture = { _, _, _ -> still })
        val source = object : MediaSource by samples {
            override fun thumbnail(item: MediaItem): ImageRequest = Dots("thumb-${item.id}")
            override fun picture(item: MediaItem): ImageRequest = Dots("photo-${item.id}")
        }
        val model = GalleryModel(asker, source, SampleDates(), EmptyCoroutineContext)
        val window = window { GalleryView(model) }
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback
        }
        model.resume()
        window.advance(0)
        repeat(3) { window.renderFrame(); window.advance(300) }
        assertEquals(0, readings, "a grid of them stands still")
        model.open(model.media.first { !it.video })
        window.renderFrame()
        window.advance(1000)
        window.assertPlays()
        assertEquals(1, readings, "nor do its neighbours play")
    }

    @Test
    fun aNotePlaysItsPicture() {
        val window = window {
            object : View() {
                override fun render(): Element = div {
                    size(390.px, 800.px); col()
                    markdown(Markdown.parse("![Dots](dots.gif)"), MdLook(theme.palette, image = { Dots(it) }))
                }
            }
        }
        window.assertPlays()
    }

    @Test
    fun aMessageAsksForTheFramesOfWhatCanHaveThem() {
        for (type in listOf("image/gif", "image/webp", "image/png", "IMAGE/PNG", "image/png; name=a.png")) assertTrue(mayMove(type), type)
        for (type in listOf("image/jpeg", "image/heic", "video/mp4", "")) assertFalse(mayMove(type), type)
    }

    @Test
    fun aBubblePlaysAGifAndLeavesAPhotoStill() {
        val samples = SampleMessages()
        samples.pictures["lake"] = still
        var type = "image/gif"
        val store = object : MessageStore by samples {
            override suspend fun messages(id: Long) = samples.messages(id).map { message ->
                message.copy(parts = message.parts.map { if (it is MessagePart.Picture) it.copy(mayMove = mayMove(type)) else it })
            }

            override fun movingPicture(key: String): ImageRequest = Dots(key)
        }
        val model = MessagesModel(asker, store, SampleDates())
        val window = window { MessagesView(model) }
        model.resume()
        window.advance(0)
        window.click("conversation-1")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.assertPlays()
        window.window.back()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.renderFrame()
        type = "image/jpeg"
        window.click("conversation-2")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.window.back()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.click("conversation-1")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        repeat(3) { window.renderFrame(); window.advance(0) }
        assertEquals(emptyList(), window.framesShown())
        assertTrue(window.renderFrame().ops.any { it is DrawOp.Picture && it.image === still })
    }
}
