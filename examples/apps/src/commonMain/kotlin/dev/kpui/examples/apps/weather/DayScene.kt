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
 * Drawn in a [canvas] from flat shapes in the apps' calm colours; it moves at [FPS] frames a
 * second while it is shown, and not at all in [still] (screenshots, tests).
 */
class DayScene(
    private val model: WeatherModel,
    private val placeId: String,
    private val still: Boolean = false,
) : View() {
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
        val minute = forecast.minuteOf(model.clockNow())
        val today = forecast.today
        val sunrise = today?.let { forecast.minuteOf(it.sunrise) } ?: (6 * 60)
        val sunset = today?.let { forecast.minuteOf(it.sunset) } ?: (18 * 60)
        drawDay(minute, sunrise, sunset, forecast.now.kind, phase)
    }

    companion object {
        /** How often the scene moves: smooth enough for drifting clouds, cheap on a phone. */
        const val FPS = 24

        /** How tall the ground with the person is, at the scene's bottom. */
        const val STAGE = 150f
    }
}

// -----------------------------------------------------------------------------------------
// Drawing
// -----------------------------------------------------------------------------------------

private val Skin = rgb(0xF0C6A2)
private val Hair = rgb(0x4A3B33)
private val Shirt = rgb(0x2E8B57)
private val Trousers = rgb(0x3E4A5C)
private val Wood = rgb(0xB0835A)
private val Lamp = rgb(0xFFD98A)

/** The sky's colours at the top and at the horizon, and how much it is night (0 to 1). */
private class Sky(val top: Color, val horizon: Color, val night: Float)

private fun skyAt(minute: Int, sunrise: Int, sunset: Int, kind: WeatherKind): Sky {
    val nightTop = rgb(0x141B33); val nightLow = rgb(0x2B3558)
    val dawnTop = rgb(0x3D4E80); val dawnLow = rgb(0xE8936A)
    val dayTop = rgb(0x3F86C8); val dayLow = rgb(0xA9D2F0)
    // An hour around sunrise and sunset glows; the rest is day or night.
    val glow = 45
    fun blend(a: Color, b: Color, t: Float) = a.mix(b, t.coerceIn(0f, 1f))
    var top: Color
    var low: Color
    var night: Float
    when {
        minute < sunrise - glow || minute > sunset + glow -> { top = nightTop; low = nightLow; night = 1f }
        minute < sunrise -> { val t = (minute - (sunrise - glow)) / glow.toFloat(); top = blend(nightTop, dawnTop, t); low = blend(nightLow, dawnLow, t); night = 1f - t * 0.5f }
        minute < sunrise + glow -> { val t = (minute - sunrise) / glow.toFloat(); top = blend(dawnTop, dayTop, t); low = blend(dawnLow, dayLow, t); night = 0.5f - t * 0.5f }
        minute < sunset - glow -> { top = dayTop; low = dayLow; night = 0f }
        minute < sunset -> { val t = (minute - (sunset - glow)) / glow.toFloat(); top = blend(dayTop, dawnTop, t); low = blend(dayLow, dawnLow, t); night = t * 0.5f }
        else -> { val t = (minute - sunset) / glow.toFloat(); top = blend(dawnTop, nightTop, t); low = blend(dawnLow, nightLow, t); night = 0.5f + t * 0.5f }
    }
    // Clouds and rain take the colour out of the sky.
    val grey = when {
        kind == WeatherKind.Overcast || kind == WeatherKind.Fog || kind.wet -> 0.55f
        kind == WeatherKind.PartlyCloudy -> 0.15f
        else -> 0f
    }
    if (grey > 0f) {
        top = top.mix(rgb(0x6F7884).mix(nightTop, night), grey)
        low = low.mix(rgb(0x9AA3AE).mix(nightLow, night), grey)
    }
    return Sky(top, low, night)
}

/** A circle as the scene draws its round things: a quad with full corners. */
private fun PaintScope.circle(x: Float, y: Float, r: Float, color: Color) =
    quad(Rect(x - r, y - r, 2 * r, 2 * r), color, radius = r)

private fun PaintScope.box(x: Float, y: Float, w: Float, h: Float, color: Color, radius: Float = 0f) =
    quad(Rect(x, y, w, h), color, radius = radius)

