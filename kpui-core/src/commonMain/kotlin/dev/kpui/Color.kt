package dev.kpui

import kotlin.jvm.JvmInline
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Something a box can be filled with: a [Color] or a [LinearGradient]. */
sealed interface Fill

/** A colour stored as 32-bit ARGB, the format both Skia and Android use natively. */
@JvmInline
value class Color(val argb: Int) : Fill {
    val alpha: Int get() = (argb ushr 24) and 0xFF
    val red: Int get() = (argb ushr 16) and 0xFF
    val green: Int get() = (argb ushr 8) and 0xFF
    val blue: Int get() = argb and 0xFF
    val isTransparent: Boolean get() = alpha == 0

    /** The same colour with its alpha replaced by [alpha] (0..1). */
    fun withAlpha(alpha: Float): Color =
        Color((argb and 0x00FFFFFF) or ((alpha.coerceIn(0f, 1f) * 255f).roundToInt() shl 24))

    /**
     * This colour [k] times as bright, its alpha as it is: `0.5f` dims a light to half, more than
     * one brightens it until a channel is full.
     */
    operator fun times(k: Float): Color {
        fun scale(channel: Int) = (channel * k).roundToInt().coerceIn(0, 255)
        return Color((argb and (0xFF shl 24)) or (scale(red) shl 16) or (scale(green) shl 8) or scale(blue))
    }

    /** Linear blend towards [other]; `t = 0` is this colour, `t = 1` is [other]. */
    fun mix(other: Color, t: Float): Color {
        val k = t.coerceIn(0f, 1f)
        fun lerp(a: Int, b: Int) = (a + (b - a) * k).roundToInt()
        return Color(
            (lerp(alpha, other.alpha) shl 24) or (lerp(red, other.red) shl 16) or
                (lerp(green, other.green) shl 8) or lerp(blue, other.blue),
        )
    }

    fun lighten(amount: Float): Color = mix(White.withAlpha(alpha / 255f), amount)
    fun darken(amount: Float): Color = mix(Black.withAlpha(alpha / 255f), amount)

    override fun toString(): String = "#" + argb.toUInt().toString(16).padStart(8, '0')

    companion object {
        val Transparent = Color(0)
        val Black = Color(0xFF000000.toInt())
        val White = Color(0xFFFFFFFF.toInt())
    }
}

/** The relative luminance of WCAG, 0 for black to 1 for white; the alpha does not count. */
internal fun Color.luminance(): Float =
    0.2126f * linearLight(red) + 0.7152f * linearLight(green) + 0.0722f * linearLight(blue)

private fun linearLight(channel: Int): Float {
    val c = channel / 255f
    return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
}

/** Opaque colour from `0xRRGGBB`. */
fun rgb(hex: Int): Color = Color(0xFF000000.toInt() or (hex and 0xFFFFFF))

/** Colour from `0xRRGGBBAA`. */
fun rgba(hex: Long): Color {
    val a = (hex and 0xFF).toInt()
    val rgb = ((hex shr 8) and 0xFFFFFF).toInt()
    return Color((a shl 24) or rgb)
}

/** Colour from components; [r], [g], [b] are 0..255 and [a] is 0..1. */
fun rgba(r: Int, g: Int, b: Int, a: Float = 1f): Color = Color(
    ((a.coerceIn(0f, 1f) * 255f).roundToInt() shl 24) or
        (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255),
)

/** Colour from hue (degrees), saturation, lightness and alpha (all 0..1). */
fun hsla(h: Float, s: Float, l: Float, a: Float = 1f): Color {
    val hue = ((h % 360f) + 360f) % 360f
    val c = (1f - abs(2f * l - 1f)) * s
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = l - c / 2f
    val (r, g, b) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return rgba(((r + m) * 255f).roundToInt(), ((g + m) * 255f).roundToInt(), ((b + m) * 255f).roundToInt(), a)
}

/** A gradient running at [angle] degrees (0 = left to right, 90 = top to bottom). */
data class LinearGradient(val angle: Float, val stops: List<Stop>) : Fill {
    data class Stop(val position: Float, val color: Color)

    /** The colour at ([x], [y]) of a box this fills, as the renderers blend it. */
    internal fun colorAt(x: Float, y: Float, left: Float, top: Float, width: Float, height: Float): Color {
        val radians = angle * PI.toFloat() / 180f
        val dx = cos(radians)
        val dy = sin(radians)
        val half = abs(width / 2f * dx) + abs(height / 2f * dy)
        val along = (x - left - width / 2f) * dx + (y - top - height / 2f) * dy
        val t = if (half == 0f) 0f else (along / half + 1f) / 2f
        var before = stops.firstOrNull() ?: return Color.Transparent
        for (i in stops.indices) {
            val stop = stops[i]
            if (t < stop.position) {
                val length = stop.position - before.position
                return if (length <= 0f) stop.color else before.color.mix(stop.color, (t - before.position) / length)
            }
            before = stop
        }
        return before.color
    }
}

fun linearGradient(angle: Float, from: Color, to: Color): LinearGradient =
    LinearGradient(angle, listOf(LinearGradient.Stop(0f, from), LinearGradient.Stop(1f, to)))

fun linearGradient(angle: Float, vararg stops: Pair<Float, Color>): LinearGradient =
    LinearGradient(angle, stops.map { LinearGradient.Stop(it.first, it.second) })
