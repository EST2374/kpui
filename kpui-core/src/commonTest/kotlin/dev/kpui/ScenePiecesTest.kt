package dev.kpui

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScenePiecesTest {
    /** One operation as it is drawn: what, where, and the clips and layers around it, the innermost last. */
    private class Drawn(val what: String, val x: Float, val y: Float, val around: List<Drawn>) {
        fun moved(dx: Float, dy: Float, outside: List<Drawn>): Drawn =
            Drawn(what, x + dx, y + dy, outside + around.map { it.moved(dx, dy, emptyList()) })

        fun isLike(other: Drawn): Boolean = what == other.what && abs(x - other.x) < 0.01f && abs(y - other.y) < 0.01f &&
            around.size == other.around.size && around.indices.all { around[it].isLike(other.around[it]) }

        override fun toString() = "$what at $x $y in $around"
    }

    private class Notes : SceneVisitor {
        val drawn = ArrayList<Drawn>()
        val around = ArrayList<Drawn>()

        private fun note(what: String, x: Float, y: Float) { drawn.add(Drawn(what, x, y, around.toList())) }

        override fun quad(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            fill: Fill?,
            borderTop: Float, borderRight: Float, borderBottom: Float, borderLeft: Float,
            borderColor: Color,
        ) = note("quad $width $fill", x, y)
        override fun shadow(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            shadow: BoxShadow,
        ) = note("shadow $width", x, y)
        override fun text(layout: TextLayout, x: Float, y: Float) = note("text", x, y)
        override fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color) = note("glyphs", x, y)
        override fun picture(
            image: Image,
            x: Float, y: Float, width: Float, height: Float,
            sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        ) = note("picture", x, y)
        override fun vector(
            path: Path,
            x: Float, y: Float, scaleX: Float, scaleY: Float,
            fill: Color, stroke: Color, strokeWidth: Float,
        ) = note("vector ${path.verbCount} $fill", x, y)
        override fun pushClip(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        ) { around.add(Drawn("clip $width", x, y, emptyList())) }
        override fun popClip() { assertTrue(around.removeAt(around.lastIndex).what.startsWith("clip")) }
        // The place of a layer that only fades says nothing.
        override fun pushLayer(opacity: Float) { around.add(Drawn("fade $opacity", 0f, Float.NaN, emptyList())) }
        override fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float) {
            around.add(Drawn("layer $opacity $scale", originX, originY, emptyList()))
        }
        override fun pushLayer(opacity: Float, blend: BlendMode) { around.add(Drawn("fade $opacity $blend", 0f, Float.NaN, emptyList())) }
        override fun popLayer() { assertTrue(!around.removeAt(around.lastIndex).what.startsWith("clip")) }
        override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) = note("triangles", x, y)
    }

    /** Draws frames as a renderer does that records pieces, and checks that each looks like its scene. */
    private class Recorder {
        val parts = SceneParts()
        var recorded = 0
        var again = 0
        private var time = 1_000_000_000L

        fun draw(scene: Scene, what: String = "", millis: Long = 8) {
            recorded = 0
            again = 0
            time += millis * 1_000_000L
            parts.update(scene, time)
            val notes = Notes()
            parts.replayFront(scene, notes)
            parts.replayMiddle(scene, notes) { of, piece ->
                assertEquals(0, notes.around.count { it.what.startsWith("fade") && it.x != 0f })
                if (piece.fresh) {
                    val record = Notes()
                    piece.replay(of, record)
                    assertTrue(record.around.isEmpty(), "$what: a piece closes what it opens")
                    assertEquals(0f, piece.movedX)
                    assertEquals(0f, piece.movedY)
                    piece.record = record.drawn
                    recorded += piece.to - piece.from
                } else {
                    again += piece.to - piece.from
                }
                @Suppress("UNCHECKED_CAST")
                for (one in piece.record as List<Drawn>) notes.drawn.add(one.moved(piece.movedX, piece.movedY, notes.around.toList()))
            }
            parts.replayBack(scene, notes)
            assertTrue(notes.around.isEmpty())
            val whole = Notes().also { scene.replay(it) }.drawn
            assertEquals(whole.size, notes.drawn.size, what)
            for (i in whole.indices) assertTrue(same(whole[i], notes.drawn[i]), "$what, $i: ${whole[i]}, but ${notes.drawn[i]}")
        }

        private fun same(a: Drawn, b: Drawn): Boolean = a.what == b.what && abs(a.x - b.x) < 0.01f && abs(a.y - b.y) < 0.01f &&
            a.around.size == b.around.size && a.around.indices.all { i ->
                val c = a.around[i]; val d = b.around[i]
                if (c.what.startsWith("fade")) c.what == d.what else c.isLike(d)
            }
    }

    /** A card of a page: its shadow and ground, and lines in a clip of its own. */
    private class Card(val lines: Int, var tint: Int = 0, val fades: Boolean = false, val height: Float = 60f)

    private val shadow = BoxShadow(blur = 8f, color = Color.Black)

    private fun page(scroll: Float, cards: List<Card>, middle: Scene.() -> Unit = {}): Scene {
        val scene = Scene()
        scene.quad(Rect(0f, 0f, 200f, 400f), Corners.Zero, Color.White)
        scene.pushClip(Rect(0f, 40f, 200f, 360f))
        scene.middle()
        var y = 40f - scroll
        for (card in cards) {
            scene.shadow(Rect(10f, y, 180f, card.height - 10f), Corners.Zero, shadow)
            scene.quad(Rect(10f, y, 180f, card.height - 10f), Corners.Zero, rgb(0xEEEEEE + card.tint))
            if (card.fades) scene.pushLayer(0.5f) else scene.pushClip(Rect(12f, y + 2f, 176f, card.height - 14f))
            for (i in 0 until card.lines) scene.quad(Rect(14f, y + 4f + i * 5f, 100f + i, 3f), Corners.Zero, Color.Black)
            if (card.fades) scene.popLayer() else scene.popClip()
            y += card.height
        }
        scene.popClip()
        scene.quad(Rect(0f, 390f, 200f, 10f), Corners.Zero, Color.Black)
        return scene
    }

    @Test
    fun aPageThatScrollsIsRecordedOnce() {
        val cards = List(8) { Card(6) }
        val recorder = Recorder()
        for (i in 0 until 100) {
            recorder.draw(page(i * 3.7f, cards), "frame $i")
            if (i >= 2) {
                assertEquals(0, recorder.recorded, "frame $i")
                assertTrue(recorder.again >= 8 * 10, "frame $i: ${recorder.again}")
            }
        }
    }

    @Test
    fun sizesThatDifferInTheirLastDigitsAreTheSame() {
        val recorder = Recorder()
        val icon = Path().moveTo(0f, 0f).lineTo(24f, 0f).lineTo(0f, 24f).close()
        for (i in 0 until 60) {
            // As on a screen of 1.3125 pixels to one, where every edge is rounded for itself.
            fun snap(y: Float) = (y * 1.3125f + 0.01f).roundToInt() / 1.3125f
            val scene = page(0f, emptyList()) {
                for (k in 0 until 30) {
                    val top = snap(k * 17.3f - i * 5f / 1.3125f)
                    val height = snap(k * 17.3f - i * 5f / 1.3125f + 6f) - top
                    quad(Rect(10f, top, 100f, height), Corners.all(height / 2f), Color.White)
                    vector(icon, 120f, top, height / 24f, height / 24f, Color.White, Color.Transparent, 0f)
                }
            }
            recorder.draw(scene, "frame $i")
            if (i >= 2) assertEquals(0, recorder.recorded, "frame $i")
            if (i >= 2) assertEquals(60, recorder.again, "frame $i")
        }
    }

    @Test
    fun whatChangesNowAndThenLeavesTheRestAsItWas() {
        val cards = List(8) { Card(6) }
        val recorder = Recorder()
        for (i in 0 until 100) {
            // Something in the page that moves at a pace of its own, every fifth frame.
            recorder.draw(page(i * 3f, cards) {
                for (k in 0 until 20) quad(Rect(k * 8f, 60f - i * 3f + (i / 5 * k) % 7, 5f, 5f), Corners.Zero, Color.White)
            }, "frame $i")
            if (i > 12) assertTrue(recorder.again >= 8 * 10, "frame $i: ${recorder.again} again, ${recorder.recorded} recorded")
        }
    }

    @Test
    fun aCardThatChangesIsDrawnAnew() {
        val cards = List(8) { Card(6) }
        val recorder = Recorder()
        for (i in 0 until 60) {
            if (i % 10 == 9) cards[4].tint = i
            recorder.draw(page(i * 2f, cards), "frame $i")
        }
    }

    @Test
    fun somethingThatDriftsSlowlyIsSeenToMove() {
        val cards = List(6) { Card(6) }
        val recorder = Recorder()
        // Three thousandths of a pixel a frame: a third of a pixel before it is recorded anew.
        var worst = 0f
        for (i in 0 until 1000) {
            val scene = page(i * 0.5f, cards)
            for (k in 0 until 6) scene.quad(Rect(k * 10f, 100f - i * 0.5f + i * 0.003f, 8f, 8f), Corners.Zero, Color.White)
            recorder.parts.update(scene, 1_000_000_000L + i * 8_000_000L)
            val drawn = Notes()
            recorder.parts.replayMiddle(scene, drawn) { of, piece ->
                if (piece.fresh) piece.record = Notes().also { piece.replay(of, it) }.drawn
                @Suppress("UNCHECKED_CAST")
                for (one in piece.record as List<Drawn>) drawn.drawn.add(one.moved(piece.movedX, piece.movedY, emptyList()))
            }
            val whole = Notes().also { recorder.parts.replayMiddle(scene, it) }.drawn
            assertEquals(whole.size, drawn.drawn.size)
            for (n in whole.indices) worst = maxOf(worst, abs(whole[n].y - drawn.drawn[n].y))
        }
        assertTrue(worst < 0.5f, "$worst")
    }

    @Test
    fun whateverHappensItLooksLikeTheScene() {
        for (seed in 0 until 60) {
            val random = Random(seed)
            val cards = MutableList(6) { Card(random.nextInt(8), fades = random.nextInt(4) == 0) }
            val recorder = Recorder()
            var scroll = 0f
            var dots = 0
            for (i in 0 until 120) {
                if (random.nextInt(8) != 0) scroll += random.nextInt(9) / 3f
                when (random.nextInt(20)) {
                    0 -> cards.add(random.nextInt(cards.size + 1), Card(random.nextInt(9), fades = random.nextBoolean()))
                    1 -> if (cards.size > 1) cards.removeAt(random.nextInt(cards.size))
                    2 -> cards[random.nextInt(cards.size)].tint = i
                    3 -> dots = random.nextInt(20)
                }
                val scene = page(scroll, cards) {
                    // One that turns with the frames, one that grows, and a layer that is scaled.
                    for (k in 0 until dots) quad(Rect(k * 8f, 50f - scroll + if (k % 5 == 4) i * 0.7f else 0f, 5f, 5f), Corners.Zero, Color.White)
                    pushLayer(1f, if (seed % 3 == 0) 0.9f else 0.9f + i % 7 * 0.01f, 50f, 90f - scroll)
                    for (k in 0 until 5) shadow(Rect(k * 8f, 80f - scroll, 5f, 5f), Corners.Zero, this@ScenePiecesTest.shadow)
                    popLayer()
                }
                // Now and then a pause, after which nothing is known any more.
                recorder.draw(scene, "seed $seed, frame $i", if (random.nextInt(40) == 0) 1000 else 8)
            }
        }
    }

    @Test
    fun aLayerThatBlendsInAnotherWayIsDrawnAnew() {
        val recorder = Recorder()
        for (i in 0 until 40) {
            recorder.draw(page(0f, emptyList()) {
                pushLayer(1f, if (i / 10 % 2 == 0) BlendMode.Multiply else BlendMode.Screen)
                for (k in 0 until 30) quad(Rect(10f, k * 9f - i * 2f, 100f, 6f), Corners.Zero, Color.White)
                popLayer()
            }, "frame $i")
        }
    }
}
