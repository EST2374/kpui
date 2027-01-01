package dev.kpui.examples.apps.skin

import dev.kpui.*

/** The contrast the text of this role needs at [size]. */
internal fun RoleSpec.leastContrast(size: Float): Float = if (size >= 24f && !shrinks) LARGE_TEXT else SMALL_TEXT

/**
 * [skin] with its texts made lighter or darker until they can be read, and as little else changed as can be:
 * what somebody wants who picked a page and an accent and does not want to hear of ratios. Where one
 * text would have to be both lighter and darker (on a page and keys on both sides of the middle), the
 * keys' colour comes nearer to the page's.
 */
internal fun SkinContract.readable(skin: Skin): Skin {
    // A skin with one set of colours has it in both modes.
    val one = skin.light.isEmpty() || skin.dark.isEmpty()
    fun settle(set: Map<ColorToken, Color>, modes: List<Boolean>): Map<ColorToken, Color> {
        var colors = set
        // A change of the accent asks for another of the text on it, and so on.
        if (set.isNotEmpty()) repeat(ROUNDS) {
            for (mode in modes) for ((token, on) in pairs.groupBy { it.text }) {
                val palette = themeOf(skin.copy(light = colors, dark = colors), mode).palette
                val text = token.of(palette)
                fun fits(text: Color, grounds: List<Color>) = on.indices.all { contrast(text, grounds[it]) >= on[it].least }
                val grounds = on.map { it.ground.of(palette) }
                if (fits(text, grounds)) continue
                val window = ColorToken.Window.of(palette)
                // First the text alone, then with the other grounds a little nearer to the page each time.
                for (step in 0..STEPS) {
                    val nearer = grounds.map { it.mix(window, step / STEPS.toFloat()) }
                    val found = text.shades().firstOrNull { fits(it, nearer) } ?: continue
                    colors = colors + (token to found)
                    if (step > 0) for ((at, pair) in on.withIndex()) colors = colors + (pair.ground to nearer[at])
                    break
                }
            }
        }
        return colors
    }
    var left = skin.copy(
        light = settle(skin.light, if (one) listOf(false, true) else listOf(false)),
        dark = settle(skin.dark, if (one) listOf(false, true) else listOf(true)),
    )
    for (role in roles) {
        fun canBeRead(skin: Skin) = listOf(false, true).all { dark ->
            val look = skin.look(role, themeOf(skin, dark))
            contrast(look.text, look.fill) >= role.leastContrast(look.size)
        }
        if (canBeRead(left)) continue
        val style = left.roles[role.id] ?: RoleStyle()
        val own = style.text?.takeIf { it.token == null }?.fixed
        val choices = own?.shades().orEmpty().map { SkinPaint(fixed = it) } +
            listOf(ColorToken.Text, ColorToken.OnAccent, ColorToken.Window, ColorToken.Surface).map { SkinPaint(it) } +
            listOf(Color.Black, Color.White).map { SkinPaint(fixed = it) }
        choices.map { left.copy(roles = left.roles + (role.id to style.copy(text = it))) }.firstOrNull(::canBeRead)?.let { left = it }
    }
    return left
}

/** This colour and its lighter and darker ones, the nearest first, as far as white and black. */
private fun Color.shades(): List<Color> =
    listOf(this) + (1..STEPS).flatMap { listOf(mix(Color.Black, it / STEPS.toFloat()), mix(Color.White, it / STEPS.toFloat())) }

private const val ROUNDS = 3
private const val STEPS = 20
