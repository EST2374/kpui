package dev.kpui.examples.apps.db

import dev.kpui.*
import dev.kpui.examples.apps.logs.logsThemes
import dev.kpui.examples.apps.drop

/** The database client's light and dark theme, starting in [mode]: the log viewer's. */
fun dbThemes(mode: ThemeMode = ThemeMode.System): Themes = logsThemes(mode)

internal object DbIcons {
    const val Table = "M4 5h16v14H4zM4 10h16M4 14.5h16M10 10v9"
    const val View = "M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12zM12 9a3 3 0 1 1 0 6 3 3 0 0 1 0-6z"
    const val Run = "M7 5v14l11-7z"
    const val History = "M4 12a8 8 0 1 0 2.4-5.7M4 4v4h4M12 8v4l3 2"
    const val Open = "M3.5 7.5v10a1.5 1.5 0 0 0 1.5 1.5h14a1.5 1.5 0 0 0 1.5-1.5V9.5A1.5 1.5 0 0 0 19 8h-7l-2-2.5H5A1.5 1.5 0 0 0 3.5 7z"
    const val Up = "M7 14l5-5 5 5"
    const val Down = "M7 10l5 5 5-5"
}

/**
 * A database client: the tables on the side (a row of chips on a phone), a statement and its
 * Run button (or Ctrl+Enter), and what it gave as a grid whose rows are built only in view, with
 * the whole of the cell looked at below it. A click on a column's name sorts by it. The cell
 * looked at is copied with its button or Ctrl+C, and in a table's own rows it is edited where it
 * stands: a double click, Enter or the Edit button starts, Enter saves, Escape gives up. The
 * arrow keys, Home and End (with Ctrl the first and last row too), Page Up and Page Down move
 * the cell looked at, and the grid scrolls to keep it in view.
 */
class DbView(val model: DbModel, val themes: Themes = dbThemes()) : View() {
    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact
    private var historyOpen by state(false)

    // The cell whose Copy button says "Copied" for a moment, so that a press is seen to have worked.
    private var copied by state<Pair<Int, Int>?>(null)

    // The rows scroll up and down in their list, the whole grid sideways.
    private val rowsScroll = ScrollHandle()
    private val sideways = ScrollHandle()
    private val down = Asked { rowsScroll.scrollY }
    private val across = Asked { sideways.scrollX }

    override fun render(): Element = surface(themes) {
        val palette = theme.palette
        col(); bg(palette.window); textColor(palette.text)
        if (model.canPick) {
            onFileDrop { event -> event.files.firstOrNull()?.let(model::openPicked) }
            filesOver { bg(palette.accent.mix(palette.window, 0.85f)) }
        }
        div {
            row(); itemsCenter(); h(60.px); pl(20.px); pr(8.px); gap(4.px); flexNone()
            div {
                col(); flex1(); minW(0.px)
                text(model.database.name) { size(22.px); weight(FontWeight.Medium); ellipsis() }
                model.database.note?.let { note -> text(note) { size(12.px); color(palette.textMuted); ellipsis() } }
            }
            if (model.canPick) {
                div {
                    id("open"); size(44.px); center(); roundedFull(); cursorPointer(); flexNone()
                    role(Role.Button); label("Open a database file")
                    hover { bg(palette.surfaceHover) }
                    if (model.opening) opacity(0.5f)
                    onClick { event -> model.pick(event.window) }
                    icon(DbIcons.Open) { size(22.px); stroke(1.8f); color(palette.text) }
                }
            }
        }
        if (compact) {
            div {
                row(); gap(8.px); px(12.px); pb(10.px); flexNone(); overflowXScroll()
                for (table in model.tables) tableChip(table)
            }
            main()
        } else {
            div {
                row(); flex1(); minH(0.px); gap(12.px); px(12.px); pb(12.px)
                div {
                    id("tables"); col(); w(220.px); flexNone(); py(8.px); overflowYScroll()
                    drop(palette.surface, 14f)
                    text("Tables") { size(12.px); weight(FontWeight.Medium); color(palette.textMuted); px(14.px); py(6.px) }
                    for (table in model.tables) tableRow(table)
                }
                div { col(); flex1(); minW(0.px); main() }
            }
        }
    }

