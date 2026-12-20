package dev.kpui

import kotlin.math.abs

// ---------------------------------------------------------------------------------------------
// Popovers: menu, context menu, tooltip, dialog, sheet, drawer
// ---------------------------------------------------------------------------------------------
//
// All are popovers of kpui-core: painted above the page, placed against the element they are
// added to (their anchor), and controlled like inputs: `open` says whether one shows, `onClose`
// asks to hide it (Escape, a press outside, a chosen item), and the caller sets `open` again.

/** The scrim behind dialogs and sheets: a shade of black that dims the page. */
private fun scrimColor(): Color = Color.Black.withAlpha(if (theme.isDark) 0.55f else 0.35f)

/** The raised look of menus, dialogs and sheets. */
internal fun Div.raised(radius: Float) {
    val current = theme
    val palette = current.palette
    bg(palette.surface)
    border(current.metrics.borderWidth, palette.border)
    rounded(radius.px)
    textColor(palette.text)
    shadow(Color.Black.withAlpha(if (current.isDark) 0.45f else 0.16f), offsetY = 8.px, blur = 24.px)
}

/**
 * What a [menu]'s block adds items to. It is a [ParentElement] too, so anything else can go
 * between the items.
 */
@KpuiDsl
class MenuScope internal constructor(
    private val box: Div,
    private val close: () -> Unit,
) : ParentElement by box {
    /**
     * An entry that runs [onSelect] and closes the menu when it is clicked, or chosen with
     * Enter or Space. [shortcut] is shown on the right, as text; [danger] colours it like
     * [ButtonVariant.Danger].
     */
    fun item(
        label: String,
        shortcut: String? = null,
        enabled: Boolean = true,
        danger: Boolean = false,
        onSelect: () -> Unit,
    ): Div {
        val current = theme
        val palette = current.palette
        val metrics = current.metrics
        val entry = Div()
        val close = close
        entry.apply {
            row(); itemsCenter(); gap(24.px)
            h(metrics.controlHeight); px(10.px)
            rounded((metrics.radius.value - 2f).coerceAtLeast(0f).px)
            cursorPointer()
            focusable()
            enabled(enabled)
            role(Role.MenuItem)
            textColor(if (danger) palette.danger else palette.text)
            // Menus mark the entry under the pointer and the one the keys are on alike.
            hover { bg(palette.surfaceHover) }
            focusVisible { bg(palette.surfaceHover) }
            active { bg(palette.surfacePressed) }
            whenDisabled { opacity(0.45f) }
            // Grows to push the shortcut right, from its own width: the menu is as wide as its longest label.
            text(label) { grow() }
            if (shortcut != null) text(shortcut) { textColor(palette.textMuted); textSize((metrics.fontSize.value - 1f).px) }
            current.styles.apply(this, "menu.item")
            if (danger) current.styles.apply(this, "menu.item.danger")
            onClick {
                onSelect()
                close()
            }
        }
        return add(entry)
    }

    /**
     * An entry that sends [action] when it is chosen, to the element that had focus before the
     * menu opened ([Window.focusBehindPopovers]) and the elements around it, as its key would.
     * It is greyed out when no element there handles the action, and shows the first key the
     * keymap binds to it there ([Window.keyBindingsFor]). Both are decided when the menu is
     * built, that is when it opens. [label] is the action's by default ([Action.label]).
     */
    fun action(action: Action, label: String = action.label, danger: Boolean = false): Div {
        val window = Kpui.currentWindow()
        val from = window?.focusBehindPopovers
        val available = window?.isActionAvailable(action, from) ?: false
        val keys = window?.keyBindingsFor(action, from)?.firstOrNull()?.label()
        return item(label, keys, available, danger) {
            // Asked again now: focus is inside the menu, and the window is the one it opened in.
            window?.dispatch(action, window.focusBehindPopovers)
        }
    }

    /** A line between groups of items. */
    fun separator(): Div {
        val current = theme
        val line = Div()
        line.apply {
            h(current.metrics.borderWidth); my(4.px); mx(6.px); flexNone()
            bg(current.palette.border)
            current.styles.apply(this, "menu.separator")
        }
        return add(line)
    }

    /** A heading over a group of items. */
    fun section(title: String): Text {
        val current = theme
        return add(
            text(title) {
                px(10.px); py(6.px)
                textSize((current.metrics.fontSize.value - 2f).px)
                weight(FontWeight.SemiBold)
                textColor(current.palette.textMuted)
            },
        )
    }
}

