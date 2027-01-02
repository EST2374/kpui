package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.skin.CurrentSkin
import kotlin.math.pow

/**
 * The glyphs the apps share, as SVG path data on a 24×24 grid. Drawn for these examples; the
 * ones meant to be filled say so, the rest are outlines for `icon(...) { stroke() }`.
 */
object AppIcons {
    /** Filled. */
    // Moved right by about a unit, so the triangle's middle, not its box, is in the centre.
    const val Play = "M8.2 4.5v15l12.6-7.5z"

    /** Filled. */
    const val Pause = "M6 4h4v16H6zM14 4h4v16h-4z"

    /** Filled. */
    const val Next = "M5 5v14l10-7zM17 5h2v14h-2z"

    /** Filled. */
    const val Previous = "M19 5v14L9 12zM5 5h2v14H5z"

    /** Filled. */
    const val Send = "M3 20.5 21 12 3 3.5 5.5 11 14 12l-8.5 1z"

    /** Filled: three dots, one above the other. */
    const val MoreVertical = "M12 3.5a1.5 1.5 0 1 1 0 3 1.5 1.5 0 0 1 0-3zM12 10.5a1.5 1.5 0 1 1 0 3 1.5 1.5 0 0 1 0-3zM12 17.5a1.5 1.5 0 1 1 0 3 1.5 1.5 0 0 1 0-3z"

    /** Once more: an event that comes every week. What goes to a server and back is [Sync]. */
    const val Repeat = "M4 11V9a3 3 0 0 1 3-3h13M17 3l3 3-3 3M20 13v2a3 3 0 0 1-3 3H4M7 21l-3-3 3-3"

    /** Two arrows after each other in a circle: kept the same on every device. */
    const val Sync = "M19.5 10.5A7.8 7.8 0 0 0 5.6 7.6L4 9.5M4 4.5v5h5M4.5 13.5A7.8 7.8 0 0 0 18.4 16.4L20 14.5M20 19.5v-5h-5"

    /** One arrow in a circle: fetched anew. */
    const val Refresh = "M19.5 12a7.5 7.5 0 1 1-2.2-5.3M19.5 4v4.5H15"
    const val Search = "M10.5 4a6.5 6.5 0 1 1 0 13 6.5 6.5 0 0 1 0-13zM20 20l-4.8-4.8"
    const val Check = "M4.5 12.5 9 17 19.5 6.5"

    /** Two sheets, one over the other: copy. */
    const val Copy = "M9 9h11v11H9zM15 5V4H4v11h1"
    const val DoubleCheck = "M2 12.5 6.5 17 17 6.5M11.5 16l1 1L23 6.5"
    const val Back = "M15 5l-7 7 7 7"
    const val Plus = "M12 5v14M5 12h14"
    const val Minus = "M5 12h14"

    /** What a row opens: a page to the side, or what is folded under it. */
    const val Chevron = "M9 5l7 7-7 7"
    const val ChevronDown = "M5 9l7 7 7-7"
    const val ChevronUp = "M5 15l7-7 7 7"
    const val Trash = "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v6M14 11v6"
    const val Share = "M18 8a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM6 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM18 22a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM8.6 13.5l6.8 4M15.4 6.5l-6.8 4"

