package dev.kpui.desktop

import dev.kpui.BlendMode
import dev.kpui.BoxShadow
import dev.kpui.Color
import dev.kpui.ColorMatrix
import dev.kpui.Fill
import dev.kpui.GlyphRun
import dev.kpui.Image
import dev.kpui.LinearGradient
import dev.kpui.Path
import dev.kpui.PathClip
import dev.kpui.PathGradient
import dev.kpui.PathPaint
import dev.kpui.Scene
import dev.kpui.SceneRenderer
import dev.kpui.SceneVisitor
import dev.kpui.TextLayout
import dev.kpui.TrianglePictures
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ClipMode
import org.jetbrains.skia.Color4f
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Gradient
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathFillMode
import org.jetbrains.skia.PathOp
import org.jetbrains.skia.RRect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Shader
import org.jetbrains.skia.TextBlob
import org.jetbrains.skia.BlendMode as SkiaBlendMode
import org.jetbrains.skia.ColorMatrix as SkiaColorMatrix
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.Path as SkiaPath
import org.jetbrains.skia.Rect as SkiaRect

/**
 * Draws a [Scene] with Skia. Keep one for as long as scenes are drawn: beside its paint it keeps
 * the filters of blurs, tints and colour matrices and the corners of outlines from frame to frame,
 * which a new one would make again for every frame.
 */
