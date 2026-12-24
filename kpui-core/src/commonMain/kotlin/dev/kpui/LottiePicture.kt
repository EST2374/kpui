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

    // What effects made of it, the one used last at the end. An effect that stands still is worked
    // out once; one that moves makes a copy in every frame.
    private val copies = LinkedHashMap<Look, LottiePicture>()

    /**
     * The image as [tones] change its colours and blurred by [sigma] of its own pixels, each of
     * which is [scale] pixels of the screen. `null` if its colours cannot be read back, or if
     * [pay] refuses what a copy costs, a number that grows with its size.
     */
    fun changed(tones: List<LottieEffect.Tone>, sigma: Float, scale: Float, pay: (Int) -> Boolean): LottiePicture? {
        val image = image ?: return null
        // Rounded, or a picture that is moved would be worked out again for the last bit of a float.
        val soft = (sigma * 32f + 0.5f).toInt() / 32f
        val grain = grain(image.width, image.height, soft, scale)
        val look = Look(tones, soft, grain)
        copies.remove(look)?.let {
            copies[look] = it
            return it
        }
        val colors = pixels ?: return null
        val cells = if (soft <= 0f) 0f else image.width / grain * (image.height / grain)
        if (!pay(((image.width.toFloat() * image.height + 8f * cells) / 1000f).toInt())) return null
        val copy = if (soft <= 0f) recolored(colors, image.width, image.height, tones) else blurred(colors, image.width, image.height, tones, soft, grain, scale)
        copies[look] = copy
        while (copies.size > KEPT) copies.remove(copies.keys.first())
        return copy
    }

    private data class Look(val tones: List<LottieEffect.Tone>, val sigma: Float, val grain: Float)

    private companion object {
        const val KEPT = 8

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

private fun recolored(pixels: IntArray, width: Int, height: Int, tones: List<LottieEffect.Tone>): LottiePicture {
    val out = IntArray(width * height) { i ->
        val c = if (pixels[i] ushr 24 == 0) 0 else toned(pixels[i], tones)
        val a = c ushr 24
        (a shl 24) or (((c shr 16 and 0xFF) * a + 127) / 255 shl 16) or (((c shr 8 and 0xFF) * a + 127) / 255 shl 8) or ((c and 0xFF) * a + 127) / 255
    }
    return LottiePicture(imageOfPixels(width, height, out), 0f, 0f, width.toFloat(), height.toFloat())
}

/**
 * How many pixels of an image go into one of its blurred copy. A blur leaves nothing fine, so the
 * copy can be small and is drawn larger: its cost is then the same however wide the blur is. An
 * image drawn larger than it is with little blur needs a copy finer than itself, below 1, or
 * drawing it would smooth the edge more than the blur does.
 */
private fun grain(width: Int, height: Int, sigma: Float, scale: Float): Float {
    if (sigma <= 0f) return 1f
    val fine = if (sigma < CELLS_A_SIGMA) 1f / ceil(min(scale, CELLS_A_SIGMA / sigma)).coerceIn(1f, 8f) else floor(sigma / CELLS_A_SIGMA)
    // Nor finer than the screen shows it.
    val least = max(sqrt(width.toFloat() * height / MOST_CELLS), min(floor(1f / scale), max(width, height).toFloat()))
    return if (least <= fine) fine else if (least <= 1f) 1f / floor(1f / least) else ceil(least)
}

private fun blurred(
    pixels: IntArray, width: Int, height: Int, tones: List<LottieEffect.Tone>, sigma: Float, grain: Float, scale: Float,
): LottiePicture {
    val columns = ceil(width / grain - 0.001f).toInt()
    val rows = ceil(height / grain - 0.001f).toInt()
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
    val reach = 3 * (radius + 1)
    val across = columns + 2 * reach
    val down = rows + 2 * reach

    // Alpha and the premultiplied colours, one after the other.
    val planes = Array(4) { FloatArray(across * down) }
    var flat = true
    var only = 0
    fun put(at: Int, argb: Int, share: Float) {
        val a = (argb ushr 24) * (share / 255f)
        if (a == 0f) return
        val rgb = argb and 0xFFFFFF
        if (only == 0) only = rgb or (0xFF shl 24) else if (rgb != only and 0xFFFFFF) flat = false
        planes[0][at] += a
        planes[1][at] += a * (rgb shr 16)
        planes[2][at] += a * (rgb shr 8 and 0xFF)
        planes[3][at] += a * (rgb and 0xFF)
    }
    if (grain >= 1f) {
        val cell = grain.toInt()
        val share = 1f / (cell * cell)
        for (y in 0 until height) {
            val row = (y / cell + reach) * across + reach
            for (x in 0 until width) {
                val argb = pixels[y * width + x]
                if (argb ushr 24 != 0) put(row + x / cell, toned(argb, tones), share)
            }
        }
    } else {
        // Between the pixels as a renderer has it when it draws an image larger than it is.
        val colors = if (tones.isEmpty()) pixels else IntArray(pixels.size) { if (pixels[it] ushr 24 == 0) 0 else toned(pixels[it], tones) }
        for (y in 0 until rows) {
            val v = ((y + 0.5f) * grain - 0.5f).coerceIn(0f, height - 1f)
            val y0 = v.toInt()
            val y1 = min(y0 + 1, height - 1)
            for (x in 0 until columns) {
                val u = ((x + 0.5f) * grain - 0.5f).coerceIn(0f, width - 1f)
                val x0 = u.toInt()
                val x1 = min(x0 + 1, width - 1)
                val at = (y + reach) * across + x + reach
                put(at, colors[y0 * width + x0], (1f - (u - x0)) * (1f - (v - y0)))
                put(at, colors[y0 * width + x1], (u - x0) * (1f - (v - y0)))
                put(at, colors[y1 * width + x0], (1f - (u - x0)) * (v - y0))
                put(at, colors[y1 * width + x1], (u - x0) * (v - y0))
            }
        }
    }

    // A shadow has one colour: its alpha is all there is to blur.
    val spare = FloatArray(across * down)
    val sums = FloatArray(across)
    for (p in 0 until if (flat) 1 else 4) {
        for (pass in 0 until 3) {
            averageAcross(planes[p], spare, across, down, radius, edge)
            averageDown(spare, planes[p], across, down, radius, edge, sums)
        }
    }
    fun byte(value: Float) = (value + 0.5f).toInt().coerceIn(0, 255)
    val out = IntArray(across * down) { i ->
        val a = planes[0][i]
        val alpha = byte(a * 255f)
        fun part(p: Int) = min(alpha, byte(if (flat) a * (only shr (24 - 8 * p) and 0xFF) else planes[p][i]))
        (alpha shl 24) or (part(1) shl 16) or (part(2) shl 8) or part(3)
    }
    return LottiePicture(imageOfPixels(across, down, out), -reach * grain, -reach * grain, across * grain, down * grain)
}

/** In each row of [from]: the average of the values up to [radius] away and [edge] of the next ones. */
private fun averageAcross(from: FloatArray, to: FloatArray, across: Int, down: Int, radius: Int, edge: Float) {
    val share = 1f / (2 * radius + 1 + 2f * edge)
    for (y in 0 until down) {
        val start = y * across
        var sum = 0f
        for (x in 0..min(radius, across - 1)) sum += from[start + x]
        for (x in 0 until across) {
            val next = if (x + radius + 1 < across) from[start + x + radius + 1] else 0f
            val before = if (x - radius - 1 >= 0) from[start + x - radius - 1] else 0f
            to[start + x] = (sum + edge * (next + before)) * share
            sum += next
            if (x - radius >= 0) sum -= from[start + x - radius]
        }
    }
}

/** [averageAcross] for the columns, all of them at once, since memory is read fast along the rows only. */
private fun averageDown(from: FloatArray, to: FloatArray, across: Int, down: Int, radius: Int, edge: Float, sums: FloatArray) {
    val share = 1f / (2 * radius + 1 + 2f * edge)
    sums.fill(0f)
    for (y in 0..min(radius, down - 1)) for (x in 0 until across) sums[x] += from[y * across + x]
    for (y in 0 until down) {
        val row = y * across
        // The reach around the image is clear, so the first and the last row stand in for what is beyond them.
        val next = min(y + radius + 1, down - 1) * across
        val before = max(y - radius - 1, 0) * across
        val leaves = max(y - radius, 0) * across
        for (x in 0 until across) {
            to[row + x] = (sums[x] + edge * (from[next + x] + from[before + x])) * share
            sums[x] += from[next + x] - from[leaves + x]
        }
    }
}

/** How many pixels of the blurred copy the blur's sigma is at least, where the image has as many. */
private const val CELLS_A_SIGMA = 2f

/** The most pixels an image gives its blurred copy. */
private const val MOST_CELLS = 1_000_000f
