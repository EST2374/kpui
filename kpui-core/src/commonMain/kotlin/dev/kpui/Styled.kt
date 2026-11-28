package dev.kpui

/** Keeps calls from leaking into an outer builder scope, e.g. adding children inside `hover { }`. */
@DslMarker
annotation class KpuiDsl

/**
 * Anything that carries a [Style]. All styling functions below are extensions on this interface,
 * so they work the same on elements, in `hover { }` / `active { }` refinements and in theme rules.
 *
 * Each of them returns what it was called on. Inside a block that goes unused; outside of one
 * it lets the calls be chained, as in GPUI: `div().flex().gap(8.px).bg(color)`.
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
fun <S : Styled> S.flex(): S = apply { style.display = Display.Flex }

/**
 * Stacks children vertically (the default), each as wide as this element unless [itemsCenter]
 * and its siblings, or a child's `self*`, say otherwise; [justifyCenter] and its siblings place
 * the stack vertically. Unlike a column, a block neither grows nor shrinks its children and has
 * no gaps.
 */
fun <S : Styled> S.block(): S = apply { style.display = Display.Block }

/** Removes the element from layout and painting. */
fun <S : Styled> S.hidden(): S = apply { style.display = Display.None }

/** Flex container with a horizontal main axis. */
fun <S : Styled> S.row(): S = apply { style.display = Display.Flex; style.direction = FlexDirection.Row }

/** Flex container with a vertical main axis. */
fun <S : Styled> S.col(): S = apply { style.display = Display.Flex; style.direction = FlexDirection.Column }

fun <S : Styled> S.wrap(enabled: Boolean = true): S = apply { style.wrap = enabled }

fun <S : Styled> S.grow(factor: Float = 1f): S = apply { style.grow = factor }
fun <S : Styled> S.shrink(factor: Float = 1f): S = apply { style.shrink = factor }
fun <S : Styled> S.shrink0(): S = apply { style.shrink = 0f }
fun <S : Styled> S.basis(value: Length): S = apply { style.basis = value }

/** Takes an equal share of the free space, ignoring the element's own content size. */
fun <S : Styled> S.flex1(): S = apply { style.grow = 1f; style.shrink = 1f; style.basis = Px.Zero }

/** Keeps the element at its own size: it neither grows nor shrinks. */
fun <S : Styled> S.flexNone(): S = apply { style.grow = 0f; style.shrink = 0f }

fun <S : Styled> S.itemsStart(): S = apply { style.alignItems = Align.Start }
fun <S : Styled> S.itemsCenter(): S = apply { style.alignItems = Align.Center }
fun <S : Styled> S.itemsEnd(): S = apply { style.alignItems = Align.End }
fun <S : Styled> S.itemsStretch(): S = apply { style.alignItems = Align.Stretch }

fun <S : Styled> S.selfStart(): S = apply { style.alignSelf = Align.Start }
fun <S : Styled> S.selfCenter(): S = apply { style.alignSelf = Align.Center }
fun <S : Styled> S.selfEnd(): S = apply { style.alignSelf = Align.End }
fun <S : Styled> S.selfStretch(): S = apply { style.alignSelf = Align.Stretch }

fun <S : Styled> S.justifyStart(): S = apply { style.justify = Justify.Start }
fun <S : Styled> S.justifyCenter(): S = apply { style.justify = Justify.Center }
fun <S : Styled> S.justifyEnd(): S = apply { style.justify = Justify.End }
fun <S : Styled> S.justifyBetween(): S = apply { style.justify = Justify.SpaceBetween }
fun <S : Styled> S.justifyAround(): S = apply { style.justify = Justify.SpaceAround }
fun <S : Styled> S.justifyEvenly(): S = apply { style.justify = Justify.SpaceEvenly }

/** Centers children on both axes, in a flex container or a block, where they stay stacked. */
fun <S : Styled> S.center(): S = apply { style.alignItems = Align.Center; style.justify = Justify.Center }

fun <S : Styled> S.gap(value: Px): S = apply { style.gapX = value.value; style.gapY = value.value }
fun <S : Styled> S.gapX(value: Px): S = apply { style.gapX = value.value }
fun <S : Styled> S.gapY(value: Px): S = apply { style.gapY = value.value }

// ---------------------------------------------------------------------------------------------
// Size
// ---------------------------------------------------------------------------------------------

