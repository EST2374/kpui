package dev.kpui

/**
 * The bar at the bottom of a phone's screen that switches between an app's few main pages
 * (three to five): a row of [navigationItem]s, each an icon over a short label, which share its
 * width. It is laid out where it is added, so put it last in the screen's column, below the
 * page it switches:
 *
 * ```
 * div { col(); flex1(); minH(0.px); page(model.tab) }
 * navigationBar {
 *     navigationItem("Alarms", ALARM, selected = model.tab == Tab.Alarms) { model.tab = Tab.Alarms }
 *     navigationItem("Timer", HOURGLASS, selected = model.tab == Tab.Timer) { model.tab = Tab.Timer }
 * }
 * ```
 *
 * A page that scrolls says [fadeFoot] on its container, so that what goes on below fades out above
 * the bar instead of being cut there.
 *
 * Which page shows is the caller's state; the bar only draws it and reports the taps. On a wide
 * window the same pages usually move into a sidebar, which is the caller's choice too. A screen
 * reader hears a list of tabs. Style rule: `navigationbar`.
 *
 * While the on-screen keyboard is up ([SystemAppearance.keyboardHeight]), the bar is not laid
 * out, as in the phone's own apps: it stays behind the keyboard instead of riding on top of it
 * (the [surface]'s safe area ends at the keyboard), and the page gets its room.
 *
 * What floats ([floating], a [snackbar]) stays above it by itself: it says [Div.keepClear].
 */
fun navigationBar(style: Div.() -> Unit = {}, block: Div.() -> Unit): Div = buildNavigationBar(style, block)

/** Adds a [navigationBar] to this element. */
fun ParentElement.navigationBar(style: Div.() -> Unit = {}, block: Div.() -> Unit): Div =
    add(buildNavigationBar(style, block))

private fun buildNavigationBar(style: Div.() -> Unit, block: Div.() -> Unit): Div {
    val current = theme
    val bar = Div()
    bar.apply {
        row(); flexNone(); h(60.px); px(8.px); py(4.px)
        bg(current.palette.surface)
        borderT(current.metrics.borderWidth); borderColor(current.palette.border)
        role(Role.TabList)
        // A snackbar floats above it.
        keepClear()
        block()
        current.styles.apply(this, "navigationbar")
        style()
        // Read in the caller's `render`, so the view is drawn again when the keyboard comes or goes.
        if (SystemAppearance.keyboardHeight > 0f) hidden()
    }
    return bar
}

/**
 * One page of a [navigationBar]: [icon] (SVG path data on a 24-unit grid, drawn as an outline
 * unless [filled]) over [label], in the accent colour while [selected]. A click, Enter or Space
 * calls [onSelect], also on the selected item, so that an app can take a second tap as "back to
 * the page's start". The items of a bar share its width; a label that does not fit ends in an
 * ellipsis.
 *
 * A screen reader hears a tab with its label, selected or not. Style rules: `navigationitem`,
 * then `navigationitem.selected` while it is selected.
 */
fun navigationItem(
    label: String,
    icon: String,
    selected: Boolean,
    filled: Boolean = false,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onSelect: () -> Unit,
): Div = buildNavigationItem(label, icon, selected, filled, enabled, style, onSelect)

/** Adds a [navigationItem] to this element. */
fun ParentElement.navigationItem(
    label: String,
    icon: String,
    selected: Boolean,
    filled: Boolean = false,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onSelect: () -> Unit,
): Div = add(buildNavigationItem(label, icon, selected, filled, enabled, style, onSelect))

private fun buildNavigationItem(
    spoken: String,
    svgPath: String,
    on: Boolean,
    filled: Boolean,
    enabled: Boolean,
    style: Div.() -> Unit,
    onSelect: () -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val metrics = current.metrics
    val item = Div()
    item.apply {
        // Equal shares of the bar whatever the labels' lengths: grow from nothing, not from the
        // label's width.
        flex1(); minW(0.px); col(); center(); gap(4.px)
        corners(metrics.radius)
        // The icon takes the text colour, so one colour of a rule or of the block turns both.
        textColor(if (on) palette.accent else palette.textMuted)
        textSize((metrics.fontSize.value - 3f).px); medium()
        cursorPointer()
        focusable()
        enabled(enabled)
        role(Role.Tab); label(spoken); selected(on)
        hover { bg(palette.surfaceHover) }
        active { bg(palette.surfacePressed) }
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        whenDisabled { opacity(0.5f) }
        icon(svgPath) {
            size(22.px); flexNone()
            if (!filled) stroke(1.8f)
        }
        text(spoken) { ellipsis() }
        onClick { onSelect() }
        current.styles.apply(this, "navigationitem")
        if (on) current.styles.apply(this, "navigationitem.selected")
        style()
    }
    return item
}
