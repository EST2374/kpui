package dev.kpui.examples.apps

import dev.kpui.*

/**
 * Makes this box the page of a list with nothing in it: [words] say that there is nothing, and
 * [hint] what will come here or how to add the first one, as an empty page alone looks like one
 * that failed to load. [icon] is the sign of what is missing; a search that finds nothing has none,
 * since the field above it says what the page is.
 */
internal fun Div.emptyPage(words: String, hint: String? = null, icon: String? = null) {
    val palette = theme.palette
    col(); flex1(); center(); gap(6.px); px(32.px)
    if (icon != null) icon(icon) { size(48.px); stroke(1.5f); color(palette.textMuted); mb(6.px); flexNone() }
    text(words) { size(15.px); color(palette.textMuted); textCenter() }
    if (hint != null) text(hint) { size(13.px); color(palette.textMuted); textCenter() }
}
