package dev.kpui.skin

import dev.kpui.*

/** A colour in a manifest: the [name] of a token or of one of the theme's ([ThemeColor]), or a [fixed] one. */
data class SkinPaint(val name: String? = null, val fixed: Color = Color.Black) {
    companion object {
        /** No colour: what is behind it shows. */
        val None = SkinPaint("none")
    }
}

/** A measure in a manifest: the [name] of one of its `sizes`, or a [fixed] number of pixels. */
data class SkinSize(val name: String? = null, val fixed: Float = 0f) {
    companion object {
        /** No size of its own, as the face of a button that is filled as a whole. */
        val None = SkinSize("none")
    }
}

/** The colours that the theme made of a skin has names for; a manifest may set and use them. */
enum class ThemeColor(val key: String, internal val of: (Palette) -> Color) {
    Window("window", { it.window }),
    Surface("surface", { it.surface }),
    Text("text", { it.text }),
    TextMuted("textMuted", { it.textMuted }),
    Accent("accent", { it.accent }),
    OnAccent("onAccent", { it.onAccent }),
    Danger("danger", { it.danger }),
}

/** What a manifest names once and uses in many places, and the colours that the theme is made of. */
data class Tokens(
    /** Colours in light mode, and in dark mode; a skin with one set has it in both. */
    val light: Map<String, Color> = emptyMap(),
    val dark: Map<String, Color> = emptyMap(),
    val sizes: Map<String, Float> = emptyMap(),
    /** SVG path data on a grid of 24 × 24, or the name of a picture of the skin's, by the slot whose icon it is. */
    val icons: Map<String, String> = emptyMap(),
    /** The corners and the font of everything that says nothing else, the app's menus and dialogs too. */
    val corners: CornerStyle? = null,
    val font: SkinFont? = null,
) {
    /** The colours in light or dark mode: of a skin with one set, the one it has; what a set lacks is taken from the other. */
    internal fun colors(isDark: Boolean): Map<String, Color> {
        val (first, second) = if (isDark) dark to light else light to dark
        return if (first.isEmpty()) second else second.filterKeys { key -> ThemeColor.entries.none { it.key == key } } + first
    }
}

/** The kinds of font there are on every system; a skin brings none of its own. */
enum class SkinFont(val key: String, val family: String) { Sans("sans", "sans-serif"), Serif("serif", "serif"), Mono("mono", "monospace") }

/** How much of what is behind it a fill covers, over something dark and over something light: 1 is all of it. */
data class SkinAlpha(val onDark: Float, val onLight: Float = onDark)

/** The colours there are on a screen that lies on the wallpaper ([SkinScreen.behind]), made for what is behind it just then. */
enum class WallpaperColor(val key: String) {
    /** White over something dark, nearly black over something light. */
    Ink("ink"),

    /** The same, a little paler. */
    InkMuted("inkMuted"),

    /** The other way round: what [Ink] is read on. */
    Veil("veil"),
}

/** Which side the content of a slot keeps to. */
enum class SkinAlign { Start, Center, End }

/** A picture on a ground: the [name] of its file in the skin, and how it fills what is there. */
data class SkinImage(val name: String, val fit: ObjectFit = ObjectFit.Cover)

/** Where the word of a button goes ([SlotWord]). */
enum class WordPlace { Under, Beside, None }

