package dev.kpui.examples.apps.maps

import dev.kpui.Color
import dev.kpui.examples.apps.weather.Json
import dev.kpui.rgb
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

/** How a route may go: by public transport (with walks to and from the stops), or only on foot, by bike or by car. */
enum class TravelMode(val label: String) {
    Transit("Transit"),
    Walk("Walk"),
    Bike("Bike"),
    Car("Car"),
}

/** What the time of a route means. */
enum class TimeMode(val label: String) {
    /** Leave now: the time is the clock's when the routes are asked for. */
    Now("Now"),

    /** Leave at the time chosen. */
    DepartAt("Depart at"),

    /** Be there by the time chosen. */
    ArriveBy("Arrive by"),
}

/** What a leg of a route is travelled with: walking, a vehicle of one's own, or a line of public transport. */
enum class LegMode(val label: String, val transit: Boolean = true) {
    Walk("Walk", transit = false),
    Bike("Bike", transit = false),
    Car("Car", transit = false),
    HighSpeedRail("High-speed train"),
    LongDistance("Train"),
    NightRail("Night train"),
    RegionalRail("Regional train"),
    Suburban("Suburban train"),
    Subway("Underground"),
    Tram("Tram"),
    Bus("Bus"),
    Coach("Coach"),
    Ferry("Ferry"),
    Lift("Cable car"),
    Other("Line"),
    ;

    /** The colour of a line that names none: one per kind, calm enough to carry white type. */
    val color: Color
        get() = when (this) {
            Walk -> rgb(0x5F6B73)
            Bike -> rgb(0x2E7D5B)
            Car -> rgb(0x3B5BA9)
            HighSpeedRail, LongDistance, NightRail -> rgb(0x9A1B2F)
            RegionalRail, Suburban -> rgb(0x2C6FB0)
            Subway -> rgb(0x1D4F91)
            Tram -> rgb(0xC0392B)
            Bus, Coach -> rgb(0x6A3D9A)
            Ferry -> rgb(0x0E7C86)
            Lift, Other -> rgb(0x4E5A62)
        }

    /** What MOTIS calls this mode, where it has several names the plainest: [of] reads it back. */
    internal val motis: String
        get() = when (this) {
            Walk -> "WALK"
            Bike -> "BIKE"
            Car -> "CAR"
            HighSpeedRail -> "HIGHSPEED_RAIL"
            LongDistance -> "LONG_DISTANCE"
            NightRail -> "NIGHT_RAIL"
            RegionalRail -> "REGIONAL_RAIL"
            Suburban -> "SUBURBAN"
            Subway -> "SUBWAY"
            Tram -> "TRAM"
            Bus -> "BUS"
            Coach -> "COACH"
            Ferry -> "FERRY"
            Lift -> "AERIAL_LIFT"
            Other -> "OTHER"
        }

    companion object {
        /** The mode MOTIS names [name]; [Other] for one this app does not know. */
        fun of(name: String?): LegMode = when (name) {
            "WALK" -> Walk
            "BIKE", "BIKE_SHARING", "BIKE_TO_PARK", "SCOOTER_SHARING" -> Bike
            "CAR", "CAR_PARKING", "CAR_DROPOFF", "CAR_SHARING", "CAR_HAILING", "RIDE_SHARING", "FLEX", "ODM" -> Car
            "HIGHSPEED_RAIL" -> HighSpeedRail
            "LONG_DISTANCE", "RAIL" -> LongDistance
            "NIGHT_RAIL" -> NightRail
            "REGIONAL_FAST_RAIL", "REGIONAL_RAIL" -> RegionalRail
            "SUBURBAN", "METRO" -> Suburban
            "SUBWAY" -> Subway
            "TRAM", "CABLE_CAR" -> Tram
            "BUS", "TROLLEYBUS" -> Bus
            "COACH" -> Coach
            "FERRY" -> Ferry
            "AERIAL_LIFT", "FUNICULAR" -> Lift
            else -> Other
        }
    }
}

/**
 * A stop on a route, or its start or end: [name], where it is, the platform or track
 * ([track], the one planned in [scheduledTrack] when it changed) and the times, each in
 * milliseconds since 1970 as it now stands and as the timetable has it. A time is `null` where
 * the stop has none (no arrival at the first stop of a leg). [alerts] is what the operators say
 * about the stop, every line's that calls there.
 */
