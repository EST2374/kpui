package dev.kpui.examples.apps.gallery

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The adjustments the editor's sliders change, each from [from] to 1, 0 leaving the picture alone. */
enum class Adjustment(val label: String, val from: Float = -1f) {
    Brightness("Brightness"),

    /** As if the picture had been taken with more or less light: bright parts gain the most. */
    Exposure("Exposure"),
    Contrast("Contrast"),

    /** The bright parts alone, and the dark ones: what a sky or a face against the light needs. */
    Highlights("Highlights"),
    Shadows("Shadows"),
    Saturation("Saturation"),

    /** From blue to yellow, and from green to pink. */
    Warmth("Warmth"),
    Tint("Tint"),

    /** The finest edges, softer below 0; and the larger shapes in the picture. */
    Sharpness("Sharpness"),
    Definition("Definition"),

    /** Darker towards the corners, or lighter; and the grain of a film. */
    Vignette("Vignette"),
    Grain("Grain", from = 0f),
}

/**
 * The looks the editor offers. Each is a colour matrix, four rows of five (red, green, blue,
 * alpha, offset) with offsets in 0..1, so that any of it between nothing and the whole can be
 * had by mixing it with the picture ([PhotoEdit.filterStrength]).
 */
enum class PhotoFilter(val label: String, internal val matrix: FloatArray) {
    Vivid("Vivid", contrast(1.1f) after saturation(1.35f)),
    Warm("Warm", saturation(1.08f) after gains(1.08f, 1f, 0.84f)),
    Cool("Cool", gains(0.88f, 1f, 1.13f)),
    Soft("Soft", contrast(0.82f, lift = 0.04f) after saturation(0.9f)),
    Film("Film", contrast(0.86f, lift = 0.03f) after saturation(0.8f) after gains(1.06f, 1f, 0.88f)),
    Rose("Rose", contrast(0.95f, lift = 0.02f) after gains(1.09f, 0.95f, 1.03f)),
    Forest("Forest", saturation(1.1f) after gains(0.93f, 1.05f, 0.9f)),
    Dusk("Dusk", contrast(1.08f) after gains(1.04f, 0.92f, 1.12f)),
    Sepia("Sepia", gains(1.08f, 0.93f, 0.72f, lift = 0.03f) after saturation(0f)),
    Mono("Mono", saturation(0f)),
    Noir("Noir", contrast(1.4f, lift = -0.03f) after saturation(0f)),
    Silver("Silver", contrast(0.8f, lift = 0.05f) after saturation(0f)),
}

// The share of each colour in how bright a pixel looks.
private const val RED = 0.2126f
private const val GREEN = 0.7152f
private const val BLUE = 0.0722f

/** How bright a pixel of these looks, on their own scale. */
internal fun lightOf(r: Float, g: Float, b: Float): Float = RED * r + GREEN * g + BLUE * b

/** How much brighter the brightness slider makes a pixel at its end. */
internal const val BRIGHTNESS = 0.32f

internal val NO_COLOUR_CHANGE = gains(1f, 1f, 1f)

/** More or less colour around each pixel's own brightness: 0 is grey, 1 leaves it. */
internal fun saturation(s: Float): FloatArray {
    val r = RED * (1f - s)
    val g = GREEN * (1f - s)
    val b = BLUE * (1f - s)
    return floatArrayOf(
        r + s, g, b, 0f, 0f,
        r, g + s, b, 0f, 0f,
        r, g, b + s, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )
}

/** [k] times the distance from the middle grey, and all of it [lift] brighter. */
internal fun contrast(k: Float, lift: Float = 0f): FloatArray = gains(k, k, k, lift = (1f - k) / 2f + lift)

/** Red, green and blue each times its own, and [lift] brighter. */
internal fun gains(red: Float, green: Float, blue: Float, lift: Float = 0f): FloatArray = floatArrayOf(
    red, 0f, 0f, 0f, lift,
    0f, green, 0f, 0f, lift,
    0f, 0f, blue, 0f, lift,
    0f, 0f, 0f, 1f, 0f,
)

/** The matrix that does [first] and then this one. */
internal infix fun FloatArray.after(first: FloatArray): FloatArray {
    val out = FloatArray(20)
    for (row in 0 until 4) {
        for (column in 0 until 5) {
            var sum = if (column == 4) this[row * 5 + 4] else 0f
            for (k in 0 until 4) sum += this[row * 5 + k] * first[k * 5 + column]
            out[row * 5 + column] = sum
        }
    }
    return out
}

/** [share] of [matrix], the rest of it leaving the picture as it is. */
internal fun part(matrix: FloatArray, share: Float): FloatArray =
    FloatArray(20) { NO_COLOUR_CHANGE[it] + (matrix[it] - NO_COLOUR_CHANGE[it]) * share }

