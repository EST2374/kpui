package dev.kpui.examples.apps.maps

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.time.Instant
import java.util.zip.GZIPOutputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong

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
 * tile (PNG bytes; `null` for a tile it does not have), a vector tile's address (`.pbf`) with
 * [SampleTown]'s own, any other address with the TileJSON that names those, and a search with
 * [SampleTown]'s places, in the words of a tile server, of Nominatim and of MOTIS, cache headers
 * included. The desktop's `--sample` and the tests put it where [UrlHttp] goes, so that
 * everything between the servers and the screen is the real code.
 */
class SampleMapServer(private val picture: (TileId) -> ByteArray? = { null }) : MapHttp {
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

    /** The TileJSON addresses among [asked]. */
    val describesAsked: List<String> get() = synchronized(this) { asked.filter { described(it) } }

    /** Whether vector tiles come gzipped when the request allows it, as OpenFreeMap sends them. */
    @Volatile
    var gzips = true

    /** The search addresses among [asked]. */
    val searchesAsked: List<String> get() = synchronized(this) { asked.filter { "/search?" in it } }

    /** The addresses among [asked] that wanted suggestions for words being typed. */
    val suggestionsAsked: List<String> get() = synchronized(this) { asked.filter { "/geocode?" in it } }

    /** The route addresses among [asked]. */
    val plansAsked: List<String> get() = synchronized(this) { asked.filter { "/plan?" in it } }

    /** The departure addresses among [asked]. */
    val departuresAsked: List<String> get() = synchronized(this) { asked.filter { "/stoptimes?" in it } }

    /** An answer every route request gets instead of the island's routes (a recorded one, in the tests). */
    @Volatile
    var planAnswer: String? = null

    /** How many minutes late the island's trams run, by their live data; 0 for none. */
    @Volatile
    var tramDelay = 3

    /** The runs that do not go today, by the names [SampleRoutes] gives them ([RouteLeg.trip]). */
    val cancelled: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Whether the island's operator has something to say: works on the bus's line, a lift out of order at the Town Hall. */
    @Volatile
    var notices = false

    /** What lines are called instead, by their usual names: some towns' have no numbers but long names. */
    @Volatile
    var lineNames: Map<String, String> = emptyMap()

    /** The addresses of single runs among [asked]. */
    val tripsAsked: List<String> get() = synchronized(this) { asked.filter { "/trip?" in it } }

    override suspend fun get(url: String, headers: Map<String, String>): HttpAnswer {
        synchronized(this) {
            asked.add(url)
            sent.add(HashMap(headers))
        }
        if (offline) throw IOException("No connection")
        if (refusal != 0) return HttpAnswer(refusal, ByteArray(0))
        if ("/search?" in url) return search(url)
        if ("/geocode?" in url) return geocode(url)
        if ("/plan?" in url) {
            val answer = planAnswer ?: SampleRoutes.plan(url, SampleRoutes.Today(tramDelay, cancelled.toSet(), notices, lineNames))
            return HttpAnswer(200, answer.toByteArray(Charsets.UTF_8), mapOf("content-type" to "application/json"))
        }
        if ("/trip?" in url) {
            val answer = SampleRoutes.trip(url, SampleRoutes.Today(tramDelay, cancelled.toSet(), notices, lineNames)) ?: return HttpAnswer(404, ByteArray(0))
            return HttpAnswer(200, answer.toByteArray(Charsets.UTF_8), mapOf("content-type" to "application/json"))
        }
        if ("/stoptimes?" in url) {
            return HttpAnswer(200, SampleRoutes.departures(url, SampleRoutes.Today(tramDelay, cancelled.toSet(), notices, lineNames)).toByteArray(Charsets.UTF_8), mapOf("content-type" to "application/json"))
        }
        if (described(url)) {
            val about = HashMap<String, String>()
            about["content-type"] = "application/json"
            maxAge?.let { about["cache-control"] = "max-age=$it" }
            return HttpAnswer(200, SampleVectorTiles.describe(url).toByteArray(Charsets.UTF_8), about)
        }
        val tile = tile(url) ?: return HttpAnswer(404, ByteArray(0))
        val etag = "\"$version-${tile.level}-${tile.x}-${tile.y}\""
        val about = HashMap<String, String>()
        about["etag"] = etag
        maxAge?.let { about["cache-control"] = "max-age=$it" }
        if (headers["If-None-Match"] == etag) return HttpAnswer(304, ByteArray(0), about)
        if (url.endsWith(".pbf")) {
            val plain = SampleVectorTiles.tile(tile) ?: return HttpAnswer(404, ByteArray(0))
            if (!gzips || headers["Accept-Encoding"]?.contains("gzip") != true) return HttpAnswer(200, plain, about)
            val packed = ByteArrayOutputStream()
            GZIPOutputStream(packed).use { it.write(plain) }
            return HttpAnswer(200, packed.toByteArray(), about)
        }
        val bytes = picture(tile) ?: return HttpAnswer(404, ByteArray(0))
        return HttpAnswer(200, bytes, about)
    }

