package dev.kpui

/**
 * A short message about what just happened, at the bottom of its container, with at most one
 * action: "Note moved to trash · Undo", "3 files copied", "Export failed". It lies over the
 * content and catches the pointer only where it is, so the rest of the screen stays usable.
 *
 * It shows while it is in the tree: the model decides when it comes and goes, and how long it
 * stays (Material keeps one about four to ten seconds; a coroutine of the model that clears its
 * message after that, as the example apps' undo does).
 *
 * When [floating], it floats over the window ([dev.kpui.floating]), 16 pixels above the foot of
 * the room that the system's bars, the on-screen keyboard and the bars that say [Div.keepClear]
 * leave, 16 from its sides: above a [navigationBar] or a screen's own bottom bar without a
 * number for its height, and above the keyboard while it is up. It comes in and goes out with
 * the theme's [Motion.floating], is painted over the screen and under a dialog, and its action
 * comes last when Tab goes through the window. [style] moves it within that room, for instance
 * clear of a floating button with `right(96.px)`. With [floating] false it is laid out where it is
 * added, for a column of bars at the bottom that the caller places, and fades in when it appears.
 * The colours are the palette's turned round (the text's colour as the background), so it
 * stands out from the screen in light and dark themes alike.
 *
 * [action] adds a button at its end that calls [onAction]; [content] adds lines under the
 * message, such as the reason an export failed.
 *
 * Style rules: `snackbar` for the box, then `snackbar.action` for the action's button (which
 * also takes the rules of `button` and `button.ghost`).
 *
 * ```
 * model.trashed?.let { note ->
 *     snackbar("${note.title} moved to trash", action = "Undo", onAction = model::undoTrash)
 * }
 * ```
 */
fun snackbar(
    message: String,
    action: String? = null,
    onAction: () -> Unit = {},
    floating: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit = {},
): Div {
    if (!floating) return fillSnackbar(Div(), message, action, onAction, false, style, content)
    // Floating, the bar is the box of a floating popover; what is added where the call is, is a
    // holder that takes no room there.
    val holder = Div()
    holder.apply { absolute(); inset(0.px) }
    holder.add(floatingSnackbar(message, action, onAction, style, content))
    return holder
}

/** Adds a [snackbar]. */
fun ParentElement.snackbar(
    message: String,
    action: String? = null,
    onAction: () -> Unit = {},
    floating: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit = {},
): Div {
    if (!floating) return add(fillSnackbar(Div(), message, action, onAction, false, style, content))
    return add(floatingSnackbar(message, action, onAction, style, content)).box
}

/** A popover in the window's room for floating things whose box is the snackbar. */
private fun floatingSnackbar(
    message: String,
    action: String?,
    onAction: () -> Unit,
    style: Div.() -> Unit,
    content: Div.() -> Unit,
): Popover {
    val popover = dev.kpui.floating { }.motion(theme.motion.floating)
    fillSnackbar(popover.box, message, action, onAction, true, style, content)
    return popover
}

private fun fillSnackbar(
    bar: Div,
    message: String,
    action: String?,
    onAction: () -> Unit,
    floating: Boolean,
    style: Div.() -> Unit,
    content: Div.() -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    // Turned round: the text's colour behind the window's. The accent is lightened on a dark
    // box, where it would otherwise lose most of its contrast.
    val background = palette.text
    val foreground = palette.window
    val actionColor = if (current.isDark) palette.accent.darken(0.25f) else palette.accent.lighten(0.45f)
    bar.apply {
        id("snackbar")
        if (floating) {
            absolute(); left(16.px); right(16.px); bottom(16.px)
        }
        row(); itemsCenter(); gap(8.px)
        minH(48.px); pl(16.px); pr(if (action != null) 6.px else 16.px); py(6.px)
        corners(current.metrics.radius)
        bg(background); textColor(foreground)
        shadow(rgba(0, 0, 0, 0.3f), 12.px)
        // A tap on the message must not reach the list item under it.
        occlude()
        // What floats comes in with its popover's motion.
        if (!floating) animate(1f, 150, Easing.EaseOut, from = 0f) { opacity(it) }
        val lines = Div()
        lines.apply {
            col(); flex1(); minW(0.px); gap(2.px); py(8.px)
            // Said by a screen reader when it comes, as the user's eyes may be elsewhere.
            liveRegion()
            text(message) { maxLines(2); ellipsis() }
            content()
        }
        add(lines)
        if (action != null) {
            val press = foreground.withAlpha(0.12f)
            button(action, ButtonVariant.Ghost) {
                id("snackbar-action")
                flexNone(); textColor(actionColor)
                hover { bg(press) }
                active { bg(foreground.withAlpha(0.2f)) }
                onClick { onAction() }
                current.styles.apply(this, "snackbar.action")
            }
        }
        current.styles.apply(this, "snackbar")
        style()
    }
    return bar
}