/**
 * The colours and the light of an edit, on pixels: what each pixel becomes by itself (single
 * colours, the curves of the light, then the colour matrix), then what looks at its neighbours or at where
 * it is (definition, sharpness, vignette, grain).
 *
 * What depends on a size takes it from the picture's: a copy of 12 million pixels gets the same
 * look as the preview of one and a half.
 */
internal class LightPass(private val edit: PhotoEdit) {
    private fun of(adjustment: Adjustment) = edit.value(adjustment)

    private val matrix = edit.colourMatrix()
    private val hasMatrix = !matrix.contentEquals(NO_COLOUR_CHANGE)
    private val hasCurve = of(Adjustment.Exposure) != 0f || of(Adjustment.Highlights) != 0f || of(Adjustment.Shadows) != 0f
    private val hasMix = edit.colours.isNotEmpty()
    private val looksAround = of(Adjustment.Sharpness) != 0f || of(Adjustment.Definition) != 0f
    private val looksWhere = of(Adjustment.Vignette) != 0f || of(Adjustment.Grain) != 0f

    /** [source] with the light changed; written into it when it may be [reused]. [crop] is what will be kept of it. */
    fun run(source: Pixels, reused: Boolean, crop: CropBox = CropBox()): Pixels {
        if (!edit.hasColour) return source
        val out = if (reused) source else Pixels(source.width, source.height, IntArray(source.argb.size))
        if (hasMatrix || hasCurve || hasMix) eachAlone(source.argb, out.argb) else if (!reused) source.argb.copyInto(out.argb)
        if (looksAround || looksWhere) amongOthers(out, crop)
        return out
    }

    /**
     * How much brighter each brightness gets, 0 to 255. By the brightness and not colour by
     * colour, which would wash the colours out of lifted shadows.
     */
    private fun curve(): FloatArray {
        val exposure = 2f.pow(of(Adjustment.Exposure) * EXPOSURE_STOPS / GAMMA)
        val shadows = of(Adjustment.Shadows).let { if (it > 0f) it * 1.6f else it * 0.9f }
        val highlights = of(Adjustment.Highlights).let { if (it < 0f) it * 2.2f else it * 0.9f }
        return FloatArray(256) { i ->
            val v = maxOf(i, 1) / 255f
            // Both curves rise all the way (or neighbouring tones would change places) and leave
            // the other end of the scale alone.
            var to = v + shadows * v * (1f - v).pow(3)
            to += highlights * (1f - to) * to.pow(3)
            to / v * exposure
        }
    }

