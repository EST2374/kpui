package dev.kpui.examples.apps.maps

import dev.kpui.Entity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/** How far the map along a route is kept on the phone. */
enum class OfflineState {
    /** Not looked up yet, or the tile server is not one to keep tiles of. */
    Unknown,

    /** Some or all of it is missing. */
    Missing,

    /** On its way: [OfflineMap.share] of it has come. */
    Saving,

    /** All of it is kept, or as much as [OfflineMap.MOST_BYTES] hold. */
    Kept,
}

/**
 * The map along a route, saved before setting out (W8 in APPS-ROADMAP.md): a tram's tunnel and
 * a train between two towns have no connection, and what is on the disk already does not wake
 * the radio on the way, which is most of what a map costs a phone's battery.
 *
 * Only for a map drawn here from vector tiles ([available]): OpenFreeMap allows a user to start
 * such a download, up to 3000 tiles and 50 MB; OpenStreetMap's own server of pictures forbids
 * it. Nothing is ever saved without [save] being pressed. The tiles go where the ones looked at
 * go ([TileStore]) and count as the newest there, so that others make room before them; whether
 * they are all still there is looked up each time a route is shown ([look]).
 */
class OfflineMap internal constructor(private val maps: MapsModel) : Entity() {
    /** What is known of the route shown. */
    var state: OfflineState by state(OfflineState.Unknown)
        private set

    /** How much of it has come while [OfflineState.Saving], from 0 to 1. */
    var share: Float by state(0f)
        private set

    /** How much it is, in bytes: so far while saving, in all once kept. */
    var bytes: Long by state(0L)
        private set

    /** Why the last [save] ended early, in words; `null` when it did not. */
    var trouble: String? by state(null)
        private set

    /** Whether [save] was pressed for the route shown: the view then says what became of it. */
    var told: Boolean by state(false)
        private set

    // The route all this is about, and the tiles it needs.
    private var route: Itinerary? = null
    private var job: Job? = null

    /** Whether the map comes from a server whose tiles may be saved, and there is a place for them. */
    val available: Boolean get() = maps.keepsTiles && maps.tiles is VectorTiles

    /** The route [shown] is in detail now: is its map on the phone? A save of another one ends. */
    internal fun look(shown: Itinerary) {
        if (shown === route) return
        forget()
        route = shown
        val tiles = maps.tiles as? VectorTiles ?: return
        if (!available) return
        job = launch {
            val kept = tiles.keptBytes(needed(tiles, shown), MOST_BYTES)
            bytes = kept ?: 0L
            state = if (kept != null) OfflineState.Kept else OfflineState.Missing
        }
    }

    /** Fetches what is missing of the map along the route shown, or has grown old. */
    fun save() {
        val route = route ?: return
        val tiles = maps.tiles as? VectorTiles ?: return
        if (!available || state == OfflineState.Saving) return
        job?.cancel()
        state = OfflineState.Saving
        told = true
        share = 0f
        bytes = 0L
        trouble = null
        job = launch {
            try {
                val needed = needed(tiles, route)
                tiles.save(needed, MOST_BYTES) { count, size ->
                    // In whole steps: a hundred of them are enough for a line of text.
                    share = max(share, floor(100f * count / needed.size) / 100f)
                    bytes = size
                }
                state = OfflineState.Kept
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                trouble = e.message
                state = OfflineState.Missing
            }
        }
    }

    /** Leaves off saving; what has come stays, and the next [save] goes on from there. */
    fun stop() {
        if (state != OfflineState.Saving) return
        job?.cancel()
        state = OfflineState.Missing
        told = false
    }

    // Another route, or another tile server: what was known is of the one before.
    internal fun forget() {
        job?.cancel()
        route = null
        state = OfflineState.Unknown
        trouble = null
        told = false
    }

    private suspend fun needed(tiles: VectorTiles, route: Itinerary): List<TileId> {
        val deepest = tiles.deepestLevel()
        return withContext(Dispatchers.Default) { RouteTiles.along(route, deepest) }
    }

    override fun release() {
        job?.cancel()
        super.release()
    }