class SkiaSceneRenderer internal constructor(
    private var canvas: Canvas,
    // What drawing triangles keeps, for a window that gets a canvas anew for each frame.
    private val triangles: SkiaTriangles,
) : SceneRenderer, SceneVisitor {
    constructor(canvas: Canvas) : this(canvas, SkiaTriangles())

    private val paint = Paint().apply { isAntiAlias = true }
    private var tintFilter: ColorFilter? = null
    private var tintColor = Color.Transparent
    private val colorFilters = HashMap<ColorMatrix, ColorFilter>()
    private val blurs = HashMap<Float, MaskFilter>()

    override fun render(scene: Scene) = scene.replay(this)

    /**
     * Draws on [canvas] from now on. A window is handed its canvas with each frame, and nothing
     * that is kept here belongs to a canvas, so the window keeps one renderer and tells it this.
     */
    internal fun drawOn(canvas: Canvas): SkiaSceneRenderer {
        this.canvas = canvas
        return this
    }

    private fun rect(x: Float, y: Float, width: Float, height: Float) = SkiaRect(x, y, x + width, y + height)

    private fun rrect(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    ): RRect = RRect.makeComplexLTRB(x, y, x + width, y + height, radii(topLeft, topRight, bottomRight, bottomLeft))

    // The corners of the outlines drawn last, eight numbers a set as Skia takes them. The boxes
    // of a page share a few sets, and each box made its own in every frame; an outline only
    // reads its array, so the boxes can share that too.
    private val keptRadii = arrayOfNulls<FloatArray>(KEPT_RADII)
    private var nextRadii = 0

    private fun radii(topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float): FloatArray {
        for (i in 0 until KEPT_RADII) {
            val kept = keptRadii[i] ?: break
            if (kept[0] == topLeft && kept[2] == topRight && kept[4] == bottomRight && kept[6] == bottomLeft) return kept
        }
        val made = floatArrayOf(topLeft, topLeft, topRight, topRight, bottomRight, bottomRight, bottomLeft, bottomLeft)
        keptRadii[nextRadii] = made
        nextRadii = (nextRadii + 1) % KEPT_RADII
        return made
    }

    private fun resetPaint() {
        paint.shader = null
        paint.maskFilter = null
        paint.mode = PaintMode.FILL
    }

    // An animation whose blur moves asks for another one in every frame, hence the bound.
    private fun blur(sigma: Float): MaskFilter {
        if (blurs.size > KEPT_BLURS) blurs.clear()
        return blurs.getOrPut(sigma) { MaskFilter.makeBlur(FilterBlurMode.NORMAL, sigma) }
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
                paint.shader = Shader.makeLinearGradient(
                    centerX - dx * half, centerY - dy * half,
                    centerX + dx * half, centerY + dy * half,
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

    override fun quad(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        fill: Fill?,
        borderTop: Float, borderRight: Float, borderBottom: Float, borderLeft: Float,
        borderColor: Color,
    ) {
        if (width <= 0f || height <= 0f) return
        // Drawn from numbers wherever Skia takes them: an outline object for each box of a page
        // that scrolls was a good part of what its frame left behind.
        val corners = radii(topLeft, topRight, bottomRight, bottomLeft)
        if (fill != null) {
            applyFill(fill, x, y, width, height)
            canvas.drawRRect(x, y, x + width, y + height, corners, paint)
        }
        val hasBorder = borderTop != 0f || borderRight != 0f || borderBottom != 0f || borderLeft != 0f
        if (hasBorder && !borderColor.isTransparent) {
            resetPaint()
            paint.color = borderColor.argb
            val innerWidth = max(0f, width - borderLeft - borderRight)
            val innerHeight = max(0f, height - borderTop - borderBottom)
            if (innerWidth <= 0f || innerHeight <= 0f) {
                canvas.drawRRect(x, y, x + width, y + height, corners, paint)
            } else if (isRule(topLeft, topRight, bottomRight, bottomLeft, borderTop, borderRight, borderBottom, borderLeft)) {
                // What lies between the outer box and the inner one is a plain rectangle.
                canvas.drawRect(
                    if (borderRight != 0f) x + innerWidth else x,
                    if (borderBottom != 0f) y + innerHeight else y,
                    if (borderLeft != 0f) x + borderLeft else x + width,
                    if (borderTop != 0f) y + borderTop else y + height,
                    paint,
                )
            } else {
                // The inner outline's radii shrink by the widths of the two borders they join.
                val inner = rrect(
                    x + borderLeft, y + borderTop, innerWidth, innerHeight,
                    max(0f, topLeft - max(borderTop, borderLeft)), max(0f, topRight - max(borderTop, borderRight)),
                    max(0f, bottomRight - max(borderBottom, borderRight)), max(0f, bottomLeft - max(borderBottom, borderLeft)),
                )
                canvas.drawDRRect(rrect(x, y, width, height, topLeft, topRight, bottomRight, bottomLeft), inner, paint)
            }
        }
    }

    /**
     * Whether a border is a line along one side of a box with square corners, as the rule
     * between the rows of a list is.
     */
    private fun isRule(
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        top: Float, right: Float, bottom: Float, left: Float,
    ): Boolean {
        if (topLeft != 0f || topRight != 0f || bottomRight != 0f || bottomLeft != 0f) return false
        var sides = 0
        if (top != 0f) sides++
        if (right != 0f) sides++
        if (bottom != 0f) sides++
        if (left != 0f) sides++
        return sides == 1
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
        canvas.save()
        // The shadow only shows outside the box, even if the box itself is translucent.
        canvas.clipRRect(
            x, y, x + width, y + height, radii(topLeft, topRight, bottomRight, bottomLeft), ClipMode.DIFFERENCE, true,
        )
        resetPaint()
        paint.color = shadow.color.argb
        if (shadow.blur > 0f) {
            val sigma = shadow.blur / 2f
            paint.maskFilter = blur(sigma)
        }
        canvas.drawRRect(
            rrect(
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
        // The desktop's text system makes shaped layouts only, and those arrive as glyphs.
        error("A ${layout::class.simpleName} is not a layout of the desktop text system")
    }

    override fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color) {
        // Built when the run is first drawn and kept with it, for as long as its text is laid out.
        val blob = run.rendererCache as? TextBlob ?: (textBlob(run) ?: return).also { run.rendererCache = it }
        resetPaint()
        paint.color = color.argb
        canvas.drawTextBlob(blob, x, y, paint)
    }

    override fun glyphShadow(run: GlyphRun, x: Float, y: Float, color: Color, offsetX: Float, offsetY: Float, blur: Float) {
        if (color.isTransparent) return
        val blob = run.rendererCache as? TextBlob ?: (textBlob(run) ?: return).also { run.rendererCache = it }
        resetPaint()
        paint.color = color.argb
        if (blur > 0f) {
            // As for a box: CSS takes a blur as twice the sigma.
            val sigma = blur / 2f
            paint.maskFilter = blur(sigma)
        }
        canvas.drawTextBlob(blob, x + offsetX, y + offsetY, paint)
    }

    override fun picture(
        image: Image,
        x: Float, y: Float, width: Float, height: Float,
        sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    ) = picture(
        image, x, y, width, height, sourceX, sourceY, sourceWidth, sourceHeight,
        topLeft, topRight, bottomRight, bottomLeft, null as ColorFilter?,
    )

    override fun picture(
        image: Image,
        x: Float, y: Float, width: Float, height: Float,
        sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        tint: Color,
    ) = picture(
        image, x, y, width, height, sourceX, sourceY, sourceWidth, sourceHeight,
        topLeft, topRight, bottomRight, bottomLeft, if (tint.isTransparent) null else tinting(tint),
    )

    override fun picture(
        image: Image,
        x: Float, y: Float, width: Float, height: Float,
        sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        filter: ColorMatrix,
    ) = picture(
        image, x, y, width, height, sourceX, sourceY, sourceWidth, sourceHeight,
        topLeft, topRight, bottomRight, bottomLeft, changing(filter),
    )

    private fun picture(
        image: Image,
        x: Float, y: Float, width: Float, height: Float,
        sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        filter: ColorFilter?,
    ) {
        resetPaint()
        paint.color = 0xFF000000.toInt()
        if (filter != null) paint.colorFilter = filter
        canvas.save()
        if (topLeft != 0f || topRight != 0f || bottomRight != 0f || bottomLeft != 0f) {
            canvas.clipRRect(
                x, y, x + width, y + height, radii(topLeft, topRight, bottomRight, bottomLeft), ClipMode.INTERSECT, true,
            )
        }
        canvas.drawImageRect(
            image.platformImage as SkiaImage,
            rect(sourceX, sourceY, sourceWidth, sourceHeight), rect(x, y, width, height),
            SamplingMode.LINEAR, paint, true,
        )
        canvas.restore()
        paint.colorFilter = null
    }

    /** The filter that keeps of a picture only its shape, in [color]; the last one is kept, as icons beside each other share it. */
    private fun tinting(color: Color): ColorFilter {
        val last = tintFilter
        if (last != null && tintColor == color) return last
        return ColorFilter.makeBlend(color.argb, SkiaBlendMode.SRC_IN).also {
            tintFilter = it
            tintColor = color
        }
    }

    /**
     * The filter that changes a picture's colours by [matrix]. Kept, as a row of small pictures
     * shows the same few in every frame; a slider leaves one behind with each step, so that not
     * all are kept for ever.
     */
    private fun changing(matrix: ColorMatrix): ColorFilter {
        colorFilters[matrix]?.let { return it }
        if (colorFilters.size >= KEPT_COLOR_FILTERS) colorFilters.clear()
        val m = matrix.toFloatArray()
        return ColorFilter.makeMatrix(
            SkiaColorMatrix(
                m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8], m[9],
                m[10], m[11], m[12], m[13], m[14], m[15], m[16], m[17], m[18], m[19],
            ),
        ).also { colorFilters[matrix] = it }
    }

    override fun vector(
        path: Path,
        x: Float, y: Float, scaleX: Float, scaleY: Float,
        fill: Color, stroke: Color, strokeWidth: Float,
    ) {
        val native = native(path)
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(scaleX, scaleY)
        if (!fill.isTransparent) {
            resetPaint()
            paint.color = fill.argb
            paint.maskFilter = softEdge(path)
            canvas.drawPath(native, paint)
        }
        if (!stroke.isTransparent) {
            resetPaint()
            paint.color = stroke.argb
            paint.mode = PaintMode.STROKE
            paint.strokeWidth = strokeWidth
            paint.strokeCap = PaintStrokeCap.ROUND
            paint.strokeJoin = PaintStrokeJoin.ROUND
            paint.maskFilter = softEdge(path)
            canvas.drawPath(native, paint)
        }
        canvas.restore()
    }

    override fun path(path: Path, x: Float, y: Float, paint: PathPaint) {
        val gradient = paint.gradient
        if (gradient == null && paint.color.isTransparent) return
        canvas.save()
        canvas.translate(x, y)
        var soft = false
        for (clip in paint.clips) {
            if (clip.isSoft) {
                soft = true
                continue
            }
            val native = clip.platformClip as? NativeClip ?: nativeClip(clip).also { clip.platformClip = it }
            canvas.clipPath(native.path, if (native.outside) ClipMode.DIFFERENCE else ClipMode.INTERSECT, true)
        }
        val native = native(path)
        // What soft clips leave is worked out in a layer of its own, no larger than the path.
        val bounds = if (soft) native.bounds.inflate(1.5f * path.blur + 2f) else null
        if (soft) canvas.saveLayer(bounds, null)
        resetPaint()
        if (gradient == null || !gradient.hasExtent) {
            this.paint.color = (if (gradient == null) paint.color else gradient.stops.last().color).argb
        } else {
            this.paint.color = 0xFF000000.toInt()
            this.paint.shader = shader(gradient)
        }
        this.paint.maskFilter = softEdge(path)
        canvas.drawPath(native, this.paint)
        if (soft) {
            for (clip in paint.clips) if (clip.isSoft) softClip(clip, bounds!!)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun softEdge(path: Path): MaskFilter? = if (path.blur > 0f) blur(path.blur / 2f) else null

    /** Leaves of what is drawn within [bounds] so far what [clip] lets through: a clip of Skia's is never soft. */
    private fun softClip(clip: PathClip, bounds: SkiaRect) {
        if (clip.shapes.isEmpty() && clip.holes.size == 1) return cover(clip.holes[0], SkiaBlendMode.DST_OUT)
        canvas.saveLayer(bounds, Paint().apply { blendMode = SkiaBlendMode.DST_IN })
        for (shape in clip.shapes) cover(shape, SkiaBlendMode.SRC_OVER)
        for (hole in clip.holes) {
            canvas.saveLayer(bounds, null)
            canvas.drawPaint(Paint())
            cover(hole, SkiaBlendMode.DST_OUT)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun cover(path: Path, blend: SkiaBlendMode) {
        resetPaint()
        paint.color = 0xFF000000.toInt()
        paint.blendMode = blend
        paint.maskFilter = softEdge(path)
        canvas.drawPath(native(path), paint)
        paint.blendMode = SkiaBlendMode.SRC_OVER
    }

    private fun shader(gradient: PathGradient): Shader {
        val stops = gradient.stops
        val colors = Gradient(
            Gradient.Colors(
                Array(stops.size) { Color4f(stops[it].color.argb) },
                FloatArray(stops.size) { stops[it].position },
                FilterTileMode.CLAMP,
            ),
            Gradient.Interpolation(inPremul = Gradient.Interpolation.InPremul.YES),
        )
        val map = Matrix33(gradient.a, gradient.c, gradient.tx, gradient.b, gradient.d, gradient.ty, 0f, 0f, 1f)
        return if (gradient.isRadial) {
            Shader.makeRadialGradient(0f, 0f, 1f, colors, map)
        } else {
            Shader.makeLinearGradient(0f, 0f, 1f, 0f, colors, map)
        }
    }

    /** What a [PathClip] lets through: the inside of [path], or what is [outside] it. */
    private class NativeClip(val path: SkiaPath, val outside: Boolean)

    private fun nativeClip(clip: PathClip): NativeClip {
        fun combined(paths: List<Path>, op: PathOp): SkiaPath =
            paths.map { native(it) }.reduceOrNull { all, next -> SkiaPath.makeCombining(all, next, op) ?: all } ?: PathBuilder().detach()
        val inside = combined(clip.shapes, PathOp.UNION)
        if (clip.holes.isEmpty()) return NativeClip(inside, false)
        // Outside any of the holes is outside of what they share; what is in a shape shows as well.
        val shared = combined(clip.holes, PathOp.INTERSECT)
        return NativeClip(if (clip.shapes.isEmpty()) shared else SkiaPath.makeCombining(shared, inside, PathOp.DIFFERENCE) ?: shared, true)
    }

    private fun native(path: Path): SkiaPath = path.platformPath as? SkiaPath ?: buildPath(path).also { path.platformPath = it }

    override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Color, width: Float) {
        if (color.isTransparent) return
        resetPaint()
        paint.color = color.argb
        paint.mode = PaintMode.STROKE
        paint.strokeWidth = width
        paint.strokeCap = PaintStrokeCap.ROUND
        canvas.drawLine(x0, y0, x1, y1, paint)
    }

    override fun circle(centerX: Float, centerY: Float, radius: Float, color: Color) {
        if (color.isTransparent) return
        resetPaint()
        paint.color = color.argb
        canvas.drawCircle(centerX, centerY, radius, paint)
    }

    override fun pushClip(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    ) {
        canvas.save()
        if (topLeft == 0f && topRight == 0f && bottomRight == 0f && bottomLeft == 0f) {
            canvas.clipRect(rect(x, y, width, height), ClipMode.INTERSECT, true)
        } else {
            canvas.clipRRect(
                x, y, x + width, y + height, radii(topLeft, topRight, bottomRight, bottomLeft), ClipMode.INTERSECT, true,
            )
        }
    }

    override fun popClip() { canvas.restore() }

    override fun pushLayer(opacity: Float) {
        val layerPaint = Paint().apply { alpha = (opacity * 255f).toInt().coerceIn(0, 255) }
        canvas.saveLayer(EVERYTHING, layerPaint)
    }

    override fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float) {
        pushLayer(opacity)
        // Inside the layer, which `restore` takes back with it.
        canvas.translate(originX, originY)
        canvas.scale(scale, scale)
        canvas.translate(-originX, -originY)
    }

    override fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float, rotation: Float) {
        // A group that is only turned needs no picture of its own: the canvas turns what is
        // drawn, so text and edges stay as sharp as they are upright.
        if (opacity < 1f) pushLayer(opacity) else canvas.save()
        canvas.translate(originX, originY)
        canvas.rotate(rotation)
        if (scale != 1f) canvas.scale(scale, scale)
        canvas.translate(-originX, -originY)
    }

    override fun pushLayer(opacity: Float, blend: BlendMode) {
        val layerPaint = Paint().apply {
            alpha = (opacity * 255f).toInt().coerceIn(0, 255)
            blendMode = when (blend) {
                BlendMode.Normal -> SkiaBlendMode.SRC_OVER
                BlendMode.Multiply -> SkiaBlendMode.MULTIPLY
                BlendMode.Screen -> SkiaBlendMode.SCREEN
                BlendMode.Overlay -> SkiaBlendMode.OVERLAY
                BlendMode.Darken -> SkiaBlendMode.DARKEN
                BlendMode.Lighten -> SkiaBlendMode.LIGHTEN
                BlendMode.ColorDodge -> SkiaBlendMode.COLOR_DODGE
                BlendMode.ColorBurn -> SkiaBlendMode.COLOR_BURN
                BlendMode.HardLight -> SkiaBlendMode.HARD_LIGHT
                BlendMode.SoftLight -> SkiaBlendMode.SOFT_LIGHT
                BlendMode.Difference -> SkiaBlendMode.DIFFERENCE
                BlendMode.Exclusion -> SkiaBlendMode.EXCLUSION
                BlendMode.Hue -> SkiaBlendMode.HUE
                BlendMode.Saturation -> SkiaBlendMode.SATURATION
                BlendMode.Color -> SkiaBlendMode.COLOR
                BlendMode.Luminosity -> SkiaBlendMode.LUMINOSITY
                BlendMode.Add -> SkiaBlendMode.PLUS
                BlendMode.Mask, BlendMode.MaskByBrightness -> SkiaBlendMode.DST_IN
                BlendMode.Cut, BlendMode.CutByBrightness -> SkiaBlendMode.DST_OUT
            }
            // Makes the alpha of what is in the layer its brightness.
            if (blend == BlendMode.MaskByBrightness || blend == BlendMode.CutByBrightness) colorFilter = ColorFilter.luma
        }
        canvas.saveLayer(EVERYTHING, layerPaint)
    }

    override fun popLayer() { canvas.restore() }

    override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) =
        triangles(xy, colors, count, x, y, null, null)

    override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?, pictures: TrianglePictures?) =
        triangles.draw(canvas, xy, colors, count, x, y, pictures)

    private fun buildPath(source: Path): SkiaPath {
        val builder = PathBuilder(if (source.isEvenOdd) PathFillMode.EVEN_ODD else PathFillMode.WINDING)
        val p = source.coordinates
        var i = 0
        for (k in 0 until source.verbCount) {
            when (source.verb(k)) {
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
        /** How many sets of corners are kept: more than the boxes of a page have between them. */
        const val KEPT_RADII = 8

        val EVERYTHING = SkiaRect(-1e6f, -1e6f, 1e6f, 1e6f)
        const val KEPT_BLURS = 64

        /** How many colour filters are kept before all are let go. */
        const val KEPT_COLOR_FILTERS = 32
    }
}
