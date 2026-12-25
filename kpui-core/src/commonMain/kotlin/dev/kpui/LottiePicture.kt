package dev.kpui

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** An image of [width] by [height] that is in the file; one that [decode] cannot read shows nothing. */
internal class LottieImage(val width: Float, val height: Float, private val decode: () -> Image) {
    val image: Image? by lazy {
        try {
            decode()
        } catch (e: Exception) {
            null
        }
    }

    // Its colours, read back once, when the first effect asks for them.
    private val pixels: IntArray? by lazy {
        image?.let { if (it.width.toLong() * it.height > MOST_PIXELS) null else imagePixels(it) }
    }

    // The image in other sizes, by how many of its pixels go into one: what blurs start from. A
    // blur that moves asks for the same few again and again, and the large image is read once.
    private val sizes = HashMap<Float, Pixels>()

    // The colours [sizes] have, where they cannot be changed after the image was made smaller.
    private var sizesTones: List<LottieEffect.Tone> = emptyList()

    // What effects made of it, the one used last at the end: an effect that stands still is worked
    // out once, and one that moves in a loop once per frame of it, as long as they fit.
    private val copies = LinkedHashMap<Look, LottiePicture>()
    private var copied = 0

    /**
     * The image as [tones] change its colours and blurred by [sigma] of its own pixels, each of
     * which is [scale] pixels of the screen. `null` if its colours cannot be read back, or if
     * [pay] refuses what a copy costs, a number that grows with its size.
     */
    fun changed(tones: List<LottieEffect.Tone>, sigma: Float, scale: Float, pay: (Int) -> Boolean): LottiePicture? {
        val image = image ?: return null
        val soft = rounded(sigma)
        val grain = if (soft <= 0f) 1f else grain(image.width, image.height, soft, scale)
        val look = Look(tones, soft, grain)
        copies.remove(look)?.let {
            copies[look] = it
            return it
        }
        val colors = pixels ?: return null
        val cost = if (soft <= 0f) image.width * image.height else (8f * image.width / grain * (image.height / grain)).toInt()
        if (!pay(cost / 1000)) return null
        val copy = if (soft <= 0f) recolored(colors, image.width, image.height, tones) else blurred(colors, image, tones, soft, grain, scale)
        copies[look] = copy
        copied += copy.image.width * copy.image.height
        // A layer and its shadow at least, however large they are.
        while (copied > KEPT_PIXELS && copies.size > 2) copies.remove(copies.keys.first())?.let { copied -= it.image.width * it.image.height }
        return copy
    }

    private fun blurred(
        colors: IntArray, image: Image, tones: List<LottieEffect.Tone>, sigma: Float, grain: Float, scale: Float,
    ): LottiePicture {
        // A mixture of colours filled or tinted is the mixture of the filled or tinted ones, so
        // that can wait until the image is small. Of a tritone it is not. Under a fill, a shadow
        // above all, only the alpha counts, which is the same in all of them.
        val early = if (tones.any { it.isFill }) sizesTones else if (tones.any { !it.mixes }) tones else emptyList()
        if (early != sizesTones) {
            sizes.clear()
            sizesTones = early
        }
        return blurred(sized(grain, colors, image), if (early.isEmpty() || tones.any { it.isFill }) tones else emptyList(), sigma, grain, scale)
    }

    private fun sized(grain: Float, colors: IntArray, image: Image): Pixels = sizes[grain] ?: when {
        // Of a large image the copy as large as itself is not made at all: it would be 64 MB.
        grain == 2f && sizes[1f] == null -> halved(colors, image.width, image.height) { premultiplied(it, sizesTones) }
        grain > 1f -> sized(grain / 2f, colors, image).let { finer -> halved(finer.argb, finer.width, finer.height) { it } }
        grain < 1f -> magnified(sized(1f, colors, image), (1f / grain).toInt())
        else -> Pixels(premultiplied(colors, sizesTones), image.width, image.height)
    }.also { if (it.argb.size <= MOST_CELLS) sizes[grain] = it }

    private data class Look(val tones: List<LottieEffect.Tone>, val sigma: Float, val grain: Float)

