package dev.kpui.examples.apps.maps

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * [SampleTown] as a server of vector tiles would send it: the island with its sea, lake, river,
 * parks, streets, houses and names, in the layers and words of the
 * [OpenMapTiles schema](https://openmaptiles.org/schema/), so that the sample and the
 * screenshots draw the made-up map with the very style and code that draw the real one.
 */
internal object SampleVectorTiles {
    /** The deepest level of tiles there is, as OpenMapTiles has it. */
    const val MAX_ZOOM = 14

    /** What the sample's TileJSON says the map is by. */
    const val CREDIT = "Sample map"

    /** A TileJSON whose tiles are under [address]. */
    fun describe(address: String): String =
        "{\"tilejson\":\"3.0.0\",\"tiles\":[\"${address.trimEnd('/')}/sample/{z}/{x}/{y}.pbf\"],\"minzoom\":0,\"maxzoom\":$MAX_ZOOM," +
            "\"attribution\":\"<a href=\\\"https://example.org\\\">$CREDIT</a>\"}"

    /** The bytes of the tile [id]; `null` beyond [MAX_ZOOM] and outside the world. */
    fun tile(id: TileId): ByteArray? {
        val count = 1 shl id.level
        if (id.level !in 0..MAX_ZOOM || id.x !in 0 until count || id.y !in 0 until count) return null
        val view = View(id)
        val writer = VectorTileWriter()
        // From far away the island is a dot, as a real one would be drawn larger than it is.
        val least = 2.5 * EXTENT / 512
        val shore = SampleTown.areas.first { it.ground == SampleTown.Ground.Land }.outline
        val island = view.ring(shore).takeIf { view.spans(it) >= least * 2 } ?: view.circle(SampleTown.point(0.0, 0.0), least)
        writer.layer("water") {
            val sea = intArrayOf(-PAD, -PAD, EXTENT + PAD, -PAD, EXTENT + PAD, EXTENT + PAD, -PAD, EXTENT + PAD)
            polygon(sea, mapOf("class" to "ocean"), holes = if (view.touches(island)) listOf(island) else emptyList())
            for (area in SampleTown.areas) {
                if (area.ground != SampleTown.Ground.Water) continue
                val ring = view.ring(area.outline)
                if (view.touches(ring)) polygon(ring, mapOf("class" to "lake"))
            }
        }
        // The rest is a town's inside: nothing of it shows from further out than a real tile would hold it.
        val town = id.level >= 8
        if (town) {
            writer.layer("waterway") {
                for (road in SampleTown.roads) {
                    if (!road.water) continue
                    val line = view.line(road.line)
                    if (view.touches(line)) line(line, mapOf("class" to "river", "name" to road.name))
                }
            }
            writer.layer("landuse") {
                val ring = view.ring(SampleTown.roads.first { it.name == RING }.line.dropLast(1))
                if (view.touches(ring)) polygon(ring, mapOf("class" to "residential"))
            }
            writer.layer("landcover") {
                for (area in SampleTown.areas) {
                    if (area.ground != SampleTown.Ground.Park) continue
                    val ring = view.ring(area.outline)
                    if (view.touches(ring)) polygon(ring, mapOf("class" to "grass", "subclass" to "park"))
                }
            }
            if (id.level >= 13) {
                writer.layer("building") {
                    for (house in houses) {
                        val ring = view.ring(house)
                        if (view.touches(ring)) polygon(ring)
                    }
                }
            }
            writer.layer("transportation") {
                for (area in SampleTown.areas) {
                    if (area.ground != SampleTown.Ground.Square) continue
                    val ring = view.ring(area.outline)
                    if (view.touches(ring)) polygon(ring, mapOf("class" to "path", "subclass" to "pedestrian"))
                }
                for (road in SampleTown.roads) {
                    if (road.water) continue
                    val line = view.line(road.line)
                    if (view.touches(line)) line(line, mapOf("class" to kind(road)))
                }
                val rail = view.line(RAIL)
                if (view.touches(rail)) line(rail, mapOf("class" to "rail", "subclass" to "rail"))
                // Tram 1 runs along the avenue, as the sample's routes have it.
                val tram = view.line(SampleTown.roads.first { it.name == AVENUE }.line)
                if (view.touches(tram)) line(tram, mapOf("class" to "transit", "subclass" to "tram"))
            }
            writer.layer("transportation_name") {
                for (road in SampleTown.roads) {
                    if (road.water) continue
                    val line = view.line(road.line)
                    if (view.touches(line)) line(line, mapOf("class" to kind(road), "name" to road.name, "name:latin" to road.name))
                }
            }
        }
        writer.layer("place") {
            view.point(SampleTown.point(0.0, 0.0))?.let { point(it.first, it.second, mapOf("class" to "city", "name" to SampleTown.NAME, "rank" to 2)) }
            if (town) {
                view.point(SampleTown.point(-450.0, 620.0))?.let { point(it.first, it.second, mapOf("class" to "suburb", "name" to "Old Town", "rank" to 3)) }
                view.point(SampleTown.point(1900.0, -1250.0))?.let { point(it.first, it.second, mapOf("class" to "suburb", "name" to "Harbour", "rank" to 5)) }
            }
        }
        writer.layer("water_name") {
            view.point(GeoPoint(-1.6, -2.4))?.let { point(it.first, it.second, mapOf("class" to "sea", "name" to "Gulf of Guinea")) }
            if (town) view.point(SampleTown.point(-1650.0, 1100.0))?.let { point(it.first, it.second, mapOf("class" to "lake", "name" to "Lake Cache")) }
        }
        if (town) {
            writer.layer("poi") {
                view.point(SampleTown.point(-900.0, 300.0))?.let {
                    point(it.first, it.second, mapOf("class" to "railway", "subclass" to "station", "name" to "Central Station", "rank" to 1))
                }
                // Its underground has a point of its own beside it, as OpenStreetMap's stations do.
                view.point(SampleTown.point(-870.0, 285.0))?.let {
                    point(it.first, it.second, mapOf("class" to "railway", "subclass" to "subway", "name" to "Central Station", "rank" to 2))
                }
                view.point(SampleTown.point(-750.0, -800.0))?.let {
                    point(it.first, it.second, mapOf("class" to "park", "subclass" to "park", "name" to "Entity Park", "rank" to 2))
                }
                view.point(SampleTown.point(350.0, 250.0))?.let {
                    point(it.first, it.second, mapOf("class" to "railway", "subclass" to "subway", "name" to "Canvas Museum", "rank" to 1))
                }
                view.point(SampleTown.point(200.0, -300.0))?.let {
                    point(it.first, it.second, mapOf("class" to "bus", "subclass" to "bus_stop", "name" to "Flexbox Market", "rank" to 1))
                }
                // Beside a tram stop, whose name takes the room of its own.
                view.point(SampleTown.point(255.0, -18.0))?.let {
                    point(it.first, it.second, mapOf("class" to "bus", "subclass" to "bus_stop", "name" to "Element Avenue East", "rank" to 9))
                }
                view.point(SampleTown.point(2060.0, -1600.0))?.let {
                    point(it.first, it.second, mapOf("class" to "ferry_terminal", "subclass" to "ferry_terminal", "name" to "Harbour Pier", "rank" to 4))
                }
                for (stop in -4..6) {
                    if (stop == 0) continue
                    view.point(SampleTown.point(stop * 300.0, 0.0))?.let {
                        point(it.first, it.second, mapOf("class" to "railway", "subclass" to "tram_stop", "name" to "Element Avenue $stop", "rank" to 20))
                    }
                }
            }
        }
        return writer.toByteArray()
    }

    private const val EXTENT = 4096

    // How far beyond its edges a tile holds its shapes: more than half the widest street.
    private const val PAD = 256

    private const val RING = "Ring Road"
    private const val AVENUE = "Element Avenue"

    private fun kind(road: SampleTown.Road): String = when {
        road.name == AVENUE || road.name == "View Street" -> "primary"
        road.main -> "secondary"
        else -> "minor"
    }

    // The railway: in from the west coast, through the Central Station, out to the north.
    private val RAIL = listOf(
        SampleTown.point(-2950.0, 700.0), SampleTown.point(-1900.0, 420.0), SampleTown.point(-900.0, 330.0),
        SampleTown.point(-300.0, 620.0), SampleTown.point(-150.0, 1700.0), SampleTown.point(-400.0, 2450.0),
    )

    // The old town's houses: four to a block of its grid, less where the park, the square,
    // the river or a road that cuts the grid is.
    private val houses: List<List<GeoPoint>> by lazy {
        val kept = ArrayList<List<GeoPoint>>()
        val cutting = SampleTown.roads.filter { it.water || it.name == "Harbour Road" || it.name == RING } +
            SampleTown.Road("", false, RAIL)
        for (column in -3 until 3) {
            for (row in -3 until 3) {
                for (part in 0 until 4) {
                    // No two blocks alike, and the same ones on every run.
                    val mood = ((column * 31 + row * 17 + part * 7) % 5 + 5) % 5
                    val west = column * 300.0 + 28.0 + (part % 2) * 128.0 + mood * 3.0
                    val south = row * 300.0 + 28.0 + (part / 2) * 128.0 + (4 - mood) * 3.0
                    val east = west + 116.0 - mood * 6.0
                    val north = south + 116.0 - (4 - mood) * 6.0
                    val x = (west + east) / 2
                    val y = (south + north) / 2
                    if (x in -1150.0..-350.0 && y in -1150.0..-450.0) continue
                    if (x in -170.0..170.0 && y in -150.0..150.0) continue
                    if (cutting.any { near(it.line, x, y) < 95.0 }) continue
                    kept.add(listOf(SampleTown.point(west, south), SampleTown.point(east, south), SampleTown.point(east, north), SampleTown.point(west, north)))
                }
            }
        }
        kept
    }

    private const val METRES_PER_DEGREE = 111_320.0

    // How far the point [x] east and [y] north is from [line], in metres.
    private fun near(line: List<GeoPoint>, x: Double, y: Double): Double {
        var best = Double.MAX_VALUE
        for (i in 0 until line.size - 1) {
            val ax = line[i].longitude * METRES_PER_DEGREE
            val ay = line[i].latitude * METRES_PER_DEGREE
            val bx = line[i + 1].longitude * METRES_PER_DEGREE
            val by = line[i + 1].latitude * METRES_PER_DEGREE
            val length = (bx - ax) * (bx - ax) + (by - ay) * (by - ay)
            val t = if (length == 0.0) 0.0 else (((x - ax) * (bx - ax) + (y - ay) * (by - ay)) / length).coerceIn(0.0, 1.0)
            best = minOf(best, hypot(x - (ax + (bx - ax) * t), y - (ay + (by - ay) * t)))
        }
        return best
    }

    // Where the earth's points lie in one tile, in the tile's own coordinates.
    private class View(private val id: TileId) {
        private val count = (1 shl id.level).toDouble()

        fun x(point: GeoPoint): Int = ((Mercator.x(point.longitude) * count - id.x) * EXTENT).roundToInt()

        fun y(point: GeoPoint): Int = ((Mercator.y(point.latitude) * count - id.y) * EXTENT).roundToInt()

        fun line(points: List<GeoPoint>): IntArray = IntArray(points.size * 2) { if (it % 2 == 0) x(points[it / 2]) else y(points[it / 2]) }

        fun ring(points: List<GeoPoint>): IntArray = line(points)

        fun circle(middle: GeoPoint, radius: Double): IntArray {
            val x = x(middle)
            val y = y(middle)
            return IntArray(24) {
                val turn = (it / 2) * PI / 6
                if (it % 2 == 0) (x + radius * cos(turn)).roundToInt() else (y + radius * sin(turn)).roundToInt()
            }
        }

        /** A point's place when it lies in the tile itself. */
        fun point(point: GeoPoint): Pair<Int, Int>? {
            val x = x(point)
            val y = y(point)
            return if (x in 0 until EXTENT && y in 0 until EXTENT) Pair(x, y) else null
        }

        /** How wide or tall [points] are, whichever is more. */
        fun spans(points: IntArray): Double {
            var minX = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var minY = Int.MAX_VALUE
            var maxY = Int.MIN_VALUE
            for (i in points.indices step 2) {
                minX = minOf(minX, points[i]); maxX = max(maxX, points[i])
                minY = minOf(minY, points[i + 1]); maxY = max(maxY, points[i + 1])
            }
            return max(maxX - minX, maxY - minY).toDouble()
        }

        /** Whether the box around [points] reaches into the tile or its [PAD]. */
        fun touches(points: IntArray): Boolean {
            var minX = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var minY = Int.MAX_VALUE
            var maxY = Int.MIN_VALUE
            for (i in points.indices step 2) {
                minX = minOf(minX, points[i]); maxX = max(maxX, points[i])
                minY = minOf(minY, points[i + 1]); maxY = max(maxY, points[i + 1])
            }
            return maxX >= -PAD && maxY >= -PAD && minX <= EXTENT + PAD && minY <= EXTENT + PAD
        }
    }
}
