package dev.kpui.gpu

import dev.kpui.Image
import kotlin.math.max
import kotlin.math.min

/**
 * The images a GPU renderer draws, by number, with their pixels: RGBA, premultiplied, row after
 * row. An image gets its number the first time a scene draws it, and its pixels are read then,
 * through [pixels], once. A renderer uploads an image when it first draws one with a number it
 * has not seen.
 *
 * Images are kept by identity and for as long as the store lives. One wider or taller than
 * [maxSize] gets no number: WebGPU guarantees textures of 8192 pixels a side, not more.
 */
class ImageStore(private val maxSize: Int = 8192, private val pixels: (Image) -> ByteArray?) {
    private val ids = HashMap<Image, Int>()
    private val widths = ArrayList<Int>()
    private val heights = ArrayList<Int>()
    private val data = ArrayList<ByteArray>()
    private val sized = HashMap<Image, Sizes?>()
    private val sheets = HashMap<List<Image?>, Sheet?>()

    /** How many images the store holds, [sizes] and [sheet]s included; their numbers run from 0 to one less. */
    val count: Int get() = data.size

    /** The number of [image], or -1 if its pixels cannot be had. */
    fun id(image: Image): Int {
        ids[image]?.let { return it }
        val fits = image.width in 1..maxSize && image.height in 1..maxSize
        val bytes = if (fits) pixels(image) else null
        val id = if (bytes == null || bytes.size < image.width * image.height * 4) {
            -1
        } else {
            add(image.width, image.height, bytes)
        }
        ids[image] = id
        return id
    }

    private fun add(width: Int, height: Int, bytes: ByteArray): Int {
        widths.add(width)
        heights.add(height)
        data.add(bytes)
        return data.size - 1
    }

    /**
     * A picture for triangles, in one texture ([id]) as itself and halved again and again, down
     * to one pixel: the [part]s, largest first, each x, y, width and height. Seen from afar, a
     * picture's pixels are smaller than the screen's, and picking out some of them flickers.
     */
    internal class Sizes(val id: Int, val parts: IntArray, val opaque: Boolean) {
        val count: Int get() = parts.size / 4

        fun part(size: Int, value: Int): Int = parts[4 * size + value]
    }

    /**
     * The pictures of a [dev.kpui.Finish] and of its mesh's colour in one texture ([id]), so that
     * a renderer binds one for all of them: the [Sizes] of each, in the order [sheet] takes them,
     * `null` for one that is not there.
     */
    internal class Sheet(val id: Int, val pictures: Array<Sizes?>)

    /** A picture and its halves as [Sizes] has them, before it is in a texture. */
    private class Arranged(val width: Int, val height: Int, val bytes: ByteArray, val parts: IntArray, val opaque: Boolean)

    /** The [Sizes] of [image], made the first time they are asked for; `null` if its pixels cannot be had. */
    internal fun sizes(image: Image): Sizes? {
        if (image in sized) return sized[image]
        val made = arranged(image, most)?.let { Sizes(add(it.width, it.height, it.bytes), it.parts, it.opaque) }
        sized[image] = made
        return made
    }

    /**
     * The [Sheet] of the pictures of a triangle's colour and its finish's, any of which may be
     * `null`; with none, one of a single white pixel, for a renderer that binds a texture
     * anyway. `null` if the pixels of one cannot be had.
     */
    internal fun sheet(images: List<Image?>): Sheet? {
        if (images in sheets) return sheets[images]
        var side = most
        var made: Sheet? = null
        while (side > 0) {
            val all = images.map { image -> if (image == null) null else arranged(image, side) ?: break }
            made = packed(all)
            if (made != null) break
            // Together they do not fit in a texture: each half as large as it may be now.
            side /= 2
        }
        sheets[images] = made
        return made
    }

    /** Puts [all] into one texture, the highest first, row after row; `null` if they do not fit. */
    private fun packed(all: List<Arranged?>): Sheet? {
        val lefts = IntArray(all.size)
        val tops = IntArray(all.size)
        var width = 1
        var height = 1
        var x = 0
        var y = 0
        var row = 0
        for (i in all.indices.sortedByDescending { all[it]?.height ?: 0 }) {
            val one = all[i] ?: continue
            if (x > 0 && x + one.width > most) {
                y += row
                x = 0
                row = 0
            }
            lefts[i] = x
            tops[i] = y
            x += one.width
            row = max(row, one.height)
            width = max(width, x)
            height = max(height, y + row)
        }
        if (width > most || height > most) return null
        val sheet = ByteArray(width * height * 4)
        if (all.all { it == null }) sheet.fill(-1)
        val pictures = arrayOfNulls<Sizes>(all.size)
        val id = data.size
        for ((i, one) in all.withIndex()) {
            if (one == null) continue
            for (line in 0 until one.height) {
                one.bytes.copyInto(sheet, 4 * ((tops[i] + line) * width + lefts[i]), 4 * line * one.width, 4 * (line + 1) * one.width)
            }
            val parts = IntArray(one.parts.size) { one.parts[it] + when (it % 4) { 0 -> lefts[i]; 1 -> tops[i]; else -> 0 } }
            pictures[i] = Sizes(id, parts, one.opaque)
        }
        add(width, height, sheet)
        return Sheet(id, pictures)
    }