/** How slots of one role, or a box of the skin's, look. What is `null` stays as the app has it. */
data class SlotStyle(
    val fill: SkinPaint? = null,
    val text: SkinPaint? = null,
    val size: SkinSize? = null,
    val weight: FontWeight? = null,
    val font: SkinFont? = null,
    val radius: SkinSize? = null,
    val corners: CornerStyle? = null,
    val border: SkinPaint? = null,
    val align: SkinAlign? = null,
    /** The colours of a button that is on; without them it gets an edge. */
    val fillOn: SkinPaint? = null,
    val textOn: SkinPaint? = null,
    /** The width and height of what is filled, where that is not all of the button: its word is outside then. */
    val face: SkinSize? = null,
    val word: WordPlace? = null,
    /** How thick the lines of an icon are. */
    val stroke: Float? = null,
    /** Whether it has the fine edge of what lies over a page ([Page]), and not a [border]. */
    val floats: Boolean? = null,
    /** How much the [fill] covers, for an app that lies on the wallpaper. */
    val alpha: SkinAlpha? = null,
    /** A picture on the [fill], which is seen where it is clear, until it is loaded, and where it is missing. */
    val image: SkinImage? = null,
) {
    /** This style, with [under] where it says nothing. */
    internal fun over(under: SlotStyle?): SlotStyle = if (under == null) this else SlotStyle(
        fill ?: under.fill, text ?: under.text, size ?: under.size, weight ?: under.weight, font ?: under.font,
        radius ?: under.radius, corners ?: under.corners, border ?: under.border, align ?: under.align,
        fillOn ?: under.fillOn, textOn ?: under.textOn, face ?: under.face, word ?: under.word, stroke ?: under.stroke, floats ?: under.floats,
        // A fill of its own is as solid as it says itself, and has the picture that it says itself.
        alpha ?: under.alpha.takeIf { fill == null }, image ?: under.image.takeIf { fill == null },
    )

    /** This style without its colours. */
    internal fun colorless(): SlotStyle = copy(fill = null, text = null, border = null, fillOn = null, textOn = null, image = null)
}

/** When an arrangement applies; without a rule it applies whenever no other does. */
enum class SizeRule(val key: String) {
    /** The screen is wider than it is high: a phone on its side. */
    Wide("wide"),

    /**
     * The screen is upright and lower than [SHORT_BELOW], or not much higher while a part that comes and goes
     * takes some of it ([SHORT_WITH_MORE]). A skin without an arrangement for it has its usual one there.
     */
    Short("short"),

    /**
     * The keyboard leaves the screen less than [LOW_BELOW], as on a phone on its side. Only for a screen that is
     * typed on ([SkinScreen.typed]), and with no more on it than that needs.
     */
    Low("low"),

    /** The screen has the narrow half of a tablet, beside what was opened from it: a list and its note. */
    Beside("beside");

    companion object {
        /** From this height on, without the system's bars, an upright screen is not [Short]. */
        const val SHORT_BELOW = 700f

        /** The same while an area that [Slot.collapses] is there. */
        const val SHORT_WITH_MORE = 790f

        /** With less than this left by the keyboard a screen is [Low]. */
        const val LOW_BELOW = 240f

        /** The rule for a screen of this [size], with [more] on it than usual or not. */
        fun of(size: Size, more: Boolean = false): SizeRule? =
            if (size.width > size.height) Wide else if (size.height < (if (more) SHORT_WITH_MORE else SHORT_BELOW)) Short else null
    }
}

/** One arrangement of a screen. What [styles] say, by role, holds in it only: smaller signs where there is less room. */
data class Arrangement(val whenSize: SizeRule?, val root: Node, val styles: Map<String, SlotStyle> = emptyMap())

/**
 * A part of an arrangement. [weight] is its share of the room along the box it is in; without one
 * it takes what it needs, or its [width] and [height].
 */
sealed interface Node {
    val weight: Float?
    val width: SkinSize? get() = null
    val height: SkinSize? get() = null
}

/** Whether a [Box] puts its children under or beside each other. */
enum class Direction(internal val key: String) { Column("column"), Row("row") }

/** A box of other parts, with a [style] of the skin's own if it has one. [pad] is one number, two (top and sides) or four (from the top clockwise). */
data class Box(
    val direction: Direction,
    val children: List<Node>,
    val gap: SkinSize? = null,
    val pad: List<SkinSize> = emptyList(),
    val style: String? = null,
    override val weight: Float? = null,
    override val width: SkinSize? = null,
    override val height: SkinSize? = null,
) : Node

/**
 * Slots in rows and columns of the same size, drawn as in CSS's `grid-template-areas`: a name in
 * neighbouring cells is one slot over all of them, `null` an empty cell.
 */
