package dev.kpui.gpu

import dev.kpui.BlendMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The layout of a quad instance: a box with rounded corners, borders of their own width on each
 * side, and a fill of one colour or a gradient of up to [MAX_STOPS] stops. Offsets are in floats
 * and every group starts on a multiple of four, as a GPU buffer of `vec4`s wants it. Positions
 * and sizes are in device pixels; colours are RGBA from 0 to 1, not premultiplied.
 */
object QuadInstance {
    /** x, y, width, height. */
    const val BOUNDS = 0

    /** Corner radii: top left, top right, bottom right, bottom left. */
    const val RADII = 4

    /** Border widths: top, right, bottom, left. */
    const val BORDER_WIDTHS = 8
    const val BORDER_COLOR = 12

    /** The clip, see [ClipStack]: a box (left, top, right, bottom) and its corner radii. */
    const val CLIP_RECT = 16
    const val CLIP_RADII = 20

    /** Start and end of the gradient line: x0, y0, x1, y1. Unused for one colour. */
    const val GRADIENT = 24

    /** Where the stops are on the gradient line, from 0 to 1. */
    const val STOP_POSITIONS = 28

    /** RGBA of each stop; a fill of one colour is one stop. */
    const val STOP_COLORS = 32

    /** How many stops there are, from 1 to [MAX_STOPS]. */
    const val STOP_COUNT = 48
    const val SIZE = 52
    const val MAX_STOPS = 4
}

/**
 * The layout of a shadow instance: a box with rounded corners, blurred, and left out where the
 * box it belongs to ([HOLE]) is, as the Skia renderer does it.
 */
object ShadowInstance {
    /** The shadow's box before blurring, offset and spread included: x, y, width, height. */
    const val BOUNDS = 0
    const val RADII = 4
    const val COLOR = 8

    /** The standard deviation of the blur in device pixels; 0 is a sharp edge. */
    const val SIGMA = 12
    const val CLIP_RECT = 16
    const val CLIP_RADII = 20

    /** The box that casts the shadow, x, y, width, height, where none of it shows. */
    const val HOLE = 24
    const val HOLE_RADII = 28
    const val SIZE = 32
}

/**
 * The layout of a glyph instance: a rectangle of whole device pixels that shows a tile of the
 * glyph atlas pixel for pixel.
 */
object GlyphInstance {
    /** x, y, width, height on screen. */
    const val BOUNDS = 0

    /** x, y of the tile in its atlas page, then two unused; the size is the one of [BOUNDS]. */
    const val TILE = 4

    /** The text colour. A colour glyph (an emoji) brings its own and takes only the alpha. */
    const val COLOR = 8
    const val CLIP_RECT = 12
    const val CLIP_RADII = 16
    const val SIZE = 20
}

/**
 * The layout of an image instance: a part of an image ([SOURCE], in its pixels) scaled into a box
 * with rounded corners, sampled between pixels (bilinear) as the Skia renderer does it.
 */
object ImageInstance {
    /** x, y, width, height on screen. */
    const val BOUNDS = 0

    /** x, y, width, height of the part of the image shown, in its pixels. */
    const val SOURCE = 4
    const val RADII = 8
    const val CLIP_RECT = 12
    const val CLIP_RADII = 16

    /** The opacity the image is drawn with. */
    const val OPACITY = 20

    /**
     * Red, green and blue of the one colour the image's shape is drawn in; red is -1 for an
     * image in its own colours and -2 for one whose colours go through [FILTER].
     */
    const val TINT = 21

    /**
     * The colour matrix of a filtered image, else zeros: four rows of how much of its red,
     * green, blue and alpha make the red, green, blue and alpha drawn, then what is added to
     * each of the four.
     */
    const val FILTER = 24
    const val SIZE = 44
}

/**
 * The layout of a triangle instance: three corners, a colour at each, blended across the
 * triangle, the clip, and a depth at each corner. Drawn without anti-aliasing (the triangles
 * of a mesh meet without seams then): a pixel is covered when its centre is inside, an edge
 * pixel by the rule that GPUs and Skia follow, top and left edges in.
 */
object TriangleInstance {
    /** x, y of the first corner, then of the second. */
    const val CORNERS = 0

    /** x, y of the third corner, then two unused. */
    const val THIRD = 4

