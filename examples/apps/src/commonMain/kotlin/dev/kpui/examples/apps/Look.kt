package dev.kpui.examples.apps

import dev.kpui.*

/** The shapes a user can give the apps' buttons, cards and fields; [Drop] is kpui's own. */
enum class AppShape(val title: String, val corners: CornerStyle) {
    Drop("Drop", CornerStyle.Drop),
    Round("Round", CornerStyle.Round),
    Pill("Pill", CornerStyle.Pill),
    Square("Square", CornerStyle.Square),
    Leaf("Leaf", CornerStyle.Leaf),

    /** Not only a shape: the components in the style of Google's Material 3, colours and all. */
    Material("Material 3", CornerStyle.Pill),
}

/**
 * The shades of one colour the apps need: [light] with white on it on light pages, [dark] with
 * [onDark] on it on dark ones, each with enough contrast for text (4.5:1) whatever the hue.
 */
data class AppColor(val seed: Color, val light: Color, val dark: Color, val onDark: Color) {
    /** The [seed]'s hue in degrees, where the slider stands for it. */
    val hue: Float get() {
        val high = maxOf(seed.red, seed.green, seed.blue)
        val span = (high - minOf(seed.red, seed.green, seed.blue)).toFloat()
        if (span == 0f) return 0f
        val sixth = when (high) {
            seed.red -> (seed.green - seed.blue) / span
            seed.green -> 2f + (seed.blue - seed.red) / span
            else -> 4f + (seed.red - seed.green) / span
        }
        return (sixth * 60f + 360f) % 360f
    }

