package dev.kpui.native

import dev.kpui.FontId
import dev.kpui.FontMetrics
import dev.kpui.FontSystem
import dev.kpui.FontWeight
import dev.kpui.native.c.*
import kotlinx.cinterop.*

/**
 * The fonts of the system, found as Skia finds them there (fontconfig on Linux, DirectWrite on
 * Windows: [findSystemFont]) and opened with FreeType. As with Skia's registry on the JVM there is one for the process, because a [FontId]
 * must mean the same to the text system that hands it out and to the rasteriser that draws it.
 *
 * Like the rest of a window's drawing it is used from one thread at a time.
 */
object FreeTypeFonts : FontSystem {
    internal class Face(
        val file: String,
        val index: Int,
        val face: FT_Face,
        /** HarfBuzz's view of the same file, for shaping. */
        val hbFont: CPointer<cnames.structs.hb_font_t>,
        val weight: Int,
        val italic: Boolean,
        /** A bold or italic that the family lacks, made from the regular face as Skia does. */
        val embolden: Boolean,
        val slant: Boolean,
        val color: Boolean,
    ) {
        var latin: BooleanArray? = null
    }

    private data class Request(val family: String?, val weight: Int, val italic: Boolean)

    internal val library: FT_Library = memScoped {
        val out = alloc<FT_LibraryVar>()
        check(FT_Init_FreeType(out.ptr) == 0) { "FreeType could not be started" }
        out.value!!
    }

    private val faces = ArrayList<Face>()
    private val requested = HashMap<Request, FontId>()
    private val byFile = HashMap<String, FontId>()
    private val fallbacks = HashMap<Long, FontId?>()
    private val emojiFonts = HashMap<Int, FontId>()
    private val coverage = HashMap<Long, Boolean>()
    private val metrics = HashMap<Long, FontMetrics>()

    /** Tried in this order when a style names no family, or one that is not installed (as on the JVM). */
    private val defaultFamilies = arrayOf("Inter", "Noto Sans", "Segoe UI", "Helvetica Neue", "Roboto", "sans-serif")

    /**
     * The families CSS calls generic, for systems that do not know them by those names, as on the
     * JVM. Linux's fontconfig does, and answers first; Windows' DirectWrite does not.
     */
    private val genericFamilies = mapOf(
        "monospace" to arrayOf("Cascadia Mono", "Consolas", "Menlo", "Monaco", "DejaVu Sans Mono", "Courier New"),
        "serif" to arrayOf("Times New Roman", "Times", "Georgia", "Noto Serif", "DejaVu Serif"),
        "sans-serif" to arrayOf("Segoe UI", "Helvetica Neue", "Arial", "Noto Sans", "DejaVu Sans"),
    )

    internal fun face(id: FontId): Face = faces[id.value]

    override fun font(family: String?, weight: FontWeight, italic: Boolean): FontId =
        requested.getOrPut(Request(family, weight.value, italic)) {
            var found: FontId? = family?.let { match(it, weight.value, italic) }
            if (found == null && family != null) {
                for (name in genericFamilies[family.lowercase()].orEmpty()) {
                    found = match(name, weight.value, italic)
                    if (found != null) break
                }
            }
            for (name in defaultFamilies) {
                if (found != null) break
                found = match(name, weight.value, italic)
            }
            found ?: error("the system found no font at all")
        }

    /** The face of [family] closest to the weight and slant, or null if the family is not installed. */
    private fun match(family: String, weight: Int, italic: Boolean): FontId? {
        val found = findSystemFont(family, weight, italic) ?: return null
        // As Skia does: a family without a bold or an italic gets one made from what it has.
        val embolden = found.embolden || (weight >= 600 && weight - found.weight >= 200)
        val slant = found.slant || (italic && !found.italic)
        return openFile(found.path, found.index, found.weight, found.italic, embolden, slant)
    }

    private fun openFile(path: String, index: Int, weight: Int, italic: Boolean, embolden: Boolean, slant: Boolean): FontId? {
        val key = "$path#$index#$embolden#$slant"
        byFile[key]?.let { return it }
        val face = memScoped {
            val out = alloc<FT_FaceVar>()
            if (FT_New_Face(library, path, index.convert(), out.ptr) != 0) return null
            out.value!!
        }
        val blob = hb_blob_create_from_file(path)
        val hbFace = hb_face_create(blob, index.toUInt())
        hb_blob_destroy(blob)
        val hbFont = hb_font_create(hbFace)!!
        hb_face_destroy(hbFace)
        val color = FT_HAS_COLOR(face)
        faces.add(Face(path, index, face, hbFont, weight, italic, embolden, slant, color))
        val id = FontId(faces.size - 1)
        byFile[key] = id
        return id
    }