    /** RGBA of each corner, one after the other. */
    const val COLORS = 8
    const val CLIP_RECT = 20
    const val CLIP_RADII = 24

    /**
     * The depth of each corner, from 0 (near) to 1 (far), then one unused: only
     * [GpuFrame.DRAW_DEPTH_TRIANGLES] looks at them.
     */
    const val DEPTHS = 28
    const val SIZE = 32
}

/**
 * The layout of a triangle that carries a picture: a [TriangleInstance], whose colours are the
 * light the picture is multiplied by, then where in the picture each corner lies, and which
 * part of the texture is the picture. A texture holds a picture in several sizes, each half the
 * one before ([ImageStore.sizes]); [SceneBatcher] picks the one that fits how large the
 * triangle is on the screen, since that is the same all over a flat triangle.
 */
object PictureTriangleInstance {
    /**
     * The place of the first corner, then of the second, each x, y from 0 to 1 across the
     * picture, and beyond that where it repeats.
     */
    const val PLACES = 32

    /** The place of the third corner. */
    const val THIRD_PLACE = 36

    /** How the picture goes on beyond its edges: along x, plus three times along y ([CLAMP], [REPEAT], [MIRROR]). */
    const val REPEATS = 38

    /** 1 if a place between pixels mixes the four around it, 0 if it shows the nearest. */
    const val SMOOTH = 39

    /** x, y, width, height of the size of the picture to look at, in pixels of the texture. */
    const val PART = 40
    const val SIZE = 44

    const val CLAMP = 0
    const val REPEAT = 1
    const val MIRROR = 2
}

/**
 * The layout of a triangle with a finish ([dev.kpui.Finish]), which is lit at each pixel: the
 * corners, the clip and the depths are those of a [TriangleInstance], its colours those of the
 * surface without light, then come what the light needs to know about the corners, and up to
 * four pictures in one texture ([ImageStore.sheet]): that of the colour, that of the shares
 * (red: how open to the light from around, green: rough, blue: metallic), the normals' and the
 * glow's.
 */
object FinishTriangleInstance {
    /**
     * Which `vec4` of the frame's [GpuFrame.finishTriangles] the light on it begins at: the rows of
     * [dev.kpui.FinishLight.numbers], which follow after the last triangle.
     */
    const val LIGHT = 6

    /** How much the picture of the normals tilts the surface. */
    const val NORMAL_SCALE = 7

    /** Where each corner is, as the camera sees it (x, y, z), each followed by one of the numbers below. */
    const val CORNERS_IN_SPACE = 32
    const val METALLIC = 35
    const val ROUGHNESS = 39

    /** The way the surface faces at each corner, as the camera sees it, each followed by one unused. */
    const val FACES = 44

    /** The corners' places in the pictures, x and y each as in [PictureTriangleInstance.PLACES], then two unused. */
    const val PLACES = 56

    /** The light the surface gives off, red, green and blue as they are shown; then one unused. */
    const val GLOW = 64

    /**
     * For each of the four pictures x, y, width and height of the size to look at, in pixels of
     * the texture; a width of 0 for one that is not there.
     */
    const val PARTS = 68

    /**
     * For each of the pictures, how it goes on beyond its edges, as [PictureTriangleInstance.REPEATS],
     * and 9 more if a place between pixels mixes the four around it.
     */
    const val HOW = 84
    const val SIZE = 88

    const val PICTURES = 4
}

/** A growing array of instances of [stride] floats each, kept from frame to frame. */
class InstanceBuffer(val stride: Int) {
    /** The instances one after the other. Only the first [count] are valid. */
    var data = FloatArray(stride * 64)
        private set

    var count = 0
        internal set

    internal fun clear() { count = 0 }

    /** Makes room for one more instance and returns where its floats start. */
    internal fun add(): Int {
        val at = count * stride
        if (at + stride > data.size) data = data.copyOf(maxOf(at + stride, data.size * 2))
        count++
        return at
    }

    internal fun ensureCount(instances: Int) {
        if (instances * stride > data.size) data = data.copyOf(maxOf(instances * stride, data.size * 2))
        count = instances
    }
}

