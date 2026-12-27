package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.Adjustment
import dev.kpui.examples.apps.gallery.Brush
import dev.kpui.examples.apps.gallery.Corner
import dev.kpui.examples.apps.gallery.CropBox
import dev.kpui.examples.apps.gallery.EditTool
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.INKS
import dev.kpui.examples.apps.gallery.Label
import dev.kpui.examples.apps.gallery.LabelLook
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.PhotoEdit
import dev.kpui.examples.apps.gallery.PhotoEditor
import dev.kpui.examples.apps.gallery.PhotoFilter
import dev.kpui.examples.apps.gallery.Pixels
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.Stroke
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/** The photo editor's strokes, words and stickers. */
class PhotoMarksTest {
    private val red = 0xFFFF0000.toInt()
    private val grey = 0xFF808080.toInt()
    private val black = 0xFF000000.toInt()

    private fun flat(w: Int, h: Int, color: Int = grey) = Pixels(w, h, IntArray(w * h) { color })

    // A word is a block of its ink half as wide as high for every letter.
    private fun block(look: LabelLook, line: Int): Pixels {
        val lines = look.text.split('\n')
        val w = maxOf(1, lines.maxOf { it.length } * line / 2)
        return flat(w, line * lines.size, look.ink)
    }

    private fun skia(p: Pixels): Image {
        val bytes = ByteBuffer.allocate(p.argb.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asIntBuffer().put(p.argb)
        val info = ImageInfo(p.width, p.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
        return Image(p.width, p.height, org.jetbrains.skia.Image.makeRaster(info, bytes.array(), p.width * 4))
    }

    private var host: HeadlessWindow? = null

    @AfterTest
    fun close() {
        host?.dispose()
        Kpui.images.clear()
    }

    private fun openEditor(): Triple<HeadlessWindow, GalleryModel, SampleMedia> {
        val source = SampleMedia(
            picture = { _, w, h -> skia(flat(w, h)) },
            toImage = ::skia,
            writer = ::block,
        )
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }, source, SampleDates(), EmptyCoroutineContext)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { GalleryView(model) }
        host = window
        model.resume()
        window.advance(0)
        model.open(model.media.first { !it.video && it.width > it.height })
        window.advance(0)
        window.click("viewer-edit")
        window.advance(0)
        window.advance(0)
        return Triple(window, model, source)
    }

    // Where the photo is on its stage: in the middle, with room for the crop's handles around it.
    private fun photo(window: HeadlessWindow, editor: PhotoEditor): Rect {
        val stage = window.boundsOf(if (editor.tool == EditTool.Draw) "draw-layer" else "label-layer")
        val scale = minOf((stage.width - 44f) / editor.previewWidth, (stage.height - 44f) / editor.previewHeight)
        val w = editor.previewWidth * scale
        val h = editor.previewHeight * scale
        return Rect(stage.center.x - w / 2f, stage.center.y - h / 2f, w, h)
    }

    private fun Pixels.row(y: Int): List<Int> = (0 until width).map { this[it, y] }

    @Test
    fun aStrokeCoversItsWidthInEveryPictureSize() {
        val stroke = Stroke(Brush.Pen, red, width = 0.1f, floatArrayOf(0.2f, 0.5f, 0.8f, 0.5f))
        for (size in listOf(100, 400)) {
            val out = PhotoEdit(strokes = listOf(stroke)).apply(flat(size, size / 2))
            val across = (0 until out.height).count { out[size / 2, it] == red }
            assertEquals(size / 10f, across.toFloat(), 1f, "as wide at $size")
            assertEquals(grey, out[size / 20, size / 4], "not before its start")
            assertEquals(red, out[size * 17 / 100, size / 4], "round at its end")
        }
        val source = flat(40, 20)
        PhotoEdit(strokes = listOf(stroke)).apply(source)
        assertTrue(source.argb.all { it == grey }, "the picture itself is left alone")
    }

    @Test
    fun aMarkerLetsThePictureThroughOnceWhereItCrossesItself() {
        val zigzag = Stroke(Brush.Marker, red, 0.1f, floatArrayOf(0.1f, 0.5f, 0.9f, 0.5f, 0.1f, 0.5f))
        val out = PhotoEdit(strokes = listOf(zigzag)).apply(flat(100, 100))
        val c = out[50, 50]
        assertEquals(0x80 + (0xFF - 0x80) * 0.4f, (c shr 16 and 0xFF).toFloat(), 1.5f)
        assertEquals(0x80 * 0.6f, (c and 0xFF).toFloat(), 1.5f)
    }