class RouteStop(
    val name: String,
    val point: GeoPoint,
    val track: String? = null,
    val scheduledTrack: String? = null,
    val arrival: Long? = null,
    val scheduledArrival: Long? = null,
    val departure: Long? = null,
    val scheduledDeparture: Long? = null,
    val cancelled: Boolean = false,
    val alerts: List<ServiceAlert> = emptyList(),
) {
    /** Whether the platform is not the one the timetable names. */
    val trackChanged: Boolean get() = track != null && scheduledTrack != null && track != scheduledTrack
}

/**
 * One leg of a route: a walk, a ride on a line, a drive. For a line, [line] is its short name
 * ("U4", "RJX 636"), [lineColor] and [lineText] its colours where the timetable names them,
 * [headsign] where it goes and [stops] the stops it passes without the first and the last.
 * [path] is the way on the map. [realTime] says that the times come from the operator's live
 * data rather than the timetable alone. [trip] is the server's name for the run of the vehicle
 * on that day, to ask how it is doing ([RouteSource.trip]), and [alerts] what the operator says
 * about it; which of them count for this ride is in [notices].
 */
class RouteLeg(
    val mode: LegMode,
    val from: RouteStop,
    val to: RouteStop,
    val start: Long,
    val end: Long,
    val scheduledStart: Long,
    val scheduledEnd: Long,
    val realTime: Boolean = false,
    val line: String? = null,
    val lineName: String? = null,
    val lineColor: Color? = null,
    val lineText: Color? = null,
    val headsign: String? = null,
    val agency: String? = null,
    val distance: Double? = null,
    val stops: List<RouteStop> = emptyList(),
    val path: List<GeoPoint> = emptyList(),
    val cancelled: Boolean = false,
    val trip: String? = null,
    val alerts: List<ServiceAlert> = emptyList(),
) {
    /** What the operators say about the line and the ride's two stops while it lasts. */
    val notices: Notices by lazy { Notices.of(this) }

    /** How long the leg takes, in milliseconds. */
    val duration: Long get() = end - start

    /** How late the leg leaves, in whole minutes; 0 when on time or early, or without live data. */
    val delayMinutes: Int get() = if (realTime) max(0L, (start - scheduledStart) / 60_000L).toInt() else 0

    /** How late the leg arrives, in whole minutes. */
    val arrivalDelayMinutes: Int get() = if (realTime) max(0L, (end - scheduledEnd) / 60_000L).toInt() else 0

    /** The colour the leg is drawn and labelled in: the line's own, else its kind's. */
    val color: Color get() = lineColor ?: mode.color

    /** The colour of type on [color]. */
    val textColor: Color get() = lineText ?: Color.White

    // The path in the projection's square, worked out once: the map draws it in every frame.
    internal val mercatorX: DoubleArray by lazy { DoubleArray(path.size) { Mercator.x(path[it].longitude) } }
    internal val mercatorY: DoubleArray by lazy { DoubleArray(path.size) { Mercator.y(path[it].latitude) } }
}

/** One way from the start to the end: its [legs], when it leaves and arrives, and how often one changes. */
class Itinerary(val legs: List<RouteLeg>, val start: Long, val end: Long, val transfers: Int) {
    /** How long it takes, in milliseconds. */
    val duration: Long get() = end - start

    /** The minutes spent walking, all legs together. */
    val walkMinutes: Int get() = (legs.filter { it.mode == LegMode.Walk }.sumOf { it.duration } / 60_000L).toInt()

    /** The legs on a line, in order. */
    val rides: List<RouteLeg> get() = legs.filter { it.mode.transit }

    /** Whether nothing but the one way of getting there is used: a walk, a ride by bike, a drive. */
    val direct: Boolean get() = rides.isEmpty()

    /** Whether any leg was cancelled. */
    val cancelled: Boolean get() = legs.any { it.cancelled }

    /** Whether any time comes from live data. */
    val realTime: Boolean get() = legs.any { it.realTime }

    /** What the whole route covers on the map; `null` without a single point. */
    val box: GeoBox?
        get() {
            var south = 90.0
            var north = -90.0
            var west = 180.0
            var east = -180.0
            var any = false
            for (leg in legs) {
                for (point in leg.path + listOf(leg.from.point, leg.to.point)) {
                    any = true
                    south = min(south, point.latitude)
                    north = max(north, point.latitude)
                    west = min(west, point.longitude)
                    east = max(east, point.longitude)
                }
            }
            return if (any) GeoBox(south, north, west, east) else null
        }
}

