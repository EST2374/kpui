package dev.kpui

import kotlin.math.ceil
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
    private val sizes = HashMap<Grain, Pixels>()

    // The colours [sizes] have, where they cannot be changed after the image was made smaller.
    private var sizesTones: List<LottieEffect.Tone> = emptyList()

    // What effects made of it, the one used last at the end: an effect that stands still is worked
    // out once, and one that moves in a loop once per frame of it, as long as they fit.
    private val copies = LinkedHashMap<Look, LottiePicture>()
    private var copied = 0

    // What the image covers, grown to all sides: the last one that was asked for.
    private var grown: Grown? = null

    /**
     * The image as [tones] change its colours and blurred by [across] and [down] of its own
     * pixels, each of which is [scaleX] by [scaleY] pixels of the screen. With [grows], in pixels
     * of the screen, it is what the image covers and as much around that, black before [tones].
     * `null` if its colours cannot be read back, or if [pay] refuses what a copy costs, a number
     * that grows with its size.
     */
    fun changed(
        tones: List<LottieEffect.Tone>, across: Float, down: Float, scaleX: Float, scaleY: Float, grows: Float = 0f, pay: (Int) -> Boolean,
    ): LottiePicture? {
        val image = image ?: return null
        if (grows > 0f) {
            val wide = grown(image, grows / scaleX, scaleX / scaleY, pay) ?: return null
            val picture = wide.image.changed(tones, across, down, scaleX, scaleY, pay = pay) ?: return null
            return LottiePicture(picture.image, picture.left - wide.reach, picture.top - wide.reach, picture.width, picture.height)
        }
        val softX = rounded(across)
        val softY = rounded(down)
        val soft = softX > 0f || softY > 0f
        val grain = when {
            !soft -> Grain(1f, 1f)
            softX == softY -> grain(image.width, image.height, softX, sqrt(scaleX * scaleY)).let { Grain(it, it) }
            else -> grain(image.width, image.height, softX, softY, scaleX, scaleY)
        }
        val look = Look(tones, softX, softY, grain)
        copies.remove(look)?.let {
            copies[look] = it
            return it
        }
        val colors = pixels ?: return null
        val cost = if (!soft) image.width * image.height else (8f * image.width / grain.x * (image.height / grain.y)).toInt()
        if (!pay(cost / 1000)) return null
        val copy = if (!soft) recolored(colors, image.width, image.height, tones) else {
            val small = sized(grain, colors, image, tones)
            // What the small ones did not wait with is in them ([sizesTones]).
            val left = if (sizesTones.isEmpty() || tones.any { it.isFill }) tones else emptyList()
            blurred(small, left, Smoothing.of(softX, grain.x, scaleX), Smoothing.of(softY, grain.y, scaleY), grain)
        }
        copies[look] = copy
        copied += copy.image.width * copy.image.height
        // A layer and its shadow at least, however large they are.
        while (copied > KEPT_PIXELS && copies.size > 2) copies.remove(copies.keys.first())?.let { copied -= it.image.width * it.image.height }
        return copy
    }

    private fun grown(image: Image, by: Float, squeezed: Float, pay: (Int) -> Boolean): Grown? {
        grown?.takeIf { it.by == by && it.squeezed == squeezed }?.let { return it }
        val colors = pixels ?: return null
        val reach = ceil(by * max(1f, squeezed)).toInt() + 1
        val width = image.width + 2 * reach
        val height = image.height + 2 * reach
        if (width.toLong() * height > MOST_PIXELS || !pay((8L * width * height / 1000).toInt())) return null
        val wide = imageOfPixels(width, height, grown(colors, image.width, image.height, by, squeezed, reach))
        return Grown(by, squeezed, reach, LottieImage(width.toFloat(), height.toFloat()) { wide }).also { grown = it }
    }

    private fun sized(grain: Grain, colors: IntArray, image: Image, tones: List<LottieEffect.Tone>): Pixels {
        // A mixture of colours filled or tinted is the mixture of the filled or tinted ones, so
        // that can wait until the image is small. Of a tritone it is not. Under a fill, a shadow
        // above all, only the alpha counts, which is the same in all of them.
        val early = if (tones.any { it.isFill }) sizesTones else if (tones.any { !it.mixes }) tones else emptyList()
        if (early != sizesTones) {
            sizes.clear()
            sizesTones = early
        }
        return sized(grain, colors, image)
    }

    private fun sized(grain: Grain, colors: IntArray, image: Image): Pixels = sizes[grain] ?: if (grain.x > 1f || grain.y > 1f) {
        // One way as far as the other first: those are the ones that other blurs ask for as well.
        val across = if (grain.x > 1f && grain.x >= grain.y) 2 else 1
        val down = if (grain.y > 1f && grain.y >= grain.x) 2 else 1
        val finer = Grain(grain.x / across, grain.y / down)
        // Of a large image the copy as large as itself is not made at all: it would be 64 MB.
        if (finer == Itself && sizes[Itself] == null) {
            halved(colors, image.width, image.height, across, down) { premultiplied(it, sizesTones) }
        } else {
            sized(finer, colors, image).let { from -> halved(from.argb, from.width, from.height, across, down) { it } }
        }
    } else if (grain != Itself) {
        magnified(sized(Itself, colors, image), (1f / grain.x).toInt(), (1f / grain.y).toInt())
    } else {
        Pixels(premultiplied(colors, sizesTones), image.width, image.height)
    }.also { if (it.argb.size <= MOST_CELLS) sizes[grain] = it }

    private data class Look(val tones: List<LottieEffect.Tone>, val across: Float, val down: Float, val grain: Grain)

    /** With [reach] pixels more on each side than the image it was made of. */
    private class Grown(val by: Float, val squeezed: Float, val reach: Int, val image: LottieImage)

    private companion object {
        /** Pixels of all copies together, four bytes each. */
        const val KEPT_PIXELS = 1_000_000

        /** Pixels beyond which an image shows without its effects: reading them back takes 64 MB. */
        const val MOST_PIXELS = 4096L * 4096L

        /** An image with as many pixels as it has. */
        val Itself = Grain(1f, 1f)
    }
}

