package dev.kpui.examples.android

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Typeface
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.app.WallpaperManager
import android.os.Bundle
import android.content.pm.PackageManager
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import dev.kpui.PermissionRequest
import dev.kpui.PermissionState
import dev.kpui.examples.apps.gallery.PhotoInfo
import dev.kpui.examples.apps.gallery.Position
import android.location.Address
import android.location.Geocoder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.coroutines.resume
import dev.kpui.android.ActivityResultRequest
import dev.kpui.android.IntentSenderRequest
import dev.kpui.examples.apps.PlatformAsker
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.MediaStore
import dev.kpui.AnimatedImage
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.Subscription
import dev.kpui.android.ContentImage
import dev.kpui.examples.apps.Need
import dev.kpui.examples.apps.gallery.LabelLook
import dev.kpui.examples.apps.gallery.MediaItem
import dev.kpui.examples.apps.gallery.MediaSnapshot
import dev.kpui.examples.apps.gallery.MediaSource
import dev.kpui.examples.apps.gallery.PhotoEdit
import dev.kpui.examples.apps.gallery.Pixels
import dev.kpui.examples.apps.gallery.VideoListener
import dev.kpui.examples.apps.gallery.VideoPlayer
import dev.kpui.examples.apps.gallery.exifOffset
import dev.kpui.android.KpuiView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The phone's photos and videos from the `MediaStore` (APPS-ROADMAP.md, G1): images and videos
 * of the `Files` table, newest first.
 *
 * From Android 11 on, a read after the first one asks only for the rows whose generation is past
 * the last read's, and for the ids that are new (photos the user picked since); one query of the
 * ids alone finds the deleted ones. The last list stays for the life of the process, so that
 * opening the gallery again reads only what changed.
 */
