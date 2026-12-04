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
 *
 * The operations are not objects. Their numbers sit side by side in arrays that the scene keeps
 * from frame to frame, so a frame that draws as much as the one before allocates nothing here:
 * one byte per operation for its kind, its geometry in a `FloatArray`, colours in an `IntArray`
 * and what cannot be a number (a glyph run, a path, an image, a gradient) in an object array.
 * Write with [quad], [text] and their siblings, read with [replay]. [ops] gives the same content
 * as [DrawOp] objects for tests and tools.
 */
@ExperimentalKpuiApi
class Scene {
    internal var kinds = NO_BYTES
    internal var floats = NO_FLOATS
    internal var ints = NO_INTS
    internal var objects = NO_OBJECTS
    internal var floatCount = 0
    internal var intCount = 0
    internal var objectCount = 0

    /** Number of operations. */
    var size = 0
        private set

    /** Removes all operations and keeps the memory for the next frame. */
    fun clear() {
        // References must go, or the scene would keep layouts and images of old frames alive.
        objects.fill(null, 0, objectCount)
        size = 0
        floatCount = 0
        intCount = 0
        objectCount = 0
    }

    /** Drops what was appended since the counters had the given values. */
    internal fun truncate(opCount: Int, floatsKept: Int, intsKept: Int, objectsKept: Int) {
        objects.fill(null, objectsKept, objectCount)
        size = opCount
        floatCount = floatsKept
        intCount = intsKept
        objectCount = objectsKept
    }

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    /** A filled and/or bordered box with optional rounded corners. */
    fun quad(
        bounds: Rect,
        radii: Corners,
        fill: Fill?,
        borderWidths: Edges = Edges.Zero,
        borderColor: Color = Color.Transparent,
    ) {
        val at = begin(QUAD)
        putRect(at, bounds)
        putCorners(at + 4, radii)
        val f = floats
        f[at + 8] = borderWidths.top
        f[at + 9] = borderWidths.right
        f[at + 10] = borderWidths.bottom
        f[at + 11] = borderWidths.left
        ints[intCount++] = borderColor.argb
        objects[objectCount++] = fill
    }

    /** A drop shadow behind a box. */
    fun shadow(bounds: Rect, radii: Corners, shadow: BoxShadow) {
        val at = begin(SHADOW)
        putRect(at, bounds)
        putCorners(at + 4, radii)
        objects[objectCount++] = shadow
    }

    /**
     * A laid-out text with its top-left corner at ([x], [y]). A [ShapedTextLayout] is written as
     * what it consists of, [glyphs] and the lines under or through them; any other layout is
     * one operation that only the renderer of its platform can draw.
     */
    fun text(layout: TextLayout, x: Float, y: Float) {
        if (layout is ShapedTextLayout) {
            layout.paint(this, x, y)
            return
        }
        val at = begin(TEXT)
        floats[at] = x
        floats[at + 1] = y
        objects[objectCount++] = layout
    }