    private fun Div.tableRow(table: TableInfo) = div {
        val palette = theme.palette
        id("table-${table.name}")
        row(); itemsCenter(); gap(10.px); h(36.px); px(14.px); cursorPointer()
        role(Role.Button); label("Open ${table.name}")
        if (model.table == table.name) bg(palette.selection) else hover { bg(palette.surfaceHover) }
        onClick { model.open(table.name) }
        icon(if (table.kind == "view") DbIcons.View else DbIcons.Table) { size(16.px); stroke(1.6f); color(palette.textMuted) }
        text(table.name) { flex1(); ellipsis() }
        table.rows?.let { text(it.toString()) { size(12.px); color(palette.textMuted) } }
    }

    // The components' chip with the table's row count after its name, in the apps' drop shape.
    private fun Div.tableChip(table: TableInfo): Div {
        val palette = theme.palette
        val on = model.table == table.name
        return chip(table.name, selected = on) {
            id("table-${table.name}")
            h(34.px); border(0.px); textSize(13.px); fontWeight(FontWeight.Normal); focusable(false)
            label("Open ${table.name}")
            drop(if (on) palette.accent else palette.surface, 10f)
            onClick { model.open(table.name) }
            table.rows?.let { text(it.toString()) { size(12.px); color(if (on) palette.onAccent.withAlpha(0.8f) else palette.textMuted) } }
        }
    }

    private fun Div.main() {
        val palette = theme.palette
        // The statement. Ctrl+Enter runs it from the field; the key comes here when the field
        // does not use it.
        div {
            id("statement")
            col(); gap(8.px); p(10.px); flexNone(); if (compact) mx(12.px)
            drop(palette.surface, 14f)
            onKeyDown { event ->
                if (event.key == Keys.Enter && event.modifiers.primary) model.run() else event.propagate()
            }
            textArea(model.sql, placeholder = "SELECT * FROM ...", minLines = 3, style = {
                maxH(160.px); fontFamily("monospace"); textSize(13.px); border(0.px)
            }) { model.sql = it }
            div {
                row(); itemsCenter(); gap(8.px)
                runButton()
                if (model.history.isNotEmpty()) {
                    div {
                        id("history"); size(36.px); center(); roundedFull(); cursorPointer()
                        role(Role.Button); label("Earlier statements")
                        if (historyOpen) bg(palette.accent.withAlpha(0.14f))
                        hover { bg(palette.surfaceHover) }
                        onClick { historyOpen = !historyOpen }
                        icon(DbIcons.History) { size(20.px); stroke(1.7f); color(palette.text) }
                    }
                }
                div { flex1() }
                status()
            }
            if (historyOpen) {
                div {
                    col(); maxH(160.px); overflowYScroll()
                    for ((i, statement) in model.history.withIndex()) {
                        div {
                            id("history-$i"); px(8.px); py(6.px); rounded(8.px); cursorPointer()
                            hover { bg(palette.surfaceHover) }
                            onClick { model.sql = statement; historyOpen = false }
                            text(statement) { fontFamily("monospace"); textSize(12.5.px); ellipsis(); color(palette.textMuted) }
                        }
                    }
                }
            }
        }
        val error = model.error
        val result = model.result
        div {
            col(); flex1(); minH(0.px); mt(12.px); if (compact) mx(12.px)
            drop(palette.surface, 14f)
            when {
                error != null -> div {
                    id("error"); p(16.px)
                    text(error) { fontFamily("monospace"); textSize(13.px); color(palette.danger) }
                }
                result == null -> div {
                    flex1(); center(); p(24.px)
                    text("Open a table, or write a statement and run it") { color(palette.textMuted); textCenter() }
                }
                result.columns.isEmpty() -> div {
                    flex1(); center()
                    text(if (result.changed >= 0) "${result.changed} rows changed" else "Done") { color(palette.textMuted) }
                }
                else -> grid(result)
            }
        }
        val cell = model.cell
        if (cell != null && result != null && error == null) cellDetails(result, cell)
        if (compact) div { h(12.px); flexNone() }
    }

