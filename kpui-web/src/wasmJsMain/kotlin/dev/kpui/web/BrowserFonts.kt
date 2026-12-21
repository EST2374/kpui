@file:OptIn(UnsafeWasmMemoryApi::class)

package dev.kpui.web

import dev.kpui.FontId
import dev.kpui.FontMetrics
import dev.kpui.gpu.GlyphBitmap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.wasm.unsafe.Pointer
import kotlin.wasm.unsafe.UnsafeWasmMemoryApi
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/**
 * The browser's own fonts, for the characters that no font a page registered has: an emoji
 * newer than the page's emoji font, a script it did not think of, a symbol someone types. A
 * page cannot read the fonts of the machine, but it can have a 2D canvas measure and draw text
 * in them, with the browser's own fallback across them. So each grapheme cluster of such text
 * is a glyph of its own: its advance is what the canvas measures, its pixels what the canvas
 * draws, in black for text (whose alpha is the coverage that kpui's text colour fills) or in
 * colour where the browser drew an emoji.
 *
 * What this gives up, against a font the page brings: kerning and joining between clusters
 * (Arabic letters stand in their isolated forms, as each cluster is drawn alone), the hinting
 * that makes kpui's text match the desktop's pixel for pixel, and an answer to whether the
 * browser has the character at all (a canvas cannot say; a missing one is drawn as the browser
 * draws it, usually a box). A page that shows a script should bring a font for it.
 *
 * A face here is a style (family, weight, slant) that the browser resolves; its glyphs are
 * shared by all of them and number at most [MAX_GLYPHS].
 */
internal class BrowserFonts {
    class Style(val family: String, val weight: Int, val italic: Boolean)

    private val styles = ArrayList<Style>()
    private val styleIds = HashMap<Triple<String, Int, Boolean>, FontId>()

    /** The grapheme clusters met so far; a glyph id is an index here. 0 stands for none. */
    private val graphemes = arrayListOf("")
    private val glyphIds = HashMap<String, Int>()

    private val advances = HashMap<Long, Float>()
    private val metrics = HashMap<Long, FontMetrics>()

    /** The canvas that measures and draws; made on first use. */
    private val canvas: JsAny by lazy { jsGlyphCanvas() }

    /** Whether the browser can do this here: a 2D canvas, as every browser and worker has. */
    val available: Boolean by lazy { jsHasCanvas() }

    fun isBrowser(font: FontId): Boolean = font.value >= FIRST

    /** The face for text in [family], [weight] and [italic] that the browser resolves. */
    fun font(family: String, weight: Int, italic: Boolean): FontId = styleIds.getOrPut(Triple(family, weight, italic)) {
        styles.add(Style(family, weight, italic))
        FontId(FIRST + styles.size - 1)
    }

    fun style(font: FontId): Style = styles[font.value - FIRST]

    /** The glyph that stands for [grapheme], or 0 once [MAX_GLYPHS] are taken. */
    fun glyph(grapheme: String): Int {
        glyphIds[grapheme]?.let { return it }
        if (graphemes.size > MAX_GLYPHS) return 0
        graphemes.add(grapheme)
        return (graphemes.size - 1).also { glyphIds[grapheme] = it }
    }

    fun grapheme(glyph: Int): String = graphemes.getOrElse(glyph) { "" }

    /** The CSS font of [font] at [size] pixels: the page's family first, then the browser's sans-serif with its fallbacks. */
    fun css(font: FontId, size: Float): String {
        val style = style(font)
        val family = style.family.replace("\"", "")
        return (if (style.italic) "italic " else "") + "${style.weight} ${size}px \"$family\", system-ui, sans-serif"
    }

    /** How far [glyph] moves the pen at [size] pixels. */
    fun advance(font: FontId, glyph: Int, size: Float): Float {
        if (glyph == 0) return 0f
        val key = (font.value.toLong() shl 48) or (glyph.toLong() shl 24) or ((size * 8f).roundToInt().toLong() and 0xFFFFFF)
        return advances.getOrPut(key) { jsMeasureWidth(canvas, css(font, size), grapheme(glyph)).toFloat() }
    }

