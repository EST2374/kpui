package dev.kpui.gpu

import dev.kpui.BlendMode
import dev.kpui.BoxShadow
import dev.kpui.Color
import dev.kpui.ColorMatrix
import dev.kpui.Fill
import dev.kpui.Finish
import dev.kpui.FinishLight
import dev.kpui.GlyphRun
import dev.kpui.Image
import dev.kpui.LinearGradient
import dev.kpui.Path
import dev.kpui.PathPaint
import dev.kpui.PictureRepeat
import dev.kpui.Scene
import dev.kpui.SceneVisitor
import dev.kpui.TextLayout
import dev.kpui.TrianglePicture
import dev.kpui.TrianglePictures
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Turns a [Scene] into a [GpuFrame]: instances in a few kinds, and as few draw calls as the
 * order of drawing allows. Walks the scene once and allocates nothing in a frame like the one
 * before, apart from what the [atlas] draws of glyphs it has not seen.
 *
 * - **Batching.** An instance joins the last draw command of its kind and texture if nothing
 *   drawn since overlaps it, looking back up to [LOOKBACK] commands. Drawing it earlier then
 *   changes nothing on screen, and a form of buttons and labels, which alternates boxes and
 *   text, becomes one draw call for the boxes and one for the text.
 * - **Clips** travel with each instance (a box and its corner radii, see [QuadInstance.CLIP_RECT])
 *   instead of a scissor rectangle per draw call, so that a clip does not end a batch. Nested
 *   clips are intersected here. A corner of the result is rounded if one of the clips it comes
 *   from has a rounded corner there; a rounded clip whose corner is cut off by another clip
 *   loses it, which in a UI is a rounded box with a scrolling list inside, and right.
 *   Instances that lie outside their clip are left out.
 * - **Opacity layers** are drawn into a texture of their own only when what is in them
 *   overlaps: otherwise each instance takes the layer's opacity, which gives the same pixels.
 *   A layer drawn at another size or turned always is: the instances in it are written
 *   upright, with the clips that were pushed inside it, and the picture of them is drawn
 *   through the clips around it.
 * - Coordinates are multiplied by the window's scale here: a frame is in device pixels.
 */
class SceneBatcher(private val atlas: GlyphAtlas, private val images: ImageStore? = null) {
    /**
     * For a host that shows native views behind its picture: whether the one with this key
     * ([dev.kpui.PlatformView]) does. The frame then has a hole where it lies
     * ([GpuFrame.DRAW_HOLES]). Not while it is in a layer, which has nothing of the picture
     * under it to make a hole in: what the element itself paints shows meanwhile.
     */
    var isBehind: ((key: Any) -> Boolean)? = null

    private val walker = Walker()
    private var frame: GpuFrame? = null
    private var scale = 1f
    private var width = 0
    private var height = 0

    // The clips in effect, eight floats each (left, top, right, bottom and four radii); the top
    // one is what instances get.
    private var clips = FloatArray(8 * 16)
    private var clipDepth = 0

    // Instances in the order they arrive, with the command each belongs to.
    private val quads = InstanceBuffer(QuadInstance.SIZE)
    private val shadows = InstanceBuffer(ShadowInstance.SIZE)
    private val glyphs = InstanceBuffer(GlyphInstance.SIZE)
    private val pictures = InstanceBuffer(ImageInstance.SIZE)
    private val triangles = InstanceBuffer(TriangleInstance.SIZE)
    private var triangleCommands = IntArray(256)
    private val pictureTriangles = InstanceBuffer(PictureTriangleInstance.SIZE)
    private var pictureTriangleCommands = IntArray(256)
    private val finishTriangles = InstanceBuffer(FinishTriangleInstance.SIZE)
    private var finishTriangleCommands = IntArray(256)

    // The lights on them, one for each operation with some, as [FinishLight] has them.
    private var finishLights = FloatArray(4 * FinishLight.ROWS)
    private var finishLightCount = 0
    private val sheetKeys = HashMap<Finish, List<Image?>>()

    // The outline of the slanted line being drawn: the inner and the outer end of its smooth
    // edge at each point around it.
    private val rim = FloatArray(8 * (MOST_CAP_STEPS + 1))
    private var quadCommands = IntArray(256)
    private var pictureCommands = IntArray(16)
    private var shadowCommands = IntArray(64)
    private var glyphCommands = IntArray(1024)

    // Commands so far: kind, texture, how many instances, and for draws where they are: up to
    // [AREAS] boxes, each around instances that lie together. One box around all of them would
    // reach from a heading across a whole window and stop everything after it from batching.
    private var kinds = IntArray(64)
    private var textures = IntArray(64)
    private var counts = IntArray(64)
    private var opacities = FloatArray(64)
    // For a layer's begin: how large it is drawn and around which point, three floats a command.
    private var growths = FloatArray(GpuFrame.LAYER_DATA * 64)
    private var areas = FloatArray(4 * AREAS * 64)
    private var areaCounts = IntArray(64)
    // Whether a command of triangles with depths goes on with the depth buffer of the one before.
    private var goesOn = BooleanArray(64)
    private var commands = 0

    /** Commands before this one are not looked at for batching: a layer begins or ends there. */
    private var segmentStart = 0

    // Open layers, LAYER ints each: their begin command, the instance counts of quads, shadows,
    // glyphs and pictures when they began, the segment start outside them, the count of
    // triangles, for a turned layer the depth of the clips inside it, else -1, and the counts of
    // triangles with pictures and with a finish.
    private var layers = IntArray(LAYER * 8)
    private var layerDepth = 0

    // Scratch space for the overlap test of a layer.
    private var boxes = FloatArray(4 * 64)
    private var cursor = IntArray(64)
    private val stopColors = IntArray(QuadInstance.MAX_STOPS)
    private val stopPositions = FloatArray(QuadInstance.MAX_STOPS)

    /**
     * Fills [into] with what [scene] draws, in a window of [width] by [height] device pixels and
     * [scale] device pixels to a logical one.
     */
    fun batch(scene: Scene, scale: Float, width: Int, height: Int, into: GpuFrame) {
        this.scale = scale
        this.width = width
        this.height = height
        clipDepth = 0
        layerDepth = 0
        commands = 0
        segmentStart = 0
        quads.clear()
        shadows.clear()
        glyphs.clear()
        pictures.clear()
        triangles.clear()
        pictureTriangles.clear()
        finishTriangles.clear()
        finishLightCount = 0
        into.clear(width, height)
        frame = into
        atlas.beginFrame()
        scene.replay(walker)
        // A scene that is not balanced closes what it left open.
        while (layerDepth > 0) walker.popLayer()
        frame = null
        finish(into)
        images?.endFrame()
    }

