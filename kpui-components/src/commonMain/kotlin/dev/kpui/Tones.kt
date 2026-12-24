package dev.kpui

import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * This colour's hue at another lightness: [tone] runs from 0 (black) to 100 (white) as the eye
 * sees it (CIE L*), so two colours of one tone are equally light whatever their hue, and a
 * distance of a little over 50 is always enough contrast for text (4.5:1). That makes a
 * whole theme out of one colour: a button of tone 40 with a label of tone 100, in any hue.
 *
 * The colour stays as strong as it is, or as strong as the screen can show at that lightness;
 * [maxChroma] holds it back further (0 is grey, about 15 a tint, 100 and more a pure colour).
 */
fun Color.withTone(tone: Float, maxChroma: Float = Float.POSITIVE_INFINITY): Color {
    val l = tone.coerceIn(0f, 100f)
    if (l == 0f) return Color.Black.withAlpha(alpha / 255f)
    if (l == 100f) return Color.White.withAlpha(alpha / 255f)
    val (a, b) = labHue()
    val chroma = hypot(a, b)
    if (chroma < 0.5f || maxChroma <= 0f) return labColor(l, 0f, 0f, alpha)!!
    fun at(c: Float) = labColor(l, a / chroma * c, b / chroma * c, alpha)
    val wanted = minOf(chroma, maxChroma)
    at(wanted)?.let { return it }
    // Light and dark tones hold less colour: the strongest that can be shown.
    var low = 0f
    var high = wanted
    repeat(12) {
        val middle = (low + high) / 2f
        if (at(middle) != null) low = middle else high = middle
    }
    return at(low) ?: labColor(l, 0f, 0f, alpha)!!
}

/** How light this colour is to the eye, from 0 (black) to 100 (white): the tone [withTone] sets. */
val Color.tone: Float
    get() {
        val y = 0.2126729f * linear(red) + 0.7151522f * linear(green) + 0.0721750f * linear(blue)
        return if (y > 0.008856f) 116f * cbrt(y) - 16f else 903.3f * y
    }

private const val WHITE_X = 0.95047f
private const val WHITE_Z = 1.08883f

private fun linear(channel: Int): Float {
    val c = channel / 255f
    return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
}

// The a* and b* of CIE Lab: which hue, and how strong.
private fun Color.labHue(): Pair<Float, Float> {
    val r = linear(red)
    val g = linear(green)
    val b = linear(blue)
    fun f(t: Float) = if (t > 0.008856f) cbrt(t) else 7.787f * t + 16f / 116f
    val x = f((0.4124564f * r + 0.3575761f * g + 0.1804375f * b) / WHITE_X)
    val y = f(0.2126729f * r + 0.7151522f * g + 0.0721750f * b)
    val z = f((0.0193339f * r + 0.1191920f * g + 0.9503041f * b) / WHITE_Z)
    return 500f * (x - y) to 200f * (y - z)
}

// The colour of a Lab value, or null when no screen colour is that light and that strong. A grey
// always exists: rounding is forgiven a little.
private fun labColor(l: Float, a: Float, b: Float, alpha: Int): Color? {
    fun inverse(t: Float) = if (t > 0.206897f) t * t * t else (t - 16f / 116f) / 7.787f
    val fy = (l + 16f) / 116f
    val x = inverse(fy + a / 500f) * WHITE_X
    val y = inverse(fy)
    val z = inverse(fy - b / 200f) * WHITE_Z
    fun channel(c: Float): Int? {
        if (c < -0.0002f || c > 1.002f) return null
        val v = c.coerceIn(0f, 1f)
        return ((if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f) * 255f).roundToInt()
    }
    val red = channel(3.2404542f * x - 1.5371385f * y - 0.4985314f * z) ?: return null
    val green = channel(-0.9692660f * x + 1.8760108f * y + 0.0415560f * z) ?: return null
    val blue = channel(0.0556434f * x - 0.2040259f * y + 1.0572252f * z) ?: return null
    return Color((alpha shl 24) or (red shl 16) or (green shl 8) or blue)
}
