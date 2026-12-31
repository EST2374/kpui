package dev.kpui.examples.apps.gallery

import dev.kpui.AnimatedImage
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.Subscription
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.OpenPlace
import dev.kpui.examples.apps.SampleDates

/**
 * A photo or a video of the phone's media: [taken] when (milliseconds since 1970), its size in
 * pixels where the store knows it, the [bucket] (the folder: "Camera", "Screenshots"), for a
 * [video] how long it runs, and whether the user marked it as a [favorite] (Android 11+).
 */
data class MediaItem(
    val id: Long,
    val taken: Long,
    val width: Int = 0,
    val height: Int = 0,
    val video: Boolean = false,
    val durationMillis: Long = 0,
    val bucket: String = "",
    val mime: String = "",
    val favorite: Boolean = false,
    /** The file's name, for the details (G5). */
    val name: String = "",
    /** The file's size in bytes, 0 where unknown. */
    val bytes: Long = 0,
    /** For an item in the trash: when the system deletes it for good (milliseconds), else 0. */
    val expires: Long = 0,
    /**
     * For a photo another app handed over that is not (yet) found in the library (G6): where to
     * read it, a platform URI. Empty for the library's own media.
     */
    val uri: String = "",
    /** When the file last changed, 0 where unknown: a photo saved over itself keeps its [id]. */
    val modified: Long = 0,
) {
    /** Whether this came from another app and is shown on its own, outside the library. */
    val outside: Boolean get() = uri.isNotEmpty()
}

/**
 * The media as a source last gave them, newest first, and the [generation] it was at: handed
 * back to [MediaSource.media], it lets the source read only what changed since.
 */
class MediaSnapshot(val items: List<MediaItem>, val generation: Long = 0)

/**
 * Where the gallery reads the phone's photos and videos (APPS-ROADMAP.md, G1). Android reads the
 * `MediaStore`, the desktop a folder, the tests and the screenshots [SampleMedia].
 */
interface MediaSource {
    /** What it needs to read them. */
    val need: Need

    /** The folder these media are from, by its name, or `null` where they are the phone's. */
    val folderName: String? get() = null

    /** Where else there are media to show, offered in a menu at the top; what it reads must be `state`. */
    val others: List<OpenPlace> get() = emptyList()

    /** While [media] takes a while: how many files it has read, and of how many. What it reads must be `state`. */
    val progress: Pair<Int, Int>? get() = null

    /**
     * The media, newest first. With the [previous] snapshot a source may read only what was
     * added, changed or removed since, instead of every row again.
     */
    suspend fun media(previous: MediaSnapshot? = null): MediaSnapshot

    /** [item]'s thumbnail, loaded when its cell shows (K8). */
    fun thumbnail(item: MediaItem): ImageRequest

    /** Calls [onChange] when the media changed: a new photo from the camera, one deleted. */
    fun observe(onChange: () -> Unit): Subscription = Subscription {}

    /** [item]'s picture for the viewer (G2), decoded at the size it is shown at. */
    fun picture(item: MediaItem): ImageRequest = thumbnail(item)

    /**
     * A player for the video [item] (G3) that tells [listener] how it goes, or `null` where this
     * source plays no videos. It must not call [listener] before this returns.
     */
    fun player(item: MediaItem, listener: VideoListener): VideoPlayer? = null

    /**
     * [item]'s pixels for the editor (G9), upright, no side longer than [maxSide] (smaller
     * pictures keep their size); `null` when they cannot be read. Switches to a background
     * thread itself.
     */
    suspend fun pixels(item: MediaItem, maxSide: Int): Pixels? = null

    /**
     * The pictures of the video [item] at [times] (milliseconds from its start), upright and no
     * side longer than [maxSide], handed to [onFrame] with their index one by one as they come;
     * one that cannot be read is left out. Switches to a background thread itself and calls
     * [onFrame] where it was called.
     */
    suspend fun frames(item: MediaItem, times: List<Long>, maxSide: Int, onFrame: (Int, Pixels) -> Unit) {}

    /**
     * Saves the video [item] as [edit] says as a new one next to it, as [saveCopy] does a photo,
     * and tells [progress] how much of it is done (0 to 1) where it was called. `null` when it
     * could not be saved. It takes about as long as the video plays; cancelled, it leaves
     * nothing behind.
     */
    suspend fun saveVideo(item: MediaItem, edit: PhotoEdit, progress: (Float) -> Unit): Long? = null

