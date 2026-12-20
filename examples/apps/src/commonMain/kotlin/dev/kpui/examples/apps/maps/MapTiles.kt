package dev.kpui.examples.apps.maps

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.decodeImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
     * The OpenStreetMap Foundation's Nominatim. Its
     * [usage policy](https://operations.osmfoundation.org/policies/nominatim/) allows one
     * request a second at most, asks for a User-Agent of the app's own and for answers to be
     * kept, and forbids searching while the user types. [Nominatim] keeps to these; an app
     * with many users needs a geocoder of its own, which the setting is for.
     */
    const val SEARCH = "https://nominatim.openstreetmap.org"

    /** What the servers' operators see: the app's name and where to reach who makes it. */
    const val USER_AGENT = "kpui-maps-example/1 (+https://github.com/EST2374/kpui)"

    /** The credit OpenStreetMap's licence asks for wherever its map shows. */
    const val CREDIT = "© OpenStreetMap contributors"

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
}

/**
 * Tiles from a web server, by a [template] with `{z}`, `{x}` and `{y}` in it, through [http]
 * and kept in [store].
 *
 * A tile is fetched when the map shows it and never ahead of that. One that is kept and fresh
 * by the server's own word (`Cache-Control: max-age`, else `Expires`, else [KEEP_MILLIS]) is
 * not asked for at all; one past that is asked for with what the server said last
 * (`If-None-Match`, `If-Modified-Since`), so that an unchanged tile costs an answer without a
 * picture. Without a connection the kept tile shows, however old. Two requests run at a time,
 * and after a refusal (403, 429, a server error) none for [PAUSE_MILLIS].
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
) : MapTiles {
    // The server's name is part of where a tile is kept: another server's tiles are others.
    private val folder: String = Integer.toHexString(template.hashCode())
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

    /** The address of [tile]. */
    fun url(tile: TileId): String =
        template.replace("{z}", tile.level.toString()).replace("{x}", tile.x.toString()).replace("{y}", tile.y.toString())

    override fun picture(tile: TileId): ImageRequest = Picture(tile)

    private inner class Picture(val tile: TileId) : ImageRequest() {
        override val key: Any = template to tile

        override suspend fun load(width: Int, height: Int): Image? {
            // A tile has one size; shown larger, it is this picture stretched.
            val image = withContext(Dispatchers.IO) { bytes(tile)?.let { runCatching { decodeImage(it) }.getOrNull() } }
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
    suspend fun bytes(tile: TileId): ByteArray? {
        val name = "$folder/${tile.level}/${tile.x}/${tile.y}"
        val kept = store?.read(name)
        if (kept != null && kept.expires > clock()) return kept.bytes
        if (clock() < pausedUntil) return kept?.bytes
        val headers = HashMap<String, String>()
        headers["Accept"] = "image/png,image/*;q=0.8"
        if (kept?.etag != null) headers["If-None-Match"] = kept.etag
        if (kept?.lastModified != null) headers["If-Modified-Since"] = kept.lastModified
        val answer = try {
            gate.withPermit {
                requests++
                http.get(url(tile), headers)
            }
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
                store?.about(name, StoredTile(kept.bytes, freshUntil(answer, now), etag(answer) ?: kept.etag, modified(answer) ?: kept.lastModified))
                kept.bytes
            }
            answer.status in 200..299 && answer.body.isNotEmpty() -> {
                trouble = null
                store?.write(name, StoredTile(answer.body, freshUntil(answer, now), etag(answer), modified(answer)))
                answer.body
            }
            answer.status == 404 -> kept?.bytes
            else -> {
                // Refused or overloaded: asking on would only make it worse.
                pausedUntil = now + PAUSE_MILLIS
                trouble = "The map server answered ${answer.status}"
                kept?.bytes
            }
        }
    }

    private fun etag(answer: HttpAnswer) = answer.headers["etag"]?.takeIf { it.isNotBlank() }

    private fun modified(answer: HttpAnswer) = answer.headers["last-modified"]?.takeIf { it.isNotBlank() }

    companion object {
        /** How long a tile is kept when the server does not say: the least its policy asks for. */
        const val KEEP_MILLIS = 7L * 24 * 60 * 60 * 1000

        /** How long no tile is asked for after the server refused one. */
        const val PAUSE_MILLIS = 60_000L

        /** How many tiles are fetched at a time. */
        const val PARALLEL = 2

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
