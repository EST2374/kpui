package dev.kpui.gpu

import dev.kpui.Path
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Blurs masks on the CPU, for shadows of glyphs and for paths with a soft edge. What it blurred
 * last is read with [at]; it keeps its arrays for the next one.
 */
internal class MaskBlur {
    // Two pictures of one shape while it is blurred, row after row, values from 0 to 1.
    private var blurA = FloatArray(0)
    private var blurB = FloatArray(0)
    private val boxes = IntArray(3)

    /**
     * Blurs the shape in [source] with a Gaussian of [sigma] pixels for [at], with room of
     * the returned number of pixels on every side, which is as far as the blur reaches.
     */
    fun blurred(source: GlyphBitmap, sigma: Float): Int {
        // A narrow blur is weighed out pixel by pixel. A wide one is three runs of a plain
        // average, which come as close to a Gaussian as makes no difference to the eye and
        // cost the same however wide they are.
        val exact = sigma < EXACT_SIGMA
        val reach = if (exact) {
            ceil(sigma * 3f).toInt()
        } else {
            // Three boxes whose widths give the variance asked for ("Fast Almost-Gaussian
            // Filtering", Kovesi): `lower` wide, or two wider, as many of each as it takes.
            var lower = floor(sqrt(4f * sigma * sigma + 1f)).toInt()
            if (lower % 2 == 0) lower--
            val narrow = ((12f * sigma * sigma - 3f * lower * lower - 12f * lower - 9f) / (-4f * lower - 4f) + 0.5f).toInt().coerceIn(0, 3)
            for (i in 0 until 3) boxes[i] = (if (i < narrow) lower else lower + 2) / 2
            boxes[0] + boxes[1] + boxes[2]
        }
        val width = source.width + 2 * reach
        val height = source.height + 2 * reach
        if (blurA.size < width * height) {
            blurA = FloatArray(width * height)
            blurB = FloatArray(width * height)
        } else {
            blurA.fill(0f, 0, width * height)
        }
        // The shape alone: how much of each pixel is covered, whatever its colours.
        val bytes = if (source.color) 4 else 1
        for (row in 0 until source.height) {
            for (column in 0 until source.width) {
                val value = source.pixels[(row * source.width + column) * bytes + bytes - 1].toInt() and 0xFF
                blurA[(row + reach) * width + column + reach] = value / 255f
            }
        }
        if (exact) {
            val weights = FloatArray(reach + 1)
            var sum = 0f
            for (i in 0..reach) {
                weights[i] = exp(-(i * i) / (2f * sigma * sigma))
                sum += if (i == 0) weights[i] else 2f * weights[i]
            }
            for (i in 0..reach) weights[i] /= sum
            weigh(blurA, blurB, width, height, 1, width, weights)
            weigh(blurB, blurA, height, width, width, 1, weights)
        } else {
            for (box in boxes) {
                average(blurA, blurB, width, height, 1, width, box)
                average(blurB, blurA, height, width, width, 1, box)
            }
        }
        return reach
    }

    /**
     * Along each of [lines] lines of [length] values ([step] from one value to the next,
     * [stride] from one line to the next): the average of the values up to [radius] away.
     */
    private fun average(from: FloatArray, to: FloatArray, length: Int, lines: Int, step: Int, stride: Int, radius: Int) {
        val share = 1f / (2 * radius + 1)
        for (line in 0 until lines) {
            val start = line * stride
            var sum = 0f
            for (i in 0..min(radius, length - 1)) sum += from[start + i * step]
            for (i in 0 until length) {
                to[start + i * step] = sum * share
                val enters = i + radius + 1
                val leaves = i - radius
                if (enters < length) sum += from[start + enters * step]
                if (leaves >= 0) sum -= from[start + leaves * step]
            }
        }
    }

    /** As [average], with the values [weights]`[d]` at a distance of d instead of equal shares. */
    private fun weigh(from: FloatArray, to: FloatArray, length: Int, lines: Int, step: Int, stride: Int, weights: FloatArray) {
        val radius = weights.size - 1
        for (line in 0 until lines) {
            val start = line * stride
            for (i in 0 until length) {
                var sum = from[start + i * step] * weights[0]
                for (d in 1..radius) {
                    if (i - d >= 0) sum += from[start + (i - d) * step] * weights[d]
                    if (i + d < length) sum += from[start + (i + d) * step] * weights[d]
                }
                to[start + i * step] = sum
            }
        }
    }

    /** How much is left at [index] of what [blurred] made, row after row, from 0 to 255. */
    fun at(index: Int): Byte = (blurA[index] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()

    /** Blurs the mask of [path] in [mask], drawn at ([scaleX], [scaleY]), if the path is [blurred][Path.blurred]. */
    fun soften(mask: GlyphBitmap, path: Path, scaleX: Float, scaleY: Float) {
        // One blur for both directions, as Skia has it, also where a path is stretched in one.
        val sigma = path.blur / 2f * sqrt(abs(scaleX * scaleY))
        if (sigma < LEAST_SIGMA) return
        val reach = blurred(mask, sigma)
        mask.left -= reach
        mask.top -= reach
        mask.reset(mask.width + 2 * reach, mask.height + 2 * reach, color = false)
        for (i in 0 until mask.width * mask.height) mask.pixels[i] = at(i)
    }

    private companion object {
        /** The blur, as a Gaussian's sigma in pixels, below which it is weighed out exactly. */
        const val EXACT_SIGMA = 2f

        /** The blur, counted the same way, that changes nothing one could see. */
        const val LEAST_SIGMA = 0.05f
    }
}
