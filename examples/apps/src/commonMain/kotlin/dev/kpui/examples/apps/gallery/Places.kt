package dev.kpui.examples.apps.gallery

import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round

/** A spot on the earth in degrees, as a photo's own data (EXIF) gives it. */
data class Position(val latitude: Double, val longitude: Double)

/** How far the gallery has got in finding where the photos were taken (G8). */
enum class PlacesState {
    /** Not started: the places are looked for only once the search opens. */
    Idle,

    /** Reading the photos' positions; [GalleryModel.places] grows meanwhile. */
    Reading,

    /** Every photo read; new ones are read as they come. */
    Done,

    /** The platform keeps the positions from the app (Android without `ACCESS_MEDIA_LOCATION`). */
    NotAllowed,
}

/**
 * The places the gallery found its photos at (APPS-ROADMAP.md, G8): each photo's position from
 * its own data, and the town at it from the source's geocoder ([MediaSource.townAt]), both kept
 * in [file] so that a photo is read once and a spot is asked for once, not on every start.
 *
 * Positions are grouped in cells of [CELL] degrees (about 2 km): the geocoder is asked about one
 * photo of a cell and the answer holds for the cell. Where it has no answer (no geocoder, no
 * network, the sea), the place is named by its coarse coordinates and asked again next time.
 * It is asked at all only while the user wants the names ([GalleryModel.townNames]).
 *
 * The file is a line per fact, appended as they are found and rewritten without stale lines
 * when a read is complete: `p id bytes lat lon` (a position), `n id bytes` (none),
 * `t cell name` (a town). A later line wins over an earlier one.
 */
class PlaceIndex(private val file: File? = null) {
    private val positions = HashMap<String, Position?>()
    private val towns = HashMap<Long, String>()
    private val pending = StringBuilder()
    private var loaded = false
    private var stale = 0

    /** Reads [file] once; later calls do nothing. A file that cannot be read counts as empty. */
    fun load() {
        if (loaded) return
        loaded = true
        val f = file ?: return
        if (!f.isFile) return
        try {
            f.forEachLine { line -> readLine(line) }
        } catch (e: Exception) {
            positions.clear()
            towns.clear()
        }
    }

    private fun readLine(line: String) {
        val parts = line.split(' ', limit = 5)
        when (parts.firstOrNull()) {
            "p" -> if (parts.size == 5) {
                val lat = parts[3].toDoubleOrNull()
                val lon = parts[4].toDoubleOrNull()
                if (lat != null && lon != null) put(parts[1] + ":" + parts[2], Position(lat, lon))
            }
            "n" -> if (parts.size >= 3) put(parts[1] + ":" + parts[2], null)
            "t" -> {
                val town = line.split(' ', limit = 3)
                val cell = town.getOrNull(1)?.toLongOrNull()
                if (cell != null && town.size == 3 && town[2].isNotEmpty()) towns[cell] = town[2]
            }
        }
    }

    private fun put(key: String, position: Position?) {
        if (positions.containsKey(key)) stale++
        positions[key] = position
    }

    // A photo whose file was replaced (another size) is read again.
    private fun keyOf(item: MediaItem): String = "${item.id}:${item.bytes}"

    /** Whether [item]'s position, or that it has none, is known already. */
    fun known(item: MediaItem): Boolean = positions.containsKey(keyOf(item))

    /** Where [item] was taken, or `null` where it does not say or is not read yet. */
    fun positionOf(item: MediaItem): Position? = positions[keyOf(item)]

    /** Notes where [item] was taken; `null` when it does not say. */
    fun record(item: MediaItem, position: Position?) {
        val key = keyOf(item)
        if (positions.containsKey(key)) stale++
        positions[key] = position
        if (position == null) pending.append("n ${item.id} ${item.bytes}\n")
        else pending.append("p ${item.id} ${item.bytes} ${position.latitude} ${position.longitude}\n")
    }

    /** The town the geocoder named for [cell], or `null` when it has not (yet). */
    fun townOf(cell: Long): String? = towns[cell]

    /** Notes the town at [cell]. */
    fun recordTown(cell: Long, name: String) {
        val clean = name.replace('\n', ' ').trim()
        if (clean.isEmpty()) return
        towns[cell] = clean
        pending.append("t $cell $clean\n")
    }

    /** Appends what was found since the last call to [file]. */
    fun flush() {
        val f = file ?: return pending.setLength(0)
        if (pending.isEmpty()) return
        try {
            f.parentFile?.mkdirs()
            f.appendText(pending.toString())
        } catch (e: Exception) {
            // Found again on the next start.
        }
        pending.setLength(0)
    }

    /**
     * Rewrites [file] with only what still matters for [media]: photos that were deleted or
     * replaced and lines written twice drop out. Done when a read is complete, and only when
     * there is something to drop.
     */
    fun compact(media: List<MediaItem>) {
        val f = file ?: return
        flush()
        val keep = HashSet<String>(media.size)
        for (item in media) keep += keyOf(item)
        val gone = positions.keys.count { it !in keep }
        if (gone == 0 && stale == 0) return
        positions.keys.retainAll(keep)
        val text = StringBuilder()
        for ((key, position) in positions) {
            val (id, bytes) = key.split(':')
            if (position == null) text.append("n $id $bytes\n")
            else text.append("p $id $bytes ${position.latitude} ${position.longitude}\n")
        }
        for ((cell, name) in towns) text.append("t $cell $name\n")
        try {
            val next = File(f.path + ".new")
            next.writeText(text.toString())
            if (!next.renameTo(f)) {
                f.delete()
                next.renameTo(f)
            }
            stale = 0
        } catch (e: Exception) {
            // The appended file still holds everything; compacting can wait.
        }
    }

