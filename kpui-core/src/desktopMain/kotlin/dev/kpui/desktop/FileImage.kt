package dev.kpui.desktop

import dev.kpui.AnimatedImage
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.decodeImage
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The picture in [file], for `img(...)` on the desktop: read and decoded off the UI thread, and
 * scaled down to the size it is shown at, so that a folder of camera photos fits in memory.
 * Skia turns it the way up its EXIF orientation says. An animated GIF, WebP or PNG of up to 32 MB
 * moves where the element plays it (`img(...) { play() }`).
 */
class FileImage(val file: File) : ImageRequest() {
    override val key: Any = file.absoluteFile

    override suspend fun load(width: Int, height: Int): Image? = withContext(Dispatchers.IO) {
        try {
            decodeImage(file.readBytes(), width, height)
        } catch (e: Exception) {
            // Not a picture Skia reads.
            null
        }
    }

    override suspend fun loadAnimation(): AnimatedImage? = withContext(Dispatchers.IO) {
        val head = file.inputStream().use { it.readNBytes(AnimatedImage.HEAD_BYTES) }
        if (!AnimatedImage.mayMove(head) || file.length() > AnimatedImage.MAX_FILE_BYTES) return@withContext null
        AnimatedImage.read(file.readBytes()).takeIf { it.frameCount > 1 }
    }

    override fun toString(): String = "FileImage($file)"
}