/**
 * A menu that opens from the element it is added to, below it by default:
 *
 * ```
 * button("Sort") {
 *     onClick { sortOpen = !sortOpen }
 *     menu(sortOpen, onClose = { sortOpen = false }) {
 *         item("Newest first") { model.sort(Newest) }
 *         item("Oldest first") { model.sort(Oldest) }
 *     }
 * }
 * ```
 *
 * When it opens, focus goes to its first item (shown only if it opened by keyboard); Up and
 * Down move between the items, Enter or Space chooses, Escape or a press outside closes it,
 * and focus returns to where it was. [at] opens it at a point instead, see [contextMenu].
 *
 * Style rules: `menu` for the box, `menu.item`, `menu.item.danger` and `menu.separator`.
 */
fun menu(
    open: Boolean,
    onClose: () -> Unit,
    placement: Placement = Placement.BelowStart,
    at: Point? = null,
    style: Div.() -> Unit = {},
    items: MenuScope.() -> Unit,
): Popover = popover(open, onClose, placement, at) {
    val current = theme
    col(); p(4.px); minW(180.px)
    raised(current.metrics.radius.value + 2f)
    role(Role.Menu)
    onKeyDown { event ->
        when (event.key) {
            Keys.Down -> event.window.focusNext()
            Keys.Up -> event.window.focusPrevious()
            else -> event.propagate()
        }
    }
    current.styles.apply(this, "menu")
    style()
    MenuScope(this, onClose).items()
}.motion(theme.motion.menu)

/** Adds a [menu] to this element, its anchor. */
fun ParentElement.menu(
    open: Boolean,
    onClose: () -> Unit,
    placement: Placement = Placement.BelowStart,
    at: Point? = null,
    style: Div.() -> Unit = {},
    items: MenuScope.() -> Unit,
): Popover = add(dev.kpui.menu(open, onClose, placement, at, style, items))

/**
 * A [menu] at a point, shown while [at] is not `null`: where the element was right-clicked, or
 * its centre for Shift+F10.
 *
 * ```
 * var menuAt by state<Point?>(null)
 * ...
 * div {
 *     onContextMenu { menuAt = it.position }
 *     contextMenu(menuAt, onClose = { menuAt = null }) {
 *         item("Copy") { copy() }
 *     }
 * }
 * ```
 */
fun contextMenu(
    at: Point?,
    onClose: () -> Unit,
    style: Div.() -> Unit = {},
    items: MenuScope.() -> Unit,
): Popover = menu(at != null, onClose, Placement.BelowStart, at, style, items)

/** Adds a [contextMenu] to this element. */
fun ParentElement.contextMenu(
    at: Point?,
    onClose: () -> Unit,
    style: Div.() -> Unit = {},
    items: MenuScope.() -> Unit,
): Popover = add(dev.kpui.contextMenu(at, onClose, style, items))

/**
 * Shows [label] in a small bubble while the pointer rests on this element, after [delayMillis].
 * Returns the element, so that it chains.
 *
 * Style rule: `tooltip`.
 */
fun Div.tooltip(label: String, delayMillis: Long = 500, placement: Placement = Placement.AboveCenter): Div {
    popoverOnHover(delayMillis, placement) {
        val current = theme
        val palette = current.palette
        // The colours of the page, the other way round.
        bg(palette.text)
        textColor(palette.surface)
        px(8.px); py(4.px)
        rounded(current.metrics.radius)
        maxW(280.px)
        textSize((current.metrics.fontSize.value - 1f).px)
        text(label)
        current.styles.apply(this, "tooltip")
    }.motion(theme.motion.tooltip)
    return this
}

/**
 * A dialog in the middle of the window, over a scrim that dims the page and takes every press
 * there. A press on the scrim or Escape asks to close it (unless not [dismissible]); Tab stays
 * inside it, and when it closes focus returns to where it was. Put the buttons in [content]:
 *
 * ```
 * dialog(confirming, onClose = { confirming = false }, title = "Delete the file?") {
 *     caption("This cannot be undone.")
 *     div { row(); gap(8.px); justifyEnd()
 *         button("Cancel") { onClick { confirming = false } }
 *         button("Delete", ButtonVariant.Danger) { onClick { delete(); confirming = false } }
 *     }
 * }
 * ```
 *
 * It can be added anywhere; where only decides which elements keys and actions go on to.
 * Style rule: `dialog` for the box.
 */
fun dialog(
    open: Boolean,
    onClose: () -> Unit,
    title: String? = null,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): Popover = popover(
    open, onClose, Placement.Center, modal = true, scrimColor = scrimColor(), dismissible = dismissible,
) {
    val current = theme
    col(); gap(12.px); p(20.px); minW(280.px); maxW(480.px)
    raised(current.metrics.radius.value * 2f)
    role(Role.Dialog)
    if (title != null) heading(title, level = 3)
    current.styles.apply(this, "dialog")
    style()
    content()
}.motion(theme.motion.dialog)

