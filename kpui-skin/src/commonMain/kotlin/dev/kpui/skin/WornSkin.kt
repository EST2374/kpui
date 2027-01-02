package dev.kpui.skin

import dev.kpui.*

/** A skin that an app can wear: its [manifest], and the app's own look for all it leaves out. */
class ResolvedSkin internal constructor(
    val contract: SkinContract,
    val manifest: SkinManifest,
    /** The screens its designer arranged, those included whose arrangement turned out to be faulty. */
    internal val meant: Set<String> = manifest.screens.keys,
    /** The pictures that came with it, by name. Empty while they are not loaded yet. */
    internal val pictures: Map<String, SkinPicture> = emptyMap(),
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

    /** The icon on [slot], or the one of its others that [name]s. */
    internal fun icon(slot: ActionSlot, name: String? = null): String? {
        val other = name?.let { slot.icons[it] }
        val key = if (other == null) slot.id else "${slot.id}.$name"
        return manifest.tokens.icons[key]?.takeIf { !SkinPackage.isPicture(it) } ?: own.tokens.icons[key] ?: other ?: slot.icon
    }

    /** The picture that is the icon on [slot], or the one of its others that [name]s, if the skin has one for it. */
    internal fun iconPicture(slot: ActionSlot, name: String? = null): SkinPicture? =
        manifest.tokens.icons[if (name == null || name !in slot.icons) slot.id else "${slot.id}.$name"]?.let { pictures[it] }

    /** The app's own colours, for the styles that it names them in. */
    internal fun ownColors(isDark: Boolean): Map<String, Color> = own.tokens.let { if (isDark) it.dark else it.light }

    /** Whether the arrangement of [screen] is the skin's. */
    internal fun arranges(screen: String): Boolean = !isDefault && screen in manifest.screens

    /** Whether the arrangement of [screen] is the skin's own, for an app with two screens of which a skin may have one. */
    fun arranges(screen: SkinScreen): Boolean = arranges(screen.id)

    /**
     * How [screen] is arranged on a window of this [size]. A skin without an arrangement for a
     * wide one gets the app's there; `null` when the app has none either.
     */
    internal fun arrangement(screen: String, size: SizeRule?): Arrangement? = manifest.arranged(screen, size) ?: own.arranged(screen, size)

    private fun SkinManifest.arranged(screen: String, size: SizeRule?): Arrangement? {
        fun of(rule: SizeRule?) = screens[screen]?.firstOrNull { it.whenSize == rule }
        return of(size) ?: if (size == SizeRule.Short) of(null) else null
    }

    /**
     * Whether the app's arrangement stands in for one of the skin's own here. The styles of a skin that
     * arranges anything were made for that: a dark text on a light box of its own may lie on a dark
     * window now, and then takes the colour of the theme ([SlotLook.on]).
     */
    internal fun standsIn(screen: String, size: SizeRule?): Boolean = !isDefault && meant.isNotEmpty() && manifest.arranged(screen, size) == null

    /** The size [size] stands for. A skin's own names come first; those of the app's arrangements are its own. */
    internal fun size(size: SkinSize): Float = size.name?.let { manifest.tokens.sizes[it] ?: own.tokens.sizes[it] } ?: size.fixed

    /** This skin in light or dark mode. The app's own look is [theme], the one the app has without skins. */
    fun wear(theme: Theme): WornSkin = WornSkin(this, theme)
}

