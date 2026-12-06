package dev.kpui.examples.apps.gallery

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.Subscription
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.SampleDates

/**
 * A photo or a video of the phone's media: [taken] when (milliseconds since 1970), its size in
 * pixels where the store knows it, the [bucket] (the folder: "Camera", "Screenshots") and, for
 * a [video], how long it runs.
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
)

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

    /**
     * The media, newest first. With the [previous] snapshot a source may read only what was
     * added, changed or removed since, instead of every row again.
     */
    suspend fun media(previous: MediaSnapshot? = null): MediaSnapshot

    /** [item]'s thumbnail, loaded when its cell shows (K8). */
    fun thumbnail(item: MediaItem): ImageRequest

    /** Calls [onChange] when the media changed: a new photo from the camera, one deleted. */
    fun observe(onChange: () -> Unit): Subscription = Subscription {}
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
                bucket = if (next(6) == 0) "Screenshots" else "Camera",
                mime = if (video) "video/mp4" else "image/jpeg",
            )
            // Mostly minutes apart within a day, now and then days apart.
            at -= when (next(10)) {
                0, 1 -> (1 + next(4)) * SampleDates.DAY
                2, 3, 4 -> (1 + next(5)) * 3_600_000L
                else -> (1 + next(20)) * 60_000L
            }
        }
    }

    override suspend fun media(previous: MediaSnapshot?): MediaSnapshot {
        reads++
        if (previous != null) incrementalReads++
        return MediaSnapshot(items.sortedByDescending { it.taken }, generation)
    }

    override fun thumbnail(item: MediaItem): ImageRequest = SampleThumbnail(item, picture)

    override fun observe(onChange: () -> Unit): Subscription {
        watchers += onChange
        return Subscription { watchers -= onChange }
    }

    /** A new photo, as from the camera: it tells whoever observes. */
    fun add(item: MediaItem) {
        items += item
        generation++
        for (watcher in watchers.toList()) watcher()
    }

    private class SampleThumbnail(val item: MediaItem, val picture: ((MediaItem, Int, Int) -> Image?)?) : ImageRequest() {
        override val key: Any = "sample:${item.id}"
        override suspend fun load(width: Int, height: Int): Image? = picture?.invoke(item, width, height)
    }
}
