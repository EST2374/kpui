package dev.kpui

/**
 * The bar at the top of a screen: its [title], a way back when [onBack] is given, and the
 * screen's actions at its end. It is laid out where it is added, so put it first in the
 * screen's column:
 *
 * ```
 * topBar("Archived", onBack = { nav.pop() }) {
 *     iconButton(Icons.Search, "Search") { onClick { model.search() } }
 * }
 * div { col(); flex1(); minH(0.px); list() }
 * ```
 *
 * The bar is 60 px high, as the phone's own apps have it. An app's main page has no way back
 * and a large title; a screen below it has the back button, a round 44 px button with a
 * chevron, and a smaller title, with an optional [subtitle] under it (a contact's number below
 * their name). [leading] adds something between the back button and the title, as a contact's
 * picture. A title that does not fit ends in an ellipsis; the actions keep their room.
 *
 * The back button only calls [onBack]: the system's back gesture and key are the [Nav]'s, or
 * the caller's. A screen reader hears the title as a heading and a "Back" button. The back
 * button's id is `back`, for tests and for a [StyleSheet].
 *
 * In an [underTop] the bar has no ground: the back button, the title and the actions float over
 * the content one by one, each on its own ([topHeading], [topActions]).
 *
 * What floats ([floating]) stays clear of it: it says [Div.keepClear].
 *
 * Style rules: `topbar` on the whole, `topbar.title` on the box of the title and subtitle
 * (its text size and weight are the title's), `topbar.back` on the back button.
 */
fun topBar(
    title: String,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    leading: Div.() -> Unit = {},
    style: Div.() -> Unit = {},
    actions: Div.() -> Unit = {},
): Div = buildTopBar(title, onBack, subtitle, leading, style, actions)

/** Adds a [topBar] to this element. */
fun ParentElement.topBar(
    title: String,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    leading: Div.() -> Unit = {},
    style: Div.() -> Unit = {},
    actions: Div.() -> Unit = {},
): Div = add(buildTopBar(title, onBack, subtitle, leading, style, actions))

private fun buildTopBar(
    title: String,
    onBack: (() -> Unit)?,
    subtitle: String?,
    leading: Div.() -> Unit,
    style: Div.() -> Unit,
    actions: Div.() -> Unit,
): Div {
    val current = theme
    val palette = current.palette
    val bar = Div()
    bar.apply {
        row(); itemsCenter(); flexNone(); h(BAR_HEIGHT.px); gap(4.px)
        // Over the content of an [underTop] the bar has no ground, and its parts float.
        val floats = TopGround.current
        // What floats at the top of the screen stays below it; [underTop] says it for its bar.
        if (!floats) keepClear()
        // A main page's title starts where the page's content does; a back button sits nearer
        // the edge, where the thumb finds it.
        if (floats) { px(12.px); gap(6.px) } else if (onBack != null) px(8.px) else { pl(20.px); pr(8.px) }
        val back = if (onBack != null) {
            iconButton(Icons.ChevronLeft, "Back") {
                id("back")
                size(BACK_SIZE.px); p(10.px)
                onClick { onBack() }
            }
        } else {
            null
        }
        if (back != null) {
            current.styles.apply(back, "topbar.back")
            if (!floats) add(back)
        }
        // Not inside the title's box: a picture keeps its size while a long title shrinks.
        val before = Div()
        before.leading()
        if (before.children.isNotEmpty()) before.apply { row(); itemsCenter(); flexNone(); pr(if (floats) 10.px else 6.px) }
        val heading = Div()
        heading.apply {
            col(); minW(0.px)
            // The size and weight are the box's, so that the `topbar.title` rule sets them.
            textSize(
                when {
                    onBack == null -> 24.px
                    subtitle != null -> 17.px
                    else -> 20.px
                },
            )
            fontWeight(FontWeight.Medium)
            text(title) { ellipsis(); role(Role.Heading) }
            if (subtitle != null) {
                text(subtitle) {
                    ellipsis(); size(12.px); fontWeight(FontWeight.Normal); textColor(palette.textMuted)
                }
            }
            current.styles.apply(this, "topbar.title")
        }
        if (!floats) {
            if (before.children.isNotEmpty()) add(before)
            add(heading.flex1())
        } else if (title.isEmpty() && before.children.isEmpty()) {
            // The way back alone, and the room between it and the buttons.
            if (back != null) topActions { add(back) }
            div { flex1() }
        } else if (back == null) {
            // An app's own page: its name belongs to the page and goes with it.
            topTitle {
                if (before.children.isNotEmpty()) add(before)
                add(heading)
            }
        } else {
            topHeading(back = { add(back) }) {
                if (before.children.isNotEmpty()) add(before)
                add(heading)
            }
        }
        val end = Div()
        end.actions()
        if (end.children.isNotEmpty()) {
            if (floats) {
                // Adding a button here takes it out of `end`, so the list is a copy.
                val buttons = end.children.toList()
                topActions { for (button in buttons) add(button) }
            } else {
                end.apply { row(); itemsCenter(); flexNone(); gap(4.px) }
                add(end)
            }
        }
        current.styles.apply(this, "topbar")
        style()
    }
    return bar
}

private const val BAR_HEIGHT = 60f
private const val BACK_SIZE = 44f
