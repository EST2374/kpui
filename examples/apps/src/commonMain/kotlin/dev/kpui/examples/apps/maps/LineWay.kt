package dev.kpui.examples.apps.maps

import dev.kpui.*
import dev.kpui.examples.apps.loadingRows
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The whole run of a vehicle seen from one of its stops: [leg] is what the server says about it
 * from its first stop to its last ([RouteSource.trip]), [departure] the line of the board that
 * was tapped, and [place] where its stop is on the map.
 */
class LineRun(val leg: RouteLeg, departure: Departure, place: GeoPoint) {
    /** Every stop of the run, the first and the last included. */
    val calls: List<RouteStop> = listOf(leg.from) + leg.stops + leg.to

    /** Which of [calls] is the stop on the card. */
    val here: Int = find(departure, place)

    /** What the stops from here on cover on the map. */
    val ahead: GeoBox

    // The way up to this stop and the way on from it, in the projection's square. Worked out
    // once: the map draws them in every frame.
    internal val passedX: DoubleArray
    internal val passedY: DoubleArray
    internal val aheadX: DoubleArray
    internal val aheadY: DoubleArray

    init {
        val coming = calls.drop(here)
        ahead = GeoBox(
            south = coming.minOf { it.point.latitude },
            north = coming.maxOf { it.point.latitude },
            west = coming.minOf { it.point.longitude },
            east = coming.maxOf { it.point.longitude },
        )
        val stopsX = DoubleArray(calls.size) { Mercator.x(calls[it].point.longitude) }
        val stopsY = DoubleArray(calls.size) { Mercator.y(calls[it].point.latitude) }
        // Many timetables have no shapes: the line then goes from stop to stop.
        val shaped = leg.path.size > 1
        val xs = if (shaped) leg.mercatorX else stopsX
        val ys = if (shaped) leg.mercatorY else stopsY
        val share = share(stopsX, stopsY)
        val cut = if (shaped) cut(xs, ys, stopsX[here], stopsY[here], share[here]) else Cut(here.coerceAtMost(calls.size - 2), stopsX[here], stopsY[here])
        passedX = xs.copyOf(cut.after + 2).also { it[cut.after + 1] = cut.x }
        passedY = ys.copyOf(cut.after + 2).also { it[cut.after + 1] = cut.y }
        aheadX = xs.copyOfRange(cut.after, xs.size).also { it[0] = cut.x }
        aheadY = ys.copyOfRange(cut.after, ys.size).also { it[0] = cut.y }
    }

    // A line may call twice at a stop, or at two of one name: the timetable's time tells them
    // apart. Where the names differ, as between a station and its platform, the time and then
    // the place have to do. The last stop is out of the question, for nothing leaves it.
    private fun find(departure: Departure, place: GeoPoint): Int {
        val leaving = 0 until calls.size - 1
        fun onTime(index: Int) = (calls[index].scheduledDeparture ?: calls[index].departure) == departure.scheduled
        return leaving.firstOrNull { calls[it].name == departure.stop && onTime(it) }
            ?: leaving.filter(::onTime).minByOrNull { away(calls[it].point, place) }
            ?: leaving.filter { calls[it].name == departure.stop }.minByOrNull { away(calls[it].point, place) }
            ?: leaving.minBy { away(calls[it].point, place) }
    }

    private fun away(a: GeoPoint, b: GeoPoint): Double =
        hypot(Mercator.x(a.longitude) - Mercator.x(b.longitude), Mercator.y(a.latitude) - Mercator.y(b.latitude))

    // A point [x], [y] of a line, behind its point [after].
    private class Cut(val after: Int, val x: Double, val y: Double)