/** How a slot looks in a skin, everything decided: what the validator measures and the engine draws. */
data class SlotLook(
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
    /** The colours while it is on, see [SlotStyle.fillOn]. */
    val fillOn: Color? = null,
    val textOn: Color? = null,
    /** See [SlotStyle.face]. */
    val face: Float? = null,
    val word: WordPlace = WordPlace.Under,
    val stroke: Float = 1.8f,
    /** The size of its box, where the skin gives it a fixed one: for a picture that fills it. */
    val room: Size? = null,
    /** See [SlotStyle.floats]. */
    val floats: Boolean = false,
    /**
     * What lies over the edges of its box: the bars over a [Page], and the phone's status bar. The content scrolls
     * there, and begins and ends clear of it.
     */
    val inset: Edges = Edges.Zero,
    /** How many columns the skin orders the content in, `null` where it leaves that to the app. */
    val columns: Int? = null,
    /**
     * Where its box is on the screen, as far as the arrangement says, for a part that is ordered by numbers. `null`
     * where the app did not say how much room the screen has ([skinned]).
     */
    val box: Rect? = null,
    /** What lies on the [fill], filling it as [fit] says. Without a [fill] of this look there is none. */
    val picture: SkinPicture? = null,
    val fit: ObjectFit = ObjectFit.Cover,
) {
    /** This look for a part that the app draws itself on [ground]: with [readable] for a text that could not be read there, or black or white if that one cannot either. */
    fun on(ground: Color, readable: Color): SlotLook {
        val behind = fill.over(ground)
        return if (contrast(text, behind) >= SMALL_TEXT) this
        else copy(text = if (contrast(readable, behind) >= SMALL_TEXT) readable else readableOn(behind))
    }

    /** This look with [color] behind it, which the user chose and no skin knows of: its text is black or white where it could not be read. */
    fun filled(color: Color): SlotLook = copy(fill = color, picture = null).on(color, readableOn(color))
}

/** Fills a box as [look] says: with its fill and the picture on it. A look without a fill leaves the box as it is. */
fun <S : Styled> S.bg(look: SlotLook): S = apply {
    if (look.fill != null) { bg(look.fill); bgImage(look.picture?.image, look.fit) }
}