    // A TileJSON's address is one that names no tile, no search and no route.
    private fun described(url: String): Boolean = tile(url) == null && "/search?" !in url && "/plan?" !in url && '?' !in url && !url.endsWith(".png")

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

    // What the words may become, as MOTIS says it: their last one may be half typed.
    private fun geocode(url: String): HttpAnswer {
        val words = url.substringAfter("text=", "").substringBefore('&').let { URLDecoder.decode(it, "UTF-8") }
        val json = SampleTown.places.filter { it.matches(words) }.joinToString(",", "[", "]") { place ->
            val stop = "Station" in place.name
            val about = if (stop) "\"type\":\"STOP\",\"modes\":[\"BUS\",\"SUBURBAN\",\"SUBWAY\"]" else "\"type\":\"PLACE\",\"category\":\"none\""
            "{$about,\"tokens\":[],\"name\":\"${place.name}\",\"id\":\"${place.name}\",\"lat\":${place.point.latitude},\"lon\":${place.point.longitude}," +
                "\"areas\":[{\"name\":\"${place.detail}\",\"adminLevel\":8,\"matched\":false,\"unique\":true,\"default\":true}],\"score\":0}"
        }
        return HttpAnswer(200, json.toByteArray(Charsets.UTF_8), mapOf("content-type" to "application/json"))
    }

    private companion object {
        val TILE = Regex("/(\\d+)/(\\d+)/(\\d+)\\.(?:png|pbf)")
    }
}

/**
 * The island's public transport, answering as MOTIS would (Transitous's `plan`): tram 1 along
 * Element Avenue from west to east, bus 7 along View Street from north to south, every ten
 * minutes, a stop every 300 metres. A route walks to the tram at the start's column, rides to
 * the Town Hall, changes to the bus and rides to the end's row, then walks; a second one leaves
 * ten minutes later; a walk all the way is offered when the places are less than three
 * kilometres apart. The tram's departures carry [SampleMapServer.tramDelay] minutes of live
 * delay, so that the list and the details show what a late line looks like. As MOTIS does, it
 * leaves out the ways by a run that is cancelled, and tells about the run itself when asked
 * ([trip]).
 */
internal object SampleRoutes {
    private const val STOP_EVERY = 300.0

    // What the name of a whole run begins with, as [departures] gives it.
    private const val RUN = "run"
    private const val WALK_SPEED = 1.3
    private const val RIDE_SPEED = 8.0

    /** How the lines run today: the trams' [delay] in minutes, the runs [cancelled], whether there are [notices], and the lines' other [names]. */
    class Today(
        val delay: Int = 0,
        val cancelled: Set<String> = emptySet(),
        val notices: Boolean = false,
        val names: Map<String, String> = emptyMap(),
    ) {
        fun name(line: String): String = names[line] ?: line
    }