/** Adds a [dialog] to this element. */
fun ParentElement.dialog(
    open: Boolean,
    onClose: () -> Unit,
    title: String? = null,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): Popover = add(dev.kpui.dialog(open, onClose, title, dismissible, style, content))

/**
 * A sheet along the bottom edge of the window, full width, over a scrim: the phone's way to
 * offer choices or a short form. It behaves like a [dialog] and keeps clear of the system's
 * navigation bar ([SystemAppearance.safeArea]). When [dismissible], a finger (or the mouse)
 * drags it down: past a quarter of its height, or flicked, it asks to close, and let go before
 * it glides back. A list inside scrolls instead, and a button the drag started on is not
 * pressed.
 *
 * Style rules: `sheet` for the box, `sheet.handle` for the bar at its top.
 */
fun sheet(
    open: Boolean,
    onClose: () -> Unit,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): Popover = popover(
    open, onClose, Placement.Bottom, modal = true, scrimColor = scrimColor(), dismissible = dismissible,
) {
    val current = theme
    val palette = current.palette
    col(); gap(12.px); p(16.px)
    pb((16f + SystemAppearance.safeArea.bottom).px)
    role(Role.Dialog)
    val corner = (current.metrics.radius.value * 3f).px
    raised(corner.value)
    // Square where it meets the window's edge.
    rounded(corner, corner, 0.px, 0.px)
    div {
        w(36.px); h(4.px); roundedFull(); selfCenter(); flexNone()
        bg(palette.borderStrong)
        current.styles.apply(this, "sheet.handle")
    }
    current.styles.apply(this, "sheet")
    style()
    content()
}.motion(theme.motion.sheet)

/** Adds a [sheet] to this element. */
fun ParentElement.sheet(
    open: Boolean,
    onClose: () -> Unit,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): Popover = add(dev.kpui.sheet(open, onClose, dismissible, style, content))

/**
 * A drawer along the left edge of the window, as tall as the window, over a scrim: the phone's
 * place for navigation, such as a project's files. 320 pixels wide, at most 85 % of the
 * window. It slides in when it opens and behaves like a [sheet]: a press on the scrim or Escape
 * asks to close it, and when [dismissible] a finger (or the mouse) drags it to the left; past a
 * quarter of its width, or flicked, it asks to close. It keeps clear of the status bar and a
 * cutout ([SystemAppearance.safeArea]). Open it with a button, or with [edgeSwipe] from the
 * window's left edge.
 *
 * Style rule: `drawer` for the box.
 */
fun drawer(
    open: Boolean,
    onClose: () -> Unit,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): Popover = popover(
    open, onClose, Placement.Start, modal = true, scrimColor = scrimColor(), dismissible = dismissible,
) {
    val current = theme
    val safe = SystemAppearance.safeArea
    col(); gap(8.px); w(320.px); maxW(85.percent)
    pt((12f + safe.top).px); pb((12f + safe.bottom).px); pl((12f + safe.left).px); pr(12.px)
    role(Role.Dialog)
    val corner = (current.metrics.radius.value * 3f).px
    raised(corner.value)
    // Square where it meets the window's edge.
    rounded(0.px, corner, corner, 0.px)
    current.styles.apply(this, "drawer")
    style()
    content()
}.motion(theme.motion.sheet)

/** Adds a [drawer] to this element. */
fun ParentElement.drawer(
    open: Boolean,
    onClose: () -> Unit,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): Popover = add(dev.kpui.drawer(open, onClose, dismissible, style, content))

/**
 * A strip along the left edge of the element it is added to, which should be positioned
 * (`relative()`) and as tall as the window: a finger that lands on it and moves to the right calls [onSwipe], as a
 * drawer opens from the edge of a phone app. The strip is [width] wide and invisible, lies
 * above the content, and a tap on it does nothing.
 *
 * With Android's gesture navigation a swipe from the edge means "back". An app may take at most
 * 200 dp of each edge from the system ([Div.systemGestureExclusion]), so the middle 200 dp of the
 * strip open the drawer there and the rest of the edge still goes back.
 */
fun edgeSwipe(width: Px = 16.px, onSwipe: () -> Unit): Div {
    val strip = Div()
    // Where the finger landed, and whether this press has opened the drawer already.
    var downX = 0f
    var downY = 0f
    var done = false
    strip.apply {
        id("edgeSwipe")
        absolute(); left(0.px); top(0.px); bottom(0.px); w(width)
        col(); justifyCenter()
        div { w(width); h(EDGE_SWIPE_EXCLUSION); maxH(100.percent); systemGestureExclusion() }
        onMouseDown { event ->
            downX = event.position.x
            downY = event.position.y
            done = false
        }
        onMouseMove { event ->
            if (!event.isDragging || done) return@onMouseMove
            val dx = event.position.x - downX
            if (dx > EDGE_SWIPE_SLOP && dx > abs(event.position.y - downY)) {
                done = true
                event.window.holdPress()
                onSwipe()
            }
        }
    }
    return strip
}

