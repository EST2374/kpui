package dev.kpui.native

import dev.kpui.FontRun
import dev.kpui.GlyphRun
import dev.kpui.ShapedTextSystem
import dev.kpui.TextShaper
import dev.kpui.TextSystem
import dev.kpui.native.c.*
import kotlinx.cinterop.*

/**
 * The text system of the native desktop: [FreeTypeFonts] finds the fonts, [HarfBuzzShaper]
 * turns characters into glyphs, and [ShapedTextSystem] makes lines of them, as on the JVM.
 */
class NativeTextSystem : TextSystem by ShapedTextSystem(FreeTypeFonts, HarfBuzzShaper())

/**
 * Shaping with HarfBuzz, the shaper inside Skia's too. ICU splits the text into runs of one
 * direction and finds where lines may break; HarfBuzz's Unicode tables give each character its
 * script. The runs of fonts, directions and scripts are cut into pieces where any of them
 * changes, and each piece is shaped on its own, with the text around it as context.
 *
 * Positions come out as Skia's shaper gives them: from the start of each run, y downwards.
 */
class HarfBuzzShaper : TextShaper {
    private val buffer = hb_buffer_create()!!
    private val bidi = kpui_bidi_open()!!
    private val language = hb_language_from_string("en", -1)
    private val unicode = hb_unicode_funcs_get_default()

    // Kept between calls: the runs of one direction and of one script of the text being shaped.
    private var levelEnds = IntArray(8)
    private var levels = IntArray(8)
    private var scriptEnds = IntArray(8)
    private var scripts = UIntArray(8)