    /** Two sliders: an app's settings. */
    const val Settings = "M4 7h10M18 7h2M4 17h2M10 17h10M16 4.5v5M8 14.5v5"
    const val Edit = "M4 20h4L19 9l-4-4L4 16zM13.5 6.5l4 4"
    const val Home = "M3 11 12 3.5 21 11M5.5 9v11h13V9"
    const val Library = "M5 4v16M10 4v16M14.5 4.5l5 15"
    const val Volume = "M4 9h4l5-4.5v15L8 15H4zM16.5 8.5a5 5 0 0 1 0 7M19 6a8.5 8.5 0 0 1 0 12"
    const val Heart = "M12 20s-7.5-4.6-7.5-10A4.3 4.3 0 0 1 12 7.4 4.3 4.3 0 0 1 19.5 10c0 5.4-7.5 10-7.5 10z"
    const val Clock = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM12 7v5l3 2"
    const val Smile = "M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zM8.5 14.5a4.5 4.5 0 0 0 7 0M9 9.5v1M15 9.5v1"
    const val Attach = "M12 5v14M5 12h14"
    const val Chat = "M4 5h16v11H9l-5 4z"
    const val Close = "M6 6l12 12M18 6 6 18"
    const val Photo = "M4 5h16v14H4zM4 16l5-5 4 4 2.5-2.5L20 17M15.5 8.5a1 1 0 1 1 0 2 1 1 0 0 1 0-2z"
    /** Filled. */
    const val Star = "M12 3.5l2.6 5.3 5.9.9-4.3 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8-4.3-4.1 5.9-.9z"
    const val Lock = "M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3"
    const val Contacts = "M12 4a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7zM5 20a7 7 0 0 1 14 0"
    /** Filled: a handset. */
    const val Call = "M6.6 3.5h3l1.5 4-2.1 1.6a11.5 11.5 0 0 0 5.9 5.9l1.6-2.1 4 1.5v3a2 2 0 0 1-2 2A16.5 16.5 0 0 1 4.6 5.5a2 2 0 0 1 2-2z"
    /** A call that came in: an arrow to the lower left. */
    const val Incoming = "M17 7 7 17M7 9v8h8"
    /** A call made: an arrow to the upper right. */
    const val Outgoing = "M7 17 17 7M9 7h8v8"
    /** A call declined or blocked: a crossed-out circle. */
    /** Two rings joined by a line: the tape of an answering machine, the sign of the mailbox. */
    const val Voicemail = "M6.5 8a4 4 0 1 1 0 8 4 4 0 0 1 0-8zM17.5 8a4 4 0 1 1 0 8 4 4 0 0 1 0-8zM6.5 16h11"
    const val Declined = "M12 4a8 8 0 1 1 0 16 8 8 0 0 1 0-16zM6.5 6.5l11 11"
    const val Backspace = "M8.5 5.5H20v13H8.5L3 12zM11.5 9.5l5 5M16.5 9.5l-5 5"
    const val Mic = "M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3zM5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21"
    /** Filled: a recording stops with it. */
    const val Stop = "M7 7h10v10H7z"
    /** The microphone crossed out: muted. */
    const val MicOff = "M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3zM5.5 11a6.5 6.5 0 0 0 13 0M12 17.5V21M4 4l16 16"
    /** Filled: the handset laid down, to end a call. */
    const val HangUp = "M2.5 14.2c5.2-5.3 13.8-5.3 19 0l-2.3 2.9-4.2-1.3-.3-2.8a10 10 0 0 0-5.4 0l-.3 2.8-4.2 1.3z"
    /** Filled: the dial pad's keys. */
    const val Keypad = "M4.4 4a1.6 1.6 0 1 0 3.2 0 1.6 1.6 0 1 0-3.2 0zM10.4 4a1.6 1.6 0 1 0 3.2 0 1.6 1.6 0 1 0-3.2 0zM16.4 4a1.6 1.6 0 1 0 3.2 0 1.6 1.6 0 1 0-3.2 0zM4.4 10a1.6 1.6 0 1 0 3.2 0 1.6 1.6 0 1 0-3.2 0zM10.4 10a1.6 1.6 0 1 0 3.2 0 1.6 1.6 0 1 0-3.2 0zM16.4 10a1.6 1.6 0 1 0 3.2 0 1.6 1.6 0 1 0-3.2 0zM4.4 16a1.6 1.6 0 1 0 3.2 0 1.6 1.6 0 1 0-3.2 0zM10.4 16a1.6 1.6 0 1 0 3.2 0 1.6 1.6 0 1 0-3.2 0zM16.4 16a1.6 1.6 0 1 0 3.2 0 1.6 1.6 0 1 0-3.2 0zM10.4 21.5a1.6 1.6 0 1 0 3.2 0 1.6 1.6 0 1 0-3.2 0z"
    /** Two opposing arrows, as between the units of a converter. */
    const val Convert = "M4 8h13M17 8l-3.5-3.5M17 8l-3.5 3.5M20 16H7M7 16l3.5-3.5M7 16l3.5 3.5"
}

/**
 * kpui's calm green (docs/LOOK.md), in the shades that pass WCAG AA: [Light] with white on it
 * on light pages (6.1:1 on white, 5.6:1 on the window), [Dark] with [OnDark] on it on dark ones
 * (7.6:1 on the window, 6.6:1 on a surface, 6.9:1 for the text on it).
 */
object KpuiGreen {
    val Light = rgb(0x246F45)
    val Dark = rgb(0x4CB87A)
    val OnDark = rgb(0x0A1F14)
}

/**
 * The red of the apps' light themes for what is wrong and what deletes. The components' own
 * (`#D63B30`) is read well on white but stays at 4.2:1 on the apps' window, where "Overdue" and
 * "Delete contact" stand; this one has 4.8:1 there and 5.2:1 on white or with white on it.
 */
private val lightDanger = rgb(0xC9342A)