    /** What the scene is replayed into; it writes instances and commands. */
    private inner class Walker : SceneVisitor {
        // -----------------------------------------------------------------------------------------
        // Clips
        // -----------------------------------------------------------------------------------------

        override fun pushClip(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        ) {
            val s = scale
            val left = x * s
            val top = y * s
            val right = (x + width) * s
            val bottom = (y + height) * s
            if ((clipDepth + 1) * 8 > clips.size) clips = clips.copyOf(clips.size * 2)
            val at = clipDepth * 8
            val c = clips
            if (clipDepth == 0) {
                c[at] = left; c[at + 1] = top; c[at + 2] = right; c[at + 3] = bottom
                c[at + 4] = topLeft * s; c[at + 5] = topRight * s
                c[at + 6] = bottomRight * s; c[at + 7] = bottomLeft * s
            } else {
                val outer = at - 8
                val l = max(c[outer], left)
                val t = max(c[outer + 1], top)
                val r = max(l, min(c[outer + 2], right))
                val b = max(t, min(c[outer + 3], bottom))
                c[at] = l; c[at + 1] = t; c[at + 2] = r; c[at + 3] = b
                // A corner of the intersection is rounded as much as the clips that have a corner there.
                c[at + 4] = corner(l, t, left, top, topLeft * s, c[outer], c[outer + 1], c[outer + 4])
                c[at + 5] = corner(r, t, right, top, topRight * s, c[outer + 2], c[outer + 1], c[outer + 5])
                c[at + 6] = corner(r, b, right, bottom, bottomRight * s, c[outer + 2], c[outer + 3], c[outer + 6])
                c[at + 7] = corner(l, b, left, bottom, bottomLeft * s, c[outer], c[outer + 3], c[outer + 7])
            }
            clipDepth++
        }

        /**
         * The radius of the corner ([x], [y]) of an intersection of two clips, the new one with its
         * corner at ([x1], [y1]) rounded by [r1] and the one around it with ([x2], [y2]) and [r2].
         */
        private fun corner(
            x: Float, y: Float, x1: Float, y1: Float, r1: Float, x2: Float, y2: Float, r2: Float,
        ): Float {
            var radius = 0f
            if (abs(x - x1) < CORNER && abs(y - y1) < CORNER) radius = r1
            if (abs(x - x2) < CORNER && abs(y - y2) < CORNER) radius = max(radius, r2)
            return radius
        }

        override fun popClip() {
            if (clipDepth > 0) clipDepth--
        }

        private fun clipLeft() = if (clipDepth == 0) -NO_CLIP else clips[(clipDepth - 1) * 8]
        private fun clipTop() = if (clipDepth == 0) -NO_CLIP else clips[(clipDepth - 1) * 8 + 1]
        private fun clipRight() = if (clipDepth == 0) NO_CLIP else clips[(clipDepth - 1) * 8 + 2]
        private fun clipBottom() = if (clipDepth == 0) NO_CLIP else clips[(clipDepth - 1) * 8 + 3]

        /** Whether a box can show anything: inside the clip and inside the frame. */
        private fun visible(left: Float, top: Float, right: Float, bottom: Float): Boolean =
            right > max(clipLeft(), 0f) && left < min(clipRight(), width.toFloat()) &&
                bottom > max(clipTop(), 0f) && top < min(clipBottom(), height.toFloat())

        /** Writes the clip in effect at [at] in [data]: box, then radii. */
        private fun writeClip(data: FloatArray, at: Int) {
            if (clipDepth == 0) {
                data[at] = -NO_CLIP; data[at + 1] = -NO_CLIP; data[at + 2] = NO_CLIP; data[at + 3] = NO_CLIP
                data[at + 4] = 0f; data[at + 5] = 0f; data[at + 6] = 0f; data[at + 7] = 0f
            } else {
                clips.copyInto(data, at, (clipDepth - 1) * 8, clipDepth * 8)
            }
        }

        // -----------------------------------------------------------------------------------------
        // Primitives
        // -----------------------------------------------------------------------------------------

        override fun quad(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            fill: Fill?,
            borderTop: Float, borderRight: Float, borderBottom: Float, borderLeft: Float,
            borderColor: Color,
        ) {
            if (width <= 0f || height <= 0f) return
            val hasBorder = (borderTop != 0f || borderRight != 0f || borderBottom != 0f || borderLeft != 0f) &&
                !borderColor.isTransparent
            if (fill == null && !hasBorder) return
            val at = placeQuad(x, y, width, height)
            if (at < 0) return
            val s = scale
            val d = quads.data
            d[at + 4] = topLeft * s; d[at + 5] = topRight * s; d[at + 6] = bottomRight * s; d[at + 7] = bottomLeft * s
            if (hasBorder) {
                d[at + 8] = borderTop * s; d[at + 9] = borderRight * s
                d[at + 10] = borderBottom * s; d[at + 11] = borderLeft * s
            } else {
                d[at + 8] = 0f; d[at + 9] = 0f; d[at + 10] = 0f; d[at + 11] = 0f
            }
            writeColor(d, at + QuadInstance.BORDER_COLOR, if (hasBorder) borderColor.argb else 0)
            writeFill(d, at, fill, d[at], d[at + 1], d[at + 2], d[at + 3])
        }

        /** A box of one colour whose corners all have [radius]: no [Fill], which a [Color] would be boxed for. */
        private fun plainQuad(x: Float, y: Float, width: Float, height: Float, radius: Float, color: Color) {
            if (width <= 0f || height <= 0f) return
            val at = placeQuad(x, y, width, height)
            if (at < 0) return
            val d = quads.data
            d.fill(radius * scale, at + 4, at + 8)
            d.fill(0f, at + 8, at + 12)
            writeColor(d, at + QuadInstance.BORDER_COLOR, 0)
            writePlainFill(d, at, color.argb)
        }

        /** Adds a box with its bounds and clip, unless nothing of it shows: then -1, else where it starts. */
        private fun placeQuad(x: Float, y: Float, width: Float, height: Float, kind: Int = GpuFrame.DRAW_QUADS): Int {
            val s = scale
            val left = x * s
            val top = y * s
            val w = width * s
            val h = height * s
            // One pixel more on each side for the smoothed edge.
            if (!visible(left - 1f, top - 1f, left + w + 1f, top + h + 1f)) return -1
            val command = place(kind, 0, left - 1f, top - 1f, left + w + 1f, top + h + 1f)
            val at = quads.add()
            quadCommands = recordCommand(quadCommands, quads.count - 1, command)
            val d = quads.data
            d[at] = left; d[at + 1] = top; d[at + 2] = w; d[at + 3] = h
            writeClip(d, at + QuadInstance.CLIP_RECT)
            return at
        }

        override fun platformView(key: Any, x: Float, y: Float, width: Float, height: Float) {
            if (layerDepth > 0 || width <= 0f || height <= 0f || isBehind?.invoke(key) != true) return
            val at = placeQuad(x, y, width, height, GpuFrame.DRAW_HOLES)
            if (at < 0) return
            val d = quads.data
            d.fill(0f, at + QuadInstance.RADII, at + QuadInstance.CLIP_RECT)
            writePlainFill(d, at, Color.Black.argb)
        }

        private fun writePlainFill(d: FloatArray, at: Int, argb: Int) {
            d.fill(0f, at + QuadInstance.GRADIENT, at + QuadInstance.STOP_COLORS)
            writeColor(d, at + QuadInstance.STOP_COLORS, argb)
            d.fill(0f, at + QuadInstance.STOP_COLORS + 4, at + QuadInstance.STOP_COUNT)
            d[at + QuadInstance.STOP_COUNT] = 1f
        }

        private fun writeFill(d: FloatArray, at: Int, fill: Fill?, x: Float, y: Float, w: Float, h: Float) {
            when (fill) {
                null, is Color -> writePlainFill(d, at, (fill as Color?)?.argb ?: 0)
                is LinearGradient -> {
                    // The same line as the Skia renderer: through the centre, as long as the box is
                    // in that direction.
                    val radians = fill.angle * PI.toFloat() / 180f
                    val dx = cos(radians)
                    val dy = sin(radians)
                    val half = abs(w / 2f * dx) + abs(h / 2f * dy)
                    val cx = x + w / 2f
                    val cy = y + h / 2f
                    d[at + QuadInstance.GRADIENT] = cx - dx * half
                    d[at + QuadInstance.GRADIENT + 1] = cy - dy * half
                    d[at + QuadInstance.GRADIENT + 2] = cx + dx * half
                    d[at + QuadInstance.GRADIENT + 3] = cy + dy * half
                    val count = stops(fill)
                    for (i in 0 until QuadInstance.MAX_STOPS) {
                        val k = min(i, count - 1)
                        d[at + QuadInstance.STOP_POSITIONS + i] = stopPositions[k]
                        writeColor(d, at + QuadInstance.STOP_COLORS + 4 * i, stopColors[k])
                    }
                    d[at + QuadInstance.STOP_COUNT] = count.toFloat()
                }
            }
        }

        /**
         * The stops of [gradient] in [stopColors] and [stopPositions]. One with more than an instance
         * holds is sampled at as many even steps instead, which is close for smooth gradients.
         */
        private fun stops(gradient: LinearGradient): Int {
            val source = gradient.stops
            if (source.isEmpty()) {
                stopColors[0] = 0
                stopPositions[0] = 0f
                return 1
            }
            if (source.size <= QuadInstance.MAX_STOPS) {
                for (i in source.indices) {
                    stopColors[i] = source[i].color.argb
                    stopPositions[i] = source[i].position
                }
                return source.size
            }
            val n = QuadInstance.MAX_STOPS
            for (i in 0 until n) {
                val t = i / (n - 1).toFloat()
                stopPositions[i] = t
                stopColors[i] = sample(gradient, t)
            }
            return n
        }

        private fun sample(gradient: LinearGradient, t: Float): Int {
            val stops = gradient.stops
            if (t <= stops[0].position) return stops[0].color.argb
            for (i in 1 until stops.size) {
                val a = stops[i - 1]
                val b = stops[i]
                if (t <= b.position) {
                    val span = b.position - a.position
                    return a.color.mix(b.color, if (span > 0f) (t - a.position) / span else 1f).argb
                }
            }
            return stops[stops.size - 1].color.argb
        }

        override fun shadow(
            x: Float, y: Float, width: Float, height: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            shadow: BoxShadow,
        ) {
            if (shadow.color.isTransparent) return
            val s = scale
            val spread = shadow.spread * s
            val left = (x + shadow.offsetX) * s - spread
            val top = (y + shadow.offsetY) * s - spread
            val w = width * s + 2f * spread
            val h = height * s + 2f * spread
            if (w <= 0f || h <= 0f) return
            val sigma = max(0f, shadow.blur / 2f) * s
            // A Gaussian is as good as nothing beyond three standard deviations.
            val reach = 3f * sigma + 1f
            if (!visible(left - reach, top - reach, left + w + reach, top + h + reach)) return
            val command = place(GpuFrame.DRAW_SHADOWS, 0, left - reach, top - reach, left + w + reach, top + h + reach)
            val at = shadows.add()
            shadowCommands = recordCommand(shadowCommands, shadows.count - 1, command)
            val d = shadows.data
            d[at] = left; d[at + 1] = top; d[at + 2] = w; d[at + 3] = h
            d[at + 4] = max(0f, topLeft * s + spread); d[at + 5] = max(0f, topRight * s + spread)
            d[at + 6] = max(0f, bottomRight * s + spread); d[at + 7] = max(0f, bottomLeft * s + spread)
            writeColor(d, at + ShadowInstance.COLOR, shadow.color.argb)
            d[at + ShadowInstance.SIGMA] = sigma
            d[at + 13] = 0f; d[at + 14] = 0f; d[at + 15] = 0f
            writeClip(d, at + ShadowInstance.CLIP_RECT)
            d[at + 24] = x * s; d[at + 25] = y * s; d[at + 26] = width * s; d[at + 27] = height * s
            d[at + 28] = topLeft * s; d[at + 29] = topRight * s
            d[at + 30] = bottomRight * s; d[at + 31] = bottomLeft * s
        }

        // A layout only its platform can draw: counted, not drawn.
        override fun text(layout: TextLayout, x: Float, y: Float) { frame?.let { it.skipped++ } }

        override fun glyphs(run: GlyphRun, x: Float, y: Float, color: Color) {
            if (color.isTransparent) return
            val s = scale
            // A run outside the frame or the clip is left out whole, before its glyphs are looked
            // up and drawn into the atlas: a list scrolled by holds thousands. An em of room up,
            // down and to the sides, and two above, covers what glyphs reach beyond the run's
            // advance and its baseline (accents, descenders, swashes).
            val em = run.size
            if (!visible((x - em) * s, (y - 2f * em) * s, (x + run.advance + em) * s, (y + em) * s)) return
            val size = run.size * s
            val ids = run.glyphs
            val positions = run.positions
            for (i in ids.indices) {
                val gx = (x + positions[2 * i]) * s
                val gy = (y + positions[2 * i + 1]) * s
                // A quarter of a pixel apart horizontally, whole pixels vertically, as Skia places them.
                val quarters = floor(gx * SUBPIXELS + 0.5f).toInt()
                val pixelX = quarters.floorDiv(SUBPIXELS)
                val subpixel = quarters - pixelX * SUBPIXELS
                val pixelY = floor(gy + 0.5f).toInt()
                val tile = atlas.tile(run.font, ids[i], size, subpixel, color.argb)
                if (tile < 0) continue
                glyph(tile, pixelX, pixelY, color)
            }
        }

        // A text's soft shadow is its glyphs blurred, one tile each, as Skia and Android blur
        // them. The visitor's own way, faint copies of the sharp glyphs around the shadow's
        // place, shows as so many texts once the blur is wider than the strokes are thick,
        // which under small text is at once; it is kept for what would not fit the atlas.
        override fun glyphShadow(run: GlyphRun, x: Float, y: Float, color: Color, offsetX: Float, offsetY: Float, blur: Float) {
            if (color.isTransparent) return
            val s = scale
            val spread = blur * s
            if (spread <= 0.5f) {
                glyphs(run, x + offsetX, y + offsetY, color)
                return
            }
            val size = run.size * s
            if (!atlas.blursShadow(size, spread)) {
                super.glyphShadow(run, x, y, color, offsetX, offsetY, blur)
                return
            }
            val left = x + offsetX
            val baseline = y + offsetY
            // As for the glyphs themselves, with the blur's reach on every side.
            val room = run.size + 1.5f * blur
            if (!visible((left - room) * s, (baseline - room - run.size) * s, (left + run.advance + room) * s, (baseline + room) * s)) return
            val ids = run.glyphs
            val positions = run.positions
            for (i in ids.indices) {
                val tile = atlas.shadowTile(run.font, ids[i], size, spread)
                if (tile < 0) continue
                glyph(tile, floor((left + positions[2 * i]) * s + 0.5f).toInt(), floor((baseline + positions[2 * i + 1]) * s + 0.5f).toInt(), color)
            }
        }

        /** An instance showing [tile] of the atlas with its origin at pixel ([pixelX], [pixelY]). */
        private fun glyph(tile: Int, pixelX: Int, pixelY: Int, color: Color) {
            val left = (pixelX + atlas.tileLeft(tile)).toFloat()
            val top = (pixelY + atlas.tileTop(tile)).toFloat()
            val w = atlas.tileWidth(tile).toFloat()
            val h = atlas.tileHeight(tile).toFloat()
            if (!visible(left, top, left + w, top + h)) return
            val command = place(GpuFrame.DRAW_GLYPHS, atlas.tilePage(tile), left, top, left + w, top + h)
            val at = glyphs.add()
            glyphCommands = recordCommand(glyphCommands, glyphs.count - 1, command)
            val d = glyphs.data
            d[at] = left; d[at + 1] = top; d[at + 2] = w; d[at + 3] = h
            d[at + 4] = atlas.tileX(tile).toFloat(); d[at + 5] = atlas.tileY(tile).toFloat()
            d[at + 6] = 0f; d[at + 7] = 0f
            writeColor(d, at + GlyphInstance.COLOR, color.argb)
            writeClip(d, at + GlyphInstance.CLIP_RECT)
        }

        override fun picture(
            image: Image,
            x: Float, y: Float, width: Float, height: Float,
            sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
        ) = picture(
            image, x, y, width, height, sourceX, sourceY, sourceWidth, sourceHeight,
            topLeft, topRight, bottomRight, bottomLeft, Color.Transparent, null,
        )

        override fun picture(
            image: Image,
            x: Float, y: Float, width: Float, height: Float,
            sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            tint: Color,
        ) = picture(
            image, x, y, width, height, sourceX, sourceY, sourceWidth, sourceHeight,
            topLeft, topRight, bottomRight, bottomLeft, tint, null,
        )

        override fun picture(
            image: Image,
            x: Float, y: Float, width: Float, height: Float,
            sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            filter: ColorMatrix,
        ) = picture(
            image, x, y, width, height, sourceX, sourceY, sourceWidth, sourceHeight,
            topLeft, topRight, bottomRight, bottomLeft, Color.Transparent, filter,
        )

        /** A transparent [tint] stands for the image's own colours, or what [filter] makes of them. */
        private fun picture(
            image: Image,
            x: Float, y: Float, width: Float, height: Float,
            sourceX: Float, sourceY: Float, sourceWidth: Float, sourceHeight: Float,
            topLeft: Float, topRight: Float, bottomRight: Float, bottomLeft: Float,
            tint: Color, filter: ColorMatrix?,
        ) {
            if (width <= 0f || height <= 0f || sourceWidth <= 0f || sourceHeight <= 0f) return
            val s = scale
            val left = x * s
            val top = y * s
            val w = width * s
            val h = height * s
            // Before the store reads the image's pixels: an image never shown is never read.
            if (!visible(left - 1f, top - 1f, left + w + 1f, top + h + 1f)) return
            val id = images?.id(image) ?: -1
            if (id < 0) {
                frame?.let { it.skipped++ }
                return
            }
            val command = place(GpuFrame.DRAW_IMAGES, id, left - 1f, top - 1f, left + w + 1f, top + h + 1f)
            val at = pictures.add()
            pictureCommands = recordCommand(pictureCommands, pictures.count - 1, command)
            val d = pictures.data
            d[at] = left; d[at + 1] = top; d[at + 2] = w; d[at + 3] = h
            d[at + 4] = sourceX; d[at + 5] = sourceY; d[at + 6] = sourceWidth; d[at + 7] = sourceHeight
            d[at + 8] = topLeft * s; d[at + 9] = topRight * s; d[at + 10] = bottomRight * s; d[at + 11] = bottomLeft * s
            writeClip(d, at + ImageInstance.CLIP_RECT)
            if (tint.isTransparent) {
                d[at + ImageInstance.OPACITY] = 1f
                d[at + ImageInstance.TINT] = if (filter == null) -1f else -2f; d[at + ImageInstance.TINT + 1] = 0f; d[at + ImageInstance.TINT + 2] = 0f
            } else {
                d[at + ImageInstance.OPACITY] = tint.alpha / 255f
                d[at + ImageInstance.TINT] = tint.red / 255f
                d[at + ImageInstance.TINT + 1] = tint.green / 255f
                d[at + ImageInstance.TINT + 2] = tint.blue / 255f
            }
            val matrix = at + ImageInstance.FILTER
            if (filter == null) {
                d.fill(0f, matrix, matrix + 20)
            } else {
                for (row in 0 until 4) {
                    for (column in 0 until 4) d[matrix + row * 4 + column] = filter[row, column]
                    d[matrix + 16 + row] = filter[row, 4]
                }
            }
        }

        // A path is drawn as a mask in the atlas, as a glyph is: the fill and the outline each
        // a mask of their own, in the order the Skia renderer draws them.
        override fun vector(
            path: Path,
            x: Float, y: Float, scaleX: Float, scaleY: Float,
            fill: Color, stroke: Color, strokeWidth: Float,
        ) {
            if (fill.isTransparent && stroke.isTransparent) return
            val outline = if (stroke.isTransparent) 0f else strokeWidth
            if (!pathVisible(path, x, y, scaleX, scaleY, outline)) return
            if (!fill.isTransparent) mask(path, x, y, scaleX, scaleY, false, 0f, fill)
            if (!stroke.isTransparent) mask(path, x, y, scaleX, scaleY, true, strokeWidth, stroke)
        }

        override fun path(path: Path, x: Float, y: Float, paint: PathPaint) {
            if (paint.gradient == null && paint.color.isTransparent) return
            if (!pathVisible(path, x, y, 1f, 1f, 0f)) return
            // A gradient is in its tile, colours and all; a plain colour is given to the mask.
            mask(path, x, y, 1f, 1f, false, 0f, if (paint.gradient == null) paint.color else Color(0xFF000000.toInt()), paint)
        }

        /**
         * Whether [path] can reach into the frame and the clip, before it is drawn into the
         * atlas: the box of its points, which holds its curves too, widened by half its outline,
         * its blur and the pixel its smooth edge takes.
         */
        private fun pathVisible(path: Path, x: Float, y: Float, scaleX: Float, scaleY: Float, outline: Float): Boolean {
            fun p(i: Int) = path.coordinate(i)
            val count = path.coordinateCount
            if (count < 2) return false
            var x0 = p(0)
            var x1 = x0
            var y0 = p(1)
            var y1 = y0
            var i = 2
            while (i + 1 < count) {
                val px = p(i)
                val py = p(i + 1)
                if (px < x0) x0 = px else if (px > x1) x1 = px
                if (py < y0) y0 = py else if (py > y1) y1 = py
                i += 2
            }
            val s = scale
            // Three sigmas of a soft edge, and a sigma is half the blur.
            val reach = (outline / 2f + 1.5f * path.blur) * max(abs(scaleX), abs(scaleY)) * s + 2f
            val left = (x + min(x0 * scaleX, x1 * scaleX)) * s - reach
            val right = (x + max(x0 * scaleX, x1 * scaleX)) * s + reach
            val top = (y + min(y0 * scaleY, y1 * scaleY)) * s - reach
            val bottom = (y + max(y0 * scaleY, y1 * scaleY)) * s + reach
            return visible(left, top, right, bottom)
        }

        private fun mask(
            path: Path, x: Float, y: Float, scaleX: Float, scaleY: Float,
            stroke: Boolean, strokeWidth: Float, color: Color, paint: PathPaint? = null,
        ) {
            if (!atlas.drawsPaths) {
                frame?.let { it.skipped++ }
                return
            }
            val s = scale
            // Quarters of a pixel in both directions: a path has no baseline to stand on.
            val quartersX = floor(x * s * SUBPIXELS + 0.5f).toInt()
            val quartersY = floor(y * s * SUBPIXELS + 0.5f).toInt()
            val pixelX = quartersX.floorDiv(SUBPIXELS)
            val pixelY = quartersY.floorDiv(SUBPIXELS)
            val tiles = atlas.mask(
                path, scaleX * s, scaleY * s, quartersX - pixelX * SUBPIXELS, quartersY - pixelY * SUBPIXELS,
                stroke, strokeWidth, paint,
            ) ?: return
            for (tile in tiles) glyph(tile, pixelX, pixelY, color)
        }

        override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float) =
            triangles(xy, colors, count, x, y, null)

