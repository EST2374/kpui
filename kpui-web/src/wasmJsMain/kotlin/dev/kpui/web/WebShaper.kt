package dev.kpui.web

import dev.kpui.FontId
import dev.kpui.FontRun
import dev.kpui.GlyphRun
import dev.kpui.ShapedTextSystem
import dev.kpui.TextShaper
import dev.kpui.TextSystem

/**
 * The text system of a page: [WebFonts] holds the fonts the page brought, [WebShaper] turns
 * characters into glyphs, and [ShapedTextSystem] makes lines of them, as on the JVM and the
 * native desktop.
 */
class WebTextSystem(val fonts: WebFonts) : TextSystem by ShapedTextSystem(fonts, WebShaper(fonts))

/**
 * Shaping with HarfBuzz compiled to WebAssembly (harfbuzzjs), as kpui-native shapes with the
 * system's HarfBuzz. bidi-js splits the text into runs of one direction and linebreak finds
 * where lines may break, where the native desktop asks ICU for both. The runs of fonts,
 * directions and scripts are cut into pieces where any of them changes, and each piece is shaped
 * on its own, with the text around it as context.
 *
 * Positions come out as Skia's shaper gives them: from the start of each run, y downwards.
 */
class WebShaper(private val fonts: WebFonts) : TextShaper {
    private val buffer = Buffer()
    private val bidi: Bidi by lazy { bidiFactory() }

    // Kept between calls: the runs of one direction and of one script of the text being shaped.
    private var levelEnds = IntArray(8)
    private var levels = IntArray(8)
    private var scriptEnds = IntArray(8)

