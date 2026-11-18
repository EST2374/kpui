package dev.kpui.native

import dev.kpui.native.c.*
import kotlinx.cinterop.*
import platform.posix.memset

/** Pixels as one `Int` each, `0xAARRGGBB`, row after row. */
class Pixels(val width: Int, val height: Int, val argb: IntArray)

/**
 * Reads a PNG file with libpng. The pixels come out unpremultiplied, as PNG keeps them; `null`
 * if the file cannot be read or is not a PNG.
 */
fun readPng(path: String): Pixels? = memScoped {
    val image = alloc<png_image>()
    memset(image.ptr, 0, sizeOf<png_image>().convert())
    image.version = PNG_IMAGE_VERSION.convert()
    if (png_image_begin_read_from_file(image.ptr, path) == 0) return null
    // BGRA in memory is 0xAARRGGBB read as a little-endian Int.
    image.format = PNG_FORMAT_BGRA
    val width = image.width.toInt()
    val height = image.height.toInt()
    val argb = IntArray(width * height)
    val ok = argb.usePinned { png_image_finish_read(image.ptr, null, it.addressOf(0), 0, null) }
    png_image_free(image.ptr)
    if (ok == 0) null else Pixels(width, height, argb)
}

/** Writes premultiplied `0xAARRGGBB` pixels, the CPU renderer's, to a PNG file. Returns whether it worked. */
fun writePng(path: String, pixels: Pixels): Boolean = memScoped {
    val straight = IntArray(pixels.argb.size) { i ->
        val p = pixels.argb[i]
        val a = p ushr 24
        when (a) {
            0xFF -> p
            0 -> 0
            else -> {
                fun channel(shift: Int) = ((((p ushr shift) and 0xFF) * 255 + a / 2) / a).coerceAtMost(255) shl shift
                (a shl 24) or channel(16) or channel(8) or channel(0)
            }
        }
    }
    val image = alloc<png_image>()
    memset(image.ptr, 0, sizeOf<png_image>().convert())
    image.version = PNG_IMAGE_VERSION.convert()
    image.width = pixels.width.convert()
    image.height = pixels.height.convert()
    image.format = PNG_FORMAT_BGRA
    straight.usePinned { png_image_write_to_file(image.ptr, path, 0, it.addressOf(0), 0, null) } != 0
}
