package dev.kpui.web

// bidi-js: the Unicode bidirectional algorithm (UAX #9), which ICU runs on the native desktop.

/** Makes the algorithm's tables; the module's default export. */
@JsModule("bidi-js")
internal external fun bidiFactory(): Bidi

internal external interface Bidi : JsAny {
    /** [direction] is "ltr", "rtl" or "auto"; one level per UTF-16 unit in the result. */
    fun getEmbeddingLevels(text: String, direction: String): EmbeddingLevels
}

internal external interface EmbeddingLevels : JsAny {
    val levels: JsAny
}