    /**
     * The face's lines at [size], from what the canvas says of the font's box. The lines of
     * text drawn and underlines come from the page's own font, which the text starts with
     * (see `ShapedText`); these only make a line tall enough for what the browser draws.
     */
    fun metrics(font: FontId, size: Float): FontMetrics = metrics.getOrPut((font.value.toLong() shl 32) or size.toRawBits().toLong()) {
        val box = jsFontBox(canvas, css(font, size))
        val thickness = size / 14f
        FontMetrics(
            ascent = jsNumber(box, 0).toFloat(),
            descent = jsNumber(box, 1).toFloat(),
            leading = 0f,
            underlineOffset = thickness,
            strikeoutOffset = -size * 0.25f,
            lineThickness = thickness,
            strikeoutThickness = thickness,
        )
    }

    /**
     * Splits [text] from [from] to [to] into grapheme clusters, as the browser's `Intl.Segmenter`
     * finds them, and returns where each ends; where there is none, at every character with what
     * joins it (marks, joiners, variation selectors, skin tones, a surrogate's second half).
     */
    fun clusters(text: String, from: Int, to: Int): IntArray {
        val ends = jsGraphemeEnds(text.substring(from, to))
        if (ends != null) return IntArray(jsLength(ends)) { from + jsInt(ends, it) }
        val out = ArrayList<Int>()
        var i = from
        while (i < to) {
            var next = step(text, i, to)
            // What joins on, and after a zero-width joiner the character it joins.
            while (next < to && (joins(text, next, to) || text[next - 1].code == 0x200D)) next = step(text, next, to)
            out.add(next)
            i = next
        }
        return out.toIntArray()
    }

    /** Where the character at [at] ends: after both halves of a surrogate pair. */
    private fun step(text: String, at: Int, to: Int): Int =
        at + if (text[at].isHighSurrogate() && at + 1 < to && text[at + 1].isLowSurrogate()) 2 else 1

    private fun joins(text: String, at: Int, to: Int): Boolean {
        val c = text[at]
        val codePoint = if (c.isHighSurrogate() && at + 1 < to) 0x10000 + ((c.code - 0xD800) shl 10) + (text[at + 1].code - 0xDC00) else c.code
        if (codePoint == 0x200D || codePoint in 0xFE00..0xFE0F || codePoint in 0x1F3FB..0x1F3FF || codePoint in 0xE0020..0xE007F) return true
        if (codePoint > 0xFFFF) return false
        val category = c.category
        return category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK ||
            category == CharCategory.ENCLOSING_MARK
    }

    /**
     * Draws [glyph] at [size] pixels into [into], its origin [subpixelX] right of a pixel's
     * left edge: in black, kept as coverage, unless the browser drew it in colour (an emoji),
     * which is kept as it is, premultiplied. Returns false if it has no pixels.
     */
    fun rasterize(font: FontId, glyph: Int, size: Float, subpixelX: Float, into: GlyphBitmap): Boolean {
        val text = grapheme(glyph)
        if (text.isEmpty()) return false
        val css = css(font, size)
        val box = jsInkBox(canvas, css, text)
        // The ink as the canvas measures it, with room around it: the measures of emoji and
        // of marks that stand out of their box are not always exact.
        val pad = 2 + ceil(size / 8f).toInt()
        val left = ceil(jsNumber(box, 0)).toInt() + pad
        val right = ceil(jsNumber(box, 1)).toInt() + pad
        val ascent = ceil(jsNumber(box, 2)).toInt() + pad
        val descent = ceil(jsNumber(box, 3)).toInt() + pad
        val width = left + right + 1
        val height = ascent + descent
        if (width <= 0 || height <= 0 || width > MAX_SIDE || height > MAX_SIDE) return false
        val size4 = width * height * 4
        val rgba = ByteArray(size4)
        withScopedMemoryAllocator { allocator ->
            val at = allocator.allocate(size4)
            jsDrawGlyph(wasmMemory, at.address.toInt(), canvas, css, text, width, height, left + subpixelX.toDouble(), ascent.toDouble())
            var p: Pointer = at
            for (i in 0 until size4) {
                rgba[i] = p.loadByte()
                p += 1
            }
        }
        // The ink's own rectangle: what the canvas left empty around it is cut off.
        var x0 = width
        var x1 = -1
        var y0 = height
        var y1 = -1
        var color = false
        for (y in 0 until height) for (x in 0 until width) {
            val i = 4 * (y * width + x)
            val alpha = rgba[i + 3].toInt() and 0xFF
            if (alpha == 0) continue
            if (x < x0) x0 = x
            if (x > x1) x1 = x
            if (y < y0) y0 = y
            if (y > y1) y1 = y
            // Black text is black in every pixel, with any alpha; anything else is colour.
            if (!color && ((rgba[i].toInt() and 0xFF) > GREY || (rgba[i + 1].toInt() and 0xFF) > GREY || (rgba[i + 2].toInt() and 0xFF) > GREY)) color = true
        }
        if (x1 < x0 || y1 < y0) return false
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        into.reset(w, h, color)
        into.left = x0 - left
        into.top = y0 - ascent
        for (y in 0 until h) for (x in 0 until w) {
            val i = 4 * ((y + y0) * width + x + x0)
            val alpha = rgba[i + 3].toInt() and 0xFF
            if (color) {
                // The canvas gives colours straight; the atlas keeps them premultiplied.
                val o = 4 * (y * w + x)
                for (c in 0 until 3) into.pixels[o + c] = (((rgba[i + c].toInt() and 0xFF) * alpha + 127) / 255).toByte()
                into.pixels[o + 3] = alpha.toByte()
            } else {
                into.pixels[y * w + x] = alpha.toByte()
            }
        }
        return true
    }