/**
 * The default apps' light and dark theme (docs/LOOK.md): an off-white or near-black window,
 * white or dark grey surfaces, and one calm accent, kpui's green unless an app picks another.
 * With [snackbars] the themes carry the apps' snackbar look ([withAppSnackbars]); [style] adds
 * an app's own rules to both, such as [withAppNavigation]. What the user picked in [AppLook]
 * goes on top, as far as the app [follows] it.
 */
fun kpuiThemes(
    mode: ThemeMode = ThemeMode.System,
    accentLight: Color = KpuiGreen.Light,
    onAccentLight: Color = Color.White,
    accentDark: Color = KpuiGreen.Dark,
    onAccentDark: Color = KpuiGreen.OnDark,
    snackbars: Boolean = true,
    follows: Follows = Follows.Everything,
    style: (Theme) -> Theme = { it },
): Themes {
    fun Theme.finish(): Theme = style((if (snackbars) withAppSnackbars() else this).withAppRows())
    val light = Theme.light().withAccent(accentLight, onAccentLight)
    val dark = Theme.dark().withAccent(accentDark, onAccentDark)
    return AppThemes(
        light = light.copy(palette = light.palette.copy(window = rgb(0xF4F4F2), surface = Color.White, text = rgb(0x111111), danger = lightDanger)).finish(),
        dark = dark.copy(palette = dark.palette.copy(window = rgb(0x111111), surface = rgb(0x1F1F1F))).finish(),
        mode = mode,
        follows = follows,
    )
}

/**
 * kpui's drop ("Tropfen"): every corner rounded by [radius] except the top-right one, which
 * stays nearly square ([Metrics.dropCorner]). Round enough to sit beside the launcher, odd
 * enough to be recognised. It is what the apps' own surfaces are cut with, and so the one place
 * that gives all of them another shape when the user picked one ([AppLook.shape]).
 */
fun <S : Styled> S.drop(radius: Float = 14f): S =
    // A skin brings the shape of everything along (docs/SKINS.md).
    corners(radius.px, CurrentSkin.current?.takeIf { !it.skin.isDefault }?.theme?.metrics?.cornerStyle ?: AppLook.shape.corners)

/**
 * The corners of what lies along the foot of the screen: cut like a button, in the shape the user
 * picked, at its top, and square where it meets the edge. The components' [sheet] does so by
 * itself; this is for a panel that is not one and looks the same, as a [standingSheet].
 */
fun <S : Styled> S.sheetCorners(): S = drop(SHEET_RADIUS).apply {
    style.radii = style.radii.copy(bottomRight = 0f, bottomLeft = 0f)
}

// That of a sheet in the apps' themes: three times their radius of 10.
private const val SHEET_RADIUS = 30f

/** The [drop] shape filled with [fill]. */
fun Div.drop(fill: Color, radius: Float = 14f) {
    drop(radius); bg(fill)
}

/**
 * The search field of every app: a [searchField], so with a magnifying glass before
 * the words and a button that clears them, 44 px high in the [drop] shape. It floats over the list
 * ([underTop]), so it has the [floatingEdge] of what does.
 * It takes the word a keyboard is still composing; [key] is the id of the field in it.
 *
 * While words are in it, back empties it before it goes anywhere else: whoever searches the first
 * page of an app wants the list back and not to leave the app. A page that is open only to search
 * goes with one back, words or not, and says `backEmpties = false`; so does an app that sorts out
 * by itself what back closes first.
 *
 * Enter calls [onSubmit]. [style] places the whole (`flex1()` in a bar), [field] is for the text
 * field inside (`autoFocus()`).
 */
fun ParentElement.searchPill(
    value: String,
    placeholder: String,
    key: String,
    onSubmit: (() -> Unit)? = null,
    backEmpties: Boolean = true,
    style: Div.() -> Unit = {},
    field: TextInput.() -> Unit = {},
    onChange: (String) -> Unit,
): Div =
    // The glass and the button stand by the theme's height of a control.
    themed(theme.copy(metrics = theme.metrics.copy(controlHeight = SEARCH_HEIGHT.px))) {
        if (backEmpties && value.isNotEmpty()) onBack { onChange("") }
        searchField(value, placeholder, onSubmit, field = {
            includeComposition(); id(key); drop(20f)
            floatingEdge()
            field()
        }, onChange = onChange)
        style()
    }

/** How high a [searchPill] is, and what stands beside it. */
internal const val SEARCH_HEIGHT = 44f

