package dev.kpui

import kotlin.math.max
import kotlin.math.min

// Panes, tabs and trees: what an application of several areas is built from, an IDE above all
// (roadmap E2), and anything with a sidebar, documents side by side or a folder hierarchy.

/** The width (or height) a split pane's divider takes; the line in it is one pixel. */
private const val DIVIDER = 5f

/** How far an arrow key moves a focused divider. */
private const val DIVIDER_STEP = 16f

/**
 * Two panes side by side, or one above the other with [vertical], and a divider between them
 * that a mouse or a finger drags. It is controlled: [size] is how wide (or tall) the [first]
 * pane is, in logical pixels, and [onResize] reports where the divider was dragged to, kept
 * between [minSize] and [maxSize]; keep it in a `state` property and assign it there. The
 * [second] pane takes the rest. A focused divider moves with the arrow keys. Style rules:
 * `splitpane`, `splitpane.divider`.
 *
 * ```
 * var sidebar by state(240f)
 * splitPane(sidebar, { sidebar = it }, first = { text("Files") }, second = { text("Editor") })
 * ```
 */
fun splitPane(
    size: Float,
    onResize: (Float) -> Unit,
    vertical: Boolean = false,
    minSize: Float = 80f,
    maxSize: Float = Float.POSITIVE_INFINITY,
    style: Div.() -> Unit = {},
    first: Div.() -> Unit,
    second: Div.() -> Unit,
): Div =
    buildSplitPane(size, onResize, vertical, minSize, maxSize, style, first, second)

private fun buildSplitPane(
    size: Float,
    onResize: (Float) -> Unit,
    vertical: Boolean,
    minSize: Float,
    maxSize: Float,
    style: Div.() -> Unit,
    first: Div.() -> Unit,
    second: Div.() -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val shown = size.coerceIn(minSize, max(minSize, maxSize))
    fun resize(to: Float) {
        val next = to.coerceIn(minSize, max(minSize, maxSize))
        if (next != size) onResize(next)
    }
    val pane = Div()
    pane.apply {
        if (vertical) col() else row()
        flex1(); minW(0.px); minH(0.px)
        val head = Div()
        head.apply {
            col(); shrink0(); minW(0.px); minH(0.px); overflowHidden()
            if (vertical) h(shown.px) else w(shown.px)
            first()
        }
        add(head)
        val divider = Div()
        divider.apply {
            id("divider")
            shrink0(); focusable()
            if (vertical) { h(DIVIDER.px); col(); justifyCenter(); cursor(Cursor.ResizeVertical) }
            else { w(DIVIDER.px); row(); justifyCenter(); cursor(Cursor.ResizeHorizontal) }
            role(Role.Slider); label("Resize")
            val line = Div()
            line.apply {
                bg(palette.border)
                if (vertical) h(1.px) else w(1.px)
            }
            add(line)
            hover { bg(palette.surfaceHover) }
            focus { bg(palette.focusRing) }
            // Where the pointer is, from where the divider's middle is now: the bounds belong to
            // the layout this [size] made, so this works for every move of one long drag.
            fun follow(event: MouseEvent) {
                val pointer = if (vertical) event.position.y else event.position.x
                val middle = if (vertical) event.bounds.y + event.bounds.height / 2f else event.bounds.x + event.bounds.width / 2f
                resize(shown + (pointer - middle))
            }
            onMouseMove { event -> if (event.isDragging) follow(event) else event.propagate() }
            onKeyDown { event ->
                val back = if (vertical) Keys.Up else Keys.Left
                val on = if (vertical) Keys.Down else Keys.Right
                when (event.key) {
                    back -> resize(shown - DIVIDER_STEP)
                    on -> resize(shown + DIVIDER_STEP)
                    else -> event.propagate()
                }
            }
            current.styles.apply(this, "splitpane.divider")
        }
        add(divider)
        val tail = Div()
        tail.apply {
            col(); flex1(); minW(0.px); minH(0.px); overflowHidden()
            second()
        }
        add(tail)
        current.styles.apply(this, "splitpane")
        style()
    }
    return pane
}

