package dev.kpui.examples.apps.maps

import java.io.IOException
import java.net.URLDecoder

/**
 * A town that is not there, for the desktop's sample and the tests: it lies on Null Island,
 * the point 0° north, 0° east in the Gulf of Guinea where maps put what has no coordinates.
 * Lengths are in metres to the east and the north of that point; so close to the equator a
 * degree is 111.32 km both ways.
 */
object SampleTown {
    const val NAME = "Null Island"

    /** What an [Area] is filled with. */
    enum class Ground { Land, Park, Water, Square }

    /** A filled shape: the island, a park, the lake. */
    class Area(val ground: Ground, val outline: List<GeoPoint>)

    /** A line on the map: a street with its [name], or the river (`main` roads are drawn wider). */
    class Road(val name: String, val main: Boolean, val line: List<GeoPoint>, val water: Boolean = false)

    /** The point [east] and [north] metres from the island's middle. */
    fun point(east: Double, north: Double): GeoPoint = GeoPoint(north / METRES_PER_DEGREE, east / METRES_PER_DEGREE)

    private const val METRES_PER_DEGREE = 111_320.0

    private fun outline(vararg metres: Double): List<GeoPoint> = metres.toList().chunked(2).map { point(it[0], it[1]) }

    private fun box(west: Double, south: Double, east: Double, north: Double) =
        outline(west, south, east, south, east, north, west, north)

    val areas: List<Area> = listOf(
        Area(
            Ground.Land,
            outline(
                -3100.0, 200.0, -2700.0, 1500.0, -1500.0, 2300.0, 100.0, 2600.0, 1700.0, 2200.0, 2900.0, 1300.0,
                3300.0, 300.0, 2800.0, -1100.0, 2100.0, -1900.0, 600.0, -2400.0, -1100.0, -2200.0, -2500.0, -1300.0,
            ),
        ),
        Area(Ground.Park, box(-1150.0, -1150.0, -350.0, -450.0)),
        Area(Ground.Park, outline(900.0, 900.0, 1700.0, 800.0, 1900.0, 1500.0, 1200.0, 1800.0, 800.0, 1400.0)),
        Area(Ground.Water, outline(-1900.0, 900.0, -1500.0, 800.0, -1300.0, 1100.0, -1600.0, 1400.0, -2000.0, 1250.0)),
        Area(Ground.Square, box(-90.0, -70.0, 90.0, 70.0)),
    )

    private val streets = listOf(
        "State Street", "Entity Lane", "Canvas Row", "Hitbox Alley", "Layout Street", "Scene Street", "Glyph Lane", "Shaper Row",
    )

    val roads: List<Road> = buildList {
        add(Road("River Notify", false, outline(700.0, 2450.0, 550.0, 1500.0, 700.0, 700.0, 600.0, 0.0, 800.0, -900.0, 650.0, -2350.0), water = true))
        add(Road("Element Avenue", true, outline(-2700.0, 0.0, -1200.0, 0.0, 0.0, 0.0, 1200.0, 0.0, 3000.0, 150.0)))
        add(Road("View Street", true, outline(0.0, 2300.0, 0.0, 1200.0, 0.0, 0.0, 0.0, -1200.0, 100.0, -2200.0)))
        add(Road("Harbour Road", true, outline(0.0, 0.0, 900.0, -700.0, 1900.0, -1500.0)))
        add(
            Road(
                "Ring Road", true,
                outline(
                    -1500.0, 0.0, -1060.0, 1060.0, 0.0, 1500.0, 1060.0, 1060.0, 1500.0, 0.0,
                    1060.0, -1060.0, 0.0, -1500.0, -1060.0, -1060.0, -1500.0, 0.0,
                ),
            ),
        )
        // The old town's grid inside the ring, a street every 300 m.
        var name = 0
        for (step in -3..3) {
            if (step == 0) continue
            val at = step * 300.0
            add(Road(streets[name++ % streets.size], false, outline(-1000.0, at, 1000.0, at)))
            add(Road(streets[name++ % streets.size], false, outline(at, -1000.0, at, 1000.0)))
        }
    }

