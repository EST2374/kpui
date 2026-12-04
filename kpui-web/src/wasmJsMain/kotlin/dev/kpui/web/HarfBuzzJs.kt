@file:JsModule("harfbuzzjs")

package dev.kpui.web

// The part of harfbuzzjs (HarfBuzz compiled to WebAssembly) that kpui uses. The module loads its
// WebAssembly before the page's code runs, so these are ready when Kotlin starts.

/** A font file's bytes inside HarfBuzz's memory. */
internal external class Blob(data: JsAny) : JsAny

/** One face of a font file; [index] picks it in a collection (`.ttc`). */
internal external class Face(blob: Blob, index: Int) : JsAny {
    val upem: Int
    fun collectUnicodes(): JsAny
    fun referenceTable(table: String): JsAny?
    fun getName(nameId: Int, language: String): String
    fun hasColorPng(): Boolean
}

/** A face at a scale; positions come out in units of that scale. */
internal external class Font(face: Face) : JsAny {
    fun setScale(xScale: Int, yScale: Int)
    fun hExtents(): FontExtents
    fun glyph(unicode: Int): JsNumber?
    fun glyphToPath(glyphId: Int): String
    fun glyphExtents(glyphId: Int): GlyphExtents?
    fun getGlyphColorPng(glyphId: Int): JsAny?
    fun getMetricPosition(metricsTag: Int): JsNumber?
}

internal external interface FontExtents : JsAny {
    val ascender: Double
    val descender: Double
    val lineGap: Double
}

/** A glyph's box in the units of the font's scale, y upwards; [height] is negative. */
internal external interface GlyphExtents : JsAny {
    val xBearing: Double
    val yBearing: Double
    val width: Double
    val height: Double
}

/** The characters to shape and, after [shape], the glyphs. */
internal external class Buffer : JsAny {
    fun addText(text: String, itemOffset: Int, itemLength: Int)
    fun setDirection(dir: Int)
    fun setLanguage(language: String)
    fun guessSegmentProperties()
    fun clearContents()
    fun getLength(): Int
    fun getGlyphInfos(): JsArray<GlyphInfo>
    fun getGlyphPositions(): JsArray<GlyphPosition>
}

internal external interface GlyphInfo : JsAny {
    val codepoint: Int
    val cluster: Int
}

internal external interface GlyphPosition : JsAny {
    val xAdvance: Int
    val xOffset: Int
    val yOffset: Int
}

internal external fun shape(font: Font, buffer: Buffer)