/**
 * The top of an app's first page where searching is how one gets about in it (files, notes,
 * messages, chats, contacts, settings; docs/LOOK.md, "The top is the page's"): the [searchPill]
 * where the app's name would stand, and the page's buttons, [actions], beside it in the one row,
 * [HEADER] high. A name above the field left its row nearly empty and said what the field's
 * placeholder says again ("Search notes").
 *
 * The row stays while the page scrolls and while one types, so it is the whole bar of an
 * [underTop] of `HEADER.px`. [beside] adds what narrows the search between the field and the
 * buttons; [field] is for the text field, as a [searchPill]'s.
 */
internal fun ParentElement.searchTop(
    value: String,
    placeholder: String,
    key: String,
    field: TextInput.() -> Unit = {},
    beside: Div.() -> Unit = {},
    actions: (Div.() -> Unit)? = null,
    onChange: (String) -> Unit,
): Div = div {
    row(); itemsCenter(); h(HEADER.px); px(12.px); gap(6.px); flexNone()
    searchPill(value, placeholder, key, style = { flex1(); minW(0.px) }, field = field, onChange = onChange)
    beside()
    if (actions != null) topActions(actions)
}

/**
 * Makes this box the page of a search that found nothing, in the same words in every app: "No note
 * matches." for a [what] of "note". [hint] says what else to try, where there is something.
 */
internal fun Div.noMatch(what: String, hint: String? = null) = emptyPage(noMatchWords(what), hint)

/** The words of [noMatch], where they do not have a page to themselves. */
internal fun noMatchWords(what: String): String = "No $what matches."

/**
 * A row that is swiped sideways and goes pale into [ground] at its right edge, so that what is cut
 * there reads as "more follows" and not as a fault. The row ends with the fade's width of room:
 * swiped to its end, the last item stands clear of it. [content] fills and styles the row.
 */
fun ParentElement.fadingRow(ground: Color, fade: Float = 32f, content: Div.() -> Unit): Div = div {
    relative(); flexNone(); minW(0.px); maxW(100.percent)
    val strip = Div()
    strip.apply { row(); overflowXScroll(); scrollbars(false); content(); pr(fade.px) }
    add(strip)
    div { absolute(); top(0.px); bottom(0.px); right(0.px); w(fade.px); bg(linearGradient(0f, ground.withAlpha(0f), ground)) }
}

/**
 * [value], a timer, a stopwatch or a call's length, in digits that do not shift as they count.
 * [key] is its id.
 */
fun ParentElement.digits(value: String, size: Float, key: String, weight: FontWeight = FontWeight.Light): Div = div {
    id(key)
    text(value) { size(size.px); weight(weight); tabularNums() }
}

/** A round picture made of initials on a colour picked by [hue], for people without a photo. */
fun avatar(name: String, hue: Float, diameter: Px): Div = div {
    size(diameter); roundedFull(); flexNone(); row(); center()
    bg(hsla(hue, 0.45f, 0.52f))
    text(initials(name)) {
        size(Px(diameter.value * 0.38f)); weight(FontWeight.SemiBold); color(Color.White)
    }
}

/** Adds an [avatar] to this element. */
fun ParentElement.avatar(name: String, hue: Float, diameter: Px): Div =
    add(dev.kpui.examples.apps.avatar(name, hue, diameter))

/** The colour of what heads a page: [picture]'s own, none for a grey one, or that of an [avatar] with [hue]. */
fun headColor(picture: Image?, hue: Float): Color? = if (picture != null) picture.mainColor else hsla(hue, 0.60f, 0.55f)

/**
 * The light of the one thing that heads a page, in its own [color], on the page behind it
 * (docs/LOOK.md, "a glow"): strongest behind the thing itself, which is [size] wide and has its
 * middle [middle] below the top of this element, and gone at about twice that size. It goes first
 * into the page, which has to be `relative()`, so that it lies under the top bar too. Where the
 * page scrolls, [scrolled] says how far, and the light goes along. On a page that does not, it
 * may go into a box around the thing alone: it shines out of it.
 */
fun ParentElement.headGlow(color: Color?, size: Float, middle: Float, scrolled: () -> Float = { 0f }) {
    if (color == null) return
    // Light on a white page tires sooner than on a dark one.
    val light = color.withAlpha(if (theme.isDark) 0.20f else 0.16f)
    val radius = size * 1.2f
    val blur = size * 0.85f
    canvas({ absolute(); left(0.px); right(0.px); top(0.px); h((middle + radius + blur).px) }) {
        val y = middle - scrolled()
        if (y + radius + blur > 0f) soft(Rect(width / 2f - radius, y - radius, 2f * radius, 2f * radius), light, blur)
    }
}

/**
 * The [topShade] of a page that a [headGlow] heads. At rest it is not there, since it would cut
 * the light off under the status bar; it comes over the first [SHADE_COMES] pixels that the page is
 * [scrolled], before anything reaches the title. It goes last into the content of an [underTop]
 * that has no shade of its own (`shade = Color.Transparent`).
 */
