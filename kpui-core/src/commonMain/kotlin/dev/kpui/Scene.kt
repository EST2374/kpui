package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

/**
 * A decoded bitmap. [platformImage] is the native object (a Skia `Image` on desktop, a `Bitmap`
 * on Android); create instances with [decodeImage].
 */
class Image(val width: Int, val height: Int, val platformImage: Any) {
    /**
     * The colour this picture is remembered by, for what goes with it: a soft light behind a
     * portrait, the background of a page that a cover heads. It is the hue that most of the
     * picture has, a strong colour counting more than a pale one, and strong enough to look like a
     * colour. `null` for a picture of greys, or one whose pixels cannot be read back.
     *
     * It is worked out when it is first asked for and kept from then on. That reads the whole
     * picture once, so ask for a large one's where it was decoded, not in `render`.
     */
    val mainColor: Color? by lazy { imagePixels(this)?.let(::mainColor) }

    /**
     * The colours of all its pixels as `0xAARRGGBB`, row after row from the top, with alpha apart from the
     * colours, or `null` if they cannot be read back. Each call makes an array of its own, four bytes for
     * each pixel, so a large picture's are for a background thread.
     */
    fun readPixels(): IntArray? = imagePixels(this)
}

/**
 * Decodes the bytes of an image file into an [Image]: PNG, JPEG and WebP on every platform, and
 * what else Skia or Android knows on the JVM and on Android. Throws an exception if it cannot.
 */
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
    ) = quad(bounds.x, bounds.y, bounds.width, bounds.height, radii, fill, borderWidths, borderColor)

    /** [quad] of a box given as numbers: a box that scrolls is at another place in every frame. */
    internal fun quad(
        x: Float, y: Float, width: Float, height: Float,
        radii: Corners,
        fill: Fill?,
        borderWidths: Edges,
        borderColor: Color,
    ) {
        val at = begin(QUAD)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = width
        f[at + 3] = height
        putCorners(at + 4, radii)
        f[at + 8] = borderWidths.top
        f[at + 9] = borderWidths.right
        f[at + 10] = borderWidths.bottom
        f[at + 11] = borderWidths.left
        ints[intCount++] = borderColor.argb
        objects[objectCount++] = fill
    }

    /** A drop shadow behind a box. */
    fun shadow(bounds: Rect, radii: Corners, shadow: BoxShadow) =
        shadow(bounds.x, bounds.y, bounds.width, bounds.height, radii, shadow)

    /** [shadow] of a box given as numbers. */
    internal fun shadow(x: Float, y: Float, width: Float, height: Float, radii: Corners, shadow: BoxShadow) {
        val at = begin(SHADOW)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = width
        f[at + 3] = height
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

    /**
     * The shadow of the glyphs of [run], drawn before them: the glyphs in [shadow]'s colour,
     * moved by its offset and blurred by its blur. The run starts at [x] with its baseline at [y].
     */
    fun glyphShadow(run: GlyphRun, x: Float, y: Float, shadow: TextShadow) = glyphShadow(run, x, y, 0f, 0f, shadow)

    /** [glyphShadow] with the run at ([offsetX], [offsetY]) from the text's corner, as [glyphs] has it. */
    internal fun glyphShadow(run: GlyphRun, x: Float, y: Float, offsetX: Float, offsetY: Float, shadow: TextShadow) {
        val at = begin(GLYPH_SHADOW)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = offsetX
        f[at + 3] = offsetY
        f[at + 4] = shadow.offsetX
        f[at + 5] = shadow.offsetY
        f[at + 6] = shadow.blur
        ints[intCount++] = shadow.color.argb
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

    /**
     * The border of a box whose corners all have [radius], [border] wide and in [color], with
     * nothing inside: for callers that have its numbers, as [fill] is.
     */
    internal fun ring(x: Float, y: Float, width: Float, height: Float, radius: Float, border: Float, color: Color) {
        val at = begin(QUAD)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = width
        f[at + 3] = height
        f.fill(radius, at + 4, at + 8)
        f.fill(border, at + 8, at + 12)
        ints[intCount++] = color.argb
        objects[objectCount++] = null
    }

    /**
     * A straight stroke of [width] with round ends from ([x0], [y0]) to ([x1], [y1]). Unlike a
     * [vector] of a path it makes and keeps no object, so a frame can have hundreds. [ops] shows
     * it as the [DrawOp.Vector] that looks the same.
     */
    fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Color, width: Float) =
        line(0f, 0f, x0, y0, x1, y1, color, width)

    /**
     * [line] between two points given from the corner ([x], [y]) of what it belongs to. The
     * corner is kept apart for the reason [glyphs] names: only it is on a device pixel.
     */
    internal fun line(x: Float, y: Float, x0: Float, y0: Float, x1: Float, y1: Float, color: Color, width: Float) {
        val at = begin(LINE)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = x0
        f[at + 3] = y0
        f[at + 4] = x1
        f[at + 5] = y1
        f[at + 6] = width
        ints[intCount++] = color.argb
    }

    /**
     * A filled circle around ([centerX], [centerY]), without an object as [line] is. [ops] shows
     * it as the [DrawOp.Quad] that looks the same.
     */
    fun circle(centerX: Float, centerY: Float, radius: Float, color: Color) = circle(0f, 0f, centerX, centerY, radius, color)

    /** [circle] around a point given from the corner ([x], [y]) of what it belongs to, as for [line]. */
    internal fun circle(x: Float, y: Float, centerX: Float, centerY: Float, radius: Float, color: Color) {
        val at = begin(CIRCLE)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = centerX
        f[at + 3] = centerY
        f[at + 4] = radius
        ints[intCount++] = color.argb
    }

    /** The part [source] of [image], scaled into [bounds]. */
    fun picture(image: Image, bounds: Rect, source: Rect, radii: Corners) =
        picture(image, bounds, source, radii, Color.Transparent.argb, null)

    /**
     * The shape of the part [source] of [image] in [tint], scaled into [bounds]: of the image
     * only how opaque it is counts, not its colours. With a transparent [tint] nothing is drawn.
     */
    fun picture(image: Image, bounds: Rect, source: Rect, radii: Corners, tint: Color) {
        if (!tint.isTransparent) picture(image, bounds, source, radii, tint.argb, null)
    }

    /** The part [source] of [image], scaled into [bounds], its colours changed as [filter] says. */
    fun picture(image: Image, bounds: Rect, source: Rect, radii: Corners, filter: ColorMatrix) =
        picture(image, bounds, source, radii, Color.Transparent.argb, filter.takeIf { it != ColorMatrix.Identity })

    /** A picture in the colour [tint], or where that is 0 in its own colours or what [filter] makes of them. */
    private fun picture(image: Image, bounds: Rect, source: Rect, radii: Corners, tint: Int, filter: ColorMatrix?) {
        val at = begin(PICTURE)
        putRect(at, bounds)
        putRect(at + 4, source)
        putCorners(at + 8, radii)
        ints[intCount++] = tint
        objects[objectCount++] = image
        objects[objectCount++] = filter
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

    /**
     * The inside of [path], moved to ([x], [y]), filled as [paint] says: with a gradient, or cut
     * by other paths. [ops] shows it as a [DrawOp.Vector] in the paint's plain colour.
     */
    fun path(path: Path, x: Float, y: Float, paint: PathPaint) {
        val at = begin(PATH)
        floats[at] = x
        floats[at + 1] = y
        objects[objectCount++] = path
        objects[objectCount++] = paint
    }

    /**
     * [count] triangles with their corners at ([x], [y]) plus the points in [xy] (six floats a
     * triangle: x and y of each corner) and a colour per corner in [colors] (three ARGB ints a
     * triangle), blended across each triangle. They are drawn in order, without anti-aliasing,
     * so that the triangles of a mesh meet without seams; whatever should be hidden must come
     * first. [PaintScope.scene3d] writes these.
     *
     * [depths], if given, holds a depth for each corner (three floats a triangle), from 0 for
     * the nearest to 1 for the furthest, blended across each triangle on the screen as its
     * colours are. A renderer with a depth buffer (the GPU renderer) then shows, of the
     * triangles of this operation that cover a pixel, the nearest there, the later one where
     * two are as near; triangles that cut through each other meet where they cross. The others
     * draw them in order, as without [depths]. Other operations are never hidden by these.
     *
     * The scene keeps the arrays, not copies: they must hold the same values until the scene
     * has been drawn and replaced, also for as long as a cached view keeps its picture, which
     * is until its elements paint again. Whoever writes them keeps one set per place it draws
     * and only refills it when that place paints again.
     */
    fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) = triangles(xy, colors, count, x, y, null)

    /** [triangles] with a depth for each corner in [depths], or none; see there. */
    fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?) =
        triangles(xy, colors, count, x, y, depths, null)

    /**
     * [triangles] some of which carry a picture ([TrianglePictures]), kept as the other arrays
     * are. [colors] then holds for those triangles too what to draw without it, the picture's
     * own colour at each corner included: a renderer that does not draw pictures on triangles
     * goes by them alone.
     */
    fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?, pictures: TrianglePictures?) {
        require(count >= 0 && xy.size >= count * 6 && colors.size >= count * 3) {
            "$count triangles need ${count * 6} coordinates and ${count * 3} colours"
        }
        require(depths == null || depths.size >= count * 3) { "$count triangles need ${count * 3} depths" }
        require(pictures == null || pictures.room >= count) { "$count triangles, and room for the pictures of ${pictures?.room}" }
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        var i = 0
        val end = count * 6
        while (i < end) {
            val px = xy[i]
            val py = xy[i + 1]
            if (px < left) left = px
            if (px > right) right = px
            if (py < top) top = py
            if (py > bottom) bottom = py
            i += 2
        }
        if (count == 0) { left = 0f; top = 0f; right = 0f; bottom = 0f }
        trianglesWithin(xy, colors, count, x, y, left, top, right, bottom, depths, pictures)
    }

    /**
     * [triangles] whose bounds, relative to ([x], [y]), the caller already knows: a 3D scene's
     * are its canvas, which it is clipped to, and looking through thousands of points again
     * would cost more than the rest of writing it. [edition] is what [SceneVisitor.triangles]
     * says of it.
     */
    internal fun trianglesWithin(
        xy: FloatArray,
        colors: IntArray,
        count: Int,
        x: Float,
        y: Float,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        depths: FloatArray? = null,
        pictures: TrianglePictures? = null,
        edition: Int = 0,
    ) {
        val at = begin(TRIANGLES)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = left
        f[at + 3] = top
        f[at + 4] = right
        f[at + 5] = bottom
        ints[intCount++] = count
        ints[intCount++] = edition
        objects[objectCount++] = xy
        objects[objectCount++] = colors
        objects[objectCount++] = depths
        objects[objectCount++] = pictures
    }

    /** Restricts drawing to [bounds] until the matching [popClip]. */
    fun pushClip(bounds: Rect, radii: Corners = Corners.Zero) {
        val at = begin(PUSH_CLIP)
        putRect(at, bounds)
        putCorners(at + 4, radii)
    }

    /** [pushClip] to a plain rectangle, for callers that have its numbers. */
    internal fun pushClip(x: Float, y: Float, width: Float, height: Float) {
        val at = begin(PUSH_CLIP)
        val f = floats
        f[at] = x
        f[at + 1] = y
        f[at + 2] = width
        f[at + 3] = height
        f.fill(0f, at + 4, at + 8)
    }

    fun popClip() {
        begin(POP_CLIP)
    }

    /** Draws everything up to the matching [popLayer] as a group with the given [opacity]. */
    fun pushLayer(opacity: Float) = pushLayer(opacity, 1f, 0f, 0f)

    /**
     * Draws everything up to the matching [popLayer] as a group with the given [opacity],
     * [scale] times as large around the point ([originX], [originY]), which stays where it is:
     * what a popup that grows into place is drawn in. What is inside is drawn at its own
     * size first, so a renderer may scale the picture of it, text included.
     */
    fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float) =
        pushLayer(opacity, scale, originX, originY, 0f)

    /**
     * Draws everything up to the matching [popLayer] as a group with the given [opacity],
     * [scale] times as large and turned by [rotation] degrees, clockwise, around the point
     * ([originX], [originY]), which stays where it is. What is inside is written as it lies
     * before it is turned: its boxes, its clips and its text keep their own coordinates, and
     * the renderer turns them together.
     *
     * The scene only draws. That a press lands on what was turned is the window's part: an
     * element turned with `rotate()` tells it, a layer pushed by hand does not.
     */
    fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float, rotation: Float) =
        layer(opacity, scale, originX, originY, rotation, BlendMode.Normal)

    /**
     * Draws everything up to the matching [popLayer] as a group with the given [opacity] that
     * mixes as [blend] says with what the layer around it holds so far.
     *
     * Put a layer around both, `pushLayer(1f)`: it keeps the mixing to what is in it, however
     * the views below are drawn, and a GPU can read back what it has drawn into a layer but
     * not into a window. Without one the group is laid over what is there on such a renderer,
     * and one that [cuts][BlendMode.cuts], like [BlendMode.Mask], cuts nothing.
     */
    @ExperimentalKpuiApi
    fun pushLayer(opacity: Float, blend: BlendMode) = layer(opacity, 1f, 0f, 0f, 0f, blend)

    private fun layer(opacity: Float, scale: Float, originX: Float, originY: Float, rotation: Float, blend: BlendMode) {
        // `begin` may replace the array: it must run before the array is read.
        val at = begin(PUSH_LAYER)
        val f = floats
        f[at] = opacity
        f[at + 1] = scale
        f[at + 2] = originX
        f[at + 3] = originY
        f[at + 4] = rotation
        f[at + 5] = blend.ordinal.toFloat()
    }

    fun popLayer() {
        begin(POP_LAYER)
    }

    /**
     * Marks where the platform view [key] lies and when it was painted: it draws nothing, but
     * everything after it in the scene that overlaps it hides the native view (see
     * [PlatformView]). A [PlatformView] element writes it after its children.
     */
    fun platformView(key: Any, bounds: Rect) {
        val at = begin(PLATFORM_VIEW)
        putRect(at, bounds)
        objects[objectCount++] = key
    }

    /** Appends [op]; the same as calling the function named after its kind. */
    fun add(op: DrawOp) {
        when (op) {
            is DrawOp.Quad -> quad(op.bounds, op.radii, op.fill, op.borderWidths, op.borderColor)
            is DrawOp.Shadow -> shadow(op.bounds, op.radii, op.shadow)
            is DrawOp.Text -> text(op.layout, op.x, op.y)
            is DrawOp.Glyphs -> glyphs(op.run, op.x, op.y, op.color)
            is DrawOp.GlyphShadow -> glyphShadow(op.run, op.x, op.y, op.shadow)
            is DrawOp.Picture -> picture(op.image, op.bounds, op.source, op.radii, op.tint?.argb ?: 0, op.filter)
            is DrawOp.Vector -> vector(op.path, op.x, op.y, op.scaleX, op.scaleY, op.fill, op.stroke, op.strokeWidth)
            is DrawOp.PushClip -> pushClip(op.bounds, op.radii)
            DrawOp.PopClip -> popClip()
            is DrawOp.PushLayer -> layer(op.opacity, op.scale, op.originX, op.originY, op.rotation, op.blend)
            DrawOp.PopLayer -> popLayer()
            is DrawOp.PlatformView -> platformView(op.key, op.bounds)
            is DrawOp.Triangles -> triangles(op.xy, op.colors, op.count, op.x, op.y, op.depths, op.pictures)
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
    fun replay(visitor: SceneVisitor) = replay(visitor, 0, size, 0, 0, 0)

    /**
     * [replay] for the operations from [opFrom] to [opTo] alone, whose floats, ints and objects
     * start at the given places. What clips and layers are open there is the caller's to know
     * ([SceneParts]).
     */
    internal fun replay(visitor: SceneVisitor, opFrom: Int, opTo: Int, floatFrom: Int, intFrom: Int, objectFrom: Int) {
        val f = floats
        var at = floatFrom
        var int = intFrom
        var obj = objectFrom
        for (i in opFrom until opTo) {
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
                GLYPH_SHADOW -> visitor.glyphShadow(
                    objects[obj] as GlyphRun, f[at] + f[at + 2], f[at + 1] + f[at + 3],
                    Color(ints[int]), f[at + 4], f[at + 5], f[at + 6],
                )
                PICTURE -> {
                    val filter = objects[obj + 1] as ColorMatrix?
                    if (filter != null) {
                        visitor.picture(
                            objects[obj] as Image,
                            f[at], f[at + 1], f[at + 2], f[at + 3],
                            f[at + 4], f[at + 5], f[at + 6], f[at + 7],
                            f[at + 8], f[at + 9], f[at + 10], f[at + 11],
                            filter,
                        )
                    } else if (ints[int] == 0) {
                        visitor.picture(
                            objects[obj] as Image,
                            f[at], f[at + 1], f[at + 2], f[at + 3],
                            f[at + 4], f[at + 5], f[at + 6], f[at + 7],
                            f[at + 8], f[at + 9], f[at + 10], f[at + 11],
                        )
                    } else {
                        visitor.picture(
                            objects[obj] as Image,
                            f[at], f[at + 1], f[at + 2], f[at + 3],
                            f[at + 4], f[at + 5], f[at + 6], f[at + 7],
                            f[at + 8], f[at + 9], f[at + 10], f[at + 11],
                            Color(ints[int]),
                        )
                    }
                }
                VECTOR -> visitor.vector(
                    objects[obj] as Path,
                    f[at], f[at + 1], f[at + 2], f[at + 3],
                    Color(ints[int]), Color(ints[int + 1]), f[at + 4],
                )
                LINE -> visitor.line(
                    f[at] + f[at + 2], f[at + 1] + f[at + 3], f[at] + f[at + 4], f[at + 1] + f[at + 5],
                    Color(ints[int]), f[at + 6],
                )
                PATH -> visitor.path(objects[obj] as Path, f[at], f[at + 1], objects[obj + 1] as PathPaint)
                CIRCLE -> visitor.circle(f[at] + f[at + 2], f[at + 1] + f[at + 3], f[at + 4], Color(ints[int]))
                PUSH_CLIP -> visitor.pushClip(
                    f[at], f[at + 1], f[at + 2], f[at + 3],
                    f[at + 4], f[at + 5], f[at + 6], f[at + 7],
                )
                POP_CLIP -> visitor.popClip()
                PUSH_LAYER -> {
                    if (f[at + 5] != 0f) {
                        visitor.pushLayer(f[at], BlendMode.entries[f[at + 5].toInt()])
                    } else if (f[at + 4] != 0f) {
                        visitor.pushLayer(f[at], f[at + 1], f[at + 2], f[at + 3], f[at + 4])
                    } else if (f[at + 1] == 1f) {
                        visitor.pushLayer(f[at])
                    } else {
                        visitor.pushLayer(f[at], f[at + 1], f[at + 2], f[at + 3])
                    }
                }
                POP_LAYER -> visitor.popLayer()
                PLATFORM_VIEW -> visitor.platformView(objects[obj]!!, f[at], f[at + 1], f[at + 2], f[at + 3])
                TRIANGLES -> visitor.triangles(
                    objects[obj] as FloatArray, objects[obj + 1] as IntArray, ints[int], f[at], f[at + 1],
                    objects[obj + 2] as FloatArray?, objects[obj + 3] as TrianglePictures?, ints[int + 1],
                )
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

                override fun glyphShadow(
                    run: GlyphRun, x: Float, y: Float, color: Color, offsetX: Float, offsetY: Float, blur: Float,
                ) {
                    result.add(DrawOp.GlyphShadow(run, x, y, TextShadow(color, offsetX, offsetY, blur)))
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

                override fun picture(
                    image: Image,
                    x: Float, y: Float, width: Float, height: Float,
                    sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
                    topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
                    tint: Color,
                ) {
                    result.add(
                        DrawOp.Picture(
                            image, Rect(x, y, width, height), Rect(sourceX, sourceY, sourceWidth, sourceHeight),
                            Corners(topLeft, topRight, bottomRight, bottomLeft), tint,
                        ),
                    )
                }

                override fun picture(
                    image: Image,
                    x: Float, y: Float, width: Float, height: Float,
                    sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
                    topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
                    filter: ColorMatrix,
                ) {
                    result.add(
                        DrawOp.Picture(
                            image, Rect(x, y, width, height), Rect(sourceX, sourceY, sourceWidth, sourceHeight),
                            Corners(topLeft, topRight, bottomRight, bottomLeft), null, filter,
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
                override fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float) {
                    result.add(DrawOp.PushLayer(opacity, scale, originX, originY))
                }
                override fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float, rotation: Float) {
                    result.add(DrawOp.PushLayer(opacity, scale, originX, originY, rotation))
                }
                override fun pushLayer(opacity: Float, blend: BlendMode) { result.add(DrawOp.PushLayer(opacity, blend)) }
                override fun popLayer() { result.add(DrawOp.PopLayer) }
                override fun platformView(key: Any, x: Float, y: Float, width: Float, height: Float) {
                    result.add(DrawOp.PlatformView(key, Rect(x, y, width, height)))
                }
                override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) =
                    triangles(xy, colors, count, x, y, null, null)

                override fun triangles(
                    xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?, pictures: TrianglePictures?,
                ) {
                    result.add(DrawOp.Triangles(xy.copyOf(count * 6), colors.copyOf(count * 3), count, x, y, depths?.copyOf(count * 3), pictures?.copy(count)))
                }
            })
            return result
        }

    // -----------------------------------------------------------------------------------------
    // Platform views
    // -----------------------------------------------------------------------------------------

    /**
     * A box for every [platformView] marker in the scene, in paint order, with
     * the part of it the clips leave inside [area], the opacity of the layers around it and
     * whether anything drawn after it overlaps that part. Only what paints counts: a box
     * without fill or border, text in a transparent colour or anything in a layer of opacity 0
     * covers nothing. Text is taken as the band from a font size above its baseline to a
     * quarter below, the extent of its letters; clips are taken as rectangles.
     */
    internal fun findPlatformViews(area: Rect): List<PlatformViewBox> {
        var markers = 0
        for (i in 0 until size) if (kinds[i].toInt() == PLATFORM_VIEW) markers++
        if (markers == 0) return emptyList()
        // The clip in effect after each push, four floats each, and the opacity of each layer.
        var clipStack = FloatArray(16)
        var clipDepth = 0
        var opacityStack = FloatArray(8)
        var layerDepth = 0
        var clipL = area.left
        var clipT = area.top
        var clipR = area.right
        var clipB = area.bottom
        var opacity = 1f
        // The visible part of each box found so far, and whether something covered it yet.
        val keys = arrayOfNulls<Any>(markers)
        val boxes = arrayOfNulls<Rect>(markers)
        val opacities = FloatArray(markers)
        var found = 0
        val visible = FloatArray(markers * 4)
        val covered = BooleanArray(markers)
        val f = floats
        var at = 0
        var int = 0
        var obj = 0
        for (i in 0 until size) {
            val kind = kinds[i].toInt()
            var left = 0f
            var top = 0f
            var right = 0f
            var bottom = 0f
            var paints = false
            when (kind) {
                QUAD -> {
                    val fill = objects[obj] as Fill?
                    val bordered = Color(ints[int]).alpha != 0 &&
                        (f[at + 8] > 0f || f[at + 9] > 0f || f[at + 10] > 0f || f[at + 11] > 0f)
                    paints = bordered || (fill != null && !(fill is Color && fill.isTransparent))
                    left = f[at]; top = f[at + 1]; right = f[at] + f[at + 2]; bottom = f[at + 1] + f[at + 3]
                }
                SHADOW -> {
                    val shadow = objects[obj] as BoxShadow
                    paints = !shadow.color.isTransparent
                    val reach = max(0f, shadow.spread) + shadow.blur
                    left = f[at] + shadow.offsetX - reach
                    top = f[at + 1] + shadow.offsetY - reach
                    right = f[at] + f[at + 2] + shadow.offsetX + reach
                    bottom = f[at + 1] + f[at + 3] + shadow.offsetY + reach
                }
                TEXT -> {
                    val layout = objects[obj] as TextLayout
                    paints = true
                    left = f[at]; top = f[at + 1]; right = f[at] + layout.width; bottom = f[at + 1] + layout.height
                }
                GLYPHS -> {
                    val run = objects[obj] as GlyphRun
                    paints = Color(ints[int]).alpha != 0
                    val x = f[at] + f[at + 2]
                    val y = f[at + 1] + f[at + 3]
                    left = x; top = y - run.size; right = x + run.advance; bottom = y + run.size / 4f
                }
                GLYPH_SHADOW -> {
                    val run = objects[obj] as GlyphRun
                    paints = Color(ints[int]).alpha != 0
                    val x = f[at] + f[at + 2] + f[at + 4]
                    val y = f[at + 1] + f[at + 3] + f[at + 5]
                    val reach = f[at + 6]
                    left = x - reach; top = y - run.size - reach; right = x + run.advance + reach; bottom = y + run.size / 4f + reach
                }
                PICTURE -> {
                    paints = true
                    left = f[at]; top = f[at + 1]; right = f[at] + f[at + 2]; bottom = f[at + 1] + f[at + 3]
                }
                VECTOR -> {
                    val path = objects[obj] as Path
                    val points = path.coordinates
                    val count = path.coordinateCount
                    paints = Color(ints[int]).alpha != 0 || Color(ints[int + 1]).alpha != 0
                    val scaleX = f[at + 2]
                    val scaleY = f[at + 3]
                    val reach = f[at + 4] * max(abs(scaleX), abs(scaleY)) / 2f + path.softReach(scaleX, scaleY)
                    left = Float.POSITIVE_INFINITY; top = Float.POSITIVE_INFINITY
                    right = Float.NEGATIVE_INFINITY; bottom = Float.NEGATIVE_INFINITY
                    var j = 0
                    while (j + 1 < count) {
                        val x = f[at] + points[j] * scaleX
                        val y = f[at + 1] + points[j + 1] * scaleY
                        left = min(left, x - reach); right = max(right, x + reach)
                        top = min(top, y - reach); bottom = max(bottom, y + reach)
                        j += 2
                    }
                }
                PATH -> {
                    val path = objects[obj] as Path
                    val points = path.coordinates
                    val count = path.coordinateCount
                    val reach = path.softReach()
                    paints = true
                    left = Float.POSITIVE_INFINITY; top = Float.POSITIVE_INFINITY
                    right = Float.NEGATIVE_INFINITY; bottom = Float.NEGATIVE_INFINITY
                    var j = 0
                    while (j + 1 < count) {
                        val x = f[at] + points[j]
                        val y = f[at + 1] + points[j + 1]
                        left = min(left, x - reach); right = max(right, x + reach)
                        top = min(top, y - reach); bottom = max(bottom, y + reach)
                        j += 2
                    }
                }
                LINE -> {
                    paints = Color(ints[int]).alpha != 0
                    val reach = f[at + 6] / 2f
                    left = f[at] + min(f[at + 2], f[at + 4]) - reach
                    top = f[at + 1] + min(f[at + 3], f[at + 5]) - reach
                    right = f[at] + max(f[at + 2], f[at + 4]) + reach
                    bottom = f[at + 1] + max(f[at + 3], f[at + 5]) + reach
                }
                CIRCLE -> {
                    paints = Color(ints[int]).alpha != 0
                    val x = f[at] + f[at + 2]
                    val y = f[at + 1] + f[at + 3]
                    val r = f[at + 4]
                    left = x - r; top = y - r; right = x + r; bottom = y + r
                }
                PUSH_CLIP -> {
                    if (clipDepth * 4 + 4 > clipStack.size) clipStack = clipStack.copyOf(clipStack.size * 2)
                    clipStack[clipDepth * 4] = clipL
                    clipStack[clipDepth * 4 + 1] = clipT
                    clipStack[clipDepth * 4 + 2] = clipR
                    clipStack[clipDepth * 4 + 3] = clipB
                    clipDepth++
                    clipL = max(clipL, f[at]); clipT = max(clipT, f[at + 1])
                    clipR = min(clipR, f[at] + f[at + 2]); clipB = min(clipB, f[at + 1] + f[at + 3])
                }
                POP_CLIP -> if (clipDepth > 0) {
                    clipDepth--
                    clipL = clipStack[clipDepth * 4]
                    clipT = clipStack[clipDepth * 4 + 1]
                    clipR = clipStack[clipDepth * 4 + 2]
                    clipB = clipStack[clipDepth * 4 + 3]
                }
                PUSH_LAYER -> {
                    if (layerDepth == opacityStack.size) opacityStack = opacityStack.copyOf(opacityStack.size * 2)
                    opacityStack[layerDepth++] = opacity
                    opacity *= f[at].coerceIn(0f, 1f)
                }
                POP_LAYER -> if (layerDepth > 0) opacity = opacityStack[--layerDepth]
                TRIANGLES -> {
                    paints = ints[int] > 0
                    left = f[at] + f[at + 2]; top = f[at + 1] + f[at + 3]
                    right = f[at] + f[at + 4]; bottom = f[at + 1] + f[at + 5]
                }
                PLATFORM_VIEW -> {
                    // A native view is drawn above the whole canvas, so one painted later covers
                    // this one where they overlap, as kpui content would.
                    paints = true
                    left = f[at]; top = f[at + 1]; right = f[at] + f[at + 2]; bottom = f[at + 1] + f[at + 3]
                }
            }
            if (paints && opacity > 0f) {
                // What the clip leaves of it; covering needs an overlap of some area, so boxes
                // that only touch along an edge do not count.
                val l = max(left, clipL)
                val t = max(top, clipT)
                val r = min(right, clipR)
                val b = min(bottom, clipB)
                if (l < r && t < b) {
                    for (k in 0 until found) {
                        if (covered[k]) continue
                        val v = k * 4
                        if (l < visible[v + 2] && r > visible[v] && t < visible[v + 3] && b > visible[v + 1]) covered[k] = true
                    }
                }
            }
            if (kind == PLATFORM_VIEW) {
                val x = f[at]
                val y = f[at + 1]
                val v = found * 4
                visible[v] = max(x, clipL)
                visible[v + 1] = max(y, clipT)
                visible[v + 2] = max(visible[v], min(x + f[at + 2], clipR))
                visible[v + 3] = max(visible[v + 1], min(y + f[at + 3], clipB))
                keys[found] = objects[obj]
                boxes[found] = Rect(x, y, f[at + 2], f[at + 3])
                opacities[found] = opacity
                found++
            }
            at += FLOATS[kind]
            int += INTS[kind]
            obj += OBJECTS[kind]
        }
        return List(found) { k ->
            val v = k * 4
            val part = Rect(visible[v], visible[v + 1], visible[v + 2] - visible[v], visible[v + 3] - visible[v + 1])
            PlatformViewBox(keys[k]!!, boxes[k]!!, part, opacities[k], covered[k])
        }
    }

    // -----------------------------------------------------------------------------------------
    // Parts of a scene, kept by cached views
    // -----------------------------------------------------------------------------------------

    /** Whether an operation of [kind] is in the scene. */
    internal fun has(kind: Int): Boolean {
        val wanted = kind.toByte()
        for (i in 0 until size) if (kinds[i] == wanted) return true
        return false
    }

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

    /**
     * The colour this scene shows at ([x], [y]), or one that is not opaque where its boxes do not
     * tell: nothing opaque is there, or a picture, a path or a 3D scene lies on top. Text, lines
     * and shadows are left out. For colours of large areas, not for reading pixels: round
     * corners count as square, and a layer that grows into place as grown.
     *
     * While a layer is open, it is asked for the ground of what is drawn into that layer, whose
     * opacity then comes to both: a page that is fading in has its own colour from the start.
     */
    internal fun colorAt(x: Float, y: Float): Color {
        var nextOpen = findOpenLayers() - 1
        val f = floats
        var at = 0
        var int = 0
        var obj = 0
        var red = 0f
        var green = 0f
        var blue = 0f
        // How much of what is there is known; a picture makes it nothing again.
        var known = 0f
        var clips = 0
        // The outermost open clip that keeps the point out, counted from 1, or 0.
        var outside = 0
        var layers = 0
        var opacity = 1f
        for (i in 0 until size) {
            val kind = kinds[i].toInt()
            when (kind) {
                PUSH_CLIP -> {
                    clips++
                    if (outside == 0 && !within(x, y, f[at], f[at + 1], f[at + 2], f[at + 3])) outside = clips
                }
                POP_CLIP -> {
                    if (outside == clips) outside = 0
                    clips--
                }
                PUSH_LAYER -> {
                    var kept = opacities
                    if (kept == null || layers == kept.size) kept = (kept?.copyOf(layers * 2) ?: FloatArray(8)).also { opacities = it }
                    kept[layers++] = opacity
                    val isOpen = nextOpen >= 0 && openLayers!![nextOpen] == i
                    if (isOpen) nextOpen--
                    // What is turned lies elsewhere than its numbers say, and what mixes with
                    // what is under it shows in other colours than its own.
                    opacity *= if (f[at + 4] != 0f || f[at + 5] != 0f) 0f else if (isOpen) 1f else f[at]
                }
                POP_LAYER -> opacity = opacities!![--layers]
                else -> if (outside == 0 && opacity > 0f) when (kind) {
                    QUAD -> if (within(x, y, f[at], f[at + 1], f[at + 2], f[at + 3])) {
                        val color = when (val fill = objects[obj] as Fill?) {
                            is Color -> fill
                            is LinearGradient -> fill.colorAt(x, y, f[at], f[at + 1], f[at + 2], f[at + 3])
                            null -> Color.Transparent
                        }
                        val alpha = color.alpha / 255f * opacity
                        red += (color.red - red) * alpha
                        green += (color.green - green) * alpha
                        blue += (color.blue - blue) * alpha
                        known += (1f - known) * alpha
                    }
                    PICTURE, PLATFORM_VIEW -> if (within(x, y, f[at], f[at + 1], f[at + 2], f[at + 3])) known = 0f
                    TRIANGLES -> if (within(x, y, f[at] + f[at + 2], f[at + 1] + f[at + 3], f[at + 4] - f[at + 2], f[at + 5] - f[at + 3])) known = 0f
                    CIRCLE -> {
                        val dx = f[at] + f[at + 2] - x
                        val dy = f[at + 1] + f[at + 3] - y
                        if (dx * dx + dy * dy < f[at + 4] * f[at + 4]) known = 0f
                    }
                    VECTOR -> if (Color(ints[int]).alpha > 0 && (objects[obj] as Path).spans(x, y, f[at], f[at + 1], f[at + 2], f[at + 3])) known = 0f
                    PATH -> if ((objects[obj] as Path).spans(x, y, f[at], f[at + 1], 1f, 1f)) known = 0f
                }
            }
            at += FLOATS[kind]
            int += INTS[kind]
            obj += OBJECTS[kind]
        }
        // An opaque colour, not one a hair less by rounding.
        val alpha = if (known > 0.99f) 1f else known.coerceAtMost(0.98f)
        return rgba(round(red).toInt(), round(green).toInt(), round(blue).toInt(), alpha)
    }

    // The opacities around the open layers while [colorAt] walks them.
    private var opacities: FloatArray? = null

    // Where the layers begin that nothing has closed yet, the innermost first; how many is what
    // [findOpenLayers] returns.
    private var openLayers: IntArray? = null

    private fun findOpenLayers(): Int {
        var found = 0
        var closed = 0
        for (i in size - 1 downTo 0) when (kinds[i].toInt()) {
            POP_LAYER -> closed++
            PUSH_LAYER -> if (closed > 0) closed-- else {
                var kept = openLayers
                if (kept == null || found == kept.size) kept = (kept?.copyOf(found * 2) ?: IntArray(8)).also { openLayers = it }
                kept[found++] = i
            }
        }
        return found
    }

    private fun within(x: Float, y: Float, left: Float, top: Float, width: Float, height: Float): Boolean =
        x >= left && y >= top && x < left + width && y < top + height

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
    internal fun translate(dx: Float, dy: Float, scale: Float) = translate(dx, dy, scale, 0, 0)

    /** Like [translate] for the operations from [opFrom] on, whose floats start at [floatFrom]. */
    internal fun translate(dx: Float, dy: Float, scale: Float, opFrom: Int, floatFrom: Int) {
        val f = floats
        var at = floatFrom
        for (i in opFrom until size) {
            val kind = kinds[i].toInt()
            when (kind) {
                QUAD, SHADOW, PICTURE, PUSH_CLIP, PLATFORM_VIEW -> {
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
                TEXT, GLYPHS, GLYPH_SHADOW, VECTOR, TRIANGLES, LINE, CIRCLE, PATH -> {
                    f[at] = shifted(f[at], dx, scale)
                    f[at + 1] = shifted(f[at + 1], dy, scale)
                }
                // The point a layer grows around moves with what is in it.
                PUSH_LAYER -> {
                    f[at + 2] += dx
                    f[at + 3] += dy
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
        const val PLATFORM_VIEW = 10
        const val GLYPH_SHADOW = 11
        const val TRIANGLES = 12
        const val LINE = 13
        const val CIRCLE = 14
        const val PATH = 15

        /** How many floats, ints and objects an operation of each kind takes. */
        val FLOATS = intArrayOf(12, 8, 2, 12, 5, 8, 0, 6, 0, 4, 4, 7, 6, 7, 5, 2)
        val INTS = intArrayOf(1, 0, 0, 1, 2, 0, 0, 0, 0, 1, 0, 1, 2, 1, 1, 0)
        val OBJECTS = intArrayOf(1, 1, 1, 2, 1, 0, 0, 0, 0, 1, 1, 1, 4, 0, 0, 2)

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

    /**
     * The shadow of the glyphs of [run] (which starts at [x] with its baseline at [y]): the
     * glyphs in [color], moved by ([offsetX], [offsetY]) and blurred with a radius of [blur].
     *
     * Without a blur of its own a renderer can keep this default. It lays copies of the glyphs
     * around the offset, each faint, so that together they fade towards the edge. That holds
     * while the blur is no wider than the glyphs' strokes are thick; beyond, the copies show
     * one by one. Renderers that blur (Skia, Android's canvas) draw a real blur instead, and
     * kpui-gpu's batcher draws glyphs it blurred into its atlas.
     */
    fun glyphShadow(run: GlyphRun, x: Float, y: Float, color: Color, offsetX: Float, offsetY: Float, blur: Float) {
        drawSoftGlyphShadow(this, run, x, y, color, offsetX, offsetY, blur)
    }

    /** The `source` part of [image], scaled into the box. */
    fun picture(
        image: Image,
        x: Float, y: Float, width: Float, height: Float,
        sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    )

    /**
     * The shape of the `source` part of [image] in the colour [tint], scaled into the box: a
     * pixel is as opaque as the image's times [tint]'s alpha. A renderer that does not know how
     * draws the image in its own colours, which is what this does unless it is overridden.
     */
    fun picture(
        image: Image,
        x: Float, y: Float, width: Float, height: Float,
        sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        tint: Color,
    ) = picture(
        image, x, y, width, height, sourceX, sourceY, sourceWidth, sourceHeight, topLeft, topRight, bottomRight, bottomLeft,
    )

    /**
     * The `source` part of [image], scaled into the box, with the colours [filter] makes of its
     * own: worked out for a pixel after the image is scaled, before the rounded corners and the
     * clip. A renderer that does not know how draws the image as it is, which is what this does
     * unless it is overridden.
     */
    fun picture(
        image: Image,
        x: Float, y: Float, width: Float, height: Float,
        sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        filter: ColorMatrix,
    ) = picture(
        image, x, y, width, height, sourceX, sourceY, sourceWidth, sourceHeight, topLeft, topRight, bottomRight, bottomLeft,
    )

    /** A path moved to ([x], [y]) and scaled. A transparent [fill] or [stroke] is not drawn. */
    fun vector(
        path: Path,
        x: Float, y: Float, scaleX: Float, scaleY: Float,
        fill: Color, stroke: Color, strokeWidth: Float,
    )

    /**
     * The inside of [path], moved to ([x], [y]), filled as [paint] says. The default fills it
     * with the paint's plain colour and leaves its clips out.
     */
    fun path(path: Path, x: Float, y: Float, paint: PathPaint) =
        vector(path, x, y, 1f, 1f, paint.color, Color.Transparent, 0f)

    /**
     * A straight stroke of [width] with round ends from ([x0], [y0]) to ([x1], [y1]). A renderer
     * that draws lines by themselves overrides this; the default makes a path of it, which is
     * a new object each time.
     */
    fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Color, width: Float) =
        vector(Path().moveTo(x0, y0).lineTo(x1, y1), 0f, 0f, 1f, 1f, Color.Transparent, color, width)

    /**
     * A filled circle around ([centerX], [centerY]). The default is a [quad] with round corners;
     * a renderer overrides it to spare the object that [Color] becomes where a [Fill] is asked for.
     */
    fun circle(centerX: Float, centerY: Float, radius: Float, color: Color) = quad(
        centerX - radius, centerY - radius, 2f * radius, 2f * radius,
        radius, radius, radius, radius, color, 0f, 0f, 0f, 0f, Color.Transparent,
    )

    /** Restricts drawing to the box until the matching [popClip]. */
    fun pushClip(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
    )

    fun popClip()

    /** Draws everything up to the matching [popLayer] as a group with the given [opacity]. */
    fun pushLayer(opacity: Float)

    /**
     * [pushLayer] for a group that is also drawn [scale] times as large around the point
     * ([originX], [originY]), see [Scene.pushLayer]. A renderer that does not know how draws
     * it at its own size, which is what this does unless it is overridden.
     */
    fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float) = pushLayer(opacity)

    /**
     * [pushLayer] for a group that is also turned by [rotation] degrees, clockwise, around the
     * same point, see [Scene.pushLayer]. A renderer that does not know how draws it upright,
     * which is what this does unless it is overridden.
     */
    fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float, rotation: Float) =
        pushLayer(opacity, scale, originX, originY)

    /**
     * [pushLayer] for a group that mixes with what is under it as [blend] says, see
     * [Scene.pushLayer]. A renderer that does not know how lays it over what is there, which is
     * what this does unless it is overridden.
     */
    fun pushLayer(opacity: Float, blend: BlendMode) = pushLayer(if (blend.cuts) 0f else opacity)

    fun popLayer()

    /**
     * Where the platform view [key] lies ([Scene.platformView]). It draws nothing; the host
     * places the native view from what [Window.platformViews] says.
     */
    fun platformView(key: Any, x: Float, y: Float, width: Float, height: Float) {}

    /**
     * [count] triangles ([Scene.triangles]): corner `k` of triangle `t` is at ([x], [y]) plus
     * `xy[6t + 2k]`, `xy[6t + 2k + 1]` and has the colour `colors[3t + k]`, blended across the
     * triangle. Drawn in order, without anti-aliasing or a depth test. The arrays belong to the
     * scene: read them during the call, never change or keep them.
     */
    fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float)

    /**
     * [triangles] with a depth for each corner (`depths[3t + k]`, 0 nearest, 1 furthest), or
     * none. A renderer with a depth buffer overrides this and shows of the operation's
     * triangles the nearest at each pixel; the others draw them in order, as [triangles] does,
     * which is what this does unless overridden.
     */
    fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?) =
        triangles(xy, colors, count, x, y)

    /**
     * [triangles] some of which carry a picture. A renderer that can draw one overrides this;
     * the others draw them in [colors] alone, which have the picture's colour at each corner,
     * as this does unless overridden.
     */
    fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?, pictures: TrianglePictures?) =
        triangles(xy, colors, count, x, y, depths)

    /**
     * [triangles] with an [edition], for a renderer that keeps what it made of them: other than
     * 0, it says that the same arrays given with the same edition, count and pictures hold what
     * they did then. Most of a 3D scene stands still while something moves in it, and comes
     * with an edition. Such a renderer overrides this; the others need not know.
     */
    fun triangles(
        xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?, pictures: TrianglePictures?, edition: Int,
    ) = triangles(xy, colors, count, x, y, depths, pictures)
}