/** A picture made from another and where it lies on that one, in pixels of it: a blur reaches beyond the edges. */
internal class LottiePicture(val image: Image, val left: Float, val top: Float, val width: Float, val height: Float)

private fun toned(argb: Int, tones: List<LottieEffect.Tone>): Int {
    var color = Color(argb)
    for (i in tones.indices) color = tones[i].of(color)
    return color.argb
}

/** How many pixels of an image go into one of a copy, across and down: below 1 the copy is finer. */
internal data class Grain(val x: Float, val y: Float)

/** Premultiplied colours, row after row. */
private class Pixels(val argb: IntArray, val width: Int, val height: Int)

private fun premultiplied(pixels: IntArray, tones: List<LottieEffect.Tone>) = IntArray(pixels.size) { premultiplied(pixels[it], tones) }

private fun premultiplied(c: Int, tones: List<LottieEffect.Tone>): Int =
    if (c ushr 24 == 0) 0 else premultiplied(if (tones.isEmpty()) c else toned(c, tones))

internal fun premultiplied(c: Int): Int {
    val a = c ushr 24
    if (a == 255) return c
    return (a shl 24) or (((c shr 16 and 0xFF) * a + 127) / 255 shl 16) or (((c shr 8 and 0xFF) * a + 127) / 255 shl 8) or ((c and 0xFF) * a + 127) / 255
}

private fun recolored(pixels: IntArray, width: Int, height: Int, tones: List<LottieEffect.Tone>) =
    LottiePicture(imageOfPixels(width, height, premultiplied(pixels, tones)), 0f, 0f, width.toFloat(), height.toFloat())

