package dev.kpui.native

import dev.kpui.native.fontconfig.*
import kotlinx.cinterop.*

/*
 * Linux's fonts through fontconfig, the way Skia finds them there and so the JVM's text on the
 * same machine.
 */

private val fontconfigStarted: Boolean by lazy { FcInit() != 0 }

/** Names that fontconfig resolves to a family of its choosing, so no family of that name exists. */
private val genericFamilies = setOf("sans-serif", "serif", "monospace", "cursive", "fantasy", "system-ui", "emoji")

/** At most this many fallback fonts are handed back: the first nearly always has the character. */
private const val FALLBACK_CANDIDATES = 4

internal actual fun findSystemFont(family: String, weight: Int, italic: Boolean): FoundFont? {
    check(fontconfigStarted) { "fontconfig could not be started" }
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
            return describe(match)
        } finally {
            FcPatternDestroy(match)
        }
    } finally {
        FcPatternDestroy(pattern)
    }
}

/**
 * The fonts fontconfig sorts by closeness to the wanted face that have the character, as Skia's
 * font manager looks for one. An emoji is asked for in colour.
 */
internal actual fun findFallbackFonts(codePoint: Int, weight: Int, italic: Boolean, emoji: Boolean): List<FoundFont> {
    check(fontconfigStarted) { "fontconfig could not be started" }
    val pattern = FcPatternCreate() ?: return emptyList()
    val charset = FcCharSetCreate() ?: return emptyList<FoundFont>().also { FcPatternDestroy(pattern) }
    try {
        FcCharSetAddChar(charset, codePoint.convert())
        FcPatternAddCharSet(pattern, FC_CHARSET, charset)
        addStyle(pattern, weight, italic)
        if (emoji) {
            FcPatternAddBool(pattern, FC_COLOR, 1)
            FcPatternAddString(pattern, FC_LANG, "und-zsye".utf8Bytes())
        }
        FcConfigSubstitute(null, pattern, FcMatchPattern)
        FcDefaultSubstitute(pattern)
        val sorted = memScoped {
            val result = alloc<_FcResult.Var>()
            FcFontSort(null, pattern, 0, null, result.ptr)
        } ?: return emptyList()
        try {
            val found = ArrayList<FoundFont>()
            val set = sorted.pointed
            for (i in 0 until set.nfont) {
                val candidate = set.fonts!![i] ?: continue
                val has = memScoped {
                    val chars = alloc<CPointerVar<FcCharSet>>()
                    FcPatternGetCharSet(candidate, FC_CHARSET, 0, chars.ptr) == _FcResult.FcResultMatch &&
                        FcCharSetHasChar(chars.value, codePoint.convert()) != 0
                }
                if (!has) continue
                describe(candidate)?.let { found += it }
                if (found.size == FALLBACK_CANDIDATES) break
            }
            return found
        } finally {
            FcFontSetDestroy(sorted)
        }
    } finally {
        FcCharSetDestroy(charset)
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

/** The file a fontconfig pattern names, and its face's weight and slant. */
private fun describe(pattern: CPointer<FcPattern>): FoundFont? = memScoped {
    val file = alloc<CPointerVar<FcChar8Var>>()
    if (FcPatternGetString(pattern, FC_FILE, 0, file.ptr) != _FcResult.FcResultMatch) return null
    val index = alloc<IntVar>()
    if (FcPatternGetInteger(pattern, FC_INDEX, 0, index.ptr) != _FcResult.FcResultMatch) index.value = 0
    val weight = alloc<IntVar>()
    val openTypeWeight = if (FcPatternGetInteger(pattern, FC_WEIGHT, 0, weight.ptr) == _FcResult.FcResultMatch) {
        FcWeightToOpenType(weight.value)
    } else {
        400
    }
    val slant = alloc<IntVar>()
    val italic = FcPatternGetInteger(pattern, FC_SLANT, 0, slant.ptr) == _FcResult.FcResultMatch && slant.value != FC_SLANT_ROMAN
    FoundFont(file.value!!.reinterpret<ByteVar>().toKString(), index.value, openTypeWeight, italic)
}

private fun String.utf8Bytes(): CValuesRef<FcChar8Var> = encodeToByteArray().toUByteArray().plus(0u.toUByte()).toCValues()
