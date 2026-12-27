package dev.kpui.android

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Region
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.util.LongSparseArray
import dev.kpui.BlendMode
import dev.kpui.BoxShadow
import dev.kpui.Color
import dev.kpui.ColorMatrix
import dev.kpui.Fill
import dev.kpui.Finish
import dev.kpui.FinishShader
import dev.kpui.GlyphRun
import dev.kpui.Image
import dev.kpui.LinearGradient
import dev.kpui.Path
import dev.kpui.PathClip
import dev.kpui.PathGradient
import dev.kpui.PathPaint
import dev.kpui.PictureRepeat
import dev.kpui.PieceDrawer
import dev.kpui.Scene
import dev.kpui.SceneParts
import dev.kpui.ScenePiece
import dev.kpui.SceneVisitor
import dev.kpui.TextLayout
import dev.kpui.TrianglePicture
import dev.kpui.TrianglePictures
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.LinearGradient as AndroidLinearGradient
import android.graphics.Path as AndroidPath
import android.graphics.Rect as AndroidRect

/**
 * Draws a [Scene] with `android.graphics`, which is Skia underneath. One instance is reused for
 * every frame so the scratch objects below are not reallocated while drawing.
 */
class AndroidSceneRenderer : SceneVisitor {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var tintFilter: ColorFilter? = null
    private var tintColor = Color.Transparent
    private val colorFilters = HashMap<ColorMatrix, ColorFilter>()
    private val glyphPaint = Paint(TEXT_PAINT_FLAGS)
    private val path = AndroidPath()
    private val rect = RectF()
    private val inner = RectF()
    private val source = AndroidRect()
    private val radii = FloatArray(8)
    private val blurs = HashMap<Float, BlurMaskFilter>()

    // The masks of shadows whose blur is wide for their shape, see [softMask].
    private val softMasks = LongSparseArray<Bitmap>()
    private var maskBytes = 0
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val maskPath = AndroidPath()

    /**
     * How many device pixels a logical one is, as the canvas given to [render] is scaled: what
     * decides how a blur is drawn. A host sets it before it renders.
     */
    var scale: Float = 1f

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

    // What stands still around something that moves, kept as pictures: the operations before
    // it and those after it. The pictures are made when there is something to keep (Android 10).
    private val parts = object : SceneParts() {
        override fun revisionOf(content: Any): Int =
            if (content is Image) (content.platformImage as? Bitmap)?.generationId ?: 0 else super.revisionOf(content)

        // A native view drawn in place shows a new picture without telling the scene.
        override fun restless(kind: Int): Boolean = super.restless(kind) || (kind == Scene.PLATFORM_VIEW && inPlace != null)
    }

    // What moves as a whole, the cards of a page that scrolls, is recorded once and then drawn
    // where it got to. Not before Android 12: a text drawn as a StaticLayout there leaves out
    // the lines outside the clip, and there is none while a piece is recorded.
    @delegate:TargetApi(Build.VERSION_CODES.S)
    private val pieceDrawer by lazy(LazyThreadSafetyMode.NONE) {
        PieceDrawer { scene, piece ->
            val canvas = target()
            val kept = piece.record as KeptPiece? ?: KeptPiece().also { piece.record = it }
            if (piece.fresh || !kept.holds) {
                val into = kept.record(piece)
                try { drawing(into) { piece.replay(scene, this) } } finally {
                    this.canvas = canvas
                    kept.recorded()
                }
            }
            canvas.save()
            canvas.translate(onPixel(piece.movedX - kept.movedX), onPixel(piece.movedY - kept.movedY))
            kept.draw(canvas)
            canvas.restore()
        }
    }

    // A page scrolls by whole pixels, and what lay on them has to again, not a hair beside.
    private fun onPixel(way: Float): Float {
        val pixels = Math.rint((way * scale).toDouble()).toFloat()
        return if (abs(pixels - way * scale) < 0.02f) pixels / scale else way
    }

    private var keptFront: KeptPicture? = null
    private var keptBack: KeptPicture? = null

