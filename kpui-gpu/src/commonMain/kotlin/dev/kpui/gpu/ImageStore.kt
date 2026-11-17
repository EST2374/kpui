package dev.kpui.gpu

import dev.kpui.Image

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

    /** How many images the store holds; their numbers run from 0 to one less. */
    val count: Int get() = data.size

    /** The number of [image], or -1 if its pixels cannot be had. */
    fun id(image: Image): Int {
        ids[image]?.let { return it }
        val fits = image.width in 1..maxSize && image.height in 1..maxSize
        val bytes = if (fits) pixels(image) else null
        val id = if (bytes == null || bytes.size < image.width * image.height * 4) {
            -1
        } else {
            widths.add(image.width)
            heights.add(image.height)
            data.add(bytes)
            data.size - 1
        }
        ids[image] = id
        return id
    }

    /** The width of image [id] in pixels. */
    fun width(id: Int): Int = widths[id]

    /** The height of image [id] in pixels. */
    fun height(id: Int): Int = heights[id]

    /** The pixels of image [id]: RGBA, premultiplied, `width * height * 4` bytes. */
    fun pixels(id: Int): ByteArray = data[id]
}
