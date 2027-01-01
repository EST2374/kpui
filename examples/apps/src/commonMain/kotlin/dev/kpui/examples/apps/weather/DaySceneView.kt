package dev.kpui.examples.apps.weather

import dev.kpui.*

/**
 * The weather's animated background: the sky of the place's hour (night, dawn, day, dusk) with
 * its sun or moon and stars, the weather in it (clouds, rain, snow, fog, a flash of lightning),
 * and down on the ground a [ScenePerson] at an [Activity], whose day follows the place's clock.
 *
 * The look follows Samsung's weather, which the maintainer named: soft layers in the sky's own
 * colours, glowing lights, mist and hills, everything on the ground tinted by the hour's air,
 * and the bottom flowing into [Sky.base], the colour of the page below. It moves at [FPS] frames
 * a second while it is in sight, and not at all in [still] (screenshots, tests): scrolled away,
 * behind another app or with the screen off it asks for no frame and costs nothing.
 */
class DayScene(
    private val model: WeatherModel,
    private val placeId: String,
    private val still: Boolean = false,
    under: Float = 0f,
) : View() {
    /** How far up from its bottom the ground lies: room for what the page lays over it. */
    var under: Float by state(under)

    /** The moment shown; the weather's view moves it on by the minute. */
    var at: Long by state(0L)

    // The 3D ground, which keeps what it fills each frame, and the outlines of the hills.
    private val stage = DayStage()
    private val land = Landscape()

    // Seconds of animation, counted while the scene is painted: the canvas reads the frames'
    // time and asks for the next one itself, so nothing ticks while nobody sees it. A still
    // scene stops where the train and the runner are in sight.
    private var phase = if (still) 4f else 0f
    private var paintedNanos = 0L

    override fun render(): Element = canvas({ absolute(); left(0.px); top(0.px); right(0.px); bottom(0.px) }) {
        if (!still) {
            // What a frame adds is bounded: after a pause the scene goes on where it was.
            val now = frameTimeNanos
            if (paintedNanos != 0L) phase += ((now - paintedNanos) / 1e9f).coerceIn(0f, MAX_STEP)
            paintedNanos = now
            nextFrame(1000L / FPS)
        }
        if (!inSight) return@canvas
        val forecast = model.forecasts[placeId] ?: return@canvas
        val today = forecast.today
        val sunrise = today?.let { forecast.minuteOf(it.sunrise) } ?: (6 * 60)
        val sunset = today?.let { forecast.minuteOf(it.sunset) } ?: (18 * 60)
        drawDay(stage, model.personAt(placeId), land, forecast.minuteOf(at), sunrise, sunset, model.sceneEffect.kind ?: forecast.now.kind, phase, under, weekend = forecast.weekendAt(at))
    }

    companion object {
        /** How often the scene moves: smooth enough for drifting clouds, cheap on a phone. */
        const val FPS = 24

        // The most a frame moves the scene on, in seconds: three frames' worth.
        private const val MAX_STEP = 3f / FPS
    }
}

/** The sky of this forecast's place at [millis], in [kind] of weather (its own now). */
fun Forecast.skyAt(millis: Long, kind: WeatherKind = now.kind): Sky {
    val day = today
    return skyAt(
        minuteOf(millis),
        day?.let { minuteOf(it.sunrise) } ?: (6 * 60),
        day?.let { minuteOf(it.sunset) } ?: (18 * 60),
        kind,
    )
}