/**
 * What [from] covers, [width] pixels wide and [height] high, and all that is no further than
 * [by] from it, in black and with [reach] pixels more on each side. Up and down a pixel counts
 * [squeezed] times less than across.
 */
private fun grown(from: IntArray, width: Int, height: Int, by: Float, squeezed: Float, reach: Int): IntArray {
    val across = width + 2 * reach
    val down = height + 2 * reach
    val out = IntArray(across * down)
    // How far the next covered pixel is in the same column, squared; then the nearest of those
    // of the whole row, which is the lowest of as many parabolas ("Distance Transforms of
    // Sampled Functions", Felzenszwalb and Huttenlocher).
    val far = FloatArray(across * down)
    for (x in 0 until across) {
        for (way in 0..1) {
            var steps = Float.POSITIVE_INFINITY
            for (i in 0 until down) {
                val y = if (way == 0) i else down - 1 - i
                val inside = x - reach in 0 until width && y - reach in 0 until height && from[(y - reach) * width + x - reach] ushr 24 >= 128
                steps = if (inside) 0f else steps + 1f / squeezed
                val at = y * across + x
                far[at] = if (way == 0) steps * steps else min(far[at], steps * steps)
            }
        }
    }
    val lowest = IntArray(across)
    val begins = FloatArray(across + 1)
    for (y in 0 until down) {
        val row = y * across
        var count = 0
        for (x in 0 until across) {
            val height2 = far[row + x]
            if (height2 == Float.POSITIVE_INFINITY) continue
            var start = Float.NEGATIVE_INFINITY
            while (count > 0) {
                val other = lowest[count - 1]
                start = (height2 + x.toFloat() * x - far[row + other] - other.toFloat() * other) / (2f * (x - other))
                if (start > begins[count - 1]) break
                count--
                start = Float.NEGATIVE_INFINITY
            }
            lowest[count] = x
            begins[count] = start
            count++
        }
        if (count == 0) continue
        var nearest = 0
        for (x in 0 until across) {
            while (nearest + 1 < count && begins[nearest + 1] <= x) nearest++
            val steps = (x - lowest[nearest]).toFloat()
            val covered = by + 1f - sqrt(steps * steps + far[row + lowest[nearest]])
            val inside = x - reach in 0 until width && y - reach in 0 until height
            val own = if (inside) from[(y - reach) * width + x - reach] ushr 24 else 0
            out[row + x] = max(own, (covered.coerceIn(0f, 1f) * 255f + 0.5f).toInt()) shl 24
        }
    }
    return out
}

/**
 * [from], [across] pixels wide and [down] high, at half its size: [timesX] by [timesY] of what
 * [read] makes of them, two or one each way, are averaged into one, those beyond the edges clear.
 */
private inline fun halved(from: IntArray, across: Int, down: Int, timesX: Int, timesY: Int, read: (Int) -> Int): Pixels {
    val width = (across + timesX - 1) / timesX
    val height = (down + timesY - 1) / timesY
    val out = IntArray(width * height)
    val shift = timesX * timesY / 2
    val half = (1 shl shift) / 2 * 0x00010001
    for (y in 0 until height) {
        for (x in 0 until width) {
            // Two channels at a time, each with 16 bits of room.
            var ag = half
            var rb = half
            for (dy in 0 until timesY) for (dx in 0 until timesX) {
                if (timesY * y + dy >= down || timesX * x + dx >= across) continue
                val c = read(from[(timesY * y + dy) * across + timesX * x + dx])
                ag += c ushr 8 and 0x00FF00FF
                rb += c and 0x00FF00FF
            }
            out[y * width + x] = (ag ushr shift and 0x00FF00FF shl 8) or (rb ushr shift and 0x00FF00FF)
        }
    }
    return Pixels(out, width, height)
}

/**
 * [from] at [timesX] its width and [timesY] its height, between its pixels as a renderer has it
 * when it draws an image larger than it is.
 */