/**
 * What a GPU renderer draws for one frame: a list of commands in the order they are drawn, and
 * the instances the draw commands take their slices of. [SceneBatcher] fills it; a renderer
 * makes one draw call per draw command. Kept from frame to frame, so that a frame like the one
 * before allocates nothing.
 */
class GpuFrame {
    /** Size of the frame in device pixels. */
    var width = 0
        internal set
    var height = 0
        internal set

    val quads = InstanceBuffer(QuadInstance.SIZE)
    val shadows = InstanceBuffer(ShadowInstance.SIZE)
    val glyphs = InstanceBuffer(GlyphInstance.SIZE)
    val images = InstanceBuffer(ImageInstance.SIZE)
    val triangles = InstanceBuffer(TriangleInstance.SIZE)
    val pictureTriangles = InstanceBuffer(PictureTriangleInstance.SIZE)

    /**
     * Triangles lit at each pixel ([FinishTriangleInstance]), and after them the lights on them,
     * each in the room of one instance: a renderer hands all of it to its shaders.
     */
    val finishTriangles = InstanceBuffer(FinishTriangleInstance.SIZE)

    /**
     * Operations of the scene that could not be drawn: platform text layouts, and paths and
     * images where the batcher has no [PathRasterizer] or [ImageStore] for them.
     */
    var skipped = 0
        internal set

    private var kinds = IntArray(64)
    private var textures = IntArray(64)
    private var firsts = IntArray(64)
    private var counts = IntArray(64)
    private var opacities = FloatArray(64)
    private var goesOn = BooleanArray(64)
    // For a layer, LAYER_DATA floats a command: how large it is drawn, around which point and
    // turned by how much, then the clip it is drawn through (left, top, right, bottom, radii)
    // and how it mixes with what is below it.
    private var growths = FloatArray(LAYER_DATA * 64)

    /** Number of commands. */
    var commandCount = 0
        private set

    /**
     * What command [index] does: [DRAW_QUADS], [DRAW_SHADOWS], [DRAW_GLYPHS], [DRAW_IMAGES],
     * [DRAW_TRIANGLES], [DRAW_DEPTH_TRIANGLES], [DRAW_PICTURE_TRIANGLES],
     * [DRAW_DEPTH_PICTURE_TRIANGLES], [DRAW_FINISH_TRIANGLES], [DRAW_DEPTH_FINISH_TRIANGLES],
     * [DRAW_HOLES], [BEGIN_LAYER] or [END_LAYER].
     */
    fun kind(index: Int): Int = kinds[index]

    /**
     * For [DRAW_GLYPHS], the atlas page to sample ([GlyphAtlas.pages]); for [DRAW_IMAGES] and
     * triangles with a picture or a finish, the number of the image in the [ImageStore].
     */
    fun texture(index: Int): Int = textures[index]

    /** Whether command [index] samples an image of the [ImageStore], number [texture]. */
    fun drawsImage(index: Int): Boolean =
        kinds[index] == DRAW_IMAGES || kinds[index] in DRAW_PICTURE_TRIANGLES..DRAW_DEPTH_FINISH_TRIANGLES

    /**
     * For triangles with depths ([drawsDepth]): whether it belongs with the command right before
     * it, which draws such triangles as well, and is drawn with the same depth buffer as that
     * left it. Otherwise it begins with one cleared to the furthest.
     */
    fun sharesDepth(index: Int): Boolean = index in 0 until commandCount && goesOn[index]

    /** Whether command [index] draws triangles with a depth buffer: [DRAW_DEPTH_TRIANGLES] or one of its kin. */
    fun drawsDepth(index: Int): Boolean =
        kinds[index] == DRAW_DEPTH_TRIANGLES || kinds[index] == DRAW_DEPTH_PICTURE_TRIANGLES || kinds[index] == DRAW_DEPTH_FINISH_TRIANGLES

    /** The first instance a draw command draws, in the buffer of its kind. */
    fun first(index: Int): Int = firsts[index]

    /** How many instances a draw command draws. */
    fun count(index: Int): Int = counts[index]

    /** For [BEGIN_LAYER]: the opacity the layer is drawn with onto what is below it. */
    fun opacity(index: Int): Float = opacities[index]