private fun PaintScope.limb(x1: Float, y1: Float, x2: Float, y2: Float, color: Color, width: Float = 5f) {
    line(Point(x1, y1), Point(x2, y2), color, width)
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

private fun PaintScope.drawDay(minute: Int, sunrise: Int, sunset: Int, kind: WeatherKind, phase: Float) {
    val w = width
    val h = height
    val sky = skyAt(minute, sunrise, sunset, kind)
    quad(Rect(0f, 0f, w, h), linearGradient(90f, sky.top, sky.horizon))

    // Stars and the moon at night, the sun by day, on an arc from sunrise to sunset.
    val clear = kind == WeatherKind.Clear || kind == WeatherKind.MostlyClear || kind == WeatherKind.PartlyCloudy
    if (sky.night > 0.3f && clear) {
        for (i in 0 until 26) {
            val twinkle = 0.5f + 0.5f * sin(phase * (1.3f + hash(i, 3)) + i)
            circle(hash(i) * w, hash(i, 1) * (h - DayScene.STAGE) * 0.9f, 1f + hash(i, 2), Color.White.withAlpha((sky.night - 0.3f) * twinkle))
        }
    }
    val dayLength = (sunset - sunrise).coerceAtLeast(1)
    if (minute in sunrise..sunset) {
        val f = (minute - sunrise) / dayLength.toFloat()
        val sx = w * (0.12f + 0.76f * f)
        val sy = h * 0.55f - sin(PI.toFloat() * f) * h * 0.42f
        val hidden = if (clear) 1f else 0.35f
        circle(sx, sy, 34f, rgb(0xFFE7A0).withAlpha(0.25f * hidden))
        circle(sx, sy, 20f, rgb(0xFFE08A).withAlpha(hidden))
    } else if (sky.night > 0.5f) {
        val nightLength = 1440 - dayLength
        val f = Math.floorMod(minute - sunset, 1440) / nightLength.toFloat()
        val mx = w * (0.12f + 0.76f * f)
        val my = h * 0.5f - sin(PI.toFloat() * f) * h * 0.36f
        circle(mx, my, 15f, rgb(0xF4EBC8).withAlpha(if (clear) 1f else 0.4f))
        // A crescent: the sky's own colour over most of the disc.
        circle(mx + 6f, my - 4f, 13f, sky.top.mix(sky.horizon, (my / h).coerceIn(0f, 1f)))
    }

    // Clouds drift; more and darker the worse the weather.
    val clouds = when {
        kind == WeatherKind.Clear -> 0
        kind == WeatherKind.MostlyClear -> 1
        kind == WeatherKind.PartlyCloudy -> 3
        else -> 5
    }
    val cloudColor = (if (kind.wet || kind == WeatherKind.Overcast) rgb(0xC9CED6) else Color.White).mix(rgb(0x4B556B), sky.night * 0.7f)
    for (i in 0 until clouds) {
        val speed = 6f + hash(i, 5) * 6f
        val span = w + 160f
        val cx = ((hash(i, 6) * span + phase * speed) % span) - 80f
        val cy = 40f + hash(i, 7) * (h - DayScene.STAGE - 60f).coerceAtLeast(40f)
        val s = 0.7f + hash(i, 8) * 0.6f
        cloud(cx, cy, s, cloudColor.withAlpha(0.7f))
    }
    // A shade under the weather's white type, which a cloud or the sun would wash out.
    val textBand = h - DayScene.STAGE
    quad(Rect(0f, 0f, w, textBand), linearGradient(90f, 0f to Color.Black.withAlpha(0.22f), 0.75f to Color.Black.withAlpha(0.12f), 1f to Color.Black.withAlpha(0f)))

    // The ground and what the person does on it.
    when (Activity.at(minute)) {
        Activity.ToWork -> train(phase, sky, forward = true)
        Activity.Home -> train(phase, sky, forward = false)
        Activity.Sport -> park(phase, sky)
        else -> house(Activity.at(minute), phase, sky)
    }

    // Weather in front of everything.
    when (kind) {
        WeatherKind.Snow, WeatherKind.SnowShowers -> for (i in 0 until 50) {
            val y = (hash(i, 9) * h + phase * (18f + hash(i, 10) * 14f)) % h
            val x = (hash(i, 11) * w + sin(phase * 0.8f + i) * 8f)
            circle(x, y, 1.5f + hash(i, 12) * 1.5f, Color.White.withAlpha(0.85f))
        }
        WeatherKind.Fog -> for (i in 0 until 4) {
            val y = h - DayScene.STAGE + i * 32f
            box(-20f + sin(phase * 0.2f + i) * 20f, y, w + 40f, 22f, Color.White.withAlpha(0.08f), 11f)
        }
        else -> if (kind.wet) {
            val drops = if (kind == WeatherKind.Drizzle) 30 else if (kind == WeatherKind.HeavyRain || kind == WeatherKind.Thunder) 90 else 60
            val rain = rgb(0xCFE0F2).withAlpha(0.55f)
            for (i in 0 until drops) {
                val y = (hash(i, 13) * (h + 40f) + phase * (260f + hash(i, 14) * 80f)) % (h + 40f) - 20f
                val x = hash(i, 15) * (w + 40f) - 20f
                line(Point(x, y), Point(x - 3f, y + 11f), rain, 1.4f)
            }
        }
    }
    if (kind == WeatherKind.Thunder && (phase % 7f) < 0.12f) box(0f, 0f, w, h, Color.White.withAlpha(0.35f))
}

private fun PaintScope.cloud(x: Float, y: Float, s: Float, color: Color) {
    circle(x - 18f * s, y + 4f * s, 14f * s, color)
    circle(x, y - 4f * s, 20f * s, color)
    circle(x + 20f * s, y + 3f * s, 15f * s, color)
    box(x - 32f * s, y + 2f * s, 66f * s, 16f * s, color, 8f * s)
}

/** The grass at the bottom, in the light of the hour. */
private fun PaintScope.ground(sky: Sky): Float {
    val top = height - 34f
    val grass = rgb(0x6E9E62).mix(rgb(0x22302A), sky.night * 0.8f)
    box(0f, top, width, 34f, grass)
    return top
}

/** A person standing at [x] on [ground], arms and legs as the pose wants. */
private fun PaintScope.standing(x: Float, ground: Float, armL: Float, armR: Float, legL: Float = 0f, legR: Float = 0f) {
    val hip = ground - 26f
    val shoulder = hip - 22f
    // Legs and arms are angles from straight down, in radians.
    limb(x - 3f, hip, x - 3f + sin(legL) * 24f, hip + cos(legL) * 24f, Trousers, 6f)
    limb(x + 3f, hip, x + 3f + sin(legR) * 24f, hip + cos(legR) * 24f, Trousers, 6f)
    box(x - 8f, shoulder - 2f, 16f, 26f, Shirt, 6f)
    limb(x - 6f, shoulder + 2f, x - 6f + sin(armL) * 20f, shoulder + 2f + cos(armL) * 20f, Skin, 4.5f)
    limb(x + 6f, shoulder + 2f, x + 6f + sin(armR) * 20f, shoulder + 2f + cos(armR) * 20f, Skin, 4.5f)
    head(x, shoulder - 11f)
}

private fun PaintScope.head(x: Float, y: Float) {
    circle(x, y, 9f, Skin)
    box(x - 9f, y - 10f, 18f, 8f, Hair, 5f)
}

/** A person sitting at [x] with the seat at [seat]; [armUp] lifts the forearm (0 to 1). */
private fun PaintScope.sitting(x: Float, seat: Float, armUp: Float) {
    val shoulder = seat - 24f
    limb(x, seat - 3f, x + 18f, seat - 3f, Trousers, 7f)
    limb(x + 18f, seat - 3f, x + 18f, seat + 20f, Trousers, 6f)
    box(x - 7f, shoulder - 2f, 15f, 26f, Shirt, 6f)
    head(x, shoulder - 11f)
    val ex = x + 12f
    val ey = shoulder + 14f
    limb(x + 4f, shoulder + 3f, ex, ey, Skin, 4.5f)
    limb(ex, ey, ex + 12f, ey - 4f - armUp * 14f, Skin, 4.5f)
}

/**
 * A house cut open, as in a picture book: the room of the hour with the person in it, the sky
 * around it. A lamp burns when it is dark.
 */
private fun PaintScope.house(activity: Activity, phase: Float, sky: Sky) {
    val ground = ground(sky)
    val roomW = minOf(260f, width - 40f)
    val roomH = 104f
    val left = (width - roomW) / 2
    val top = ground - roomH
    val wall = if (activity == Activity.Work) rgb(0xD9DEE4) else rgb(0xEFE4D6)
    val dim = sky.night * 0.25f
    // The roof, then the room's back wall and its floor.
    val roof = Path().moveTo(left - 14f, top + 2f).lineTo(width / 2, top - 38f).lineTo(left + roomW + 14f, top + 2f).close()
    path(roof, fill = (if (activity == Activity.Work) rgb(0x7D8794) else rgb(0xB5654A)).mix(Color.Black, dim))
    box(left, top, roomW, roomH, wall.mix(rgb(0x3A3440), sky.night * 0.55f))
    box(left, ground - 8f, roomW, 8f, Wood.mix(Color.Black, dim + 0.1f))
    // A window with the sky in it.
    val winX = left + roomW - 64f
    val winY = top + 16f
    quad(Rect(winX, winY, 44f, 38f), linearGradient(90f, sky.top, sky.horizon), radius = 4f, borderWidth = 3f, borderColor = rgb(0xFFFFFF).mix(Color.Black, dim))
    val lit = sky.night > 0.4f
    if (lit && activity != Activity.Sleep) {
        // Warm light in the room.
        circle(left + 70f, top + 18f, 70f, Lamp.withAlpha(0.18f))
        box(left + 66f, top, 2f, 12f, rgb(0x55505A))
        circle(left + 67f, top + 16f, 7f, Lamp)
    }
    val x = left + 70f
    when (activity) {
        Activity.Sleep -> {
            // A bed, the person under the blanket, and z's rising.
            box(left + 24f, ground - 30f, 120f, 22f, Wood.mix(Color.Black, 0.1f), 4f)
            box(left + 26f, ground - 38f, 28f, 12f, Color.White.mix(Color.Black, dim), 6f)
            head(left + 42f, ground - 42f)
            box(left + 50f, ground - 40f, 92f, 16f, rgb(0x5D7FB8).mix(Color.Black, dim), 8f)
            for (k in 0 until 3) {
                val t = ((phase * 0.5f + k / 3f) % 1f)
                zed(left + 60f + t * 26f + k * 4f, ground - 52f - t * 40f, 5f + t * 4f, Color.White.withAlpha(1f - t))
            }
        }
        Activity.WakeUp -> {
            box(left + 24f, ground - 30f, 120f, 22f, Wood.mix(Color.Black, 0.1f), 4f)
            box(left + 26f, ground - 38f, 28f, 12f, Color.White, 6f)
            box(left + 56f, ground - 40f, 86f, 16f, rgb(0x5D7FB8), 8f)
            // A stretch, arms up and swaying.
            val sway = sin(phase * 2f) * 0.25f
            standing(left + 170f, ground - 8f, PI.toFloat() - 0.35f + sway, PI.toFloat() + 0.35f + sway)
        }
        Activity.Breakfast -> {
            // A table with a cup that goes up to the mouth now and then.
            box(x + 26f, ground - 44f, 70f, 6f, Wood, 2f)
            box(x + 56f, ground - 38f, 6f, 30f, Wood)
            box(x - 12f, ground - 30f, 26f, 4f, Wood)
            box(x - 10f, ground - 26f, 4f, 18f, Wood)
            val sip = ((sin(phase * 1.2f) + 1f) / 2f).let { if (it > 0.75f) (it - 0.75f) * 4f else 0f }
            sitting(x, ground - 30f, sip)
            box(x + 62f, ground - 54f, 12f, 10f, Color.White, 3f)
            box(x + 80f, ground - 50f, 18f, 5f, rgb(0xE0B060), 2f)
            for (k in 0 until 2) {
                val t = (phase * 0.6f + k * 0.5f) % 1f
                circle(x + 68f + sin(t * 6f + k) * 3f, ground - 58f - t * 18f, 2.5f, Color.White.withAlpha(0.6f * (1f - t)))
            }
        }
        Activity.Work -> {
            // A desk with a laptop; the hands type.
            box(x + 20f, ground - 44f, 90f, 6f, rgb(0x8A929C), 2f)
            box(x + 100f, ground - 38f, 5f, 30f, rgb(0x8A929C))
            box(x - 12f, ground - 30f, 26f, 4f, rgb(0x55606C))
            box(x - 10f, ground - 26f, 4f, 18f, rgb(0x55606C))
            val tap = abs(sin(phase * 9f)) * 0.25f
            sitting(x, ground - 30f, tap)
            val screen = Path().moveTo(x + 44f, ground - 44f).lineTo(x + 50f, ground - 68f).lineTo(x + 78f, ground - 68f).lineTo(x + 74f, ground - 44f).close()
            path(screen, fill = rgb(0x39424E))
            box(x + 50f, ground - 64f, 24f, 14f, rgb(0x7FC5A0).withAlpha(0.8f), 2f)
            // A plant, as offices have.
            box(left + roomW - 34f, ground - 26f, 16f, 18f, rgb(0xB5654A), 3f)
            circle(left + roomW - 26f, ground - 34f, 11f, rgb(0x4F8F5A))
        }
        else -> {
            // An armchair, a book, the page turning now and then.
            box(x - 22f, ground - 46f, 14f, 38f, rgb(0x8E6B9E), 6f)
            box(x - 22f, ground - 30f, 56f, 22f, rgb(0x8E6B9E), 6f)
            sitting(x, ground - 30f, 0.6f)
            val turn = ((phase * 0.25f) % 1f).let { if (it > 0.9f) (it - 0.9f) * 10f else 0f }
            box(x + 22f, ground - 54f, 12f, 16f, rgb(0xC84F45), 2f)
            box(x + 34f - turn * 12f, ground - 54f, 12f, 16f, Color.White, 2f)
            // A cat asleep at the foot of the chair.
            circle(x + 58f, ground - 16f, 8f, rgb(0xD7A46A))
            circle(x + 66f, ground - 20f, 5f, rgb(0xD7A46A))
        }
    }
}

private fun PaintScope.zed(x: Float, y: Float, s: Float, color: Color) {
    val z = Path().moveTo(x, y).lineTo(x + s, y).lineTo(x, y + s).lineTo(x + s, y + s)
    path(z, stroke = color, strokeWidth = 1.6f)
}

/** The train between home and work, the person at a window; it rolls through the scene. */
private fun PaintScope.train(phase: Float, sky: Sky, forward: Boolean) {
    val ground = ground(sky)
    // A town on the horizon, the rails in front.
    val town = rgb(0x8C97A6).mix(rgb(0x2C3446), sky.night * 0.8f)
    for (i in 0 until 9) {
        val bw = 26f + hash(i, 20) * 22f
        val bh = 30f + hash(i, 21) * 60f
        box(i * width / 9f, ground - bh, bw, bh, town)
        if (sky.night > 0.4f) for (k in 0 until 3) {
            if (hash(i * 3 + k, 22) > 0.5f) box(i * width / 9f + 6f + k * 7f, ground - bh + 8f + hash(i, 23 + k) * (bh - 20f), 4f, 5f, Lamp.withAlpha(0.8f))
        }
    }
    box(0f, ground - 6f, width, 3f, rgb(0x5A5A5A))
    val trainW = 230f
    val span = width + trainW + 60f
    val run = (phase * 70f) % span
    val tx = if (forward) run - trainW - 30f else width + 30f - run
    val body = rgb(0xE9EEF2)
    box(tx, ground - 50f, trainW, 40f, body, 10f)
    box(tx, ground - 22f, trainW, 6f, Shirt)
    for (k in 0 until 5) {
        val wx = tx + 14f + k * 43f
        box(wx, ground - 44f, 32f, 16f, sky.top.mix(rgb(0x2C3446), 0.4f), 4f)
        // The person at the second window, others as shadows.
        if (k == 1) {
            circle(wx + 16f, ground - 36f, 6f, Skin)
            box(wx + 10f, ground - 43f, 12f, 5f, Hair, 3f)
        } else if (hash(k, 30) > 0.5f) {
            circle(wx + 16f, ground - 36f, 6f, rgb(0x4B556B).withAlpha(0.6f))
        }
    }
    for (k in 0 until 4) circle(tx + 30f + k * 56f, ground - 8f, 5f, rgb(0x3A3F47))
}

/** A park with trees, the person running across it. */
private fun PaintScope.park(phase: Float, sky: Sky) {
    val ground = ground(sky)
    for (i in 0 until 4) {
        val tx = width * (0.1f + i * 0.27f)
        val leaf = rgb(0x4F8F5A).mix(rgb(0x1E2E24), sky.night * 0.8f)
        box(tx - 3f, ground - 36f, 6f, 30f, Wood.mix(Color.Black, sky.night * 0.5f))
        circle(tx, ground - 46f, 20f + hash(i, 40) * 6f, leaf)
    }
    val span = width + 60f
    val x = (phase * 45f) % span - 30f
    val stride = sin(phase * 9f) * 0.7f
    standing(x, ground - 2f, stride, -stride, -stride, stride)
}
