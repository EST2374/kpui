package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.TableText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlin.math.round

/**
 * A [TableText] as a table: the values of a CSV or TSV file in columns as wide as they are,
 * under the row that names them, which stays at the top. A click on a column's name sorts the
 * rows by it, a second one the other way round, a third one puts them back as the file has
 * them. A value that is clicked, or gone to with the arrow keys, is selected in the text
 * ([onCell]); Ctrl+C copies it and Enter goes to it in the text ([onEnter]).
 */
internal class TableView : View() {
    /** What is shown; `null` shows nothing. Set with [show]. */
    var table: TableText? by state(null)
        private set

    /** The size of the values' letters, the code's. */
    var fontSize: Float by state(13f)

    /** The keyboard in the table, which moves from value to value. */
    val focus = FocusHandle()

    /** Called when it comes there. */
    var onFocus: (() -> Unit)? = null

    /** What a screen reader calls the table. */
    var name: String by state("")

    /** Called when a value was chosen: where it is in the text, its quotes included. */
    var onCell: ((start: Int, end: Int) -> Unit)? = null

    /** Called for Enter on a value, which goes to it in the text. */
    var onEnter: (() -> Unit)? = null

    /** The column the rows are sorted by, or -1 for the order of the file. */
    var sortedBy: Int by state(-1)
        private set

    /** Whether the largest value of [sortedBy] is at the top. */
    var descending: Boolean by state(false)
        private set

    /** The row of the table whose value is chosen, or -1 for none, and its column. */
    var chosenRow: Int by state(-1)
        private set
    var chosenColumn: Int by state(0)
        private set

    private val list = ListHandle()
    private val across = ScrollHandle()

    // The rows under the header as they are shown; `null` for the order of the file.
    private var order: IntArray? by state(null)
    private var sorting: Job? = null
    private var width = 0f
    private var height = 0f

    /** Shows [read], the text read anew: the rows stay sorted as they were, and the value that was chosen stays chosen where there still is one. */
    fun show(read: TableText?) {
        sorting?.cancel()
        table = read
        if (read == null || sortedBy >= read.columnCount) sortedBy = -1
        if (read == null || chosenRow >= read.rowCount) chosenRow = -1
        chosenColumn = chosenColumn.coerceIn(0, maxOf(0, (read?.columnCount ?: 1) - 1))
        order = null
        if (read != null && sortedBy >= 0) sort(read, sortedBy, descending)
    }

    /** Sorts by [column]: the smallest first, then the largest, then as the file has the rows. */
    fun sortBy(column: Int) {
        val shown = table ?: return
        if (column !in 0 until shown.columnCount) return
        when {
            sortedBy != column -> sort(shown, column, false)
            !descending -> sort(shown, column, true)
            else -> {
                sorting?.cancel()
                sortedBy = -1
                descending = false
                order = null
            }
        }
        if (chosenRow >= shown.firstBody) list.revealItem(positionOf(chosenRow)) else list.scrollToTop()
    }

    // A long table is sorted off the UI thread, and stays as it was until then.
    private fun sort(shown: TableText, column: Int, down: Boolean) {
        sorting?.cancel()
        sortedBy = column
        descending = down
        if (shown.bodyCount <= SORTED_AT_ONCE) {
            order = shown.sorted(column, down)
            return
        }
        sorting = launch {
            val sorted = withContext(Dispatchers.Default) { shown.sorted(column, down) }
            if (table === shown) order = sorted
        }
    }

    // Which row of the table is shown at [position] under the header, and the other way round.
    private fun rowAt(shown: TableText, position: Int): Int = order?.getOrNull(position) ?: (shown.firstBody + position)

    private fun positionOf(row: Int): Int {
        val shown = table ?: return 0
        val sorted = order ?: return row - shown.firstBody
        return sorted.indexOf(row).coerceAtLeast(0)
    }

    /** Puts the row that [offset] of the text is in to the top, while the rows are in the file's order. */
    fun showOffset(offset: Int) {
        val shown = table ?: return
        if (order != null || sortedBy >= 0 || shown.bodyCount == 0) return
        list.scrollToItem((shown.rowAt(offset) - shown.firstBody).coerceAtLeast(0))
    }

    /** Scrolls to the last row. */
    fun showEnd() = list.scrollToEnd()

    /** Marks the value that [offset] of the text is in and scrolls to it, without telling [onCell]. */
    fun chooseAt(offset: Int) {
        val shown = table ?: return
        if (shown.rowCount == 0) return
        val row = shown.rowAt(offset)
        choose(row, shown.columnAt(row, offset), tell = false)
    }

