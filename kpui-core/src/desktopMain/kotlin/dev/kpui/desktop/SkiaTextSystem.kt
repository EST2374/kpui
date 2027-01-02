package dev.kpui.desktop

import dev.kpui.FontId
import dev.kpui.FontMetrics
import dev.kpui.FontRun
import dev.kpui.FontSystem
import dev.kpui.FontWeight
import dev.kpui.GlyphRun
import dev.kpui.ShapedTextSystem
import dev.kpui.TextShaper
import dev.kpui.TextSystem
import org.jetbrains.skia.BreakIterator
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontEdging
import org.jetbrains.skia.FontHinting
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontStyleSet
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.ManagedString
import org.jetbrains.skia.Point
import org.jetbrains.skia.TextBlob
import org.jetbrains.skia.TextBlobBuilder
import org.jetbrains.skia.Typeface
import org.jetbrains.skia.shaper.HbIcuScriptRunIterator
import org.jetbrains.skia.shaper.IcuBidiRunIterator
import org.jetbrains.skia.shaper.RunHandler
import org.jetbrains.skia.shaper.RunInfo
import org.jetbrains.skia.shaper.Shaper
import org.jetbrains.skia.shaper.ShapingOptions
import org.jetbrains.skia.shaper.TrivialLanguageRunIterator
import org.jetbrains.skia.shaper.FontRun as SkiaFontRun

/**
 * The text system of the desktop: [SkiaFonts] finds the system's fonts, [SkiaTextShaper] has
 * HarfBuzz turn characters into glyphs, and [ShapedTextSystem] makes lines of them.
 */
class SkiaTextSystem : TextSystem by ShapedTextSystem(SkiaFonts, SkiaTextShaper())

/**
 * The fonts of the system, through Skia's font manager. There is one registry for the process,
 * because a [FontId] must mean the same to every text system that hands it out and to every
 * renderer that draws with it.
 */
object SkiaFonts : FontSystem {
    private class Face(val typeface: Typeface, val embolden: Boolean, val slant: Boolean) {
        /** Which of the first 256 code points the face has a glyph for, once someone asked. */
        var latin: BooleanArray? = null
    }

    private data class Request(val family: String?, val weight: Int, val italic: Boolean)

    private val faces = ArrayList<Face>()
    private val requested = HashMap<Request, FontId>()

    // The faces of each family that was asked for; `null` for one that is not installed.
    private val families = HashMap<String, FontStyleSet?>()
    private val byTypeface = HashMap<Long, FontId>()
    private val fallbacks = HashMap<Long, FontId?>()
    private val emoji = HashMap<Long, FontId?>()
    private val coverage = HashMap<Long, Boolean>()
    private val fonts = HashMap<Long, Font>()
    private val metrics = HashMap<Long, FontMetrics>()

    /** Tried in this order when a style names no family, or one that is not installed. */
    private val defaultFamilies = arrayOf("Inter", "Noto Sans", "Segoe UI", "Helvetica Neue", "Roboto", "sans-serif")

    /**
     * The families CSS calls generic, for systems that do not know them by those names. Linux's
     * fontconfig does, and answers first; Windows and macOS do not, and without these a code
     * editor's `monospace` became the proportional UI font there.
     */
    private val genericFamilies = mapOf(
        "monospace" to arrayOf("Cascadia Mono", "Consolas", "Menlo", "Monaco", "DejaVu Sans Mono", "Courier New"),
        "serif" to arrayOf("Times New Roman", "Times", "Georgia", "Noto Serif", "DejaVu Serif"),
        "sans-serif" to arrayOf("Segoe UI", "Helvetica Neue", "Arial", "Noto Sans", "DejaVu Sans"),
    )

    // The last font asked for and the last metrics, with their answers: the texts of a page
    // mostly ask for the same as the text before them, and each question made a key to look
    // the answer up with. Nothing that was answered once is ever answered differently.
    private var lastFamily: String? = null
    private var lastWeight = -1
    private var lastItalic = false
    private var lastFont = FontId(0)
    private var lastMetricsFont = FontId(0)
    private var lastMetricsSize = 0f
    private var lastMetrics: FontMetrics? = null