    @Test
    fun aMosaicLeavesNothingToRead() {
        // Black and white columns, as a line of text is close up.
        val source = Pixels(480, 480, IntArray(480 * 480) { if (it % 480 % 10 < 5) black else -1 })
        val out = PhotoEdit(strokes = listOf(Stroke(Brush.Mosaic, red, 0.2f, floatArrayOf(0.3f, 0.5f, 0.7f, 0.5f)))).apply(source)
        val inside = (160 until 320).map { out[it, 240] and 0xFF }
        assertTrue(inside.max() - inside.min() < 12, "all of it the mean: ${inside.distinct()}")
        assertEquals(source.row(20), out.row(20), "and nothing beside it")
    }

    @Test
    fun marksTurnMirrorAndLeanWithThePicture() {
        // A spot under a stroke stays under it whatever is done to the picture.
        val source = Pixels(120, 80, IntArray(120 * 80) { i -> if (abs(i % 120 - 90) < 8 && abs(i / 120 - 20) < 8) red else grey })
        val blue = 0xFF0000FF.toInt()
        val stroke = Stroke(Brush.Pen, blue, 0.05f, floatArrayOf(90.5f / 120, 20.5f / 80))
        val label = Label("a", blue, x = 90.5f / 120, y = 20.5f / 80, size = 0.05f)
        val written = mapOf(LabelLook("a", blue, false) to flat(10, 10, blue))
        val edits = listOf(
            PhotoEdit(), PhotoEdit().turned(), PhotoEdit().flipped(), PhotoEdit().turned().flipped().turned(),
            PhotoEdit().tilted(12f), PhotoEdit().turned().tilted(-20f), PhotoEdit(crop = CropBox(0.4f, 0f, 1f, 0.7f)),
        )
        for ((n, edit) in edits.withIndex()) {
            // Drawn before the picture was turned, as a person does it.
            var with = PhotoEdit(crop = if (n == 6) edit.crop else CropBox(), strokes = listOf(stroke), labels = listOf(label))
            when (n) {
                1 -> with = with.turned()
                2 -> with = with.flipped()
                3 -> with = with.turned().flipped().turned()
                4 -> with = with.tilted(12f)
                5 -> with = with.turned().tilted(-20f)
            }
            for (marked in listOf(with.copy(labels = emptyList()), with.copy(strokes = emptyList()))) {
                val plain = edit.apply(source)
                val out = marked.apply(source, written = written)
                val at = out.argb.indices.filter { out.argb[it] == blue }
                assertTrue(at.isNotEmpty(), "$n is there")
                assertTrue(at.all { plain.argb[it] == red }, "$n sits on its spot")
            }
        }
    }

    @Test
    fun aFilterLeavesTheMarksTheirColour() {
        val edit = PhotoEdit(filter = PhotoFilter.Mono, strokes = listOf(Stroke(Brush.Pen, red, 0.4f, floatArrayOf(0.5f, 0.5f))))
            .with(Adjustment.Brightness, -0.5f)
        assertEquals(red, edit.apply(flat(20, 20))[10, 10])
        assertFalse(edit.isNone)
    }

    @Test
    fun aFingerDrawsOneStepAndTheEraserTakesItWhole() {
        val (window, model, _) = openEditor()
        val editor = assertNotNull(model.editor)
        window.click("edit-tab-draw")
        window.advance(0)
        val photo = photo(window, editor)
        fun across(y: Float) = window.drag(photo.x + 20f, photo.y + photo.height * y, photo.x + photo.width - 20f, photo.y + photo.height * y)
        across(0.3f)
        window.advance(0)
        assertEquals(1, editor.edit.strokes.size)
        val points = editor.edit.strokes.single().points
        assertEquals(20f / photo.width, points[0], 0.01f)
        assertEquals(0.3f, points[1], 0.01f)
        assertEquals(1f - 20f / photo.width, points[points.size - 2], 0.01f)
        across(0.7f)
        window.click(photo.center.x, photo.center.y)
        window.advance(0)
        assertEquals(3, editor.edit.strokes.size, "a tap is a dot")
        window.click("brush-Eraser")
        window.advance(0)
        window.drag(photo.x + 60f, photo.y + photo.height * 0.2f, photo.x + 60f, photo.y + photo.height * 0.8f)
        window.advance(0)
        assertEquals(1, editor.edit.strokes.size, "both lines, not the dot")
        editor.undo()
        assertEquals(3, editor.edit.strokes.size, "in one step")
        repeat(3) { editor.undo() }
        assertEquals(PhotoEdit(), editor.edit)
    }