    /** The glyphs of [run] in [color], the run starting at [x] with its baseline at [y]. */
    fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color) = glyphs(run, x, y, 0f, 0f, color)

    /**
     * Glyphs at ([offsetX], [offsetY]) from the corner ([x], [y]) of the text they belong to.
     * The two are kept apart because the corner is on a device pixel and the run is not: the
     * baseline of a line can be exactly half a pixel below it, where the last bit of a float
     * decides which way the glyphs are rounded. A cached view that moves must end up with the
     * very numbers painting it anew gives, which [translate] can promise for the corner only.
     */
    internal fun glyphs(run: GlyphRun, x: Float, y: Float, offsetX: Float, offsetY: Float, color: Color) {
        val at = begin(GLYPHS)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = offsetX
        f[at + 3] = offsetY
        ints[intCount++] = color.argb
        objects[objectCount++] = run
    }

    /** A plain box, for callers that have its numbers and would make a [Rect] only to pass them. */
    internal fun fill(x: Float, y: Float, width: Float, height: Float, fill: Fill) {
        val at = begin(QUAD)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = width
        f[at + 3] = height
        f.fill(0f, at + 4, at + 12)
        ints[intCount++] = Color.Transparent.argb
        objects[objectCount++] = fill
    }

    /** The part [source] of [image], scaled into [bounds]. */
    fun picture(image: Image, bounds: Rect, source: Rect, radii: Corners) {
        val at = begin(PICTURE)
        putRect(at, bounds)
        putRect(at + 4, source)
        putCorners(at + 8, radii)
        objects[objectCount++] = image
    }

    /**
     * [path], drawn translated to ([x], [y]) and scaled by ([scaleX], [scaleY]). A `null` or
     * transparent [fill] or [stroke] leaves that part out.
     */
    fun vector(
        path: Path,
        x: Float,
        y: Float,
        scaleX: Float,
        scaleY: Float,
        fill: Color?,
        stroke: Color?,
        strokeWidth: Float,
    ) {
        val at = begin(VECTOR)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = scaleX
        f[at + 3] = scaleY
        f[at + 4] = strokeWidth
        ints[intCount++] = (fill ?: Color.Transparent).argb
        ints[intCount++] = (stroke ?: Color.Transparent).argb
        objects[objectCount++] = path
    }

    /** Restricts drawing to [bounds] until the matching [popClip]. */
    fun pushClip(bounds: Rect, radii: Corners = Corners.Zero) {
        val at = begin(PUSH_CLIP)
        putRect(at, bounds)
        putCorners(at + 4, radii)
    }

    fun popClip() {
        begin(POP_CLIP)
    }

    /** Draws everything up to the matching [popLayer] as a group with the given [opacity]. */
    fun pushLayer(opacity: Float) {
        // `begin` may replace the array: it must run before the array is read.
        val at = begin(PUSH_LAYER)
        floats[at] = opacity
    }

    fun popLayer() {
        begin(POP_LAYER)
    }

    /** Appends [op]; the same as calling the function named after its kind. */
    fun add(op: DrawOp) {
        when (op) {
            is DrawOp.Quad -> quad(op.bounds, op.radii, op.fill, op.borderWidths, op.borderColor)
            is DrawOp.Shadow -> shadow(op.bounds, op.radii, op.shadow)
            is DrawOp.Text -> text(op.layout, op.x, op.y)
            is DrawOp.Glyphs -> glyphs(op.run, op.x, op.y, op.color)
            is DrawOp.Picture -> picture(op.image, op.bounds, op.source, op.radii)
            is DrawOp.Vector -> vector(op.path, op.x, op.y, op.scaleX, op.scaleY, op.fill, op.stroke, op.strokeWidth)
            is DrawOp.PushClip -> pushClip(op.bounds, op.radii)
            DrawOp.PopClip -> popClip()
            is DrawOp.PushLayer -> pushLayer(op.opacity)
            DrawOp.PopLayer -> popLayer()
        }
    }

    /** Makes room for one operation of [kind] and returns where its floats start. */
    private fun begin(kind: Int): Int {
        if (size == kinds.size) kinds = kinds.copyOf(grown(size, 1))
        kinds[size++] = kind.toByte()
        val at = floatCount
        val floatsNeeded = at + FLOATS[kind]
        if (floatsNeeded > floats.size) floats = floats.copyOf(grown(floats.size, floatsNeeded))
        floatCount = floatsNeeded
        if (intCount + INTS[kind] > ints.size) ints = ints.copyOf(grown(ints.size, intCount + INTS[kind]))
        if (objectCount + OBJECTS[kind] > objects.size) {
            objects = objects.copyOf(grown(objects.size, objectCount + OBJECTS[kind]))
        }
        return at
    }

    private fun putRect(at: Int, rect: Rect) {
        val f = floats
        f[at] = rect.x
        f[at + 1] = rect.y
        f[at + 2] = rect.width
        f[at + 3] = rect.height
    }

    private fun putCorners(at: Int, radii: Corners) {
        val f = floats
        f[at] = radii.topLeft
        f[at + 1] = radii.topRight
        f[at + 2] = radii.bottomRight
        f[at + 3] = radii.bottomLeft
    }

    // -----------------------------------------------------------------------------------------
    // Reading
    // -----------------------------------------------------------------------------------------

    /** Calls [visitor] for every operation in order. Allocates nothing. */
    fun replay(visitor: SceneVisitor) {
        val f = floats
        var at = 0
        var int = 0
        var obj = 0
        for (i in 0 until size) {
            val kind = kinds[i].toInt()
            when (kind) {
                QUAD -> visitor.quad(
                    f[at], f[at + 1], f[at + 2], f[at + 3],
                    f[at + 4], f[at + 5], f[at + 6], f[at + 7],
                    objects[obj] as Fill?,
                    f[at + 8], f[at + 9], f[at + 10], f[at + 11],
                    Color(ints[int]),
                )
                SHADOW -> visitor.shadow(
                    f[at], f[at + 1], f[at + 2], f[at + 3],
                    f[at + 4], f[at + 5], f[at + 6], f[at + 7],
                    objects[obj] as BoxShadow,
                )
                TEXT -> visitor.text(objects[obj] as TextLayout, f[at], f[at + 1])
                GLYPHS -> visitor.glyphs(
                    objects[obj] as GlyphRun, f[at] + f[at + 2], f[at + 1] + f[at + 3], Color(ints[int]),
                )
                PICTURE -> visitor.picture(
                    objects[obj] as Image,
                    f[at], f[at + 1], f[at + 2], f[at + 3],
                    f[at + 4], f[at + 5], f[at + 6], f[at + 7],
                    f[at + 8], f[at + 9], f[at + 10], f[at + 11],
                )
                VECTOR -> visitor.vector(
                    objects[obj] as Path,
                    f[at], f[at + 1], f[at + 2], f[at + 3],
                    Color(ints[int]), Color(ints[int + 1]), f[at + 4],
                )
                PUSH_CLIP -> visitor.pushClip(
                    f[at], f[at + 1], f[at + 2], f[at + 3],
                    f[at + 4], f[at + 5], f[at + 6], f[at + 7],
                )
                POP_CLIP -> visitor.popClip()
                PUSH_LAYER -> visitor.pushLayer(f[at])
                POP_LAYER -> visitor.popLayer()
            }
            at += FLOATS[kind]
            int += INTS[kind]
            obj += OBJECTS[kind]
        }
    }

    /**
     * The operations as objects, newly made on every call. Meant for tests and tools that want
     * to look at a scene; renderers use [replay].
     */
    val ops: List<DrawOp>
        get() {
            val result = ArrayList<DrawOp>(size)
            replay(object : SceneVisitor {
                override fun quad(
                    x: Float, y: Float, width: Float, height: Float,
                    topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
                    fill: Fill?,
                    borderTop: Float, borderRight: Float, borderBottom: Float, borderLeft: Float,
                    borderColor: Color,
                ) {
                    result.add(
                        DrawOp.Quad(
                            Rect(x, y, width, height), Corners(topLeft, topRight, bottomRight, bottomLeft), fill,
                            Edges(borderTop, borderRight, borderBottom, borderLeft), borderColor,
                        ),
                    )
                }

                override fun shadow(
                    x: Float, y: Float, width: Float, height: Float,
                    topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
                    shadow: BoxShadow,
                ) {
                    result.add(
                        DrawOp.Shadow(Rect(x, y, width, height), Corners(topLeft, topRight, bottomRight, bottomLeft), shadow),
                    )
                }

                override fun text(layout: TextLayout, x: Float, y: Float) {
                    result.add(DrawOp.Text(layout, x, y))
                }

                override fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color) {
                    result.add(DrawOp.Glyphs(run, x, y, color))
                }

                override fun picture(
                    image: Image,
                    x: Float, y: Float, width: Float, height: Float,
                    sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
                    topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
                ) {
                    result.add(
                        DrawOp.Picture(
                            image, Rect(x, y, width, height), Rect(sourceX, sourceY, sourceWidth, sourceHeight),
                            Corners(topLeft, topRight, bottomRight, bottomLeft),
                        ),
                    )
                }

                override fun vector(
                    path: Path,
                    x: Float, y: Float, scaleX: Float, scaleY: Float,
                    fill: Color, stroke: Color, strokeWidth: Float,
                ) {
                    result.add(
                        DrawOp.Vector(
                            path, x, y, scaleX, scaleY,
                            if (fill.isTransparent) null else fill, if (stroke.isTransparent) null else stroke, strokeWidth,
                        ),
                    )
                }

                override fun pushClip(
                    x: Float, y: Float, width: Float, height: Float,
                    topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
                ) {
                    result.add(DrawOp.PushClip(Rect(x, y, width, height), Corners(topLeft, topRight, bottomRight, bottomLeft)))
                }

                override fun popClip() { result.add(DrawOp.PopClip) }
                override fun pushLayer(opacity: Float) { result.add(DrawOp.PushLayer(opacity)) }
                override fun popLayer() { result.add(DrawOp.PopLayer) }
            })
            return result
        }

    // -----------------------------------------------------------------------------------------
    // Parts of a scene, kept by cached views
    // -----------------------------------------------------------------------------------------

    /**
     * Makes this scene a copy of what [source] holds from the given positions on, i.e. of what
     * was appended to it since its counters had those values.
     */
    internal fun assign(source: Scene, opStart: Int, floatStart: Int, intStart: Int, objectStart: Int) {
        objects.fill(null, 0, objectCount)
        size = source.size - opStart
        floatCount = source.floatCount - floatStart
        intCount = source.intCount - intStart
        objectCount = source.objectCount - objectStart
        // Exactly as large as needed: thousands of views keep one of these each.
        if (kinds.size < size) kinds = ByteArray(size)
        if (floats.size < floatCount) floats = FloatArray(floatCount)
        if (ints.size < intCount) ints = IntArray(intCount)
        if (objects.size < objectCount) objects = arrayOfNulls(objectCount)
        source.kinds.copyInto(kinds, 0, opStart, source.size)
        source.floats.copyInto(floats, 0, floatStart, source.floatCount)
        source.ints.copyInto(ints, 0, intStart, source.intCount)
        source.objects.copyInto(objects, 0, objectStart, source.objectCount)
    }

    /**
     * Appends the operations of [other] from [opFrom] to [opTo], whose floats, ints and objects
     * are the given ranges of its arrays: a part of a cached view's picture.
     */
    internal fun appendRange(
        other: Scene,
        opFrom: Int, opTo: Int,
        floatFrom: Int, floatTo: Int,
        intFrom: Int, intTo: Int,
        objectFrom: Int, objectTo: Int,
    ) {
        val ops = opTo - opFrom
        if (ops <= 0) return
        val floatsAdded = floatTo - floatFrom
        val intsAdded = intTo - intFrom
        val objectsAdded = objectTo - objectFrom
        if (size + ops > kinds.size) kinds = kinds.copyOf(grown(kinds.size, size + ops))
        if (floatCount + floatsAdded > floats.size) floats = floats.copyOf(grown(floats.size, floatCount + floatsAdded))
        if (intCount + intsAdded > ints.size) ints = ints.copyOf(grown(ints.size, intCount + intsAdded))
        if (objectCount + objectsAdded > objects.size) {
            objects = objects.copyOf(grown(objects.size, objectCount + objectsAdded))
        }
        other.kinds.copyInto(kinds, size, opFrom, opTo)
        other.floats.copyInto(floats, floatCount, floatFrom, floatTo)
        other.ints.copyInto(ints, intCount, intFrom, intTo)
        other.objects.copyInto(objects, objectCount, objectFrom, objectTo)
        size += ops
        floatCount += floatsAdded
        intCount += intsAdded
        objectCount += objectsAdded
    }

    /** Appends everything in [other]. */
    internal fun append(other: Scene) {
        if (other.size == 0) return
        if (size + other.size > kinds.size) kinds = kinds.copyOf(grown(kinds.size, size + other.size))
        if (floatCount + other.floatCount > floats.size) {
            floats = floats.copyOf(grown(floats.size, floatCount + other.floatCount))
        }
        if (intCount + other.intCount > ints.size) ints = ints.copyOf(grown(ints.size, intCount + other.intCount))
        if (objectCount + other.objectCount > objects.size) {
            objects = objects.copyOf(grown(objects.size, objectCount + other.objectCount))
        }
        other.kinds.copyInto(kinds, size, 0, other.size)
        other.floats.copyInto(floats, floatCount, 0, other.floatCount)
        other.ints.copyInto(ints, intCount, 0, other.intCount)
        other.objects.copyInto(objects, objectCount, 0, other.objectCount)
        size += other.size
        floatCount += other.floatCount
        intCount += other.intCount
        objectCount += other.objectCount
    }

    /**
     * Moves every operation ([dx], [dy]) further right and down, for a window with [scale]
     * device pixels per logical pixel. The distance must be a whole number of device pixels.
     *
     * Elements put most edges on device pixels, and a renderer treats a coordinate a hair below
     * a pixel differently from one on it. So a coordinate that was on a pixel is put on the
     * pixel it moves to, with the exact value painting it there would give, instead of the
     * rounded sum.
     */
    internal fun translate(dx: Float, dy: Float, scale: Float) {
        val f = floats
        var at = 0
        for (i in 0 until size) {
            val kind = kinds[i].toInt()
            when (kind) {
                QUAD, SHADOW, PICTURE, PUSH_CLIP -> {
                    val x = f[at]
                    val y = f[at + 1]
                    val width = f[at + 2]
                    val height = f[at + 3]
                    val left = shifted(x, dx, scale)
                    val top = shifted(y, dy, scale)
                    // `Window.snap` derives the size of a box from its snapped edges; so does this.
                    val right = shifted(x + width, dx, scale)
                    val bottom = shifted(y + height, dy, scale)
                    f[at] = left
                    f[at + 1] = top
                    if (right != x + width + dx) f[at + 2] = right - left
                    if (bottom != y + height + dy) f[at + 3] = bottom - top
                }
                TEXT, GLYPHS, VECTOR -> {
                    f[at] = shifted(f[at], dx, scale)
                    f[at + 1] = shifted(f[at + 1], dy, scale)
                }
            }
            at += FLOATS[kind]
        }
    }

    private fun shifted(coordinate: Float, distance: Float, scale: Float): Float {
        val sum = coordinate + distance
        val pixels = sum * scale
        val nearest = round(pixels)
        return if (abs(pixels - nearest) < ON_PIXEL) nearest / scale else sum
    }

    internal companion object {
        const val QUAD = 0
        const val SHADOW = 1
        const val TEXT = 2
        const val PICTURE = 3
        const val VECTOR = 4
        const val PUSH_CLIP = 5
        const val POP_CLIP = 6
        const val PUSH_LAYER = 7
        const val POP_LAYER = 8
        const val GLYPHS = 9

        /** How many floats, ints and objects an operation of each kind takes. */
        val FLOATS = intArrayOf(12, 8, 2, 12, 5, 8, 0, 1, 0, 4)
        val INTS = intArrayOf(1, 0, 0, 0, 2, 0, 0, 0, 0, 1)
        val OBJECTS = intArrayOf(1, 1, 1, 1, 1, 0, 0, 0, 0, 1)

        private const val ON_PIXEL = 0.001f

        private val NO_BYTES = ByteArray(0)
        private val NO_FLOATS = FloatArray(0)
        private val NO_INTS = IntArray(0)
        private val NO_OBJECTS = arrayOfNulls<Any>(0)

        private fun grown(current: Int, needed: Int): Int = maxOf(needed, current * 2, 16)
    }
}