    private companion object {
        /** Pixels of all copies together, four bytes each. */
        const val KEPT_PIXELS = 1_000_000

        /** Pixels beyond which an image shows without its effects: reading them back takes 64 MB. */
        const val MOST_PIXELS = 4096L * 4096L
    }
}

/** A picture made from another and where it lies on that one, in pixels of it: a blur reaches beyond the edges. */
internal class LottiePicture(val image: Image, val left: Float, val top: Float, val width: Float, val height: Float)

private fun toned(argb: Int, tones: List<LottieEffect.Tone>): Int {
    var color = Color(argb)
    for (i in tones.indices) color = tones[i].of(color)
    return color.argb
}

/** Premultiplied colours, row after row. */
private class Pixels(val argb: IntArray, val width: Int, val height: Int)

private fun premultiplied(pixels: IntArray, tones: List<LottieEffect.Tone>) = IntArray(pixels.size) { premultiplied(pixels[it], tones) }

private fun premultiplied(c: Int, tones: List<LottieEffect.Tone>): Int =
    if (c ushr 24 == 0) 0 else premultiplied(if (tones.isEmpty()) c else toned(c, tones))

private fun premultiplied(c: Int): Int {
    val a = c ushr 24
    if (a == 255) return c
    return (a shl 24) or (((c shr 16 and 0xFF) * a + 127) / 255 shl 16) or (((c shr 8 and 0xFF) * a + 127) / 255 shl 8) or ((c and 0xFF) * a + 127) / 255
}

private fun recolored(pixels: IntArray, width: Int, height: Int, tones: List<LottieEffect.Tone>) =
    LottiePicture(imageOfPixels(width, height, premultiplied(pixels, tones)), 0f, 0f, width.toFloat(), height.toFloat())

/**
 * [from], [across] pixels wide and [down] high, at half its size: four of what [read] makes of
 * them are averaged into one, those beyond the edges clear.
 */
private inline fun halved(from: IntArray, across: Int, down: Int, read: (Int) -> Int): Pixels {
    val width = (across + 1) / 2
    val height = (down + 1) / 2
    val out = IntArray(width * height)
    for (y in 0 until height) {
        for (x in 0 until width) {
            // Two channels at a time, each with 16 bits of room.
            var ag = 0x00020002
            var rb = 0x00020002
            for (dy in 0..1) for (dx in 0..1) {
                if (2 * y + dy >= down || 2 * x + dx >= across) continue
                val c = read(from[(2 * y + dy) * across + 2 * x + dx])
                ag += c ushr 8 and 0x00FF00FF
                rb += c and 0x00FF00FF
            }
            out[y * width + x] = (ag ushr 2 and 0x00FF00FF shl 8) or (rb ushr 2 and 0x00FF00FF)
        }
    }
    return Pixels(out, width, height)
}

/** [from] at [times] its size, between its pixels as a renderer has it when it draws an image larger than it is. */
private fun magnified(from: Pixels, times: Int): Pixels {
    val width = from.width * times
    val height = from.height * times
    val out = IntArray(width * height)
    for (y in 0 until height) {
        val v = ((y + 0.5f) / times - 0.5f).coerceIn(0f, from.height - 1f)
        val y0 = v.toInt() * from.width
        val y1 = min(v.toInt() + 1, from.height - 1) * from.width
        val down = v - v.toInt()
        for (x in 0 until width) {
            val u = ((x + 0.5f) / times - 0.5f).coerceIn(0f, from.width - 1f)
            val x0 = u.toInt()
            val x1 = min(x0 + 1, from.width - 1)
            val across = u - x0
            val a = from.argb[y0 + x0]
            val b = from.argb[y0 + x1]
            val c = from.argb[y1 + x0]
            val d = from.argb[y1 + x1]
            var argb = 0
            for (shift in 0..24 step 8) {
                val top = (a ushr shift and 0xFF) * (1f - across) + (b ushr shift and 0xFF) * across
                val bottom = (c ushr shift and 0xFF) * (1f - across) + (d ushr shift and 0xFF) * across
                argb = argb or ((top * (1f - down) + bottom * down + 0.5f).toInt() shl shift)
            }
            out[y * width + x] = argb
        }
    }
    return Pixels(out, width, height)
}

