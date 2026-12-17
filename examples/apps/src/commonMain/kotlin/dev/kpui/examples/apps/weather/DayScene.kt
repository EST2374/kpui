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
        drawDay(forecast.minuteOf(at), sunrise, sunset, forecast.now.kind, phase)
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

private val Skin = rgb(0xEBC3A6)
private val Hair = rgb(0x2F2A3A)
private val Coat = rgb(0x3F48B4)
private val Trousers = rgb(0x2C3150)
private val Wood = rgb(0x9C7A62)
private val Lamp = rgb(0xFFD58A)
private val Deep = rgb(0x10163A)

// The air of the hour, which everything on the ground is seen through: set while the ground is
// drawn, so that the drawing below need not pass it to every shape. Painting is single-threaded.
private var air: Sky? = null

/** This colour seen through [air]: a little of the sky's haze, darker at night. */
private fun Color.hazed(): Color {
    val sky = air ?: return this
    return mix(sky.horizon, 0.22f).mix(Deep, sky.night * 0.5f)
}

private fun PaintScope.circle(x: Float, y: Float, r: Float, color: Color) =
    quad(Rect(x - r, y - r, 2 * r, 2 * r), color.hazed(), radius = r)

private fun PaintScope.box(x: Float, y: Float, w: Float, h: Float, color: Color, radius: Float = 0f) =
    quad(Rect(x, y, w, h), color.hazed(), radius = radius)

private fun PaintScope.shape(path: Path, color: Color) = path(path, fill = color.hazed())

/** A light that shines through the haze: drawn as it is. */
private fun PaintScope.bright(x: Float, y: Float, w: Float, h: Float, color: Color, radius: Float = 0f) =
    quad(Rect(x, y, w, h), color, radius = radius)

/** A soft glow of radius [r] around ([x], [y]): a wide faint halo and a brighter core. */
private fun PaintScope.glow(x: Float, y: Float, r: Float, color: Color, strength: Float) {
    soft(Rect(x - r * 0.6f, y - r * 0.6f, r * 1.2f, r * 1.2f), color.withAlpha(strength * 0.22f), r * 0.8f)
    soft(Rect(x - r * 0.25f, y - r * 0.25f, r * 0.5f, r * 0.5f), color.withAlpha(strength * 0.3f), r * 0.4f)
}

private fun PaintScope.limb(x1: Float, y1: Float, x2: Float, y2: Float, color: Color, width: Float = 4f) {
    line(Point(x1, y1), Point(x2, y2), color.hazed(), width)
    // Round ends, which a line alone does not have.
    circle(x1, y1, width / 2, color)
    circle(x2, y2, width / 2, color)
}