    /**
     * Draws the frame [scene] of a window [width] by [height] device pixels large, painted at
     * [timeNanos], onto [canvas], which is not scaled yet.
     *
     * A frame in which only something in the middle of the scene moved, as a canvas that moves
     * by itself does 24 or 120 times a second, records that alone. What is painted before it
     * and after it lies in two render nodes with a layer each, pictures the system keeps on the
     * GPU and lays over the window as they are: neither this thread goes through the page again
     * nor the render thread, where its type, cards and shadows cost several times as much.
     *
     * In a page that scrolls it is the middle that has nearly everything in it. Of that, what is
     * the same but for its place is recorded once, each stretch in a render node without a
     * layer, and the later frames only say where it is.
     */
    internal fun renderWindow(canvas: Canvas, scene: Scene, width: Int, height: Int, timeNanos: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !canvas.isHardwareAccelerated || width <= 0 || height <= 0) {
            canvas.save()
            canvas.scale(scale, scale)
            render(canvas, scene)
            canvas.restore()
            return
        }
        parts.update(scene, timeNanos)
        if (parts.front > 0) {
            val picture = keptFront ?: KeptPicture("kpui front").also { keptFront = it }
            if (!picture.holds(parts.frontEdition, width, height, scale)) {
                val into = picture.record(parts.frontEdition, width, height, scale)
                try { drawing(into) { parts.replayFront(scene, this) } } finally { picture.recorded() }
            }
            picture.draw(canvas)
        } else {
            keptFront?.drop()
        }
        canvas.save()
        canvas.scale(scale, scale)
        drawing(canvas) { parts.replayMiddle(scene, this, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) pieceDrawer else null) }
        canvas.restore()
        if (parts.back > 0) {
            val picture = keptBack ?: KeptPicture("kpui back").also { keptBack = it }
            if (!picture.holds(parts.backEdition, width, height, scale)) {
                val into = picture.record(parts.backEdition, width, height, scale)
                try { drawing(into) { parts.replayBack(scene, this) } } finally { picture.recorded() }
            }
            picture.draw(canvas)
        } else {
            keptBack?.drop()
        }
    }

    /**
     * Lets go of the pictures kept for [renderWindow], as the window is not shown any more, and
     * says whether there were any: what the view recorded last draws them.
     */
    internal fun dropPictures(): Boolean {
        val any = parts.front > 0 || parts.back > 0
        parts.clear()
        // What was recorded last still holds those it draws.
        keptTriangles.clear()
        if (any && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            keptFront?.drop()
            keptBack?.drop()
        }
        return any
    }

    private inline fun drawing(canvas: Canvas, draw: () -> Unit) {
        this.canvas = canvas
        try {
            draw()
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

    /**
     * The blur of a Gaussian of [sigma]: Android turns a radius into sigma = 0.57735 * radius + 0.5.
     * An animation whose blur moves asks for another one in every frame, hence the bound.
     */
    private fun blur(sigma: Float): BlurMaskFilter {
        if (blurs.size > KEPT_BLURS) blurs.clear()
        val radius = max(0.1f, (sigma - 0.5f) / 0.57735f)
        return blurs.getOrPut(radius) { BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL) }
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
            } else if (topLeft == topRight && topRight == bottomRight && bottomRight == bottomLeft) {
                // The same shape as the path below, said in one call: a canvas that draws
                // hundreds of dots a frame (a drop's trail on the glass) feels the difference.
                canvas.drawRoundRect(x, y, x + width, y + height, topLeft, topLeft, paint)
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
        // A box of no area (PaintScope.soft) hides nothing of its shadow.
        if (width > 0f && height > 0f) {
            val box = roundRect(x, y, width, height, topLeft, topRight, bottomRight, bottomLeft)
            if (Build.VERSION.SDK_INT >= 26) {
                canvas.clipOutPath(box)
            } else {
                @Suppress("DEPRECATION")
                canvas.clipPath(box, Region.Op.DIFFERENCE)
            }
        }
        resetPaint()
        paint.color = shadow.color.argb
        val left = x + shadow.offsetX - spread
        val top = y + shadow.offsetY - spread
        val tl = max(0f, topLeft + spread)
        val tr = max(0f, topRight + spread)
        val br = max(0f, bottomRight + spread)
        val bl = max(0f, bottomLeft + spread)
        if (shadow.blur > 0f && drawSoftMask(canvas, left, top, shadowWidth, shadowHeight, tl, tr, br, bl, shadow.blur / 2f)) {
            canvas.restore()
            return
        }
        if (shadow.blur > 0f) {
            // CSS takes a blur as twice the sigma.
            paint.maskFilter = blur(shadow.blur / 2f)
        }
        canvas.drawPath(roundRect(left, top, shadowWidth, shadowHeight, tl, tr, br, bl), paint)
        paint.maskFilter = null
        canvas.restore()
    }

    /**
     * Draws the shape at ([x], [y]) blurred by [sigma] from a small picture of it, if its blur
     * is wide for the shape, and says whether it did; the [paint] has the colour.
     *
     * Android draws a blurred rectangle, circle or rounded box from a formula while the blur is
     * narrower than the box's straight edges. Anything else (a pill, a soft cloud or glow of
     * [dev.kpui.PaintScope.soft], whose blur reaches across the whole shape) it renders into a
     * picture off screen and blurs that with several passes over it, and does so again in every
     * frame in which the shape has moved by a fraction of a pixel: the larger part of what a
     * scene of drifting clouds costs a phone's battery. A blur holds nothing finer than its
     * sigma, though, so a picture of [MASK_SIGMA] pixels a sigma holds all of it: that one is
     * made once for a shape of these proportions, kept, and stretched over the shadow's place.
     * A blur thinner than that on the screen (a streak of light on water, a small drop) has its
     * picture at the screen's own pixels, one for each size and each quarter pixel of sigma.
     */
    private fun drawSoftMask(
        canvas: Canvas,
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        sigma: Float,
    ): Boolean {
        // The blur in the picture's pixels: MASK_SIGMA, or as many as it has on the screen where
        // those are fewer, in quarters (the last four bits of the key), so that the picture is
        // never larger than what it is drawn over. Below three quarters of a pixel Android's
        // blur filter has no radius left to take.
        val onScreen = sigma * scale
        val quarters = if (onScreen >= MASK_SIGMA) 0 else (onScreen * 4f + 0.5f).toInt().coerceAtMost(15)
        if (onScreen < MASK_SIGMA && quarters < 3) return false
        val maskSigma = if (quarters == 0) MASK_SIGMA else quarters / 4f
        val unit = maskSigma / sigma
        val largest = max(max(topLeft, topRight), max(bottomRight, bottomLeft))
        if (largest == 0f) return false
        val reach = 3f * sigma
        // What Android has a formula for: a box whose straight edges are longer than the blur is
        // wide (the test its renderer makes, in logical pixels here). It has one for a circle
        // too, but works it out for each circle on its own: forty blurred drops on a pane cost
        // more that way than from their pictures.
        val sameCorners = topLeft == topRight && topRight == bottomRight && bottomRight == bottomLeft
        if (sameCorners && width > 2f * largest + 2f * reach && height > 2f * largest + 2f * reach) return false
        // The shape's size and corners in halves of the picture's pixels: shapes of nearly the
        // same proportions share a picture, which is stretched to the size of each.
        val w = (width * unit * 2f + 0.5f).toInt().coerceAtLeast(1)
        val h = (height * unit * 2f + 0.5f).toInt().coerceAtLeast(1)
        if (w > MASK_LIMIT || h > MASK_LIMIT) return false
        val a = (min(topLeft, min(width, height) / 2f) * unit * 2f + 0.5f).toInt()
        val b = (min(topRight, min(width, height) / 2f) * unit * 2f + 0.5f).toInt()
        val c = (min(bottomRight, min(width, height) / 2f) * unit * 2f + 0.5f).toInt()
        val d = (min(bottomLeft, min(width, height) / 2f) * unit * 2f + 0.5f).toInt()
        val key = w.toLong() or (h.toLong() shl 10) or (a.toLong() shl 20) or (b.toLong() shl 30) or
            (c.toLong() shl 40) or (d.toLong() shl 50) or (quarters.toLong() shl 60)
        val mask = softMasks.get(key) ?: softMask(w / 2f, h / 2f, a / 2f, b / 2f, c / 2f, d / 2f, maskSigma).also {
            if (softMasks.size() >= MASK_COUNT || maskBytes > MASK_BYTES) {
                softMasks.clear()
                maskBytes = 0
            }
            softMasks.put(key, it)
            maskBytes += it.width * it.height
        }
        // The picture has MASK_MARGIN pixels around the shape, which is (w / 2, h / 2) in it.
        val px = width / (w / 2f)
        val py = height / (h / 2f)
        rect.set(x - MASK_MARGIN * px, y - MASK_MARGIN * py, x + width + MASK_MARGIN * px, y + height + MASK_MARGIN * py)
        canvas.drawBitmap(mask, null, rect, paint)
        return true
    }

    /** The picture of a rounded box of the given size and corners, blurred by [sigma] pixels, as its opacity. */
    private fun softMask(
        width: Float, height: Float, topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float, sigma: Float,
    ): Bitmap {
        val mask = Bitmap.createBitmap(
            ceil(width).toInt() + 2 * MASK_MARGIN, ceil(height).toInt() + 2 * MASK_MARGIN, Bitmap.Config.ALPHA_8,
        )
        maskPath.rewind()
        inner.set(MASK_MARGIN.toFloat(), MASK_MARGIN.toFloat(), MASK_MARGIN + width, MASK_MARGIN + height)
        fillRadii(topLeft, topRight, bottomRight, bottomLeft)
        maskPath.addRoundRect(inner, radii, AndroidPath.Direction.CW)
        maskPaint.color = 0xFF000000.toInt()
        maskPaint.maskFilter = BlurMaskFilter((sigma - 0.5f) / 0.57735f, BlurMaskFilter.Blur.NORMAL)
        Canvas(mask).drawPath(maskPath, maskPaint)
        maskPaint.maskFilter = null
        return mask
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
            glyphPaint.maskFilter = blur(blur / 2f)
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
        val canvas = target()
        resetPaint()
        paint.color = 0xFF000000.toInt()
        if (filter != null) paint.colorFilter = filter
        canvas.save()
        if (topLeft != 0f || topRight != 0f || bottomRight != 0f || bottomLeft != 0f) {
            canvas.clipPath(roundRect(x, y, width, height, topLeft, topRight, bottomRight, bottomLeft))
        }
        source.set(sourceX.toInt(), sourceY.toInt(), (sourceX + sourceWidth).toInt(), (sourceY + sourceHeight).toInt())
        rect.set(x, y, x + width, y + height)
        canvas.drawBitmap(image.platformImage as Bitmap, source, rect, paint)
        canvas.restore()
        paint.colorFilter = null
    }

    /** The filter that keeps of a picture only its shape, in [color]; the last one is kept, as icons beside each other share it. */
    private fun tinting(color: Color): ColorFilter {
        val last = tintFilter
        if (last != null && tintColor == color) return last
        return PorterDuffColorFilter(color.argb, PorterDuff.Mode.SRC_IN).also {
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
        // Android adds the last column to channels that count to 255.
        val m = matrix.toFloatArray()
        for (row in 0 until 4) m[row * 5 + 4] *= 255f
        return ColorMatrixColorFilter(m).also { colorFilters[matrix] = it }
    }

    override fun vector(
        path: Path,
        x: Float, y: Float, scaleX: Float, scaleY: Float,
        fill: Color, stroke: Color, strokeWidth: Float,
    ) {
        // A path of one straight stroke is drawn as a line, without a path object of Android's.
        if (fill.isTransparent && scaleX == 1f && scaleY == 1f && path.blur == 0f && path.verbCount == 2 &&
            path.verb(0) == Path.Verb.Move && path.verb(1) == Path.Verb.Line
        ) {
            val p = path.coordinates
            line(x + p[0], y + p[1], x + p[2], y + p[3], stroke, strokeWidth)
            return
        }
        val canvas = target()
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
            strokePaint(stroke, strokeWidth)
            paint.maskFilter = softEdge(path)
            canvas.drawPath(native, paint)
        }
        canvas.restore()
    }

    override fun path(path: Path, x: Float, y: Float, paint: PathPaint) {
        val gradient = paint.gradient
        if (gradient == null && paint.color.isTransparent) return
        val canvas = target()
        canvas.save()
        canvas.translate(x, y)
        var soft = false
        for (clip in paint.clips) {
            if (clip.isSoft) soft = true
            else canvas.clipPath(clip.platformClip as? AndroidPath ?: nativeClip(clip).also { clip.platformClip = it })
        }
        val native = native(path)
        // What soft clips leave is worked out in a layer of its own, no larger than the path.
        val bounds = if (soft) RectF() else null
        if (bounds != null) {
            native.computeBounds(bounds, true)
            bounds.inset(-1.5f * path.blur - 2f, -1.5f * path.blur - 2f)
            canvas.saveLayer(bounds, null)
        }
        resetPaint()
        if (gradient == null || !gradient.hasExtent) {
            this.paint.color = (if (gradient == null) paint.color else gradient.stops.last().color).argb
        } else {
            this.paint.color = 0xFF000000.toInt()
            this.paint.shader = shader(gradient)
        }
        this.paint.maskFilter = softEdge(path)
        canvas.drawPath(native, this.paint)
        if (bounds != null) {
            for (clip in paint.clips) if (clip.isSoft) softClip(canvas, clip, bounds)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun softEdge(path: Path): BlurMaskFilter? = if (path.blur > 0f) blur(path.blur / 2f) else null

    /** Leaves of what is drawn within [bounds] so far what [clip] lets through: a canvas has no soft clip. */
    private fun softClip(canvas: Canvas, clip: PathClip, bounds: RectF) {
        if (clip.shapes.isEmpty() && clip.holes.size == 1) return cover(canvas, clip.holes[0], CUT)
        canvas.saveLayer(bounds, Paint().apply { xfermode = KEEP })
        for (shape in clip.shapes) cover(canvas, shape, null)
        for (hole in clip.holes) {
            canvas.saveLayer(bounds, null)
            canvas.drawColor(0xFF000000.toInt())
            cover(canvas, hole, CUT)
            canvas.restore()
        }
        canvas.restore()
    }

    private fun cover(canvas: Canvas, path: Path, mode: PorterDuffXfermode?) {
        resetPaint()
        paint.color = 0xFF000000.toInt()
        paint.xfermode = mode
        paint.maskFilter = softEdge(path)
        canvas.drawPath(native(path), paint)
        paint.xfermode = null
    }

    private fun shader(gradient: PathGradient): Shader {
        val stops = gradient.stops
        // Android refuses a gradient of one colour.
        val count = max(2, stops.size)
        val colors = IntArray(count) { stops[min(it, stops.size - 1)].color.argb }
        val positions = FloatArray(count) { stops[min(it, stops.size - 1)].position }
        val shader = if (gradient.isRadial) {
            RadialGradient(0f, 0f, 1f, colors, positions, Shader.TileMode.CLAMP)
        } else {
            AndroidLinearGradient(0f, 0f, 1f, 0f, colors, positions, Shader.TileMode.CLAMP)
        }
        val map = Matrix()
        map.setValues(floatArrayOf(gradient.a, gradient.c, gradient.tx, gradient.b, gradient.d, gradient.ty, 0f, 0f, 1f))
        shader.setLocalMatrix(map)
        return shader
    }

    /** The shape of what [clip] lets through. What lies outside a hole is a very large box without it. */
    private fun nativeClip(clip: PathClip): AndroidPath {
        val inside = AndroidPath()
        for (shape in clip.shapes) inside.op(native(shape), AndroidPath.Op.UNION)
        for (hole in clip.holes) {
            val outside = AndroidPath().apply { addRect(-FAR, -FAR, FAR, FAR, AndroidPath.Direction.CW) }
            outside.op(native(hole), AndroidPath.Op.DIFFERENCE)
            inside.op(outside, AndroidPath.Op.UNION)
        }
        return inside
    }

    private fun native(path: Path): AndroidPath =
        path.platformPath as? AndroidPath ?: buildPath(path).also { path.platformPath = it }

    // A path object for each of a few hundred streaks of rain, made anew in every frame since
    // they move, cost the UI thread more than everything else such a frame draws.
    override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Color, width: Float) {
        if (color.isTransparent) return
        val canvas = target()
        val dx = x1 - x0
        val dy = y1 - y0
        val length = sqrt(dx * dx + dy * dy)
        val half = width / 2f
        // With its round ends the stroke is a pill along the line. Turned into place, a
        // pill is drawn from a formula, many of them in one go; a line with round ends
        // goes the way of any path, worked out one by one on the render thread.
        resetPaint()
        paint.color = color.argb
        canvas.save()
        canvas.rotate(atan2(dy, dx) * 180f / PI.toFloat(), x0, y0)
        canvas.drawRoundRect(x0 - half, y0 - half, x0 + length + half, y0 + half, half, half, paint)
        canvas.restore()
    }

    override fun circle(centerX: Float, centerY: Float, radius: Float, color: Color) {
        if (color.isTransparent) return
        resetPaint()
        paint.color = color.argb
        target().drawRoundRect(
            centerX - radius, centerY - radius, centerX + radius, centerY + radius, radius, radius, paint,
        )
    }

    private fun strokePaint(stroke: Color, strokeWidth: Float) {
        resetPaint()
        paint.color = stroke.argb
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = strokeWidth
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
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

    override fun pushLayer(opacity: Float, blend: BlendMode) {
        val paint = Paint()
        paint.alpha = (opacity * 255f).toInt().coerceIn(0, 255)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            paint.blendMode = when (blend) {
                BlendMode.Normal -> AndroidBlendMode.SRC_OVER
                BlendMode.Multiply -> AndroidBlendMode.MULTIPLY
                BlendMode.Screen -> AndroidBlendMode.SCREEN
                BlendMode.Overlay -> AndroidBlendMode.OVERLAY
                BlendMode.Darken -> AndroidBlendMode.DARKEN
                BlendMode.Lighten -> AndroidBlendMode.LIGHTEN
                BlendMode.ColorDodge -> AndroidBlendMode.COLOR_DODGE
                BlendMode.ColorBurn -> AndroidBlendMode.COLOR_BURN
                BlendMode.HardLight -> AndroidBlendMode.HARD_LIGHT
                BlendMode.SoftLight -> AndroidBlendMode.SOFT_LIGHT
                BlendMode.Difference -> AndroidBlendMode.DIFFERENCE
                BlendMode.Exclusion -> AndroidBlendMode.EXCLUSION
                BlendMode.Hue -> AndroidBlendMode.HUE
                BlendMode.Saturation -> AndroidBlendMode.SATURATION
                BlendMode.Color -> AndroidBlendMode.COLOR
                BlendMode.Luminosity -> AndroidBlendMode.LUMINOSITY
                BlendMode.Add -> AndroidBlendMode.PLUS
                BlendMode.Mask, BlendMode.MaskByBrightness -> AndroidBlendMode.DST_IN
                BlendMode.Cut, BlendMode.CutByBrightness -> AndroidBlendMode.DST_OUT
            }
        } else {
            // What Android 9 and older have. Their "multiply" leaves nothing where only one of
            // the two has a colour, so it is not among them.
            val mode = when (blend) {
                BlendMode.Screen -> PorterDuff.Mode.SCREEN
                BlendMode.Overlay -> PorterDuff.Mode.OVERLAY
                BlendMode.Darken -> PorterDuff.Mode.DARKEN
                BlendMode.Lighten -> PorterDuff.Mode.LIGHTEN
                BlendMode.Add -> PorterDuff.Mode.ADD
                BlendMode.Mask, BlendMode.MaskByBrightness -> PorterDuff.Mode.DST_IN
                BlendMode.Cut, BlendMode.CutByBrightness -> PorterDuff.Mode.DST_OUT
                else -> null
            }
            if (mode != null) paint.xfermode = PorterDuffXfermode(mode)
        }
        val byBrightness = blend == BlendMode.MaskByBrightness || blend == BlendMode.CutByBrightness
        if (byBrightness) paint.colorFilter = brightnessAsAlpha
        target().saveLayer(null, paint)
        // The filter sees colours without their alpha: over black, what is see-through is darker.
        if (byBrightness) target().drawColor(android.graphics.Color.BLACK)
    }

    override fun popLayer() { target().restore() }

    override fun platformView(key: Any, x: Float, y: Float, width: Float, height: Float) {
        inPlace?.invoke(target(), key, x, y)
    }

    private val vertexPaint = Paint().apply { color = Color.White.argb }
    private val picturePaint = Paint().apply { color = Color.White.argb; isFilterBitmap = true }
    private val pictureShaders = WeakHashMap<TrianglePicture, BitmapShader>()

    private fun same(a: Finish?, b: Finish?): Boolean = if (a == null || b == null) a === b else FinishShader.together(a, b)

    // The [FinishDrawing]s of what is drawn with a finish, by the arrays it comes in: one 3D
    // scene has one or two. Android before 13 does not know the class.
    private val finishes = WeakHashMap<TrianglePictures, Any>()

    override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?, pictures: TrianglePictures?) {
        // Before Android 10 a hardware canvas draws no vertices, and each triangle takes one colour.
        if (pictures == null || (Build.VERSION.SDK_INT < 29 && target().isHardwareAccelerated)) return triangles(xy, colors, count, x, y)
        val canvas = target()
        canvas.save()
        canvas.translate(x, y)
        // Drawn in order, those that follow each other with the same picture and finish at once.
        val light = if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated) pictures.finishLight else null
        var from = 0
        while (from < count) {
            val picture = pictures.pictures[from]
            var to = from + 1
            val finish = if (light != null) pictures.finishes[from] else null
            while (to < count && pictures.pictures[to] === picture && (light == null || same(finish, pictures.finishes[to]))) to++
            val numbers = (to - from) * 6
            if (finish != null && Build.VERSION.SDK_INT >= 33) {
                val drawn = finishes.getOrPut(pictures) { FinishDrawing { pictureShaders.getOrPut(it) { shaderOf(it) } } } as FinishDrawing
                picturePaint.shader = drawn.shader(finish, picture, pictures, count)
                canvas.drawVertices(
                    Canvas.VertexMode.TRIANGLES, numbers, xy, from * 6, drawn.places, from * 6, drawn.white, 0, null, 0, 0, picturePaint,
                )
            } else if (picture == null) {
                // The places mean nothing without a shader, but Android wants some: it adds the
                // offset to the array's address even where there is none, and reads there.
                canvas.drawVertices(
                    Canvas.VertexMode.TRIANGLES, numbers, xy, from * 6, pictures.places, from * 6, colors, from * 3, null, 0, 0, vertexPaint,
                )
            } else {
                picturePaint.shader = pictureShaders.getOrPut(picture) { shaderOf(picture) }
                picturePaint.isFilterBitmap = picture.smooth
                canvas.drawVertices(
                    Canvas.VertexMode.TRIANGLES, numbers, xy, from * 6, pictures.places, from * 6, pictures.light, from * 3, null, 0, 0, picturePaint,
                )
            }
            from = to
        }
        picturePaint.shader = null
        canvas.restore()
    }

    /** [picture] one unit wide and high, as its places count, and smaller copies of it for when it is far away. */
    private fun shaderOf(picture: TrianglePicture): BitmapShader {
        val bitmap = picture.image.platformImage as Bitmap
        if (picture.smooth) bitmap.setHasMipMap(true)
        return BitmapShader(bitmap, tileOf(picture.repeatX), tileOf(picture.repeatY)).apply {
            setLocalMatrix(Matrix().apply { setScale(1f / bitmap.width, 1f / bitmap.height) })
            // Read by a finish's program there is no paint that says it.
            if (Build.VERSION.SDK_INT >= 33) filterMode = if (picture.smooth) BitmapShader.FILTER_MODE_LINEAR else BitmapShader.FILTER_MODE_NEAREST
        }
    }

    private fun tileOf(repeat: PictureRepeat): Shader.TileMode = when (repeat) {
        PictureRepeat.Clamp -> Shader.TileMode.CLAMP
        PictureRepeat.Repeat -> Shader.TileMode.REPEAT
        PictureRepeat.Mirror -> Shader.TileMode.MIRROR
    }

    // The triangles that come with an edition, recorded, by their coordinates' array.
    private val keptTriangles = WeakHashMap<FloatArray, KeptTriangles>()

    /**
     * Triangles that are what they were in the frame before are recorded once: to draw them
     * anew, the system copies their arrays in every frame, on the thread that takes the touches.
     * Those of a scene that moves are new in every frame while nothing else goes on, and drawn
     * as they are then; in a page that scrolls the same come several times.
     */
    override fun triangles(
        xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?, pictures: TrianglePictures?, edition: Int,
    ) {
        val canvas = target()
        if (edition == 0 || count == 0 || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !canvas.isHardwareAccelerated) {
            return triangles(xy, colors, count, x, y, depths, pictures)
        }
        val kept = keptTriangles.getOrPut(xy) { KeptTriangles() }
        kept.take(edition, count, pictures)
        if (!kept.holds) {
            if (!kept.worthIt) return triangles(xy, colors, count, x, y, depths, pictures)
            val into = kept.record()
            try { drawing(into) { triangles(xy, colors, count, 0f, 0f, depths, pictures) } } finally {
                this.canvas = canvas
                kept.recorded()
            }
        }
        canvas.save()
        canvas.translate(x, y)
        kept.draw(canvas)
        canvas.restore()
    }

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

    private companion object {
        /** Black with as much alpha as a colour is bright, for [BlendMode.MaskByBrightness]. */
        val brightnessAsAlpha = ColorMatrixColorFilter(
            floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0.2126f, 0.7152f, 0.0722f, 0f, 0f),
        )

        /** Farther than anything a window shows, for what has no edge. */
        const val FAR = 1e5f

        const val KEPT_BLURS = 64

        // What a soft clip is made of: what is drawn stays only under it, or only beside it.
        val KEEP = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        val CUT = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)

        /** How many colour filters are kept before all are let go. */
        const val KEPT_COLOR_FILTERS = 32

        // Pixels of a kept blur's picture per sigma: drawn larger with straight lines between
        // its pixels, it is within a third of a hundredth of the blur itself.
        const val MASK_SIGMA = 4f

        // The picture's rim around the shape: three sigmas, where a blur has faded, and one more.
        const val MASK_MARGIN = 13

        // The longest side of a shape in halves of the picture's pixels, which the key has ten
        // bits for: a longer one is blurred as before.
        const val MASK_LIMIT = 1023

        // How many pictures are kept, and how many bytes of them (one a pixel); beyond either
        // all are dropped and made again as needed.
        const val MASK_COUNT = 256
        const val MASK_BYTES = 4 shl 20
    }

    private fun buildPath(source: Path): AndroidPath {
        val result = AndroidPath()
        if (source.isEvenOdd) result.fillType = AndroidPath.FillType.EVEN_ODD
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

/** Triangles of a scene as the system records them, to be drawn again without giving it their arrays. */
@TargetApi(Build.VERSION_CODES.Q)
private class KeptTriangles {
    // Without a size of its own: what it draws is clipped as if it were drawn in its place.
    private val node = RenderNode("kpui triangles").apply { setPosition(0, 0, 1, 1); setClipToBounds(false) }
    private var edition = 0
    private var count = 0
    private var pictures: TrianglePictures? = null

    // How often they were drawn as they are, and whether those before them were more than once.
    private var drawn = 0
    private var cameAgain = false

    /** Whether they are recorded. The system may drop them to save memory. */
    val holds: Boolean get() = node.hasDisplayList()

    /** Whether they are worth recording: they come for the second time, or those before them did. */
    val worthIt: Boolean get() = drawn > 1 || cameAgain

    /** Says which triangles are drawn now; what is recorded of others is dropped. */
    fun take(edition: Int, count: Int, pictures: TrianglePictures?) {
        if (this.edition == edition && this.count == count && this.pictures === pictures) {
            drawn++
            return
        }
        cameAgain = drawn > 1
        drawn = 1
        this.edition = edition
        this.count = count
        this.pictures = pictures
        if (node.hasDisplayList()) node.discardDisplayList()
    }

    fun record(): Canvas = node.beginRecording(1, 1)

    fun recorded() = node.endRecording()

    fun draw(canvas: Canvas) = canvas.drawRenderNode(node)
}

/** A stretch of a scene as the system records it, to be drawn again elsewhere without going through its operations. */
@TargetApi(Build.VERSION_CODES.S)
private class KeptPiece {
    // Without a size of its own, as KeptTriangles.
    private val node = RenderNode("kpui piece").apply { setPosition(0, 0, 1, 1); setClipToBounds(false) }

    /** How far the piece had moved when it was recorded: not at all, unless the system dropped it in between. */
    var movedX = 0f
        private set
    var movedY = 0f
        private set

    /** Whether it is recorded. The system may drop it to save memory. */
    val holds: Boolean get() = node.hasDisplayList()

    fun record(piece: ScenePiece): Canvas {
        movedX = piece.movedX
        movedY = piece.movedY
        return node.beginRecording(1, 1)
    }

    fun recorded() = node.endRecording()

    fun draw(canvas: Canvas) = canvas.drawRenderNode(node)
}

/** A picture of a part of a window that the system keeps on the GPU: a render node with a layer. */
@TargetApi(Build.VERSION_CODES.Q)
private class KeptPicture(name: String) {
    private val node = RenderNode(name).apply { setUseCompositingLayer(true, null) }
    private var edition = 0
    private var scale = 0f

    /** Whether the picture is there and what it should show. The system may drop it to save memory. */
    fun holds(edition: Int, width: Int, height: Int, scale: Float): Boolean =
        node.hasDisplayList() && this.edition == edition && this.scale == scale && node.width == width && node.height == height

    /** The canvas to draw the picture on, in logical pixels, until [recorded]. */
    fun record(edition: Int, width: Int, height: Int, scale: Float): Canvas {
        this.edition = edition
        this.scale = scale
        node.setPosition(0, 0, width, height)
        val canvas = node.beginRecording(width, height)
        canvas.scale(scale, scale)
        return canvas
    }

    fun recorded() = node.endRecording()

    fun draw(canvas: Canvas) = canvas.drawRenderNode(node)

    fun drop() {
        if (node.hasDisplayList()) node.discardDisplayList()
    }
}