    companion object {
        /**
         * The shades of any colour, as near to it as can be read: a yellow stays one on a dark
         * page and turns ochre on a light one.
         */
        fun of(seed: Color): AppColor =
            if (seed == KpuiGreen.Light) AppColor(seed, KpuiGreen.Light, KpuiGreen.Dark, KpuiGreen.OnDark)
            else AppColor(
                seed,
                light = seed.withTone(seed.tone.coerceIn(35f, 45.5f)),
                dark = seed.withTone(seed.tone.coerceIn(66f, 82f), 80f),
                onDark = seed.withTone(8f, 20f),
            )

        /** The colour of a hue in degrees, for the slider. */
        fun ofHue(hue: Float): AppColor = of(hsla(hue, 0.78f, 0.48f))

        /** What the settings offer by name. */
        val named: List<Pair<String, AppColor>> = listOf(
            "Green" to of(KpuiGreen.Light),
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

/**
 * The look the user picked for all of the apps: a [shape] and a [color]. Both are state, read by
 * [drop] and by the apps' themes ([AppThemes]), so every app that is open changes with them.
 * Without a choice the apps look as they were designed: drops, and a colour of each app's own.
 *
 * A host says once where it is kept ([keepIn]); the settings app's page changes it.
 */
object AppLook : Entity() {
    /** The name of the settings store the hosts keep the look in. */
    const val STORE = "look"

    /** The keys there of the shape's name and of the colour as RRGGBB; neither is there for the look as designed. */
    const val SHAPE = "shape"
    const val COLOR = "color"

    /** The shape of buttons, cards and fields. */
    var shape by state(AppShape.Drop)
        private set

    /** The colour of every app, or null for each app's own. */
    var color by state<AppColor?>(null)
        private set

    /** Whether anything is other than designed. */
    val isChanged: Boolean get() = shape != AppShape.Drop || color != null

    private var store: SettingsStore? = null
    private var watched: List<Subscription> = emptyList()

    /** Reads the look from [settings], follows what others change there and keeps it there. */
    fun keepIn(settings: SettingsStore) {
        watched.forEach { it.cancel() }
        store = settings
        shape = shapeOf(settings[SHAPE])
        color = colorOf(settings[COLOR])
        watched = listOf(
            settings.observe(SHAPE) { shape = shapeOf(it) },
            settings.observe(COLOR) { color = colorOf(it) },
        )
    }

    fun choose(shape: AppShape) {
        this.shape = shape
        store?.set(SHAPE, shape.name.takeIf { shape != AppShape.Drop })
    }

    fun choose(color: AppColor?) {
        this.color = color
        store?.set(COLOR, color?.let { (it.seed.argb and 0xFFFFFF).toString(16) })
    }

    /** Back to the look the apps were designed with. */
    fun reset() {
        choose(AppShape.Drop)
        choose(null)
    }

    private fun shapeOf(name: String?): AppShape = AppShape.entries.firstOrNull { it.name == name } ?: AppShape.Drop

    // The same object for a colour that is offered by name, so that the page finds it again.
    private fun colorOf(hex: String?): AppColor? {
        val seed = hex?.toIntOrNull(16)?.let(::rgb) ?: return null
        return AppColor.named.firstOrNull { it.second.seed == seed }?.second ?: AppColor.of(seed)
    }

    /** [theme], an app's own, in the look the user picked, as far as the app [follows] it. */
    fun on(theme: Theme, follows: Follows = Follows.Everything): Theme {
        val picked = color.takeIf { follows != Follows.Shape }
        if (shape == AppShape.Material && follows == Follows.Everything) {
            val material = material3Theme(picked?.seed ?: theme.palette.accent, theme.isDark)
            return theme.copy(
                palette = material.palette,
                metrics = theme.metrics.copy(radius = material.metrics.radius, controlHeight = maxOf(theme.metrics.controlHeight.value, material.metrics.controlHeight.value).px, cornerStyle = material.metrics.cornerStyle),
                // The app's own rules (its bars, its dials) go on top.
                styles = material.styles + theme.styles,
            )
        }
        val coloured = when {
            picked == null -> theme
            theme.isDark -> theme.withAccent(picked.dark, picked.onDark)
            else -> theme.withAccent(picked.light, Color.White)
        }
        // A drop needs a corner that can be seen to be round beside the square one.
        return coloured.withCorners(shape.corners, radius = maxOf(theme.metrics.radius.value, 10f).px)
    }
}

/** How much of the user's [AppLook] a theme takes. */
enum class Follows {
    Everything,

    /** The shape and the colour, not Material's surfaces: pages over a wallpaper, a picture or a sky. */
    ShapeAndColour,

    /** Only the shape: Isle has a choice of colours of its own. */
    Shape,
}

/**
 * How high a button, a field and a menu's row are where a finger presses them (docs/DESIGN-STANDARDS.md,
 * section 3). On a desktop's window they stay at the components' own 32.
 */
internal const val FINGER_CONTROL = 44f

/**
 * Whether the window is as large as a phone's, upright or held sideways, and so worked by a finger;
 * `null` outside of a window's frame, where nobody knows. It asks for all of the window and not for
 * what the keyboard leaves of it, or a tablet's controls would change their height while one types.
 */
private fun phoneWindow(): Boolean? {
    val size = windowSize()
    return if (size.width <= 0f) null else size.width < SIDE_BY_SIDE || size.height < LOW_PAGE
}

// What stands small among taller controls: a chip and a choice of few are looked at in a row, and
// the finger finds them a little beside them too.
private val fingerStyles = StyleSheet.Empty.extend {
    rule("chip") { h(36.px); touchOutset(4.px) }
    rule("segmented") { h(40.px); touchOutset(2.px) }
    // An icon of 22 px, as the apps' own buttons have.
    rule("iconbutton") { p(11.px) }
    rule("textfield.toolbar.item") { h(FINGER_CONTROL.px) }
}

/**
 * This theme with the components as tall as a finger needs them, unless the app has a height of
 * its own. The app's own rules, and the caller's block, go on top of [fingerStyles].
 */
internal fun Theme.forFinger(): Theme =
    if (metrics.controlHeight != Metrics().controlHeight) this
    else copy(metrics = metrics.copy(controlHeight = FINGER_CONTROL.px), styles = fingerStyles + styles)

/** [forFinger] in a phone's window, and this theme as it is in a larger one. */
internal fun Theme.forWindow(): Theme = if (phoneWindow() == true) forFinger() else this

/**
 * An app's light and dark theme with the user's [AppLook] on top, whenever it changes, and with
 * controls as tall as a finger needs them while the window is a phone's ([forFinger]).
 */
class AppThemes(light: Theme, dark: Theme, mode: ThemeMode = ThemeMode.System, private val follows: Follows = Follows.Everything) :
    Themes(light, dark, mode) {
    // The last theme made, and from what: this is asked for by every component of a frame.
    private class Made(val base: Theme, val shape: AppShape, val color: AppColor?, val theme: Theme)

    // One for a phone's window and one for a larger one: two windows may show the same app.
    private var small: Made? = null
    private var large: Made? = null

    // Which of the two was asked for last: outside of a frame it is still that one.
    private var phone = false

    override val current: Theme
        get() {
            val base = super.current
            val shape = AppLook.shape
            val color = AppLook.color
            phone = phoneWindow() ?: phone
            val made = if (phone) small else large
            if (made != null && made.base === base && made.shape == shape && made.color == color) return made.theme
            val theme = AppLook.on(if (phone) base.forFinger() else base, follows)
            val now = Made(base, shape, color, theme)
            if (phone) small = now else large = now
            return theme
        }
}

/**
 * The corners of a check box of [side], the apps' [drop] at a small size: below 20 px its square
 * corner shrinks with the box. A pill would make it a circle, which says "one of these" and not
 * "each of these", so that one stays round at the corners only.
 */
fun <S : Styled> S.tickCorners(side: Float): S {
    val r = side * 0.3f
    return when (AppLook.shape.corners) {
        CornerStyle.Drop -> if (side < 20f) rounded(r.px, 2.px, r.px, r.px) else drop(r)
        CornerStyle.Pill -> rounded((side * 0.2f).px)
        else -> drop(r)
    }
}
