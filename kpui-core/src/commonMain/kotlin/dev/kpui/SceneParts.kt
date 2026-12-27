package dev.kpui

import kotlin.math.max
import kotlin.math.min

/**
 * Finds what stays the same in a window's scene while something in the middle of it moves, for a
 * renderer that can keep a picture of that: the operations before the ones that change from
 * frame to frame, the [front], and those after them, the [back].
 *
 * A canvas that moves by itself (the weather's sky, an island in 3D, a spinner) makes a new
 * scene of the whole page in each of its frames, and all but a stretch of it is what the frame
 * before had. A renderer that draws all of it again spends most of such a frame on what did not
 * change. With this one it keeps the front and the back as pictures and draws, of each frame,
 * only the operations between them.
 *
 * It compares scenes rather than being told by the views what changed, so it needs nothing from
 * them, and what it takes for unchanged is unchanged whatever painted it.
 *
 * Every frame: [update] with the scene, then [replayFront], [replayMiddle] and [replayBack] draw
 * together what the scene does, each with its clips opened and closed again, so that the first
 * and the last can be drawn into something of their own. While [frontEdition] stays what it was,
 * the front would draw the same as before; so for the back.
 *
 * In a page that scrolls nothing stays where it is, but most of it is what it was, only further
 * up. Those stretches of the middle are its [ScenePiece]s, for a renderer that can record
 * operations and draw them again elsewhere for less than going through them.
 */
internal open class SceneParts {
    /** How many operations at the start of the scene are the front: 0 while there is none worth keeping. */
    var front = 0
        private set

    /** How many operations at the end of the scene are the back: 0 while there is none worth keeping. */
    var back = 0
        private set

    /** Changes whenever the front draws something else than before. */
    var frontEdition = 0
        private set

    /** Changes whenever the back draws something else than before. */
    var backEdition = 0
        private set

    // The scene of the frame before, and what its paths and pictures said of their own changes.
    private var last = Scene()
    private var revisions = NO_INTS

    // How many operations stayed the same at either end in all of the last `window` frames.
    // Once those are `patience` it is what is kept, and after WINDOW more it is looked at
    // whether it has become more.
    private var windowFront = 0
    private var windowBack = 0
    private var window = 0
    private var patience = STEADY_FRAMES
    private var sinceMoved = 2 * WINDOW
    private var lastNanos = 0L

    /** Stretches of the middle that are what they were in the frame before, but for their place. */
    private val pieces = ScenePieces(this)

    // The parts of this frame: where the front ends and the back begins, in operations and in
    // the scene's arrays, and the clips open there (eight floats each).
    private val frontCut = Cut()
    private val backCut = Cut()
    private val backBefore = Cut()

    /**
     * What an object of the scene says of changes to it that leave it the same object, as a
     * number that changes with it. A renderer adds what its platform's pictures can say.
     */
    protected open fun revisionOf(content: Any): Int = if (content is Path) content.revision else 0

    /** Whether an operation of this [kind] may draw something else although it is the same. */
    protected open fun restless(kind: Int): Boolean = false

