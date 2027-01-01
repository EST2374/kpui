package dev.kpui.skin

import dev.kpui.*

/** A skin that an app can wear: its [manifest], and the app's own look for all it leaves out. */
class ResolvedSkin internal constructor(
    val contract: SkinContract,
    val manifest: SkinManifest,
    /** The screens its designer arranged, those included whose arrangement turned out to be faulty. */
    internal val meant: Set<String> = manifest.screens.keys,
) {
    val id: String get() = manifest.id
    val name: String get() = manifest.name
    val author: String get() = manifest.author

    /** Whether it is the app's own look. */
    val isDefault: Boolean get() = manifest.id == SkinManifest.DEFAULT

    // The app's own manifest; for that one itself not asked again, while it is being made.
    private val own: SkinManifest get() = if (isDefault) manifest else contract.defaultSkin.manifest

    internal fun style(name: String): SlotStyle =
        manifest.styles[name]?.over(own.styles[name]) ?: own.styles[name] ?: SlotStyle()

    internal fun icon(slot: ActionSlot): String? = manifest.tokens.icons[slot.id] ?: own.tokens.icons[slot.id] ?: slot.icon

    /** Whether the arrangement of [screen] is the skin's. */
    internal fun arranges(screen: String): Boolean = !isDefault && screen in manifest.screens

    /**
     * How [screen] is arranged, on a [wide] window or an upright one. A skin without an
     * arrangement for a wide one gets the app's there; `null` when the app has none either.
     */
    internal fun arrangement(screen: String, wide: Boolean): Node? {
        val rule = if (wide) SizeRule.Wide else null
        fun SkinManifest.of(): Arrangement? = screens[screen]?.firstOrNull { it.whenSize == rule }
        return (manifest.of() ?: own.of())?.root
    }

    /**
     * Whether the app's arrangement stands in for the skin's own here. Its styles were made for
     * that one: a dark text on a light box of its own may lie on a dark window now, and then
     * takes the colour of the theme ([SlotLook.on]).
     */
    internal fun standsIn(screen: String, wide: Boolean): Boolean =
        !isDefault && screen in meant && manifest.screens[screen]?.any { it.whenSize == if (wide) SizeRule.Wide else null } != true

    /** The size [size] stands for. A skin's own names come first; those of the app's arrangements are its own. */
    internal fun size(size: SkinSize): Float = size.name?.let { manifest.tokens.sizes[it] ?: own.tokens.sizes[it] } ?: size.fixed

    /** This skin in light or dark mode. The app's own look is [theme], the one the app has without skins. */
    fun wear(theme: Theme): WornSkin = WornSkin(this, theme)
}

/** How a slot looks in a skin, everything decided: what the validator measures and the engine draws. */
class SlotLook(
    /** `null` where what is behind it shows. */
    val fill: Color?,
    val text: Color,
    val size: Float,
    val weight: FontWeight,
    val font: String?,
    val radius: Float,
    val corners: CornerStyle,
    val border: Color?,
    val align: SkinAlign,
) {
    /** This look for a part that the app draws itself on [ground]: with [readable] for a text that could not be read there. */
    fun on(ground: Color, readable: Color): SlotLook =
        if (contrast(text, fill ?: ground) >= SMALL_TEXT) this else SlotLook(fill, readable, size, weight, font, radius, corners, border, align)
}

/** A [skin] in light or dark mode: its [theme], for the app's menus and dialogs, and the look of every role. */
class WornSkin internal constructor(val skin: ResolvedSkin, app: Theme) {
    // Of a skin with one set of colours, the one it has; what a set lacks is taken from the other.
    private val colors: Map<String, Color> = skin.manifest.tokens.let { tokens ->
        val (first, second) = if (app.isDark) tokens.dark to tokens.light else tokens.light to tokens.dark
        if (first.isEmpty()) second else second.filterKeys { key -> ThemeColor.entries.none { it.key == key } } + first
    }

    val theme: Theme = if (skin.isDefault) app else dress(app.isDark)

    private val looks = HashMap<String, SlotLook>()

    /** The look of the slots of [role]. */
    fun look(role: String): SlotLook = looks.getOrPut(role) {
        val style = skin.style(role)
        SlotLook(
            fill = style.fill?.let(::color), text = style.text?.let(::color) ?: theme.palette.text,
            size = style.size?.let(skin::size) ?: 16f, weight = style.weight ?: FontWeight.Normal,
            font = style.font?.family ?: theme.metrics.fontFamily, radius = style.radius?.let(skin::size) ?: 0f,
            corners = style.corners ?: theme.metrics.cornerStyle, border = style.border?.let(::color), align = style.align ?: SkinAlign.Center,
        )
    }

    /** The icon on [slot], the skin's own if it has one. */
    fun icon(slot: ActionSlot): String? = skin.icon(slot)