/** [sigma] with six bits: nobody sees a blur that is a hundredth wider, and a moving one comes back to the same copies. */
private fun rounded(sigma: Float): Float =
    if (sigma < 0.05f) 0f else Float.fromBits((sigma.toRawBits() + (1 shl 17)) and -(1 shl 18))

/**
 * How many pixels of an image go into one of its blurred copy, a power of two. A blur leaves
 * nothing fine, so the copy can be small and is drawn larger: its cost is then the same however
 * wide the blur is. An image drawn larger than it is with little blur needs a copy finer than
 * itself, below 1, or drawing it would smooth the edge more than the blur does.
 */
private fun grain(width: Int, height: Int, sigma: Float, scale: Float): Float {
    // Not finer than the screen shows it, nor with more pixels than can be worked out in time.
    val least = max(sqrt(width.toFloat() * height / MOST_CELLS), min(floor(1f / scale), max(width, height).toFloat()))
    var grain = 1f
    // Whether pixels twice as large as [finer] do for this blur.
    fun does(finer: Float) =
        sigma / (2f * finer) >= if (width * height / (finer * finer) > MANY_CELLS) FEWEST_CELLS_A_SIGMA else CELLS_A_SIGMA
    while (grain < least || does(grain)) grain *= 2f
    while (grain > 0.125f && !does(grain / 2f) && grain * scale > 1f && grain / 2f >= least) grain /= 2f
    return grain
}

private fun blurred(from: Pixels, tones: List<LottieEffect.Tone>, sigma: Float, grain: Float, scale: Float): LottiePicture {
    // Averaging pixels into one and smoothing between those when they are drawn blur too.
    var variance = sigma / grain * (sigma / grain)
    if (grain > 1f) variance -= 1f / 12f
    if (grain * scale > 1.5f) variance -= 1f / 6f
    // Three averages in a row come as close to a Gaussian as the eye can tell. Each reaches
    // `radius` to both sides and takes `edge` of the next one, which gives any variance exactly
    // ("Theoretical Foundations of Gaussian Convolution by Extended Box Filtering", Gwosdek et al.).
    val each = max(0f, variance) / 3f
    var radius = 0
    while ((radius + 1) * (radius + 2) / 3f <= each) radius++
    val edge = (2 * radius + 1) * (each - radius * (radius + 1) / 3f) / (2f * ((radius + 1) * (radius + 1) - each))
    val step = radius + 1
    val reach = 3 * step
    // Around what is seen as much again as one average reads, so that none has to ask where it ends.
    val pad = reach + step
    val across = from.width + 2 * pad
    val down = from.height + 2 * pad

    // What is filled has one colour, as every shadow: its alpha is all there is to blur.
    val flat = tones.any { it.isFill }
    val only = if (flat) toned(0xFF000000.toInt(), tones) else 0
    val channels = if (flat) 1 else 4
    return Scratch.use(across * down * channels) { a, b ->
        for (y in 0 until from.height) {
            var at = ((y + pad) * across + pad) * channels
            for (x in 0 until from.width) {
                var c = from.argb[y * from.width + x]
                if (flat) {
                    a[at++] = (c ushr 24).toFloat()
                    continue
                }
                if (tones.isNotEmpty() && c != 0) c = premultiplied(toned(straight(c), tones))
                a[at] = (c ushr 24).toFloat()
                a[at + 1] = (c shr 16 and 0xFF).toFloat()
                a[at + 2] = (c shr 8 and 0xFF).toFloat()
                a[at + 3] = (c and 0xFF).toFloat()
                at += 4
            }
        }
        // Each pass goes one step further than the last: beyond that everything is clear. One row
        // after the other and then a strip of columns after the other, so that all three passes
        // over it find it in the processor's cache.
        for (y in pad until pad + from.height) {
            val row = y * across * channels
            for (pass in 1..3) {
                val left = row + (pad - pass * step) * channels
                val right = row + (pad + from.width + pass * step) * channels
                if (pass == 2) average(b, a, left, right, channels, radius, edge) else average(a, b, left, right, channels, radius, edge)
            }
        }
        val end = (pad + from.width + reach) * channels
        var strip = step * channels
        while (strip < end) {
            val next = min(end, strip + STRIP)
            for (pass in 1..3) for (y in pad - pass * step until pad + from.height + pass * step) {
                val row = y * across * channels
                if (pass == 2) average(a, b, row + strip, row + next, across * channels, radius, edge)
                else average(b, a, row + strip, row + next, across * channels, radius, edge)
            }
            strip = next
        }
        val width = from.width + 2 * reach
        val height = from.height + 2 * reach
        val out = IntArray(width * height)
        val share = (only ushr 24) / 255f
        for (y in 0 until height) {
            var at = ((y + step) * across + step) * channels
            for (x in 0 until width) {
                out[y * width + x] = if (flat) {
                    premultiplied(((a[at] * share + 0.5f).toInt() shl 24) or (only and 0xFFFFFF))
                } else {
                    val alpha = (a[at] + 0.5f).toInt()
                    (alpha shl 24) or (min(alpha, (a[at + 1] + 0.5f).toInt()) shl 16) or
                        (min(alpha, (a[at + 2] + 0.5f).toInt()) shl 8) or min(alpha, (a[at + 3] + 0.5f).toInt())
                }
                at += channels
            }
        }
        LottiePicture(imageOfPixels(width, height, out), -reach * grain, -reach * grain, width * grain, height * grain)
    }
}