data class Grid(
    val areas: List<List<String?>>,
    val gap: SkinSize? = null,
    val pad: List<SkinSize> = emptyList(),
    override val weight: Float? = null,
    override val width: SkinSize? = null,
    override val height: SkinSize? = null,
) : Node {
    val columns: Int get() = areas.maxOfOrNull { it.size } ?: 0
    val rows: Int get() = areas.size

    /** The place of every slot; [wrong] is told of one whose cells are no rectangle. */
    fun places(wrong: (slot: String) -> Unit = {}): List<GridPlace> {
        val cells = LinkedHashMap<String, ArrayList<Pair<Int, Int>>>()
        for ((y, row) in areas.withIndex()) for ((x, slot) in row.withIndex()) {
            if (slot != null) cells.getOrPut(slot) { ArrayList() }.add(x to y)
        }
        return cells.map { (slot, at) ->
            val left = at.minOf { it.first }
            val top = at.minOf { it.second }
            val wide = at.maxOf { it.first } - left + 1
            val high = at.maxOf { it.second } - top + 1
            // As many cells as the box around them has: then they fill it.
            if (wide * high != at.size) wrong(slot)
            GridPlace(slot, left + 1, top + 1, wide, high)
        }
    }
}

/** Where a slot lies in its [Grid], counted from 1. */
data class GridPlace(val slot: String, val column: Int, val row: Int, val columns: Int, val rows: Int)

/** The place of a slot. */
data class Place(
    val slot: String,
    override val weight: Float? = null,
    override val width: SkinSize? = null,
    override val height: SkinSize? = null,
    /** How many columns its content is ordered in, where the app lets a skin say so ([AreaSlot.mostColumns]). */
    val columns: Int? = null,
) : Node

/**
 * A part that fills this place and runs on under what lies over it: [top] along its upper edge, [bottom]
 * along the lower one, each of a fixed height that the content keeps free at its ends. Between what
 * lies there the content is seen and can be touched. At the top of the screen it goes on behind the
 * phone's status bar. A line of text in [top] without a ground goes up with the content, as a headline does.
 */
data class Page(
    val slot: String,
    val top: Node? = null,
    val bottom: Node? = null,
    val columns: Int? = null,
    override val weight: Float? = null,
) : Node

/** A picture that is there to be seen only: nobody can click it, and a screen reader passes over it. */
data class Picture(
    val image: SkinImage,
    override val weight: Float? = null,
    override val width: SkinSize? = null,
    override val height: SkinSize? = null,
) : Node

/** Nothing, as wide or high as its [weight]. */
data class Space(override val weight: Float) : Node

/**
 * A skin as its file says it, a manifest: colours, styles and arrangements for one [app]. Data
 * only: there is no code in it and no address, and a picture is called by its name among those that
 * came with it ([SkinPackage]). `docs/SKINS.md` has it for designers.
 */
data class SkinManifest(
    val app: String,
    /** The version of the app's contract it was made for. */
    val contract: Int,
    val id: String,
    val name: String,
    val author: String = "",
    /** Counts up with every change that is given to others. */
    val version: Int = 1,
    val tokens: Tokens = Tokens(),
    /** By role, and by the names that the skin's own boxes use. */
    val styles: Map<String, SlotStyle> = emptyMap(),
    /** By screen. One that is missing is the app's own, in this skin's colours. */
    val screens: Map<String, List<Arrangement>> = emptyMap(),
) {
    /** The names of all pictures it shows. */
    val pictures: Set<String> get() = LinkedHashSet<String>().apply {
        tokens.icons.values.filterTo(this, SkinPackage::isPicture)
        styles.values.mapNotNullTo(this) { it.image?.name }
        for (one in screens.values.flatten()) {
            one.styles.values.mapNotNullTo(this) { it.image?.name }
            addAll(one.root.pictures())
        }
    }

    /** The manifest as JSON; reading it gives the same skin. */
    fun write(): String = SkinJson.write(toJson())

    companion object {
        /** The id of an app's own look. */
        const val DEFAULT = "default"

        /** As many characters as a manifest may have. The ones that come with the apps have a fifth of it. */
        const val MAX_LENGTH = 64 * 1024

        /** The format of manifests this version reads and writes. */
        const val FORMAT = 1
    }
}

internal val CORNERS: Map<String, CornerStyle> = CornerStyle.entries.associateBy { it.name.lowercase() }
internal val ALIGNS: Map<String, SkinAlign> = SkinAlign.entries.associateBy { it.name.lowercase() }
internal val WORDS: Map<String, WordPlace> = WordPlace.entries.associateBy { it.name.lowercase() }
internal val FONTS: Map<String, SkinFont> = SkinFont.entries.associateBy { it.key }
internal val FITS: Map<String, ObjectFit> = mapOf("cover" to ObjectFit.Cover, "contain" to ObjectFit.Contain, "stretch" to ObjectFit.Fill)
internal val WEIGHTS: Map<String, FontWeight> =
    mapOf("light" to FontWeight.Light, "normal" to FontWeight.Normal, "medium" to FontWeight.Medium, "semibold" to FontWeight.SemiBold, "bold" to FontWeight.Bold)