    /** The look of [slot], with the colours that no skin changes. */
    internal fun look(slot: Slot): SlotLook {
        val look = look(slot.role)
        val fixed = (slot as? ActionSlot)?.fixed ?: return look
        return SlotLook(fixed.fill, fixed.text, look.size, look.weight, look.font, look.radius, look.corners, null, look.align)
    }

    private fun color(paint: SkinPaint): Color? {
        if (paint == SkinPaint.None) return null
        val name = paint.name ?: return paint.fixed
        return colors[name] ?: ThemeColor.entries.firstOrNull { it.key == name }?.of?.invoke(theme.palette)
    }

    // A skin with one set of colours may be a dark one in light mode: its window decides which
    // of the app's themes the rest comes from, and the colour of the signs in the status bar.
    private fun dress(inDarkMode: Boolean): Theme {
        val isDark = colors[ThemeColor.Window.key]?.let { it.tone < 50f } ?: inDarkMode
        val base = if (isDark) skin.contract.dark else skin.contract.light
        val tokens = skin.manifest.tokens
        val palette = if (colors.isEmpty()) base.palette else palette(base.palette, isDark)
        val metrics = base.metrics.copy(cornerStyle = tokens.corners ?: base.metrics.cornerStyle, fontFamily = tokens.font?.family ?: base.metrics.fontFamily)
        return base.copy(name = skin.name, isDark = isDark, palette = palette, metrics = metrics)
    }

    // The few colours of a manifest, and what the components need besides made of them, so that a
    // designer does not have to know of a pressed surface or a slider's track.
    private fun palette(app: Palette, isDark: Boolean): Palette {
        fun given(color: ThemeColor): Color? = colors[color.key]
        val window = given(ThemeColor.Window) ?: app.window
        val text = given(ThemeColor.Text) ?: if (contrast(app.text, window) >= SMALL_TEXT) app.text else readableOn(window)
        val grounds = given(ThemeColor.Window) != null || given(ThemeColor.Text) != null
        // On a window of a middling tone text has nothing to spare: surfaces go away from it then.
        val surface = given(ThemeColor.Surface) ?: when {
            !grounds -> app.surface
            contrast(text, window) >= 2 * SMALL_TEXT -> window.mix(text, 0.07f)
            else -> window.mix(if (text.tone > window.tone) Color.Black else Color.White, 0.12f)
        }
        val muted = given(ThemeColor.TextMuted) ?: if (grounds) text.mix(window, 0.25f).towards(text, SMALL_TEXT, listOf(window, surface)) else app.textMuted
        val accent = given(ThemeColor.Accent) ?: if (contrast(app.accent, window) >= LARGE_TEXT) app.accent else text
        val onAccent = given(ThemeColor.OnAccent) ?: if (accent == app.accent) app.onAccent else readableOn(accent)
        val danger = given(ThemeColor.Danger) ?: app.danger.towards(readableOn(window), LARGE_TEXT, listOf(window))
        return app.copy(
            window = window, surface = surface, text = text, textMuted = muted,
            accent = accent, onAccent = onAccent, danger = danger, onDanger = readableOn(danger),
            surfaceHover = surface.mix(text, 0.06f), surfacePressed = surface.mix(text, 0.14f),
            border = surface.mix(text, 0.18f), borderStrong = surface.mix(text, 0.34f), track = surface.mix(text, 0.22f),
            focusRing = accent.withAlpha(if (isDark) 0.45f else 0.35f), selection = accent.withAlpha(if (isDark) 0.35f else 0.28f),
        )
    }
}

/** The skin that applies where this runs, for the parts an app draws itself ([AreaSlot]); `null` outside of a skinned screen. */
val CurrentSkin: Inherited<WornSkin?> = Inherited("skin") { null }

/** The contrast WCAG asks for (AA): of text, and of text from 24 pixels on. */
const val SMALL_TEXT = 4.5f
const val LARGE_TEXT = 3f

/** The contrast of two opaque colours as WCAG counts it, from 1 for the same to 21 for black on white. */
fun contrast(a: Color, b: Color): Float {
    val x = luminance(a)
    val y = luminance(b)
    return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
}

/** This colour, as far on the way to [other] as it has to go to be read on all of [grounds]. */
private fun Color.towards(other: Color, least: Float, grounds: List<Color>): Color {
    for (step in 0..9) mix(other, step / 10f).let { mixed -> if (grounds.all { contrast(mixed, it) >= least }) return mixed }
    return other
}

private fun readableOn(ground: Color): Color = if (contrast(Color.White, ground) >= contrast(Color.Black, ground)) Color.White else Color.Black

// The relative luminance of WCAG out of the colour's tone (CIE L*), which kpui gives away.
private fun luminance(color: Color): Float {
    val tone = color.tone
    return if (tone > 8f) ((tone + 16f) / 116f).let { it * it * it } else tone / 903.3f
}
