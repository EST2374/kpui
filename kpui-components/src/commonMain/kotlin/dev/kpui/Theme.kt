package dev.kpui

/**
 * The colours every component draws with, comparable to Qt's `QPalette`. Changing a role here
 * recolours all components that use it.
 */
data class Palette(
    /** Background of the window. */
    val window: Color,
    /** Background of raised areas: cards, inputs, default buttons. */
    val surface: Color,
    val surfaceHover: Color,
    val surfacePressed: Color,
    val text: Color,
    val textMuted: Color,
    val border: Color,
    /** Border of a control under the pointer. */
    val borderStrong: Color,
    /** The highlight colour: primary buttons, checked boxes, focus. */
    val accent: Color,
    /** Text and icons on top of [accent]. */
    val onAccent: Color,
    val danger: Color,
    val onDanger: Color,
    /** Halo around the focused control. */
    val focusRing: Color,
    /** Background of selected text. */
    val selection: Color,
    /** Unfilled part of sliders, progress bars and switches. */
    val track: Color,
)

/** Sizes shared by all components. */
data class Metrics(
    val radius: Px = 6.px,
    /** Height of buttons and text fields. */
    val controlHeight: Px = 32.px,
    val spacing: Px = 8.px,
    /**
     * One step of the spacing scale: `gap(2)`, `p(4)` or `w(10)` with a whole number mean that
     * many of these, as in Tailwind, whose step is 4 px as well. `gap(8.px)` stays 8 pixels.
     */
    val spacingUnit: Px = 4.px,
    val fontSize: Px = 14.px,
    val borderWidth: Px = 1.px,
    /**
     * The nearly square top-right corner of the drop shape that kpui's apps give their surfaces
     * (`rounded(r, dropCorner, r, r)`, docs/LOOK.md). One value per theme, so an app does not
     * mix 4 and 6 px corners.
     */
    val dropCorner: Px = 4.px,
    /** `null` uses the platform's UI font. */
    val fontFamily: String? = null,
    /** How the corners of buttons, fields, cards, menus and dialogs are cut. */
    val cornerStyle: CornerStyle = CornerStyle.Round,
)

/**
 * How the components' popups come in and go out: nothing that pops up just appears or
 * vanishes (`docs/LOOK.md`, "Motion: nothing just pops up"). Each is a [PopoverMotion], so a
 * theme can make one kind slower, quicker or different, and [None] or [scaled] change all:
 *
 * ```
 * ThemeManager.light = Theme.light().copy(motion = Motion.None)        // a test that looks at pixels
 * val calm = theme.copy(motion = theme.motion.scaled(1.5f))
 * ```
 *
 * The system's wish for less motion ([SystemAppearance.motion]) is applied on top of these.
 */
data class Motion(
    /** Tooltips: they only fade. */
    val tooltip: PopoverMotion = PopoverMotion.fade(100, 75),
    /** Menus and context menus: they fade while they unfold from 95 % out of what opened them. */
    val menu: PopoverMotion = PopoverMotion.grow(150, 100, 0.95f),
    /** Dialogs and the command palette: they fade and grow from 96 % into place, and their scrim fades with them. */
    val dialog: PopoverMotion = PopoverMotion.grow(200, 150, 0.96f),
    /** Sheets and drawers: they slide from their edge, and their scrim fades with the distance. */
    val sheet: PopoverMotion = PopoverMotion.slide(250, 200),
    /** Pages over the whole window: they only fade, as something this large moves too much of what is seen. */
    val page: PopoverMotion = PopoverMotion.fade(200, 150),
    /** What floats over a screen ([floating]), a snackbar: it fades while it rises a few pixels into place. */
    val floating: PopoverMotion = PopoverMotion.shift(150, 100, 8f),
) {
    /** The same motions with every duration multiplied by [factor]: 2 is half as fast, 0 is none. */
    fun scaled(factor: Float): Motion = Motion(
        tooltip.scaled(factor), menu.scaled(factor), dialog.scaled(factor), sheet.scaled(factor), page.scaled(factor),
        floating.scaled(factor),
    )

    companion object {
        /** No motion: every popup is there at once and gone at once. */
        val None = Motion(
            PopoverMotion.None, PopoverMotion.None, PopoverMotion.None, PopoverMotion.None, PopoverMotion.None,
            PopoverMotion.None,
        )
    }
}

/**
 * The look of the component set, built like Qt's styling: a base look that you adjust in layers.
 *
 * 1. [palette] and [metrics] change colours and sizes everywhere, [motion] how popups move.
 * 2. [styles] holds per-component rules, like a Qt style sheet; add some with [styled].
 * 3. Every component takes a trailing block, where a single instance can override anything.
 *
 * ```
 * val brand = Theme.light()
 *     .copy(palette = Theme.light().palette.copy(accent = rgb(0x7C3AED)))
 *     .styled {
 *         button { roundedFull() }
 *         rule("card") { shadowMd() }
 *     }
 * ThemeManager.light = brand        // or a window's own: window.themes = Themes(light = brand)
 * ```
 */
