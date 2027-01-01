package dev.kpui

import kotlin.io.encoding.Base64
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * An animation in the Lottie format (roadmap K17): the JSON that After Effects' Bodymovin,
 * LottieFiles and other tools export, vector shapes that move. [parse] reads one,
 * `lottie(animation)` plays it, and `PaintScope.lottie` draws the frame of a moment on a canvas.
 *
 * It is read and drawn by kpui itself, the same on every platform: shape layers (paths,
 * rectangles, ellipses, stars and polygons, groups, fills, strokes with their dashes, ends and
 * corners, gradients, trim paths, merged paths, repeaters), text layers along a line or a path
 * with the animators that move their letters, solid, null and image layers, parents,
 * precompositions with their time stretched or remapped, masks with their feather and expansion,
 * track mattes, the layers' blend modes, the effects Fill, Tint, Tritone, Gaussian Blur and Drop
 * Shadow, the layer styles Drop Shadow, Inner Shadow, Outer Glow, Inner Glow, Color Overlay and
 * Stroke, and every property's keyframes with their easing, held or moving along a curve.
 *
 * Text is drawn with the letters' shapes that the file brings ("Glyphs" in Bodymovin's
 * settings). Letters it has no shape of come from the system's fonts, the one the file names if
 * it is installed: filled only, never mirrored or skewed.
 *
 * Not drawn: images that are not in the file itself, the other effects and layer styles, and the
 * blend mode "hard mix", which lies over what is below it. A stroke around a layer lies behind it,
 * so it shows through what is see-through in the layer; a style's own blend mode and what a style
 * inside a layer is choked by are left out. Blurs soften each shape by itself, with
 * the colours of a gradient left as they are; letters in a system's font only where a blur goes in
 * all directions; a feather that is wider in one direction is the mean of the two. Where shapes of
 * different opacity make one mask, or a matte without an image, a gradient or a font's letters, it
 * lets everything through as the strongest of them does.
 */
class Lottie internal constructor(private val root: LottieComp, val frameRate: Float) {
    /** The width of the animation's stage. */
    val width: Int get() = root.width

    /** The height of the animation's stage. */
    val height: Int get() = root.height

    /** The frame it starts at, in the file's frames (`ip`). */
    val firstFrame: Float get() = root.inPoint

    /** The frame it ends at, which is no longer shown (`op`). */
    val endFrame: Float get() = root.outPoint

    /** How long it plays once, in milliseconds. */
    val durationMillis: Long get() = ((endFrame - firstFrame) / frameRate * 1000f).toLong().coerceAtLeast(1L)

    /**
     * The frame shown [millis] after it started, played [loops] times (0 for ever); after the
     * last time, the last frame.
     */
    fun frameAt(millis: Long, loops: Int = 0): Float {
        if (millis <= 0L) return firstFrame
        val length = endFrame - firstFrame
        if (loops > 0 && millis >= durationMillis * loops) return endFrame - LAST
        val into = (millis % durationMillis) / 1000f * frameRate
        return firstFrame + min(into, length - LAST)
    }

    /**
     * How long after [millis] to draw it again, to show it as often as the file has frames in a
     * second: until the file's next frame begins. A frame of the window comes with the screen's
     * refresh nearest the time asked for, so a little before it; a beginning that near counts as
     * reached, or every frame of the file would be drawn twice.
     */
    internal fun millisToNextFrame(millis: Long): Long {
        val perFrame = 1000f / frameRate
        val left = perFrame - (millis % durationMillis) % perFrame
        return (if (left < NEAR_MILLIS) left + perFrame else left).coerceAtLeast(NEAR_MILLIS).toLong()
    }

    /** Whether it has played [loops] times (never when that is 0) [millis] after it started. */
    fun isOver(millis: Long, loops: Int = 0): Boolean = loops > 0 && millis >= durationMillis * loops

    // Where the painter lets outlines grow, kept so that it has to grow only once.
    private val outline = Path()

    /**
     * Draws [frame] into the box at ([x], [y]) of [width] × [height], as large as fits and in
     * its middle, onto [scene]. Shapes are made into paths in the box's pixels, so nothing is
     * scaled as a picture. Letters that the file has no shapes of are drawn with [text].
     */
    internal fun paint(
        scene: Scene, frame: Float, x: Float, y: Float, width: Float, height: Float, text: TextLayoutCache? = null,
    ) {
        if (width <= 0f || height <= 0f) return
        val scale = min(width / this.width, height / this.height)
        val left = x + (width - this.width * scale) / 2f
        val top = y + (height - this.height * scale) / 2f
        // What moves in from outside the stage waits there unseen.
        scene.pushClip(Rect(left, top, this.width * scale, this.height * scale))
        LottiePainter(scene, text, Rect(left, top, this.width * scale, this.height * scale), outline)
            .comp(root, frame, Matrix2D(scale, 0f, 0f, scale, left, top))
        scene.popClip()
    }

    override fun toString(): String = "Lottie(${width}×$height, ${frameRate} fps, ${durationMillis} ms)"

    companion object {
        // How far before its end the last frame is shown: a layer that ends with the animation
        // is still there.
        private const val LAST = 0.001f

        // How much sooner than asked for a frame may come: what `PaintScope.nextFrame` rounds
        // to the nearest refresh, a host's timer that fires early, and whole milliseconds.
        private const val NEAR_MILLIS = (WAKE_EARLY_NANOS + WAKE_SLACK_NANOS) / 1_000_000f + 1f

        /**
         * Reads a Lottie animation from its JSON. A file that is no Lottie, or that is
         * broken, throws an [IllegalArgumentException] that says why; what is not drawn yet
         * (see [Lottie]) is read and left out.
         */
        fun parse(json: String): Lottie = LottieReader(json).read()

        /** [parse] for the bytes of a `.json` file, as UTF-8. */
        fun read(bytes: ByteArray): Lottie = parse(bytes.decodeToString())
    }
}

/**
 * Draws [animation] into the canvas's box at ([x], [y]) of [width] × [height] (all of it unless
 * told otherwise), at [frame] of the file's frames: from [Lottie.firstFrame] up to
 * [Lottie.endFrame], with fractions between them. `animation.frameAt(millis)` gives the frame
 * of a moment.
 */
fun PaintScope.lottie(
    animation: Lottie,
    frame: Float,
    x: Float = 0f,
    y: Float = 0f,
    width: Float = this.width,
    height: Float = this.height,
) {
    paintLottie(animation, frame, x, y, width, height)
}

/**
 * Plays a [Lottie]: it shows the frame of the moment, as often as the file has frames in a
 * second and no more often, [loops] times (0 for ever). One that is stopped, scrolled out of
 * sight or has played to its end asks for no frames at all.
 *
 * It is a box like any other with the animation's proportions: given a width or a height it
 * takes the other from them, given neither it is as large as the animation's stage, and no
 * wider than there is room.
 */
@KpuiDsl
class LottiePlayer(val animation: Lottie, private val playing: Boolean = true, private val loops: Int = 0) : Div() {
    init {
        style.aspectRatio = animation.width.toFloat() / animation.height
    }

    override val kind: String get() = "lottie"

    override fun describe(into: MutableList<String>) {
        super.describe(into)
        into.add("animation=${animation.width}x${animation.height}@${animation.hashCode()}")
        into.add("playing=$playing")
        into.add("loops=$loops")
    }

    override fun buildLayout(cx: Window): LayoutNode {
        // Here, not when it is made: a chain may still give it a size after that.
        if (style.width is Auto && style.height is Auto) {
            style.width = animation.width.px
            if (style.maxWidth is Auto) style.maxWidth = 100.percent
        }
        return super.buildLayout(cx)
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        if (bounds.isEmpty) return
        // When it began, and where it stood when it was stopped: both outlive the element.
        val state = cx.state(elementId)
        val clock = state.slots[CLOCK] as LongArray? ?: longArrayOf(cx.frameTimeNanos, -1L).also { state.slots[CLOCK] = it }
        val millis: Long
        if (playing) {
            if (clock[1] >= 0L) {
                clock[0] = cx.frameTimeNanos - clock[1] * 1_000_000L
                clock[1] = -1L
            }
            millis = max(0L, (cx.frameTimeNanos - clock[0]) / 1_000_000L)
        } else {
            if (clock[1] < 0L) clock[1] = max(0L, (cx.frameTimeNanos - clock[0]) / 1_000_000L)
            millis = clock[1]
        }
        animation.paint(cx.scene, animation.frameAt(millis, loops), bounds.x, bounds.y, bounds.width, bounds.height, cx.text)
        if (playing && !animation.isOver(millis, loops)) {
            if (cx.outOfSight(bounds)) {
                cx.paintAgainWithTheNextFrame()
            } else {
                // An animation made at 30 frames a second is shown at 30. Until then its view is
                // as any other that did not change, also in frames that come for something else.
                cx.wakeViewAfter(animation.millisToNextFrame(millis))
            }
        }
    }

    private companion object {
        val CLOCK = Any()
    }
}

/** Shows [animation] and plays it while [playing], [loops] times or for ever (see [LottiePlayer]). */
fun lottie(animation: Lottie, playing: Boolean = true, loops: Int = 0, block: LottiePlayer.() -> Unit = {}): LottiePlayer =
    LottiePlayer(animation, playing, loops).apply(block)

/** Adds an element that shows [animation] and plays it while [playing] (see [LottiePlayer]). */
fun ParentElement.lottie(animation: Lottie, playing: Boolean = true, loops: Int = 0, block: LottiePlayer.() -> Unit = {}): LottiePlayer =
    add(LottiePlayer(animation, playing, loops).apply(block))

// ---------------------------------------------------------------------------------------------
// What a file holds
// ---------------------------------------------------------------------------------------------

/** An affine map: x' = [a] x + [c] y + [tx], y' = [b] x + [d] y + [ty]. */
internal class Matrix2D(val a: Float, val b: Float, val c: Float, val d: Float, val tx: Float, val ty: Float) {
    /** Whether it turns, sizes and skews as [other] does; they may move by different ways. */
    fun differsOnlyInPlace(other: Matrix2D): Boolean = a == other.a && b == other.b && c == other.c && d == other.d

    fun isAs(other: Matrix2D): Boolean = differsOnlyInPlace(other) && tx == other.tx && ty == other.ty

    /** This after [inner]: [inner] is applied to a point first. */
    fun times(inner: Matrix2D): Matrix2D = Matrix2D(
        a * inner.a + c * inner.b,
        b * inner.a + d * inner.b,
        a * inner.c + c * inner.d,
        b * inner.c + d * inner.d,
        a * inner.tx + c * inner.ty + tx,
        b * inner.tx + d * inner.ty + ty,
    )

    fun x(px: Float, py: Float): Float = a * px + c * py + tx
    fun y(px: Float, py: Float): Float = b * px + d * py + ty

    /** How much it scales a length, on the average: what a stroke's width is multiplied by. */
    val lengthScale: Float get() = sqrt(abs(a * d - b * c))

    /** Whether it keeps rectangles upright, so that one can be a clip. */
    val upright: Boolean get() = abs(b) < 1e-4f && abs(c) < 1e-4f

    companion object {
        val Identity = Matrix2D(1f, 0f, 0f, 1f, 0f, 0f)

        fun translate(x: Float, y: Float) = Matrix2D(1f, 0f, 0f, 1f, x, y)
        fun scale(x: Float, y: Float) = Matrix2D(x, 0f, 0f, y, 0f, 0f)

        /** Clockwise on the screen, by [degrees]. */
        fun rotate(degrees: Float): Matrix2D {
            val r = degrees * PI.toFloat() / 180f
            val cs = cos(r)
            val sn = sin(r)
            return Matrix2D(cs, sn, -sn, cs, 0f, 0f)
        }
    }
}

/** A keyframe: from [start] at frame [time] to the next one, eased by its out and in handles. */
internal class LottieKey(
    val time: Float,
    val start: FloatArray?,
    val end: FloatArray?,
    val hold: Boolean,
    val outX: FloatArray,
    val outY: FloatArray,
    val inX: FloatArray,
    val inY: FloatArray,
    val spatialOut: FloatArray?,
    val spatialIn: FloatArray?,
)

/** A property: a [fixed] value, or one that moves by [keys]. */
internal class LottieProp(private val fixed: FloatArray, val keys: Array<LottieKey>?) {
    val animated: Boolean get() = keys != null

    /** Its value at [frame]; the array may be the property's own, to be read and not kept. */
    fun at(frame: Float): FloatArray {
        val keys = keys ?: return fixed
        val first = keys[0]
        if (frame <= first.time || keys.size == 1) return first.start ?: first.end ?: fixed
        var k = keys.size - 1
        while (k > 0 && keys[k].time > frame) k--
        val key = keys[k]
        if (k == keys.size - 1) return key.start ?: keys[k - 1].end ?: fixed
        val from = key.start ?: return fixed
        val to = key.end ?: keys[k + 1].start ?: from
        if (key.hold) return from
        val span = keys[k + 1].time - key.time
        val progress = if (span <= 0f) 1f else (frame - key.time) / span
        val out = FloatArray(from.size)
        val spatialOut = key.spatialOut
        val spatialIn = key.spatialIn
        if (spatialOut != null && spatialIn != null && from.size >= 2 && to.size >= 2 &&
            (spatialOut.any { it != 0f } || spatialIn.any { it != 0f })
        ) {
            // A position that moves along a curve, at the pace its easing gives.
            val eased = ease(key, 0, progress)
            along(from, to, spatialOut, spatialIn, eased, out)
            for (i in 2 until out.size) out[i] = from[i] + (to.getOrElse(i) { from[i] } - from[i]) * eased
            return out
        }
        for (i in out.indices) {
            val eased = ease(key, i, progress)
            out[i] = from[i] + (to.getOrElse(i) { from[i] } - from[i]) * eased
        }
        return out
    }

    private fun ease(key: LottieKey, i: Int, progress: Float): Float {
        fun pick(values: FloatArray, default: Float) = if (values.isEmpty()) default else values[min(i, values.size - 1)]
        return cubicEase(pick(key.outX, 0f), pick(key.outY, 0f), pick(key.inX, 1f), pick(key.inY, 1f), progress)
    }

    companion object {
        fun constant(vararg values: Float) = LottieProp(values, null)

        /**
         * The point a share [t] of the way along the curve from [from] to [to], with handles
         * [out] and [into] relative to its ends: by length, as After Effects moves along it.
         */
        fun along(from: FloatArray, to: FloatArray, out: FloatArray, into: FloatArray, t: Float, result: FloatArray) {
            val x0 = from[0]; val y0 = from[1]
            // A handle a damaged file gives fewer than two numbers of has none where they are missing.
            val x1 = x0 + out.getOrElse(0) { 0f }; val y1 = y0 + out.getOrElse(1) { 0f }
            val x3 = to[0]; val y3 = to[1]
            val x2 = x3 + into.getOrElse(0) { 0f }; val y2 = y3 + into.getOrElse(1) { 0f }
            val steps = 32
            val lengths = FloatArray(steps + 1)
            var px = x0
            var py = y0
            for (s in 1..steps) {
                val u = s.toFloat() / steps
                val qx = cubic(x0, x1, x2, x3, u)
                val qy = cubic(y0, y1, y2, y3, u)
                lengths[s] = lengths[s - 1] + hypot(qx - px, qy - py)
                px = qx; py = qy
            }
            val goal = lengths[steps] * t.coerceIn(0f, 1f)
            var s = 1
            while (s < steps && lengths[s] < goal) s++
            val piece = lengths[s] - lengths[s - 1]
            val u = ((s - 1) + if (piece > 0f) (goal - lengths[s - 1]) / piece else 0f) / steps
            result[0] = cubic(x0, x1, x2, x3, u)
            result[1] = cubic(y0, y1, y2, y3, u)
        }
    }
}