        // Each triangle is an instance of its own; those of one operation follow each other and
        // so join one draw call, in their order. With depths, those of one operation share a
        // depth buffer and those of no other.
        override fun triangles(xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?) =
            triangles(xy, colors, count, x, y, depths, null)

        override fun triangles(
            xy: FloatArray, colors: IntArray, count: Int, x: Float, y: Float, depths: FloatArray?, pictures: TrianglePictures?,
        ) {
            val s = scale
            // The first command of this operation, for those with depths.
            val from = if (depths != null) commands else -1
            // The picture of the triangle before, which most have too, and its texture.
            var last: TrianglePicture? = null
            var sizes: ImageStore.Sizes? = null
            // The same of a finish, and which light is on this operation's.
            val light = pictures?.finishLight
            var lastFinish: Finish? = null
            var lastColor: TrianglePicture? = null
            var sheet: ImageStore.Sheet? = null
            var lit = -1
            for (t in 0 until count) {
                val p = 6 * t
                val picture = pictures?.pictures?.get(t)
                val finish = if (light != null) pictures.finishes[t] else null
                if (finish != null) {
                    if (finish !== lastFinish || picture !== lastColor) {
                        lastFinish = finish
                        lastColor = picture
                        sheet = images?.sheet(sheetOf(finish, picture))
                    }
                    // Without the pixels of its pictures it is one lit at its corners.
                    if (sheet != null) {
                        if (lit < 0) lit = keepLight(light!!)
                        finishTriangle(from, xy, x, y, t, depths, pictures!!, finish, picture, sheet, lit)
                        continue
                    }
                }
                if (picture !== last) {
                    last = picture
                    sizes = if (picture != null) images?.sizes(picture.image) else null
                }
                // A picture whose pixels cannot be had leaves the triangle its plain colours.
                val shown = if (sizes != null) picture else null
                val c = if (shown != null) pictures!!.light else colors
                triangle(
                    from,
                    (x + xy[p]) * s, (y + xy[p + 1]) * s, (x + xy[p + 2]) * s, (y + xy[p + 3]) * s,
                    (x + xy[p + 4]) * s, (y + xy[p + 5]) * s,
                    c[3 * t], c[3 * t + 1], c[3 * t + 2],
                    if (depths != null) depths[3 * t] else 0f,
                    if (depths != null) depths[3 * t + 1] else 0f,
                    if (depths != null) depths[3 * t + 2] else 0f,
                    shown, sizes, pictures?.places, p,
                )
            }
        }

