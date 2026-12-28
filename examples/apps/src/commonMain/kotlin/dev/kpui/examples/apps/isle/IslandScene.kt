package dev.kpui.examples.apps.isle

import dev.kpui.*
import dev.kpui.examples.apps.launcher.LauncherApp

/**
 * The island by itself, without the clock, the dock and the bar of [IsleView]: what the project's
 * site films for the top of its start page (`:examples:desktop:siteIsland`).
 *
 * The [minute] of the day and the [turn] of the camera, in pixels a finger would have moved, are
 * asked for in every frame, so whoever films it decides how fast a day goes by.
 */
class IslandScene(
    private val apps: List<LauncherApp>,
    /** How much taller than the window the island's own picture is: the more, the lower it stands. */
    private val lower: Float,
    /** How near the camera stands; 1 is where the launcher has it. */
    private val zoom: Float,
    private val season: IsleSeason,
    /** The film's length in seconds: so long after any moment all that moves by itself is where it was. 0 if it need not be. */
    round: Float,
    private val minute: () -> Float,
    private val turn: () -> Float,
) : View() {
    private val stage = IsleStage(round).apply { zoomBy(zoom) }
    private var turned = 0f

    override fun render() = div {
        sizeFull(); relative(); overflowHidden()
        div {
            absolute(); left(0.px); right(0.px); top(0.px); h(Fraction(lower))
            canvas({ sizeFull() }) {
                val to = turn()
                stage.drag(to - turned, 0f)
                turned = to
                // Let go again at once, or the ring of apps would stand still. Not at 0, which means "measure it".
                stage.release(0.001f)
                stage.draw(this, world(minute()))
                // Every frame there is, where the launcher's calm island saves most of them: a film shows each step.
                nextFrame()
            }
        }
    }

    private fun world(minute: Float) = IsleWorld(
        page = IslePage.Island, front = 0, apps = apps, pixels = AppPixels { _, _ -> null },
        minute = minute, playing = true, weather = IsleWeather.Clear, season = season,
        wind = 0.35f, haze = 0.12f, shadow = 0.8f, softness = 0.2f,
        lighthouse = true, campfire = true, ringTurns = true,
        moves = true, glides = true, labels = false, panel = 0f,
    )
}
