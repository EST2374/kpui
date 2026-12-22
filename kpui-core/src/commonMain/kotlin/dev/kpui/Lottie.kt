package dev.kpui

import kotlin.math.PI
import kotlin.math.abs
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
 * rectangles, ellipses, stars and polygons, groups, fills, strokes, trim paths, repeaters),
 * solid and null layers, parents, precompositions with their time stretched or remapped, and
 * every property's keyframes with their easing, held or moving along a curve. Not yet drawn:
 * masks and mattes (what they cut away shows), gradients (filled with the colour of their
 * middle), dashes, images and text. Strokes have round ends and corners whatever the file says.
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

    /** Whether it has played [loops] times (never when that is 0) [millis] after it started. */
    fun isOver(millis: Long, loops: Int = 0): Boolean = loops > 0 && millis >= durationMillis * loops

    /**
     * Draws [frame] into the box at ([x], [y]) of [width] × [height], as large as fits and in
     * its middle, onto [scene]. Shapes are made into paths in the box's pixels, so nothing is
     * scaled as a picture.
     */
    internal fun paint(scene: Scene, frame: Float, x: Float, y: Float, width: Float, height: Float) {
        if (width <= 0f || height <= 0f) return
        val scale = min(width / this.width, height / this.height)
        val base = Matrix2D(scale, 0f, 0f, scale, x + (width - this.width * scale) / 2f, y + (height - this.height * scale) / 2f)
        LottiePainter(scene).comp(root, frame, base)
    }

    override fun toString(): String = "Lottie(${width}×$height, ${frameRate} fps, ${durationMillis} ms)"

    companion object {
        // How far before its end the last frame is shown: a layer that ends with the animation
        // is still there.
        private const val LAST = 0.001f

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
        animation.paint(cx.scene, animation.frameAt(millis, loops), bounds.x, bounds.y, bounds.width, bounds.height)
        if (playing && !animation.isOver(millis, loops)) {
            if (cx.outOfSight(bounds)) {
                cx.paintAgainWithTheNextFrame()
            } else {
                // The file's next whole frame: an animation made at 30 frames a second is shown at 30.
                val perFrame = 1000f / animation.frameRate
                val next = ((floor(millis / perFrame) + 1f) * perFrame).toLong()
                cx.requestFrameAfter(max(1L, next - millis))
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
internal class LottieProp(private val fixed: FloatArray, private val keys: Array<LottieKey>?) {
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
            val x1 = x0 + out[0]; val y1 = y0 + out[1]
            val x3 = to[0]; val y3 = to[1]
            val x2 = x3 + into[0]; val y2 = y3 + into.getOrElse(1) { 0f }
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

/** A path's points as Lottie keeps them: [vertices], and handles relative to them. */
internal class LottieShapeData(val vertices: FloatArray, val inTangents: FloatArray, val outTangents: FloatArray, val closed: Boolean)

/** A path property, fixed or moving by keyframes whose values are [LottieShapeData]. */
internal class LottieShapeProp(private val fixed: LottieShapeData?, private val keys: Array<LottieKey>?, private val closed: Boolean) {
    fun at(frame: Float): LottieShapeData? {
        val keys = keys ?: return fixed
        // A path's keyframes hold its numbers flat: vertices, in handles, out handles.
        val values = LottieProp(FloatArray(0), keys).at(frame)
        if (values.isEmpty()) return null
        val n = values.size / 6
        return LottieShapeData(values.copyOfRange(0, 2 * n), values.copyOfRange(2 * n, 4 * n), values.copyOfRange(4 * n, 6 * n), closed)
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
    fun matrix(frame: Float): Matrix2D {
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

/** A fill or a stroke ([width] not `null`); a gradient comes as its middle colour. */
internal class LottiePaint(val color: LottieProp, val opacity: LottieProp, val width: LottieProp?, val gradientStops: Int) : LottieItem()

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
    val hidden: Boolean,
)

internal class LottieComp(val width: Int, val height: Int, val inPoint: Float, val outPoint: Float, val frameRate: Float) {
    var layers: List<LottieLayer> = emptyList()
    val byIndex = HashMap<Int, LottieLayer>()
}

// ---------------------------------------------------------------------------------------------
// Reading
// ---------------------------------------------------------------------------------------------

private class LottieReader(private val json: String) {
    private val assets = HashMap<String, Map<String, Any?>>()
    private val comps = HashMap<String, LottieComp>()
    private val reading = HashSet<String>()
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
            hidden = map["hd"] == true,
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
            "fl" -> LottiePaint(prop(map["c"]), prop(map["o"], 100f), null, 0)
            "st" -> LottiePaint(prop(map["c"]), prop(map["o"], 100f), prop(map["w"], 1f), 0)
            "gf", "gs" -> {
                val g = map["g"] as? Map<*, *> ?: return null
                val stops = int(g["p"]) ?: return null
                LottiePaint(prop(g["k"]), prop(map["o"], 100f), if (map["ty"] == "gs") prop(map["w"], 1f) else null, stops)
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
            val keys = list.mapNotNull { key(it as? Map<*, *> ?: return@mapNotNull null) { v -> floats(v) } }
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
                data?.let { it.vertices + it.inTangents + it.outTangents }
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
        const val SHAPE = 4
        const val PRECOMP = 0
    }
}

// ---------------------------------------------------------------------------------------------
// Drawing
// ---------------------------------------------------------------------------------------------

private const val SOLID = 1

/**
 * A run of cubic curves in the box's pixels: a start point, then three points per curve
 * (two handles and the end). Shapes are worked out in these, so trim paths cut them where
 * they are drawn.
 */
private class Contour(val points: FloatArray, val closed: Boolean) {
    val curves: Int get() = (points.size - 2) / 6
}

/** The contours of one shape; a trim further down replaces them, for every paint that holds them. */
private class Geometry(var contours: List<Contour>)

/** A fill or a stroke of what the geometries above it hold, or a group's own paints. */
private class Paint(val geometries: List<Geometry>, val color: Color, val strokeWidth: Float)

private class LottiePainter(private val scene: Scene) {
    fun comp(comp: LottieComp, frame: Float, matrix: Matrix2D) {
        // The first layer is on top: drawn last.
        for (i in comp.layers.indices.reversed()) {
            val layer = comp.layers[i]
            if (layer.hidden || layer.isMatte) continue
            if (frame < layer.inPoint || frame >= layer.outPoint) continue
            layer(comp, layer, frame, matrix)
        }
    }

    private fun layer(comp: LottieComp, layer: LottieLayer, frame: Float, base: Matrix2D) {
        val time = (frame - layer.startTime) / layer.stretch
        val opacity = layer.transform.opacity(time)
        if (opacity <= 0f) return
        val matrix = base.times(layerMatrix(comp, layer, frame, 0))
        val layered = opacity < 1f
        if (layered) scene.pushLayer(opacity)
        when (layer.type) {
            4 -> {
                val paints = ArrayList<Paint>()
                items(layer.shapes, layer.shapes.size, time, matrix, 1f, ArrayList(), paints)
                for (p in paints.indices.reversed()) draw(paints[p])
            }
            SOLID -> {
                if (layer.solidColor.alpha > 0) {
                    val w = layer.solidWidth
                    val h = layer.solidHeight
                    val rect = floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
                    draw(Paint(listOf(Geometry(listOf(polygon(rect, matrix)))), layer.solidColor, 0f))
                }
            }
            0 -> layer.comp?.let { inner ->
                val innerFrame = layer.timeRemap?.let { it.at(time)[0] * inner.frameRate } ?: time
                val clip = layer.compWidth > 0f && layer.compHeight > 0f && matrix.upright
                if (clip) {
                    val x0 = matrix.x(0f, 0f)
                    val y0 = matrix.y(0f, 0f)
                    val x1 = matrix.x(layer.compWidth, layer.compHeight)
                    val y1 = matrix.y(layer.compWidth, layer.compHeight)
                    scene.pushClip(Rect(min(x0, x1), min(y0, y1), abs(x1 - x0), abs(y1 - y0)))
                }
                comp(inner, innerFrame, matrix)
                if (clip) scene.popClip()
            }
        }
        if (layered) scene.popLayer()
    }

    /** The layer's own transform after its parents', at [frame] of the composition. */
    private fun layerMatrix(comp: LottieComp, layer: LottieLayer, frame: Float, depth: Int): Matrix2D {
        val own = layer.transform.matrix((frame - layer.startTime) / layer.stretch)
        if (layer.parent < 0 || depth > 32) return own
        val parent = comp.byIndex[layer.parent] ?: return own
        return layerMatrix(comp, parent, frame, depth + 1).times(own)
    }

    /**
     * Works out the first [count] of [items], top first as the file lists them: shapes go to
     * [geometries], fills and strokes to [paints] with the geometries above them. A trim cuts
     * what is above it, also inside groups; a repeater copies all that is above it.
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
            when (val item = items[i]) {
                is LottieGroup -> {
                    var inner = matrix
                    var innerOpacity = opacity
                    item.transform?.let {
                        inner = matrix.times(it.matrix(time))
                        innerOpacity *= it.opacity(time)
                    }
                    // A group's paints take only its own shapes; its shapes go on to the paints below it.
                    val own = ArrayList<Geometry>()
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
                    val color = paintColor(item, time, alpha)
                    if (color.alpha == 0) continue
                    val width = item.width?.let { it.at(time)[0] * matrix.lengthScale } ?: 0f
                    if (item.width != null && width <= 0f) continue
                    // What is above it in this group and in the groups around it.
                    paints.add(Paint(ArrayList(geometries), color, width))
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
        if (paint.gradientStops <= 0) {
            val big = values.take(3).any { it > 1f }
            val k = if (big) 1f / 255f else 1f
            return color(
                values.getOrElse(0) { 0f } * k,
                values.getOrElse(1) { 0f } * k,
                values.getOrElse(2) { 0f } * k,
                alpha * values.getOrElse(3) { 1f }.coerceIn(0f, 1f),
            )
        }
        // A gradient: its colour stops (offset, red, green, blue), then perhaps opacity stops
        // (offset, alpha); the colour halfway.
        val stops = paint.gradientStops
        val rgb = FloatArray(3)
        stopAt(values, 0, stops, 4, 0.5f) { at, share, next ->
            for (c in 0 until 3) rgb[c] = values[at + 1 + c] + ((if (next >= 0) values[next + 1 + c] else values[at + 1 + c]) - values[at + 1 + c]) * share
        }
        var a = 1f
        val alphaStops = (values.size - stops * 4) / 2
        if (alphaStops > 0) {
            stopAt(values, stops * 4, alphaStops, 2, 0.5f) { at, share, next ->
                a = values[at + 1] + ((if (next >= 0) values[next + 1] else values[at + 1]) - values[at + 1]) * share
            }
        }
        return color(rgb[0], rgb[1], rgb[2], alpha * a)
    }

    private fun color(r: Float, g: Float, b: Float, a: Float): Color {
        fun byte(v: Float) = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return Color((byte(a) shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b))
    }

    private inline fun stopAt(values: FloatArray, from: Int, count: Int, width: Int, offset: Float, use: (Int, Float, Int) -> Unit) {
        if (count <= 0 || from + width > values.size) return
        var k = 0
        while (k < count - 1 && from + (k + 1) * width < values.size && values[from + (k + 1) * width] < offset) k++
        val at = from + k * width
        val next = from + (k + 1) * width
        if (k == count - 1 || next + width > values.size) {
            use(at, 0f, -1)
            return
        }
        val span = values[next] - values[at]
        use(at, if (span > 0f) ((offset - values[at]) / span).coerceIn(0f, 1f) else 0f, next)
    }

    private fun draw(paint: Paint) {
        val path = Path()
        for (geometry in paint.geometries) {
            for (contour in geometry.contours) {
                val p = contour.points
                if (contour.curves == 0 && !contour.closed) continue
                path.moveTo(p[0], p[1])
                var at = 2
                while (at + 5 < p.size) {
                    path.cubicTo(p[at], p[at + 1], p[at + 2], p[at + 3], p[at + 4], p[at + 5])
                    at += 6
                }
                if (contour.closed) path.close()
            }
        }
        if (path.verbCount == 0) return
        if (paint.strokeWidth > 0f) {
            scene.vector(path, 0f, 0f, 1f, 1f, null, paint.color, paint.strokeWidth)
        } else {
            scene.vector(path, 0f, 0f, 1f, 1f, paint.color, null, 0f)
        }
    }

    // ------------------------------------------------------------------ shapes as contours

    private fun pathContour(data: LottieShapeData, reversed: Boolean, m: Matrix2D): Contour {
        val v = data.vertices
        val ti = data.inTangents
        val to = data.outTangents
        val n = v.size / 2
        if (n == 0) return Contour(FloatArray(2), false)
        val segments = if (data.closed) n else n - 1
        val out = FloatArray(2 + 6 * segments)
        out[0] = m.x(v[0], v[1]); out[1] = m.y(v[0], v[1])
        for (s in 0 until segments) {
            val from = s
            val to2 = (s + 1) % n
            val c1x = v[2 * from] + to[2 * from]
            val c1y = v[2 * from + 1] + to[2 * from + 1]
            val c2x = v[2 * to2] + ti[2 * to2]
            val c2y = v[2 * to2 + 1] + ti[2 * to2 + 1]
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
        val curves = contour.curves
        if (curves == 0 || to <= from) return null
        val lengths = FloatArray(curves)
        var total = 0f
        for (c in 0 until curves) {
            lengths[c] = curveLength(contour.points, 2 + 6 * c)
            total += lengths[c]
        }
        if (total <= 0f) return null
        val a = from * total
        val b = to * total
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
