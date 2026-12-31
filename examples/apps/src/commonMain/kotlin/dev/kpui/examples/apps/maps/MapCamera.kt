package dev.kpui.examples.apps.maps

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
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tan

/** A point on the earth, in degrees (WGS 84, as GPS and OpenStreetMap give them). */
data class GeoPoint(val latitude: Double, val longitude: Double) {
    /** "47.07080° N, 15.43950° E": what a person reads out or types into another map. */
    fun label(): String {
        val ns = if (latitude >= 0) "N" else "S"
        val ew = if (longitude >= 0) "E" else "W"
        return "${decimals(abs(latitude), 5)}° $ns, ${decimals(abs(longitude), 5)}° $ew"
    }

    /** "47.0708,15.4395": the same for a link. */
    internal fun plain(): String = "${decimals(latitude, 6)},${decimals(longitude, 6)}"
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
            val top = whole((row - centerY) * size)
            val bottom = whole((row + 1 - centerY) * size)
            for (column in firstColumn..lastColumn) {
                val left = whole((column - centerX) * size)
                val right = whole((column + 1 - centerX) * size)
                val tile = TileId(level, column.mod(count), row)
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

// Rounded as `Math.round` does it: a half goes up.
private fun whole(pixels: Double): Float = floor(pixels + 0.5).toFloat()

/** [value] with [places] digits after a point, whatever the user's language writes. */
internal fun decimals(value: Double, places: Int): String {
    var unit = 1L
    repeat(places) { unit *= 10 }
    val parts = (abs(value) * unit).roundToLong()
    return (if (value < 0 && parts != 0L) "-" else "") + parts / unit + "." + (parts % unit).toString().padStart(places, '0')
}
