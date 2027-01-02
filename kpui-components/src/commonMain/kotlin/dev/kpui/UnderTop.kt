package dev.kpui

/**
 * A screen whose content runs on under its top bar and the phone's status bar, instead of
 * ending at an edge below them. [bar] is what stands at the top (a [topBar], and a search field
 * under it if the screen has one), [height] high in all. It has no ground of its own: the buttons
 * and the field float over the content, each in a pill, and between them the content is seen as it
 * is. The app's name goes up with the content; the title of a page behind the first one stays, in
 * one pill with the way back. A [topBar] does that by itself in here; a bar built by hand uses
 * [topTitle], [topHeading] and [topActions].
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
 * [shade] is the colour of the page, or of what is at its top: the clock and the signs of the
 * status bar stand on it ([topShade]). At rest it is the page itself and
 * nobody sees it.
 *
 * Put it where the screen's column begins, at the top of the window: it reaches up behind the
 * status bar by the height of [SystemAppearance.safeArea]'s top, which the [surface] keeps
 * clear otherwise. On the desktop there is no status bar, and only the bar floats. The Android
 * host looks at what is drawn behind the status bar and gives it signs that can be read there,
 * so a [shade] of a dark picture gets light ones.
 *
 * The shade's id is `top-shade`, the bar's box `top-bar`. Style rules: `undertop` on the box
 * of the bar, `undertop.heading` and `undertop.actions` on the parts that float.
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
 * The shade that [underTop] lays behind the phone's status bar, in [color]: for a screen that
 * places its bar itself, over a picture or a map. The clock and the signs stand on it; it fades
 * out just below them. Without a status bar it is empty. It is laid out as an `absolute()` box
 * at the top of its parent, which must begin at the window's top.
 */
fun topShade(color: Color): Div {
    val statusBar = SystemAppearance.safeArea.top
    val total = if (statusBar > 0f) statusBar + SHADE_TAIL else 0f
    val shade = Div()
    shade.apply {
        id("top-shade"); absolute(); left(0.px); right(0.px); top(0.px); h(total.px)
        if (statusBar > 0f) {
            // Eased at both ends: a straight fade shows a line where it begins and where it ends.
            val stops = Array(SHADE_STOPS + 1) { i ->
                val t = i / SHADE_STOPS.toFloat()
                t to color.withAlpha(SHADE * (1f - t * t * (3f - 2f * t)) * color.alpha / 255f)
            }
            bg(linearGradient(90f, *stops))
        }
    }
    return shade
}

/** Adds a [topShade] to this element. */
fun ParentElement.topShade(color: Color): Div = add(dev.kpui.topShade(color))

/**
 * The name of the app or of its page at the left of an [underTop] bar. It belongs to the page: it
 * goes up with the content when that is scrolled and is back when the page is at its top again
 * ([Div.scrollAway]), while the buttons beside it and a search field below stay. So nothing ever
 * passes behind it, and it needs no ground. What follows it in the bar stands at the bar's end.
 */
fun ParentElement.topTitle(title: String): Div = topTitle {
    text(title) { size(24.px); fontWeight(FontWeight.Medium); ellipsis(); role(Role.Heading) }
}

/** A [topTitle] of what [block] adds, in a row. */
fun ParentElement.topTitle(block: Div.() -> Unit): Div {
    val title = Div()
    title.apply { row(); itemsCenter(); flex1(); minW(0.px); minH(PART_SIZE.px); px(12.px); scrollAway(); block() }
    return add(title)
}

/**
 * The title of a page behind the first one, where one has to see what is open however far it is
 * scrolled: what [block] adds, in one pill with the way [back], if there is one, no wider than it
 * has to be. It takes the room that the rest of the bar leaves, so the actions after it stand at
 * the bar's end, and a text in it may end in an ellipsis.
 *
 * A text in it is 20 px in medium weight, as the title a [topBar] has there, without saying so; a
 * second line under it takes a size and a weight of its own.
 *
 * Outside of an [underTop] it has no ground. Returns the box with the ground.
 */
fun ParentElement.topHeading(back: (Div.() -> Unit)? = null, block: Div.() -> Unit): Div {
    val room = Div()
    room.apply { row(); itemsCenter(); flex1(); minW(0.px) }
    add(room)
    val heading = Div()
    val floats = TopGround.current
    heading.apply {
        row(); itemsCenter(); minW(0.px); minH(PART_SIZE.px); px(16.px); corners(PART_RADIUS.px)
        // The box's, so that the `undertop.heading` rule sets them.
        textSize(20.px); fontWeight(FontWeight.Medium)
        if (floats) floatingGround()
        if (back != null) {
            pl(0.px)
            back()
        }
        theme.styles.apply(this, "undertop.heading")
        block()
    }
    room.add(heading)
    return heading
}

