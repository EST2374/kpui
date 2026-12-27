package dev.kpui.web

import dev.kpui.FontId
import dev.kpui.FontMetrics
import dev.kpui.FontSystem
import dev.kpui.FontWeight
import kotlinx.coroutines.await
import kotlin.math.abs
import kotlin.math.max

/**
 * The fonts of a page. A browser does not let a page list or read the system's fonts, so a page
 * brings its own and registers them here ([register], [load]): a text face in the weights it
 * uses and faces for the scripts it shows beyond it. A face is known by the family, weight and
 * slant written in the font file.
 *
 * The family `monospace` is, unless one of that name was registered, the first family of fixed
 * width, as its file says. Styles that name no family, or one that was not registered, get the
 * first of [defaultFamilies] that was, else the family registered first. A family without the weight or
 * slant asked for gets the closest one, as CSS picks it, and a bold or italic made from it as
 * Skia makes one ([embolden][Face.embolden], [slant][Face.slant]). A character a face lacks comes
 * from the first registered family that has it, in the closest style; an emoji from a colour face
 * where there is one. One that no registered face has comes from the browser's own fonts, as
 * the browser draws it on a 2D canvas, unless [browserFallback] is turned off: the text a
 * person types (an emoji, a name in another script) is not known when the page picks its fonts.
 */
class WebFonts : FontSystem {
    internal class Face(
        val file: dev.kpui.web.Face,
        /** HarfBuzz's font for the file, shared by the synthetic styles made from it. */
        val font: Font,
        val family: String,
        val weight: Int,
        val italic: Boolean,
        val upem: Int,
        val color: Boolean,
        /** A bold or italic that the family lacks, made from this face as Skia does. */
        val embolden: Boolean = false,
        val slant: Boolean = false,
        /** The face this one is made from, or itself. */
        val base: Int,
        /** How its glyphs are hinted; shared with the styles made from it. */
        val hints: FaceHinting = FaceHinting(upem, { font.glyph(it)?.toDouble()?.toInt() ?: 0 }, { outline(font, upem, it) }),
    ) {
        var latin: BooleanArray? = null

        private val cblc by lazy { Table(file.referenceTable("CBLC")?.let { jsCopy(it) }) }

        /** The `CBLC` record of the largest bitmap strike, or -1: the one HarfBuzz takes the PNGs from. */
        private val strike: Int by lazy {
            // Header: version (4), numSizes (4); then BitmapSize records of 48 bytes, ppemY at 45.
            if (cblc.size < 8) return@lazy -1
            var best = -1
            for (i in 0 until cblc.u32(4)) {
                val at = 8 + 48 * i
                if (at + 48 > cblc.size) break
                if (best < 0 || cblc.u8(at + 45) > cblc.u8(best + 45)) best = at
            }
            best
        }

        /** Whether it is text of one width: `isFixedPitch` of the `post` table, which emoji fonts without letters set too. */
        val fixedWidth: Boolean by lazy {
            Table(file.referenceTable("post")).let { it.size >= 16 && it.u32(12) != 0 } && covers('a'.code)
        }

        /** The size in pixels per em of the bitmap strike, or 0. */
        val strikePpem: Int get() = if (strike < 0) 0 else cblc.u8(strike + 45)

        /**
         * Where [glyph]'s bitmap begins in the strike's pixels, right of and above the origin
         * (`horiBearingX`, `horiBearingY` of its glyph metrics), or null if it has none.
         */
        fun bitmapBearings(glyph: Int): Pair<Int, Int>? {
            if (strike < 0) return null
            val arrayOffset = cblc.u32(strike)
            for (i in 0 until cblc.u32(strike + 8)) {
                val entry = arrayOffset + 8 * i
                // The count is the file's word: a damaged one had this look at two thousand
                // million records that the table does not have.
                if (entry < 0 || entry + 8 > cblc.size) break
                val first = cblc.u16(entry)
                val last = cblc.u16(entry + 2)
                if (glyph !in first..last) continue
                val sub = arrayOffset + cblc.u32(entry + 4)
                val indexFormat = cblc.u16(sub)
                val imageFormat = cblc.u16(sub + 2)
                val imageData = cblc.u32(sub + 4)
                val k = glyph - first
                val offset = when (indexFormat) {
                    1 -> imageData + cblc.u32(sub + 8 + 4 * k)
                    3 -> imageData + cblc.u16(sub + 8 + 2 * k)
                    // Fixed size, big metrics in the index (formats 2 and 5).
                    2, 5 -> return cblc.s8(sub + 12 + 2) to cblc.s8(sub + 12 + 3)
                    else -> return null
                }
                val cbdt = Table(file.referenceTable("CBDT"))
                return when (imageFormat) {
                    // Small metrics: height, width, bearingX, bearingY, advance; big ones start alike.
                    17, 18 -> cbdt.s8(offset + 2) to cbdt.s8(offset + 3)
                    else -> null
                }
            }
            return null
        }

        /** The structure of the face's `CFF ` table, if it has one: FreeType hints its glyphs with their own hints. */
        private val cff: CffFont? by lazy { Table(file.referenceTable("CFF ")).let { if (it.size > 0) CffFont.read(it, upem) else null } }

        /**
         * [glyph] hinted for [size] pixels from the hints in a CFF face ([hintCff]), in pixels with y
         * upwards, or null if the face is not CFF or the glyph's charstring is broken.
         */
        fun cffOutline(glyph: Int, size: Float): Outline? {
            val cff = cff ?: return null
            // A view of HarfBuzz's memory, read through before HarfBuzz is called again.
            return hintCff(cff, Table(file.referenceTable("CFF ")), glyph, size)
        }

        /** The outline of [codePoint]'s glyph in font units, or null if the face lacks it. */
        fun outline(codePoint: Int): Outline? = outline(font, upem, codePoint)

        fun covers(codePoint: Int): Boolean {
            val glyph = font.glyph(codePoint)?.toDouble()?.toInt() ?: 0
            return glyph != 0
        }
    }

