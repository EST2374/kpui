package dev.kpui.examples.apps.db

import dev.kpui.*
import dev.kpui.examples.apps.logs.logsThemes
import dev.kpui.examples.apps.phone.drop

/** The database client's light and dark theme, starting in [mode]: the log viewer's. */
fun dbThemes(mode: ThemeMode = ThemeMode.System): Themes = logsThemes(mode)

internal object DbIcons {
    const val Table = "M4 5h16v14H4zM4 10h16M4 14.5h16M10 10v9"
    const val View = "M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12zM12 9a3 3 0 1 1 0 6 3 3 0 0 1 0-6z"
    const val Run = "M7 5v14l11-7z"
    const val History = "M4 12a8 8 0 1 0 2.4-5.7M4 4v4h4M12 8v4l3 2"
}

/**
 * A database client: the tables on the side (a row of chips on a phone), a statement and its
 * Run button (or Ctrl+Enter), and what it gave as a grid whose rows are built only in view, with
 * the whole of the cell looked at below it.
 */
class DbView(val model: DbModel, val themes: Themes = dbThemes()) : View() {
    private val compact: Boolean get() = windowSizeClass() == SizeClass.Compact
    private var historyOpen by state(false)

    override fun render(): Element = surface(themes) {
        val palette = theme.palette
        col(); bg(palette.window); textColor(palette.text)
        div {
            row(); itemsCenter(); h(56.px); pl(20.px); pr(8.px); flexNone()
            text(model.database.name) { flex1(); size(22.px); weight(FontWeight.Normal); ellipsis() }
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
            else -> (if (result.truncated) "First ${result.rows.size} rows" else "${result.rows.size} rows") +
                if (model.millis > 0) " in ${model.millis} ms" else ""
        }
        text(what) { size(12.5.px); color(if (model.error != null) palette.danger else palette.textMuted) }
    }

    private fun Div.grid(result: QueryResult) {
        val palette = theme.palette
        val widths = columnWidths(result)
        val numbers = (result.rows.size.toString().length * 8 + 20).toFloat()
        val total = numbers + widths.sum()
        val selected = model.cell
        div {
            id("grid"); col(); flex1(); minH(0.px); overflowXScroll()
            fontFamily("monospace"); textSize(12.5.px)
            // The column names stay above while the rows scroll.
            div {
                row(); itemsCenter(); h(ROW.px); w(total.px); flexNone(); borderB(1.px); borderColor(palette.border)
                div { w(numbers.px); flexNone() }
                for ((i, name) in result.columns.withIndex()) {
                    text(name) { w(widths[i].px); px(8.px); flexNone(); weight(FontWeight.SemiBold); ellipsis() }
                }
            }
            uniformList(result.rows.size, ROW.px, block = { id("rows"); flex1(); w(total.px) }) { r ->
                val values = result.rows[r]
                row(); itemsCenter()
                if (r % 2 == 1) bg(palette.window.withAlpha(0.5f))
                text((r + 1).toString()) { w(numbers.px); flexNone(); px(8.px); textEnd(); color(palette.textMuted.withAlpha(0.7f)) }
                for (c in values.indices) {
                    val value = values[c]
                    div {
                        id(c); w(widths.getOrElse(c) { MIN }.px); h(ROW.px); px(8.px); flexNone(); row(); itemsCenter(); cursorPointer()
                        if (selected == r to c) bg(palette.selection) else hover { bg(palette.surfaceHover) }
                        onClick { model.cell = if (model.cell == r to c) null else r to c }
                        if (value == null) text("NULL") { color(palette.textMuted.withAlpha(0.6f)); ellipsis() }
                        else text(value.replace('\n', ' ')) { ellipsis() }
                    }
                }
            }
        }
    }

    private fun Div.cellDetails(result: QueryResult, cell: Pair<Int, Int>) = div {
        val palette = theme.palette
        val (row, column) = cell
        id("cell-details")
        col(); gap(6.px); mt(12.px); p(14.px); flexNone(); maxH(200.px); if (compact) mx(12.px)
        drop(palette.surface, 14f)
        text("${result.columns.getOrElse(column) { "?" }}, row ${row + 1}") { size(12.px); weight(FontWeight.Medium); color(palette.textMuted) }
        div {
            overflowYScroll(); minH(0.px)
            val value = model.cellValue()
            if (value == null) text("NULL") { fontFamily("monospace"); color(palette.textMuted) }
            else selectableText(value) { fontFamily("monospace"); textSize(13.px) }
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
    }
}
