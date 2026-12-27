package dev.kpui

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a [Lottie] keeps from one frame for the next must not show: every frame of every sample
 * is the one a freshly read file gives, in whatever order and size they are asked for.
 */
class LottieKeptTest {
    /** What was drawn, a line each: words that have to be the same, and numbers that have to be near. */
    private class Drawn(val what: String, val numbers: List<Float>)

    private fun numbers(path: Path, x: Float = 0f, y: Float = 0f): List<Float> =
        List(path.coordinateCount) { path.coordinate(it) + if (it % 2 == 0) x else y }

    private fun name(path: Path): String = (0 until path.verbCount).joinToString("") { path.verb(it).name.take(2) } + path.isEvenOdd + path.blur

    private fun drawn(animation: Lottie, frame: Float, size: Float): List<Drawn> {
        val scene = Scene()
        animation.paint(scene, frame, 3f, 7f, size, size)
        val out = ArrayList<Drawn>()
        for (op in scene.ops) if (op !is DrawOp.Vector && op !is DrawOp.Picture) out.add(Drawn(op::class.simpleName!!, emptyList()))
        scene.replay(object : SceneVisitor by LottieTest.Nothing {
            override fun vector(
                path: Path, x: Float, y: Float, scaleX: Float, scaleY: Float, fill: Color, stroke: Color, strokeWidth: Float,
            ) {
                out.add(Drawn("vector ${name(path)} ${fill.argb} ${stroke.argb} $scaleX $scaleY", numbers(path, x, y) + strokeWidth))
            }

            override fun path(path: Path, x: Float, y: Float, paint: PathPaint) {
                val cuts = paint.clips.joinToString { clip -> clip.shapes.joinToString("+") { name(it) } + "-" + clip.holes.joinToString("+") { name(it) } }
                val gradient = paint.gradient
                val stops = gradient?.stops?.joinToString { "${it.position} ${it.color.argb}" }
                // Clips and gradients lie where the path does before it is moved.
                val numbers = numbers(path, x, y) + paint.clips.flatMap { clip -> (clip.shapes + clip.holes).flatMap { numbers(it, x, y) } }
                val run = gradient?.let { listOf(it.a, it.b, it.c, it.d, it.tx + x, it.ty + y) } ?: emptyList()
                out.add(Drawn("path ${name(path)} ${paint.color.argb} $cuts $stops", numbers + run))
            }
        })
        return out
    }

    @Test
    fun everyFrameIsAsAFreshlyReadFileGivesIt() {
        val files = File("src/desktopTest/resources/lottie").listFiles { file -> file.extension == "json" }!!.sorted()
        assertTrue(files.size > 10)
        for (file in files) {
            val json = file.readText()
            val kept = Lottie.parse(json)
            val length = kept.endFrame - kept.firstFrame
            // On, back, between two frames of the file, and in two sizes by turns.
            for (share in listOf(0f, 0.02f, 0.04f, 0.3f, 0.31f, 0.313f, 0.02f, 0.6f, 0.99f, 0.98f, 0f)) for (size in listOf(200f, 333f)) {
                val frame = kept.firstFrame + share * length
                val now = drawn(kept, frame, size)
                val fresh = drawn(Lottie.parse(json), frame, size)
                val where = "${file.name}, frame $frame at $size"
                assertEquals(fresh.map { it.what }, now.map { it.what }, where)
                for ((a, b) in fresh.zip(now)) {
                    assertEquals(a.numbers.size, b.numbers.size, where)
                    for (i in a.numbers.indices) assertTrue(abs(a.numbers[i] - b.numbers[i]) < 0.002f, "$where: ${b.numbers[i]}, not ${a.numbers[i]}")
                }
            }
        }
    }
}