    /** Chooses the value of [row] in [column]. */
    fun choose(row: Int, column: Int, tell: Boolean = true) {
        val shown = table ?: return
        if (row !in 0 until shown.rowCount || column !in 0 until shown.columnCount) return
        chosenRow = row
        chosenColumn = column
        if (row >= shown.firstBody) list.revealItem(positionOf(row))
        revealColumn(shown, column)
        if (tell) onCell?.invoke(shown.start(row, column), shown.end(row, column))
    }

    // Scrolls sideways only as far as it takes to see [column].
    private fun revealColumn(shown: TableText, column: Int) {
        if (width <= 0f) return
        val numbers = numbersWidth(shown)
        var left = numbers
        for (before in 0 until column) left += columnWidth(shown, before)
        // Behind the last column that is shown stands how many are not.
        val right = left + columnWidth(shown, column) + if (column == MOST_COLUMNS - 1 && shown.columnCount > MOST_COLUMNS) REST else 0f
        val at = across.scrollX
        // The rows' numbers stay where they are in the file, at the left of it all.
        if (left - numbers < at) across.scrollTo(left - numbers, across.scrollY)
        else if (right > at + width) across.scrollTo(minOf(left - numbers, right - width), across.scrollY)
    }

    private fun letter(): Float = fontSize * LETTER

    private fun columnWidth(shown: TableText, column: Int): Float = round(shown.width(column) * letter() + 2 * PAD + ARROW)

    private fun numbersWidth(shown: TableText): Float = round(maxOf(2, shown.bodyCount.toString().length) * letter() + 2 * PAD)

    // The arrow keys go from value to value, as in a spreadsheet; the header is above the first row.
    private fun onKey(event: KeyEvent) {
        val shown = table
        val m = event.modifiers
        if (shown == null || shown.rowCount == 0 || m.alt) return event.propagate()
        if (m.primary && event.key == "c") {
            if (chosenRow >= 0) event.window.clipboardText = shown.value(chosenRow, chosenColumn)
            return
        }
        val last = shown.bodyCount - 1
        // Where the chosen value is among the rows that are shown; -1 for the header.
        val at = if (chosenRow < shown.firstBody) -1 else positionOf(chosenRow)
        val page = maxOf(1, (height / rowHeight()).toInt() - 2)
        val top = if (shown.hasHeader) -1 else 0
        val to = when (event.key.takeIf { !m.shift }) {
            "down" -> at + 1
            "up" -> at - 1
            "pagedown" -> at + page
            "pageup" -> maxOf(0, at - page)
            "home" -> if (m.primary) 0 else at
            "end" -> if (m.primary) last else at
            "left", "right", "tab" -> at
            "enter" -> return onEnter?.invoke() ?: Unit
            else -> return event.propagate()
        }.coerceIn(top, last)
        if (m.primary && event.key != "home" && event.key != "end") return event.propagate()
        val column = when (event.key) {
            "left" -> chosenColumn - 1
            "right", "tab" -> chosenColumn + 1
            "home" -> 0
            "end" -> shown.columnCount - 1
            else -> chosenColumn
        }.coerceIn(0, minOf(shown.columnCount, MOST_COLUMNS) - 1)
        choose(if (to < 0) 0 else rowAt(shown, to), column)
    }

    // A row is as high as a finger needs it where there is no mouse.
    private var touched = false

    private fun rowHeight(): Float = round(fontSize * if (touched) ROW_TOUCHED else ROW)