/**
 * A picture for triangles to carry ([TrianglePictures]), and how: whether it goes on beyond its
 * edges along x and y ([repeatX], [repeatY]), and whether a place between its pixels mixes them
 * ([smooth]) or shows the nearest, as pixel art wants it.
 */
class TrianglePicture(
    val image: Image,
    val repeatX: PictureRepeat = PictureRepeat.Repeat,
    val repeatY: PictureRepeat = PictureRepeat.Repeat,
    val smooth: Boolean = true,
) {
    override fun toString(): String = "TrianglePicture($image, $repeatX, $repeatY, smooth=$smooth)"
}

/** What a [TrianglePicture] shows beyond its edges. */
enum class PictureRepeat {
    /** The pixels at its edge go on. */
    Clamp,

    /** It begins again. */
    Repeat,

    /** It goes back the way it came, and begins again after that. */
    Mirror,
}

/**
 * The pictures on the triangles of one [Scene.triangles], for as many triangles as [room], and
 * their finishes ([Finish]) once [finish] was called. The arrays are the caller's to fill, and
 * belong to the scene afterwards as the others do.
 *
 * A renderer that lights a finish at each pixel takes for its triangles [places], [faces],
 * [tints] and [finishLight]; one that does not draws them by their picture and [light], or
 * their plain colours, like the others.
 */
