package dev.kpui.examples.apps.launcher

import kotlin.math.abs

/** How many apps a home page holds: [columns] side by side in [rows] rows. The settings offer these. */
enum class HomeGrid(val columns: Int, val rows: Int) {
    /** The launcher's own, and that of a layout from before there was a choice. */
    FourByFive(4, 5),
    FourBySix(4, 6),
    FiveByFive(5, 5),
    FiveBySix(5, 6);

    /** How many cells a page has. */
    val size: Int get() = columns * rows

    /** As the settings write it: `4×5`. */
    val label: String get() = "$columns×$rows"

    /** As the layout's `set grid` line has it: `4x5`. */
    val key: String get() = "${columns}x$rows"

    companion object {
        /** The grid that [key] names, the launcher's own for one that is not known. */
        fun of(key: String?): HomeGrid = entries.firstOrNull { it.key == key } ?: FourByFive
    }
}

/** The home screen's [pages] and [widgets] as another grid holds them ([regrid]). */
internal class Regridded(val pages: List<List<String?>>, val widgets: Map<String, WidgetSpot>)

/**
 * [pages] and [widgets], laid out in the grid [from], in the grid [to]. Everything keeps its row
 * and its column as far as they exist there, so that a larger grid gives room at the right and
 * the bottom, and going back finds everything where it was. What has lost its cell moves to the
 * next free one of its page, a widget to the nearest place; what a page has no room for goes to
 * the pages after it, or to new ones at the end: nothing leaves the home screen. Widgets as wide
 * as the page stay so.
 */
internal fun regrid(pages: List<List<String?>>, widgets: Map<String, WidgetSpot>, from: HomeGrid, to: HomeGrid): Regridded {
    val cells = pages.mapTo(ArrayList()) { arrayOfNulls<String>(to.size) }
    val covered = pages.mapTo(ArrayList()) { BooleanArray(to.size) }
    fun addPage() {
        cells.add(arrayOfNulls(to.size))
        covered.add(BooleanArray(to.size))
    }

    // The widgets first: an app finds a place more easily.
    val spots = HashMap<String, WidgetSpot>()
    fun take(id: String, spot: WidgetSpot) {
        spots[id] = spot
        for (i in 0 until to.size) if (spot.covers(i, to.columns)) covered[spot.page][i] = true
    }
    val homeless = ArrayList<Pair<String, WidgetSpot>>()
    for ((id, old) in widgets.entries.sortedWith(compareBy({ it.value.page }, { it.value.row }, { it.value.col }))) {
        val cols = if (old.spans(from.columns)) to.columns else old.cols.coerceAtMost(to.columns)
        val rows = old.rows.coerceAtMost(to.rows)
        val wanted = old.copy(
            row = old.row.coerceAtMost(to.rows - rows), rows = rows,
            col = if (cols == to.columns) 0 else old.col.coerceAtMost(to.columns - cols), cols = cols,
        )
        val place = nearestFree(wanted, covered[old.page], to)
        if (place != null) take(id, place) else homeless.add(id to wanted)
    }
    for ((id, spot) in homeless) {
        val later = (spot.page + 1 until cells.size).firstNotNullOfOrNull { nearestFree(spot.copy(page = it), covered[it], to) }
        if (later == null) addPage()
        take(id, later ?: spot.copy(page = cells.lastIndex, row = 0))
    }

    val leftOver = ArrayList<Pair<Int, String>>()
    for ((p, page) in pages.withIndex()) {
        val here = cells[p]
        val moving = ArrayList<Pair<Int, String>>()
        for ((i, id) in page.withIndex()) {
            if (id == null) continue
            val row = i / from.columns
            val column = i % from.columns
            val at = row * to.columns + column.coerceAtMost(to.columns - 1)
            if (row < to.rows && column < to.columns && !covered[p][at]) here[at] = id else moving.add(at to id)
        }
        for ((at, id) in moving) {
            val free = here.indices.filter { here[it] == null && !covered[p][it] }
            val next = free.firstOrNull { it >= at } ?: free.lastOrNull()
            if (next == null) leftOver.add(p to id) else here[next] = id
        }
    }
    for ((page, id) in leftOver) {
        var p = page + 1
        while (true) {
            if (p == cells.size) addPage()
            val free = cells[p].indices.firstOrNull { cells[p][it] == null && !covered[p][it] }
            if (free != null) {
                cells[p][free] = id
                break
            }
            p++
        }
    }
    // In the order they had, which is the order they are saved in.
    return Regridded(cells.map { it.toList() }, widgets.keys.associateWith { spots.getValue(it) })
}

/** The place nearest to [from] on its page of [grid] where it covers none of the [taken] cells, or `null`. */
internal fun nearestFree(from: WidgetSpot, taken: BooleanArray, grid: HomeGrid): WidgetSpot? {
    var best: WidgetSpot? = null
    var bestDistance = Int.MAX_VALUE
    for (row in 0..grid.rows - from.rows) for (col in 0..grid.columns - from.cols) {
        val place = from.copy(row = row, col = col)
        if (taken.indices.any { place.covers(it, grid.columns) && taken[it] }) continue
        val distance = abs(row - from.row) * grid.columns + abs(col - from.col)
        if (distance < bestDistance) {
            best = place
            bestDistance = distance
        }
    }
    return best
}
