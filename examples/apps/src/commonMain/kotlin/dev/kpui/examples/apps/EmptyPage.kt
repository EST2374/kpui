package dev.kpui.examples.apps

import dev.kpui.*

/**
 * Makes this box the page of a list with nothing in it: [words] say that there is nothing, and
 * [hint] what will come here or how to add the first one, as an empty page alone looks like one
 * that failed to load.
 */
internal fun Div.emptyPage(words: String, hint: String? = null) {
    val palette = theme.palette
    col(); flex1(); center(); gap(6.px); px(32.px)
    text(words) { color(palette.textMuted); textCenter() }
    if (hint != null) text(hint) { size(13.px); color(palette.textMuted); textCenter() }
}