class TrianglePictures(room: Int) {
    /** For how many triangles there is room. */
    var room: Int = room
        private set

    /** The picture on each triangle, or `null` for one that shows its plain colours. */
    var pictures: Array<TrianglePicture?> = arrayOfNulls(room)
        private set

    /**
     * Where in its picture each corner of a triangle lies (six floats a triangle), from (0, 0)
     * at the picture's top left to (1, 1) at its bottom right; beyond that as its
     * [TrianglePicture.repeatX] and [TrianglePicture.repeatY] say.
     */
    var places: FloatArray = FloatArray(room * 6)
        private set

    /** What the picture is multiplied by at each corner (three ARGB ints a triangle): the light on it. */
    var light: IntArray = IntArray(room * 3)
        private set

    /** The finish of each triangle, or `null` for one without; empty until [finish]. */
    var finishes: Array<Finish?> = arrayOfNulls(0)
        private set

    /**
     * For a triangle with a finish, per corner (18 floats a triangle), where it is and the way
     * its surface faces there (a length of 1), both as the camera sees them, which looks along
     * -z from the origin; empty until [finish].
     */
    var faces: FloatArray = FloatArray(0)
        private set

    /** For a triangle with a finish, its own colour at each corner (three ARGB ints a triangle), without light or picture. */
    var tints: IntArray = IntArray(0)
        private set