    override fun render(): Element {
        val shown = table ?: return div { flex1() }
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val size = fontSize
        touched = windowSizeClass() == SizeClass.Compact
        val high = rowHeight()
        val columns = minOf(shown.columnCount, MOST_COLUMNS)
        val numbers = numbersWidth(shown)
        val widths = FloatArray(columns) { columnWidth(shown, it) }
        val more = shown.columnCount - columns
        // Behind the last column: what is left out, in words.
        val rest = if (more > 0) REST else 0f
        val total = numbers + widths.sum() + rest
        val sorted = order
        val sortColumn = sortedBy
        val down = descending
        val markedRow = chosenRow
        val markedColumn = chosenColumn
        val stripe = palette.text.withAlpha(if (theme.isDark) 0.035f else 0.025f)
        return div {
            id("table")
            col(); flex1(); minH(0.px); minW(0.px); bg(palette.window)
            trackFocus(focus)
            role(Role.List); label("$name as a table")
            onFocusChange { if (it) onFocus?.invoke() }
            onMouseDown { event -> focus.focus(); event.propagate() }
            onKeyDown { event -> onKey(event) }
            if (shown.rowCount == 0) {
                div { col(); flex1(); center(); text("No values yet") { textColor(palette.textMuted) } }
                return@div
            }
            div {
                id("tableAcross")
                col(); flex1(); minH(0.px); overflowXScroll(); itemsStart(); trackScroll(across)
                onSizeChange { width = it.width; height = it.height }
                div {
                    col(); flex1(); minH(0.px); w(total.px); minW(100.percent); shrink0()
                    fontFamily("monospace"); textSize(size.px)
                    div {
                        id("tableHeader")
                        row(); h(high.px); shrink0(); bg(palette.surface); borderB(1.px); borderColor(palette.border)
                        div { w(numbers.px); shrink0() }
                        for (column in 0 until columns) {
                            val title = shown.title(column)
                            val marked = markedRow == 0 && shown.hasHeader && markedColumn == column
                            div {
                                id("column:$column")
                                row(); itemsCenter(); gap(4.px); w(widths[column].px); h(high.px); shrink0(); px(PAD.px)
                                borderL(1.px); borderColor(palette.border); cursorPointer(); keepFocus()
                                if (marked) bg(palette.selection)
                                hover { bg(palette.surfaceHover) }
                                role(Role.Button)
                                label(title + if (sortColumn != column) ", sort by it" else if (down) ", largest first" else ", smallest first")
                                onClick {
                                    if (shown.hasHeader) choose(0, column)
                                    sortBy(column)
                                }
                                text(title) {
                                    ellipsis(); flex1(); minW(0.px); medium()
                                    if (shown.isNumeric(column)) textEnd()
                                }
                                if (sortColumn == column) text(if (down) "▼" else "▲") { shrink0(); textSize((size * 0.7f).px); textColor(palette.accent) }
                            }
                        }
                        if (more > 0) div {
                            row(); itemsCenter(); w(rest.px); shrink0(); px(PAD.px); borderL(1.px); borderColor(palette.border)
                            text("and $more more") { ellipsis(); textColor(palette.textMuted) }
                        }
                    }
                    uniformList(count = shown.bodyCount, itemHeight = high.px, handle = list, block = { id("tableRows"); flex1(); minH(0.px) }) { position ->
                        val at = sorted?.getOrNull(position) ?: (shown.firstBody + position)
                        row(); h(high.px)
                        if (at == markedRow) bg(colors.currentLine) else if (position % 2 == 1) bg(stripe)
                        div {
                            row(); itemsCenter(); justifyEnd(); w(numbers.px); h(high.px); shrink0(); px(PAD.px)
                            text("${at - shown.firstBody + 1}") { singleLine(); textColor(colors.gutter) }
                        }
                        for (column in 0 until columns) {
                            val value = shown.value(at, column)
                            div {
                                row(); itemsCenter(); w(widths[column].px); h(high.px); shrink0(); px(PAD.px)
                                borderL(1.px); borderColor(palette.border); keepFocus()
                                if (at == markedRow && column == markedColumn) {
                                    id("chosen"); bg(palette.selection)
                                }
                                onClick { choose(at, column) }
                                if (value.isNotEmpty()) text(shownValue(value)) {
                                    ellipsis(); flex1(); minW(0.px)
                                    if (shown.isNumeric(column)) textEnd()
                                }
                            }
                        }
                        if (more > 0) div { w(rest.px); shrink0(); borderL(1.px); borderColor(palette.border) }
                    }
                    if (shown.isCut) div {
                        id("tableCut")
                        row(); itemsCenter(); h(high.px); shrink0(); px(PAD.px); borderT(1.px); borderColor(palette.border); bg(palette.surface)
                        text("The first ${shown.bodyCount} rows; the text has them all") { singleLine(); textColor(palette.textMuted) }
                    }
                }
            }
        }
    }

    // A value on one line: a break in it is a sign of its own, and no more of a long one than can show.
    private fun shownValue(value: String): String {
        val cut = if (value.length > 4 * TableText.WIDEST) value.substring(0, 4 * TableText.WIDEST) else value
        return if (cut.none { it == '\n' || it == '\r' || it == '\t' }) cut else cut.replace("\r\n", "↵").replace('\n', '↵').replace('\r', '↵').replace('\t', ' ')
    }

    private companion object {
        // How wide a letter of the code's font is, and how high a row, in sizes of the font.
        const val LETTER = 0.62f
        const val ROW = 1.9f
        const val ROW_TOUCHED = 2.8f

        // The room beside a value, and for the arrow of the column the rows are sorted by.
        const val PAD = 8f
        const val ARROW = 10f

        // How many columns are shown; a row is built with all of them.
        const val MOST_COLUMNS = 60
        const val REST = 120f

        // Up to how many rows are sorted while the click waits.
        const val SORTED_AT_ONCE = 20_000
    }
}
