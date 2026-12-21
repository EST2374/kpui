package dev.kpui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Progress as a ring: filled to [progress] (0 to 1) in the accent colour over the track, or,
 * while [progress] is `null`, a turning arc that says something is under way for a time nobody
 * knows: fetching the weather, sending a message, opening a file.
 *
 * ```
 * if (loading) progressCircle()
 * progressCircle(done / total.toFloat(), size = 48.px)
 * ```
 *
 * It is [size] wide and tall, its line [thickness] thick. A turning one paints every frame
 * while it is shown and nothing once it is not. A screen reader hears a progress bar, with the
 * percentage when there is one.
 *
 * Style rules: `progresscircle`.
 */
fun progressCircle(
    progress: Float? = null,
    size: Px = 24.px,
    thickness: Px = (size.value / 8f).coerceAtLeast(2f).px,
    style: Div.() -> Unit = {},
): Div = buildProgressCircle(progress, size, thickness, style)

/** Adds a [progressCircle] to this element. */
fun ParentElement.progressCircle(
    progress: Float? = null,
    size: Px = 24.px,
    thickness: Px = (size.value / 8f).coerceAtLeast(2f).px,
    style: Div.() -> Unit = {},
): Div = add(buildProgressCircle(progress, size, thickness, style))

/** How long a turning circle takes for one turn. */
private const val TURN_NANOS = 1_400_000_000L

/** How long its arc takes to grow and shrink again. */
private const val BREATH_NANOS = 2_800_000_000L

private fun buildProgressCircle(progress: Float?, size: Px, thickness: Px, style: Div.() -> Unit): Div {
    val current = theme
    val palette = current.palette
    // NaN, as `done / total` is while the total is 0, is no progress yet (see progressBar).
    val shown = progress?.let { if (it.isNaN()) 0f else it.coerceIn(0f, 1f) }
    val track = palette.track
    val accent = palette.accent
    val line = thickness.value
    val root = Div()
    root.apply {
        size(size); flexNone()
        role(Role.ProgressBar)
        if (shown != null) {
            valueText("${(shown * 100f).roundToInt()} %")
            rangeValue(shown, 0f..1f)
            canvas({ sizeFull() }) { ring(width, height, line, track, accent, 0f, shown) }
        } else {
            canvas({ sizeFull() }) {
                val now = frameTimeNanos
                // The whole arc turns at an even pace while its length breathes between a
                // tenth and three quarters of the ring, its tail catching up as it shrinks.
                val turn = (now % TURN_NANOS).toFloat() / TURN_NANOS
                val breath = (now % BREATH_NANOS).toFloat() / BREATH_NANOS
                val wave = (1f - cos(breath * 2f * PI.toFloat())) / 2f
                val length = 0.1f + 0.65f * wave
                val start = turn + breath * 0.65f
                ring(width, height, line, Color.Transparent, accent, start, length)
                nextFrame()
            }
        }
        current.styles.apply(this, "progresscircle")
        style()
    }
    return root
}

/**
 * The track as a whole ring and the arc over it from [start] (in turns, 0 at the top, going
 * clockwise) for [length] turns.
 */
private fun PaintScope.ring(width: Float, height: Float, line: Float, track: Color, arc: Color, start: Float, length: Float) {
    val radius = (minOf(width, height) - line) / 2f
    if (radius <= 0f) return
    val cx = width / 2f
    val cy = height / 2f
    if (!track.isTransparent) {
        val circle = Path().moveTo(cx, cy - radius)
            .arcTo(radius, radius, 0f, false, true, cx, cy + radius)
            .arcTo(radius, radius, 0f, false, true, cx, cy - radius)
        path(circle, stroke = track, strokeWidth = line)
    }
    if (length <= 0f) return
    val sweep = length.coerceAtMost(0.9999f)
    fun point(turns: Float): Point {
        val angle = turns * 2f * PI.toFloat()
        return Point(cx + radius * sin(angle), cy - radius * cos(angle))
    }
    val from = point(start)
    val to = point(start + sweep)
    val arcPath = Path().moveTo(from.x, from.y)
        .arcTo(radius, radius, 0f, sweep > 0.5f, true, to.x, to.y)
    path(arcPath, stroke = arc, strokeWidth = line)
}
