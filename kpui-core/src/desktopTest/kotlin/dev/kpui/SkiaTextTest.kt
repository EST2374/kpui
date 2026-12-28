package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import dev.kpui.desktop.SkiaFonts
import dev.kpui.desktop.SkiaSceneRenderer
import dev.kpui.desktop.SkiaTextSystem
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontSlant
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontWidth
import org.jetbrains.skia.Image
import org.jetbrains.skia.Surface
import org.jetbrains.skia.paragraph.Alignment
import org.jetbrains.skia.paragraph.DecorationLineStyle
import org.jetbrains.skia.paragraph.DecorationStyle
import org.jetbrains.skia.paragraph.Direction
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.Paragraph
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.RectHeightMode
import org.jetbrains.skia.paragraph.RectWidthMode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.jetbrains.skia.paragraph.TextStyle as SkiaTextStyle

/**
 * The desktop text system against the one it replaced. Until roadmap M4 the desktop laid text
 * out and drew it with Skia's paragraph module; now HarfBuzz shapes it, common code breaks the
 * lines and the renderer draws glyph runs. The paragraph module is still in Skiko, so it serves
 * as the reference here: the same text must take the same room and leave the same pixels.
 */
class SkiaTextTest {
    private val system = SkiaTextSystem()
    private val fonts = FontCollection().apply { setDefaultFontManager(FontMgr.default) }

    /** What `SkiaTextSystem.layout` did before M4, kept word for word. */
    private fun reference(
        text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean,
    ): Paragraph {
        val bounded = maxWidth.isFinite()
        val textStyle = SkiaTextStyle().apply {
            color = style.color.argb
            fontSize = style.fontSize
            fontStyle = FontStyle(
                style.fontWeight.value,
                FontWidth.NORMAL,
                if (style.italic) FontSlant.ITALIC else FontSlant.UPRIGHT,
            )
            // A generic family resolves as SkiaFonts resolves it where the system does not know it.
            fontFamilies = style.fontFamily?.let { arrayOf(it, *GENERIC[it].orEmpty(), *FAMILIES) } ?: FAMILIES
            style.lineHeight?.let { height = it }
            if (style.underline || style.strikethrough) {
                decorationStyle = DecorationStyle(
                    style.underline, false, style.strikethrough, true,
                    style.color.argb, DecorationLineStyle.SOLID, 1f,
                )
            }
        }
        val paragraphStyle = ParagraphStyle().apply {
            alignment = if (!bounded) Alignment.START else when (style.align) {
                TextAlign.Start -> Alignment.START
                TextAlign.Center -> Alignment.CENTER
                TextAlign.End -> Alignment.END
            }
            if (maxLines != Int.MAX_VALUE) maxLinesCount = maxLines
            if (ellipsis && bounded) this.ellipsis = "…"
            this.textStyle = textStyle
        }
        val paragraph = ParagraphBuilder(paragraphStyle, fonts).pushStyle(textStyle).addText(text).build()
        paragraph.layout(if (bounded) maxWidth else 1_000_000f)
        return paragraph
    }

    private fun shaped(text: String, style: TextStyle, maxWidth: Float = Float.POSITIVE_INFINITY) =
        system.layout(text, style, maxWidth) as ShapedTextLayout

    private val texts = listOf(
        "Hello world",
        "kpui Gallery",
        "A base look you restyle in layers: palette, style rules, single instances.",
        "100,000 rows; only the visible ones are built each frame.",
        "Port GPUI's element tree",
        "Ag",
        "fi fl ffi office waffle",
        "two\nlines and a third that wraps around somewhere",
        "hyphen-ated words-with-breaks and/or slashes",
        "über naïve café, déjà vu",
        "price: \$1,234.56 (approx.) — 40 %",
        "AVATAR Type To. WAVE",
    )

    private val styles = listOf(
        TextStyle(),
        TextStyle(fontSize = 12f, color = rgb(0x6A707C)),
        TextStyle(fontSize = 15f, fontWeight = FontWeight.Medium),
        TextStyle(fontSize = 18f, fontWeight = FontWeight.SemiBold),
        TextStyle(fontSize = 24f, fontWeight = FontWeight.Bold),
        TextStyle(fontSize = 22f, italic = true),
        TextStyle(fontSize = 13f, lineHeight = 1.5f),
        TextStyle(fontSize = 14f, strikethrough = true, color = rgb(0x2F6FEB)),
        TextStyle(fontSize = 14f, fontFamily = "monospace"),
    )

    private val widths = listOf(Float.POSITIVE_INFINITY, 317.5f, 200f, 120f, 64f)

    private fun assertClose(expected: Float, actual: Float, what: String, within: Float = 0.02f) {
        assertTrue(abs(expected - actual) <= within, "$what: expected $expected but was $actual")
    }

    /**
     * Whether the fonts are those the comparisons were made with: fontconfig's on Linux, which
     * CI and the M4 work used. On Windows and macOS every width, line and height still agrees,
     * but carets inside a kerned pair and glyph edges do not quite: Segoe UI and Apple's fonts
     * kern with the old `kern` table, for which HarfBuzz puts half of a pair's kerning on each
     * glyph's advance (and shifts the second glyph back by its half), where GPOS kerning, as in
     * the Linux fonts, puts all of it on the first. kpui's caret between the two follows the
     * advances; the paragraph's lies elsewhere in the pair, half the kerning away ("AVA|T" at
     * 14 px: 0.64 px, "T|o" at 22 px: 0.99 px). So there a caret may be off by the kerning of the
     * pair it stands in, measured with kpui's own shaper, plus 1 % of the font size (a caret 2
     * units of Segoe UI's em away), and a pixel by half the scale (a glyph's edge at 1.5 times by
     * 74 of 255). Carets outside kerned pairs stay within a fifth of a pixel, and the widths,
     * checked as tightly as on Linux, catch a lost kerning pair or a wrong font. The tests print
     * the largest difference they saw.
     */
    private val referenceFonts = System.getProperty("os.name").startsWith("Linux")

