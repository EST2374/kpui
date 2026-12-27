package dev.kpui.examples.apps.gallery

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** The colours an edit changes one by one, each at its place on the colour wheel; [ink] shows it on a button. */
enum class PhotoColour(val label: String, internal val degrees: Float, val ink: Int) {
    Red("Red", 0f, 0xFFF44336.toInt()),

    /** Skin is here, too, whoever's it is. */
    Orange("Orange", 30f, 0xFFFF9800.toInt()),
    Yellow("Yellow", 58f, 0xFFFFEB3B.toInt()),
    Green("Green", 115f, 0xFF4CAF50.toInt()),
    Cyan("Cyan", 180f, 0xFF26C6DA.toInt()),
    Blue("Blue", 220f, 0xFF2979FF.toInt()),
    Purple("Purple", 272f, 0xFF9C27B0.toInt()),
    Pink("Pink", 322f, 0xFFFF80AB.toInt()),
    ;

    companion object {
        /** The colour of the pixel [argb], or `null` where it is as good as grey. */
        fun of(argb: Int): PhotoColour? {
            val chroma = chroma(argb)
            if (chroma < 12) return null
            val at = wheel(argb, chroma) * 360f / WHEEL
            return entries.minBy { val away = abs(it.degrees - at); min(away, 360f - away) }
        }
    }
}

/** What becomes of one [PhotoColour], each from −1 to 1: its place on the wheel, how strong and how bright it is. */
data class ColourShift(val hue: Float = 0f, val saturation: Float = 0f, val brightness: Float = 0f) {
    val isNone: Boolean get() = hue == 0f && saturation == 0f && brightness == 0f
}

/** The steps around the colour wheel: 256 for each of its six sides. */
private const val WHEEL = 1536

/** How far the hue's slider turns a colour at its end: yellow becomes orange, or green. */
private const val HUE_DEGREES = 40f

/** From this difference between a pixel's strongest and weakest part on it is a colour and no tinted grey. */
private const val COLOURED = 28f

private fun chroma(c: Int): Int {
    val r = c shr 16 and 0xFF
    val g = c shr 8 and 0xFF
    val b = c and 0xFF
    return maxOf(r, g, b) - minOf(r, g, b)
}

// Where on the wheel [c] is, red at 0; [chroma] is its own and not 0.
private fun wheel(c: Int, chroma: Int): Int {
    val r = c shr 16 and 0xFF
    val g = c shr 8 and 0xFF
    val b = c and 0xFF
    val at = when {
        r >= g && r >= b -> (g - b) * 256 / chroma
        g >= b -> 512 + (b - r) * 256 / chroma
        else -> 1024 + (r - g) * 256 / chroma
    }
    return if (at < 0) at + WHEEL else at
}

/**
 * Changes single colours of a picture. A pixel between two of the [PhotoColour]s gets its share
 * of both, so no edge appears within a sunset; greys keep out of it, in which the noise of a
 * camera has every colour there is.
 */
internal class ColourMix(colours: Map<PhotoColour, ColourShift>) {
    // For each place on the wheel.
    private val turn = FloatArray(WHEEL)
    private val stronger = FloatArray(WHEEL)
    private val brighter = FloatArray(WHEEL)
    private val changes = BooleanArray(WHEEL)

    init {
        val all = PhotoColour.entries
        for (at in 0 until WHEEL) {
            val degrees = at * 360f / WHEEL
            val next = all.indexOfFirst { it.degrees > degrees }.let { if (it < 0) all.size else it }
            val here = all[next - 1]
            val there = all[next % all.size]
            val end = if (next == all.size) 360f else there.degrees
            val t = (degrees - here.degrees) / (end - here.degrees)
            val share = t * t * (3f - 2f * t)
            val a = colours[here] ?: NONE
            val b = colours[there] ?: NONE
            turn[at] = (a.hue + (b.hue - a.hue) * share) * HUE_DEGREES * WHEEL / 360f
            stronger[at] = a.saturation + (b.saturation - a.saturation) * share
            brighter[at] = a.brightness + (b.brightness - a.brightness) * share
            changes[at] = turn[at] != 0f || stronger[at] != 0f || brighter[at] != 0f
        }
    }

    private val coloured = FloatArray(256) { val t = min(1f, it / COLOURED); t * t * (3f - 2f * t) }

    /** What the pixel [c] becomes. */
    fun of(c: Int): Int {
        val chroma = chroma(c)
        if (chroma == 0) return c
        val at = wheel(c, chroma)
        if (!changes[at]) return c
        val much = coloured[chroma]
        // The same amount of colour at its new place, with nothing below it.
        var to = (at + turn[at] * much).roundToInt()
        if (to < 0) to += WHEEL else if (to >= WHEEL) to -= WHEEL
        val side = to shr 8
        val on = (to and 0xFF) * chroma / 256f
        val full = chroma.toFloat()
        var r = 0f
        var g = 0f
        var b = 0f
        when (side) {
            0 -> { r = full; g = on }
            1 -> { r = full - on; g = full }
            2 -> { g = full; b = on }
            3 -> { g = full - on; b = full }
            4 -> { b = full; r = on }
            else -> { b = full - on; r = full }
        }
        // As bright as before: a yellow turned to orange must not get darker by it.
        var light = lightOf((c shr 16 and 0xFF).toFloat(), (c shr 8 and 0xFF).toFloat(), (c and 0xFF).toFloat())
        val more = brighter[at] * much
        light += if (more > 0f) (255f - light) * more * 0.5f else light * more * 0.65f
        val own = lightOf(r, g, b)
        val strength = 1f + stronger[at] * much
        r = (r - own) * strength
        g = (g - own) * strength
        b = (b - own) * strength
        // Where that is more colour than this brightness can show, as much as it can, or
        // clipping would change the colour itself.
        val most = maxOf(r, g, b)
        val least = minOf(r, g, b)
        var fits = 1f
        if (light + most > 255f) fits = (255f - light) / most
        if (light + least < 0f) fits = min(fits, -light / least)
        return (c and 0xFF000000.toInt()) or
            (LightPass.clamp(light + r * fits) shl 16) or
            (LightPass.clamp(light + g * fits) shl 8) or
            LightPass.clamp(light + b * fits)
    }

    private companion object {
        val NONE = ColourShift()
    }
}