    private const val WORKS = "[{\"cause\":\"CONSTRUCTION\",\"effect\":\"MODIFIED_SERVICE\",\"headerText\":\"Bus 7: works on View Street\"," +
        "\"descriptionText\":\"<p>The bus goes by Harbour Road between Town Hall &amp; Harbour.<br><br>It may take 5&#160;minutes longer.</p>\"," +
        "\"url\":\"https://transport.example/works\",\"impactPeriod\":[{\"start\":\"2026-01-01T00:00:00Z\",\"end\":\"1970-01-01T00:00:00Z\"}]}]"
    private const val LIFT = "[{\"cause\":\"TECHNICAL_PROBLEM\",\"effect\":\"ACCESSIBILITY_ISSUE\",\"headerText\":\"Town Hall: the lift is out of order\"}]"

    fun plan(url: String, today: Today): String {
        val query = url.substringAfter('?').split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        val from = point(query["fromPlace"]) ?: return "{\"error\":\"fromPlace missing\"}"
        val to = point(query["toPlace"]) ?: return "{\"error\":\"toPlace missing\"}"
        // A page before or after an earlier answer: MOTIS's cursors name a moment in seconds.
        val cursor = query["pageCursor"]?.takeIf { it.isNotEmpty() }
        val turn = cursor?.substringAfter('|')?.toLongOrNull()?.times(1000)
        val time = when {
            turn != null && cursor.startsWith("EARLIER") -> turn - 1_200_000L
            turn != null -> turn
            else -> query["time"]?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: System.currentTimeMillis()
        }
        val arriveBy = cursor == null && query["arriveBy"] == "true"
        val direct = query["directModes"] ?: "WALK"
        val transit = query["transitModes"] != ""
        val a = metres(from)
        val b = metres(to)
        val itineraries = ArrayList<String>()
        if (transit) {
            for (wave in 0..1) ride(from, to, a, b, time, arriveBy, wave, today)?.let(itineraries::add)
        }
        val directs = ArrayList<String>()
        val straight = hypot(b.first - a.first, b.second - a.second)
        val speed = when (direct) {
            "BIKE" -> 4.5
            "CAR" -> 11.0
            else -> WALK_SPEED
        }
        if (cursor == null && (!transit || straight < 3000)) {
            val seconds = (straight * 1.25 / speed).roundToLong()
            val start = if (arriveBy) time - seconds * 1000 else time
            val mode = if (!transit) direct else "WALK"
            val leg = leg(mode, place("START", from), place("END", to), start, start + seconds * 1000, listOf(from, to), distance = straight * 1.25)
            directs.add(itinerary(listOf(leg), start, start + seconds * 1000, 0))
        }
        // The page before ends where this one starts; the next starts ten minutes after its last.
        val first = if (arriveBy) time - 1_200_000L else time
        val earlier = if (transit) "EARLIER|${first / 1000}" else ""
        val later = if (transit) "LATER|${(first + 1_200_000L) / 1000}" else ""
        return "{\"requestParameters\":{},\"debugOutput\":{},\"from\":${place("START", from)},\"to\":${place("END", to)}," +
            "\"direct\":[${directs.joinToString(",")}],\"itineraries\":[${itineraries.joinToString(",")}],\"previousPageCursor\":\"$earlier\",\"nextPageCursor\":\"$later\"}"
    }