// A number between 0 and 1 for [i], the same each frame: where a star or a drop is.
private fun hash(i: Int, salt: Int = 0): Float {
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

private fun PaintScope.drawDay(minute: Int, sunrise: Int, sunset: Int, kind: WeatherKind, phase: Float) {
    val w = width
    val h = height
    val sky = skyAt(minute, sunrise, sunset, kind)
    val groundTop = h - 46f
    air = null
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

    // The ground and what the person does on it, all seen through the hour's air.
    air = sky
    val activity = Activity.at(minute)
    when (activity) {
        Activity.ToWork -> train(groundTop, phase, sky, forward = true)
        Activity.Home -> train(groundTop, phase, sky, forward = false)
        Activity.Sport -> park(groundTop, phase, sky)
        else -> house(groundTop, activity, phase, sky)
    }
    air = null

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

/** The ground at [top]: a soft slope with grass that moves in the wind. */
private fun PaintScope.ground(top: Float, phase: Float, sky: Sky) {
    val green = rgb(0x4E7E68)
    val slope = Path().moveTo(0f, height).lineTo(0f, top + 4f)
        .quadTo(width * 0.4f, top - 8f, width, top + 2f).lineTo(width, height).close()
    shape(slope, green)
    for (i in 0 until 50) {
        val gx = hash(i, 40) * width
        val gy = top + 2f + hash(i, 43) * 6f
        val sway = sin(phase * 1.5f + i) * 2f
        val tip = Point(gx + sway + (hash(i, 41) - 0.5f) * 6f, gy - 5f - hash(i, 42) * 8f)
        line(Point(gx, gy), tip, green.mix(Color.White, 0.15f).hazed().withAlpha(0.8f), 1.2f)
    }
}

/** A slender person standing at [x] on [ground] in a long coat; arms and legs as the pose wants. */
private fun PaintScope.standing(x: Float, ground: Float, armL: Float, armR: Float, legL: Float = 0f, legR: Float = 0f) {
    val hip = ground - 32f
    val shoulder = hip - 30f
    // Legs and arms are angles from straight down, in radians.
    limb(x - 2.5f, hip, x - 2.5f + sin(legL) * 30f, hip + cos(legL) * 30f, Trousers, 4f)
    limb(x + 2.5f, hip, x + 2.5f + sin(legR) * 30f, hip + cos(legR) * 30f, Trousers, 4f)
    shape(Path().moveTo(x - 6f, shoulder).lineTo(x + 6f, shoulder).lineTo(x + 9f, hip + 6f).lineTo(x - 9f, hip + 6f).close(), Coat)
    limb(x - 5f, shoulder + 2f, x - 5f + sin(armL) * 24f, shoulder + 2f + cos(armL) * 24f, Coat, 3.5f)
    limb(x + 5f, shoulder + 2f, x + 5f + sin(armR) * 24f, shoulder + 2f + cos(armR) * 24f, Coat, 3.5f)
    head(x, shoulder - 8f)
}

private fun PaintScope.head(x: Float, y: Float) {
    box(x - 6f, y - 7f, 12f, 15f, Hair, 6f)
    circle(x + 1f, y, 5.5f, Skin)
}

/** A person sitting at [x] with the seat at [seat]; [armUp] lifts the forearm (0 to 1). */
private fun PaintScope.sitting(x: Float, seat: Float, armUp: Float) {
    val shoulder = seat - 30f
    limb(x, seat - 3f, x + 20f, seat - 3f, Trousers, 5f)
    limb(x + 20f, seat - 3f, x + 20f, seat + 24f, Trousers, 4f)
    shape(Path().moveTo(x - 5f, shoulder).lineTo(x + 6f, shoulder).lineTo(x + 8f, seat).lineTo(x - 8f, seat).close(), Coat)
    head(x, shoulder - 8f)
    val ex = x + 12f
    val ey = shoulder + 16f
    limb(x + 3f, shoulder + 3f, ex, ey, Coat, 3.5f)
    limb(ex, ey, ex + 12f, ey - 4f - armUp * 16f, Coat, 3.5f)
}

/**
 * A house cut open, as in a picture book: the room of the hour with the person in it, the sky
 * around it. A lamp burns when it is dark.
 */
private fun PaintScope.house(ground: Float, activity: Activity, phase: Float, sky: Sky) {
    ground(ground, phase, sky)
    val roomW = minOf(260f, width - 40f)
    val roomH = 112f
    val left = (width - roomW) / 2
    val top = ground - roomH
    val wall = if (activity == Activity.Work) rgb(0xCDD3E0) else rgb(0xE6DCD6)
    // The roof, then the room's back wall and its floor.
    val roof = Path().moveTo(left - 14f, top + 2f).lineTo(width / 2, top - 38f).lineTo(left + roomW + 14f, top + 2f).close()
    shape(roof, if (activity == Activity.Work) rgb(0x5E6684) else rgb(0x8E5A5A))
    box(left, top, roomW, roomH, wall.mix(rgb(0x2A2E4A), sky.night * 0.45f))
    box(left, ground - 8f, roomW, 8f, Wood)
    // A window with the sky in it.
    val winX = left + roomW - 64f
    val winY = top + 16f
    quad(Rect(winX, winY, 44f, 38f), linearGradient(90f, sky.top, sky.horizon), radius = 4f, borderWidth = 3f, borderColor = Color.White.hazed())
    if (sky.night > 0.4f && activity != Activity.Sleep) {
        // Warm light in the room.
        glow(left + 70f, top + 20f, 80f, Lamp, 0.7f)
        box(left + 69f, top, 2f, 12f, rgb(0x3A3A4A))
        bright(left + 63f, top + 12f, 14f, 10f, Lamp, 5f)
    }
    val x = left + 70f
    when (activity) {
        Activity.Sleep -> {
            // A bed, the person under the blanket, and z's rising.
            box(left + 24f, ground - 30f, 120f, 22f, Wood, 4f)
            box(left + 26f, ground - 38f, 28f, 12f, Color.White, 6f)
            head(left + 40f, ground - 42f)
            box(left + 50f, ground - 40f, 92f, 16f, rgb(0x5468B0), 8f)
            for (k in 0 until 3) {
                val t = ((phase * 0.5f + k / 3f) % 1f)
                zed(left + 60f + t * 26f + k * 4f, ground - 52f - t * 40f, 5f + t * 4f, Color.White.withAlpha(1f - t))
            }
        }
        Activity.WakeUp -> {
            box(left + 24f, ground - 30f, 120f, 22f, Wood, 4f)
            box(left + 26f, ground - 38f, 28f, 12f, Color.White, 6f)
            box(left + 56f, ground - 40f, 86f, 16f, rgb(0x5468B0), 8f)
            // A stretch, arms up and swaying.
            val sway = sin(phase * 2f) * 0.25f
            standing(left + 176f, ground - 8f, PI.toFloat() - 0.35f + sway, PI.toFloat() + 0.35f + sway)
        }
        Activity.Breakfast -> {
            // A table with a cup that goes up to the mouth now and then.
            box(x + 26f, ground - 46f, 70f, 5f, Wood, 2f)
            box(x + 58f, ground - 41f, 5f, 33f, Wood)
            box(x - 12f, ground - 30f, 26f, 4f, Wood)
            box(x - 10f, ground - 26f, 3f, 18f, Wood)
            val sip = ((sin(phase * 1.2f) + 1f) / 2f).let { if (it > 0.75f) (it - 0.75f) * 4f else 0f }
            sitting(x, ground - 30f, sip)
            box(x + 64f, ground - 56f, 10f, 10f, Color.White, 3f)
            box(x + 80f, ground - 50f, 16f, 4f, rgb(0xD9AE6A), 2f)
            for (k in 0 until 2) {
                val t = (phase * 0.6f + k * 0.5f) % 1f
                circle(x + 69f + sin(t * 6f + k) * 3f, ground - 60f - t * 18f, 2.5f, Color.White.withAlpha(0.5f * (1f - t)))
            }
        }
        Activity.Work -> {
            // A desk with a laptop that lights the face; the hands type.
            box(x + 20f, ground - 46f, 90f, 5f, rgb(0x707A94), 2f)
            box(x + 100f, ground - 41f, 4f, 33f, rgb(0x707A94))
            box(x - 12f, ground - 30f, 26f, 4f, rgb(0x4A5270))
            box(x - 10f, ground - 26f, 3f, 18f, rgb(0x4A5270))
            val tap = abs(sin(phase * 9f)) * 0.25f
            sitting(x, ground - 30f, tap)
            shape(Path().moveTo(x + 44f, ground - 46f).lineTo(x + 50f, ground - 70f).lineTo(x + 76f, ground - 70f).lineTo(x + 72f, ground - 46f).close(), rgb(0x2E3450))
            glow(x + 60f, ground - 58f, 26f, rgb(0xBFE0FF), 0.6f)
            bright(x + 50f, ground - 66f, 22f, 14f, rgb(0xA8D8F0).withAlpha(0.9f), 2f)
            // A plant, as offices have.
            box(left + roomW - 34f, ground - 26f, 16f, 18f, rgb(0x9A6458), 3f)
            circle(left + roomW - 26f, ground - 34f, 11f, rgb(0x4E7E68))
        }
        else -> {
            // An armchair, a book, the page turning now and then, a cat asleep.
            box(x - 22f, ground - 50f, 14f, 42f, rgb(0x7A6492), 6f)
            box(x - 22f, ground - 30f, 56f, 22f, rgb(0x7A6492), 6f)
            sitting(x, ground - 30f, 0.6f)
            val turn = ((phase * 0.25f) % 1f).let { if (it > 0.9f) (it - 0.9f) * 10f else 0f }
            box(x + 22f, ground - 58f, 11f, 15f, rgb(0xB0524A), 2f)
            box(x + 33f - turn * 11f, ground - 58f, 11f, 15f, Color.White, 2f)
            circle(x + 58f, ground - 15f, 8f, rgb(0xC9986A))
            circle(x + 66f, ground - 19f, 5f, rgb(0xC9986A))
        }
    }
}

private fun PaintScope.zed(x: Float, y: Float, s: Float, color: Color) {
    path(Path().moveTo(x, y).lineTo(x + s, y).lineTo(x, y + s).lineTo(x + s, y + s), stroke = color, strokeWidth = 1.6f)
}

/** The train between home and work, the person at a window; it rolls past a town. */
private fun PaintScope.train(ground: Float, phase: Float, sky: Sky, forward: Boolean) {
    // The town behind, its windows lit in the dark.
    val town = sky.horizon.mix(Deep, 0.5f)
    for (i in 0 until 9) {
        val bw = 26f + hash(i, 20) * 22f
        val bh = 30f + hash(i, 21) * 60f
        box(i * width / 9f, ground - bh, bw, bh, town)
        if (sky.night > 0.4f) for (k in 0 until 3) {
            if (hash(i * 3 + k, 22) > 0.5f) bright(i * width / 9f + 6f + k * 7f, ground - bh + 8f + hash(i, 23 + k) * (bh - 20f), 4f, 5f, Lamp.withAlpha(0.8f))
        }
    }
    ground(ground, phase, sky)
    box(0f, ground - 6f, width, 3f, rgb(0x3A3E52))
    val trainW = 230f
    val span = width + trainW + 60f
    val run = (phase * 70f) % span
    val tx = if (forward) run - trainW - 30f else width + 30f - run
    box(tx, ground - 50f, trainW, 40f, rgb(0xDDE2EC), 10f)
    box(tx, ground - 22f, trainW, 5f, Coat)
    val lit = sky.night > 0.3f
    for (k in 0 until 5) {
        val wx = tx + 14f + k * 43f
        if (lit) bright(wx, ground - 44f, 32f, 16f, Lamp.withAlpha(0.85f), 4f)
        else box(wx, ground - 44f, 32f, 16f, sky.top.mix(Deep, 0.4f), 4f)
        // The person at the second window, others as shadows.
        if (k == 1) {
            box(wx + 10f, ground - 43f, 12f, 13f, Hair, 5f)
            circle(wx + 17f, ground - 36f, 5f, Skin)
        } else if (hash(k, 30) > 0.5f) {
            circle(wx + 16f, ground - 36f, 6f, Deep.withAlpha(0.45f))
        }
    }
    for (k in 0 until 4) circle(tx + 30f + k * 56f, ground - 8f, 5f, rgb(0x2A2E40))
}

/** A park with trees and a lamp post, the person running across it. */
private fun PaintScope.park(ground: Float, phase: Float, sky: Sky) {
    ground(ground, phase, sky)
    for (i in 0 until 4) {
        val tx = width * (0.1f + i * 0.27f)
        box(tx - 2.5f, ground - 40f, 5f, 36f, Wood.mix(Deep, 0.3f))
        val r = 20f + hash(i, 40) * 6f
        circle(tx, ground - 50f, r, rgb(0x3F6E5C))
        circle(tx - r * 0.4f, ground - 56f, r * 0.6f, rgb(0x4E7E68))
    }
    if (sky.night > 0.3f) {
        val lx = width * 0.5f
        box(lx - 1.5f, ground - 86f, 3f, 82f, rgb(0x2A2E40))
        glow(lx, ground - 88f, 60f, Lamp, 0.7f)
        bright(lx - 4f, ground - 92f, 8f, 6f, Lamp, 2f)
    }
    val span = width + 60f
    val x = (phase * 45f) % span - 30f
    val stride = sin(phase * 9f) * 0.7f
    standing(x, ground - 2f, stride, -stride, -stride, stride)
}
