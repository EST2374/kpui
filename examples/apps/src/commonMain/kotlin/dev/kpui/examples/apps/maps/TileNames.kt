package dev.kpui.examples.apps.maps

import dev.kpui.examples.platform.Lock
import dev.kpui.examples.platform.RecentMap
import dev.kpui.examples.platform.hold
import kotlin.concurrent.Volatile

/**
 * The names read from a map's vector tiles, those looked at last kept: the places', which
 * [VectorTiles.names] writes over the tiles' pictures, and the streets' of a turned map.
 *
 * The pictures themselves are in the app's cache of images and outlive the map's screen. A map
 * opened again shows them at once and reads no tile, so its names have to be there as well:
 * without them it has no places and no stops to tap on. So has the [credit], which comes with
 * the tiles. Used from any thread.
 */
class TileNames {
    private val lock = Lock()

    // By vector tile, and by tile of the map: a street's name lies in one of its pictures.
    private val places = RecentMap<TileId, List<MapLabel>>()
    private val streets = RecentMap<TileId, List<MapStreetName>>()

    /** How many times there was something new among [places]. */
    @Volatile
    var placesCount = 0
        private set

    /** The same for [streets]. */
    @Volatile
    var streetsCount = 0
        private set

    /** Whom the server says its tiles are owed to; `null` until it was asked. */
    @Volatile
    var credit: String? = null
        internal set

    /** The names of the vector tile [tile]; `null` when it was not read, or too long ago. */
    fun places(tile: TileId): List<MapLabel>? = lock.hold { places[tile] }

    /** All of them, as they are now. */
    fun places(): Map<TileId, List<MapLabel>> = lock.hold { HashMap(places) }

    /** The streets' names by tile, as they are now. */
    fun streets(): Map<TileId, List<MapStreetName>> = lock.hold { HashMap(streets) }

    internal fun putPlaces(tile: TileId, names: List<MapLabel>) = lock.hold {
        if (places.put(tile, names) == null) placesCount++
        while (places.size > KEPT_PLACES) places.remove(places.keys.first())
    }

    internal fun putStreets(tile: TileId, names: List<MapStreetName>) = lock.hold {
        streets[tile] = names
        while (streets.size > KEPT_STREETS) streets.remove(streets.keys.first())
        streetsCount++
    }

    companion object {
        /** Of how many tiles the streets' names are kept for a turned map: more than pictures are. */
        const val KEPT_STREETS = 512

        private const val KEPT_PLACES = 64

        private val lock = Lock()
        private var last: Triple<String, String, TileNames>? = null

        /**
         * The names of the tiles at [address] in [language], the same for every map this process
         * opens. Another address or language starts anew: one map at a time is looked at.
         */
        fun of(address: String, language: String): TileNames = lock.hold {
            last?.takeIf { it.first == address && it.second == language }?.third
                ?: TileNames().also { last = Triple(address, language, it) }
        }
    }
}
