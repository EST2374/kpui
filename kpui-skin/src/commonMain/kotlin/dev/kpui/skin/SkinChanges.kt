package dev.kpui.skin

import dev.kpui.*

/**
 * What a user changed about a skin: other values for names that its manifest has under `tokens`. They are kept
 * beside the skin and not in it, so they are still there when its designer brings out another version; a name
 * that this one does not have any more changes nothing.
 */
data class SkinChanges(
    /** Colours in light mode, and in dark mode, where the skin has both. */
    val light: Map<String, Color> = emptyMap(),
    val dark: Map<String, Color> = emptyMap(),
    val sizes: Map<String, Float> = emptyMap(),
    val corners: CornerStyle? = null,
    val font: SkinFont? = null,
) {
    val isEmpty: Boolean get() = this == None

    /** Of these, what is about how things are seen, and what is about how much room they take. */
    internal val colors: SkinChanges get() = copy(sizes = emptyMap())
    internal val measures: SkinChanges get() = copy(light = emptyMap(), dark = emptyMap())

    companion object {
        /** Nothing changed: the skin as its designer made it. */
        val None = SkinChanges()

        /** The changes to several skins, by their ids, as JSON. */
        internal fun pack(all: Map<String, SkinChanges>): String = SkinJson.write(all.mapValues { it.value.toJson() })

        /** What [pack] wrote; `null` for a text that is none. What is not known in it is left out. */
        internal fun unpack(text: String): Map<String, SkinChanges>? {
            val all = try {
                SkinJson.parse(text) as? Map<*, *>
            } catch (e: IllegalArgumentException) {
                null
            } ?: return null
            return all.entries.mapNotNull { (id, changes) -> (changes as? Map<*, *>)?.let { id.toString() to of(it) } }.toMap()
        }

        private fun of(json: Map<*, *>): SkinChanges {
            fun colors(key: String) = entries(json[key]) { hex(it) }
            return SkinChanges(
                colors("light"), colors("dark"), entries(json["sizes"]) { (it as? Double)?.toFloat() },
                CORNERS[json["corners"]], FONTS[json["font"]],
            )
        }

        private fun <T : Any> entries(json: Any?, read: (Any?) -> T?): Map<String, T> =
            (json as? Map<*, *>).orEmpty().entries.mapNotNull { (key, value) -> read(value)?.let { key.toString() to it } }.toMap()
    }

    private fun toJson(): Map<String, Any?> = mapOf(
        "light" to light.mapValues { hex(it.value) }, "dark" to dark.mapValues { hex(it.value) }, "sizes" to sizes,
        "corners" to CORNERS.entries.find { it.value == corners }?.key, "font" to font?.key,
    ).filterValues { it != null && (it as? Map<*, *>)?.isEmpty() != true }
}

/** This manifest with the values of [changes] for the names it has. */
internal fun SkinManifest.with(changes: SkinChanges): SkinManifest {
    val names = tokens.light.keys + tokens.dark.keys
    // A skin with one set of colours has it in both modes: a second one with a single colour in it would be taken for all of them.
    fun Map<String, Color>.with(new: Map<String, Color>) = if (isEmpty()) this else this + new.filterKeys { it in names }
    return copy(tokens = tokens.copy(
        light = tokens.light.with(changes.light), dark = tokens.dark.with(changes.dark),
        sizes = tokens.sizes + changes.sizes.filterKeys { it in tokens.sizes },
        corners = changes.corners ?: tokens.corners, font = changes.font ?: tokens.font,
    ))
}

/**
 * A user at work on a skin ([SkinHost.adjust]): colours, sizes, corners and the font, by the names that its designer
 * gave them. [shown] has all of it, for a picture. The app itself only ever wears what can be read and used:
 * while that is not so ([isHardToRead], [isTooTight]), it stays as it was, and [mend] finds the nearest that is.
 */
