package dev.kpui.components

import dev.kpui.Color
import dev.kpui.Div
import dev.kpui.FontWeight
import dev.kpui.Keys
import dev.kpui.KpuiDsl
import dev.kpui.ParentElement
import dev.kpui.Placement
import dev.kpui.Point
import dev.kpui.Popover
import dev.kpui.Text
import dev.kpui.bg
import dev.kpui.border
import dev.kpui.col
import dev.kpui.cursorPointer
import dev.kpui.div
import dev.kpui.flex1
import dev.kpui.flexNone
import dev.kpui.gap
import dev.kpui.h
import dev.kpui.itemsCenter
import dev.kpui.maxW
import dev.kpui.minW
import dev.kpui.mx
import dev.kpui.my
import dev.kpui.opacity
import dev.kpui.p
import dev.kpui.pb
import dev.kpui.popover
import dev.kpui.popoverOnHover
import dev.kpui.px
import dev.kpui.py
import dev.kpui.rounded
import dev.kpui.roundedFull
import dev.kpui.row
import dev.kpui.selfCenter
import dev.kpui.shadow
import dev.kpui.text
import dev.kpui.textColor
import dev.kpui.textSize
import dev.kpui.w
import dev.kpui.SystemAppearance

// ---------------------------------------------------------------------------------------------
// Popovers: menu, context menu, tooltip, dialog, sheet
// ---------------------------------------------------------------------------------------------
//
// All are popovers of kpui-core: painted above the page, placed against the element they are
// added to (their anchor), and controlled like inputs: `open` says whether one shows, `onClose`
// asks to hide it (Escape, a press outside, a chosen item), and the caller sets `open` again.

/** The scrim behind dialogs and sheets: a shade of black that dims the page. */
private fun scrimColor(): Color = Color.Black.withAlpha(if (theme.isDark) 0.55f else 0.35f)

/** The raised look of menus, dialogs and sheets. */
private fun Div.raised(radius: Float) {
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
            textColor(if (danger) palette.danger else palette.text)
            // Menus mark the entry under the pointer and the one the keys are on alike.
            hover { bg(palette.surfaceHover) }
            focusVisible { bg(palette.surfaceHover) }
            active { bg(palette.surfacePressed) }
            whenDisabled { opacity(0.45f) }
            text(label) { flex1() }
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
}

/** Adds a [menu] to this element, its anchor. */
fun ParentElement.menu(
    open: Boolean,
    onClose: () -> Unit,
    placement: Placement = Placement.BelowStart,
    at: Point? = null,
    style: Div.() -> Unit = {},
    items: MenuScope.() -> Unit,
): Popover = add(dev.kpui.components.menu(open, onClose, placement, at, style, items))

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
): Popover = add(dev.kpui.components.contextMenu(at, onClose, style, items))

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
    }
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
    if (title != null) heading(title, level = 3)
    current.styles.apply(this, "dialog")
    style()
    content()
}

/** Adds a [dialog] to this element. */
fun ParentElement.dialog(
    open: Boolean,
    onClose: () -> Unit,
    title: String? = null,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): Popover = add(dev.kpui.components.dialog(open, onClose, title, dismissible, style, content))

/**
 * A sheet along the bottom edge of the window, full width, over a scrim: the phone's way to
 * offer choices or a short form. It behaves like a [dialog] and keeps clear of the system's
 * navigation bar ([SystemAppearance.safeArea]).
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
}

/** Adds a [sheet] to this element. */
fun ParentElement.sheet(
    open: Boolean,
    onClose: () -> Unit,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit,
): Popover = add(dev.kpui.components.sheet(open, onClose, dismissible, style, content))