    /** Drawn on a leaning part of a turned photo, the stroke is where the finger was, also in the copy. */
    @Test
    fun aStrokeIsWhereTheFingerWas() {
        val (window, model, source) = openEditor()
        val editor = model.editor!!
        editor.turn()
        editor.straighten(15f)
        editor.dragCorner(Corner.TopLeft, editor.edit.crop, 0.3f, 0.2f, last = true)
        editor.show(EditTool.Draw)
        window.advance(0)
        editor.ink = INKS[7]
        editor.thickness = 1f
        editor.drawFrom(0.25f, 0.75f)
        editor.endDrawing()
        val there = editor.edit.strokes.single().points
        val seen = editor.inPreview(there[0], there[1])
        assertEquals(0.25f, seen.x, 0.001f)
        assertEquals(0.75f, seen.y, 0.001f)
        editor.save()
        window.advance(0)
        val copy = source.saved.values.single()
        assertEquals(INKS[7], copy[copy.width / 4, copy.height * 3 / 4])
        assertTrue(copy[copy.width * 3 / 4, copy.height / 4] != INKS[7])
    }

    @Test
    fun wordsAreTypedMovedPulledAndRemoved() {
        val (window, model, source) = openEditor()
        val editor = model.editor!!
        window.click("edit-tab-text")
        window.advance(0)
        window.click("label-text")
        for (letter in "Hey") window.window.textInput(letter.toString())
        window.advance(0)
        assertEquals("Hey", editor.edit.labels.single().text)
        editor.undo()
        assertEquals(PhotoEdit(), editor.edit, "typed in one go, one step")
        editor.redo()
        window.advance(0)
        editor.select(0)
        window.advance(0)
        val photo = photo(window, editor)
        window.drag(photo.center.x, photo.center.y, photo.center.x + photo.width / 4, photo.center.y)
        window.advance(0)
        val moved = editor.edit.labels.single()
        assertEquals(0.75f, moved.x, 0.01f)
        assertEquals(0.5f, moved.y, 0.01f)
        // Pulled straight away from its middle it grows and stays upright.
        val box = editor.labelBox(0, photo.width, photo.height)!!
        val x = photo.x + box.corner.x
        val y = photo.y + box.corner.y
        window.drag(x, y, x + (box.corner.x - box.x) / 2, y + (box.corner.y - box.y) / 2)
        window.advance(0)
        val pulled = editor.edit.labels.single()
        assertEquals(moved.size * 1.5f, pulled.size, 0.004f)
        assertEquals(0f, pulled.angle, 0.01f)
        window.click("ink-2")
        window.advance(0)
        assertEquals(INKS[2], editor.edit.labels.single().color)
        editor.save()
        window.advance(0)
        val copy = source.saved.values.single()
        assertEquals(INKS[2], copy[copy.width * 3 / 4, copy.height / 2])
    }

    @Test
    fun aStickerIsAddedSelectedAndTakenAway() {
        val (window, model, _) = openEditor()
        val editor = model.editor!!
        window.click("edit-tab-text")
        window.advance(0)
        window.click("sticker-\uD83D\uDE02")
        window.advance(0)
        assertEquals("\uD83D\uDE02", editor.selectedLabel?.text)
        val photo = photo(window, editor)
        window.click(photo.x + 4f, photo.y + 4f)
        window.advance(0)
        assertNull(editor.selectedLabel, "a tap beside it lets go")
        window.click(photo.center.x, photo.center.y)
        window.advance(0)
        assertEquals(0, editor.selected)
        window.click("label-remove")
        window.advance(0)
        assertTrue(editor.edit.labels.isEmpty())
        assertTrue(editor.edit.isNone)
    }

    /** With nothing to draw letters, the panel would offer what it cannot do. */
    @Test
    fun withoutFontsThereAreNoWords() {
        val source = SampleMedia(toImage = ::skia)
        assertFalse(PhotoEditor(MediaItem(1, 0, 40, 30), source, EmptyCoroutineContext).canWrite)
    }
}
