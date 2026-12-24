package dev.kpui.examples.apps.maps

import dev.kpui.Color
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.decodeImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Where the map's tiles and its search come from unless the settings say otherwise. */
object MapDefaults {
    /**
     * The OpenStreetMap Foundation's own tile server. Its
     * [usage policy](https://operations.osmfoundation.org/policies/tiles/) asks for exactly
     * this address, for a User-Agent of the app's own, for a cache that keeps to the server's
     * headers, for no tiles the user is not looking at, and for the credit in view at all
     * times. [WebTiles], [UrlHttp] and the view keep to each of these.
     */
    const val TILES = "https://tile.openstreetmap.org/{z}/{x}/{y}.png"

    /**
     * [OpenFreeMap](https://openfreemap.org)'s vector tiles of all of OpenStreetMap, which the
     * app draws itself where the platform can ([MapsPlatform.drawTiles]): the address of its
     * TileJSON, which names the tiles of the week. Free without a key or a limit; its
     * [terms](https://openfreemap.org/tos/) ask apps for a User-Agent of their own (as
     * [USER_AGENT] is), for no downloads of whole areas beyond what a user looks at, and its
     * data's licences for the credit in view ([VectorTiles.credit]). [VectorTiles] keeps to these.
     */
    const val VECTOR_TILES = "https://tiles.openfreemap.org/planet"

    /**
     * The OpenStreetMap Foundation's Nominatim. Its
     * [usage policy](https://operations.osmfoundation.org/policies/nominatim/) allows one
     * request a second at most, asks for a User-Agent of the app's own and for answers to be
     * kept, and forbids searching while the user types. [Nominatim] keeps to these; an app
     * with many users needs a geocoder of its own, which the setting is for.
     */
    const val SEARCH = "https://nominatim.openstreetmap.org"

    /**
     * Transitous's MOTIS server, for routes by public transport across Europe and for places
     * while they are typed. Its [usage policy](https://transitous.org/api/) is kept in
     * [Transitous] and [PlaceSuggestions].
     */
    const val ROUTES = Transitous.SERVER

    /** What the servers' operators see: the app's name and where to reach who makes it. */
    const val USER_AGENT = "kpui-maps-example/1 (+https://github.com/EST2374/kpui)"

    /** The credit OpenStreetMap's licence asks for wherever its map shows. */
    const val CREDIT = "© OpenStreetMap contributors"

    /** The page of who serves [VECTOR_TILES], with its way to donate. */
    const val VECTOR_ABOUT = "https://openfreemap.org"

    /** The credit for [VECTOR_TILES] until its TileJSON has said it in its own words: the same ones. */
    const val VECTOR_CREDIT = "OpenFreeMap © OpenMapTiles Data from OpenStreetMap"

    /** The deepest level the default server has tiles for. */
    const val MAX_LEVEL = 19
}

/** What a web server answered: [headers] by their names in lower case. */
class HttpAnswer(val status: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap())

/** Fetches [url] with the request [headers] given; throws [IOException] when no answer comes. */
fun interface MapHttp {
    suspend fun get(url: String, headers: Map<String, String>): HttpAnswer
}

/**
 * [MapHttp] with the JDK's own client, which Android has as well. Every request names the app
 * in its `User-Agent` ([userAgent]; servers block a library's default). It sends no `Referer`,
 * which is for websites, and leaves the connection's `useCaches` alone: turning that off
 * makes the client add `Cache-Control: no-cache`, which tile servers ask apps not to send.
 */
class UrlHttp(private val userAgent: String = MapDefaults.USER_AGENT) : MapHttp {
    override suspend fun get(url: String, headers: Map<String, String>): HttpAnswer = withContext(Dispatchers.IO) {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", userAgent)
            for ((name, value) in headers) connection.setRequestProperty(name, value)
            val status = connection.responseCode
            // Read to the end and closed, whatever the answer: the connection then serves the
            // next tile, instead of a new one being opened for each.
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val read = stream?.use { it.readBytes() } ?: ByteArray(0)
            val answered = HashMap<String, String>()
            for ((name, values) in connection.headerFields) {
                if (name != null && values.isNotEmpty()) answered[name.lowercase(Locale.US)] = values.last()
            }
            HttpAnswer(status, if (status in 200..299) read else ByteArray(0), answered)
        } catch (e: IOException) {
            connection.disconnect()
            throw e
        }
    }
}

/** A tile as it was kept: its bytes, until when the server called it fresh, and what to ask again with. */
class StoredTile(val bytes: ByteArray, val expires: Long, val etag: String?, val lastModified: String?)

