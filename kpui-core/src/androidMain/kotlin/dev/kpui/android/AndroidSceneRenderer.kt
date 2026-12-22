package dev.kpui.android

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.os.Build
import dev.kpui.BoxShadow
import dev.kpui.Color
import dev.kpui.Fill
import dev.kpui.GlyphRun
import dev.kpui.Image
import dev.kpui.LinearGradient
import dev.kpui.Path
import dev.kpui.Scene
import dev.kpui.SceneVisitor
import dev.kpui.TextLayout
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
class AndroidSceneRenderer : SceneVisitor {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glyphPaint = Paint(TEXT_PAINT_FLAGS)
    private val path = AndroidPath()
    private val rect = RectF()
    private val inner = RectF()
    private val source = AndroidRect()
    private val radii = FloatArray(8)
    private val blurs = HashMap<Float, BlurMaskFilter>()

    // The canvas of the frame being drawn; Android hands out a new one for every `onDraw`.
    private var canvas: Canvas? = null

    // Draws a native view where the scene marks it (KpuiView's views drawn in place, K12):
    // the canvas, the key and the box's corner.
    internal var inPlace: ((Canvas, Any, Float, Float) -> Unit)? = null

    fun render(canvas: Canvas, scene: Scene) {
        this.canvas = canvas
        try {
            scene.replay(this)
        } finally {
            this.canvas = null
        }
    }

    private fun target(): Canvas = canvas ?: error("Scene operations arrive only during render()")

    private fun fillRadii(topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float) {
        radii[0] = topLeft; radii[1] = topLeft
        radii[2] = topRight; radii[3] = topRight
        radii[4] = bottomRight; radii[5] = bottomRight
        radii[6] = bottomLeft; radii[7] = bottomLeft
    }

    /** Fills the shared [path] with a rounded rectangle and returns it. */
    private fun roundRect(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    ): AndroidPath {
        path.rewind()
        path.fillType = AndroidPath.FillType.WINDING
        rect.set(x, y, x + width, y + height)
        fillRadii(topLeft, topRight, bottomRight, bottomLeft)
        path.addRoundRect(rect, radii, AndroidPath.Direction.CW)
        return path
    }

    private fun resetPaint() {
        paint.shader = null
        paint.maskFilter = null
        paint.style = Paint.Style.FILL
    }

    private fun applyFill(fill: Fill, x: Float, y: Float, width: Float, height: Float) {
        resetPaint()
        when (fill) {
            is Color -> paint.color = fill.argb
            is LinearGradient -> {
                val radians = fill.angle * PI.toFloat() / 180f
                val dx = cos(radians)
                val dy = sin(radians)
                val half = abs(width / 2f * dx) + abs(height / 2f * dy)
                val centerX = x + width / 2f
                val centerY = y + height / 2f
                paint.color = 0xFF000000.toInt()
                paint.shader = AndroidLinearGradient(
                    centerX - dx * half, centerY - dy * half,
                    centerX + dx * half, centerY + dy * half,
                    IntArray(fill.stops.size) { fill.stops[it].color.argb },
                    FloatArray(fill.stops.size) { fill.stops[it].position },
                    Shader.TileMode.CLAMP,
                )
            }
        }
    }