    /** Whether [frames] and [saveVideo] work: a video has an editor only then. */
    val canEditVideos: Boolean get() = false

    /** Whether [saveVideo] goes on when the app is left or the screen turns off; if not, the editor keeps the screen on and says to stay. */
    val savesVideosInBackground: Boolean get() = false

    /**
     * Whether the storage has too little room for an edited copy of [item]: asked after a save
     * failed, to say so only where it is so.
     */
    suspend fun lacksRoom(item: MediaItem): Boolean = false

    /** An image to show [pixels] with, or `null` where this source cannot make one. */
    fun image(pixels: Pixels): Image? = null

    /**
     * Saves [pixels] as a new photo next to [item] (its folder, its date), leaving [item] as it
     * is, and returns the new one's id, or `null` when it could not be saved.
     */
    suspend fun saveCopy(item: MediaItem, pixels: Pixels): Long? = null

    /**
     * Whether [replace] can save over [item] itself: only a file the platform can write again
     * in the format it has.
     */
    fun canReplace(item: MediaItem): Boolean = false

    /**
     * Asks the platform, which may ask the user, whether [item]'s file may be changed. Before
     * [replace] and [revert], and before the work of making the new picture.
     */
    suspend fun mayReplace(item: MediaItem): Boolean = false

    /**
     * Writes [pixels] over [item], which keeps its id and its date, and keeps the file as it was
     * for [revert]: the first one, however often the photo is edited. Returns whether it is
     * written; if not, the photo is as it was.
     */
    suspend fun replace(item: MediaItem, pixels: Pixels): Boolean = false

    /** Whether the file [item] was before [replace] is kept, and still belongs to it. */
    suspend fun hasOriginal(item: MediaItem): Boolean = false

    /** Writes the kept file back, byte for byte. Returns whether it did. */
    suspend fun revert(item: MediaItem): Boolean = false

    /**
     * A picture of [look]'s words for the editor to lay over a photo: every line [lineHeight]
     * pixels high, one under the other in the middle, clear around the letters, or `null` where
     * this source has no fonts at hand ([canWrite]). Called on a background thread.
     */
    fun write(look: LabelLook, lineHeight: Int): Pixels? = null

    /** Whether [write] works: the editor offers words and stickers only then. */
    val canWrite: Boolean get() = false

    /** Whether [pixels] and [saveCopy] work: the editor is offered only then. */
    val canEdit: Boolean get() = false

    // G5: what the user does with the media. Each returns whether it happened: the platform
    // may ask the user to confirm, and the user may say no.

    /** Whether [share], [favorite] and the rest of G5 work on this source. */
    val canChange: Boolean get() = false

    /** Whether [trash] and what belongs to it work too: they do not with files that are only there to be read. */
    val canTrash: Boolean get() = canChange

    /** Whether [setAsWallpaper] works too. */
    val canSetAsWallpaper: Boolean get() = canChange

    /** Offers [items] to other apps (the system's share sheet). */
    suspend fun share(items: List<MediaItem>): Boolean = false

    /** Marks [items] as favourites, or no longer, as [on] says. */
    suspend fun favorite(items: List<MediaItem>, on: Boolean): Boolean = false

    /** Moves [items] to the trash, from where the system deletes them after 30 days. */
    suspend fun trash(items: List<MediaItem>): Boolean = false

    /** Takes [items] out of the trash again: as [trashed] gave them, or as they were when [trash] took them. */
    suspend fun restore(items: List<MediaItem>): Boolean = false

    /** Deletes [items] for good, from the trash or not. */
    suspend fun delete(items: List<MediaItem>): Boolean = false

    /** What is in the trash, the last deleted first, each with when it [MediaItem.expires]. */
    suspend fun trashed(): List<MediaItem> = emptyList()

    /** Offers [item] to the system as the wallpaper (its own crop and choice of screens). */
    suspend fun setAsWallpaper(item: MediaItem): Boolean = false

    /** Offers [item] to the other apps that show such files. */
    suspend fun openWith(item: MediaItem): Boolean = false