    /**
     * For [BEGIN_LAYER]: how many times its size the layer is drawn onto what is below it,
     * around the point ([layerOriginX], [layerOriginY]), which stays where it is. 1 for most:
     * a popup that grows into place has less while it does.
     */
    fun layerScale(index: Int): Float = growths[LAYER_DATA * index]

    /**
     * For [BEGIN_LAYER]: the point a layer drawn at another size grows around and a turned one
     * turns around, in pixels of the target.
     */
    fun layerOriginX(index: Int): Float = growths[LAYER_DATA * index + 1]

    /** See [layerOriginX]. */
    fun layerOriginY(index: Int): Float = growths[LAYER_DATA * index + 2]

    /**
     * For [BEGIN_LAYER]: by how many degrees, clockwise, the layer is turned around the point
     * ([layerOriginX], [layerOriginY]) as it is drawn onto what is below it. 0 for most. The
     * layer is a picture as large as the target of what is in it, drawn upright: what lay
     * outside the target before the turn is not in it.
     */
    fun layerRotation(index: Int): Float = growths[LAYER_DATA * index + 3]

    /**
     * For [BEGIN_LAYER]: how the layer mixes with what is below it. Anything but
     * [BlendMode.Normal] is only ever in a layer that is itself within another. Such a layer is
     * drawn with [Shaders.BLEND_FRAGMENT], which reads the outer layer as it is and gives all
     * of it anew, so it is drawn into another texture that then takes the outer layer's place.
     */
    fun layerBlend(index: Int): BlendMode = BlendMode.entries[growths[LAYER_DATA * index + 12].toInt()]

    /**
     * Writes what the layer pipeline reads for the layer that command [index] begins
     * ([Shaders.LAYER_FRAGMENT]): [LAYER_FLOATS] floats into [into] from [at] on. They are the
     * opacity, [layerScale], [layerOriginX] and [layerOriginY]; the cosine and the sine of
     * [layerRotation], [layerBlend] as its place in [BlendMode.entries] and one that is not
     * used; and the clip the layer is drawn through, its
     * box (left, top, right, bottom) and its corner radii. Only a turned layer has such a
     * clip: what is in any other was clipped as it was drawn.
     */
    fun layerInstance(index: Int, into: FloatArray, at: Int) {
        val from = LAYER_DATA * index
        val rotation = growths[from + 3]
        into[at] = opacities[index]
        into[at + 1] = growths[from]
        into[at + 2] = growths[from + 1]
        into[at + 3] = growths[from + 2]
        into[at + 4] = rotationCos(rotation)
        into[at + 5] = rotationSin(rotation)
        into[at + 6] = growths[from + 12]
        into[at + 7] = 0f
        growths.copyInto(into, at + 8, from + 4, from + 12)
    }

    /** Number of draw calls, the measure of how well a scene was batched. */
    val drawCalls: Int
        get() {
            var calls = 0
            for (i in 0 until commandCount) if (isDraw(kinds[i])) calls++
            return calls
        }

    internal fun clear(width: Int, height: Int) {
        this.width = width
        this.height = height
        quads.clear()
        shadows.clear()
        glyphs.clear()
        images.clear()
        triangles.clear()
        pictureTriangles.clear()
        finishTriangles.clear()
        skipped = 0
        commandCount = 0
    }

    internal fun addCommand(kind: Int, texture: Int, first: Int, count: Int, opacity: Float, sharesDepth: Boolean = false) {
        if (commandCount == kinds.size) {
            val size = commandCount * 2
            kinds = kinds.copyOf(size)
            textures = textures.copyOf(size)
            firsts = firsts.copyOf(size)
            counts = counts.copyOf(size)
            opacities = opacities.copyOf(size)
            goesOn = goesOn.copyOf(size)
            growths = growths.copyOf(LAYER_DATA * size)
        }
        kinds[commandCount] = kind
        textures[commandCount] = texture
        firsts[commandCount] = first
        counts[commandCount] = count
        opacities[commandCount] = opacity
        goesOn[commandCount] = sharesDepth
        commandCount++
    }

    /** Adds a [BEGIN_LAYER] with the [LAYER_DATA] floats of [layerData] from [at] on. */
    internal fun addLayer(opacity: Float, layerData: FloatArray, at: Int) {
        addCommand(BEGIN_LAYER, 0, 0, 0, opacity)
        layerData.copyInto(growths, LAYER_DATA * (commandCount - 1), at, at + LAYER_DATA)
    }