    /** What the sample's search knows, the town hall first. */
    val places: List<MapPlace> = listOf(
        place("Town Hall", 0.0, 40.0, 120.0),
        place("Central Station", -900.0, 300.0, 200.0),
        place("Canvas Museum", 350.0, 250.0, 100.0),
        place("Flexbox Market", 200.0, -300.0, 100.0),
        place("Render Bridge", 600.0, 0.0, 80.0),
        place("Entity Park", -750.0, -800.0, 400.0),
        place("Hitbox Stadium", -1500.0, 1100.0, 250.0),
        place("Harbour", 1900.0, -1500.0, 400.0),
        place("Lighthouse", 2700.0, 600.0, 60.0),
        MapPlace(NAME, "Gulf of Guinea", point(0.0, 0.0), GeoBox(point(0.0, -2600.0).latitude, point(0.0, 2800.0).latitude, point(-3300.0, 0.0).longitude, point(3500.0, 0.0).longitude)),
    )

    private fun place(name: String, east: Double, north: Double, half: Double): MapPlace {
        val low = point(east - half, north - half)
        val high = point(east + half, north + half)
        return MapPlace(name, NAME, point(east, north), GeoBox(low.latitude, high.latitude, low.longitude, high.longitude))
    }

    /** The places whose name or island holds every word of [text]. */
    fun find(text: String): List<MapPlace> {
        val words = text.lowercase().split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return places.filter { place -> words.all { it in "${place.name} ${place.detail}".lowercase() } }
    }
}

/**
 * A web server that is none: it answers a tile's address with what [picture] draws for the
 * tile (PNG bytes; `null` for a tile it does not have) and a search with [SampleTown]'s
 * places, in the words of a tile server and of Nominatim, cache headers included. The
 * desktop's `--sample` and the tests put it where [UrlHttp] goes, so that everything between
 * the servers and the screen is the real code.
 */
class SampleMapServer(private val picture: (TileId) -> ByteArray?) : MapHttp {
    /** The addresses asked for, in order. */
    val asked = ArrayList<String>()

    /** The headers of each request, as [asked]. */
    val sent = ArrayList<Map<String, String>>()

    /** Whether the connection is gone: every request fails. */
    @Volatile
    var offline = false

    /** A status every request is answered with instead (429, 503); 0 for the usual answers. */
    @Volatile
    var refusal = 0

    /** How long the server calls a tile fresh, in seconds; `null` to say nothing about it. */
    @Volatile
    var maxAge: Long? = 3_600

    /** Changes when the map does: a tile's `ETag` starts with it. */
    @Volatile
    var version = 1

    /** The tile addresses among [asked]. */
    val tilesAsked: List<String> get() = synchronized(this) { asked.filter { tile(it) != null } }

    /** The search addresses among [asked]. */
    val searchesAsked: List<String> get() = synchronized(this) { asked.filter { "/search?" in it } }

    override suspend fun get(url: String, headers: Map<String, String>): HttpAnswer {
        synchronized(this) {
            asked.add(url)
            sent.add(HashMap(headers))
        }
        if (offline) throw IOException("No connection")
        if (refusal != 0) return HttpAnswer(refusal, ByteArray(0))
        if ("/search?" in url) return search(url)
        val tile = tile(url) ?: return HttpAnswer(404, ByteArray(0))
        val etag = "\"$version-${tile.level}-${tile.x}-${tile.y}\""
        val about = HashMap<String, String>()
        about["etag"] = etag
        maxAge?.let { about["cache-control"] = "max-age=$it" }
        if (headers["If-None-Match"] == etag) return HttpAnswer(304, ByteArray(0), about)
        val bytes = picture(tile) ?: return HttpAnswer(404, ByteArray(0))
        return HttpAnswer(200, bytes, about)
    }

    private fun tile(url: String): TileId? {
        val match = TILE.find(url) ?: return null
        val (level, x, y) = match.destructured
        return TileId(level.toInt(), x.toInt(), y.toInt())
    }

    private fun search(url: String): HttpAnswer {
        val words = url.substringAfter("q=", "").substringBefore('&').let { URLDecoder.decode(it, "UTF-8") }
        val json = SampleTown.find(words).joinToString(",", "[", "]") { place ->
            val box = place.box
            val corners = if (box == null) "" else ""","boundingbox":["${box.south}","${box.north}","${box.west}","${box.east}"]"""
            """{"lat":"${place.point.latitude}","lon":"${place.point.longitude}","name":"${place.name}",""" +
                """"display_name":"${place.name}, ${place.detail}"$corners}"""
        }
        return HttpAnswer(200, json.toByteArray(Charsets.UTF_8), mapOf("content-type" to "application/json"))
    }

    private companion object {
        val TILE = Regex("/(\\d+)/(\\d+)/(\\d+)\\.png")
    }
}