/**
 * A path's points as Lottie keeps them, x and y after each other: [count] vertices, then as many
 * handles that lead into them and as many that lead out of them, relative to them. They are one
 * array because a path that moves is one property of so many numbers.
 */
internal class LottieShapeData(val values: FloatArray, val closed: Boolean) {
    constructor(vertices: FloatArray, into: FloatArray, out: FloatArray, closed: Boolean) : this(vertices + into + out, closed)

    val count: Int get() = values.size / 6

    /** Where the handles into the vertices begin in [values]. */
    val into: Int get() = 2 * count

    /** Where the handles out of the vertices begin in [values]. */
    val out: Int get() = 4 * count
}

/** A path property, fixed or moving by keyframes whose values are [LottieShapeData]. */
internal class LottieShapeProp(private val fixed: LottieShapeData?, val keys: Array<LottieKey>?, private val closed: Boolean) {
    fun at(frame: Float): LottieShapeData? {
        val keys = keys ?: return fixed
        val values = LottieProp(FloatArray(0), keys).at(frame)
        if (values.isEmpty()) return null
        return LottieShapeData(values, closed)
    }
}

internal class LottieTransform(
    val anchor: LottieProp,
    val position: LottieProp?,
    val positionX: LottieProp?,
    val positionY: LottieProp?,
    val scale: LottieProp,
    val rotation: LottieProp,
    val opacity: LottieProp,
    val skew: LottieProp,
    val skewAxis: LottieProp,
) {
    private val rests by lazy { LottieTimes().also { it.add(this) }.rests() }
    private var kept: Matrix2D? = null
    private var keptIn = LottieRests.MOVING

    fun matrix(frame: Float): Matrix2D {
        val rest = rests.at(frame)
        if (rest != LottieRests.MOVING && rest == keptIn) kept?.let { return it }
        return worked(frame).also {
            kept = it
            keptIn = rest
        }
    }

    private fun worked(frame: Float): Matrix2D {
        val a = anchor.at(frame)
        val px: Float
        val py: Float
        if (position != null) {
            val p = position.at(frame)
            px = p.getOrElse(0) { 0f }
            py = p.getOrElse(1) { 0f }
        } else {
            px = positionX?.at(frame)?.getOrElse(0) { 0f } ?: 0f
            py = positionY?.at(frame)?.getOrElse(0) { 0f } ?: 0f
        }
        val s = scale.at(frame)
        var m = Matrix2D.translate(-a.getOrElse(0) { 0f }, -a.getOrElse(1) { 0f })
        m = Matrix2D.scale(s.getOrElse(0) { 100f } / 100f, s.getOrElse(1) { s.getOrElse(0) { 100f } } / 100f).times(m)
        val sk = skew.at(frame)[0]
        if (sk != 0f) {
            // A shear along the axis at the skew axis' angle.
            val axis = skewAxis.at(frame)[0]
            val shear = Matrix2D(1f, 0f, tan(-sk * PI.toFloat() / 180f), 1f, 0f, 0f)
            m = Matrix2D.rotate(axis).times(shear).times(Matrix2D.rotate(-axis)).times(m)
        }
        m = Matrix2D.rotate(rotation.at(frame)[0]).times(m)
        return Matrix2D.translate(px, py).times(m)
    }

    fun opacity(frame: Float): Float = (opacity.at(frame)[0] / 100f).coerceIn(0f, 1f)
}

internal sealed class LottieItem

internal class LottieGroup(val items: List<LottieItem>, val transform: LottieTransform?) : LottieItem()

internal class LottiePath(val shape: LottieShapeProp, val reversed: Boolean) : LottieItem()

internal class LottieRect(val position: LottieProp, val size: LottieProp, val roundness: LottieProp, val reversed: Boolean) : LottieItem()

internal class LottieEllipse(val position: LottieProp, val size: LottieProp, val reversed: Boolean) : LottieItem()

internal class LottieStar(
    val star: Boolean,
    val position: LottieProp,
    val rotation: LottieProp,
    val points: LottieProp,
    val innerRadius: LottieProp,
    val innerRoundness: LottieProp,
    val outerRadius: LottieProp,
    val outerRoundness: LottieProp,
    val reversed: Boolean,
) : LottieItem()

/** A fill, by the even-odd rule if [evenOdd], or a stroke where [line] is given, in one [color] or in a [gradient]. */
internal class LottiePaint(
    val color: LottieProp,
    val opacity: LottieProp,
    val line: LottieLine?,
    val gradient: LottieGradient?,
    val evenOdd: Boolean = false,
) : LottieItem()

/** Makes one shape of all shapes above it. */
internal class LottieMerge(val merge: ShapeMerge) : LottieItem()

/** How a stroke runs. [dashes] are the lengths drawn and left out in turn, moved by [dashOffset]. */
internal class LottieLine(
    val width: LottieProp,
    val end: StrokeEnd,
    val corner: StrokeCorner,
    val miterLimit: Float,
    val dashes: List<LottieProp>,
    val dashOffset: LottieProp?,
)

/**
 * A gradient from [start] to [end]: along the line between them, or as far as that around
 * [start]. [colors] holds [count] stops of an offset and three colours, and after them those of
 * the opacity, an offset and a value each, if it has any.
 */
internal class LottieGradient(val radial: Boolean, val start: LottieProp, val end: LottieProp, val colors: LottieProp, val count: Int) {
    /** Whether it is see-through anywhere at [frame]. */
    fun fades(frame: Float): Boolean {
        val values = colors.at(frame)
        return (4 * count + 1 until values.size step 2).any { values[it] < 0.999f }
    }
}

/**
 * A mask of a layer: a path that adds to what shows of it, takes from it or bounds it. It is
 * wider than its path by [expansion] on every side, or narrower, and fades out over [feather].
 */
internal class LottieMask(
    val mode: Char,
    val inverted: Boolean,
    val shape: LottieShapeProp,
    val opacity: LottieProp,
    val feather: LottieProp?,
    val expansion: LottieProp?,
)

/** How the layer above decides what shows of a layer. */
internal class LottieMatte(val byBrightness: Boolean, val inverted: Boolean, val source: Int)

internal class LottieTrim(val start: LottieProp, val end: LottieProp, val offset: LottieProp, val individually: Boolean) : LottieItem()

internal class LottieRepeater(
    val copies: LottieProp,
    val offset: LottieProp,
    val transform: LottieTransform,
    val startOpacity: LottieProp,
    val endOpacity: LottieProp,
    val below: Boolean,
) : LottieItem()

internal class LottieLayer(
    val index: Int,
    val parent: Int,
    val type: Int,
    val inPoint: Float,
    val outPoint: Float,
    val startTime: Float,
    val stretch: Float,
    val transform: LottieTransform,
    val shapes: List<LottieItem>,
    val solidColor: Color,
    val solidWidth: Float,
    val solidHeight: Float,
    val comp: LottieComp?,
    val compWidth: Float,
    val compHeight: Float,
    val timeRemap: LottieProp?,
    val isMatte: Boolean,
    val matte: LottieMatte?,
    val masks: List<LottieMask>,
    val image: LottieImage?,
    val text: LottieText?,
    val hidden: Boolean,
    val blend: BlendMode,
    val effects: List<LottieEffect>,
    val blurs: List<LottieBlur>,
    val shadows: List<LottieShadow>,
    val styles: List<LottieStyle>,
) {
    /** When its shapes rest, wherever the layer moves meanwhile. */
    val shapesRest by lazy { LottieTimes().also { it.add(shapes) }.rests() }

    /** When its masks rest. */
    val masksRest by lazy { LottieTimes().also { masks.forEach(it::add) }.rests() }

    /** Cache slots for what the painter makes of its shapes and of its masks, as [Path.platformPath] is for a path. */
    var keptShapes: Any? = null
    var keptMasks: Any? = null
}

internal class LottieComp(val width: Int, val height: Int, val inPoint: Float, val outPoint: Float, val frameRate: Float) {
    var layers: List<LottieLayer> = emptyList()
    val byIndex = HashMap<Int, LottieLayer>()

    /** Whether any of its layers mixes with those below it: they are a group of their own then. */
    val blends: Boolean by lazy { layers.any { it.blend != BlendMode.Normal } }
}

// The kinds of layers, by the format's numbers.
private const val PRECOMP = 0
private const val SOLID = 1
private const val IMAGE = 2
private const val SHAPE = 4
private const val TEXT = 5

// ---------------------------------------------------------------------------------------------
// Reading
// ---------------------------------------------------------------------------------------------

private class LottieReader(private val json: String) {
    private val assets = HashMap<String, Map<String, Any?>>()
    private val comps = HashMap<String, LottieComp>()
    private val reading = HashSet<String>()
    private val fonts = HashMap<String, LottieFont>()

    // The letters the file has shapes of, by family and style of the font and the letter.
    private val glyphs = HashMap<Triple<String, String, String>, LottieGlyph>()
    private var frameRate = 30f

    fun read(): Lottie {
        val root = JsonText(json) { fail(it) }.read() as? Map<*, *> ?: fail("it does not start with a JSON object")
        val width = number(root["w"]) ?: fail("it has no width")
        val height = number(root["h"]) ?: fail("it has no height")
        frameRate = number(root["fr"]) ?: fail("it has no frame rate")
        val inPoint = number(root["ip"]) ?: 0f
        val outPoint = number(root["op"]) ?: fail("it has no end frame")
        if (width < 1f || height < 1f || width > MAX_SIDE || height > MAX_SIDE) fail("its stage is ${width}×$height")
        if (!(frameRate > 0f)) fail("its frame rate is $frameRate")
        if (!(outPoint > inPoint)) fail("it ends at frame $outPoint, before it starts at $inPoint")
        for (asset in list(root["assets"])) {
            val map = asset as? Map<*, *> ?: continue
            val id = map["id"] as? String ?: continue
            @Suppress("UNCHECKED_CAST")
            assets[id] = map as Map<String, Any?>
        }
        for (entry in list((root["fonts"] as? Map<*, *>)?.get("list"))) {
            val map = entry as? Map<*, *> ?: continue
            fonts[map["fName"] as? String ?: continue] = font(map)
        }
        for (entry in list(root["chars"])) {
            val map = entry as? Map<*, *> ?: continue
            val key = Triple(map["fFamily"] as? String ?: "", map["style"] as? String ?: "", map["ch"] as? String ?: continue)
            glyphs[key] = LottieGlyph(number(map["w"]) ?: 0f, items(list((map["data"] as? Map<*, *>)?.get("shapes"))))
        }
        val comp = LottieComp(width.toInt(), height.toInt(), inPoint, outPoint, frameRate)
        fillLayers(comp, list(root["layers"] ?: fail("it has no layers")))
        return Lottie(comp, frameRate)
    }

    private fun fillLayers(comp: LottieComp, layers: List<Any?>) {
        val read = ArrayList<LottieLayer>()
        for (entry in layers) {
            val layer = layer(entry as? Map<*, *> ?: continue) ?: continue
            read.add(layer)
            if (layer.index >= 0) comp.byIndex[layer.index] = layer
        }
        comp.layers = read
    }

    private fun precomp(id: String): LottieComp? {
        comps[id]?.let { return it }
        val asset = assets[id] ?: return null
        val layers = asset["layers"] as? List<*> ?: return null
        if (!reading.add(id)) fail("its precomposition '$id' holds itself")
        val comp = LottieComp(0, 0, 0f, 0f, frameRate)
        fillLayers(comp, layers)
        reading.remove(id)
        comps[id] = comp
        return comp
    }

    private fun layer(map: Map<*, *>): LottieLayer? {
        val type = int(map["ty"]) ?: return null
        val ks = map["ks"] as? Map<*, *> ?: emptyMap<String, Any?>()
        val solid = map["sc"] as? String
        val effects = list(map["ef"]).mapNotNull { effect -> (effect as? Map<*, *>)?.takeIf { int(it["en"]) != 0 } }
        val refId = map["refId"] as? String
        return LottieLayer(
            index = int(map["ind"]) ?: -1,
            parent = int(map["parent"]) ?: -1,
            type = type,
            inPoint = number(map["ip"]) ?: 0f,
            outPoint = number(map["op"]) ?: Float.MAX_VALUE,
            startTime = number(map["st"]) ?: 0f,
            stretch = (number(map["sr"]) ?: 1f).takeIf { it != 0f } ?: 1f,
            transform = transform(ks),
            shapes = if (type == SHAPE) items(list(map["shapes"])) else emptyList(),
            solidColor = if (solid != null) hexColor(solid) else Color.Transparent,
            solidWidth = number(map["sw"]) ?: 0f,
            solidHeight = number(map["sh"]) ?: 0f,
            comp = if (type == PRECOMP && refId != null) precomp(refId) else null,
            compWidth = number(map["w"]) ?: 0f,
            compHeight = number(map["h"]) ?: 0f,
            timeRemap = (map["tm"] as? Map<*, *>)?.let { prop(it) },
            isMatte = int(map["td"]) ?: 0 != 0,
            matte = when (int(map["tt"])) {
                1 -> LottieMatte(byBrightness = false, inverted = false, source = int(map["tp"]) ?: -1)
                2 -> LottieMatte(byBrightness = false, inverted = true, source = int(map["tp"]) ?: -1)
                3 -> LottieMatte(byBrightness = true, inverted = false, source = int(map["tp"]) ?: -1)
                4 -> LottieMatte(byBrightness = true, inverted = true, source = int(map["tp"]) ?: -1)
                else -> null
            },
            masks = list(map["masksProperties"]).mapNotNull { mask(it as? Map<*, *> ?: return@mapNotNull null) },
            image = if (type == IMAGE && refId != null) image(refId) else null,
            text = if (type == TEXT) (map["t"] as? Map<*, *>)?.let { text(it, list(map["masksProperties"])) } else null,
            hidden = map["hd"] == true,
            // In the order of the format's numbers; "hard mix", 17, is the one that is not known.
            blend = BlendMode.entries.getOrNull(int(map["bm"]) ?: 0)?.takeIf { it <= BlendMode.Add } ?: BlendMode.Normal,
            effects = effects.mapNotNull { effect(it) },
            blurs = effects.mapNotNull { blur(it) },
            shadows = effects.mapNotNull { shadow(it) },
            styles = list(map["sy"]).mapNotNull { style(it as? Map<*, *> ?: return@mapNotNull null) }.sortedBy { it.kind },
        )
    }