internal fun ParentElement.shadeOnceScrolled(scrolled: () -> Float) {
    val page = theme.palette.window
    val whole = dev.kpui.topShade(page)
    canvas({ absolute(); left(0.px); right(0.px); top(0.px); h(whole.style.height as Px) }) {
        val there = (scrolled() / SHADE_COMES).coerceIn(0f, 1f)
        val shade = if (there == 1f) whole else dev.kpui.topShade(page.withAlpha(there))
        if (there > 0f) quad(Rect(0f, 0f, width, this.height), shade.style.background)
    }
}

private const val SHADE_COMES = 16f

/**
 * A stand-in for a picture that is not there, an app's icon above all: a diagonal blend of two
 * hues with the title's initials. With a [sign], an SVG path on a grid of 24, that is drawn in
 * the initials' place.
 */
fun cover(title: String, hueA: Float, hueB: Float, side: Px, radius: Px = 4.px, sign: String? = null): Div = div {
    size(side); flexNone(); rounded(radius); row(); center()
    bg(linearGradient(45f, if (sign != null) signGround(hueA) else hsla(hueA, 0.62f, COVER_LIGHT), hsla(hueB, 0.70f, 0.30f)))
    if (sign != null) {
        // Half the tile, and a line that grows with it: the same sign on a dock's icon and on a
        // child's large tile.
        if (side.value >= 20f) icon(sign) { size(Px(side.value * 0.5f)); stroke(maxOf(1.5f, side.value * 0.034f)); color(Color.White.withAlpha(0.95f)) }
    } else if (side.value >= 40f) {
        text(initials(title)) {
            size(Px(side.value * 0.32f)); weight(FontWeight.Bold); color(Color.White.withAlpha(0.92f))
        }
    }
}

/** How light a cover's brighter end is. */
private const val COVER_LIGHT = 0.46f

/** What a white sign needs against the brightest of its tile: WCAG's 3:1 for a drawing, and a little more. */
private const val SIGN_CONTRAST = 3.1f

/**
 * The brighter end of a cover under a white [sign][cover]: as light as any cover's where a white
 * line stands against it, and darker for the yellows and greens, which the eye takes for
 * brighter than their numbers say (a white line on a yellow of that lightness is at 2.1:1).
 */
private fun signGround(hue: Float): Color {
    var light = COVER_LIGHT
    while (light > 0.2f && 1.05f / (brightness(hsla(hue, 0.62f, light)) + 0.05f) < SIGN_CONTRAST) light -= 0.02f
    return hsla(hue, 0.62f, light)
}

/** WCAG's relative luminance, 0 for black to 1 for white. */
private fun brightness(color: Color): Float {
    fun linear(channel: Int): Float = (channel / 255f).let { if (it <= 0.04045f) it / 12.92f else ((it + 0.055f) / 1.055f).pow(2.4f) }
    return 0.2126f * linear(color.red) + 0.7152f * linear(color.green) + 0.0722f * linear(color.blue)
}

/** Adds a [cover] to this element. */
fun ParentElement.cover(title: String, hueA: Float, hueB: Float, side: Px, radius: Px = 4.px, sign: String? = null): Div =
    add(dev.kpui.examples.apps.cover(title, hueA, hueB, side, radius, sign))

/**
 * How wide a page is between what the phone has at its sides: held sideways, the system's
 * buttons are at one and the camera is at the other. What divides the window's width into
 * columns divides this, or the last column lies under the buttons.
 */
internal fun pageWidth(): Float = contentSize().width

/** How tall a page is between the system's bars, and above the keyboard while it is open. */
internal fun pageHeight(): Float = contentSize().height

/**
 * Whether the page is that of a phone held sideways, wide and low: what stands one above the
 * other upright, a display over its keys, goes side by side there. A keyboard changes nothing
 * about how the phone is held.
 */
internal fun heldSideways(): Boolean {
    val height = pageHeight() + SystemAppearance.keyboardHeight
    return height < LOW_PAGE && pageWidth() > height
}

/**
 * Keeps a page of rows or keys in the middle of a tablet, at most [most] wide: across the whole
 * of it a row's switch is far from its words, and a dial pad's keys are as wide as a hand. On a
 * phone nothing changes. For a [surface], or a page inside it; [within] is how wide the page is
 * where it has only a part of the window ([besideWidth]).
 */