    /** The light on the triangles with a finish; `null` until [finish]. */
    var finishLight: FinishLight? = null
        private set

    /**
     * Another number whenever the arrays were written anew, for a renderer that keeps what it
     * made of them; whoever fills them counts it up.
     */
    var edition: Int = 0

    /** Makes the arrays for triangles with a [Finish], if they are not there. */
    fun finish() {
        if (finishLight == null) finishLight = FinishLight()
        if (finishes.size >= room) return
        finishes = finishes.copyOf(room)
        faces = faces.copyOf(room * 18)
        tints = tints.copyOf(room * 3)
    }

    /** Makes the arrays large enough for [count] triangles; keeps what is in them if [keep]. */
    internal fun ensure(count: Int, keep: Boolean, finished: Boolean = false) {
        if (count > room) grow(count, keep)
        if (finished || finishLight != null) finish()
    }

    private fun grow(count: Int, keep: Boolean) {
        room = maxOf(count, room * 2)
        pictures = if (keep) pictures.copyOf(room) else arrayOfNulls(room)
        places = if (keep) places.copyOf(room * 6) else FloatArray(room * 6)
        light = if (keep) light.copyOf(room * 3) else IntArray(room * 3)
    }

    /** Copies [from]'s triangles [start] until [end] to [at] and after. */
    internal fun copyFrom(from: TrianglePictures, start: Int, end: Int, at: Int) {
        from.pictures.copyInto(pictures, at, start, end)
        from.places.copyInto(places, at * 6, start * 6, end * 6)
        from.light.copyInto(light, at * 3, start * 3, end * 3)
        if (finishLight == null) return
        if (from.finishLight == null) {
            finishes.fill(null, at, at + end - start)
            return
        }
        from.finishes.copyInto(finishes, at, start, end)
        from.faces.copyInto(faces, at * 18, start * 18, end * 18)
        from.tints.copyInto(tints, at * 3, start * 3, end * 3)
    }

