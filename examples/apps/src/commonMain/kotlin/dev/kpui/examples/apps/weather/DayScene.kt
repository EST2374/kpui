package dev.kpui.examples.apps.weather

import dev.kpui.*
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * What the person of the weather's scene does at a time of the day (the maintainer's idea, after
 * Samsung's animated weather): wakes up, has breakfast, takes the train to work, works, takes it
 * home, does some sport, reads, sleeps, and so round again the next day.
 */
enum class Activity(val label: String) {
    Sleep("Asleep"),
    WakeUp("Waking up"),
    Breakfast("Breakfast"),
    ToWork("On the train"),
    Work("At work"),
    Home("On the way home"),
    Sport("Out for a run"),
    Read("Reading"),
    ;

    companion object {
        /** The activity at [minute] of the day (0 to 1439), the place's own clock. */
        fun at(minute: Int): Activity = when (minute) {
            in 0 until 6 * 60 + 30 -> Sleep
            in 6 * 60 + 30 until 7 * 60 + 15 -> WakeUp
            in 7 * 60 + 15 until 8 * 60 -> Breakfast
            in 8 * 60 until 8 * 60 + 45 -> ToWork
            in 8 * 60 + 45 until 17 * 60 -> Work
            in 17 * 60 until 17 * 60 + 45 -> Home
            in 17 * 60 + 45 until 19 * 60 + 30 -> Sport
            in 19 * 60 + 30 until 22 * 60 + 30 -> Read
            else -> Sleep
        }
    }
}

/**
 * The weather's animated background: the sky of the place's hour (night, dawn, day, dusk) with
 * its sun or moon and stars, the weather in it (clouds, rain, snow, fog, a flash of lightning),
 * and down on the ground the person of [Activity], whose day follows the place's clock.
 *
 * The look follows Samsung's weather, which the maintainer named: soft layers in the sky's own
 * colours, glowing lights, mist and hills, everything on the ground tinted by the hour's air,
 * and the bottom flowing into [Sky.base], the colour of the page below. It moves at [FPS] frames
 * a second while it is shown, and not at all in [still] (screenshots, tests).
 */
class DayScene(
    private val model: WeatherModel,
    private val placeId: String,
    private val still: Boolean = false,
) : View() {
    /** The moment shown; the weather's view moves it on by the minute. */
    var at: Long by state(0L)

    // The 3D ground, which keeps what it fills each frame.
    private val stage = DayStage()

    // Seconds of animation; only the scene's own view draws again for it. A still scene stops
    // where the train and the runner are in sight.
    private var phase by state(if (still) 4f else 0f)

    init {
        if (!still) {
            launch {
                while (true) {
                    delay(1000L / FPS)
                    phase += 1f / FPS
                }
            }
        }
    }

    override fun render(): Element = canvas({ absolute(); left(0.px); top(0.px); right(0.px); bottom(0.px) }) {
        val forecast = model.forecasts[placeId] ?: return@canvas
        val today = forecast.today
        val sunrise = today?.let { forecast.minuteOf(it.sunrise) } ?: (6 * 60)
        val sunset = today?.let { forecast.minuteOf(it.sunset) } ?: (18 * 60)
        drawDay(stage, forecast.minuteOf(at), sunrise, sunset, forecast.now.kind, phase)
    }

    companion object {
        /** How often the scene moves: smooth enough for drifting clouds, cheap on a phone. */
        const val FPS = 24
    }
}

// -----------------------------------------------------------------------------------------
// The sky
// -----------------------------------------------------------------------------------------

/** The sky's colours at the top and at the horizon, and how much it is night (0 to 1). */
class Sky(val top: Color, val horizon: Color, val night: Float) {
    /** The deep tone of the page under the scene, which the scene's bottom flows into. */
    val base: Color get() = horizon.mix(top, 0.6f).mix(rgb(0x10163A), 0.5f + night * 0.15f)
}

/** The sky at [minute] of the day, between [sunrise] and [sunset] (minutes too), in [kind] of weather. */
fun skyAt(minute: Int, sunrise: Int, sunset: Int, kind: WeatherKind): Sky {
    val nightTop = rgb(0x131B3C); val nightLow = rgb(0x36437C)
    val dawnTop = rgb(0x46569B); val dawnLow = rgb(0xE39C80)
    val dayTop = rgb(0x3F7DC4); val dayLow = rgb(0xA9CCEA)
    val glow = 50
    fun blend(a: Color, b: Color, t: Float) = a.mix(b, t.coerceIn(0f, 1f))
    var top: Color
    var low: Color
    val night: Float
    when {
        minute < sunrise - glow || minute > sunset + glow -> { top = nightTop; low = nightLow; night = 1f }
        minute < sunrise -> { val t = (minute - (sunrise - glow)) / glow.toFloat(); top = blend(nightTop, dawnTop, t); low = blend(nightLow, dawnLow, t); night = 1f - t * 0.5f }
        minute < sunrise + glow -> { val t = (minute - sunrise) / glow.toFloat(); top = blend(dawnTop, dayTop, t); low = blend(dawnLow, dayLow, t); night = 0.5f - t * 0.5f }
        minute < sunset - glow -> { top = dayTop; low = dayLow; night = 0f }
        minute < sunset -> { val t = (minute - (sunset - glow)) / glow.toFloat(); top = blend(dayTop, dawnTop, t); low = blend(dayLow, dawnLow, t); night = t * 0.5f }
        else -> { val t = (minute - sunset) / glow.toFloat(); top = blend(dawnTop, nightTop, t); low = blend(dawnLow, nightLow, t); night = 0.5f + t * 0.5f }
    }
    // Clouds and rain take the colour out of the sky, towards a slate blue as Samsung's does.
    val grey = when {
        kind == WeatherKind.Overcast || kind == WeatherKind.Fog || kind.wet -> 0.6f
        kind == WeatherKind.PartlyCloudy -> 0.2f
        else -> 0f
    }
    if (grey > 0f) {
        top = top.mix(rgb(0x55607E).mix(nightTop, night * 0.7f), grey)
        low = low.mix(rgb(0x8E9AB4).mix(nightLow, night * 0.7f), grey)
    }
    return Sky(top, low, night)
}