    @Test
    fun aNumberThatCountsKeepsItsWidthInRealFonts() {
        for (style in styles) {
            val even = style.copy(tabularNums = true)
            val widths = listOf("11:11.1", "08:47.0", "77:77.7").map { shaped(it, even).width }
            assertClose(widths[0], widths[1], "$style")
            assertClose(widths[0], widths[2], "$style")
        }
    }

    @Test
    fun aTabIsAGapInRealFonts() {
        for (style in styles) {
            val space = shaped("a a", style).let { it.caretX(2) - it.caretX(1) }
            val text = shaped("i\tb\niii\tb", style)
            // The same stop in both lines, eight spaces in or a multiple of it. Even a wide font
            // sets three of an i within the first.
            val stops = text.lines.map { it.start }.map { start -> text.caretX(text.text.indexOf('\t', start) + 1) }
            assertClose(stops[0], stops[1], "$style")
            assertClose(0f, (stops[0] / (8 * space)).let { it - kotlin.math.round(it) }, "$style")
            // Nothing is drawn there.
            val glyphs = text.lines[0].runs.map { it.glyphs.toList() }
            assertEquals(shaped("i b", style).lines[0].runs.flatMap { it.glyphs.toList() }, glyphs.flatten())
        }
        assertEquals(listOf("one\t", "two"), shaped("one\ttwo", TextStyle(), 50f).let { layout -> layout.lines.map { layout.text.substring(it.start, it.end) } })
    }

    @Test
    fun textTakesTheRoomItTookAsASkiaParagraph() {
        for (style in styles) for (text in texts) for (width in widths) {
            val what = "'$text' at ${style.fontSize} px, weight ${style.fontWeight.value}, in $width"
            val old = reference(text, style, width, Int.MAX_VALUE, false)
            val new = shaped(text, style, width)
            assertClose(old.maxIntrinsicWidth, new.maxIntrinsicWidth, "widest width of $what")
            // Where a word is wider than the line, the two part ways, see the next test.
            if (breaksAWord(new, width)) continue
            assertEquals(old.lineNumber, new.lineCount, "lines of $what")
            val oldLines = old.lineMetrics
            assertEquals(oldLines.map { it.startIndex }, new.lines.map { it.start }, "line starts of $what")
            assertEquals(old.height, new.height, "height of $what")
            assertClose(old.longestLine, new.width, "width of $what")
            assertClose(old.minIntrinsicWidth, new.minIntrinsicWidth, "narrowest width of $what")
            for (i in oldLines.indices) assertClose(oldLines[i].width.toFloat(), new.lines[i].width, "line $i of $what")
        }
    }

    /** Whether [layout] holds a word that does not fit on a line [width] wide. */
    private fun breaksAWord(layout: ShapedTextLayout, width: Float) = layout.minIntrinsicWidth > width

    @Test
    fun aWordTooLongForALineIsBrokenWhereTheLineIsFull() {
        // It starts on the line it comes up on and goes on for as many lines as it takes, as it
        // did in a Skia paragraph.
        for ((text, width) in listOf(
            "ab abcdefghijklmnopqrstuvwxyz cd" to 64f,
            "abcdefghijklmnop abcdefghijklmnopqrstuvwxyz cd" to 120f,
            "abcdefghijklmnopqrstuvwxyz" to 64f,
        )) {
            val old = reference(text, TextStyle(), width, Int.MAX_VALUE, false)
            val new = shaped(text, TextStyle(), width)
            assertEquals(old.lineMetrics.map { it.startIndex }, new.lines.map { it.start }, "line starts of '$text'")
            assertTrue(new.lines.all { it.width <= width })
        }
        // Not the same in one case, on purpose. A paragraph measured such a word without its last
        // character. One that was too long by less than that was not broken where the line was
        // full but moved to the next line, and its last character to a line of its own:
        // "single |instances|." where there is now "single ins|tances.".
        val text = "single instances."
        val width = shaped("instances", TextStyle()).width + 2f
        val old = reference(text, TextStyle(), width, Int.MAX_VALUE, false)
        val new = shaped(text, TextStyle(), width)
        assertEquals(listOf(0, 7, 16), old.lineMetrics.map { it.startIndex })
        assertEquals(2, new.lineCount)
        assertEquals(0, new.lines[0].start)
        assertTrue(new.lines[1].start in 8..15, "the word is broken inside")
    }