        /**
         * One triangle, its corners in device pixels, with a colour and a depth each. With depths,
         * [from] is the first command of its operation, else -1. With a [picture], [sizes] are
         * its, and the corners' places in it are six floats of [places] from [placesAt] on.
         */
        private fun triangle(
            from: Int,
            x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float,
            c0: Int, c1: Int, c2: Int, z0: Float, z1: Float, z2: Float,
            picture: TrianglePicture? = null, sizes: ImageStore.Sizes? = null, places: FloatArray? = null, placesAt: Int = 0,
        ) {
            if ((c0 ushr 24) == 0 && (c1 ushr 24) == 0 && (c2 ushr 24) == 0) return
            val left = min(x0, min(x1, x2))
            val top = min(y0, min(y1, y2))
            val right = max(x0, max(x1, x2))
            val bottom = max(y0, max(y1, y2))
            if (!visible(left, top, right, bottom)) return
            val pictured = picture != null && sizes != null && places != null
            val texture = if (pictured) sizes!!.id else 0
            val command = if (from < 0) {
                place(if (pictured) GpuFrame.DRAW_PICTURE_TRIANGLES else GpuFrame.DRAW_TRIANGLES, texture, left, top, right, bottom)
            } else {
                val opaque = (c0 and c1 and c2) ushr 24 == 0xFF && (!pictured || sizes!!.opaque)
                val kind = if (pictured) GpuFrame.DRAW_DEPTH_PICTURE_TRIANGLES else GpuFrame.DRAW_DEPTH_TRIANGLES
                placeWithDepth(kind, texture, from, opaque, left, top, right, bottom)
            }
            val into = if (pictured) pictureTriangles else triangles
            val at = into.add()
            if (pictured) {
                pictureTriangleCommands = recordCommand(pictureTriangleCommands, into.count - 1, command)
            } else {
                triangleCommands = recordCommand(triangleCommands, into.count - 1, command)
            }
            val d = into.data
            d[at] = x0; d[at + 1] = y0; d[at + 2] = x1; d[at + 3] = y1
            d[at + 4] = x2; d[at + 5] = y2; d[at + 6] = 0f; d[at + 7] = 0f
            writeColor(d, at + TriangleInstance.COLORS, c0)
            writeColor(d, at + TriangleInstance.COLORS + 4, c1)
            writeColor(d, at + TriangleInstance.COLORS + 8, c2)
            writeClip(d, at + TriangleInstance.CLIP_RECT)
            val z = at + TriangleInstance.DEPTHS
            d[z] = z0; d[z + 1] = z1; d[z + 2] = z2; d[z + 3] = 0f
            if (pictured) writePicture(d, at, picture!!, sizes!!, places!!, placesAt)
        }

