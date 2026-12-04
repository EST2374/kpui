package dev.kpui.web

import dev.kpui.FontId
import dev.kpui.FontMetrics
import dev.kpui.FontSystem
import dev.kpui.FontWeight
import kotlinx.coroutines.await
import kotlin.math.abs

/**
 * The fonts of a page. A browser does not let a page list or read the system's fonts, so a page
 * brings its own and registers them here ([register], [load]): a text face in the weights it
 * uses and faces for the scripts it shows beyond it. A face is known by the family, weight and
 * slant written in the font file.
 *
 * Styles that name no family, or one that was not registered, get the first of
 * [defaultFamilies] that was, else the family registered first. A family without the weight or
 * slant asked for gets the closest one, as CSS picks it, and a bold or italic made from it as
 * Skia makes one ([embolden][Face.embolden], [slant][Face.slant]). A character a face lacks comes
 * from the first registered family that has it, in the closest style; an emoji from a colour face
 * where there is one.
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
    ) {
        var latin: BooleanArray? = null

        /** Where the face's letters line up, for hinting; read on first use. */
        val blues: Blues by lazy { readBlues() }

        private fun readBlues(): Blues {
            font.setScale(upem, upem)
            fun extents(codePoint: Int): GlyphExtents? {
                val glyph = font.glyph(codePoint)?.toDouble()?.toInt() ?: 0
                return if (glyph == 0) null else font.glyphExtents(glyph)
            }
            fun top(codePoint: Int): Float = extents(codePoint)?.yBearing?.toFloat() ?: Float.NaN
            fun bottom(codePoint: Int): Float = extents(codePoint)?.let { (it.yBearing + it.height).toFloat() } ?: Float.NaN
            return Blues(
                xHeight = top('x'.code),
                xHeightRound = top('o'.code),
                capHeight = top('H'.code),
                capHeightRound = top('O'.code),
                baselineRound = bottom('o'.code),
                descender = bottom('p'.code),
            )
        }

        fun covers(codePoint: Int): Boolean {
            val glyph = font.glyph(codePoint)?.toDouble()?.toInt() ?: 0
            return glyph != 0
        }
    }

    private val faces = ArrayList<Face>()
    private val requested = HashMap<Request, FontId>()
    private val synthetic = HashMap<Triple<Int, Boolean, Boolean>, FontId>()
    private val fallbacks = HashMap<Long, FontId?>()
    private val coverage = HashMap<Long, Boolean>()
    private val metrics = HashMap<Long, FontMetrics>()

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
        return FontId(id)
    }

    /** [register] for the bytes of a font file. */
    fun register(bytes: ByteArray, index: Int = 0): FontId = register(bytes.toUint8Array(), index)

    /** Fetches the font file at [url] and registers its face at [index]. */
    suspend fun load(url: String, index: Int = 0): FontId = register(jsFetchBytes(url).await<JsAny>(), index)

    internal fun face(id: FontId): Face = faces[id.value]

    override fun font(family: String?, weight: FontWeight, italic: Boolean): FontId =
        requested.getOrPut(Request(family, weight.value, italic)) {
            check(faces.isNotEmpty()) { "No fonts registered: call WebFonts.register or load first" }
            val known = families
            val name = family?.let { wanted -> known.firstOrNull { it.equals(wanted, ignoreCase = true) } }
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
                    embolden, slant, base,
                ),
            )
            FontId(faces.size - 1)
        }
    }

    override fun covers(font: FontId, codePoint: Int): Boolean {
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
        val wanted = faces[font.value]
        val emoji = isEmoji(codePoint)
        var found: FontId? = null
        // The first family, in the order of registration, that has the character; for an emoji
        // a colour face first.
        for (colorFirst in if (emoji) listOf(true, false) else listOf(false)) {
            val family = faces.firstOrNull {
                it.base == faces.indexOf(it) && (!colorFirst || it.color) && covers(FontId(it.base), codePoint)
            }?.family ?: continue
            var best = -1
            for (i in faces.indices) {
                val face = faces[i]
                if (face.base != i || face.family != family || !covers(FontId(i), codePoint)) continue
                if (best < 0 || better(face, faces[best], wanted.weight, wanted.italic)) best = i
            }
            if (best >= 0) {
                found = if (!wanted.embolden && !wanted.slant) FontId(best) else synthetic.getOrPut(Triple(best, wanted.embolden, wanted.slant)) {
                    val face = faces[best]
                    faces.add(
                        Face(
                            face.file, face.font, face.family, face.weight, face.italic, face.upem, face.color,
                            wanted.embolden, wanted.slant, best,
                        ),
                    )
                    FontId(faces.size - 1)
                }
                break
            }
        }
        fallbacks[key] = found
        return found
    }

    private fun isEmoji(codePoint: Int): Boolean =
        codePoint >= 0x1F000 || codePoint in 0x2300..0x23FF || codePoint in 0x2600..0x27BF || codePoint in 0x2B00..0x2BFF

    override fun metrics(font: FontId, size: Float): FontMetrics = metrics.getOrPut(key(font, size.toRawBits())) {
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
        val underlinePosition = post.s16(8)
        val underlineThickness = post.s16(10)
        val skiaThickness = underlineThickness * scale
        val skiaUnderline = -(underlinePosition + underlineThickness / 2) * scale
        val hasOs2 = os2.size >= 30 && os2.u16(0) != 0xFFFF
        val strikeout: Float? = if (hasOs2) -os2.s16(28) * scale else null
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
        )
    }

    private fun key(font: FontId, number: Int): Long = (font.value.toLong() shl 32) or (number.toLong() and 0xFFFFFFFFL)
}