internal fun <S : Styled> S.pageColumn(most: Float = 720f, within: Float = pageWidth()): S = apply {
    val margin = ((within - most) / 2f).coerceAtLeast(0f)
    if (margin > 0f) style.padding = style.padding + Edges(0f, margin, 0f, margin)
}

/**
 * Whether a list and what is opened from it stand side by side: on a tablet, upright too. A phone
 * held sideways may be as wide, but is too low for two of everything. [within] is how wide the page
 * is where a rail stands beside it ([navigationRoom]).
 */
internal fun sideBySide(within: Float = pageWidth()): Boolean = within >= SIDE_BY_SIDE && !heldSideways()

/**
 * Whether an app's main pages are switched by a [navigationRail] at the window's side instead of a
 * bar at its foot: held sideways, where a bar costs a sixth of the height, and from the width of a
 * tablet or a desktop window on. A phone held upright keeps its bar.
 */
internal fun navigationBeside(): Boolean = heldSideways() || pageWidth() >= SIDE_BY_SIDE

/**
 * An app's main pages with what switches them: [tabs], a [navigationItem] each, in a bar at the foot
 * of a phone held upright and in a rail at the side wherever the window is low or wide
 * ([navigationBeside]), where a bar would cost height and be far from the hand. It takes all of the
 * element it is called on, which becomes a row or a column for it.
 *
 * [page] is the page shown and gets the width that the rail leaves it: what divides the page into
 * columns divides that ([navigationRoom]). Whether the rail is [wide], with its labels beside the
 * icons, is the caller's state, which the rail's own button changes with [onWide]. [bar] styles the
 * bar at the foot, and [showsBar] is `false` while something else of the page's own is there.
 */
internal fun Div.navigationFrame(
    wide: Boolean,
    onWide: (Boolean) -> Unit,
    tabs: Div.() -> Unit,
    showsBar: Boolean = true,
    bar: Div.() -> Unit = {},
    page: Div.(width: Float) -> Unit,
) {
    val beside = navigationBeside()
    if (beside) {
        row()
        // Held sideways there is no height for a button that only widens the rail.
        val low = heldSideways()
        navigationRail(wide && !low, onExpandedChange = if (low) null else onWide) { tabs() }
    }
    div {
        col(); flex1(); minW(0.px); minH(0.px)
        page(navigationRoom(wide))
    }
    if (!beside && showsBar) navigationBar(style = bar) { tabs() }
}

/** How wide a page is in a [navigationFrame] whose rail is [wide] or not: the window's width less the rail's, if there is one. */
internal fun navigationRoom(wide: Boolean): Float =
    pageWidth() - if (!navigationBeside()) 0f else if (wide && !heldSideways()) WIDE_RAIL else RAIL

/** How wide the list is where it stands beside what is opened from it, on a page [within] wide. */
internal fun listWidth(within: Float = pageWidth()): Float = (within * 0.4f).coerceIn(NARROW_LIST, LIST_WIDTH)

/** How wide what is opened from a list is beside it, on a page [within] wide. */
internal fun besideWidth(within: Float = pageWidth()): Float = within - listWidth(within)

/** The left part of a page [within] wide whose list stands beside what is opened from it ([sideBySide]). */
internal fun ParentElement.listHalf(within: Float = pageWidth(), content: Div.() -> Unit): Div = div {
    id("list-half"); col(); relative(); flexNone(); w(listWidth(within).px)
    borderR(1.px); borderColor(theme.palette.border)
    content()
}

/** The other part of it, until something of the list is chosen: [icon], and [words] that say what to do. */
internal fun Div.nothingOpen(icon: String, words: String) {
    id("nothing-open"); emptyPage(words, icon = icon)
}

/** The colour behind the row of what is open beside its list. */
internal fun openRow(): Color = theme.palette.accent.withAlpha(0.12f)

/**
 * Takes a page's title row away while the keyboard leaves the page next to no height, as it does
 * on a phone held sideways: the field that is typed into and what it finds need the room. It is
 * back as soon as the keyboard closes. Not [hidden]: a form that was opened from the title row is
 * part of it and stays open.
 */
internal fun <S : Styled> S.awayWhileTyping(): S = apply {
    if (typingAway()) {
        h(0.px); overflowHidden()
    }
}

/** Whether [awayWhileTyping] takes the title row away now. */
internal fun typingAway(): Boolean = SystemAppearance.keyboardHeight > 0f && pageHeight() < TYPING_PAGE

/** How high a title row of [height] is now, with [awayWhileTyping]: for the room of an [underTop]. */
internal fun titleHeight(height: Float = HEADER): Float = if (typingAway()) 0f else height