class AndroidMedia(
    context: Context,
    private val asker: PlatformAsker? = null,
    /** The view the videos show in (G3); without one, videos show their thumbnail only. */
    private val host: (() -> KpuiView?)? = null,
) : MediaSource {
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
        resolver.query(files, columns, selection, args, null)?.use { cursor ->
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
            favorite = Build.VERSION.SDK_INT >= 30 && c.getInt(FAVORITE) != 0,
            name = c.getString(NAME) ?: "",
            bytes = c.getLong(SIZE),
            expires = if (c.columnCount > EXPIRES) c.getLong(EXPIRES) * 1000 else 0,
            modified = c.getLong(MODIFIED) * 1000,
        )
    }

    private fun sorted(items: Collection<MediaItem>): List<MediaItem> =
        items.sortedWith(compareByDescending<MediaItem> { it.taken }.thenByDescending { it.id })

    override fun thumbnail(item: MediaItem): ImageRequest {
        if (item.outside) return ContentImage(context, Uri.parse(item.uri), thumbnail = false)
        val base = if (item.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return AsItIsNow(item, ContentImage(context, ContentUris.withAppendedId(base, item.id), thumbnail = true))
    }

    private fun uri(item: MediaItem): Uri {
        val base = if (item.video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return ContentUris.withAppendedId(base, item.id)
    }

    // The viewer decodes the photo itself at the screen's size, not the system's thumbnail.
    override fun picture(item: MediaItem): ImageRequest = when {
        item.outside -> ContentImage(context, Uri.parse(item.uri))
        item.video -> thumbnail(item)
        else -> AsItIsNow(item, ContentImage(context, uri(item)))
    }

    // An edited photo keeps its URI, by which its picture is known: with when it changed, the
    // picture it was is not taken for the one it is.
    private class AsItIsNow(item: MediaItem, private val picture: ImageRequest) : ImageRequest() {
        override val key: Any = "${picture.key}#${item.modified}-${item.bytes}"

        override suspend fun load(width: Int, height: Int): Image? = picture.load(width, height)

        override suspend fun loadAnimation(): AnimatedImage? = picture.loadAnimation()
    }

    override fun player(item: MediaItem, listener: VideoListener): VideoPlayer? {
        val view = host?.invoke() ?: return null
        val source = if (item.outside) Uri.parse(item.uri) else uri(item)
        return AndroidVideo(view.context, view, source, listener)
    }

    /**
     * What another app handed over (G6). A `MediaStore` URI names the library's id itself;
     * anything else (a file manager's or a chat's provider) is looked up by its name and size,
     * which finds it when it is a file of the library and the app may read the library. The
     * caller's grant covers reading the URI itself, the name and the size.
     */
    override suspend fun outside(uri: String, mime: String): MediaItem = withContext(Dispatchers.IO) {
        val parsed = Uri.parse(uri)
        // A content URI's last part is mostly a row's number (an MMS part, a download): no name.
        var name = parsed.lastPathSegment?.takeUnless { it.all(Char::isDigit) } ?: ""
        var bytes = 0L
        try {
            resolver.query(parsed, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    if (!it.isNull(0)) name = it.getString(0)
                    if (!it.isNull(1)) bytes = it.getLong(1)
                }
            }
        } catch (e: RuntimeException) {
            // A provider that answers no queries (or a file: URI): the name from the path.
        }
        if (parsed.scheme == "file") parsed.path?.let { bytes = java.io.File(it).length() }
        val id = if (parsed.authority == MediaStore.AUTHORITY) {
            runCatching { ContentUris.parseId(parsed) }.getOrDefault(-1L)
        } else {
            libraryIdOf(name, bytes)
        }
        val item = MediaItem(id = id, taken = 0, video = mime.startsWith("video/"), mime = mime, uri = uri, name = name, bytes = bytes)
        if (item.video) withVideoSize(item, parsed) else withPictureSize(item, parsed)
    }

    // A picture's upright size from its header, for one another app handed over: without it the
    // viewer fills the screen with it instead of fitting it whole.
    private fun withPictureSize(item: MediaItem, uri: Uri): MediaItem = try {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        val turned = resolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270,
                ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE -> true
                else -> false
            }
        } ?: false
        val w = bounds.outWidth.coerceAtLeast(0)
        val h = bounds.outHeight.coerceAtLeast(0)
        item.copy(width = if (turned) h else w, height = if (turned) w else h)
    } catch (e: Exception) {
        // Not a picture it can read (or no longer allowed to): the viewer says so.
        item
    }

    // A video's upright size and length from the file itself, for one another app handed over:
    // the viewer fits it by them, and the library's own videos have them from the MediaStore.
    private fun withVideoSize(item: MediaItem, uri: Uri): MediaItem {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull() ?: 0L
            val w = number(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            val h = number(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            val turned = number(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).let { it == 90L || it == 270L }
            item.copy(
                width = if (turned) h else w,
                height = if (turned) w else h,
                durationMillis = number(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION),
            )
        } catch (e: RuntimeException) {
            // Not a video it can read: the player will say so.
            item
        } finally {
            retriever.release()
        }
    }

    private fun libraryIdOf(name: String, bytes: Long): Long {
        if (name.isEmpty() || bytes <= 0) return -1
        return try {
            resolver.query(
                files, arrayOf(MediaStore.MediaColumns._ID),
                "$MEDIA AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.SIZE} = ?",
                arrayOf(name, bytes.toString()), null,
            )?.use { if (it.moveToFirst()) it.getLong(0) else -1L } ?: -1
        } catch (e: RuntimeException) {
            // Not allowed to read the library: shown on its own.
            -1
        }
    }

    // Saving a copy needs `RELATIVE_PATH` and `IS_PENDING` (Android 10); `ImageDecoder` is 9.
    override val canEdit: Boolean get() = Build.VERSION.SDK_INT >= 29

    override suspend fun pixels(item: MediaItem, maxSide: Int): Pixels? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 29) return@withContext null
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri(item))) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val scale = minOf(1f, maxSide.toFloat() / maxOf(w, h))
                if (scale < 1f) decoder.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: Exception) {
            return@withContext null
        }
        pixelsOf(bitmap)
    }

    private fun pixelsOf(bitmap: Bitmap): Pixels {
        val argb = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(argb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val pixels = Pixels(bitmap.width, bitmap.height, argb)
        bitmap.recycle()
        return pixels
    }

    // As for photos: below Android 10 an app writes no copy into the library without asking for all of the storage.
    override val canEditVideos: Boolean get() = Build.VERSION.SDK_INT >= 29

    override val savesVideosInBackground: Boolean by lazy { Build.VERSION.SDK_INT >= 29 && VideoSaveService.declared(context) }

    override suspend fun frames(item: MediaItem, times: List<Long>, maxSide: Int, onFrame: (Int, Pixels) -> Unit) {
        if (Build.VERSION.SDK_INT < 29) return
        val video = MediaMetadataRetriever()
        try {
            val largest = withContext(Dispatchers.IO) {
                try {
                    video.setDataSource(context, uri(item))
                    fun side(key: Int) = video.extractMetadata(key)?.toIntOrNull() ?: 0
                    maxOf(side(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH), side(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
                } catch (e: RuntimeException) {
                    0
                }
            }
            if (largest <= 0) return
            val side = minOf(maxSide, largest)
            // One picture is the one that is seen; for a strip of them the key frames near will do, which come at once.
            val which = if (times.size == 1) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            times.forEachIndexed { i, at ->
                val pixels = withContext(Dispatchers.IO) {
                    try {
                        // Not every bitmap it gives can be read pixel by pixel: an HDR video's is copied first.
                        video.getScaledFrameAtTime(at * 1000, which, side, side)?.let { it.copy(Bitmap.Config.ARGB_8888, false) ?: it }?.let(::pixelsOf)
                    } catch (e: RuntimeException) {
                        null
                    }
                }
                if (pixels != null) onFrame(i, pixels)
            }
        } finally {
            video.release()
        }
    }

    override suspend fun saveVideo(item: MediaItem, edit: PhotoEdit, progress: (Float) -> Unit): Long? {
        if (Build.VERSION.SDK_INT < 29) return null
        // The place is left out of what an app reads until the user allows it.
        val located = mayReadLocation()
        return coroutineScope {
            val done = MutableStateFlow(0f)
            val standsBy = savesVideosInBackground
            val shown = launch {
                done.collect {
                    progress(it)
                    if (standsBy) VideoSaveService.show(context, it)
                }
            }
            if (standsBy) VideoSaveService.begin(context)
            val id = try {
                export(item, edit, located, done)
            } finally {
                // Saved, failed or cancelled: nothing keeps the phone awake any longer.
                if (standsBy) VideoSaveService.end(context)
            }
            shown.cancel()
            id
        }
    }

    private suspend fun export(item: MediaItem, edit: PhotoEdit, located: Boolean, done: MutableStateFlow<Float>): Long? =
        withContext(Dispatchers.IO) {
            val target = newCopy(item, video = true) ?: return@withContext null
            var written = false
            try {
                written = resolver.openFileDescriptor(target, "rw")?.use { file ->
                    val place = if (located) placeOf(item) else null
                    VideoExport(context, uri(item), edit, file.fileDescriptor, place, ::write, stopped = { !isActive }) { done.value = it }.run()
                    // Only its place in the library hangs on it; the copy itself is written.
                    runCatching { dateMp4(file.fileDescriptor, item.taken) }
                    true
                } == true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("kpui-video", "The video could not be saved", e)
            } finally {
                if (!written) resolver.delete(target, null, null)
            }
            if (!written) return@withContext null
            publish(target)
        }

    override suspend fun lacksRoom(item: MediaItem): Boolean = withContext(Dispatchers.IO) {
        android.os.Environment.getExternalStorageDirectory().usableSpace < item.bytes + SPARE_ROOM
    }

    // Where a video says it was taken: "+48.2082+016.3738/", with a height after it or without.
    private fun placeOf(item: MediaItem): Pair<Float, Float>? {
        val video = MediaMetadataRetriever()
        return try {
            video.setDataSource(context, MediaStore.setRequireOriginal(uri(item)))
            val said = video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION) ?: return null
            val (latitude, longitude) = Regex("([+-][0-9.]+)([+-][0-9.]+)").find(said)?.destructured ?: return null
            latitude.toFloat() to longitude.toFloat()
        } catch (e: RuntimeException) {
            null
        } finally {
            video.release()
        }
    }

    // A new file beside [item], which nobody sees until [publish].
    private fun newCopy(item: MediaItem, video: Boolean): Uri? {
        var folder = "${if (video) android.os.Environment.DIRECTORY_MOVIES else android.os.Environment.DIRECTORY_PICTURES}/"
        var name = "${if (video) "VID" else "IMG"}_${item.id}"
        resolver.query(uri(item), arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) {
                it.getString(0)?.let { path -> folder = path }
                it.getString(1)?.let { display -> name = display.substringBeforeLast('.') }
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "${name}_edited_${System.currentTimeMillis() / 1000}.${if (video) "mp4" else "jpg"}")
            put(MediaStore.MediaColumns.MIME_TYPE, if (video) "video/mp4" else "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.DATE_TAKEN, item.taken)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        return resolver.insert(if (video) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume), values)
    }

    private fun publish(copy: Uri): Long {
        resolver.update(copy, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        return ContentUris.parseId(copy)
    }

    override fun image(pixels: Pixels): Image {
        val bitmap = Bitmap.createBitmap(pixels.argb, pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
        return Image(pixels.width, pixels.height, bitmap)
    }

    override val canWrite: Boolean get() = true

    /** The editor's words in the phone's own font, which draws emoji too. */
    override fun write(look: LabelLook, lineHeight: Int): Pixels? {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textSize = lineHeight * 0.74f
            typeface = Typeface.DEFAULT_BOLD
            color = look.ink
            textAlign = Paint.Align.CENTER
        }
        val lines = look.text.split('\n')
        val beside = lineHeight * 0.3f
        // A line longer than any photo is wide has no use for more pixels, and no bitmap holds it.
        val width = (lines.maxOf(paint::measureText) + 2 * beside).toInt().coerceIn(1, 8192)
        val height = lineHeight * lines.size
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (look.filled) {
            val field = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.color }
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), beside, beside, field)
        }
        val metrics = paint.fontMetrics
        val baseline = (lineHeight - metrics.ascent - metrics.descent) / 2f
        for ((i, line) in lines.withIndex()) canvas.drawText(line, width / 2f, i * lineHeight + baseline, paint)
        val argb = IntArray(width * height)
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)
        bitmap.recycle()
        return Pixels(width, height, argb)
    }

    /**
     * Inserts the copy into the original's folder with the original's date, hidden
     * (`IS_PENDING`) until it is written whole, so that no app sees half a JPEG.
     */
    override suspend fun saveCopy(item: MediaItem, pixels: Pixels): Long? = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 29) return@withContext null
        val target = newCopy(item, video = false) ?: return@withContext null
        val bitmap = Bitmap.createBitmap(pixels.argb, pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
        val written = try {
            resolver.openOutputStream(target)?.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) } == true
        } catch (e: Exception) {
            false
        } finally {
            bitmap.recycle()
        }
        if (!written) {
            resolver.delete(target, null, null)
            return@withContext null
        }
        // Publishing scans the file and takes the date taken from its EXIF, ignoring the
        // column: without it the copy would be dated now, not beside the original in the grid.
        val original = exifOf(item)
        try {
            resolver.openFileDescriptor(target, "rw")?.use { fd -> describe(ExifInterface(fd.fileDescriptor), original, item) }
        } catch (e: Exception) {
            // Only the date and the place are lost; the copy itself is written.
        }
        publish(target)
    }

    // Gives an edited picture what its [original] said about itself, and when it was taken: as the
    // original says it, on the clock of where that was, or else [item]'s date.
    private fun describe(exif: ExifInterface, original: ExifInterface?, item: MediaItem) {
        for (tag in KEPT_TAGS) original?.getAttribute(tag)?.let { exif.setAttribute(tag, it) }
        if (original?.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) != null) {
            for (tag in DATE_TAGS) original.getAttribute(tag)?.let { exif.setAttribute(tag, it) }
        } else {
            val zone = java.util.TimeZone.getDefault()
            exif.setAttribute(
                ExifInterface.TAG_DATETIME_ORIGINAL,
                java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply { timeZone = zone }.format(java.util.Date(item.taken)),
            )
            exif.setAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, (item.taken.mod(1000L)).toString().padStart(3, '0'))
            exif.setAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL, exifOffset(zone.getOffset(item.taken) / 60_000))
        }
        exif.saveAttributes()
    }

    // Saving over a photo. Android 11 lets an app ask for the right to write another app's file
    // (`createWriteRequest`); its own (the camera's) it may write as they are.

    private val originals = PhotoOriginals(File(this.context.filesDir, "photo-originals"))

    // The formats Android can write again. A HEIF photo would become a JPEG under the wrong name.
    override fun canReplace(item: MediaItem): Boolean =
        Build.VERSION.SDK_INT >= 30 && asker != null && !item.video && !item.outside && item.name.isNotEmpty() && item.mime in FORMATS

    override suspend fun mayReplace(item: MediaItem): Boolean {
        if (!canReplace(item)) return false
        // The kept file has to be the whole one, and without this Android leaves its place out:
        // [replace] reads the original or fails.
        mayReadLocation()
        if (withContext(Dispatchers.IO) { mayWrite(item) }) return true
        return confirm(listOf(item)) { uris -> MediaStore.createWriteRequest(resolver, uris) }
    }

    private fun mayWrite(item: MediaItem): Boolean {
        val uri = uri(item)
        val granted = context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (granted == PackageManager.PERMISSION_GRANTED) return true
        return resolver.query(uri, arrayOf("owner_package_name"), null, null, null)?.use {
            it.moveToFirst() && it.getString(0) == context.packageName
        } == true
    }

    override suspend fun hasOriginal(item: MediaItem): Boolean = withContext(Dispatchers.IO) {
        canReplace(item) && originals.of(item.name, item.bytes) != null
    }

    /**
     * The new picture is made in a file of the app's own first, so that a full storage fails
     * before the photo is touched; then the original is kept, and only then the photo written.
     */
    override suspend fun replace(item: MediaItem, pixels: Pixels): Boolean = withContext(Dispatchers.IO) {
        if (!canReplace(item)) return@withContext false
        val uri = uri(item)
        val made = File.createTempFile("edited", null, context.cacheDir)
        val before = File.createTempFile("before", null, context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(pixels.argb, pixels.width, pixels.height, Bitmap.Config.ARGB_8888)
            val encoded = try {
                made.outputStream().use { bitmap.compress(formatOf(item.mime), if (item.mime == "image/png") 100 else 95, it) }
            } finally {
                bitmap.recycle()
            }
            if (!encoded) return@withContext false
            val earlier = originals.of(item.name, item.bytes)
            if (earlier != null) read(uri, before)
            val original = if (earlier != null) originals.reopen(item.name, earlier) else originals.keep(item.name) { read(MediaStore.setRequireOriginal(uri), it) }
            try {
                describe(ExifInterface(made.path), ExifInterface(original.path), item)
            } catch (e: Exception) {
                // A format whose data it cannot write: the original has it.
            }
            val bytes = made.length()
            if (!write(made, uri)) {
                // Written back as it was; should that fail too, the original stays kept and is offered.
                if (write(if (earlier != null) before else original, uri)) {
                    if (earlier != null) originals.done(item.name, original, before.length()) else original.delete()
                }
                return@withContext false
            }
            originals.done(item.name, original, bytes)
            tidyOriginals()
        } finally {
            made.delete()
            before.delete()
        }
        scan(uri)
        true
    }

    override suspend fun revert(item: MediaItem): Boolean = withContext(Dispatchers.IO) {
        val uri = uri(item)
        val kept = originals.of(item.name, item.bytes) ?: return@withContext false
        // Kept until it is back whole, whatever size a write that broke off leaves behind.
        val original = originals.reopen(item.name, kept)
        if (!write(original, uri)) return@withContext false
        original.delete()
        scan(uri)
        true
    }

    // Throws when it cannot be read whole: half an original is none.
    private fun read(uri: Uri, into: File) {
        val size = resolver.openAssetFileDescriptor(uri, "r")!!.use { source ->
            source.createInputStream().use { from -> into.outputStream().use { from.copyTo(it) } }
            source.length
        }
        check(size < 0 || into.length() == size) { "Read ${into.length()} of $size bytes" }
    }

    private fun write(from: File, uri: Uri): Boolean = try {
        resolver.openFileDescriptor(uri, "rwt")!!.use { target ->
            FileOutputStream(target.fileDescriptor).use { out ->
                from.inputStream().use { it.copyTo(out) }
                out.fd.sync()
            }
        }
        true
    } catch (e: Exception) {
        false
    }

    // The store learns the photo's new size and shape from the file; without waiting for that,
    // the library would be read again with the old ones.
    private suspend fun scan(uri: Uri) {
        val path = resolver.query(uri, arrayOf("_data"), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return
        withTimeoutOrNull(5_000) {
            suspendCancellableCoroutine { done ->
                MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, _ -> if (done.isActive) done.resume(Unit) }
            }
        }
    }

    // Originals of photos that are gone, the trash's not among them. Only with the whole library
    // in sight: photos the user did not pick for the app would look deleted.
    private fun tidyOriginals() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(READ_IMAGES) != PackageManager.PERMISSION_GRANTED) return
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, MEDIA)
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        }
        val there = HashSet<Pair<String, Long>>()
        resolver.query(files, arrayOf("_display_name", "_size"), args, null)?.use { while (it.moveToNext()) there += (it.getString(0) ?: "") to it.getLong(1) } ?: return
        originals.tidy(there, System.currentTimeMillis())
    }

    private fun formatOf(mime: String): Bitmap.CompressFormat = when {
        mime == "image/png" -> Bitmap.CompressFormat.PNG
        mime == "image/webp" && Build.VERSION.SDK_INT >= 30 -> Bitmap.CompressFormat.WEBP_LOSSY
        else -> Bitmap.CompressFormat.JPEG
    }

    // The original's EXIF, with its place where the app may read that already: nobody is asked
    // for a permission while a picture is being saved.
    private fun exifOf(item: MediaItem): ExifInterface? {
        val plain = if (item.outside) Uri.parse(item.uri) else uri(item)
        val sources = if (Build.VERSION.SDK_INT >= 29 && !item.outside) listOf(MediaStore.setRequireOriginal(plain), plain) else listOf(plain)
        for (source in sources) {
            try {
                return resolver.openInputStream(source)?.use { ExifInterface(it) }
            } catch (e: Exception) {
                // The original is refused without ACCESS_MEDIA_LOCATION: then without the place.
            }
        }
        return null
    }

    // G2: the details. The place in a photo's EXIF is zeroed for apps without
    // ACCESS_MEDIA_LOCATION, and even with it only the original (`setRequireOriginal`) has it.
    // Android grants it without a dialog to an app that may read the photos; it is asked for
    // once, when the details first open.
    private var locationAsked = false

    override suspend fun info(item: MediaItem): PhotoInfo {
        if (item.video) return PhotoInfo()
        val mayLocate = Build.VERSION.SDK_INT >= 29 && !item.outside && mayReadLocation()
        return withContext(Dispatchers.IO) {
            val plain = if (item.outside) Uri.parse(item.uri) else uri(item)
            val source = if (mayLocate) MediaStore.setRequireOriginal(plain) else plain
            try {
                resolver.openInputStream(source)?.use { infoOf(ExifInterface(it)) } ?: PhotoInfo()
            } catch (e: Exception) {
                // No EXIF, a format it does not read, or the original refused after all.
                PhotoInfo()
            }
        }
    }

    // G8: places. Only the original has the position (see [info]), and only with
    // ACCESS_MEDIA_LOCATION; a file descriptor lets ExifInterface seek to the EXIF block instead
    // of reading the photo through.

    override suspend fun mayLocate(): Boolean = Build.VERSION.SDK_INT < 29 || mayReadLocation()

    override suspend fun positions(items: List<MediaItem>): List<Position?> = withContext(Dispatchers.IO) {
        // A few at a time: the storage answers faster to several reads than to one after another.
        coroutineScope {
            items.chunked(maxOf(1, (items.size + 3) / 4)).map { part ->
                async { part.map(::positionOf) }
            }.awaitAll().flatten()
        }
    }

    private fun positionOf(item: MediaItem): Position? {
        if (item.video || item.outside) return null
        val plain = uri(item)
        val source = if (Build.VERSION.SDK_INT >= 29) MediaStore.setRequireOriginal(plain) else plain
        return try {
            resolver.openFileDescriptor(source, "r")?.use { fd ->
                val at = FloatArray(2)
                @Suppress("DEPRECATION") // getLatLong() with doubles is API 29+
                if (!ExifInterface(fd.fileDescriptor).getLatLong(at)) return@use null
                // Some cameras write 0, 0 when they had no fix.
                if (at[0] == 0f && at[1] == 0f) null else Position(at[0].toDouble(), at[1].toDouble())
            }
        } catch (e: Exception) {
            null
        }
    }

    // Android's geocoder where the phone has one (Google's on most phones, which asks its
    // server); without one the places keep their coordinates. The model asks only once the user
    // turned the towns' names on.
    private val geocoder: Geocoder? by lazy { if (Geocoder.isPresent()) Geocoder(context, Locale.getDefault()) else null }

    override val canNameTowns: Boolean get() = geocoder != null

    override suspend fun townAt(position: Position): String? {
        val coder = geocoder ?: return null
        val address: Address? = try {
            if (Build.VERSION.SDK_INT >= 33) {
                suspendCancellableCoroutine { done ->
                    coder.getFromLocation(position.latitude, position.longitude, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) = done.resume(addresses.firstOrNull())
                        override fun onError(errorMessage: String?) = done.resume(null)
                    })
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    coder.getFromLocation(position.latitude, position.longitude, 1)?.firstOrNull()
                }
            }
        } catch (e: Exception) {
            // No network, or the service refused.
            null
        }
        return address?.let { it.locality ?: it.subAdminArea ?: it.adminArea ?: it.countryName }
    }

    private suspend fun mayReadLocation(): Boolean {
        if (context.checkSelfPermission(ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED) return true
        val asker = asker ?: return false
        if (locationAsked) return false
        locationAsked = true
        return asker.ask(PermissionRequest(listOf(ACCESS_MEDIA_LOCATION)))[ACCESS_MEDIA_LOCATION] == PermissionState.Granted
    }

    private fun infoOf(exif: ExifInterface): PhotoInfo {
        val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
        val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
        // Most models repeat the maker ("Pixel 8" by "Google" does not, "samsung SM-S928B" does not either).
        val camera = if (model.startsWith(make, ignoreCase = true)) model else listOf(make, model).filter { it.isNotEmpty() }.joinToString(" ")
        val parts = ArrayList<String>()
        exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let { parts += "f/${round1(it)}" }
        exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let {
            parts += if (it >= 1) "${round1(it)} s" else "1/${Math.round(1 / it)} s"
        }
        exif.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0).takeIf { it > 0 }?.let { parts += "ISO $it" }
        exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { parts += "${round1(it)} mm" }
        val place = FloatArray(2)
        val located = exif.getLatLong(place) && (place[0] != 0f || place[1] != 0f)
        return PhotoInfo(
            camera = camera,
            exposure = parts.joinToString(" · "),
            latitude = if (located) place[0].toDouble() else null,
            longitude = if (located) place[1].toDouble() else null,
        )
    }

    private fun round1(v: Double): String {
        val r = Math.round(v * 10) / 10.0
        return if (r == Math.floor(r)) r.toLong().toString() else r.toString()
    }

    // G5. The trash and the confirmations came with Android 11 (`createTrashRequest` and its
    // kin); before, the app would need write access to each file, which it has not asked for.
    override val canChange: Boolean get() = Build.VERSION.SDK_INT >= 30 && asker != null

    override suspend fun share(items: List<MediaItem>): Boolean {
        val asker = asker ?: return false
        if (items.isEmpty()) return false
        val uris = ArrayList(items.map(::uri))
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        send.type = items.map { it.mime }.distinct().singleOrNull() ?: if (items.all { !it.video }) "image/*" else "*/*"
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The share sheet shows the picture when the intent carries it as clip data too.
        send.clipData = android.content.ClipData.newRawUri("", uris[0]).apply { for (u in uris.drop(1)) addItem(android.content.ClipData.Item(u)) }
        asker.ask(ActivityResultRequest(Intent.createChooser(send, null)))
        return true
    }

    override suspend fun favorite(items: List<MediaItem>, on: Boolean): Boolean = confirm(items) { uris ->
        MediaStore.createFavoriteRequest(resolver, uris, on)
    }

    override suspend fun trash(items: List<MediaItem>): Boolean = confirm(items) { uris ->
        MediaStore.createTrashRequest(resolver, uris, true)
    }

    override suspend fun restore(items: List<MediaItem>): Boolean = confirm(items) { uris ->
        MediaStore.createTrashRequest(resolver, uris, false)
    }

    override suspend fun delete(items: List<MediaItem>): Boolean = confirm(items) { uris ->
        MediaStore.createDeleteRequest(resolver, uris)
    }

    // The system asks the user (unless the app has "Media management") and answers RESULT_OK
    // once the change is made.
    private suspend fun confirm(items: List<MediaItem>, request: (List<Uri>) -> android.app.PendingIntent): Boolean {
        val asker = asker ?: return false
        if (Build.VERSION.SDK_INT < 30 || items.isEmpty()) return false
        val pending = try {
            request(items.map(::uri))
        } catch (e: RuntimeException) {
            return false
        }
        return asker.ask(IntentSenderRequest(pending.intentSender)).ok
    }

    override suspend fun trashed(): List<MediaItem> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 30) return@withContext emptyList()
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, MEDIA)
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        val items = ArrayList<MediaItem>()
        resolver.query(files, trashColumns, args, null)?.use { cursor ->
            while (cursor.moveToNext()) items += item(cursor)
        }
        items.sortedByDescending { it.expires }
    }

    override suspend fun setAsWallpaper(item: MediaItem): Boolean {
        val asker = asker ?: return false
        if (item.video) return false
        val intent = try {
            WallpaperManager.getInstance(context).getCropAndSetWallpaperIntent(uri(item))
        } catch (e: IllegalArgumentException) {
            // No wallpaper app that crops, or a URI it does not take: the generic "set as".
            Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(uri(item), item.mime).putExtra("mimeType", item.mime)
                .let { Intent.createChooser(it, null) }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return asker.ask(ActivityResultRequest(intent)).ok
    }

    override suspend fun openWith(item: MediaItem): Boolean {
        val asker = asker ?: return false
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri(item), item.mime.ifEmpty { if (item.video) "video/*" else "image/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        asker.ask(ActivityResultRequest(Intent.createChooser(view, null)))
        return true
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
        const val ACCESS_MEDIA_LOCATION = "android.permission.ACCESS_MEDIA_LOCATION"

        // What an edited copy may take beyond the size of what it was made from.
        const val SPARE_ROOM = 64L shl 20

        // What an edited copy takes from its original: which camera, how, and where. Not the
        // orientation nor a size, which are the pixels' own now, and no thumbnail of the old picture.
        val KEPT_TAGS = listOf(
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        )

        val DATE_TAGS = listOf(ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_ORIGINAL)

        val FORMATS = setOf("image/jpeg", "image/png", "image/webp")

        val MEDIA = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN " +
            "(${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}, ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO})"

        // Written out: most of these constants came to MediaColumns only in Android 10, while
        // the columns were in the table before.
        val COLUMNS = arrayOf(
            "_id", "media_type", "datetaken", "date_added", "width", "height", "orientation",
            "duration", "bucket_display_name", "mime_type", "_display_name", "_size", "date_modified",
        )
        // The favourites (G4) are a column from Android 11; asking for it before fails the query.
        val columns = if (Build.VERSION.SDK_INT >= 30) COLUMNS + "is_favorite" else COLUMNS
        // The trash's own read adds when each item goes for good.
        val trashColumns = columns + "date_expires"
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
        const val NAME = 10
        const val SIZE = 11
        const val MODIFIED = 12
        const val FAVORITE = 13
        const val EXPIRES = 14

        // The last read, for the next activity of this process.
        @Volatile var kept: MediaSnapshot? = null
        @Volatile var keptVersion: String? = null
    }
}