/**
 * What a route server found: the ways by [transit] and the ones without it ([direct]: walking
 * all the way, a drive). [earlier] and [later] are the server's cursors for the page of
 * connections before and after these; `null` where it gave none.
 */
class RoutePlan(
    val transit: List<Itinerary>,
    val direct: List<Itinerary>,
    val earlier: String? = null,
    val later: String? = null,
) {
    /** All of them, as the list shows them. */
    val all: List<Itinerary> get() = transit + direct
}

/**
 * A route to look for: from [from] to [to], at [time] (milliseconds) as [timeMode] says, by
 * [travel]; with a [cursor] from an earlier answer, the page before or after it instead.
 */
data class RouteRequest(
    val from: GeoPoint,
    val to: GeoPoint,
    val time: Long,
    val timeMode: TimeMode = TimeMode.Now,
    val travel: TravelMode = TravelMode.Transit,
    val cursor: String? = null,
)

/** A route server's answer was a refusal or not an answer: [message] says it in words for the user. */
class RouteException(message: String) : IOException(message)

/** Finds routes. */
interface RouteSource {
    /** Whom the routes are owed to, for the line under them. */
    val credit: String

    /** The page that names the timetables the routes come from; `null` for none. */
    val sources: String?

    /** The routes [request] asks for; throws [IOException] when no answer comes or the server refuses. */
    suspend fun plan(request: RouteRequest): RoutePlan

    /**
     * What leaves the stop at [stop] from [time] (milliseconds) on, soonest first; with a
     * [cursor] from an earlier answer, the page after it. Throws as [plan] does.
     */
    suspend fun departures(stop: GeoPoint, time: Long, cursor: String? = null): DepartureBoard

    /**
     * How the run named [id] ([RouteLeg.trip]) is doing, from its first stop to its last;
     * `null` where the server does not know it. Throws as [plan] does.
     */
    suspend fun trip(id: String): RouteLeg? = null
}

/**
 * Routes from [Transitous](https://transitous.org), the community's MOTIS server over the
 * timetables of Europe's operators (and more), at [base]. Its
 * [usage policy](https://transitous.org/api/) shapes this class:
 *
 * - **For free and open-source apps only, not commercial ones**: kpui is under the Apache
 *   licence and sells nothing.
 * - **The app names itself** with a contact, through [http]'s User-Agent ([MapDefaults.USER_AGENT]).
 * - **Light on their resources.** The policy asks apps above 720 routes a day, or with many
 *   users and automated requests, to talk to the team first. Routes are asked for only when
 *   the user asked (both ends chosen, the time or the way changed, a stop tapped), never per
 *   key and never ahead; the same question is answered from memory for [KEEP_MILLIS], and
 *   requests wait [GAP_MILLIS] after the one before.
 *   A journey asks again for its own route's live data ([Journey]), and for single runs
 *   ([trip]) only when the answer has the route no longer.
 * - **The sources are credited**: the list of routes links to [sources] and the settings to
 *   the page for donations, as the policy asks; OpenStreetMap's credit is on the map anyway.
 *
 * Everything else stays as MOTIS's defaults have it (900 s of walking to and from the stops,
 * live data where there is some).
 */
