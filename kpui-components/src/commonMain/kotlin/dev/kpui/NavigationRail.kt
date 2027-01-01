package dev.kpui

/**
 * The strip at the side of a wide window that switches between an app's main pages, with the same
 * [navigationItem]s as a phone's [navigationBar]: narrow, each an icon over a short label, or
 * [expanded], the icon beside the label, with [navigationHeading]s between them and an item's number
 * at the end of its line. Between the two it glides. Put it first in the window's row, beside the
 * page it switches, and describe the pages once:
 *
 * ```
 * fun Div.pages() {
 *     navigationItem("Inbox", INBOX, selected = page == Page.Inbox, badge = unread) { page = Page.Inbox }
 *     navigationItem("Sent", SENT, selected = page == Page.Sent) { page = Page.Sent }
 * }
 *
 * override fun render() = surface {
 *     val phone = windowSizeClass() == SizeClass.Compact
 *     if (phone) col() else row()
 *     if (!phone) navigationRail(expanded, onExpandedChange = { expanded = it }) { pages() }
 *     div { col(); flex1(); minW(0.px); minH(0.px); page() }
 *     if (phone) navigationBar { pages() }
 * }
 * ```
 *
 * Expanded, it is also the navigation drawer that stays beside the page on a wide window; one that
 * comes over the page is [navigationDrawer].
 *
 * With [onExpandedChange] it starts with a menu button that asks for the other form; whether it is
 * [expanded] stays the caller's state. [header] is what goes under that button and above the pages,
 * such as a [navigationAction]. The pages scroll when the window is too low for them.
 *
 * Up, Down, Home and End move the focus from item to item. A screen reader hears a list of tabs.
 * In a right-to-left interface it is at the right and mirrored. What floats ([floating], a
 * [snackbar]) stays beside it by itself: it says [Div.keepClear]. Style rule: `navigationrail`.
 */
fun navigationRail(
    expanded: Boolean = false,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    header: (Div.() -> Unit)? = null,
    style: Div.() -> Unit = {},
    block: Div.() -> Unit,
): Div = buildNavigationRail(expanded, onExpandedChange, header, style, block)

/** Adds a [navigationRail] to this element. */
fun ParentElement.navigationRail(
    expanded: Boolean = false,
    onExpandedChange: ((Boolean) -> Unit)? = null,
    header: (Div.() -> Unit)? = null,
    style: Div.() -> Unit = {},
    block: Div.() -> Unit,
): Div = add(buildNavigationRail(expanded, onExpandedChange, header, style, block))

private fun buildNavigationRail(
    expanded: Boolean,
    onExpandedChange: ((Boolean) -> Unit)?,
    header: (Div.() -> Unit)?,
    style: Div.() -> Unit,
    block: Div.() -> Unit,
): Div {
    val current = theme
    return provide(CurrentNavigation, NavigationPlace(rail = true, wide = expanded)) {
        val place = CurrentNavigation.current
        col(); flexNone(); py(8.px); gap(8.px)
        bg(current.palette.surface)
        borderR(current.metrics.borderWidth); borderColor(current.palette.border)
        glide(place) { t -> w((RAIL_WIDTH + (RAIL_EXPANDED_WIDTH - RAIL_WIDTH) * t).px) }
        keepClear()
        if (onExpandedChange != null) {
            div {
                // Its middle is above the middle of the items' icons in both forms.
                row(); flexNone(); w(RAIL_WIDTH.px); justifyCenter()
                iconButton(Icons.Menu, if (expanded) "Collapse navigation" else "Expand navigation") {
                    id("navigation-menu"); expanded(expanded)
                    onClick { onExpandedChange(!expanded) }
                }
            }
        }
        if (header != null) div { col(); flexNone(); px(RAIL_PADDING.px); gap(8.px); header() }
        items(place, block)
        current.styles.apply(this, "navigationrail")
        style()
    }
}

/**
 * A [drawer] of an app's pages, for a window too narrow to keep them beside the page: a
 * [navigationHeading], then the [navigationItem]s, one a line, each with its icon, its label and its
 * number at the end. Choosing one closes the drawer, after the item's `onSelect`:
 *
 * ```
 * navigationDrawer(open, onClose = { open = false }) {
 *     navigationHeading("Mail")
 *     navigationItem("Inbox", INBOX, selected = page == Page.Inbox, badge = 24) { page = Page.Inbox }
 *     navigationItem("Sent", SENT, selected = page == Page.Sent) { page = Page.Sent }
 * }
 * ```
 *
 * It opens, closes and moves as the [drawer] does, and Up, Down, Home and End move the focus from
 * item to item. The pages scroll when they do not fit. Like every [drawer] it is at the left edge,
 * also in a right-to-left interface. Where they are to stay beside the page, an
 * expanded [navigationRail] shows the same items. Style rules: `drawer`, then `navigationdrawer`.
 */