        // The key of a finish's sheet, by finish and picture of the colour, so that asking for one
        // that was there before makes no list.
        private fun sheetOf(finish: Finish, picture: TrianglePicture?): List<Image?> {
            if (picture == null && finish.roughMetalPicture == null && finish.normalPicture == null && finish.glowPicture == null) return NO_PICTURES
            val kept = sheetKeys[finish]
            if (kept != null && kept[0] === picture?.image) return kept
            return listOf(picture?.image, finish.roughMetalPicture?.image, finish.normalPicture?.image, finish.glowPicture?.image)
                .also {
                    // A finish may be made anew for every frame: those of long ago are of no use.
                    if (sheetKeys.size > 256) sheetKeys.clear()
                    sheetKeys[finish] = it
                }
        }

        private fun keepLight(light: FinishLight): Int {
            val at = finishLightCount * light.numbers.size
            if (at + light.numbers.size > finishLights.size) finishLights = finishLights.copyOf(finishLights.size * 2)
            light.numbers.copyInto(finishLights, at)
            return finishLightCount++
        }

        /** Triangle [t] of an operation as one that is lit at each pixel, by light [light] of [finishLights]. */
        private fun finishTriangle(
            from: Int, xy: FloatArray, x: Float, y: Float, t: Int, depths: FloatArray?, pictures: TrianglePictures,
            finish: Finish, picture: TrianglePicture?, sheet: ImageStore.Sheet, light: Int,
        ) {
            val s = scale
            val p = 6 * t
            val x0 = (x + xy[p]) * s; val y0 = (y + xy[p + 1]) * s
            val x1 = (x + xy[p + 2]) * s; val y1 = (y + xy[p + 3]) * s
            val x2 = (x + xy[p + 4]) * s; val y2 = (y + xy[p + 5]) * s
            val c0 = pictures.tints[3 * t]; val c1 = pictures.tints[3 * t + 1]; val c2 = pictures.tints[3 * t + 2]
            if ((c0 ushr 24) == 0 && (c1 ushr 24) == 0 && (c2 ushr 24) == 0) return
            val left = min(x0, min(x1, x2))
            val top = min(y0, min(y1, y2))
            val right = max(x0, max(x1, x2))
            val bottom = max(y0, max(y1, y2))
            if (!visible(left, top, right, bottom)) return
            val command = if (from < 0) {
                place(GpuFrame.DRAW_FINISH_TRIANGLES, sheet.id, left, top, right, bottom)
            } else {
                val opaque = (c0 and c1 and c2) ushr 24 == 0xFF && sheet.pictures[0]?.opaque != false
                placeWithDepth(GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES, sheet.id, from, opaque, left, top, right, bottom)
            }
            val at = finishTriangles.add()
            finishTriangleCommands = recordCommand(finishTriangleCommands, finishTriangles.count - 1, command)
            val d = finishTriangles.data
            d[at] = x0; d[at + 1] = y0; d[at + 2] = x1; d[at + 3] = y1; d[at + 4] = x2; d[at + 5] = y2
            d[at + FinishTriangleInstance.LIGHT] = light.toFloat()
            d[at + FinishTriangleInstance.NORMAL_SCALE] = finish.normalScale
            writeColor(d, at + TriangleInstance.COLORS, c0)
            writeColor(d, at + TriangleInstance.COLORS + 4, c1)
            writeColor(d, at + TriangleInstance.COLORS + 8, c2)
            writeClip(d, at + TriangleInstance.CLIP_RECT)
            for (k in 0 until 3) {
                d[at + TriangleInstance.DEPTHS + k] = if (depths != null) depths[3 * t + k] else 0f
                val face = 18 * t + 6 * k
                pictures.faces.copyInto(d, at + FinishTriangleInstance.CORNERS_IN_SPACE + 4 * k, face, face + 3)
                pictures.faces.copyInto(d, at + FinishTriangleInstance.FACES + 4 * k, face + 3, face + 6)
                d[at + FinishTriangleInstance.FACES + 4 * k + 3] = 0f
            }
            d[at + TriangleInstance.DEPTHS + 3] = 0f
            d[at + FinishTriangleInstance.METALLIC] = finish.metallic
            d[at + FinishTriangleInstance.ROUGHNESS] = finish.roughness
            d[at + FinishTriangleInstance.ROUGHNESS + 4] = 0f
            val places = at + FinishTriangleInstance.PLACES
            pictures.places.copyInto(d, places, p, p + 6)
            d[places + 6] = 0f; d[places + 7] = 0f
            val glow = finish.glow
            val shining = finish.glowStrength / 255f
            d[at + FinishTriangleInstance.GLOW] = glow.red * shining
            d[at + FinishTriangleInstance.GLOW + 1] = glow.green * shining
            d[at + FinishTriangleInstance.GLOW + 2] = glow.blue * shining
            d[at + FinishTriangleInstance.GLOW + 3] = 0f
            val screen = abs((x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0))
            val part = abs(
                (d[places + 2] - d[places]) * (d[places + 5] - d[places + 1]) - (d[places + 3] - d[places + 1]) * (d[places + 4] - d[places]),
            )
            for (n in 0 until FinishTriangleInstance.PICTURES) {
                val sizes = sheet.pictures[n]
                val into = at + FinishTriangleInstance.PARTS + 4 * n
                if (sizes == null) {
                    d.fill(0f, into, into + 4)
                    d[at + FinishTriangleInstance.HOW + n] = 0f
                    continue
                }
                val shown = when (n) { 0 -> picture; 1 -> finish.roughMetalPicture; 2 -> finish.normalPicture; else -> finish.glowPicture }!!
                val size = if (shown.smooth) sizeFor(part * sizes.part(0, 2) * sizes.part(0, 3) / screen, sizes.count) else 0
                for (i in 0 until 4) d[into + i] = sizes.part(size, i).toFloat()
                d[at + FinishTriangleInstance.HOW + n] = (repeat(shown.repeatX) + 3 * repeat(shown.repeatY) + if (shown.smooth) 9 else 0).toFloat()
            }
        }

