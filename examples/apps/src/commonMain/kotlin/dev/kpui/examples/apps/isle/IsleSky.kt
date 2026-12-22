package dev.kpui.examples.apps.isle

import dev.kpui.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The sky of one minute: its colours, and the sun or the moon with the light it gives. */
internal class IsleSky(
    val top: Color,
    val horizon: Color,
    /** The light from everywhere. */
    val ambient: Color,
    /** The light of the sun or the moon, already as strong as it is. */
    val light: Color,
    /** The way to the sun or the moon. */
    val direction: Point3D,
    /** How strong that light is, 0 to 1: shadows go with it. */
    val strength: Float,
    /** 0 by day, 1 in the dark: lamps and stars go with it. */
    val dark: Float,
    val sun: Boolean,
) {
    companion object {
        const val SUNRISE = 6 * 60
        const val SUNSET = 19 * 60 + 30

        private class Hour(val minute: Int, val top: Color, val horizon: Color, val ambient: Color)

        private val hours = listOf(
            Hour(0, rgb(0x080D20), rgb(0x1B2747), rgb(0x3B4770)),
            Hour(290, rgb(0x0D1430), rgb(0x2A3358), rgb(0x3F4A74)),
            Hour(345, rgb(0x2A3C73), rgb(0xB9746E), rgb(0x5C5872)),
            Hour(395, rgb(0x4679B0), rgb(0xF4B58A), rgb(0x79727F)),
            Hour(480, rgb(0x3F86C6), rgb(0xF0DCBC), rgb(0x77808F)),
            Hour(720, rgb(0x2B79C2), rgb(0xBFE0EF), rgb(0x76869A)),
            Hour(1000, rgb(0x3C80BD), rgb(0xE9DCC0), rgb(0x78818E)),
            Hour(1110, rgb(0x46659F), rgb(0xF6A86E), rgb(0x7A6C76)),
            Hour(1165, rgb(0x343F78), rgb(0xE27658), rgb(0x655772)),
            Hour(1220, rgb(0x171E45), rgb(0x553F6B), rgb(0x474A74)),
            Hour(1300, rgb(0x0A1026), rgb(0x1F2B4E), rgb(0x3C4872)),
            Hour(1440, rgb(0x080D20), rgb(0x1B2747), rgb(0x3B4770)),
        )

        /** The sky at [minute] (0 to 1440, parts of a minute too) with [cover] of it in clouds, 0 to 1. */
        fun at(minute: Float, cover: Float): IsleSky {
            val m = minute.mod(1440f)
            var next = 1
            while (hours[next].minute < m) next++
            val a = hours[next - 1]
            val b = hours[next]
            val t = (m - a.minute) / (b.minute - a.minute)

            val day = (SUNSET - SUNRISE).toFloat()
            val sun = m >= SUNRISE && m < SUNSET
            val way = if (sun) (m - SUNRISE) / day else (m - SUNSET).mod(1440f) / (1440f - day)
            val height = sin(PI.toFloat() * way)
            // Up from the left and down to the right, a little on the viewer's side, so that the
            // faces one sees are lit; never quite flat, or shadows would cross the sea.
            val direction = Point3D(-cos(PI.toFloat() * way) * 0.95f, height * 0.95f + 0.22f, 0.45f)
            val clear = 1f - 0.72f * cover
            val strength = min(1f, height * 5f) * clear * (if (sun) 1f else 0.42f)
            val colour = if (sun) rgb(0xFF9A5C).mix(rgb(0xFFF3DF), min(1f, height * 2.2f)) else rgb(0x9DB0EC)
            // Dusk begins before the sun is gone and ends a while after.
            val dark = if (sun) max(0f, 1f - height * 7f) * 0.5f else 0.5f + min(0.5f, height * 2.5f)

            val grey = rgb(0x7F8C99).mix(rgb(0x1C2233), dark)
            val greyLow = rgb(0xB4BEC6).mix(rgb(0x2B3247), dark)
            return IsleSky(
                top = a.top.mix(b.top, t).mix(grey, cover * 0.8f),
                horizon = a.horizon.mix(b.horizon, t).mix(greyLow, cover * 0.75f),
                ambient = a.ambient.mix(b.ambient, t),
                light = colour.dimmed(strength),
                direction = direction,
                strength = strength,
                dark = dark,
                sun = sun,
            )
        }
    }
}

/** This colour with every channel times [k]; the alpha stays. */
internal fun Color.dimmed(k: Float): Color {
    fun channel(value: Int) = (value * k).toInt().coerceIn(0, 255)
    return Color((alpha shl 24) or (channel(red) shl 16) or (channel(green) shl 8) or channel(blue))
}