    override fun quad(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        fill: Fill?,
        borderTop: Float, borderRight: Float, borderBottom: Float, borderLeft: Float,
        borderColor: Color,
    ) {
        if (width <= 0f || height <= 0f) return
        val canvas = target()
        if (fill != null) {
            applyFill(fill, x, y, width, height)
            if (topLeft == 0f && topRight == 0f && bottomRight == 0f && bottomLeft == 0f) {
                canvas.drawRect(x, y, x + width, y + height, paint)
            } else {
                canvas.drawPath(roundRect(x, y, width, height, topLeft, topRight, bottomRight, bottomLeft), paint)
            }
        }
        val hasBorder = borderTop != 0f || borderRight != 0f || borderBottom != 0f || borderLeft != 0f
        if (hasBorder && !borderColor.isTransparent) {
            resetPaint()
            paint.color = borderColor.argb
            val ring = roundRect(x, y, width, height, topLeft, topRight, bottomRight, bottomLeft)
            val innerWidth = max(0f, width - borderLeft - borderRight)
            val innerHeight = max(0f, height - borderTop - borderBottom)
            if (innerWidth > 0f && innerHeight > 0f) {
                // Outer and inner outline in one even-odd path leave exactly the border ring.
                ring.fillType = AndroidPath.FillType.EVEN_ODD
                inner.set(x + borderLeft, y + borderTop, x + borderLeft + innerWidth, y + borderTop + innerHeight)
                fillRadii(
                    max(0f, topLeft - max(borderTop, borderLeft)), max(0f, topRight - max(borderTop, borderRight)),
                    max(0f, bottomRight - max(borderBottom, borderRight)), max(0f, bottomLeft - max(borderBottom, borderLeft)),
                )
                ring.addRoundRect(inner, radii, AndroidPath.Direction.CW)
            }
            canvas.drawPath(ring, paint)
        }
    }

    override fun shadow(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        shadow: BoxShadow,
    ) {
        if (shadow.color.isTransparent) return
        val spread = shadow.spread
        val shadowWidth = width + 2f * spread
        val shadowHeight = height + 2f * spread
        if (shadowWidth <= 0f || shadowHeight <= 0f) return
        val canvas = target()
        canvas.save()
        val box = roundRect(x, y, width, height, topLeft, topRight, bottomRight, bottomLeft)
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
        canvas.drawPath(
            roundRect(
                x + shadow.offsetX - spread, y + shadow.offsetY - spread, shadowWidth, shadowHeight,
                max(0f, topLeft + spread), max(0f, topRight + spread),
                max(0f, bottomRight + spread), max(0f, bottomLeft + spread),
            ),
            paint,
        )
        paint.maskFilter = null
        canvas.restore()
    }

    override fun text(layout: TextLayout, x: Float, y: Float) {
        val canvas = target()
        canvas.save()
        canvas.translate(x, y)
        (layout as AndroidTextLayout).layout.draw(canvas)
        canvas.restore()
    }

