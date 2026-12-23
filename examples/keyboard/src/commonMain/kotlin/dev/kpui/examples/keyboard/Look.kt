package dev.kpui.examples.keyboard

import dev.kpui.*

// The keyboard is an app of its own (it may not go online, so it is not part of the
// development APK), and these few pieces of the apps' look are copied from
// examples/apps' Look.kt, Common.kt and Confirm.kt rather than pulling in every app with them.

/** The shapes the keys can have, by the names kpui's apps keep them under (their `AppShape`). */
enum class KeyShape(val title: String, val corners: CornerStyle) {
    Drop("Drop", CornerStyle.Drop),
    Round("Round", CornerStyle.Round),
    Pill("Pill", CornerStyle.Pill),
    Square("Square", CornerStyle.Square),
    Leaf("Leaf", CornerStyle.Leaf),

    /** Not only a shape: the colours of Google's Material 3 as well. */
    Material("Material 3", CornerStyle.Pill),
}

/** The shades of the colour [seed] that can be read on a light and on a dark keyboard, as the apps' `AppColor` has them. */
data class KeyColor(val seed: Color, val light: Color, val dark: Color, val onDark: Color) {
    companion object {
        /** The shades of any colour. */
        fun of(seed: Color): KeyColor =
            if (seed == GREEN) KeyColor(seed, GREEN, rgb(0x4CB87A), rgb(0x0A1F14))
            else KeyColor(
                seed,
                light = seed.withTone(seed.tone.coerceIn(35f, 45.5f)),
                dark = seed.withTone(seed.tone.coerceIn(66f, 82f), 80f),
                onDark = seed.withTone(8f, 20f),
            )

        /** What the settings offer by name: those of the apps. */
        val named: List<Pair<String, KeyColor>> = listOf(
            "Green" to of(GREEN),
            "Teal" to of(rgb(0x00897B)),
            "Blue" to of(rgb(0x1E6FE0)),
            "Purple" to of(rgb(0x7E3FC8)),
            "Pink" to of(rgb(0xD81B72)),
            "Red" to of(rgb(0xD32F2F)),
            "Orange" to of(rgb(0xE8650A)),
            "Yellow" to of(rgb(0xF5B800)),
            "Graphite" to of(rgb(0x5F6368)),
        )
    }
}

// kpui's calm green (docs/LOOK.md).
private val GREEN = rgb(0x246F45)

/**
 * The shape and the colour of the keys. They are those picked for all of kpui's apps in kpui
 * Settings, which the host asks for and says here ([appsChose]), until the user picks others for
 * the keyboard alone.
 */
class KeyboardLook(settings: SettingsStore = SettingsStore.inMemory()) : Entity() {
    /** Whether the keys look as kpui's apps do. */
    var asInTheApps: Boolean by saved("keyboard.look.asInTheApps", true, settings)
        private set

    // The apps' choice is kept too, so that the keyboard has it at once when its process starts.
    private var appsShape: String by saved("keyboard.look.apps.shape", "", settings)
    private var appsColor: String by saved("keyboard.look.apps.color", "", settings)
    private var ownShape: String by saved("keyboard.look.shape", "", settings)
    private var ownColor: String by saved("keyboard.look.color", "", settings)

    /** The shape of the keys. */
    val shape: KeyShape
        get() {
            val name = if (asInTheApps) appsShape else ownShape
            return KeyShape.entries.firstOrNull { it.name == name } ?: KeyShape.Drop
        }

    /** The colour of the action key and of what is chosen. */
    val color: KeyColor
        get() {
            val hex = if (asInTheApps) appsColor else ownColor
            val seed = hex.toIntOrNull(16)?.let(::rgb) ?: GREEN
            return KeyColor.named.firstOrNull { it.second.seed == seed }?.second ?: KeyColor.of(seed)
        }

    /** What is picked in kpui Settings: a [shape] by its name and a [color] as RRGGBB, `null` for the look as designed. */
    fun appsChose(shape: String?, color: String?) {
        if (shape.orEmpty() != appsShape) appsShape = shape.orEmpty()
        if (color.orEmpty() != appsColor) appsColor = color.orEmpty()
    }

    /** Whether the keys follow the apps; those that stop doing so stay as they are until something else is picked. */
    fun follow(apps: Boolean) {
        if (!apps && asInTheApps) {
            ownShape = appsShape
            ownColor = appsColor
        }
        asInTheApps = apps
    }

    /** Gives the keys a [shape] of their own. */
    fun choose(shape: KeyShape) {
        follow(false)
        ownShape = shape.name
    }

    /** Gives the keys a [color] of their own. */
    fun choose(color: KeyColor) {
        follow(false)
        ownColor = (color.seed.argb and 0xFFFFFF).toString(16)
    }

    /** [theme], the keyboard's own, in this look. */
    internal fun on(theme: Theme, shape: KeyShape, color: KeyColor): Theme {
        if (shape == KeyShape.Material) {
            val material = material3Theme(color.seed, theme.isDark)
            return theme.copy(
                palette = material.palette,
                metrics = theme.metrics.copy(radius = material.metrics.radius, controlHeight = material.metrics.controlHeight, cornerStyle = material.metrics.cornerStyle),
                styles = material.styles + theme.styles,
            )
        }
        val colored = if (theme.isDark) theme.withAccent(color.dark, color.onDark) else theme.withAccent(color.light, Color.White)
        return colored.withCorners(shape.corners, radius = maxOf(theme.metrics.radius.value, 10f).px)
    }
}

/** The keyboard's light and dark theme (docs/LOOK.md) in the shape and the colour of [look]. */
internal fun keyboardThemes(mode: ThemeMode = ThemeMode.System, look: KeyboardLook = KeyboardLook()): Themes {
    val light = Theme.light()
    val dark = Theme.dark()
    return KeyboardThemes(
        light = light.copy(palette = light.palette.copy(window = rgb(0xF4F4F2), surface = Color.White, text = rgb(0x111111))),
        dark = dark.copy(palette = dark.palette.copy(window = rgb(0x111111), surface = rgb(0x1F1F1F))),
        mode = mode,
        look = look,
    )
}

private class KeyboardThemes(light: Theme, dark: Theme, mode: ThemeMode, private val look: KeyboardLook) : Themes(light, dark, mode) {
    // The last theme made, and from what: every key of a frame asks for it.
    private class Made(val base: Theme, val shape: KeyShape, val color: KeyColor, val theme: Theme)

    private var made: Made? = null

    override val current: Theme
        get() {
            val base = super.current
            val shape = look.shape
            val color = look.color
            made?.let { if (it.base === base && it.shape == shape && it.color == color) return it.theme }
            return look.on(base, shape, color).also { made = Made(base, shape, color, it) }
        }
}

/** The corners of the keyboard's surfaces, [radius] large and cut as the look says ([KeyboardLook.shape]). */
internal fun <S : Styled> S.drop(radius: Float = 14f): S = corners(radius.px)

/** The [drop] shape filled with [fill]. */
internal fun Div.drop(fill: Color, radius: Float = 14f) {
    drop(radius); bg(fill)
}

/** The outlines the settings use, as SVG path data on a 24×24 grid. */
internal object SettingsIcons {
    const val Back = "M15 5l-7 7 7 7"
    const val Close = "M6 6l12 12M18 6 6 18"
    const val Check = "M5 12.5l4.5 4.5L19 7.5"
}

/** "1 word" or "3 words". */
internal fun counted(count: Int, one: String, many: String = one + "s"): String = "$count ${if (count == 1) one else many}"
