package dev.kpui.examples.apps.gallery

import kotlin.math.roundToInt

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

/**
 * Every edit of a photo, applied in this order: turned [quarterTurns] quarters clockwise, then
 * [mirrored] left to right, then cropped to [crop] (in the turned picture), then coloured.
 * Nothing changes the original; [apply] makes new pixels.
 */
data class PhotoEdit(
    val quarterTurns: Int = 0,
    val mirrored: Boolean = false,
    val crop: CropBox = CropBox(),
    val aspect: Aspect = Aspect.Free,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
) {
    /** Whether saving it would give the original picture again. */
    val isNone: Boolean
        get() = quarterTurns % 4 == 0 && !mirrored && crop.isWhole && !hasColour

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
    fun turned(): PhotoEdit = copy(quarterTurns = (quarterTurns + 1) % 4, crop = crop.turnedClockwise(), aspect = aspect.turned)

    /** Mirrored left to right; the crop keeps the same part of the picture. */
    fun flipped(): PhotoEdit = copy(mirrored = !mirrored, crop = crop.mirrored())

    /** The size of a [w] × [h] picture once turned (before cropping). */
    fun turnedSize(w: Int, h: Int): Pair<Int, Int> = if (quarterTurns % 2 == 1) h to w else w to h

    /** [source] with the turn and mirror, the crop when [cropped], and the colours. */
    fun apply(source: Pixels, cropped: Boolean = true): Pixels {
        var out = turn(source, quarterTurns)
        if (mirrored) out = mirror(out)
        if (cropped && !crop.isWhole) out = cut(out, crop)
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

        fun cut(p: Pixels, box: CropBox): Pixels {
            val x0 = (box.left * p.width).roundToInt().coerceIn(0, p.width - 1)
            val y0 = (box.top * p.height).roundToInt().coerceIn(0, p.height - 1)
            val x1 = (box.right * p.width).roundToInt().coerceIn(x0 + 1, p.width)
            val y1 = (box.bottom * p.height).roundToInt().coerceIn(y0 + 1, p.height)
            val w = x1 - x0
            val out = IntArray(w * (y1 - y0))
            for (y in y0 until y1) p.argb.copyInto(out, (y - y0) * w, y * p.width + x0, y * p.width + x1)
            return Pixels(w, y1 - y0, out)
        }
    }
}