    @Test
    fun theCaretIsWhereItWasInASkiaParagraph() {
        var largest = 0f
        var where = ""
        for (style in styles) for (text in texts) {
            if ('\n' in text) continue
            val old = reference(text, style, Float.POSITIVE_INFINITY, Int.MAX_VALUE, false)
            val new = shaped(text, style)
            var widestKerning = 0f
            for (offset in 0..text.length) {
                // Off Linux the paragraph puts a caret inside a kerned pair elsewhere, see [referenceFonts].
                val kerning = if (referenceFonts) 0f else kerning(text, offset, style)
                if (kerning > widestKerning) widestKerning = kerning
                val within = if (referenceFonts) 0.02f else 0.01f * style.fontSize + kerning
                // How the text field found the caret before: the right edge of all that precedes it.
                var right = 0f
                if (offset > 0) {
                    for (box in old.getRectsForRange(0, offset, RectHeightMode.MAX, RectWidthMode.TIGHT)) {
                        if (box.rect.right > right) right = box.rect.right
                    }
                }
                val what = "caret at $offset of '$text' at ${style.fontSize} px"
                val difference = abs(right - new.caretX(offset))
                if (difference > largest) {
                    largest = difference
                    where = what
                }
                assertClose(right, new.caretX(offset), "$what, allowed $within (largest so far $largest px at $where)", within)
            }
            var x = -3f
            while (x < new.width + 6f) {
                // Not where a hair decides: in the very middle of a glyph.
                // Off Linux the paragraph's glyphs end where its carets are, so a kerned pair
                // moves that middle too.
                val margin = 0.05f + widestKerning / 2f
                if (new.offsetAt(x - margin, 2f) == new.offsetAt(x + margin, 2f)) {
                    assertEquals(
                        old.getGlyphPositionAtCoordinate(x, 2f).position.coerceIn(0, text.length), new.offsetAt(x, 2f),
                        "offset at $x of '$text' at ${style.fontSize} px",
                    )
                }
                x += 2.3f
            }
        }
        if (!referenceFonts) println("SkiaTextTest: carets differ by up to $largest px ($where)")
    }

    /**
     * How much the font kerns the two characters on either side of [offset] in [text]: the
     * difference between the pair's width and the widths of each alone; 0 at either end.
     */
    private fun kerning(text: String, offset: Int, style: TextStyle): Float {
        if (offset <= 0 || offset >= text.length) return 0f
        val pair = shaped(text.substring(offset - 1, offset + 1), style).maxIntrinsicWidth
        val first = shaped(text.substring(offset - 1, offset), style).maxIntrinsicWidth
        val second = shaped(text.substring(offset, offset + 1), style).maxIntrinsicWidth
        return abs(pair - first - second)
    }

    private fun pixels(width: Int, height: Int, scale: Float, draw: (org.jetbrains.skia.Canvas) -> Unit): ByteArray {
        val surface = Surface.makeRasterN32Premul(width, height)
        val canvas = surface.canvas
        canvas.clear(0xFFFFFFFF.toInt())
        canvas.scale(scale, scale)
        draw(canvas)
        val bitmap = Bitmap()
        bitmap.allocN32Pixels(width, height)
        surface.readPixels(bitmap, 0, 0)
        return bitmap.readPixels()!!
    }

    /**
     * The threshold of the comparison with the old renderer, per colour channel of a pixel, on
     * the scale from 0 to 255. Glyphs come out identical: the same glyph ids at the same
     * positions from the same rasteriser. What differs is the line through struck-out text,
     * which is a filled box now and was a stroked line; the two round the coverage of its
     * edges differently by one step. Three steps leave room for another platform's build of
     * Skia and are far below what an eye can tell (a glyph moved by a tenth of a pixel changes
     * its edge pixels by 25). On Windows and macOS, see [referenceFonts].
     */
    private val tolerance = if (referenceFonts) 3 else 128

    @Test
    fun glyphRunsLeaveThePixelsOfASkiaParagraph() {
        var compared = 0
        var largest = 0
        var where = ""
        // 2 is a high-density display; at 1.5 the baseline of most lines falls between pixels.
        val scales = listOf(1f, 1.5f, 2f)
        for (scale in scales) for (style in styles) for (text in texts) for (width in listOf(317.5f, 120f)) {
            val old = reference(text, style, width, Int.MAX_VALUE, false)
            val new = shaped(text, style, width)
            if (breaksAWord(new, width)) continue
            val (worst, ink) = compare(old, new, scale)
            assertTrue(ink > 0, "'$text' drew nothing")
            val what = "'$text' at ${style.fontSize} px, weight ${style.fontWeight.value}, scale $scale, in $width"
            if (worst > largest) {
                largest = worst
                where = what
            }
            assertTrue(worst <= tolerance, "$what: a pixel differs by $worst")
            compared++
        }
        if (!referenceFonts) println("SkiaTextTest: pixels differ by up to $largest ($where)")
        // All but the few in which a word is wider than the narrow width.
        assertTrue(compared > 3 * styles.size * texts.size * 2 * 9 / 10, "only $compared pictures were compared")
    }

    /**
     * Draws [old] and [new] at [scale] and returns the largest difference of a colour channel
     * between the two pictures, and how many channels the paragraph inked.
     */
    private fun compare(old: Paragraph, new: ShapedTextLayout, scale: Float): Pair<Int, Int> {
        val w = (330 * scale).toInt()
        val h = ((new.height + 12f) * scale).toInt()
        // Not at a whole pixel: positions between pixels must agree as well.
        val x = 4.25f
        val y = 5.5f
        val before = pixels(w, h, scale) { old.paint(it, x, y) }
        val after = pixels(w, h, scale) { canvas ->
            val scene = Scene()
            scene.text(new, x, y)
            SkiaSceneRenderer(canvas).render(scene)
        }
        var worst = 0
        var ink = 0
        for (i in before.indices) {
            val difference = abs((before[i].toInt() and 0xFF) - (after[i].toInt() and 0xFF))
            if (difference > worst) worst = difference
            if (before[i] != 0xFF.toByte()) ink++
        }
        return worst to ink
    }

    private fun skiaStyle(style: TextStyle) = SkiaTextStyle().apply {
        color = style.color.argb
        fontSize = style.fontSize
        fontStyle = FontStyle(style.fontWeight.value, FontWidth.NORMAL, if (style.italic) FontSlant.ITALIC else FontSlant.UPRIGHT)
        fontFamilies = style.fontFamily?.let { arrayOf(it, *GENERIC[it].orEmpty(), *FAMILIES) } ?: FAMILIES
    }