    companion object {
        /** How many floats a layer takes in the layer pipeline's instances, see [layerInstance]. */
        const val LAYER_FLOATS = 16

        /** Which float of [layerInstance] is above 0 for a layer that is drawn with [Shaders.BLEND_FRAGMENT]. */
        const val LAYER_BLEND = 6

        /** What a [BEGIN_LAYER] keeps besides its opacity: scale, origin, rotation, a clip of eight floats and the blend mode. */
        internal const val LAYER_DATA = 13

        /** A clip's box so large that it clips nothing. */
        internal const val NO_CLIP = 1e9f

        /**
         * A layer that is drawn as it is, for what a renderer lays onto its target itself:
         * [LAYER_FLOATS] floats as [layerInstance] writes them.
         */
        fun plainLayerInstance(opacity: Float, into: FloatArray, at: Int) {
            into.fill(0f, at, at + LAYER_FLOATS)
            into[at] = opacity
            into[at + 1] = 1f
            into[at + 4] = 1f
            into[at + 8] = -NO_CLIP
            into[at + 9] = -NO_CLIP
            into[at + 10] = NO_CLIP
            into[at + 11] = NO_CLIP
        }

        // Quarter turns are exact, so that a picture turned by one keeps its pixels.
        internal fun rotationCos(degrees: Float): Float = when (((degrees % 360f) + 360f) % 360f) {
            0f -> 1f
            90f, 270f -> 0f
            180f -> -1f
            else -> cos(degrees * (PI / 180.0)).toFloat()
        }

        internal fun rotationSin(degrees: Float): Float = when (((degrees % 360f) + 360f) % 360f) {
            0f, 180f -> 0f
            90f -> 1f
            270f -> -1f
            else -> sin(degrees * (PI / 180.0)).toFloat()
        }

        const val DRAW_QUADS = 0
        const val DRAW_SHADOWS = 1
        const val DRAW_GLYPHS = 2
        const val DRAW_IMAGES = 3

        /** What follows up to the matching [END_LAYER] is drawn into a texture of its own first. */
        const val BEGIN_LAYER = 4
        const val END_LAYER = 5

        /** Triangles ([TriangleInstance]), as `Scene.triangles` and 3D in a canvas give them. */
        const val DRAW_TRIANGLES = 6

        /**
         * Triangles with depths ([TriangleInstance.DEPTHS]), all from one `Scene.triangles`:
         * drawn with a depth buffer of their own, cleared to the furthest before them, so that
         * a pixel shows the nearest triangle there, the later one of two as near. What is
         * already in the target stays under them. Those of one operation take several commands
         * if some carry pictures, which then share the depth buffer ([sharesDepth]).
         */
        const val DRAW_DEPTH_TRIANGLES = 7

        /** Triangles that carry a picture ([PictureTriangleInstance]), all of them the same. */
        const val DRAW_PICTURE_TRIANGLES = 8

        /** [DRAW_PICTURE_TRIANGLES] with depths, as [DRAW_DEPTH_TRIANGLES] has them. */
        const val DRAW_DEPTH_PICTURE_TRIANGLES = 9

        /** Triangles lit at each pixel ([FinishTriangleInstance]), all of them with the same texture. */
        const val DRAW_FINISH_TRIANGLES = 10

        /** [DRAW_FINISH_TRIANGLES] with depths, as [DRAW_DEPTH_TRIANGLES] has them. */
        const val DRAW_DEPTH_FINISH_TRIANGLES = 11

        /**
         * Boxes that take away what is in the target so far, colour and opacity, so that what
         * lies behind it shows: instances of [GpuFrame.quads] in opaque black, of which only the
         * opacity counts. A renderer draws them as [DRAW_QUADS], but keeps of each pixel what
         * the box does not cover (`target * (1 - source alpha)`) and adds nothing. There are none
         * unless the host asks for them ([SceneBatcher.isBehind]).
         */
        const val DRAW_HOLES = 12

        /** Whether a command of [kind] is a draw call, not the start or end of a layer. */
        fun isDraw(kind: Int): Boolean = kind in DRAW_QUADS..DRAW_IMAGES || kind in DRAW_TRIANGLES..DRAW_HOLES
    }
}