    override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float): List<GlyphRun> =
        shape(text, start, end, fonts, size, rtl = false)

    override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float, rtl: Boolean): List<GlyphRun> {
        if (end <= start || fonts.isEmpty()) return emptyList()
        val part = if (start == 0 && end == text.length) text else text.substring(start, end)
        val length = part.length
        val runs = ArrayList<GlyphRun>(fonts.size)
        val levelCount = directions(part, rtl)
        val scriptCount = scripts(part)
        var fontIndex = 0
        var levelIndex = 0
        var scriptIndex = 0
        var from = 0
        while (from < length) {
            while (fonts[fontIndex].end - start <= from) fontIndex++
            while (levelEnds[levelIndex] <= from) levelIndex++
            while (scriptEnds[scriptIndex] <= from) scriptIndex++
            val to = minOf(fonts[fontIndex].end - start, levelEnds[levelIndex], scriptEnds[scriptIndex], length)
            runs.add(shapeRun(text, start, part, from, to, fonts[fontIndex].font, size, levels[levelIndex]))
            from = to
        }
        check(levelIndex < levelCount && scriptIndex < scriptCount)
        return runs
    }

    private fun shapeRun(
        text: String,
        start: Int,
        part: String,
        from: Int,
        to: Int,
        font: FontId,
        size: Float,
        level: Int,
    ): GlyphRun {
        if (fonts.isBrowser(font)) return browserRun(text, start, part, from, to, font, size, level)
        val hbFont = fonts.face(font).font
        // 16.16 fixed point, as Skia's shaper sets it: positions finer than a 64th of a pixel.
        val scale = (size * 65536f).toInt()
        hbFont.setScale(scale, scale)
        buffer.clearContents()
        buffer.addText(part, from, to - from)
        buffer.setDirection(if (level and 1 == 1) RTL else LTR)
        buffer.setLanguage("en")
        // The script of the piece, which holds one script only (see [scripts]).
        buffer.guessSegmentProperties()
        shape(hbFont, buffer)
        val infos = buffer.getGlyphInfos()
        val positions = buffer.getGlyphPositions()
        val n = infos.length
        val hintingStyle = HintingStyle.ofScript(runScript(part, from, to))
        val ids = IntArray(n)
        val xy = FloatArray(2 * n)
        val clusters = IntArray(n)
        var x = 0
        for (i in 0 until n) {
            val info = infos[i]!!
            val position = positions[i]!!
            ids[i] = info.codepoint
            if (hintingStyle != null) fonts.face(font).hints.noteStyle(info.codepoint, hintingStyle)
            clusters[i] = info.cluster + start
            xy[2 * i] = (x + position.xOffset) / 65536f
            xy[2 * i + 1] = -position.yOffset / 65536f
            x += position.xAdvance
        }
        return GlyphRun(
            text = text,
            start = start + from,
            end = start + to,
            font = font,
            size = size,
            level = level,
            glyphs = ids,
            positions = xy,
            clusters = clusters,
            advance = x / 65536f,
        )
    }

    /**
     * A run in the browser's own fonts ([BrowserFonts]): a glyph for each grapheme cluster,
     * as wide as the browser measures it, in visual order.
     */
    private fun browserRun(
        text: String,
        start: Int,
        part: String,
        from: Int,
        to: Int,
        font: FontId,
        size: Float,
        level: Int,
    ): GlyphRun {
        val browser = fonts.browser
        val ends = browser.clusters(part, from, to)
        val n = ends.size
        val rtl = level and 1 == 1
        val ids = IntArray(n)
        val xy = FloatArray(2 * n)
        val clusters = IntArray(n)
        var x = 0f
        for (k in 0 until n) {
            // Right to left, the last cluster comes first.
            val i = if (rtl) n - 1 - k else k
            val clusterStart = if (i == 0) from else ends[i - 1]
            val glyph = browser.glyph(part.substring(clusterStart, ends[i]))
            ids[k] = glyph
            clusters[k] = start + clusterStart
            xy[2 * k] = x
            x += browser.advance(font, glyph, size)
        }
        return GlyphRun(
            text = text,
            start = start + from,
            end = start + to,
            font = font,
            size = size,
            level = level,
            glyphs = ids,
            positions = xy,
            clusters = clusters,
            advance = x,
        )
    }

    /** The script of the first letter of [part] from [from] to [to] that has one, or [COMMON]. */
    private fun runScript(part: String, from: Int, to: Int): Int {
        var i = from
        while (i < to) {
            val c = part[i]
            val codePoint = if (c.isHighSurrogate() && i + 1 < to) ((c.code - 0xD800) shl 10) + (part[i + 1].code - 0xDC00) + 0x10000 else c.code
            val script = scriptOf(codePoint)
            if (script != COMMON) return script
            i += if (codePoint >= 0x10000) 2 else 1
        }
        return COMMON
    }

    /** Fills [levelEnds] and [levels] with the runs of one direction; returns how many there are. */
    private fun directions(text: String, rtl: Boolean): Int {
        // In a paragraph that runs right to left even plain Latin has levels to find.
        if (!rtl && !needsBidi(text)) {
            levelEnds[0] = text.length
            levels[0] = 0
            return 1
        }
        val resolved = bidi.getEmbeddingLevels(text, if (rtl) "rtl" else "ltr").levels
        var count = 0
        var i = 0
        while (i < text.length) {
            val level = jsByte(resolved, i)
            var next = i + 1
            while (next < text.length && jsByte(resolved, next) == level) next++
            if (count == levelEnds.size) {
                levelEnds = levelEnds.copyOf(count * 2)
                levels = levels.copyOf(count * 2)
            }
            levelEnds[count] = next
            levels[count] = level
            count++
            i = next
        }
        return count
    }

    /** Whether anything in the text could run right to left; most text is quickly ruled out. */
    private fun needsBidi(text: String): Boolean {
        for (ch in text) {
            val c = ch.code
            // Hebrew, Arabic, Syriac, ... and the explicit direction marks and isolates.
            if (c in 0x0590..0x08FF || c in 0xFB1D..0xFDFF || c in 0xFE70..0xFEFF || c in 0x200E..0x200F ||
                c in 0x202A..0x202E || c in 0x2066..0x2069 || c in 0xD800..0xDFFF
            ) return true
        }
        return false
    }

    /**
     * Fills [scriptEnds] with the runs of one script and returns how many there are, so that
     * HarfBuzz guesses each piece's script right. harfbuzzjs does not expose HarfBuzz's Unicode
     * tables, so scripts are told apart by the blocks they live in (see [scriptOf]). Characters
     * that belong to every script (spaces, digits, punctuation) and marks join the run they are
     * in; at the start of a text they join the first script that follows.
     */
    private fun scripts(text: String): Int {
        var count = 0
        var current = COMMON
        var i = 0
        while (i < text.length) {
            val codePoint = codePointAt(text, i)
            val next = i + if (codePoint >= 0x10000) 2 else 1
            val script = scriptOf(codePoint)
            when {
                count == 0 -> { add(count++, next); current = script }
                script == COMMON || script == current -> scriptEnds[count - 1] = next
                current == COMMON -> { current = script; scriptEnds[count - 1] = next }
                else -> { add(count++, next); current = script }
            }
            i = next
        }
        if (count == 0) add(count++, text.length)
        return count
    }

    private fun add(index: Int, end: Int) {
        if (index == scriptEnds.size) scriptEnds = scriptEnds.copyOf(index * 2)
        scriptEnds[index] = end
    }

    private fun codePointAt(text: String, i: Int): Int {
        val high = text[i]
        if (high.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            return 0x10000 + ((high.code - 0xD800) shl 10) + (text[i + 1].code - 0xDC00)
        }
        return high.code
    }

    override fun lineBreaks(text: String, start: Int, end: Int): IntArray {
        if (end - start < 2) return NO_BREAKS
        val part = if (start == 0 && end == text.length) text else text.substring(start, end)
        // As on the JVM: without a space, a hyphen or anything beyond Latin-1 there is nowhere
        // to break, and the algorithm need not be asked.
        if (part.none { it == ' ' || it == '-' || it == '\t' || it > 'ÿ' }) return NO_BREAKS
        var found = IntArray(8)
        var count = 0
        val breaker = LineBreaker(part)
        while (true) {
            val at = breaker.nextBreak()?.position ?: break
            if (at <= 0 || at >= part.length) continue
            if (count == found.size) found = found.copyOf(count * 2)
            found[count++] = start + at
        }
        return found.copyOf(count)
    }

    private companion object {
        val NO_BREAKS = IntArray(0)
        // HarfBuzz's hb_direction_t.
        const val LTR = 4
        const val RTL = 5

        const val COMMON = 0

        /**
         * A number for the script of [c], by Unicode block; 0 for characters every script uses
         * and for marks, which take the script of the letter before them. Only whether two
         * letters differ matters: it decides where a run is cut.
         */
        fun scriptOf(c: Int): Int = when {
            c < 0x41 -> COMMON
            c <= 0x24F -> if (Char(c).isLetter()) 1 else COMMON // Latin
            c in 0x0300..0x036F -> COMMON // combining marks
            c in 0x0370..0x03FF || c in 0x1F00..0x1FFF -> 2 // Greek
            c in 0x0400..0x052F -> 3 // Cyrillic
            c in 0x0530..0x058F -> 4 // Armenian
            c in 0x0590..0x05FF || c in 0xFB1D..0xFB4F -> 5 // Hebrew
            c in 0x0600..0x06FF || c in 0x0750..0x08FF || c in 0xFB50..0xFDFF || c in 0xFE70..0xFEFF -> 6 // Arabic
            c in 0x0700..0x074F -> 7 // Syriac
            c in 0x0900..0x0DFF -> 8 + (c - 0x0900) / 0x80 // the Indic scripts, one block each
            c in 0x0E00..0x0E7F -> 30 // Thai
            c in 0x0E80..0x0EFF -> 31 // Lao
            c in 0x0F00..0x0FFF -> 32 // Tibetan
            c in 0x1000..0x109F -> 33 // Myanmar
            c in 0x10A0..0x10FF -> 34 // Georgian
            c in 0x1100..0x11FF || c in 0x3130..0x318F || c in 0xAC00..0xD7AF -> 35 // Hangul
            c in 0x1780..0x17FF -> 36 // Khmer
            c in 0x1E00..0x1EFF -> 1 // Latin Extended Additional
            c in 0x2000..0x2BFF -> COMMON // punctuation, symbols, arrows
            c in 0x3000..0x303F -> COMMON // CJK punctuation
            c in 0x3040..0x309F -> 40 // Hiragana
            c in 0x30A0..0x30FF || c in 0x31F0..0x31FF -> 41 // Katakana
            c in 0x3400..0x4DBF || c in 0x4E00..0x9FFF || c in 0xF900..0xFAFF || c in 0x20000..0x3FFFF -> 42 // Han
            c in 0xFE00..0xFE0F || c in 0xE0100..0xE01EF -> COMMON // variation selectors
            c in 0xFF00..0xFFEF -> COMMON // full-width forms
            c >= 0x1F000 -> COMMON // emoji and other symbols
            else -> 100 + (c shr 7) // elsewhere: one script per block of 128
        }
    }
}