fun navigationDrawer(
    open: Boolean,
    onClose: () -> Unit,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    block: Div.() -> Unit,
): Popover = drawer(open, onClose, dismissible, style = {
    // Up to its edges, so that what scrolls does not end in the middle of nowhere.
    px(0.px); gap(0.px)
    theme.styles.apply(this, "navigationdrawer")
    style()
}) {
    val left = SystemAppearance.safeArea.left
    provide(CurrentNavigation, NavigationPlace(rail = false, wide = true, onChosen = onClose)) {
        col(); flex1(); minH(0.px); pl(left.px)
        items(CurrentNavigation.current, block)
    }
}

/** Adds a [navigationDrawer] to this element. */
fun ParentElement.navigationDrawer(
    open: Boolean,
    onClose: () -> Unit,
    dismissible: Boolean = true,
    style: Div.() -> Unit = {},
    block: Div.() -> Unit,
): Popover = add(dev.kpui.navigationDrawer(open, onClose, dismissible, style, block))

/**
 * The heading of a group of [navigationItem]s in a [navigationDrawer] or an expanded
 * [navigationRail]. In a narrow rail a line takes its place, unless the group is the first, and a
 * [navigationBar] leaves it out, so that all of them can be given the same content. Style rule:
 * `navigationheading`.
 */
fun navigationHeading(text: String, style: Div.() -> Unit = {}): Div = buildNavigationHeading(text, style)

/** Adds a [navigationHeading] to this element. */
fun ParentElement.navigationHeading(text: String, style: Div.() -> Unit = {}): Div = add(buildNavigationHeading(text, style))

private fun buildNavigationHeading(words: String, style: Div.() -> Unit): Div {
    val current = theme
    val place = CurrentNavigation.current
    val first = place.items == 0
    val heading = Div()
    heading.apply {
        relative(); flexNone()
        if (!place.beside) hidden()
        val size = current.metrics.fontSize.value - 1f
        val tall = lineOf(size) + 20f
        val low = if (first) 0f else 9f
        textColor(current.palette.textMuted); textSize(size.px); medium()
        glide(place) { t -> h((low + (tall - low) * t).px) }
        if (!first) {
            div {
                absolute(); left(12.px); right(12.px); top(4.px); h(1.px)
                bg(current.palette.border)
                glide(place) { t -> if (t == 1f) hidden() else opacity(1f - t) }
            }
        }
        div {
            absolute(); left(16.px); right(16.px); top(0.px); bottom(0.px); row(); itemsCenter(); overflowHidden()
            role(Role.Heading); label(words)
            text(words) { minW(0.px); ellipsis() }
            glide(place) { t -> if (t == 0f) hidden() else opacity(t) }
        }
        current.styles.apply(this, "navigationheading")
        style()
    }
    return heading
}

/**
 * What an app is opened for most, as a button in the `header` of a [navigationRail] (writing a mail,
 * adding an alarm): filled with the accent colour, only its [icon] in a narrow rail and the [label]
 * beside it in an expanded one or in a [navigationDrawer]. A screen reader always hears the label.
 * Style rule: `navigationaction`.
 */
fun navigationAction(
    label: String,
    icon: String,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onClick: () -> Unit,
): Div = buildNavigationAction(label, icon, enabled, style, onClick)

/** Adds a [navigationAction] to this element. */
fun ParentElement.navigationAction(
    label: String,
    icon: String,
    enabled: Boolean = true,
    style: Div.() -> Unit = {},
    onClick: () -> Unit,
): Div = add(buildNavigationAction(label, icon, enabled, style, onClick))

private fun buildNavigationAction(spoken: String, svgPath: String, enabled: Boolean, style: Div.() -> Unit, onClick: () -> Unit): Div {
    val current = theme
    val palette = current.palette
    val place = CurrentNavigation.current
    val hovered = palette.accent.emphasize(0.10f)
    val pressed = palette.accent.emphasize(0.20f)
    val button = Div()
    button.apply {
        relative(); flexNone(); overflowHidden()
        h((lineOf(current.metrics.fontSize.value) + 32f).px)
        corners((current.metrics.radius.value * 1.5f).px)
        bg(palette.accent); textColor(palette.onAccent)
        textSize(current.metrics.fontSize); medium()
        cursorPointer(); focusable(); enabled(enabled)
        role(Role.Button); label(spoken)
        hover { bg(hovered) }
        active { bg(pressed) }
        focusVisible { shadow(palette.focusRing, blur = 0.px, spread = 2.px) }
        whenDisabled { opacity(0.5f) }
        div {
            absolute(); left(ICON_LEFT.px); top(0.px); bottom(0.px); row(); itemsCenter()
            icon(svgPath) { size(ICON.px); flexNone(); stroke(1.8f) }
        }
        div {
            absolute(); left(LABEL_LEFT.px); right(16.px); top(0.px); bottom(0.px); row(); itemsCenter()
            text(spoken) { minW(0.px); ellipsis() }
            glide(place) { t -> if (t == 0f) hidden() else opacity(t) }
        }
        this.onClick { onClick() }
        current.styles.apply(this, "navigationaction")
        style()
    }
    return button
}