/** The sky of this forecast's place at [millis]. */
fun Forecast.skyAt(millis: Long): Sky {
    val day = today
    return skyAt(
        minuteOf(millis),
        day?.let { minuteOf(it.sunrise) } ?: (6 * 60),
        day?.let { minuteOf(it.sunset) } ?: (18 * 60),
        now.kind,
    )
}

// -----------------------------------------------------------------------------------------
// Drawing
// -----------------------------------------------------------------------------------------

internal val Skin = rgb(0xEBC3A6)
internal val Hair = rgb(0x2F2A3A)
internal val Coat = rgb(0x3F48B4)
internal val Trousers = rgb(0x2C3150)
internal val Wood = rgb(0x9C7A62)
internal val Lamp = rgb(0xFFD58A)
internal val Deep = rgb(0x10163A)

private fun PaintScope.circle(x: Float, y: Float, r: Float, color: Color) =
    quad(Rect(x - r, y - r, 2 * r, 2 * r), color, radius = r)

private fun PaintScope.shape(path: Path, color: Color) = path(path, fill = color)

/** A soft glow of radius [r] around ([x], [y]): a wide faint halo and a brighter core. */
internal fun PaintScope.glow(x: Float, y: Float, r: Float, color: Color, strength: Float) {
    soft(Rect(x - r * 0.6f, y - r * 0.6f, r * 1.2f, r * 1.2f), color.withAlpha(strength * 0.22f), r * 0.8f)
    soft(Rect(x - r * 0.25f, y - r * 0.25f, r * 0.5f, r * 0.5f), color.withAlpha(strength * 0.3f), r * 0.4f)
}

// A number between 0 and 1 for [i], the same each frame: where a star or a drop is.
internal fun hash(i: Int, salt: Int = 0): Float {
    var h = i * 374761393 + salt * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
}

/** A ridge of hills across the width around [y], at most [height] high, closed down to [bottom]. */
private fun ridge(width: Float, y: Float, height: Float, bottom: Float, seed: Int): Path {
    val path = Path().moveTo(0f, bottom).lineTo(0f, y - hash(seed) * height * 0.5f)
    val steps = 5
    for (k in 1..steps) {
        path.quadTo(width * (k - 0.5f) / steps, y - height * (0.5f + hash(seed + k, 1) * 0.7f), width * k / steps, y - hash(seed + k, 2) * height * 0.5f)
    }
    return path.lineTo(width, bottom).close()
}

