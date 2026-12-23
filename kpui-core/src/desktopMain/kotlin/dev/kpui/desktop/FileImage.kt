package dev.kpui.desktop

import dev.kpui.AnimatedImage
import dev.kpui.Image
import dev.kpui.ImageRequest
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.jetbrains.skia.Image as SkiaImage

/**
 * The picture in [file], for `img(...)` on the desktop: read and decoded off the UI thread, and
 * scaled down to the size it is shown at, so that a folder of camera photos fits in memory.
 * Skia turns it the way up its EXIF orientation says. An animated GIF, WebP or PNG of up to 32 MB
 * moves where the element plays it (`img(...) { play() }`).
 */
class FileImage(val file: File) : ImageRequest() {
    override val key: Any = file.absoluteFile

    override suspend fun load(width: Int, height: Int): Image? = withContext(Dispatchers.IO) {
        val decoded = try {
            SkiaImage.makeFromEncoded(file.readBytes())
        } catch (e: Exception) {
            // Not a picture Skia reads.
            return@withContext null
        }
        val scale = maxOf(width.toFloat() / decoded.width, height.toFloat() / decoded.height)
        if (scale >= 1f) return@withContext Image(decoded.width, decoded.height, decoded)
        val w = maxOf(1, (decoded.width * scale + 0.5f).toInt())
        val h = maxOf(1, (decoded.height * scale + 0.5f).toInt())
        val surface = Surface.makeRasterN32Premul(w, h)
        surface.canvas.drawImageRect(
            decoded,
            Rect.makeWH(decoded.width.toFloat(), decoded.height.toFloat()),
            Rect.makeWH(w.toFloat(), h.toFloat()),
            FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
            null,
            true,
        )
        decoded.close()
        val scaled = surface.makeImageSnapshot()
        surface.close()
        Image(w, h, scaled)
    }

    override suspend fun loadAnimation(): AnimatedImage? = withContext(Dispatchers.IO) {
        val head = file.inputStream().use { it.readNBytes(AnimatedImage.HEAD_BYTES) }
        if (!AnimatedImage.mayMove(head) || file.length() > AnimatedImage.MAX_FILE_BYTES) return@withContext null
        AnimatedImage.read(file.readBytes()).takeIf { it.frameCount > 1 }
    }

    override fun toString(): String = "FileImage($file)"
}