fun <S : Styled> S.w(value: Length): S = apply { style.width = value }
fun <S : Styled> S.h(value: Length): S = apply { style.height = value }
fun <S : Styled> S.size(value: Length): S = apply { style.width = value; style.height = value }
fun <S : Styled> S.size(width: Length, height: Length): S = apply {
    style.width = width; style.height = height
}
fun <S : Styled> S.wFull(): S = apply { style.width = full }
fun <S : Styled> S.hFull(): S = apply { style.height = full }
fun <S : Styled> S.sizeFull(): S = apply { style.width = full; style.height = full }
fun <S : Styled> S.minW(value: Length): S = apply { style.minWidth = value }
fun <S : Styled> S.minH(value: Length): S = apply { style.minHeight = value }
fun <S : Styled> S.maxW(value: Length): S = apply { style.maxWidth = value }
fun <S : Styled> S.maxH(value: Length): S = apply { style.maxHeight = value }

// ---------------------------------------------------------------------------------------------
// Padding and margin
// ---------------------------------------------------------------------------------------------

fun <S : Styled> S.p(value: Px): S = apply { style.padding = Edges.all(value.value) }
fun <S : Styled> S.p(vertical: Px, horizontal: Px): S = apply {
    style.padding = Edges(vertical.value, horizontal.value, vertical.value, horizontal.value)
}
fun <S : Styled> S.px(value: Px): S = apply {
    style.padding = style.padding.copy(left = value.value, right = value.value)
}
fun <S : Styled> S.py(value: Px): S = apply {
    style.padding = style.padding.copy(top = value.value, bottom = value.value)
}
fun <S : Styled> S.pt(value: Px): S = apply { style.padding = style.padding.copy(top = value.value) }
fun <S : Styled> S.pr(value: Px): S = apply { style.padding = style.padding.copy(right = value.value) }
fun <S : Styled> S.pb(value: Px): S = apply { style.padding = style.padding.copy(bottom = value.value) }
fun <S : Styled> S.pl(value: Px): S = apply { style.padding = style.padding.copy(left = value.value) }

fun <S : Styled> S.m(value: Px): S = apply { style.margin = Edges.all(value.value) }
fun <S : Styled> S.mx(value: Px): S = apply {
    style.margin = style.margin.copy(left = value.value, right = value.value)
}
fun <S : Styled> S.my(value: Px): S = apply {
    style.margin = style.margin.copy(top = value.value, bottom = value.value)
}
fun <S : Styled> S.mt(value: Px): S = apply { style.margin = style.margin.copy(top = value.value) }
fun <S : Styled> S.mr(value: Px): S = apply { style.margin = style.margin.copy(right = value.value) }
fun <S : Styled> S.mb(value: Px): S = apply { style.margin = style.margin.copy(bottom = value.value) }
fun <S : Styled> S.ml(value: Px): S = apply { style.margin = style.margin.copy(left = value.value) }

// ---------------------------------------------------------------------------------------------
// Position
// ---------------------------------------------------------------------------------------------

/** Takes the element out of the flow and positions it against the parent's padding box. */
fun <S : Styled> S.absolute(): S = apply { style.position = Position.Absolute }
fun <S : Styled> S.relative(): S = apply { style.position = Position.Relative }
fun <S : Styled> S.left(value: Length): S = apply { style.left = value }
fun <S : Styled> S.top(value: Length): S = apply { style.top = value }
fun <S : Styled> S.right(value: Length): S = apply { style.right = value }
fun <S : Styled> S.bottom(value: Length): S = apply { style.bottom = value }
fun <S : Styled> S.inset(value: Length): S = apply {
    style.left = value; style.top = value; style.right = value; style.bottom = value
}

// ---------------------------------------------------------------------------------------------
// Box decoration
// ---------------------------------------------------------------------------------------------

fun <S : Styled> S.bg(fill: Fill?): S = apply { style.background = fill }

fun <S : Styled> S.border(width: Px, color: Color): S = apply {
    style.borderWidths = Edges.all(width.value)
    style.borderColor = color
}
fun <S : Styled> S.border(width: Px): S = apply { style.borderWidths = Edges.all(width.value) }
fun <S : Styled> S.borderColor(color: Color): S = apply { style.borderColor = color }
fun <S : Styled> S.borderT(width: Px): S = apply {
    style.borderWidths = style.borderWidths.copy(top = width.value)
}
fun <S : Styled> S.borderR(width: Px): S = apply {
    style.borderWidths = style.borderWidths.copy(right = width.value)
}
fun <S : Styled> S.borderB(width: Px): S = apply {
    style.borderWidths = style.borderWidths.copy(bottom = width.value)
}
fun <S : Styled> S.borderL(width: Px): S = apply {
    style.borderWidths = style.borderWidths.copy(left = width.value)
}