data class Theme(
    val name: String,
    val isDark: Boolean,
    val palette: Palette,
    val metrics: Metrics = Metrics(),
    val styles: StyleSheet = StyleSheet.Empty,
    val motion: Motion = Motion(),
) {
    /** A copy of this theme recoloured around [accent], including focus ring and text selection. */
    fun withAccent(accent: Color, onAccent: Color = palette.onAccent): Theme = copy(
        palette = palette.copy(
            accent = accent,
            onAccent = onAccent,
            focusRing = accent.withAlpha(if (isDark) 0.45f else 0.35f),
            selection = accent.withAlpha(if (isDark) 0.35f else 0.28f),
        ),
    )

    /** A copy of this theme with additional style rules. Later rules win over earlier ones. */
    fun styled(block: StyleSheetBuilder.() -> Unit): Theme = copy(styles = styles.extend(block))

    companion object {
        fun light(): Theme = Theme(
            name = "Light",
            isDark = false,
            palette = Palette(
                window = rgb(0xF4F5F7),
                surface = rgb(0xFFFFFF),
                surfaceHover = rgb(0xF0F1F3),
                surfacePressed = rgb(0xE4E6EA),
                text = rgb(0x1B1D21),
                textMuted = rgb(0x6A707C),
                border = rgb(0xD5D8DE),
                borderStrong = rgb(0xB4B9C2),
                accent = rgb(0x2F6FEB),
                onAccent = rgb(0xFFFFFF),
                danger = rgb(0xD63B30),
                onDanger = rgb(0xFFFFFF),
                focusRing = rgb(0x2F6FEB).withAlpha(0.35f),
                selection = rgb(0x2F6FEB).withAlpha(0.28f),
                track = rgb(0xDDE0E5),
            ),
        )

        fun dark(): Theme = Theme(
            name = "Dark",
            isDark = true,
            palette = Palette(
                window = rgb(0x1C1D21),
                surface = rgb(0x26282D),
                surfaceHover = rgb(0x30333A),
                surfacePressed = rgb(0x3A3D45),
                text = rgb(0xE3E5EA),
                textMuted = rgb(0x9A9FAB),
                border = rgb(0x3B3E46),
                borderStrong = rgb(0x555A65),
                accent = rgb(0x4C8DFF),
                // Dark text: white on these lighter fills stays under 4.5:1 (3.2:1 and 3.6:1).
                onAccent = rgb(0x0F1218),
                danger = rgb(0xE5584D),
                onDanger = rgb(0x150A0A),
                focusRing = rgb(0x4C8DFF).withAlpha(0.45f),
                selection = rgb(0x4C8DFF).withAlpha(0.35f),
                // Lighter than `border`, not darker: a switch that is off and the rest of a
                // slider are things of their own on a surface (1.8:1), where a hairline only
                // parts two areas (1.4:1). The two were nearly the same grey.
                track = rgb(0x4A4E58),
            ),
        )
    }
}

/**
 * Per-component style rules, the counterpart of a Qt style sheet. A rule is a block of ordinary
 * styling calls that is applied to every component with a matching selector, after the base
 * look and before the instance's own block.
 *
 * Selectors are plain names. Built-in ones: `button`, `button.primary`, `button.ghost`,
 * `button.danger`, `checkbox`, `checkbox.indicator`, `checkbox.indicator.checked`, `radio`,
 * `radio.indicator`, `radio.indicator.selected`, `switch`, `switch.on`, `switch.thumb`, `switch.thumb.on`,
 * `slider`, `slider.track`, `slider.fill`, `slider.thumb`, `textfield`, `progress`,
 * `progress.fill`, `card`, `divider`, `menu`, `menu.item`, `menu.item.danger`, `menu.separator`,
 * `tooltip`, `dialog`, `sheet`, `sheet.handle`, `drawer`, `page`, `snackbar`, `snackbar.action`, `iconbutton`,
 * `iconbutton.selected`, `chip`, `chip.selected`, `navigationbar`, `navigationitem`,
 * `navigationitem.selected`, `navigationrail`, `navigationdrawer`, `navigationheading`,
 * `navigationaction`, `listitem`, `listitem.selected`, `listitem.title`, `listitem.detail`, `listgroup`,
 * `listgroup.title`, `swipeactions`, `swipeaction`, `timepicker`, `timepicker.part`, `timepicker.part.selected`,
 * `timepicker.dial`, `timewheels`, `timewheels.band`, `timewheels.wheel`, `datepicker`,
 * `datepicker.header`, `datepicker.weekday`, `datepicker.day`,
 * `datepicker.day.today`, `datepicker.day.selected`, `segmented`, `segmented.segment`,
 * `segmented.segment.selected`, `select`, `select.option.selected`, `progresscircle`,
 * `qrcode`, `barchart`, `barchart.bar`, `barchart.bar.selected`, `barchart.goal`,
 * `barchart.label`, `badge`, `badge.dot`, `searchfield`, `searchfield.input`, `navhost`,
 * `navhost.screen`. Any other name is a class you apply with [styleClass].
 */
