package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.Adjustment
import dev.kpui.examples.apps.gallery.Brush
import dev.kpui.examples.apps.gallery.Clip
import dev.kpui.examples.apps.gallery.ClipEnd
import dev.kpui.examples.apps.gallery.CropBox
import dev.kpui.examples.apps.gallery.EditTool
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.Label
import dev.kpui.examples.apps.gallery.LabelLook
import dev.kpui.examples.apps.gallery.PhotoEdit
import dev.kpui.examples.apps.gallery.PhotoEditor
import dev.kpui.examples.apps.gallery.PhotoFilter
import dev.kpui.examples.apps.gallery.Pixels
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.Stroke
import dev.kpui.examples.apps.gallery.Tempo
import dev.kpui.examples.apps.gallery.cameFrom
import dev.kpui.examples.apps.gallery.markLayer
import dev.kpui.examples.apps.gallery.readStills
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
    private val source = SampleMedia(picture = { _, w, h -> skia(Pixels(w, h, IntArray(w * h) { 0xFF6699CC.toInt() })) }, toImage = ::skia, writer = ::block, clock = { clock.nowMillis })

    // A word is a block of its ink half as wide as high for every letter.
    private fun block(look: LabelLook, line: Int): Pixels {
        val w = maxOf(1, look.text.length * line / 2)
        return Pixels(w, line, IntArray(w * line) { look.ink })
    }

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

    private fun HeadlessWindow.has(key: String) = find { it.key == key }.isNotEmpty()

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
        assertEquals(listOf(EditTool.Trim, EditTool.Crop, EditTool.Filters, EditTool.Adjust, EditTool.Draw, EditTool.Text), editor.tools)
        assertFalse(editor.film!!.video.playing)
        assertEquals(10, editor.film!!.strip.filterNotNull().size)
        val player = editor.player()
        window.click("edit-close")
        window.advance(0)
        assertTrue(player.released)
        assertNull(model.editor)
        assertNotNull(model.video, "the viewer has its video again")
    }

    // A video's picture at a time, told apart by its one pixel.
    private fun still(millis: Long) = Pixels(1, 1, intArrayOf(millis.toInt()))

    @Test
    fun aStripOfAVideoWithFewKeyFramesIsReadExactly() = kotlinx.coroutines.runBlocking {
        val times = List(6) { 1_000L + it * 2_000L }
        // A key frame every five seconds: the places at 3, 5 and 7 s get the one at 5 s.
        val exact = ArrayList<Long>()
        val shown = HashMap<Int, Pixels>()
        readStills(times, read = { at, precise ->
            if (precise) exact.add(at)
            still(if (precise) at else (at + 2_500) / 5_000 * 5_000)
        }) { i, pixels -> shown[i] = pixels }
        assertEquals(listOf(0L, 3_000L, 5_000L, 7_000L, 9_000L, 11_000L), times.indices.map { shown.getValue(it).argb[0].toLong() }, "no picture twice")
        assertEquals(listOf(3_000L, 5_000L, 7_000L, 9_000L, 11_000L), exact, "only the doubled ones are read again")

        // Key frames enough: nothing is read a second time, which takes long on a phone.
        exact.clear()
        readStills(times, read = { at, precise -> if (precise) exact.add(at); still(at / 1_000 * 1_000) }) { _, _ -> }
        assertEquals(emptyList(), exact)

        // One picture, for the editor's other panels, is the one at its time.
        readStills(listOf(4_200L), read = { at, precise -> if (precise) still(at) else null }) { _, pixels -> assertEquals(4_200, pixels.argb[0]) }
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
        assertTrue(window.shows("Keep the app open until it is done."))
        runBlocking { source.favorite(listOf(item), on = true) }
        window.settle()
        assertNull(model.video, "a change in the library starts no second player")
        window.click("save-stop")
        window.settle()
        assertFalse(editor.saving)
        assertFalse(editor.saveFailed, "to stop is no failure")
        assertEquals(count, model.media.size)
        assertEquals(3000, editor.edit.clip.to, "what was changed is still there")

        // Where the library keeps at it by itself, the page says so.
        step = CompletableDeferred()
        source.savesVideosInBackground = true
        window.click("edit-save")
        window.renderFrame()
        assertTrue(window.shows("It goes on when you leave the app."))
        assertFalse(window.shows("Keep the app open until it is done."))
        step.complete(Unit)
        window.settle()
        assertNull(model.editor)
        val copy = model.viewing!!
        assertTrue(copy.video && copy.id != item.id)
        assertEquals(6000, copy.durationMillis)
        assertEquals(Clip(to = 3000, speed = 0.5f), source.savedVideos[copy.id]!!.clip)
    }

    @Test
    fun aVideoIsDrawnAndWrittenOnAndPlaysUnderIt() {
        val (window, model, editor) = openEditor()
        window.click("edit-tab-draw")
        window.settle()
        assertTrue(window.has("brush-Pen") && window.has("brush-Marker") && window.has("brush-Eraser"))
        assertFalse(window.has("brush-Mosaic"), "a mosaic is of the pixels under it, and those change")
        // The picture is in the middle of its stage.
        val stage = window.boundsOf("draw-layer")
        window.drag(stage.center.x - 60f, stage.center.y, stage.center.x + 60f, stage.center.y)
        window.settle()
        assertEquals(1, editor.edit.strokes.size)
        assertTrue(editor.strokesOver.isEmpty(), "the still has it")

        window.click("edit-tab-text")
        window.settle()
        window.click("label-text")
        for (letter in "Hi") window.window.textInput(letter.toString())
        window.settle()
        assertEquals("Hi", editor.edit.labels.single().text)

        // The player's picture lies over the still: the marks lie over the player's.
        window.click("edit-tab-trim")
        window.settle()
        assertEquals(editor.edit.strokes, editor.strokesOver)
        assertTrue(window.has("edit-video"))
        editor.film!!.video.toggle()
        window.advance(500)
        assertTrue(editor.film!!.video.playing)
        // Painted after the player's picture, which is drawn in place: the stroke is seen on it.
        val shot = org.jetbrains.skia.Bitmap.makeFromImage(org.jetbrains.skia.Image.makeFromEncoded(window.renderPng()))
        // Beside the word, which lies over the stroke's middle.
        val drawn = shot.getColor(stage.center.x.roundToInt() - 50, stage.center.y.roundToInt())
        assertEquals(editor.ink and 0xFFFFFF, drawn and 0xFFFFFF, "the stroke's colour on the playing video")
        assertEquals(0xFFFFFF, shot.getColor(stage.center.x.roundToInt(), stage.center.y.roundToInt()) and 0xFFFFFF, "and the word's over it")
        editor.film!!.video.toggle()

        window.click("edit-undo")
        window.settle()
        assertTrue(editor.edit.labels.isEmpty(), "words are a step to take back like the others")
        window.click("edit-save")
        window.settle()
        val saved = source.savedVideos[model.viewing!!.id]!!
        assertEquals(1, saved.strokes.size)
    }

    @Test
    fun whatIsDrawnOnAVideoIsOnePictureToLayOverAllOfIts() {
        val grey = 0xFF808080.toInt()
        val red = 0xFFFF0000.toInt()
        val across = Stroke(Brush.Pen, red, 0.05f, floatArrayOf(0.1f, 0.5f, 0.9f, 0.5f))
        val marker = Stroke(Brush.Marker, 0xFF00FF00.toInt(), 0.1f, floatArrayOf(0.5f, 0.1f, 0.5f, 0.9f))
        val label = Label("Hi", color = 0xFF0000FF.toInt(), x = 0.25f, y = 0.25f, size = 0.1f)
        assertNull(PhotoEdit(filter = PhotoFilter.Mono, clip = Clip(to = 2000)).markLayer(64, 36, ::block))

        for (crop in listOf(CropBox(), CropBox(0f, 0f, 0.75f, 0.75f))) {
            val edit = PhotoEdit(strokes = listOf(across, marker), labels = listOf(label), crop = crop, tilt = 5f)
            val (w, h) = edit.videoSize(320, 180)
            val layer = edit.markLayer(w, h, ::block)!!
            assertEquals(w to h, layer.width to layer.height)
            assertEquals(0, layer[w - 1, h - 1] ushr 24, "clear where nothing is")
            // Laid over a picture, it is what the same edit makes of a photo.
            val whole = Pixels(320, 180, IntArray(320 * 180) { grey })
            val photo = edit.apply(whole, written = edit.written(320, 180, ::block))
            var differing = 0
            var inked = 0
            for (y in 0 until h) for (x in 0 until w) {
                val over = layer[x, y]
                val share = over ushr 24
                if (share != 0) inked++
                fun channel(shift: Int) = ((over shr shift and 0xFF) * share + 0x80 * (255 - share) + 127) / 255
                // The photo's part may be a pixel larger or smaller than the video's even sides.
                val there = photo[minOf(photo.width - 1, x * photo.width / w), minOf(photo.height - 1, y * photo.height / h)]
                if (listOf(16, 8, 0).any { abs(channel(it) - (there shr it and 0xFF)) > 2 }) differing++
            }
            assertTrue(inked > w * h / 20, "$inked pixels with ink")
            // Only along the marks' edges, where a pixel's share is another by the rounding of the sizes.
            assertTrue(differing < inked / 8, "$differing of $inked pixels differ from the photo's with $crop")
        }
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