    override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float): List<GlyphRun> =
        shape(text, start, end, fonts, size, rtl = false)

    override fun shape(text: String, start: Int, end: Int, fonts: List<FontRun>, size: Float, rtl: Boolean): List<GlyphRun> {
        if (end <= start || fonts.isEmpty()) return emptyList()
        val part = if (start == 0 && end == text.length) text else text.substring(start, end)
        val chars = part.toCharArray()
        val length = chars.size
        val runs = ArrayList<GlyphRun>(fonts.size)
        chars.usePinned { pinned ->
            val utf16 = pinned.addressOf(0).reinterpret<UShortVar>()
            val levelCount = directions(utf16, length, if (rtl) RIGHT_TO_LEFT else LEFT_TO_RIGHT)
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
                runs.add(
                    shapeRun(
                        text, start, utf16, length, from, to,
                        fonts[fontIndex].font, size, levels[levelIndex], scripts[scriptIndex],
                    ),
                )
                from = to
            }
            check(levelIndex < levelCount && scriptIndex < scriptCount)
        }
        return runs
    }

    private fun shapeRun(
        text: String,
        start: Int,
        utf16: CPointer<UShortVar>,
        length: Int,
        from: Int,
        to: Int,
        font: dev.kpui.FontId,
        size: Float,
        level: Int,
        script: UInt,
    ): GlyphRun {
        val face = FreeTypeFonts.face(font)
        val hbFont = face.hbFont
        // 16.16 fixed point, as Skia's shaper sets it: positions finer than a 64th of a pixel.
        val scale = (size * 65536f).toInt()
        hb_font_set_scale(hbFont, scale, scale)
        hb_buffer_clear_contents(buffer)
        hb_buffer_add_utf16(buffer, utf16, length, from.toUInt(), to - from)
        hb_buffer_set_direction(buffer, if (level and 1 == 1) HB_DIRECTION_RTL else HB_DIRECTION_LTR)
        hb_buffer_set_script(buffer, script)
        hb_buffer_set_language(buffer, language)
        hb_shape(hbFont, buffer, null, 0u)
        return memScoped {
            val count = alloc<UIntVar>()
            val infos = hb_buffer_get_glyph_infos(buffer, count.ptr)!!
            val positions = hb_buffer_get_glyph_positions(buffer, count.ptr)!!
            val n = count.value.toInt()
            val ids = IntArray(n)
            val xy = FloatArray(2 * n)
            val clusters = IntArray(n)
            var x = 0
            for (i in 0 until n) {
                val info = infos[i]
                val position = positions[i]
                ids[i] = info.codepoint.toInt()
                clusters[i] = info.cluster.toInt() + start
                xy[2 * i] = (x + position.x_offset) / 65536f
                xy[2 * i + 1] = -position.y_offset / 65536f
                x += position.x_advance
            }
            GlyphRun(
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
    }

    /** Fills [levelEnds] and [levels] with the runs of one direction; returns how many there are. */
    private fun directions(utf16: CPointer<UShortVar>, length: Int, paragraphLevel: Int): Int {
        // In a paragraph that runs right to left even plain Latin has levels to find.
        val plain = paragraphLevel == LEFT_TO_RIGHT && !needsBidi(utf16, length)
        if (plain || kpui_bidi_set(bidi, utf16, length, paragraphLevel) != 0) {
            levelEnds[0] = length
            levels[0] = LEFT_TO_RIGHT
            return 1
        }
        var count = 0
        var at = 0
        memScoped {
            val level = alloc<IntVar>()
            while (at < length) {
                val limit = kpui_bidi_run(bidi, at, level.ptr)
                if (count == levelEnds.size) {
                    levelEnds = levelEnds.copyOf(count * 2)
                    levels = levels.copyOf(count * 2)
                }
                levelEnds[count] = limit
                levels[count] = level.value
                count++
                at = limit
            }
        }
        return count
    }

    /** Whether anything in the text could run right to left; most text is quickly ruled out. */
    private fun needsBidi(utf16: CPointer<UShortVar>, length: Int): Boolean {
        for (i in 0 until length) {
            val c = utf16[i].toInt()
            // Hebrew, Arabic, Syriac, ... and the explicit direction marks and isolates.
            if (c in 0x0590..0x08FF || c in 0xFB1D..0xFDFF || c in 0xFE70..0xFEFF || c in 0x200E..0x200F ||
                c in 0x202A..0x202E || c in 0x2066..0x2069 || c in 0xD800..0xDFFF
            ) return true
        }
        return false
    }

    /**
     * Fills [scriptEnds] and [scripts] with the runs of one script. Characters that belong to
     * every script (spaces, digits, punctuation) and marks join the run they are in; at the
     * start of a text they join the first script that follows.
     */
    private fun scripts(text: String): Int {
        var count = 0
        var i = 0
        while (i < text.length) {
            val codePoint = codePointAt(text, i)
            val next = i + if (codePoint >= 0x10000) 2 else 1
            val script = hb_unicode_script(unicode, codePoint.toUInt())
            val neutral = script == HB_SCRIPT_COMMON || script == HB_SCRIPT_INHERITED || script == HB_SCRIPT_UNKNOWN
            when {
                count == 0 -> add(count++, next, if (neutral) HB_SCRIPT_COMMON else script)
                neutral || scripts[count - 1] == script -> scriptEnds[count - 1] = next
                scripts[count - 1] == HB_SCRIPT_COMMON -> { scripts[count - 1] = script; scriptEnds[count - 1] = next }
                else -> add(count++, next, script)
            }
            i = next
        }
        if (count == 0) add(count++, text.length, HB_SCRIPT_COMMON)
        return count
    }

    /** Records a run of [script] that so far ends at [end]. */
    private fun add(index: Int, end: Int, script: UInt) {
        if (index == scriptEnds.size) {
            scriptEnds = scriptEnds.copyOf(index * 2)
            scripts = scripts.copyOf(index * 2)
        }
        scriptEnds[index] = end
        scripts[index] = script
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
        // to break, and ICU need not be asked.
        if (part.none { it == ' ' || it == '-' || it == '\t' || it > 'ÿ' }) return NO_BREAKS
        val chars = part.toCharArray()
        var found = IntArray(8)
        var count = 0
        chars.usePinned { pinned ->
            val breaks = kpui_breaks_open(pinned.addressOf(0).reinterpret(), chars.size) ?: return NO_BREAKS
            try {
                var at = kpui_breaks_next(breaks)
                while (at in 1 until chars.size) {
                    if (count == found.size) found = found.copyOf(count * 2)
                    found[count++] = start + at
                    at = kpui_breaks_next(breaks)
                }
            } finally {
                kpui_breaks_close(breaks)
            }
        }
        return found.copyOf(count)
    }

    private companion object {
        val NO_BREAKS = IntArray(0)

        /** The embedding level a paragraph starts at. */
        const val LEFT_TO_RIGHT = 0
        const val RIGHT_TO_LEFT = 1
    }
}
