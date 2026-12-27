package dev.kpui

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScenePartsTest {
    /** Notes every operation that draws, with the clips it is drawn in. */
    private class Notes : SceneVisitor {
        val drawn = ArrayList<String>()
        private val clips = ArrayList<String>()
        private var layers = 0

        private fun note(what: String) { drawn.add("$what in $clips") }

        override fun quad(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            fill: Fill?,
            borderTop: Float, borderRight: Float, borderBottom: Float, borderLeft: Float,
            borderColor: Color,
        ) = note("quad $x $y $width $height $fill")
        override fun shadow(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            shadow: BoxShadow,
        ) = note("shadow $x $y $width $height $shadow")
        override fun text(layout: TextLayout, x: Float, y: Float) = note("text $x $y")
        override fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color) = note("glyphs ${run.text} $x $y")
        override fun picture(
            image: Image,
            x: Float, y: Float, width: Float, height: Float,
            sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        ) = note("picture $x $y")
        override fun vector(
            path: Path,
            x: Float, y: Float, scaleX: Float, scaleY: Float,
            fill: Color, stroke: Color, strokeWidth: Float,
        ) = note("vector $x $y ${path.verbCount}")
        override fun pushClip(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        ) { clips.add("$x $y $width $height $topLeft") }
        override fun popClip() { clips.removeAt(clips.lastIndex) }
        override fun pushLayer(opacity: Float) { note("layer $opacity"); layers++ }
        override fun popLayer() { note("end of layer"); layers-- }
        override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) = note("triangles $x $y ${xy[0]}")

        fun done(): List<String> {
            assertTrue(clips.isEmpty(), "every clip is closed")
            assertEquals(0, layers, "every layer is closed")
            return drawn
        }
    }

    /** Draws frames as a renderer with kept pictures does: a part only when its edition changed. */
    private class Kept {
        val parts = SceneParts()
        var recorded = 0
        private var frontEdition = -1
        private var backEdition = -1
        private var front = emptyList<String>()
        private var back = emptyList<String>()
        private var time = 1_000_000_000L

        fun draw(scene: Scene, millis: Long = 40): List<String> {
            time += millis * 1_000_000L
            parts.update(scene, time)
            if (parts.frontEdition != frontEdition) {
                frontEdition = parts.frontEdition
                front = Notes().also { parts.replayFront(scene, it) }.done()
                if (parts.front > 0) recorded++
            }
            if (parts.backEdition != backEdition) {
                backEdition = parts.backEdition
                back = Notes().also { parts.replayBack(scene, it) }.done()
                if (parts.back > 0) recorded++
            }
            return front + Notes().also { parts.replayMiddle(scene, it) }.done() + back
        }
    }

    private fun whole(scene: Scene) = Notes().also { scene.replay(it) }.done()

    private fun Scene.boxes(count: Int, y: Float, color: Color = Color.White) {
        for (i in 0 until count) quad(Rect(i * 10f, y, 8f, 8f), Corners.Zero, color)
    }

    /** A page with something that moves between what is painted before it and after it. */
    private fun page(moving: Float, header: Color = Color.White, clipTop: Float = 0f): Scene = Scene().apply {
        boxes(40, 0f, header)
        pushClip(Rect(0f, clipTop, 400f, 400f), Corners.Zero)
        boxes(3, 20f)
        quad(Rect(moving, 50f, 10f, 10f), Corners.Zero, Color.Black)
        boxes(30, 100f)
        popClip()
        boxes(5, 500f)
    }

    @Test
    fun whatStandsStillAroundWhatMovesIsKept() {
        val kept = Kept()
        for (i in 0 until 20) {
            val scene = page(i.toFloat())
            assertEquals(whole(scene), kept.draw(scene), "frame $i")
        }
        // The header, the clip and the boxes in it; then the boxes after it, the clip's end and the footer.
        assertEquals(44, kept.parts.front)
        assertEquals(36, kept.parts.back)
        assertEquals(2, kept.recorded, "each part was recorded once")
    }

    @Test
    fun aChangeOfAPartIsDrawnInTheFrameItComesIn() {
        val kept = Kept()
        for (i in 0 until 40) {
            val scene = page(i.toFloat(), if (i < 20) Color.White else Color.Black)
            assertEquals(whole(scene), kept.draw(scene), "frame $i")
        }
        assertEquals(44, kept.parts.front, "the new header is kept in its turn")
        assertEquals(3, kept.recorded, "what is after it stayed")
    }

    @Test
    fun theBackIsDrawnInTheClipsOpenBeforeIt() {
        // The clip opens in the middle and moves: the boxes in it are the same, what shows is not.
        val kept = Kept()
        for (i in 0 until 20) {
            val scene = Scene().apply {
                quad(Rect(i.toFloat(), 0f, 10f, 10f), Corners.Zero, Color.Black)
                pushClip(Rect(0f, i / 5f, 100f, 100f), Corners.Zero)
                boxes(40, 20f)
                popClip()
            }
            assertEquals(whole(scene), kept.draw(scene), "frame $i")
        }
    }

    @Test
    fun aLayerIsNeverCutInTwo() {
        val kept = Kept()
        for (i in 0 until 20) {
            val scene = Scene().apply {
                boxes(30, 0f)
                pushLayer(0.5f)
                boxes(30, 10f)
                quad(Rect(i.toFloat(), 0f, 10f, 10f), Corners.Zero, Color.Black)
                boxes(30, 20f)
                popLayer()
                boxes(30, 30f)
            }
            assertEquals(whole(scene), kept.draw(scene), "frame $i")
        }
        assertEquals(30, kept.parts.front)
        assertEquals(30, kept.parts.back)
    }

    @Test
    fun triangleArraysFilledAgainAreNotTakenForTheSame() {
        val kept = Kept()
        val xy = FloatArray(6)
        val colors = IntArray(3)
        for (i in 0 until 20) {
            xy[0] = i.toFloat()
            val scene = Scene().apply {
                boxes(30, 0f)
                triangles(xy, colors, 1, 0f, 0f)
                boxes(30, 10f)
            }
            assertEquals(whole(scene), kept.draw(scene), "frame $i")
        }
        assertEquals(30, kept.parts.front)
        assertEquals(30, kept.parts.back)
    }

    @Test
    fun triangleArraysWithAnEditionAreTheSameWhileItIs() {
        val kept = Kept()
        val xy = FloatArray(6)
        val colors = IntArray(3)
        for (i in 0 until 40) {
            val edition = 1 + i / 20
            xy[0] = edition.toFloat()
            val scene = Scene().apply {
                boxes(30, 0f)
                trianglesWithin(xy, colors, 1, 0f, 0f, 0f, 0f, 1f, 1f, edition = edition)
                quad(Rect(i.toFloat(), 0f, 10f, 10f), Corners.Zero, Color.Black)
                boxes(30, 10f)
            }
            assertEquals(whole(scene), kept.draw(scene), "frame $i")
            if (i == 19) assertEquals(31, kept.parts.front, "the triangles too")
        }
    }

    @Test
    fun aPathChangedInPlaceIsDrawnAnew() {
        val kept = Kept()
        val path = Path().moveTo(0f, 0f).lineTo(1f, 1f)
        for (i in 0 until 20) {
            if (i == 10) path.lineTo(2f, 0f)
            val scene = Scene().apply {
                vector(path, 0f, 0f, 1f, 1f, Color.White, null, 1f)
                boxes(30, 0f)
                quad(Rect(i.toFloat(), 0f, 10f, 10f), Corners.Zero, Color.Black)
            }
            assertEquals(whole(scene), kept.draw(scene), "frame $i")
        }
    }

    @Test
    fun aColourFilterMadeAnewWithTheSameNumbersIsTheSame() {
        val image = Image(4, 4, "pixels")
        fun recordings(filter: (Int) -> ColorMatrix): Int {
            val kept = Kept()
            for (i in 0 until 20) {
                val scene = Scene().apply {
                    picture(image, Rect(0f, 40f, 8f, 8f), Rect(0f, 0f, 4f, 4f), Corners.Zero, filter(i))
                    boxes(30, 0f)
                    quad(Rect(i.toFloat(), 0f, 10f, 10f), Corners.Zero, Color.Black)
                }
                assertEquals(whole(scene), kept.draw(scene), "frame $i")
            }
            return kept.recorded
        }
        assertEquals(1, recordings { ColorMatrix.brightness(0.2f) })
        assertEquals(0, recordings { ColorMatrix.brightness(0.01f * (it + 1)) }, "a slider being moved")
    }

    @Test
    fun nothingIsKeptForFramesFarApartOrWhenEverythingMoves() {
        val slow = Kept()
        for (i in 0 until 10) slow.draw(page(i.toFloat()), millis = 500)
        assertEquals(0, slow.recorded, "a blinking caret needs no pictures")

        val scrolling = Kept()
        for (i in 0 until 10) scrolling.draw(Scene().apply { boxes(80, i.toFloat()) })
        assertEquals(0, scrolling.recorded)
    }

    @Test
    fun whatStandsStillAgainIsTakenIn() {
        val kept = Kept()
        // Everything moves for a while beside the thing that always does, then only that one.
        for (i in 0 until 10) kept.draw(page(i.toFloat(), Color(0xFF000000.toInt() + i)))
        assertEquals(0, kept.parts.front)
        for (i in 10 until 130) kept.draw(page(i.toFloat()))
        assertEquals(44, kept.parts.front)
    }

    @Test
    fun aRandomPageLooksTheSameWithItsPartsKept() {
        for (seed in 0 until 200) {
            val random = Random(seed)
            val kept = Kept()
            // Operations as recipes; each frame some of them get another number.
            val kinds = IntArray(120) { random.nextInt(8) }
            val values = FloatArray(120) { random.nextInt(4).toFloat() }
            val from = random.nextInt(120)
            val to = from + 1 + random.nextInt(20)
            val path = Path().moveTo(0f, 0f).lineTo(1f, 1f)
            for (frame in 0 until 70) {
                for (i in from until minOf(to, 120)) values[i] = random.nextInt(50).toFloat()
                if (random.nextInt(25) == 0) values[random.nextInt(120)] = random.nextInt(50).toFloat()
                if (random.nextInt(40) == 0) kinds[random.nextInt(120)] = random.nextInt(8)
                if (random.nextInt(40) == 0) path.lineTo(1f, 2f)
                val scene = Scene()
                val open = ArrayList<Int>()
                for (i in 0 until 120) {
                    val v = values[i]
                    when (kinds[i]) {
                        0, 1, 2 -> scene.quad(Rect(v, i.toFloat(), 1f, 1f), Corners.Zero, Color.White)
                        3 -> scene.vector(path, v, 0f, 1f, 1f, Color.White, null, 1f)
                        4 -> { scene.pushClip(Rect(v, 0f, 9f, 9f), Corners.Zero); open.add(0) }
                        5 -> { scene.pushLayer(0.5f); open.add(1) }
                        else -> if (open.isNotEmpty()) { if (open.removeAt(open.lastIndex) == 0) scene.popClip() else scene.popLayer() }
                    }
                }
                while (open.isNotEmpty()) if (open.removeAt(open.lastIndex) == 0) scene.popClip() else scene.popLayer()
                val expected = whole(scene)
                assertEquals(expected, kept.draw(scene, if (random.nextInt(30) == 0) 400 else 40), "seed $seed, frame $frame")
            }
        }
    }
}
