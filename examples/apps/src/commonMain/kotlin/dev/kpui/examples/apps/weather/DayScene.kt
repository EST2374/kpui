package dev.kpui.examples.apps.weather

import dev.kpui.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * What the person of the weather's scene does at a time of the day (the maintainer's idea, after
 * Samsung's animated weather): wakes up, has breakfast, takes the train to work, works, takes it
 * home, does some sport, reads, sleeps, and so round again the next day. At the weekend there is
 * no work: a longer night, a late breakfast and a walk in the forest (the maintainer: not to work,
 * since they have the day off; an outing into the woods or to the beach).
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
    Outing("In the woods"),
    ;

    companion object {
        /** The activity at [minute] of the day (0 to 1439), the place's own clock, on a Saturday or Sunday when [weekend]. */
        fun at(minute: Int, weekend: Boolean = false): Activity = if (weekend) weekendAt(minute) else when (minute) {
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

        // Out before noon and home before it gets dark in winter, when the forest has no lamp.
        private fun weekendAt(minute: Int): Activity = when (minute) {
            in 0 until 8 * 60 -> Sleep
            in 8 * 60 until 8 * 60 + 45 -> WakeUp
            in 8 * 60 + 45 until 10 * 60 -> Breakfast
            in 10 * 60 until 16 * 60 -> Outing
            in 16 * 60 until 22 * 60 + 30 -> Read
            else -> Sleep
        }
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

// -----------------------------------------------------------------------------------------
// Drawing
// -----------------------------------------------------------------------------------------

internal val Lamp = rgb(0xFFD58A)
internal val Deep = rgb(0x10163A)

private fun PaintScope.shape(path: Path, color: Color) = path(path, fill = color)

/** A soft glow of radius [r] around ([x], [y]): a wide faint halo and a brighter core. */
internal fun PaintScope.glow(x: Float, y: Float, r: Float, color: Color, strength: Float) {
    soft(Rect(x - r * 0.6f, y - r * 0.6f, r * 1.2f, r * 1.2f), color.withAlpha(strength * 0.22f), r * 0.8f)
    soft(Rect(x - r * 0.25f, y - r * 0.25f, r * 0.5f, r * 0.5f), color.withAlpha(strength * 0.3f), r * 0.4f)
}

/**
 * The sun at ([x], [y]), [veil] of it coming through the clouds: light in layers that thins out
 * into the sky, from a wide warm air over a corona to a disc without a hard rim and a hotter
 * middle. One flat disc looked stuck onto the sky beside the shaded scene below it.
 */
internal fun PaintScope.sun(x: Float, y: Float, veil: Float) {
    glow(x, y, 120f, rgb(0xFFE6A8), veil)
    soft(Rect(x - 30f, y - 30f, 60f, 60f), rgb(0xFFE3A0).withAlpha(0.42f * veil), 18f)
    soft(Rect(x - 15f, y - 15f, 30f, 30f), rgb(0xFFEFC6).withAlpha(veil), 4f)
    soft(Rect(x - 8f, y - 8f, 16f, 16f), rgb(0xFFFBEF).withAlpha(0.85f * veil), 7f)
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

/**
 * The outlines of the scene's hills for a canvas of one size. They are the same in every frame,
 * and a renderer keeps what it worked out for a path it has seen before (its triangles, or a
 * picture of it) only while it is given the same path: one made anew each frame is worked out
 * anew each frame.
 */
internal class Landscape {
    private var width = -1f
    private var groundTop = -1f
    var ridge = Path(); private set
    var hill = Path(); private set
    var bank = Path(); private set

    /** The paths for a canvas [w] wide with the ground's front edge at [top]. */
    fun fit(w: Float, top: Float) {
        if (w == width && top == groundTop) return
        width = w
        groundTop = top
        ridge = ridge(w, top - 70f, 50f, top, 11)
        // The near hill rises from the lake on the left and the right and leaves the water
        // open in the middle; a low bank on the left, so that the water lies between.
        hill = Path().moveTo(w * 0.3f, top)
            .cubicTo(w * 0.5f, top - 6f, w * 0.62f, top - 58f, w * 0.82f, top - 62f)
            .quadTo(w * 0.94f, top - 64f, w, top - 56f)
            .lineTo(w, top).close()
        bank = Path().moveTo(0f, top - 18f).quadTo(w * 0.14f, top - 24f, w * 0.26f, top).lineTo(0f, top).close()
    }
}

/** Whether the day's picture at [minute] ([weekend] as for [Activity.at]) is a house, which looks well without what is around it; a train, a park and a forest do not end at the picture's edge. */
internal fun standsAlone(minute: Int, weekend: Boolean = false): Boolean = when (Activity.at(minute, weekend)) {
    Activity.ToWork, Activity.Home, Activity.Sport, Activity.Outing -> false
    else -> true
}

/** What stands in the day's picture ([drawDay]) and nothing around it, no sky and no lawn: over whatever is there already. */
internal fun PaintScope.drawDayAlone(stage: DayStage, person: ScenePerson, minute: Int, sunrise: Int, sunset: Int, kind: WeatherKind, phase: Float, turn: Float = 0f, weekend: Boolean = false) {
    val clear = kind == WeatherKind.Clear || kind == WeatherKind.MostlyClear || kind == WeatherKind.PartlyCloudy
    val snow = kind == WeatherKind.Snow || kind == WeatherKind.SnowShowers
    stage.draw(this, height - 46f, minute, sunrise, sunset, Activity.at(minute, weekend), person, phase, skyAt(minute, sunrise, sunset, kind), clear, snow, turn, lawn = false)
}

/**
 * One picture of the day at [minute], [phase] seconds into its movements; [stage] and [land] keep
 * what they fill for the next one, [turn] is by how many degrees it is turned, [weekend] on a
 * Saturday or Sunday. The desktop shell's widget draws it too (examples/shell).
 */
internal fun PaintScope.drawDay(stage: DayStage, person: ScenePerson, land: Landscape, minute: Int, sunrise: Int, sunset: Int, kind: WeatherKind, phase: Float, under: Float = 0f, turn: Float = 0f, weekend: Boolean = false) {
    val w = width
    val h = height
    val sky = skyAt(minute, sunrise, sunset, kind)
    val groundTop = h - 46f - under
    land.fit(w, groundTop)
    val snow = kind == WeatherKind.Snow || kind == WeatherKind.SnowShowers
    val grass = if (snow) Snow.mix(rgb(0x8FA3C4), 0.35f) else rgb(0x5E9C77)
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
        sun(x, y, if (clear) 1f else 0.35f)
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
    shape(land.ridge, sky.horizon.mix(sky.top, 0.4f).mix(Deep, 0.25f))
    // A calm lake before the far hills: it mirrors the sky, the horizon's light at its far
    // edge and the zenith's deeper blue nearer, with a few lighter streaks drifting on it.
    val lakeTop = groundTop - 28f
    quad(Rect(0f, lakeTop, w, 28f), linearGradient(90f, sky.horizon.mix(Color.White, 0.18f), sky.top.mix(sky.horizon, 0.45f)))
    for (i in 0 until 6) {
        val y = lakeTop + 3f + hash(i, 60) * 20f
        val sw = 30f + hash(i, 61) * 90f
        val sx = ((hash(i, 62) * (w + sw) + phase * (1.5f + hash(i, 63))) % (w + sw)) - sw
        soft(Rect(sx, y, sw, 1.6f), Color.White.withAlpha(0.22f * (1f - sky.night * 0.6f)), 1.5f)
    }
    // The near hill green under the air of the hour, as in Samsung's landscapes, and the low
    // bank on the left.
    shape(land.hill, grass.mix(sky.horizon, 0.4f).mix(Deep, 0.15f + sky.night * 0.5f))
    shape(land.bank, grass.mix(sky.horizon, 0.5f).mix(Deep, 0.2f + sky.night * 0.5f))
    // The meadow in front, under what the page lays over the scene: it goes on behind the
    // hours as in Samsung's landscapes, a little darker towards the front.
    // As light as the stage's lawn: duller under clouds, as the sun's light is veiled there.
    val meadow = (if (snow) rgb(0xD3DDED) else rgb(0x8ED9B6)).mix(sky.horizon, if (clear) 0.2f else 0.45f).mix(Deep, (if (clear) 0.05f else 0.2f) + sky.night * 0.55f)
    if (under > 0f) {
        quad(Rect(0f, groundTop, w, h - groundTop), linearGradient(90f, meadow, meadow.mix(Deep, if (snow) 0.5f else 0.3f)))
    }
    val mistiness = if (kind == WeatherKind.Fog) 0.22f else if (kind.wet || kind == WeatherKind.Overcast) 0.12f else 0.07f
    for (i in 0 until 3) {
        val mw = w * (0.6f + hash(i, 30) * 0.5f)
        val mx = ((hash(i, 31) * (w + mw) + phase * (4f + i)) % (w + mw)) - mw
        soft(Rect(mx, groundTop - 74f + i * 14f, mw, 24f), Color.White.mix(sky.horizon, 0.3f).withAlpha(mistiness * 1.6f), 18f)
    }

    // The ground and what the person does on it, in 3D, seen through the hour's air.
    stage.draw(this, groundTop, minute, sunrise, sunset, Activity.at(minute, weekend), person, phase, sky, clear, snow, turn)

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
        else -> if (kind.wet) fallingRain(kind, phase, sky, h - under)
    }
    if (kind == WeatherKind.Thunder && (phase % 7f) < 0.12f) quad(Rect(0f, 0f, w, h), Color.White.withAlpha(0.3f))

    // A shade at the top for the white type, and the bottom flowing into the page's colour.
    quad(Rect(0f, 0f, w, h * 0.5f), linearGradient(90f, Color.Black.withAlpha(0.16f), Color.Black.withAlpha(0f)))
    // With something laid over the ground's front, it flows into the page from just below
    // what stands on it.
    // Where the lawn of the stage ends and the meadow goes on, softly.
    if (under > 0f) quad(Rect(0f, h - under - 38f, w, 54f), linearGradient(90f, 0f to meadow.withAlpha(0f), 0.45f to meadow, 0.75f to meadow, 1f to meadow.withAlpha(0f)))
    val fade = if (under > 0f) groundTop + 34f + under * 0.45f else h - 30f
    quad(Rect(0f, fade, w, h - fade + 1f), linearGradient(90f, sky.base.withAlpha(0f), sky.base))

    // When it rains, drops land on the glass the scene is seen through, as on a window.
    if (kind.wet && kind != WeatherKind.Snow && kind != WeatherKind.SnowShowers) dropsOnGlass(kind, phase, sky, h - under)
}

/** How far down and across the scene the page's large type stands, as parts of its height and width. */
private const val TYPE_BELOW = 0.5f
private const val TYPE_ACROSS = 0.62f

/**
 * Rain falling through the scene: streaks at many depths, the near ones faster, longer,
 * brighter and wider than the far ones, each blurred by its own motion (a faint long tail and a
 * brighter head), all slanted by a wind that comes in gusts.
 */
private fun PaintScope.fallingRain(kind: WeatherKind, phase: Float, sky: Sky, floor: Float = height) {
    val w = width
    // It falls to the ground and no further: what the page lays over the scene's foot, the
    // card of the hours, is not rained through.
    val h = floor
    val heavy = kind == WeatherKind.HeavyRain || kind == WeatherKind.Thunder
    val count = when (kind) {
        WeatherKind.Drizzle -> 50
        WeatherKind.Showers -> 100
        else -> if (heavy) 190 else 110
    }
    // Sideways per unit down: a steady wind and its gusts.
    val wind = (if (heavy) 0.26f else 0.14f) + sin(phase * 0.37f) * 0.06f + sin(phase * 1.3f) * 0.025f
    val rain = Color.White.mix(sky.horizon, 0.25f)
    val span = h + 60f
    for (i in 0 until count) {
        val near = hash(i, 16)
        val speed = (if (kind == WeatherKind.Drizzle) 200f else 360f) + near * 520f + hash(i, 14) * 80f
        val length = (if (kind == WeatherKind.Drizzle) 5f else 9f) + near * (if (heavy) 30f else 22f) + hash(i, 17) * 6f
        val width = 0.6f + near * 1.1f
        val y = (hash(i, 13) * span + phase * speed) % span - 30f
        val x = ((hash(i, 15) * (w + 120f) + y * wind) % (w + 120f)) - 60f
        // Fainter where the place's name and the temperature stand, at the top left: the thin
        // figures are to be read through the rain, not the rain through them.
        val alpha = (0.1f + near * 0.32f) * (if (y < height * TYPE_BELOW && x < w * TYPE_ACROSS) 0.4f else 1f)
        val tailX = x - length * wind
        val tailY = y - length
        line(tailX, tailY, x, y, rain.withAlpha(alpha * 0.45f), width)
        line(x - length * 0.4f * wind, y - length * 0.4f, x, y, rain.withAlpha(alpha), width)
    }
}

/**
 * Raindrops on the glass in front of the scene: small ones that land, sit and dry, and larger
 * ones that sit a while, then run down, faster and faster, wandering a little and leaving a wet
 * trail with a few droplets in it. Each is a small lens: the light of the sky through it, a
 * darker rim below, a bright spot where the light comes in and a glint where it gathers. Every
 * drop lives through cycles of its own, each in another place, so the glass never empties.
 */
internal fun PaintScope.dropsOnGlass(kind: WeatherKind, phase: Float, sky: Sky, floor: Float = height) {
    val w = width
    // The glass ends where the page's own card begins.
    val h = floor
    val count = when (kind) {
        WeatherKind.Drizzle -> 14
        WeatherKind.HeavyRain, WeatherKind.Thunder -> 34
        else -> 24
    }
    val water = Color.White.mix(sky.horizon, 0.45f)
    val rim = Deep.mix(sky.top, 0.3f)
    // Each drop's place now, its size, since when it runs (-1 if it sits) and whether it is
    // still there: a running drop takes in the sitting ones it passes, and grows by them.
    val x0 = FloatArray(count); val y0 = FloatArray(count); val r = FloatArray(count)
    val run = FloatArray(count); val age = FloatArray(count); val life = FloatArray(count)
    val seeds = IntArray(count); val gone = BooleanArray(count)
    for (i in 0 until count) {
        val length = 5f + hash(i, 40) * 7f
        val t = phase + hash(i, 41) * length
        val cycle = (t / length).toInt()
        val seed = i * 131 + cycle * 7
        seeds[i] = seed
        age[i] = t - cycle * length
        life[i] = length
        x0[i] = hash(seed, 42) * w
        y0[i] = hash(seed, 43) * h * 0.75f
        r[i] = 1.8f + hash(seed, 44) * hash(seed, 46) * 9f
        val rest = length * (0.25f + hash(seed, 45) * 0.35f)
        run[i] = if (r[i] > 4.2f && age[i] > rest) age[i] - rest else -1f
    }
    for (i in 0 until count) {
        val s = run[i]
        if (s < 0f) continue
        val travelled = slide(s)
        for (j in 0 until count) {
            if (j == i || run[j] >= 0f || gone[j]) continue
            val down = y0[j] - y0[i]
            if (down <= 0f || down > travelled) continue
            // When the runner came by there, and whether the other had landed by then.
            val at = (-24f + kotlin.math.sqrt(576f + 960f * down)) / 480f
            if (age[j] < s - at) continue
            if (abs(x0[i] + wander(at, i, r[i]) - x0[j]) > (r[i] + r[j]) * 0.8f) continue
            gone[j] = true
            r[i] = kotlin.math.sqrt(r[i] * r[i] + r[j] * r[j])
        }
    }
    for (i in 0 until count) {
        if (gone[i]) continue
        val seed = seeds[i]
        val radius = r[i]
        // Landing: the drop swells in a fifth of a second; small ones dry up at the end.
        val landed = min(1f, age[i] / 0.2f)
        val runs = radius > 4.2f
        val fade = if (runs) 1f else min(1f, (life[i] - age[i]) / 1.2f).coerceAtLeast(0f)
        var x = x0[i]
        var y = y0[i]
        var stretch = 1f
        val s = run[i]
        if (s >= 0f) {
            y = y0[i] + slide(s)
            x = x0[i] + wander(s, i, radius)
            stretch = 1f + min(0.4f, s * 1.2f)
            if (y - radius > h) continue
            // The trail: a wet streak along the way it came, narrower than the drop and
            // fading upwards, and here and there a droplet it left behind.
            val trail = radius * 0.32f
            val steps = min(90, ((y - y0[i]) / (trail * 0.6f)).toInt())
            for (k in 0 until steps) {
                val f = k / steps.toFloat()
                // The places along the way, evenly by distance: the slide is a square in time.
                val back = s * kotlin.math.sqrt(f)
                circle(x0[i] + wander(back, i, radius), y0[i] + slide(back), trail, water.withAlpha(0.07f * f))
            }
            for (k in 0 until 3) {
                val back = s * hash(seed, 50 + k) * 0.8f
                if (slide(s) - slide(back) < radius * 2.5f) continue
                lens(x0[i] + wander(back, i, radius), y0[i] + slide(back), radius * (0.2f + hash(seed, 53 + k) * 0.12f), 1f, 0.85f, water, rim)
            }
        }
        lens(x, y, radius * landed, stretch, fade, water, rim)
    }
}

// How far a drop has run [s] seconds after it set off, faster and faster, and how far it
// wandered sideways by then.
private fun slide(s: Float): Float = 24f * s + 240f * s * s

private fun wander(s: Float, i: Int, r: Float): Float = sin(s * 2.3f + i) * r * 0.7f - sin(i.toFloat()) * r * 0.7f

/** One drop on the glass at ([x], [y]) of radius [r], drawn [stretch] times as tall, at [alpha]. */
private fun PaintScope.lens(x: Float, y: Float, r: Float, stretch: Float, alpha: Float, water: Color, rim: Color) {
    if (r < 0.3f || alpha <= 0f) return
    val tall = r * stretch
    // Not quite in focus: the glass is nearer than the scene behind it.
    soft(Rect(x - r, y - tall, 2 * r, 2 * tall), water.withAlpha(0.1f * alpha), r * 0.5f)
    // The darker rim, mostly below, where the drop bends the dark of the ground up into it.
    quad(Rect(x - r, y - tall + r * 0.18f, 2 * r, 2 * tall), rim.withAlpha(0.22f * alpha), radius = r)
    // The body: the sky's light through the water.
    quad(Rect(x - r * 0.9f, y - tall * 0.9f, r * 1.8f, tall * 1.8f), linearGradient(90f, water.withAlpha(0.1f * alpha), water.withAlpha(0.34f * alpha)), radius = r * 0.9f)
    // Where the light comes in, top left, and the glint where it gathers, bottom right.
    circle(x - r * 0.32f, y - tall * 0.38f, r * 0.26f, Color.White.withAlpha(0.75f * alpha))
    circle(x + r * 0.28f, y + tall * 0.42f, r * 0.16f, Color.White.withAlpha(0.35f * alpha))
}

internal fun PaintScope.zed(x: Float, y: Float, s: Float, color: Color) {
    path(Path().moveTo(x, y).lineTo(x + s, y).lineTo(x, y + s).lineTo(x + s, y + s), stroke = color, strokeWidth = 1.6f)
}
