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
 *
 * Between them, too, much can stand still: a carriage before a town that goes by and behind
 * the grass in front of it. A long run of triangles that no moving one came into for two
 * frames lies apart as well, in the order of drawing: [front], [moving] piece 0, still piece 0,
 * moving piece 1, and so on, [back].
 */
internal class TriangleRow(private val withDepths: Boolean) {
    val front = StillTriangles(withDepths)
    val back = StillTriangles(withDepths)

    private val written = ArrayList<MovingTriangles>().apply { add(MovingTriangles(withDepths)) }
    private val between = ArrayList<StillTriangles>()

    /** How many still pieces lie between [front] and [back]; there is one moving piece more. */
    var parts = 0
        private set

    // The long runs of the last frame and of this one, as where they begin and end among what
    // stands still, and which edition of that it was.
    private var ran = IntArray(2 * MOST)
    private var ranCount = 0
    private var runs = IntArray(2 * MOST)
    private var runCount = 0
    private var ranSource = 0

    val isEmpty: Boolean
        get() {
            if (front.count + back.count > 0) return false
            for (i in 0..parts) if (written[i].count > 0 || (i < parts && between[i].count > 0)) return false
            return true
        }

    // Another number for each frame written into the arrays.
    private var edition = 0

    /** Moving piece [index], from 0 to [parts]. */
    fun moving(index: Int): MovingTriangles = written[index]

    /** Still piece [index] between [front] and [back], drawn after the moving one of that number. */
    fun still(index: Int): StillTriangles = between[index]

    /** Begins a frame that is written anew, into the moving piece it returns. */
    fun begin(): MovingTriangles {
        edition++
        parts = 0
        val swap = ran; ran = runs; runs = swap
        ranCount = runCount
        runCount = 0
        return written[0].also { it.count = 0 }
    }

    /**
     * Whether the triangles [from] until [to] of [source], which nothing that moves comes into,
     * are to lie apart: so many that it is worth it, and such a run in the last frame too. One
     * whose ends move with every frame would have to be filled each time.
     */
    fun liesApart(from: Int, to: Int, source: Int): Boolean {
        if (to - from < StillTriangles.LEAST || runCount == MOST) return false
        if (source != ranSource) { ranCount = 0; ranSource = source }
        runs[2 * runCount] = from
        runs[2 * runCount + 1] = to
        runCount++
        for (i in 0 until ranCount) if (ran[2 * i] == from && ran[2 * i + 1] == to) return true
        return false
    }

    /** Ends the moving piece; what [StillTriangles.take] is given comes next, then the moving piece [moving] of [parts]. */
    fun part(): StillTriangles {
        if (between.size == parts) { between.add(StillTriangles(withDepths)); written.add(MovingTriangles(withDepths)) }
        val still = between[parts++]
        written[parts].count = 0
        return still
    }

    /**
     * Gives [scene] the triangles, at ([x], [y]) on a canvas [width] by [height] large.
     * [relit] says that they are lit in another way than their arrays tell.
     */
    fun emit(scene: Scene, x: Float, y: Float, width: Float, height: Float, pictured: Boolean, relit: Boolean) {
        if (relit) edition++
        front.emit(scene, x, y, width, height)
        for (i in 0..parts) {
            // Numbered although they are written anew: in a page that scrolls the window draws
            // them several times before the scene moves on.
            written[i].emit(scene, x, y, width, height, pictured, edition)
            if (i < parts) between[i].emit(scene, x, y, width, height)
        }
        back.emit(scene, x, y, width, height)
    }

    private companion object {
        // How many runs of a frame are looked at: each is an operation of its own.
        const val MOST = 4
    }
}

/** Triangles of a [TriangleRow] that are written anew in each frame in which something moves. */
internal class MovingTriangles(withDepths: Boolean) {
    var xy = FloatArray(0)
        private set
    var colors = IntArray(0)
        private set
    var depths: FloatArray? = if (withDepths) FloatArray(0) else null
        private set

    /** The pictures on [xy]'s triangles, once a scene has any; what has no depths has none either. */
    val pictures: TrianglePictures? = if (withDepths) TrianglePictures(0) else null

    /** How many triangles are written in [xy] and its siblings. */
    var count = 0

    /** Makes the arrays large enough for [more] triangles after the [count] that are there. */
    fun room(more: Int, pictured: Boolean, finished: Boolean) {
        val needed = count + more
        if (xy.size < needed * 6) {
            val room = max(max(needed, 256), xy.size / 3)
            xy = xy.copyOf(room * 6)
            colors = colors.copyOf(room * 3)
            depths = depths?.copyOf(room * 3)
        }
        if (pictured && pictures != null) {
            pictures.ensure(needed, keep = count > 0, finished)
            pictures.edition++
        }
    }

    fun emit(scene: Scene, x: Float, y: Float, width: Float, height: Float, pictured: Boolean, edition: Int) {
        if (count > 0) scene.trianglesWithin(xy, colors, count, x, y, 0f, 0f, width, height, depths, if (pictured) pictures else null, edition)
    }
}

/** A piece of a [TriangleRow], one of its ends or between them, that stays the same from frame to frame. */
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