    /** What effect [map] is set to at [place]: a file lists the values in the order of After Effects' panel. */
    private fun effectValue(map: Map<*, *>, place: Int): LottieProp? =
        ((list(map["ef"]).getOrNull(place) as? Map<*, *>)?.get("v") as? Map<*, *>)?.let { prop(it) }

    /** One of the effects that change colours. */
    private fun effect(map: Map<*, *>): LottieEffect? {
        fun made(kind: LottieEffect.Kind, amount: Int, vararg colors: Int): LottieEffect? {
            return LottieEffect(kind, colors.map { effectValue(map, it) ?: return null }, effectValue(map, amount))
        }
        return when (int(map["ty"])) {
            20 -> made(LottieEffect.Kind.Tint, 2, 0, 1)
            21 -> made(LottieEffect.Kind.Fill, 6, 2)
            // Its colours are listed from the bright ones to the dark ones.
            23 -> made(LottieEffect.Kind.Tritone, 3, 2, 1, 0)
            else -> null
        }
    }

    private fun blur(map: Map<*, *>): LottieBlur? =
        if (int(map["ty"]) == 29) LottieBlur(effectValue(map, 0) ?: return null, effectValue(map, 1)) else null

    private fun shadow(map: Map<*, *>): LottieShadow? {
        if (int(map["ty"]) != 25) return null
        fun value(place: Int, otherwise: Float) = effectValue(map, place) ?: LottieProp.constant(otherwise)
        val color = effectValue(map, 0) ?: return null
        return LottieShadow(color, value(1, 255f), value(2, 0f), value(3, 0f), value(4, 0f), value(5, 0f))
    }

    private fun style(map: Map<*, *>): LottieStyle? {
        val number = int(map["ty"])
        val kind = LottieStyle.Kind.entries.firstOrNull { it.number == number } ?: return null
        fun value(name: String) = (map[name] as? Map<*, *>)?.let { prop(it) }
        val opacity = value(if (kind == LottieStyle.Kind.ColorOverlay) "so" else "o")
        return LottieStyle(kind, value("c") ?: return null, opacity, value("s"), value("a"), value("d"), value("ch"), value("sr"))
    }

    private fun font(map: Map<*, *>): LottieFont {
        val style = map["fStyle"] as? String ?: ""
        val words = style.lowercase()
        val weight = when {
            "thin" in words || "hairline" in words -> 100
            "extralight" in words || "extra light" in words || "ultralight" in words -> 200
            "light" in words -> 300
            "medium" in words -> 500
            "semibold" in words || "semi bold" in words || "demibold" in words || "demi" in words -> 600
            "extrabold" in words || "extra bold" in words || "heavy" in words -> 800
            "black" in words -> 900
            "bold" in words -> 700
            else -> 400
        }
        return LottieFont(
            map["fFamily"] as? String ?: "", style, FontWeight(weight), "italic" in words || "oblique" in words,
            number(map["ascent"]) ?: DEFAULT_ASCENT,
        )
    }

    private fun text(map: Map<*, *>, masks: List<*>): LottieText? {
        val held = (map["d"] as? Map<*, *>)?.get("k")
        val documents = (held as? List<*> ?: listOf(held)).mapNotNull { textDocument(it as? Map<*, *> ?: return@mapNotNull null) }
        if (documents.isEmpty()) return null
        val more = map["m"] as? Map<*, *>
        return LottieText(
            documents.sortedBy { it.time },
            list(map["a"]).mapNotNull { animator(it as? Map<*, *> ?: return@mapNotNull null) },
            grouping = int(more?.get("g")) ?: 1,
            alignment = (more?.get("a") as? Map<*, *>)?.let { prop(it) },
            path = (map["p"] as? Map<*, *>)?.let { textPath(it, masks) },
            glyph = { font, letter -> glyphs[Triple(font.family, font.style, letter)] },
        )
    }

    /** The mask that the letters stand along, by its number: usually one that cuts nothing. */
    private fun textPath(map: Map<*, *>, masks: List<*>): LottieTextPath? {
        val mask = masks.getOrNull(int(map["m"]) ?: return null) as? Map<*, *> ?: return null
        fun part(name: String): LottieProp? = (map[name] as? Map<*, *>)?.let { prop(it) }
        return LottieTextPath(
            shapeProp(mask["pt"] as? Map<*, *> ?: return null),
            first = part("f"), last = part("l"), forced = part("a"), upright = part("p"), reversed = part("r"),
        )
    }

    private fun textDocument(key: Map<*, *>): LottieTextDocument? {
        val map = key["s"] as? Map<*, *> ?: return null
        val said = map["t"] as? String ?: return null
        val size = number(map["s"]) ?: return null
        val name = map["f"] as? String ?: ""
        val area = floats(map["sz"])?.takeIf { it.size >= 2 }
        val corner = floats(map["ps"])
        val stroke = floats(map["sc"])?.let { plainColor(it) }
        val strokeWidth = number(map["sw"]) ?: 0f
        return LottieTextDocument(
            time = number(key["t"]) ?: 0f,
            // Small capitals have no letters of their own here: large ones come nearest.
            text = if ((int(map["ca"]) ?: 0) != 0) said.uppercase() else said,
            font = fonts[name] ?: LottieFont(name, "", FontWeight.Normal, false, DEFAULT_ASCENT),
            size = size,
            justify = int(map["j"]) ?: 0,
            tracking = number(map["tr"]) ?: 0f,
            lineHeight = number(map["lh"]) ?: (size * 1.2f),
            baselineShift = number(map["ls"]) ?: 0f,
            fill = floats(map["fc"])?.let { plainColor(it) },
            stroke = if (strokeWidth > 0f) stroke else null,
            strokeWidth = strokeWidth,
            strokeOver = map["of"] == true,
            corner = corner(int(map["lj"])),
            box = area?.let { Rect(corner?.getOrNull(0) ?: 0f, corner?.getOrNull(1) ?: 0f, it[0], it[1]) },
        )
    }

    private fun animator(map: Map<*, *>): LottieAnimator? {
        val a = map["a"] as? Map<*, *> ?: return null
        fun part(name: String): LottieProp? = (a[name] as? Map<*, *>)?.let { prop(it) }
        return LottieAnimator(
            selector = (map["s"] as? Map<*, *>)?.let { selector(it) },
            anchor = part("a"), position = part("p"), scale = part("s"), rotation = part("r"),
            skew = part("sk"), skewAxis = part("sa"), opacity = part("o"),
            fill = part("fc"), fillOpacity = part("fo"),
            stroke = part("sc"), strokeOpacity = part("so"), strokeWidth = part("sw"),
            tracking = part("t"),
        )
    }

    private fun selector(map: Map<*, *>): LottieSelector {
        fun part(name: String): LottieProp? = (map[name] as? Map<*, *>)?.let { prop(it) }
        return LottieSelector(
            start = part("s"), end = part("e"), offset = part("o"), amount = part("a"),
            byIndex = int(map["r"]) == 2,
            basedOn = int(map["b"]) ?: 1,
            shape = int(map["sh"]) ?: 1,
            easeHigh = part("xe"), easeLow = part("ne"), smoothness = part("sm"),
            shuffled = map["rn"] == true || int(map["rn"]) == 1,
        )
    }

    /** A colour that does not move, as a text has it: three numbers from 0 to 1. */
    private fun plainColor(values: FloatArray): Color {
        fun part(i: Int, shift: Int) = (values.getOrElse(i) { 0f }.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl shift
        return Color((0xFF shl 24) or part(0, 16) or part(1, 8) or part(2, 0))
    }

    private fun corner(join: Int?): StrokeCorner = when (join) {
        2 -> StrokeCorner.Round
        3 -> StrokeCorner.Bevel
        else -> StrokeCorner.Miter
    }

    private fun mask(map: Map<*, *>): LottieMask? {
        val mode = (map["mode"] as? String)?.firstOrNull() ?: 'a'
        if (mode == 'n') return null
        return LottieMask(
            mode, map["inv"] == true, shapeProp(map["pt"] as? Map<*, *> ?: return null), prop(map["o"], 100f),
            (map["f"] as? Map<*, *>)?.let { prop(it) }, (map["x"] as? Map<*, *>)?.let { prop(it) },
        )
    }

    private fun image(id: String): LottieImage? {
        val asset = assets[id] ?: return null
        // A file beside this one has a name here, which leads nowhere: only its bytes are known.
        val uri = (asset["p"] as? String)?.takeIf { it.startsWith("data:") } ?: return null
        val comma = uri.indexOf(',')
        if (comma < 0 || !uri.substring(0, comma).endsWith(";base64")) return null
        val bytes = try {
            Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(uri.substring(comma + 1))
        } catch (e: IllegalArgumentException) {
            fail("its image '$id' is no base64")
        }
        return LottieImage(number(asset["w"]) ?: 0f, number(asset["h"]) ?: 0f) { decodeImage(bytes) }
    }

    private fun line(map: Map<*, *>): LottieLine {
        val dashes = list(map["d"]).mapNotNull { it as? Map<*, *> }
        return LottieLine(
            width = prop(map["w"], 1f),
            end = when (int(map["lc"])) {
                2 -> StrokeEnd.Round
                3 -> StrokeEnd.Square
                else -> StrokeEnd.Butt
            },
            corner = corner(int(map["lj"])),
            miterLimit = number(map["ml"]) ?: 4f,
            dashes = dashes.filter { it["n"] != "o" }.map { prop(it["v"]) },
            dashOffset = dashes.firstOrNull { it["n"] == "o" }?.let { prop(it["v"]) },
        )
    }

    private fun items(list: List<Any?>): List<LottieItem> {
        val out = ArrayList<LottieItem>()
        for (entry in list) {
            val map = entry as? Map<*, *> ?: continue
            if (map["hd"] == true) continue
            item(map)?.let { out.add(it) }
        }
        return out
    }

    private fun item(map: Map<*, *>): LottieItem? {
        val reversed = int(map["d"]) == 3
        return when (map["ty"]) {
            "gr" -> {
                val all = list(map["it"])
                val transform = all.lastOrNull { (it as? Map<*, *>)?.get("ty") == "tr" } as? Map<*, *>
                LottieGroup(items(all.filter { (it as? Map<*, *>)?.get("ty") != "tr" }), transform?.let { transform(it) })
            }
            "sh" -> LottiePath(shapeProp(map["ks"] as? Map<*, *> ?: return null), reversed)
            "rc" -> LottieRect(prop(map["p"]), prop(map["s"]), prop(map["r"]), reversed)
            "el" -> LottieEllipse(prop(map["p"]), prop(map["s"]), reversed)
            "sr" -> LottieStar(
                star = int(map["sy"]) != 2,
                position = prop(map["p"]),
                rotation = prop(map["r"]),
                points = prop(map["pt"], 5f),
                innerRadius = prop(map["ir"]),
                innerRoundness = prop(map["is"]),
                outerRadius = prop(map["or"]),
                outerRoundness = prop(map["os"]),
                reversed = reversed,
            )
            "fl" -> LottiePaint(prop(map["c"]), prop(map["o"], 100f), null, null, evenOdd = int(map["r"]) == 2)
            "st" -> LottiePaint(prop(map["c"]), prop(map["o"], 100f), line(map), null)
            "gf", "gs" -> {
                val g = map["g"] as? Map<*, *> ?: return null
                val stops = int(g["p"])?.takeIf { it > 0 } ?: return null
                val colors = prop(g["k"])
                val gradient = LottieGradient(int(map["t"]) == 2, prop(map["s"]), prop(map["e"]), colors, stops)
                LottiePaint(colors, prop(map["o"], 100f), if (map["ty"] == "gs") line(map) else null, gradient, evenOdd = map["ty"] == "gf" && int(map["r"]) == 2)
            }
            // Mode 1 only lays the shapes over each other, as they are drawn without it.
            "mm" -> when (int(map["mm"])) {
                2 -> LottieMerge(ShapeMerge.Unite)
                3 -> LottieMerge(ShapeMerge.Subtract)
                4 -> LottieMerge(ShapeMerge.Intersect)
                5 -> LottieMerge(ShapeMerge.Exclude)
                else -> null
            }
            "tm" -> LottieTrim(prop(map["s"]), prop(map["e"], 100f), prop(map["o"]), int(map["m"]) == 2)
            "rp" -> {
                val tr = map["tr"] as? Map<*, *> ?: emptyMap<String, Any?>()
                LottieRepeater(
                    copies = prop(map["c"], 1f),
                    offset = prop(map["o"]),
                    transform = transform(tr),
                    startOpacity = prop(tr["so"], 100f),
                    endOpacity = prop(tr["eo"], 100f),
                    below = int(map["m"]) == 2,
                )
            }
            else -> null
        }
    }

    private fun transform(map: Map<*, *>): LottieTransform {
        val p = map["p"] as? Map<*, *>
        val split = p != null && p["s"] == true
        return LottieTransform(
            anchor = prop(map["a"]),
            position = if (split) null else prop(p),
            positionX = if (split) prop(p!!["x"]) else null,
            positionY = if (split) prop(p!!["y"]) else null,
            scale = prop(map["s"], 100f),
            rotation = prop(map["r"] ?: map["rz"]),
            opacity = prop(map["o"], 100f),
            skew = prop(map["sk"]),
            skewAxis = prop(map["sa"]),
        )
    }

    /** A property; one that is missing is [default]. */
    private fun prop(value: Any?, default: Float = 0f): LottieProp {
        val map = value as? Map<*, *> ?: return LottieProp.constant(default)
        val k = map["k"]
        val list = k as? List<*>
        if (list != null && list.isNotEmpty() && list[0] is Map<*, *>) {
            // Whoever asks a property for its value takes a first number to be there: a keyframe
            // with an empty list has none, and is one that does not say its value.
            val keys = list.mapNotNull { key(it as? Map<*, *> ?: return@mapNotNull null) { v -> floats(v)?.takeIf { it.isNotEmpty() } } }
            if (keys.isNotEmpty()) return LottieProp(keys[0].start ?: FloatArray(1) { default }, keys.toTypedArray())
        }
        val fixed = floats(k) ?: return LottieProp.constant(default)
        return LottieProp(if (fixed.isEmpty()) floatArrayOf(default) else fixed, null)
    }

    private fun shapeProp(map: Map<*, *>): LottieShapeProp {
        val k = map["k"]
        if (k is Map<*, *>) {
            val data = shapeData(k)
            return LottieShapeProp(data, null, data?.closed ?: false)
        }
        val list = k as? List<*> ?: return LottieShapeProp(null, null, false)
        var closed = false
        val keys = list.mapNotNull { entry ->
            key(entry as? Map<*, *> ?: return@mapNotNull null) { v ->
                // A path's keyframe value: a list of one path.
                val data = ((v as? List<*>)?.firstOrNull() as? Map<*, *> ?: v as? Map<*, *>)?.let { shapeData(it) }
                if (data != null) closed = data.closed
                data?.values
            }
        }
        return LottieShapeProp(null, keys.toTypedArray().takeIf { it.isNotEmpty() }, closed)
    }

    private fun shapeData(map: Map<*, *>): LottieShapeData? {
        val v = points(map["v"]) ?: return null
        val n = v.size / 2
        val i = points(map["i"])?.takeIf { it.size == v.size } ?: FloatArray(2 * n)
        val o = points(map["o"])?.takeIf { it.size == v.size } ?: FloatArray(2 * n)
        return LottieShapeData(v, i, o, map["c"] == true)
    }

    private fun points(value: Any?): FloatArray? {
        val list = value as? List<*> ?: return null
        val out = FloatArray(list.size * 2)
        for ((index, point) in list.withIndex()) {
            val xy = point as? List<*> ?: return null
            out[2 * index] = number(xy.getOrNull(0)) ?: 0f
            out[2 * index + 1] = number(xy.getOrNull(1)) ?: 0f
        }
        return out
    }

    private fun key(map: Map<*, *>, values: (Any?) -> FloatArray?): LottieKey? {
        val time = number(map["t"]) ?: return null
        val o = map["o"] as? Map<*, *>
        val i = map["i"] as? Map<*, *>
        return LottieKey(
            time = time,
            start = values(map["s"]),
            end = values(map["e"]),
            hold = int(map["h"]) == 1,
            outX = floats(o?.get("x")) ?: FloatArray(0),
            outY = floats(o?.get("y")) ?: FloatArray(0),
            inX = floats(i?.get("x")) ?: FloatArray(0),
            inY = floats(i?.get("y")) ?: FloatArray(0),
            spatialOut = floats(map["to"]),
            spatialIn = floats(map["ti"]),
        )
    }

    private fun floats(value: Any?): FloatArray? = when (value) {
        is Double -> floatArrayOf(value.toFloat())
        is List<*> -> FloatArray(value.size) { (value[it] as? Double)?.toFloat() ?: 0f }
        else -> null
    }

    private fun list(value: Any?): List<Any?> = value as? List<*> ?: emptyList<Any?>()

    private fun number(value: Any?): Float? = (value as? Double)?.toFloat()?.takeIf { it.isFinite() }

    private fun int(value: Any?): Int? = (value as? Double)?.toInt()

    private fun hexColor(text: String): Color {
        val hex = text.removePrefix("#")
        val value = hex.toLongOrNull(16) ?: return Color.Transparent
        return if (hex.length == 6) Color((0xFF000000L or value).toInt()) else Color(value.toInt())
    }

    private fun fail(why: String): Nothing = throw IllegalArgumentException("This Lottie file cannot be read: $why")

    private companion object {
        const val MAX_SIDE = 16384f

        // Where a font's is not said: about what most have.
        const val DEFAULT_ASCENT = 75f
    }
}

// ---------------------------------------------------------------------------------------------
// Drawing
// ---------------------------------------------------------------------------------------------

/** How wide a mask's edge fades out for 1 of its feather: sigma is 0.38 of it, as in Skottie. */
private const val FEATHER = 0.76f

/** The contours of one shape; a trim further down replaces them, for every paint that holds them. */
private class Geometry(var contours: List<Contour>)

/**
 * A fill or a stroke of what the geometries above it hold, or a group's own paints. The [color]
 * of one with a [gradient] is the gradient's middle. A fill goes by the [evenOdd] rule or the
 * non-zero one.
 */
private class Paint(
    val geometries: List<Geometry>,
    val color: Color,
    val gradient: PathGradient?,
    val stroke: Stroke?,
    val evenOdd: Boolean = false,
) {
    // What was made of it to be drawn, as long as it is kept ([Shapes]).
    var line: Path? = null
    var filled: Path? = null
    var look: PathPaint? = null
    var smeared: SmearedPicture? = null
    var smearedWithin: List<PathClip>? = null
}

/**
 * What a layer's shapes fill and stroke, worked out for [matrix], [tones] and [soft] in one of
 * the layer's rests. Every frame of that rest shows the same, moved if the layer moves.
 */
private class Shapes(
    val rest: Int,
    val matrix: Matrix2D,
    val tones: List<LottieEffect.Tone>,
    val soft: Softness,
    val cost: Int,
    val paints: List<Paint>,
)

/** The clips a layer's masks come to in one of their rests; `null` if they let nothing through. */
private class Masks(val rest: Int, val matrix: Matrix2D, val edge: Float, val grows: Float, val clips: List<PathClip>?)

/** A stroke in the box's pixels, its dashes too. */
private class Stroke(
    val width: Float,
    val end: StrokeEnd,
    val corner: StrokeCorner,
    val miterLimit: Float,
    val dashes: FloatArray?,
    val dashOffset: Float,
)

/**
 * What masks and mattes let through, put together path by path: a place shows if every one of
 * the clauses holds there, and a clause holds inside any of its shapes and outside any of its
 * holes. That is how clips are given to a renderer ([PathClip]), and every way masks combine
 * comes out exact in it. Without a clause everything shows.
 */
private class Region {
    private class Clause(val shapes: ArrayList<Path> = ArrayList(), val holes: ArrayList<Path> = ArrayList())