/**
 * The tiles kept on disk, under [directory]: a tile seen once is not fetched again while the
 * server's headers call it fresh, and shows without a connection after that. Each tile is a
 * file with a second one beside it for what the server said about it.
 */
class TileStore(private val directory: File, private val maxBytes: Long = 96L * 1024 * 1024) {
    private fun file(name: String) = File(directory, name)

    fun read(name: String): StoredTile? {
        val file = file(name)
        if (!file.isFile) return null
        return try {
            val about = File(file.path + ABOUT).takeIf { it.isFile }?.readLines() ?: emptyList()
            StoredTile(
                file.readBytes(),
                about.getOrNull(0)?.toLongOrNull() ?: 0L,
                about.getOrNull(1)?.takeIf { it.isNotEmpty() },
                about.getOrNull(2)?.takeIf { it.isNotEmpty() },
            )
        } catch (e: IOException) {
            null
        }
    }

    /** Keeps [tile] under [name]; a disk that is full or read-only costs the cache, not the map. */
    fun write(name: String, tile: StoredTile) {
        try {
            val file = file(name)
            file.parentFile?.mkdirs()
            // Written beside and moved into place: a reader never finds half a picture.
            val part = File(file.path + ".part")
            part.writeBytes(tile.bytes)
            if (!part.renameTo(file)) {
                file.delete()
                part.renameTo(file)
            }
            about(name, tile)
        } catch (e: IOException) {
            // Nothing kept; the tile still shows.
        }
    }

    /** Notes that the server called what is kept under [name] fresh again, until [tile]'s time. */
    fun about(name: String, tile: StoredTile) {
        try {
            File(file(name).path + ABOUT).writeText("${tile.expires}\n${tile.etag.orEmpty()}\n${tile.lastModified.orEmpty()}\n")
        } catch (e: IOException) {
            // The next start asks the server again.
        }
    }

    /** How large the tile kept under [name] is, in bytes, without reading it; `null` when none is. */
    fun size(name: String): Long? = file(name).takeIf { it.isFile }?.length()

    /** Until when the server called the tile kept under [name] fresh; 0 when nothing says. */
    fun freshUntil(name: String): Long = try {
        File(file(name).path + ABOUT).takeIf { it.isFile }?.useLines { it.firstOrNull() }?.toLongOrNull() ?: 0L
    } catch (e: IOException) {
        0L
    }

    /** Counts what is kept under [name] as written just now, so that [trim] takes others first. */
    fun touch(name: String) {
        val now = System.currentTimeMillis()
        file(name).setLastModified(now)
        File(file(name).path + ABOUT).setLastModified(now)
    }

    /**
     * Deletes the tiles written longest ago until three quarters of [maxBytes] are left, when
     * there are more than that. Walks the whole directory: call it once, off the UI thread.
     */
    fun trim() {
        val files = directory.walkTopDown().filter { it.isFile }.toList()
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= maxBytes * 3 / 4) break
            total -= file.length()
            file.delete()
        }
    }

    private companion object {
        const val ABOUT = ".about"
    }
}

/** Where a map's pictures come from. */
interface MapTiles {
    /** The deepest level there are tiles for. */
    val maxLevel: Int

    /** The picture of [tile]. Requests of one tile are equal, so the picture is loaded once. */
    fun picture(tile: TileId): ImageRequest

    /**
     * The picture of [tile] for a map in a [dark] theme, [shown] points wide. Tiles that
     * [darkens] come darkened here; the others come as they are, and the map dims them.
     * [shown] tells, against the pixels the picture is loaded at, how dense the screen is.
     */
    fun picture(tile: TileId, dark: Boolean, shown: Float): ImageRequest = picture(tile)

    /**
     * The same for a map that may be turned: with [turned], tiles that are drawn here come
     * without their streets' names, which would turn with the picture and stand on their
     * heads; the map writes them over the tiles instead ([streetNames]). Tiles that are
     * pictures from a server have their names as they are.
     */
    fun picture(tile: TileId, dark: Boolean, shown: Float, turned: Boolean): ImageRequest = picture(tile, dark, shown)

    /**
     * The streets' names of the tiles that cover [width] × [height] pixels of the map along
     * its own axes where [camera] looks, of those that [picture] has drawn without them.
     */
    fun streetNames(camera: MapCamera, width: Float, height: Float): List<MapStreetName> = emptyList()

    /** Whether [picture] makes its tiles dark itself in a dark theme. */
    val darkens: Boolean get() = false