        // Apart from the above, which runs for every triangle there is and should stay short.
        private fun writePicture(
            d: FloatArray, at: Int, picture: TrianglePicture, sizes: ImageStore.Sizes, places: FloatArray, placesAt: Int,
        ) {
            places.copyInto(d, at + PictureTriangleInstance.PLACES, placesAt, placesAt + 6)
            d[at + PictureTriangleInstance.REPEATS] = (repeat(picture.repeatX) + 3 * repeat(picture.repeatY)).toFloat()
            d[at + PictureTriangleInstance.SMOOTH] = if (picture.smooth) 1f else 0f
            val size = if (picture.smooth) {
                val screen = abs((d[at + 2] - d[at]) * (d[at + 5] - d[at + 1]) - (d[at + 3] - d[at + 1]) * (d[at + 4] - d[at]))
                val p = placesAt
                val part = abs(
                    (places[p + 2] - places[p]) * (places[p + 5] - places[p + 1]) -
                        (places[p + 3] - places[p + 1]) * (places[p + 4] - places[p]),
                ) * sizes.part(0, 2) * sizes.part(0, 3)
                sizeFor(part / screen, sizes.count)
            } else {
                0
            }
            for (i in 0 until 4) d[at + PictureTriangleInstance.PART + i] = sizes.part(size, i).toFloat()
        }

        private fun repeat(repeat: PictureRepeat): Int = when (repeat) {
            PictureRepeat.Clamp -> PictureTriangleInstance.CLAMP
            PictureRepeat.Repeat -> PictureTriangleInstance.REPEAT
            PictureRepeat.Mirror -> PictureTriangleInstance.MIRROR
        }

        /**
         * Which of [count] sizes to look at where [pixels] of the full picture fall on one of the
         * screen: the one nearest to one for one, as Skia picks it, each holding a quarter of the
         * pixels of the one before.
         */
        private fun sizeFor(pixels: Float, count: Int): Int {
            var size = 0
            var limit = 2f
            while (size < count - 1 && pixels > limit) {
                size++
                limit *= 4f
            }
            return size
        }

        // -----------------------------------------------------------------------------------------
        // Lines
        // -----------------------------------------------------------------------------------------