    private val clauses = ArrayList<Clause>()

    /** Lets nothing through. */
    fun clear() {
        clauses.clear()
        clauses.add(Clause())
    }

    /** Lets the inside of [path] through as well, or the outside with [inverted]. */
    fun add(path: Path, inverted: Boolean = false) {
        for (clause in clauses) (if (inverted) clause.holes else clause.shapes).add(path)
    }

    /** Lets only the inside of [path] through of what it does now, or the outside with [inverted]. */
    fun intersect(path: Path, inverted: Boolean = false) {
        clauses.add(Clause().also { (if (inverted) it.holes else it.shapes).add(path) })
    }

    fun subtract(path: Path) = intersect(path, inverted = true)

    /**
     * Takes away the inside of [path], but only where [within] lets it through. What is left lies
     * outside the path or fails one of [within]'s clauses; written as clauses again, that is one
     * for every way to pick a path from each of them.
     */
    fun subtract(path: Path, within: Region) {
        var ways = 1
        for (clause in within.clauses) {
            ways *= clause.shapes.size + clause.holes.size
            if (ways > MOST_WAYS) return subtract(path)
        }
        for (way in 0 until ways) {
            val left = Clause()
            left.holes.add(path)
            var rest = way
            for (clause in within.clauses) {
                val size = clause.shapes.size + clause.holes.size
                val pick = rest % size
                rest /= size
                if (pick < clause.shapes.size) left.holes.add(clause.shapes[pick]) else left.shapes.add(clause.holes[pick - clause.shapes.size])
            }
            clauses.add(left)
        }
    }

    /** Lets only that through which [other] does too. */
    fun intersect(other: Region) {
        clauses.addAll(other.clauses)
    }

    val isEmpty: Boolean get() = clauses.any { it.shapes.isEmpty() && it.holes.isEmpty() }

    fun clips(): List<PathClip> = clauses.map { PathClip(it.shapes, it.holes) }

