package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.gallery.Brush
import dev.kpui.examples.apps.gallery.CropBox
import dev.kpui.examples.apps.gallery.EditTool
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView
import dev.kpui.examples.apps.gallery.PhotoEdit
import dev.kpui.examples.apps.gallery.PhotoEditor
import dev.kpui.examples.apps.gallery.Pixels
import dev.kpui.examples.apps.gallery.SampleMedia
import dev.kpui.examples.apps.gallery.Stroke
import dev.kpui.examples.apps.gallery.holeOf
import dev.kpui.examples.apps.gallery.removal
import dev.kpui.examples.apps.gallery.shrunk
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

/** Taking things out of a photo (G9): the filling itself, and the editor's "Remove". */
class PhotoRemovalTest {
    // A sky that gets lighter downwards, over a field with a grain; a red ball at [ball], in fractions.
    private fun landscape(w: Int, h: Int, ball: Pair<Float, Float>? = null, radius: Float = 0.08f) = Pixels(w, h, IntArray(w * h) { i ->
        val x = (i % w + 0.5f) / w
        val y = (i / w + 0.5f) / h
        val dx = x - (ball?.first ?: -9f)
        val dy = (y - (ball?.second ?: -9f)) * h / w
        when {
            dx * dx + dy * dy < radius * radius -> 0xFFD02020.toInt()
            y < 0.5f -> colour(90 + (y * 120).toInt(), 140 + (y * 100).toInt(), 220)
            // Every 16th of the width the same again, as a field's furrows.
            else -> (sin(x * 2 * PI * 16) * 25).toInt().let { colour(70 + it, 120 + it, 50) }
        }
    })

    private fun colour(r: Int, g: Int, b: Int) = 0xFF000000.toInt() or (r shl 16) or (g shl 8) or b

    private fun dot(x: Float, y: Float, width: Float) = Stroke(Brush.Marker, 0, width, floatArrayOf(x, y))

    private fun apart(a: Int, b: Int) = listOf(0, 8, 16).maxOf { abs((a shr it and 0xFF) - (b shr it and 0xFF)) }

    // How far [a] and [b] are apart on the mean of all their pixels, and on the worst of 25 × 25 fields.
    private fun compare(a: Pixels, b: Pixels): Pair<Float, Int> {
        assertEquals(a.width to a.height, b.width to b.height)
        var sum = 0L
        for (i in a.argb.indices) sum += apart(a.argb[i], b.argb[i])
        val sa = shrunk(a, 25)
        val sb = shrunk(b, 25)
        return sum.toFloat() / a.argb.size to sa.argb.indices.maxOf { apart(sa.argb[it], sb.argb[it]) }
    }

    @Test
    fun aBallOnTheHorizonGoesAndTheHorizonStays() = runBlocking {
        val photo = landscape(400, 300, ball = 0.5f to 0.5f)
        val hole = holeOf(listOf(dot(0.5f, 0.5f, 0.2f)), 400, 300)
        var last = 0f
        val found = assertNotNull(removal(photo, hole) { assertTrue(it >= last); last = it })
        assertEquals(1f, last)
        val out = Pixels(400, 300, photo.argb.copyOf())
        found.applyTo(out)
        val (mean, worst) = compare(out, landscape(400, 300))
        assertTrue(mean < 1.5f && worst < 25, "$mean on the mean, $worst at the worst")
        for (i in hole.indices) {
            // One pixel more than was marked, and the filling goes over into the photo within another.
            val x = i % 400
            val y = i / 400
            val near = (-2..2).any { dy -> (-2..2).any { dx -> hole.getOrElse((y + dy).coerceIn(0, 299) * 400 + (x + dx).coerceIn(0, 399)) { false } } }
            if (!near) assertEquals(photo.argb[i], out.argb[i], "the rest is not touched")
        }
        val again = Pixels(400, 300, photo.argb.copyOf())
        removal(photo, hole)!!.applyTo(again)
        assertEquals(out.argb.toList(), again.argb.toList(), "the same thing twice")
    }