class SkinAdjustment internal constructor(
    /** The skin as its designer made it. */
    val skin: ResolvedSkin,
    private val validator: SkinValidator,
    start: SkinChanges,
    /** Whether what cannot be read or used is told to [keep] too: to a designer, who sees what is wrong beside it. */
    private val keepsAll: Boolean = false,
    private val keep: (SkinChanges) -> Unit,
) : Entity() {
    /** What is changed so far. */
    var changes: SkinChanges by state(start)
        private set

    /** The skin with all [changes], faults included. */
    var shown: ResolvedSkin by state(skin.with(start))
        private set

    /** Whether a text could not be read with these [changes]. */
    var isHardToRead: Boolean by state(false)
        private set

    /** Whether something has too little room with them. */
    var isTooTight: Boolean by state(false)
        private set

    /** Whether the skin has colours of their own for dark mode. */
    val hasBothModes: Boolean get() = skin.manifest.tokens.light.isNotEmpty() && skin.manifest.tokens.dark.isNotEmpty()

    // The last ones that were fine, which is what the app wears. Without any changes a skin always is.
    private var fine = SkinChanges.None
    private var touched: Touched? = null

    private class Touched(val name: String, val isDark: Boolean)

    // What [reset] took away.
    private var before: SkinChanges? by state(null)

    /** Whether [undoReset] has something to bring back. */
    val canUndoReset: Boolean get() = before != null

    // ---- what the page remembers of it ([skinSheet]) ----

    /** Which of two sets of colours is looked at; `null` for the one of the app's mode. */
    internal var inDark: Boolean? by state(null)

    /** The colour whose sliders are open: a drag keeps its hue also through grey, where a colour has none. */
    internal var picked: Picked? by state(null)

    /** What is typed for the [picked] colour until it is one. */
    internal var typed: String? by state(null)

    internal data class Picked(val name: String, val hue: Float, val strength: Float, val light: Float) {
        val color: Color get() = hsla(hue, strength, light)
    }

    internal fun pick(name: String, color: Color) {
        val (hue, strength, light) = color.hsl()
        picked = Picked(name, hue, strength, light)
        typed = null
    }

    init {
        // After an update of the skin they may fit no more.
        put(start, checkRoom = true)
    }

    private fun put(new: SkinChanges, checkRoom: Boolean) {
        changes = new
        shown = skin.with(new)
        isHardToRead = !validator.isReadable(shown)
        if (checkRoom) isTooTight = !validator.isUsable(shown)
        val isFine = !isHardToRead && !isTooTight
        if (isFine) fine = new
        if (isFine || keepsAll) keep(new)
    }

    /** The names of its colours in light or [dark] mode, in the order its designer wrote them. */
    fun colors(dark: Boolean): Map<String, Color> {
        val all = shown.manifest.tokens.colors(dark)
        return skin.manifest.tokens.let { it.light.keys + it.dark.keys }.mapNotNull { name -> all[name]?.let { name to it } }.toMap()
    }

    // Of a skin with one set of colours there is only that one to change.
    private fun ofDark(dark: Boolean): Boolean = skin.manifest.tokens.let { if (it.light.isEmpty()) true else dark && it.dark.isNotEmpty() }

    private fun SkinChanges.with(name: String, isDark: Boolean, color: Color) =
        if (isDark) copy(dark = dark + (name to color)) else copy(light = light + (name to color))

    /** Changes the colour [name] for light or [dark] mode. */
    fun setColor(name: String, color: Color, dark: Boolean = false) {
        before = null
        touched = Touched(name, ofDark(dark))
        put(changes.with(name, ofDark(dark), color), checkRoom = false)
    }

    /** From where to where the size [name] can be changed: around what its designer gave it. */
    fun rangeOf(name: String): ClosedFloatingPointRange<Float> {
        val own = skin.manifest.tokens.sizes[name] ?: 0f
        val by = maxOf(own * 0.5f, 12f)
        return maxOf(own - by, 0f)..minOf(own + by, MOST)
    }

    /** Changes the size [name]. */
    fun setSize(name: String, size: Float) {
        before = null
        put(changes.copy(sizes = changes.sizes + (name to size)), checkRoom = true)
    }

    /** Changes the corners of everything that has none of its own. */
    fun setCorners(corners: CornerStyle) {
        before = null
        put(changes.copy(corners = corners), checkRoom = false)
    }

    /** Changes the font of every text that has none of its own. */
    fun setFont(font: SkinFont) {
        before = null
        put(changes.copy(font = font), checkRoom = false)
    }

    /**
     * Goes to the nearest that can be read and used: the colour that was changed last becomes as much lighter or darker as it
     * takes, and where that does not help, or sizes are too large, everything goes back towards the last that was fine.
     */
    fun mend() {
        if (isHardToRead) shade()?.let { put(it, checkRoom = false) }
        // A designer's arrangement may be too tight whatever the colours are.
        if (!isHardToRead && (!isTooTight || keepsAll)) return
        for (step in 1..STEPS) {
            val between = between(changes, fine, step / STEPS.toFloat())
            val skin = skin.with(between)
            if (validator.isReadable(skin) && (keepsAll || validator.isUsable(skin))) return put(between, checkRoom = true)
        }
        put(fine, checkRoom = true)
    }

    private fun shade(): SkinChanges? {
        val last = touched ?: return null
        val (hue, strength, light) = ((if (last.isDark) changes.dark else changes.light)[last.name] ?: return null).hsl()
        for (step in 1..SHADES) for (by in listOf(step / SHADES.toFloat(), -step / SHADES.toFloat())) {
            if (light + by !in 0f..1f) continue
            val new = changes.with(last.name, last.isDark, hsla(hue, strength, light + by))
            if (validator.isReadable(skin.with(new))) return new
        }
        return null
    }

    private fun between(from: SkinChanges, to: SkinChanges, t: Float): SkinChanges {
        fun colors(from: Map<String, Color>, to: Map<String, Color>, own: Map<String, Color>) = from.mapValues { (name, color) -> (to[name] ?: own[name])?.let { color.mix(it, t) } ?: color }
        val own = skin.manifest.tokens
        return from.copy(
            light = colors(from.light, to.light, own.light), dark = colors(from.dark, to.dark, own.dark),
            sizes = from.sizes.mapValues { (name, size) -> (to.sizes[name] ?: own.sizes[name])?.let { size + (it - size) * t } ?: size },
        )
    }

    /** Takes back all changes. */
    fun reset() {
        val was = changes
        put(SkinChanges.None, checkRoom = true)
        before = was
    }

    /** Brings back what [reset] took away. */
    fun undoReset() {
        val was = before ?: return
        before = null
        put(was, checkRoom = true)
    }

    private companion object {
        const val MOST = 200f
        const val STEPS = 20
        const val SHADES = 50
    }
}

/** Of the [changes] to this skin those that still fit it: all, or after an update of the skin perhaps only its sizes or its colours, or none. */
internal fun SkinValidator.fitting(skin: ResolvedSkin, changes: SkinChanges): ResolvedSkin {
    for (some in listOf(changes, changes.measures, changes.colors)) skin.with(some).let { if (isReadable(it) && isUsable(it)) return it }
    return skin
}

/** Hue (0 to 360), saturation and lightness (0 to 1), which [hsla] takes. */
internal fun Color.hsl(): Triple<Float, Float, Float> {
    val r = red / 255f
    val g = green / 255f
    val b = blue / 255f
    val most = maxOf(r, g, b)
    val least = minOf(r, g, b)
    val light = (most + least) / 2f
    val range = most - least
    if (range == 0f) return Triple(0f, 0f, light)
    val strength = range / (1f - kotlin.math.abs(2f * light - 1f))
    val hue = when (most) {
        r -> ((g - b) / range + 6f) % 6f
        g -> (b - r) / range + 2f
        else -> (r - g) / range + 4f
    }
    return Triple(hue * 60f, strength.coerceIn(0f, 1f), light)
}
