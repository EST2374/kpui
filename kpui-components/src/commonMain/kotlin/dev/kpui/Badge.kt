package dev.kpui

/**
 * A small mark that something new is waiting: unread messages on a tab, notifications on an
 * app. With a [count] it is a round pill with the number ("99+" past [max]); without one it
 * is a dot. A count of 0 or less shows nothing, so a badge can stay in the tree whatever the
 * number is.
 *
 * It flows like any element; on the corner of an icon it is placed in [style]:
 *
 * ```
 * div {
 *     icon(inbox)
 *     badge(unread) { absolute(); top((-4).px); right((-6).px) }
 * }
 * ```
 *
 * It is drawn in the theme's `danger` colour, which marks it as asking for attention. A screen
 * reader hears [label], "3" by default, or nothing for a dot without one; name what is new
 * ("3 unread") where the number alone would not say it.
 *
 * Style rules: `badge`, then `badge.dot` for a dot.
 */
fun badge(
    count: Int? = null,
    max: Int = 99,
    label: String? = null,
    style: Div.() -> Unit = {},
): Div = buildBadge(count, max, label, style)

/** Adds a [badge] to this element. */
fun ParentElement.badge(
    count: Int? = null,
    max: Int = 99,
    label: String? = null,
    style: Div.() -> Unit = {},
): Div = add(buildBadge(count, max, label, style))

private fun buildBadge(count: Int?, max: Int, label: String?, style: Div.() -> Unit): Div {
    val current = theme
    val palette = current.palette
    val dot = count == null
    val badge = Div()
    badge.apply {
        flexNone()
        bg(palette.danger)
        roundedFull()
        if (dot) {
            size(8.px)
        } else {
            row(); center()
            h(16.px); minW(16.px); px(4.px)
            textColor(palette.onDanger)
            textSize(11.px); medium()
            text(if (count!! > max) "$max+" else count.toString())
        }
        if (count != null && count <= 0) hidden()
        val spoken = label ?: count?.toString()
        if (spoken != null) { role(Role.Text); label(spoken) }
        current.styles.apply(this, "badge")
        if (dot) current.styles.apply(this, "badge.dot")
        style()
    }
    return badge
}