    private companion object {
        // Masks have a handful of paths; beyond this many clauses the masks are left out of account.
        const val MOST_WAYS = 64
    }
}

/** A shape of a matte as it is filled, and how much it lets through: its opacity, or its brightness. */
private class MatteShape(val path: Path, val value: Float)

/** Draws into [scene], where the animation has the place [stage]. */
private class LottiePainter(
    private val scene: Scene, private val system: TextLayoutCache?, private val stage: Rect,
    // For outlines while they grow.
    private val outline: Path,
) {
    // What cuts all that is drawn now, from the masks and mattes of the layers it is in.
    private var clips: List<PathClip> = emptyList()

    // What the effects of the layers around make of a colour, the innermost first.
    private var tones: List<LottieEffect.Tone> = emptyList()

    // What the blurs of the layers around come to.
    private var soft = Softness.None

    // How wide the edge of every path fades out by it. Smeared paths stay sharp until the picture
    // of them is made ([smeared]).
    private val edge: Float get() = if (soft.smear == null) 2f * soft.sigma else 0f

    // What cuts the paths of a smeared layer before they are smeared: its own masks.
    private var within: List<PathClip> = emptyList()

    // Whether a layer's shadow or another silhouette of it is drawn, and not the layer.
    private var shade = false

    private fun toned(color: Color): Color = tones.fold(color) { it, tone -> tone.of(it) }

    /** Draws or collects [layer]'s content in [block] with its effects. */
    private inline fun toned(layer: LottieLayer, frame: Float, block: () -> Unit) {
        val outer = tones
        if (layer.effects.isNotEmpty()) tones = layer.effects.map { it.at(frame) } + outer
        block()
        tones = outer
    }

    // What this picture may still cost: a layer drawn and a shape worked out count one each. A
    // file of thirty lines can ask for more than is ever seen (a precomposition used twice in
    // one that is used twice, thirty times over; three repeaters of a thousand copies in a
    // row), and what is over is left out of such a picture, which would never come otherwise.
    private var work = MAX_WORK

    private fun spend(cost: Int = 1): Boolean {
        if (work < cost) return false
        work -= cost
        return true
    }

    // How many layers of the scene are around what is drawn now.
    private var deep = 0

    /** Whether [layers] of the scene, one in the other, may still be opened here. They are paid for then. */
    private fun opens(layers: Int): Boolean = deep + layers <= MOST_DEEP && spend(layers * LAYER_WORK)

    /**
     * Draws [block] into a layer of the scene. Each is a picture as large as the animation, with
     * memory of its own as long as it is open, so a file gets only so many of them ([opens]).
     */
    private inline fun grouped(opacity: Float, blend: BlendMode = BlendMode.Normal, block: () -> Unit) {
        if (!opens(1)) return
        scene.pushLayer(opacity, blend)
        deep++
        block()
        deep--
        scene.popLayer()
    }

    /** How many of [paths] have a soft edge, for which a renderer blurs a picture of the path. */
    private fun soft(paths: List<PathClip>): Int = paths.count { it.isSoft }

    // What [pictured] may still look at.
    private var looks = MAX_WORK

    fun comp(comp: LottieComp, frame: Float, matrix: Matrix2D) {
        if (comp.blends) grouped(1f) { layers(comp, frame, matrix) } else layers(comp, frame, matrix)
    }

    private fun layers(comp: LottieComp, frame: Float, matrix: Matrix2D) {
        // The first layer is on top: drawn last.
        for (i in comp.layers.indices.reversed()) {
            val layer = comp.layers[i]
            if (layer.hidden || layer.isMatte) continue
            if (frame < layer.inPoint || frame >= layer.outPoint) continue
            layer(comp, i, frame, matrix)
        }
    }

    private fun layer(comp: LottieComp, index: Int, frame: Float, base: Matrix2D) {
        val layer = comp.layers[index]
        var opacity = layer.transform.opacity(frame)
        if (opacity <= 0f || !spend()) return
        val matrix = base.times(layerMatrix(comp, layer, frame, 0))
        var cut = emptyList<PathClip>()
        val shaded = layer.matte?.let { matteLayer(comp, index, it) }?.takeIf { isShaded(it, frame, layer.matte.byBrightness) }
        if (layer.matte != null && shaded == null) {
            val region = Region()
            opacity *= matte(comp, index, layer.matte, frame, base, region)
            if (region.isEmpty) return
            cut = region.clips()
        }
        if (layer.masks.isNotEmpty()) opacity *= strongest(layer.masks, frame)
        if (opacity <= 0f) return
        val block = {
            if (layer.matte != null && shaded != null) {
                matted(comp, layer.matte, shaded, frame, base) { styled(layer, frame, base, matrix) }
            } else {
                cutLayer(layer, frame, base, matrix, cut)
            }
        }
        if (opacity < 1f || layer.blend != BlendMode.Normal) grouped(opacity, layer.blend, block) else block()
    }

    /**
     * Draws [block] and cuts it by [source] itself, drawn into a layer that is not seen: every
     * pixel lets as much through as the matte has there, which no path can say of a picture.
     */
    private inline fun matted(comp: LottieComp, matte: LottieMatte, source: LottieLayer, frame: Float, base: Matrix2D, block: () -> Unit) {
        if (!opens(2)) return
        scene.pushLayer(1f)
        deep++
        block()
        scene.pushLayer(
            1f,
            if (matte.byBrightness) {
                if (matte.inverted) BlendMode.CutByBrightness else BlendMode.MaskByBrightness
            } else {
                if (matte.inverted) BlendMode.Cut else BlendMode.Mask
            },
        )
        deep++
        // The matte is as its file has it, whatever is done to the layer it cuts.
        val outer = clips
        val colors = tones
        val within = shade
        val by = soft
        clips = emptyList()
        tones = emptyList()
        shade = false
        // A hole does not grow with what is around it.
        if (matte.inverted) soft = soft.copy(grows = 0f)
        if (frame >= source.inPoint && frame < source.outPoint) layer(comp, comp.layers.indexOf(source), frame, base)
        clips = outer
        tones = colors
        shade = within
        soft = by
        deep -= 2
        scene.popLayer()
        scene.popLayer()
    }

    private fun matteLayer(comp: LottieComp, index: Int, matte: LottieMatte): LottieLayer? =
        if (matte.source >= 0) comp.byIndex[matte.source] else comp.layers.getOrNull(index - 1)

    /**
     * Whether a matte lets more through in one place of [layer] than in another beyond what its
     * shapes say: an image, a font's letters or a gradient does, and a shadow or a matte of its
     * own. Paths cut all others, sharper and for less.
     */
    private fun isShaded(layer: LottieLayer, frame: Float, byBrightness: Boolean): Boolean {
        if (frame < layer.inPoint || frame >= layer.outPoint) return false
        if (layer.matte != null || layer.shadows.isNotEmpty() || layer.styles.isNotEmpty() || layer.blurs.any { soft.smear != null || it.isSmear(frame) }) return true
        return when (layer.type) {
            SHAPE -> isShaded(layer.shapes, frame, byBrightness)
            PRECOMP -> layer.comp?.let { inner ->
                val innerFrame = innerFrame(layer, inner, frame)
                inner.layers.any { !it.hidden && !it.isMatte && (--looks < 0 || isShaded(it, innerFrame, byBrightness)) }
            } == true
            else -> pictured(layer, frame)
        }
    }

    private fun isShaded(items: List<LottieItem>, frame: Float, byBrightness: Boolean): Boolean = items.any { item ->
        when (item) {
            is LottieGroup -> isShaded(item.items, frame, byBrightness)
            is LottiePaint -> item.gradient != null && (byBrightness || item.gradient.fades(frame))
            else -> false
        }
    }

    private fun cutLayer(layer: LottieLayer, frame: Float, base: Matrix2D, matrix: Matrix2D, by: List<PathClip>) =
        cut(by, { by.any { it.isSoft } || pictured(layer, frame) }) { styled(layer, frame, base, matrix) }

    /**
     * Draws what [block] does cut by [by]. Each shape is cut on its own where that comes to the
     * same. It does not where they show through each other at a soft edge, or where a picture or
     * a font's letters are among them, which no path cuts: with [together] they are drawn into a
     * layer, and that is cut. So is all that is smeared: those are pictures too.
     */
    private inline fun cut(by: List<PathClip>, together: () -> Boolean, block: () -> Unit) {
        if (by.isEmpty()) return block()
        if (soft.smear != null || together()) {
            // Both or none: what is not cut would show where the file hides it.
            if (!opens(2) || !spend(soft(by) * LAYER_WORK)) return
            scene.pushLayer(1f)
            deep++
            block()
            deep--
            scene.pushLayer(1f, BlendMode.Mask)
            if (soft.smear != null) {
                deep++
                smeared(null, by, soft, Color.Black, stage) { spend(LAYER_WORK + it) }?.let { draw(it) }
                deep--
            } else {
                scene.path(rectangle(stage), 0f, 0f, PathPaint(Color.Black, clips = by))
            }
            scene.popLayer()
            scene.popLayer()
            return
        }
        val outer = clips
        clips = if (outer.isEmpty()) by else outer + by
        block()
        clips = outer
    }

    /**
     * Whether an image, letters of a system font or something smeared, which is drawn as an
     * image, are in what [layer] draws at [frame]. Asked only where something cuts the layer, and
     * of [looks] layers in all: in a file whose precompositions use each other twice, thirty
     * deep, a thousand million layers are in the first one. Beyond that the answer is yes, which
     * draws the layer the careful way.
     */
    private fun pictured(layer: LottieLayer, frame: Float): Boolean = layer.blurs.any { it.isSmear(frame) } || when (layer.type) {
        IMAGE -> true
        TEXT -> layer.text?.needsFont(frame, ::width) == true
        PRECOMP -> layer.comp?.let { inner ->
            val innerFrame = innerFrame(layer, inner, frame)
            inner.layers.any { !it.hidden && !it.isMatte && innerFrame >= it.inPoint && innerFrame < it.outPoint && (--looks < 0 || pictured(it, innerFrame)) }
        } == true
        else -> false
    }

    /**
     * Draws [layer] and its styles. Those are made of all that the layer shows, its effects too,
     * and come after it is moved, turned and sized: their lengths are the composition's. Each is
     * made of the layer alone and not of the other styles, as After Effects has it.
     */
    private fun styled(layer: LottieLayer, frame: Float, base: Matrix2D, matrix: Matrix2D) {
        val styles = layer.styles
        if (styles.isEmpty()) return withEffects(layer, frame, base, matrix)
        val outer = tones
        for (style in styles) {
            if (style.kind.isUnder) {
                val now = style.at(frame)
                silhouette(now.color, now.opacity, around(now, base)) { withEffects(layer, frame, base, moved(now.x, now.y, base, matrix)) }
            } else if (style.kind == LottieStyle.Kind.ColorOverlay && !shade) {
                val now = style.at(frame)
                tones = listOf(LottieEffect.Tone(LottieEffect.Kind.Tint, now.color + now.color, now.opacity)) + tones
            }
        }
        withEffects(layer, frame, base, matrix)
        tones = outer
        // In a silhouette of what the layer is in, only what lies around it counts.
        if (!shade) for (style in styles) if (style.kind.isInside) inside(layer, style, frame, base, matrix)
    }

    /** [soft] for a silhouette that is grown and blurred as [style] says. */
    private fun around(style: LottieStyle.Now, base: Matrix2D): Softness {
        val scale = base.lengthScale
        return soft.copy(grows = soft.grows + style.grows * scale).and(style.sigma * scale)
    }

    /**
     * Draws a shadow or a glow on [layer] and nowhere else: its colour everywhere, taken away
     * where the layer is, blurred and moved, and then all that lies beyond the layer.
     */
    private fun inside(layer: LottieLayer, style: LottieStyle, frame: Float, base: Matrix2D, matrix: Matrix2D) {
        val now = style.at(frame)
        if (now.opacity <= 0f || !opens(3)) return
        val color = tones.fold(color(now.color[0], now.color[1], now.color[2], 1f)) { it, tone -> tone.of(it) }
        val outer = soft
        val colors = tones
        val cuts = clips
        tones = emptyList()
        scene.pushLayer(now.opacity)
        scene.path(rectangle(stage), 0f, 0f, PathPaint(color))
        scene.pushLayer(1f, if (now.fromCenter) BlendMode.Mask else BlendMode.Cut)
        deep += 2
        // What cuts the layer is no edge that anything shines in from.
        clips = emptyList()
        soft = around(now, base)
        withEffects(layer, frame, base, moved(now.x, now.y, base, matrix))
        clips = cuts
        soft = outer
        scene.popLayer()
        scene.pushLayer(1f, BlendMode.Mask)
        withEffects(layer, frame, base, matrix)
        tones = colors
        deep -= 2
        scene.popLayer()
        scene.popLayer()
    }

    /** Draws what [block] does all in [color], as [by] says: the shapes of a layer throw one shadow together. */
    private inline fun silhouette(color: FloatArray, opacity: Float, by: Softness, block: () -> Unit) {
        if (opacity <= 0f) return
        val own = soft
        val colors = tones
        val within = shade
        soft = by
        shade = true
        tones = listOf(LottieEffect.Tone(LottieEffect.Kind.Fill, color, 1f)) + tones
        // See-through as a whole.
        if (opacity < 1f) grouped(opacity, block = block) else block()
        shade = within
        tones = colors
        soft = own
    }

    /** [matrix], moved by ([x], [y]) of [space]. */
    private fun moved(x: Float, y: Float, space: Matrix2D, matrix: Matrix2D): Matrix2D =
        if (x == 0f && y == 0f) matrix else Matrix2D.translate(space.a * x + space.c * y, space.b * x + space.d * y).times(matrix)

    /** Draws [layer]'s shadows and then the layer itself, blurred if it has such an effect. */
    private fun withEffects(layer: LottieLayer, frame: Float, base: Matrix2D, matrix: Matrix2D) {
        val space = effectSpace(layer, base, matrix)
        val outer = soft
        soft = softened(layer, frame, space)
        var alone = true
        for (shadow in layer.shadows.reversed()) {
            val now = shadow.at(frame)
            if (now.only) alone = false
            silhouette(now.color, now.opacity, soft.and(now.sigma * space.lengthScale)) { masked(layer, frame, moved(now.x, now.y, space, matrix)) }
        }
        if (alone) masked(layer, frame, matrix)
        soft = outer
    }

    /**
     * What an effect's lengths and directions are measured in. After Effects draws shapes and
     * text where the layer puts them and then blurs that; to all others it does so before they
     * are moved, turned and sized.
     */
    private fun effectSpace(layer: LottieLayer, base: Matrix2D, matrix: Matrix2D): Matrix2D =
        if (layer.type == SHAPE || layer.type == TEXT) base else matrix

    /** [soft] with [layer]'s own blurs, measured in [space]. */
    private fun softened(layer: LottieLayer, frame: Float, space: Matrix2D): Softness = layer.blurs.fold(soft) { all, blur ->
        val sigma = blur.at(frame)
        when {
            !blur.isSmear(frame) -> all.and(sigma * space.lengthScale)
            blur.isUpright(frame) -> all.and(Smear(space.c * sigma, space.d * sigma))
            else -> all.and(Smear(space.a * sigma, space.b * sigma))
        }
    }

    private fun masked(layer: LottieLayer, frame: Float, matrix: Matrix2D) {
        var cut = emptyList<PathClip>()
        if (layer.masks.isNotEmpty()) cut = clips(layer, frame, matrix) ?: return
        toned(layer, frame) {
            if (layer.type == SHAPE || layer.type == SOLID) {
                // Clips are where they are: what they cut is worked out for its place.
                val shapes = shapes(layer, frame, matrix, inPlace = cut.isNotEmpty() || clips.isNotEmpty() || soft.smear != null)
                val paints = shapes.paints
                val x = matrix.tx - shapes.matrix.tx
                val y = matrix.ty - shapes.matrix.ty
                if (soft.smear != null) {
                    within = cut
                    for (p in paints.indices.reversed()) draw(paints[p])
                    within = emptyList()
                } else {
                    cut(cut, { paints.size > 1 && cut.any { it.isSoft } }) {
                        for (p in paints.indices.reversed()) draw(paints[p], x, y)
                    }
                }
            } else {
                cut(cut, { cut.any { it.isSoft } || pictured(layer, frame) }) { content(layer, frame, matrix) }
            }
        }
    }

    /** What a layer shows that has no shapes of its own. */
    private fun content(layer: LottieLayer, frame: Float, matrix: Matrix2D) {
        when (layer.type) {
            PRECOMP -> layer.comp?.let { inner ->
                val innerFrame = innerFrame(layer, inner, frame)
                val clip = layer.compWidth > 0f && layer.compHeight > 0f
                if (clip && matrix.upright && soft == Softness.None) {
                    scene.pushClip(box(layer.compWidth, layer.compHeight, matrix))
                    comp(inner, innerFrame, matrix)
                    scene.popClip()
                } else {
                    val border = if (clip) listOf(PathClip(listOf(border(layer, matrix)))) else emptyList()
                    cut(border, { edge > 0f || pictured(layer, frame) }) { comp(inner, innerFrame, matrix) }
                }
            }
            IMAGE -> layer.image?.let { image(it, matrix) }
            TEXT -> layer.text?.let { text(it, frame, matrix) }
        }
    }

    /** The box of [layer]'s composition, beyond which nothing in it is seen, grown and blurred with it. */
    private fun border(layer: LottieLayer, matrix: Matrix2D): Path {
        val sides = listOf(polygon(sides(layer.compWidth, layer.compHeight), matrix))
        return path(if (soft.grows > 0f) grown(sides, soft.grows) else sides).blurred(edge)
    }

    /** What [layer]'s masks let through, or `null` if that is nothing. */
    private fun clips(layer: LottieLayer, frame: Float, matrix: Matrix2D): List<PathClip>? {
        val rest = layer.masksRest.at(frame)
        val kept = layer.keptMasks as Masks?
        if (kept != null && rest != LottieRests.MOVING && kept.rest == rest && kept.edge == edge && kept.grows == soft.grows && kept.matrix.isAs(matrix)) return kept.clips
        val region = Region()
        masks(layer.masks, frame, matrix, region)
        val clips = if (region.isEmpty) null else region.clips()
        layer.keptMasks = if (rest == LottieRests.MOVING) null else Masks(rest, matrix, edge, soft.grows, clips)
        return clips
    }

    /**
     * [paints] of a layer whose shapes may be those of an earlier frame. They are where
     * [Shapes.matrix] put them, which is another place than [matrix] says unless [inPlace].
     */
    private fun shapes(layer: LottieLayer, frame: Float, matrix: Matrix2D, inPlace: Boolean): Shapes {
        val rest = layer.shapesRest.at(frame)
        if (rest == LottieRests.MOVING) {
            layer.keptShapes = null
            return Shapes(rest, matrix, tones, soft, 0, paints(layer, frame, matrix))
        }
        // A layer can be there more than once: its shadows, and a composition used twice.
        @Suppress("UNCHECKED_CAST")
        val kept = layer.keptShapes as Array<Shapes?>? ?: arrayOfNulls<Shapes>(MOST_KEPT).also { layer.keptShapes = it }
        for (shapes in kept) {
            if (shapes == null) break
            if (shapes.rest != rest || shapes.soft != soft || shapes.tones != tones) continue
            if (!(if (inPlace) shapes.matrix.isAs(matrix) else shapes.matrix.differsOnlyInPlace(matrix))) continue
            // As much as if they were worked out: a picture leaves out the same things each time.
            if (spend(shapes.cost)) return shapes else break
        }
        val before = work
        val paints = paints(layer, frame, matrix)
        val shapes = Shapes(rest, matrix, tones, soft, before - work, paints)
        // With nothing left, something may be missing in them.
        if (work > 0) {
            kept.copyInto(kept, 1, 0, kept.size - 1)
            kept[0] = shapes
        }
        return shapes
    }

    /** What a shape layer, a solid one or a text's own shapes fill and stroke, top first. */
    private fun paints(layer: LottieLayer, frame: Float, matrix: Matrix2D): List<Paint> {
        val paints = ArrayList<Paint>()
        when (layer.type) {
            SHAPE -> items(layer.shapes, layer.shapes.size, frame, matrix, 1f, ArrayList(), paints)
            SOLID -> if (layer.solidColor.alpha > 0) {
                val sides = polygon(sides(layer.solidWidth, layer.solidHeight), matrix)
                paints.add(Paint(listOf(Geometry(listOf(sides))), toned(layer.solidColor), null, null))
            }
            TEXT -> layer.text?.let { text ->
                val document = text.documentAt(frame) ?: return paints
                val letters = text.letters(document, frame, ::width)
                letters(document, letters.filter { it.letter.glyph != null }, matrix, paints)
                paints.reverse()
            }
        }
        return paints
    }

    /**
     * The frame of [inner] that its layer shows at [frame]. A layer's start and stretch say only
     * when the composition inside it plays: the keyframes of the layer itself, its shapes and
     * masks, stand in the time of the composition it is in, wherever it starts.
     */
    private fun innerFrame(layer: LottieLayer, inner: LottieComp, frame: Float): Float =
        layer.timeRemap?.let { it.at(frame)[0] * inner.frameRate } ?: ((frame - layer.startTime) / layer.stretch)

    private fun sides(width: Float, height: Float) = floatArrayOf(0f, 0f, width, 0f, width, height, 0f, height)

    /** The rectangle from (0, 0) to ([width], [height]) under [matrix], as a path. */
    private fun rectangle(width: Float, height: Float, matrix: Matrix2D): Path =
        Path().also { add(polygon(sides(width, height), matrix), it) }

    private fun rectangle(box: Rect): Path = rectangle(box.width, box.height, Matrix2D.translate(box.x, box.y))

    /** The box around the rectangle from (0, 0) to ([width], [height]) under [matrix]. */
    private fun box(width: Float, height: Float, matrix: Matrix2D): Rect {
        val x0 = matrix.x(0f, 0f)
        val y0 = matrix.y(0f, 0f)
        val x1 = matrix.x(width, height)
        val y1 = matrix.y(width, height)
        return Rect(min(x0, x1), min(y0, y1), abs(x1 - x0), abs(y1 - y0))
    }

    /**
     * An image is drawn upright in a layer that is turned: what is mirrored or skewed keeps its
     * place and its size and is drawn without that.
     */
    private fun image(image: LottieImage, matrix: Matrix2D) {
        val bitmap = image.image ?: return
        val scaleX = hypot(matrix.a, matrix.b)
        if (scaleX <= 0f) return
        val scaleY = abs(matrix.a * matrix.d - matrix.b * matrix.c) / scaleX
        val width = (if (image.width > 0f) image.width else bitmap.width.toFloat()) * scaleX
        val height = (if (image.height > 0f) image.height else bitmap.height.toFloat()) * scaleY
        // How large one of its pixels is drawn.
        val across = width / bitmap.width
        val down = height / bitmap.height
        val scale = sqrt(across * down)
        var softX = soft.sigma / scale
        var softY = softX
        soft.smear?.let {
            // Aslant to the image, in a layer turned within the smeared one, it is wide both ways.
            val cos = matrix.a / scaleX
            val sin = matrix.b / scaleX
            softX = it.along(cos, sin, soft.sigma) / across
            softY = it.along(-sin, cos, soft.sigma) / down
        }
        val changes = scale > 0f && (tones.isNotEmpty() || soft != Softness.None)
        val picture = (if (changes) image.changed(tones, softX, softY, across, down, soft.grows) { spend(LAYER_WORK + it) } else null)
            // Without its effects an image is still the image, but no shadow.
            ?: if (shade) return else LottiePicture(bitmap, 0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat())
        val bounds = Rect(matrix.tx + picture.left * across, matrix.ty + picture.top * down, picture.width * across, picture.height * down)
        val source = Rect(0f, 0f, picture.image.width.toFloat(), picture.image.height.toFloat())
        turned(matrix) { scene.picture(picture.image, bounds, source, Corners.all(0f)) }
    }

    // ------------------------------------------------------------------ text

    private fun text(text: LottieText, frame: Float, matrix: Matrix2D) {
        val document = text.documentAt(frame) ?: return
        val letters = text.letters(document, frame, ::width)
        // Letters with shapes and without come in stretches, in the order they are written.
        var from = 0
        while (from < letters.size) {
            var to = from + 1
            while (to < letters.size && (letters[to].letter.glyph != null) == (letters[from].letter.glyph != null)) to++
            val stretch = letters.subList(from, to)
            if (letters[from].letter.glyph != null) {
                val paints = ArrayList<Paint>()
                letters(document, stretch, matrix, paints)
                for (paint in paints) draw(paint)
            } else {
                for (letter in stretch) systemText(document, letter, matrix)
            }
            from = to
        }
    }

    /**
     * Adds the fills and strokes of [letters] to [into], bottom first. Letters that follow each
     * other in the same paint, and hide nothing of each other by it, are one.
     */
    private fun letters(document: LottieTextDocument, letters: List<LottiePlacedLetter>, matrix: Matrix2D, into: ArrayList<Paint>) {
        val size = Matrix2D.scale(document.size / 100f, document.size / 100f)
        val geometries = ArrayList<Geometry>()
        var from = 0
        while (from < letters.size) {
            val first = letters[from]
            val line = if (first.stroke == null) null else first.strokeWidth * matrix.times(first.matrix).lengthScale
            var to = from
            while (to < letters.size) {
                val letter = letters[to]
                if (to > from) {
                    if (letter.fill != first.fill || letter.stroke != first.stroke) break
                    if ((first.fill?.alpha ?: 255) < 255 || (first.stroke?.alpha ?: 255) < 255) break
                    if (line != null && abs(letter.strokeWidth * matrix.times(letter.matrix).lengthScale - line) > 0.001f) break
                }
                letter.letter.glyph?.let { glyph ->
                    items(glyph.shapes, glyph.shapes.size, 0f, matrix.times(letter.matrix).times(size), 1f, geometries, ArrayList())
                }
                to++
            }
            val shapes = ArrayList(geometries)
            geometries.clear()
            from = to
            if (shapes.isEmpty()) continue
            val fill = first.fill?.takeIf { it.alpha > 0 }?.let { Paint(shapes, toned(it), null, null) }
            val stroke = if (line == null || line <= 0f || first.stroke!!.alpha == 0) null else {
                Paint(shapes, toned(first.stroke), null, Stroke(line, StrokeEnd.Butt, document.corner, 4f, null, 0f))
            }
            if (stroke != null && !document.strokeOver) into.add(stroke)
            if (fill != null) into.add(fill)
            if (stroke != null && document.strokeOver) into.add(stroke)
        }
    }

    private fun style(font: LottieFont, size: Float, color: Color = Color.Black) =
        TextStyle(color, size, font.weight, font.family.ifEmpty { null }, font.italic)

    /** How wide a system font sets [text] at size 100. */
    private fun width(font: LottieFont, text: String): Float = system?.layoutAtOwnSize(text, style(font, 100f))?.width ?: 0f

    /** A letter, or a whole line, that the file has no shapes of, turned and sized as its place says. */
    private fun systemText(document: LottieTextDocument, letter: LottiePlacedLetter, base: Matrix2D) {
        val color = (letter.fill ?: letter.stroke)?.takeIf { it.alpha > 0 } ?: return
        if (system == null || letter.letter.text.isBlank()) return
        val matrix = base.times(letter.matrix)
        val size = document.size * matrix.lengthScale
        if (size < 0.5f) return
        // Smeared letters stay as sharp as they are across the smear: nothing says what they cover.
        val blur = 2f * soft.sigma
        if (blur > 0f && !spend(LAYER_WORK)) return
        val sharp = style(document.font, size, toned(color))
        var layout = system.layoutAtOwnSize(letter.letter.text, sharp)
        if (blur > 0f && layout is ShapedTextLayout) {
            // A blurred text is what a shadow is made of, here without the text it belongs to.
            layout = system.layoutAtOwnSize(letter.letter.text, sharp.copy(color = Color.Transparent, shadow = TextShadow(sharp.color, blur = blur)))
        }
        val x = matrix.tx
        val y = matrix.ty - layout.firstBaseline
        turned(matrix) {
            // Nobody says what a font's letters cover: grown they are the letters in rings around
            // their place, each ring as far from the next as the thinnest stems are wide.
            if (soft.grows > 0f && blur == 0f) {
                val rings = ceil(soft.grows / max(1f, size / 12f)).toInt().coerceAtMost(8)
                for (ring in 1..rings) for (step in 0 until 16) {
                    if (!spend()) break
                    val angle = step * PI.toFloat() / 8f
                    val far = soft.grows * ring / rings
                    scene.text(layout, x + far * cos(angle), y + far * sin(angle))
                }
            }
            scene.text(layout, x, y)
        }
    }

    /** Draws upright what [block] does, turned as [matrix] says. */
    private inline fun turned(matrix: Matrix2D, block: () -> Unit) =
        turned(atan2(matrix.b, matrix.a) * 180f / PI.toFloat(), matrix.tx, matrix.ty, block)

    /** Draws what [block] does turned by [degrees] around ([x], [y]). */
    private inline fun turned(degrees: Float, x: Float, y: Float, block: () -> Unit) {
        val turned = abs(degrees) > 0.01f
        if (turned && !opens(1)) return
        if (turned) scene.pushLayer(1f, 1f, x, y, degrees)
        block()
        if (turned) scene.popLayer()
    }

    // ------------------------------------------------------------------ masks and mattes

    /**
     * The opacity that [masks] leave what shows. A clip has none of its own: where all that is
     * let through has the same, it is the layer's.
     */
    private fun strongest(masks: List<LottieMask>, time: Float): Float =
        if (masks.any { it.mode == 's' }) 1f else masks.maxOf { opacity(it, time) }

    private fun opacity(mask: LottieMask, time: Float): Float = (mask.opacity.at(time)[0] / 100f).coerceIn(0f, 1f)

    /** Puts [masks] together in [region]. */
    private fun masks(masks: List<LottieMask>, time: Float, matrix: Matrix2D, region: Region) {
        val strongest = strongest(masks, time)
        for ((i, mask) in masks.withIndex()) {
            val shape = maskShape(mask, time, matrix)
            val shows = opacity(mask, time) >= strongest / 2f
            when (mask.mode) {
                's' -> if (shows) region.intersect(shape, !mask.inverted)
                'i', 'd' -> region.intersect(shape, mask.inverted)
                else -> {
                    // What the first mask lets through is all there is; the next ones add to it.
                    // So does 'f', the difference: on its own it shows its inside, and where two
                    // of them overlap both show, as in lottie-web.
                    if (i == 0) region.clear()
                    if (shows) region.add(shape, mask.inverted)
                }
            }
        }
    }

    private fun maskShape(mask: LottieMask, time: Float, matrix: Matrix2D): Path {
        val path = Path()
        var contours = listOf(pathContour(mask.shape.at(time) ?: return path, false, matrix))
        // What is grown reaches further where the mask lets it through, and so into a hole.
        val hides = (mask.mode == 's') != mask.inverted
        val expansion = (mask.expansion?.at(time)?.get(0) ?: 0f) * matrix.lengthScale + if (hides) -soft.grows else soft.grows
        if (abs(expansion) > 0.01f) contours = grown(contours, expansion)
        for (contour in contours) add(contour, path)
        val feather = mask.feather?.at(time) ?: return path.blurred(edge)
        // One softness for both directions, where a file has two.
        val wide = (feather[0] + feather.getOrElse(1) { feather[0] }) / 2f
        return path.blurred(hypot(edge, wide * FEATHER * matrix.lengthScale))
    }

    /** [contours] with what lies within [by] of their outline, or without it if that is below 0. */
    private fun grown(contours: List<Contour>, by: Float): List<Contour> {
        val band = Path()
        strokeOutline(contours, 2f * abs(by), StrokeEnd.Round, StrokeCorner.Round, 4f, band)
        return mergeContours(listOf(contours, contours(band)), if (by > 0f) ShapeMerge.Unite else ShapeMerge.Subtract)
    }

    /** The straight outlines in [path], each closed, as contours. */
    private fun contours(path: Path): List<Contour> {
        val out = ArrayList<Contour>()
        var from = 0
        var at = 0
        fun end() {
            val count = (at - from) / 2
            if (count > 2) out.add(polygon(FloatArray(at - from) { path.coordinate(from + it) }, Matrix2D.scale(1f, 1f)))
            from = at
        }
        for (i in 0 until path.verbCount) {
            if (path.verb(i) == Path.Verb.Move) end()
            if (path.verb(i) != Path.Verb.Close) at += 2
        }
        end()
        return out
    }

    /** Cuts [region] with the matte of the layer at [index] and returns the opacity it leaves. */
    private fun matte(comp: LottieComp, index: Int, matte: LottieMatte, frame: Float, base: Matrix2D, region: Region): Float {
        val source = matteLayer(comp, index, matte)
        val shapes = ArrayList<MatteShape>()
        val own = Region()
        val outer = soft
        if (matte.inverted) soft = soft.copy(grows = 0f)
        if (source != null) matteShapes(comp, source, frame, base, matte.byBrightness, 1f, shapes, own, 0)
        soft = outer
        // Bottom first: what is dark covers what is bright below it.
        val shown = Region()
        if (!matte.inverted) {
            shown.clear()
            for (shape in shapes) if (shape.value > DARK) shown.add(shape.path) else shown.subtract(shape.path)
            region.intersect(shown)
            region.intersect(own)
            return shapes.maxOfOrNull { it.value } ?: 0f
        }
        for (shape in shapes) if (shape.value >= 0.5f) shown.subtract(shape.path, own) else if (matte.byBrightness) shown.add(shape.path)
        region.intersect(shown)
        return 1f
    }

    /**
     * Collects what [layer] of [comp] draws at [frame] into [into], bottom first, as the shapes of
     * a matte. The masks of the matte's own layer go to [region].
     */
    private fun matteShapes(
        comp: LottieComp, layer: LottieLayer, frame: Float, base: Matrix2D,
        byBrightness: Boolean, above: Float, into: ArrayList<MatteShape>, region: Region, depth: Int,
    ) {
        if (depth > MAX_DEPTH || frame < layer.inPoint || frame >= layer.outPoint || !spend()) return
        val matrix = base.times(layerMatrix(comp, layer, frame, 0))
        var opacity = above * layer.transform.opacity(frame)
        val outer = soft
        soft = softened(layer, frame, effectSpace(layer, base, matrix))
        if (depth == 0 && layer.masks.isNotEmpty()) {
            opacity *= strongest(layer.masks, frame)
            masks(layer.masks, frame, matrix, region)
        }
        if (opacity > 0f) toned(layer, frame) { matteContent(layer, frame, matrix, byBrightness, opacity, into, region, depth) }
        soft = outer
    }

    private fun matteContent(
        layer: LottieLayer, frame: Float, matrix: Matrix2D,
        byBrightness: Boolean, opacity: Float, into: ArrayList<MatteShape>, region: Region, depth: Int,
    ) {
        when (layer.type) {
            PRECOMP -> {
                val inner = layer.comp ?: return
                if (depth == 0 && layer.compWidth > 0f && layer.compHeight > 0f) {
                    region.intersect(rectangle(layer.compWidth, layer.compHeight, matrix))
                }
                val innerFrame = innerFrame(layer, inner, frame)
                for (child in inner.layers.reversed()) {
                    if (child.hidden || child.isMatte) continue
                    matteShapes(inner, child, innerFrame, matrix, byBrightness, opacity, into, region, depth + 1)
                }
            }
            // Images and a font's letters are no shapes: they cut as they are drawn ([matted]).
            SHAPE, SOLID, TEXT -> {
                val paints = if (layer.type == TEXT) paints(layer, frame, matrix) else shapes(layer, frame, matrix, inPlace = true).paints
                for (paint in paints.asReversed()) {
                    val alpha = opacity * paint.color.alpha / 255f
                    into.add(MatteShape(filled(paint), if (byBrightness) alpha * brightness(paint.color) else alpha))
                }
            }
        }
    }

    private fun brightness(color: Color): Float {
        val argb = color.argb
        return (0.2126f * ((argb ushr 16) and 0xFF) + 0.7152f * ((argb ushr 8) and 0xFF) + 0.0722f * (argb and 0xFF)) / 255f
    }

    /** The layer's own transform after its parents', at [frame] of the composition. */
    private fun layerMatrix(comp: LottieComp, layer: LottieLayer, frame: Float, depth: Int): Matrix2D {
        val own = layer.transform.matrix(frame)
        if (layer.parent < 0 || depth > 32) return own
        val parent = comp.byIndex[layer.parent] ?: return own
        return layerMatrix(comp, parent, frame, depth + 1).times(own)
    }

    /**
     * Works out the first [count] of [items], top first as the file lists them: shapes go to
     * [geometries], fills and strokes to [paints] with the geometries above them. A trim cuts
     * what is above it, also inside groups; a merge makes one shape of it, for what is below; a
     * repeater copies all that is above it.
     */
    private fun items(
        items: List<LottieItem>,
        count: Int,
        time: Float,
        matrix: Matrix2D,
        opacity: Float,
        geometries: ArrayList<Geometry>,
        paints: ArrayList<Paint>,
    ) {
        val firstGeometry = geometries.size
        val firstPaint = paints.size
        for (i in 0 until count) {
            if (!spend()) return
            when (val item = items[i]) {
                is LottieGroup -> {
                    var inner = matrix
                    var innerOpacity = opacity
                    item.transform?.let {
                        inner = matrix.times(it.matrix(time))
                        innerOpacity *= it.opacity(time)
                    }
                    // A group's paints take only its own shapes; its shapes go on to the paints below it.
                    val own = ArrayList<Geometry>(2)
                    if (innerOpacity > 0f) items(item.items, item.items.size, time, inner, innerOpacity, own, paints)
                    geometries.addAll(own)
                }
                is LottiePath -> {
                    // A path keeps its own direction: `d` turns only the shapes made from numbers.
                    val data = item.shape.at(time) ?: continue
                    geometries.add(Geometry(listOf(pathContour(data, false, matrix))))
                }
                is LottieRect -> geometries.add(Geometry(listOf(rect(item, time, matrix))))
                is LottieEllipse -> geometries.add(Geometry(listOf(ellipse(item, time, matrix))))
                is LottieStar -> geometries.add(Geometry(listOf(star(item, time, matrix))))
                is LottiePaint -> {
                    val alpha = (item.opacity.at(time)[0] / 100f).coerceIn(0f, 1f) * opacity
                    val gradient = item.gradient?.let { gradient(it, time, matrix, alpha) }
                    val color = gradient?.colorAt(0.5f) ?: toned(paintColor(item, time, alpha))
                    if (alpha <= 0f || gradient == null && color.alpha == 0) continue
                    val stroke = item.line?.let { stroke(it, time, matrix.lengthScale) }
                    if (stroke != null && stroke.width <= 0f) continue
                    // What is above it in this group and in the groups around it.
                    paints.add(Paint(ArrayList(geometries), color, gradient, stroke, item.evenOdd))
                }
                is LottieMerge -> if (geometries.size > 1) {
                    val merged = mergeContours(geometries.map { it.contours }, item.merge)
                    geometries.clear()
                    geometries.add(Geometry(merged))
                }
                is LottieTrim -> trim(item, time, geometries)
                is LottieRepeater -> {
                    // Everything above it, again for every copy: what was worked out once goes.
                    while (geometries.size > firstGeometry) geometries.removeAt(geometries.size - 1)
                    while (paints.size > firstPaint) paints.removeAt(paints.size - 1)
                    val copies = item.copies.at(time)[0].toInt().coerceIn(0, MAX_COPIES)
                    val offset = item.offset.at(time)[0]
                    val startOpacity = item.startOpacity.at(time)[0] / 100f
                    val endOpacity = item.endOpacity.at(time)[0] / 100f
                    val order = if (item.below) (0 until copies) else (copies - 1 downTo 0)
                    for (copy in order) {
                        val share = if (copies > 1) copy.toFloat() / (copies - 1) else 0f
                        val copyOpacity = opacity * (startOpacity + (endOpacity - startOpacity) * share)
                        // Each copy's paints take its own shapes only; all of them go on below.
                        val own = ArrayList<Geometry>()
                        items(items, i, time, matrix.times(repeat(item.transform, time, copy + offset)), copyOpacity, own, paints)
                        geometries.addAll(own)
                    }
                }
            }
        }
    }

    /** The repeater's transform taken [times] times, around its anchor. */
    private fun repeat(transform: LottieTransform, time: Float, times: Float): Matrix2D {
        val a = transform.anchor.at(time)
        val p = transform.position?.at(time) ?: floatArrayOf(transform.positionX?.at(time)?.get(0) ?: 0f, transform.positionY?.at(time)?.get(0) ?: 0f)
        val s = transform.scale.at(time)
        val r = transform.rotation.at(time)[0]
        val ax = a.getOrElse(0) { 0f }
        val ay = a.getOrElse(1) { 0f }
        val sx = (s.getOrElse(0) { 100f } / 100f).pow(times)
        val sy = (s.getOrElse(1) { s.getOrElse(0) { 100f } } / 100f).pow(times)
        return Matrix2D.translate(p.getOrElse(0) { 0f } * times + ax, p.getOrElse(1) { 0f } * times + ay)
            .times(Matrix2D.rotate(r * times))
            .times(Matrix2D.scale(sx, sy))
            .times(Matrix2D.translate(-ax, -ay))
    }

    private fun paintColor(paint: LottiePaint, time: Float, alpha: Float): Color {
        val values = paint.color.at(time)
        val big = (0 until min(3, values.size)).any { values[it] > 1f }
        val k = if (big) 1f / 255f else 1f
        return color(
            values.getOrElse(0) { 0f } * k,
            values.getOrElse(1) { 0f } * k,
            values.getOrElse(2) { 0f } * k,
            alpha * values.getOrElse(3) { 1f }.coerceIn(0f, 1f),
        )
    }

    private fun color(r: Float, g: Float, b: Float, a: Float): Color {
        fun byte(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return Color((byte(a) shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b))
    }

    private fun gradient(gradient: LottieGradient, time: Float, matrix: Matrix2D, alpha: Float): PathGradient? {
        val values = gradient.colors.at(time)
        val colors = min(gradient.count, values.size / 4)
        if (colors <= 0) return null
        val opacities = (values.size - colors * 4) / 2
        // Colour and opacity have stops of their own: one is made wherever either has one.
        val offsets = FloatArray(colors + opacities) { if (it < colors) values[4 * it] else values[4 * colors + 2 * (it - colors)] }
        offsets.sort()
        val stops = ArrayList<LinearGradient.Stop>(offsets.size)
        for ((i, offset) in offsets.withIndex()) {
            // Two stops in one place are a hard edge: the first of them ends what is before it.
            val before = i + 1 < offsets.size && offsets[i + 1] == offset
            if (before && i > 0 && offsets[i - 1] == offset) continue
            fun value(from: Int, count: Int, width: Int, part: Int) = stopAt(values, from, count, width, part, offset, before)
            val color = color(
                value(0, colors, 4, 1), value(0, colors, 4, 2), value(0, colors, 4, 3),
                alpha * if (opacities > 0) value(4 * colors, opacities, 2, 1) else 1f,
            )
            val stop = LinearGradient.Stop(offset.coerceIn(0f, 1f), toned(color))
            if (stops.lastOrNull() != stop) stops.add(stop)
        }
        val s = gradient.start.at(time)
        val e = gradient.end.at(time)
        val x0 = s.getOrElse(0) { 0f }
        val y0 = s.getOrElse(1) { 0f }
        val x1 = e.getOrElse(0) { 0f }
        val y1 = e.getOrElse(1) { 0f }
        val own = if (gradient.radial) {
            PathGradient.radial(x0, y0, hypot(x1 - x0, y1 - y0), stops)
        } else {
            PathGradient.linear(x0, y0, x1, y1, stops)
        }
        return own.mapped(matrix.a, matrix.b, matrix.c, matrix.d, matrix.tx, matrix.ty)
    }

    /**
     * The number [part] of the stops in [values], [count] of them from [from] with [width]
     * numbers each and their offset first, at [offset]; with [before] just before it.
     */
    private fun stopAt(values: FloatArray, from: Int, count: Int, width: Int, part: Int, offset: Float, before: Boolean): Float {
        var next = 0
        while (next < count && (if (before) values[from + next * width] < offset else values[from + next * width] <= offset)) next++
        val b = values[from + min(next, count - 1) * width + part]
        if (next == 0 || next == count) return b
        val at = from + (next - 1) * width
        val span = values[from + next * width] - values[at]
        return if (span > 0f) lerp(values[at + part], b, (offset - values[at]) / span) else b
    }

    private fun stroke(line: LottieLine, time: Float, scale: Float): Stroke {
        var dashes: FloatArray? = null
        if (line.dashes.isNotEmpty()) {
            // An odd number of lengths goes on with drawn and left out swapped, as in SVG.
            val n = line.dashes.size
            dashes = FloatArray(if (n % 2 == 0) n else 2 * n) { max(0f, line.dashes[it % n].at(time)[0]) * scale }
            if (dashes.sum() <= 0.01f) dashes = null
        }
        return Stroke(
            line.width.at(time)[0] * scale, line.end, line.corner, line.miterLimit,
            dashes, (line.dashOffset?.at(time)?.get(0) ?: 0f) * scale,
        )
    }

    /** Draws [paint], moved by ([x], [y]). */
    private fun draw(paint: Paint, x: Float = 0f, y: Float = 0f) {
        if (soft.smear != null) return smear(paint)
        val blurs = soft(clips) + if (edge > 0f) 1 else 0
        if (blurs > 0 && !spend(blurs * LAYER_WORK)) return
        val stroke = paint.stroke
        val plain = paint.gradient == null && clips.isEmpty()
        val round = stroke != null && stroke.end == StrokeEnd.Round && stroke.corner == StrokeCorner.Round
        // Putting a shape and its outline together takes time as well.
        if (soft.grows > 0f && !round && !spend(LAYER_WORK / 4)) return
        if (plain && stroke != null && round) {
            // What every renderer strokes by itself.
            val path = paint.line ?: path(lines(paint, stroke)).blurred(edge).also { paint.line = it }
            if (path.verbCount > 0) scene.vector(path, x, y, 1f, 1f, null, paint.color, stroke.width + 2f * soft.grows)
            return
        }
        val path = filled(paint)
        if (path.verbCount == 0) return
        if (plain) {
            scene.vector(path, x, y, 1f, 1f, paint.color, null, 0f)
        } else {
            val look = paint.look?.takeIf { it.clips === clips } ?: PathPaint(paint.color, paint.gradient, clips).also { paint.look = it }
            scene.path(path, x, y, look)
        }
    }

    /** What [paint] covers, as a path to be filled: of a stroke its outline. */
    private fun filled(paint: Paint): Path = paint.filled ?: run {
        val stroke = paint.stroke
        val grows = soft.grows
        val path = if (stroke == null) {
            if (grows > 0f) {
                // Closed and by the non-zero rule, which is what the rest goes by.
                val own = contours(paint)
                val shapes = if (paint.evenOdd) own.map { listOf(it) } else listOf(own)
                path(grown(mergeContours(shapes, if (paint.evenOdd) ShapeMerge.Exclude else ShapeMerge.Unite), grows))
            } else {
                path(contours(paint)).evenOdd(paint.evenOdd)
            }
        } else {
            val round = stroke.end == StrokeEnd.Round && stroke.corner == StrokeCorner.Round
            // Nobody knows before how long an outline gets.
            outline.clear()
            strokeOutline(lines(paint, stroke), stroke.width + if (round) 2f * grows else 0f, stroke.end, stroke.corner, stroke.miterLimit, outline)
            val line = outline.copy()
            if (grows > 0f && !round) path(grown(mergeContours(listOf(contours(line)), ShapeMerge.Unite), grows)) else line
        }
        path.blurred(edge).also { paint.filled = it }
    }

    /** Draws [paint] blurred by [soft], in one direction more than in the others. */
    private fun smear(paint: Paint) {
        val kept = paint.smeared?.takeIf { paint.smearedWithin === within }
        val gradient = paint.gradient
        val smeared = kept ?: run {
            val path = filled(paint)
            if (path.verbCount == 0) return
            smeared(path, within, soft, if (gradient == null) paint.color else Color.Black, stage) { spend(LAYER_WORK + it) } ?: return
        }
        paint.smeared = smeared
        paint.smearedWithin = within
        if (gradient == null) return draw(smeared)
        // The colours of a gradient stay where they are, only the shape is smeared.
        if (!opens(2)) return
        val picture = smeared.picture
        val seen = if (smeared.degrees != 0f) stage else stage.intersect(Rect(picture.left, picture.top, picture.width, picture.height))
        scene.pushLayer(1f)
        scene.path(rectangle(seen), 0f, 0f, PathPaint(paint.color, gradient))
        scene.pushLayer(1f, BlendMode.Mask)
        deep += 2
        draw(smeared)
        deep -= 2
        scene.popLayer()
        scene.popLayer()
    }

    private fun draw(smeared: SmearedPicture) {
        val picture = smeared.picture
        val source = Rect(0f, 0f, picture.image.width.toFloat(), picture.image.height.toFloat())
        turned(smeared.degrees, 0f, 0f) {
            scene.picture(picture.image, Rect(picture.left, picture.top, picture.width, picture.height), source, Corners.all(0f))
        }
    }

    private fun contours(paint: Paint): List<Contour> = paint.geometries.singleOrNull()?.contours ?: paint.geometries.flatMap { it.contours }

    private fun path(contours: List<Contour>): Path {
        var numbers = 0
        for (contour in contours) numbers += contour.points.size
        // Of each contour's numbers two are where it starts, for which it has a verb, and one to close it.
        return Path().reserve(numbers / 6 + 2 * contours.size, numbers).also { for (contour in contours) add(contour, it) }
    }

    private fun lines(paint: Paint, stroke: Stroke): List<Contour> {
        val contours = contours(paint)
        val dashes = stroke.dashes ?: return contours
        return contours.flatMap { dashed(it, dashes, stroke.dashOffset) }
    }

    private fun add(contour: Contour, path: Path) {
        val p = contour.points
        if (contour.curves == 0 && !contour.closed) return
        path.moveTo(p[0], p[1])
        var at = 2
        while (at + 5 < p.size) {
            path.cubicTo(p[at], p[at + 1], p[at + 2], p[at + 3], p[at + 4], p[at + 5])
            at += 6
        }
        if (contour.closed) path.close()
    }

    // ------------------------------------------------------------------ shapes as contours

    private fun pathContour(data: LottieShapeData, reversed: Boolean, m: Matrix2D): Contour {
        val v = data.values
        val n = data.count
        val ti = data.into
        val to = data.out
        if (n == 0) return Contour(FloatArray(2), false)
        val segments = if (data.closed) n else n - 1
        val out = FloatArray(2 + 6 * segments)
        out[0] = m.x(v[0], v[1]); out[1] = m.y(v[0], v[1])
        for (s in 0 until segments) {
            val from = s
            val to2 = (s + 1) % n
            val c1x = v[2 * from] + v[to + 2 * from]
            val c1y = v[2 * from + 1] + v[to + 2 * from + 1]
            val c2x = v[2 * to2] + v[ti + 2 * to2]
            val c2y = v[2 * to2 + 1] + v[ti + 2 * to2 + 1]
            val at = 2 + 6 * s
            out[at] = m.x(c1x, c1y); out[at + 1] = m.y(c1x, c1y)
            out[at + 2] = m.x(c2x, c2y); out[at + 3] = m.y(c2x, c2y)
            out[at + 4] = m.x(v[2 * to2], v[2 * to2 + 1]); out[at + 5] = m.y(v[2 * to2], v[2 * to2 + 1])
        }
        val contour = Contour(out, data.closed)
        return if (reversed) reverse(contour) else contour
    }

    private fun rect(item: LottieRect, time: Float, m: Matrix2D): Contour {
        val p = item.position.at(time)
        val s = item.size.at(time)
        val cx = p.getOrElse(0) { 0f }
        val cy = p.getOrElse(1) { 0f }
        val hw = s.getOrElse(0) { 0f } / 2f
        val hh = s.getOrElse(1) { 0f } / 2f
        val r = min(item.roundness.at(time)[0], min(hw, hh))
        val l = cx - hw; val t = cy - hh; val rt = cx + hw; val b = cy + hh
        val contour = if (r <= 0f) {
            // From the top right corner, clockwise, as After Effects draws it.
            polygon(floatArrayOf(rt, t, rt, b, l, b, l, t), m)
        } else {
            val k = r * (1f - KAPPA)
            val v = floatArrayOf(
                rt, t + r, rt, b - r, rt - r, b, l + r, b, l, b - r, l, t + r, l + r, t, rt - r, t,
            )
            // The corners' handles, from each vertex towards its corner.
            val o = floatArrayOf(0f, 0f, 0f, k, 0f, 0f, -k, 0f, 0f, 0f, 0f, -k, 0f, 0f, k, 0f)
            val i = floatArrayOf(0f, -k, 0f, 0f, k, 0f, 0f, 0f, 0f, k, 0f, 0f, -k, 0f, 0f, 0f)
            pathContour(LottieShapeData(v, i, o, true), false, m)
        }
        return if (item.reversed) reverse(contour) else contour
    }

    private fun ellipse(item: LottieEllipse, time: Float, m: Matrix2D): Contour {
        val p = item.position.at(time)
        val s = item.size.at(time)
        val cx = p.getOrElse(0) { 0f }
        val cy = p.getOrElse(1) { 0f }
        val rx = s.getOrElse(0) { 0f } / 2f
        val ry = s.getOrElse(1) { 0f } / 2f
        val kx = rx * KAPPA
        val ky = ry * KAPPA
        // From the top, clockwise.
        val v = floatArrayOf(cx, cy - ry, cx + rx, cy, cx, cy + ry, cx - rx, cy)
        val i = floatArrayOf(-kx, 0f, 0f, -ky, kx, 0f, 0f, ky)
        val o = floatArrayOf(kx, 0f, 0f, ky, -kx, 0f, 0f, -ky)
        val contour = pathContour(LottieShapeData(v, i, o, true), false, m)
        return if (item.reversed) reverse(contour) else contour
    }

    private fun star(item: LottieStar, time: Float, m: Matrix2D): Contour {
        val p = item.position.at(time)
        val cx = p.getOrElse(0) { 0f }
        val cy = p.getOrElse(1) { 0f }
        val dir = if (item.reversed) -1f else 1f
        val count = floor(item.points.at(time)[0]).toInt().coerceIn(1, 1000) * (if (item.star) 2 else 1)
        val angle = (2.0 * PI).toFloat() / count
        var current = -(PI / 2).toFloat() + item.rotation.at(time)[0] * PI.toFloat() / 180f
        val outer = item.outerRadius.at(time)[0]
        val inner = item.innerRadius.at(time)[0]
        val outerRound = item.outerRoundness.at(time)[0] / 100f
        val innerRound = item.innerRoundness.at(time)[0] / 100f
        val v = FloatArray(2 * count)
        val ti = FloatArray(2 * count)
        val to = FloatArray(2 * count)
        for (k in 0 until count) {
            val long = !item.star || k % 2 == 0
            val radius = if (long) outer else inner
            val roundness = if (long) outerRound else innerRound
            val segment = (2.0 * PI).toFloat() * radius / (if (item.star) count * 2 else count * 4)
            val x = radius * cos(current)
            val y = radius * sin(current)
            val length = sqrt(x * x + y * y)
            val ox = if (length == 0f) 0f else y / length
            val oy = if (length == 0f) 0f else -x / length
            v[2 * k] = x + cx; v[2 * k + 1] = y + cy
            to[2 * k] = -ox * segment * roundness * dir; to[2 * k + 1] = -oy * segment * roundness * dir
            ti[2 * k] = ox * segment * roundness * dir; ti[2 * k + 1] = oy * segment * roundness * dir
            current += angle * dir
        }
        return pathContour(LottieShapeData(v, ti, to, true), false, m)
    }

    private fun polygon(xy: FloatArray, m: Matrix2D): Contour {
        val n = xy.size / 2
        val out = FloatArray(2 + 6 * n)
        out[0] = m.x(xy[0], xy[1]); out[1] = m.y(xy[0], xy[1])
        for (s in 0 until n) {
            val from = s
            val to = (s + 1) % n
            val fx = m.x(xy[2 * from], xy[2 * from + 1]); val fy = m.y(xy[2 * from], xy[2 * from + 1])
            val tx = m.x(xy[2 * to], xy[2 * to + 1]); val ty = m.y(xy[2 * to], xy[2 * to + 1])
            val at = 2 + 6 * s
            // A straight line as a curve, with its handles on it.
            out[at] = fx + (tx - fx) / 3f; out[at + 1] = fy + (ty - fy) / 3f
            out[at + 2] = fx + (tx - fx) * 2f / 3f; out[at + 3] = fy + (ty - fy) * 2f / 3f
            out[at + 4] = tx; out[at + 5] = ty
        }
        return Contour(out, true)
    }

    /** The contour run the other way round, from its end: a closed one from the same start. */
    private fun reverse(contour: Contour): Contour {
        val p = contour.points
        val curves = contour.curves
        val out = FloatArray(p.size)
        val last = p.size - 2
        out[0] = p[last]; out[1] = p[last + 1]
        for (c in 0 until curves) {
            val src = 2 + 6 * (curves - 1 - c)
            val at = 2 + 6 * c
            out[at] = p[src + 2]; out[at + 1] = p[src + 3]
            out[at + 2] = p[src]; out[at + 3] = p[src + 1]
            out[at + 4] = p[src - 2]; out[at + 5] = p[src - 1]
        }
        return Contour(out, contour.closed)
    }

    // ------------------------------------------------------------------ trim paths

    private fun trim(item: LottieTrim, time: Float, geometries: List<Geometry>) {
        var start = item.start.at(time)[0] / 100f
        var end = item.end.at(time)[0] / 100f
        val offset = item.offset.at(time)[0] / 360f
        if (start > end) start = end.also { end = start }
        start += offset
        end += offset
        if (end - start >= 1f) return
        if (end - start <= 0f) {
            for (g in geometries) g.contours = emptyList()
            return
        }
        if (!item.individually) {
            for (g in geometries) g.contours = g.contours.flatMap { cut(listOf(it), start, end) }
        } else {
            // All the shapes as one run, in the order they are listed.
            val all = geometries.flatMap { it.contours }
            val lengths = all.map { length(it) }
            val total = lengths.sum()
            if (total <= 0f) return
            var from = 0f
            val kept = HashMap<Contour, List<Contour>>()
            for ((index, contour) in all.withIndex()) {
                val share = lengths[index] / total
                val pieces = ArrayList<Contour>()
                for (shift in floatArrayOf(-1f, 0f, 1f)) {
                    val a = ((start + shift - from) / share).coerceIn(0f, 1f)
                    val b = ((end + shift - from) / share).coerceIn(0f, 1f)
                    if (b > a && share > 0f) pieces.addAll(cut(listOf(contour), a, b, wrap = false))
                }
                kept[contour] = pieces
                from += share
            }
            for (g in geometries) g.contours = g.contours.flatMap { kept[it] ?: emptyList() }
        }
    }

    /** The parts of [contours] from share [start] to share [end] of each one's length; past 1 goes round. */
    private fun cut(contours: List<Contour>, start: Float, end: Float, wrap: Boolean = true): List<Contour> {
        val out = ArrayList<Contour>()
        for (contour in contours) {
            if (!wrap) {
                piece(contour, start, end)?.let { out.add(it) }
                continue
            }
            val s = start - floor(start)
            val e = s + (end - start)
            if (e <= 1f) {
                piece(contour, s, e)?.let { out.add(it) }
            } else {
                piece(contour, s, 1f)?.let { out.add(it) }
                piece(contour, 0f, e - 1f)?.let { out.add(it) }
            }
        }
        return out
    }

    private fun length(contour: Contour): Float {
        var total = 0f
        for (c in 0 until contour.curves) total += curveLength(contour.points, 2 + 6 * c)
        return total
    }

    /** The open contour from share [from] to share [to] of [contour]'s length. */
    private fun piece(contour: Contour, from: Float, to: Float): Contour? {
        if (contour.curves == 0 || to <= from) return null
        val lengths = lengths(contour)
        val total = lengths.sum()
        return if (total <= 0f) null else piece(contour, lengths, from * total, to * total)
    }

    /** The drawn stretches of [contour] for [dashes], lengths drawn and left out in turn, begun at [offset]. */
    private fun dashed(contour: Contour, dashes: FloatArray, offset: Float): List<Contour> {
        if (contour.curves == 0) return emptyList()
        val lengths = lengths(contour)
        val total = lengths.sum()
        val period = dashes.sum()
        if (total <= 0f || total / period > MAX_DASHES) return listOf(contour)
        val out = ArrayList<Contour>()
        // From the start of the round that the contour begins in.
        var at = -(offset - floor(offset / period) * period)
        while (at < total) {
            for (k in dashes.indices step 2) {
                // A dash without a length is a dot, if its ends are round or square.
                val end = at + max(dashes[k], DOT)
                if (end > 0f && at < total) piece(contour, lengths, max(0f, at), min(total, end))?.let { out.add(it) }
                at += dashes[k] + dashes[k + 1]
            }
        }
        return out
    }

    private fun lengths(contour: Contour) = FloatArray(contour.curves) { curveLength(contour.points, 2 + 6 * it) }

    /** The open contour from length [a] to length [b] along [contour], whose curves are [lengths] long. */
    private fun piece(contour: Contour, lengths: FloatArray, a: Float, b: Float): Contour? {
        val curves = contour.curves
        val out = ArrayList<Float>()
        var walked = 0f
        val p = contour.points
        for (c in 0 until curves) {
            val l = lengths[c]
            val c0 = walked
            val c1 = walked + l
            walked = c1
            if (c1 < a || c0 > b || l <= 0f) continue
            val t0 = if (a > c0) tAt(p, 2 + 6 * c, (a - c0) / l) else 0f
            val t1 = if (b < c1) tAt(p, 2 + 6 * c, (b - c0) / l) else 1f
            val seg = subCurve(p, 2 + 6 * c, t0, t1)
            if (out.isEmpty()) { out.add(seg[0]); out.add(seg[1]) }
            for (k in 2 until 8) out.add(seg[k])
        }
        if (out.size < 8) return null
        return Contour(out.toFloatArray(), false)
    }

    private fun curveLength(p: FloatArray, at: Int): Float {
        var total = 0f
        var px = p[at - 2]
        var py = p[at - 1]
        for (s in 1..CURVE_STEPS) {
            val u = s.toFloat() / CURVE_STEPS
            val x = cubic(p[at - 2], p[at], p[at + 2], p[at + 4], u)
            val y = cubic(p[at - 1], p[at + 1], p[at + 3], p[at + 5], u)
            total += hypot(x - px, y - py)
            px = x; py = y
        }
        return total
    }

    /** The parameter at share [share] of the curve's length. */
    private fun tAt(p: FloatArray, at: Int, share: Float): Float {
        val lengths = FloatArray(CURVE_STEPS + 1)
        var px = p[at - 2]
        var py = p[at - 1]
        for (s in 1..CURVE_STEPS) {
            val u = s.toFloat() / CURVE_STEPS
            val x = cubic(p[at - 2], p[at], p[at + 2], p[at + 4], u)
            val y = cubic(p[at - 1], p[at + 1], p[at + 3], p[at + 5], u)
            lengths[s] = lengths[s - 1] + hypot(x - px, y - py)
            px = x; py = y
        }
        val goal = lengths[CURVE_STEPS] * share.coerceIn(0f, 1f)
        var s = 1
        while (s < CURVE_STEPS && lengths[s] < goal) s++
        val span = lengths[s] - lengths[s - 1]
        return ((s - 1) + if (span > 0f) (goal - lengths[s - 1]) / span else 0f) / CURVE_STEPS
    }

    /** The curve at [at] (its start two before) between parameters [t0] and [t1], as 8 numbers. */
    private fun subCurve(p: FloatArray, at: Int, t0: Float, t1: Float): FloatArray {
        val x = floatArrayOf(p[at - 2], p[at], p[at + 2], p[at + 4])
        val y = floatArrayOf(p[at - 1], p[at + 1], p[at + 3], p[at + 5])
        // Cut at t1 and keep the first part, then cut that at t0 / t1 and keep the second.
        splitFirst(x, t1); splitFirst(y, t1)
        val u = if (t1 > 0f) t0 / t1 else 0f
        splitSecond(x, u); splitSecond(y, u)
        return floatArrayOf(x[0], y[0], x[1], y[1], x[2], y[2], x[3], y[3])
    }

    private fun splitFirst(c: FloatArray, t: Float) {
        val ab = lerp(c[0], c[1], t); val bc = lerp(c[1], c[2], t); val cd = lerp(c[2], c[3], t)
        val abc = lerp(ab, bc, t); val bcd = lerp(bc, cd, t)
        val end = lerp(abc, bcd, t)
        c[1] = ab; c[2] = abc; c[3] = end
    }

    private fun splitSecond(c: FloatArray, t: Float) {
        val ab = lerp(c[0], c[1], t); val bc = lerp(c[1], c[2], t); val cd = lerp(c[2], c[3], t)
        val abc = lerp(ab, bc, t); val bcd = lerp(bc, cd, t)
        val start = lerp(abc, bcd, t)
        c[0] = start; c[1] = bcd; c[2] = cd
    }

    private companion object {
        // The handle length that makes four cubic curves a circle.
        const val KAPPA = 0.5522848f
        const val CURVE_STEPS = 24
        const val MAX_COPIES = 1000

        /** Layers and shapes in one picture; the fullest animations of the tests need a few thousand. */
        const val MAX_WORK = 100_000

        /**
         * What a layer of the scene, or a soft edge, counts of [MAX_WORK]: a picture has at
         * most 500 of them. The fullest animation of the tests has 29 layers.
         */
        const val LAYER_WORK = 200

        /** How many places a layer's shapes are kept for: one each for its shadows, its styles and itself. */
        const val MOST_KEPT = 8

        /** Layers of the scene in each other: each keeps a picture in memory. The tests' animations have three. */
        const val MOST_DEEP = 16

        /** Precompositions in each other that a matte is looked for in. */
        const val MAX_DEPTH = 32

        /** How bright a matte's shape may be and still let nothing through. */
        const val DARK = 0.02f

        // More dashes than this on one contour are too fine to be seen one by one.
        const val MAX_DASHES = 5000f
        const val DOT = 0.01f
    }
}

private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

private fun hypot(x: Float, y: Float): Float = sqrt(x * x + y * y)

private fun cubic(a: Float, b: Float, c: Float, d: Float, t: Float): Float {
    val u = 1f - t
    return u * u * u * a + 3f * u * u * t * b + 3f * u * t * t * c + t * t * t * d
}

/**
 * The eased share of the way at [progress], for a curve from (0, 0) to (1, 1) with handles
 * ([x1], [y1]) and ([x2], [y2]), as CSS's `cubic-bezier` is.
 */
internal fun cubicEase(x1: Float, y1: Float, x2: Float, y2: Float, progress: Float): Float {
    if (progress <= 0f) return 0f
    if (progress >= 1f) return 1f
    if (x1 == y1 && x2 == y2) return progress
    val ax = x1.coerceIn(0f, 1f)
    val bx = x2.coerceIn(0f, 1f)
    // The curve's parameter where its x is the progress: Newton's steps, then halving.
    var t = progress
    for (step in 0 until 8) {
        val x = cubic(0f, ax, bx, 1f, t) - progress
        if (abs(x) < 1e-5f) return cubic(0f, y1, y2, 1f, t)
        val slope = 3f * (1f - t) * (1f - t) * ax + 6f * (1f - t) * t * (bx - ax) + 3f * t * t * (1f - bx)
        if (abs(slope) < 1e-6f) break
        t -= x / slope
    }
    var lo = 0f
    var hi = 1f
    t = progress
    for (step in 0 until 30) {
        val x = cubic(0f, ax, bx, 1f, t)
        if (abs(x - progress) < 1e-5f) break
        if (x < progress) lo = t else hi = t
        t = (lo + hi) / 2f
    }
    return cubic(0f, y1, y2, 1f, t)
}
