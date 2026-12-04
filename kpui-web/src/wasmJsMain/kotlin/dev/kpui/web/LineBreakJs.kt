@file:JsModule("linebreak")

package dev.kpui.web

// linebreak: the Unicode line breaking algorithm (UAX #14), which ICU runs on the native desktop.

internal external class LineBreaker(string: String) : JsAny {
    /** The next place a line may start, or null at the end of the text. */
    fun nextBreak(): Break?
}

internal external interface Break : JsAny {
    /** The offset after the break, in UTF-16 units. */
    val position: Int
    val required: Boolean
}
