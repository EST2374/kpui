package dev.kpui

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

/** Replays a [Scene] onto a platform canvas. */
interface SceneRenderer {
    fun render(scene: Scene)
}