    /**
     * The names that stand over the tiles where [camera] shows a box of [width] × [height]
     * pixels: tiles that are drawn here ([VectorTiles]) leave out the names a tile's edge would
     * cut, and the map writes them over the tiles instead. None for tiles that are pictures.
     */
    fun names(camera: MapCamera, width: Float, height: Float): List<MapLabel> = emptyList()

    /** The colours the tiles are drawn in, for what lies around and over them; `null` for tiles that are pictures. */
    fun palette(dark: Boolean): MapPalette? = null

    /** Whom the tiles are owed to, in the server's own words; `null` when it says nothing. */
    val credit: String? get() = null
}

/**
 * How a light map becomes a dark one without a server of dark tiles: each colour inverted with
 * its hue turned back (so water stays blue and parks green), then pressed into the dark range
 * between [FLOOR] and [FLOOR] + [RANGE]. Light land comes out a dark grey, roads darker still
 * and the black of names a light grey, which is what a dark map looks like.
 *
 * [matrix] is that as a colour matrix of four rows of five (the fifth column an offset in
 * 0..1); platforms hand it to their colour filters ([MapsPlatform.darkTiles]).
 */
object DarkMap {
    /** The darkest a colour becomes: what white turns into. */
    const val FLOOR = 0.09f

    /** How far the colours spread above [FLOOR]: black turns into [FLOOR] + [RANGE]. */
    const val RANGE = 0.8f

    // A turn of the hue by half a circle, which keeps the brightness (each row sums to one).
    private val hue = floatArrayOf(
        -0.574f, 1.430f, 0.144f,
        0.426f, 0.430f, 0.144f,
        0.426f, 1.430f, -0.856f,
    )

    /** The colour matrix, rows of red, green, blue and alpha. */
    val matrix: FloatArray = FloatArray(20).also { m ->
        for (row in 0 until 3) {
            for (column in 0 until 3) m[row * 5 + column] = -RANGE * hue[row * 3 + column]
            m[row * 5 + 4] = FLOOR + RANGE
        }
        m[18] = 1f
    }

    /** [color] as the dark map shows it. */
    fun color(color: Color): Color {
        val r = color.red / 255f
        val g = color.green / 255f
        val b = color.blue / 255f
        fun channel(row: Int): Int =
            ((matrix[row * 5] * r + matrix[row * 5 + 1] * g + matrix[row * 5 + 2] * b + matrix[row * 5 + 4]).coerceIn(0f, 1f) * 255f).roundToInt()
        return Color((color.alpha shl 24) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2))
    }
}

/**
 * Tiles from a web server, by a [template] with `{z}`, `{x}` and `{y}` in it, through [http]
 * and kept in [store].
 *
 * A template with `{r}` names a server that has tiles of twice the pixels (`@2x` where `{r}`
 * stands, nothing for the ordinary ones): on a screen of one and a half pixels a point and
 * more those are fetched instead, one picture for one tile still. A template without it (as
 * OpenStreetMap's own) gets ordinary tiles on every screen, drawn larger: fetching the next
 * level's four tiles instead would ask its server four times as much as the map shows.
 * In a dark theme [darken] makes each tile dark, when the platform can.
 *
 * A tile is fetched when the map shows it and never ahead of that. One that is kept and fresh
 * by the server's own word (`Cache-Control: max-age`, else `Expires`, else [KEEP_MILLIS]) is
 * not asked for at all; one past that is asked for with what the server said last
 * (`If-None-Match`, `If-Modified-Since`), so that an unchanged tile costs an answer without a
 * picture. Without a connection the kept tile shows, however old. Two requests run at a time,
 * and after a refusal (403, 429, a server error) none for [PAUSE_MILLIS].
 *
 * Every request costs a phone's radio, which is most of what a map costs its battery. So a
 * level's tiles are asked for only once the map has stayed on it for [LEVEL_REST_MILLIS]: two
 * fingers that zoom out by five levels pass four that nobody looks at. And a request that is
 * on its way when its tile leaves the screen is read to its end and kept, instead of being
 * paid for and thrown away.
 */