    private fun Div.runButton() = div {
        val palette = theme.palette
        id("run")
        row(); itemsCenter(); gap(6.px); h(36.px); px(14.px); cursorPointer(); flexNone()
        role(Role.Button); label("Run")
        drop(if (model.running) palette.accent.withAlpha(0.5f) else palette.accent, 10f)
        active { opacity(0.8f) }
        onClick { model.run() }
        icon(DbIcons.Run) { size(14.px); color(palette.onAccent) }
        text(if (model.running) "Running" else "Run") { color(palette.onAccent); weight(FontWeight.Medium) }
    }

    private fun Div.status() {
        val palette = theme.palette
        val result = model.result
        val what = when {
            model.running -> ""
            model.error != null -> "Failed"
            result == null -> ""
            result.columns.isEmpty() -> ""
            // A result cut at the limit is sorted within what came, not as the database would sort all of it.
            else -> (if (result.truncated) "First ${result.rows.size} rows" else "${result.rows.size} rows") +
                (if (model.millis > 0) " in ${model.millis} ms" else "") +
                (if (result.truncated && model.sort != null) ", sorted among them" else "")
        }
        text(what) { size(12.5.px); color(if (model.error != null) palette.danger else palette.textMuted) }
    }

    private fun Div.grid(result: QueryResult) {
        val palette = theme.palette
        val widths = columnWidths(result)
        val numbers = (result.rows.size.toString().length * 8 + 20).toFloat()
        val total = numbers + widths.sum()
        val selected = model.cell
        val editing = model.editing
        val sort = model.sort
        val editable = model.editable
        div {
            id("grid"); col(); flex1(); minH(0.px); overflowXScroll(); trackScroll(sideways)
            fontFamily("monospace"); textSize(12.5.px)
            // Keys for the cell looked at come here, once a press in the grid gave it the focus;
            // while a cell is edited its field has the focus, and only what it leaves arrives.
            focusable()
            onKeyDown { event ->
                val cell = model.cell
                val far = Int.MAX_VALUE
                val move = when (event.key) {
                    Keys.Up -> -1 to 0
                    Keys.Down -> 1 to 0
                    Keys.Left -> 0 to -1
                    Keys.Right -> 0 to 1
                    Keys.PageUp -> -page(result.rows.size) to 0
                    Keys.PageDown -> page(result.rows.size) to 0
                    // As in a spreadsheet: Home and End go along the row, with Ctrl to the first and last cell.
                    Keys.Home -> (if (event.modifiers.primary) -far else 0) to -far
                    Keys.End -> (if (event.modifiers.primary) far else 0) to far
                    else -> null
                }
                when {
                    model.editing != null && event.key == Keys.Escape -> model.cancelEdit()
                    model.editing != null -> event.propagate()
                    move != null -> model.moveCell(move.first, move.second)?.let { (position, column) -> reveal(position, column, widths, numbers, result.rows.size) }
                    cell == null -> event.propagate()
                    event.key == "c" && event.modifiers.primary -> copy(event.window, cell)
                    (event.key == Keys.Enter || event.key == "f2") && editable -> model.edit(cell.first, cell.second)
                    event.key == Keys.Escape -> model.select(null)
                    else -> event.propagate()
                }
            }
            // Once an edit ended, the keys are the grid's again: the field that had the focus is
            // gone, and an element cannot be focused by its key from here (FEEDBACK 134). A new
            // key for every edit, so that it takes the focus once after each.
            if (editing == null && model.edits > 0 && selected != null) div { id("keys-${model.edits}"); size(0.px); autoFocus() }
            // The column names stay above while the rows scroll.
            div {
                row(); itemsCenter(); h(ROW.px); w(total.px); flexNone(); borderB(1.px); borderColor(palette.border)
                div { w(numbers.px); flexNone() }
                for ((i, name) in result.columns.withIndex()) {
                    val sorted = sort?.takeIf { it.column == i }
                    div {
                        id("column-$i"); row(); itemsCenter(); gap(2.px); w(widths[i].px); h(ROW.px); px(8.px); flexNone(); cursorPointer()
                        role(Role.Button)
                        label(when {
                            sorted == null -> "Sort by $name"
                            !sorted.descending -> "$name, sorted upwards; sort downwards"
                            else -> "$name, sorted downwards; back to the order of the rows"
                        })
                        hover { bg(palette.surfaceHover) }
                        onClick { model.sortBy(i) }
                        text(name) { minW(0.px); weight(FontWeight.SemiBold); ellipsis(); if (sorted != null) color(palette.accent) }
                        if (sorted != null) icon(if (sorted.descending) DbIcons.Down else DbIcons.Up) { size(14.px); stroke(2f); color(palette.accent); flexNone() }
                    }
                }
            }
            uniformList(result.rows.size, ROW.px, block = { id("rows"); flex1(); w(total.px); trackScroll(rowsScroll) }) { position ->
                val r = model.rowAt(position)
                val values = result.rows[r]
                row(); itemsCenter()
                if (position % 2 == 1) bg(palette.window.withAlpha(0.5f))
                text((position + 1).toString()) { w(numbers.px); flexNone(); px(8.px); textEnd(); color(palette.textMuted.withAlpha(0.7f)) }
                for (c in values.indices) {
                    val value = values[c]
                    val width = widths.getOrElse(c) { MIN }
                    // A value of one line is edited where it stands; one of several lines below the grid.
                    if (editing == r to c && (value == null || '\n' !in value)) {
                        div {
                            // A key of its own for every edit: a field that comes back under the
                            // key of the one before, a frame after that one went, finds its state
                            // still there and is not focused again.
                            id("edit-${model.edits}"); w(width.px); h(ROW.px); flexNone(); row(); itemsCenter()
                            textField(model.draft, style = {
                                id("cell-editor"); flex1(); minW(0.px); h(ROW.px); px(7.px); rounded(0.px)
                                border(1.px, palette.accent); bg(palette.surface)
                                autoFocus()
                                onSubmit { model.commitEdit() }
                            }) { model.draft = it }
                        }
                        continue
                    }
                    div {
                        id(c); w(width.px); h(ROW.px); px(8.px); flexNone(); row(); itemsCenter(); cursorPointer()
                        if (selected == r to c) bg(palette.selection) else hover { bg(palette.surfaceHover) }
                        onClick { event ->
                            when {
                                // The second click of a double click edits; without the right to, it leaves the cell looked at.
                                event.clickCount >= 2 -> if (editable) model.edit(r, c) else model.select(r to c)
                                model.cell == r to c && model.editing == null -> model.select(null)
                                else -> model.select(r to c)
                            }
                        }
                        if (value == null) text("NULL") { color(palette.textMuted.withAlpha(0.6f)); ellipsis() }
                        else text(value.replace('\n', ' ')) { ellipsis() }
                    }
                }
            }
        }
    }