/**
 * Receives the operations of a [Scene] one by one, as plain numbers; a renderer is one of
 * these. Rectangles come as x, y, width and height, corner radii clockwise from the top left,
 * border widths in the order top, right, bottom, left.
 */
@ExperimentalKpuiApi
interface SceneVisitor {
    /** A box. [fill] is `null` and [borderColor] transparent where there is nothing to draw. */
    fun quad(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        fill: Fill?,
        borderTop: Float, borderRight: Float, borderBottom: Float, borderLeft: Float,
        borderColor: Color,
    )

    /** A drop shadow behind the given box. */
    fun shadow(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        shadow: BoxShadow,
    )

    /** A text that only the platform that laid it out can draw, with its top-left corner at ([x], [y]). */
    fun text(layout: TextLayout, x: Float, y: Float)

    /** The glyphs of [run], which starts at [x] with its baseline at [y]. */
    fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color)

    /** The `source` part of [image], scaled into the box. */
    fun picture(
        image: Image,
        x: Float, y: Float, width: Float, height: Float,
        sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    )

    /** A path moved to ([x], [y]) and scaled. A transparent [fill] or [stroke] is not drawn. */
    fun vector(
        path: Path,
        x: Float, y: Float, scaleX: Float, scaleY: Float,
        fill: Color, stroke: Color, strokeWidth: Float,
    )

    /** Restricts drawing to the box until the matching [popClip]. */
    fun pushClip(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    )

    fun popClip()

    /** Draws everything up to the matching [popLayer] as a group with the given [opacity]. */
    fun pushLayer(opacity: Float)

    fun popLayer()
}

/**
 * One operation of a [Scene] as an object. A scene does not store these (see there); they are
 * what [Scene.ops] returns and what [Scene.add] accepts.
 */
@ExperimentalKpuiApi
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

    /** A text in the form its platform laid it out in; a [ShapedTextLayout] is drawn as [Glyphs]. */
    class Text(val layout: TextLayout, val x: Float, val y: Float) : DrawOp

    /**
     * Glyphs of one font: [run] says which, in what size and where, relative to ([x], [y]), the
     * start of the run on its baseline.
     */
    class Glyphs(val run: GlyphRun, val x: Float, val y: Float, val color: Color) : DrawOp {
        /** The characters the glyphs stand for. */
        val text: String get() = run.text.substring(run.start, run.end)
    }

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
@ExperimentalKpuiApi
interface SceneRenderer {
    fun render(scene: Scene)
}
