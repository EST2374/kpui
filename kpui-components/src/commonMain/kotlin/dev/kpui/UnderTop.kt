package dev.kpui

/**
 * A screen whose content runs on under its top bar and the phone's status bar, instead of
 * ending at an edge below them. [bar] is what stays at the top (a [topBar], and a search field
 * under it if the screen has one), [height] high in all; it floats over the content. Behind the
 * status bar and the bar lies a soft shade of [shade], the colour of the page or of what is at
 * its top, that fades out at the bar's foot: at rest it is the page itself, and what is
 * scrolled up below it stays faint enough for the clock, the title and the buttons to be read.
 *
 * [content] gets the room that the status bar and the bar take at the top, `room`. Its scroll
 * container begins at the window's top, under both, and starts its content `room` further
 * down, so that nothing lies under the bar before it is scrolled there:
 *
 * ```
 * underTop(bar = { topBar("Notes") { child(feedback) } }) { room ->
 *     list(count = notes.size, block = { flex1(); pt(room); scrollPadding(top = room) }) { i ->
 *         noteRow(notes[i])
 *     }
 * }
 * ```
 *
 * Put it where the screen's column begins, at the top of the window: it reaches up behind the
 * status bar by the height of [SystemAppearance.safeArea]'s top, which the [surface] keeps
 * clear otherwise. On the desktop there is no status bar, and only the bar floats. The Android
 * host looks at what is drawn behind the status bar and gives it signs that can be read there,
 * so a [shade] of a dark picture gets light ones.
 *
 * The shade's id is `top-shade`, the bar's box `top-bar`. Style rule: `undertop` on the box
 * of the bar.
 */
fun underTop(
    height: Px = 60.px,
    shade: Color? = null,
    bar: Div.() -> Unit,
    content: Div.(room: Px) -> Unit,
): Div = buildUnderTop(height.value, shade, bar, content)

/** Adds an [underTop] screen to this element. */
fun ParentElement.underTop(
    height: Px = 60.px,
    shade: Color? = null,
    bar: Div.() -> Unit,
    content: Div.(room: Px) -> Unit,
): Div = add(buildUnderTop(height.value, shade, bar, content))

/**
 * The shade that [underTop] lays behind the status bar and a bar [height] high under it, in
 * [color]: for a screen that places its bar itself, over a picture or a map. It is laid out as
 * an `absolute()` box at the top of its parent, which must begin at the window's top.
 */
fun topShade(color: Color, height: Px = 60.px): Div {
    val statusBar = SystemAppearance.safeArea.top
    val room = statusBar + height.value
    val total = room + SHADE_TAIL
    val shade = Div()
    shade.apply {
        id("top-shade"); absolute(); left(0.px); right(0.px); top(0.px); h(total.px)
        // Nearly the page behind the status bar, a little less over the bar, where the title and
        // buttons still have to stand out from what passes below them, and nothing after the
        // bar's foot: there the content begins at rest, and the shade must not lie on it.
        val stops = ArrayList<Pair<Float, Color>>(4)
        stops += 0f to color
        if (statusBar > 0f) stops += statusBar / total to color.withAlpha(BEHIND_STATUS_BAR * color.alpha / 255f)
        stops += ((room - SHADE_FADE).coerceAtLeast(statusBar)) / total to color.withAlpha(OVER_BAR * color.alpha / 255f)
        stops += 1f to color.withAlpha(0f)
        bg(linearGradient(90f, *stops.toTypedArray()))
    }
    return shade
}

/** Adds a [topShade] to this element. */
fun ParentElement.topShade(color: Color, height: Px = 60.px): Div = add(dev.kpui.topShade(color, height))

private fun buildUnderTop(height: Float, shade: Color?, bar: Div.() -> Unit, content: Div.(Px) -> Unit): Div {
    val current = theme
    // Read in the caller's `render`, so that the screen is laid out again when the bars change.
    val statusBar = SystemAppearance.safeArea.top
    val room = statusBar + height
    val box = Div()
    box.apply {
        col(); flex1(); minH(0.px); relative()
        // Up behind the status bar, which the surface's padding keeps clear.
        if (statusBar > 0f) mt((-statusBar).px)
        val body = Div()
        body.apply { col(); flex1(); minH(0.px) }
        body.content(room.px)
        add(body)
        add(topShade(shade ?: current.palette.window, height.px))
        val top = Div()
        top.apply {
            id("top-bar"); absolute(); left(0.px); right(0.px); top(statusBar.px); h(height.px); col()
            // Painted over the content, and still what Tab and a page that opens come to first.
            focusBeforeSiblings()
            bar()
            current.styles.apply(this, "undertop")
        }
        add(top)
    }
    return box
}

// How far the shade goes on below the bar, where it is all but gone.
private const val SHADE_TAIL = 4f

// Over the last of the bar the shade fades out: what is scrolled there shows through little by
// little, and there is no edge.
private const val SHADE_FADE = 14f

// How much of the shade's colour lies behind the status bar's foot, and over the bar.
private const val BEHIND_STATUS_BAR = 0.94f
private const val OVER_BAR = 0.9f