class StyleSheet internal constructor(private val rules: Map<String, List<Div.() -> Unit>>) {
    /** Runs every rule registered for [selector] on [target]. */
    fun apply(target: Div, selector: String) {
        val matching = rules[selector] ?: return
        for (rule in matching) target.rule()
    }

    fun extend(block: StyleSheetBuilder.() -> Unit): StyleSheet {
        val builder = StyleSheetBuilder()
        builder.block()
        if (builder.rules.isEmpty()) return this
        val merged = HashMap<String, List<Div.() -> Unit>>(rules)
        for ((selector, added) in builder.rules) merged[selector] = (merged[selector] ?: emptyList()) + added
        return StyleSheet(merged)
    }

    /** The rules of both: [other]'s run after these, so they win where the two disagree. */
    operator fun plus(other: StyleSheet): StyleSheet {
        if (other.rules.isEmpty()) return this
        val merged = HashMap<String, List<Div.() -> Unit>>(rules)
        for ((selector, added) in other.rules) merged[selector] = (merged[selector] ?: emptyList()) + added
        return StyleSheet(merged)
    }

    companion object {
        val Empty = StyleSheet(emptyMap())
    }
}

class StyleSheetBuilder internal constructor() {
    internal val rules = LinkedHashMap<String, MutableList<Div.() -> Unit>>()

    /** Adds a rule for any selector, built-in or your own class name. */
    fun rule(selector: String, style: Div.() -> Unit) {
        rules.getOrPut(selector) { ArrayList() }.add(style)
    }

    /** All buttons, or only those of one [variant]. */
    fun button(variant: ButtonVariant? = null, style: Div.() -> Unit) =
        rule(if (variant == null) "button" else "button.${variant.name.lowercase()}", style)

    fun textField(style: Div.() -> Unit) = rule("textfield", style)

    /** Text areas, after the [textField] rules, which apply to them as well. */
    fun textArea(style: Div.() -> Unit) = rule("textarea", style)
    fun checkbox(style: Div.() -> Unit) = rule("checkbox", style)
    fun radio(style: Div.() -> Unit) = rule("radio", style)
    fun switch(style: Div.() -> Unit) = rule("switch", style)
    fun slider(style: Div.() -> Unit) = rule("slider", style)
    fun card(style: Div.() -> Unit) = rule("card", style)

    /** The box of menus and context menus; their entries are `menu.item`. */
    fun menu(style: Div.() -> Unit) = rule("menu", style)
    fun menuItem(style: Div.() -> Unit) = rule("menu.item", style)
    fun tooltip(style: Div.() -> Unit) = rule("tooltip", style)
    fun dialog(style: Div.() -> Unit) = rule("dialog", style)
    fun sheet(style: Div.() -> Unit) = rule("sheet", style)
    fun drawer(style: Div.() -> Unit) = rule("drawer", style)
    fun page(style: Div.() -> Unit) = rule("page", style)
}

/** Which theme of a [Themes] applies: the one the operating system's setting asks for, or one of the two. */
enum class ThemeMode { System, Light, Dark }

/**
 * A light and a dark theme and which of them applies. All three properties are `state`:
 * assigning one renders again the views that read [theme] under these themes, so switching
 * between light and dark or rebranding is one assignment.
 *
 * [ThemeManager] is the one every window starts with. A window can have its own
 * ([Window.themes]) and a part of a window too ([themed]):
 *
 * ```
 * val brand = Themes(light = Theme.light().withAccent(green), dark = Theme.dark().withAccent(green))
 * window.themes = brand
 * brand.mode = ThemeMode.Dark      // this window turns dark, others stay as they are
 * ```
 */
open class Themes(
    light: Theme = Theme.light(),
    dark: Theme = Theme.dark(),
    mode: ThemeMode = ThemeMode.System,
) : Entity() {
    var light: Theme by state(light)
    var dark: Theme by state(dark)

    /** [ThemeMode.System] follows the operating system's light/dark setting. */
    var mode: ThemeMode by state(mode)

    /**
     * The theme that applies now: [light] or [dark], as [mode] says. A subclass can put
     * something of its own on top, a colour the user picked for instance: what it reads from
     * `state` renders the views again when it changes. This is read for every component, so
     * give the same theme object back as long as nothing changed.
     */
    open val current: Theme
        get() = when (mode) {
            ThemeMode.Light -> light
            ThemeMode.Dark -> dark
            ThemeMode.System -> if (SystemAppearance.isDark) dark else light
        }
}