/**
 * What [block] adds above a list at the top of an [underTop]'s content: a notice that says
 * something once ([whatsNew], [moving]), which stays where it is while the list scrolls. It
 * begins below the bar, [room] down; the room the list itself still has to leave at its top is
 * returned, none when there was a notice.
 */
internal fun Div.topNotices(room: Px, block: Div.() -> Unit): Px {
    val box = Div()
    box.block()
    if (box.children.isEmpty()) return room
    box.apply { col(); flexNone(); pt(room) }
    add(box)
    return 0.px
}

/** The default apps' header, 60 px high (docs/LOOK.md), on the first page and on those behind it. */
internal const val HEADER = 60f

/** The bar with the tabs at the foot of the default apps (docs/LOOK.md): the chosen one is a block of 48. */
internal const val TAB_BAR = 56f

/**
 * How far a card stands from the window's edge, and a row or a grid of them with its first and last one
 * (docs/DESIGN-STANDARDS.md, section 3): as far as the search field and the actions in the bar above it,
 * so that the edges are one line from the top of the page to its foot.
 */
internal const val CARD_EDGE = 12f

/** The gap between two cards that stand for a thing each, over one another and side by side. */
internal const val CARD_GAP = 8f

/**
 * Rows that share a card, [CARD_EDGE] from the edge of the page, or [edge] in a column that stands
 * there already. Each row brings its own ground: the lines between them come from the gap, through
 * which the window shows.
 */
internal fun ParentElement.card(edge: Float = CARD_EDGE, rows: Div.() -> Unit): Div = div {
    col(); gap(1.px); mx(edge.px); flexNone(); overflowHidden(); drop(20f)
    rows()
}

/**
 * One of a few things to choose, each in a row with a radio button at its end: a [listItem] whose row
 * takes the pointer and whose button takes the keyboard and the screen reader, as the switch of a
 * [switchItem] does. So Tab stops once at a row, and not at the row and at the button in it.
 */
internal fun ParentElement.choiceItem(key: String, title: String, chosen: Boolean, enabled: Boolean = true, style: Div.() -> Unit = {}, onPick: () -> Unit): Div =
    listItem(title, style = {
        id(key); minH(52.px)
        if (enabled) pressedAsRow(onPick) else textColor(theme.palette.textMuted)
        style()
    }) { radio(chosen, enabled = enabled) { onPick() } }

/**
 * A [switchItem] whose switch has an id of its own, [switchKey], where a [switchItem] calls each of them
 * "switch": by that one of a page's many is found.
 */
internal fun ParentElement.toggleItem(
    key: String, switchKey: String, title: String, on: Boolean, detail: String? = null, enabled: Boolean = true,
    start: (Div.() -> Unit)? = null, style: Div.() -> Unit = {}, onChange: (Boolean) -> Unit,
): Div = listItem(title, detail, start = start, style = {
    id(key)
    if (enabled) pressedAsRow { onChange(!on) } else textColor(theme.palette.textMuted)
    style()
}) { switch(on, enabled, style = { id(switchKey); label(title) }, onChange = onChange) }

// What a [listItem] with an `onClick` does for the pointer, for a row that leaves the focus to what is at its end.
private fun Div.pressedAsRow(onTap: () -> Unit) {
    cursorPointer()
    rowPressed()
    onClick { onTap() }
}

// On the ground of the card: the component's own are veils, through which the window would show.
private fun Div.rowPressed() {
    val palette = theme.palette
    hover { bg(palette.surfaceHover) }
    active { bg(palette.surfacePressed) }
}

/**
 * What makes a button of a row, a card or a tile that is built by hand because it is more than the two
 * lines of a [listItem]: Tab stops at it, Enter presses it, and a ring shows where the keyboard is, or
 * its ground where it lies [flush] with others in a [card], which would cut a ring off. [spoken] is read
 * in place of the texts in it.
 */
internal fun Div.asButton(spoken: String? = null, flush: Boolean = false): Div = apply {
    role(Role.Button); takesFocus(flush)
    if (spoken != null) label(spoken)
}

/** What [asButton] does for the keyboard alone, for a box to tick or one of a few to choose, which have a role of their own. */
internal fun Div.takesFocus(flush: Boolean = false): Div = apply {
    focusable()
    val ring = theme.palette.focusRing
    focusVisible { if (flush) bg(ring) else shadow(ring, blur = 0.px, spread = 2.px) }
}

/**
 * For a [listItem] that lies on the page or in a box with a margin of its own, and not in a [card]: without
 * a ground, in line with what stands over and under it, and round where a press or the keyboard shows it.
 */
internal fun Div.bareRow(gap: Float = 12f) { px(0.px); py(0.px); gap(gap.px); bg(Color.Transparent); rounded(12.px) }