/**
 * Buttons of a bar that floats over the content of an [underTop]: a row of what [block] adds, on
 * a ground of the theme's surface colour, cut like its other surfaces ([Metrics.cornerStyle]), as
 * the search field below them is. Four are the most that a phone's bar has room for and a glance
 * takes in; what is rarer goes into a menu. Outside of an [underTop] it has no ground.
 */
fun ParentElement.topActions(block: Div.() -> Unit): Div {
    val actions = Div()
    val floats = TopGround.current
    actions.apply {
        row(); center(); flexNone(); minW(PART_SIZE.px); minH(PART_SIZE.px); corners(PART_RADIUS.px)
        if (floats) floatingGround()
        theme.styles.apply(this, "undertop.actions")
        block()
    }
    return add(actions)
}

/**
 * The edge of what floats over the content of a screen: a hairline and a soft, low shadow.
 * [topActions] and [topHeading] have it, and a search field in the bar of an [underTop] takes it.
 * A card that passes below often has the same surface colour, and without an edge the two became
 * one shape.
 */
fun <S : Styled> S.floatingEdge(): S {
    val current = theme
    val dark = current.palette.window.luma() < 0.5f
    border(1.px, current.palette.text.withAlpha(if (dark) EDGE_DARK else EDGE_LIGHT))
    // On a dark page a shadow is not seen; the surface is lighter than the page there.
    if (!dark) shadow(Color.Black.withAlpha(0.10f), blur = 6.px, offsetY = 1.px)
    return this
}

// The whole ground of a part: opaque, since words that pass below would mix with its own.
private fun Div.floatingGround() {
    occlude()
    bg(theme.palette.surface)
    floatingEdge()
}

private fun Color.luma(): Float = (0.299f * red + 0.587f * green + 0.114f * blue) / 255f

/** Whether an [underTop] is around, over whose content a bar floats. */
internal val TopGround = Inherited("top ground") { false }

private fun buildUnderTop(height: Float, shade: Color?, bar: Div.() -> Unit, content: Div.(Px) -> Unit): Div {
    val current = theme
    // Read in the caller's `render`, so that the screen is laid out again when the bars change.
    val statusBar = SystemAppearance.safeArea.top
    val room = statusBar + height
    val page = shade ?: current.palette.window
    val box = Div()
    box.apply {
        col(); flex1(); minH(0.px); relative()
        // Up behind the status bar, which the surface's padding keeps clear.
        if (statusBar > 0f) mt((-statusBar).px)
        // What floats at the top of the screen stays below the bar. Said by a box behind the
        // content: the bar itself lets a tap between its parts through to what is seen there.
        val taken = Div()
        taken.apply { absolute(); left(0.px); right(0.px); top(0.px); h(room.px); keepClear() }
        add(taken)
        val body = Div()
        body.apply { col(); flex1(); minH(0.px) }
        body.content(room.px)
        add(body)
        add(topShade(page))
        provide(TopGround, true) {
            id("top-bar"); absolute(); left(0.px); right(0.px); top(statusBar.px); h(height.px); col()
            // Painted over the content, and still what Tab and a page that opens come to first.
            focusBeforeSiblings()
            bar()
            current.styles.apply(this, "undertop")
        }
    }
    return box
}

// How far the shade goes on below the status bar. It is one long fade without a line anywhere: a
// short one lay over a picture like a strip of fog.
private const val SHADE_TAIL = 44f

// How much of its colour lies at the window's top. Behind the clock it is still about 0.7 of it,
// where a dark clock over black, or a light one over white, has a contrast of more than 7 to 1.
private const val SHADE = 0.8f

private const val SHADE_STOPS = 8

// How strong the text's colour is in the hairline around what floats: on a light page the ground
// is white like the cards, and on a dark one it is lighter than the page already.
private const val EDGE_LIGHT = 0.16f
private const val EDGE_DARK = 0.12f

// As high as a finger wants a button, and cut as the theme cuts its surfaces: round at the ends
// where it has round corners or pills.
private const val PART_SIZE = 44f
private const val PART_RADIUS = 20f