private fun magnified(from: Pixels, timesX: Int, timesY: Int): Pixels {
    val width = from.width * timesX
    val height = from.height * timesY
    val out = IntArray(width * height)
    for (y in 0 until height) {
        val v = ((y + 0.5f) / timesY - 0.5f).coerceIn(0f, from.height - 1f)
        val y0 = v.toInt() * from.width
        val y1 = min(v.toInt() + 1, from.height - 1) * from.width
        val down = v - v.toInt()
        for (x in 0 until width) {
            val u = ((x + 0.5f) / timesX - 0.5f).coerceIn(0f, from.width - 1f)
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

/**
 * The same for a blur of [across] one way and [down] the other. One of them may be 0: that way
 * the copy stays as sharp as the image is, or as the screen shows it.
 */
private fun grain(width: Int, height: Int, across: Float, down: Float, scaleX: Float, scaleY: Float): Grain {
    fun own(sigma: Float, size: Int, scale: Float): Float {
        val least = min(floor(1f / scale), size.toFloat())
        var grain = 1f
        while (grain < least || sigma / (2f * grain) >= CELLS_A_SIGMA) grain *= 2f
        while (grain > 0.125f && sigma > 0f && sigma / grain < CELLS_A_SIGMA && grain * scale > 1f && grain / 2f >= least) grain /= 2f
        return grain
    }
    var x = own(across, width, scaleX)
    var y = own(down, height, scaleY)
    while (width / x * (height / y) > MOST_CELLS) if (across / x > down / y) x *= 2f else y *= 2f
    return Grain(x, y)
}

/**
 * One way of a blur, in cells. Three averages in a row come as close to a Gaussian as the eye
 * can tell. Each reaches [radius] to both sides and takes [edge] of the next one, which gives any
 * variance exactly ("Theoretical Foundations of Gaussian Convolution by Extended Box Filtering",
 * Gwosdek et al.). Below 0 for a radius nothing is blurred.
 */
internal class Smoothing private constructor(val radius: Int, val edge: Float) {
    /** How far one of the averages reads, and [reach] how far all three do. */
    val step: Int get() = radius + 1
    val reach: Int get() = 3 * step

    companion object {
        /** For a blur by [sigma] of what is worked out with [grain] pixels to a cell and then drawn [scale] times as large. */
        fun of(sigma: Float, grain: Float, scale: Float): Smoothing {
            if (sigma <= 0f) return Smoothing(-1, 0f)
            // Averaging pixels into one and smoothing between those when they are drawn blur too.
            var variance = sigma / grain * (sigma / grain)
            if (grain > 1f) variance -= 1f / 12f
            if (grain * scale > 1.5f) variance -= 1f / 6f
            val each = max(0f, variance) / 3f
            var radius = 0
            while ((radius + 1) * (radius + 2) / 3f <= each) radius++
            return Smoothing(radius, (2 * radius + 1) * (each - radius * (radius + 1) / 3f) / (2f * ((radius + 1) * (radius + 1) - each)))
        }
    }
}

/**
 * Blurs [width] by [height] cells of [channels] numbers each. [fill] puts them into an array of
 * zeros and [read] takes them from one: both are told where the first cell is and how many
 * numbers a row takes. Around them is as much as [across] and [down] reach.
 */
internal inline fun <T> smoothed(
    width: Int, height: Int, channels: Int, across: Smoothing, down: Smoothing,
    fill: (into: FloatArray, start: Int, row: Int) -> Unit, read: (from: FloatArray, start: Int, row: Int) -> T,
): T {
    // Around what is seen as much again as one average reads, so that none has to ask where it ends.
    val padX = across.reach + across.step
    val padY = down.reach + down.step
    val row = (width + 2 * padX) * channels
    val start = padY * row + padX * channels
    return Scratch.use(row * (height + 2 * padY)) { a, b ->
        fill(a, start, row)
        smooth(a, b, start, row, width * channels, height, channels, across, down)
        read(a, start, row)
    }
}

/**
 * Blurs what is in [a], with [b] to put things. Each pass goes one step further than the last:
 * beyond that everything is clear. One row after the other and then a strip of columns after the
 * other, so that all three passes over it find it in the processor's cache.
 */
internal fun smooth(a: FloatArray, b: FloatArray, start: Int, row: Int, width: Int, height: Int, channels: Int, across: Smoothing, down: Smoothing) {
    for (y in 0 until height) {
        val from = start + y * row
        for (pass in 1..3) {
            val more = pass * across.step * channels
            if (pass == 2) average(b, a, from - more, from + width + more, channels, across) else average(a, b, from - more, from + width + more, channels, across)
        }
    }
    val end = width + across.reach * channels
    var strip = -across.reach * channels
    while (strip < end) {
        val next = min(end, strip + STRIP)
        for (pass in 1..3) for (y in -pass * down.step until height + pass * down.step) {
            val from = start + y * row
            if (pass == 2) average(a, b, from + strip, from + next, row, down) else average(b, a, from + strip, from + next, row, down)
        }
        strip = next
    }
}

private fun blurred(from: Pixels, tones: List<LottieEffect.Tone>, across: Smoothing, down: Smoothing, grain: Grain): LottiePicture {
    // What is filled has one colour, as every shadow: its alpha is all there is to blur.
    val flat = tones.any { it.isFill }
    val only = if (flat) toned(0xFF000000.toInt(), tones) else 0
    val channels = if (flat) 1 else 4
    return smoothed(from.width, from.height, channels, across, down, { a, start, row ->
        for (y in 0 until from.height) {
            var at = start + y * row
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
    }) { a, start, row ->
        val width = from.width + 2 * across.reach
        val height = from.height + 2 * down.reach
        val out = IntArray(width * height)
        val share = (only ushr 24) / 255f
        for (y in 0 until height) {
            var at = start + (y - down.reach) * row - across.reach * channels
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
        LottiePicture(imageOfPixels(width, height, out), -across.reach * grain.x, -down.reach * grain.y, width * grain.x, height * grain.y)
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
 * From [start] to [end]: the average of the values as many steps of [step] away as [by] says. One
 * neighbour after the other for the whole run, which a processor does for many values at once; it
 * is the same along the rows and across them.
 */
private fun average(from: FloatArray, to: FloatArray, start: Int, end: Int, step: Int, by: Smoothing) {
    val radius = by.radius
    val edge = by.edge
    if (radius < 0) {
        from.copyInto(to, start, start, end)
        return
    }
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
internal object Scratch {
    private val lock = ThreadLock()
    private var kept: Array<FloatArray>? = null

    inline fun <T> use(size: Int, block: (FloatArray, FloatArray) -> T): T {
        val pair = take(size)
        val result = block(pair[0], pair[1])
        give(pair)
        return result
    }

    fun give(pair: Array<FloatArray>) {
        if (pair[0].size <= KEPT) lock.locked { kept = pair }
    }

    fun take(size: Int): Array<FloatArray> {
        val pair = lock.locked { kept.also { kept = null } }
        if (pair == null || pair[0].size < size) return Array(2) { FloatArray(size) }
        for (array in pair) array.fill(0f, 0, size)
        return pair
    }

    /** Floats of one array, which is enough for some 500 by 500 pixels. */
    private const val KEPT = 1_200_000
}

/** How many pixels of the blurred copy the blur's sigma is at least, where the image has as many. */
internal const val CELLS_A_SIGMA = 1.5f

/**
 * The same instead of a copy of more than [MANY_CELLS] pixels: a hard edge is then off by a
 * twenty-fifth at the worst. With fewer still one sees the pixels.
 */
private const val FEWEST_CELLS_A_SIGMA = 1f
private const val MANY_CELLS = 300_000f

/** How many numbers of a row are blurred downwards at once: some rows of them fit the cache of any processor. */
private const val STRIP = 1024

/** The most pixels an image gives its blurred copy. */
internal const val MOST_CELLS = 1_000_000f