    internal fun copy(count: Int): TrianglePictures = TrianglePictures(count).also {
        finishLight?.let { light ->
            it.finish()
            it.finishLight!!.copyFrom(light)
        }
        it.copyFrom(this, 0, count, 0)
    }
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

    /** The part [source] of [image] in [bounds], in its own colours, its shape in [tint], or through [filter]. */
    class Picture(
        val image: Image,
        val bounds: Rect,
        val source: Rect,
        val radii: Corners,
        val tint: Color?,
        val filter: ColorMatrix?,
    ) : DrawOp {
        constructor(image: Image, bounds: Rect, source: Rect, radii: Corners) : this(image, bounds, source, radii, null, null)
        constructor(image: Image, bounds: Rect, source: Rect, radii: Corners, tint: Color?) : this(image, bounds, source, radii, tint, null)
    }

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

    /** The shadow of the glyphs of [run], which starts at ([x], [y]) on its baseline. */
    class GlyphShadow(val run: GlyphRun, val x: Float, val y: Float, val shadow: TextShadow) : DrawOp

    /** Restricts drawing to [bounds] until the matching [PopClip]. */
    class PushClip(val bounds: Rect, val radii: Corners) : DrawOp

    /** Ends the clip of the matching [PushClip]. */
    data object PopClip : DrawOp