/** Adds a [splitPane]. */
fun ParentElement.splitPane(
    size: Float,
    onResize: (Float) -> Unit,
    vertical: Boolean = false,
    minSize: Float = 80f,
    maxSize: Float = Float.POSITIVE_INFINITY,
    style: Div.() -> Unit = {},
    first: Div.() -> Unit,
    second: Div.() -> Unit,
): Div = add(buildSplitPane(size, onResize, vertical, minSize, maxSize, style, first, second))

/**
 * A row of [tab]s over what they switch between, as an editor's open files: it scrolls
 * sideways when they do not fit. Style rule: `tabbar`.
 *
 * With the keyboard, Tab stops at every tab, Left and Right move the focus to the one beside it
 * and Home and End to the first and the last; Enter or Space selects it.
 *
 * ```
 * tabBar {
 *     for ((i, name) in files.withIndex()) {
 *         tab(name, selected = i == active, onClose = { close(i) }) { active = i }
 *     }
 * }
 * ```
 */
fun tabBar(style: Div.() -> Unit = {}, block: Div.() -> Unit): Div =
    buildTabBar(style, block)

private fun buildTabBar(style: Div.() -> Unit, block: Div.() -> Unit): Div {
    val current = theme
    return provide(CurrentTabs, TabPlace()) {
        row(); itemsEnd(); shrink0(); overflowXScroll()
        bg(current.palette.window)
        borderB(current.metrics.borderWidth); borderColor(current.palette.border)
        role(Role.TabList)
        block()
        current.styles.apply(this, "tabbar")
        style()
    }
}

/** The [tabBar] a [tab] is in, from which it learns how many there are beside it. */
private class TabPlace {
    /** How many tabs there are so far. */
    var tabs = 0

    // Inherited values are compared to see whether a view inside has to render again: one bar is
    // as good as another.
    override fun equals(other: Any?): Boolean = other is TabPlace

    override fun hashCode(): Int = 0
}

private val CurrentTabs = Inherited("tabs") { TabPlace() }

/** Adds a [tabBar]. */
fun ParentElement.tabBar(style: Div.() -> Unit = {}, block: Div.() -> Unit): Div = add(buildTabBar(style, block))

/**
 * One tab of a [tabBar]: its [label], underlined in the accent colour while [selected], with a
 * dot after it when [modified] (unsaved changes, say). A click, Enter or Space calls [onSelect];
 * with [onClose] it has a close button, and a click of the middle button closes it too. The keys
 * that go from tab to tab are the [tabBar]'s. Style
 * rules: `tab`, `tab.selected`, `tab.close`.
 */
fun tab(
    label: String,
    selected: Boolean,
    modified: Boolean = false,
    onClose: (() -> Unit)? = null,
    style: Div.() -> Unit = {},
    onSelect: () -> Unit,
): Div =
    buildTab(label, selected, modified, onClose, style, onSelect)

private fun buildTab(
    label: String,
    selected: Boolean,
    modified: Boolean = false,
    onClose: (() -> Unit)? = null,
    style: Div.() -> Unit = {},
    onSelect: () -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val place = CurrentTabs.current
    val index = place.tabs++
    val item = Div()
    item.apply {
        row(); itemsCenter(); gap(6.px); shrink0()
        h((current.metrics.controlHeight.value + 2f).px)
        pl(12.px); pr(if (onClose != null) 6.px else 12.px)
        borderB(2.px); borderColor(if (selected) palette.accent else Color.Transparent)
        textColor(if (selected) palette.text else palette.textMuted)
        cursorPointer()
        focusable()
        role(Role.Tab); label(if (modified) "$label, modified" else label); selected(selected)
        hover { bg(palette.surfaceHover); textColor(palette.text) }
        text(label) { maxLines(1) }
        if (modified) text("•") { textColor(palette.accent) }
        // A halo around it would be cut off by the bar, which scrolls, and lie under the next tab.
        focusVisible { bg(palette.focusRing) }
        onKeyDown { event ->
            when (event.key) {
                Keys.Right -> if (index < place.tabs - 1) event.window.focusNext()
                Keys.Left -> if (index > 0) event.window.focusPrevious()
                Keys.Home -> repeat(index) { event.window.focusPrevious() }
                Keys.End -> repeat(place.tabs - 1 - index) { event.window.focusNext() }
                else -> event.propagate()
            }
        }
        onClick { onSelect() }
        if (onClose != null) {
            onMouseDown { event -> if (event.button == MouseButton.Middle) onClose() else event.propagate() }
            val close = Div()
            close.apply {
                id("close"); keepFocus()
                w(20.px); h(20.px); center(); rounded(4.px)
                textColor(palette.textMuted)
                role(Role.Button); label("Close $label")
                hover { bg(palette.surfacePressed); textColor(palette.text) }
                text("×")
                onClick { onClose() }
                current.styles.apply(this, "tab.close")
            }
            add(close)
        }
        current.styles.apply(this, "tab")
        if (selected) current.styles.apply(this, "tab.selected")
        style()
    }
    return item
}