    /**
     * What leaves the stops within the radius asked for (MOTIS's `stoptimes`): the tram and the
     * bus of [plan] both ways, and train S1 at the Central Station every half hour. Every fifth
     * bus is cancelled.
     */
    fun departures(url: String, today: Today): String {
        val query = url.substringAfter('?').split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        val center = point(query["center"])?.let(::metres) ?: return "{\"error\":\"center missing\"}"
        val radius = query["radius"]?.toDoubleOrNull() ?: 0.0
        val count = query["n"]?.toIntOrNull() ?: 10
        val from = query["pageCursor"]?.substringAfter('|')?.toLongOrNull()?.times(1000)
            ?: query["time"]?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: System.currentTimeMillis()
        val found = ArrayList<Pair<Long, String>>()

        fun line(east: Double, north: Double, every: Long, offset: Int, mode: String, name: String, color: String, headsign: String, track: String, minute: Int, late: Int = 0) {
            if (hypot(east - center.first, north - center.second) > radius) return
            var turn = from / every - 1
            // The bus's works, and the lift where one changes to it.
            val about = listOfNotNull(WORKS.takeIf { mode == "BUS" }, LIFT.takeIf { east == 0.0 && north == 0.0 })
            val said = about.joinToString(",") { it.removeSurrounding("[", "]") }.takeIf { today.notices && it.isNotEmpty() }?.let { "[$it]" }
            repeat(count + 2) {
                val planned = turn * every + offset * 60_000L % every
                val time = planned + late * 60_000L
                if (time >= from) {
                    val stop = place(stopName(east, north), SampleTown.point(east, north), departure = time, scheduledDeparture = planned, track = track, alerts = said)
                    val off = mode == "BUS" && turn % 5 == 3L
                    // The run began [minute] minutes before it calls here.
                    val trip = "$RUN|$mode|$headsign|${planned - minute * 60_000L}"
                    found.add(
                        time to "{\"place\":$stop,\"mode\":\"$mode\",\"realTime\":${late > 0},\"headsign\":\"$headsign\",\"displayName\":\"${today.name(name)}\"," +
                            "\"routeShortName\":\"${today.name(name)}\",\"routeColor\":\"$color\",\"routeTextColor\":\"ffffff\",\"tripId\":\"$trip\",\"cancelled\":$off,\"tripCancelled\":$off}",
                    )
                }
                turn++
            }
        }
        for (step in -9..10) {
            line(step * STOP_EVERY, 0.0, 600_000L, step + 12, "TRAM", "1", "c0392b", "Lighthouse", "1", step + 9, late = today.delay)
            line(step * STOP_EVERY, 0.0, 600_000L, 16 - step, "TRAM", "1", "c0392b", "West Beach", "2", 10 - step)
        }
        for (step in -7..7) {
            line(0.0, step * STOP_EVERY, 600_000L, 15 - step, "BUS", "7", "6a3d9a", "Harbour", "4", 7 - step)
            line(0.0, step * STOP_EVERY, 600_000L, step + 11, "BUS", "7", "6a3d9a", "Hitbox Stadium", "3", step + 7)
        }
        line(-900.0, 300.0, 1_800_000L, 8, "SUBURBAN", "S1", "2c6fb0", "North Shore", "1", 4)
        line(-900.0, 300.0, 1_800_000L, 23, "SUBURBAN", "S1", "2c6fb0", "West Beach", "2", 4)
        found.sortBy { it.first }
        // A page ends with a minute, so that the next one starts without a gap or a double.
        val end = found.getOrNull(count - 1)?.first ?: found.lastOrNull()?.first ?: from
        val page = found.filter { it.first <= end }
        val later = if (page.isEmpty()) "" else "LATER|${end / 1000 + 1}"
        return "{\"stopTimes\":[${page.joinToString(",") { it.second }}],\"previousPageCursor\":\"\",\"nextPageCursor\":\"$later\"}"
    }

