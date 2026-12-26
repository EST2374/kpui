package dev.kpui.examples.apps.gallery

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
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

/** How far the editor straightens a photo to either side, in degrees: more is a quarter turn's business. */
const val MAX_TILT = 30f

/**
 * Every edit of a photo, applied in this order: what was [removed] from it filled in, turned [quarterTurns] quarters clockwise, then
 * [mirrored] left to right, then straightened by [tilt] degrees clockwise, then cropped to [crop]
 * (in the turned picture), then its single [colours] and its [light] changed, and last its [filter] laid over
 * it, as strong as [filterStrength] says (0 to 1). Over that come the [strokes] and then the
 * [labels], whose colours no filter changes. Straightening keeps the picture's size and enlarges it
 * until no empty corner is left. Nothing changes the original; [apply] makes new pixels.
 */
data class PhotoEdit(
    val quarterTurns: Int = 0,
    val mirrored: Boolean = false,
    val crop: CropBox = CropBox(),
    val aspect: Aspect = Aspect.Free,
    /** The sliders that are not at 0. */
    val light: Map<Adjustment, Float> = emptyMap(),
    val filter: PhotoFilter? = null,
    val filterStrength: Float = 1f,
    val tilt: Float = 0f,
    val strokes: List<Stroke> = emptyList(),
    val labels: List<Label> = emptyList(),
    /** The colours that are changed by themselves. */
    val colours: Map<PhotoColour, ColourShift> = emptyMap(),
    /** What was taken out, each found in the photo without the ones before it. */
    val removed: List<Removal> = emptyList(),
    /** Of a video, which part is kept, how fast it plays, and whether it has its sound. */
    val clip: Clip = Clip(),
) {
    /** Whether saving it would give the original picture again. */
    val isNone: Boolean
        get() = quarterTurns % 4 == 0 && !mirrored && tilt == 0f && crop.isWhole && !hasColour && !hasMarks && removed.isEmpty() && clip.isNone

    /** Whether the light or the colours change. */
    val hasColour: Boolean get() = light.isNotEmpty() || colours.isNotEmpty() || (filter != null && filterStrength > 0f)

    /** Whether something is drawn or written on it. */
    val hasMarks: Boolean get() = strokes.isNotEmpty() || labels.any { it.text.isNotBlank() }

    /** The value of [adjustment]. */
    fun value(adjustment: Adjustment): Float = light[adjustment] ?: 0f

    /** This edit with [adjustment] at [value]. */
    fun with(adjustment: Adjustment, value: Float): PhotoEdit {
        val v = value.coerceIn(adjustment.from, 1f)
        // One at 0 is left out, so that moving a slider there and back is no change.
        return copy(light = if (v == 0f) light - adjustment else light + (adjustment to v))
    }

    /** What is done to [colour] by itself. */
    fun shift(colour: PhotoColour): ColourShift = colours[colour] ?: ColourShift()

    /** This edit with [shift] done to [colour]. */
    fun with(colour: PhotoColour, shift: ColourShift): PhotoEdit =
        copy(colours = if (shift.isNone) colours - colour else colours + (colour to shift))

    /** Whether [colour] is the only one left, the others being grey. */
    fun keepsOnly(colour: PhotoColour): Boolean =
        PhotoColour.entries.all { (shift(it).saturation == -1f) == (it != colour) }

    /** This edit with [colour] the only one left, or with the others as they were in the photo. */
    fun keepingOnly(colour: PhotoColour, on: Boolean): PhotoEdit = PhotoColour.entries.fold(this) { edit, other ->
        when {
            other != colour -> edit.with(other, edit.shift(other).copy(saturation = if (on) -1f else 0f))
            edit.shift(other).saturation == -1f -> edit.with(other, edit.shift(other).copy(saturation = 0f))
            else -> edit
        }
    }

    /** Only its turn, its lean and its crop: the picture as it was, in the shape it has now. */
    fun shapeOnly(): PhotoEdit = withoutMarks().copy(removed = emptyList(), light = emptyMap(), colours = emptyMap(), filter = null, filterStrength = 1f)

    /** This edit without what is drawn and written on it. */
    fun withoutMarks(): PhotoEdit = if (strokes.isEmpty() && labels.isEmpty()) this else copy(strokes = emptyList(), labels = emptyList())

    /** Turned a quarter clockwise more; the crop and its aspect turn with the picture. */
    fun turned(): PhotoEdit {
        // The mirror comes after the turns, so what is seen in it turns the other way.
        val turns = if (mirrored) quarterTurns + 3 else quarterTurns + 1
        return copy(quarterTurns = turns % 4, crop = crop.turnedClockwise(), aspect = aspect.turned,
            strokes = strokes.map(Stroke::turnedClockwise), labels = labels.map(Label::turnedClockwise))
    }

    /** Mirrored left to right; the crop keeps the same part of the picture, which leans the other way now. */
    fun flipped(): PhotoEdit = copy(
        mirrored = !mirrored,
        crop = crop.mirrored(),
        tilt = if (tilt == 0f) 0f else -tilt,
        strokes = strokes.map(Stroke::mirrored),
        labels = labels.map(Label::mirrored),
    )

    /** Straightened by [degrees] clockwise, up to [MAX_TILT] to either side. */
    fun tilted(degrees: Float): PhotoEdit = copy(tilt = degrees.coerceIn(-MAX_TILT, MAX_TILT))

    /** [stroke] on the turned picture where it is on the photo as it lies in its file. */
    internal fun onFile(stroke: Stroke): Stroke {
        var out = if (mirrored) stroke.mirrored() else stroke
        repeat((4 - quarterTurns % 4) % 4) { out = out.turnedClockwise() }
        return out
    }

    /** [source] without what was [removed]; written into it when it may be. */
    internal fun cleared(source: Pixels, mayChangeSource: Boolean = false): Pixels {
        if (removed.isEmpty()) return source
        val out = if (mayChangeSource) source else Pixels(source.width, source.height, source.argb.copyOf())
        for (removal in removed) removal.applyTo(out)
        return out
    }

    /** The size of a [w] × [h] picture once turned (before cropping). */
    fun turnedSize(w: Int, h: Int): Pair<Int, Int> = if (quarterTurns % 2 == 1) h to w else w to h

    /**
     * [source] with the turn and mirror, the crop when [cropped], the colours and what is drawn
     * on it; labels only where [written] has their pictures, since words need a platform's fonts
     * ([MediaSource.write]). With [mayChangeSource] the edits may be written into [source], which
     * saves a large picture's memory.
     */
    fun apply(
        source: Pixels,
        cropped: Boolean = true,
        mayChangeSource: Boolean = false,
        written: Map<LabelLook, Pixels> = emptyMap(),
    ): Pixels {
        var out = turn(cleared(source, mayChangeSource), quarterTurns)
        if (mirrored) out = mirror(out)
        val kept = if (cropped) crop else CropBox()
        if (tilt != 0f) out = straighten(out, tilt, kept) else if (!kept.isWhole) out = cut(out, kept)
        out = LightPass(this).run(out, reused = mayChangeSource || out !== source, crop = if (cropped) CropBox() else crop)
        val (w, h) = turnedSize(source.width, source.height)
        return marked(out, w, h, cropped, mayChangeIt = mayChangeSource || out !== source, written)
    }

    /**
     * [plain], this edit's picture without its marks, with them: [w] × [h] is the turned
     * picture's size before cropping. A new picture unless [mayChangeIt].
     */
    internal fun marked(plain: Pixels, w: Int, h: Int, cropped: Boolean, mayChangeIt: Boolean, written: Map<LabelLook, Pixels>): Pixels {
        if (strokes.isEmpty() && labels.none { it.look in written }) return plain
        val out = if (mayChangeIt) plain else Pixels(plain.width, plain.height, plain.argb.copyOf())
        val kept = if (cropped) crop else CropBox()
        val painter = MarkPainter(out, kept.x0(w), kept.y0(h), w, h, tilt)
        for (stroke in strokes) painter.stroke(stroke)
        for (label in labels) written[label.look]?.let { painter.label(label, it) }
        return out
    }

    /**
     * The labels' words as pictures for [marked], as sharp as they are in a turned picture of
     * [w] × [h] pixels: [write] makes one of a look, its lines so many pixels high
     * ([MediaSource.write]).
     */
    internal fun written(w: Int, h: Int, write: (LabelLook, Int) -> Pixels?): Map<LabelLook, Pixels> {
        val scale = Leaning(w.toFloat(), h.toFloat(), tilt).scale
        val out = HashMap<LabelLook, Pixels>()
        // Labels that look the same share a picture: the largest of them says how sharp it is.
        for (label in labels.sortedByDescending { it.size }) {
            if (label.text.isBlank() || label.look in out) continue
            val line = (label.size * max(w, h) * scale).roundToInt().coerceIn(8, SHARPEST_LINE)
            write(label.look, line)?.let { out[label.look] = it }
        }
        return out
    }

    /**
     * The colour matrix of the sliders that need no more than one, and of the filter: four rows
     * of five (red, green, blue, alpha, offset), offsets in 0..1. Warmth and tint come first,
     * then saturation around the pixel's luminance, brightness as an offset, contrast around the
     * middle grey, and the filter over all of it.
     */
    fun colourMatrix(): FloatArray {
        var m = NO_COLOUR_CHANGE
        val warmth = value(Adjustment.Warmth)
        val tint = value(Adjustment.Tint)
        if (warmth != 0f || tint != 0f) {
            m = gains(1f + 0.16f * warmth + 0.05f * tint, 1f + 0.02f * warmth - 0.12f * tint, 1f - 0.24f * warmth + 0.05f * tint)
        }
        val s = value(Adjustment.Saturation)
        if (s != 0f) m = saturation(1f + s) after m
        val brightness = value(Adjustment.Brightness)
        if (brightness != 0f) m = gains(1f, 1f, 1f, lift = brightness * BRIGHTNESS) after m
        val c = value(Adjustment.Contrast)
        // Half as far down as up: all the way down there would be no picture left.
        if (c != 0f) m = contrast(if (c > 0f) 1f + c else 1f + c / 2f) after m
        if (filter != null && filterStrength > 0f) m = part(filter.matrix, filterStrength) after m
        return m
    }

    private companion object {
        /** How high a line of a label is drawn at most. */
        const val SHARPEST_LINE = 480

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