/** Adds a [tab]. */
fun ParentElement.tab(
    label: String,
    selected: Boolean,
    modified: Boolean = false,
    onClose: (() -> Unit)? = null,
    style: Div.() -> Unit = {},
    onSelect: () -> Unit,
): Div = add(buildTab(label, selected, modified, onClose, style, onSelect))

/**
 * A row of a [tree]: the entry [key] (a path, an id), what it shows, how deep it is, and whether
 * it has children ([expandable]) that show below it now ([expanded]). The caller flattens its
 * hierarchy into the rows that show, so a tree of any size costs only its visible rows.
 */
class TreeRow(
    val key: Any,
    val label: String,
    val depth: Int,
    val expandable: Boolean = false,
    val expanded: Boolean = false,
) {
    override fun toString(): String = "TreeRow($key, depth=$depth${if (expandable) if (expanded) ", expanded" else ", collapsed" else ""})"
}

/**
 * A tree of [rows], as a project's files: only the rows in view become elements. A click
 * selects a row ([onSelect]) and a double click opens it ([onOpen]), or folds it when it is
 * [TreeRow.expandable] ([onToggle]), as a click on its arrow does; a finger's tap opens or folds
 * at once, as on a phone. The keys work as in a file
 * manager: Up and Down move the selection, Right unfolds or goes to the first child, Left folds
 * or goes to the parent, Enter opens or folds, Home and End go to the ends. Style rules: `tree`,
 * `tree.row`, `tree.row.selected`; [row] adds to a row's look, after its label.
 *
 * ```
 * tree(rows, selected, onSelect = { selected = it.key }, onToggle = { toggle(it) }, onOpen = { open(it) })
 * ```
 */
fun tree(
    rows: List<TreeRow>,
    selected: Any?,
    onSelect: (TreeRow) -> Unit,
    onToggle: (TreeRow) -> Unit,
    onOpen: (TreeRow) -> Unit = {},
    rowHeight: Px = 26.px,
    style: Div.() -> Unit = {},
    row: (Div.(TreeRow) -> Unit)? = null,
): UniformList =
    buildTree(rows, selected, onSelect, onToggle, onOpen, rowHeight, style, row)