    companion object {
        /** Font ids from here on are the browser's; below are the faces a page registered. */
        const val FIRST = 1 shl 16

        /** Glyph ids are 16 bits in the atlas's keys. */
        const val MAX_GLYPHS = 0xFFFF

        /** No glyph is drawn larger than this, in pixels on a side. */
        private const val MAX_SIDE = 1024

        /** How bright a channel of black text may come out, for a canvas that dithers or blends. */
        private const val GREY = 8
    }
}

private fun jsHasCanvas(): Boolean = js(
    "typeof OffscreenCanvas !== 'undefined' || (typeof document !== 'undefined' && !!document.createElement('canvas').getContext)",
)

private fun jsGlyphCanvas(): JsAny = js(
    """(() => {
        const canvas = typeof OffscreenCanvas !== 'undefined' ? new OffscreenCanvas(64, 64) : document.createElement('canvas');
        return canvas.getContext('2d', { willReadFrequently: true });
    })()""",
)

private fun jsNumber(array: JsAny, index: Int): Double = js("array[index]")

private fun jsMeasureWidth(context: JsAny, font: String, text: String): Double = js(
    "(() => { context.font = font; return context.measureText(text).width; })()",
)

/** The font's ascent and descent at its size, from the canvas's measure of its box. */
private fun jsFontBox(context: JsAny, font: String): JsAny = js(
    """(() => {
        context.font = font;
        const m = context.measureText('Hg');
        const ascent = m.fontBoundingBoxAscent ?? m.actualBoundingBoxAscent;
        const descent = m.fontBoundingBoxDescent ?? m.actualBoundingBoxDescent;
        return [ascent, descent];
    })()""",
)

/** How far the ink of [text] reaches left, right, up and down of its origin. */
private fun jsInkBox(context: JsAny, font: String, text: String): JsAny = js(
    """(() => {
        context.font = font;
        const m = context.measureText(text);
        return [Math.max(0, m.actualBoundingBoxLeft), Math.max(0, m.actualBoundingBoxRight, m.width),
            Math.max(0, m.actualBoundingBoxAscent), Math.max(0, m.actualBoundingBoxDescent)];
    })()""",
)

/** Draws [text] in black with its origin at ([x], [y]) on a clear canvas of [width] × [height] and copies its pixels to [address]. */
private fun jsDrawGlyph(
    memory: JsAny, address: Int, context: JsAny, font: String, text: String, width: Int, height: Int, x: Double, y: Double,
) {
    js(
        """{
            const canvas = context.canvas;
            if (canvas.width < width || canvas.height < height) {
                canvas.width = Math.max(canvas.width, width);
                canvas.height = Math.max(canvas.height, height);
            }
            context.clearRect(0, 0, width, height);
            context.font = font;
            context.textBaseline = 'alphabetic';
            context.textAlign = 'left';
            context.fillStyle = '#000';
            context.fillText(text, x, y);
            new Uint8Array(memory.buffer, address, width * height * 4).set(context.getImageData(0, 0, width, height).data);
        }""",
    )
}

/** Where each grapheme cluster of [text] ends, or null where the browser has no `Intl.Segmenter`. */
private fun jsGraphemeEnds(text: String): JsAny? = js(
    """(() => {
        if (typeof Intl === 'undefined' || !Intl.Segmenter) return null;
        const ends = [];
        for (const s of new Intl.Segmenter(undefined, { granularity: 'grapheme' }).segment(text)) ends.push(s.index + s.segment.length);
        return ends;
    })()""",
)