private fun PaintScope.drawDay(stage: DayStage, minute: Int, sunrise: Int, sunset: Int, kind: WeatherKind, phase: Float) {
    val w = width
    val h = height
    val sky = skyAt(minute, sunrise, sunset, kind)
    val groundTop = h - 46f
    quad(Rect(0f, 0f, w, h), linearGradient(90f, sky.top, sky.horizon))

    // Stars, then the sun or the moon on its arc, each with a halo.
    val clear = kind == WeatherKind.Clear || kind == WeatherKind.MostlyClear || kind == WeatherKind.PartlyCloudy
    if (sky.night > 0.3f && clear) {
        for (i in 0 until 40) {
            val twinkle = 0.55f + 0.45f * sin(phase * (1.1f + hash(i, 3)) + i)
            circle(hash(i) * w, hash(i, 1) * groundTop * 0.7f, 0.6f + hash(i, 2) * 1.1f, Color.White.withAlpha((sky.night - 0.3f) * twinkle))
        }
    }
    val dayLength = (sunset - sunrise).coerceAtLeast(1)
    if (minute in sunrise..sunset) {
        val f = (minute - sunrise) / dayLength.toFloat()
        val x = w * (0.45f + 0.45f * f)
        val y = groundTop * 0.72f - sin(PI.toFloat() * f) * groundTop * 0.5f
        val veil = if (clear) 1f else 0.35f
        glow(x, y, 90f, rgb(0xFFE6A8), veil)
        circle(x, y, 16f, rgb(0xFFEDC2).withAlpha(veil))
    } else if (sky.night > 0.5f) {
        val f = Math.floorMod(minute - sunset, 1440) / (1440 - dayLength).toFloat()
        val x = w * (0.45f + 0.45f * f)
        val y = groundTop * 0.7f - sin(PI.toFloat() * f) * groundTop * 0.48f
        val veil = if (clear) 1f else 0.3f
        glow(x, y, 60f, rgb(0xEDEBFF), veil * 0.8f)
        circle(x, y, 12f, rgb(0xF1EEFF).withAlpha(veil))
    }

    // Soft clouds: piles of faint discs, drifting; a lid of them when it is grey.
    val clouds = when {
        kind == WeatherKind.Clear -> 0
        kind == WeatherKind.MostlyClear -> 2
        kind == WeatherKind.PartlyCloudy -> 4
        else -> 8
    }
    val cloudColor = Color.White.mix(sky.horizon, 0.35f).mix(sky.top, sky.night * 0.6f)
    for (i in 0 until clouds) {
        val span = w + 300f
        val cx = ((hash(i, 6) * span + phase * (3f + hash(i, 5) * 4f)) % span) - 150f
        val cy = groundTop * (0.08f + hash(i, 7) * 0.45f)
        val cw = 150f + hash(i, 10) * 120f
        val ch = 34f + hash(i, 11) * 26f
        val a = if (clouds > 4) 0.3f else 0.24f
        soft(Rect(cx - cw / 2, cy - ch / 2, cw, ch), cloudColor.withAlpha(a), 30f)
        soft(Rect(cx - cw * 0.2f, cy - ch * 0.8f, cw * 0.45f, ch * 0.9f), cloudColor.withAlpha(a * 0.8f), 24f)
    }

    // Hills, the far ones paler as there is more air between, and mist lying on them.
    shape(ridge(w, groundTop - 70f, 50f, groundTop, 11), sky.horizon.mix(sky.top, 0.4f).mix(Deep, 0.25f))
    shape(ridge(w, groundTop - 40f, 34f, groundTop, 29), sky.horizon.mix(Deep, 0.45f))
    val mistiness = if (kind == WeatherKind.Fog) 0.22f else if (kind.wet || kind == WeatherKind.Overcast) 0.12f else 0.07f
    for (i in 0 until 3) {
        val mw = w * (0.6f + hash(i, 30) * 0.5f)
        val mx = ((hash(i, 31) * (w + mw) + phase * (4f + i)) % (w + mw)) - mw
        soft(Rect(mx, groundTop - 74f + i * 14f, mw, 24f), Color.White.mix(sky.horizon, 0.3f).withAlpha(mistiness * 1.6f), 18f)
    }

    // The ground and what the person does on it, in 3D, seen through the hour's air.
    stage.draw(this, groundTop, minute, sunrise, sunset, Activity.at(minute), phase, sky, clear)

    // Weather in front of everything.
    when (kind) {
        WeatherKind.Snow, WeatherKind.SnowShowers -> for (i in 0 until 70) {
            val y = (hash(i, 9) * h + phase * (14f + hash(i, 10) * 12f)) % h
            val x = hash(i, 11) * w + sin(phase * 0.7f + i) * 10f
            circle(x, y, 1.2f + hash(i, 12) * 1.8f, Color.White.withAlpha(0.75f))
        }
        WeatherKind.Fog -> for (i in 0 until 4) {
            val y = groundTop - 60f + i * 22f
            soft(Rect(-40f + sin(phase * 0.2f + i) * 30f, y, w + 80f, 30f), Color.White.withAlpha(0.16f), 24f)
        }
        else -> if (kind.wet) {
            val drops = when (kind) {
                WeatherKind.Drizzle -> 40
                WeatherKind.HeavyRain, WeatherKind.Thunder -> 120
                else -> 80
            }
            val rain = Color.White.mix(sky.horizon, 0.3f).withAlpha(0.35f)
            for (i in 0 until drops) {
                val y = (hash(i, 13) * (h + 40f) + phase * (300f + hash(i, 14) * 90f)) % (h + 40f) - 20f
                val x = hash(i, 15) * (w + 40f) - 20f
                line(Point(x, y), Point(x - 2.5f, y + 14f), rain, 1.1f)
            }
        }
    }
    if (kind == WeatherKind.Thunder && (phase % 7f) < 0.12f) quad(Rect(0f, 0f, w, h), Color.White.withAlpha(0.3f))

    // A shade at the top for the white type, and the bottom flowing into the page's colour.
    quad(Rect(0f, 0f, w, h * 0.5f), linearGradient(90f, Color.Black.withAlpha(0.16f), Color.Black.withAlpha(0f)))
    quad(Rect(0f, h - 30f, w, 31f), linearGradient(90f, sky.base.withAlpha(0f), sky.base))
}

internal fun PaintScope.zed(x: Float, y: Float, s: Float, color: Color) {
    path(Path().moveTo(x, y).lineTo(x + s, y).lineTo(x, y + s).lineTo(x + s, y + s), stroke = color, strokeWidth = 1.6f)
}
