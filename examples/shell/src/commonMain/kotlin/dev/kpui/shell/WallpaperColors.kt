package dev.kpui.shell

import dev.kpui.*

/** The name of the scheme made of the wallpaper's own colour. */
const val WALLPAPER_SCHEME = "Wallpaper"

/** Minutes after which the wallpaper changes by itself, to choose from; 0 is never. */
val WALLPAPER_MINUTES = listOf(0, 5, 15, 30, 60)

/**
 * The colour a picture is remembered by: the hue most of it has, where a strong colour counts
 * more than a pale one, so a sky wins against a small sun and a sun against a grey town. A picture
 * with next to no colour gives a grey. [pixels] are 0xRRGGBB, and a few thousand of them are plenty.
 */
fun mainColor(pixels: IntArray): Color {
    val weights = FloatArray(HUES)
    var strengths = 0f
    val sums = FloatArray(HUES * 3)
    for (pixel in pixels) {
        val red = pixel shr 16 and 0xFF
        val green = pixel shr 8 and 0xFF
        val blue = pixel and 0xFF
        val most = maxOf(red, green, blue)
        val strength = most - minOf(red, green, blue)
        // Greys and near blacks have a hue only by chance. A dark blue is none of them: its parts
        // are close together, but not for how dark they are.
        if (strength < 12 || strength < most * 0.18f) continue
        val weight = strength.toFloat() * strength
        strengths += strength
        val sixth = when (most) {
            red -> (green - blue).toFloat() / strength + 6f
            green -> (blue - red).toFloat() / strength + 2f
            else -> (red - green).toFloat() / strength + 4f
        }
        val hue = (sixth * HUES / 6f).toInt() % HUES
        weights[hue] += weight
        sums[hue * 3] += red * weight
        sums[hue * 3 + 1] += green * weight
        sums[hue * 3 + 2] += blue * weight
    }
    // One colour of a picture spreads over hues beside each other.
    fun around(hue: Int) = intArrayOf((hue + HUES - 1) % HUES, hue, (hue + 1) % HUES)
    val best = (0 until HUES).maxBy { hue -> around(hue).sumOf { weights[it].toDouble() } }
    val weight = around(best).sumOf { weights[it].toDouble() }.toFloat()
    if (strengths <= pixels.size * FAINT) return rgb(0x808080)
    val mean = FloatArray(3) { part -> around(best).sumOf { sums[it * 3 + part].toDouble() }.toFloat() / weight }
    // The mean of many shades is paler than what one remembers.
    val middle = (mean.max() + mean.min()) / 2f
    val stronger = (STRONG / (mean.max() - mean.min())).coerceAtLeast(1f)
    val (red, green, blue) = mean.map { (middle.coerceIn(STRONG / 2f, 255f - STRONG / 2f) + (it - middle) * stronger).toInt().coerceIn(0, 255) }
    return rgb((red shl 16) or (green shl 8) or blue)
}

/**
 * A scheme out of one colour: surfaces with a breath of it and an accent that is it, each at a
 * lightness of its own. Those are the same for every hue, and so is how well it can be read.
 */
fun wallpaperScheme(seed: Color): Scheme = Scheme(
    WALLPAPER_SCHEME,
    dark = SchemeColors(
        window = seed.withTone(6f, 6f), surface = seed.withTone(13f, 8f), text = seed.withTone(93f, 4f), muted = seed.withTone(70f, 8f),
        accent = seed.withTone(74f, 55f), onAccent = seed.withTone(10f, 16f), danger = rgb(0xF0625D),
    ),
    light = SchemeColors(
        window = seed.withTone(95f, 4f), surface = seed.withTone(99f, 2f), text = seed.withTone(9f, 4f), muted = seed.withTone(38f, 8f),
        accent = seed.withTone(40f, 55f), onAccent = Color.White, danger = rgb(0xB3261E),
    ),
)

private const val HUES = 36

/** How strong the colours of a picture have to be on the average of all its pixels, for it to have one. */
private const val FAINT = 255 * 0.01f

/** The difference between the strongest and the weakest part of a colour that looks like one. */
private const val STRONG = 120f