    /**
     * A photo another app hands over by its [uri] (G6: a file manager, a chat, the camera's
     * last shot): what can be told about it (name, size), with [MediaItem.uri] set, and as
     * [MediaItem.id] the library's id when it is one of the library's photos (else −1), so that
     * the viewer can show it among its neighbours once the library is read.
     */
    suspend fun outside(uri: String, mime: String): MediaItem =
        MediaItem(id = -1, taken = 0, video = mime.startsWith("video/"), mime = mime, uri = uri)

    /**
     * What [item]'s own data says (its EXIF), for the details (G2): the camera, the exposure and
     * the place. Switches to a background thread itself; an empty [PhotoInfo] where it says nothing.
     */
    suspend fun info(item: MediaItem): PhotoInfo = PhotoInfo()

    // G8: places.

    /**
     * Whether the app may read where photos were taken, asking the platform once where it must
     * (Android redacts the positions without `ACCESS_MEDIA_LOCATION`).
     */
    suspend fun mayLocate(): Boolean = true

    /**
     * Where each of [items] was taken, from its own data, in their order; `null` for those that
     * do not say. Switches to a background thread itself, and may read several at once.
     */
    suspend fun positions(items: List<MediaItem>): List<Position?> = items.map { item ->
        val info = info(item)
        val lat = info.latitude
        val lon = info.longitude
        if (lat != null && lon != null) Position(lat, lon) else null
    }

    /** Whether [townAt] can name towns here at all: whether the platform has a geocoder. */
    val canNameTowns: Boolean get() = false

    /**
     * The town at [position] in the phone's language ("Wien"), from the platform's geocoder, or
     * `null` where there is none, it has no answer or cannot be reached. The geocoder may ask a
     * server (Google's on most phones), so this is called only once the user wants the names
     * ([GalleryModel.townNames]).
     */
    suspend fun townAt(position: Position): String? = null
}

/**
 * What a photo's own data (EXIF) tells about it, for the details sheet (G2). Each part is
 * missing (empty, `null`) where the photo does not say it, or, for the place, where the app may
 * not read it (Android redacts it without `ACCESS_MEDIA_LOCATION`).
 */
data class PhotoInfo(
    /** The camera: "samsung SM-S928B". */
    val camera: String = "",
    /** The aperture, the exposure time, the ISO and the focal length: "f/1.7 · 1/120 s · ISO 50 · 6.3 mm". */
    val exposure: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
)

/**
 * A time zone's distance from UTC as a photo's EXIF writes it (`OffsetTimeOriginal`):
 * "+02:00", "-03:30", for [offsetMinutes] east of UTC. In the digits 0 to 9 whatever the
 * phone's language: `"%02d".format(...)` writes them as the language does (Arabic, Persian,
 * Bengali), which is no EXIF and no reader takes for a time zone.
 */
fun exifOffset(offsetMinutes: Int): String {
    val minutes = kotlin.math.abs(offsetMinutes)
    val hours = (minutes / 60).toString().padStart(2, '0')
    val rest = (minutes % 60).toString().padStart(2, '0')
    return (if (offsetMinutes < 0) "-" else "+") + hours + ":" + rest
}

/**
 * [picture] decoded at no more than [maxPixels], however large the element showing it grows:
 * a zoomed photo asks for its pixels at the zoomed size, which for a 200 MP photo no bitmap
 * holds (tiles at the zoom's resolution are K9's). The key stays the picture's, so the decode
 * for the screen is shown until the larger one has come.
 */