    /**
     * Draws everything up to the matching [PopLayer] as a group with the given [opacity],
     * [scale] times as large and turned by [rotation] degrees, clockwise, around
     * ([originX], [originY]), mixed with what is under it as [blend] says.
     */
    class PushLayer private constructor(
        val opacity: Float, val scale: Float, val originX: Float, val originY: Float, val rotation: Float,
        val blend: BlendMode,
    ) : DrawOp {
        constructor(opacity: Float, scale: Float, originX: Float, originY: Float, rotation: Float) :
            this(opacity, scale, originX, originY, rotation, BlendMode.Normal)

        /** A layer that mixes with what is under it. */
        constructor(opacity: Float, blend: BlendMode) : this(opacity, 1f, 0f, 0f, 0f, blend)

        /** A layer drawn at its own size. */
        constructor(opacity: Float) : this(opacity, 1f, 0f, 0f, 0f)

        /** A layer that is not turned. */
        constructor(opacity: Float, scale: Float, originX: Float, originY: Float) : this(opacity, scale, originX, originY, 0f)
    }
    data object PopLayer : DrawOp

    /** Where the platform view [key] lies; draws nothing ([Scene.platformView]). */
    class PlatformView(val key: Any, val bounds: Rect) : DrawOp

    /**
     * [count] triangles with their corners at ([x], [y]) plus [xy] and a colour per corner in
     * [colors] ([Scene.triangles]), a depth per corner in [depths] or none, and [pictures] on
     * them or none. [Scene.ops] gives copies of the scene's arrays.
     */
    class Triangles(
        val xy: FloatArray,
        val colors: IntArray,
        val count: Int,
        val x: Float,
        val y: Float,
        val depths: FloatArray?,
        val pictures: TrianglePictures?,
    ) : DrawOp {
        /** Triangles without pictures. */
        constructor(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?) : this(xy, colors, count, x, y, depths, null)

        /** Triangles without depths. */
        constructor(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) : this(xy, colors, count, x, y, null, null)
    }
}

