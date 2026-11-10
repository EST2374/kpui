package dev.kpui

/** Keeps calls from leaking into an outer builder scope, e.g. adding children inside `hover { }`. */
@DslMarker
annotation class KpuiDsl

/**
 * Anything that carries a [Style]. All styling functions below are extensions on this interface,
 * so they work the same on elements, in `hover { }` / `active { }` refinements and in theme rules.
 */
@KpuiDsl
interface Styled {
    val style: Style
}

/** The receiver of style refinements such as `hover { bg(...) }`. */
class StyleScope(override val style: Style) : Styled

// ---------------------------------------------------------------------------------------------
// Display and flexbox
// ---------------------------------------------------------------------------------------------

/** Lays children out with flexbox, in a row unless [col] is called as well. */
fun Styled.flex() { style.display = Display.Flex }

/** Stacks children vertically, each as wide as this element (the default). */
fun Styled.block() { style.display = Display.Block }

/** Removes the element from layout and painting. */
fun Styled.hidden() { style.display = Display.None }

/** Flex container with a horizontal main axis. */
fun Styled.row() { style.display = Display.Flex; style.direction = FlexDirection.Row }

/** Flex container with a vertical main axis. */
fun Styled.col() { style.display = Display.Flex; style.direction = FlexDirection.Column }

fun Styled.wrap(enabled: Boolean = true) { style.wrap = enabled }

fun Styled.grow(factor: Float = 1f) { style.grow = factor }
fun Styled.shrink(factor: Float = 1f) { style.shrink = factor }
fun Styled.shrink0() { style.shrink = 0f }
fun Styled.basis(value: Length) { style.basis = value }

/** Takes an equal share of the free space, ignoring the element's own content size. */
fun Styled.flex1() { style.grow = 1f; style.shrink = 1f; style.basis = Px.Zero }

/** Keeps the element at its own size: it neither grows nor shrinks. */
fun Styled.flexNone() { style.grow = 0f; style.shrink = 0f }

fun Styled.itemsStart() { style.alignItems = Align.Start }
fun Styled.itemsCenter() { style.alignItems = Align.Center }
fun Styled.itemsEnd() { style.alignItems = Align.End }
fun Styled.itemsStretch() { style.alignItems = Align.Stretch }

fun Styled.selfStart() { style.alignSelf = Align.Start }
fun Styled.selfCenter() { style.alignSelf = Align.Center }
fun Styled.selfEnd() { style.alignSelf = Align.End }
fun Styled.selfStretch() { style.alignSelf = Align.Stretch }

fun Styled.justifyStart() { style.justify = Justify.Start }
fun Styled.justifyCenter() { style.justify = Justify.Center }
fun Styled.justifyEnd() { style.justify = Justify.End }
fun Styled.justifyBetween() { style.justify = Justify.SpaceBetween }
fun Styled.justifyAround() { style.justify = Justify.SpaceAround }
fun Styled.justifyEvenly() { style.justify = Justify.SpaceEvenly }

/** Centers children on both axes of a flex container. */
fun Styled.center() { style.alignItems = Align.Center; style.justify = Justify.Center }

fun Styled.gap(value: Px) { style.gapX = value.value; style.gapY = value.value }
fun Styled.gapX(value: Px) { style.gapX = value.value }
fun Styled.gapY(value: Px) { style.gapY = value.value }

// ---------------------------------------------------------------------------------------------
// Size
// ---------------------------------------------------------------------------------------------

fun Styled.w(value: Length) { style.width = value }
fun Styled.h(value: Length) { style.height = value }
fun Styled.size(value: Length) { style.width = value; style.height = value }
fun Styled.size(width: Length, height: Length) { style.width = width; style.height = height }
fun Styled.wFull() { style.width = full }
fun Styled.hFull() { style.height = full }
fun Styled.sizeFull() { style.width = full; style.height = full }
fun Styled.minW(value: Length) { style.minWidth = value }
fun Styled.minH(value: Length) { style.minHeight = value }
fun Styled.maxW(value: Length) { style.maxWidth = value }
fun Styled.maxH(value: Length) { style.maxHeight = value }

// ---------------------------------------------------------------------------------------------
// Padding and margin
// ---------------------------------------------------------------------------------------------

fun Styled.p(value: Px) { style.padding = Edges.all(value.value) }
fun Styled.p(vertical: Px, horizontal: Px) {
    style.padding = Edges(vertical.value, horizontal.value, vertical.value, horizontal.value)
}
fun Styled.px(value: Px) { style.padding = style.padding.copy(left = value.value, right = value.value) }
fun Styled.py(value: Px) { style.padding = style.padding.copy(top = value.value, bottom = value.value) }
fun Styled.pt(value: Px) { style.padding = style.padding.copy(top = value.value) }
fun Styled.pr(value: Px) { style.padding = style.padding.copy(right = value.value) }
fun Styled.pb(value: Px) { style.padding = style.padding.copy(bottom = value.value) }
fun Styled.pl(value: Px) { style.padding = style.padding.copy(left = value.value) }

fun Styled.m(value: Px) { style.margin = Edges.all(value.value) }
fun Styled.mx(value: Px) { style.margin = style.margin.copy(left = value.value, right = value.value) }
fun Styled.my(value: Px) { style.margin = style.margin.copy(top = value.value, bottom = value.value) }
fun Styled.mt(value: Px) { style.margin = style.margin.copy(top = value.value) }
fun Styled.mr(value: Px) { style.margin = style.margin.copy(right = value.value) }
fun Styled.mb(value: Px) { style.margin = style.margin.copy(bottom = value.value) }
fun Styled.ml(value: Px) { style.margin = style.margin.copy(left = value.value) }

