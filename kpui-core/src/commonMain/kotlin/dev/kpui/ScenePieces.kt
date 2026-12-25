package dev.kpui

import kotlin.math.abs

/**
 * A stretch of a scene that draws what it did in the frames before, though perhaps elsewhere:
 * the cards of a page that scrolls. A [PieceDrawer] records it when it is [fresh] and draws the
 * record again after that, [movedX] and [movedY] from where it was recorded.
 */
internal class ScenePiece {
    /** What the drawer keeps for the piece. The object is used again for another piece later on. */
    var record: Any? = null

    /** Whether the piece is new, or another than the one recorded last; until it was drawn. */
    var fresh = false

    /** How far the piece is now from where it was when it was [fresh]. */
    var movedX = 0f
    var movedY = 0f

    // The operations it consists of, and where those begin in the scene's arrays.
    internal var from = 0
    internal var to = 0
    internal var float = 0
    internal var int = 0
    internal var obj = 0

    // The first operation in it that has a place, counted from its own first, and that place at first.
    internal var anchor = 0
    internal var startX = 0f
    internal var startY = 0f
    internal var age = 0

    /** Draws the piece's operations where they are now. */
    fun replay(scene: Scene, visitor: SceneVisitor) = scene.replay(visitor, from, to, float, int, obj)
}

/** Draws the [ScenePiece]s of a frame, see [SceneParts.replayMiddle]. */
internal fun interface PieceDrawer {
    fun draw(scene: Scene, piece: ScenePiece)
}

/**
 * Finds the [ScenePiece]s in a window's scene for [SceneParts].
 *
 * It lines the operations of a frame up with those of the one before, from the start and from
 * the end, and looks at how far each has moved. Neighbours that all moved by the same are a
 * piece, if they are worth it and close the clips and layers they open. A piece that was there
 * already stays as it is as long as all of it goes on moving together, so that next to something
 * that changes now and then (a scene that moves 24 times a second in a page scrolled at 120)
 * the pieces soon end where that begins.
 */
internal class ScenePieces(private val parts: SceneParts) {
    private var pieces = ArrayList<ScenePiece>()
    private var before = ArrayList<ScenePiece>()
    private val spare = ArrayList<ScenePiece>()

    // Of each operation looked at: how far it moved (NaN for one that has no place), and
    // where its numbers and objects are in the scene; the latter for the one after them, too.
    private var movedX = FloatArray(0)
    private var movedY = FloatArray(0)
    private var states = ByteArray(0)
    private var floatAt = IntArray(0)
    private var intAt = IntArray(0)
    private var objAt = IntArray(0)

    // The first operation looked at, which those arrays begin with.
    private var first = 0
    private var open = IntArray(16)

    /** Forgets the pieces and what was recorded of them. */
    fun clear() {
        pieces.clear()
        before.clear()
        spare.clear()
    }

    /**
     * Settles the pieces of [scene], of which the first [front] operations and the last [back]
     * are exactly those of [last], the frame before.
     */
    fun compare(scene: Scene, last: Scene, front: Int, back: Int) {
        val swap = before; before = pieces; pieces = swap
        pieces.clear()
        // The end of a clip is the same wherever the clip is, but belongs to what is in it.
        var end = scene.size - back
        while (end < scene.size && (scene.kinds[end].toInt() == Scene.POP_CLIP || scene.kinds[end].toInt() == Scene.POP_LAYER)) end++
        val lastEnd = last.size - (scene.size - end)
        look(scene, last, front, end, lastEnd)

        // In the scene before, what was lined up from the end lay so much further on.
        val shift = scene.size - last.size
        var known = 0
        var at = front
        while (at < end) {
            if (states[at - front] == CHANGED) { at++; continue }
            val from = at
            var x = Float.NaN
            var y = Float.NaN
            while (at < end && states[at - front] == states[from - front]) {
                val mx = movedX[at - front]
                val my = movedY[at - front]
                if (!mx.isNaN()) {
                    if (x.isNaN()) { x = mx; y = my } else if (abs(mx - x) > SLACK || abs(my - y) > SLACK) break
                }
                at++
            }
            // The pieces of the frame before that lie in this stretch as a whole, and what is between them.
            val moved = if (states[from - front] == FROM_END) shift else 0
            var gap = from
            while (known < before.size && before[known].to + moved <= at) {
                val piece = before[known++]
                if (piece.from + moved < gap) { spare.add(piece); continue }
                split(scene, gap, piece.from + moved)
                keep(scene, piece, moved)
                gap = piece.to
            }
            split(scene, gap, at)
        }
        while (known < before.size) spare.add(before[known++])
        before.clear()
        while (spare.size > MOST) spare.removeAt(spare.size - 1)
    }