    // The height of the rows' list as of its last paint: what is to scroll beyond it, taken from all of it.
    private fun rowsHeight(count: Int): Float = count * ROW - rowsScroll.maxScrollY

    // The rows a page key moves: those in view, less one that stays for orientation.
    private fun page(count: Int): Int = maxOf(1, (rowsHeight(count) / ROW).toInt() - 1)

    // Scrolls as little as it takes to show the cell at [position] and [column] whole.
    private fun reveal(position: Int, column: Int, widths: FloatArray, numbers: Float, count: Int) {
        val top = position * ROW
        val height = rowsHeight(count)
        val y = down.now
        if (top < y) down.ask(top) { rowsScroll.scrollToY(it) }
        else if (top + ROW > y + height) down.ask(top + ROW - height) { rowsScroll.scrollToY(it) }
        var left = numbers
        for (c in 0 until column) left += widths[c]
        val right = left + widths[column]
        val width = numbers + widths.sum() - sideways.maxScrollX
        val x = across.now
        // The first column brings the row numbers along.
        val to = when {
            column == 0 -> 0f
            left < x -> left
            right > x + width -> right - width
            else -> return
        }
        across.ask(to) { sideways.scrollTo(it, 0f) }
    }

    /**
     * A scroll asked of a handle, which moves when the list is painted next: a second key
     * before that starts from where the first asked to go, not from where the list still is.
     */
    private class Asked(private val position: () -> Float) {
        private var to = Float.NaN
        private var from = Float.NaN

