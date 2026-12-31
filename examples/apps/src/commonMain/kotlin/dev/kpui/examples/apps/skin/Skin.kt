package dev.kpui.examples.apps.skin

import dev.kpui.*

/** The colours a skin may set, by the names a manifest gives them. */
enum class ColorToken(val key: String, val of: (Palette) -> Color) {
    Window("window", { it.window }),
    Surface("surface", { it.surface }),
    Text("text", { it.text }),
    TextMuted("textMuted", { it.textMuted }),
    Accent("accent", { it.accent }),
    OnAccent("onAccent", { it.onAccent }),
    Danger("danger", { it.danger }),
}

/** A colour of a role: one of the skin's own [token]s, or a [fixed] one. */
data class SkinPaint(val token: ColorToken? = null, val fixed: Color = Color.Black) {
    fun on(palette: Palette): Color = token?.of?.invoke(palette) ?: fixed
}

/** What a skin says about one role; what is `null` stays as the app has it. */
data class RoleStyle(
    val fill: SkinPaint? = null,
    val text: SkinPaint? = null,
    val size: Float? = null,
    val weight: FontWeight? = null,
    val radius: Float? = null,
    val corners: CornerStyle? = null,
)

/** Where a slot lies in its grid, counted from 1. */
data class GridSlot(val slot: String, val column: Int, val row: Int, val columns: Int = 1, val rows: Int = 1)

/**
 * The arrangement of a skin (stage 2): the app's [regions] from the top down, the [grid] with
 * every slot's place, and the [share] of the height the grid takes, where the region above has 1.
 */
data class SkinLayout(val regions: List<String>, val columns: Int, val rows: Int, val grid: List<GridSlot>, val share: Float) {
    companion object {
        /**
         * Reads a grid drawn as rows of slot names, as CSS's `grid-template-areas`: a name in
         * neighbouring cells is one slot over all of them, `null` an empty cell. A name whose
         * cells are no rectangle is told to [wrong].
         */
        fun grid(rows: List<List<String?>>, wrong: (slot: String) -> Unit = { error("$it is no rectangle") }): List<GridSlot> {
            val cells = LinkedHashMap<String, ArrayList<Pair<Int, Int>>>()
            for ((y, row) in rows.withIndex()) for ((x, slot) in row.withIndex()) {
                if (slot != null) cells.getOrPut(slot) { ArrayList() }.add(x to y)
            }
            return cells.map { (slot, at) ->
                val left = at.minOf { it.first }
                val top = at.minOf { it.second }
                val columns = at.maxOf { it.first } - left + 1
                val height = at.maxOf { it.second } - top + 1
                // As many cells as the box around them has: then they fill it.
                if (columns * height != at.size) wrong(slot)
                GridSlot(slot, left + 1, top + 1, columns, height)
            }
        }
    }
}

/**
 * A look for one app, as data: nothing in it runs. What a skin leaves out (`null`, or no entry)
 * stays as the app has it, so the app's own look is the skin that says nothing ([isDefault]), and
 * falling back means leaving a part out.
 */
data class Skin(
    val id: String,
    val name: String,
    val author: String = "",
    /** Counts up with every change that is given to others, so that an update can be told from what is there. */
    val version: Int = 1,
    /** The colours in light mode, and in dark mode; a skin with one set has it in both. */
    val light: Map<ColorToken, Color> = emptyMap(),
    val dark: Map<ColorToken, Color> = emptyMap(),
    val corners: CornerStyle? = null,
    val radius: Float? = null,
    /** The gap between the slots of the grid. */
    val gap: Float? = null,
    /** A generic font family: `sans-serif`, `serif` or `monospace`. */
    val font: String? = null,
    val roles: Map<String, RoleStyle> = emptyMap(),
    /** SVG path data on a 24×24 grid, by the slot whose icon it is. */
    val icons: Map<String, String> = emptyMap(),
    val layout: SkinLayout? = null,
) {
    val isDefault: Boolean get() = id == DEFAULT

    fun colors(dark: Boolean): Map<ColorToken, Color> =
        if (dark) this.dark.ifEmpty { light } else light.ifEmpty { this.dark }

    companion object {
        const val DEFAULT = "default"
    }
}

/** How a role comes out in a skin, everything decided: what the validator measures and the view draws. */
class RoleLook(val fill: Color, val text: Color, val size: Float, val weight: FontWeight, val radius: Float, val corners: CornerStyle)

/** [role] in this skin under [theme], which has to be the skin's own ([themeOf]). */
fun Skin.look(role: RoleSpec, theme: Theme): RoleLook {
    val style = roles[role.id]
    val palette = theme.palette
    return RoleLook(
        fill = role.on?.let { look(it, theme).fill } ?: style?.fill?.on(palette) ?: role.fill(palette),
        text = style?.text?.on(palette) ?: role.text(palette),
        size = style?.size ?: role.size,
        weight = style?.weight ?: role.weight,
        radius = style?.radius ?: radius ?: role.radius,
        corners = style?.corners ?: theme.metrics.cornerStyle,
    )
}

/**
 * The theme [skin] makes of the app's designed one. The user's `AppLook` is left out: a skin
 * brings a whole look, and only so is what was validated also what is drawn.
 */
fun SkinContract.themeOf(skin: Skin, dark: Boolean): Theme {
    val colors = skin.colors(dark)
    // A skin with one set of colours may be a dark one in light mode: its page decides on which
    // of the app's themes the rest comes from, and on the colour of the status bar's signs.
    val onDark = colors[ColorToken.Window]?.let { it.tone < 50f } ?: dark
    val base = if (onDark) this.dark else light
    val palette = if (colors.isEmpty()) base.palette else base.palette.with(colors, onDark)
    val metrics = base.metrics.copy(cornerStyle = skin.corners ?: base.metrics.cornerStyle, fontFamily = skin.font ?: base.metrics.fontFamily)
    return base.copy(name = skin.name, isDark = onDark, palette = palette, metrics = metrics)
}

// The seven colours of a manifest, and what the components need besides made of them, so that a
// designer does not have to know of a pressed surface or a slider's track.
private fun Palette.with(colors: Map<ColorToken, Color>, dark: Boolean): Palette {
    fun of(token: ColorToken) = colors[token] ?: token.of(this)
    val surface = of(ColorToken.Surface)
    val text = of(ColorToken.Text)
    val accent = of(ColorToken.Accent)
    val danger = of(ColorToken.Danger)
    return copy(
        window = of(ColorToken.Window), surface = surface, text = text, textMuted = of(ColorToken.TextMuted),
        accent = accent, onAccent = of(ColorToken.OnAccent), danger = danger,
        surfaceHover = surface.mix(text, 0.06f), surfacePressed = surface.mix(text, 0.14f),
        border = surface.mix(text, 0.18f), borderStrong = surface.mix(text, 0.34f), track = surface.mix(text, 0.22f),
        onDanger = if (contrast(Color.White, danger) >= contrast(Color.Black, danger)) Color.White else Color.Black,
        focusRing = accent.withAlpha(if (dark) 0.45f else 0.35f), selection = accent.withAlpha(if (dark) 0.35f else 0.28f),
    )
}

/** The contrast of two opaque colours as WCAG counts it, 1 for the same to 21 for black on white. */
fun contrast(a: Color, b: Color): Float {
    val x = luminance(a)
    val y = luminance(b)
    return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
}

// The relative luminance of WCAG out of the colour's tone (CIE L*), which kpui gives away.
private fun luminance(color: Color): Float {
    val tone = color.tone
    return if (tone > 8f) ((tone + 16f) / 116f).let { it * it * it } else tone / 903.3f
}
