package dev.kpui.examples.isle.web

import dev.kpui.Entity
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.SettingsStore
import dev.kpui.Subscription
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.OpenPlace
import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.files.FileItem
import dev.kpui.examples.apps.files.FileKind
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.TrashedFile
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.MediaSnapshot
import dev.kpui.examples.apps.gallery.MediaSource
import dev.kpui.examples.apps.gallery.PhotoHead
import dev.kpui.examples.apps.gallery.PhotoInfo
import dev.kpui.examples.apps.gallery.Pixels
import dev.kpui.examples.apps.gallery.Position
import dev.kpui.examples.apps.gallery.VideoListener
import dev.kpui.examples.apps.gallery.VideoPlayer
import dev.kpui.web.BrowserWindow
import kotlinx.coroutines.await
import java.util.TimeZone
import kotlin.js.Promise

/**
 * The pictures and videos in a folder of the user's own and in the folders below it, for the photos
 * app: those that browsers show, by when they were taken where the photo itself says it and else by
 * when the file was changed. What is deleted goes into the trash that the files app has there too.
 *
 * Which ones are favourites is kept in [settings], since a file has no place for it.
 */
internal class FolderMedia(
    private val files: FolderSource,
    private val settings: SettingsStore,
    /** The window the videos show in; without one they show their thumbnail only. */
    private val window: () -> BrowserWindow? = { null },
    private val elsewhere: () -> List<OpenPlace> = { emptyList() },
) : MediaSource {
    /** A file, and what it says about itself. [path] is where it lies now, in the trash too. */
    private class Found(val path: String, val size: Long, val modified: Long, val head: PhotoHead = PhotoHead())

    private var found = emptyMap<Long, Found>()
    private var thrown = emptyMap<Long, Pair<TrashedFile, Found>>()

    // What went to the trash since the page opened, by the id each had before: an Undo knows it by that one.
    private val justThrown = HashMap<Long, TrashedFile>()
    private val watchers = ArrayList<() -> Unit>()

    private class Reading : Entity() {
        var progress: Pair<Int, Int>? by state(null)
    }

    private val reading = Reading()

    override val progress: Pair<Int, Int>? get() = reading.progress

    // The page asks for the folder, not the app for its photos.
    override val need = Need(listOf("browser.permission.FOLDER"))

    override val folderName: String get() = files.name

    override val others: List<OpenPlace> get() = elsewhere()

    override suspend fun media(previous: MediaSnapshot?): MediaSnapshot {
        val shown = files.all().filter { it.isShown }
        val before = found
        found = readAll(shown.map { Triple(idOf(it.path), it.ending, Found(it.path, it.size, it.modified)) }, before)
        val liked = favourites()
        return MediaSnapshot(shown.map { item -> idOf(item.path).let { itemOf(it, found.getValue(it), item, it in liked) } }.sortedByDescending { it.taken })
    }

    // Reads what the [files], each with its id and the ending of its name, say about themselves. Of
    // those read [before] and not changed since, it still holds.
    private suspend fun readAll(files: List<Triple<Long, String, Found>>, before: Map<Long, Found>): Map<Long, Found> {
        val all = HashMap<Long, Found>()
        val unread = ArrayList<Pair<Long, Found>>()
        for ((id, ending, file) in files) {
            val known = before[id]
            if (known != null && known.size == file.size && known.modified == file.modified) all[id] = known
            else if (ending in WITH_HEAD) unread += id to file
            else all[id] = file
        }
        try {
            for ((i, some) in unread.chunked(AT_ONCE).withIndex()) {
                // Not for the few that are read at once.
                if (i > 0) reading.progress = i * AT_ONCE to unread.size
                val heads = this.files.heads(some.map { (_, file) -> file.path }, PhotoHead.BYTES)
                some.forEachIndexed { k, (id, file) ->
                    all[id] = Found(file.path, file.size, file.modified, heads[k]?.let(PhotoHead::of) ?: PhotoHead())
                }
            }
        } finally {
            reading.progress = null
        }
        return all
    }

    private fun itemOf(id: Long, file: Found, item: FileItem, favorite: Boolean = false) = MediaItem(
        id = id,
        taken = takenAt(file.head) ?: item.modified,
        width = file.head.width,
        height = file.head.height,
        video = item.kind == FileKind.Video,
        bucket = item.path.substringBeforeLast('/', "").substringAfterLast('/').ifEmpty { files.name },
        mime = shownAs(item).orEmpty(),
        favorite = favorite,
        name = item.name,
        bytes = file.size,
    )

    // Without a word on its zone the camera's clock was the one here.
    private fun takenAt(head: PhotoHead): Long? {
        val clock = head.takenByClock ?: return null
        head.clockOffset?.let { return clock - it * 60_000L }
        val zone = TimeZone.getDefault()
        return clock - zone.getOffset(clock - zone.getOffset(clock))
    }

    override fun observe(onChange: () -> Unit): Subscription {
        watchers += onChange
        return Subscription { watchers -= onChange }
    }

    private suspend fun changing(work: suspend () -> Unit): Boolean {
        try {
            work()
        } finally {
            // Of several some may have been done before one could not be.
            for (watcher in watchers.toList()) watcher()
        }
        return true
    }

    private fun fileOf(item: MediaItem): Found? = found[item.id] ?: thrown[item.id]?.second

    override fun thumbnail(item: MediaItem): ImageRequest = Picture(item, fileOf(item))

    private inner class Picture(private val item: MediaItem, private val file: Found?) : ImageRequest() {
        override val key: Any = listOf(files, item.id, file?.modified, file?.size)

        override suspend fun load(width: Int, height: Int): Image? {
            val data = files.file((file ?: return null).path)
            return if (item.video) firstPictureOf(data, width, height).await<JsAny?>()?.let(::imageOn) else pictureOf(data, width, height)
        }
    }

    override fun player(item: MediaItem, listener: VideoListener): VideoPlayer? {
        val file = fileOf(item) ?: return null
        return WebVideo(window() ?: return null, "video:${files.name}/${file.path}", listener) { files.file(file.path) }
    }

    override val canEdit: Boolean get() = !files.readOnly

    override suspend fun pixels(item: MediaItem, maxSide: Int): Pixels? {
        val file = fileOf(item) ?: return null
        return pixelsOn(drawnWithin(files.file(file.path), maxSide).await<JsAny?>() ?: return null)
    }

    override fun image(pixels: Pixels): Image = imageOf(pixels)

    /** Writes the copy beside the photo as `name-edited.jpg`, with what the photo says about itself. */
    override suspend fun saveCopy(item: MediaItem, pixels: Pixels): Long? {
        val file = fileOf(item) ?: return null
        val exif = PhotoHead.exifFor(files.heads(listOf(file.path), PhotoHead.BYTES).single(), item.taken + TimeZone.getDefault().getOffset(item.taken), pixels.width, pixels.height)
        val blob = jpegWith(jpegOf(pixels).await<JsAny>(), exif)
        return idOf(files.add(file.path.substringBeforeLast('/', ""), "${item.name.substringBeforeLast('.')}-edited.jpg", blob))
    }

    override val canChange: Boolean get() = true

    override val canTrash: Boolean get() = !files.readOnly

    override val canSetAsWallpaper: Boolean get() = false

    override suspend fun share(items: List<MediaItem>): Boolean {
        val list = newFiles()
        for (item in items) addFile(list, files.file((fileOf(item) ?: continue).path))
        shareOrDownload(list).await<JsAny?>()
        return true
    }

    override suspend fun openWith(item: MediaItem): Boolean {
        val file = fileOf(item) ?: return false
        showInTab(files.file(file.path), item.mime)
        return true
    }

    private fun favourites(): Set<Long> = settings[FAVOURITES].orEmpty().split(' ').mapNotNullTo(HashSet()) { it.toLongOrNull() }

    override suspend fun favorite(items: List<MediaItem>, on: Boolean): Boolean = changing {
        val ids = items.map { it.id }
        settings[FAVOURITES] = (if (on) favourites() + ids else favourites() - ids.toSet()).joinToString(" ")
    }

    override suspend fun trash(items: List<MediaItem>): Boolean = changing {
        for (item in items) justThrown[item.id] = files.trash((found[item.id] ?: continue).path, now())
    }

    override suspend fun trashed(): List<MediaItem> {
        val (over, kept) = files.trashed()
            .filter { !it.folder && FileItem(it.from, folder = false, it.size, 0).isShown }
            .partition { it.trashed < now() - FilesModel.TRASH_DAYS * DAY }
        for (file in over) files.deleteForever(file)
        // By its name in the trash: the same photo can have been deleted twice.
        val lying = kept.associateBy { idOf(pathOf(it)) }
        val read = readAll(lying.map { (id, file) -> Triple(id, FileItem(file.from, false, 0, 0).ending, Found(pathOf(file), file.size, file.trashed)) }, thrown.mapValues { it.value.second })
        thrown = lying.mapValues { (id, file) -> file to read.getValue(id) }
        return thrown.entries.sortedByDescending { (_, it) -> it.first.trashed }.map { (id, it) ->
            val (file, now) = it
            itemOf(id, now, FileItem(file.from, folder = false, file.size, file.trashed)).copy(expires = file.trashed + FilesModel.TRASH_DAYS * DAY)
        }
    }

    private fun pathOf(file: TrashedFile) = "${DiskFiles.TRASH}/${file.id}"

    override suspend fun restore(items: List<MediaItem>): Boolean = changing {
        for (item in items) files.restore(thrown[item.id]?.first ?: justThrown.remove(item.id) ?: continue)
    }

    override suspend fun delete(items: List<MediaItem>): Boolean = changing {
        for (item in items) files.deleteForever((thrown[item.id] ?: continue).first)
    }

    override suspend fun info(item: MediaItem): PhotoInfo = fileOf(item)?.head?.info ?: PhotoInfo()

    override suspend fun positions(items: List<MediaItem>): List<Position?> = items.map { item ->
        info(item).let { Position(it.latitude ?: return@map null, it.longitude ?: return@map null) }
    }

    // The same at every visit, since albums, covers and favourites are kept by it.
    private fun idOf(path: String): Long {
        var hash = -0x340d631b7bdddcdbL
        for (byte in "${files.name}/$path".encodeToByteArray()) hash = (hash xor (byte.toLong() and 0xff)) * 0x100000001b3L
        return hash and Long.MAX_VALUE
    }

    private companion object {
        const val FAVOURITES = "favourites"
        const val DAY = 24 * 60 * 60 * 1000L

        // How many files' beginnings are in memory at a time.
        const val AT_ONCE = 128

        val WITH_HEAD = setOf("jpg", "jpeg", "png")
    }
}

private val FileItem.ending: String get() = name.substringAfterLast('.', "").lowercase()

// The pictures that every browser draws, and the videos that most play.
private val FileItem.isShown: Boolean get() = ending in DRAWN || kind == FileKind.Video && shownAs(this) != null
