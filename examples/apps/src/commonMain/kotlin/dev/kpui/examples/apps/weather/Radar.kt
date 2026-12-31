package dev.kpui.examples.apps.weather

import dev.kpui.CalendarDate
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.Mercator
import dev.kpui.examples.platform.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** How much rain a colour of the radar stands for, from [least] millimetres an hour on. */
enum class RainBand(val least: Float) {
    Trace(0.2f),
    Light(1f),
    Moderate(2.5f),
    Strong(5f),
    Heavy(10f),
    Violent(25f),
}

/** A box on the map, between two parallels and two meridians, in degrees. */
data class GeoBox(val south: Double, val west: Double, val north: Double, val east: Double)

/**
 * The rain on the map at one moment. [bands] holds, for each [RainBand], the closed outlines of
 * where it rains at least that much: x and y in turn, in cells of the [RadarMap] from its
 * north-western corner. A hole's outline turns the other way than the one around it.
 */
class RadarStep(val time: Long, val bands: List<List<FloatArray>>) {
    /** Whether it rains anywhere on the map at this moment. */
    val wet: Boolean get() = bands[0].isNotEmpty()
}

/**
 * Where it rains around a place, now and in the next hours: a grid of [columns] × [rows] cells
 * whose north-western corner is at [left], [top] in [Mercator]'s square and whose cells are
 * [cell] of it wide, with the rain in each of them at every moment of [times], in millimetres
 * an hour. [steps] has the same as outlines to draw.
 */
