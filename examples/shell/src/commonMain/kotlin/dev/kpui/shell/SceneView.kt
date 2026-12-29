package dev.kpui.shell

import dev.kpui.*
import dev.kpui.examples.apps.weather.*

/**
 * The scene of kpui's weather app on the desktop: the sky of the hour with the weather in it, and
 * below it, in 3D, somebody at what one does at this time of the day. It moves only while
 * [ShellModel.sceneMoves] says so and asks for no frame else, but follows the clock and the weather.
 * Without a background behind the widgets the house stands alone on the wallpaper.
 * Dragged with the mouse it turns, and stays so; two clicks turn it back.
 */
internal class SceneView(private val model: ShellModel, private val screen: String) : View() {
    private val stage = DayStage()
    private val land = Landscape()

    /** Seconds of movement so far, and when the last picture of it was drawn; -1 while it stands still. */
    private var phase = 4f
    private var drawnNanos = -1L

    /** By how many degrees it is turned, and was when the drag began. */
    private var turn by state(0f)
    private var turnBefore = 0f

    override fun render(): Element = div {
        val moves = model.sceneMoves(screen)
        val minute = model.clock.hour * 60 + model.clock.minute
        val weekend = model.clock.weekday >= 5
        val alone = model.widgetGround == WidgetGround.None && standsAlone(minute, weekend)
        absolute(); inset(0.px)
        if (!alone) { overflowHidden(); drop(20f) }
        val weather = model.weather ?: return@div
        // While the widgets are arranged a drag takes the whole of it along.
        if (!model.arranging) {
            id("scene"); cursor(Cursor.Grab)
            onDrag(DragAxis.Horizontal) { drag ->
                if (drag.phase == GesturePhase.Start) turnBefore = turn
                turn = (turnBefore + drag.movedX * TURN).coerceIn(-DayStage.MOST_TURN, DayStage.MOST_TURN)
            }
            onClick { if (it.clickCount == 2) turn = 0f }
        }
        val kind = WeatherKind.of(weather.code)
        val sunrise = minuteOf(weather.sunrise) ?: (6 * 60)
        val sunset = minuteOf(weather.sunset) ?: (18 * 60)
        canvas({ absolute(); inset(0.px) }) {
            if (moves) {
                val now = frameTimeNanos
                // After a pause it goes on where it was.
                if (drawnNanos >= 0L) phase += ((now - drawnNanos) / 1e9f).coerceIn(0f, 3f / FPS)
                drawnNanos = now
                nextFrame(1000L / FPS)
            } else drawnNanos = -1L
            if (alone) drawDayAlone(stage, ScenePerson.Mila, minute, sunrise, sunset, kind, phase, turn, weekend)
            else drawDay(stage, ScenePerson.Mila, land, minute, sunrise, sunset, kind, phase, turn = turn, weekend = weekend)
        }
        div {
            absolute(); left(18.px); top(12.px); right(18.px); col(); textColor(Color.White)
            // Over a wallpaper that may be as light as the letters.
            if (alone) textShadow(Color.Black.withAlpha(0.6f), blur = 6.px)
            text("${weather.temperature}°") { size(36.px); weight(FontWeight.Light); lineHeight(1.1f) }
            text("${weatherText(weather.code)}, ${weather.place}") { size(13.px); ellipsis() }
        }
    }

    private companion object {
        const val FPS = 24

        /** Degrees to a pixel of a drag. */
        const val TURN = 0.2f
    }
}
