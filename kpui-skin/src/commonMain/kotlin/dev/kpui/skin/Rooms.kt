package dev.kpui.skin

import dev.kpui.*

/**
 * Where the slots of an arrangement are in a screen of a known size, worked out before anything is laid out: a
 * part that the app orders by numbers, as pages of icons are, has to know how much room it gets. It follows the
 * rules by which [skinned] makes boxes of the nodes; [leastOf] says what a slot takes that has neither a size
 * nor a weight, and [isGone] what is not there just now.
 */
internal class Rooms(private val sizeOf: (SkinSize) -> Float, private val leastOf: (Place) -> Size, private val isGone: (Node) -> Boolean) {
    private val boxes = HashMap<String, Rect>()

    /** The box of each slot of [root] in all of [room]. */
    fun of(root: Node, room: Size): Map<String, Rect> {
        lay(root, Rect(0f, 0f, room.width, room.height))
        return boxes
    }

    private class Pad(val top: Float, val right: Float, val bottom: Float, val left: Float) {
        val across: Float get() = left + right
        val down: Float get() = top + bottom
        fun inside(box: Rect) = Rect(box.x + left, box.y + top, (box.width - across).coerceAtLeast(0f), (box.height - down).coerceAtLeast(0f))
    }

    private fun pad(pad: List<SkinSize>): Pad = pad.map(sizeOf).let {
        when (it.size) {
            1 -> Pad(it[0], it[0], it[0], it[0])
            2 -> Pad(it[0], it[1], it[0], it[1])
            4 -> Pad(it[0], it[1], it[2], it[3])
            else -> Pad(0f, 0f, 0f, 0f)
        }
    }

    private fun lay(node: Node, box: Rect) {
        when (node) {
            is Picture, is Space -> {}
            is Place -> boxes[node.slot] = box
            // Of the part itself, what is free of the bars over it.
            is Page -> {
                val above = node.top?.height?.let(sizeOf) ?: 0f
                val below = node.bottom?.height?.let(sizeOf) ?: 0f
                boxes[node.slot] = Rect(box.x, box.y + above, box.width, (box.height - above - below).coerceAtLeast(0f))
                node.top?.let { lay(it, Rect(box.x, box.y, box.width, above)) }
                node.bottom?.let { lay(it, Rect(box.x, box.bottom - below, box.width, below)) }
            }
            is Grid -> {
                val room = pad(node.pad).inside(box)
                val gap = node.gap?.let(sizeOf) ?: 0f
                val wide = (room.width - gap * (node.columns - 1)) / node.columns
                val high = (room.height - gap * (node.rows - 1)) / node.rows
                for (at in node.places()) boxes[at.slot] = Rect(
                    room.x + (at.column - 1) * (wide + gap), room.y + (at.row - 1) * (high + gap),
                    at.columns * wide + (at.columns - 1) * gap, at.rows * high + (at.rows - 1) * gap,
                )
            }
            is Box -> box(node, pad(node.pad).inside(box))
        }
    }

    private fun box(node: Box, room: Rect) {
        val inRow = node.direction == Direction.Row
        val there = node.children.filterNot(isGone)
        val gap = node.gap?.let(sizeOf) ?: 0f
        val free = (if (inRow) room.width else room.height) - gap * (there.size - 1) - there.filter { it.weight == null }.sumOf { along(it, inRow).toDouble() }.toFloat()
        val weights = there.sumOf { (it.weight ?: 0f).toDouble() }.toFloat()
        var at = if (inRow) room.x else room.y
        for (child in there) {
            val long = child.weight?.let { free.coerceAtLeast(0f) * it / weights } ?: along(child, inRow)
            if (inRow) lay(child, Rect(at, room.y, long, child.height?.let(sizeOf) ?: room.height))
            else lay(child, Rect(room.x, at, child.width?.let(sizeOf) ?: room.width, long))
            at += long + gap
        }
    }

    /** How long [node] is by itself, across the screen or down. */
    private fun along(node: Node, across: Boolean): Float {
        (if (across) node.width else node.height)?.let { return sizeOf(it) }
        return when (node) {
            is Place -> leastOf(node).let { if (across) it.width else it.height }
            is Box -> {
                val parts = node.children.filterNot(isGone).filter { it !is Space }
                val pad = pad(node.pad).let { if (across) it.across else it.down }
                val isLong = (node.direction == Direction.Row) == across
                pad + if (parts.isEmpty()) 0f else if (isLong) parts.sumOf { along(it, across).toDouble() }.toFloat() + (node.gap?.let(sizeOf) ?: 0f) * (parts.size - 1) else parts.maxOf { along(it, across) }
            }
            else -> 0f
        }
    }
}