private fun buildTree(
    rows: List<TreeRow>,
    selected: Any?,
    onSelect: (TreeRow) -> Unit,
    onToggle: (TreeRow) -> Unit,
    onOpen: (TreeRow) -> Unit,
    rowHeight: Px,
    style: Div.() -> Unit,
    row: (Div.(TreeRow) -> Unit)?,
): UniformList {
    val current = theme
    val palette = current.palette
    val height = rowHeight.value
    val chosen = rows.indexOfFirst { it.key == selected }
    // One per tree element: the list attaches it when it is painted, after this render.
    val scroll = ScrollHandle()
    fun reveal(index: Int, viewport: Float) {
        val top = index * height
        when {
            top < scroll.scrollY -> scroll.scrollToY(top)
            top + height > scroll.scrollY + viewport -> scroll.scrollToY(top + height - viewport)
        }
    }
    fun select(index: Int, viewport: Float) {
        if (index !in rows.indices) return
        onSelect(rows[index])
        reveal(index, viewport)
    }
    fun parentOf(index: Int): Int {
        val depth = rows[index].depth
        var i = index - 1
        while (i >= 0 && rows[i].depth >= depth) i--
        return i
    }
    return uniformList(rows.size, rowHeight, block = {
        id("tree")
        focusable(); trackScroll(scroll); role(Role.Tree)
        onKeyDown { event ->
            val viewport = event.bounds.height
            val at = chosen
            val here = rows.getOrNull(at)
            when (event.key) {
                Keys.Down -> select(if (at < 0) 0 else min(at + 1, rows.lastIndex), viewport)
                Keys.Up -> select(if (at < 0) 0 else max(at - 1, 0), viewport)
                Keys.Home -> select(0, viewport)
                Keys.End -> select(rows.lastIndex, viewport)
                Keys.Right -> when {
                    here == null -> event.propagate()
                    here.expandable && !here.expanded -> onToggle(here)
                    here.expandable && rows.getOrNull(at + 1)?.depth == here.depth + 1 -> select(at + 1, viewport)
                    else -> {}
                }
                Keys.Left -> when {
                    here == null -> event.propagate()
                    here.expandable && here.expanded -> onToggle(here)
                    else -> parentOf(at).let { if (it >= 0) select(it, viewport) }
                }
                Keys.Enter -> when {
                    here == null -> event.propagate()
                    here.expandable -> onToggle(here)
                    else -> onOpen(here)
                }
                else -> event.propagate()
            }
        }
        current.styles.apply(this, "tree")
        style()
    }) { index ->
        val entry = rows[index]
        val isSelected = index == chosen
        id(entry.key)
        row(); itemsCenter(); gap(4.px); h(rowHeight); minW(100.percent)
        pl((6f + entry.depth * 16f).px); pr(8.px)
        textColor(palette.text)
        if (isSelected) bg(palette.selection) else hover { bg(palette.surfaceHover) }
        // What the row is to a screen reader: its arrow is said as "expanded" or "collapsed", the
        // selected row is where the tree's focus is.
        role(Role.TreeItem); level(entry.depth + 1); selected(isSelected)
        if (entry.expandable) expanded(entry.expanded)
        val arrow = Div()
        arrow.apply {
            w(16.px); h(16.px); center(); shrink0()
            textColor(palette.textMuted)
            // Drawn for the eye only: an empty label keeps the arrow out of the row's name.
            label("")
            if (entry.expandable) {
                text(if (entry.expanded) "▾" else "▸")
                // A finger's tap folds the row when it lifts, wherever it lands (below).
                onMouseDown { event ->
                    if (event.pointer == PointerKind.Touch || event.button != MouseButton.Left) event.propagate()
                    else { onSelect(entry); onToggle(entry) }
                }
            }
        }
        add(arrow)
        text(entry.label) { maxLines(1) }
        onMouseDown { event ->
            // Any button selects, so that a menu is about the row it was opened on.
            onSelect(entry)
            if (event.clickCount == 2 && event.button == MouseButton.Left && event.pointer != PointerKind.Touch) {
                if (entry.expandable) onToggle(entry) else onOpen(entry)
            }
            // The press goes on to the list, which takes the focus and with it the keys.
            event.propagate()
        }
        // A finger opens or folds with one tap, as a phone's file manager does; on lifting, so a
        // press that becomes a scroll does neither.
        onClick { event ->
            if (event.pointer != PointerKind.Touch) event.propagate()
            else if (entry.expandable) onToggle(entry) else onOpen(entry)
        }
        row?.invoke(this, entry)
        current.styles.apply(this, "tree.row")
        if (isSelected) current.styles.apply(this, "tree.row.selected")
    }
}

/** Adds a [tree]. */
fun ParentElement.tree(
    rows: List<TreeRow>,
    selected: Any?,
    onSelect: (TreeRow) -> Unit,
    onToggle: (TreeRow) -> Unit,
    onOpen: (TreeRow) -> Unit = {},
    rowHeight: Px = 26.px,
    style: Div.() -> Unit = {},
    row: (Div.(TreeRow) -> Unit)? = null,
): UniformList = add(buildTree(rows, selected, onSelect, onToggle, onOpen, rowHeight, style, row))