    // Walk to the tram, tram to the Town Hall, bus to the end's row, walk to the end.
    private fun ride(from: GeoPoint, to: GeoPoint, a: Pair<Double, Double>, b: Pair<Double, Double>, time: Long, arriveBy: Boolean, wave: Int, today: Today): String? {
        val boardX = snap(a.first)
        val alightY = snap(b.second)
        val board = SampleTown.point(boardX, 0.0)
        val alight = SampleTown.point(0.0, alightY)
        val walkIn = (abs(a.first - boardX) + abs(a.second)) / WALK_SPEED
        val tram = abs(boardX) / RIDE_SPEED
        val bus = abs(alightY) / RIDE_SPEED
        val walkOut = (abs(b.first) + abs(b.second - alightY)) / WALK_SPEED
        val total = walkIn + tram + 120 + bus + walkOut
        // Departures every ten minutes, the first after the time asked for.
        // A few minutes to spare for the waits at the stops.
        val base = if (arriveBy) time - (total * 1000).roundToLong() - 240_000L - 600_000L * (1 - wave) else time + 600_000L * wave
        val t = (base / 60_000L) * 60_000L
        val walk1End = t + (walkIn * 1000).roundToLong()
        val tramStart = ((walk1End + 59_999L) / 60_000L) * 60_000L
        val tramEnd = tramStart + (tram * 1000).roundToLong().coerceAtLeast(60_000L)
        val late = today.delay * 60_000L
        // The bus waits for nobody: the change is planned after the tram as it runs today.
        val busStart = ((tramEnd + late + 120_000L + 59_999L) / 60_000L) * 60_000L
        val busEnd = busStart + (bus * 1000).roundToLong().coerceAtLeast(60_000L)
        if (tramName(boardX, tramStart) in today.cancelled || busName(alightY, busStart) in today.cancelled) return null
        val end = busEnd + (walkOut * 1000).roundToLong()
        val boardStop = stopName(boardX, 0.0)
        val alightStop = stopName(0.0, alightY)
        val legs = listOf(
            leg("WALK", place("START", from), place(boardStop, board, departure = tramStart + late, scheduledDeparture = tramStart, track = "1"), t, walk1End, listOf(from, SampleTown.point(boardX, a.second), board), distance = walkIn * WALK_SPEED),
            tram(boardX, tramStart, today),
            leg("WALK", place("Town Hall", hall, arrival = tramEnd + late, track = "2"), place("Town Hall", hall, departure = busStart, track = "4"), tramEnd + late, busStart, listOf(hall, hall), distance = 40.0),
            bus(alightY, busStart, today),
            leg("WALK", place(alightStop, alight, arrival = busEnd), place("END", to), busEnd, end, listOf(alight, SampleTown.point(b.first, alightY), to), distance = walkOut * WALK_SPEED),
        )
        return itinerary(legs, t, end, 1)
    }

    // The name of a run says all there is to know about it: the line, when it leaves by the
    // timetable, and the stop on Element Avenue or View Street it comes from or goes to.
    private fun tramName(boardX: Double, start: Long) = "tram|$start|${boardX.toInt()}"

    private fun busName(alightY: Double, start: Long) = "bus|$start|${alightY.toInt()}"

    private val hall get() = SampleTown.point(0.0, 0.0)

    private fun tram(boardX: Double, start: Long, today: Today): String {
        val end = start + (abs(boardX) / RIDE_SPEED * 1000).roundToLong().coerceAtLeast(60_000L)
        val late = today.delay * 60_000L
        val name = tramName(boardX, start)
        return leg(
            "TRAM", place(stopName(boardX, 0.0), SampleTown.point(boardX, 0.0), departure = start + late, scheduledDeparture = start, track = "1"),
            place("Town Hall", hall, arrival = end + late, scheduledArrival = end, track = "2", alerts = LIFT.takeIf { today.notices }),
            start + late, end + late, line(boardX, 0.0, 0.0, 0.0), scheduledStart = start, scheduledEnd = end,
            realTime = today.delay > 0, line = today.name("1"), color = "c0392b", headsign = if (boardX < 0) "Lighthouse" else "Central Station",
            stops = between(boardX, 0.0, 0.0, 0.0, start + late, end + late), trip = name, cancelled = name in today.cancelled,
        )
    }

    private fun bus(alightY: Double, start: Long, today: Today): String {
        val end = start + (abs(alightY) / RIDE_SPEED * 1000).roundToLong().coerceAtLeast(60_000L)
        val name = busName(alightY, start)
        return leg(
            "BUS", place("Town Hall", hall, departure = start, track = "4", alerts = LIFT.takeIf { today.notices }),
            place(stopName(0.0, alightY), SampleTown.point(0.0, alightY), arrival = end),
            start, end, line(0.0, 0.0, 0.0, alightY), line = today.name("7"), color = "6a3d9a",
            headsign = if (alightY < 0) "Harbour" else "Hitbox Stadium", stops = between(0.0, 0.0, 0.0, alightY, start, end),
            trip = name, cancelled = name in today.cancelled, alerts = WORKS.takeIf { today.notices },
        )
    }