    /**
     * Compares [scene], the frame at [timeNanos], with the one before and settles this frame's
     * parts. The scene must stay as it is until the parts are drawn.
     */
    fun update(scene: Scene, timeNanos: Long) {
        // Frames far apart (a blinking caret, a clock) cost little enough as they are, and
        // pictures of a whole window are kept only while that saves something.
        val animating = timeNanos - lastNanos in 0..LONGEST_PAUSE_NANOS && last.size > 0
        lastNanos = timeNanos
        if (!animating) {
            settle(scene, 0, 0)
            startOver()
            pieces.clear()
            keep(scene)
            return
        }
        val sameFront = sameAtStart(scene)
        if (sameFront == scene.size && scene.size == last.size) {
            // The same scene once more: whatever held for the last one holds for it.
            settle(scene, front, back)
            return
        }
        val sameBack = sameAtEnd(scene, min(scene.size, last.size) - sameFront)
        pieces.compare(scene, last, sameFront, sameBack)
        keep(scene)

        sinceMoved++
        if (sameFront < front || sameBack < back) {
            // Something in the parts changed too. If that was once (a clock went on), what the
            // next frames have in common is kept as soon as at first; the more often it
            // happens, the longer they are looked at before.
            patience = if (sinceMoved > 2 * WINDOW) STEADY_FRAMES else min(patience * 2, WINDOW)
            sinceMoved = 0
            window = 0
            settle(scene, if (sameFront < front) 0 else front, if (sameBack < back) 0 else back)
            return
        }
        windowFront = if (window == 0) sameFront else min(windowFront, sameFront)
        windowBack = if (window == 0) sameBack else min(windowBack, sameBack)
        if (++window < if (front > 0 && back > 0) WINDOW else patience) {
            settle(scene, front, back)
        } else {
            window = 0
            settle(scene, grown(front, windowFront), grown(back, windowBack))
        }
    }

    /** What a part of [now] operations becomes that could have [possible]: not made anew for a few more. */
    private fun grown(now: Int, possible: Int): Int = if (now == 0 || possible - now >= WORTH) possible else now

    /** Forgets everything, so that nothing is kept alive; the next frame starts anew. */
    fun clear() {
        last.clear()
        pieces.clear()
        startOver()
        if (front > 0) { front = 0; frontEdition++ }
        if (back > 0) { back = 0; backEdition++ }
    }

    private fun startOver() {
        window = 0
        patience = STEADY_FRAMES
        sinceMoved = 2 * WINDOW
    }

    /** Draws the front, if there is one. */
    fun replayFront(scene: Scene, visitor: SceneVisitor) {
        if (front == 0) return
        scene.replay(visitor, 0, frontCut.op, 0, 0, 0)
        for (i in 0 until frontCut.clips) visitor.popClip()
    }

    /**
     * Draws what is between the front and the back: all of the scene when there is neither. With
     * [drawer] given, that one draws the middle's pieces.
     */
    fun replayMiddle(scene: Scene, visitor: SceneVisitor, drawer: PieceDrawer? = null) {
        frontCut.openClips(visitor)
        if (drawer == null) {
            scene.replay(visitor, frontCut.op, backCut.op, frontCut.float, frontCut.int, frontCut.obj)
        } else {
            pieces.replay(scene, visitor, drawer, frontCut.op, frontCut.float, frontCut.int, frontCut.obj, backCut.op)
        }
        for (i in 0 until backCut.clips) visitor.popClip()
    }

    /** Draws the back, if there is one. */
    fun replayBack(scene: Scene, visitor: SceneVisitor) {
        if (back == 0) return
        backCut.openClips(visitor)
        scene.replay(visitor, backCut.op, scene.size, backCut.float, backCut.int, backCut.obj)
    }

    /**
     * Makes the first [frontOps] and the last [backOps] operations of [scene] its parts, as far
     * as they can be cut off there and are worth it.
     */
    private fun settle(scene: Scene, frontOps: Int, backOps: Int) {
        val oldFront = front
        val oldBack = back
        frontCut.reset()
        if (frontOps > 0) frontCut.walk(scene, frontOps, before = true)
        if (frontCut.weight < WORTH) frontCut.reset()
        front = frontCut.op
        if (front != oldFront) frontEdition++

        // The back draws within the clips opened before it, so it is the same only while they
        // are: they lie in the middle, or in a front that changed.
        backBefore.take(backCut)
        backCut.start(frontCut)
        val end = scene.size
        if (backOps > 0) backCut.walk(scene, max(frontCut.op, end - backOps), before = false)
        val worth = backOps > 0 && backCut.op < end && weigh(scene, backCut.op, end) >= WORTH
        if (!worth) backCut.walk(scene, end, before = false)
        back = end - backCut.op
        if (back != oldBack || (back > 0 && !backCut.sameClips(backBefore))) backEdition++
    }