    // How far along the line each of its points is, from 0 to 1.
    private fun share(xs: DoubleArray, ys: DoubleArray): DoubleArray {
        val along = DoubleArray(xs.size)
        for (i in 1 until xs.size) along[i] = along[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        val whole = along.last()
        if (whole > 0.0) for (i in along.indices) along[i] /= whole
        return along
    }

    // Where on its line a stop is. A line that comes by twice (a loop, a branch there and back)
    // is close to it twice; of those the one counts that is as far along as the stop is among
    // the stops.
    private fun cut(xs: DoubleArray, ys: DoubleArray, x: Double, y: Double, share: Double): Cut {
        val shares = share(xs, ys)
        val last = xs.size - 2
        val away = DoubleArray(last + 1)
        val part = DoubleArray(last + 1)
        for (i in 0..last) {
            val dx = xs[i + 1] - xs[i]
            val dy = ys[i + 1] - ys[i]
            val square = dx * dx + dy * dy
            part[i] = if (square > 0.0) (((x - xs[i]) * dx + (y - ys[i]) * dy) / square).coerceIn(0.0, 1.0) else 0.0
            away[i] = hypot(x - xs[i] - dx * part[i], y - ys[i] - dy * part[i])
        }
        val near = away.min() + BESIDE
        val best = (0..last).filter { away[it] <= near }.minBy { abs(shares[it] + (shares[it + 1] - shares[it]) * part[it] - share) }
        return Cut(best, xs[best] + (xs[best + 1] - xs[best]) * part[best], ys[best] + (ys[best + 1] - ys[best]) * part[best])
    }

    private companion object {
        // How much further off than its nearest a line still counts as by the stop: about 40 m, the
        // width of a street with a platform on each side.
        const val BESIDE = 1e-6
    }
}

/**
 * The way of [run] over the map, [width] × [height] pixels around the box's middle: ahead in the
 * line's colour on a white casing, what lies behind this stop in grey, a dot for every stop and
 * a filled one where it ends.
 */
internal fun Div.wayOnMap(camera: MapCamera, width: Float, height: Float, run: LineRun) {
    val box = Div()
    box.apply {
        id("line-way-map"); absolute(); left((-width / 2f).px); top((-height / 2f).px); size(width.px, height.px)
        role(Role.Image); label("The line's way")
    }
    add(box)
    box.canvas({ size(width.px, height.px) }) {
        val world = Mercator.worldSize(camera.zoom)
        val middleX = width / 2f
        val middleY = height / 2f
        val color = run.leg.color
        val passed = linePath(run.passedX, run.passedY, camera, world, middleX, middleY)
        val ahead = linePath(run.aheadX, run.aheadY, camera, world, middleX, middleY)
        passed?.let { path(it, stroke = Color.White, strokeWidth = 8f) }
        ahead?.let { path(it, stroke = Color.White, strokeWidth = 9f) }
        passed?.let { path(it, stroke = BEHIND, strokeWidth = 4.5f) }
        ahead?.let { path(it, stroke = color, strokeWidth = 5.5f) }

        val end = run.calls.last().point
        val endX = middleX + camera.offsetX(end)
        val endY = middleY + camera.offsetY(end)
        var lastX = Float.NaN
        var lastY = Float.NaN
        for (index in 0 until run.calls.size - 1) {
            val point = run.calls[index].point
            val x = middleX + camera.offsetX(point)
            val y = middleY + camera.offsetY(point)
            // From far out the dots would run into one another, and into the end's.
            if (hypot(x - lastX, y - lastY) < DOTS_APART || hypot(x - endX, y - endY) < DOTS_APART) continue
            quad(Rect(x - 4f, y - 4f, 8f, 8f), Color.White, radius = 4f, borderWidth = 2f, borderColor = if (index < run.here) BEHIND else color)
            lastX = x
            lastY = y
        }
        quad(Rect(endX - 7f, endY - 7f, 14f, 14f), color, radius = 7f, borderWidth = 3f, borderColor = Color.White)
    }
}

// Where the line has been already. The same on a dark map: the white casing is, too.
private val BEHIND = rgb(0x8E979D)

private const val DOTS_APART = 10f

/** The stops of the followed line on a stop's card; a tap on one that is still to come, or was, goes to [onStop]. */
internal fun Div.wayStops(departures: Departures, open: Boolean, onStop: (MapPlace) -> Unit) {
    val palette = theme.palette
    val run = departures.way
    val note = departures.wayNote
    if (note != null || run == null) {
        div {
            flexNone(); liveRegion()
            if (note != null) text(note) { p(16.px); size(14.px); color(palette.textMuted) }
            else loadingRows("Looking up its way", lines = 1) { px(16.px); h(36.px) }
        }
    }
    if (run == null) return
    div {
        col(); flexNone(); py(6.px)
        if (run.here > 0) {
            // Behind one line: this stop comes first, and what the line has passed matters to few.
            val shown = departures.earlierOpen
            val count = if (run.here == 1) "1 stop before" else "${run.here} stops before"
            div {
                id("way-earlier"); row(); itemsCenter(); gap(4.px); px(16.px); py(8.px); flexNone(); cursorPointer()
                role(Role.Button); label(spoken("$count, from ${run.calls.first().name}", if (shown) "hide" else "show"))
                onClick { departures.toggleEarlier() }
                text("$count · from ${run.calls.first().name}") { size(12.px); minW(0.px); ellipsis(); color(palette.accent) }
                text(if (shown) "▴" else "▾") { size(12.px); flexNone(); color(palette.accent) }
            }
            if (shown) for (index in 0 until run.here) wayStop(departures, run, index, open, onStop)
        }
        for (index in run.here until run.calls.size) wayStop(departures, run, index, open, onStop)
    }
}

private fun Div.wayStop(departures: Departures, run: LineRun, index: Int, open: Boolean, onStop: (MapPlace) -> Unit) = div {
    val palette = theme.palette
    val stop = run.calls[index]
    val here = index == run.here
    val passed = index < run.here
    val ends = index == run.calls.lastIndex
    val at = if (ends) stop.arrival else stop.departure ?: stop.arrival
    val planned = if (ends) stop.scheduledArrival else stop.scheduledDeparture ?: stop.scheduledArrival
    val late = run.leg.realTime && at != null && planned != null && at - planned >= 60_000L
    id("way-stop-$index"); row(); itemsCenter(); gap(10.px); px(16.px); minH(ROW.px); flexNone()
    val words = spoken(
        stop.name, at?.let(departures::clockTime), if (late) spokenLate(((at - planned) / 60_000L).toInt()) else null,
        if (here || stop.trackChanged) stop.spokenTrack() else null, if (stop.cancelled) "not served" else null,
    )
    if (here) readAs(spoken("This stop", words))
    if (open && !here) {
        cursorPointer(); role(Role.Button); label(spoken(words, if (ends) "the last stop" else null, "show its departures"))
        active { bg(palette.surfacePressed) }
        onClick { onStop(MapPlace(stop.name, "Stop", stop.point, kind = PlaceKind.Stop)) }
    }
    div {
        col(); w(TIME.px); flexNone()
        text(at?.let(departures::clockTime) ?: "") { size(13.px); if (here) weight(FontWeight.Medium); color(if (late) palette.danger else if (passed) palette.textMuted else palette.text) }
        if (late && planned != null) text(departures.clockTime(planned)) { size(11.px); color(palette.textMuted); lineThrough() }
    }
    // The line runs through the rows, grey as far as it has come.
    div {
        w(16.px); selfStretch(); flexNone(); col(); itemsCenter()
        val ink = if (passed) BEHIND else run.leg.color
        div { w(4.px); flex1(); if (index > 0) bg(if (index <= run.here) BEHIND else run.leg.color) }
        div {
            val size = if (here || ends) 14f else 10f
            size(size.px); flexNone(); roundedFull(); if (ends) bg(ink) else { bg(palette.surface); border(3.px, ink) }
        }
        div { w(4.px); flex1(); if (!ends) bg(ink) }
    }
    div {
        col(); flex1(); minW(0.px)
        text(stop.name) {
            size(14.px); ellipsis(); if (here || ends) weight(FontWeight.Medium)
            if (stop.cancelled) lineThrough()
            if (passed || stop.cancelled) color(palette.textMuted)
        }
        val track = stop.track
        if (track != null && (here || stop.trackChanged)) {
            text(if (stop.trackChanged) "Platform $track (was ${stop.scheduledTrack})" else "Platform $track") {
                size(12.px); color(if (stop.trackChanged) palette.danger else palette.textMuted)
            }
        }
    }
}

// How high a stop's row is at least: a fingertip.
private const val ROW = 40f

private const val TIME = 44f