class Transitous(
    private val base: String,
    private val http: MapHttp,
    private val language: String = Locale.getDefault().language,
    private val clock: () -> Long = System::currentTimeMillis,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) : RouteSource {
    override val credit: String = "Routes by Transitous, from the timetables of its sources"

    override val sources: String = SOURCES

    private val line = Mutex()
    private var last = Long.MIN_VALUE

    // The last answers by their address, with when they came.
    private val plans = Answers(::read)
    private val boards = Answers(::readDepartures)
    private val trips = Answers(::readTrip)

    /** How many requests went to the server, for the tests. */
    var requests = 0
        private set

    /** The address [request] is asked with. */
    fun address(request: RouteRequest): String {
        val time = Instant.ofEpochMilli(request.time / 60_000L * 60_000L).toString()
        val query = StringBuilder(base.trimEnd('/')).append("/api/v5/plan")
        query.append("?fromPlace=").append(request.from.plain())
        query.append("&toPlace=").append(request.to.plain())
        query.append("&time=").append(URLEncoder.encode(time, "UTF-8"))
        if (request.timeMode == TimeMode.ArriveBy) query.append("&arriveBy=true")
        when (request.travel) {
            TravelMode.Transit -> query.append("&transitModes=TRANSIT&directModes=WALK")
            // No transit at all: only the way of one's own, and a longer one than a walk to a stop.
            TravelMode.Walk -> query.append("&transitModes=&directModes=WALK&maxDirectTime=").append(MAX_DIRECT_SECONDS)
            TravelMode.Bike -> query.append("&transitModes=&directModes=BIKE&maxDirectTime=").append(MAX_DIRECT_SECONDS)
            TravelMode.Car -> query.append("&transitModes=&directModes=CAR&maxDirectTime=").append(MAX_DIRECT_SECONDS)
        }
        query.append("&language=").append(URLEncoder.encode(language, "UTF-8"))
        request.cursor?.let { query.append("&pageCursor=").append(URLEncoder.encode(it, "UTF-8")) }
        return query.toString()
    }

    /** The address the departures from [stop] are asked with. */
    fun address(stop: GeoPoint, time: Long, cursor: String? = null): String {
        val query = StringBuilder(base.trimEnd('/')).append("/api/v5/stoptimes")
        // By the place instead of a stop's id: the map's tiles know no ids of the timetables.
        query.append("?center=").append(stop.plain())
        query.append("&radius=").append(Departures.RADIUS_METRES)
        query.append("&n=").append(Departures.PAGE)
        query.append("&time=").append(URLEncoder.encode(Instant.ofEpochMilli(time / 60_000L * 60_000L).toString(), "UTF-8"))
        query.append("&language=").append(URLEncoder.encode(language, "UTF-8"))
        cursor?.let { query.append("&pageCursor=").append(URLEncoder.encode(it, "UTF-8")) }
        return query.toString()
    }

    /** The address the run named [trip] is asked with. */
    fun address(trip: String): String =
        "${base.trimEnd('/')}/api/v5/trip?tripId=${URLEncoder.encode(trip, "UTF-8")}&language=${URLEncoder.encode(language, "UTF-8")}"

    override suspend fun plan(request: RouteRequest): RoutePlan = plans.of(address(request))

    override suspend fun trip(id: String): RouteLeg? = trips.of(address(id))

    override suspend fun departures(stop: GeoPoint, time: Long, cursor: String?): DepartureBoard =
        boards.of(address(stop, time, cursor))

    // The last answers of one kind, each as [read] understood it, and the way to a new one.
    private inner class Answers<T>(private val read: (String) -> T) {
        private val kept = LinkedHashMap<String, Pair<Long, T>>(8, 0.75f, true)

        suspend fun of(url: String): T = line.withLock {
            kept[url]?.let { (at, answer) -> if (clock() - at in 0 until KEEP_MILLIS) return@withLock answer }
            if (last != Long.MIN_VALUE) {
                val since = clock() - last
                if (since in 0 until GAP_MILLIS) wait(GAP_MILLIS - since)
            }
            last = clock()
            requests++
            val answer = http.get(url, mapOf("Accept" to "application/json"))
            val text = answer.body.toString(Charsets.UTF_8)
            if (answer.status !in 200..299) {
                val said = runCatching { (Json.parse(text) as? Map<*, *>)?.get("error") as? String }.getOrNull()
                throw RouteException(
                    when {
                        answer.status == 429 -> "The route server is busy. Try again in a minute."
                        !said.isNullOrBlank() -> "The route server said: $said"
                        else -> "The route server has a problem (${answer.status}). Try again later."
                    },
                )
            }
            val understood = read(text)
            kept[url] = clock() to understood
            if (kept.size > KEPT) kept.remove(kept.keys.first())
            understood
        }
    }

    companion object {
        /** The public server. */
        const val SERVER = "https://api.transitous.org"

        /** The page that names every timetable and its licence, which the policy asks apps to link to. */
        const val SOURCES = "https://transitous.org/sources/"

        /** Where Transitous takes donations; the policy asks apps to link it. */
        const val DONATE = "https://transitous.org/donate/"

        /** The least time between two requests. */
        const val GAP_MILLIS = 1_000L

        /** How long an answer is taken for the same question again. */
        const val KEEP_MILLIS = 60_000L

        /** How many answers are remembered. */
        const val KEPT = 8

        /** The longest walk, ride or drive without transit asked for, in seconds. */
        const val MAX_DIRECT_SECONDS = 3_600

        /** Reads a MOTIS `plan` answer; throws [IOException] for text that is not one. */
        fun read(text: String): RoutePlan {
            val answer = try {
                Json.parse(text) as? Map<*, *>
            } catch (e: IllegalArgumentException) {
                null
            } ?: throw RouteException("The route server's answer was not readable.")
            val itineraries = answer["itineraries"] as? List<*> ?: throw RouteException("The route server's answer was not readable.")
            return RoutePlan(
                itineraries.mapNotNull(::itinerary),
                (answer["direct"] as? List<*>).orEmpty().mapNotNull(::itinerary),
                earlier = text(answer["previousPageCursor"]),
                later = text(answer["nextPageCursor"]),
            )
        }

        /**
         * [route] as MOTIS would send it, an itinerary of its `plan` answer, so that the one
         * reader ([itinerary]) takes it back: how a journey is kept while the app is closed
         * ([SavedJourney]). Everything this app shows of a route is in it, its way to [thin]
         * metres.
         */
        internal fun write(route: Itinerary, thin: Double = 0.0): Map<String, Any?> = mapOf(
            "startTime" to iso(route.start),
            "endTime" to iso(route.end),
            "transfers" to route.transfers,
            "legs" to route.legs.map { write(it, thin) },
        )

        private fun write(leg: RouteLeg, thin: Double): Map<String, Any?> = entries(
            "mode" to leg.mode.motis,
            "from" to write(leg.from),
            "to" to write(leg.to),
            "startTime" to iso(leg.start),
            "endTime" to iso(leg.end),
            "scheduledStartTime" to iso(leg.scheduledStart),
            "scheduledEndTime" to iso(leg.scheduledEnd),
            "realTime" to leg.realTime,
            "routeShortName" to leg.line,
            "routeLongName" to leg.lineName,
            "routeColor" to leg.lineColor?.let(::hex),
            "routeTextColor" to leg.lineText?.let(::hex),
            "headsign" to leg.headsign,
            "agencyName" to leg.agency,
            "distance" to leg.distance,
            "intermediateStops" to leg.stops.map(::write),
            "legGeometry" to mapOf("points" to Polyline.encode(leg.path.thinned(thin)), "precision" to 6),
            "cancelled" to leg.cancelled,
            "tripId" to leg.trip,
            "alerts" to leg.alerts.map(ServiceAlert::write).ifEmpty { null },
        )

        private fun write(stop: RouteStop): Map<String, Any?> = entries(
            "name" to stop.name,
            "lat" to stop.point.latitude,
            "lon" to stop.point.longitude,
            "track" to stop.track,
            "scheduledTrack" to stop.scheduledTrack,
            "arrival" to stop.arrival?.let(::iso),
            "scheduledArrival" to stop.scheduledArrival?.let(::iso),
            "departure" to stop.departure?.let(::iso),
            "scheduledDeparture" to stop.scheduledDeparture?.let(::iso),
            "cancelled" to stop.cancelled,
            "alerts" to stop.alerts.map(ServiceAlert::write).ifEmpty { null },
        )

        /** Reads a MOTIS `trip` answer, a route of the one ride; throws [IOException] for text that is not one. */
        fun readTrip(text: String): RouteLeg? {
            val answer = try {
                Json.parse(text)
            } catch (e: IllegalArgumentException) {
                null
            }
            if (answer !is Map<*, *>) throw IOException("Not a run's answer")
            return itinerary(answer)?.rides?.singleOrNull()
        }

        /** Reads a MOTIS `stoptimes` answer; throws [IOException] for text that is not one. */
        fun readDepartures(text: String): DepartureBoard {
            val answer = try {
                Json.parse(text) as? Map<*, *>
            } catch (e: IllegalArgumentException) {
                null
            }
            val entries = answer?.get("stopTimes") as? List<*> ?: throw IOException("Not a timetable's answer")
            val departures = entries.mapNotNull { value ->
                val entry = value as? Map<*, *> ?: return@mapNotNull null
                val at = stop(entry["place"]) ?: return@mapNotNull null
                // A line that ends here only arrives.
                val time = at.departure ?: return@mapNotNull null
                val mode = LegMode.of(entry["mode"] as? String)
                Departure(
                    mode = mode,
                    line = lineOf(entry),
                    headsign = text(entry["headsign"]) ?: text((entry["tripTo"] as? Map<*, *>)?.get("name")) ?: "",
                    stop = at.name,
                    time = time,
                    scheduled = at.scheduledDeparture ?: time,
                    track = at.track,
                    realTime = entry["realTime"] == true,
                    cancelled = at.cancelled || entry["cancelled"] == true || entry["tripCancelled"] == true,
                    alerts = at.alerts,
                    trip = text(entry["tripId"]),
                    number = trainNumber(mode, text(entry["tripShortName"])),
                    lineColor = color(entry["routeColor"]),
                    lineText = color(entry["routeTextColor"]),
                )
            }
            return DepartureBoard(eachTrainOnce(departures).sortedBy { it.time }, text(answer["nextPageCursor"]))
        }

        // What the signs at the platform call a line. That is MOTIS's name for display: the short
        // name of the route is "12" for the ICE 276 and "NJ" for every night train. A kept
        // journey has the short name alone ([write]).
        private fun lineOf(ride: Map<*, *>): String? =
            text(ride["displayName"])?.withoutRun()?.takeUnless(CODE::matches) ?: text(ride["routeShortName"]) ?: text(ride["tripShortName"])?.takeUnless(CODE::matches)

        // "GN004500": Britain's railways name some trains by nothing but the operator's own code.
        private val CODE = Regex("[A-Z]{2}\\d{6}")

        // "RB14 (18623)", "S61 (Os 28251)": the run's number is for the railway, the stop's signs say RB14.
        private fun String.withoutRun(): String = replace(RUN, "").ifEmpty { this }

        private val RUN = Regex("\\s*\\([^()]*\\)$")

        // What a route does not say is left out, as MOTIS leaves it out.
        private fun entries(vararg pairs: Pair<String, Any?>): Map<String, Any?> =
            pairs.filter { it.second != null }.toMap(LinkedHashMap())

        private fun iso(millis: Long): String = Instant.ofEpochMilli(millis).toString()

        private fun hex(color: Color): String = String.format(Locale.US, "%06x", color.argb and 0xFFFFFF)

        /** One itinerary of a MOTIS `plan` answer, as [Json] read it; `null` for anything else. */
        internal fun itinerary(value: Any?): Itinerary? {
            val it = value as? Map<*, *> ?: return null
            val legs = (it["legs"] as? List<*>).orEmpty().mapNotNull(::leg)
            if (legs.isEmpty()) return null
            val start = time(it["startTime"]) ?: legs.first().start
            val end = time(it["endTime"]) ?: legs.last().end
            val transfers = (it["transfers"] as? Double)?.toInt() ?: max(0, legs.count { leg -> leg.mode.transit } - 1)
            return Itinerary(legs, start, end, transfers)
        }

        private fun leg(value: Any?): RouteLeg? {
            val leg = value as? Map<*, *> ?: return null
            val from = stop(leg["from"]) ?: return null
            val to = stop(leg["to"]) ?: return null
            val start = time(leg["startTime"]) ?: return null
            val end = time(leg["endTime"]) ?: return null
            val mode = LegMode.of(leg["mode"] as? String)
            val geometry = leg["legGeometry"] as? Map<*, *>
            val points = geometry?.get("points") as? String
            // A precision that is none (-300) makes every number of the path astronomical.
            val precision = (geometry?.get("precision") as? Double)?.toInt()?.takeIf { it in 1..9 } ?: 6
            val path = points?.let { runCatching { Polyline.decode(it, precision) }.getOrNull() }.orEmpty()
                .takeIf { line -> line.all { onEarth(it.latitude, it.longitude) } }.orEmpty()
            return RouteLeg(
                mode = mode,
                from = from,
                to = to,
                start = start,
                end = end,
                scheduledStart = time(leg["scheduledStartTime"]) ?: start,
                scheduledEnd = time(leg["scheduledEndTime"]) ?: end,
                realTime = leg["realTime"] == true,
                line = lineOf(leg),
                lineName = text(leg["routeLongName"]),
                lineColor = color(leg["routeColor"]),
                lineText = color(leg["routeTextColor"]),
                headsign = text(leg["headsign"]),
                agency = text(leg["agencyName"]),
                distance = leg["distance"] as? Double,
                stops = (leg["intermediateStops"] as? List<*>).orEmpty().mapNotNull(::stop),
                path = path.ifEmpty { listOf(from.point, to.point) },
                cancelled = leg["cancelled"] == true,
                trip = text(leg["tripId"]),
                alerts = ServiceAlert.read(leg["alerts"]),
            )
        }

        private fun stop(value: Any?): RouteStop? {
            val place = value as? Map<*, *> ?: return null
            val latitude = place["lat"] as? Double ?: return null
            val longitude = place["lon"] as? Double ?: return null
            if (!onEarth(latitude, longitude)) return null
            val arrival = time(place["arrival"])
            val departure = time(place["departure"])
            return RouteStop(
                // MOTIS names the ends of a route "START" and "END"; the app puts the places' own names there.
                name = text(place["name"]) ?: "",
                point = GeoPoint(latitude, longitude),
                track = text(place["track"]),
                scheduledTrack = text(place["scheduledTrack"]),
                arrival = arrival,
                scheduledArrival = time(place["scheduledArrival"]) ?: arrival,
                departure = departure,
                scheduledDeparture = time(place["scheduledDeparture"]) ?: departure,
                cancelled = place["cancelled"] == true,
                alerts = ServiceAlert.read(place["alerts"]),
            )
        }

        // A server's answer and a kept route can name places that are none. The map draws a route
        // from where its points are, so one a million degrees east is not taken.
        private fun onEarth(latitude: Double, longitude: Double): Boolean = latitude in -90.0..90.0 && longitude in -180.0..180.0

        private fun text(value: Any?): String? = (value as? String)?.trim()?.takeIf { it.isNotEmpty() }

        private fun time(value: Any?): Long? = (value as? String)?.let {
            try {
                Instant.parse(it).toEpochMilli()
            } catch (e: DateTimeParseException) {
                null
            }
        }

        // "e3000f": a line's colour as GTFS writes it, without the hash.
        private fun color(value: Any?): Color? {
            val hex = text(value)?.removePrefix("#") ?: return null
            if (hex.length != 6) return null
            return hex.toIntOrNull(16)?.let(::rgb)
        }
    }
}