    /** How one run is doing (MOTIS's `trip`), named as [plan] names it; `null` for a name it never gave. */
    fun trip(url: String, today: Today): String? {
        val name = URLDecoder.decode(url.substringAfter("tripId=", "").substringBefore('&'), "UTF-8").split('|')
        if (name[0] == RUN) return wholeRun(name, today)
        val start = name.getOrNull(1)?.toLongOrNull() ?: return null
        val stop = name.getOrNull(2)?.toDoubleOrNull() ?: return null
        val run = if (name[0] == "tram") tram(stop, start, today) else bus(stop, start, today)
        return itinerary(listOf(run), start, start, 0)
    }

    // A run of [departures] from its first stop to its last, a stop every minute; the train has
    // two each side of the Central Station, two minutes apart.
    private fun wholeRun(name: List<String>, today: Today): String? {
        val mode = name.getOrNull(1) ?: return null
        val headsign = name.getOrNull(2) ?: return null
        val start = name.getOrNull(3)?.toLongOrNull() ?: return null
        val back = headsign == "West Beach" || headsign == "Harbour"
        val way = when (mode) {
            "TRAM" -> (-9..10).map { it * STOP_EVERY to 0.0 }
            "BUS" -> (-7..7).map { 0.0 to it * STOP_EVERY }
            else -> (-2..2).map { -900.0 to 300.0 + it * 700.0 }
        }.let { if (back) it.reversed() else it }
        val pace = if (mode == "SUBURBAN") 120_000L else 60_000L
        val late = if (mode == "TRAM" && !back) today.delay * 60_000L else 0L
        val off = mode == "BUS" && Math.floorMod(Math.floorDiv(start, 600_000L), 5L) == 3L
        val track = if (mode == "BUS") (if (back) "4" else "3") else if (back) "2" else "1"
        val calls = way.mapIndexed { index, (east, north) ->
            val at = start + index * pace
            place(
                if (mode == "SUBURBAN" && north != 300.0) "S1 halt ${(north / 100).toInt()}" else stopName(east, north), SampleTown.point(east, north),
                arrival = (at + late).takeIf { index > 0 }, scheduledArrival = at.takeIf { index > 0 },
                departure = (at + late).takeIf { index < way.lastIndex }, scheduledDeparture = at.takeIf { index < way.lastIndex }, track = track,
            )
        }
        val end = start + way.lastIndex * pace
        val first = way.first()
        val last = way.last()
        val run = leg(
            mode, calls.first(), calls.last(), start + late, end + late, line(first.first, first.second, last.first, last.second),
            scheduledStart = start, scheduledEnd = end, realTime = late > 0,
            line = today.name(if (mode == "TRAM") "1" else if (mode == "BUS") "7" else "S1"), color = if (mode == "TRAM") "c0392b" else if (mode == "BUS") "6a3d9a" else "2c6fb0",
            headsign = headsign, stops = calls.subList(1, calls.lastIndex), trip = name.joinToString("|"), cancelled = off,
        )
        return itinerary(listOf(run), start, start, 0)
    }

    private fun snap(metres: Double): Double = Math.round(metres / STOP_EVERY) * STOP_EVERY

    private fun stopName(east: Double, north: Double): String {
        val near = SampleTown.places.filter { it.name != SampleTown.NAME }.minByOrNull { hypot(metres(it.point).first - east, metres(it.point).second - north) }
        if (near != null && hypot(metres(near.point).first - east, metres(near.point).second - north) < 250) return near.name
        return if (north == 0.0) "Element Avenue ${(east / STOP_EVERY).toInt()}" else "View Street ${(north / STOP_EVERY).toInt()}"
    }

    private fun line(x1: Double, y1: Double, x2: Double, y2: Double): List<GeoPoint> {
        val steps = (hypot(x2 - x1, y2 - y1) / 50.0).toInt().coerceAtLeast(1)
        return (0..steps).map { SampleTown.point(x1 + (x2 - x1) * it / steps, y1 + (y2 - y1) * it / steps) }
    }

    // The stops a line passes, without the first and the last.
    private fun between(x1: Double, y1: Double, x2: Double, y2: Double, start: Long, end: Long): List<String> {
        val count = (hypot(x2 - x1, y2 - y1) / STOP_EVERY).toInt()
        return (1 until count).map { i ->
            val f = i.toDouble() / count
            val x = x1 + (x2 - x1) * f
            val y = y1 + (y2 - y1) * f
            val at = start + ((end - start) * f).roundToLong() / 60_000L * 60_000L
            place(stopName(x, y), SampleTown.point(x, y), arrival = at, departure = at)
        }
    }

