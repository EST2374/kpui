package dev.kpui.examples.apps

import dev.kpui.*

/**
 * Makes this box the page of a list with nothing in it: [words] say that there is nothing, and
 * [hint] what will come here or how to add the first one, as an empty page alone looks like one
 * that failed to load. [icon] is the sign of what is missing; a search that finds nothing has none,
 * since the field above it says what the page is.
 *
 * It fills the page, or with [fills] off takes only the height of its words, on a page that goes
 * on under it. That is said here and not with a `flexNone()` after it: the box would keep the
 * zero it starts from to fill the page, have no height, and lie under what comes next.
 */
internal fun Div.emptyPage(words: String, hint: String? = null, icon: String? = null, fills: Boolean = true) {
    val palette = theme.palette
    col(); center(); gap(6.px); px(32.px)
    if (fills) flex1() else { flexNone(); py(24.px) }
    if (icon != null) icon(icon) { size(48.px); stroke(1.5f); color(palette.textMuted); mb(6.px); flexNone() }
    text(words) { size(15.px); color(palette.textMuted); textCenter() }
    if (hint != null) text(hint) { size(13.px); color(palette.textMuted); textCenter() }
}