    private val faces = ArrayList<Face>()
    private val requested = HashMap<Request, FontId>()
    private val synthetic = HashMap<Triple<Int, Boolean, Boolean>, FontId>()
    private val fallbacks = HashMap<Long, FontId?>()
    private val emoji = HashMap<Long, FontId?>()
    private val coverage = HashMap<Long, Boolean>()
    private val metrics = HashMap<Long, FontMetrics>()

    /** The browser's own fonts, for what no registered face has. */
    internal val browser = BrowserFonts()

    /**
     * Whether a character that no registered face has is drawn in the browser's own fonts,
     * through a 2D canvas: without kerning or joining between grapheme clusters, unhinted, and
     * as the browser draws a character it lacks too (often a box). Off, such a character is
     * the box of the page's own font, as on the desktop when no font of the system has it.
     */
    var browserFallback: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            fallbacks.clear()
            emoji.clear()
        }

    private data class Request(val family: String?, val weight: Int, val italic: Boolean)

    /** Tried in this order when a style names no family, or one that was not registered (as on the JVM). */
    val defaultFamilies = listOf("Inter", "Noto Sans", "Segoe UI", "Helvetica Neue", "Roboto")

    /** The families registered so far, in the order of registration. */
    val families: List<String> get() = faces.filter { it.base == faces.indexOf(it) }.map { it.family }.distinct()

    /**
     * Adds the face at [index] of a font file (an `ArrayBuffer` or `Uint8Array` of TrueType or
     * OpenType, or a collection of them) and returns its id. Fonts registered earlier come
     * first when a fallback for a character is looked for.
     */
    fun register(data: JsAny, index: Int = 0): FontId {
        val file = Face(Blob(data), index)
        val font = Font(file)
        val os2 = Table(file.referenceTable("OS/2"))
        val weight = os2.u16(4).takeIf { it in 1..1000 } ?: 400
        // fsSelection: bit 0 italic, bit 9 oblique.
        val selection = os2.u16(62)
        val italic = selection and 1 != 0 || selection and 0x200 != 0
        val family = file.getName(16, "en").ifEmpty { file.getName(1, "en") }.ifEmpty { "Font ${faces.size}" }
        val id = faces.size
        faces.add(Face(file, font, family, weight, italic, file.upem.takeIf { it > 0 } ?: 1000, file.hasColorPng(), base = id))
        requested.clear()
        fallbacks.clear()
        emoji.clear()
        return FontId(id)
    }

    /** [register] for the bytes of a font file. */
    fun register(bytes: ByteArray, index: Int = 0): FontId = register(bytes.toUint8Array(), index)

    /** Fetches the font file at [url] and registers its face at [index]. */
    suspend fun load(url: String, index: Int = 0): FontId = register(jsFetchBytes(url).await<JsAny>(), index)

    internal fun face(id: FontId): Face = faces[id.value]

    /** Whether [id] is one of the browser's own fonts ([browser]), which has no [Face]. */
    internal fun isBrowser(id: FontId): Boolean = browser.isBrowser(id)

    override fun font(family: String?, weight: FontWeight, italic: Boolean): FontId =
        requested.getOrPut(Request(family, weight.value, italic)) {
            check(faces.isNotEmpty()) { "No fonts registered: call WebFonts.register or load first" }
            val known = families
            val name = family?.let { wanted -> known.firstOrNull { it.equals(wanted, ignoreCase = true) } }
                ?: (if (family.equals("monospace", ignoreCase = true)) faces.firstOrNull { it.fixedWidth }?.family else null)
                ?: defaultFamilies.firstNotNullOfOrNull { wanted -> known.firstOrNull { it.equals(wanted, ignoreCase = true) } }
                ?: known.first()
            styled(closest(name, weight.value, italic), weight.value, italic)
        }

    /** The face of [family] that CSS would pick for [weight] and [italic]. */
    private fun closest(family: String, weight: Int, italic: Boolean): Int {
        var best = -1
        for (i in faces.indices) {
            val face = faces[i]
            if (face.base != i || face.family != family) continue
            if (best < 0 || better(face, faces[best], weight, italic)) best = i
        }
        return best
    }

    /**
     * Whether [a] fits [weight] and [italic] better than [b]: the slant first, then the weight
     * as CSS orders it (from 400 to 500 the next heavier up to 500 first; above 500 heavier
     * ones first; below 400 lighter ones first).
     */
    private fun better(a: Face, b: Face, weight: Int, italic: Boolean): Boolean {
        if ((a.italic == italic) != (b.italic == italic)) return a.italic == italic
        return weightRank(a.weight, weight) < weightRank(b.weight, weight)
    }

    private fun weightRank(actual: Int, wanted: Int): Int {
        val distance = abs(actual - wanted)
        val preferHeavier = wanted > 500 || (wanted in 400..500 && actual in wanted..500)
        val onPreferredSide = if (preferHeavier) actual >= wanted else actual <= wanted
        return if (onPreferredSide) distance else 2000 + distance
    }

    /** [base], or a bold or italic made from it where it lacks what was asked for. */
    private fun styled(base: Int, weight: Int, italic: Boolean): FontId {
        val face = faces[base]
        val embolden = weight >= 600 && weight - face.weight >= 200
        val slant = italic && !face.italic
        if (!embolden && !slant) return FontId(base)
        return synthetic.getOrPut(Triple(base, embolden, slant)) {
            faces.add(
                Face(
                    face.file, face.font, face.family, face.weight, face.italic, face.upem, face.color,
                    embolden, slant, base, face.hints,
                ),
            )
            FontId(faces.size - 1)
        }
    }

    override fun covers(font: FontId, codePoint: Int): Boolean {
        // What the browser lacks, it draws as it draws missing characters: a canvas cannot tell.
        if (browser.isBrowser(font)) return true
        val face = faces[font.value]
        if (codePoint < 256) {
            val known = face.latin ?: BooleanArray(256) { face.covers(it) }.also { face.latin = it }
            return known[codePoint]
        }
        return coverage.getOrPut(key(FontId(face.base), codePoint)) { face.covers(codePoint) }
    }

    override fun fallback(font: FontId, codePoint: Int): FontId? {
        val key = key(font, codePoint)
        if (key in fallbacks) return fallbacks[key]
        if (browser.isBrowser(font)) return font
        val wanted = faces[font.value]
        // For an emoji a colour face first.
        val found = (if (isEmoji(codePoint)) registered(wanted, codePoint, inColor = true) else null)
            ?: registered(wanted, codePoint, inColor = false) ?: ofBrowser(wanted)
        fallbacks[key] = found
        return found
    }

    override fun emoji(font: FontId, codePoint: Int): FontId? {
        val key = key(font, codePoint)
        if (key in emoji) return emoji[key]
        if (browser.isBrowser(font)) return font
        val wanted = faces[font.value]
        val found = registered(wanted, codePoint, inColor = true) ?: ofBrowser(wanted)
        emoji[key] = found
        return found
    }

    /** The browser's own fonts in the style of [wanted], if they may stand in. */
    private fun ofBrowser(wanted: Face): FontId? =
        if (!browserFallback || !browser.available) null
        else browser.font(wanted.family, if (wanted.embolden) 700 else wanted.weight, wanted.italic || wanted.slant)

    /** The face for [codePoint] of the first registered family that has it, in the style of [wanted]; only a coloured one if [inColor]. */
    private fun registered(wanted: Face, codePoint: Int, inColor: Boolean): FontId? {
        val family = faces.firstOrNull {
            it.base == faces.indexOf(it) && (!inColor || it.color) && covers(FontId(it.base), codePoint)
        }?.family ?: return null
        var best = -1
        for (i in faces.indices) {
            val face = faces[i]
            if (face.base != i || face.family != family || !covers(FontId(i), codePoint)) continue
            if (best < 0 || better(face, faces[best], wanted.weight, wanted.italic)) best = i
        }
        if (best < 0) return null
        if (!wanted.embolden && !wanted.slant) return FontId(best)
        return synthetic.getOrPut(Triple(best, wanted.embolden, wanted.slant)) {
            val face = faces[best]
            faces.add(
                Face(
                    face.file, face.font, face.family, face.weight, face.italic, face.upem, face.color,
                    wanted.embolden, wanted.slant, best, face.hints,
                ),
            )
            FontId(faces.size - 1)
        }
    }

    private fun isEmoji(codePoint: Int): Boolean =
        codePoint >= 0x1F000 || codePoint in 0x2300..0x23FF || codePoint in 0x2600..0x27BF || codePoint in 0x2B00..0x2BFF

    override fun metrics(font: FontId, size: Float): FontMetrics = metrics.getOrPut(key(font, size.toRawBits())) {
        if (browser.isBrowser(font)) return@getOrPut browser.metrics(font, size)
        val face = faces[font.value]
        // What FreeType gives Skia, read from the same tables, in font units, then scaled.
        val scale = size / face.upem
        val hhea = Table(face.file.referenceTable("hhea"))
        val os2 = Table(face.file.referenceTable("OS/2"))
        val post = Table(face.file.referenceTable("post"))
        var ascender = hhea.s16(4)
        var descender = hhea.s16(6)
        var lineGap = hhea.s16(8)
        if (ascender == 0 && descender == 0 && os2.size > 0) {
            // FreeType's order: hhea, then OS/2's typographic values, then its Windows ones.
            ascender = os2.s16(68)
            descender = os2.s16(70)
            lineGap = os2.s16(72)
            if (ascender == 0 && descender == 0) {
                ascender = os2.u16(74)
                descender = -os2.u16(76)
                lineGap = 0
            }
        }
        val underlineThickness = post.s16(10)
        // FreeType moves the position half the thickness down (sfobjs.c), and Skia adds it back.
        val underlinePosition = post.s16(8) - underlineThickness / 2
        val skiaThickness = underlineThickness * scale
        val skiaUnderline = -(underlinePosition + underlineThickness / 2) * scale
        val hasOs2 = os2.size >= 30 && os2.u16(0) != 0xFFFF
        val strikeout: Float? = if (hasOs2) -os2.s16(28) * scale else null
        val strikeoutSize = if (hasOs2) os2.s16(26) * scale else 0f
        val xHeight = if (hasOs2 && os2.u16(0) >= 2 && os2.s16(86) > 0) os2.s16(86) * scale else size * 0.5f
        // What a font does not say about its lines, Skia's paragraphs derive like this (as on the JVM).
        val thickness = skiaThickness.takeIf { it > 0f } ?: (size / 14f)
        FontMetrics(
            ascent = ascender * scale,
            descent = -descender * scale,
            leading = lineGap * scale,
            underlineOffset = skiaUnderline.takeIf { it > 0f } ?: thickness,
            strikeoutOffset = -(strikeout ?: (xHeight / -2f)),
            lineThickness = thickness,
            strikeoutThickness = strikeoutSize.takeIf { it > 0f } ?: thickness,
        )
    }

    private fun key(font: FontId, number: Int): Long = (font.value.toLong() shl 32) or (number.toLong() and 0xFFFFFFFFL)
}

/** The outline of [codePoint]'s glyph in [font] at [upem], in font units, or null if it lacks one. */
private fun outline(font: Font, upem: Int, codePoint: Int): Outline? {
    val glyph = font.glyph(codePoint)?.toDouble()?.toInt() ?: 0
    if (glyph == 0) return null
    font.setScale(upem, upem)
    return Outline.parse(font.glyphToPath(glyph))
}