/**
 * The themes of every window that has none of its own ([Window.themes]) and of code outside
 * a window's frame. Changing them renders again the views that read [theme] under them.
 */
object ThemeManager : Themes()

/**
 * What applies at one place of the tree: the [Themes] of the window or of a [themed] subtree,
 * and, inside `themed(theme)`, that one theme. A data class, so that a parent providing the
 * same again leaves the views below it as they are.
 */
private data class ThemeChoice(val themes: Themes, val fixed: Theme?)

private val ThemeManagerChoice = ThemeChoice(ThemeManager, null)

private val CurrentTheme = Inherited("theme") { ThemeManagerChoice }

/**
 * The theme in effect where the code runs. Read it in `render` (and in the blocks of
 * components) for colours that follow the theme: it is the theme of the nearest [themed]
 * around the element being built, else that of the window ([Window.themes]), else
 * [ThemeManager]'s. Handlers run outside the tree and get [ThemeManager]'s: read the theme in
 * `render` and keep it in a local for them.
 */
val theme: Theme
    get() {
        val choice = CurrentTheme.current
        return choice.fixed ?: choice.themes.current
    }

/**
 * The [Themes] in effect where the code runs, the pair a theme switch changes: those of the
 * nearest `themed(themes)`, else the window's, else [ThemeManager]. Inside `themed(theme)` with
 * a single theme it is still the pair around that. Ask for it in `render` and keep it for a
 * handler: `val themes = themes(); button("Dark") { onClick { themes.mode = ThemeMode.Dark } }`.
 */
fun themes(): Themes = CurrentTheme.current.themes

/**
 * Adds a [Div] inside which [theme] applies, whatever the window's mode: a dark sidebar in a
 * light window, a preview of a theme the user is editing. The block styles the div and builds
 * its content, and reads [theme] as the new one already:
 *
 * ```
 * themed(Theme.dark()) {
 *     bg(theme.palette.window); p(4)
 *     button("Run") { }                // a dark button
 *     child(console)                   // and every view inside
 * }
 * ```
 *
 * Text inside has the theme's text colour, whatever colour text has around the div; another one
 * is set in the block (`textColor`) or on the text. The div has no background until it is given
 * one. Views inside it render again when the theme given here changes. Menus, dialogs and
 * tooltips opened inside it take it too.
 */
fun ParentElement.themed(theme: Theme, block: Div.() -> Unit = {}): Div =
    provide(CurrentTheme, ThemeChoice(CurrentTheme.current.themes, theme)) { inItsTheme(block) }

/** Creates a [Div] inside which [theme] applies; see the [themed] that adds it. */
fun themed(theme: Theme, block: Div.() -> Unit = {}): Div =
    provide(CurrentTheme, ThemeChoice(CurrentTheme.current.themes, theme)) { inItsTheme(block) }

/**
 * Adds a [Div] inside which [themes] apply, with their own light/dark [Themes.mode]: a part of
 * the window that its user can switch on its own, or an app that brings its own look into a
 * window of another one.
 */
fun ParentElement.themed(themes: Themes, block: Div.() -> Unit = {}): Div =
    provide(CurrentTheme, ThemeChoice(themes, null)) { inItsTheme(block) }

/** Creates a [Div] inside which [themes] apply; see the [themed] that adds it. */
fun themed(themes: Themes, block: Div.() -> Unit = {}): Div =
    provide(CurrentTheme, ThemeChoice(themes, null)) { inItsTheme(block) }

/**
 * What [themed] does with its div, inside which [theme] is the new one already. The colour of
 * text is inherited from the box around it and not from the theme, so without this a text that
 * names no colour would keep that of the theme outside: near black in a dark part of a light
 * window, and right again as soon as the window is dark as well.
 */
private fun Div.inItsTheme(block: Div.() -> Unit) {
    textColor(theme.palette.text)
    block()
}

/**
 * The themes of this window: [ThemeManager] until assigned. Two windows of one process (two
 * apps, two Android activities, screenshots in light and dark) each get their own look this
 * way, without changing the other's. Assigning renders the window's views again, except those
 * inside a [themed] part; changing a property of the [Themes] renders the views that read
 * [theme] under them.
 */
var Window.themes: Themes
    get() = this[CurrentTheme].themes
    set(value) {
        this[CurrentTheme] = if (value === ThemeManager) ThemeManagerChoice else ThemeChoice(value, null)
    }

/** Applies the theme's rules for a class name of your own, like a CSS class or a Qt object name. */
fun <D : Div> D.styleClass(name: String): D = apply { theme.styles.apply(this, name) }
