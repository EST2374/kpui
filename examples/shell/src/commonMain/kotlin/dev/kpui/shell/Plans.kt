package dev.kpui.shell

import kotlin.math.ln

/** When the night light comes on by itself. */
enum class NightPlan(val label: String) { Manual("By hand"), Sun("At sunset"), Times("At set times") }

/** The minute of the day "22:05" or "7:30" names, null for anything else. */
fun minuteOf(time: String): Int? {
    val parts = time.trim().split(':')
    if (parts.size != 2 || parts[1].length != 2) return null
    val hour = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
    val minute = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
    return hour * 60 + minute
}

/** Whether [now] lies in the time from [from] until [until], minutes of the day; it may go past midnight. */
fun isBetween(now: Int, from: Int, until: Int): Boolean = if (from <= until) now in from until until else now >= from || now < until

/**
 * How much of red, green and blue a white of [kelvin] has, 0 to 1 (Tanner Helland's
 * approximation of a black body, which holds from 1000 to 6600 K).
 */
fun warmth(kelvin: Int): Triple<Double, Double, Double> {
    val hundreds = kelvin.coerceIn(1_000, 6_600) / 100.0
    val green = 99.4708025861 * ln(hundreds) - 161.1195681661
    val blue = if (hundreds <= 19) 0.0 else 138.5177312231 * ln(hundreds - 10) - 305.0447927307
    fun share(value: Double) = (value / 255).coerceIn(0.0, 1.0)
    return Triple(1.0, share(green), share(blue))
}

/** A widget on the desktop's background, and where its middle is until somebody moves it, in shares of the screen. */
enum class DesktopWidget(val label: String, val x: Float, val y: Float) {
    Clock("Clock", 0.5f, 0.22f), Weather("Weather", 0.5f, 0.40f), Media("What plays", 0.5f, 0.86f),
    Scene("Weather in 3D", 0.27f, 0.62f), Animation("An animation", 0.8f, 0.62f), Sound("Sound in bars", 0.5f, 0.7f);

    /** Whether it moves by itself, which has to end when nobody is there. */
    val moves: Boolean get() = this == Scene || this == Animation || this == Sound
}

/** How much of the wallpaper is seen through the widgets that have a background. */
enum class WidgetGround(val title: String, val alpha: Float) { None("None", 0f), Faint("Faint", 0.4f), Full("Full", 0.85f) }

/** Where a widget dragged by ([dx], [dy]) pixels on a screen of [width] by [height] ends up; it stays on it. */
fun moved(from: Pair<Float, Float>, dx: Float, dy: Float, width: Float, height: Float): Pair<Float, Float> =
    (from.first + dx / width).coerceIn(0.05f, 0.95f) to (from.second + dy / height).coerceIn(0.08f, 0.95f)