// ---------------------------------------------------------------------------------------------
// Position
// ---------------------------------------------------------------------------------------------

/** Takes the element out of the flow and positions it against the parent's padding box. */
fun Styled.absolute() { style.position = Position.Absolute }
fun Styled.relative() { style.position = Position.Relative }
fun Styled.left(value: Length) { style.left = value }
fun Styled.top(value: Length) { style.top = value }
fun Styled.right(value: Length) { style.right = value }
fun Styled.bottom(value: Length) { style.bottom = value }
fun Styled.inset(value: Length) {
    style.left = value; style.top = value; style.right = value; style.bottom = value
}

// ---------------------------------------------------------------------------------------------
// Box decoration
// ---------------------------------------------------------------------------------------------

fun Styled.bg(fill: Fill?) { style.background = fill }

fun Styled.border(width: Px, color: Color) {
    style.borderWidths = Edges.all(width.value)
    style.borderColor = color
}
fun Styled.border(width: Px) { style.borderWidths = Edges.all(width.value) }
fun Styled.borderColor(color: Color) { style.borderColor = color }
fun Styled.borderT(width: Px) { style.borderWidths = style.borderWidths.copy(top = width.value) }
fun Styled.borderR(width: Px) { style.borderWidths = style.borderWidths.copy(right = width.value) }
fun Styled.borderB(width: Px) { style.borderWidths = style.borderWidths.copy(bottom = width.value) }
fun Styled.borderL(width: Px) { style.borderWidths = style.borderWidths.copy(left = width.value) }

fun Styled.rounded(radius: Px) { style.radii = Corners.all(radius.value) }
fun Styled.rounded(topLeft: Px, topRight: Px, bottomRight: Px, bottomLeft: Px) {
    style.radii = Corners(topLeft.value, topRight.value, bottomRight.value, bottomLeft.value)
}
fun Styled.roundedT(radius: Px) { style.radii = style.radii.copy(topLeft = radius.value, topRight = radius.value) }
fun Styled.roundedB(radius: Px) {
    style.radii = style.radii.copy(bottomLeft = radius.value, bottomRight = radius.value)
}
/** Pill shape: the radius is clamped to half the shorter side when painting. */
fun Styled.roundedFull() { style.radii = Corners.all(9999f) }

fun Styled.shadow(
    color: Color,
    blur: Px,
    offsetX: Px = Px.Zero,
    offsetY: Px = Px.Zero,
    spread: Px = Px.Zero,
) {
    style.shadows = style.shadows + BoxShadow(color, offsetX.value, offsetY.value, blur.value, spread.value)
}
fun Styled.shadowSm() { style.shadows = listOf(BoxShadow(rgba(0, 0, 0, 0.10f), 0f, 1f, 2f)) }
fun Styled.shadowMd() {
    style.shadows = listOf(BoxShadow(rgba(0, 0, 0, 0.10f), 0f, 4f, 8f, -1f), BoxShadow(rgba(0, 0, 0, 0.06f), 0f, 2f, 4f, -1f))
}
fun Styled.shadowLg() {
    style.shadows = listOf(BoxShadow(rgba(0, 0, 0, 0.12f), 0f, 10f, 20f, -3f), BoxShadow(rgba(0, 0, 0, 0.08f), 0f, 4f, 6f, -2f))
}
fun Styled.shadowNone() { style.shadows = emptyList() }

fun Styled.opacity(value: Float) { style.opacity = value.coerceIn(0f, 1f) }

fun Styled.overflowHidden() { style.overflowX = Overflow.Hidden; style.overflowY = Overflow.Hidden }
fun Styled.overflowScroll() { style.overflowX = Overflow.Scroll; style.overflowY = Overflow.Scroll }
fun Styled.overflowXScroll() { style.overflowX = Overflow.Scroll }
fun Styled.overflowYScroll() { style.overflowY = Overflow.Scroll }

fun Styled.cursor(cursor: Cursor) { style.cursor = cursor }
fun Styled.cursorPointer() { style.cursor = Cursor.Pointer }

// ---------------------------------------------------------------------------------------------
// Text (inherited by descendants)
// ---------------------------------------------------------------------------------------------

fun Styled.textColor(color: Color) { style.textColor = color }
fun Styled.textSize(size: Px) { style.fontSize = size.value }
fun Styled.fontWeight(weight: FontWeight) { style.fontWeight = weight }
fun Styled.fontFamily(family: String) { style.fontFamily = family }
fun Styled.medium() { style.fontWeight = FontWeight.Medium }
fun Styled.semibold() { style.fontWeight = FontWeight.SemiBold }
fun Styled.bold() { style.fontWeight = FontWeight.Bold }
fun Styled.italic(enabled: Boolean = true) { style.italic = enabled }
fun Styled.underline(enabled: Boolean = true) { style.underline = enabled }
fun Styled.lineThrough(enabled: Boolean = true) { style.strikethrough = enabled }
/** Line height as a multiple of the font size, e.g. `1.5f`. */
fun Styled.lineHeight(multiplier: Float) { style.lineHeight = multiplier }
fun Styled.textStart() { style.textAlign = TextAlign.Start }
fun Styled.textCenter() { style.textAlign = TextAlign.Center }
fun Styled.textEnd() { style.textAlign = TextAlign.End }