    private fun metres(point: GeoPoint): Pair<Double, Double> = Pair(point.longitude * 111_320.0, point.latitude * 111_320.0)

    private fun point(text: String?): GeoPoint? {
        val parts = text?.split(',') ?: return null
        val latitude = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
        val longitude = parts.getOrNull(1)?.toDoubleOrNull() ?: return null
        return GeoPoint(latitude, longitude)
    }

    private fun time(millis: Long?): String? = millis?.let { "\"${Instant.ofEpochMilli(it)}\"" }

    private fun place(
        name: String,
        at: GeoPoint,
        arrival: Long? = null,
        scheduledArrival: Long? = arrival,
        departure: Long? = null,
        scheduledDeparture: Long? = departure,
        track: String? = null,
        alerts: String? = null,
    ): String {
        val fields = ArrayList<String>()
        alerts?.let { fields.add("\"alerts\":$it") }
        fields.add("\"name\":\"$name\"")
        fields.add("\"lat\":${at.latitude}")
        fields.add("\"lon\":${at.longitude}")
        time(arrival)?.let { fields.add("\"arrival\":$it") }
        time(scheduledArrival)?.let { fields.add("\"scheduledArrival\":$it") }
        time(departure)?.let { fields.add("\"departure\":$it") }
        time(scheduledDeparture)?.let { fields.add("\"scheduledDeparture\":$it") }
        track?.let {
            fields.add("\"track\":\"$it\"")
            fields.add("\"scheduledTrack\":\"$it\"")
        }
        return fields.joinToString(",", "{", "}")
    }

    private fun leg(
        mode: String,
        from: String,
        to: String,
        start: Long,
        end: Long,
        path: List<GeoPoint>,
        scheduledStart: Long = start,
        scheduledEnd: Long = end,
        realTime: Boolean = false,
        line: String? = null,
        color: String? = null,
        headsign: String? = null,
        stops: List<String> = emptyList(),
        distance: Double? = null,
        trip: String? = null,
        cancelled: Boolean = false,
        alerts: String? = null,
    ): String {
        val fields = ArrayList<String>()
        fields.add("\"mode\":\"$mode\"")
        fields.add("\"from\":$from")
        fields.add("\"to\":$to")
        fields.add("\"duration\":${(end - start) / 1000}")
        fields.add("\"startTime\":${time(start)}")
        fields.add("\"endTime\":${time(end)}")
        fields.add("\"scheduledStartTime\":${time(scheduledStart)}")
        fields.add("\"scheduledEndTime\":${time(scheduledEnd)}")
        fields.add("\"realTime\":$realTime")
        fields.add("\"scheduled\":${line != null}")
        fields.add("\"cancelled\":$cancelled")
        trip?.let { fields.add("\"tripId\":\"$it\"") }
        alerts?.let { fields.add("\"alerts\":$it") }
        distance?.let { fields.add("\"distance\":${Math.round(it)}") }
        fields.add("\"legGeometry\":{\"points\":\"${Polyline.encode(path).replace("\\", "\\\\")}\",\"precision\":6,\"length\":${path.size}}")
        if (line != null) {
            fields.add("\"routeShortName\":\"$line\"")
            fields.add("\"agencyName\":\"Null Island Transport\"")
            color?.let { fields.add("\"routeColor\":\"$it\",\"routeTextColor\":\"ffffff\"") }
            headsign?.let { fields.add("\"headsign\":\"$it\"") }
            fields.add("\"intermediateStops\":[${stops.joinToString(",")}]")
        }
        return fields.joinToString(",", "{", "}")
    }

    private fun itinerary(legs: List<String>, start: Long, end: Long, transfers: Int): String =
        "{\"duration\":${(end - start) / 1000},\"startTime\":${time(start)},\"endTime\":${time(end)},\"transfers\":$transfers,\"legs\":[${legs.joinToString(",")}]}"
}