fun <S : Styled> S.rounded(radius: Px): S = apply { style.radii = Corners.all(radius.value) }
fun <S : Styled> S.rounded(topLeft: Px, topRight: Px, bottomRight: Px, bottomLeft: Px): S = apply {
    style.radii = Corners(topLeft.value, topRight.value, bottomRight.value, bottomLeft.value)
}
fun <S : Styled> S.roundedT(radius: Px): S = apply {
    style.radii = style.radii.copy(topLeft = radius.value, topRight = radius.value)
}
fun <S : Styled> S.roundedB(radius: Px): S = apply {
    style.radii = style.radii.copy(bottomLeft = radius.value, bottomRight = radius.value)
}
/** Pill shape: the radius is clamped to half the shorter side when painting. */
fun <S : Styled> S.roundedFull(): S = apply { style.radii = Corners.all(9999f) }

fun <S : Styled> S.shadow(
    color: Color,
    blur: Px,
    offsetX: Px = Px.Zero,
    offsetY: Px = Px.Zero,
    spread: Px = Px.Zero,
): S = apply {
    style.shadows = style.shadows + BoxShadow(color, offsetX.value, offsetY.value, blur.value, spread.value)
}
fun <S : Styled> S.shadowSm(): S = apply {
    style.shadows = listOf(BoxShadow(rgba(0, 0, 0, 0.10f), 0f, 1f, 2f))
}
fun <S : Styled> S.shadowMd(): S = apply {
    style.shadows = listOf(BoxShadow(rgba(0, 0, 0, 0.10f), 0f, 4f, 8f, -1f), BoxShadow(rgba(0, 0, 0, 0.06f), 0f, 2f, 4f, -1f))
}
fun <S : Styled> S.shadowLg(): S = apply {
    style.shadows = listOf(BoxShadow(rgba(0, 0, 0, 0.12f), 0f, 10f, 20f, -3f), BoxShadow(rgba(0, 0, 0, 0.08f), 0f, 4f, 6f, -2f))
}
fun <S : Styled> S.shadowNone(): S = apply { style.shadows = emptyList() }

fun <S : Styled> S.opacity(value: Float): S = apply { style.opacity = value.coerceIn(0f, 1f) }

fun <S : Styled> S.overflowHidden(): S = apply {
    style.overflowX = Overflow.Hidden; style.overflowY = Overflow.Hidden
}
fun <S : Styled> S.overflowScroll(): S = apply {
    style.overflowX = Overflow.Scroll; style.overflowY = Overflow.Scroll
}
fun <S : Styled> S.overflowXScroll(): S = apply { style.overflowX = Overflow.Scroll }
fun <S : Styled> S.overflowYScroll(): S = apply { style.overflowY = Overflow.Scroll }

fun <S : Styled> S.cursor(cursor: Cursor): S = apply { style.cursor = cursor }
fun <S : Styled> S.cursorPointer(): S = apply { style.cursor = Cursor.Pointer }

// ---------------------------------------------------------------------------------------------
// Text (inherited by descendants)
// ---------------------------------------------------------------------------------------------

fun <S : Styled> S.textColor(color: Color): S = apply { style.textColor = color }
fun <S : Styled> S.textSize(size: Px): S = apply { style.fontSize = size.value }
fun <S : Styled> S.fontWeight(weight: FontWeight): S = apply { style.fontWeight = weight }
fun <S : Styled> S.fontFamily(family: String): S = apply { style.fontFamily = family }
fun <S : Styled> S.medium(): S = apply { style.fontWeight = FontWeight.Medium }
fun <S : Styled> S.semibold(): S = apply { style.fontWeight = FontWeight.SemiBold }
fun <S : Styled> S.bold(): S = apply { style.fontWeight = FontWeight.Bold }
fun <S : Styled> S.italic(enabled: Boolean = true): S = apply { style.italic = enabled }
fun <S : Styled> S.underline(enabled: Boolean = true): S = apply { style.underline = enabled }
fun <S : Styled> S.lineThrough(enabled: Boolean = true): S = apply { style.strikethrough = enabled }
/** Line height as a multiple of the font size, e.g. `1.5f`. */
fun <S : Styled> S.lineHeight(multiplier: Float): S = apply { style.lineHeight = multiplier }
fun <S : Styled> S.textStart(): S = apply { style.textAlign = TextAlign.Start }
fun <S : Styled> S.textCenter(): S = apply { style.textAlign = TextAlign.Center }
fun <S : Styled> S.textEnd(): S = apply { style.textAlign = TextAlign.End }
