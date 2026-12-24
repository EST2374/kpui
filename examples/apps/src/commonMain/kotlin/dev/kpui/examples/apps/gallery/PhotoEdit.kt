package dev.kpui.examples.apps.gallery

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A picture as ARGB pixels, row by row: what the editor turns, crops and colours. kpui has no
 * transforms or colour filters for an image element (FEEDBACK.md), so the edits run on pixels,
 * in common code, the same on every platform and in the tests.
 */
class Pixels(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(argb.size == width * height) { "$width × $height needs ${width * height} pixels, not ${argb.size}" }
    }

    /** The pixel at ([x], [y]). */
    operator fun get(x: Int, y: Int): Int = argb[y * width + x]
}

/** The shapes the crop can keep, as Samsung's editor offers them: free, the photo's own, fixed. */
enum class Aspect(val label: String, val ratio: Float) {
    Free("Free", 0f),
    Original("Original", -1f),
    Square("1:1", 1f),
    ThreeFour("3:4", 3f / 4f),
    FourThree("4:3", 4f / 3f),
    NineSixteen("9:16", 9f / 16f),
    SixteenNine("16:9", 16f / 9f);

    /** The aspect the same box has after a quarter turn: 3:4 becomes 4:3. */
    val turned: Aspect
        get() = when (this) {
            ThreeFour -> FourThree
            FourThree -> ThreeFour
            NineSixteen -> SixteenNine
            SixteenNine -> NineSixteen
            else -> this
        }
}

/**
 * What is kept of the turned picture, in fractions of its width and height: the whole picture
 * is `CropBox()`.
 */
data class CropBox(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val isWhole: Boolean get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f

    /** The same part of the picture after it turned a quarter clockwise. */
    fun turnedClockwise(): CropBox = CropBox(1f - bottom, left, 1f - top, right)

    /** The same part of the picture after it was mirrored left to right. */
    fun mirrored(): CropBox = CropBox(1f - right, top, 1f - left, bottom)

    companion object {
        /** The largest box of [ratio] (width / height in pixels) in the middle of a [w] × [h] picture. */
        fun centred(ratio: Float, w: Int, h: Int): CropBox {
            if (ratio <= 0f || w <= 0 || h <= 0) return CropBox()
            val picture = w.toFloat() / h
            return if (ratio > picture) {
                val fh = picture / ratio
                CropBox(0f, (1f - fh) / 2f, 1f, (1f + fh) / 2f)
            } else {
                val fw = ratio / picture
                CropBox((1f - fw) / 2f, 0f, (1f + fw) / 2f, 1f)
            }
        }
    }
}

/** The adjustments the editor's sliders change, each from −1 to 1, 0 leaving the picture alone. */
enum class Adjustment(val label: String) { Brightness("Brightness"), Contrast("Contrast"), Saturation("Saturation") }

/** How far the editor straightens a photo to either side, in degrees: more is a quarter turn's business. */
const val MAX_TILT = 30f

/**
 * Every edit of a photo, applied in this order: turned [quarterTurns] quarters clockwise, then
 * [mirrored] left to right, then straightened by [tilt] degrees clockwise, then cropped to [crop]
 * (in the turned picture), then coloured. Straightening keeps the picture's size and enlarges it
 * until no empty corner is left. Nothing changes the original; [apply] makes new pixels.
 */
