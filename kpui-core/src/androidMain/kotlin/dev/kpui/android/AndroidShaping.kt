package dev.kpui.android

import android.annotation.TargetApi
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.text.PositionedGlyphs
import android.graphics.text.TextRunShaper
import android.os.Build
import android.text.TextPaint
import dev.kpui.FontId
import dev.kpui.FontMetrics
import dev.kpui.FontRun
import dev.kpui.FontSystem
import dev.kpui.FontWeight
import dev.kpui.GlyphRun
import dev.kpui.ShapedTextSystem
import dev.kpui.TextShaper
import dev.kpui.TextSystem
import dev.kpui.clustersFromAdvances
import java.text.Bidi
import java.text.BreakIterator

/**
 * The text system of this device. From Android 12 on text is shaped into glyph runs and laid
 * out by kpui's common code, as on the desktop: [AndroidFonts], [AndroidTextShaper] and
 * [ShapedTextSystem]. Older versions have no way to ask for glyphs and keep `StaticLayout`
 * ([AndroidTextSystem]).
 */
fun androidTextSystem(): TextSystem =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ShapedTextSystem(AndroidFonts, AndroidTextShaper())
    else AndroidTextSystem()

/** The paint flags all text is measured, shaped and drawn with: smooth, and placed between pixels. */
internal const val TEXT_PAINT_FLAGS = Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG

/**
 * Android's fonts. There are two kinds of [FontId] here. One stands for a `Typeface`, which is
 * what a text asks for: a family in a weight and slant, with every font the system would fall
 * back to behind it. The other stands for a `Font`, one file, which is what glyphs come from
 * and what the renderer draws with. The shaper is asked with the first kind and answers in the
 * second; that Android picks fallback fonts itself is why [covers] says yes to everything.
 */
@TargetApi(Build.VERSION_CODES.S)
object AndroidFonts : FontSystem {
    private class Face(val typeface: Typeface?, val font: Font?, val bold: Boolean, val slant: Boolean)

    private data class Request(val family: String?, val weight: Int, val italic: Boolean)

    private data class Drawn(val font: Font, val bold: Boolean, val slant: Boolean)

    private val faces = ArrayList<Face>()
    private val requested = HashMap<Request, FontId>()
    private val drawn = HashMap<Drawn, FontId>()
    private val metrics = HashMap<Long, FontMetrics>()
    private val measuring = TextPaint(TEXT_PAINT_FLAGS)
    private val scratch = Paint.FontMetrics()

    @Synchronized
    override fun font(family: String?, weight: FontWeight, italic: Boolean): FontId =
        requested.getOrPut(Request(family, weight.value, italic)) {
            val base = family?.let { Typeface.create(it, Typeface.NORMAL) } ?: Typeface.DEFAULT
            faces.add(Face(Typeface.create(base, weight.value, italic), null, bold = false, slant = false))
            FontId(faces.size - 1)
        }

    /** The id of [font], one file, drawn with a made-up bold or slant if the system asked for that. */
    @Synchronized
    internal fun font(font: Font, bold: Boolean, slant: Boolean): FontId =
        drawn.getOrPut(Drawn(font, bold, slant)) {
            faces.add(Face(null, font, bold, slant))
            FontId(faces.size - 1)
        }

    /** Sets [paint] up to shape or measure with the font [id] stands for, at [size]. */
    @Synchronized
    internal fun apply(id: FontId, size: Float, paint: Paint): Font? {
        val face = faces[id.value]
        paint.textSize = size
        paint.typeface = face.typeface
        paint.isFakeBoldText = face.bold
        paint.textSkewX = if (face.slant) -0.25f else 0f
        return face.font
    }

    @Synchronized
    override fun metrics(font: FontId, size: Float): FontMetrics =
        metrics.getOrPut((font.value.toLong() shl 32) or (size.toRawBits().toLong() and 0xFFFFFFFFL)) {
            val file = apply(font, size, measuring)
            if (file != null) file.getMetrics(measuring, scratch) else measuring.getFontMetrics(scratch)
            // Android gives the top edge of both lines, from the baseline and downwards. Many
            // fonts, Roboto among them, report an underline without a thickness.
            val thickness = measuring.underlineThickness.takeIf { it > 0f }
                ?: measuring.strikeThruThickness.takeIf { it > 0f }
                ?: (size / 18f)
            FontMetrics(
                ascent = -scratch.ascent,
                descent = scratch.descent,
                leading = scratch.leading,
                underlineOffset = measuring.underlinePosition + thickness / 2f,
                strikeoutOffset = -(measuring.strikeThruPosition + thickness / 2f),
                lineThickness = thickness,
            )
        }

    override fun covers(font: FontId, codePoint: Int): Boolean = true

    override fun fallback(font: FontId, codePoint: Int): FontId? = null
}

/**
 * Shaping through `TextRunShaper`, which is the system's own shaper (Minikin and HarfBuzz) and
 * so gives the glyphs a `TextView` would draw, fallback fonts included.
 */
@TargetApi(Build.VERSION_CODES.S)
class AndroidTextShaper : TextShaper {
    private val paint = TextPaint(TEXT_PAINT_FLAGS)
    private val breaker by lazy(LazyThreadSafetyMode.NONE) { BreakIterator.getLineInstance() }