/** Adds an [edgeSwipe] strip to this element. */
fun ParentElement.edgeSwipe(width: Px = 16.px, onSwipe: () -> Unit): Div = add(dev.kpui.edgeSwipe(width, onSwipe))

/** How far a finger moves to the right from the edge before [edgeSwipe] calls its action. */
private const val EDGE_SWIPE_SLOP = 24f

/** How much of an edge Android lets an app keep from its back gesture. */
private val EDGE_SWIPE_EXCLUSION = 200.px

/**
 * What a [menuBar]'s block adds menus to. It is a [ParentElement] too, so anything else can go
 * into the bar, after the menus or between them.
 */
@KpuiDsl
class MenuBarScope internal constructor(
    private val bar: Div,
    private val open: String?,
    private val onOpen: (String?) -> Unit,
) : ParentElement by bar {
    private val titles = ArrayList<String>()

    /**
     * A menu in the bar under [title], which must be unique in the bar. Its [items] are built
     * only while it is open, so actions there are greyed out and show their keys for the focus
     * of that moment ([MenuScope.action]).
     */
    fun menu(title: String, items: MenuScope.() -> Unit): Div {
        val current = theme
        val palette = current.palette
        val metrics = current.metrics
        titles.add(title)
        val titles = titles
        val open = open
        val onOpen = onOpen
        val isOpen = open == title
        val entry = Div()
        entry.apply {
            id(title)
            row(); itemsCenter()
            h((metrics.controlHeight.value - 4f).px); px(10.px)
            rounded((metrics.radius.value - 2f).coerceAtLeast(0f).px)
            cursorPointer()
            // Its commands are for what has focus, so a press here does not take it.
            keepFocus()
            role(Role.MenuItem)
            if (isOpen) bg(palette.surfacePressed)
            hover { bg(if (isOpen) palette.surfacePressed else palette.surfaceHover) }
            text(title)
            current.styles.apply(this, "menubar.item")
            if (isOpen) current.styles.apply(this, "menubar.item.open")
            onClick { onOpen(if (isOpen) null else title) }
            // As in a desktop menu bar: while one menu is open, pointing at another opens it.
            onHover { inside -> if (inside && open != null && !isOpen) onOpen(title) }
            // Keys the open menu does not use come here, from inside it: Left and Right go to
            // the neighbouring menus.
            onKeyDown { event ->
                val index = titles.indexOf(title)
                when (event.key) {
                    Keys.Left -> onOpen(titles[(index - 1 + titles.size) % titles.size])
                    Keys.Right -> onOpen(titles[(index + 1) % titles.size])
                    else -> event.propagate()
                }
            }
            menu(isOpen, onClose = { onOpen(null) }, items = items)
        }
        return add(entry)
    }
}

/**
 * A row of menus along the top of a window or a panel, as desktop applications have, whose
 * entries are usually [MenuScope.action]s:
 *
 * ```
 * var openMenu by state<String?>(null)
 * ...
 * menuBar(openMenu, onOpen = { openMenu = it }) {
 *     menu("File") {
 *         action(NewFile)
 *         action(Save)
 *     }
 *     menu("Edit") {
 *         action(Undo)
 *         action(Redo)
 *     }
 * }
 * ```
 *
 * Controlled like an input: [open] is the title of the open menu or `null`, and [onOpen] asks
 * to change it. A click on a title opens its menu or closes it; while one is open, pointing at
 * another title or pressing Left or Right moves to that menu. Pressing a title does not move
 * focus, so the actions in the menus go to what was focused before. Native menu bars (macOS)
 * are not used.
 *
 * Style rules: `menubar` for the bar, `menubar.item` and `menubar.item.open` for the titles,
 * and those of [menu] for the menus.
 */
fun menuBar(
    open: String?,
    onOpen: (String?) -> Unit,
    style: Div.() -> Unit = {},
    menus: MenuBarScope.() -> Unit,
): Div {
    val current = theme
    val bar = Div()
    bar.apply {
        row(); itemsCenter(); gap(2.px); px(4.px); py(2.px); flexNone()
        textColor(current.palette.text)
        current.styles.apply(this, "menubar")
        style()
    }
    MenuBarScope(bar, open, onOpen).menus()
    return bar
}

/** Adds a [menuBar] to this element. */
fun ParentElement.menuBar(
    open: String?,
    onOpen: (String?) -> Unit,
    style: Div.() -> Unit = {},
    menus: MenuBarScope.() -> Unit,
): Div = add(dev.kpui.menuBar(open, onOpen, style, menus))