/**
 * The round button with a sign in an app's bars and rows: an [iconButton] as large as a finger needs it in
 * every window, with a sign of 22 px. A press takes the focus, so it ends what is typed in a field as a press
 * beside one does.
 */
internal fun ParentElement.barButton(key: String, path: String, label: String, filled: Boolean = false, enabled: Boolean = true, style: Div.() -> Unit = {}, onTap: () -> Unit): Div =
    iconButton(path, label, enabled = enabled, filled = filled) {
        id(key); size(FINGER_CONTROL.px); p(11.px)
        onClick { onTap() }
        style()
    }

// From this width on a list has company.
internal const val SIDE_BY_SIDE = 720f

private const val LIST_WIDTH = 400f

// How wide the components' [navigationRail] is, narrow and with its labels beside the icons.
private const val RAIL = 80f
private const val WIDE_RAIL = 240f

// As wide as a phone, for which the rows are made: a phone number is not cut off.
private const val NARROW_LIST = 360f

// Lower than any phone held upright and higher than any held sideways.
internal const val LOW_PAGE = 480f

// A title, a field and two rows of what it finds.
private const val TYPING_PAGE = 240f

/** The first letters of the first two words. */
internal fun initials(name: String): String =
    name.split(' ').filter { it.isNotBlank() && it[0].isLetterOrDigit() }.take(2)
        .joinToString("") { it.take(1).uppercase() }

/** Minutes and seconds, as players and timers show them: `3:07`, and from an hour on `1:02:03`. */
internal fun formatDuration(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    fun two(n: Int) = n.toString().padStart(2, '0')
    return if (s < 3600) "${s / 60}:${two(s % 60)}" else "${s / 3600}:${two(s / 60 % 60)}:${two(s % 60)}"
}

/**
 * The apps' look for the components' [snackbar], as style rules on top of the theme: the drop
 * shape, a dark bar in light and dark themes alike, and a green action. Each app adds it to its
 * themes; where a bar sits stays with the screen that shows it.
 */
fun Theme.withAppSnackbars(): Theme = copy(
    styles = styles.extend {
        rule("snackbar") {
            drop(18f); minH(52.px); pl(18.px); shadowNone()
            bg(if (theme.isDark) rgb(0x2C2C2C) else rgb(0x222222)); textColor(Color.White)
        }
        rule("snackbar.action") {
            // The dark theme's green, or the user's colour in its place: the bar is dark in both themes (6.4:1 and more on it).
            h(40.px); px(14.px); drop(14f); textColor(AppLook.color?.dark ?: KpuiGreen.Dark)
        }
    },
)

/**
 * The apps' look for the components' [listItem] and [switchItem], as style rules on top of the theme: white
 * rows that share a [card], the title over a smaller line. An app whose pages are written larger gives
 * its own [title], [detail] and [height], and what the two lines stand [apart]; what one row alone has
 * differently stays with that row.
 */
internal fun Theme.withAppRows(title: Float = 15f, detail: Float = 12f, height: Float = 56f, apart: Float = 0f): Theme = copy(
    styles = styles.extend {
        rule("listitem") {
            gap(14.px); px(16.px); py(10.px); minH(height.px); bg(theme.palette.surface)
            // The component gives the hand to a row that takes a click, and only such a row is pressed.
            if (style.cursor != null) rowPressed()
        }
        rule("listitem.selected") {
            val open = openRow()
            bg(open); hover { bg(open) }
        }
        rule("listitem.title") { textSize(title.px) }
        // The component itself keeps the lines 2 px apart.
        rule("listitem.detail") { textSize(detail.px); mt((apart - 2f).px) }
    },
)

/**
 * The apps' look for the components' [navigationBar] and [navigationRail], as style rules on top of the theme: a bar
 * [TAB_BAR] high and without a colour of its own, and the chosen page a drop of the surface colour in the text's colour
 * instead of a tinted icon. A tap on an item leaves the focus where it was, as the apps' own
 * bars did; the Tab key still stops at each, or an app could not be walked without a pointer.
 */
fun Theme.withAppNavigation(): Theme = copy(
    styles = styles.extend {
        rule("navigationbar") { h(TAB_BAR.px); bg(Color.Transparent); borderT(0.px) }
        rule("navigationrail") { bg(Color.Transparent); borderR(0.px) }
        rule("navigationaction") { drop(20f) }
        rule("navigationitem") { textColor(theme.palette.textMuted); keepFocus() }
        rule("navigationitem.selected") {
            drop(16f); bg(theme.palette.surface); textColor(theme.palette.text)
        }
    },
)
