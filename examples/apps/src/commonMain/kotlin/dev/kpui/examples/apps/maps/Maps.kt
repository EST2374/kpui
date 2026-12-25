package dev.kpui.examples.apps.maps

import java.net.URLDecoder
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tan

/** A point on the earth, in degrees (WGS 84, as GPS and OpenStreetMap give them). */
data class GeoPoint(val latitude: Double, val longitude: Double) {
    /** "47.07080° N, 15.43950° E": what a person reads out or types into another map. */
    fun label(): String {
        val ns = if (latitude >= 0) "N" else "S"
        val ew = if (longitude >= 0) "E" else "W"
        return String.format(Locale.US, "%.5f° %s, %.5f° %s", abs(latitude), ns, abs(longitude), ew)
    }

    /** "47.0708,15.4395": the same for a link. */
    internal fun plain(): String = String.format(Locale.US, "%.6f,%.6f", latitude, longitude)
}

/** A rectangle on the earth: what a town or a street covers. */
data class GeoBox(val south: Double, val north: Double, val west: Double, val east: Double)

/**
 * The web's map projection (Web Mercator, EPSG:3857), as every tile server cuts its tiles: the
 * world is a square from 0 to 1 in both directions, x growing to the east from the date line
 * and y growing to the south from about 85° north. At zoom level z the square is 2^z tiles of
 * [TILE] pixels wide.
 */
object Mercator {
    /** A tile's width and height in pixels. */
    const val TILE = 256

    /** Where the square ends in the north and the south: beyond it the projection has no tiles. */
    const val MAX_LATITUDE = 85.05112878

    /** How wide a pixel of zoom 0 is at the equator, in metres. */
    private const val EQUATOR_METRES_PER_PIXEL = 156_543.03392

    fun x(longitude: Double): Double = (longitude + 180.0) / 360.0

    fun y(latitude: Double): Double {
        val lat = latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE) * PI / 180.0
        return (1.0 - ln(tan(lat) + 1.0 / cos(lat)) / PI) / 2.0
    }

    fun longitude(x: Double): Double = x * 360.0 - 180.0

    fun latitude(y: Double): Double = atan(sinh(PI * (1.0 - 2.0 * y))) * 180.0 / PI

    /** The point whose place in the square is [x], [y]. */
    fun point(x: Double, y: Double): GeoPoint = GeoPoint(latitude(y), longitude(x))

    /** The world's width in pixels at [zoom]. */
    fun worldSize(zoom: Float): Double = TILE * 2.0.pow(zoom.toDouble())

    /** How many metres a pixel covers at [latitude] and [zoom]. */
    fun metresPerPixel(latitude: Double, zoom: Float): Double =
        EQUATOR_METRES_PER_PIXEL * cos(latitude * PI / 180.0) / 2.0.pow(zoom.toDouble())
}

/** One tile of a map: column [x] and row [y] of the 2^[level] in each direction. */
data class TileId(val level: Int, val x: Int, val y: Int) {
    /** The tile of the level above that covers this one; `null` for the world's one tile. */
    val parent: TileId? get() = if (level == 0) null else TileId(level - 1, x shr 1, y shr 1)
}

/** A tile and where it lies, in pixels from the middle of the map's box. */
class PlacedTile(val tile: TileId, val key: String, val left: Float, val top: Float, val width: Float, val height: Float)

/**
 * What a map shows: the point in its middle ([x] and [y] in [Mercator]'s square), how far it
 * is zoomed in, and which way is up. The zoom is a real number, since two fingers do not stop
 * at whole levels; the tiles come from the level nearest to it and are drawn a little larger
 * or smaller.
 *
 * [bearing] is the compass direction at the top of the box, in degrees clockwise from north:
 * 0 for a map with north up, 90 for one that looks east. A turned map is drawn as the map
 * with north up, turned as a whole around the box's middle (`rotate(-bearing)`). So there are
 * two kinds of pixels here: the box's own, which fingers, panels and upright things on the map
 * use ([moved], [zoomed], [pointAt], [screenX], [screenY]), and the map's, along its own axes
 * with east to the right, which is what gets drawn inside the turned layer ([offsetX],
 * [offsetY], [tiles]). With north up the two are the same.
 */