    override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float): List<GlyphRun> =
        shape(text, start, end, fonts, size, rtl = false)

    override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float, rtl: Boolean): List<GlyphRun> {
        if (end <= start || fonts.isEmpty()) return emptyList()
        val length = end - start
        val chars = CharArray(length)
        text.toCharArray(chars, 0, start, end)
        val runs = ArrayList<GlyphRun>(1)
        // In a paragraph that runs right to left even plain Latin has levels to find: its
        // words are at level 2 and the full stop after them is not.
        if (!rtl && !Bidi.requiresBidi(chars, 0, length)) {
            shapeStretches(text, start, chars, 0, length, 0, fonts, size, runs)
            return runs
        }
        val bidi = Bidi(chars, 0, null, 0, length, if (rtl) Bidi.DIRECTION_RIGHT_TO_LEFT else Bidi.DIRECTION_LEFT_TO_RIGHT)
        for (i in 0 until bidi.runCount) {
            shapeStretches(text, start, chars, bidi.getRunStart(i), bidi.getRunLimit(i), bidi.getRunLevel(i), fonts, size, runs)
        }
        return runs
    }

    /**
     * [shapeRun] for each stretch of [from] up to [to] that starts from one of [fonts]. The
     * system finds stand-ins by itself, so there is one font for all of a text unless its
     * stretches differ in weight, slant or family (a [dev.kpui.StyleRun]).
     */
    private fun shapeStretches(
        text: String,
        start: Int,
        chars: CharArray,
        from: Int,
        to: Int,
        level: Int,
        fonts: List<FontRun>,
        size: Float,
        into: ArrayList<GlyphRun>,
    ) {
        if (fonts.size == 1) {
            AndroidFonts.apply(fonts[0].font, size, paint)
            shapeRun(text, start, chars, from, to, level, size, into)
            return
        }
        var at = from
        for (run in fonts) {
            // Font runs count from the start of the text, the characters here from [start].
            val stretchEnd = minOf(run.end - start, to)
            if (stretchEnd <= at) continue
            AndroidFonts.apply(run.font, size, paint)
            shapeRun(text, start, chars, at, stretchEnd, level, size, into)
            at = stretchEnd
            if (at >= to) break
        }
        if (at < to) shapeRun(text, start, chars, at, to, level, size, into)
    }

    /**
     * Shapes the characters [from] up to [to] of [chars], which all run the way [level] says,
     * and adds a [GlyphRun] for every stretch of them that comes from one font.
     */
    private fun shapeRun(
        text: String,
        start: Int,
        chars: CharArray,
        from: Int,
        to: Int,
        level: Int,
        size: Float,
        into: ArrayList<GlyphRun>,
    ) {
        val count = to - from
        val rtl = level and 1 == 1
        val advances = FloatArray(count)
        val advance = paint.getTextRunAdvances(chars, from, count, 0, chars.size, rtl, advances, 0)
        val shaped = TextRunShaper.shapeTextRun(chars, from, count, 0, chars.size, 0f, 0f, rtl, paint)
        val glyphs = shaped.glyphCount()
        if (glyphs == 0) return
        val xs = FloatArray(glyphs) { shaped.getGlyphX(it) }
        val clusters = clustersFromAdvances(start + from, advances, count, rtl, xs, glyphs)
        // Glyphs come in the order they are drawn in, so clusters must not go backwards in a
        // run that reads left to right, nor forwards in one that reads right to left.
        for (i in 1 until glyphs) {
            val backwards = if (rtl) clusters[i] > clusters[i - 1] else clusters[i] < clusters[i - 1]
            if (backwards) clusters[i] = clusters[i - 1]
        }

        // One GlyphRun per font: a new one starts where the system fell back to another file.
        val pieces = ArrayList<GlyphRun>(1)
        var first = 0
        while (first < glyphs) {
            val id = fontOf(shaped, first)
            var after = first + 1
            // A cluster is not divided, even if its accent comes from another font.
            while (after < glyphs && (fontOf(shaped, after) == id || clusters[after] == clusters[after - 1])) after++
            val left = if (first == 0) 0f else xs[first]
            val right = if (after == glyphs) advance else xs[after]
            val positions = FloatArray(2 * (after - first))
            for (i in first until after) {
                positions[2 * (i - first)] = xs[i] - left
                positions[2 * (i - first) + 1] = shaped.getGlyphY(i)
            }
            // The characters of these glyphs: from the lowest cluster to where the next piece begins.
            val pieceStart: Int
            val pieceEnd: Int
            if (rtl) {
                pieceStart = clusters[after - 1]
                pieceEnd = if (first == 0) start + to else clusters[first - 1]
            } else {
                pieceStart = clusters[first]
                pieceEnd = if (after == glyphs) start + to else clusters[after]
            }
            pieces.add(
                GlyphRun(
                    text, pieceStart, pieceEnd, id, size, level,
                    glyphs = IntArray(after - first) { shaped.getGlyphId(first + it) },
                    positions = positions,
                    clusters = clusters.copyOfRange(first, after),
                    advance = right - left,
                ),
            )
            first = after
        }
        // In the order of the text, which for a right-to-left run is from its last piece back.
        if (rtl) pieces.reverse()
        into.addAll(pieces)
    }

    private fun fontOf(shaped: PositionedGlyphs, index: Int): FontId {
        // Before Android 13 the glyphs do not say whether bold or slant are made up; then
        // nothing is, which shows only for families without a bold or an italic file.
        val known = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        return AndroidFonts.font(
            shaped.getFont(index),
            bold = known && shaped.getFakeBold(index),
            slant = known && shaped.getFakeItalic(index),
        )
    }

    override fun lineBreaks(text: String, start: Int, end: Int): IntArray {
        if (end - start < 2) return NO_BREAKS
        val part = if (start == 0 && end == text.length) text else text.substring(start, end)
        breaker.setText(part)
        var found = IntArray(8)
        var count = 0
        var at = breaker.first()
        while (at != BreakIterator.DONE) {
            if (at > 0 && at < part.length) {
                if (count == found.size) found = found.copyOf(count * 2)
                found[count++] = start + at
            }
            at = breaker.next()
        }
        return found.copyOf(count)
    }

    private companion object {
        val NO_BREAKS = IntArray(0)
    }
}