    /** A finger that misses the edge by a little leaves no rim, which would shine into the filling. */
    @Test
    fun aRimThatWasNotPaintedOverGoesToo() = runBlocking {
        val photo = landscape(400, 300, ball = 0.5f to 0.5f)
        // 4 pixels short of the ball's edge on every side, or beside its middle.
        for (mark in listOf(dot(0.5f, 0.5f, 0.14f), dot(0.505f, 0.5f, 0.15f))) {
            val out = Pixels(400, 300, photo.argb.copyOf())
            assertNotNull(removal(photo, holeOf(listOf(mark), 400, 300))).applyTo(out)
            val (mean, worst) = compare(out, landscape(400, 300))
            assertTrue(mean < 1.5f && worst < 25, "$mean on the mean, $worst at the worst")
        }
        // What lies beside the thing and was not marked stays: the ball, 4 pixels below a piece of sky.
        val beside = Pixels(400, 300, photo.argb.copyOf())
        assertNotNull(removal(photo, holeOf(listOf(dot(0.5f, 0.3f, 0.12f)), 400, 300))).applyTo(beside)
        val red = 0xFFD02020.toInt()
        assertTrue(photo.argb.indices.all { photo.argb[it] != red || beside.argb[it] == red }, "the ball is whole")
    }

    /** What the preview found fits the full picture, in its own pixels. */
    @Test
    fun aLargePhotoIsFilledAsItsPreview() = runBlocking {
        val small = landscape(480, 360, ball = 0.4f to 0.55f)
        val large = landscape(1920, 1440, ball = 0.4f to 0.55f)
        val found = assertNotNull(removal(small, holeOf(listOf(dot(0.4f, 0.55f, 0.2f)), 480, 360)))
        found.applyTo(small)
        found.applyTo(large)
        val (mean, worst) = compare(shrunk(large, 480), small)
        assertTrue(mean < 1f && worst < 12, "$mean on the mean, $worst at the worst")
        val (sharp, _) = compare(large, landscape(1920, 1440))
        assertTrue(sharp < 1.5f, "and it is the field's own grain: $sharp")
    }

    @Test
    fun aHoleAtTheEdgeIsFilledAndOneWithoutSurroundingsIsNot() = runBlocking {
        val photo = landscape(200, 150, ball = 0f to 1f)
        val out = Pixels(200, 150, photo.argb.copyOf())
        assertNotNull(removal(photo, holeOf(listOf(dot(0f, 1f, 0.2f)), 200, 150))).applyTo(out)
        assertTrue(out.argb.none { apart(it, 0xFFD02020.toInt()) < 20 }, "nothing red is left in the corner")
        assertNull(removal(photo, BooleanArray(200 * 150) { true }), "all of it")
        assertNull(removal(photo, BooleanArray(200 * 150)), "nothing")
        // Photos of next to nothing, holes of every shape: an answer, and no crash.
        for ((w, h) in listOf(1 to 1, 5 to 3, 9 to 9, 40 to 3, 3 to 40, 20 to 17)) {
            val tiny = landscape(w, h)
            for (hole in listOf<(Int) -> Boolean>({ it == 0 }, { it % 2 == 0 }, { it / w == h / 2 }, { it % w == w / 2 }, { it > 0 })) {
                removal(tiny, BooleanArray(w * h, hole))?.applyTo(tiny)
            }
        }
    }

    @Test
    fun aCircleTakesInWhatIsInsideAndALineDoesNot() {
        fun circle(to: Int) = Stroke(Brush.Marker, 0, 0.02f, FloatArray(to * 2) { i ->
            val angle = i / 2 * 2 * PI / 40
            (if (i % 2 == 0) 0.5 + 0.3 * cos(angle) else 0.5 + 0.3 * sin(angle)).toFloat()
        })
        assertTrue(holeOf(listOf(circle(40)), 100, 100)[50 * 100 + 50])
        assertFalse(holeOf(listOf(circle(40)), 100, 100)[5 * 100 + 5])
        assertTrue(holeOf(listOf(circle(37)), 100, 100)[50 * 100 + 50], "one that is not quite closed")
        assertFalse(holeOf(listOf(circle(21)), 100, 100)[50 * 100 + 50], "half of one is a line")
        assertTrue(holeOf(listOf(circle(21)), 100, 100)[50 * 100 + 80])
    }

    /** Marked on a photo that was turned, mirrored, straightened and cut, it is taken out where it is seen. */
    @Test
    fun aThingGoesWhereItIsSeenHoweverThePhotoLies() = runBlocking {
        val photo = landscape(300, 200, ball = 0.3f to 0.7f, radius = 0.05f)
        for (turns in 0..3) for (mirrored in listOf(false, true)) {
            val edit = PhotoEdit(quarterTurns = turns, mirrored = mirrored, crop = CropBox(0.1f, 0.1f, 1f, 0.95f))
            // Where the ball is on the turned photo.
            var at = 0.3f to 0.7f
            repeat(turns) { at = 1f - at.second to at.first }
            if (mirrored) at = 1f - at.first to at.second
            val hole = holeOf(listOf(edit.onFile(dot(at.first, at.second, 0.14f))), 300, 200)
            val found = assertNotNull(removal(photo, hole))
            val out = edit.copy(removed = listOf(found)).apply(photo)
            assertTrue(out.argb.none { apart(it, 0xFFD02020.toInt()) < 20 }, "$turns turns, mirrored $mirrored")
            assertTrue(photo.argb.any { it == 0xFFD02020.toInt() }, "the photo itself stays")
        }
    }