data class PhotoEdit(
    val quarterTurns: Int = 0,
    val mirrored: Boolean = false,
    val crop: CropBox = CropBox(),
    val aspect: Aspect = Aspect.Free,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val tilt: Float = 0f,
) {
    /** Whether saving it would give the original picture again. */
    val isNone: Boolean
        get() = quarterTurns % 4 == 0 && !mirrored && tilt == 0f && crop.isWhole && !hasColour

    /** Whether one of the sliders moved. */
    val hasColour: Boolean get() = brightness != 0f || contrast != 0f || saturation != 0f

    /** The value of [adjustment]. */
    fun value(adjustment: Adjustment): Float = when (adjustment) {
        Adjustment.Brightness -> brightness
        Adjustment.Contrast -> contrast
        Adjustment.Saturation -> saturation
    }

    /** This edit with [adjustment] at [value]. */
    fun with(adjustment: Adjustment, value: Float): PhotoEdit {
        val v = value.coerceIn(-1f, 1f)
        return when (adjustment) {
            Adjustment.Brightness -> copy(brightness = v)
            Adjustment.Contrast -> copy(contrast = v)
            Adjustment.Saturation -> copy(saturation = v)
        }
    }

    /** Turned a quarter clockwise more; the crop and its aspect turn with the picture. */
    fun turned(): PhotoEdit {
        // The mirror comes after the turns, so what is seen in it turns the other way.
        val turns = if (mirrored) quarterTurns + 3 else quarterTurns + 1
        return copy(quarterTurns = turns % 4, crop = crop.turnedClockwise(), aspect = aspect.turned)
    }

    /** Mirrored left to right; the crop keeps the same part of the picture, which leans the other way now. */
    fun flipped(): PhotoEdit = copy(mirrored = !mirrored, crop = crop.mirrored(), tilt = if (tilt == 0f) 0f else -tilt)

    /** Straightened by [degrees] clockwise, up to [MAX_TILT] to either side. */
    fun tilted(degrees: Float): PhotoEdit = copy(tilt = degrees.coerceIn(-MAX_TILT, MAX_TILT))

    /** The size of a [w] × [h] picture once turned (before cropping). */
    fun turnedSize(w: Int, h: Int): Pair<Int, Int> = if (quarterTurns % 2 == 1) h to w else w to h

    /** [source] with the turn and mirror, the crop when [cropped], and the colours. */
    fun apply(source: Pixels, cropped: Boolean = true): Pixels {
        var out = turn(source, quarterTurns)
        if (mirrored) out = mirror(out)
        val kept = if (cropped) crop else CropBox()
        if (tilt != 0f) out = straighten(out, tilt, kept) else if (!kept.isWhole) out = cut(out, kept)
        if (hasColour) out = colour(out)
        return out
    }

    /**
     * The colour matrix of the sliders, four rows of five (red, green, blue, alpha, offset),
     * offsets in 0..1: saturation around the pixel's luminance, then brightness as an offset, then
     * contrast around the middle grey. Platforms that colour themselves can use it too.
     */
    fun colourMatrix(): FloatArray {
        val s = 1f + saturation
        val lr = 0.2126f * (1f - s)
        val lg = 0.7152f * (1f - s)
        val lb = 0.0722f * (1f - s)
        val k = 1f + contrast
        val offset = k * brightness * 0.4f + (1f - k) / 2f
        return floatArrayOf(
            k * (lr + s), k * lg, k * lb, 0f, offset,
            k * lr, k * (lg + s), k * lb, 0f, offset,
            k * lr, k * lg, k * (lb + s), 0f, offset,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    private fun colour(p: Pixels): Pixels {
        val m = colourMatrix()
        val out = IntArray(p.argb.size)
        val offset = m[4] * 255f
        for (i in out.indices) {
            val c = p.argb[i]
            val r = (c shr 16 and 0xFF).toFloat()
            val g = (c shr 8 and 0xFF).toFloat()
            val b = (c and 0xFF).toFloat()
            val nr = clamp(m[0] * r + m[1] * g + m[2] * b + offset)
            val ng = clamp(m[5] * r + m[6] * g + m[7] * b + offset)
            val nb = clamp(m[10] * r + m[11] * g + m[12] * b + offset)
            out[i] = (c and 0xFF000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
        }
        return Pixels(p.width, p.height, out)
    }

    private fun clamp(v: Float): Int = if (v <= 0f) 0 else if (v >= 255f) 255 else (v + 0.5f).toInt()

    private companion object {
        fun turn(p: Pixels, quarters: Int): Pixels {
            val q = ((quarters % 4) + 4) % 4
            if (q == 0) return p
            val w = p.width
            val h = p.height
            val src = p.argb
            return when (q) {
                1 -> {
                    // Clockwise: the bottom row becomes the left column.
                    val out = IntArray(src.size)
                    for (y in 0 until h) for (x in 0 until w) out[x * h + (h - 1 - y)] = src[y * w + x]
                    Pixels(h, w, out)
                }
                2 -> {
                    val out = IntArray(src.size)
                    for (i in src.indices) out[src.size - 1 - i] = src[i]
                    Pixels(w, h, out)
                }
                else -> {
                    val out = IntArray(src.size)
                    for (y in 0 until h) for (x in 0 until w) out[(w - 1 - x) * h + y] = src[y * w + x]
                    Pixels(h, w, out)
                }
            }
        }

        fun mirror(p: Pixels): Pixels {
            val out = IntArray(p.argb.size)
            val w = p.width
            for (y in 0 until p.height) {
                val row = y * w
                for (x in 0 until w) out[row + w - 1 - x] = p.argb[row + x]
            }
            return Pixels(w, p.height, out)
        }

        // The part [box] of [p] once it is turned by [degrees] clockwise around its middle and
        // enlarged to fill its old size. Only that part is made: a whole picture more would not
        // always fit in a phone's memory.
        fun straighten(p: Pixels, degrees: Float, box: CropBox): Pixels {
            val w = p.width
            val h = p.height
            val x0 = box.x0(w)
            val y0 = box.y0(h)
            val outW = box.x1(w) - x0
            val outH = box.y1(h) - y0
            val radians = degrees * PI / 180
            val c = cos(radians)
            val s = sin(radians)
            // How much larger it must be for its turned sides to reach the old corners.
            val scale = maxOf((w * c + h * abs(s)) / w, (w * abs(s) + h * c) / h)
            val stepX = (c / scale).toFloat()
            val stepY = (s / scale).toFloat()
            val src = p.argb
            val out = IntArray(outW * outH)
            for (y in 0 until outH) {
                // Back from where a pixel's middle is to where it was: turned the other way, smaller.
                val dx = x0 + 0.5f - w / 2f
                val dy = y0 + y + 0.5f - h / 2f
                var fromX = stepX * dx + stepY * dy + w / 2f - 0.5f
                var fromY = -stepY * dx + stepX * dy + h / 2f - 0.5f
                for (x in 0 until outW) {
                    val sx = fromX.coerceIn(0f, w - 1f)
                    val sy = fromY.coerceIn(0f, h - 1f)
                    val left = sx.toInt()
                    val top = sy.toInt()
                    val right = if (left < w - 1) 1 else 0
                    val below = if (top < h - 1) w else 0
                    val at = top * w + left
                    // The two shares in 256ths.
                    val fx = ((sx - left) * 256f).toInt()
                    val fy = ((sy - top) * 256f).toInt()
                    out[y * outW + x] = mix(mix(src[at], src[at + right], fx), mix(src[at + below], src[at + below + right], fx), fy)
                    fromX += stepX
                    fromY -= stepY
                }
            }
            return Pixels(outW, outH, out)
        }

        // [a] with [share] 256ths of [b], two channels at a time.
        private fun mix(a: Int, b: Int, share: Int): Int {
            val rest = 256 - share
            val redBlue = ((a and 0xFF00FF) * rest + (b and 0xFF00FF) * share + 0x800080) ushr 8 and 0xFF00FF
            val alphaGreen = ((a ushr 8 and 0xFF00FF) * rest + (b ushr 8 and 0xFF00FF) * share + 0x800080) and 0xFF00FF00.toInt()
            return redBlue or alphaGreen
        }

        private fun CropBox.x0(w: Int) = (left * w).roundToInt().coerceIn(0, w - 1)
        private fun CropBox.y0(h: Int) = (top * h).roundToInt().coerceIn(0, h - 1)
        private fun CropBox.x1(w: Int) = (right * w).roundToInt().coerceIn(x0(w) + 1, w)
        private fun CropBox.y1(h: Int) = (bottom * h).roundToInt().coerceIn(y0(h) + 1, h)

        fun cut(p: Pixels, box: CropBox): Pixels {
            val x0 = box.x0(p.width)
            val y0 = box.y0(p.height)
            val x1 = box.x1(p.width)
            val y1 = box.y1(p.height)
            val w = x1 - x0
            val out = IntArray(w * (y1 - y0))
            for (y in y0 until y1) p.argb.copyInto(out, (y - y0) * w, y * p.width + x0, y * p.width + x1)
            return Pixels(w, y1 - y0, out)
        }
    }
}