    override fun covers(font: FontId, codePoint: Int): Boolean {
        val face = faces[font.value]
        if (codePoint < 256) {
            // Nearly all text is Latin; one question to FreeType per character of it adds up.
            val known = face.latin
                ?: BooleanArray(256) { FT_Get_Char_Index(face.face, it.convert()) != 0u }.also { face.latin = it }
            return known[codePoint]
        }
        return coverage.getOrPut(key(font, codePoint)) { FT_Get_Char_Index(face.face, codePoint.convert()) != 0u }
    }

    override fun fallback(font: FontId, codePoint: Int): FontId? {
        val key = key(font, codePoint)
        if (key in fallbacks) return fallbacks[key]
        val wanted = faces[font.value]
        // Sorting every installed font takes milliseconds, and a page of emoji is hundreds of
        // characters: the colour font that had one is asked first for the next.
        val emoji = if (isEmoji(codePoint)) emojiFonts[font.value] else null
        val found = if (emoji != null && covers(emoji, codePoint)) emoji else findFallback(wanted, codePoint)
        if (found != null && emoji == null && isEmoji(codePoint) && faces[found.value].color) emojiFonts[font.value] = found
        fallbacks[key] = found
        return found
    }

    /**
     * The first of the fonts the system offers for the character that has it, as Skia's font
     * manager looks for one. An emoji is asked for in colour.
     */
    private fun findFallback(wanted: Face, codePoint: Int): FontId? {
        for (found in findFallbackFonts(codePoint, wanted.weight, wanted.italic, isEmoji(codePoint))) {
            val id = openFile(found.path, found.index, found.weight, wanted.italic, wanted.embolden, wanted.slant) ?: continue
            if (FT_Get_Char_Index(faces[id.value].face, codePoint.convert()) != 0u) return id
        }
        return null
    }

    private fun isEmoji(codePoint: Int): Boolean =
        codePoint >= 0x1F000 || codePoint in 0x2300..0x23FF || codePoint in 0x2600..0x27BF || codePoint in 0x2B00..0x2BFF

    override fun metrics(font: FontId, size: Float): FontMetrics = metrics.getOrPut(key(font, size.toRawBits())) {
        val face = faces[font.value].face.pointed
        // Skia's FreeType backend reads the same fields, in font units, and scales them.
        val upem = face.units_per_EM.toFloat().takeIf { it > 0f } ?: 1000f
        val scale = size / upem
        val ascent = face.ascender * scale
        val descent = -face.descender * scale
        val leading = (face.height + face.descender - face.ascender) * scale
        val skiaThickness = face.underline_thickness * scale
        val skiaUnderline = -(face.underline_position + face.underline_thickness / 2) * scale
        val os2 = FT_Get_Sfnt_Table(faces[font.value].face, FT_Sfnt_Tag.FT_SFNT_OS2)?.reinterpret<TT_OS2>()?.pointed
        val strikeout: Float? = if (os2 != null && os2.version.toInt() != 0xFFFF) -os2.yStrikeoutPosition * scale else null
        val strikeoutSize = if (os2 != null && os2.version.toInt() != 0xFFFF) os2.yStrikeoutSize * scale else 0f
        val xHeight = if (os2 != null && os2.version >= 2u && os2.sxHeight > 0) os2.sxHeight * scale else size * 0.5f
        // What a font does not say about its lines, Skia's paragraphs derive like this (as on the JVM).
        val thickness = skiaThickness.takeIf { it > 0f } ?: (size / 14f)
        FontMetrics(
            ascent = ascent,
            descent = descent,
            leading = leading,
            underlineOffset = skiaUnderline.takeIf { it > 0f } ?: thickness,
            strikeoutOffset = -(strikeout ?: (xHeight / -2f)),
            lineThickness = thickness,
            strikeoutThickness = strikeoutSize.takeIf { it > 0f } ?: thickness,
        )
    }

    private fun key(font: FontId, number: Int): Long = (font.value.toLong() shl 32) or (number.toLong() and 0xFFFFFFFFL)

    @Suppress("FunctionName")
    private fun FT_HAS_COLOR(face: FT_Face): Boolean = (face.pointed.face_flags.toLong() and FT_FACE_FLAG_COLOR.toLong()) != 0L
}
