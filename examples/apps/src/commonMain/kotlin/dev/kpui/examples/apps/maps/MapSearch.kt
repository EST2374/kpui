package dev.kpui.examples.apps.maps

import dev.kpui.examples.apps.weather.Json
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/** Finds places by name. */
interface MapSearch {
    /** Whom the answers are owed to, for the line under them. */
    val credit: String

    /** The places [text] names, best first; throws [IOException] when no answer comes. */
    suspend fun search(text: String): List<MapPlace>
}

/**
 * [Nominatim](https://nominatim.org), OpenStreetMap's search, at [base]. The public server's
 * [usage policy](https://operations.osmfoundation.org/policies/nominatim/) shapes this class:
 *
 * - **One request a second at most.** Requests wait in a line, each at least [GAP_MILLIS]
 *   after the one before.
 * - **No searching while typing.** [search] is for a search the user sent off; the model
 *   calls it on Enter and never per key. What shows meanwhile comes from [PlaceSuggestions].
 * - **Answers are kept.** The same words asked again are answered from memory ([KEPT] of
 *   them), without a request.
 * - **The app names itself**, through [http]'s User-Agent.
 *
 * [wait] is how the class waits, so that a test does not have to.
 */
class Nominatim(
    private val base: String,
    private val http: MapHttp,
    private val language: String = Locale.getDefault().language,
    private val clock: () -> Long = System::currentTimeMillis,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) : MapSearch {
    override val credit: String = "Search by Nominatim, ${MapDefaults.CREDIT}"

    private val line = Mutex()
    private var last = Long.MIN_VALUE

    // The last answers, the oldest asked-for first.
    private val kept = LinkedHashMap<String, List<MapPlace>>(16, 0.75f, true)

    /** How many requests went to the server, for the tests. */
    var requests = 0
        private set

    override suspend fun search(text: String): List<MapPlace> {
        val words = text.trim().split(Regex("\\s+")).joinToString(" ")
        if (words.isEmpty()) return emptyList()
        val key = words.lowercase()
        return line.withLock {
            kept[key]?.let { return@withLock it }
            if (last != Long.MIN_VALUE) {
                val since = clock() - last
                if (since in 0 until GAP_MILLIS) wait(GAP_MILLIS - since)
            }
            last = clock()
            requests++
            val url = base.trimEnd('/') + "/search?format=jsonv2&limit=$LIMIT&accept-language=" +
                URLEncoder.encode(language, "UTF-8") + "&q=" + URLEncoder.encode(words, "UTF-8")
            val answer = http.get(url, mapOf("Accept" to "application/json"))
            if (answer.status !in 200..299) throw IOException("The search answered ${answer.status}")
            val places = read(answer.body.toString(Charsets.UTF_8))
            kept[key] = places
            if (kept.size > KEPT) kept.remove(kept.keys.first())
            places
        }
    }

    companion object {
        /** The least time between two requests. */
        const val GAP_MILLIS = 1_000L

        /** How many places one search asks for. */
        const val LIMIT = 10

        /** How many answers are remembered. */
        const val KEPT = 32

        /** Reads Nominatim's answer (`format=jsonv2`); throws [IOException] for text that is not one. */
        fun read(text: String): List<MapPlace> {
            val list = try {
                Json.parse(text) as? List<*>
            } catch (e: IllegalArgumentException) {
                null
            } ?: throw IOException("Not a search answer")
            return list.mapNotNull { entry ->
                val place = entry as? Map<*, *> ?: return@mapNotNull null
                val latitude = number(place["lat"]) ?: return@mapNotNull null
                val longitude = number(place["lon"]) ?: return@mapNotNull null
                val full = (place["display_name"] as? String).orEmpty()
                val name = (place["name"] as? String)?.takeIf { it.isNotBlank() } ?: full.substringBefore(',').trim()
                if (name.isEmpty()) return@mapNotNull null
                // The full name starts with the short one; what follows tells where it is.
                val detail = if (full.startsWith(name)) full.substring(name.length).trimStart(',', ' ') else full
                val corners = (place["boundingbox"] as? List<*>)?.mapNotNull(::number)
                val box = if (corners != null && corners.size == 4) GeoBox(corners[0], corners[1], corners[2], corners[3]) else null
                val type = place["type"] as? String
                val kind = if (stops(place["category"] as? String, type)) PlaceKind.Stop else PlaceKind.Found
                MapPlace(name, detail, GeoPoint(latitude, longitude), box, kind, if (kind == PlaceKind.Stop) lines(type) else emptyList())
            }
        }

        // What OpenStreetMap calls the places that lines stop at.
        private fun stops(category: String?, type: String?): Boolean = when (category) {
            "railway" -> type in RAIL_STOPS
            "public_transport" -> type != "stop_area_group"
            "highway" -> type == "bus_stop"
            "amenity" -> type == "bus_station" || type == "ferry_terminal"
            else -> false
        }

        // A "station" may be a train's or the underground's, which only its other tags would tell.
        private fun lines(type: String?): List<LegMode> = when (type) {
            "halt" -> listOf(LegMode.RegionalRail)
            "subway_entrance" -> listOf(LegMode.Subway)
            "tram_stop" -> listOf(LegMode.Tram)
            "bus_stop", "bus_station" -> listOf(LegMode.Bus)
            "ferry_terminal" -> listOf(LegMode.Ferry)
            else -> emptyList()
        }

        private val RAIL_STOPS = setOf("station", "halt", "stop", "tram_stop", "subway_entrance")

        // Nominatim writes its numbers as text.
        private fun number(value: Any?): Double? = when (value) {
            is Double -> value
            is String -> value.toDoubleOrNull()
            else -> null
        }
    }
}