class CappedPicture(
    val picture: ImageRequest,
    val maxPixels: Long,
    /** Told the key when the picture cannot be read: the loader keeps that to itself (FEEDBACK.md, gallery 19). */
    val onFailed: (Any) -> Unit = {},
) : ImageRequest() {
    override val key: Any get() = picture.key

    override suspend fun load(width: Int, height: Int): Image? {
        val asked = width.toLong() * height
        val f = if (asked <= maxPixels) 1.0 else kotlin.math.sqrt(maxPixels.toDouble() / asked)
        val image = try {
            picture.load(maxOf(1, (width * f).toInt()), maxOf(1, (height * f).toInt()))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (image == null) onFailed(key)
        return image
    }

    override suspend fun loadAnimation(): AnimatedImage? = picture.loadAnimation()
}

/** The made-up permission the sample media need: allowed unless a test says otherwise. */
object SamplePermissions {
    const val Photos = "sample.permission.PHOTOS"
    const val SelectedPhotos = "sample.permission.SELECTED_PHOTOS"
}

/**
 * Made-up media across the last year before [now], the same on every run: a few photos on most
 * days, a burst now and then, every seventh a video. [picture] draws a thumbnail (the tests and
 * the screenshots paint coloured squares with Skia); without it, the cells keep their placeholder.
 */
class SampleMedia(
    now: Long = SampleDates.DEC_6_2026_NOON,
    count: Int = 400,
    private val picture: ((MediaItem, Int, Int) -> Image?)? = null,
    private val toImage: ((Pixels) -> Image?)? = null,
    /** The longest side of the made-up pixels the editor gets. */
    private val pixelSide: Int = 64,
    /**
     * The time in milliseconds by which the made-up videos play: real time unless a test gives
     * its [dev.kpui.VirtualClock]'s.
     */
    private val clock: () -> Long = realTime(),
    /** Draws the editor's words; without it, it offers none. */
    private val writer: ((LabelLook, Int) -> Pixels?)? = null,
) : MediaSource {
    override val need = Need(listOf(SamplePermissions.Photos), partly = listOf(SamplePermissions.SelectedPhotos))

    private val items = ArrayList<MediaItem>()
    private val watchers = ArrayList<() -> Unit>()
    private var generation = 0L

    /** How many times [media] was asked, and how many of them could read only the changes. */
    var reads = 0
        private set
    var incrementalReads = 0
        private set

    init {
        // A small linear congruential generator: the same media on every run, without
        // kotlin.random's guarantees about its sequence.
        var seed = 20_261_206L
        fun next(bound: Int): Int {
            seed = (seed * 6_364_136_223_846_793_005L + 1_442_695_040_888_963_407L)
            return ((seed ushr 33) % bound).toInt()
        }
        var at = now - 20 * 60_000L
        for (i in 0 until count) {
            val video = i % 7 == 3
            val portrait = next(3) == 0
            items += MediaItem(
                id = (count - i).toLong(),
                taken = at,
                width = if (portrait) 3000 else 4000,
                height = if (portrait) 4000 else 3000,
                video = video,
                durationMillis = if (video) (3 + next(170)) * 1000L else 0,
                bucket = if (next(6) == 0) "Screenshots" else otherFolder(i),
                mime = if (video) "video/mp4" else "image/jpeg",
                favorite = i % 29 == 5,
                name = if (video) "VID_${1000 + i}.mp4" else "IMG_${1000 + i}.jpg",
                bytes = if (video) 4_000_000L * (1 + i % 5) else 1_500_000L + 37_000L * (i % 40),
            )
            // Mostly minutes apart within a day, now and then days apart.
            at -= when (next(10)) {
                0, 1 -> (1 + next(4)) * SampleDates.DAY
                2, 3, 4 -> (1 + next(5)) * 3_600_000L
                else -> (1 + next(20)) * 60_000L
            }
        }
    }

    // A few folders besides the camera's, decided by the index alone so that the generator's
    // sequence, and with it every other value, stays as it was before albums (G4).
    private fun otherFolder(i: Int): String = when (i % 17) {
        4 -> "Download"
        9, 13 -> "WhatsApp Images"
        else -> "Camera"
    }

    override suspend fun media(previous: MediaSnapshot?): MediaSnapshot {
        reads++
        if (previous != null) incrementalReads++
        return MediaSnapshot(items.sortedByDescending { it.taken }, generation)
    }

    override fun thumbnail(item: MediaItem): ImageRequest = SampleThumbnail(item, picture)

    // A picture of its own for the viewer, as Android's is not its thumbnail: the viewer shows
    // the thumbnail under it until it has come.
    override fun picture(item: MediaItem): ImageRequest = SampleThumbnail(item, picture, "sample-picture:")

    override fun observe(onChange: () -> Unit): Subscription {
        watchers += onChange
        return Subscription { watchers -= onChange }
    }

    /** Whether its photos can be saved over; the made-up user is asked as for any change ([confirms]). */
    var replaces = false

    // What was in [saved] before a photo was saved over: `null` for the made-up pixels.
    private val originals = HashMap<Long, Pair<MediaItem, Pixels?>>()

    override fun canReplace(item: MediaItem): Boolean = replaces && !item.video && !item.outside

    override suspend fun mayReplace(item: MediaItem): Boolean = confirms

    override suspend fun replace(item: MediaItem, pixels: Pixels): Boolean {
        val at = items.indexOfFirst { it.id == item.id }
        if (at < 0) return false
        val before = items[at]
        originals.getOrPut(item.id) { before to saved[item.id] }
        saved[item.id] = pixels
        items[at] = before.copy(width = pixels.width, height = pixels.height, modified = before.modified + 1)
        changed()
        return true
    }

    override suspend fun hasOriginal(item: MediaItem): Boolean = item.id in originals

    override suspend fun revert(item: MediaItem): Boolean {
        val at = items.indexOfFirst { it.id == item.id }
        val (before, pixels) = originals.remove(item.id) ?: return false
        if (pixels == null) saved.remove(item.id) else saved[item.id] = pixels
        if (at >= 0) items[at] = items[at].copy(width = before.width, height = before.height, modified = items[at].modified + 1)
        changed()
        return true
    }

    private fun changed() {
        generation++
        for (watcher in watchers.toList()) watcher()
    }

    /** The pixels of the photos saved with [saveCopy] and [replace], by id. */
    val saved = HashMap<Long, Pixels>()

    override val canEdit: Boolean get() = true

    /**
     * Made-up pixels, the same for an item every time: the top half reds, the bottom half
     * blues, a white column on the left, at the item's aspect and at most [maxSide] (and
     * `pixelSide`) a side.
     */
    override suspend fun pixels(item: MediaItem, maxSide: Int): Pixels? {
        saved[item.id]?.let { return it }
        val side = minOf(maxSide, pixelSide)
        val w0 = if (item.width > 0) item.width else 4
        val h0 = if (item.height > 0) item.height else 3
        val scale = side.toFloat() / maxOf(w0, h0)
        val w = maxOf(1, (w0 * scale).toInt())
        val h = maxOf(1, (h0 * scale).toInt())
        val argb = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            when {
                x < maxOf(1, w / 8) -> 0xFFFFFFFF.toInt()
                y < h / 2 -> (0xFFC03020.toInt() + ((x * 0x60 / w) shl 8))
                else -> (0xFF2040C0.toInt() + ((y - h / 2) * 0x30 / h shl 16))
            }
        }
        return Pixels(w, h, argb)
    }

    override val canEditVideos: Boolean get() = true

    /** What a test makes of [MediaSource.savesVideosInBackground]. */
    override var savesVideosInBackground: Boolean = false

    // The item's made-up picture, darker towards the video's end.
    override suspend fun frames(item: MediaItem, times: List<Long>, maxSide: Int, onFrame: (Int, Pixels) -> Unit) {
        val whole = pixels(item, maxSide) ?: return
        times.forEachIndexed { i, at ->
            val light = 1f - 0.6f * at / maxOf(1L, item.durationMillis)
            onFrame(i, PhotoEdit(filter = PhotoFilter.Mono, filterStrength = 1f - light).apply(whole))
        }
    }

    /** The videos saved with [saveVideo], by id, with what was done to them. */
    val savedVideos = HashMap<Long, PhotoEdit>()

    /** What [saveVideo] waits for after each tenth of its work: nothing unless a test gives it something. */
    var savingStep: suspend () -> Unit = {}

    override suspend fun saveVideo(item: MediaItem, edit: PhotoEdit, progress: (Float) -> Unit): Long? {
        for (i in 1..10) {
            savingStep()
            progress(i / 10f)
        }
        val id = (items.maxOfOrNull { it.id } ?: 0L) + 1
        savedVideos[id] = edit
        val (w, h) = edit.videoSize(item.width, item.height)
        add(item.copy(id = id, width = w, height = h, durationMillis = edit.clip.plays(item.durationMillis), mime = "video/mp4"))
        return id
    }

    override fun image(pixels: Pixels): Image? = toImage?.invoke(pixels)

    override fun write(look: LabelLook, lineHeight: Int): Pixels? = writer?.invoke(look, lineHeight)

    override val canWrite: Boolean get() = writer != null

    override suspend fun saveCopy(item: MediaItem, pixels: Pixels): Long? {
        val id = (items.maxOfOrNull { it.id } ?: 0L) + 1
        saved[id] = pixels
        add(item.copy(id = id, width = pixels.width, height = pixels.height, video = false, durationMillis = 0, mime = "image/jpeg"))
        return id
    }

    // G5, in memory: what the tests check.

    private val trash = ArrayList<MediaItem>()

    /** What [share] was asked to share, last call last. */
    val shared = ArrayList<List<MediaItem>>()

    /** What the made-up user answers when asked to confirm a change: yes unless a test says no. */
    var confirms = true

    /** When [trash] runs: the trash's 30 days count from it. */
    var now: Long = now

    override val canChange: Boolean get() = true

    // "sample:<id>" is one of the library's photos; anything else is a file from elsewhere.
    override suspend fun outside(uri: String, mime: String): MediaItem {
        val named = if (uri.startsWith("sample:")) uri.removePrefix("sample:").toLongOrNull() else null
        val id = named?.takeIf { n -> items.any { it.id == n } } ?: -1
        return MediaItem(id = id, taken = 0, video = mime.startsWith("video/"), mime = mime, uri = uri, name = uri.substringAfterLast('/'))
    }

    override suspend fun share(items: List<MediaItem>): Boolean {
        shared += items
        return true
    }

    override suspend fun favorite(items: List<MediaItem>, on: Boolean): Boolean =
        change { ids -> replace(ids) { it.copy(favorite = on) } }(items)

    override suspend fun trash(items: List<MediaItem>): Boolean = change { ids ->
        val moved = this.items.filter { it.id in ids }
        this.items.removeAll { it.id in ids }
        trash += moved.map { it.copy(expires = now + 30 * SampleDates.DAY) }
    }(items)

    override suspend fun restore(items: List<MediaItem>): Boolean = change { ids ->
        val back = trash.filter { it.id in ids }
        trash.removeAll { it.id in ids }
        this.items += back.map { it.copy(expires = 0) }
    }(items)

    override suspend fun delete(items: List<MediaItem>): Boolean = change { ids ->
        this.items.removeAll { it.id in ids }
        trash.removeAll { it.id in ids }
    }(items)

    override suspend fun trashed(): List<MediaItem> = trash.sortedByDescending { it.expires }

    /** What [setAsWallpaper] and [openWith] were asked for. */
    val offered = ArrayList<String>()

    override suspend fun setAsWallpaper(item: MediaItem): Boolean {
        offered += "wallpaper:${item.id}"
        return true
    }

    // Every third photo has a place (see [samplePositionOf]); all of them the same made-up camera.
    override suspend fun info(item: MediaItem): PhotoInfo {
        if (item.video) return PhotoInfo()
        val at = samplePositionOf(item)
        return PhotoInfo(
            camera = "Sample camera",
            exposure = "f/1.8 · 1/120 s · ISO 100 · 6.3 mm",
            latitude = at?.latitude,
            longitude = at?.longitude,
        )
    }

    /** Whether the made-up user lets the app read where photos were taken. */
    var locates = true

    /** Whether [townAt] names towns, as a phone with a geocoder does. */
    var geocodes = true

    /** How many positions [positions] read, and how many times [townAt] was asked. */
    var positionReads = 0
        private set
    var townReads = 0
        private set

    override val canNameTowns: Boolean get() = geocodes

    override suspend fun mayLocate(): Boolean = locates

    override suspend fun positions(items: List<MediaItem>): List<Position?> {
        positionReads += items.size
        return items.map { if (it.video) null else samplePositionOf(it) }
    }

    override suspend fun townAt(position: Position): String? {
        townReads++
        if (!geocodes) return null
        return sampleTowns.firstOrNull { (_, at) ->
            kotlin.math.abs(at.latitude - position.latitude) < 0.3 && kotlin.math.abs(at.longitude - position.longitude) < 0.3
        }?.first
    }

    override suspend fun openWith(item: MediaItem): Boolean {
        offered += "open:${item.id}"
        return true
    }

    // Asks the made-up user, then changes the media and tells whoever observes.
    private fun change(apply: (Set<Long>) -> Unit): (List<MediaItem>) -> Boolean = { items ->
        if (!confirms || items.isEmpty()) {
            false
        } else {
            apply(items.mapTo(HashSet()) { it.id })
            generation++
            for (watcher in watchers.toList()) watcher()
            true
        }
    }

    private fun replace(ids: Set<Long>, with: (MediaItem) -> MediaItem) {
        for (i in items.indices) if (items[i].id in ids) items[i] = with(items[i])
    }

    /** A new photo, as from the camera: it tells whoever observes. */
    fun add(item: MediaItem) {
        items += item
        generation++
        for (watcher in watchers.toList()) watcher()
    }

    /** The made-up players handed out, the last one last. */
    val players = ArrayList<SamplePlayer>()

    /** The ids of the videos whose made-up player fails, as a broken file's would. */
    var brokenVideos: Set<Long> = emptySet()

    override fun player(item: MediaItem, listener: VideoListener): VideoPlayer? =
        SamplePlayer(item, listener, clock, broken = item.id in brokenVideos).also { players += it }

    /**
     * A made-up player: prepared once it is first asked to play, playing by [clock] and ended at
     * the item's length, which it notices whenever its position is read. [broken] makes it fail.
     */
    class SamplePlayer(
        val item: MediaItem,
        private val listener: VideoListener,
        private val clock: () -> Long,
        private val broken: Boolean = false,
    ) : VideoPlayer {
        override val key: Any = "sample-video:${item.id}"
        var prepared = false
            private set
        var playing = false
            private set
        var muted = false
            private set
        var released = false
            private set
        /** The seeks asked for, with whether each was exact. */
        val seeks = ArrayList<Pair<Long, Boolean>>()
        private var from = 0L
        private var since = 0L

        /** How fast it plays, and the edit it shows (the editor's preview). */
        var speed = 1f
            private set
        var shows = PhotoEdit()
            private set

        override fun speed(factor: Float) {
            from = position
            since = clock()
            speed = factor
        }

        override fun show(edit: PhotoEdit) {
            shows = edit
        }

        override val position: Long
            get() {
                if (!playing) return from
                val at = from + ((clock() - since) * speed).toLong()
                if (item.durationMillis in 1..at) {
                    from = item.durationMillis
                    playing = false
                    listener.ended()
                    return from
                }
                return at
            }

        override fun play() {
            if (broken) {
                listener.failed()
                return
            }
            if (!prepared) {
                prepared = true
                listener.prepared(item.durationMillis)
            }
            if (playing) return
            since = clock()
            playing = true
        }

        override fun pause() {
            from = position
            playing = false
        }

        override fun seekTo(millis: Long, exact: Boolean) {
            seeks += millis to exact
            from = millis
            since = clock()
        }

        override fun mute(on: Boolean) {
            muted = on
        }

        override fun release() {
            playing = false
            released = true
        }
    }

    private class SampleThumbnail(val item: MediaItem, val picture: ((MediaItem, Int, Int) -> Image?)?, prefix: String = "sample:") : ImageRequest() {
        override val key: Any = "$prefix${item.id}" + if (item.modified > 0) "#${item.modified}" else ""
        override suspend fun load(width: Int, height: Int): Image? = picture?.invoke(item, width, height)
    }
}

/** The towns of [SampleMedia]'s made-up places, with where they are. */
private val sampleTowns = listOf(
    "Vienna" to Position(48.2082, 16.3738),
    "Graz" to Position(47.0707, 15.4395),
    "Salzburg" to Position(47.8095, 13.0550),
    "Lisbon" to Position(38.7223, -9.1393),
)

/**
 * Where [SampleMedia]'s photo [item] was taken: every third has a place, most of them in Vienna,
 * some in Graz, a few in Salzburg and Lisbon, each a little apart from the others.
 */
fun samplePositionOf(item: MediaItem): Position? {
    if (item.video || item.id % 3 != 0L) return null
    val town = when ((item.id / 3 % 10).toInt()) {
        0, 1, 2, 3, 4, 5 -> 0
        6, 7 -> 1
        8 -> 2
        else -> 3
    }
    val at = sampleTowns[town].second
    val spread = (item.id % 7) * 0.004
    return Position(at.latitude + spread, at.longitude - spread)
}

// Milliseconds since the first call, from the platform's monotonic clock.
private fun realTime(): () -> Long {
    val start = kotlin.time.TimeSource.Monotonic.markNow()
    return { start.elapsedNow().inWholeMilliseconds }
}
