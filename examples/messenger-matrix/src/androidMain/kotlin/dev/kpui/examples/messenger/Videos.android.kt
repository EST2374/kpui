package dev.kpui.examples.messenger

import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import dev.kpui.Image

internal actual suspend fun videoStill(bytes: ByteArray): VideoStill? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(Held(bytes))
        fun number(key: Int): Long = retriever.extractMetadata(key)?.toLongOrNull() ?: 0L
        val at = STILL_AT_MILLIS * 1_000
        val side = MatrixFiles.SMALL_SIDE
        // Android turns the picture as the video was held, and takes the nearest one that stands for itself.
        val frame = (
            if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)
            else retriever.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ) ?: return null
        val sideways = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION).let { it == 90L || it == 270L }
        val width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
        val height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
        val known = width > 0 && height > 0
        VideoStill(
            Image(frame.width, frame.height, frame),
            width = if (!known) frame.width else if (sideways) height else width,
            height = if (!known) frame.height else if (sideways) width else height,
            millis = number(MediaMetadataRetriever.METADATA_KEY_DURATION),
        )
    } catch (_: RuntimeException) {
        // Not a video that this phone can read.
        null
    } catch (_: OutOfMemoryError) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

/** A file that is in memory, for Android's reader of videos, which otherwise wants one on the disk. */
private class Held(private val bytes: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= bytes.size) return -1
        val count = minOf(size.toLong(), bytes.size - position).toInt()
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
        return count
    }

    override fun getSize(): Long = bytes.size.toLong()

    override fun close() = Unit
}
