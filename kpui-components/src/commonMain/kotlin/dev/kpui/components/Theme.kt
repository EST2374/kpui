package dev.kpui.components

import dev.kpui.Color
import dev.kpui.Div
import dev.kpui.Px
import dev.kpui.SystemAppearance
import dev.kpui.globalState
import dev.kpui.px
import dev.kpui.rgb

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
    /** `null` uses the platform's UI font. */
    val fontFamily: String? = null,
)

/**
 * The look of the component set, built like Qt's styling: a base look that you adjust in layers.
 *
 * 1. [palette] and [metrics] change colours and sizes everywhere.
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
 * ThemeManager.light = brand
 * ```
 */
data class Theme(
    val name: String,
    val isDark: Boolean,
    val palette: Palette,
    val metrics: Metrics = Metrics(),
    val styles: StyleSheet = StyleSheet.Empty,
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
                onAccent = rgb(0xFFFFFF),
                danger = rgb(0xE5584D),
                onDanger = rgb(0xFFFFFF),
                focusRing = rgb(0x4C8DFF).withAlpha(0.45f),
                selection = rgb(0x4C8DFF).withAlpha(0.35f),
                track = rgb(0x3B3E46),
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
 * `radio.indicator`, `radio.indicator.selected`, `switch`, `switch.on`, `switch.thumb`,
 * `slider`, `slider.track`, `slider.fill`, `slider.thumb`, `textfield`, `progress`,
 * `progress.fill`, `card`, `divider`, `menu`, `menu.item`, `menu.item.danger`, `menu.separator`,
 * `tooltip`, `dialog`, `sheet`, `sheet.handle`. Any other name is a class you apply with
 * [styleClass].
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
}

enum class ThemeMode { System, Light, Dark }

/**
 * Holds the active themes. All three properties are reactive: assigning one redraws every
 * window, so switching between light and dark or swapping a whole theme is one assignment.
 */
object ThemeManager {
    var light: Theme by globalState(Theme.light())
    var dark: Theme by globalState(Theme.dark())

    /** [ThemeMode.System] follows the operating system's light/dark setting. */
    var mode: ThemeMode by globalState(ThemeMode.System)

    val current: Theme
        get() = when (mode) {
            ThemeMode.Light -> light
            ThemeMode.Dark -> dark
            ThemeMode.System -> if (SystemAppearance.isDark) dark else light
        }
}

/** The theme in effect right now. Read it in `render` for colours that follow the theme. */
val theme: Theme get() = ThemeManager.current

/** Applies the theme's rules for a class name of your own, like a CSS class or a Qt object name. */
fun <D : Div> D.styleClass(name: String): D = apply { theme.styles.apply(this, name) }