        /**
         * A line is not drawn as a path: a streak of rain is another line in every frame, and
         * each would be worked out and uploaded as a mask of its own. An upright or level one is
         * a box with round corners. A slanted one is triangles whose smooth edge is a rim one
         * pixel wide, in which the colour fades out: over the pixels across it, that gives what
         * the line covers of each.
         */
        override fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Color, width: Float) {
            if (color.isTransparent || !(width > 0f)) return
            if (x0 == x1 || y0 == y1) {
                val half = width / 2f
                val left = min(x0, x1) - half
                val top = min(y0, y1) - half
                plainQuad(left, top, max(x0, x1) + half - left, max(y0, y1) + half - top, half, color)
                return
            }
            val s = scale
            val ax = x0 * s
            val ay = y0 * s
            val bx = x1 * s
            val by = y1 * s
            val wide = width * s
            val outer = (wide + 1f) / 2f
            if (!visible(min(ax, bx) - outer, min(ay, by) - outer, max(ax, bx) + outer, max(ay, by) + outer)) return
            // Narrower than a pixel, it covers none fully: paler instead, over the same rim.
            val inner = abs(wide - 1f) / 2f
            val body = if (wide >= 1f) color.argb else color.withAlpha(color.alpha / 255f * wide).argb
            val faded = body and 0xFFFFFF

            // Around each end half a circle in steps that stay within a quarter of a pixel of it.
            val steps = ceil(PI.toFloat() / (2f * acos(1f - 0.25f / outer))).toInt().coerceIn(2, MOST_CAP_STEPS)
            val length = sqrt((bx - ax) * (bx - ax) + (by - ay) * (by - ay))
            // From the line's left side over its far end to its right, and back over the near one.
            var dx = (by - ay) / length
            var dy = -(bx - ax) / length
            val turnX = cos(PI.toFloat() / steps)
            val turnY = sin(PI.toFloat() / steps)
            val points = 2 * (steps + 1)
            for (i in 0 until points) {
                val far = i <= steps
                rim[4 * i] = (if (far) bx else ax) + dx * inner
                rim[4 * i + 1] = (if (far) by else ay) + dy * inner
                rim[4 * i + 2] = (if (far) bx else ax) + dx * outer
                rim[4 * i + 3] = (if (far) by else ay) + dy * outer
                // Both ends have a point at each side of the line, in the same direction.
                if (i == steps) continue
                val turned = dx * turnX - dy * turnY
                dy = dx * turnY + dy * turnX
                dx = turned
            }
            for (i in 0 until points) {
                val p = 4 * i
                val q = 4 * ((i + 1) % points)
                if (i in 1..points - 2) {
                    lineTriangle(rim[0], rim[1], rim[p], rim[p + 1], rim[q], rim[q + 1], body, body, body)
                }
                lineTriangle(rim[p], rim[p + 1], rim[p + 2], rim[p + 3], rim[q + 2], rim[q + 3], body, faded, faded)
                lineTriangle(rim[p], rim[p + 1], rim[q + 2], rim[q + 3], rim[q], rim[q + 1], body, faded, body)
            }
        }

        private fun lineTriangle(
            x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, c0: Int, c1: Int, c2: Int,
        ) = triangle(-1, x0, y0, x1, y1, x2, y2, c0, c1, c2, 0f, 0f, 0f)

        override fun circle(centerX: Float, centerY: Float, radius: Float, color: Color) {
            if (!color.isTransparent) plainQuad(centerX - radius, centerY - radius, 2f * radius, 2f * radius, radius, color)
        }

        // -----------------------------------------------------------------------------------------
        // Layers
        // -----------------------------------------------------------------------------------------

        override fun pushLayer(opacity: Float) = pushLayer(opacity, 1f, 0f, 0f)

        override fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float) =
            pushLayer(opacity, scale, originX, originY, 0f)

        override fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float, rotation: Float) =
            pushLayer(opacity, scale, originX, originY, rotation, BlendMode.Normal)

        // Only a layer can be read back while the frame is drawn, the target itself cannot.
        override fun pushLayer(opacity: Float, blend: BlendMode) {
            val alone = layerDepth == 0
            pushLayer(if (alone && blend.cuts) 0f else opacity, 1f, 0f, 0f, 0f, if (alone) BlendMode.Normal else blend)
        }

        private fun pushLayer(opacity: Float, scale: Float, originX: Float, originY: Float, rotation: Float, blend: BlendMode) {
            val begin = addCommand(GpuFrame.BEGIN_LAYER, 0)
            opacities[begin] = opacity
            val data = GpuFrame.LAYER_DATA * begin
            growths[data] = scale
            growths[data + 1] = originX * this@SceneBatcher.scale
            growths[data + 2] = originY * this@SceneBatcher.scale
            growths[data + 3] = rotation
            growths[data + 12] = blend.ordinal.toFloat()
            val turned = rotation != 0f
            if (turned) {
                // The clips around a turned layer lie as the window does, not as what is in the
                // layer: the picture of the layer is drawn through them, and inside it the
                // clips begin anew.
                writeClip(growths, data + 4)
                if ((clipDepth + 1) * 8 > clips.size) clips = clips.copyOf(clips.size * 2)
                val c = clipDepth * 8
                clips[c] = -NO_CLIP; clips[c + 1] = -NO_CLIP; clips[c + 2] = NO_CLIP; clips[c + 3] = NO_CLIP
                clips.fill(0f, c + 4, c + 8)
                clipDepth++
            } else {
                growths[data + 4] = -NO_CLIP; growths[data + 5] = -NO_CLIP
                growths[data + 6] = NO_CLIP; growths[data + 7] = NO_CLIP
                growths.fill(0f, data + 8, data + 12)
            }
            if ((layerDepth + 1) * LAYER > layers.size) layers = layers.copyOf(layers.size * 2)
            val at = layerDepth * LAYER
            layers[at] = begin
            layers[at + 1] = quads.count
            layers[at + 2] = shadows.count
            layers[at + 3] = glyphs.count
            layers[at + 4] = pictures.count
            layers[at + 5] = segmentStart
            layers[at + 6] = triangles.count
            layers[at + 7] = if (turned) clipDepth else -1
            layers[at + 8] = pictureTriangles.count
            layers[at + 9] = finishTriangles.count
            layerDepth++
            segmentStart = commands
        }

        override fun popLayer() {
            if (layerDepth == 0) return
            layerDepth--
            val at = layerDepth * LAYER
            val begin = layers[at]
            // The clips of a turned layer end with it, also those it did not pop.
            if (layers[at + 7] >= 0) clipDepth = layers[at + 7] - 1
            var nested = false
            for (i in begin + 1 until commands) if (kinds[i] == GpuFrame.BEGIN_LAYER) nested = true
            // What is drawn at another size or turned is a picture of what is in the layer: that
            // needs one.
            // What mixes with what is under it needs the two apart.
            val data = GpuFrame.LAYER_DATA * begin
            val plain = growths[data] == 1f && growths[data + 3] == 0f && growths[data + 12] == 0f
            if (plain && !nested && !overlaps(at)) {
                // Nothing in the layer is drawn over anything else in it: each instance can take the
                // opacity itself, and the layer is not needed.
                fade(at, opacities[begin])
                kinds[begin] = NONE
                segmentStart = layers[at + 5]
            } else {
                addCommand(GpuFrame.END_LAYER, 0)
                segmentStart = commands
            }
        }

        /** Whether any two instances added since the layer at [layer] of [layers] began cover a pixel in common. */
        private fun overlaps(layer: Int): Boolean {
            val quadStart = layers[layer + 1]
            val shadowStart = layers[layer + 2]
            val glyphStart = layers[layer + 3]
            val pictureStart = layers[layer + 4]
            val triangleStart = layers[layer + 6]
            val pictureTriangleStart = layers[layer + 8]
            val finishTriangleStart = layers[layer + 9]
            val n = (quads.count - quadStart) + (shadows.count - shadowStart) + (glyphs.count - glyphStart) +
                (pictures.count - pictureStart) + (triangles.count - triangleStart) +
                (pictureTriangles.count - pictureTriangleStart) + (finishTriangles.count - finishTriangleStart)
            if (n < 2) return false
            if (n > MAX_FADED) return true
            if (boxes.size < 4 * n) boxes = FloatArray(4 * n)
            var k = 0
            for (i in quadStart until quads.count) k = box(quads.data, i * QuadInstance.SIZE, 0f, k)
            for (i in shadowStart until shadows.count) {
                val at = i * ShadowInstance.SIZE
                k = box(shadows.data, at, 3f * shadows.data[at + ShadowInstance.SIGMA] + 1f, k)
            }
            for (i in glyphStart until glyphs.count) k = box(glyphs.data, i * GlyphInstance.SIZE, 0f, k)
            for (i in pictureStart until pictures.count) k = box(pictures.data, i * ImageInstance.SIZE, 0f, k)
            for (i in triangleStart until triangles.count) k = triangleBox(triangles.data, i * TriangleInstance.SIZE, k)
            for (i in pictureTriangleStart until pictureTriangles.count) {
                k = triangleBox(pictureTriangles.data, i * PictureTriangleInstance.SIZE, k)
            }
            for (i in finishTriangleStart until finishTriangles.count) {
                k = triangleBox(finishTriangles.data, i * FinishTriangleInstance.SIZE, k)
            }
            val b = boxes
            for (i in 0 until n) {
                for (j in i + 1 until n) {
                    if (b[4 * i] < b[4 * j + 2] && b[4 * j] < b[4 * i + 2] &&
                        b[4 * i + 1] < b[4 * j + 3] && b[4 * j + 1] < b[4 * i + 3]
                    ) {
                        return true
                    }
                }
            }
            return false
        }

        private fun box(data: FloatArray, at: Int, grow: Float, k: Int): Int {
            boxes[4 * k] = data[at] - grow
            boxes[4 * k + 1] = data[at + 1] - grow
            boxes[4 * k + 2] = data[at] + data[at + 2] + grow
            boxes[4 * k + 3] = data[at + 1] + data[at + 3] + grow
            return k + 1
        }

        private fun triangleBox(d: FloatArray, at: Int, k: Int): Int {
            boxes[4 * k] = min(d[at], min(d[at + 2], d[at + 4]))
            boxes[4 * k + 1] = min(d[at + 1], min(d[at + 3], d[at + 5]))
            boxes[4 * k + 2] = max(d[at], max(d[at + 2], d[at + 4]))
            boxes[4 * k + 3] = max(d[at + 1], max(d[at + 3], d[at + 5]))
            return k + 1
        }

        /** Gives the instances added since the layer at [layer] of [layers] began its [opacity]. */
        private fun fade(layer: Int, opacity: Float) {
            for (i in layers[layer + 6] until triangles.count) {
                val at = i * TriangleInstance.SIZE + TriangleInstance.COLORS
                for (corner in 0 until 3) triangles.data[at + 4 * corner + 3] *= opacity
            }
            for (i in layers[layer + 8] until pictureTriangles.count) {
                val at = i * PictureTriangleInstance.SIZE + TriangleInstance.COLORS
                for (corner in 0 until 3) pictureTriangles.data[at + 4 * corner + 3] *= opacity
            }
            for (i in layers[layer + 9] until finishTriangles.count) {
                val at = i * FinishTriangleInstance.SIZE + TriangleInstance.COLORS
                for (corner in 0 until 3) finishTriangles.data[at + 4 * corner + 3] *= opacity
            }
            for (i in layers[layer + 1] until quads.count) {
                val at = i * QuadInstance.SIZE
                quads.data[at + QuadInstance.BORDER_COLOR + 3] *= opacity
                for (s in 0 until QuadInstance.MAX_STOPS) {
                    quads.data[at + QuadInstance.STOP_COLORS + 4 * s + 3] *= opacity
                }
            }
            for (i in layers[layer + 2] until shadows.count) {
                shadows.data[i * ShadowInstance.SIZE + ShadowInstance.COLOR + 3] *= opacity
            }
            for (i in layers[layer + 3] until glyphs.count) {
                glyphs.data[i * GlyphInstance.SIZE + GlyphInstance.COLOR + 3] *= opacity
            }
            for (i in layers[layer + 4] until pictures.count) {
                pictures.data[i * ImageInstance.SIZE + ImageInstance.OPACITY] *= opacity
            }
        }

    }

    // -----------------------------------------------------------------------------------------
    // Batching
    // -----------------------------------------------------------------------------------------

    /**
     * The command an instance of [kind] and [texture] covering the given box joins: the last of
     * its kind and texture, if nothing drawn after it overlaps the box, or a new one.
     */
    private fun place(kind: Int, texture: Int, left: Float, top: Float, right: Float, bottom: Float): Int {
        var i = commands - 1
        var looked = 0
        while (i >= segmentStart && looked < LOOKBACK) {
            val k = kinds[i]
            if (k == NONE) {
                i--
                continue
            }
            if (k == kind && textures[i] == texture) {
                grow(i, left, top, right, bottom)
                counts[i]++
                return i
            }
            if (!GpuFrame.isDraw(k)) break
            if (covers(i, left, top, right, bottom)) break
            i--
            looked++
        }
        val command = addCommand(kind, texture)
        grow(command, left, top, right, bottom)
        counts[command] = 1
        return command
    }

    /**
     * [place] for a triangle with depths, whose operation began with command [from]: it joins
     * that operation's commands only. What is nearer shows whatever is drawn first, so where
     * pictures take turns and the operation has [MANY] commands already, an [opaque] triangle
     * joins its own over ones that cover it, too. Only of two as near the wrong one could show.
     */
    private fun placeWithDepth(
        kind: Int, texture: Int, from: Int, opaque: Boolean, left: Float, top: Float, right: Float, bottom: Float,
    ): Int {
        var i = commands - 1
        val anywhere = opaque && commands - from >= MANY
        val end = max(from, commands - if (anywhere) 8 * LOOKBACK else LOOKBACK)
        while (i >= end) {
            if (kinds[i] == kind && textures[i] == texture) {
                grow(i, left, top, right, bottom)
                counts[i]++
                return i
            }
            if (!anywhere && covers(i, left, top, right, bottom)) break
            i--
        }
        val command = addCommand(kind, texture)
        goesOn[command] = command > from
        grow(command, left, top, right, bottom)
        counts[command] = 1
        return command
    }

    /** Whether one of the areas of [command] overlaps the box. */
    private fun covers(command: Int, left: Float, top: Float, right: Float, bottom: Float): Boolean {
        val a = areas
        var at = 4 * AREAS * command
        for (n in 0 until areaCounts[command]) {
            if (left < a[at + 2] && a[at] < right && top < a[at + 3] && a[at + 1] < bottom) return true
            at += 4
        }
        return false
    }

    /**
     * Adds the box to the areas of [command]: to one it touches, as a new one while there are
     * fewer than [AREAS], or else to the one it makes grow least.
     */
    private fun grow(command: Int, left: Float, top: Float, right: Float, bottom: Float) {
        val a = areas
        val base = 4 * AREAS * command
        val count = areaCounts[command]
        var target = -1
        for (n in 0 until count) {
            val at = base + 4 * n
            // Touching counts: the next glyph of a line belongs with the ones before it.
            if (left <= a[at + 2] + 1f && a[at] - 1f <= right && top <= a[at + 3] + 1f && a[at + 1] - 1f <= bottom) {
                target = n
                break
            }
        }
        if (target < 0 && count < AREAS) {
            val at = base + 4 * count
            a[at] = left; a[at + 1] = top; a[at + 2] = right; a[at + 3] = bottom
            areaCounts[command] = count + 1
            return
        }
        if (target < 0) {
            var least = Float.MAX_VALUE
            for (n in 0 until count) {
                val at = base + 4 * n
                val merged = (max(a[at + 2], right) - min(a[at], left)) * (max(a[at + 3], bottom) - min(a[at + 1], top))
                val grown = merged - (a[at + 2] - a[at]) * (a[at + 3] - a[at + 1])
                if (grown < least) {
                    least = grown
                    target = n
                }
            }
        }
        val at = base + 4 * target
        a[at] = min(a[at], left)
        a[at + 1] = min(a[at + 1], top)
        a[at + 2] = max(a[at + 2], right)
        a[at + 3] = max(a[at + 3], bottom)
    }

    private fun addCommand(kind: Int, texture: Int): Int {
        if (commands == kinds.size) {
            val size = commands * 2
            kinds = kinds.copyOf(size)
            textures = textures.copyOf(size)
            counts = counts.copyOf(size)
            opacities = opacities.copyOf(size)
            growths = growths.copyOf(GpuFrame.LAYER_DATA * size)
            areas = areas.copyOf(4 * AREAS * size)
            areaCounts = areaCounts.copyOf(size)
            goesOn = goesOn.copyOf(size)
        }
        kinds[commands] = kind
        textures[commands] = texture
        counts[commands] = 0
        opacities[commands] = 1f
        areaCounts[commands] = 0
        goesOn[commands] = false
        return commands++
    }

    private fun recordCommand(into: IntArray, instance: Int, command: Int): IntArray {
        val array = if (instance < into.size) into else into.copyOf(max(instance + 1, into.size * 2))
        array[instance] = command
        return array
    }

    /** Copies the commands into [frame], each with the instances of its kind in one slice. */
    private fun finish(frame: GpuFrame) {
        if (cursor.size < commands) cursor = IntArray(max(commands, cursor.size * 2))
        var quadNext = 0
        var shadowNext = 0
        var glyphNext = 0
        var pictureNext = 0
        var triangleNext = 0
        var pictureTriangleNext = 0
        var finishTriangleNext = 0
        for (c in 0 until commands) {
            when (val kind = kinds[c]) {
                NONE -> {}
                GpuFrame.DRAW_QUADS, GpuFrame.DRAW_HOLES -> {
                    cursor[c] = quadNext
                    frame.addCommand(kind, 0, quadNext, counts[c], 1f)
                    quadNext += counts[c]
                }
                GpuFrame.DRAW_SHADOWS -> {
                    cursor[c] = shadowNext
                    frame.addCommand(kind, 0, shadowNext, counts[c], 1f)
                    shadowNext += counts[c]
                }
                GpuFrame.DRAW_GLYPHS -> {
                    cursor[c] = glyphNext
                    frame.addCommand(kind, textures[c], glyphNext, counts[c], 1f)
                    glyphNext += counts[c]
                }
                GpuFrame.DRAW_IMAGES -> {
                    cursor[c] = pictureNext
                    frame.addCommand(kind, textures[c], pictureNext, counts[c], 1f)
                    pictureNext += counts[c]
                }
                GpuFrame.DRAW_TRIANGLES, GpuFrame.DRAW_DEPTH_TRIANGLES -> {
                    cursor[c] = triangleNext
                    frame.addCommand(kind, 0, triangleNext, counts[c], 1f, goesOn[c])
                    triangleNext += counts[c]
                }
                GpuFrame.DRAW_PICTURE_TRIANGLES, GpuFrame.DRAW_DEPTH_PICTURE_TRIANGLES -> {
                    cursor[c] = pictureTriangleNext
                    frame.addCommand(kind, textures[c], pictureTriangleNext, counts[c], 1f, goesOn[c])
                    pictureTriangleNext += counts[c]
                }
                GpuFrame.DRAW_FINISH_TRIANGLES, GpuFrame.DRAW_DEPTH_FINISH_TRIANGLES -> {
                    cursor[c] = finishTriangleNext
                    frame.addCommand(kind, textures[c], finishTriangleNext, counts[c], 1f, goesOn[c])
                    finishTriangleNext += counts[c]
                }
                GpuFrame.BEGIN_LAYER -> frame.addLayer(opacities[c], growths, GpuFrame.LAYER_DATA * c)
                else -> frame.addCommand(kind, 0, 0, 0, opacities[c])
            }
        }
        scatter(quads, quadCommands, frame.quads)
        scatter(shadows, shadowCommands, frame.shadows)
        scatter(glyphs, glyphCommands, frame.glyphs)
        scatter(pictures, pictureCommands, frame.images)
        scatter(triangles, triangleCommands, frame.triangles)
        scatter(pictureTriangles, pictureTriangleCommands, frame.pictureTriangles)
        scatter(finishTriangles, finishTriangleCommands, frame.finishTriangles)
        lightFinishes(frame.finishTriangles)
    }

    /** Puts the lights after the triangles in [to] and tells each triangle where its own is. */
    private fun lightFinishes(to: InstanceBuffer) {
        val triangles = to.count
        if (triangles == 0) return
        to.ensureCount(triangles + finishLightCount)
        val stride = to.stride
        for (i in 0 until triangles) {
            val at = i * stride + FinishTriangleInstance.LIGHT
            to.data[at] = (triangles + to.data[at]) * (stride / 4)
        }
        val numbers = 4 * FinishLight.ROWS
        for (n in 0 until finishLightCount) {
            val at = (triangles + n) * stride
            finishLights.copyInto(to.data, at, n * numbers, (n + 1) * numbers)
            to.data.fill(0f, at + numbers, at + stride)
        }
    }

    /** Copies [from] into [to] so that the instances of each command are next to each other. */
    private fun scatter(from: InstanceBuffer, commandOf: IntArray, to: InstanceBuffer) {
        to.ensureCount(from.count)
        val stride = from.stride
        val source = from.data
        val target = to.data
        for (i in 0 until from.count) {
            val c = commandOf[i]
            val slot = cursor[c]++
            source.copyInto(target, slot * stride, i * stride, i * stride + stride)
        }
    }

    private companion object {
        /** A command that was a layer's start until the layer turned out not to be needed. */
        const val NONE = -1

        /** How many commands back an instance may join one, see [place]. */
        const val LOOKBACK = 32

        /** From how many commands on an operation of triangles with depths keeps no order, see [placeWithDepth]. */
        const val MANY = 8

        /** Ints per open layer, see [layers]. */
        const val LAYER = 10

        /** How many boxes a command keeps of where its instances are, see [grow]. */
        const val AREAS = 8

        /** A layer with more instances than this is drawn as a layer, without testing them. */
        const val MAX_FADED = 256

        /** Stands for "no clip": far beyond any window. */
        const val NO_CLIP = 1e9f

        /** What a finish without pictures asks the [ImageStore] for. */
        val NO_PICTURES: List<Image?> = listOf(null, null, null, null)

        /** How close two corners must be to count as the same, in device pixels. */
        const val CORNER = 0.5f

        // The most corners a line's round end gets, enough for one as wide as a finger.
        const val MOST_CAP_STEPS = 24

        fun writeColor(data: FloatArray, at: Int, argb: Int) {
            data[at] = ((argb ushr 16) and 0xFF) / 255f
            data[at + 1] = ((argb ushr 8) and 0xFF) / 255f
            data[at + 2] = (argb and 0xFF) / 255f
            data[at + 3] = ((argb ushr 24) and 0xFF) / 255f
        }
    }
}
