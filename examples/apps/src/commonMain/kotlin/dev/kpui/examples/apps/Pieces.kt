package dev.kpui.examples.apps

import dev.kpui.*

// Small pieces that every app has and that are to look the same in all of them (docs/DESIGN-STANDARDS.md).

/** How far a [groupHeading] stands from the page's edge. */
private const val GROUP_EDGE = 24f

/**
 * The words of a [groupHeading] without its place, for a row that holds more than them ("See all" at
 * its end). A screen reader takes them for a heading.
 */
internal fun ParentElement.groupTitle(words: String, color: Color = theme.palette.textMuted): Text = text(words) {
    size(13.px); weight(FontWeight.Medium); color(color); role(Role.Heading)
}

/**
 * A heading over a group of rows or cards: small and quiet, 24 px from the page's edge in every app.
 * [inset] is what of that the list around it already keeps free, [first] says that nothing stands
 * above it. A [color] is for a group that is today or late.
 */
internal fun ParentElement.groupHeading(words: String, inset: Float = 0f, first: Boolean = false, color: Color = theme.palette.textMuted): Div = div {
    px((GROUP_EDGE - inset).px); pt(if (first) 4.px else 20.px); pb(8.px); flexNone()
    groupTitle(words, color)
}

/**
 * The button that floats over a page's lower right corner, where the thumb is, for the one thing
 * the page adds: [icon] on the accent, [label] for who does not see it. It has no soft shadow
 * (docs/LOOK.md): the accent stands out from the page by itself, and in the dark a faint edge keeps
 * it apart from what scrolls under it. [bottom] is its distance from the foot of what it is placed
 * in. With [low] it is as high as a bar's buttons and lies in the bar: for a window with no room above.
 */
internal fun ParentElement.floatingAction(key: String, icon: String, label: String, bottom: Float = 24f, low: Boolean = false, onTap: () -> Unit): Div = div {
    id(key); absolute(); row(); center(); cursorPointer()
    if (low) { right(16.px); bottom(4.px); size(44.px); drop(18f) } else { right(20.px); bottom(bottom.px); size(60.px); drop(22f) }
    bg(theme.palette.accent)
    if (theme.isDark) border(1.px, Color.White.withAlpha(0.08f))
    active { opacity(0.8f) }
    role(Role.Button); label(label)
    onClick { onTap() }
    icon(icon) { size(if (low) 24.px else 28.px); stroke(2f); color(theme.palette.onAccent) }
}

/**
 * The quiet button that deletes or removes what a page is about, in the colour of what cannot be
 * taken back. It stands last on the page, apart from the button that saves; what it asks before is
 * [onTap]'s. [words] name what goes ("Delete alarm").
 */
internal fun ParentElement.deleteButton(words: String, key: String, style: Div.() -> Unit = {}, onTap: () -> Unit): Div = button(words, ButtonVariant.Ghost) {
    id(key); h(44.px); flexNone(); textColor(theme.palette.danger)
    onClick { onTap() }
    style()
}