/**
 * Where a [navigationItem] is: at the foot of the window, in a rail or in a drawer. The items learn
 * it from here, so that an app describes its pages once.
 */
internal class NavigationPlace(
    /** In a rail, which can glide from one form to the other. */
    val rail: Boolean,
    /** One item a line, the label beside the icon. */
    val wide: Boolean,
    /** What else happens when an item is chosen: a drawer closes. */
    val onChosen: () -> Unit = {},
) {
    /** At the side of the window and not in the bar at its foot. */
    val beside: Boolean get() = rail || wide

    /** How many items there are so far that the focus stops at. */
    var items = 0

    // Chains of inherited values are compared to see whether a view inside has to render again;
    // two places of the same kind look the same to it.
    override fun equals(other: Any?): Boolean = other is NavigationPlace && other.rail == rail && other.wide == wide

    override fun hashCode(): Int = (if (rail) 2 else 0) + (if (wide) 1 else 0)
}

internal val CurrentNavigation = Inherited("navigation") { NavigationPlace(rail = false, wide = false) }

/** The items' own part of a rail or a drawer: a list of tabs that scrolls. */
private fun Div.items(place: NavigationPlace, block: Div.() -> Unit) {
    div {
        id("pages"); col(); flex1(); minH(0.px); overflowYScroll(); gap(4.px)
        px((if (place.rail) RAIL_PADDING else 12f).px)
        role(Role.TabList)
        block()
    }
}

/** The look of [navigationItem] beside a page, in a rail or a drawer; what both have in common is set by the caller. */
internal fun Div.besideItem(place: NavigationPlace, words: String, svgPath: String, filled: Boolean, badge: Int?) {
    val metrics = theme.metrics
    val palette = theme.palette
    val small = metrics.fontSize.value - 3f
    val narrowHeight = 8f + ICON + 4f + lineOf(small) + 6f
    val wideHeight = lineOf(metrics.fontSize.value) + 24f
    relative(); flexNone()
    corners((metrics.radius.value * 1.5f).px)
    glide(place) { t -> h((narrowHeight + (wideHeight - narrowHeight) * t).px) }
    div {
        // Stays where it is from side to side, whichever form the rail has.
        absolute(); left(ICON_LEFT.px); size(ICON.px)
        glide(place) { t -> top((8f + ((wideHeight - ICON) / 2f - 8f) * t).px) }
        icon(svgPath) {
            sizeFull()
            if (!filled) stroke(1.8f)
        }
        if (badge != null) {
            badge(badge) {
                absolute(); top((-5).px); left(12.px)
                glide(place) { t -> if (t == 1f || badge <= 0) hidden() else opacity(1f - t) }
            }
        }
    }
    div {
        absolute(); left(2.px); right(2.px); bottom(6.px); h(lineOf(small).px); row(); center()
        textSize(small.px)
        text(words) { minW(0.px); ellipsis() }
        glide(place) { t -> if (t == 1f) hidden() else opacity(1f - t) }
    }
    div {
        absolute(); left(LABEL_LEFT.px); right(16.px); top(0.px); bottom(0.px); row(); itemsCenter(); gap(12.px)
        textSize(metrics.fontSize)
        text(words) { flex1(); minW(0.px); ellipsis() }
        if (badge != null && badge > 0) text(badge.toString()) { flexNone(); size((metrics.fontSize.value - 1f).px); color(palette.textMuted) }
        glide(place) { t -> if (t == 0f) hidden() else opacity(t) }
    }
}

/** Takes what [apply] sets from the narrow form (0) to the wide one (1) as the rail changes. */
private fun Div.glide(place: NavigationPlace, apply: StyleScope.(Float) -> Unit) {
    val motion = theme.motion.sheet
    // Less motion: nothing travels.
    val millis = if (!place.rail || SystemAppearance.motion != MotionPreference.Full) 0 else if (place.wide) motion.inMillis else motion.outMillis
    animate(if (place.wide) 1f else 0f, millis, Easing.EaseOut, apply = apply)
}

/** How tall a line of text of [size] is, as large as the user has text. */
private fun lineOf(size: Float): Float = SystemAppearance.fontScale.scale(size) * 1.35f

private const val RAIL_WIDTH = 80f
private const val RAIL_EXPANDED_WIDTH = 240f
private const val RAIL_PADDING = 8f
private const val ICON = 22f

// The icon in the middle of a narrow rail's item, and the label after it.
private const val ICON_LEFT = (RAIL_WIDTH - 2 * RAIL_PADDING - ICON) / 2f
private const val LABEL_LEFT = ICON_LEFT + ICON + 14f
