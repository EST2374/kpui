package dev.kpui.examples.apps.native

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.decodeImage
import dev.kpui.examples.platform.Disk
import dev.kpui.examples.platform.IOException
import dev.kpui.examples.platform.OpenFile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The picture in the file [path] of the [disk], for `img(...)`, read off the UI thread at the size it is
 * shown at, as the JVM's `FileImage` does: a JPEG, PNG or WebP, the way up that the camera says,
 * or the first frame of a GIF. Any other file has none, and neither has a damaged one.
 *
 * [modified] is when the file was changed last: after the next change it is another picture.
 */
internal class StoredImage(
    private val disk: Disk,
    private val path: String,
    modified: Long,
    private val worker: CoroutineDispatcher,
) : ImageRequest() {
    override val key: Any = "$path@$modified"

    override suspend fun load(width: Int, height: Int): Image? = withContext(worker) {
        try {
            read()?.let { decodeImage(it, width, height) }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    // All of it, if it begins as a picture that kpui reads: a film with the name of one is not read at all.
    private fun read(): ByteArray? {
        val file = disk.open(path)
        try {
            val size = file.size
            val head = ByteArray(HEAD)
            if (size !in HEAD..MOST_BYTES || !fill(file, head) || !isPicture(head)) return null
            return ByteArray(size.toInt()).takeIf { fill(file, it) }
        } finally {
            file.close()
        }
    }

    private fun fill(file: OpenFile, bytes: ByteArray): Boolean = file.read(0, bytes) == bytes.size

    companion object {
        private const val HEAD = 12

        // More than the photos of any phone take. What is larger is mostly no picture.
        private const val MOST_BYTES = 64L * 1024 * 1024

        /** Whether a file called [name] can have one. */
        fun reads(name: String): Boolean = name.substringAfterLast('.', "").lowercase() in listOf("jpg", "jpeg", "png", "webp", "gif")
    }
}

// A large WebP or PNG takes 150 MB while it is read, and a core to itself: not one on every thread.
internal val decoding: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(2)

private fun isPicture(head: ByteArray) = head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() ||
    head.decodeToString(0, 3) == "GIF" || head.decodeToString(1, 4) == "PNG" || head.decodeToString(0, 4) == "RIFF" && head.decodeToString(8, 12) == "WEBP"