/** A [skin] in light or dark mode: its [theme], for the app's menus and dialogs, and the look of every role. */
class WornSkin private constructor(val skin: ResolvedSkin, private val app: Theme, private val arrangement: Arrangement?, theme: Theme?,
    // Whether what is behind a screen on the wallpaper is light.
    private val isOverLight: Boolean,
) {
    internal constructor(skin: ResolvedSkin, app: Theme) : this(skin, app, null, null, false)

    // Of a skin with one set of colours, the one it has; what a set lacks is taken from the other.
    private val colors: Map<String, Color> = skin.manifest.tokens.let { tokens ->
        val (first, second) = if (app.isDark) tokens.dark to tokens.light else tokens.light to tokens.dark
        if (first.isEmpty()) second else second.filterKeys { key -> ThemeColor.entries.none { it.key == key } } + first
    }

    val theme: Theme = theme ?: if (skin.isDefault) app else dress(app.isDark)

    private val inArrangements = ArrayList<WornSkin>()

    private var overOther: WornSkin? = null

    /**
     * This skin for what lies on [wallpaper], a colour that stands for the user's picture: [WallpaperColor] and the
     * strength of a fill that lets it through ([SkinAlpha]) go by it. For the parts that an app draws outside of [skinned].
     */
    fun over(wallpaper: Color): WornSkin {
        val isLight = readableOn(wallpaper) == Color.Black
        if (isLight == isOverLight) return this
        return overOther ?: WornSkin(skin, app, arrangement, theme, isLight).also { overOther = it; it.overOther = this }
    }

    /** This skin with what [arrangement] says of its own about the styles. */
    internal fun within(arrangement: Arrangement?): WornSkin =
        if (arrangement == null || arrangement.styles.isEmpty() || arrangement === this.arrangement) this
        else inArrangements.find { it.arrangement === arrangement } ?: WornSkin(skin, app, arrangement, theme, isOverLight).also { inArrangements.add(it) }

    private val looks = HashMap<String, SlotLook>()

    /** The look of the slots of [role]. */
    fun look(role: String): SlotLook = looks.getOrPut(role) {
        val style = skin.style(role).let { arrangement?.styles?.get(role)?.over(it) ?: it }
        val alpha = style.alpha?.let { if (isOverLight) it.onLight else it.onDark } ?: 1f
        SlotLook(
            fill = style.fill?.let(::color)?.let { if (alpha < 1f) it.withAlpha(alpha) else it }, text = style.text?.let(::color) ?: theme.palette.text,
            size = style.size?.let(skin::size) ?: 16f, weight = style.weight ?: FontWeight.Normal,
            font = style.font?.family ?: theme.metrics.fontFamily, radius = style.radius?.let(skin::size) ?: 0f,
            corners = style.corners ?: theme.metrics.cornerStyle, border = style.border?.let(::color), align = style.align ?: SkinAlign.Center,
            fillOn = style.fillOn?.let(::color), textOn = style.textOn?.let(::color), face = style.face?.takeIf { it != SkinSize.None }?.let(skin::size),
            word = style.word ?: WordPlace.Under, stroke = style.stroke ?: 1.8f, floats = style.floats == true,
            picture = style.image?.let { skin.pictures[it.name] }, fit = style.image?.fit ?: ObjectFit.Cover,
        )
    }

    /** The icon on [slot] as SVG path data, the skin's own if it has drawn one. */
    fun icon(slot: ActionSlot): String? = skin.icon(slot)

    /**
     * How the word of a button with this [look] is written on [ground]. On the button itself it is
     * in the button's colour wherever its own could not be read there.
     */
    internal fun look(word: SlotWord, look: SlotLook, ground: Color): SlotLook {
        val own = look(word.role)
        return when {
            look.face != null -> own.on(ground, theme.palette.text)
            // On a button that is filled; without a fill a style may give the word a colour of its own, beside an icon in the accent.
            look.word == WordPlace.Beside && (look.fill != null || skin.style(word.role).text == null) -> own.copy(text = look.text)
            else -> own.on(look.fill.over(ground), look.text)
        }
    }

    /** The look of [slot], with the colours that no skin changes. */
    internal fun look(slot: Slot): SlotLook {
        val look = look(slot.role)
        val fixed = (slot as? ActionSlot)?.fixed ?: return look
        return look.copy(fill = fixed.fill, text = fixed.text, border = null, picture = null)
    }

    // The app's own look in the same mode, for its arrangements.
    private val own: WornSkin by lazy { if (skin.isDefault) this else skin.contract.defaultSkin.wear(app).within(arrangement) }

    /**
     * The look of [slot] on an arrangement of the app that stands in for the skin's. How a button is
     * built belongs to the arrangement: one that is filled up to its edges, with its word beside the
     * icon, has no room where the app puts a round one. So it has the app's form and the skin's colours
     * there, and a line of text is on the side where the app has it.
     */
    internal fun look(slot: Slot, standsIn: Boolean): SlotLook {
        val look = look(slot)
        if (!standsIn) return look
        val form = own.look(slot.role)
        if (slot is ValueSlot) return look.copy(align = form.align)
        if (slot !is ActionSlot) return look
        return if (form.face == look.face && form.word == look.word) look
        else look.copy(face = form.face, word = form.word, size = form.size, radius = form.radius, corners = form.corners)
    }

    private fun color(paint: SkinPaint): Color? {
        if (paint == SkinPaint.None) return null
        val name = paint.name ?: return paint.fixed
        return colors[name] ?: wallpaperColor(name) ?: ThemeColor.entries.firstOrNull { it.key == name }?.of?.invoke(theme.palette) ?: skin.ownColors(theme.isDark)[name]
    }

    private fun wallpaperColor(name: String): Color? {
        if (!skin.contract.isOnWallpaper) return null
        val ink = if (isOverLight) NEARLY_BLACK else Color.White
        return when (name) {
            WallpaperColor.Ink.key -> ink
            WallpaperColor.InkMuted.key -> ink.withAlpha(0.85f)
            WallpaperColor.Veil.key -> if (isOverLight) Color.White else Color.Black
            else -> null
        }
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

/** The skin that applies where this runs, for the parts an app draws itself ([AreaSlot]); `null` outside of a skinned [surface]. */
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

/** What is seen where this fill lies on [ground]. */
internal fun Color?.over(ground: Color): Color = if (this == null) ground else if (alpha == 255) this else ground.mix(withAlpha(1f), alpha / 255f)

private val NEARLY_BLACK = rgb(0x1B1B1F)

private fun readableOn(ground: Color): Color = if (contrast(Color.White, ground) >= contrast(Color.Black, ground)) Color.White else Color.Black

// The relative luminance of WCAG out of the colour's tone (CIE L*), which kpui gives away.
private fun luminance(color: Color): Float {
    val tone = color.tone
    return if (tone > 8f) ((tone + 16f) / 116f).let { it * it * it } else tone / 903.3f
}
