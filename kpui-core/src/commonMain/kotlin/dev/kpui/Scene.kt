package dev.kpui

import kotlin.math.abs
import kotlin.math.round

/**
 * A decoded bitmap. [platformImage] is the native object (a Skia `Image` on desktop, a `Bitmap`
 * on Android); create instances with [decodeImage].
 */
class Image(val width: Int, val height: Int, val platformImage: Any)

/** Decodes PNG, JPEG, WebP, ... bytes into an [Image]. */
expect fun decodeImage(bytes: ByteArray): Image

/**
 * What a frame draws, as a flat display list. Elements append operations while painting and a
 * platform [SceneRenderer] replays them. Keeping this layer between elements and the graphics
 * API is what lets a different backend (for example a custom GPU renderer) be swapped in.
 */
class Scene {
    val ops = ArrayList<DrawOp>(256)

    fun clear() = ops.clear()
    fun add(op: DrawOp) { ops.add(op) }

    /** Appends [ops] in order, e.g. what a cached view painted in an earlier frame. */
    fun addAll(ops: List<DrawOp>) { this.ops.addAll(ops) }
}

sealed interface DrawOp {
    /** A filled and/or bordered box with optional rounded corners. */
    class Quad(
        val bounds: Rect,
        val radii: Corners,
        val fill: Fill?,
        val borderWidths: Edges = Edges.Zero,
        val borderColor: Color = Color.Transparent,
    ) : DrawOp

    /** A drop shadow behind a box. */
    class Shadow(val bounds: Rect, val radii: Corners, val shadow: BoxShadow) : DrawOp

    class Text(val layout: TextLayout, val x: Float, val y: Float) : DrawOp

    class Picture(val image: Image, val bounds: Rect, val source: Rect, val radii: Corners) : DrawOp

    /** [path] is drawn translated to ([x], [y]) and scaled by ([scaleX], [scaleY]). */
    class Vector(
        val path: Path,
        val x: Float,
        val y: Float,
        val scaleX: Float,
        val scaleY: Float,
        val fill: Color?,
        val stroke: Color?,
        val strokeWidth: Float,
    ) : DrawOp

    /** Restricts drawing to [bounds] until the matching [PopClip]. */
    class PushClip(val bounds: Rect, val radii: Corners) : DrawOp
    data object PopClip : DrawOp

    /** Draws everything up to the matching [PopLayer] as a group with the given [opacity]. */
    class PushLayer(val opacity: Float) : DrawOp
    data object PopLayer : DrawOp
}

/**
 * The same operation, drawn ([dx], [dy]) further right and down, for a window with [scale]
 * device pixels per logical pixel. The distance must be a whole number of device pixels.
 *
 * Elements put most edges on device pixels, and a renderer treats a coordinate a hair below a
 * pixel differently from one on it. So a coordinate that was on a pixel is put on the pixel it
 * moves to, with the exact value painting it there would give, instead of the rounded sum.
 */
internal fun DrawOp.translated(dx: Float, dy: Float, scale: Float): DrawOp = when (this) {
    is DrawOp.Quad -> DrawOp.Quad(bounds.moved(dx, dy, scale), radii, fill, borderWidths, borderColor)
    is DrawOp.Shadow -> DrawOp.Shadow(bounds.moved(dx, dy, scale), radii, shadow)
    is DrawOp.Text -> DrawOp.Text(layout, shifted(x, dx, scale), shifted(y, dy, scale))
    is DrawOp.Picture -> DrawOp.Picture(image, bounds.moved(dx, dy, scale), source, radii)
    is DrawOp.Vector ->
        DrawOp.Vector(path, shifted(x, dx, scale), shifted(y, dy, scale), scaleX, scaleY, fill, stroke, strokeWidth)
    is DrawOp.PushClip -> DrawOp.PushClip(bounds.moved(dx, dy, scale), radii)
    DrawOp.PopClip, is DrawOp.PushLayer, DrawOp.PopLayer -> this
}

private const val ON_PIXEL = 0.001f

private fun shifted(coordinate: Float, distance: Float, scale: Float): Float {
    val sum = coordinate + distance
    val pixels = sum * scale
    val nearest = round(pixels)
    return if (abs(pixels - nearest) < ON_PIXEL) nearest / scale else sum
}

private fun Rect.moved(dx: Float, dy: Float, scale: Float): Rect {
    val left = shifted(x, dx, scale)
    val top = shifted(y, dy, scale)
    // `Window.snap` derives the size of a box from its snapped edges; so does this.
    val right = shifted(x + width, dx, scale)
    val bottom = shifted(y + height, dy, scale)
    return Rect(
        left, top,
        if (right != x + width + dx) right - left else width,
        if (bottom != y + height + dy) bottom - top else height,
    )
}

/** Replays a [Scene] onto a platform canvas. */
interface SceneRenderer {
    fun render(scene: Scene)
}
