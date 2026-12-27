package dev.kpui.native

import dev.kpui.FontId
import dev.kpui.FontMetrics
import dev.kpui.FontSystem
import dev.kpui.FontWeight
import dev.kpui.native.c.*
import kotlinx.cinterop.*
import kotlin.math.abs

/**
 * The fonts of the system, found with fontconfig and opened with FreeType, the way Skia does it
 * on Linux. As with Skia's registry on the JVM there is one for the process, because a [FontId]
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
    private val emoji = HashMap<Long, FontId?>()
    private val emojiFonts = HashMap<Int, FontId>()
    private val coverage = HashMap<Long, Boolean>()
    private val metrics = HashMap<Long, FontMetrics>()

    /** Tried in this order when a style names no family, or one that is not installed (as on the JVM). */
    private val defaultFamilies = arrayOf("Inter", "Noto Sans", "Segoe UI", "Helvetica Neue", "Roboto", "sans-serif")

    /** Names that fontconfig resolves to a family of its choosing, so no family of that name exists. */
    private val genericFamilies = setOf("sans-serif", "serif", "monospace", "cursive", "fantasy", "system-ui", "emoji")

    init {
        check(FcInit() != 0) { "fontconfig could not be started" }
    }

    internal fun face(id: FontId): Face = faces[id.value]

    override fun font(family: String?, weight: FontWeight, italic: Boolean): FontId =
        requested.getOrPut(Request(family, weight.value, italic)) {
            var found: FontId? = family?.let { match(it, weight.value, italic) }
            for (name in defaultFamilies) {
                if (found != null) break
                found = match(name, weight.value, italic)
            }
            found ?: error("fontconfig found no font at all")
        }

    /** The face of [family] closest to the weight and slant, or null if the family is not installed. */
    private fun match(family: String, weight: Int, italic: Boolean): FontId? {
        val pattern = FcPatternCreate() ?: return null
        try {
            FcPatternAddString(pattern, FC_FAMILY, family.utf8Bytes())
            addStyle(pattern, weight, italic)
            FcConfigSubstitute(null, pattern, FcMatchPattern)
            FcDefaultSubstitute(pattern)
            val match = memScoped {
                val result = alloc<_FcResult.Var>()
                FcFontMatch(null, pattern, result.ptr)
            } ?: return null
            try {
                val generic = family.lowercase() in genericFamilies
                if (!generic && !hasFamily(match, family)) return null
                if (!generic && weightTiesGoHeavier) nearestWeight(family, weight, italic)?.let { return it }
                return open(match, weight, italic)
            } finally {
                FcPatternDestroy(match)
            }
        } finally {
            FcPatternDestroy(pattern)
        }
    }

    /**
     * The face of [family] in the slant asked for whose weight is nearest to [weight] on the
     * OpenType scale, the heavier one of two equally near: Windows' own choice, which Skia makes
     * there through DirectWrite. A Medium (500) of Segoe UI, which has none, is its Semibold
     * there; fontconfig, whose scale puts Regular nearer, would take Regular. Null where
     * fontconfig lists no face of the family.
     */
    private fun nearestWeight(family: String, weight: Int, italic: Boolean): FontId? {
        val pattern = FcPatternCreate() ?: return null
        val objects = FcObjectSetCreate() ?: return null.also { FcPatternDestroy(pattern) }
        try {
            FcPatternAddString(pattern, FC_FAMILY, family.utf8Bytes())
            FcPatternAddInteger(pattern, FC_SLANT, if (italic) FC_SLANT_ITALIC else FC_SLANT_ROMAN)
            for (name in listOf(FC_FILE, FC_INDEX, FC_WEIGHT, FC_SLANT)) FcObjectSetAdd(objects, name)
            val set = FcFontList(null, pattern, objects) ?: return null
            try {
                var best: CPointer<FcPattern>? = null
                var bestWeight = 0
                for (i in 0 until set.pointed.nfont) {
                    val candidate = set.pointed.fonts!![i] ?: continue
                    val candidateWeight = memScoped {
                        val value = alloc<IntVar>()
                        if (FcPatternGetInteger(candidate, FC_WEIGHT, 0, value.ptr) == _FcResult.FcResultMatch) {
                            FcWeightToOpenType(value.value)
                        } else {
                            400
                        }
                    }
                    val distance = abs(candidateWeight - weight)
                    val bestDistance = abs(bestWeight - weight)
                    if (best == null || distance < bestDistance || (distance == bestDistance && candidateWeight > bestWeight)) {
                        best = candidate
                        bestWeight = candidateWeight
                    }
                }
                return best?.let { open(it, weight, italic) }
            } finally {
                FcFontSetDestroy(set)
            }
        } finally {
            FcObjectSetDestroy(objects)
            FcPatternDestroy(pattern)
        }
    }

    private fun addStyle(pattern: CPointer<FcPattern>, weight: Int, italic: Boolean) {
        FcPatternAddInteger(pattern, FC_WEIGHT, FcWeightFromOpenType(weight))
        FcPatternAddInteger(pattern, FC_SLANT, if (italic) FC_SLANT_ITALIC else FC_SLANT_ROMAN)
    }

    private fun hasFamily(pattern: CPointer<FcPattern>, family: String): Boolean = memScoped {
        val value = alloc<CPointerVar<FcChar8Var>>()
        var i = 0
        while (FcPatternGetString(pattern, FC_FAMILY, i, value.ptr) == _FcResult.FcResultMatch) {
            if (value.value!!.reinterpret<ByteVar>().toKString().equals(family, ignoreCase = true)) return true
            i++
        }
        false
    }

    /** Opens the font a fontconfig pattern names, once per file and look. */
    private fun open(pattern: CPointer<FcPattern>, wantedWeight: Int, wantedItalic: Boolean): FontId? = memScoped {
        val file = alloc<CPointerVar<FcChar8Var>>()
        if (FcPatternGetString(pattern, FC_FILE, 0, file.ptr) != _FcResult.FcResultMatch) return null
        val path = file.value!!.reinterpret<ByteVar>().toKString()
        val index = alloc<IntVar>()
        if (FcPatternGetInteger(pattern, FC_INDEX, 0, index.ptr) != _FcResult.FcResultMatch) index.value = 0
        val weight = alloc<IntVar>()
        val actualWeight = if (FcPatternGetInteger(pattern, FC_WEIGHT, 0, weight.ptr) == _FcResult.FcResultMatch) {
            FcWeightToOpenType(weight.value)
        } else {
            400
        }
        val slant = alloc<IntVar>()
        val actualItalic = FcPatternGetInteger(pattern, FC_SLANT, 0, slant.ptr) == _FcResult.FcResultMatch &&
            slant.value != FC_SLANT_ROMAN
        // As Skia does: a family without a bold or an italic gets one made from what it has.
        val embolden = wantedWeight >= 600 && wantedWeight - actualWeight >= 200
        val synthetic = wantedItalic && !actualItalic
        openFile(path, index.value, actualWeight, actualItalic, embolden, synthetic)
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
        val found = if (emoji != null && covers(emoji, codePoint)) emoji else findFallback(wanted, codePoint, isEmoji(codePoint))
        if (found != null && emoji == null && isEmoji(codePoint) && faces[found.value].color) emojiFonts[font.value] = found
        fallbacks[key] = found
        return found
    }

    override fun emoji(font: FontId, codePoint: Int): FontId? {
        emojiFonts[font.value]?.let { if (covers(it, codePoint)) return it }
        val key = key(font, codePoint)
        if (key in emoji) return emoji[key]
        val found = findFallback(faces[font.value], codePoint, inColor = true)?.takeIf { faces[it.value].color }
        if (found != null) emojiFonts[font.value] = found
        emoji[key] = found
        return found
    }

    /**
     * The first of the fonts fontconfig sorts by closeness to the wanted face that has the
     * character, as Skia's font manager looks for one. An emoji is asked for [inColor].
     */
    private fun findFallback(wanted: Face, codePoint: Int, inColor: Boolean): FontId? {
        val pattern = FcPatternCreate() ?: return null
        val charset = FcCharSetCreate() ?: return null
        try {
            FcCharSetAddChar(charset, codePoint.convert())
            FcPatternAddCharSet(pattern, FC_CHARSET, charset)
            addStyle(pattern, wanted.weight, wanted.italic)
            if (inColor) {
                FcPatternAddBool(pattern, FC_COLOR, 1)
                FcPatternAddString(pattern, FC_LANG, "und-zsye".utf8Bytes())
            }
            FcConfigSubstitute(null, pattern, FcMatchPattern)
            FcDefaultSubstitute(pattern)
            val sorted = memScoped {
                val result = alloc<_FcResult.Var>()
                FcFontSort(null, pattern, 0, null, result.ptr)
            } ?: return null
            try {
                val set = sorted.pointed
                for (i in 0 until set.nfont) {
                    val candidate = set.fonts!![i] ?: continue
                    val has = memScoped {
                        val chars = alloc<CPointerVar<FcCharSet>>()
                        FcPatternGetCharSet(candidate, FC_CHARSET, 0, chars.ptr) == _FcResult.FcResultMatch &&
                            FcCharSetHasChar(chars.value, codePoint.convert()) != 0
                    }
                    if (!has) continue
                    val id = memScoped {
                        val file = alloc<CPointerVar<FcChar8Var>>()
                        if (FcPatternGetString(candidate, FC_FILE, 0, file.ptr) != _FcResult.FcResultMatch) return@memScoped null
                        val index = alloc<IntVar>()
                        if (FcPatternGetInteger(candidate, FC_INDEX, 0, index.ptr) != _FcResult.FcResultMatch) index.value = 0
                        val weight = alloc<IntVar>()
                        FcPatternGetInteger(candidate, FC_WEIGHT, 0, weight.ptr)
                        openFile(
                            file.value!!.reinterpret<ByteVar>().toKString(), index.value,
                            FcWeightToOpenType(weight.value), wanted.italic, wanted.embolden, wanted.slant,
                        )
                    } ?: continue
                    if (FT_Get_Char_Index(faces[id.value].face, codePoint.convert()) != 0u) return id
                }
                return null
            } finally {
                FcFontSetDestroy(sorted)
            }
        } finally {
            FcCharSetDestroy(charset)
            FcPatternDestroy(pattern)
        }
    }

    private fun isEmoji(codePoint: Int): Boolean =
        codePoint >= 0x1F000 || codePoint in 0x2300..0x23FF || codePoint in 0x2600..0x27BF || codePoint in 0x2B00..0x2BFF

    override fun metrics(font: FontId, size: Float): FontMetrics = metrics.getOrPut(key(font, size.toRawBits())) {
        val face = faces[font.value].face.pointed
        // Skia's FreeType backend reads the same fields, in font units, and scales them.
        val upem = face.units_per_EM.toFloat().takeIf { it > 0f } ?: 1000f
        val scale = size / upem
        var ascent = face.ascender * scale
        var descent = -face.descender * scale
        var leading = (face.height + face.descender - face.ascender) * scale
        // FreeType fills those for outlines. A face of bitmaps alone, as the colour emoji of
        // most Linux desktops are, has none of them, and a line of emoji alone had no height:
        // a text field that held one could not be clicked any more. Its lines are those of
        // its bitmaps, which Skia reads too.
        if (face.ascender.toInt() == 0 && face.descender.toInt() == 0) {
            strikeLines(faces[font.value].face, size)?.let { ascent = it[0]; descent = it[1]; leading = it[2] }
        }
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

    /** Ascent, descent and leading at [size] of a face of bitmaps, from its largest; null if it has none. */
    private fun strikeLines(face: FT_Face, size: Float): FloatArray? {
        val sizes = face.pointed.available_sizes ?: return null
        val count = face.pointed.num_fixed_sizes
        if (count <= 0) return null
        var best = 0
        for (i in 1 until count) if (sizes[i].y_ppem > sizes[best].y_ppem) best = i
        if (FT_Select_Size(face, best) != 0) return null
        val lines = face.pointed.size?.pointed?.metrics ?: return null
        val ppem = lines.y_ppem.toFloat()
        if (ppem <= 0f) return null
        // In 64ths of a pixel at the bitmaps' size.
        val scale = size / (ppem * 64f)
        val ascent = lines.ascender.toFloat() * scale
        val descent = -lines.descender.toFloat() * scale
        if (ascent + descent <= 0f) return null
        return floatArrayOf(ascent, descent, (lines.height.toFloat() * scale - ascent - descent).coerceAtLeast(0f))
    }

    private fun key(font: FontId, number: Int): Long = (font.value.toLong() shl 32) or (number.toLong() and 0xFFFFFFFFL)

    private fun String.utf8Bytes(): CValuesRef<FcChar8Var> = encodeToByteArray().toUByteArray().plus(0u.toUByte()).toCValues()

    @Suppress("FunctionName")
    private fun FT_HAS_COLOR(face: FT_Face): Boolean = (face.pointed.face_flags.toLong() and FT_FACE_FLAG_COLOR.toLong()) != 0L
}