    companion object {
        /** The most one route's map takes, in bytes: what OpenFreeMap allows a user to save at once. */
        const val MOST_BYTES = 50L * 1024 * 1024

        /** [bytes] in words: "0.4 MB", "12 MB". */
        fun size(bytes: Long): String {
            // Something is never nothing.
            val tenths = ((bytes * 10 + MEGABYTE / 2) / MEGABYTE).coerceAtLeast(if (bytes > 0) 1 else 0)
            return if (tenths >= 100) "${(tenths + 5) / 10} MB" else "${tenths / 10}.${tenths % 10} MB"
        }

        private const val MEGABYTE = 1024L * 1024
    }
}

/** Which tiles a route's map needs. */
internal object RouteTiles {
    /** The most tiles for one route: a third of what OpenFreeMap allows at once. */
    const val MOST = 1_000

    // How far beside the way the map reaches, in tiles of the level: what a phone shows around
    // its place on the deepest one, and about a screen on the ones above, where one looks around.
    private const val BESIDE = 0.35
    private const val AROUND = 0.5

    // How far from a stop its surroundings go, in tiles of the deepest level.
    private const val NEAR = 1.5

    /**
     * The vector tiles that show [route] from all of it at once down to [deepest], the ones
     * missed most first: the levels above, then the walks and what lies around the stops, then
     * the rides in between, which a long journey can go without. At most [most]. The same ones
     * for a route that was kept ([SavedRoutes]), whose ways have fewer points: that its map is on
     * the phone would else not be seen for a tile or two at the edge.
     */
    fun along(route: Itinerary, deepest: Int, most: Int = MOST): List<TileId> {
        val lines = route.legs.map { leg ->
            leg.path.thinned(SavedRoutes.THIN).ifEmpty { listOf(leg.from.point) + leg.stops.map { it.point } + leg.to.point }
        }
        val points = lines.flatten()
        if (points.isEmpty()) return emptyList()
        val wide = max(
            points.maxOf { Mercator.x(it.longitude) } - points.minOf { Mercator.x(it.longitude) },
            points.maxOf { Mercator.y(it.latitude) } - points.minOf { Mercator.y(it.latitude) },
        )
        // From the level where half a tile is as large as the route: a tile is drawn 512 pixels
        // wide, and a phone that shows directions has half of that left for the whole route.
        var level = deepest
        while (level > 0 && wide * (1 shl level) > 0.5) level--
        val found = LinkedHashSet<TileId>()
        while (level < deepest) {
            for (line in lines) cover(line, level, AROUND, found)
            level++
        }
        for ((leg, line) in route.legs.zip(lines)) {
            if (!leg.mode.transit) cover(line, deepest, BESIDE, found)
            cover(line.take(1), deepest, NEAR / 2, found)
            cover(line.takeLast(1), deepest, NEAR / 2, found)
        }
        for (line in lines) cover(line, deepest, BESIDE, found)
        return if (found.size > most) found.take(most) else found.toList()
    }

    // Adds the tiles of [level] that come within [margin] tiles of [line].
    private fun cover(line: List<GeoPoint>, level: Int, margin: Double, into: MutableSet<TileId>) {
        val count = 1 shl level
        var lastX = 0.0
        var lastY = 0.0
        for ((index, point) in line.withIndex()) {
            val x = Mercator.x(point.longitude) * count
            val y = Mercator.y(point.latitude) * count
            // Along a long straight piece in steps that no tile fits between.
            val steps = if (index == 0) 1 else ceil(max(abs(x - lastX), abs(y - lastY)) / STEP).toInt().coerceAtLeast(1)
            for (step in 1..steps) {
                val part = step.toDouble() / steps
                val atX = if (index == 0) x else lastX + (x - lastX) * part
                val atY = if (index == 0) y else lastY + (y - lastY) * part
                for (column in floor(atX - margin).toInt()..floor(atX + margin).toInt()) {
                    for (row in floor(atY - margin).toInt()..floor(atY + margin).toInt()) {
                        // East of the last column the world starts again; past the poles is nothing.
                        if (row in 0 until count) into.add(TileId(level, column.mod(count), row))
                    }
                }
            }
            lastX = x
            lastY = y
        }
    }

    private const val STEP = 0.25
}