    /** A Skia paragraph of [text] whose stretches have the styles of [runs]. */
    private fun referenceStyled(text: String, style: TextStyle, runs: List<StyleRun>, maxWidth: Float): Paragraph {
        val builder = ParagraphBuilder(ParagraphStyle().apply { textStyle = skiaStyle(style) }, fonts)
        var from = 0
        for (run in runs) {
            builder.pushStyle(skiaStyle(run.style)).addText(text.substring(from, run.end)).popStyle()
            from = run.end
        }
        val paragraph = builder.build()
        paragraph.layout(if (maxWidth.isFinite()) maxWidth else 1_000_000f)
        return paragraph
    }

    // Stretches that end where words do, by the words they start with.
    private fun runsOf(text: String, base: TextStyle, vararg looks: Pair<String, TextStyle>): List<StyleRun> {
        val runs = ArrayList<StyleRun>()
        var from = 0
        for ((words, look) in looks) {
            val start = text.indexOf(words, from)
            check(start >= 0) { "'$words' is not in '$text'" }
            if (start > from) runs.add(StyleRun(start, base))
            runs.add(StyleRun(start + words.length, look))
            from = start + words.length
        }
        if (from < text.length) runs.add(StyleRun(text.length, base))
        return runs
    }

    @Test
    fun stretchesOfATextTakeTheRoomAndLeaveThePixelsOfASkiaParagraph() {
        val text = "A base look you restyle in layers: palette, style rules, single instances."
        var compared = 0
        for (base in listOf(TextStyle(), TextStyle(fontSize = 13f, color = rgb(0x6A707C)), TextStyle(fontSize = 18f, fontWeight = FontWeight.Medium))) {
            val runs = runsOf(
                text, base,
                "restyle in layers" to base.copy(fontWeight = FontWeight.Bold),
                "palette," to base.copy(color = rgb(0x2F6FEB)),
                "style rules," to base.copy(italic = true),
                "single" to base.copy(fontFamily = "monospace", color = rgb(0xB3261E)),
            )
            for (width in listOf(Float.POSITIVE_INFINITY, 317.5f, 200f, 150f)) {
                val what = "at ${base.fontSize} px in $width"
                val old = referenceStyled(text, base, runs, width)
                val new = system.layout(text, base, runs, width) as ShapedTextLayout
                assertClose(old.maxIntrinsicWidth, new.maxIntrinsicWidth, "widest width $what")
                assertEquals(old.lineNumber, new.lineCount, "lines $what")
                assertEquals(old.lineMetrics.map { it.startIndex }, new.lines.map { it.start }, "line starts $what")
                assertEquals(old.height, new.height, "height $what")
                assertClose(old.longestLine, new.width, "width $what")
                // A bold word is wider than the plain one: it is not the text's own font all through.
                assertTrue(new.maxIntrinsicWidth > shaped(text, base).maxIntrinsicWidth + 1f, what)
                if (!width.isFinite()) continue
                for (scale in listOf(1f, 1.5f, 2f)) {
                    val (worst, ink) = compare(old, new, scale)
                    assertTrue(ink > 0)
                    assertTrue(worst <= tolerance, "$what at scale $scale: a pixel differs by $worst")
                    compared++
                }
            }
        }
        assertEquals(27, compared)
    }

    @Test
    fun aTextWithSpansAsAPicture() {
        val blue = rgb(0x2F6FEB)
        val window = HeadlessWindow(360, 150, 2f) {
            object : View() {
                override fun render(): Element = div {
                    size(360.px, 150.px); bg(Color.White); p(12.px); flex(); col(); gap(10.px); textSize(14.px); textColor(rgb(0x20242C))
                    text {
                        append("One text: ")
                        span("bold") { bold() }
                        append(", ")
                        span("italic") { italic() }
                        append(", ")
                        span("coloured") { textColor(rgb(0xB3261E)) }
                        append(", ")
                        span("underlined") { underline() }
                        append(", ")
                        span("struck out") { lineThrough() }
                        append(", ")
                        span("marked") { bg(rgb(0xFFE08A)) }
                        append(" and ")
                        span("code()") { fontFamily("monospace"); bg(rgb(0xECEEF2)) }
                        append(". It wraps as one paragraph, also in the middle of ")
                        span("a link that is too long for what is left of its line") { textColor(blue); underline() }
                        append(".")
                    }
                    text("abc שלום עולם def, and a part of it in red.") { span(6, 12) { textColor(rgb(0xB3261E)); bold() } }
                    text {
                        append("One line that is cut off at its end, with a ")
                        span("bold") { bold() }
                        append(" word in it.")
                        ellipsis()
                    }
                }
            }
        }
        try {
            window.renderFrame()
            val out = java.io.File("build/text").apply { mkdirs() }
            window.screenshot(java.io.File(out, "styled.png"))
        } finally {
            window.dispose()
        }
    }

    /** A Skia paragraph of [text] that runs right to left, [maxWidth] wide. */
    private fun referenceRtl(text: String, style: TextStyle, maxWidth: Float, ellipsis: Boolean = false): Paragraph {
        val paragraphStyle = ParagraphStyle().apply {
            direction = Direction.RTL
            alignment = when (style.align) {
                TextAlign.Start -> Alignment.START
                TextAlign.Center -> Alignment.CENTER
                TextAlign.End -> Alignment.END
            }
            if (ellipsis) {
                maxLinesCount = 1
                this.ellipsis = "…"
            }
            textStyle = skiaStyle(style)
        }
        val paragraph = ParagraphBuilder(paragraphStyle, fonts).pushStyle(skiaStyle(style)).addText(text).build()
        paragraph.layout(maxWidth)
        return paragraph
    }

