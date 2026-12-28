@file:OptIn(ExperimentalKpuiApi::class)

package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.svg.Affine
import dev.kpui.editor.svg.VectorPicture

/**
 * Draws a [picture] in any size, sharp in each. The shapes of the last few sizes are kept: a
 * renderer knows a path by its identity, and a page may show one picture twice.
 */
internal class VectorDrawing(private val picture: VectorPicture) {
    private class Shape(val path: Path, val paint: PathPaint)
    private class Sized(val x: Float, val y: Float, val shapes: List<Shape?>)

    private val sizes = ArrayList<Sized>()

    /** Draws the picture into [width] × [height] of [scope], from its corner on. */
    fun draw(scope: PaintScope, width: Float, height: Float) {
        val x = width / picture.width
        val y = height / picture.height
        val shapes = sized(x, y).shapes
        for ((i, mark) in picture.marks.withIndex()) when (mark) {
            is VectorPicture.Shape -> shapes[i]?.let { scope.path(it.path, it.paint) }
            is VectorPicture.Words -> words(scope, mark, x, y)
        }
    }

    private fun sized(x: Float, y: Float): Sized {
        sizes.firstOrNull { it.x == x && it.y == y }?.let { return it }
        val matrix = Affine.scaled(x, y)
        // Shapes that are cut to the same thing go on sharing it.
        val clips = HashMap<PathClip, PathClip>()
        val made = Sized(x, y, picture.marks.map { mark ->
            if (mark !is VectorPicture.Shape) return@map null
            val paint = mark.paint
            Shape(
                matrix.map(mark.path),
                PathPaint(
                    paint.color, paint.gradient?.mapped(x, 0f, 0f, y, 0f, 0f),
                    paint.clips.map { clip -> clips.getOrPut(clip) { PathClip(clip.shapes.map(matrix::map), clip.holes.map(matrix::map)) } },
                ),
            )
        })
        if (sizes.size >= KEPT) sizes.removeAt(0)
        sizes.add(made)
        return made
    }

    private fun words(scope: PaintScope, words: VectorPicture.Words, scaleX: Float, scaleY: Float) {
        // Letters keep their shape where a picture is stretched one way only.
        val scale = minOf(scaleX, scaleY)
        val x = words.x * scaleX
        val y = words.y * scaleY
        scope.rotate(words.degrees, Point(x, y)) {
            val styles = words.runs.map { run ->
                TextStyle(
                    color = run.color, fontSize = run.size * scale, fontFamily = run.family, italic = run.italic,
                    fontWeight = FontWeight(run.weight),
                )
            }
            // The window keeps layouts, so asking for one again to draw it costs nothing.
            val layouts = words.runs.mapIndexed { i, run -> if (run.text.isEmpty()) null else scope.layout(run.text, styles[i]) }
            var at = x
            if (words.anchor > 0f) at -= words.anchor * words.runs.indices.sumOf { ((layouts[it]?.advance() ?: 0f) + words.runs[it].dx * scale).toDouble() }.toFloat()
            var down = y
            for ((i, run) in words.runs.withIndex()) {
                at += run.dx * scale
                down += run.dy * scale
                val layout = layouts[i] ?: continue
                if (!run.color.isTransparent) scope.text(run.text, at, down - layout.firstBaseline, styles[i])
                at += layout.advance()
            }
        }
    }

    // With the spaces at its end, which its width leaves out.
    private fun TextLayout.advance(): Float = maxOf(width, caretX(text.length))

    private companion object {
        const val KEPT = 4
    }
}