    /** Compares the operations of [scene] from [from] to [end] with those of [last]. */
    private fun look(scene: Scene, last: Scene, from: Int, end: Int, lastEnd: Int) {
        first = from
        val count = end - from
        if (states.size <= count) {
            val room = maxOf(count + 1, states.size * 2, 256)
            movedX = FloatArray(room); movedY = FloatArray(room); states = ByteArray(room)
            floatAt = IntArray(room); intAt = IntArray(room); objAt = IntArray(room)
        }
        var at = 0; var int = 0; var obj = 0
        for (i in 0 until from) {
            val kind = scene.kinds[i].toInt()
            at += Scene.FLOATS[kind]; int += Scene.INTS[kind]; obj += Scene.OBJECTS[kind]
        }
        // They are the same up to here, so everything lies at the same place in both.
        var lastAt = at; var lastInt = int; var lastObj = obj
        for (i in from until end) {
            val kind = scene.kinds[i].toInt()
            val n = i - from
            floatAt[n] = at; intAt[n] = int; objAt[n] = obj
            states[n] = CHANGED
            at += Scene.FLOATS[kind]; int += Scene.INTS[kind]; obj += Scene.OBJECTS[kind]
        }
        // Where to go on after a piece that is the last of them.
        floatAt[count] = at; intAt[count] = int; objAt[count] = obj
        // From the start, as long as they are of the same kinds: all of them where nothing came or went.
        val sameCount = scene.size == last.size
        var i = from
        while (i < end && i < lastEnd) {
            val n = i - from
            val kind = scene.kinds[i].toInt()
            if (kind != last.kinds[i].toInt()) break
            if (moved(scene, last, n, kind, lastAt, lastInt, lastObj)) states[n] = FROM_START else if (!sameCount) break
            lastAt += Scene.FLOATS[kind]; lastInt += Scene.INTS[kind]; lastObj += Scene.OBJECTS[kind]
            i++
        }
        if (i == end || lastEnd < from) return
        // And from the end, up to there.
        var j = end - 1
        var k = lastEnd - 1
        lastAt = 0; lastInt = 0; lastObj = 0
        for (l in 0 until lastEnd) {
            val kind = last.kinds[l].toInt()
            lastAt += Scene.FLOATS[kind]; lastInt += Scene.INTS[kind]; lastObj += Scene.OBJECTS[kind]
        }
        while (j >= i && k >= i) {
            val kind = scene.kinds[j].toInt()
            if (kind != last.kinds[k].toInt()) break
            lastAt -= Scene.FLOATS[kind]; lastInt -= Scene.INTS[kind]; lastObj -= Scene.OBJECTS[kind]
            if (!moved(scene, last, j - from, kind, lastAt, lastInt, lastObj)) break
            states[j - from] = FROM_END
            j--
            k--
        }
    }

    /** Whether operation [n] of those looked at is the one of [last] at [lastAt] but for its place, and notes how far it moved. */
    private fun moved(scene: Scene, last: Scene, n: Int, kind: Int, lastAt: Int, lastInt: Int, lastObj: Int): Boolean {
        val f = scene.floats
        val g = last.floats
        val at = floatAt[n]
        val count = Scene.FLOATS[kind]
        // Where in its numbers its place is.
        var place = 0
        movedX[n] = Float.NaN
        movedY[n] = Float.NaN
        when (kind) {
            Scene.POP_CLIP, Scene.POP_LAYER -> return true
            Scene.PUSH_LAYER -> {
                for (k in 0 until count) if (k != 2 && k != 3 && f[at + k] != g[lastAt + k]) return false
                // One that only fades has the same origin wherever it is.
                if (f[at + 1] == 1f && f[at + 4] == 0f) return true
                place = 2
            }
            // Their sides are rounded to pixels where they lie, so their sizes differ in the last
            // digits, and with them the corners of what is round all the way.
            Scene.QUAD, Scene.SHADOW, Scene.PICTURE, Scene.PUSH_CLIP, Scene.PLATFORM_VIEW -> {
                for (k in 2 until count) if (abs(f[at + k] - g[lastAt + k]) > SLACK) return false
            }
            // An icon is scaled to such a size.
            Scene.VECTOR -> for (k in 2 until count) if (abs(f[at + k] - g[lastAt + k]) > HAIR) return false
            else -> for (k in 2 until count) if (f[at + k] != g[lastAt + k]) return false
        }
        if (!parts.sameButNumbers(scene, kind, intAt[n], objAt[n], lastInt, lastObj)) return false
        movedX[n] = f[at + place] - g[lastAt + place]
        movedY[n] = f[at + place + 1] - g[lastAt + place + 1]
        return true
    }

