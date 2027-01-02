package dev.kpui.skin

import dev.kpui.*
import kotlin.math.max
import kotlin.math.sqrt

/**
 * A picture that came with a skin, decoded, with what the validator measures a text on it by. Made from the
 * bytes of a file by [SkinPackage.pictures].
 */
class SkinPicture internal constructor(val image: Image, private val blocks: List<Block>) {
    /**
     * A part of the picture in numbers: the mean of its colours, each as strong as it is opaque, and how far its
     * brightness and its opacity go from their means, apart and together. All from 0 to 1.
     */
    internal class Block(
        val red: Float, val green: Float, val blue: Float, val alpha: Float,
        private val light: Float, private val clear: Float, private val both: Float,
    ) {
        /** How much the brightness of this block varies with [ground] showing through: its standard deviation. */
        fun spread(ground: Float): Float = sqrt(max(0f, light + ground * ground * clear - 2f * ground * both))
    }

    /** How much of the picture is opaque, from 0 to 1. */
    internal val cover: Float get() = blocks.map { it.alpha }.average().toFloat()

    /**
     * The colours that a text on this picture may have behind it, where [fill] shows through: of each block a
     * lighter and a darker one, as far apart as its pixels are. So fine stripes of black and white are black and
     * white here, and not a grey that any text could be read on.
     */
    internal fun on(fill: Color): List<Color> {
        // Asked for with the same fill by every slot that lies on it.
        if (fill == lastFill) return last
        val ground = brightness(fill.red / 255f, fill.green / 255f, fill.blue / 255f)
        val out = LinkedHashSet<Color>()
        for (block in blocks) {
            val through = 1f - block.alpha
            val spread = block.spread(ground)
            for (by in listOf(-spread, spread)) {
                fun part(mean: Float, under: Int) = ((mean + through * under / 255f + by).coerceIn(0f, 1f) * 255f + 0.5f).toInt()
                out.add(rgb((part(block.red, fill.red) shl 16) or (part(block.green, fill.green) shl 8) or part(block.blue, fill.blue)))
            }
        }
        lastFill = fill
        last = out.toList()
        return last
    }

    private var lastFill: Color? = null
    private var last: List<Color> = emptyList()

    internal companion object {
        /** As many blocks as the picture is measured in, across and down. */
        private const val BLOCKS = 12

        /** As many pixels of a block as are looked at, across and down. */
        private const val SAMPLES = 64

        fun brightness(red: Float, green: Float, blue: Float): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

        /** [image] with its blocks, `null` if its pixels cannot be read back. Takes a while for a large one. */
        fun of(image: Image): SkinPicture? {
            val pixels = image.readPixels() ?: return null
            val across = minOf(BLOCKS, image.width)
            val down = minOf(BLOCKS, image.height)
            return SkinPicture(image, List(across * down) { at ->
                val x = at % across
                val y = at / across
                block(pixels, image.width, image.width * x / across until image.width * (x + 1) / across, image.height * y / down until image.height * (y + 1) / down)
            })
        }

        private fun block(pixels: IntArray, width: Int, columns: IntRange, rows: IntRange): Block {
            val stepX = max(1, (columns.last - columns.first + 1) / SAMPLES)
            val stepY = max(1, (rows.last - rows.first + 1) / SAMPLES)
            var count = 0
            val sums = DoubleArray(4)
            var light = 0.0
            var lights = 0.0
            var clears = 0.0
            var boths = 0.0
            for (y in rows step stepY) for (x in columns step stepX) {
                val argb = pixels[y * width + x]
                val alpha = (argb ushr 24) / 255.0
                val red = ((argb shr 16) and 0xFF) / 255.0 * alpha
                val green = ((argb shr 8) and 0xFF) / 255.0 * alpha
                val blue = (argb and 0xFF) / 255.0 * alpha
                val bright = 0.2126 * red + 0.7152 * green + 0.0722 * blue
                sums[0] += red; sums[1] += green; sums[2] += blue; sums[3] += alpha
                light += bright; lights += bright * bright; clears += alpha * alpha; boths += bright * alpha
                count++
            }
            val mean = light / count
            val alpha = sums[3] / count
            return Block(
                (sums[0] / count).toFloat(), (sums[1] / count).toFloat(), (sums[2] / count).toFloat(), alpha.toFloat(),
                (lights / count - mean * mean).toFloat(), (clears / count - alpha * alpha).toFloat(), (boths / count - mean * alpha).toFloat(),
            )
        }
    }
}

/**
 * The width and height that the file of a picture gives for it, read from its first bytes: what it takes
 * once it is decoded is known before any of it is. `null` for one that is no PNG, JPEG or WebP, and for
 * one that moves.
 */
internal fun sizeOfPicture(bytes: ByteArray): Pair<Int, Int>? = try {
    when {
        bytes.starts(0, PNG) -> if (bytes.starts(12, "IHDR")) bytes.big(16, 4) to bytes.big(20, 4) else null
        bytes.starts(0, JPEG) -> jpegSize(bytes)
        bytes.starts(0, "RIFF") && bytes.starts(8, "WEBP") -> webpSize(bytes)
        else -> null
    }?.takeIf { it.first > 0 && it.second > 0 }
} catch (e: IndexOutOfBoundsException) {
    null
}

// From one segment to the next, up to the one with the size of the frame.
private fun jpegSize(bytes: ByteArray): Pair<Int, Int>? {
    var at = 2
    while (true) {
        if (bytes[at].toInt() and 0xFF != 0xFF) return null
        val marker = bytes[at + 1].toInt() and 0xFF
        when {
            // A marker may have more of these before it.
            marker == 0xFF -> { at++; continue }
            marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC -> return bytes.big(at + 7, 2) to bytes.big(at + 5, 2)
            marker == 0xD9 || marker == 0xDA -> return null
        }
        at += 2 + bytes.big(at + 2, 2)
    }
}

private fun webpSize(bytes: ByteArray): Pair<Int, Int>? {
    fun still(at: Int): Pair<Int, Int>? = when {
        bytes.starts(at, "VP8 ") -> (bytes.little(at + 14, 2) and 0x3FFF) to (bytes.little(at + 16, 2) and 0x3FFF)
        bytes.starts(at, "VP8L") -> bytes.little(at + 9, 4).let { ((it and 0x3FFF) + 1) to (((it ushr 14) and 0x3FFF) + 1) }
        else -> null
    }
    if (!bytes.starts(12, "VP8X")) return still(12)
    if (bytes[20].toInt() and 0x02 != 0) return null
    val size = (bytes.little(24, 3) + 1) to (bytes.little(27, 3) + 1)
    // The picture itself comes after what else there is, and has to be as large as it was said to be.
    var at = 12
    while (at + 8 <= bytes.size) {
        still(at)?.let { return it.takeIf { it == size } }
        val long = bytes.little(at + 4, 4)
        if (long < 0 || long > bytes.size) return null
        at += 8 + long + (long and 1)
    }
    return null
}

private const val PNG = "\u0089PNG\r\n\u001a\n"
private const val JPEG = "\u00ff\u00d8\u00ff"

private fun ByteArray.starts(at: Int, with: String): Boolean = at + with.length <= size && with.indices.all { this[at + it] == with[it].code.toByte() }

private fun ByteArray.big(at: Int, count: Int): Int = (0 until count).fold(0) { all, i -> (all shl 8) or (this[at + i].toInt() and 0xFF) }

private fun ByteArray.little(at: Int, count: Int): Int = (count - 1 downTo 0).fold(0) { all, i -> (all shl 8) or (this[at + i].toInt() and 0xFF) }
