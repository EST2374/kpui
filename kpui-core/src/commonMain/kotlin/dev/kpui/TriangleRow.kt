package dev.kpui

import kotlin.math.max
import kotlin.math.min

/**
 * Triangles of a 3D scene that are drawn one after the other, as a [Scene] gets them: the
 * ground, the shadows on it, or all that stands above them. The [Scene3DScope] that fills it
 * keeps it as long as itself, as [Scene.triangles] asks for.
 *
 * Mostly something small moves through a scene that stands still. What is drawn before the
 * first triangle that moves is then the same in every frame, and so is what is drawn after the
 * last one. These lie apart, in [front] and [back], and are left as they are, while what is
 * between them is written anew each time.
 */
internal class TriangleRow(private val withDepths: Boolean) {
    var xy = FloatArray(0)
        private set
    var colors = IntArray(0)
        private set
    var depths: FloatArray? = if (withDepths) FloatArray(0) else null
        private set

    /** The pictures on [xy]'s triangles, once a scene has any; what has no depths has none either. */
    val pictures: TrianglePictures? = if (withDepths) TrianglePictures(0) else null

    /** How many triangles are written in [xy] and its siblings, without those of [front] and [back]. */
    var count = 0

    val front = StillTriangles(withDepths)
    val back = StillTriangles(withDepths)

    val isEmpty: Boolean get() = count + front.count + back.count == 0

    // Another number for each frame written into the arrays.
    private var edition = 0

    /** Makes the arrays large enough for [count] triangles that are to be written now. */
    fun room(count: Int, pictured: Boolean, finished: Boolean) {
        edition++
        if (xy.size < count * 6) {
            val room = max(max(count, 256), xy.size / 3)
            xy = FloatArray(room * 6)
            colors = IntArray(room * 3)
            if (withDepths) depths = FloatArray(room * 3)
        }
        if (pictured && pictures != null) {
            pictures.ensure(count, keep = false, finished)
            pictures.edition++
        }
    }

    /**
     * Gives [scene] the triangles, at ([x], [y]) on a canvas [width] by [height] large.
     * [again] says that the last frame got the same ones.
     */
    fun emit(scene: Scene, x: Float, y: Float, width: Float, height: Float, pictured: Boolean, again: Boolean) {
        front.emit(scene, x, y, width, height)
        if (count > 0) {
            // Numbered only once they are drawn again: a renderer that keeps something of what
            // has a number would do so in vain for what is new in every frame.
            scene.trianglesWithin(
                xy, colors, count, x, y, 0f, 0f, width, height, depths, if (pictured) pictures else null, if (again) edition else 0,
            )
        }
        back.emit(scene, x, y, width, height)
    }
}

/** One end of a [TriangleRow] that stays the same from frame to frame. */
internal class StillTriangles(private val withDepths: Boolean) {
    private var xy = FloatArray(0)
    private var colors = IntArray(0)
    private var depths: FloatArray? = if (withDepths) FloatArray(0) else null

    /** How many triangles it has. */
    var count = 0
        private set

    // Another number whenever the arrays were filled, and what they were filled from.
    private var edition = 0
    private var source = 0
    private var from = 0

    // The box around them on the canvas.
    var left = 0f
        private set
    var top = 0f
        private set
    var right = 0f
        private set
    var bottom = 0f
        private set

    // How many triangles this end has, and the fewest it could have had since that was last
    // looked at, over how many frames.
    private var length = 0
    private var fewest = Int.MAX_VALUE
    private var frames = 0

    /** Has none any more. */
    fun clear() {
        count = 0
        length = 0
        fewest = Int.MAX_VALUE
        frames = 0
    }

    /**
     * How many triangles this end is to have in a frame in which it could have [possible].
     *
     * That number changes with every step of what moves, and each change means to fill the
     * arrays again. So the end is as long as it could be in all of the last frames: it gives
     * way at once where something comes closer, with a little to spare for the next step, and
     * takes back what stayed free only after a while. An end too short to be worth it has none.
     */
    fun lengthOf(possible: Int): Int {
        if (possible < length || length == 0) {
            length = if (length == 0) possible else possible - possible / 8
            fewest = possible
            frames = 0
        } else {
            fewest = min(fewest, possible)
            if (++frames == PATIENCE) {
                if (fewest - length >= LEAST) length = fewest
                fewest = Int.MAX_VALUE
                frames = 0
            }
        }
        if (length < LEAST) length = 0
        return length
    }

    /**
     * Takes the triangles [from] until [to] out of [xy], [colors] and [depths], unless they are
     * what it has: [source] is another number whenever other triangles lie there.
     */
    fun take(xy: FloatArray, colors: IntArray, depths: FloatArray, from: Int, to: Int, source: Int) {
        val count = to - from
        if (count == 0 || (count == this.count && from == this.from && source == this.source)) {
            this.count = count
            return
        }
        this.count = count
        this.from = from
        this.source = source
        edition++
        if (this.xy.size < count * 6) {
            this.xy = FloatArray(count * 6)
            this.colors = IntArray(count * 3)
            if (withDepths) this.depths = FloatArray(count * 3)
        }
        xy.copyInto(this.xy, 0, from * 6, to * 6)
        colors.copyInto(this.colors, 0, from * 3, to * 3)
        this.depths?.let { depths.copyInto(it, 0, from * 3, to * 3) }
        left = Float.POSITIVE_INFINITY
        top = Float.POSITIVE_INFINITY
        right = Float.NEGATIVE_INFINITY
        bottom = Float.NEGATIVE_INFINITY
        for (i in 0 until count * 3) {
            val px = this.xy[i * 2]
            val py = this.xy[i * 2 + 1]
            if (px < left) left = px
            if (px > right) right = px
            if (py < top) top = py
            if (py > bottom) bottom = py
        }
    }

    fun emit(scene: Scene, x: Float, y: Float, width: Float, height: Float) {
        if (count > 0) scene.trianglesWithin(xy, colors, count, x, y, 0f, 0f, width, height, depths, null, edition)
    }

    internal companion object {
        // From how many triangles on an operation of their own costs less than writing them.
        const val LEAST = 256

        // After how many frames an end takes back what stayed free: a few seconds, in which
        // most things that move to and fro have been everywhere they get to.
        const val PATIENCE = 120
    }
}
