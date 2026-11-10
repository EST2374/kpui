package dev.kpui.android

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.os.Build
import dev.kpui.Color
import dev.kpui.Corners
import dev.kpui.DrawOp
import dev.kpui.Fill
import dev.kpui.LinearGradient
import dev.kpui.Path
import dev.kpui.Rect
import dev.kpui.Scene
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import android.graphics.LinearGradient as AndroidLinearGradient
import android.graphics.Path as AndroidPath
import android.graphics.Rect as AndroidRect

/**
 * Draws a [Scene] with `android.graphics`, which is Skia underneath. One instance is reused for
 * every frame so the scratch objects below are not reallocated while drawing.
 */
class AndroidSceneRenderer {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = AndroidPath()
    private val rect = RectF()
    private val inner = RectF()
    private val source = AndroidRect()
    private val radii = FloatArray(8)
    private val blurs = HashMap<Float, BlurMaskFilter>()

    fun render(canvas: Canvas, scene: Scene) {
        for (op in scene.ops) {
            when (op) {
                is DrawOp.Quad -> quad(canvas, op)
                is DrawOp.Shadow -> shadow(canvas, op)
                is DrawOp.Text -> {
                    canvas.save()
                    canvas.translate(op.x, op.y)
                    (op.layout as AndroidTextLayout).layout.draw(canvas)
                    canvas.restore()
                }
                is DrawOp.Picture -> picture(canvas, op)
                is DrawOp.Vector -> vector(canvas, op)
                is DrawOp.PushClip -> {
                    canvas.save()
                    if (op.radii.isZero) {
                        canvas.clipRect(op.bounds.left, op.bounds.top, op.bounds.right, op.bounds.bottom)
                    } else {
                        canvas.clipPath(roundRect(op.bounds, op.radii))
                    }
                }
                DrawOp.PopClip -> canvas.restore()
                is DrawOp.PushLayer -> canvas.saveLayerAlpha(null, (op.opacity * 255f).toInt().coerceIn(0, 255))
                DrawOp.PopLayer -> canvas.restore()
            }
        }
    }

    private fun fillRadii(corners: Corners) {
        radii[0] = corners.topLeft; radii[1] = corners.topLeft
        radii[2] = corners.topRight; radii[3] = corners.topRight
        radii[4] = corners.bottomRight; radii[5] = corners.bottomRight
        radii[6] = corners.bottomLeft; radii[7] = corners.bottomLeft
    }

    /** Fills the shared [path] with a rounded rectangle and returns it. */
    private fun roundRect(bounds: Rect, corners: Corners): AndroidPath {
        path.rewind()
        path.fillType = AndroidPath.FillType.WINDING
        rect.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
        fillRadii(corners)
        path.addRoundRect(rect, radii, AndroidPath.Direction.CW)
        return path
    }

    private fun resetPaint() {
        paint.shader = null
        paint.maskFilter = null
        paint.style = Paint.Style.FILL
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
                paint.shader = AndroidLinearGradient(
                    center.x - dx * half, center.y - dy * half,
                    center.x + dx * half, center.y + dy * half,
                    IntArray(fill.stops.size) { fill.stops[it].color.argb },
                    FloatArray(fill.stops.size) { fill.stops[it].position },
                    Shader.TileMode.CLAMP,
                )
            }
        }
    }

    private fun quad(canvas: Canvas, op: DrawOp.Quad) {
        if (op.bounds.isEmpty) return
        op.fill?.let { fill ->
            applyFill(fill, op.bounds)
            if (op.radii.isZero) {
                canvas.drawRect(op.bounds.left, op.bounds.top, op.bounds.right, op.bounds.bottom, paint)
            } else {
                canvas.drawPath(roundRect(op.bounds, op.radii), paint)
            }
        }
        if (!op.borderWidths.isZero && !op.borderColor.isTransparent) {
            resetPaint()
            paint.color = op.borderColor.argb
            val ring = roundRect(op.bounds, op.radii)
            val innerBounds = op.bounds.inset(op.borderWidths)
            if (!innerBounds.isEmpty) {
                // Outer and inner outline in one even-odd path leave exactly the border ring.
                ring.fillType = AndroidPath.FillType.EVEN_ODD
                inner.set(innerBounds.left, innerBounds.top, innerBounds.right, innerBounds.bottom)
                fillRadii(op.radii.shrink(op.borderWidths))
                ring.addRoundRect(inner, radii, AndroidPath.Direction.CW)
            }
            canvas.drawPath(ring, paint)
        }
    }

    private fun shadow(canvas: Canvas, op: DrawOp.Shadow) {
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
        canvas.save()
        val box = roundRect(op.bounds, op.radii)
        if (Build.VERSION.SDK_INT >= 26) {
            canvas.clipOutPath(box)
        } else {
            @Suppress("DEPRECATION")
            canvas.clipPath(box, Region.Op.DIFFERENCE)
        }
        resetPaint()
        paint.color = shadow.color.argb
        if (shadow.blur > 0f) {
            // Android turns a blur radius into sigma = 0.57735 * radius + 0.5; CSS uses blur / 2.
            val radius = max(0.1f, (shadow.blur / 2f - 0.5f) / 0.57735f)
            paint.maskFilter = blurs.getOrPut(radius) { BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL) }
        }
        val corners = Corners(
            max(0f, op.radii.topLeft + spread), max(0f, op.radii.topRight + spread),
            max(0f, op.radii.bottomRight + spread), max(0f, op.radii.bottomLeft + spread),
        )
        canvas.drawPath(roundRect(bounds, corners), paint)
        paint.maskFilter = null
        canvas.restore()
    }

    private fun picture(canvas: Canvas, op: DrawOp.Picture) {
        val bitmap = op.image.platformImage as Bitmap
        resetPaint()
        paint.color = 0xFF000000.toInt()
        canvas.save()
        if (!op.radii.isZero) canvas.clipPath(roundRect(op.bounds, op.radii))
        source.set(op.source.left.toInt(), op.source.top.toInt(), op.source.right.toInt(), op.source.bottom.toInt())
        rect.set(op.bounds.left, op.bounds.top, op.bounds.right, op.bounds.bottom)
        canvas.drawBitmap(bitmap, source, rect, paint)
        canvas.restore()
    }

    private fun vector(canvas: Canvas, op: DrawOp.Vector) {
        val native = op.path.platformPath as? AndroidPath ?: buildPath(op.path).also { op.path.platformPath = it }
        canvas.save()
        canvas.translate(op.x, op.y)
        canvas.scale(op.scaleX, op.scaleY)
        op.fill?.let { color ->
            resetPaint()
            paint.color = color.argb
            canvas.drawPath(native, paint)
        }
        op.stroke?.let { color ->
            resetPaint()
            paint.color = color.argb
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = op.strokeWidth
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            canvas.drawPath(native, paint)
        }
        canvas.restore()
    }

    private fun buildPath(source: Path): AndroidPath {
        val result = AndroidPath()
        val p = source.points
        var i = 0
        for (verb in source.verbs) {
            when (verb) {
                Path.Verb.Move -> { result.moveTo(p[i], p[i + 1]); i += 2 }
                Path.Verb.Line -> { result.lineTo(p[i], p[i + 1]); i += 2 }
                Path.Verb.Quad -> { result.quadTo(p[i], p[i + 1], p[i + 2], p[i + 3]); i += 4 }
                Path.Verb.Cubic -> { result.cubicTo(p[i], p[i + 1], p[i + 2], p[i + 3], p[i + 4], p[i + 5]); i += 6 }
                Path.Verb.Close -> result.close()
            }
        }
        return result
    }
}
