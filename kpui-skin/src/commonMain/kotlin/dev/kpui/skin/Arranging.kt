package dev.kpui.skin

import kotlin.math.roundToInt

// What the workshop does to an arrangement (SkinWorkshop). Each gives a new one; what was there stays as it is, so that a
// step can be undone. A part is always told by its slot, of which there is one of each in an arrangement.

/** This arrangement with [a] where [b] is and the other way round. A place keeps its size, and a part the columns its content is ordered in. */
internal fun Node.swapped(a: String, b: String): Node {
    val columns = columns()
    fun other(slot: String) = when (slot) { a -> b; b -> a; else -> slot }
    fun Node.swap(): Node = when (this) {
        is Box -> copy(children = children.map { it.swap() })
        is Grid -> copy(areas = areas.map { row -> row.map { it?.let(::other) } })
        is Place -> other(slot).let { copy(slot = it, columns = columns[it]) }
        is Page -> other(slot).let { copy(slot = it, columns = columns[it], top = top?.swap(), bottom = bottom?.swap()) }
        is Picture, is Space -> this
    }
    return swap()
}

private fun Node.columns(): Map<String, Int?> = when (this) {
    is Box -> children.fold(emptyMap()) { all, child -> all + child.columns() }
    is Place -> mapOf(slot to columns)
    is Page -> mapOf(slot to columns) + top?.columns().orEmpty() + bottom?.columns().orEmpty()
    else -> emptyMap()
}

/** This arrangement without [slot]. In a grid its cells stay empty; a box that has nothing left in it goes too. `null` when nothing is left at all. */
internal fun Node.without(slot: String): Node? = when (this) {
    is Box -> if (slot !in slots()) this else copy(children = children.mapNotNull { it.without(slot) }).takeIf { it.slots().isNotEmpty() }
    is Grid -> if (slot !in slots()) this else copy(areas = areas.map { row -> row.map { if (it == slot) null else it } }).takeIf { it.slots().isNotEmpty() }
    is Place -> takeIf { it.slot != slot }
    is Page -> copy(top = top?.without(slot), bottom = bottom?.without(slot))
    is Picture, is Space -> this
}

/** This arrangement with [slot] in it: a button in the first empty cell of a grid if there is one, and anything else below all the rest. */
internal fun Node.with(slot: Slot): Node {
    if (slot is ActionSlot) filled(slot.id)?.let { return it }
    val place = Place(slot.id)
    return when {
        this is Box && direction == Direction.Column -> copy(children = children + place)
        else -> Box(Direction.Column, listOf(weighing(1f), place))
    }
}

private fun Node.filled(slot: String): Node? = when (this) {
    is Box -> children.withIndex().firstNotNullOfOrNull { (at, child) -> child.filled(slot)?.let { new -> copy(children = children.replaced(at, new)) } }
    is Grid -> {
        val row = areas.indexOfFirst { null in it }
        if (row < 0) null else copy(areas = areas.replaced(row, areas[row].replaced(areas[row].indexOf(null), slot)))
    }
    is Page -> top?.filled(slot)?.let { copy(top = it) } ?: bottom?.filled(slot)?.let { copy(bottom = it) }
    else -> null
}

private fun <T> List<T>.replaced(at: Int, new: T): List<T> = toMutableList().also { it[at] = new }

private fun Node.weighing(weight: Float?): Node = when (this) {
    is Box -> copy(weight = weight)
    is Grid -> copy(weight = weight)
    is Place -> copy(weight = weight)
    is Page -> copy(weight = weight)
    is Picture -> copy(weight = weight)
    is Space -> weight?.let { copy(weight = it) } ?: this
}

private fun Node.sized(width: SkinSize? = this.width, height: SkinSize? = this.height): Node = when (this) {
    is Box -> copy(width = width, height = height)
    is Grid -> copy(width = width, height = height)
    is Place -> copy(width = width, height = height)
    is Picture -> copy(width = width, height = height)
    is Page, is Space -> this
}

/**
 * This arrangement with more room for [slot], or less of it: its own share or size, and where it has none, as a key in a
 * grid, that of the nearest box around it that has one. `null` where that changes nothing, or no further. [sizeOf] says how
 * many pixels a size is, and [leastOf] what a part without one takes.
 */
internal fun Node.resized(slot: String, isLarger: Boolean, sizeOf: (SkinSize) -> Float, leastOf: (Place) -> Pair<Float, Float>?): Node? {
    fun Node.more(among: Box): Node? {
        val weight = weight
        if (weight != null) {
            // Alone, a share is all there is, however large.
            if (among.children.count { it.weight != null } < 2) return null
            val new = ((if (isLarger) weight * SHARE_STEP else weight / SHARE_STEP) * 100).roundToInt() / 100f
            return if (new in SHARES && new != weight) weighing(new) else null
        }
        val inRow = among.direction == Direction.Row
        val now = (if (inRow) width else height)?.let(sizeOf) ?: (this as? Place)?.let(leastOf)?.let { if (inRow) it.first else it.second } ?: return null
        val new = now.roundToInt() + if (isLarger) PIXELS else -PIXELS
        if (new !in SIZES) return null
        val size = SkinSize(fixed = new.toFloat())
        return if (inRow) sized(width = size) else sized(height = size)
    }

    fun Node.within(): Node? = when (this) {
        is Box -> children.indexOfFirst { slot in it.slots() }.takeIf { it >= 0 }?.let { at ->
            (children[at].within() ?: children[at].more(this))?.let { copy(children = children.replaced(at, it)) }
        }
        // What lies over a page has a height, which its content makes room for.
        is Page -> {
            fun part(node: Node?): Node? = node?.takeIf { slot in it.slots() }?.let { it.within() ?: it.more(Box(Direction.Column, listOf(it))) }
            part(top)?.let { copy(top = it) } ?: part(bottom)?.let { copy(bottom = it) }
        }
        else -> null
    }
    return within()
}

/**
 * This arrangement with the row or the block that [slot] is in one further up, or down: as the whole width of a screen is
 * divided. Of a page, what lies over its top goes to the bottom. `null` where there is no further.
 */
internal fun Node.moved(slot: String, isUp: Boolean): Node? = when (this) {
    is Box -> children.indexOfFirst { slot in it.slots() }.takeIf { it >= 0 }?.let { at ->
        if (direction == Direction.Column && children.count { it !is Space } > 1) {
            val to = if (isUp) at - 1 else at + 1
            if (to !in children.indices) null else copy(children = children.replaced(at, children[to]).replaced(to, children[at]))
        } else children[at].moved(slot, isUp)?.let { copy(children = children.replaced(at, it)) }
    }
    is Page -> {
        val isInTop = top != null && slot in top.slots()
        val isInBottom = bottom != null && slot in bottom.slots()
        if (isInTop && !isUp || isInBottom && isUp) copy(top = bottom, bottom = top) else null
    }
    else -> null
}

/** The names of the sizes this arrangement uses. */
internal fun Node.sizeNames(): Set<String> {
    val inside = when (this) {
        is Box -> children.flatMap { it.sizeNames() } + pad.mapNotNull { it.name } + listOfNotNull(gap?.name)
        is Grid -> pad.mapNotNull { it.name } + listOfNotNull(gap?.name)
        is Page -> top?.sizeNames().orEmpty() + bottom?.sizeNames().orEmpty()
        else -> emptyList()
    }
    return (inside + listOfNotNull(width?.name, height?.name)).toSet()
}

private const val SHARE_STEP = 1.15f
private val SHARES = 0.05f..50f
private const val PIXELS = 4
private val SIZES = 8..560