    private fun openEditor(): Pair<HeadlessWindow, GalleryModel> {
        val source = SampleMedia(toImage = { p -> skia(p) }, pixelSide = 200)
        lateinit var window: HeadlessWindow
        val model = GalleryModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, source, SampleDates(), EmptyCoroutineContext, SettingsStore.inMemory())
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { GalleryView(model) }
        window.answerRequests = { r -> if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback }
        model.resume()
        window.advance(0)
        window.click("media-${model.media.first { !it.video && it.width > it.height }.id}")
        window.advance(0)
        window.click("viewer-edit")
        repeat(2) { window.advance(0) }
        window.click("edit-tab-remove")
        window.advance(0)
        return window to model
    }

    private fun skia(p: Pixels): Image {
        val bytes = java.nio.ByteBuffer.allocate(p.argb.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (c in p.argb) bytes.putInt(c)
        val info = org.jetbrains.skia.ImageInfo(p.width, p.height, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL)
        return Image(p.width, p.height, org.jetbrains.skia.Image.makeRaster(info, bytes.array(), p.width * 4))
    }

    private fun HeadlessWindow.paint(fromX: Float, toX: Float, y: Float) {
        // The photo fills the stage's width but for the room of the crop's handles.
        val stage = boundsOf("draw-layer")
        val wide = stage.width - 44f
        val high = wide * 3 / 4
        val at = Rect(stage.x + (stage.width - wide) / 2, stage.y + (stage.height - high) / 2, wide, high)
        window.mouseDown(at.x + at.width * fromX, at.y + at.height * y)
        for (i in 1..8) window.mouseMove(at.x + at.width * (fromX + (toX - fromX) * i / 8), at.y + at.height * y)
        window.mouseUp(at.x + at.width * toX, at.y + at.height * y)
        advance(0)
    }

    private fun HeadlessWindow.finish(editor: PhotoEditor) {
        var turns = 0
        while (editor.removing) {
            advance(0)
            assertTrue(turns++ < 1000, "it ends")
        }
        advance(0)
    }

    @Test
    fun whatIsMarkedIsTakenOutAsOneStep() {
        val (window, model) = openEditor()
        val editor = model.editor!!
        val before = model.media.size
        assertEquals(EditTool.Remove, editor.tool)
        window.click("remove-go")
        assertFalse(editor.removing, "nothing marked yet")
        window.paint(0.4f, 0.6f, 0.75f)
        window.paint(0.4f, 0.6f, 0.8f)
        assertEquals(2, editor.marked.size)
        assertTrue(editor.edit.isNone, "marking changes nothing")
        assertTrue(editor.canUndo)
        window.click("edit-undo")
        window.advance(0)
        assertEquals(1, editor.marked.size, "undo takes a mark first")
        window.click("remove-clear")
        window.advance(0)
        assertTrue(editor.marked.isEmpty())
        window.paint(0.4f, 0.6f, 0.75f)
        window.click("remove-go")
        window.finish(editor)
        assertEquals(1, editor.edit.removed.size)
        assertTrue(editor.marked.isEmpty() && editor.strokesOver.isEmpty(), "and no mark is left over it")
        editor.turn()
        window.click("edit-save")
        window.advance(0)
        assertEquals(before + 1, model.media.size, "saved as a copy")
    }

    @Test
    fun itCanBeStoppedAndUndone() {
        val (window, model) = openEditor()
        val editor = model.editor!!
        window.paint(0.4f, 0.6f, 0.75f)
        editor.remove()
        editor.undo()
        window.finish(editor)
        assertTrue(editor.edit.isNone, "stopped")
        assertEquals(1, editor.marked.size, "what was marked still is")
        editor.remove()
        window.finish(editor)
        assertFalse(editor.edit.isNone)
        editor.undo()
        window.advance(0)
        assertTrue(editor.edit.isNone)
        editor.redo()
        assertEquals(1, editor.edit.removed.size)
        // Leaving the panel forgets what is only marked.
        window.paint(0.4f, 0.6f, 0.3f)
        window.click("edit-tab-crop")
        window.advance(0)
        assertTrue(editor.marked.isEmpty())
    }
}