class RadarMap(
    val left: Double,
    val top: Double,
    val cell: Double,
    val columns: Int,
    val rows: Int,
    val times: LongArray,
    private val rain: List<FloatArray>,
) {
    /** The rain's outlines, a step for each of [times]. */
    val steps: List<RadarStep> = List(times.size) { step ->
        RadarStep(times[step], RainBand.entries.map { outlines(rain[step], columns, rows, it.least) })
    }

    /** How much it rains at [point] at the moment [step], in millimetres an hour; 0 off the map. */
    fun at(point: GeoPoint, step: Int): Float {
        // The cells' values stand for their middles.
        val x = (Mercator.x(point.longitude) - left) / cell - 0.5
        val y = (Mercator.y(point.latitude) - top) / cell - 0.5
        val column = floor(x).toInt()
        val row = floor(y).toInt()
        val fx = (x - column).toFloat()
        val fy = (y - row).toFloat()
        fun value(c: Int, r: Int) = if (c in 0 until columns && r in 0 until rows) rain[step][r * columns + c] else 0f
        val above = value(column, row) * (1 - fx) + value(column + 1, row) * fx
        val below = value(column, row + 1) * (1 - fx) + value(column + 1, row + 1) * fx
        return above * (1 - fy) + below * fy
    }

    companion object {
        /**
         * The rain measured or forecast at scattered [points] inside [box], brought onto the
         * map's own grid, whose cells are about [metres] wide. Weather services count in grids
         * of their own projections, which lie askew on this map; taking each cell from the
         * points around it, the nearest the most, needs to know none of them. [values] gives
         * for each of [times] the rain at every point, in millimetres an hour.
         */
        fun of(box: GeoBox, points: List<GeoPoint>, times: LongArray, values: List<FloatArray>, metres: Double = 1000.0): RadarMap {
            val left = Mercator.x(box.west)
            val top = Mercator.y(box.north)
            val cell = metres / (EQUATOR_METRES * cos((box.south + box.north) / 2 * PI / 180))
            val columns = max(1, ((Mercator.x(box.east) - left) / cell).roundToInt())
            val rows = max(1, ((Mercator.y(box.south) - top) / cell).roundToInt())
            val count = columns * rows
            val weights = FloatArray(count)
            val rain = values.map { FloatArray(count) }
            for (index in points.indices) {
                val x = ((Mercator.x(points[index].longitude) - left) / cell).toFloat() - 0.5f
                val y = ((Mercator.y(points[index].latitude) - top) / cell).toFloat() - 0.5f
                for (row in (y - REACH).roundToInt()..(y + REACH).roundToInt()) {
                    if (row !in 0 until rows) continue
                    for (column in (x - REACH).roundToInt()..(x + REACH).roundToInt()) {
                        if (column !in 0 until columns) continue
                        val dx = column - x
                        val dy = row - y
                        val weight = exp(-(dx * dx + dy * dy) / (2 * SPREAD * SPREAD))
                        val at = row * columns + column
                        weights[at] += weight
                        for (step in rain.indices) rain[step][at] += weight * values[step][index]
                    }
                }
            }
            for (at in 0 until count) {
                val weight = weights[at]
                if (weight > 0f) for (step in rain) step[at] /= weight
            }
            return RadarMap(left, top, cell, columns, rows, times, rain)
        }

        /**
         * The closed outlines of where [values], a grid of [columns] × [rows], reach [level]
         * (marching squares), x and y in turn in cells, a value standing for its cell's middle.
         * The grid's edge goes on for a cell and ends there, so an area that runs off it closes
         * outside of it.
         * All outlines turn the same way around what reaches the level: filled by the non-zero
         * rule, a hole stays a hole.
         */
        fun outlines(values: FloatArray, columns: Int, rows: Int, level: Float): List<FloatArray> {
            if (values.none { it >= level }) return emptyList()
            // The grid's points, its edge once more around them, and zeros around that.
            val wide = columns + 4
            val high = rows + 4
            fun value(x: Int, y: Int): Float =
                if (x == 0 || y == 0 || x == wide - 1 || y == high - 1) 0f
                else values[(y - 2).coerceIn(0, rows - 1) * columns + (x - 2).coerceIn(0, columns - 1)]
            // An outline crosses from square to square over their edges: the edge to the right
            // of a point has the number 2n, the one below it 2n + 1. next[a] = b: it runs from a to b.
            val next = IntArray(wide * high * 2) { -1 }
            val edges = IntArray(4)
            for (y in 0 until high - 1) {
                for (x in 0 until wide - 1) {
                    val a = value(x, y) >= level
                    val b = value(x + 1, y) >= level
                    val c = value(x + 1, y + 1) >= level
                    val d = value(x, y + 1) >= level
                    if (a == b && b == c && c == d) continue
                    val n = y * wide + x
                    // Clockwise around the square: top, right, bottom, left.
                    edges[0] = n * 2
                    edges[1] = (n + 1) * 2 + 1
                    edges[2] = (n + wide) * 2
                    edges[3] = n * 2 + 1
                    // Where that walk leaves the area, an outline begins; it goes on over the
                    // edge where the walk comes back in. With two areas at opposite corners it
                    // depends on the square's middle whether they touch.
                    val saddle = a == c && b == d
                    val joined = saddle && (value(x, y) + value(x + 1, y) + value(x, y + 1) + value(x + 1, y + 1)) / 4 >= level
                    for (side in 0 until 4) {
                        val from = when (side) { 0 -> a; 1 -> b; 2 -> c; else -> d }
                        val to = when (side) { 0 -> b; 1 -> c; 2 -> d; else -> a }
                        if (!from || to) continue
                        next[edges[side]] = when {
                            saddle -> edges[(side + if (joined) 1 else 3) % 4]
                            else -> {
                                var back = (side + 1) % 4
                                while (true) {
                                    val inside = when (back) { 0 -> b; 1 -> c; 2 -> d; else -> a }
                                    if (inside) break
                                    back = (back + 1) % 4
                                }
                                edges[back]
                            }
                        }
                    }
                }
            }
            val found = ArrayList<FloatArray>()
            var line = FloatArray(64)
            for (start in next.indices) {
                if (next[start] < 0) continue
                var size = 0
                var edge = start
                while (next[edge] >= 0) {
                    val x = edge / 2 % wide
                    val y = edge / 2 / wide
                    val here = value(x, y)
                    val there = if (edge % 2 == 0) value(x + 1, y) else value(x, y + 1)
                    val share = (level - here) / (there - here)
                    if (size + 2 > line.size) line = line.copyOf(line.size * 2)
                    // The border is two cells wide, and a value stands in its cell's middle.
                    line[size++] = x - 1.5f + if (edge % 2 == 0) share else 0f
                    line[size++] = y - 1.5f + if (edge % 2 == 0) 0f else share
                    val following = next[edge]
                    next[edge] = -1
                    edge = following
                }
                if (size >= 6) found.add(line.copyOf(size))
            }
            return found
        }

        /** The equator's length, in metres. */
        private const val EQUATOR_METRES = 40_075_016.686

        // How far a point's rain reaches and how it fades, in cells: enough to close the gaps
        // of a grid that lies askew, and to round its corners.
        private const val REACH = 2f
        private const val SPREAD = 0.7f
    }
}