/**
 * Places for words that are still being typed, from the MOTIS server at [base] that also finds
 * the routes ([Transitous]). Nominatim's policy forbids asking it per key; MOTIS's `geocode` is
 * made for that ("autocompletion & geocoding"), and with the server already in use, no further
 * one learns what is typed. It knows the stops of all its timetables, towns, addresses and the
 * named places of OpenStreetMap, and prefers what begins with the words over what is famous:
 * for the rest there is still Enter.
 *
 * Transitous asks apps to be light on its resources, so:
 *
 * - The model asks only once the typing pauses ([PlaceFinder.PAUSE_MILLIS]), and only for words
 *   that can have an answer ([worthAsking]).
 * - Requests go one after the other, each at least [GAP_MILLIS] after the one before; words
 *   that were typed on meanwhile are not asked for any more.
 * - The last [KEPT] answers are kept: going back a letter asks nobody.
 * - After a refusal (429, 503) nobody is asked for [SILENCE_MILLIS].
 */
class PlaceSuggestions(
    private val base: String,
    private val http: MapHttp,
    private val language: String = Locale.getDefault().language,
    private val clock: () -> Long = System::currentTimeMillis,
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    /** Whom the answers are owed to, for the line under them. */
    val credit: String = "Suggestions by Transitous, ${MapDefaults.CREDIT}"

    private val line = Mutex()
    private var last = Long.MIN_VALUE
    private var silentUntil = Long.MIN_VALUE

    // The last answers by their address, the oldest asked-for first.
    private val kept = LinkedHashMap<String, List<MapPlace>>(16, 0.75f, true)

    /** The address the places for [words] are asked with, those around [near] first. */
    fun address(words: String, near: GeoPoint?): String {
        val query = StringBuilder(base.trimEnd('/')).append("/api/v1/geocode?text=").append(URLEncoder.encode(words, "UTF-8"))
        query.append("&language=").append(URLEncoder.encode(language, "UTF-8"))
        // To about a kilometre: near enough for what is near, and the same address while the map moves a little.
        if (near != null) query.append(String.format(Locale.US, "&place=%.2f,%.2f&placeBias=%d", near.latitude, near.longitude, NEAR_BIAS))
        return query.toString()
    }

    /** The places [text] may become, best first, those around [near] preferred; throws [IOException] when no answer comes. */
    suspend fun suggest(text: String, near: GeoPoint? = null): List<MapPlace> {
        val url = address(text.trim().split(Regex("\\s+")).joinToString(" "), near)
        return line.withLock {
            kept[url]?.let { return@withLock it }
            if (clock() < silentUntil) throw IOException("The server asked for a rest")
            if (last != Long.MIN_VALUE) {
                val since = clock() - last
                if (since in 0 until GAP_MILLIS) wait(GAP_MILLIS - since)
            }
            last = clock()
            val answer = http.get(url, mapOf("Accept" to "application/json"))
            if (answer.status == 429 || answer.status == 503) silentUntil = clock() + SILENCE_MILLIS
            if (answer.status !in 200..299) throw IOException("The suggestions answered ${answer.status}")
            val places = read(answer.body.toString(Charsets.UTF_8))
            kept[url] = places
            if (kept.size > KEPT) kept.remove(kept.keys.first())
            places
        }
    }

    companion object {
        /** The least time between two requests. */
        const val GAP_MILLIS = 1_000L

        /** How many answers are remembered. */
        const val KEPT = 32

        /** How long nobody is asked after the server refused. */
        const val SILENCE_MILLIS = 60_000L

        /** From how many letters on the server looks for anything. */
        const val MIN_LETTERS = 3

        // How much nearness counts: enough for "haupt" to be the main square of the town on the
        // map, too little to turn "berlin" into a bar beside it. MOTIS's own default is 1.
        private const val NEAR_BIAS = 3

        // Where two places of one name and address are one: the doors of a building, a stop's platforms.
        private const val SAME_METRES = 150.0

        // The scripts from the Chinese and Japanese ones on, where two letters are a whole name.
        private const val WHOLE_WORDS_FROM = 0x2E80

        /** Whether [words] are long enough for an answer. */
        fun worthAsking(words: String): Boolean =
            words.length >= MIN_LETTERS || (words.length == 2 && words.all { it.code >= WHOLE_WORDS_FROM })

        /** Reads MOTIS's `geocode` answer; throws [IOException] for text that is not one. */
        fun read(text: String): List<MapPlace> {
            val list = try {
                Json.parse(text) as? List<*>
            } catch (e: IllegalArgumentException) {
                null
            } ?: throw IOException("Not an answer with places")
            val places = ArrayList<MapPlace>()
            for (entry in list) {
                val place = place(entry as? Map<*, *> ?: continue) ?: continue
                if (places.none { it.name == place.name && it.detail == place.detail && metres(it.point, place.point) < SAME_METRES }) places.add(place)
            }
            return places
        }

        private fun place(match: Map<*, *>): MapPlace? {
            val latitude = match["lat"] as? Double ?: return null
            val longitude = match["lon"] as? Double ?: return null
            val name = (match["name"] as? String)?.takeIf { it.isNotBlank() } ?: return null
            val stop = match["type"] == "STOP"
            // A stop of some timetable that nothing leaves from any more.
            if (stop && (match["modes"] as? List<*>)?.isEmpty() == true) return null
            val category = match["category"] as? String
            val point = GeoPoint(latitude, longitude)
            val kind = if (stop) PlaceKind.Stop else PlaceKind.Found
            return MapPlace(name, detail(match, name, category), point, box(point, category), kind, if (stop) lines(match["modes"]) else emptyList())
        }

        // Every timetable's kinds of trains are one kind here, and a coach stops where a bus does.
        private fun lines(modes: Any?): List<LegMode> {
            val known = (modes as? List<*>).orEmpty().map { name ->
                when (val mode = LegMode.of(name as? String)) {
                    LegMode.HighSpeedRail, LegMode.LongDistance, LegMode.NightRail, LegMode.Suburban -> LegMode.RegionalRail
                    LegMode.Coach -> LegMode.Bus
                    else -> mode
                }
            }
            return WEIGHT.filter { it in known }
        }

        // What a stop is known for, from the first on: a station with a bus in front is no bus stop.
        private val WEIGHT = listOf(LegMode.RegionalRail, LegMode.Subway, LegMode.Ferry, LegMode.Tram, LegMode.Bus)

        // Where a place is, from the near to the far: "Innere Stadt, 1010 Wien, Österreich".
        private fun detail(match: Map<*, *>, name: String, category: String?): String {
            val areas = (match["areas"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }
            fun area(level: Double) = areas.firstOrNull { it["adminLevel"] == level }?.get("name") as? String
            val land = area(COUNTRY)
            // The point of a country or a state lies in some village that says nothing about it.
            if (category == "country") return ""
            if (category == "state") return land.orEmpty()
            val town = areas.firstOrNull { it["default"] == true }?.get("name") as? String
            // Where a stop lies in several, the first.
            val code = (match["zip"] as? String)?.substringBefore(';')
            val street = (match["street"] as? String)?.let { street -> listOfNotNull(street, match["houseNumber"] as? String).joinToString(" ") }
            // A town is told from its namesakes by the state around it, not by the quarter its point lies in.
            val around = if (town == name) listOf(area(STATE)) else listOf(area(DISTRICT), listOfNotNull(code, town).joinToString(" "))
            return (listOf(street) + around + land).filterNotNull().filter { it.isNotBlank() && it != name }.distinct().joinToString(", ")
        }

        // OpenStreetMap's levels of administration.
        private const val COUNTRY = 2.0
        private const val STATE = 4.0
        private const val DISTRICT = 9.0

        // The answer has only a point. A town chosen from it is to be seen whole all the same,
        // and not from as close as a house: about as far as such places reach.
        private fun box(point: GeoPoint, category: String?): GeoBox? {
            val reach = when {
                category == null -> return null
                category == "country" -> 3.0
                category == "state" -> 0.8
                // A town on the map from far out ("place_6", "place_capital_8").
                category.startsWith("place_") -> 0.07
                category == "town" -> 0.025
                category == "village" || category == "suburb" -> 0.012
                else -> return null
            }
            val wide = reach / cos(point.latitude * PI / 180.0).coerceAtLeast(0.1)
            return GeoBox(point.latitude - reach, point.latitude + reach, point.longitude - wide, point.longitude + wide)
        }

        private fun metres(a: GeoPoint, b: GeoPoint): Double =
            METRES_PER_DEGREE * maxOf(abs(a.latitude - b.latitude), abs(a.longitude - b.longitude) * cos(a.latitude * PI / 180.0))

        private const val METRES_PER_DEGREE = 111_320.0
    }
}