    private fun keep(scene: Scene) {
        last.assign(scene, 0, 0, 0, 0)
        val count = last.objectCount
        if (revisions.size < count) revisions = IntArray(max(count, revisions.size * 2))
        for (i in 0 until count) {
            val content = last.objects[i]
            revisions[i] = if (content == null) 0 else revisionOf(content)
        }
    }

    /** How many operations [scene] starts with that the last one did too. */
    private fun sameAtStart(scene: Scene): Int {
        val most = min(scene.size, last.size)
        var at = 0
        var int = 0
        var obj = 0
        for (i in 0 until most) {
            val kind = scene.kinds[i].toInt()
            if (kind != last.kinds[i].toInt() || !same(scene, kind, at, int, obj, at, int, obj)) return i
            at += Scene.FLOATS[kind]
            int += Scene.INTS[kind]
            obj += Scene.OBJECTS[kind]
        }
        return most
    }

    /** How many operations, [most] at most, [scene] ends with that the last one did too. */
    private fun sameAtEnd(scene: Scene, most: Int): Int {
        var at = scene.floatCount
        var int = scene.intCount
        var obj = scene.objectCount
        var lastAt = last.floatCount
        var lastInt = last.intCount
        var lastObj = last.objectCount
        for (i in 0 until most) {
            val kind = scene.kinds[scene.size - 1 - i].toInt()
            if (kind != last.kinds[last.size - 1 - i].toInt()) return i
            at -= Scene.FLOATS[kind]; lastAt -= Scene.FLOATS[kind]
            int -= Scene.INTS[kind]; lastInt -= Scene.INTS[kind]
            obj -= Scene.OBJECTS[kind]; lastObj -= Scene.OBJECTS[kind]
            if (!same(scene, kind, at, int, obj, lastAt, lastInt, lastObj)) return i
        }
        return most
    }

    private fun same(scene: Scene, kind: Int, at: Int, int: Int, obj: Int, lastAt: Int, lastInt: Int, lastObj: Int): Boolean {
        for (k in 0 until Scene.FLOATS[kind]) if (scene.floats[at + k] != last.floats[lastAt + k]) return false
        return sameButNumbers(scene, kind, int, obj, lastInt, lastObj)
    }

    /** Whether an operation of [scene] is the one of the frame before in all but its `floats`. */
    internal fun sameButNumbers(scene: Scene, kind: Int, int: Int, obj: Int, lastInt: Int, lastObj: Int): Boolean {
        if (restless(kind)) return false
        // The arrays of a mesh are filled again in place, unless an edition says otherwise.
        if (kind == Scene.TRIANGLES && scene.ints[int + 1] == 0) return false
        for (k in 0 until Scene.INTS[kind]) if (scene.ints[int + k] != last.ints[lastInt + k]) return false
        for (k in 0 until Scene.OBJECTS[kind]) {
            val now = scene.objects[obj + k]
            val then = last.objects[lastObj + k]
            if (now === then) {
                if (now != null && revisionOf(now) != revisions[lastObj + k]) return false
            } else if (kind != Scene.QUAD && kind != Scene.SHADOW && kind != Scene.PICTURE || now != then) {
                // Fills, shadows and a picture's colour filter are values, often made anew by a view
                // that paints again.
                // A text, a path or a picture made anew is taken for another.
                return false
            }
        }
        return true
    }

    private fun weigh(scene: Scene, from: Int, to: Int): Int {
        var weight = 0
        for (i in from until to) {
            weight += WEIGHTS[scene.kinds[i].toInt()]
            if (weight >= WORTH) return weight
        }
        return weight
    }