    private fun eachAlone(from: IntArray, into: IntArray) {
        val m = matrix
        val offset0 = m[4] * 255f
        val offset1 = m[9] * 255f
        val offset2 = m[14] * 255f
        val gain = if (hasCurve) curve() else null
        // First of all, by the colours the photo has: so a blue sky can be made dark for a
        // filter without colours.
        val mix = if (hasMix) ColourMix(edit.colours) else null
        for (i in from.indices) {
            val c = if (mix != null) mix.of(from[i]) else from[i]
            var r = (c shr 16 and 0xFF).toFloat()
            var g = (c shr 8 and 0xFF).toFloat()
            var b = (c and 0xFF).toFloat()
            if (gain != null) {
                val more = gain[(RED * r + GREEN * g + BLUE * b + 0.5f).toInt().coerceAtMost(255)]
                r *= more
                g *= more
                b *= more
            }
            val nr = clamp(m[0] * r + m[1] * g + m[2] * b + offset0)
            val ng = clamp(m[5] * r + m[6] * g + m[7] * b + offset1)
            val nb = clamp(m[10] * r + m[11] * g + m[12] * b + offset2)
            into[i] = (c and 0xFF000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
        }
    }

    private fun amongOthers(p: Pixels, crop: CropBox) {
        val w = p.width
        val h = p.height
        val argb = p.argb
        val side = maxOf(w * crop.width, h * crop.height)
        val sharp = of(Adjustment.Sharpness).let { if (it > 0f) it * 1.6f else it }
        val definition = of(Adjustment.Definition) * 0.9f
        val light = if (looksAround) brightness(argb) else null
        val near = if (light != null && sharp != 0f) blurred(light, w, h, maxOf(1, (side / FINE).roundToInt())) else null
        val wide = if (light != null && definition != 0f) Coarse(light, w, h, side) else null
        val vignette = of(Adjustment.Vignette) * 0.75f
        val grain = of(Adjustment.Grain) * 24f
        val cell = maxOf(1, (side / FINE).roundToInt())
        val midX = (crop.left + crop.right) / 2f * w
        val midY = (crop.top + crop.bottom) / 2f * h
        // The corner of what is kept: there the vignette is at its strongest.
        val halfW = crop.width * w / 2f
        val halfH = crop.height * h / 2f
        val reach = 1f / (halfW * halfW + halfH * halfH)
        for (y in 0 until h) {
            wide?.row(y)
            val dy = y + 0.5f - midY
            for (x in 0 until w) {
                val at = y * w + x
                val c = argb[at]
                var add = 0f
                if (light != null) {
                    val l = (light[at].toInt() and 0xFF).toFloat()
                    if (near != null) add += (l - (near[at].toInt() and 0xFF)) * sharp
                    // Least in the darkest and the brightest parts, where it would only clip.
                    if (wide != null) add += (l - wide.at(x)) * definition * (1f - abs(l - 127.5f) / 170f)
                }
                if (grain != 0f) add += noise(x / cell, y / cell) * grain
                var times = 1f
                if (vignette != 0f) {
                    val dx = x + 0.5f - midX
                    val out = ((dx * dx + dy * dy) * reach).coerceAtMost(1f)
                    times = 1f - vignette * out * sqrt(out)
                }
                val r = clamp(((c shr 16 and 0xFF) + add) * times)
                val g = clamp(((c shr 8 and 0xFF) + add) * times)
                val b = clamp(((c and 0xFF) + add) * times)
                argb[at] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
            }
        }
    }

    /**
     * The picture's brightness blurred so widely that a few hundred points a side hold it all;
     * read between them, so the points do not show.
     */
    private class Coarse(light: ByteArray, private val w: Int, h: Int, side: Float) {
        private val step = maxOf(1, (side / COARSE).roundToInt())
        private val columns = (w + step - 1) / step
        private val rows = (h + step - 1) / step
        private val points: ByteArray
        private val line = FloatArray(columns)

        init {
            val means = ByteArray(columns * rows)
            for (row in 0 until rows) for (column in 0 until columns) {
                var sum = 0
                var n = 0
                for (y in row * step until minOf(h, (row + 1) * step)) for (x in column * step until minOf(w, (column + 1) * step)) {
                    sum += light[y * w + x].toInt() and 0xFF
                    n++
                }
                means[row * columns + column] = (sum / n).toByte()
            }
            points = blurred(means, columns, rows, maxOf(1, (side / step / 28f).roundToInt()))
        }

        fun row(y: Int) {
            val at = ((y + 0.5f) / step - 0.5f).coerceIn(0f, rows - 1f)
            val upper = at.toInt()
            val lower = minOf(upper + 1, rows - 1)
            val share = at - upper
            for (column in 0 until columns) {
                val a = points[upper * columns + column].toInt() and 0xFF
                val b = points[lower * columns + column].toInt() and 0xFF
                line[column] = a + (b - a) * share
            }
        }

        fun at(x: Int): Float {
            val at = ((x + 0.5f) / step - 0.5f).coerceIn(0f, columns - 1f)
            val left = at.toInt()
            val right = minOf(left + 1, columns - 1)
            return line[left] + (line[right] - line[left]) * (at - left)
        }
    }

    internal companion object {
        /** How many stops of light the exposure's slider gives to either side. */
        private const val EXPOSURE_STOPS = 1.5f
        private const val GAMMA = 2.2f

        /** A hair in the preview: the longest side over this. */
        private const val FINE = 1440f
        private const val COARSE = 360f

        fun clamp(v: Float): Int = if (v <= 0f) 0 else if (v >= 255f) 255 else (v + 0.5f).toInt()

        fun brightness(argb: IntArray): ByteArray = ByteArray(argb.size) { i ->
            val c = argb[i]
            // In 65536ths, as whole numbers.
            (((c shr 16 and 0xFF) * 13933 + (c shr 8 and 0xFF) * 46871 + (c and 0xFF) * 4732) shr 16).toByte()
        }

        /** [from] blurred by [radius]: two boxes in a row, which have no edges of their own as one has. */
        fun blurred(from: ByteArray, w: Int, h: Int, radius: Int): ByteArray {
            var a = from
            var b = ByteArray(from.size)
            val sums = IntArray(w)
            repeat(2) { round ->
                acrossRows(a, b, w, h, radius)
                val into = if (round == 0) ByteArray(from.size) else a
                downColumns(b, into, sums, w, h, radius)
                a = into
            }
            return a
        }

        private fun acrossRows(from: ByteArray, into: ByteArray, w: Int, h: Int, r: Int) {
            for (y in 0 until h) {
                val row = y * w
                var sum = 0
                var n = 0
                for (x in 0 until minOf(r, w)) {
                    sum += from[row + x].toInt() and 0xFF
                    n++
                }
                for (x in 0 until w) {
                    if (x + r < w) {
                        sum += from[row + x + r].toInt() and 0xFF
                        n++
                    }
                    if (x - r - 1 >= 0) {
                        sum -= from[row + x - r - 1].toInt() and 0xFF
                        n--
                    }
                    into[row + x] = ((sum + n / 2) / n).toByte()
                }
            }
        }

        // Row by row with a sum for each column: down one column after the other, almost every
        // pixel would come from slow memory.
        private fun downColumns(from: ByteArray, into: ByteArray, sums: IntArray, w: Int, h: Int, r: Int) {
            sums.fill(0)
            var n = 0
            for (y in 0 until minOf(r, h)) {
                for (x in 0 until w) sums[x] += from[y * w + x].toInt() and 0xFF
                n++
            }
            for (y in 0 until h) {
                if (y + r < h) {
                    val row = (y + r) * w
                    for (x in 0 until w) sums[x] += from[row + x].toInt() and 0xFF
                    n++
                }
                if (y - r - 1 >= 0) {
                    val row = (y - r - 1) * w
                    for (x in 0 until w) sums[x] -= from[row + x].toInt() and 0xFF
                    n--
                }
                for (x in 0 until w) into[y * w + x] = ((sums[x] + n / 2) / n).toByte()
            }
        }

        /** A number from −1 to 1 for each place, always the same there: the grain stands still while a slider moves. */
        fun noise(x: Int, y: Int): Float {
            var n = x * 374761393 + y * 668265263
            n = (n xor (n ushr 13)) * 1274126177
            return ((n xor (n ushr 16)) and 0xFFFF) / 32767.5f - 1f
        }
    }
}

/**
 * What the sliders should be for [p] by its own light, as Samsung's "Light balance" does it: the
 * tones stretched to the whole scale, a picture that lies too dark or too bright moved to the
 * middle, dark parts lifted, and a little more colour. Careful in all of it, as a picture may be
 * dark or flat on purpose. Empty where nothing is to do.
 */
internal fun balancedLight(p: Pixels): Map<Adjustment, Float> {
    val counts = IntArray(256)
    for (b in LightPass.brightness(p.argb)) counts[b.toInt() and 0xFF]++
    val dark = share(counts, 0.01f) / 255f
    val bright = share(counts, 0.99f) / 255f
    // One colour all over has no light to balance.
    if (bright - dark < 0.08f) return emptyMap()
    var mean = 0f
    for (i in counts.indices) mean += i / 255f * (counts[i].toFloat() / p.argb.size)
    val out = LinkedHashMap<Adjustment, Float>()
    fun set(adjustment: Adjustment, value: Float) {
        val rounded = (value * 100).roundToInt() / 100f
        if (rounded != 0f) out[adjustment] = rounded
    }
    val stretch = (0.94f / (bright - dark)).coerceIn(1f, 1.35f)
    // Where the middle of its tones has to go, as the brightness slider moves them.
    set(Adjustment.Brightness, ((0.5f - (bright + dark) / 2f) / BRIGHTNESS * 0.6f).coerceIn(-0.35f, 0.35f))
    set(Adjustment.Contrast, stretch - 1f)
    set(Adjustment.Shadows, ((0.4f - mean) * 1.6f).coerceIn(0f, 0.45f))
    set(Adjustment.Highlights, -((mean - 0.62f) * 1.6f).coerceIn(0f, 0.45f))
    if (out.isNotEmpty()) set(Adjustment.Saturation, 0.08f)
    return out
}

// The brightness that [part] of the pixels are at or below.
private fun share(counts: IntArray, part: Float): Int {
    val wanted = (counts.sumOf { it.toLong() } * part).toLong()
    var seen = 0L
    for (i in counts.indices) {
        seen += counts[i]
        if (seen > wanted) return i
    }
    return 255
}

/** [p] at most [side] pixels long, each pixel the mean of those it stands for. */
internal fun shrunk(p: Pixels, side: Int): Pixels {
    val longest = maxOf(p.width, p.height)
    if (longest <= side) return p
    val w = maxOf(1, (p.width.toLong() * side / longest).toInt())
    val h = maxOf(1, (p.height.toLong() * side / longest).toInt())
    val out = IntArray(w * h)
    for (y in 0 until h) {
        val y0 = (y.toLong() * p.height / h).toInt()
        val y1 = ((y + 1L) * p.height / h).toInt()
        for (x in 0 until w) {
            val x0 = (x.toLong() * p.width / w).toInt()
            val x1 = ((x + 1L) * p.width / w).toInt()
            var a = 0L
            var r = 0L
            var g = 0L
            var b = 0L
            for (sy in y0 until y1) for (sx in x0 until x1) {
                val c = p.argb[sy * p.width + sx]
                a += c ushr 24
                r += c shr 16 and 0xFF
                g += c shr 8 and 0xFF
                b += c and 0xFF
            }
            val n = (y1 - y0) * (x1 - x0)
            out[y * w + x] = ((a / n).toInt() shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
        }
    }
    return Pixels(w, h, out)
}