    /**
     * The places of [media] (newest first), each an [Album] with the key [Album.place]: by town
     * where it is known, else by coarse coordinates; the places with the most photos first.
     * Without [towns] all of them go by their coordinates, also where a town is known.
     */
    fun places(media: List<MediaItem>, towns: Boolean = true): List<Album> {
        val byName = LinkedHashMap<String, ArrayList<MediaItem>>()
        for (item in media) {
            if (item.video) continue
            val p = positionOf(item) ?: continue
            byName.getOrPut(if (towns) nameOf(p) else coarse(p)) { ArrayList() } += item
        }
        return byName.entries
            .sortedWith(compareByDescending<Map.Entry<String, List<MediaItem>>> { it.value.size }.thenBy { it.key })
            .map { (name, items) -> Album(Album.place(name), name, items) }
    }

    /** The place's name for [position]: its cell's town, or its coordinates to a tenth of a degree. */
    fun nameOf(position: Position): String = towns[cellOf(position)] ?: coarse(position)

    companion object {
        /** The side of a cell in degrees: about 2 km, smaller than a town. */
        const val CELL = 0.02

        /** The cell [position] lies in. */
        fun cellOf(position: Position): Long {
            val lat = floor((position.latitude + 90.0) / CELL).toLong()
            val lon = floor((position.longitude + 180.0) / CELL).toLong()
            return lat * 100_000 + lon
        }

        /** A place by its coordinates, rounded to a tenth of a degree (about 10 km): "48.2° N, 16.4° E". */
        fun coarse(position: Position): String = "${deg(position.latitude, 10.0, "N", "S")}, ${deg(position.longitude, 10.0, "E", "W")}"

        /** A place as degrees, rounded to about 10 m: "48.2082° N, 16.3738° E", as the details show it. */
        fun exact(latitude: Double, longitude: Double): String =
            "${deg(latitude, 10_000.0, "N", "S")}, ${deg(longitude, 10_000.0, "E", "W")}"

        private fun deg(v: Double, scale: Double, plus: String, minus: String): String {
            // Whole steps of 1 / scale, written out digit by digit: a Double below a thousandth
            // prints as "5.0E-4", which a photo taken on the prime meridian or the equator has.
            val steps = round(abs(v) * scale).toLong()
            val per = scale.toLong()
            val digits = per.toString().length - 1
            val fraction = (steps % per).toString().padStart(digits, '0').trimEnd('0').ifEmpty { "0" }
            return "${steps / per}.$fraction° ${if (v >= 0) plus else minus}"
        }
    }
}

/**
 * The search of the gallery (G8): which media a query finds. A query is words; an item is found
 * when each word starts a word of its album ("whats" finds WhatsApp Images; a favourite is in
 * "Favourites"), of the month and day it was taken as the phone's language writes them ("2025",
 * "July", "4 Dec"), of its place's name, or of "video" for a video, or when it is part of its
 * file name ("IMG_20").
 */
class MediaSearch(private val dates: dev.kpui.examples.apps.Dates) {
    // The words of each item, built once per list of media and what is known of them: " camera december 2026 6 dec ".
    private var wordsFor: List<MediaItem>? = null
    private var wordsKnown: Any? = null
    private var words: Array<String> = emptyArray()
    private val dayWords = HashMap<Long, String>()

    /** The words a query is split into, lower case. */
    fun tokens(query: String): List<String> =
        query.lowercase().split(' ', ',', '\t').filter { it.isNotEmpty() }

    /**
     * The media of [media] that [query] finds, in their order; [namesOf] gives an item's place
     * and own albums in words, the same ones as long as [known] is the same object.
     */
    fun find(media: List<MediaItem>, query: String, known: Any?, namesOf: (MediaItem) -> String?): List<MediaItem> {
        val tokens = tokens(query)
        if (tokens.isEmpty()) return emptyList()
        if (wordsFor !== media || wordsKnown !== known) {
            words = Array(media.size) { wordsOf(media[it], namesOf(media[it])) }
            wordsFor = media
            wordsKnown = known
        }
        val found = ArrayList<MediaItem>()
        for (i in media.indices) {
            val item = media[i]
            val w = words[i]
            val name = item.name.lowercase()
            if (tokens.all { w.contains(" $it") || name.contains(it) }) found += item
        }
        return found
    }

    /** Whether each word of [query] starts a word of [name]: an album or a place the query names. */
    fun names(name: String, query: String): Boolean {
        val tokens = tokens(query)
        val words = " " + name.lowercase().replace(',', ' ') + " "
        return tokens.isNotEmpty() && tokens.all { words.contains(" $it") }
    }

    private fun wordsOf(item: MediaItem, names: String?): String {
        val s = StringBuilder(" ")
        s.append(item.bucket.ifEmpty { "Other" }.lowercase()).append(' ')
        if (item.favorite) s.append("favourites favorites ")
        if (item.video) s.append("videos ")
        if (names != null) s.append(names.lowercase().replace(',', ' ')).append(' ')
        val day = dates.day(item.taken)
        s.append(dayWords.getOrPut(day) { " " + (dates.month(day) + " " + dates.shortDate(day)).lowercase().replace('.', ' ') + " " })
        return s.toString()
    }
}
