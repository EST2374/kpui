package dev.kpui.native

import dev.kpui.Image
import dev.kpui.NativeImageDecoder
import dev.kpui.native.c.*
import kotlinx.cinterop.*
import platform.posix.memset

/** Pixels as one `Int` each, `0xAARRGGBB`, row after row. */
class Pixels(val width: Int, val height: Int, val argb: IntArray)

/**
 * Reads a PNG file with libpng. The pixels come out unpremultiplied, as PNG keeps them; `null`
 * if the file cannot be read, is not a PNG or has more pixels than kpui reads (8192 by 8192).
 */
fun readPng(path: String): Pixels? = memScoped {
    val image = alloc<png_image>()
    memset(image.ptr, 0, sizeOf<png_image>().convert())
    image.version = PNG_IMAGE_VERSION.convert()
    if (png_image_begin_read_from_file(image.ptr, path) == 0) return null
    // BGRA in memory is 0xAARRGGBB read as a little-endian Int.
    image.format = PNG_FORMAT_BGRA
    if (pixelsOf(image) > MOST_PIXELS) {
        png_image_free(image.ptr)
        return null
    }
    val width = image.width.toInt()
    val height = image.height.toInt()
    val argb = IntArray(width * height)
    val ok = argb.usePinned { png_image_finish_read(image.ptr, null, it.addressOf(0), 0, null) }
    png_image_free(image.ptr)
    if (ok == 0) null else Pixels(width, height, argb)
}

/** How many pixels [image] says it has: more than an `Int` counts, if it likes. */
private fun pixelsOf(image: png_image): Long = image.width.toLong() * image.height.toLong()

// The most pixels of a picture that is read, as many as kpui-core takes in a JPEG or a WebP.
private const val MOST_PIXELS = 1L shl 26

/** Writes premultiplied `0xAARRGGBB` pixels, the CPU renderer's, to a PNG file. Returns whether it worked. */
fun writePng(path: String, pixels: Pixels): Boolean = memScoped {
    val straight = unpremultiplied(pixels)
    val image = alloc<png_image>()
    memset(image.ptr, 0, sizeOf<png_image>().convert())
    image.version = PNG_IMAGE_VERSION.convert()
    image.width = pixels.width.convert()
    image.height = pixels.height.convert()
    image.format = PNG_FORMAT_BGRA
    straight.usePinned { png_image_write_to_file(image.ptr, path, 0, it.addressOf(0), 0, null) } != 0
}

/** PNG keeps colours apart from alpha; the renderers keep them multiplied by it. */
private fun unpremultiplied(pixels: Pixels): IntArray = IntArray(pixels.argb.size) { i ->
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

/**
 * Decodes PNG bytes into an [Image] whose [Image.platformImage] is RGBA, premultiplied, as
 * [dev.kpui.NativeImageDecoder] asks. Throws [IllegalArgumentException] for anything else.
 */
fun decodePng(bytes: ByteArray): Image = memScoped {
    require(bytes.isNotEmpty()) { "No image data" }
    val image = alloc<png_image>()
    memset(image.ptr, 0, sizeOf<png_image>().convert())
    image.version = PNG_IMAGE_VERSION.convert()
    // libpng reads from the bytes until the image is finished, so they stay pinned throughout.
    val pixels = bytes.usePinned { source ->
        val opened = png_image_begin_read_from_memory(image.ptr, source.addressOf(0), bytes.size.convert())
        require(opened != 0) { "Not a PNG image (only PNG, JPEG and WebP are decoded on the native desktop so far)" }
        image.format = PNG_FORMAT_RGBA
        // The header can claim any size, and the memory for it is taken before libpng finds
        // that the data ends early: a file of a hundred bytes asked for two gigabytes. A pixel
        // has a bit at least and deflate makes at most 1032 bytes of one, which says how many
        // pixels the file can really have.
        val claimed = pixelsOf(image)
        if (claimed > 8 * 1032L * bytes.size + 1024) {
            png_image_free(image.ptr)
            throw IllegalArgumentException("A PNG image that claims ${image.width} by ${image.height} pixels in ${bytes.size} bytes")
        }
        // Plain colour packs so well that a file of 64 kB can truly be two gigabytes.
        if (claimed > MOST_PIXELS) {
            png_image_free(image.ptr)
            throw IllegalArgumentException("A PNG image of ${image.width} × ${image.height} pixels is too large")
        }
        val out = ByteArray(image.width.toInt() * image.height.toInt() * 4)
        val ok = out.usePinned { png_image_finish_read(image.ptr, null, it.addressOf(0), 0, null) }
        png_image_free(image.ptr)
        require(ok != 0) { "The PNG image is damaged" }
        out
    }
    val width = image.width.toInt()
    val height = image.height.toInt()
    for (i in 0 until width * height) {
        val a = pixels[4 * i + 3].toInt() and 0xFF
        if (a == 0xFF) continue
        for (c in 0 until 3) {
            val v = pixels[4 * i + c].toInt() and 0xFF
            pixels[4 * i + c] = ((v * a + 127) / 255).toByte()
        }
    }
    Image(width, height, pixels)
}

/** Makes [decodePng] what `decodeImage` uses on the native desktop for everything but JPEG, which kpui-core reads. */
fun installNativeImageDecoder() {
    NativeImageDecoder.decode = ::decodePng
}

/** Encodes premultiplied `0xAARRGGBB` pixels as a PNG file's bytes. */
fun encodePng(pixels: Pixels): ByteArray = memScoped {
    val straight = unpremultiplied(pixels)
    val image = alloc<png_image>()
    memset(image.ptr, 0, sizeOf<png_image>().convert())
    image.version = PNG_IMAGE_VERSION.convert()
    image.width = pixels.width.convert()
    image.height = pixels.height.convert()
    image.format = PNG_FORMAT_BGRA
    val size = alloc<ULongVar>()
    straight.usePinned { png_image_write_to_memory(image.ptr, null, size.ptr, 0, it.addressOf(0), 0, null) }
    val out = ByteArray(size.value.toInt())
    val ok = out.usePinned { o ->
        straight.usePinned { png_image_write_to_memory(image.ptr, o.addressOf(0), size.ptr, 0, it.addressOf(0), 0, null) }
    }
    check(ok != 0) { "PNG encoding failed" }
    out
}