    /**
     * A place between two operations of a scene where it can be cut: outside of any layer, as a
     * layer is drawn as one. The clips open there are closed for what is before the cut and
     * opened again for what is after it.
     */
    private class Cut {
        var op = 0
        var float = 0
        var int = 0
        var obj = 0
        var clips = 0
        var weight = 0
        private var stack = FloatArray(8 * 8)

        fun reset() {
            op = 0; float = 0; int = 0; obj = 0; clips = 0; weight = 0
        }

        fun take(other: Cut) {
            start(other)
            weight = other.weight
        }

        fun start(other: Cut) {
            op = other.op; float = other.float; int = other.int; obj = other.obj
            clips = other.clips
            weight = 0
            if (stack.size < other.clips * 8) stack = FloatArray(other.stack.size)
            other.stack.copyInto(stack, 0, 0, clips * 8)
        }

        fun sameClips(other: Cut): Boolean {
            if (clips != other.clips) return false
            for (i in 0 until clips * 8) if (stack[i] != other.stack[i]) return false
            return true
        }

        fun openClips(visitor: SceneVisitor) {
            val s = stack
            for (i in 0 until clips) {
                val at = i * 8
                visitor.pushClip(s[at], s[at + 1], s[at + 2], s[at + 3], s[at + 4], s[at + 5], s[at + 6], s[at + 7])
            }
        }

        /**
         * Goes on from where the cut is, outside of any layer, to operation [target]. When that
         * is within a layer it stops [before] the layer, or goes on until after it.
         */
        fun walk(scene: Scene, target: Int, before: Boolean) {
            var layers = 0
            var at = float
            var ints = int
            var objects = obj
            var total = weight
            var i = op
            while (i < scene.size && (i < target || (layers > 0 && !before))) {
                val kind = scene.kinds[i].toInt()
                when (kind) {
                    Scene.PUSH_LAYER -> {
                        if (layers++ == 0) { op = i; float = at; int = ints; obj = objects; weight = total }
                    }
                    Scene.POP_LAYER -> layers--
                    // Clips within a layer are closed within it, so only those outside count.
                    Scene.PUSH_CLIP -> if (layers == 0) {
                        if (clips * 8 + 8 > stack.size) stack = stack.copyOf(stack.size * 2)
                        scene.floats.copyInto(stack, clips * 8, at, at + 8)
                        clips++
                    }
                    Scene.POP_CLIP -> if (layers == 0) clips--
                }
                total += WEIGHTS[kind]
                at += Scene.FLOATS[kind]
                ints += Scene.INTS[kind]
                objects += Scene.OBJECTS[kind]
                i++
            }
            if (layers == 0) { op = i; float = at; int = ints; obj = objects; weight = total }
        }
    }

    internal companion object {
        private val NO_INTS = IntArray(0)

        /**
         * What a part must weigh to be worth a picture of its own, which has to be laid over the
         * window in every frame: some ten lines of text, or half as many blurred.
         */
        private const val WORTH = 24

        // How many frames in a row something must have stood still before it is kept at first, how many
        // it takes to notice that more of the scene does, and the longest time between two
        // frames that are taken for an animation: the slowest that still looks like one.
        private const val STEADY_FRAMES = 3
        private const val WINDOW = 48
        private const val LONGEST_PAUSE_NANOS = 150_000_000L

        // Roughly what each kind of operation costs to draw, by Scene's numbers for them.
        val WEIGHTS = IntArray(Scene.FLOATS.size).also {
            it[Scene.QUAD] = 1
            it[Scene.SHADOW] = 4
            it[Scene.TEXT] = 3
            it[Scene.PICTURE] = 2
            it[Scene.VECTOR] = 3
            it[Scene.PUSH_CLIP] = 1
            it[Scene.PUSH_LAYER] = 4
            it[Scene.GLYPHS] = 2
            it[Scene.GLYPH_SHADOW] = 4
            it[Scene.LINE] = 1
            it[Scene.CIRCLE] = 1
            it[Scene.PATH] = 4
        }
    }
}