    override fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color) {
        // Glyph runs are made from Android 12 on only, see `androidTextSystem`; before that
        // the canvas could not draw glyphs by their ids either.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            error("Glyph runs need Android 12; use AndroidTextSystem")
        }
        val font = AndroidFonts.apply(run.font, run.size, glyphPaint) ?: return
        glyphPaint.color = color.argb
        val canvas = target()
        // The positions of a run are relative to its start, and the canvas takes them as they are.
        canvas.save()
        canvas.translate(x, y)
        canvas.drawGlyphs(run.glyphs, 0, run.positions, 0, run.glyphs.size, font, glyphPaint)
        canvas.restore()
    }

    override fun glyphShadow(run: GlyphRun, x: Float, y: Float, color: Color, offsetX: Float, offsetY: Float, blur: Float) {
        if (color.isTransparent) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) error("Glyph runs need Android 12; use AndroidTextSystem")
        val font = AndroidFonts.apply(run.font, run.size, glyphPaint) ?: return
        glyphPaint.color = color.argb
        if (blur > 0f) {
            // The same conversion as a box shadow's (see `shadow`).
            val radius = max(0.1f, (blur / 2f - 0.5f) / 0.57735f)
            glyphPaint.maskFilter = blurs.getOrPut(radius) { BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL) }
        }
        val canvas = target()
        canvas.save()
        canvas.translate(x + offsetX, y + offsetY)
        canvas.drawGlyphs(run.glyphs, 0, run.positions, 0, run.glyphs.size, font, glyphPaint)
        canvas.restore()
        // The paint is shared with the glyphs, which must come out sharp.
        glyphPaint.maskFilter = null
    }

    override fun picture(
        image: Image,
        x: Float, y: Float, width: Float, height: Float,
        sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    ) {
        val canvas = target()
        resetPaint()
        paint.color = 0xFF000000.toInt()
        canvas.save()
        if (topLeft != 0f || topRight != 0f || bottomRight != 0f || bottomLeft != 0f) {
            canvas.clipPath(roundRect(x, y, width, height, topLeft, topRight, bottomRight, bottomLeft))
        }
        source.set(sourceX.toInt(), sourceY.toInt(), (sourceX + sourceWidth).toInt(), (sourceY + sourceHeight).toInt())
        rect.set(x, y, x + width, y + height)
        canvas.drawBitmap(image.platformImage as Bitmap, source, rect, paint)
        canvas.restore()
    }

    override fun vector(
        path: Path,
        x: Float, y: Float, scaleX: Float, scaleY: Float,
        fill: Color, stroke: Color, strokeWidth: Float,
    ) {
        val canvas = target()
        val native = path.platformPath as? AndroidPath ?: buildPath(path).also { path.platformPath = it }
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(scaleX, scaleY)
        if (!fill.isTransparent) {
            resetPaint()
            paint.color = fill.argb
            canvas.drawPath(native, paint)
        }
        if (!stroke.isTransparent) {
            resetPaint()
            paint.color = stroke.argb
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = strokeWidth
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            canvas.drawPath(native, paint)
        }
        canvas.restore()
    }

    override fun pushClip(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    ) {
        val canvas = target()
        canvas.save()
        if (topLeft == 0f && topRight == 0f && bottomRight == 0f && bottomLeft == 0f) {
            canvas.clipRect(x, y, x + width, y + height)
        } else {
            canvas.clipPath(roundRect(x, y, width, height, topLeft, topRight, bottomRight, bottomLeft))
        }
    }

    override fun popClip() { target().restore() }

    override fun pushLayer(opacity: Float) {
        target().saveLayerAlpha(null, (opacity * 255f).toInt().coerceIn(0, 255))
    }

    override fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float) {
        pushLayer(opacity)
        // Inside the layer, which `restore` takes back with it.
        target().scale(scale, scale, originX, originY)
    }

    override fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float, rotation: Float) {
        // A group that is only turned needs no picture of its own: the canvas turns what is drawn.
        val canvas = target()
        if (opacity < 1f) pushLayer(opacity) else canvas.save()
        canvas.rotate(rotation, originX, originY)
        if (scale != 1f) canvas.scale(scale, scale, originX, originY)
    }

    override fun popLayer() { target().restore() }

    override fun platformView(key: Any, x: Float, y: Float, width: Float, height: Float) {
        inPlace?.invoke(target(), key, x, y)
    }

    private val vertexPaint = Paint().apply { color = Color.White.argb }

    override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) {
        if (count == 0) return
        val canvas = target()
        canvas.save()
        canvas.translate(x, y)
        if (Build.VERSION.SDK_INT < 29 && canvas.isHardwareAccelerated) {
            // Before Android 10 a hardware canvas skips drawVertices: each triangle as a path in
            // the colour of its middle. Slow, and without the blend across it, but there.
            resetPaint()
            for (t in 0 until count) {
                path.rewind()
                path.fillType = AndroidPath.FillType.WINDING
                path.moveTo(xy[6 * t], xy[6 * t + 1])
                path.lineTo(xy[6 * t + 2], xy[6 * t + 3])
                path.lineTo(xy[6 * t + 4], xy[6 * t + 5])
                path.close()
                paint.color = Color(colors[3 * t]).mix(Color(colors[3 * t + 1]), 0.5f).mix(Color(colors[3 * t + 2]), 1f / 3f).argb
                canvas.drawPath(path, paint)
            }
        } else {
            canvas.drawVertices(
                Canvas.VertexMode.TRIANGLES, count * 6, xy, 0, null, 0, colors, 0, null, 0, 0, vertexPaint,
            )
        }
        canvas.restore()
    }

    private fun buildPath(source: Path): AndroidPath {
        val result = AndroidPath()
        val p = source.coordinates
        var i = 0
        for (k in 0 until source.verbCount) {
            when (source.verb(k)) {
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
