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
 * window, where a bar costs height, the same items go into a [navigationRail], and many of them into
 * a [navigationDrawer]; which one is the caller's choice ([windowSizeClass]). A screen reader hears a
 * list of tabs. Style rule: `navigationbar`.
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
 * One page of a [navigationBar], a [navigationRail] or a [navigationDrawer]: [icon] (SVG path data on a 24-unit grid, drawn as an outline
 * unless [filled]) over [label], in the accent colour while [selected], or on a ground of it beside
 * the page. A click, Enter or Space
 * calls [onSelect], also on the selected item, so that an app can take a second tap as "back to
 * the page's start". The items of a bar share its width; a label that does not fit ends in an
 * ellipsis. In an expanded rail and in a drawer the label is beside the icon.
 *
 * [badge] is how much waits on the page (unread messages): on the icon's corner, as a [badge], or
 * the plain number at the end of the line where there is one. 0 or less shows nothing.
 *
 * A screen reader hears a tab with its label and the number, selected or not. Style rules: `navigationitem`,
 * then `navigationitem.selected` while it is selected.
 */
fun navigationItem(
    label: String,
    icon: String,
    selected: Boolean,
    filled: Boolean = false,
    enabled: Boolean = true,
    badge: Int? = null,
    style: Div.() -> Unit = {},
    onSelect: () -> Unit,
): Div = buildNavigationItem(label, icon, selected, filled, enabled, badge, style, onSelect)

/** Adds a [navigationItem] to this element. */
fun ParentElement.navigationItem(
    label: String,
    icon: String,
    selected: Boolean,
    filled: Boolean = false,
    enabled: Boolean = true,
    badge: Int? = null,
    style: Div.() -> Unit = {},
    onSelect: () -> Unit,
): Div = add(buildNavigationItem(label, icon, selected, filled, enabled, badge, style, onSelect))

private fun buildNavigationItem(
    spoken: String,
    svgPath: String,
    on: Boolean,
    filled: Boolean,
    enabled: Boolean,
    badge: Int?,
    style: Div.() -> Unit,
    onSelect: () -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val metrics = current.metrics
    val place = CurrentNavigation.current
    val index = place.items
    if (enabled) place.items++
    val item = Div()
    item.apply {
        // The icon takes the text colour, so one colour of a rule or of the block turns both.
        textColor(if (on) palette.accent else palette.textMuted)
        textSize((metrics.fontSize.value - 3f).px); medium()
        cursorPointer()
        focusable()
        enabled(enabled)
        role(Role.Tab); label(if (badge != null && badge > 0) "$spoken, $badge" else spoken); selected(on)
        hover { bg(palette.surfaceHover) }
        active { bg(palette.surfacePressed) }
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        whenDisabled { opacity(0.5f) }
        if (place.beside) {
            besideItem(place, spoken, svgPath, filled, badge)
            // The accent is the ground here; in its own colour on it the label would be hard to read.
            if (on) { bg(palette.accent.withAlpha(if (current.isDark) 0.28f else 0.14f)); textColor(palette.text) }
            onKeyDown { event ->
                // The focus stays among the items; Tab goes on to the page.
                when (event.key) {
                    Keys.Down -> if (index < place.items - 1) event.window.focusNext()
                    Keys.Up -> if (index > 0) event.window.focusPrevious()
                    Keys.Home -> repeat(index) { event.window.focusPrevious() }
                    Keys.End -> repeat(place.items - 1 - index) { event.window.focusNext() }
                    else -> event.propagate()
                }
            }
        } else {
            // Equal shares of the bar whatever the labels' lengths: grow from nothing, not from the
            // label's width.
            flex1(); minW(0.px); col(); center(); gap(4.px)
            corners(metrics.radius)
            fun Div.sign() = icon(svgPath) {
                size(22.px); flexNone()
                if (!filled) stroke(1.8f)
            }
            if (badge == null) sign() else div {
                relative(); flexNone()
                sign()
                badge(badge) { absolute(); top((-5).px); left(12.px) }
            }
            text(spoken) { ellipsis() }
        }
        onClick { onSelect(); place.onChosen() }
        current.styles.apply(this, "navigationitem")
        if (on) current.styles.apply(this, "navigationitem.selected")
        style()
    }
    return item
}