/** [c] with its alpha apart from the colours, for a colour that is premultiplied. */
private fun straight(c: Int): Int {
    val a = c ushr 24
    if (a == 0 || a == 255) return c
    fun part(shift: Int) = min(255, ((c shr shift and 0xFF) * 255 + a / 2) / a) shl shift
    return (a shl 24) or part(16) or part(8) or part(0)
}

/**
 * From [start] to [end]: the average of the values up to [radius] steps of [step] away and [edge]
 * of the next ones. One neighbour after the other for the whole run, which a processor does for
 * many values at once; it is the same along the rows and across them.
 */
private fun average(from: FloatArray, to: FloatArray, start: Int, end: Int, step: Int, radius: Int, edge: Float) {
    val share = 1f / (2 * radius + 1 + 2f * edge)
    val nearest = if (radius > 0) share else share * edge
    for (i in start until end) to[i] = from[i] * share + (from[i - step] + from[i + step]) * nearest
    for (d in 2..radius + 1) {
        val weight = if (d <= radius) share else share * edge
        val off = d * step
        for (i in start until end) to[i] += (from[i - off] + from[i + off]) * weight
    }
}

/** Two arrays of zeros for a blur, kept from one frame to the next unless they are large. */
private object Scratch {
    private val lock = ThreadLock()
    private var kept: Array<FloatArray>? = null

    inline fun <T> use(size: Int, block: (FloatArray, FloatArray) -> T): T {
        val pair = take(size)
        val result = block(pair[0], pair[1])
        if (pair[0].size <= KEPT) lock.locked { kept = pair }
        return result
    }

    private fun take(size: Int): Array<FloatArray> {
        val pair = lock.locked { kept.also { kept = null } }
        if (pair == null || pair[0].size < size) return Array(2) { FloatArray(size) }
        for (array in pair) array.fill(0f, 0, size)
        return pair
    }

    /** Floats of one array, which is enough for some 500 by 500 pixels. */
    private const val KEPT = 1_200_000
}

/** How many pixels of the blurred copy the blur's sigma is at least, where the image has as many. */
private const val CELLS_A_SIGMA = 1.5f

/**
 * The same instead of a copy of more than [MANY_CELLS] pixels: a hard edge is then off by a
 * twenty-fifth at the worst. With fewer still one sees the pixels.
 */
private const val FEWEST_CELLS_A_SIGMA = 1f
private const val MANY_CELLS = 300_000f

/** How many numbers of a row are blurred downwards at once: some rows of them fit the cache of any processor. */
private const val STRIP = 1024

/** The most pixels an image gives its blurred copy. */
private const val MOST_CELLS = 1_000_000f
