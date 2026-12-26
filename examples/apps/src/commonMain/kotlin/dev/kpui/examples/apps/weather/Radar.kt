package dev.kpui.examples.apps.weather

import dev.kpui.CalendarDate
import dev.kpui.examples.apps.maps.GeoPoint
import dev.kpui.examples.apps.maps.Mercator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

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

/**
 * Where the rain radar comes from, beside the forecast's [WeatherService]. [fetch] returns the
 * text as the service sends it, which [read] makes a map of; reading takes a moment, so the app
 * does it off the UI thread.
 */
interface RadarService {
    /** The source as the app credits it under the map. */
    val credit: String

    /** Whether the service knows the rain around [place]; for no other place is it asked. */
    fun covers(place: Place): Boolean

    /** The rain around [place], as text. */
    suspend fun fetch(place: Place): String

    /** The map that [text] holds; throws for text that is not an answer of the service. */
    fun read(text: String): RadarMap
}

/**
 * The rain of the next three hours by [GeoSphere Austria](https://www.geosphere.at), in cells of
 * a kilometre and steps of a quarter of an hour: its
 * [nowcast](https://data.hub.geosphere.at/dataset/nowcast-v1-15min-1km), which goes on from what
 * the radars and the stations measured. No account or key, CC BY 4.0 (which [credit] honours),
 * five requests a second and 240 an hour from one address. It covers Austria and what lies
 * around it, from Zürich to Bratislava and from Regensburg to Ljubljana. [get] fetches a URL
 * and returns its body.
 */
class GeoSphereRadar(private val get: suspend (url: String) -> String) : RadarService {
    override val credit: String = "Rain: GeoSphere Austria (CC BY 4.0)"

    override fun covers(place: Place): Boolean = covered(place)

    override suspend fun fetch(place: Place): String = get(url(place))

    override fun read(text: String): RadarMap = parse(text)

    companion object {
        // What the service has data for, a little inside of its edge.
        private const val SOUTH = 45.55
        private const val WEST = 8.15
        private const val NORTH = 49.45
        private const val EAST = 17.7

        // How far the map reaches from the place, in degrees: some 60 km
        // to the north and the south and 40 to the sides, as a phone is taller than it is wide.
        // The answer has a point for each square kilometre: two and a half megabytes, which
        // the service does not pack.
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

        /** The address of the rain around [place], from now on: the service leaves out what is past. */
        fun url(place: Place): String = box(place).let {
            "https://dataset.api.hub.geosphere.at/v1/grid/forecast/nowcast-v1-15min-1km" +
                "?parameters=rr&bbox=${it.south},${it.west},${it.north},${it.east}&output_format=geojson"
        }

        private fun round(degrees: Double): Double = (degrees * 100).roundToInt() / 100.0

        /**
         * Reads the service's GeoJSON: `timestamps`, the `bbox` asked for, and a point for each
         * cell with what falls there up to each of the times, in millimetres (`rr`, a sum over
         * the quarter of an hour). A cell or a time without a value counts as dry.
         */
        fun parse(text: String): RadarMap {
            val root = Json.parse(text) as? Map<*, *> ?: error("not a radar answer")
            val times = (root["timestamps"] as? List<*> ?: error("no times")).map { utc(it as String) }.toLongArray()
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

        private const val QUARTERS_AN_HOUR = 4f

        // "2026-12-25T20:45+00:00": always UTC, to the minute.
        private fun utc(text: String): Long {
            fun part(from: Int, to: Int) = text.substring(from, to).toInt()
            val day = CalendarDate(part(0, 4), part(5, 7), part(8, 10)).epochDay
            return ((day * 24 + part(11, 13)) * 60 + part(14, 16)) * 60_000L
        }
    }
}

/**
 * Made-up rain for the desktop, the pictures and the tests, in GeoSphere's format: a front that
 * comes in from the west with a shower ahead of it, over the place by the end of the next hour.
 * It depends only on [now] and the place, so pictures do not change. [covers] what the real one
 * does; [dry] leaves the rain out.
 */
class SampleRadar(private val now: () -> Long) : RadarService {
    /** How many times [fetch] was asked. */
    var fetches = 0
        private set

    /** When set, [fetch] fails as without a connection. */
    var offline = false

    /** When set, it rains nowhere. */
    var dry = false

    override val credit: String = "Sample rain, made up"

    override fun covers(place: Place): Boolean = GeoSphereRadar.covered(place)

    override suspend fun fetch(place: Place): String {
        if (offline) throw java.io.IOException("offline")
        fetches++
        return text(place, now(), dry)
    }

    override fun read(text: String): RadarMap = GeoSphereRadar.parse(text)

    companion object {
        private const val STEPS = 12

        /** The answer GeoSphere's service would give for [place] at [now]. */
        fun text(place: Place, now: Long, dry: Boolean = false): String {
            val box = GeoSphereRadar.box(place)
            val first = (now / Forecast.QUARTER + 1) * Forecast.QUARTER
            val out = StringBuilder("{\"media_type\":\"application/json\",\"type\":\"FeatureCollection\",\"version\":\"v1\",\"timestamps\":[")
            for (step in 0 until STEPS) {
                if (step > 0) out.append(',')
                out.append('"').append(stamp(first + step * Forecast.QUARTER)).append('"')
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

        private fun stamp(millis: Long): String {
            val minutes = millis / 60_000
            val day = CalendarDate.ofEpochDay(minutes / 1440)
            fun two(value: Long) = value.toString().padStart(2, '0')
            return "${day.year}-${two(day.month.toLong())}-${two(day.day.toLong())}T${two(minutes % 1440 / 60)}:${two(minutes % 60)}+00:00"
        }
    }
}