data class MapCamera(val x: Double, val y: Double, val zoom: Float, val bearing: Float = 0f) {
    constructor(point: GeoPoint, zoom: Float) : this(Mercator.x(point.longitude), Mercator.y(point.latitude), zoom)

    /** The point in the middle. */
    val center: GeoPoint get() = GeoPoint(Mercator.latitude(y), Mercator.longitude(x))

    /** The same middle and zoom with [degrees] at the top, clockwise from north. */
    fun turned(degrees: Float): MapCamera {
        // From 0 up to, not including, 360: no "-0", and no 360 that is north again.
        return copy(bearing = (degrees % 360f + 360f) % 360f)
    }

    /** The same with [degrees] at the top, and the point [focusX], [focusY] pixels from the box's middle staying where it is. */
    fun turned(degrees: Float, focusX: Float, focusY: Float): MapCamera {
        val next = turned(degrees)
        val world = Mercator.worldSize(zoom)
        return at(
            x + (mapX(focusX, focusY) - next.mapX(focusX, focusY)) / world,
            y + (mapY(focusX, focusY) - next.mapY(focusX, focusY)) / world,
            zoom, next.bearing,
        )
    }

    /** The map moved by [dx] and [dy] pixels under the box, as a finger drags it. */
    fun moved(dx: Float, dy: Float): MapCamera {
        val world = Mercator.worldSize(zoom)
        return at(x - mapX(dx, dy) / world, y - mapY(dx, dy) / world, zoom, bearing)
    }

    /**
     * Zoomed to [to], with the point that lies [focusX] and [focusY] pixels from the box's
     * middle staying where it is: under the fingers, or under the pointer.
     */
    fun zoomed(to: Float, focusX: Float = 0f, focusY: Float = 0f): MapCamera {
        val target = to.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val before = Mercator.worldSize(zoom)
        val after = Mercator.worldSize(target)
        val fx = mapX(focusX, focusY)
        val fy = mapY(focusX, focusY)
        return at(x + fx / before - fx / after, y + fy / before - fy / after, target, bearing)
    }

    /**
     * How far east of the middle [point] lies, in pixels along the map's own axes: where it is
     * drawn inside the turned layer. The nearer way round the world.
     */
    fun offsetX(point: GeoPoint): Float {
        var d = Mercator.x(point.longitude) - x
        if (d > 0.5) d -= 1.0 else if (d < -0.5) d += 1.0
        return (d * Mercator.worldSize(zoom)).toFloat()
    }

    /** How far south of the middle [point] lies, in pixels along the map's own axes. */
    fun offsetY(point: GeoPoint): Float = ((Mercator.y(point.latitude) - y) * Mercator.worldSize(zoom)).toFloat()

    /** How far to the right of the box's middle [point] shows, in pixels: for what stands upright on a turned map. */
    fun screenX(point: GeoPoint): Float = screenX(offsetX(point), offsetY(point))

    /** How far below the box's middle [point] shows, in pixels. */
    fun screenY(point: GeoPoint): Float = screenY(offsetX(point), offsetY(point))

    /** Where the map's own [mx], [my] show in the box: to the right of its middle. */
    fun screenX(mx: Float, my: Float): Float {
        if (bearing == 0f) return mx
        val turn = bearing * PI / 180.0
        return (mx * cos(turn) + my * sin(turn)).toFloat()
    }

    /** Where the map's own [mx], [my] show in the box: below its middle. */
    fun screenY(mx: Float, my: Float): Float {
        if (bearing == 0f) return my
        val turn = bearing * PI / 180.0
        return (-mx * sin(turn) + my * cos(turn)).toFloat()
    }

    // The box's [dx], [dy] along the map's own axes.
    private fun mapX(dx: Float, dy: Float): Float {
        if (bearing == 0f) return dx
        val turn = bearing * PI / 180.0
        return (dx * cos(turn) - dy * sin(turn)).toFloat()
    }

    private fun mapY(dx: Float, dy: Float): Float {
        if (bearing == 0f) return dy
        val turn = bearing * PI / 180.0
        return (dx * sin(turn) + dy * cos(turn)).toFloat()
    }

    /** The point [dx] and [dy] pixels from the box's middle. */
    fun pointAt(dx: Float, dy: Float): GeoPoint = moved(-dx, -dy).center