        /** Where the list stands, or is about to. */
        val now: Float get() = if (!to.isNaN() && position() == from) to else position()

        fun ask(value: Float, scroll: (Float) -> Unit) {
            from = position()
            to = value
            scroll(value)
        }
    }

    private fun copy(window: Window, cell: Pair<Int, Int>) {
        // NULL is copied as nothing: an empty clipboard pastes as it would be written.
        window.clipboardText = model.result?.rows?.getOrNull(cell.first)?.getOrNull(cell.second).orEmpty()
        copied = cell
        launch {
            kotlinx.coroutines.delay(COPIED_MILLIS)
            if (copied == cell) copied = null
        }
    }

    private fun Div.cellDetails(result: QueryResult, cell: Pair<Int, Int>) = div {
        val palette = theme.palette
        val (row, column) = cell
        val editing = model.editing == cell
        val value = model.cellValue()
        id("cell-details")
        col(); gap(6.px); mt(12.px); p(14.px); flexNone(); maxH(240.px); if (compact) mx(12.px)
        drop(palette.surface, 14f)
        // Escape in the editor below the grid, which the grid's own handler does not see.
        onKeyDown { event -> if (editing && event.key == Keys.Escape) model.cancelEdit() else event.propagate() }
        div {
            row(); itemsCenter(); gap(6.px); wrap()
            text("${result.columns.getOrElse(column) { "?" }}, row ${model.positionOf(row) + 1}") {
                flex1(); minW(80.px); size(12.px); weight(FontWeight.Medium); color(palette.textMuted)
            }
            if (editing) {
                button("Cancel", ButtonVariant.Ghost) { id("edit-cancel"); h(30.px); onClick { model.cancelEdit() } }
                button(if (model.saving) "Saving" else "Save", ButtonVariant.Primary, enabled = !model.saving) {
                    id("edit-save"); h(30.px); onClick { model.commitEdit() }
                }
            } else {
                button(if (copied == cell) "Copied" else "Copy", ButtonVariant.Ghost) {
                    id("cell-copy"); h(30.px); onClick { event -> copy(event.window, cell) }
                }
                if (model.editable) {
                    if (value != null) button("Set NULL", ButtonVariant.Ghost, enabled = !model.saving) {
                        id("cell-null"); h(30.px); onClick { model.setNull() }
                    }
                    button("Edit", ButtonVariant.Ghost, enabled = !model.saving) {
                        id("cell-edit"); h(30.px); onClick { model.edit(row, column) }
                    }
                }
            }
        }
        model.editError?.let { text(it) { fontFamily("monospace"); textSize(12.5.px); color(palette.danger) } }
        if (editing && value != null && '\n' in value) {
            div {
                id("edit-${model.edits}"); col()
                // Enter breaks the line here, so Ctrl+Enter saves, as it runs a statement above.
                textArea(model.draft, minLines = 3, style = {
                    id("cell-editor"); maxH(140.px); fontFamily("monospace"); textSize(13.px); autoFocus()
                    onSubmit { model.commitEdit() }
                }) { model.draft = it }
            }
        } else {
            div {
                overflowYScroll(); minH(0.px)
                if (value == null) text("NULL") { fontFamily("monospace"); color(palette.textMuted) }
                else selectableText(value) { fontFamily("monospace"); textSize(13.px) }
            }
        }
    }

    // Each column as wide as its longest value among the first rows, within bounds: the grid is
    // laid out once, not measured row by row as it scrolls.
    private fun columnWidths(result: QueryResult): FloatArray {
        val widths = FloatArray(result.columns.size)
        for (c in result.columns.indices) {
            var longest = result.columns[c].length
            for (r in 0 until minOf(result.rows.size, SAMPLE)) longest = maxOf(longest, result.rows[r].getOrNull(c)?.length ?: 4)
            widths[c] = (longest * CHAR + 18f).coerceIn(MIN, MAX)
        }
        return widths
    }

    private companion object {
        const val ROW = 28f
        const val CHAR = 7.6f
        const val MIN = 56f
        const val MAX = 340f
        const val SAMPLE = 200
        const val COPIED_MILLIS = 1600L
    }
}