/**
 * Google's encoded polylines, the way MOTIS sends a leg's path: each coordinate as the
 * difference to the one before, times 10^precision, in chunks of five bits written as
 * characters from `?` on. MOTIS's `plan` uses a precision of 6, Google's own 5.
 */
object Polyline {
    /** The points [encoded] holds. */
    fun decode(encoded: String, precision: Int = 6): List<GeoPoint> {
        val factor = 10.0.pow(precision)
        val points = ArrayList<GeoPoint>()
        var index = 0
        var latitude = 0L
        var longitude = 0L
        while (index < encoded.length) {
            var result = 0L
            var shift = 0
            var byte: Int
            do {
                require(index < encoded.length) { "Polyline ends inside a number" }
                byte = encoded[index++].code - 63
                result = result or ((byte and 0x1F).toLong() shl shift)
                shift += 5
            } while (byte >= 0x20)
            latitude += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            result = 0L
            shift = 0
            do {
                require(index < encoded.length) { "Polyline ends inside a number" }
                byte = encoded[index++].code - 63
                result = result or ((byte and 0x1F).toLong() shl shift)
                shift += 5
            } while (byte >= 0x20)
            longitude += if (result and 1L != 0L) (result shr 1).inv() else result shr 1
            points.add(GeoPoint(latitude / factor, longitude / factor))
        }
        return points
    }

    /** [points] encoded, for the sample's server and the tests. */
    fun encode(points: List<GeoPoint>, precision: Int = 6): String {
        val factor = 10.0.pow(precision)
        val out = StringBuilder()
        var lastLatitude = 0L
        var lastLongitude = 0L
        for (point in points) {
            val latitude = (point.latitude * factor).roundToLong()
            val longitude = (point.longitude * factor).roundToLong()
            number(latitude - lastLatitude, out)
            number(longitude - lastLongitude, out)
            lastLatitude = latitude
            lastLongitude = longitude
        }
        return out.toString()
    }

    private fun number(value: Long, out: StringBuilder) {
        var rest = if (value < 0) (value shl 1).inv() else value shl 1
        while (rest >= 0x20) {
            out.append(((0x20 or (rest and 0x1F).toInt()) + 63).toChar())
            rest = rest shr 5
        }
        out.append((rest + 63).toInt().toChar())
    }
}