    private val rtlTexts = listOf(
        "שלום עולם",
        "זה משפט ארוך יותר בעברית, שנשבר לכמה שורות כשאין לו מספיק מקום.",
        "مرحبا بالعالم، هذا نص عربي طويل يلتف على أكثر من سطر واحد.",
        "Hello world.",
        "English first, then עברית and back to English (really).",
        "שלום world, זה test של mixed text: 1,234.56 ועוד.",
        "המחיר 40 % פחות, רק 1,234 היום!",
        "שורה אחת\nושורה שנייה ארוכה יותר שנשברת\nthird line",
    )

    /**
     * Compares [new] with the paragraph [old] of the same text: lines, where they start, how
     * wide they are and where their ink begins, the height and the pixels. False where the
     * comparison says nothing (a word broken in two, a line without the base font).
     */
    private fun sameAsAParagraph(old: Paragraph, new: ShapedTextLayout, style: TextStyle, width: Float, what: String): Boolean {
        if (breaksAWord(new, width)) return false
        assertEquals(old.lineNumber, new.lineCount, "lines of $what")
        val oldLines = old.lineMetrics
        assertEquals(oldLines.map { it.startIndex }, new.lines.map { it.start }, "line starts of $what")
        for (i in oldLines.indices) {
            assertClose(oldLines[i].width.toFloat(), new.lines[i].visibleWidth, "width of line $i of $what")
            assertClose(oldLines[i].left.toFloat(), new.lines[i].visibleLeft, "left of line $i of $what", within = 0.05f)
        }
        // A paragraph counts the font of a line break too: a line of Hebrew alone before
        // one is a pixel taller there, whichever way the paragraph runs, and all below it
        // lower. Not what this is about.
        val font = SkiaFonts.font(style.fontFamily, style.fontWeight, style.italic)
        if (new.lines.any { line -> line.runs.none { it.font == font } }) return false
        assertEquals(old.height, new.height, "height of $what")
        for (scale in listOf(1f, 1.5f)) {
            val (worst, ink) = compare(old, new, scale)
            assertTrue(ink > 0, "$what drew nothing")
            assertTrue(worst <= tolerance, "$what at scale $scale: a pixel differs by $worst")
        }
        return true
    }

    @Test
    fun aHeartFollowedByTheSelectorIsRed() {
        val base = SkiaFonts.font(null, FontWeight.Normal, false)
        val picture = SkiaFonts.emoji(base, 0x2764) ?: return // no emoji font on this machine
        assertEquals(SkiaFonts.fallback(base, 0x1F600), picture, "from the font of the other emoji")
        val runs = shaped("I \u2764\uFE0F kpui", TextStyle(), 500f).lines[0].runs
        assertEquals(listOf(base, picture, base), runs.map { it.font })
        assertEquals(null, SkiaFonts.emoji(base, 'k'.code))
    }

    @Test
    fun aParagraphFromTheRightTakesTheRoomAndLeavesThePixelsOfASkiaParagraph() {
        // A machine without Hebrew and Arabic fonts draws boxes; there is nothing to check on it.
        val base = SkiaFonts.font(null, FontWeight.Normal, false)
        if (SkiaFonts.fallback(base, 'ש'.code) == null || SkiaFonts.fallback(base, 'م'.code) == null) return
        val looks = listOf(
            TextStyle(direction = TextDirection.Rtl),
            TextStyle(fontSize = 18f, fontWeight = FontWeight.SemiBold, direction = TextDirection.Rtl),
            TextStyle(fontSize = 13f, align = TextAlign.Center, direction = TextDirection.Rtl),
            TextStyle(fontSize = 14f, align = TextAlign.End, direction = TextDirection.Rtl),
        )
        var compared = 0
        for (style in looks) for (text in rtlTexts) for (width in listOf(317.5f, 200f, 120f)) {
            val what = "'$text' at ${style.fontSize} px, aligned ${style.align}, in $width"
            if (sameAsAParagraph(referenceRtl(text, style, width), shaped(text, style, width), style, width, what)) compared++
        }
        assertTrue(compared > looks.size * rtlTexts.size * 3 * 8 / 10, "only $compared paragraphs were compared")
    }

    @Test
    fun wordsFromTheRightInAParagraphFromTheLeftLeaveThePixelsOfASkiaParagraph() {
        // Rule L1 holds in these too: the spaces a line of Hebrew ends in hang off its right end.
        val base = SkiaFonts.font(null, FontWeight.Normal, false)
        if (SkiaFonts.fallback(base, 'ש'.code) == null || SkiaFonts.fallback(base, 'م'.code) == null) return
        val looks = listOf(TextStyle(), TextStyle(fontSize = 13f, align = TextAlign.Center), TextStyle(fontSize = 18f, align = TextAlign.End))
        var compared = 0
        for (style in looks) for (text in rtlTexts) for (width in listOf(317.5f, 200f, 120f)) {
            val what = "'$text' from the left at ${style.fontSize} px, aligned ${style.align}, in $width"
            val old = reference(text, style, width, Int.MAX_VALUE, false)
            if (sameAsAParagraph(old, shaped(text, style, width), style, width, what)) compared++
        }
        assertTrue(compared > looks.size * rtlTexts.size * 3 * 7 / 10, "only $compared paragraphs were compared")
    }

    @Test
    fun aParagraphThatFollowsItsFirstLetterIsTheParagraphOfThatDirection() {
        val base = SkiaFonts.font(null, FontWeight.Normal, false)
        if (SkiaFonts.fallback(base, 'ש'.code) == null || SkiaFonts.fallback(base, 'م'.code) == null) return
        val style = TextStyle(direction = TextDirection.Auto)
        var fromTheRight = 0
        for (text in rtlTexts) for (width in listOf(317.5f, 200f)) {
            // A Skia paragraph has one direction; a text of several paragraphs has one each here.
            if ('\n' in text) continue
            val new = shaped(text, style, width)
            val rtl = new.lines[0].isRtl
            assertEquals(text.first { it.isLetter() } >= '\u0590', rtl, "which way '$text' runs")
            val old = if (rtl) referenceRtl(text, style, width) else reference(text, style, width, Int.MAX_VALUE, false)
            sameAsAParagraph(old, new, style, width, "'$text' by its first letter in $width")
            if (rtl) fromTheRight++
        }
        assertTrue(fromTheRight >= 6, "only $fromTheRight paragraphs ran from the right")
    }