/** Replays a [Scene] onto a platform canvas. */
@ExperimentalKpuiApi
interface SceneRenderer {
    fun render(scene: Scene)
}

/** Directions of the copies [drawSoftGlyphShadow] lays around the shadow's place, as x, y pairs. */
private val SOFT_SHADOW_RING = floatArrayOf(
    1f, 0f, 0.7071f, 0.7071f, 0f, 1f, -0.7071f, 0.7071f,
    -1f, 0f, -0.7071f, -0.7071f, 0f, -1f, 0.7071f, -0.7071f,
)

/**
 * A blurred glyph shadow from copies of the glyphs alone: one at the shadow's place and two
 * rings of eight around it, at a third and two thirds of [blur]. Each copy gets so little of
 * [color] that the middle, where they all overlap, comes close to it, and the edge fades out.
 * Without a blur it is one copy.
 */
internal fun drawSoftGlyphShadow(
    visitor: SceneVisitor, run: GlyphRun, x: Float, y: Float, color: Color, offsetX: Float, offsetY: Float, blur: Float,
) {
    val cx = x + offsetX
    val cy = y + offsetY
    if (blur <= 0.5f) {
        visitor.glyphs(run, cx, cy, color)
        return
    }
    // 17 copies; where all overlap they add up to about the colour's own alpha.
    val alpha = color.alpha / 255f
    val each = 1f - (1f - alpha).coerceAtLeast(0.001f).pow(1f / 9f)
    val faint = color.withAlpha(each.coerceIn(0f, 1f))
    visitor.glyphs(run, cx, cy, faint)
    for (ring in 1..2) {
        val r = blur * ring / 3f
        var i = 0
        while (i < SOFT_SHADOW_RING.size) {
            visitor.glyphs(run, cx + SOFT_SHADOW_RING[i] * r, cy + SOFT_SHADOW_RING[i + 1] * r, faint)
            i += 2
        }
    }
}
