package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.Adjustment
import dev.kpui.examples.apps.gallery.Clip
import dev.kpui.examples.apps.gallery.ClipEnd
import dev.kpui.examples.apps.gallery.CropBox
import dev.kpui.examples.apps.gallery.EditTool
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.PhotoEdit
import dev.kpui.examples.apps.gallery.PhotoEditor
import dev.kpui.examples.apps.gallery.PhotoFilter
import dev.kpui.examples.apps.gallery.Pixels
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.Tempo
import dev.kpui.examples.apps.gallery.cameFrom
import dev.kpui.examples.apps.gallery.videoSize
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking

/** G9 of APPS-ROADMAP.md: videos are cut, turned, cropped, coloured and made faster in the editor. */
class VideoEditTest {
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()
    private val source = SampleMedia(picture = { _, w, h -> skia(Pixels(w, h, IntArray(w * h) { 0xFF6699CC.toInt() })) }, toImage = ::skia, clock = { clock.nowMillis })

    private fun skia(pixels: Pixels): Image {
        val bitmap = org.jetbrains.skia.Bitmap()
        bitmap.allocPixels(org.jetbrains.skia.ImageInfo.makeN32Premul(pixels.width, pixels.height))
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) bitmap.erase(pixels[x, y], org.jetbrains.skia.IRect.makeXYWH(x, y, 1, 1))
        return Image(pixels.width, pixels.height, org.jetbrains.skia.Image.makeFromBitmap(bitmap))
    }

    @AfterTest
    fun close() {
        host?.dispose()
        Kpui.images.clear()
    }

    private fun HeadlessWindow.settle() {
        repeat(4) { advance(0) }
        renderFrame()
    }

    /** The editor on a video of 20 seconds or more. */
    private fun openEditor(): Triple<HeadlessWindow, GalleryModel, PhotoEditor> {
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, source, SampleDates(), EmptyCoroutineContext)
        window = HeadlessWindow(390, 800, clock = clock) { GalleryView(model) }
        host = window
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback
        }
        model.resume()
        window.advance(0)
        model.open(model.media.first { it.video && it.durationMillis >= 20_000 })
        window.advance(1000)
        window.renderFrame()
        window.click("viewer-edit")
        window.settle()
        return Triple(window, model, model.editor!!)
    }

    private fun PhotoEditor.player() = film!!.video.player as SampleMedia.SamplePlayer

    /** Pulls from one x to another on the strip. */
    private fun HeadlessWindow.pull(from: Float, to: Float) {
        renderFrame()
        val y = boundsOf("clip-strip").center.y
        drag(from, y, to, y)
        renderFrame()
    }

    @Test
    fun theViewersPlayerMakesRoomForTheEditors() {
        val (window, model, editor) = openEditor()
        assertNull(model.video, "one decoder at a time")
        assertEquals(EditTool.Trim, editor.tool)
        assertEquals(listOf(EditTool.Trim, EditTool.Crop, EditTool.Filters, EditTool.Adjust), editor.tools)
        assertFalse(editor.film!!.video.playing)
        assertEquals(10, editor.film!!.strip.filterNotNull().size)
        val player = editor.player()
        window.click("edit-close")
        window.advance(0)
        assertTrue(player.released)
        assertNull(model.editor)
        assertNotNull(model.video, "the viewer has its video again")
    }

    @Test
    fun theGripsCutTheVideoAsOneStepEach() {
        val (window, _, editor) = openEditor()
        val film = editor.film!!
        val strip = window.boundsOf("clip-strip")
        val width = strip.width - 28f
        window.pull(strip.x + 6f, strip.x + 6f + width / 4)
        assertEquals(film.length / 4f, editor.edit.clip.from.toFloat(), film.length / 100f)
        assertEquals(film.from, film.video.position, "the picture it begins with shows")
        assertTrue(editor.player().seeks.last().second, "exactly, once the finger has let go")
        window.pull(strip.right - 6f, strip.right - 6f - width / 2)
        assertEquals(film.length / 2f, editor.edit.clip.to.toFloat(), film.length / 100f)
        editor.undo()
        assertEquals(Clip.END, editor.edit.clip.to)
        editor.undo()
        assertTrue(editor.edit.isNone)
    }

    @Test
    fun aVideoIsNeverCutToNothing() {
        val (_, _, editor) = openEditor()
        val film = editor.film!!
        film.trim(ClipEnd.From, film.length + 5000, last = true)
        assertEquals(500, film.to - film.from)
        film.trim(ClipEnd.To, 0, last = true)
        assertEquals(500, film.to - film.from)
        film.trim(ClipEnd.To, film.length, last = true)
        film.trim(ClipEnd.From, 0, last = true)
        assertTrue(editor.edit.isNone, "both ends back where they were is no change")
    }

    @Test
    fun onlyWhatIsKeptPlaysAndAsFastAsItWill() {
        val (window, _, editor) = openEditor()
        val film = editor.film!!
        film.trim(ClipEnd.From, 4000, last = true)
        film.trim(ClipEnd.To, 8000, last = true)
        window.renderFrame()
        window.click("speed-2×")
        window.click("clip-sound")
        assertTrue(editor.player().muted)
        assertEquals(2f, editor.player().speed)
        assertEquals(2000, editor.edit.clip.plays(film.length))
        window.click("clip-play")
        assertEquals(4000, film.video.position, "from the beginning of the piece")
        window.advance(1000)
        assertEquals(6000f, editor.player().position.toFloat(), 40f)
        window.advance(1100)
        assertFalse(film.video.playing)
        assertEquals(8000, film.video.position)
        window.click("clip-play")
        assertEquals(4000, film.video.position, "and once more")
    }

    @Test
    fun theOtherPanelsShowWhereItStands() {
        val (window, _, editor) = openEditor()
        val film = editor.film!!
        val first = editor.preview
        film.seek(film.length / 2, last = true)
        window.click("edit-tab-crop")
        window.settle()
        assertEquals(film.length / 2, film.still)
        assertTrue(editor.preview !== first)
        window.click("edit-turn")
        window.click("edit-tab-adjust")
        window.settle()
        assertTrue(window.shows("Warmth"))
        assertFalse(window.shows("Shadows"), "a video has only what its player can show, too")
        window.click("edit-tab-trim")
        assertEquals(1, editor.player().shows.quarterTurns, "the player turns it, too")
    }

    @Test
    fun aCopyIsSavedWithItsProgressAndCanBeStopped() {
        val (window, model, editor) = openEditor()
        val item = editor.item
        val count = model.media.size
        editor.film!!.trim(ClipEnd.To, 3000, last = true)
        editor.film!!.speed(0.5f)
        var step = CompletableDeferred<Unit>()
        source.savingStep = { step.await() }
        window.renderFrame()
        window.click("edit-save")
        assertTrue(editor.saving)
        window.renderFrame()
        assertTrue(window.shows("Saving the video  0 %"))
        runBlocking { source.favorite(listOf(item), on = true) }
        window.settle()
        assertNull(model.video, "a change in the library starts no second player")
        window.click("save-stop")
        window.settle()
        assertFalse(editor.saving)
        assertFalse(editor.saveFailed, "to stop is no failure")
        assertEquals(count, model.media.size)
        assertEquals(3000, editor.edit.clip.to, "what was changed is still there")

        step = CompletableDeferred(Unit)
        window.click("edit-save")
        window.settle()
        assertNull(model.editor)
        val copy = model.viewing!!
        assertTrue(copy.video && copy.id != item.id)
        assertEquals(6000, copy.durationMillis)
        assertEquals(Clip(to = 3000, speed = 0.5f), source.savedVideos[copy.id]!!.clip)
    }

    // The colours say where each pixel was, so any place of the edited picture can be looked up.
    @Test
    fun aPlaceInTheEditedVideoIsWhereThePixelsSay() {
        val w = 200
        val h = 120
        val map = Pixels(w, h, IntArray(w * h) { i -> (0xFF shl 24) or (i % w shl 16) or (i / w shl 8) })
        val edits = buildList {
            for (turns in 0..3) for (mirrored in listOf(false, true)) for (tilt in listOf(0f, 12f)) {
                add(PhotoEdit(quarterTurns = turns, mirrored = mirrored, tilt = tilt, crop = CropBox(0.2f, 0.1f, 0.9f, 0.7f)))
            }
        }
        for (edit in edits) {
            val out = edit.apply(map)
            for (x in listOf(0.1f, 0.5f, 0.85f)) for (y in listOf(0.15f, 0.6f)) {
                val pixel = out[(x * out.width).toInt(), (y * out.height).toInt()]
                val from = edit.cameFrom(x, y, w, h)
                assertEquals((pixel shr 16 and 0xFF).toFloat(), from.x * w, 1.6f, "$edit at $x, $y")
                assertEquals((pixel shr 8 and 0xFF).toFloat(), from.y * h, 1.6f, "$edit at $x, $y")
            }
        }
    }

    @Test
    fun aVideosSizeIsEvenAndNoLargerThanAskedFor() {
        val edit = PhotoEdit(quarterTurns = 1, crop = CropBox(0f, 0f, 1f, 0.333f))
        assertEquals(1080 to 640, edit.videoSize(1920, 1080))
        assertEquals(720 to 426, edit.videoSize(1920, 1080, longest = 720))
    }

    @Test
    fun colourMatrixIsAllThatAVideosColoursNeed() {
        val grey = Pixels(1, 1, intArrayOf(0xFF6090B0.toInt()))
        val edit = PhotoEdit(filter = PhotoFilter.Warm).with(Adjustment.Contrast, 0.3f).with(Adjustment.Warmth, 0.5f)
        val m = edit.colourMatrix()
        fun channel(row: Int) = ((m[row * 5] * 0x60 + m[row * 5 + 1] * 0x90 + m[row * 5 + 2] * 0xB0 + m[row * 5 + 4] * 255f).roundToInt()).coerceIn(0, 255)
        val pixel = edit.apply(grey)[0, 0]
        assertEquals(channel(0).toFloat(), (pixel shr 16 and 0xFF).toFloat(), 1f)
        assertEquals(channel(2).toFloat(), (pixel and 0xFF).toFloat(), 1f)
    }

    @Test
    fun fasterSoundIsNoHigher() {
        val rate = 44_100
        for (speed in listOf(0.5f, 1.5f, 4f)) {
            // A tone of 440 Hz in one channel, twice as high in the other.
            val sound = ShortArray(rate * 2 * 2) { i -> (sin(i / 2 * 2 * PI * (if (i % 2 == 0) 440 else 880) / rate) * 12_000).toInt().toShort() }
            val out = ArrayList<Short>()
            val tempo = Tempo(2, rate, speed) { samples, count -> for (i in 0 until count) out += samples[i] }
            var at = 0
            // In pieces as a decoder hands them out.
            while (at < sound.size) {
                val count = minOf(2048, sound.size - at)
                tempo.feed(sound.copyOfRange(at, at + count))
                at += count
            }
            tempo.end()
            val frames = out.size / 2
            assertEquals(2f / speed, frames / rate.toFloat(), 0.06f, "how long it is at $speed")
            // A tone crosses nothing upwards once in every wave.
            fun height(channel: Int): Float {
                var waves = 0
                val from = frames / 10
                val to = frames * 8 / 10
                for (i in from until to) if (out[i * 2 + channel] < 0 && out[(i + 1) * 2 + channel] >= 0) waves++
                return waves * rate / (to - from).toFloat()
            }
            assertEquals(440f, height(0), 6f, "at $speed")
            assertEquals(880f, height(1), 12f, "at $speed")
            // Nor does it get louder, quieter or crackle where the pieces meet.
            val steps = (frames / 10 until frames * 8 / 10).maxOf { abs(out[it * 2] - out[(it + 1) * 2]) }
            assertTrue(steps < 1500, "a jump of $steps at $speed")
        }
    }
}
