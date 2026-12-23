package dev.kpui.examples.apps.maps

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.examples.apps.weather.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

/**
 * A map the app draws itself, from vector tiles in the OpenMapTiles schema: the server sends
 * the shapes of a tile, [MapStyle] says what they look like (light and calm, or dark), and the
 * platform draws each tile once into a picture ([draw], [MapsPlatform.drawTiles]) that frames
 * then show as they would a tile from a server of pictures. So the map has the look the app
 * gives it, is sharp on every screen, and its names are in the user's language where the map's
 * makers wrote them down.
 *
 * [address] is a TileJSON's (as OpenFreeMap's `https://tiles.openfreemap.org/planet`), which
 * names the tiles' own address and how deep they go and is asked for again every
 * [REFRESH_MILLIS], or the tiles' address itself with `{z}`, `{x}` and `{y}`. One vector tile
 * holds four of the map's tiles and all the deeper ones below it ([MapStyle.sourceOf]); it is
 * fetched once (through [WebTiles], with its cache, its two requests at a time and its pause
 * after a refusal), read once, and kept in memory for the tiles around it.
 *
 * Names of places stand over the tiles ([names]) instead of in them, where a tile's edge would
 * cut them; [onNames] says when there are new ones.
 */
class VectorTiles(
    private val address: String,
    private val http: MapHttp,
    private val store: TileStore?,
    private val draw: (TilePicture) -> Image?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val language: String = "",
    /** Told what [trouble] says whenever that changed, on the UI thread. */
    private val onTrouble: (String?) -> Unit = {},
    /** Told, on the UI thread, when [names] has more to give than before. */
    private val onNames: () -> Unit = {},
) : MapTiles {
    // Vector tiles are drawn at any size: the map's deepest level is the camera's.
    override val maxLevel: Int get() = MapCamera.MAX_ZOOM.toInt()

    override val darkens: Boolean get() = true

    override fun palette(dark: Boolean): MapPalette = if (dark) MapPalette.Dark else MapPalette.Light

    @Volatile
    override var credit: String? = null
        private set

    /** What went wrong last, in words for the map's edge; `null` while all is well. */
    @Volatile
    var trouble: String? = null
        private set

    // What [onTrouble] heard last, and how many tiles' names [onNames] was told of; UI thread only.
    private var told: String? = null
    private var toldNames = 0

    /** How many requests went to the server, the TileJSON's included, for the tests. */
    val requests: Int get() = described + (source?.tiles?.requests ?: 0) + spent

    @Volatile
    private var described = 0

    // The requests of tile fetchers that a newer TileJSON replaced.
    @Volatile
    private var spent = 0

    // Where the tiles are and how deep they go, by the TileJSON's last word.
    private class Source(val tiles: WebTiles, val maxZoom: Int, val template: String, val at: Long)

    private val folder: String = Integer.toHexString(address.hashCode())
    private val resolving = Mutex()

    @Volatile
    private var source: Source? = null

    @Volatile
    private var failedAt = Long.MIN_VALUE

    private val lock = Any()

    // The vector tiles read last, the newest last; and those on their way, for the pictures that wait for the same one.
    private val read = LinkedHashMap<TileId, VectorTile>(16, 0.75f, true)
    private val reading = HashMap<TileId, Reading>()

    // A vector tile on its way: fetched for all the pictures that need it and for none of them
    // in particular, so that the one that asked first can leave the screen without the others
    // going empty. With the last of them it is let go.
    private class Reading(val tile: Deferred<VectorTile?>) {
        var waiting = 0
    }

    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // The names of the vector tiles seen, the ones looked at last kept.
    private val named = LinkedHashMap<TileId, List<MapLabel>>(64, 0.75f, true)

    @Volatile
    private var namesCount = 0

    // The names [onNames] has told of; UI thread only. A frame reads these, never the ones a
    // tile brought since: what a frame shows may only change together with a word that it did.
    private var announced: Map<TileId, List<MapLabel>> = emptyMap()

    // The streets' names of the tiles drawn without them, for a turned map: kept as the
    // places' names are, and told of in the same way.
    private val streets = LinkedHashMap<TileId, List<MapStreetName>>(64, 0.75f, true)

    @Volatile
    private var streetsCount = 0
    private var toldStreets = 0
    private var announcedStreets: Map<TileId, List<MapStreetName>> = emptyMap()

    // What [names] last gave, and for which level and tiles.
    private var arrangedFor: Any? = null
    private var arranged: List<MapLabel> = emptyList()

    override fun picture(tile: TileId): ImageRequest = Picture(tile, dark = false, shown = 0f)

    override fun picture(tile: TileId, dark: Boolean, shown: Float): ImageRequest = Picture(tile, dark, shown)

    override fun picture(tile: TileId, dark: Boolean, shown: Float, turned: Boolean): ImageRequest = Picture(tile, dark, shown, turned)

    private inner class Picture(val tile: TileId, val dark: Boolean, val shown: Float, val turned: Boolean = false) : ImageRequest() {
        override val key: Any = if (turned) listOf(address, tile, dark, "turned") else Triple(address, tile, dark)

        override suspend fun load(width: Int, height: Int): Image? {
            // As many pixels as the screen has for the tile, in steps: a picture is drawn once
            // and shown a little larger or smaller while the map zooms.
            val density = if (shown > 0f) width / shown else 1f
            val pixels = Mercator.TILE * density.roundToInt().coerceIn(1, MAX_DENSITY)
            val image = try {
                val from = source()
                if (from == null) {
                    null
                } else {
                    val sourceId = MapStyle.sourceOf(tile, from.maxZoom)
                    val vector = vectorTile(from, sourceId)
                    trouble = from.tiles.trouble
                    if (vector == null) {
                        null
                    } else {
                        val over = synchronized(lock) { named[sourceId] }
                        withContext(Dispatchers.Default) {
                            val picture = MapStyle.picture(vector, sourceId, tile, pixels, palette(dark), language, over)
                            if (turned) {
                                val names = picture.streetNames(tile)
                                synchronized(lock) {
                                    streets[tile] = names
                                    while (streets.size > KEPT_STREETS) streets.remove(streets.keys.first())
                                    streetsCount++
                                }
                                draw(picture.withoutNames())
                            } else {
                                draw(picture)
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A tile that cannot be read is a tile that is not there.
                null
            }
            // Back on the UI thread, where the loader called from.
            val now = trouble
            if (now != told) {
                told = now
                onTrouble(now)
            }
            val count = namesCount
            val streetsNow = streetsCount
            if (count != toldNames || streetsNow != toldStreets) {
                // What [names] and [streetNames] give changes here and nowhere else: with the
                // word that it did.
                if (count != toldNames) announced = synchronized(lock) { HashMap(named) }
                if (streetsNow != toldStreets) announcedStreets = synchronized(lock) { HashMap(streets) }
                toldNames = count
                toldStreets = streetsNow
                onNames()
            }
            return image
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Where the tiles are
    // ---------------------------------------------------------------------------------------------

    private suspend fun source(): Source? {
        val known = source
        val now = clock()
        if (known != null && (now - known.at < REFRESH_MILLIS || "{z}" in address)) return known
        return resolving.withLock {
            val current = source
            if (current != null && (clock() - current.at < REFRESH_MILLIS || "{z}" in address)) return@withLock current
            // After a failure the old word stands, and none is asked for again at once.
            if (clock() - failedAt in 0 until RETRY_MILLIS) return@withLock current
            val found = withContext(Dispatchers.IO) { describe(current) }
            if (found == null) {
                failedAt = clock()
                current
            } else {
                source = found
                found
            }
        }
    }

    // Reads the TileJSON, from the store while it is fresh there, else from the server.
    private suspend fun describe(current: Source?): Source? {
        if ("{z}" in address) return Source(fetcher(address), DEFAULT_MAX_ZOOM, address, clock())
        val name = "$folder/tiles.json"
        val kept = store?.read(name)
        var text: ByteArray? = kept?.takeIf { it.expires > clock() }?.bytes
        if (text == null) {
            try {
                described++
                val answer = http.get(address, mapOf("Accept" to "application/json"))
                if (answer.status in 200..299 && answer.body.isNotEmpty()) {
                    text = answer.body
                    val now = clock()
                    store?.write(name, StoredTile(answer.body, minOf(WebTiles.freshUntil(answer, now), now + REFRESH_MILLIS), null, null))
                    trouble = null
                } else {
                    trouble = "The map server answered ${answer.status}"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                trouble = "No connection to the map server"
            }
            // What was kept is better than nothing, however old: its tiles may be kept too.
            if (text == null) text = kept?.bytes
        }
        if (text == null) return null
        val json = runCatching { Json.parse(String(text, Charsets.UTF_8)) as? Map<*, *> }.getOrNull()
        val template = ((json?.get("tiles") as? List<*>)?.firstOrNull() as? String)
            ?.takeIf { (it.startsWith("https://") || it.startsWith("http://")) && "{z}" in it && "{x}" in it && "{y}" in it }
        if (template == null) {
            trouble = "The map server's answer names no tiles"
            return null
        }
        val maxZoom = ((json["maxzoom"] as? Double)?.toInt() ?: DEFAULT_MAX_ZOOM).coerceIn(0, 22)
        (json["attribution"] as? String)?.let(::plain)?.takeIf { it.isNotEmpty() }?.let { credit = it }
        // The same tiles as before: their fetcher stays, with what it knows of the server's mood.
        if (current != null && current.template == template && current.maxZoom == maxZoom) {
            return Source(current.tiles, maxZoom, template, clock())
        }
        if (current != null) spent += current.tiles.requests
        return Source(fetcher(template), maxZoom, template, clock())
    }

    // Kept under the address the user gave, not the tiles' own: a server whose tiles move to a
    // new folder every week (as OpenFreeMap's do) still finds last week's on the disk, and
    // gets asked for them again only once they are [KEEP_MILLIS] old.
    private fun fetcher(template: String) = WebTiles(
        template, http, store, clock,
        accept = "application/vnd.mapbox-vector-tile,application/x-protobuf;q=0.9",
        gzip = true,
        maxFreshMillis = KEEP_MILLIS,
        folder = folder,
    )

    // ---------------------------------------------------------------------------------------------
    // The tiles
    // ---------------------------------------------------------------------------------------------

    // The vector tile [id], read: from memory, or fetched and read once however many pictures wait for it.
    private suspend fun vectorTile(from: Source, id: TileId): VectorTile? {
        val shared = synchronized(lock) {
            read[id]?.let { return it }
            reading.getOrPut(id) { Reading(work.async(start = CoroutineStart.LAZY) { fetch(from, id) }) }.also { it.waiting++ }
        }
        try {
            return shared.tile.await()
        } finally {
            synchronized(lock) {
                shared.waiting--
                if (shared.waiting == 0) {
                    if (reading[id] === shared) reading.remove(id)
                    // Without effect on one that is done.
                    shared.tile.cancel()
                }
            }
        }
    }

    private suspend fun fetch(from: Source, id: TileId): VectorTile? {
        val bytes = withContext(Dispatchers.IO) { from.tiles.bytes(id) } ?: return null
        val decoded = VectorTile.decode(bytes, MapStyle.LAYERS)
        val names = MapStyle.labels(decoded, id, language)
        synchronized(lock) {
            if (named.put(id, names) == null) namesCount++
            while (named.size > KEPT_NAMES) named.remove(named.keys.first())
            read[id] = decoded
            while (read.size > KEPT_TILES) read.remove(read.keys.first())
        }
        return decoded
    }

    // ---------------------------------------------------------------------------------------------
    // Kept before they are looked at
    // ---------------------------------------------------------------------------------------------

    /** The deepest level the server has tiles of. */
    suspend fun deepestLevel(): Int = source()?.maxZoom ?: DEFAULT_MAX_ZOOM

    /**
     * How many bytes [ids] are in the store, which are vector tiles and not the map's; `null`
     * when one is missing. Those after the first [most] bytes are not asked about.
     */
    suspend fun keptBytes(ids: List<TileId>, most: Long): Long? {
        val from = source() ?: return null
        return withContext(Dispatchers.IO) {
            var sum = 0L
            for (id in ids) {
                if (sum >= most) break
                sum += from.tiles.keptSize(id) ?: return@withContext null
            }
            sum
        }
    }

    /**
     * Fetches the vector tiles [ids] into the store, in their order, until [most] bytes have
     * come. [onKept] hears how many are there and how large they are together, on the
     * caller's thread, which has to be one (the UI's). Fails with an [IOException] in words
     * for the user; what has come by then stays.
     */
    suspend fun save(ids: List<TileId>, most: Long, onKept: (Int, Long) -> Unit) = coroutineScope {
        val from = source() ?: throw IOException(trouble ?: "No connection to the map server")
        var next = 0
        var count = 0
        var bytes = 0L
        repeat(WebTiles.PARALLEL) {
            launch {
                while (next < ids.size && bytes < most) {
                    val id = ids[next++]
                    // Not in one statement: the sum would be read before the wait and lose
                    // what the other one adds meanwhile.
                    val size = withContext(Dispatchers.IO) { from.tiles.keep(id) }
                    bytes += size
                    onKept(++count, bytes)
                }
            }
        }
    }

    override fun names(camera: MapCamera, width: Float, height: Float): List<MapLabel> {
        val level = camera.zoom.roundToInt().coerceIn(0, maxLevel)
        val maxZoom = source?.maxZoom ?: DEFAULT_MAX_ZOOM
        val sources = LinkedHashSet<TileId>()
        for (placed in camera.tiles(width, height, maxLevel)) sources.add(MapStyle.sourceOf(placed.tile, maxZoom))
        // A turned map's names find their room anew every few degrees, not at every frame of
        // a turn: they would come and go as it turns.
        val turn = (camera.bearing / TURN_STEP).roundToInt() % (360f / TURN_STEP).toInt()
        val key = listOf(level, sources, toldNames, turn)
        if (key == arrangedFor) return arranged
        val all = ArrayList<MapLabel>()
        for (id in sources) announced[id]?.let(all::addAll)
        arranged = MapStyle.arrange(all, level, MOST_NAMES, turn * TURN_STEP)
        arrangedFor = key
        return arranged
    }

    override fun streetNames(camera: MapCamera, width: Float, height: Float): List<MapStreetName> {
        if (announcedStreets.isEmpty()) return emptyList()
        val found = ArrayList<MapStreetName>()
        for (placed in camera.tiles(width, height, maxLevel)) announcedStreets[placed.tile]?.let(found::addAll)
        return found
    }

    companion object {
        /** Of how many tiles the streets' names are kept for a turned map: more than pictures are. */
        const val KEPT_STREETS = 512

        /** The step, in degrees, in which a turned map's names find their room anew. */
        const val TURN_STEP = 15f

        /** How long a vector tile on the disk is not asked for again: the map changes slowly. */
        const val KEEP_MILLIS = 14L * 24 * 60 * 60 * 1000

        /** How often the TileJSON is asked for again while the app runs. */
        const val REFRESH_MILLIS = 6L * 60 * 60 * 1000

        /** How long a TileJSON that did not come is not asked for again. */
        const val RETRY_MILLIS = 5_000L

        /** The deepest level of vector tiles when nothing says otherwise: OpenMapTiles' own. */
        const val DEFAULT_MAX_ZOOM = 14

        // A tile's picture has at most this many pixels a point. A phone of three pixels a point
        // shows fifteen tiles: at three those are 35 MB of pictures, more than half of what the
        // loader keeps, and the level underneath while zooming comes on top; at two they are
        // 16 MB, drawn in half the time, and still twice as sharp as a server's pictures.
        private const val MAX_DENSITY = 2

        // A town's vector tile is some megabytes once read; the ones around the map's middle stay.
        private const val KEPT_TILES = 6
        private const val KEPT_NAMES = 64
        private const val MOST_NAMES = 240

        /** A TileJSON's `attribution`, which is HTML, as plain words. */
        internal fun plain(html: String): String =
            html.replace(Regex("<[^>]*>"), " ").replace("&copy;", "©").replace("&amp;", "&").replace("&nbsp;", " ")
                .replace(Regex("\\s+"), " ").trim()
    }
}
