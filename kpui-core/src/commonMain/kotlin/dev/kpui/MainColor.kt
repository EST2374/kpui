package dev.kpui

import kotlin.math.max

/**
 * The colour a picture is remembered by, out of its [pixels] (`0xAARRGGBB`, row after row), or
 * `null` for one with next to no colour. It is the hue that most of the picture has, where a
 * strong colour counts more than a pale one: a sky wins against a small sun, and a sun against a
 * grey town. A few thousand pixels say as much as all of them, so of more only some are read.
 */
internal fun mainColor(pixels: IntArray): Color? {
    if (pixels.isEmpty()) return null
    val step = stepThrough(pixels.size)
    val weights = FloatArray(HUES)
    val sums = FloatArray(HUES * 3)
    var strengths = 0f
    var seen = 0
    for (at in pixels.indices step step) {
        val pixel = pixels[at]
        if (pixel ushr 24 < SEEN) continue
        seen++
        val red = pixel shr 16 and 0xFF
        val green = pixel shr 8 and 0xFF
        val blue = pixel and 0xFF
        val most = maxOf(red, green, blue)
        val strength = most - minOf(red, green, blue)
        // Greys and near blacks have a hue only by chance. A dark blue is none of them: its parts
        // are close together, but not for how dark they are.
        if (strength < 12 || strength < most * 0.18f) continue
        strengths += strength
        val weight = strength.toFloat() * strength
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
    if (strengths <= seen * FAINT) return null
    // One colour of a picture spreads over the hues beside each other, so three count as one.
    fun around(values: FloatArray, hue: Int, part: Int, parts: Int): Float =
        values[(hue + HUES - 1) % HUES * parts + part] + values[hue * parts + part] + values[(hue + 1) % HUES * parts + part]
    val best = (0 until HUES).maxBy { around(weights, it, 0, 1) }
    val weight = around(weights, best, 0, 1)
    val red = around(sums, best, 0, 3) / weight
    val green = around(sums, best, 1, 3) / weight
    val blue = around(sums, best, 2, 3) / weight
    // The mean of many shades is paler than what one remembers.
    val most = maxOf(red, green, blue)
    val least = minOf(red, green, blue)
    val middle = (most + least) / 2f
    val kept = middle.coerceIn(STRONG / 2f, 255f - STRONG / 2f)
    val stronger = max(1f, STRONG / (most - least))
    fun part(value: Float) = (kept + (value - middle) * stronger).toInt()
    return rgba(part(red), part(green), part(blue))
}

/** How far apart the pixels are that are read of [count]; odd, so that they do not all lie in a few columns. */
private fun stepThrough(count: Int): Int = if (count <= ENOUGH) 1 else (count / ENOUGH) or 1

private const val HUES = 36

/** The pixels that are plenty to tell the colour of a picture. */
private const val ENOUGH = 8192

/** The alpha from which on a pixel counts as part of the picture. */
private const val SEEN = 0x80

/** How strong the colours have to be on the average of all pixels for the picture to have one. */
private const val FAINT = 255 * 0.01f

/** The difference between the strongest and the weakest part of a colour that looks like one. */
private const val STRONG = 120f