    /**
     * How wide the map has to be drawn, along its own axes, to fill a box of [width] ×
     * [height] pixels once it is turned: the box itself with north up, more of the map for
     * the box's corners otherwise.
     */
    fun coveredWidth(width: Float, height: Float): Float {
        if (bearing == 0f) return width
        val turn = bearing * PI / 180.0
        return (width * abs(cos(turn)) + height * abs(sin(turn))).toFloat()
    }

    /** How high the map has to be drawn to fill a box of [width] × [height] pixels; see [coveredWidth]. */
    fun coveredHeight(width: Float, height: Float): Float {
        if (bearing == 0f) return height
        val turn = bearing * PI / 180.0
        return (width * abs(sin(turn)) + height * abs(cos(turn))).toFloat()
    }

    /**
     * The tiles that cover [width] × [height] pixels of the map along its own axes
     * ([coveredWidth], [coveredHeight] for a turned map), of the level nearest to the zoom
     * but not above [maxLevel]. The world repeats to the east and the west, so a column may
     * come twice; [PlacedTile.key] tells the two apart. With [of], the tiles of that level
     * instead, drawn as large as the zoom makes them.
     */
    fun tiles(width: Float, height: Float, maxLevel: Int, of: Int? = null): List<PlacedTile> {
        if (width <= 0f || height <= 0f) return emptyList()
        val level = (of ?: zoom.roundToInt()).coerceIn(0, maxLevel)
        val count = 1 shl level
        val size = Mercator.worldSize(zoom) / count
        val centerX = x * count
        val centerY = y * count
        val firstColumn = floor(centerX - width / 2.0 / size).toInt()
        val lastColumn = floor(centerX + width / 2.0 / size).toInt()
        val firstRow = floor(centerY - height / 2.0 / size).toInt().coerceAtLeast(0)
        val lastRow = floor(centerY + height / 2.0 / size).toInt().coerceAtMost(count - 1)
        val placed = ArrayList<PlacedTile>()
        for (row in firstRow..lastRow) {
            // Whole pixels, taken from the edges and not from a rounded size: two tiles side by
            // side then meet without a line of the background between them.
            val top = Math.round((row - centerY) * size).toFloat()
            val bottom = Math.round((row + 1 - centerY) * size).toFloat()
            for (column in firstColumn..lastColumn) {
                val left = Math.round((column - centerX) * size).toFloat()
                val right = Math.round((column + 1 - centerX) * size).toFloat()
                val tile = TileId(level, Math.floorMod(column, count), row)
                placed.add(PlacedTile(tile, "$level/$column/$row", left, top, right - left, bottom - top))
            }
        }
        return placed
    }

    companion object {
        /** Below this the world is smaller than a phone's screen. */
        const val MIN_ZOOM = 1f

        /** One level past the deepest tiles, which then show at twice their size. */
        const val MAX_ZOOM = 20f

        /** How close a place found by name or by a link shows when nothing says how large it is. */
        const val PLACE_ZOOM = 16f

        /** A camera at [x], [y] and [zoom] with [bearing] at the top, brought back into the world where it left it. */
        fun at(x: Double, y: Double, zoom: Float, bearing: Float = 0f): MapCamera {
            val wrapped = x - floor(x)
            return MapCamera(wrapped, y.coerceIn(0.0, 1.0), zoom.coerceIn(MIN_ZOOM, MAX_ZOOM), bearing)
        }

        /** The camera that shows all of [box] in [width] × [height] pixels, with some room around it. */
        fun fitting(box: GeoBox, width: Float, height: Float): MapCamera {
            val west = Mercator.x(box.west)
            val east = Mercator.x(box.east)
            val north = Mercator.y(box.north)
            val south = Mercator.y(box.south)
            val spanX = abs(east - west).coerceAtLeast(1e-9)
            val spanY = abs(south - north).coerceAtLeast(1e-9)
            val room = 0.8
            val zoomX = log2(width.coerceAtLeast(64f) * room / (spanX * Mercator.TILE))
            val zoomY = log2(height.coerceAtLeast(64f) * room / (spanY * Mercator.TILE))
            // Not closer than a street: a house's box would fill the screen with one roof.
            val zoom = min(min(zoomX, zoomY), 18.0).toFloat()
            return at((west + east) / 2.0, (north + south) / 2.0, zoom)
        }
    }
}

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