    // How wide and high a texture of [Sizes] may be: WebGL's end at 4096 on many phones.
    private val most = min(maxSize, 4096)

    /** [image] with its halves beside it, itself halved until all of it is at most [most] wide and high. */
    private fun arranged(image: Image, most: Int): Arranged? {
        var width = image.width
        var height = image.height
        var full = (if (width > 0 && height > 0) pixels(image) else null) ?: return null
        if (full.size < width * height * 4) return null
        // The halves take half the shorter side more.
        while ((max(width, height) > most || min(width, height) * 3 / 2 > most) && max(width, height) > 1) {
            val w = max(1, width / 2)
            val h = max(1, height / 2)
            val half = ByteArray(w * h * 4)
            shrink(full, width, 0, 0, width, height, half, w, 0, 0, w, h)
            full = half; width = w; height = h
        }
        return arranged(full, width, height)
    }

    private fun arranged(full: ByteArray, width: Int, height: Int): Arranged {
        // Beside an upright picture its halves stand under each other, under a wide one in a row.
        val beside = width <= height
        val sheetWidth = if (beside) width + max(1, width / 2) else width
        val sheetHeight = if (beside) height else height + max(1, height / 2)
        val sheet = ByteArray(sheetWidth * sheetHeight * 4)
        for (y in 0 until height) full.copyInto(sheet, y * sheetWidth * 4, y * width * 4, (y + 1) * width * 4)
        var parts = intArrayOf(0, 0, width, height)
        var x = 0
        var y = 0
        var w = width
        var h = height
        while (w > 1 || h > 1) {
            val nextWidth = max(1, w / 2)
            val nextHeight = max(1, h / 2)
            val nextX = if (beside) width else if (parts.size == 4) 0 else x + w
            val nextY = if (!beside) height else if (parts.size == 4) 0 else y + h
            shrink(sheet, sheetWidth, x, y, w, h, sheet, sheetWidth, nextX, nextY, nextWidth, nextHeight)
            x = nextX; y = nextY; w = nextWidth; h = nextHeight
            parts += intArrayOf(x, y, w, h)
        }
        var opaque = true
        for (i in 0 until width * height) if (full[4 * i + 3] != 0xFF.toByte()) { opaque = false; break }
        return Arranged(sheetWidth, sheetHeight, sheet, parts, opaque)
    }

    /** Draws a part of [from], rows [fromRow] pixels long, into a smaller part of [to]: each pixel the mean of those it covers. */
    private fun shrink(
        from: ByteArray, fromRow: Int, fromX: Int, fromY: Int, fromWidth: Int, fromHeight: Int,
        to: ByteArray, toRow: Int, toX: Int, toY: Int, toWidth: Int, toHeight: Int,
    ) {
        for (y in 0 until toHeight) {
            val y0 = y * fromHeight / toHeight
            val y1 = ((y + 1) * fromHeight + toHeight - 1) / toHeight
            for (x in 0 until toWidth) {
                val x0 = x * fromWidth / toWidth
                val x1 = ((x + 1) * fromWidth + toWidth - 1) / toWidth
                val n = (y1 - y0) * (x1 - x0)
                var r = 0; var g = 0; var b = 0; var a = 0
                for (sy in y0 until y1) {
                    var at = 4 * ((fromY + sy) * fromRow + fromX + x0)
                    for (sx in x0 until x1) {
                        r += from[at].toInt() and 0xFF
                        g += from[at + 1].toInt() and 0xFF
                        b += from[at + 2].toInt() and 0xFF
                        a += from[at + 3].toInt() and 0xFF
                        at += 4
                    }
                }
                val at = 4 * ((toY + y) * toRow + toX + x)
                to[at] = ((r + n / 2) / n).toByte()
                to[at + 1] = ((g + n / 2) / n).toByte()
                to[at + 2] = ((b + n / 2) / n).toByte()
                to[at + 3] = ((a + n / 2) / n).toByte()
            }
        }
    }

    /** The width of image [id] in pixels. */
    fun width(id: Int): Int = widths[id]

    /** The height of image [id] in pixels. */
    fun height(id: Int): Int = heights[id]

    /** The pixels of image [id]: RGBA, premultiplied, `width * height * 4` bytes. */
    fun pixels(id: Int): ByteArray = data[id]
}