    /** Makes pieces of the operations [from] until [to], which moved together, where they close what they open. */
    private fun split(scene: Scene, from: Int, to: Int) {
        if (to - from < FEWEST) return
        var depth = 0
        var start = from
        for (i in from until to) {
            when (scene.kinds[i].toInt()) {
                Scene.PUSH_CLIP, Scene.PUSH_LAYER -> {
                    if (depth == open.size) open = open.copyOf(depth * 2)
                    open[depth++] = i
                }
                Scene.POP_CLIP, Scene.POP_LAYER -> if (depth > 0) depth-- else {
                    // The end of what was opened before.
                    add(scene, start, i)
                    start = i + 1
                }
            }
        }
        // What is still open here ends later on: only what is within it, and before it, is whole.
        for (d in 0 until depth) {
            add(scene, start, open[d])
            start = open[d] + 1
        }
        add(scene, start, to)
    }

    private fun add(scene: Scene, from: Int, to: Int) {
        if (to - from < FEWEST || pieces.size == MOST) return
        var weight = 0
        var anchor = -1
        for (i in from until to) {
            weight += SceneParts.WEIGHTS[scene.kinds[i].toInt()]
            if (anchor < 0 && !movedX[i - first].isNaN()) anchor = i - from
            if (weight >= WORTH && anchor >= 0) break
        }
        if (weight < WORTH || anchor < 0) return
        val piece = if (spare.isEmpty()) ScenePiece() else spare.removeAt(spare.size - 1)
        piece.anchor = anchor
        place(piece, from, to)
        begin(scene, piece)
        pieces.add(piece)
    }

    /** Takes [piece] of the frame before into this one, in which its operations lie [moved] further on. */
    private fun keep(scene: Scene, piece: ScenePiece, moved: Int) {
        place(piece, piece.from + moved, piece.to + moved)
        val at = placeOf(scene, piece)
        piece.movedX = scene.floats[at] - piece.startX
        piece.movedY = scene.floats[at + 1] - piece.startY
        // Each frame may be a hair off the one before; that must not add up to something seen.
        if (++piece.age == OLDEST || piece.fresh) begin(scene, piece)
        pieces.add(piece)
    }

    private fun place(piece: ScenePiece, from: Int, to: Int) {
        piece.from = from
        piece.to = to
        piece.float = floatAt[from - first]
        piece.int = intAt[from - first]
        piece.obj = objAt[from - first]
    }

    private fun begin(scene: Scene, piece: ScenePiece) {
        val at = placeOf(scene, piece)
        piece.fresh = true
        piece.age = 0
        piece.startX = scene.floats[at]
        piece.startY = scene.floats[at + 1]
        piece.movedX = 0f
        piece.movedY = 0f
    }

    /** Where in the scene's numbers the place of the piece's anchor is. */
    private fun placeOf(scene: Scene, piece: ScenePiece): Int {
        val i = piece.from + piece.anchor
        return floatAt[i - first] + if (scene.kinds[i].toInt() == Scene.PUSH_LAYER) 2 else 0
    }

    /**
     * Draws the operations of [scene] from [from], whose numbers and objects begin at [float],
     * [int] and [obj], until [to]: the pieces that lie there as a whole with [drawer].
     */
    fun replay(scene: Scene, visitor: SceneVisitor, drawer: PieceDrawer, from: Int, float: Int, int: Int, obj: Int, to: Int) {
        var op = from
        var f = float
        var n = int
        var o = obj
        for (i in pieces.indices) {
            val piece = pieces[i]
            if (piece.from < op || piece.to > to) continue
            scene.replay(visitor, op, piece.from, f, n, o)
            drawer.draw(scene, piece)
            piece.fresh = false
            op = piece.to
            f = floatAt[op - first]; n = intAt[op - first]; o = objAt[op - first]
        }
        if (op < to) scene.replay(visitor, op, to, f, n, o)
    }

    private companion object {
        const val CHANGED: Byte = 0
        const val FROM_START: Byte = 1
        const val FROM_END: Byte = 2

        // What a piece must weigh, by SceneParts' measure, how many operations it must have for
        // that, and how many pieces there are at most.
        const val WORTH = 12
        const val FEWEST = 3
        const val MOST = 16

        // How far two operations may be apart, in logical pixels, that moved together: the last
        // digits of numbers that were added up in another order. After so many frames a piece is
        // recorded anew, so that a movement as slow as that shows all the same.
        const val SLACK = 0.004f

        // The same for a scale, which goes for paths of hundreds of pixels.
        const val HAIR = 1e-5f
        const val OLDEST = 120
    }
}
