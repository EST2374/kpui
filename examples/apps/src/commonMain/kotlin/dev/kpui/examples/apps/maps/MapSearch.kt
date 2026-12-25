package dev.kpui.examples.apps.maps

import dev.kpui.examples.apps.weather.Json
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale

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
 *   calls it on Enter and never per key.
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
                val kind = if (stops(place["category"] as? String, place["type"] as? String)) PlaceKind.Stop else PlaceKind.Found
                MapPlace(name, detail, GeoPoint(latitude, longitude), box, kind)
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

        private val RAIL_STOPS = setOf("station", "halt", "stop", "tram_stop", "subway_entrance")

        // Nominatim writes its numbers as text.
        private fun number(value: Any?): Double? = when (value) {
            is Double -> value
            is String -> value.toDoubleOrNull()
            else -> null
        }
    }
}