    @Synchronized
    override fun font(family: String?, weight: FontWeight, italic: Boolean): FontId {
        if (weight.value == lastWeight && italic == lastItalic && family == lastFamily) return lastFont
        val font = requested.getOrPut(Request(family, weight.value, italic)) {
            val style = FontStyle(weight.value, FontWidth.NORMAL, if (italic) FontSlant.ITALIC else FontSlant.UPRIGHT)
            var typeface: Typeface? = family?.let { match(it, style) }
            if (typeface == null && family != null) {
                for (name in genericFamilies[family.lowercase()].orEmpty()) {
                    typeface = match(name, style)
                    if (typeface != null) break
                }
            }
            for (name in defaultFamilies) {
                if (typeface != null) break
                typeface = match(name, style)
            }
            val found = typeface ?: FontMgr.default.legacyMakeTypeface("", style) ?: Typeface.makeEmpty()
            // A family without a bold or an italic face gets one made from what it has, the
            // way Skia's paragraphs do it.
            val embolden = weight.value >= 600 && weight.value - found.fontStyle.weight >= 200
            val slant = italic && found.fontStyle.slant == FontSlant.UPRIGHT
            register(Face(found, embolden, slant))
        }
        lastFamily = family
        lastWeight = weight.value
        lastItalic = italic
        lastFont = font
        return font
    }

    /** The face of [family] closest to [style], the way Skia's font collections look it up. */
    private fun match(family: String, style: FontStyle): Typeface? {
        // Asked once per family: fontconfig goes through every installed font for the answer,
        // milliseconds each time on a desktop with two thousand of them, and a text without a
        // family of its own asks for each of the defaults in each weight it comes in.
        // Not `getOrPut`, which would ask again for a family that is not installed: "Inter", the
        // first of the defaults, is missing on most desktops.
        if (family !in families) families[family] = FontMgr.default.matchFamily(family).takeIf { it.count() > 0 }
        return families[family]?.matchStyle(style)
    }

    private fun register(face: Face): FontId {
        faces.add(face)
        return FontId(faces.size - 1)
    }

    @Synchronized
    override fun covers(font: FontId, codePoint: Int): Boolean {
        val face = faces[font.value]
        if (codePoint < 256) {
            // Nearly all text is Latin; one question to Skia per character of it adds up.
            val known = face.latin
                ?: BooleanArray(256) { face.typeface.getUTF32Glyph(it) != 0.toShort() }.also { face.latin = it }
            return known[codePoint]
        }
        return coverage.getOrPut(key(font, codePoint)) { face.typeface.getUTF32Glyph(codePoint) != 0.toShort() }
    }

    @Synchronized
    override fun fallback(font: FontId, codePoint: Int): FontId? {
        val key = key(font, codePoint)
        if (key in fallbacks) return fallbacks[key]
        // An emoji is asked for in its coloured form; many text fonts have a plain outline of it.
        val found = find(faces[font.value], codePoint, if (isEmoji(codePoint)) EMOJI else NO_LANGUAGES)
        fallbacks[key] = found
        return found
    }

    @Synchronized
    override fun emoji(font: FontId, codePoint: Int): FontId? {
        val key = key(font, codePoint)
        if (key in emoji) return emoji[key]
        val found = find(faces[font.value], codePoint, EMOJI)?.takeIf { id ->
            faces[id.value].typeface.tableTags.any { it in COLOR_TABLES }
        }
        emoji[key] = found
        return found
    }

    /** The system's face for [codePoint] that goes with [wanted], or null if none has it. */
    private fun find(wanted: Face, codePoint: Int, languages: Array<String>): FontId? {
        val typeface = FontMgr.default.matchFamilyStyleCharacter(null, wanted.typeface.fontStyle, languages, codePoint)
        if (typeface == null || typeface.getUTF32Glyph(codePoint) == 0.toShort()) return null
        val looks = (if (wanted.embolden) 1L else 0L) or (if (wanted.slant) 2L else 0L)
        return byTypeface.getOrPut((typeface.uniqueId.toLong() shl 2) or looks) {
            register(Face(typeface, wanted.embolden, wanted.slant))
        }
    }