/** Where the rain radar comes from, beside the forecast's [WeatherService]. */
interface RadarService {
    /** The source as the app credits it under the map. */
    val credit: String

    /** Whether the service knows the rain around [place]; for no other place is it asked. */
    fun covers(place: Place): Boolean

    /**
     * Whether [place] lies in the country the service is made for. Services reach past their
     * borders, so two can cover a place: [of] asks the one at home there.
     */
    fun atHome(place: Place): Boolean = false

    /**
     * The rain around [place]: asks the service and makes a map of its answer. That takes a
     * phone some tenths of a second, too long for the UI thread, so it is done on [worker].
     * Throws when no answer comes, or one that is none of the service.
     */
    suspend fun rain(place: Place, worker: CoroutineDispatcher): RadarMap

    companion object {
        /**
         * Which of [services] to ask about [place]: the one at home there, else the first
         * that covers it; `null` when none does.
         */
        fun of(services: List<RadarService>, place: Place): RadarService? =
            services.firstOrNull { it.covers(place) && it.atHome(place) } ?: services.firstOrNull { it.covers(place) }

        // "2026-12-25T20:45+00:00", "2026-12-25T20:45:00+00:00": always UTC, to the minute.
        internal fun utc(text: String): Long {
            fun part(from: Int, to: Int) = text.substring(from, to).toInt()
            val day = CalendarDate(part(0, 4), part(5, 7), part(8, 10)).epochDay
            return ((day * 24 + part(11, 13)) * 60 + part(14, 16)) * 60_000L
        }

        /**
         * [ask]s, and once more whenever no answer came for [patience] milliseconds or a try
         * failed, [tries] times at most. Returns the first answer and lets go of the other
         * tries; throws what the last one threw when none of them brought an answer.
         *
         * For a service that now and then lets a request wait for ten seconds and then drops
         * it, while one sent in the meantime is answered at once.
         */
        internal suspend fun <T> firstAnswer(tries: Int, patience: Long, ask: suspend () -> T): T {
            // No children of the caller, who would have to wait for each of them to end: a try
            // that hangs in a read which nothing interrupts must not hold up another's answer.
            val scope = CoroutineScope(currentCoroutineContext().minusKey(Job) + SupervisorJob())
            val answers = Channel<Result<T>>(tries)
            try {
                var asked = 0
                var open = 0
                while (true) {
                    if (asked < tries) {
                        asked++
                        open++
                        scope.launch {
                            answers.send(
                                try {
                                    Result.success(ask())
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Result.failure(e)
                                },
                            )
                        }
                    }
                    // After the last try there is nothing left but to wait for those on their way.
                    val answer = (if (asked < tries) withTimeoutOrNull(patience) { answers.receive() } else answers.receive()) ?: continue
                    if (answer.isSuccess) return answer.getOrThrow()
                    open--
                    if (asked == tries && open == 0) throw answer.exceptionOrNull()!!
                }
            } finally {
                scope.cancel()
            }
        }

        /** [millis] as "2026-12-25T20:45", in UTC. */
        internal fun stamp(millis: Long): String {
            val minutes = millis / 60_000
            val day = CalendarDate.ofEpochDay(minutes / 1440)
            fun two(value: Long) = value.toString().padStart(2, '0')
            return "${day.year}-${two(day.month.toLong())}-${two(day.day.toLong())}T${two(minutes % 1440 / 60)}:${two(minutes % 60)}"
        }
    }
}

/**
 * The rain of the next three hours by [GeoSphere Austria](https://www.geosphere.at), in cells of
 * a kilometre and steps of a quarter of an hour: its
 * [nowcast](https://data.hub.geosphere.at/dataset/nowcast-v1-15min-1km), which goes on from what
 * the radars and the stations measured. No account or key, CC BY 4.0 (which [credit] honours),
 * five requests a second and 240 an hour from one address. It covers Austria and what lies
 * around it, from Zürich to Bratislava and from Regensburg to Ljubljana.
 *
 * It is asked for a NetCDF file: some 80 kilobytes, where the same rain as GeoJSON is two and
 * a half megabytes, which the service does not pack. Should such a file ever not be read
 * ([NetCdf] knows the format as far as today's files use it), the GeoJSON is fetched instead.
 *
 * The service lets every second or third request wait for some twelve seconds and then drops
 * most of those, while a request sent meanwhile is answered within a second (measured on
 * 2026-12-27, from a phone and from a data centre). So a request that has no answer after
 * [patience] milliseconds gets company, up to [TRIES] in all, and the first answer counts.
 *
 * [get] fetches a URL and returns its body, and throws when there is none or the server
 * answers with an error.
 */
