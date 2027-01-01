package dev.kpui.shell

import dev.kpui.*

/**
 * Finds an application by name and starts it: type, Enter; the arrows choose another one. With
 * nothing typed it shows what is used most, everything, or one category. What is typed can also
 * be a sum, whose result Enter copies.
 */
class LauncherPanel(private val model: ShellModel) : View() {
    private var query by state("")
    private var chosen by state(0)
    private var category by state(RECENT)

    init {
        // Each opening starts afresh.
        observe(model) { if (it.panel != Panel.Launcher && (query.isNotEmpty() || chosen != 0 || category != RECENT)) { query = ""; chosen = 0; category = RECENT } }
    }

    // Read by the handlers too, not captured: several keys can come between two frames.
    private val shownCategory: String get() = if (category == RECENT && model.recent.isEmpty()) ALL else category
    private val found: List<App>
        get() = when {
            query.isNotBlank() -> model.search(query)
            shownCategory == RECENT -> model.recent
            shownCategory == ALL -> model.apps
            else -> model.apps.filter { it.category == shownCategory }
        }
    private val result: String? get() = calculate(query)

    private fun start() {
        val sum = result
        if (sum != null) model.copy(Clip(sum)) else found.getOrNull(chosen)?.let(model::launch)
    }

    private val scroll = ScrollHandle()

    private fun choose(index: Int) {
        chosen = index.coerceIn(0, (found.size - 1).coerceAtLeast(0))
        // Only as far as it takes to see the chosen one.
        val top = chosen * ROW_HEIGHT
        if (top < scroll.scrollY) scroll.scrollToY(top)
        else if (top + ROW_HEIGHT > scroll.scrollY + ROWS * ROW_HEIGHT) scroll.scrollToY(top + ROW_HEIGHT - ROWS * ROW_HEIGHT)
    }

    private fun turn(step: Int) {
        val all = categories
        category = all[(all.indexOf(shownCategory) + step).mod(all.size)]
        chosen = 0
    }

    private val categories: List<String>
        get() = (if (model.recent.isEmpty()) listOf(ALL) else listOf(RECENT, ALL)) + model.apps.map { it.category }.distinct().sorted()

    override fun render(): Element {
        val palette = theme.palette
        val found = found
        return div {
            col(); gap(8.px); p(12.px); w(440.px)
            onKeyDown { event ->
                when (event.key) {
                    Keys.Down -> choose(chosen + 1)
                    Keys.Up -> choose(chosen - 1)
                    Keys.PageDown -> choose(chosen + ROWS)
                    Keys.PageUp -> choose(chosen - ROWS)
                    Keys.Tab -> if (query.isBlank()) turn(if (event.modifiers.shift) -1 else 1)
                    else -> event.propagate()
                }
            }
            searchField(query, placeholder = "Search applications, or calculate", onSubmit = { start() }, field = { includeComposition() }) { query = it; chosen = 0 }
            if (query.isBlank()) div {
                row(); wrap(); gap(5.px)
                for (name in categories) chip(name, selected = name == shownCategory) {
                    id("category-$name"); h(26.px); px(10.px); textSize(12.px)
                    onClick { category = name; chosen = 0 }
                }
            }
            result?.let { sum ->
                div {
                    id("result"); row(); itemsCenter(); gap(12.px); p(12.px); drop(12f); bg(palette.surfaceHover); cursorPointer()
                    text("= $sum") { size(18.px); flex1() }
                    muted("Enter copies it")
                    onClick { start() }
                }
            }
            if (found.isEmpty() && result == null) nothing(ShellIcons.Search, "Nothing found")
            if (found.isNotEmpty()) uniformList(found.size, ROW_HEIGHT.px, { h((ROW_HEIGHT * minOf(found.size, ROWS)).px); trackScroll(scroll) }) { index ->
                val app = found[index]
                div {
                    id(app.name + app.command)
                    row(); itemsCenter(); gap(12.px); px(8.px); h(ROW_HEIGHT.px); drop(12f); cursorPointer(); role(Role.MenuItem)
                    if (index == chosen) bg(palette.surfaceHover) else hover { bg(palette.surface) }
                    picture(model.system, app.icon, PictureKind.Kept, app.name, 30f)
                    div {
                        col(); flex1(); minW(0.px)
                        text(app.name) { ellipsis() }
                        if (app.comment.isNotEmpty()) muted(app.comment) { size(11.px); ellipsis() }
                    }
                    onClick { model.launch(app) }
                }
            }
        }
    }

    private companion object {
        const val ROWS = 8
        const val ROW_HEIGHT = 46f
        const val RECENT = "Recent"
        const val ALL = "All"
    }
}

/** What [sum] comes to, as text: `(2 + 3) * 4 / 1.5`; null for anything that is no sum. */
fun calculate(sum: String): String? {
    val text = sum.filterNot { it.isWhitespace() }.replace(',', '.').replace('×', '*').replace('÷', '/')
    // A lone number is something to search for.
    if (text.none { it.isDigit() } || text.drop(1).none { it in "+-*/^%" }) return null
    var at = 0
    fun fail(): Nothing = throw IllegalArgumentException()
    // Each level binds tighter than the one that calls it.
    var expression: () -> Double = { 0.0 }
    fun atom(): Double {
        if (at >= text.length) fail()
        if (text[at] == '-') { at++; return -atom() }
        if (text[at] == '(') { at++; return expression().also { if (text.getOrNull(at++) != ')') fail() } }
        val start = at
        while (at < text.length && (text[at].isDigit() || text[at] == '.')) at++
        return text.substring(start, at).toDoubleOrNull() ?: fail()
    }
    fun power(): Double {
        val base = atom()
        if (text.getOrNull(at) != '^') return base
        at++
        return kotlin.math.exp(kotlin.math.ln(base) * power())
    }
    fun product(): Double {
        var value = power()
        while (true) when (text.getOrNull(at)) {
            '*' -> { at++; value *= power() }
            '/' -> { at++; value /= power() }
            '%' -> { at++; value %= power() }
            else -> return value
        }
    }
    expression = {
        var value = product()
        while (at < text.length && text[at] in "+-") value += if (text[at++] == '+') product() else -product()
        value
    }
    val value = try { expression().also { if (at != text.length) fail() } } catch (_: IllegalArgumentException) { return null }
    if (value.isNaN() || value.isInfinite()) return null
    val rounded = kotlin.math.round(value * 1e8) / 1e8
    return if (rounded == kotlin.math.floor(rounded) && kotlin.math.abs(rounded) < 1e15) rounded.toLong().toString() else rounded.toString()
}