    @Test
    fun aParagraphFromTheRightIsCutOffAtItsLeftEnd() {
        val base = SkiaFonts.font(null, FontWeight.Normal, false)
        if (SkiaFonts.fallback(base, 'ש'.code) == null || SkiaFonts.fallback(base, 'م'.code) == null) return
        val style = TextStyle(direction = TextDirection.Rtl)
        for (text in rtlTexts) for (width in listOf(200f, 120f)) {
            if ('\n' in text) continue
            val new = system.layout(text, style, width, 1, true) as ShapedTextLayout
            val line = new.lines[0]
            if (line.end == text.length) continue
            val what = "'$text' in $width"
            // The dots are the leftmost thing on the line, and the line ends at the right edge.
            val dots = line.runs.indexOfFirst { it.text !== new.text }
            assertEquals(0, dots, "where the ellipsis is among the runs of $what")
            assertClose(line.visibleLeft, line.runX[0], "left end of $what")
            assertClose(width, line.visibleLeft + line.visibleWidth, "right end of $what")
            assertTrue(line.visibleWidth <= width + 0.01f, "$what fits")
        }
    }

    @Test
    fun paragraphsFromTheRightAsAPicture() {
        val line = rgb(0xD0D5DD)
        val window = HeadlessWindow(340, 420, 2f) {
            object : View() {
                var name by state("שלום עולם")
                var note by state("הערה ארוכה יותר, with a few English words, שנשברת לשתי שורות.\nושורה שנייה.")
                override fun render(): Element = div {
                    size(340.px, 420.px); bg(Color.White); p(12.px); flex(); col(); gap(10.px); textSize(14.px); textColor(rgb(0x20242C))
                    div {
                        col(); gap(8.px); p(8.px); border(1.px, line); textDirection(TextDirection.Rtl)
                        text("זה משפט ארוך יותר בעברית, with English words in it, שנשבר לכמה שורות (really).")
                        text("مرحبا بالعالم، هذا نص عربي طويل يلتف على أكثر من سطر واحد.")
                        text("המחיר 40 % פחות, רק 1,234 היום ולא יותר מזה בשום מקרה!") { ellipsis() }
                        text("סוף הפסקה משמאל") { textEnd(); underline() }
                    }
                    div {
                        col(); gap(8.px); p(8.px); border(1.px, line); textDirection(TextDirection.Auto)
                        text("Each paragraph by its first letter:\nשלום, this one starts at the right.\nAnd this one at the left again.")
                    }
                    div {
                        p(6.px); border(1.px, line)
                        textInput(name, { name = it }) { id("name"); textDirection(TextDirection.Rtl) }
                    }
                    div {
                        p(6.px); border(1.px, line); textDirection(TextDirection.Rtl)
                        textArea(note, { note = it }) { id("note") }
                    }
                }
            }
        }
        try {
            // The caret in the area, after "הערה" on its first line, and that word selected.
            window.click("note")
            window.window.keyDown(Keys.Home, Modifiers(control = true))
            repeat(4) { window.window.keyDown(Keys.Left, Modifiers(shift = true)) }
            window.renderFrame()
            val out = java.io.File("build/text").apply { mkdirs() }
            window.screenshot(java.io.File(out, "direction.png"))
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aStretchThatTakesClicksAsAPicture() {
        val blue = rgb(0x2F6FEB)
        var opened = 0
        val window = HeadlessWindow(300, 110, 2f) {
            object : View() {
                override fun render(): Element = div {
                    size(300.px, 110.px); bg(Color.White); p(12.px); flex(); col(); gap(10.px); textSize(14.px); textColor(rgb(0x20242C))
                    text {
                        append("Updates come with the app. See ")
                        span("what is new in this version") { id("news"); textColor(blue); underline(); onClick { opened++ } }
                        append(" or ")
                        span("turn them off") { id("off"); textColor(blue); underline(); onClick { } }
                        append(".")
                    }
                }
            }
        }
        try {
            window.renderFrame()
            // The first link is on two lines; found once, and a click on either part opens it.
            val first = window.boundsOf("news")
            window.click("news")
            window.click(14f, first.bottom + 8f)
            assertEquals(2, opened)
            window.click(14f, first.y + 2f)
            assertEquals(2, opened, "the start of its first line is not the link")
            window.window.keyDown(Keys.Tab)
            window.renderFrame()
            val out = java.io.File("build/text").apply { mkdirs() }
            window.screenshot(java.io.File(out, "link.png"))
        } finally {
            window.dispose()
        }
    }

    @Test
    fun spacesWhereAParagraphEndsTakeRoomAndLeaveThePixelsOfASkiaParagraph() {
        val spaced = listOf("    ", "    indented code", "trailing spaces   ", "two  \nlines   ", "wraps here   and there   ")
        // Alignment goes by what is visible, and so does the line through the text. (Not the one
        // under it: a paragraph puts that a fraction of a pixel elsewhere, spaces or not.)
        val aligned = styles + listOf(
            TextStyle(fontSize = 14f, align = TextAlign.Center, strikethrough = true),
            TextStyle(fontSize = 14f, align = TextAlign.End),
        )
        for (style in aligned) for (text in spaced) {
            val what = "'$text' in $style"
            // On one line they count, as they do in the widest width of a paragraph.
            val old = reference(text, style, Float.POSITIVE_INFINITY, Int.MAX_VALUE, false)
            val new = shaped(text, style)
            assertClose(old.maxIntrinsicWidth, new.maxIntrinsicWidth, "widest width of $what")
            assertClose(new.maxIntrinsicWidth, new.width, "width of $what")
            // A line of nothing but spaces was the one place where a paragraph counted them.
            if (text.isBlank()) assertClose(old.longestLine, new.width, "width of $what")
            // Where lines are wrapped and aligned, glyphs and lines are where they were.
            for (width in listOf(317.5f, 120f)) {
                val (worst, _) = compare(reference(text, style, width, Int.MAX_VALUE, false), shaped(text, style, width), 1f)
                assertTrue(worst <= tolerance, "$what in $width: a pixel differs by $worst")
            }
        }
    }

    @Test
    fun anIndentationPushesTheTextBesideItInPixels() {
        // The first column with ink in a picture of [root].
        fun firstInk(root: () -> Element): Int {
            val window = HeadlessWindow(120, 24) { object : View() { override fun render() = root() } }
            val bitmap = Bitmap.makeFromImage(Image.makeFromEncoded(window.renderPng()))
            window.dispose()
            for (x in 0 until bitmap.width) for (y in 0 until bitmap.height) {
                if (bitmap.getColor(x, y) != 0xFFFFFFFF.toInt()) return x
            }
            return -1
        }
        // A line of code as an editor builds it, the indentation a text of its own, against
        // the same characters in one text. The box of the indentation is rounded up to a pixel.
        val apart = firstInk {
            div { row(); textSize(14.px); fontFamily("monospace"); text("    ") { flexNone() }; text("val") { flexNone() } }
        }
        val together = firstInk { div { textSize(14.px); fontFamily("monospace"); text("    val") } }
        assertTrue(together > 20, "four spaces are wider than $together px")
        assertTrue(apart - together in 0..1, "'val' starts at $apart px after an indentation, at $together px in one text")
    }

    @Test
    fun monospaceIsAFontOfOneWidthOnEverySystem() {
        // Windows and macOS do not know the name; the system's UI font stood in for it there.
        val style = TextStyle(fontSize = 14f, fontFamily = "monospace")
        val narrow = shaped("iiii", style).width
        val wide = shaped("MMMM", style).width
        assertClose(narrow, wide, "width of 'iiii' and of 'MMMM' in monospace")
    }

    @Test
    fun aTextShadowDarkensAroundWhiteTextInPixels() {
        // White text on white: without a shadow nothing shows, with one a blurred grey
        // spreads beyond the glyphs, darkest under them and fading out.
        fun darkest(shadow: Boolean): Pair<Int, Int> {
            val window = HeadlessWindow(80, 40) {
                object : View() {
                    override fun render() = div {
                        bg(Color.White); size(80.px, 40.px); p(10.px); textColor(Color.White); textSize(16.px)
                        if (shadow) textShadow(Color.Black, 4.px, offsetY = 2.px)
                        text("Hi")
                    }
                }
            }
            val bitmap = Bitmap.makeFromImage(Image.makeFromEncoded(window.renderPng()))
            window.dispose()
            var min = 255
            var inked = 0
            for (x in 0 until bitmap.width) for (y in 0 until bitmap.height) {
                val red = (bitmap.getColor(x, y) shr 16) and 0xFF
                min = minOf(min, red)
                if (red < 250) inked++
            }
            return min to inked
        }
        assertEquals(255 to 0, darkest(false))
        val (min, inked) = darkest(true)
        assertTrue(min < 200, "the shadow is dark enough to see, darkest $min")
        assertTrue(inked > 150, "and blurred over more than the glyphs, $inked pixels")
    }

    @Test
    fun emptyTextHasTheHeightOfALineAndNoWidth() {
        for (style in styles) {
            val new = shaped("", style)
            // Of a line in its own font. A Skia paragraph without text measured some default
            // font instead, which made an empty text 3 px lower than its neighbours at 14 px.
            assertEquals(shaped("Ag", style).height, new.height)
            assertEquals(0f, new.width)
            assertEquals(0f, new.maxIntrinsicWidth)
            assertEquals(0f, new.caretX(0))
        }
    }

    /** Whether the fonts of this machine have a glyph for every character of [text]. */
    private fun covered(layout: ShapedTextLayout) =
        layout.lines.all { line -> line.runs.all { run -> run.glyphs.none { it == 0 } } }

    @Test
    fun hebrewRunsRightToLeftBetweenLatinText() {
        val text = "abc אבג def"
        val layout = shaped(text, TextStyle())
        // A machine without a Hebrew font draws boxes; there is nothing to check on it.
        if (!covered(layout)) return
        val runs = layout.lines[0].runs
        val hebrew = runs.single { it.isRtl }
        assertEquals(4, hebrew.start)
        assertEquals(7, hebrew.end)
        // Its glyphs are in the order they are drawn in: the last character first.
        assertEquals(listOf(6, 5, 4), hebrew.clusters.toList())
        // The caret before its first character is at its right end, the one after its last at its left.
        assertTrue(layout.caretX(4) > layout.caretX(5))
        assertTrue(layout.caretX(5) > layout.caretX(6))
        val left = layout.lines[0].runX[runs.indexOf(hebrew)]
        assertClose(left + hebrew.advance, layout.caretX(4), "the caret before the Hebrew word")
        // And a click finds the character that is drawn there.
        val middle = (layout.caretX(5) + layout.caretX(6)) / 2f
        assertTrue(layout.offsetAt(middle + 0.5f, 2f) == 5 && layout.offsetAt(middle - 0.5f, 2f) == 6)
        // The same as a Skia paragraph makes of it.
        val old = reference(text, TextStyle(), Float.POSITIVE_INFINITY, Int.MAX_VALUE, false)
        assertClose(old.longestLine, layout.width, "width")
    }

    @Test
    fun aSelectionFromLatinIntoHebrewIsTwoBoxes() {
        val layout = shaped("abc אבג def", TextStyle())
        if (!covered(layout)) return
        // From "c" to the first Hebrew letter: "c " where the Latin ends, which is the left edge
        // of the Hebrew word, and "א" at its right end, which is where it starts.
        val runs = layout.lines[0].runs
        val hebrewLeft = layout.lines[0].runX[runs.indexOf(runs.single { it.isRtl })]
        val boxes = layout.selectionBoxes(2, 5).toList()
        assertEquals(8, boxes.size)
        assertClose(layout.caretX(2), boxes[0], "left of c")
        assertClose(hebrewLeft - layout.caretX(2), boxes[2], "width of 'c '")
        assertClose(layout.caretX(5), boxes[4], "left of the first Hebrew letter")
        assertClose(layout.caretX(4) - layout.caretX(5), boxes[6], "width of the first Hebrew letter")
        assertTrue(boxes[4] > boxes[0] + boxes[2], "the two boxes do not touch")
        // The whole text is one box as wide as the line.
        val all = layout.selectionBoxes(0, 11).toList()
        assertEquals(4, all.size)
        assertClose(layout.width, all[2], "the whole line")
        assertEquals(layout.height, all[3])
    }

    @Test
    fun theCaretWalksAcrossHebrewByWhatIsOnScreen() {
        val text = "abc אבג def"
        val layout = shaped(text, TextStyle())
        if (!covered(layout)) return
        fun walk(from: Caret, rightward: Boolean): List<Caret> {
            val seen = arrayListOf(from)
            while (true) {
                val next = layout.moveCaret(seen.last(), rightward)
                if (next == seen.last()) return seen
                seen.add(next)
            }
        }
        val right = walk(Caret(0, upstream = true), rightward = true)
        val xs = right.map { layout.caretX(it) }
        // Every step goes right, and the walk ends at the right end of the line.
        for (i in 1 until xs.size) assertTrue(xs[i] > xs[i - 1], "step $i of ${right.map { it.offset }} goes left")
        assertClose(layout.width, xs.last(), "the end of the walk")
        // Each place between two letters comes once: 11 characters and two ends make 12 places,
        // and the two places where the Hebrew word meets the Latin have two offsets each.
        assertEquals(12, right.size)
        // Inside the Hebrew word the offsets count down.
        val offsets = right.map { it.offset }
        assertTrue(offsets.windowed(2).any { (a, b) -> a == 6 && b == 5 }, "offsets $offsets")
        // The way back passes the same places.
        val left = walk(right.last(), rightward = false).map { layout.caretX(it) }
        assertEquals(xs.size, left.size)
        for (i in xs.indices) assertClose(xs[i], left[left.size - 1 - i], "place $i on the way back")
    }

    @Test
    fun theCaretPassesAnAccentedLetterAndAnEmojiInOneStep() {
        // A decomposed "é", a family of three and a flag, with spaces between.
        val text = "e\u0301 👨\u200D👩\u200D👧 🇦🇹."
        val layout = shaped(text, TextStyle())
        if (!covered(layout)) return
        val seen = arrayListOf(Caret(0))
        while (true) {
            val next = layout.moveCaret(seen.last(), rightward = true)
            if (next == seen.last()) break
            seen.add(next)
        }
        assertEquals(listOf(0, 2, 3, 11, 12, 16, 17), seen.map { it.offset })
        val xs = seen.map { layout.caretX(it) }
        for (i in 1 until xs.size) assertTrue(xs[i] > xs[i - 1], "step $i goes on to the right: $xs")
        // A click anywhere puts the caret at an end of a character, never inside one.
        var x = 0f
        while (x < layout.width) {
            val offset = layout.caretAt(x, 1f).offset
            assertTrue(Graphemes.isBoundary(text, offset), "a click at $x gives $offset")
            x += 1f
        }
    }

    @Test
    fun charactersTheFontLacksComeFromAnotherOne() {
        val primary = SkiaFonts.font(null, FontWeight.Normal, false)
        for (text in listOf("a 日本語 b", "a 😀 b", "a אבג b", "a مرحبا b")) {
            val layout = shaped(text, TextStyle())
            if (!covered(layout)) continue
            val runs = layout.lines[0].runs
            if (runs.all { it.font == primary }) continue
            assertEquals(primary, runs.minBy { it.start }.font, "the Latin start of '$text'")
            val other = runs.first { it.font != primary }
            assertNotEquals(primary, other.font)
            assertTrue(other.advance > 0f)
            // Together the runs cover the text without a gap.
            assertEquals(text.length, runs.sumOf { it.end - it.start }, "characters of '$text'")
            // Within a pixel of the paragraph: the two do not agree on which font the space
            // next to a borrowed character comes from.
            val old = reference(text, TextStyle(), Float.POSITIVE_INFINITY, Int.MAX_VALUE, false)
            assertTrue(abs(old.longestLine - layout.width) < 1f, "width of '$text'")
        }
    }

    private companion object {
        val FAMILIES = arrayOf("Inter", "Noto Sans", "Segoe UI", "Helvetica Neue", "Roboto", "sans-serif")
        val GENERIC = mapOf(
            "monospace" to arrayOf("Cascadia Mono", "Consolas", "Menlo", "Monaco", "DejaVu Sans Mono", "Courier New"),
        )
    }
}