class WebTiles(
    private val template: String,
    private val http: MapHttp,
    private val store: TileStore?,
    private val clock: () -> Long = System::currentTimeMillis,
    override val maxLevel: Int = MapDefaults.MAX_LEVEL,
    /**
     * Told what [trouble] says whenever that changed, on the UI thread, when a picture has
     * been loaded or has failed: the app's state can follow from here.
     */
    private val onTrouble: (String?) -> Unit = {},
    /** Turns a tile's bytes into its dark picture (with [DarkMap.matrix]); `null` where the platform cannot. */
    private val darken: ((ByteArray) -> Image?)? = null,
    /** What the requests' `Accept` says: pictures, unless the tiles are something else ([VectorTiles]). */
    private val accept: String = "image/png,image/*;q=0.8",
    /**
     * Whether to ask for gzipped answers. The bytes then come as the server packed them and
     * are kept so; only for tiles whose reader unpacks them, never for pictures.
     */
    private val gzip: Boolean = false,
    /** The longest a tile counts as fresh, whatever the server says. */
    private val maxFreshMillis: Long = Long.MAX_VALUE,
    // The server's name is part of where a tile is kept: another server's tiles are others.
    private val folder: String = Integer.toHexString(template.hashCode()),
) : MapTiles {
    private val gate = Semaphore(PARALLEL)

    @Volatile
    private var pausedUntil = 0L

    /** What went wrong with the last tile, in words for the map's edge; `null` while all is well. */
    @Volatile
    var trouble: String? = null
        private set

    // What [onTrouble] heard last; read and written on the UI thread only.
    private var told: String? = null

    /** How many requests went to the server, for the tests. */
    @Volatile
    var requests = 0
        private set

    /** Whether the server has tiles of twice the pixels, named by `{r}` in the template. */
    val hasDense: Boolean = "{r}" in template

    override val darkens: Boolean get() = darken != null

    /** The address of [tile], of twice the pixels when [dense] and the server has those. */
    fun url(tile: TileId, dense: Boolean = false): String =
        template.replace("{z}", tile.level.toString()).replace("{x}", tile.x.toString()).replace("{y}", tile.y.toString())
            .replace("{r}", if (dense && hasDense) "@2x" else "")

    override fun picture(tile: TileId): ImageRequest = Picture(tile, dark = false, shown = 0f)

    override fun picture(tile: TileId, dark: Boolean, shown: Float): ImageRequest = Picture(tile, dark && darken != null, shown)

    private inner class Picture(val tile: TileId, val dark: Boolean, val shown: Float) : ImageRequest() {
        // Density is not part of the key: a window's screen keeps its density, so the first
        // load of a tile is the one it needs.
        override val key: Any = if (dark) Triple(template, tile, true) else template to tile

        override suspend fun load(width: Int, height: Int): Image? {
            // A tile has one size; shown larger, it is this picture stretched.
            val dense = hasDense && shown > 0f && width >= shown * DENSE
            val image = withContext(Dispatchers.IO) {
                bytes(tile, dense)?.let { bytes ->
                    runCatching { if (dark) darken!!(bytes) else decodeImage(bytes) }.getOrNull()
                }
            }
            // Back on the UI thread, where the loader called from.
            val now = trouble
            if (now != told) {
                told = now
                onTrouble(now)
            }
            return image
        }
    }

    /** The bytes of [tile]'s picture, from the store or the server; `null` when neither has it. */
    suspend fun bytes(tile: TileId, dense: Boolean = false): ByteArray? {
        val twice = dense && hasDense
        val name = name(tile) + if (twice) "@2x" else ""
        val kept = store?.read(name)
        if (kept != null && kept.expires > clock()) return kept.bytes
        if (clock() < pausedUntil) return kept?.bytes
        stay(tile.level)
        // Up to here a tile nobody waits for any more is let go; from here on it is kept.
        return gate.withPermit { withContext(NonCancellable) { ask(tile, twice, name, kept) } }
    }

    private fun name(tile: TileId) = "$folder/${tile.level}/${tile.x}/${tile.y}"

    /** How large [tile] is in the store, in bytes; `null` when it is not there. */
    fun keptSize(tile: TileId): Long? = store?.size(name(tile))

    /**
     * Sees to it that [tile] is in the store and fresh, and returns how large it is there, in
     * bytes; 0 for a tile the server does not have. Fails with an [IOException] that says why
     * where that cannot be.
     */
    suspend fun keep(tile: TileId): Long {
        val store = store ?: throw IOException("There is no place to save the map")
        val name = name(tile)
        val size = store.size(name)
        if (size != null && store.freshUntil(name) > clock()) {
            store.touch(name)
            return size
        }
        gate.withPermit {
            if (clock() < pausedUntil) throw IOException(trouble ?: "The map server wants to be left alone")
            val got = withContext(NonCancellable) { ask(tile, twice = false, name, store.read(name)) }
            // Words of before are gone once a tile came; what is said now is about this one.
            trouble?.let { throw IOException(it) }
            if (got == null) return 0L
        }
        return store.size(name)?.also { store.touch(name) } ?: throw IOException("There is no room to save the map")
    }

    // The level asked for last, and since when, in nanoseconds.
    private var level = -1
    private var levelSince = 0L

    // Waits until the map has stayed on [level] for a moment.
    private suspend fun stay(level: Int) {
        val now = System.nanoTime()
        val waited = synchronized(gate) {
            if (level != this.level) {
                // The first level is where the map opens: nobody passes through it.
                levelSince = if (this.level < 0) now - LEVEL_REST_MILLIS * 1_000_000 else now
                this.level = level
            }
            (now - levelSince) / 1_000_000
        }
        if (waited < LEVEL_REST_MILLIS) delay(LEVEL_REST_MILLIS - waited)
    }

    private suspend fun ask(tile: TileId, twice: Boolean, name: String, kept: StoredTile?): ByteArray? {
        val headers = HashMap<String, String>()
        headers["Accept"] = accept
        if (gzip) headers["Accept-Encoding"] = "gzip"
        if (kept?.etag != null) headers["If-None-Match"] = kept.etag
        if (kept?.lastModified != null) headers["If-Modified-Since"] = kept.lastModified
        val answer = try {
            requests++
            http.get(url(tile, twice), headers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            trouble = "No connection to the map server"
            return kept?.bytes
        }
        val now = clock()
        return when {
            answer.status == 304 && kept != null -> {
                trouble = null
                store?.about(name, StoredTile(kept.bytes, fresh(answer, now), etag(answer) ?: kept.etag, modified(answer) ?: kept.lastModified))
                kept.bytes
            }
            answer.status in 200..299 && answer.body.isNotEmpty() -> {
                trouble = null
                store?.write(name, StoredTile(answer.body, fresh(answer, now), etag(answer), modified(answer)))
                answer.body
            }
            answer.status == 404 -> kept?.bytes
            else -> {
                // Refused or overloaded: asking on would only make it worse.
                pausedUntil = now + PAUSE_MILLIS
                trouble = serverTrouble(answer.status)
                kept?.bytes
            }
        }
    }

    private fun fresh(answer: HttpAnswer, now: Long): Long {
        val until = freshUntil(answer, now)
        return if (maxFreshMillis == Long.MAX_VALUE) until else minOf(until, now + maxFreshMillis)
    }

    private fun etag(answer: HttpAnswer) = answer.headers["etag"]?.takeIf { it.isNotBlank() }

    private fun modified(answer: HttpAnswer) = answer.headers["last-modified"]?.takeIf { it.isNotBlank() }

    companion object {
        /** How long a tile is kept when the server does not say: the least its policy asks for. */
        const val KEEP_MILLIS = 7L * 24 * 60 * 60 * 1000

        /** How long no tile is asked for after the server refused one. */
        const val PAUSE_MILLIS = 60_000L

        /** How long the map has to stay on a level before its tiles are asked for. */
        const val LEVEL_REST_MILLIS = 150L

        /** How many tiles are fetched at a time. */
        const val PARALLEL = 2

        /** From how many pixels a point on the screen on a template's `{r}` asks for tiles of twice the pixels. */
        const val DENSE = 1.5f

        /**
         * Until when [answer], which came at [now], is fresh by its own headers: `max-age` of
         * `Cache-Control`, else `Expires`, else [KEEP_MILLIS]. `no-cache` and `no-store` make
         * it stale at once, so the next look asks again.
         */
        fun freshUntil(answer: HttpAnswer, now: Long): Long {
            val control = answer.headers["cache-control"]?.lowercase(Locale.US)
            if (control != null) {
                val directives = control.split(',').map { it.trim() }
                if ("no-cache" in directives || "no-store" in directives) return now
                val age = directives.firstOrNull { it.startsWith("max-age=") }?.substringAfter('=')?.toLongOrNull()
                if (age != null) return now + age.coerceAtLeast(0) * 1000
            }
            val expires = answer.headers["expires"]?.let(::httpDate)
            if (expires != null) return expires
            return now + KEEP_MILLIS
        }

        /** The moment an HTTP date names ("Sun, 06 Nov 1994 08:49:37 GMT"); `null` for anything else. */
        internal fun httpDate(text: String): Long? = try {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
            format.timeZone = TimeZone.getTimeZone("GMT")
            format.parse(text.trim())?.time
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * What the map says when its server answers [status] instead of tiles. The number says nothing to
 * most people, but goes along when they report it.
 */
internal fun serverTrouble(status: Int): String =
    if (status == 429) "The map server is busy. The map comes back by itself"
    else "The map server has a problem ($status). The map comes back by itself"