class GeoSphereRadar(
    private val get: suspend (url: String) -> ByteArray,
    private val patience: Long = PATIENCE_MILLIS,
) : RadarService {
    override val credit: String = "Rain: GeoSphere Austria (CC BY 4.0)"

    override fun covers(place: Place): Boolean = covered(place)

    override fun atHome(place: Place): Boolean = inAustria(place.latitude, place.longitude)

    override suspend fun rain(place: Place, worker: CoroutineDispatcher): RadarMap {
        val packed = RadarService.firstAnswer(TRIES, patience) { get(url(place)) }
        return try {
            withContext(worker) { parsePacked(packed) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val plain = RadarService.firstAnswer(TRIES, patience) { get(url(place, packed = false)) }
            withContext(worker) { parse(plain.decodeToString()) }
        }
    }

    companion object {
        /** How long a request is waited for before another one is sent after it. */
        const val PATIENCE_MILLIS = 2_000L

        /** How many requests are sent for one map at most. */
        const val TRIES = 5

        // Austria's outline where another service reaches (north of 47.2° and west of 15.1°,
        // the borders with Germany, Switzerland and the Czech Republic), as longitudes and
        // latitudes in turn, and wide to the east and the south. It is rough, some kilometres
        // off in the mountains: a village at the border gets the neighbour's radar, which
        // knows it as well.
        private val AUSTRIA = doubleArrayOf(
            9.53, 47.27, 9.63, 47.40, 9.56, 47.49, 9.56, 47.52, 9.73, 47.54, 9.76, 47.59, 10.00, 47.57, 10.10, 47.40,
            10.23, 47.39, 10.20, 47.28, 10.35, 47.30, 10.45, 47.50, 10.45, 47.58, 10.60, 47.57, 10.78, 47.53, 10.98, 47.42,
            11.26, 47.40, 11.42, 47.52, 11.63, 47.60, 12.00, 47.62, 12.20, 47.61, 12.22, 47.73, 12.45, 47.69, 12.75, 47.67,
            12.80, 47.60, 12.78, 47.48, 13.08, 47.47, 13.10, 47.65, 12.95, 47.73, 12.985, 47.85, 12.935, 47.94, 12.80, 48.06,
            12.84, 48.16, 12.95, 48.22, 13.03, 48.27, 13.41, 48.44, 13.49, 48.56, 13.73, 48.52, 13.84, 48.77, 14.06, 48.67,
            14.33, 48.56, 14.70, 48.59, 14.80, 48.78, 14.96, 49.02, 15.30, 49.00, 17.30, 49.00, 17.30, 45.00, 9.53, 45.00,
        )

        internal fun inAustria(latitude: Double, longitude: Double): Boolean {
            // How often a line from the place to the east crosses the outline.
            var inside = false
            var before = AUSTRIA.size - 2
            for (at in AUSTRIA.indices step 2) {
                val y = AUSTRIA[at + 1]
                val y0 = AUSTRIA[before + 1]
                if ((y > latitude) != (y0 > latitude)) {
                    val x = AUSTRIA[at] + (latitude - y) / (y0 - y) * (AUSTRIA[before] - AUSTRIA[at])
                    if (x > longitude) inside = !inside
                }
                before = at
            }
            return inside
        }

        // What the service has data for, a little inside of its edge.
        private const val SOUTH = 45.55
        private const val WEST = 8.15
        private const val NORTH = 49.45
        private const val EAST = 17.7

        // How far the map reaches from the place, in degrees: some 60 km
        // to the north and the south and 40 to the sides, as a phone is taller than it is wide.
        // The answer has a point for each square kilometre.
        private const val REACH_LATITUDE = 0.55
        private const val REACH_LONGITUDE = 0.55

        // A place this near to the edge has too little of a map.
        private const val EDGE = 0.1

        internal fun covered(place: Place): Boolean =
            place.latitude in SOUTH + EDGE..NORTH - EDGE && place.longitude in WEST + EDGE..EAST - EDGE

        /**
         * The box the map of [place] shows. Its middle is rounded to a twentieth of a degree:
         * the service learns the region that is looked at, not where the phone is.
         */
        fun box(place: Place): GeoBox {
            val latitude = (place.latitude * 20).roundToInt() / 20.0
            val longitude = (place.longitude * 20).roundToInt() / 20.0
            return GeoBox(
                round(latitude - REACH_LATITUDE).coerceAtLeast(SOUTH), round(longitude - REACH_LONGITUDE).coerceAtLeast(WEST),
                round(latitude + REACH_LATITUDE).coerceAtMost(NORTH), round(longitude + REACH_LONGITUDE).coerceAtMost(EAST),
            )
        }

        /**
         * The address of the rain around [place], from now on: the service leaves out what is
         * past. [packed] asks for a NetCDF file, else for GeoJSON.
         */
        fun url(place: Place, packed: Boolean = true): String = box(place).let {
            "https://dataset.api.hub.geosphere.at/v1/grid/forecast/nowcast-v1-15min-1km" +
                "?parameters=rr&bbox=${it.south},${it.west},${it.north},${it.east}&output_format=${if (packed) "netcdf" else "geojson"}"
        }

        private fun round(degrees: Double): Double = (degrees * 100).roundToInt() / 100.0

        /**
         * Reads the service's GeoJSON: `timestamps`, the `bbox` asked for, and a point for each
         * cell with what falls there up to each of the times, in millimetres (`rr`, a sum over
         * the quarter of an hour). A cell or a time without a value counts as dry.
         */
        fun parse(text: String): RadarMap {
            val root = Json.parse(text) as? Map<*, *> ?: error("not a radar answer")
            val times = (root["timestamps"] as? List<*> ?: error("no times")).map { RadarService.utc(it as String) }.toLongArray()
            require(times.isNotEmpty()) { "no times" }
            val points = ArrayList<GeoPoint>()
            val rain = ArrayList<List<*>>()
            for (item in root["features"] as? List<*> ?: error("no cells")) {
                val feature = item as? Map<*, *> ?: continue
                val at = (feature["geometry"] as? Map<*, *>)?.get("coordinates") as? List<*> ?: continue
                val data = (((feature["properties"] as? Map<*, *>)?.get("parameters") as? Map<*, *>)?.get("rr") as? Map<*, *>)
                    ?.get("data") as? List<*> ?: continue
                points.add(GeoPoint((at[1] as Number).toDouble(), (at[0] as Number).toDouble()))
                rain.add(data)
            }
            require(points.isNotEmpty()) { "no cells" }
            val values = List(times.size) { step ->
                FloatArray(points.size) { ((rain[it].getOrNull(step) as? Number)?.toFloat() ?: 0f).coerceAtLeast(0f) * QUARTERS_AN_HOUR }
            }
            val box = GeoBox(points.minOf { it.latitude }, points.minOf { it.longitude }, points.maxOf { it.latitude }, points.maxOf { it.longitude })
            return RadarMap.of(box, points, times, values)
        }

        /**
         * Reads the service's NetCDF file: the variable `rr` with what falls up to each of its
         * times in each cell (a sum over the quarter of an hour, in the unit that its
         * `scale_factor` says, a hundredth of a millimetre), `lat` and `lon` with where each
         * cell lies, and `time`, counted from the moment its `units` name ("minutes since
         * 2026-12-27 15:15:00", in UTC). A cell without a value counts as dry. Throws for
         * anything else, also for a file of the kind that [NetCdf] does not read.
         */
        fun parsePacked(bytes: ByteArray): RadarMap {
            val file = NetCdf.read(bytes)
            val rain = file.variable("rr")
            val latitudes = file.variable("lat").numbers
            val longitudes = file.variable("lon").numbers
            val time = file.variable("time")
            require(rain.shape.size == 3 && rain.shape[0] > 0 && rain.shape[0] == time.numbers.size) { "no times" }
            val cells = rain.shape[1] * rain.shape[2]
            require(cells > 0 && latitudes.size == cells && longitudes.size == cells) { "no cells" }
            val times = times(time.numbers, time.text("units") ?: error("no times"))
            val scale = rain.number("scale_factor") ?: 1.0
            val missing = rain.number("_FillValue")
            val points = List(cells) { GeoPoint(latitudes[it], longitudes[it]) }
            val values = List(times.size) { step ->
                FloatArray(cells) {
                    val value = rain.numbers[step * cells + it]
                    if (value == missing || value.isNaN()) 0f else (value * scale).toFloat().coerceAtLeast(0f) * QUARTERS_AN_HOUR
                }
            }
            val box = GeoBox(latitudes.min(), longitudes.min(), latitudes.max(), longitudes.max())
            require(!box.south.isNaN() && !box.west.isNaN()) { "cells without a place" }
            return RadarMap.of(box, points, times, values)
        }

        // "minutes since 2026-12-27 15:15:00": the moments that [counts] stand for.
        private fun times(counts: DoubleArray, units: String): LongArray {
            val unit = when (units.substringBefore(' ')) {
                "seconds" -> 1_000L
                "minutes" -> 60_000L
                "hours" -> 3_600_000L
                "days" -> 86_400_000L
                else -> error("times in $units")
            }
            val since = units.substringAfter(" since ", "").trim()
            require(since.length >= 16 && since[4] == '-' && since[7] == '-' && since[13] == ':') { "times in $units" }
            val start = RadarService.utc(since)
            return LongArray(counts.size) { start + (counts[it] * unit).toLong() }
        }

        private const val QUARTERS_AN_HOUR = 4f
    }
}

/**
 * The rain of the next two hours over Germany and what lies around it, in cells of a kilometre
 * and steps of five minutes: the radar composite "RV" of Germany's weather service (Deutscher
 * Wetterdienst, whose open data [credit] names as its terms ask), which goes on from what its
 * radars measured. It comes through [Bright Sky](https://brightsky.dev), which serves the DWD's
 * open data as JSON: no account or key, free for every use. [get] fetches a URL and returns its
 * body; [now] is the time, from which on the rain is asked for.
 */
class DwdRadar(private val get: suspend (url: String) -> String, private val now: () -> Long) : RadarService {
    override val credit: String = "Rain: Deutscher Wetterdienst, through Bright Sky"

    override fun covers(place: Place): Boolean =
        place.latitude in SOUTH..NORTH && place.longitude in WEST..EAST

    override suspend fun rain(place: Place, worker: CoroutineDispatcher): RadarMap {
        val text = get(url(place, now()))
        return withContext(worker) { parse(text) }
    }

    companion object {
        // Where the DWD's radars see: Germany and a strip around it. The service's grid goes
        // on to Paris and Vienna, with no rain out there, ever.
        private const val SOUTH = 47.2
        private const val WEST = 5.8
        private const val NORTH = 55.1
        private const val EAST = 15.1

        // How far the map reaches from the place, in metres, to each side.
        private const val REACH = 60_000

        private const val FIVE_MINUTES = 5 * 60_000L

        // A hundredth of a millimetre in five minutes, in millimetres an hour.
        private const val AN_HOUR = 0.12f

        /**
         * The address of the rain around [place] from [now] on, as plain numbers: the service
         * packs them otherwise, which saves little of a box this small. The place is rounded
         * to a twentieth of a degree, so the service learns the region that is looked at, not
         * where the phone is, and the time to five minutes, as the radar counts.
         */
        fun url(place: Place, now: Long): String {
            val latitude = (place.latitude * 20).roundToInt() / 20.0
            val longitude = (place.longitude * 20).roundToInt() / 20.0
            return "https://api.brightsky.dev/radar?lat=$latitude&lon=$longitude&distance=$REACH&format=plain" +
                "&date=${RadarService.stamp(now / FIVE_MINUTES * FIVE_MINUTES)}"
        }

        /**
         * Reads the service's answer: under `radar` a record for each moment, with its
         * `timestamp` and the rain as rows of numbers from north to south (`precipitation_5`,
         * hundredths of a millimetre in the five minutes), and under `geometry` the four
         * corners of what the rows cover. The rows lie in the DWD's own projection, askew on
         * the map, where the cells are squares; a cell's place is worked out there, between
         * the corners. A cell with rain and none around it is left out: no shower is a
         * kilometre wide, but a wind turbine in the radar's beam is, hour after hour.
         */
        fun parse(text: String): RadarMap {
            val root = Json.parse(text) as? Map<*, *> ?: error("not a radar answer")
            val records = (root["radar"] as? List<*> ?: error("no moments")).map { it as? Map<*, *> ?: error("no moment") }
            require(records.isNotEmpty()) { "no moments" }
            val times = LongArray(records.size) { RadarService.utc(records[it]["timestamp"] as? String ?: error("no time")) }
            val grids = records.map { record -> (record["precipitation_5"] as? List<*> ?: error("no rain")).map { it as? List<*> ?: error("no row") } }
            val rows = grids[0].size
            val columns = grids[0].firstOrNull()?.size ?: 0
            require(rows > 0 && columns > 0) { "no cells" }
            require(grids.all { grid -> grid.size == rows && grid.all { it.size == columns } }) { "rows of different lengths" }

            // The service lists the corners themselves where GeoJSON has a list of rings.
            var ring = (root["geometry"] as? Map<*, *>)?.get("coordinates") as? List<*> ?: error("no corners")
            if (((ring.firstOrNull() as? List<*>)?.firstOrNull()) is List<*>) ring = ring[0] as List<*>
            val corners = ring.take(4).map { corner ->
                val at = corner as? List<*> ?: error("no corner")
                GeoPoint((at[1] as Number).toDouble(), (at[0] as Number).toDouble())
            }
            require(corners.size == 4) { "no corners" }
            // Whatever their order: the two northern ones and the two southern ones, each from the west.
            val north = corners.sortedByDescending { it.latitude }.take(2).sortedBy { it.longitude }
            val south = corners.sortedBy { it.latitude }.take(2).sortedBy { it.longitude }
            val plane = DoubleArray(8)
            for ((index, corner) in (north + south).withIndex()) toPlane(corner, plane, index * 2)
            val points = ArrayList<GeoPoint>(rows * columns)
            for (row in 0 until rows) {
                val down = (row + 0.5) / rows
                for (column in 0 until columns) {
                    val across = (column + 0.5) / columns
                    fun between(part: Int): Double {
                        val above = plane[part] + (plane[2 + part] - plane[part]) * across
                        val below = plane[4 + part] + (plane[6 + part] - plane[4 + part]) * across
                        return above + (below - above) * down
                    }
                    points.add(fromPlane(between(0), between(1)))
                }
            }
            val values = grids.map { grid ->
                val rain = FloatArray(rows * columns) { ((grid[it / columns][it % columns] as? Number)?.toFloat() ?: 0f).coerceAtLeast(0f) * AN_HOUR }
                FloatArray(rows * columns) { if (rain[it] > 0f && alone(rain, it, columns, rows)) 0f else rain[it] }
            }
            val box = GeoBox(corners.minOf { it.latitude }, corners.minOf { it.longitude }, corners.maxOf { it.latitude }, corners.maxOf { it.longitude })
            return RadarMap.of(box, points, times, values)
        }

        // Whether none of the cells around the one [at] has rain.
        private fun alone(rain: FloatArray, at: Int, columns: Int, rows: Int): Boolean {
            val row = at / columns
            val column = at % columns
            for (r in max(0, row - 1)..min(rows - 1, row + 1)) {
                for (c in max(0, column - 1)..min(columns - 1, column + 1)) {
                    if ((r != row || c != column) && rain[r * columns + c] > 0f) return false
                }
            }
            return true
        }

        // The DWD's grid is a polar stereographic projection of the WGS 84 ellipsoid, seen
        // from above the North Pole, with 10° east pointing down. Its scale and where its
        // corner lies do not matter here: the answer's corners give both.
        private const val MIDDLE_LONGITUDE = 10.0
        private val ECCENTRICITY = sqrt(1 - (6356752.3142 / 6378137.0).let { it * it })

        // How far from the pole a latitude lies on the plane, up to the scale.
        private fun fromPole(latitude: Double): Double {
            val sine = ECCENTRICITY * sin(latitude)
            return tan(PI / 4 - latitude / 2) / ((1 - sine) / (1 + sine)).pow(ECCENTRICITY / 2)
        }

        private fun toPlane(point: GeoPoint, into: DoubleArray, at: Int) {
            val far = fromPole(point.latitude * PI / 180)
            val turned = (point.longitude - MIDDLE_LONGITUDE) * PI / 180
            into[at] = far * sin(turned)
            into[at + 1] = -far * cos(turned)
        }

        private fun fromPlane(x: Double, y: Double): GeoPoint {
            val far = hypot(x, y)
            var latitude = PI / 2 - 2 * atan(far)
            // The ellipsoid's part, which is small: a few rounds settle it.
            repeat(6) {
                val sine = ECCENTRICITY * sin(latitude)
                latitude = PI / 2 - 2 * atan(far * ((1 - sine) / (1 + sine)).pow(ECCENTRICITY / 2))
            }
            return GeoPoint(latitude * 180 / PI, atan2(x, -y) * 180 / PI + MIDDLE_LONGITUDE)
        }
    }
}

/**
 * Made-up rain for the desktop, the pictures and the tests, in the format of GeoSphere's GeoJSON: a front that
 * comes in from the west with a shower ahead of it, over the place by the end of the next hour.
 * It depends only on [now] and the place, so pictures do not change. [covers] what the real one
 * does; [dry] leaves the rain out.
 */
class SampleRadar(private val now: () -> Long) : RadarService {
    /** How many times it was asked for the [rain]. */
    var fetches = 0
        private set

    /** When set, asking for the [rain] fails as without a connection. */
    var offline = false

    /** When set, it rains nowhere. */
    var dry = false

    override val credit: String = "Sample rain, made up"

    override fun covers(place: Place): Boolean = GeoSphereRadar.covered(place)

    override suspend fun rain(place: Place, worker: CoroutineDispatcher): RadarMap {
        if (offline) throw IOException("offline")
        fetches++
        val now = now()
        return withContext(worker) { GeoSphereRadar.parse(text(place, now, dry)) }
    }

    companion object {
        private const val STEPS = 12

        /** The answer GeoSphere's service would give for [place] at [now]. */
        fun text(place: Place, now: Long, dry: Boolean = false): String {
            val box = GeoSphereRadar.box(place)
            val first = (now / Forecast.QUARTER + 1) * Forecast.QUARTER
            val out = StringBuilder("{\"media_type\":\"application/json\",\"type\":\"FeatureCollection\",\"version\":\"v1\",\"timestamps\":[")
            for (step in 0 until STEPS) {
                if (step > 0) out.append(',')
                out.append('"').append(RadarService.stamp(first + step * Forecast.QUARTER)).append("+00:00\"")
            }
            out.append("],\"features\":[")
            val kilometre = 1 / 111.2
            val across = kilometre / cos(place.latitude * PI / 180)
            val columns = ((box.east - box.west) / across).toInt()
            val rows = ((box.north - box.south) / kilometre).toInt()
            for (column in 0 until columns) {
                for (row in 0 until rows) {
                    // As GeoSphere's own grid, a little askew: a degree and a half to the left.
                    val longitude = box.west + (column + 0.5) * across - row * 0.026 * across
                    val latitude = box.south + (row + 0.5) * kilometre + column * 0.026 * kilometre
                    if (longitude < box.west || latitude > box.north) continue
                    if (out.last() != '[') out.append(',')
                    out.append("{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
                        .append((longitude * 1e4).roundToInt() / 1e4).append(',').append((latitude * 1e4).roundToInt() / 1e4)
                        .append("]},\"properties\":{\"parameters\":{\"rr\":{\"name\":\"precipitation sum\",\"unit\":\"kg m-2\",\"data\":[")
                    for (step in 0 until STEPS) {
                        if (step > 0) out.append(',')
                        val east = (longitude - place.longitude) / across
                        val north = (latitude - place.latitude) / kilometre
                        out.append(if (dry) 0.0 else (amount(east, north, step) * 100).roundToInt() / 100.0)
                    }
                    out.append("]}}}}")
                }
            }
            return out.append("]}").toString()
        }

        // What falls [east] and [north] kilometres of the place in the quarter of an hour [step], in mm.
        private fun amount(east: Double, north: Double, step: Int): Double {
            fun drop(x: Double, y: Double, width: Double, height: Double, most: Double): Double {
                val dx = (east - x) / width
                val dy = (north - y) / height
                return most * exp(-(dx * dx + dy * dy))
            }
            val moved = step * 9.0
            // The front leans, waves, and has its heaviest rain in cells along it.
            val line = east + 62 - moved + north * 0.35 + 5 * sin(north / 11 + step * 0.2)
            val along = 0.6 + 0.4 * sin(north / 6.5 + step * 0.5) * cos(north / 15 - 1)
            val front = 2.6 * along * exp(-line * line / 90) + 0.5 * exp(-(line + 14) * (line + 14) / 260)
            val shower = drop(moved - 34, 13 - step * 1.2, 7.0, 5.0, 1.9) + drop(moved - 26, 20 - step * 1.2, 5.0, 4.0, 0.8)
            return (front + shower - 0.03).coerceAtLeast(0.0)
        }
    }
}