private fun <T> Map<String, T>.keyOf(value: T): String = entries.first { it.value == value }.key

internal fun hex(color: Color): String = "#" + (color.argb and 0xFFFFFF).toString(16).padStart(6, '0')

private fun SkinPaint.toJson(): String = name ?: hex(fixed)

private fun SkinSize.toJson(): Any = name ?: fixed

// An object without what is not set.
private fun fields(vararg fields: Pair<String, Any?>): Map<String, Any?> = LinkedHashMap<String, Any?>().apply {
    for ((key, value) in fields) if (value != null && (value as? Map<*, *>)?.isEmpty() != true) put(key, value)
}

private fun SkinManifest.toJson(): Map<String, Any?> = fields(
    "format" to SkinManifest.FORMAT, "app" to app, "contract" to contract,
    "id" to id, "name" to name, "author" to author.ifEmpty { null }, "version" to version,
    "tokens" to fields(
        "colors" to fields("light" to tokens.light.mapValues { hex(it.value) }, "dark" to tokens.dark.mapValues { hex(it.value) }),
        "sizes" to tokens.sizes, "icons" to tokens.icons,
        "corners" to tokens.corners?.let(CORNERS::keyOf), "font" to tokens.font?.key,
    ),
    "styles" to styles.mapValues { it.value.toJson() },
    "screens" to screens.mapValues { (_, arrangements) ->
        arrangements.map { one -> fields("when" to one.whenSize?.key, "styles" to one.styles.mapValues { it.value.toJson() }, "root" to one.root.toJson()) }
    },
)

private fun SlotStyle.toJson(): Map<String, Any?> = fields(
    "fill" to fill?.toJson(), "text" to text?.toJson(), "size" to size?.toJson(),
    "weight" to weight?.let(WEIGHTS::keyOf), "font" to font?.key, "radius" to radius?.toJson(),
    "corners" to corners?.let(CORNERS::keyOf), "border" to border?.toJson(), "align" to align?.let(ALIGNS::keyOf),
    "fillOn" to fillOn?.toJson(), "textOn" to textOn?.toJson(), "face" to face?.toJson(),
    "word" to word?.let(WORDS::keyOf), "stroke" to stroke, "floats" to floats,
    "alpha" to alpha?.let { if (it.onLight == it.onDark) it.onDark else listOf(it.onDark, it.onLight) },
    "image" to image?.name, "fit" to image?.fitKey(),
)

// The usual one is not written.
private fun SkinImage.fitKey(): String? = if (fit == ObjectFit.Cover) null else FITS.keyOf(fit)

private fun pad(pad: List<SkinSize>): Any? = if (pad.size == 1) pad[0].toJson() else pad.map { it.toJson() }.ifEmpty { null }

private fun Node.measures(): Array<Pair<String, Any?>> = arrayOf("weight" to weight, "width" to width?.toJson(), "height" to height?.toJson())

private fun Node.toJson(): Map<String, Any?> = when (this) {
    is Box -> fields(direction.key to children.map { it.toJson() }, "gap" to gap?.toJson(), "pad" to pad(pad), "style" to style, *measures())
    is Grid -> fields("grid" to areas, "gap" to gap?.toJson(), "pad" to pad(pad), *measures())
    is Place -> fields("slot" to slot, "columns" to columns, *measures())
    is Page -> fields("page" to slot, "columns" to columns, "top" to top?.toJson(), "bottom" to bottom?.toJson(), "weight" to weight)
    is Picture -> fields("image" to image.name, "fit" to image.fitKey(), *measures())
    is Space -> fields("space" to weight)
}

private fun Node.pictures(): List<String> = when (this) {
    is Picture -> listOf(image.name)
    is Box -> children.flatMap { it.pictures() }
    is Page -> top?.pictures().orEmpty() + bottom?.pictures().orEmpty()
    else -> emptyList()
}
