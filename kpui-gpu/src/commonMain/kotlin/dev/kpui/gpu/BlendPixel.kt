package dev.kpui.gpu

import dev.kpui.BlendMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What a pixel of a layer makes with the pixel under it in each [BlendMode], by the formulas of
 * the W3C's "Compositing and Blending", which are Photoshop's and Skia's. The reference for
 * `mixed` in [Shaders.WGSL] and in kpui-web's GLSL, which say the same.
 */
internal object BlendPixel {
    /** The result's red, green, blue and alpha, from 0 to 1 and premultiplied, after [mix]. */
    val out = FloatArray(4)

    private val under = FloatArray(3)
    private val over = FloatArray(3)
    private val mixed = FloatArray(3)

    /** Lays the premultiplied colour ([r], [g], [b], [a]) over the premultiplied ARGB [backdrop]. */
    fun mix(mode: BlendMode, backdrop: Int, r: Float, g: Float, b: Float, a: Float) {
        val ba = ((backdrop ushr 24) and 0xFF) / 255f
        val br = ((backdrop ushr 16) and 0xFF) / 255f
        val bg = ((backdrop ushr 8) and 0xFF) / 255f
        val bb = (backdrop and 0xFF) / 255f
        if (mode == BlendMode.Add) {
            out[0] = min(1f, br + r); out[1] = min(1f, bg + g); out[2] = min(1f, bb + b); out[3] = min(1f, ba + a)
            return
        }
        if (mode.cuts) {
            val covers = if (mode >= BlendMode.MaskByBrightness) 0.2126f * r + 0.7152f * g + 0.0722f * b else a
            val stays = if (mode == BlendMode.Cut || mode == BlendMode.CutByBrightness) 1f - covers else covers
            out[0] = br * stays; out[1] = bg * stays; out[2] = bb * stays; out[3] = ba * stays
            return
        }
        out[0] = r * (1f - ba) + br * (1f - a)
        out[1] = g * (1f - ba) + bg * (1f - a)
        out[2] = b * (1f - ba) + bb * (1f - a)
        out[3] = a + ba * (1f - a)
        if (a <= 0f || ba <= 0f) return
        under[0] = min(1f, br / ba); under[1] = min(1f, bg / ba); under[2] = min(1f, bb / ba)
        over[0] = min(1f, r / a); over[1] = min(1f, g / a); over[2] = min(1f, b / a)
        when (mode) {
            BlendMode.Hue -> { saturated(over, saturation(under)); lit(luminosity(under)) }
            BlendMode.Saturation -> { saturated(under, saturation(over)); lit(luminosity(under)) }
            BlendMode.Color -> { over.copyInto(mixed); lit(luminosity(under)) }
            BlendMode.Luminosity -> { under.copyInto(mixed); lit(luminosity(over)) }
            else -> for (c in 0..2) mixed[c] = channel(mode, under[c], over[c])
        }
        for (c in 0..2) out[c] += a * ba * mixed[c]
    }

    /** One channel of the modes that treat each by itself: [b] under [s]. */
    private fun channel(mode: BlendMode, b: Float, s: Float): Float = when (mode) {
        BlendMode.Multiply -> b * s
        BlendMode.Screen -> b + s - b * s
        BlendMode.Overlay -> hardLight(s, b)
        BlendMode.Darken -> min(b, s)
        BlendMode.Lighten -> max(b, s)
        BlendMode.ColorDodge -> if (b <= 0f) 0f else if (s >= 1f) 1f else min(1f, b / (1f - s))
        BlendMode.ColorBurn -> if (b >= 1f) 1f else if (s <= 0f) 0f else 1f - min(1f, (1f - b) / s)
        BlendMode.HardLight -> hardLight(b, s)
        BlendMode.SoftLight -> if (s <= 0.5f) {
            b - (1f - 2f * s) * b * (1f - b)
        } else {
            b + (2f * s - 1f) * ((if (b <= 0.25f) ((16f * b - 12f) * b + 4f) * b else sqrt(b)) - b)
        }
        BlendMode.Difference -> abs(b - s)
        BlendMode.Exclusion -> b + s - 2f * b * s
        else -> s
    }

    private fun hardLight(b: Float, s: Float): Float =
        if (s <= 0.5f) 2f * b * s else b + (2f * s - 1f) - b * (2f * s - 1f)

    private fun luminosity(c: FloatArray): Float = 0.3f * c[0] + 0.59f * c[1] + 0.11f * c[2]

    private fun saturation(c: FloatArray): Float = max(c[0], max(c[1], c[2])) - min(c[0], min(c[1], c[2]))

    /** Puts [color] into [mixed] with its channels as far apart as [saturation] says. */
    private fun saturated(color: FloatArray, saturation: Float) {
        val least = min(color[0], min(color[1], color[2]))
        val range = max(color[0], max(color[1], color[2])) - least
        for (c in 0..2) mixed[c] = if (range <= 0f) 0f else (color[c] - least) * saturation / range
    }

    /** Makes [mixed] as bright as [luminosity], with less colour where a channel would leave 0 to 1. */
    private fun lit(luminosity: Float) {
        val d = luminosity - luminosity(mixed)
        for (c in 0..2) mixed[c] += d
        val l = luminosity(mixed)
        val least = min(mixed[0], min(mixed[1], mixed[2]))
        val most = max(mixed[0], max(mixed[1], mixed[2]))
        if (least < 0f) for (c in 0..2) mixed[c] = l + (mixed[c] - l) * l / (l - least)
        if (most > 1f) for (c in 0..2) mixed[c] = l + (mixed[c] - l) * (1f - l) / (most - l)
    }
}