    private fun isEmoji(codePoint: Int): Boolean =
        codePoint >= 0x1F000 || codePoint in 0x2300..0x23FF || codePoint in 0x2600..0x27BF || codePoint in 0x2B00..0x2BFF

    /** The Skia font for [id] at [size], set up for text: smooth edges, glyphs between pixels. */
    @Synchronized
    fun skiaFont(id: FontId, size: Float): Font = fonts.getOrPut(key(id, size)) {
        val face = faces[id.value]
        Font(face.typeface, size).apply {
            edging = FontEdging.ANTI_ALIAS
            hinting = FontHinting.SLIGHT
            isSubpixel = true
            isEmboldened = face.embolden
            if (face.slant) skewX = -0.25f
        }
    }

    @Synchronized
    override fun metrics(font: FontId, size: Float): FontMetrics {
        val last = lastMetrics
        if (last != null && font == lastMetricsFont && size == lastMetricsSize) return last
        val found = metrics.getOrPut(key(font, size)) {
            val skia = skiaFont(font, size).metrics
            // What a font does not say about its lines, Skia's paragraphs derive like this.
            val thickness = skia.underlineThickness?.takeIf { it > 0f } ?: (size / 14f)
            FontMetrics(
                ascent = -skia.ascent,
                descent = skia.descent,
                leading = skia.leading,
                underlineOffset = skia.underlinePosition?.takeIf { it > 0f } ?: thickness,
                strikeoutOffset = -(skia.strikeoutPosition ?: (skia.xHeight / -2f)),
                lineThickness = thickness,
                strikeoutThickness = skia.strikeoutThickness?.takeIf { it > 0f } ?: thickness,
            )
        }
        lastMetricsFont = font
        lastMetricsSize = size
        lastMetrics = found
        return found
    }

    private fun key(font: FontId, size: Float): Long = key(font, size.toRawBits())

    private fun key(font: FontId, number: Int): Long = (font.value.toLong() shl 32) or (number.toLong() and 0xFFFFFFFFL)

    private val EMOJI = arrayOf("und-Zsye")

    /** The tables that hold a font's coloured glyphs. */
    private val COLOR_TABLES = setOf("CBDT", "COLR", "sbix", "SVG ")
    private val NO_LANGUAGES = arrayOf<String>()
}

/**
 * Shaping through Skia's shaper, which is HarfBuzz with ICU for directions and scripts. Where
 * the font lacks a character, Skia's font manager picks one that has it.
 */
class SkiaTextShaper : TextShaper {
    // Neither breaks lines nor puts runs in visual order: both happen in common code.
    private val shaper = Shaper.makeShapeDontWrapOrReorder()
    private val breaker by lazy(LazyThreadSafetyMode.NONE) { BreakIterator.makeLineInstance() }

    /** Collects what the shaper reports. One for all calls: text is shaped by the thousand. */
    private inner class Collector : RunHandler {
        var text = ""
        var start = 0
        var size = 0f
        var fonts: List<FontRun> = emptyList()
        var runs = ArrayList<GlyphRun>()

        // Runs come in the order of the text, so the font of each is found going forward.
        var fontIndex = 0

        override fun beginLine() {}
        override fun runInfo(info: RunInfo?) {}
        override fun commitRunInfo() {}
        override fun runOffset(info: RunInfo?): Point = ORIGIN
        override fun commitLine() {}

        override fun commitRun(info: RunInfo?, glyphs: ShortArray?, positions: Array<Point?>?, clusters: IntArray?) {
            if (info == null || glyphs == null || positions == null || clusters == null) return
            val count = glyphs.size
            val xy = FloatArray(2 * count)
            val ids = IntArray(count)
            for (i in 0 until count) {
                // Skia's glyph ids are unsigned 16-bit numbers.
                ids[i] = glyphs[i].toInt() and 0xFFFF
                clusters[i] += start
                val position = positions[i] ?: continue
                xy[2 * i] = position.x
                xy[2 * i + 1] = position.y
            }
            val from = start + info.rangeBegin
            while (fontIndex + 1 < fonts.size && fonts[fontIndex].end <= from) fontIndex++
            runs.add(
                GlyphRun(
                    text = text,
                    start = from,
                    end = start + info.rangeEnd,
                    font = fonts[fontIndex].font,
                    size = size,
                    level = info.bidiLevel,
                    glyphs = ids,
                    positions = xy,
                    // The array was made for this call; nobody else has it.
                    clusters = clusters,
                    advance = info.advanceX,
                ),
            )
        }
    }

