package dev.kpui.examples.apps.maps

import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/** What a [MapPlace] is, for its symbol. */
enum class PlaceKind {
    /** Found by name. */
    Found,

    /** A point another app sent, or one the user pressed on. */
    Pin,

    /** A station or a stop, tapped on the map or found by name: its card shows what leaves it. */
    Stop,

    /** Wherever the phone is: the start of a route, the point resolved when the route is asked for. */
    Here,
}

/**
 * A place the map can show and name: one the search found, the target of a `geo:` link, or a
 * pin dropped with a long press. [detail] is what tells it from others of its name ("Graz,
 * Styria, Austria"), and [box] what it covers, when the search said so. Of a stop [lines] names the
 * kinds of lines that stop there, as far as they are known: the one it is known for first, and
 * trains of every kind as [LegMode.RegionalRail], as the map's marks do.
 */
data class MapPlace(
    val name: String,
    val detail: String,
    val point: GeoPoint,
    val box: GeoBox? = null,
    val kind: PlaceKind = PlaceKind.Found,
    val lines: List<LegMode> = emptyList(),
) {
    /** What tells this place from any other in a list. */
    internal val key: String get() = "$name@${point.plain()}"

    /** Whether [other] is this place found by another search, which has its point elsewhere in it. */
    internal fun same(other: MapPlace): Boolean =
        name == other.name && abs(point.latitude - other.point.latitude) < SAME && abs(point.longitude - other.point.longitude) < SAME

    /** One line for the settings; the box and the lines are not kept, a place opened again shows at [MapCamera.PLACE_ZOOM]. */
    internal fun line(): String {
        val mark = when (kind) {
            PlaceKind.Stop -> STOP
            PlaceKind.Pin -> PIN
            else -> null
        }
        return listOfNotNull(name.clean(), detail.clean(), point.latitude.toString(), point.longitude.toString(), mark).joinToString("\t")
    }

    private fun String.clean() = replace('\t', ' ').replace('\n', ' ')

    /**
     * Whether [typed] may become this place: each of its words begins one of the name or of
     * where it is, accents and capitals aside. True for no words at all.
     */
    fun matches(typed: String): Boolean {
        val own = words("$name $detail")
        return words(typed).all { word -> own.any { it.startsWith(word) } }
    }

    companion object {
        // What a stop's line ends in; the lines of before had four parts, and so have the other places'.
        private const val STOP = "stop"

        // And that of a point on the map, which only the saved places keep.
        private const val PIN = "pin"

        // Some 200 metres, in degrees.
        private const val SAME = 0.002

        private val MARKS = Regex("\\p{Mn}+")
        private val BETWEEN = Regex("[^\\p{L}\\p{N}]+")

        // The words of [text] as they are compared: "Schloßstraße 1" is "schlossstrasse", "1".
        private fun words(text: String): List<String> =
            Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase().replace("ß", "ss")
                .split(BETWEEN).filter { it.isNotEmpty() }

        internal fun ofLine(line: String): MapPlace? {
            val parts = line.split('\t')
            if (parts.size < 4) return null
            val latitude = parts[2].toDoubleOrNull() ?: return null
            val longitude = parts[3].toDoubleOrNull() ?: return null
            val kind = when (parts.getOrNull(4)) {
                STOP -> PlaceKind.Stop
                PIN -> PlaceKind.Pin
                else -> PlaceKind.Found
            }
            return MapPlace(parts[0], parts[1], GeoPoint(latitude, longitude), kind = kind)
        }
    }
}

/**
 * What a `geo:` link asks for (RFC 5870, with the `z` and `q` that Android's apps add): a
 * [point] with or without a [zoom] and a [label], or a [query] to search for.
 *
 * ```
 * geo:47.0708,15.4395
 * geo:47.0708,15.4395?z=17
 * geo:0,0?q=47.0708,15.4395(Town hall)
 * geo:0,0?q=Hauptplatz 1, Graz
 * ```
 */
data class GeoLink(val point: GeoPoint?, val zoom: Float? = null, val label: String? = null, val query: String? = null) {
    companion object {
        /** Reads [uri]; `null` when it is no `geo:` link or says nothing a map could show. */
        fun parse(uri: String): GeoLink? {
            if (!uri.startsWith("geo:", ignoreCase = true)) return null
            val rest = uri.substring(4)
            val mark = rest.indexOf('?')
            val path = (if (mark < 0) rest else rest.substring(0, mark)).substringBefore(';')
            val parameters = if (mark < 0) "" else rest.substring(mark + 1)
            var zoom: Float? = null
            var q: String? = null
            for (parameter in parameters.split('&')) {
                val name = parameter.substringBefore('=')
                val value = parameter.substringAfter('=', "")
                when (name) {
                    "z" -> zoom = value.toFloatOrNull()?.coerceIn(MapCamera.MIN_ZOOM, MapCamera.MAX_ZOOM)
                    "q" -> q = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull()?.trim()
                }
            }
            val at = point(path)
            if (!q.isNullOrEmpty()) {
                // "47.07,15.44(Label)": a point with a name, which wins over the path's point
                // (apps write 0,0 there).
                val open = q.indexOf('(')
                val coordinates = if (open < 0) q else q.substring(0, open)
                val named = point(coordinates.trim())
                if (named != null) {
                    val label = if (open >= 0 && q.endsWith(")")) q.substring(open + 1, q.length - 1).trim() else null
                    return GeoLink(named, zoom, label?.takeIf { it.isNotEmpty() })
                }
                return GeoLink(at?.takeIf { it.latitude != 0.0 || it.longitude != 0.0 }, zoom, query = q)
            }
            return at?.let { GeoLink(it, zoom) }
        }

        private fun point(text: String): GeoPoint? {
            val parts = text.split(',')
            if (parts.size < 2) return null
            val latitude = parts[0].trim().toDoubleOrNull() ?: return null
            val longitude = parts[1].trim().toDoubleOrNull() ?: return null
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
            return GeoPoint(latitude, longitude)
        }

        /** The link other apps open [place] with: its point, and its name as the label. */
        fun of(place: MapPlace): String {
            val point = place.point.plain()
            val label = URLEncoder.encode(place.name, "UTF-8").replace("+", "%20")
            return "geo:$point?q=$point($label)"
        }
    }
}

/** A round length a scale bar can show, and how many pixels it is wide. */
class ScaleBar(val label: String, val pixels: Float) {
    companion object {
        /** The longest round length that fits into [maxPixels] at [latitude] and [zoom]. */
        fun fitting(latitude: Double, zoom: Float, maxPixels: Float = 96f): ScaleBar {
            val metresPerPixel = Mercator.metresPerPixel(latitude, zoom)
            val most = metresPerPixel * maxPixels
            // 1, 2 or 5 times a power of ten, as rulers and printed maps have it.
            val power = 10.0.pow(floor(kotlin.math.log10(most)))
            val metres = listOf(5.0, 2.0, 1.0).map { it * power }.first { it <= most }
            val label = if (metres >= 1000) "${(metres / 1000).roundToInt()} km" else "${metres.roundToInt()} m"
            return ScaleBar(label, (metres / metresPerPixel).toFloat())
        }
    }
}
