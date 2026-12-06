package dev.kpui.examples.android

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import dev.kpui.ImageRequest
import dev.kpui.Subscription
import dev.kpui.android.ContentImage
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.MediaSnapshot
import dev.kpui.examples.apps.gallery.MediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's photos and videos from the `MediaStore` (APPS-ROADMAP.md, G1): images and videos
 * of the `Files` table, newest first.
 *
 * From Android 11 on, a read after the first one asks only for the rows whose generation is past
 * the last read's, and for the ids that are new (photos the user picked since); one query of the
 * ids alone finds the deleted ones. The last list stays for the life of the process, so that
 * opening the gallery again reads only what changed.
 */
class AndroidMedia(context: Context) : MediaSource {
    private val context = context.applicationContext
    private val resolver: ContentResolver = context.contentResolver
    private val files: Uri = MediaStore.Files.getContentUri("external")

    override val need: Need = when {
        Build.VERSION.SDK_INT >= 34 -> Need(
            listOf(READ_IMAGES, READ_VIDEO),
            partly = listOf("android.permission.READ_MEDIA_VISUAL_USER_SELECTED"),
        )
        Build.VERSION.SDK_INT >= 33 -> Need(listOf(READ_IMAGES, READ_VIDEO))
        else -> Need(listOf("android.permission.READ_EXTERNAL_STORAGE"))
    }

    override suspend fun media(previous: MediaSnapshot?): MediaSnapshot = withContext(Dispatchers.IO) {
        val last = previous ?: kept
        val version = if (Build.VERSION.SDK_INT >= 30) MediaStore.getVersion(context) else ""
        val read = if (last != null && Build.VERSION.SDK_INT >= 30 && version == keptVersion) changes(last) else all()
        kept = read
        keptVersion = version
        read
    }

    private fun all(): MediaSnapshot {
        val generation = generation()
        val items = ArrayList<MediaItem>()
        query(MEDIA, null) { items += item(it) }
        return MediaSnapshot(sorted(items), generation)
    }

    private fun changes(last: MediaSnapshot): MediaSnapshot {
        val generation = generation()
        // The ids there are now: those that are gone were deleted (or no longer allowed), those
        // that are new came from the camera or the user's picker.
        val ids = HashSet<Long>()
        resolver.query(files, arrayOf(MediaStore.MediaColumns._ID), MEDIA, null, null)?.use { cursor ->
            while (cursor.moveToNext()) ids += cursor.getLong(0)
        }
        val byId = HashMap<Long, MediaItem>(last.items.size * 2)
        for (item in last.items) if (item.id in ids) byId[item.id] = item
        val known = HashSet(byId.keys)
        if (generation != last.generation) {
            query("$MEDIA AND ${MediaStore.MediaColumns.GENERATION_MODIFIED} > ${last.generation}", null) {
                val item = item(it)
                byId[item.id] = item
                known += item.id
            }
        }
        // New ids whose rows did not change since the last read: photos picked since.
        val missing = ids.filter { it !in known }
        for (chunk in missing.chunked(500)) {
            query("$MEDIA AND ${MediaStore.MediaColumns._ID} IN (${chunk.joinToString(",")})", null) {
                val item = item(it)
                byId[item.id] = item
            }
        }
        if (byId.size == last.items.size && missing.isEmpty() && generation == last.generation) return last
        return MediaSnapshot(sorted(byId.values), generation)
    }

    private fun generation(): Long = if (Build.VERSION.SDK_INT >= 30) MediaStore.getGeneration(context, MediaStore.VOLUME_EXTERNAL) else 0

    private inline fun query(selection: String, args: Array<String>?, each: (Cursor) -> Unit) {
        resolver.query(files, COLUMNS, selection, args, null)?.use { cursor ->
            while (cursor.moveToNext()) each(cursor)
        }
    }

    private fun item(c: Cursor): MediaItem {
        val video = c.getInt(TYPE) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        // Screenshots and downloads often have no date taken: the date they were added then.
        val taken = c.getLong(TAKEN).takeIf { it > 0 } ?: (c.getLong(ADDED) * 1000)
        val turned = c.getInt(ORIENTATION).let { it == 90 || it == 270 }
        val w = c.getInt(WIDTH)
        val h = c.getInt(HEIGHT)
        return MediaItem(
            id = c.getLong(ID),
            taken = taken,
            width = if (turned) h else w,
            height = if (turned) w else h,
            video = video,
            durationMillis = if (video) c.getLong(DURATION) else 0,
            bucket = c.getString(BUCKET) ?: "",
            mime = c.getString(MIME) ?: "",
        )
    }

    private fun sorted(items: Collection<MediaItem>): List<MediaItem> =
        items.sortedWith(compareByDescending<MediaItem> { it.taken }.thenByDescending { it.id })

    override fun thumbnail(item: MediaItem): ImageRequest {
        val base = if (item.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return ContentImage(context, ContentUris.withAppendedId(base, item.id), thumbnail = true)
    }

    override fun observe(onChange: () -> Unit): Subscription {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = onChange()
        }
        resolver.registerContentObserver(files, true, observer)
        return Subscription { resolver.unregisterContentObserver(observer) }
    }

    private companion object {
        const val READ_IMAGES = "android.permission.READ_MEDIA_IMAGES"
        const val READ_VIDEO = "android.permission.READ_MEDIA_VIDEO"

        val MEDIA = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN " +
            "(${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"

        // Written out: most of these constants came to MediaColumns only in Android 10, while
        // the columns were in the table before.
        val COLUMNS = arrayOf(
            "_id", "media_type", "datetaken", "date_added", "width", "height", "orientation",
            "duration", "bucket_display_name", "mime_type",
        )
        const val ID = 0
        const val TYPE = 1
        const val TAKEN = 2
        const val ADDED = 3
        const val WIDTH = 4
        const val HEIGHT = 5
        const val ORIENTATION = 6
        const val DURATION = 7
        const val BUCKET = 8
        const val MIME = 9

        // The last read, for the next activity of this process.
        @Volatile var kept: MediaSnapshot? = null
        @Volatile var keptVersion: String? = null
    }
}