    private val collector = Collector()
    private val fontRuns = ArrayList<SkiaFontRun>()

    override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float): List<GlyphRun> =
        shape(text, start, end, fonts, size, rtl = false)

    override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float, rtl: Boolean): List<GlyphRun> {
        if (end <= start || fonts.isEmpty()) return emptyList()
        val part = if (start == 0 && end == text.length) text else text.substring(start, end)
        val runs = ArrayList<GlyphRun>(fonts.size)
        collector.text = text
        collector.start = start
        collector.size = size
        collector.fonts = fonts
        collector.runs = runs
        collector.fontIndex = 0
        fontRuns.clear()
        for (i in fonts.indices) {
            fontRuns.add(SkiaFontRun(fonts[i].end - start, SkiaFonts.skiaFont(fonts[i].font, size)))
        }

        // The runs of fonts, directions and scripts are handed over one by one. The shorter
        // call that takes a font and finds these itself opens a font manager every time, which
        // takes 12 ms; this takes 18 µs. The three share one copy of the text on Skia's side.
        val shared = ManagedString(part)
        val directions = IcuBidiRunIterator(shared, false, if (rtl) RIGHT_TO_LEFT else LEFT_TO_RIGHT)
        val scripts = HbIcuScriptRunIterator(shared, false)
        try {
            shaper.shape(
                shared, fontRuns.iterator(), directions, scripts, TrivialLanguageRunIterator(part, LANGUAGE),
                ShapingOptions.DEFAULT, Float.POSITIVE_INFINITY, collector,
            )
        } finally {
            // Native objects, three per text: not left to the garbage collector.
            directions.close()
            scripts.close()
            shared.close()
        }
        if (runs.size > 1) runs.sortBy { it.start }
        return runs
    }

    override fun lineBreaks(text: String, start: Int, end: Int): IntArray {
        if (end - start < 2) return NO_BREAKS
        val part = if (start == 0 && end == text.length) text else text.substring(start, end)
        // Most text is a word or two: without a space, a hyphen or anything beyond Latin-1
        // there is nowhere to break, and ICU need not be asked.
        if (part.none { it == ' ' || it == '-' || it == '\t' || it > 'ÿ' }) return NO_BREAKS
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
        val ORIGIN = Point(0f, 0f)
        val NO_BREAKS = IntArray(0)

        /** The embedding level a paragraph starts at. */
        const val LEFT_TO_RIGHT = 0
        const val RIGHT_TO_LEFT = 1
        const val LANGUAGE = "en"
    }
}

/** The glyphs of [run] as Skia draws them. `null` if there are none. */
internal fun textBlob(run: GlyphRun): TextBlob? {
    val count = run.glyphs.size
    if (count == 0) return null
    val glyphs = ShortArray(count) { run.glyphs[it].toShort() }
    val font = SkiaFonts.skiaFont(run.font, run.size)
    val builder = TextBlobBuilder()
    var level = true
    for (i in 0 until count) if (run.positions[2 * i + 1] != 0f) level = false
    if (level) {
        // Nearly every run: all glyphs on the baseline, so their x positions are all there is.
        builder.appendRunPosH(font, glyphs, FloatArray(count) { run.positions[2 * it] }, 0f)
    } else {
        builder.appendRunPos(font, glyphs, Array(count) { Point(run.positions[2 * it], run.positions[2 * it + 1]) })
    }
    val blob = builder.build()
    builder.close()
    return blob
}
