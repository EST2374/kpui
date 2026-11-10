package dev.kpui.desktop

import dev.kpui.Color
import dev.kpui.Corners
import dev.kpui.DrawOp
import dev.kpui.Fill
import dev.kpui.LinearGradient
import dev.kpui.Path
import dev.kpui.Rect
import dev.kpui.Scene
import dev.kpui.SceneRenderer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ClipMode
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.RRect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Path as SkiaPath
import org.jetbrains.skia.Rect as SkiaRect

/** Draws a [Scene] with Skia. Create one per canvas; it only holds reusable paints. */
class SkiaSceneRenderer(private val canvas: Canvas) : SceneRenderer {
    private val paint = Paint().apply { isAntiAlias = true }
    private val blurs = HashMap<Float, MaskFilter>()

    override fun render(scene: Scene) {
        for (op in scene.ops) {
            when (op) {
                is DrawOp.Quad -> quad(op)
                is DrawOp.Shadow -> shadow(op)
                is DrawOp.Text -> (op.layout as SkiaTextLayout).paragraph.paint(canvas, op.x, op.y)
                is DrawOp.Picture -> picture(op)
                is DrawOp.Vector -> vector(op)
                is DrawOp.PushClip -> {
                    canvas.save()
                    if (op.radii.isZero) canvas.clipRect(op.bounds.toSkia(), ClipMode.INTERSECT, true)
                    else canvas.clipRRect(rrect(op.bounds, op.radii), ClipMode.INTERSECT, true)
                }
                DrawOp.PopClip -> canvas.restore()
                is DrawOp.PushLayer -> {
                    val layerPaint = Paint().apply { alpha = (op.opacity * 255f).toInt().coerceIn(0, 255) }
                    canvas.saveLayer(EVERYTHING, layerPaint)
                }
                DrawOp.PopLayer -> canvas.restore()
            }
        }
    }

    private fun Rect.toSkia() = SkiaRect(left, top, right, bottom)

    private fun rrect(bounds: Rect, radii: Corners): RRect = RRect.makeComplexLTRB(
        bounds.left, bounds.top, bounds.right, bounds.bottom,
        floatArrayOf(
            radii.topLeft, radii.topLeft, radii.topRight, radii.topRight,
            radii.bottomRight, radii.bottomRight, radii.bottomLeft, radii.bottomLeft,
        ),
    )

    private fun resetPaint() {
        paint.shader = null
        paint.maskFilter = null
        paint.mode = PaintMode.FILL
    }

    private fun applyFill(fill: Fill, bounds: Rect) {
        resetPaint()
        when (fill) {
            is Color -> paint.color = fill.argb
            is LinearGradient -> {
                val radians = fill.angle * PI.toFloat() / 180f
                val dx = cos(radians)
                val dy = sin(radians)
                val half = abs(bounds.width / 2f * dx) + abs(bounds.height / 2f * dy)
                val center = bounds.center
                paint.color = 0xFF000000.toInt()
                paint.shader = Shader.makeLinearGradient(
                    center.x - dx * half, center.y - dy * half,
                    center.x + dx * half, center.y + dy * half,
                    Gradient(
                        Gradient.Colors(
                            Array(fill.stops.size) { Color4f(fill.stops[it].color.argb) },
                            FloatArray(fill.stops.size) { fill.stops[it].position },
                            FilterTileMode.CLAMP,
                        ),
                    ),
                )
            }
        }
    }

    private fun quad(op: DrawOp.Quad) {
        if (op.bounds.isEmpty) return
        val outer = rrect(op.bounds, op.radii)
        op.fill?.let { fill ->
            applyFill(fill, op.bounds)
            canvas.drawRRect(outer, paint)
        }
        if (!op.borderWidths.isZero && !op.borderColor.isTransparent) {
            resetPaint()
            paint.color = op.borderColor.argb
            val innerBounds = op.bounds.inset(op.borderWidths)
            if (innerBounds.isEmpty) canvas.drawRRect(outer, paint)
            else canvas.drawDRRect(outer, rrect(innerBounds, op.radii.shrink(op.borderWidths)), paint)
        }
    }

    private fun shadow(op: DrawOp.Shadow) {
        val shadow = op.shadow
        if (shadow.color.isTransparent) return
        val spread = shadow.spread
        val bounds = Rect(
            op.bounds.x + shadow.offsetX - spread,
            op.bounds.y + shadow.offsetY - spread,
            op.bounds.width + 2f * spread,
            op.bounds.height + 2f * spread,
        )
        if (bounds.isEmpty) return
        val radii = Corners(
            maxOf(0f, op.radii.topLeft + spread), maxOf(0f, op.radii.topRight + spread),
            maxOf(0f, op.radii.bottomRight + spread), maxOf(0f, op.radii.bottomLeft + spread),
        )
        canvas.save()
        // The shadow only shows outside the box, even if the box itself is translucent.
        canvas.clipRRect(rrect(op.bounds, op.radii), ClipMode.DIFFERENCE, true)
        resetPaint()
        paint.color = shadow.color.argb
        if (shadow.blur > 0f) {
            val sigma = shadow.blur / 2f
            paint.maskFilter = blurs.getOrPut(sigma) { MaskFilter.makeBlur(FilterBlurMode.NORMAL, sigma) }
        }
        canvas.drawRRect(rrect(bounds, radii), paint)
        paint.maskFilter = null
        canvas.restore()
    }

    private fun picture(op: DrawOp.Picture) {
        val image = op.image.platformImage as SkiaImage
        resetPaint()
        paint.color = 0xFF000000.toInt()
        canvas.save()
        if (!op.radii.isZero) canvas.clipRRect(rrect(op.bounds, op.radii), ClipMode.INTERSECT, true)
        canvas.drawImageRect(image, op.source.toSkia(), op.bounds.toSkia(), SamplingMode.LINEAR, paint, true)
        canvas.restore()
    }

    private fun vector(op: DrawOp.Vector) {
        val path = op.path.platformPath as? SkiaPath ?: buildPath(op.path).also { op.path.platformPath = it }
        canvas.save()
        canvas.translate(op.x, op.y)
        canvas.scale(op.scaleX, op.scaleY)
        op.fill?.let { color ->
            resetPaint()
            paint.color = color.argb
            canvas.drawPath(path, paint)
        }
        op.stroke?.let { color ->
            resetPaint()
            paint.color = color.argb
            paint.mode = PaintMode.STROKE
            paint.strokeWidth = op.strokeWidth
            paint.strokeCap = PaintStrokeCap.ROUND
            paint.strokeJoin = PaintStrokeJoin.ROUND
            canvas.drawPath(path, paint)
        }
        canvas.restore()
    }

    private fun buildPath(source: Path): SkiaPath {
        val builder = PathBuilder()
        val p = source.points
        var i = 0
        for (verb in source.verbs) {
            when (verb) {
                Path.Verb.Move -> { builder.moveTo(p[i], p[i + 1]); i += 2 }
                Path.Verb.Line -> { builder.lineTo(p[i], p[i + 1]); i += 2 }
                Path.Verb.Quad -> { builder.quadTo(p[i], p[i + 1], p[i + 2], p[i + 3]); i += 4 }
                Path.Verb.Cubic -> { builder.cubicTo(p[i], p[i + 1], p[i + 2], p[i + 3], p[i + 4], p[i + 5]); i += 6 }
                Path.Verb.Close -> builder.closePath()
            }
        }
        return builder.detach()
    }

    private companion object {
        val EVERYTHING = SkiaRect(-1e6f, -1e6f, 1e6f, 1e6f)
    }
}
