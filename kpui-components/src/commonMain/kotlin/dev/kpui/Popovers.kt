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
    corners(radius.px)
    textColor(palette.text)
    shadow(Color.Black.withAlpha(if (current.isDark) 0.45f else 0.16f), offsetY = 8.px, blur = 24.px)
}

/**
 * What a [menu]'s block adds items to. It is a [ParentElement] too, so anything else can go
 * between the items.
 *
 * An entry can have a mnemonic, a letter of its label that chooses it while the menu is open:
 * `item("Rename", mnemonic = 'n')` underlines the "n", and pressing N runs the entry as a click
 * does. Letters are compared without their case; one that is not in the label still works and
 * shows nowhere. Give each entry of a menu its own.
 *
 * An entry can have a picture in front of its label, drawn by a block: a vector icon takes the
 * entry's colour, and an [Img] its own. A menu looks best when all its entries have one or none:
 *
 * ```
 * item("Rename", icon = { icon(PENCIL) { size(18.px); stroke(2f) } }) { rename() }
 * item("Photos", icon = { img(photos) { size(20.px) } }) { open(photos) }
 * ```
 */
@KpuiDsl
class MenuScope internal constructor(
    private val box: Div,
    private val close: () -> Unit,
) : ParentElement by box {
    // What the letters of this menu do, by the lower-case letter.
    private var mnemonics: HashMap<Char, (Window) -> Unit>? = null

    /** Runs the entry whose mnemonic [event] is; `false` when it is none, so the key goes on. */
    internal fun choose(event: KeyEvent): Boolean {
        val key = event.key
        val modifiers = event.modifiers
        if (key.length != 1 || modifiers.primary || modifiers.alt) return false
        val run = mnemonics?.get(key[0].lowercaseChar()) ?: return false
        run(event.window)
        return true
    }

    /** The row every kind of entry is: [icon], its label with the mnemonic marked, and [trailing] at the right. */
    private fun entry(
        label: String,
        enabled: Boolean,
        danger: Boolean,
        mnemonic: Char?,
        icon: (Div.() -> Unit)?,
        trailing: Div.() -> Unit,
    ): Div {
        val current = theme
        val palette = current.palette
        val metrics = current.metrics
        val entry = Div()
        entry.apply {
            row(); itemsCenter(); gap(MENU_GAP.px)
            h(metrics.controlHeight); px(10.px)
            corners((metrics.radius.value - 2f).coerceAtLeast(0f).px)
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
            if (icon != null) {
                div {
                    row(); itemsCenter(); justifyCenter(); flexNone(); minW(MENU_ICON_SIDE.px)
                    // Closer to the label than the shortcut on its other side.
                    mr((MENU_ICON_GAP - MENU_GAP).px)
                    icon()
                    current.styles.apply(this, "menu.icon")
                }
            }
            // Grows to push the shortcut right, from its own width: the menu is as wide as its longest label.
            text(label) {
                grow()
                val at = if (mnemonic == null) -1 else label.indexOf(mnemonic, ignoreCase = true)
                if (at >= 0) underline(at, at + 1)
            }
            trailing()
            current.styles.apply(this, "menu.item")
            if (danger) current.styles.apply(this, "menu.item.danger")
        }
        return entry
    }

    private fun onLetter(mnemonic: Char?, enabled: Boolean, run: (Window) -> Unit) {
        if (mnemonic == null || !enabled) return
        val letters = mnemonics ?: HashMap<Char, (Window) -> Unit>().also { mnemonics = it }
        // The first entry keeps a letter that two were given.
        if (mnemonic.lowercaseChar() !in letters) letters[mnemonic.lowercaseChar()] = run
    }

    /**
     * An entry that runs [onSelect] and closes the menu when it is clicked, or chosen with
     * Enter or Space. [shortcut] is shown on the right, as text; [danger] colours it like
     * [ButtonVariant.Danger]; [mnemonic] is the letter that chooses it and [icon] draws a
     * picture in front of the label, see [MenuScope].
     */
    fun item(
        label: String,
        shortcut: String? = null,
        enabled: Boolean = true,
        danger: Boolean = false,
        mnemonic: Char? = null,
        icon: (Div.() -> Unit)? = null,
        onSelect: () -> Unit,
    ): Div {
        val current = theme
        val close = close
        val entry = entry(label, enabled, danger, mnemonic, icon) {
            if (shortcut != null) {
                text(shortcut) {
                    textColor(current.palette.textMuted)
                    textSize((current.metrics.fontSize.value - 1f).px)
                }
            }
        }
        entry.onClick {
            onSelect()
            close()
        }
        onLetter(mnemonic, enabled) {
            onSelect()
            close()
        }
        return add(entry)
    }

    /**
     * An entry that sends [action] when it is chosen, to the element that had focus before the
     * menu opened ([Window.focusBehindPopovers]) and the elements around it, as its key would.
     * It is greyed out when no element there handles the action, and shows the first key the
     * keymap binds to it there ([Window.keyBindingsFor]). Both are decided when the menu is
     * built, that is when it opens. [label] is the action's by default ([Action.label]);
     * [mnemonic] is the letter that chooses it and [icon] draws a picture in front of the label,
     * see [MenuScope].
     */
    fun action(
        action: Action,
        label: String = action.label,
        danger: Boolean = false,
        mnemonic: Char? = null,
        icon: (Div.() -> Unit)? = null,
    ): Div {
        val window = Kpui.currentWindow()
        val from = window?.focusBehindPopovers
        val available = window?.isActionAvailable(action, from) ?: false
        val keys = window?.keyBindingsFor(action, from)?.firstOrNull()?.label()
        return item(label, keys, available, danger, mnemonic, icon) {
            // Asked again now: focus is inside the menu, and the window is the one it opened in.
            window?.dispatch(action, window.focusBehindPopovers)
        }
    }

    /**
     * An entry that opens a menu of its own beside it, as "Open recent" or "Move to" do:
     *
     * ```
     * menu(open, onClose = { open = false }) {
     *     item("Rename") { rename() }
     *     submenu("Move to") {
     *         for (folder in folders) item(folder.name) { move(folder) }
     *     }
     * }
     * ```
     *
     * It opens when the pointer rests on the entry, when the entry is clicked, and with Right,
     * Enter or Space, which move into it; Left or Escape go back to the entry. Choosing an
     * entry in it closes the whole menu. It needs no state from its caller: the window keeps
     * whether it shows ([popoverOnHover]). Submenus can hold submenus. [mnemonic] is the letter
     * that opens it and [icon] draws a picture in front of the label, see [MenuScope].
     *
     * Style rules: those of [menu], and `menu.submenu` for the entry's arrow.
     */
    fun submenu(
        label: String,
        enabled: Boolean = true,
        mnemonic: Char? = null,
        icon: (Div.() -> Unit)? = null,
        items: MenuScope.() -> Unit,
    ): Div {
        val current = theme
        val palette = current.palette
        val close = close
        val entry = entry(label, enabled, false, mnemonic, icon) {
            div {
                flexNone(); textColor(palette.textMuted)
                icon(Icons.ChevronRight) { size(14.px); stroke(2f) }
                current.styles.apply(this, "menu.submenu")
            }
        }
        // A disabled entry opens nothing, by the pointer as little as by a key.
        if (!enabled) return add(entry)
        // Set once the popover is made; its box's handlers run later.
        var shown: Popover? = null
        // Right from an entry inside goes on to a menu bar; Right on this entry opens.
        var fromInside = false
        val sub = entry.popoverOnHover(SUBMENU_DELAY_MILLIS, Placement.RightStart, gap = 2f, lingerMillis = SUBMENU_LINGER_MILLIS) {
            val scope = MenuScope(this, close)
            menuBox(current)
            onKeyDown { event ->
                when {
                    event.key == Keys.Down -> event.window.focusNext()
                    event.key == Keys.Up -> event.window.focusPrevious()
                    event.key == Keys.Left || event.key == Keys.Escape -> shown?.hide(event.window)
                    scope.choose(event) -> Unit
                    else -> {
                        fromInside = true
                        event.propagate()
                    }
                }
            }
            scope.items()
        }.motion(current.motion.menu)
        shown = sub
        entry.onClick { event -> sub.show(event.window, focus = true) }
        entry.onKeyDown { event ->
            val inside = fromInside
            fromInside = false
            if (event.key == Keys.Right && !inside) sub.show(event.window, focus = true) else event.propagate()
        }
        onLetter(mnemonic, enabled) { window -> sub.show(window, focus = true) }
        return add(entry)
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

// Between an entry's label and its shortcut, between its icon and the label, and the room an icon
// has at least, so that labels stand under each other beside icons of different widths.
private const val MENU_GAP = 24f
private const val MENU_ICON_GAP = 12f
private const val MENU_ICON_SIDE = 20f

/** How long the pointer rests on a submenu's entry before it opens: passing over it opens nothing. */
private const val SUBMENU_DELAY_MILLIS = 150L

/**
 * How long a submenu stays after the pointer left it and its entry: the way from the entry to
 * an entry further down in the submenu crosses the entries between.
 */
private const val SUBMENU_LINGER_MILLIS = 250L

/** The look of a menu's box, the same for a submenu. */
private fun Div.menuBox(current: Theme) {
    col(); p(4.px); minW(180.px)
    raised(current.metrics.radius.value + 2f)
    role(Role.Menu)
    current.styles.apply(this, "menu")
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
 * Down move between the items, Enter or Space chooses, the letter of an entry's mnemonic
 * chooses that entry ([MenuScope]), Escape or a press outside closes it, and focus returns to
 * where it was. [MenuScope.submenu] hangs a menu from an entry. [at] opens it at a point
 * instead, see [contextMenu].
 *
 * Style rules: `menu` for the box, `menu.item`, `menu.item.danger`, `menu.icon` for the
 * room of an entry's icon and `menu.separator`.
 */
fun menu(
    open: Boolean,
    onClose: () -> Unit,
    placement: Placement = Placement.BelowStart,
    at: Point? = null,
    style: Div.() -> Unit = {},
    items: MenuScope.() -> Unit,
): Popover = popover(open, onClose, placement, at) {
    val scope = MenuScope(this, onClose)
    menuBox(theme)
    onKeyDown { event ->
        when {
            event.key == Keys.Down -> event.window.focusNext()
            event.key == Keys.Up -> event.window.focusPrevious()
            scope.choose(event) -> Unit
            else -> event.propagate()
        }
    }
    style()
    scope.items()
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
        corners(current.metrics.radius)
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
 * It can be added anywhere; where only decides which elements keys and actions go on to. What
 * is taller than the window, beside the keyboard for one, scrolls inside the box.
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
    // A phone held sideways with its keyboard open leaves less height than a form needs.
    overflowYScroll()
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
 * What a [confirmDialog] asks before something is done: the question ([title]), a line on what
 * happens ([detail], or `null` where the question says it all), the button that does it
 * ([action], named after what it does rather than "OK") and what it does ([run]).
 *
 * With [danger], as for everything that is lost afterwards, the button is a
 * [ButtonVariant.Danger] one, otherwise a [ButtonVariant.Primary]. [cancel] names the button
 * that leaves things as they are.
 */
class Confirmation(
    val title: String,
    val detail: String?,
    val action: String,
    val danger: Boolean = true,
    val cancel: String = "Cancel",
    val run: () -> Unit,
)

/**
 * Asks before something is done, in a [dialog], while [asking] is not `null`. [onClose] sets it
 * back to `null`: after the cancel button, a press beside the dialog or Escape, and right before
 * [Confirmation.run], which can therefore ask the next question. One property and one dialog
 * serve every question of a view:
 *
 * ```
 * var asking by state<Confirmation?>(null)
 * ...
 * button("Delete") {
 *     onClick { asking = Confirmation("Delete the note?", "It cannot be brought back.", "Delete") { delete(note) } }
 * }
 * confirmDialog(asking, onClose = { asking = null })
 * ```
 *
 * The focus starts on the cancel button, so Enter alone does nothing that is lost. The buttons
 * have the ids `confirm-cancel` and `confirm-action`.
 *
 * Style rule: `dialog` for the box.
 */
fun confirmDialog(asking: Confirmation?, onClose: () -> Unit, style: Div.() -> Unit = {}): Popover =
    dialog(asking != null, onClose, asking?.title, style = style) {
        if (asking != null) {
            // Its own weight: added to a button, the dialog would take over the button's.
            if (asking.detail != null) text(asking.detail) { weight(FontWeight.Normal); color(theme.palette.textMuted) }
            div {
                // Two long names on a narrow phone, or large text: one button under the other.
                row(); wrap(); gap(8.px); justifyEnd()
                button(asking.cancel) { id("confirm-cancel"); onClick { onClose() } }
                button(asking.action, if (asking.danger) ButtonVariant.Danger else ButtonVariant.Primary) {
                    id("confirm-action")
                    onClick {
                        onClose()
                        asking.run()
                    }
                }
            }
        }
    }

/** Adds a [confirmDialog] to this element. */
fun ParentElement.confirmDialog(asking: Confirmation?, onClose: () -> Unit, style: Div.() -> Unit = {}): Popover =
    add(dev.kpui.confirmDialog(asking, onClose, style))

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
    current.metrics.radii(corner.value).let { rounded(it.topLeft.px, it.topRight.px, 0.px, 0.px) }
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
    current.metrics.radii(corner.value).let { rounded(0.px, it.topRight.px, it.bottomRight.px, 0.px) }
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
 * A page of its own over the whole window, from edge to edge: settings over whatever is open, a
 * form that is not to be left by a tap beside it. For what an app only visits; screens that
 * follow each other belong in a [navHost]. It behaves like a [dialog]: nothing under it can be
 * used, focus moves into it and back, Tab stays in it, and Escape or the system's back action
 * asks to close it when [dismissible]. Menus and dialogs opened from it lie above it.
 *
 * It is a column in the window's colour and keeps clear of the system's bars
 * ([SystemAppearance.safeArea]); a page that draws under them says `p(0.px)` in [style].
 *
 * Style rule: `page` for the box.
 *
 * ```
 * page(settingsOpen, onClose = { settingsOpen = false }) {
 *     topBar("Settings", onBack = { settingsOpen = false })
 *     // ...
 * }
 * ```
 */
fun page(
    open: Boolean,
    onClose: () -> Unit,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): Popover = popover(open, onClose, Placement.Fill, modal = true, dismissible = dismissible) {
    val current = theme
    val safe = SystemAppearance.safeArea
    col(); bg(current.palette.window)
    pt(safe.top.px); pr(safe.right.px); pb(safe.bottom.px); pl(safe.left.px)
    role(Role.Dialog)
    current.styles.apply(this, "page")
    style()
    content()
}.motion(theme.motion.page)

/** Adds a [page] to this element. */
fun ParentElement.page(
    open: Boolean,
    onClose: () -> Unit,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): Popover = add(dev.kpui.page(open, onClose, dismissible, style, content))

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
fun edgeSwipe(width: Px = 16.px, onSwipe: () -> Unit): Div = EdgeSwipe(width, onSwipe)

private class EdgeSwipe(width: Px, private val onSwipe: () -> Unit) : Div() {
    init {
        id("edgeSwipe")
        absolute(); left(0.px); top(0.px); bottom(0.px); w(width)
        col(); justifyCenter()
        div { w(width); h(EDGE_SWIPE_EXCLUSION); maxH(100.percent); systemGestureExclusion() }
        onMouseDown(::land)
        onMouseMove(::move)
    }

    // Kept with the element's state: what is on the page may change while the finger moves, and
    // the strip is another element then.
    private fun swipeOf(event: MouseEvent): SwipeStart =
        event.window.state(elementId).slot("kpui.edgeSwipe") { SwipeStart() }

    private fun land(event: MouseEvent) {
        val swipe = swipeOf(event)
        swipe.x = event.position.x
        swipe.y = event.position.y
        swipe.done = false
    }

    private fun move(event: MouseEvent) {
        val swipe = swipeOf(event)
        if (!event.isDragging || swipe.done) return
        val dx = event.position.x - swipe.x
        if (dx > EDGE_SWIPE_SLOP && dx > abs(event.position.y - swipe.y)) {
            swipe.done = true
            event.window.holdPress()
            onSwipe()
        }
    }

    /** Where the finger landed, and whether this press has opened the drawer already. */
    private class SwipeStart {
        var x = 0f
        var y = 0f
        var done = false
    }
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
    internal val titles = ArrayList<String>()

    /**
     * A menu in the bar under [title], which must be unique in the bar. Its [items] are built
     * only while it is open, so actions there are greyed out and show their keys for the focus
     * of that moment ([MenuScope.action]).
     *
     * [mnemonic] is the letter of the title that opens the menu with Alt from anywhere in the
     * window, as Alt+F opens "File"; it is underlined in the title. Letters are compared
     * without their case.
     */
    fun menu(title: String, mnemonic: Char? = null, items: MenuScope.() -> Unit): Div {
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
            corners((metrics.radius.value - 2f).coerceAtLeast(0f).px)
            cursorPointer()
            // Its commands are for what has focus, so a press here does not take it.
            keepFocus()
            role(Role.MenuItem)
            if (isOpen) bg(palette.surfacePressed)
            hover { bg(if (isOpen) palette.surfacePressed else palette.surfaceHover) }
            text(title) {
                val at = if (mnemonic == null) -1 else title.indexOf(mnemonic, ignoreCase = true)
                if (at >= 0) underline(at, at + 1)
            }
            if (mnemonic != null && mnemonic.isLetterOrDigit()) {
                onAccessKey("alt-${mnemonic.lowercaseChar()}") { onOpen(if (isOpen) null else title) }
            }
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
 * From the keyboard, wherever focus is in the window ([Div.onAccessKey]): F10 opens the first
 * menu, or closes the one that is open, and Alt with a menu's mnemonic opens that menu
 * (`menu("File", mnemonic = 'f')`). Inside, the arrows move, a letter chooses the entry with
 * that mnemonic, and Escape closes.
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
    val scope = MenuBarScope(bar, open, onOpen)
    scope.menus()
    bar.onAccessKey("f10") { onOpen(if (open != null) null else scope.titles.firstOrNull()) }
    return bar
}

/** Adds a [menuBar] to this element. */
fun ParentElement.menuBar(
    open: String?,
    onOpen: (String?) -> Unit,
    style: Div.() -> Unit = {},
    menus: MenuBarScope.() -> Unit,
): Div = add(dev.kpui.menuBar(open, onOpen, style, menus))
