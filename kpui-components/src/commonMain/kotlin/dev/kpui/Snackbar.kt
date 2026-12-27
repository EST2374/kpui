package dev.kpui

/**
 * A short message about what just happened, at the bottom of its container, with at most one
 * action: "Note moved to trash · Undo", "3 files copied", "Export failed". It lies over the
 * content and catches the pointer only where it is, so the rest of the screen stays usable.
 *
 * It shows while it is in the tree: the model decides when it comes and goes, and how long it
 * stays (Material keeps one about four to ten seconds; a coroutine of the model that clears its
 * message after that, as the example apps' undo does). It fades in when it appears.
 *
 * When [floating], it is positioned `absolute()` at the bottom of the nearest positioned
 * ancestor, 16 pixels from its edges. A screen of [navHost] is such an ancestor and keeps it
 * clear of the system's bars; the [surface] itself is not, since a box placed absolutely in it
 * sits in its padding, under the navigation bar. [style] moves it, for instance clear of a floating
 * button with `right(96.px)`. Over a screen's own bottom bar it needs no number for the bar's
 * height: a positioned box without a height just before the bar, `div { relative(); snackbar(...) }`,
 * is an ancestor whose bottom is the bar's top. With [floating] false it is laid out where it is added, for a
 * column of bars at the bottom that the caller places. The colours are the palette's turned round (the text's colour as the
 * background), so it stands out from the screen in light and dark themes alike.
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
): Div = buildSnackbar(message, action, onAction, floating, style, content)

/** Adds a [snackbar]. */
fun ParentElement.snackbar(
    message: String,
    action: String? = null,
    onAction: () -> Unit = {},
    floating: Boolean = true,
    style: Div.() -> Unit = {},
    content: Div.() -> Unit = {},
): Div = add(buildSnackbar(message, action, onAction, floating, style, content))

private fun buildSnackbar(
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
    val bar = Div()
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
        animate(1f, 150, Easing.EaseOut, from = 0f) { opacity(it) }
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
