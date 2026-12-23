package dev.kpui.android

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.util.Size
import dev.kpui.AnimatedImage
import dev.kpui.Image
import dev.kpui.ImageRequest
import java.io.InputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

/**
 * The picture at a `content://` (or `file://`) [uri], for `img(...)`: a photo of the
 * `MediaStore`, an attachment, a contact's portrait. It is decoded off the UI thread at the
 * size it is shown at, turned as its EXIF data says (a portrait photo from the camera stands
 * upright), and HEIF and the other formats of the phone are read where Android reads them
 * (`ImageDecoder`, Android 9 and later).
 *
 * With [thumbnail], Android 10 and later give the system's thumbnail (`loadThumbnail`), which
 * the media store keeps and which is much faster than decoding a 12 MP photo for a grid's cell;
 * before, it decodes like the full picture.
 *
 * An animated GIF, WebP or PNG of up to 32 MB moves where the element plays it
 * (`img(...) { play() }`); a [thumbnail] stands still.
 */
class ContentImage(
    context: Context,
    val uri: Uri,
    val thumbnail: Boolean = false,
) : ImageRequest() {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    override val key: Any = if (thumbnail) "thumb:$uri" else uri.toString()

    override suspend fun load(width: Int, height: Int): Image? {
        val signal = CancellationSignal()
        // The system's thumbnail and decoder listen for the signal: a row scrolled away stops
        // them, not only the coroutine that waits for them.
        val job = coroutineContext[Job]
        val handle = job?.invokeOnCompletion { if (job.isCancelled) signal.cancel() }
        try {
            val bitmap = withContext(Dispatchers.IO) { decode(width.coerceAtLeast(1), height.coerceAtLeast(1), signal) }
            return bitmap?.let { Image(it.width, it.height, it) }
        } finally {
            handle?.dispose()
        }
    }

    override suspend fun loadAnimation(): AnimatedImage? {
        if (thumbnail) return null
        return withContext(Dispatchers.IO) {
            val bytes = resolver.openInputStream(uri)?.use { stream ->
                val head = stream.readUpTo(AnimatedImage.HEAD_BYTES)
                // One byte more than allowed tells a file that is too large; a content URI does not say its size.
                if (AnimatedImage.mayMove(head)) head + stream.readUpTo(AnimatedImage.MAX_FILE_BYTES - head.size + 1) else null
            }
            if (bytes == null || bytes.size > AnimatedImage.MAX_FILE_BYTES) return@withContext null
            AnimatedImage.read(bytes).takeIf { it.frameCount > 1 }
        }
    }

    private fun decode(width: Int, height: Int, signal: CancellationSignal): Bitmap? = when {
        thumbnail && Build.VERSION.SDK_INT >= 29 -> try {
            // The system fits its thumbnail inside the size, where `load` promises to cover
            // it: a 16:9 video in a square cell would come out blurred. Asked again, larger by
            // what is missing, it covers the box (the system keeps thumbnails, so it is cheap).
            val first = resolver.loadThumbnail(uri, Size(width, height), signal)
            val missing = maxOf(width.toFloat() / first.width, height.toFloat() / first.height)
            if (missing <= 1.05f) {
                first
            } else {
                val larger = resolver.loadThumbnail(uri, Size((width * missing + 0.5f).toInt(), (height * missing + 0.5f).toInt()), signal)
                if (larger.width > first.width) larger else first
            }
        } catch (e: java.io.IOException) {
            // No thumbnail for this item (not in the media store): decode the picture itself.
            decodeFull(width, height)
        }
        else -> decodeFull(width, height)
    }

    private fun decodeFull(width: Int, height: Int): Bitmap? =
        if (Build.VERSION.SDK_INT >= 28) decodeWithImageDecoder(width, height) else decodeWithBitmapFactory(width, height)

    private fun decodeWithImageDecoder(width: Int, height: Int): Bitmap = ImageDecoder.decodeBitmap(
        ImageDecoder.createSource(resolver, uri),
    ) { decoder, info, _ ->
        decoder.setTargetSampleSize(sampleSize(info.size.width, info.size.height, width, height))
        // Software bitmaps: kpui draws on canvases that may not take hardware ones.
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

    private fun decodeWithBitmapFactory(width: Int, height: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, width, height)
        }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
        // BitmapFactory ignores the EXIF orientation that ImageDecoder applies.
        val orientation = try {
            resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        } catch (e: Exception) {
            null
        } ?: ExifInterface.ORIENTATION_NORMAL
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    override fun toString(): String = "ContentImage($uri${if (thumbnail) ", thumbnail" else ""})"

    private companion object {
        /** The next [count] bytes, or as many as there are (`readNBytes` is Android 13's). */
        fun InputStream.readUpTo(count: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(minOf(count, 64 * 1024))
            var left = count
            while (left > 0) {
                val read = read(buffer, 0, minOf(left, buffer.size))
                if (read < 0) break
                out.write(buffer, 0, read)
                left -= read
            }
            return out.toByteArray()
        }

        /**
         * The largest power of two to divide the picture's sides by that still covers the box:
         * decoders sample by powers of two, quickly. The EXIF orientation may turn the picture
         * after decoding, so it covers the box either way round.
         */
        fun sampleSize(pictureW: Int, pictureH: Int, width: Int, height: Int): Int {
            if (pictureW <= 0 || pictureH <= 0) return 1
            val upright = maxOf(width.toFloat() / pictureW, height.toFloat() / pictureH)
            val turned = maxOf(height.toFloat() / pictureW, width.toFloat() / pictureH)
            val scale = maxOf(upright, turned)
            var sample = 1
            while (sample * 2 * scale <= 1f) sample *= 2
            return sample
        }
    }
}
