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
// Conditions in a chain
// ---------------------------------------------------------------------------------------------

/**
 * Runs [block] on this when [condition] holds, and returns this either way: what `if` is in a
 * block, for a chain, which it would otherwise end.
 *
 * ```
 * div().row().px(4).applyIf(selected) { bg(accent).textColor(onAccent) }.child(text(name))
 * ```
 *
 * GPUI calls it `when`, which Kotlin keeps for itself.
 */
inline fun <S : Styled> S.applyIf(condition: Boolean, block: S.() -> Unit): S {
    if (condition) block()
    return this
}

/**
 * Runs [block] on this with [value] unless that is `null`, and returns this either way: an
 * icon only where there is one, a badge only for a count (GPUI's `when_some`). The block is
 * the element's, so builders in it add to the element.
 *
 * ```
 * div().row().gap(8.px).applyNotNull(badge) { text(it) }.child(text(label))
 * ```
 */
inline fun <S : Styled, T : Any> S.applyNotNull(value: T?, block: S.(T) -> Unit): S {
    if (value != null) block(value)
    return this
}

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

/**
 * Removes the element from layout and painting. What is inside it keeps its element state
 * (where it was scrolled to, a caret, a list's row heights) while the element stays in the
 * tree hidden, even with no children: the content finds it again when it shows under the
 * same id.
 */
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

/**
 * Takes a share of the free space, ignoring the element's own content size: beside a sibling with
 * [flex1], `flexWeight(3f)` gets three times as much. [flex1] is a weight of one.
 */
fun <S : Styled> S.flexWeight(weight: Float): S = apply { style.grow = weight; style.shrink = 1f; style.basis = Px.Zero }

/** Keeps the element at its own size: it neither grows nor shrinks. */
fun <S : Styled> S.flexNone(): S = apply { style.grow = 0f; style.shrink = 0f }

/**
 * Places children across the main axis at its start: at the top in a [row], at the left in a
 * [col] or a block. A block (a `div` without [row], [col] or [flex]) honours this as a column
 * would, and its children stay stacked; no [row] is needed for it to work.
 */
fun <S : Styled> S.itemsStart(): S = apply { style.alignItems = Align.Start }

/** Centers children across the main axis; in a block, each child horizontally. See [itemsStart]. */
fun <S : Styled> S.itemsCenter(): S = apply { style.alignItems = Align.Center }

/** Places children across the main axis at its end; in a block, at the right. See [itemsStart]. */
fun <S : Styled> S.itemsEnd(): S = apply { style.alignItems = Align.End }

/** Stretches children across the main axis, which a block does by default. See [itemsStart]. */
fun <S : Styled> S.itemsStretch(): S = apply { style.alignItems = Align.Stretch }

/**
 * Lines up the first baselines of the children of a [row]: a label next to a larger heading or a
 * text input stands on the same line as their text. A child without text is aligned with its
 * bottom edge. A box takes the first baseline of its first child (in a row, of the first child
 * that has one). In a column or a block this acts as [itemsStart].
 */
fun <S : Styled> S.itemsBaseline(): S = apply { style.alignItems = Align.Baseline }

/** This child at the start of its parent's cross axis, whatever the parent's `items*` say; in a block too. */
fun <S : Styled> S.selfStart(): S = apply { style.alignSelf = Align.Start }

/** This child centred on its parent's cross axis; in a block too. See [selfStart]. */
fun <S : Styled> S.selfCenter(): S = apply { style.alignSelf = Align.Center }

/** This child at the end of its parent's cross axis; in a block too. See [selfStart]. */
fun <S : Styled> S.selfEnd(): S = apply { style.alignSelf = Align.End }

/** This child stretched across its parent's cross axis; in a block too. See [selfStart]. */
fun <S : Styled> S.selfStretch(): S = apply { style.alignSelf = Align.Stretch }

/** This child's first baseline on the line of the other baseline-aligned children of its row. See [itemsBaseline]. */
fun <S : Styled> S.selfBaseline(): S = apply { style.alignSelf = Align.Baseline }

/**
 * Packs children at the start of the main axis, the default. A block (a `div` without [row],
 * [col] or [flex]) honours the `justify*` functions as a column would, placing its stack
 * vertically; the spreading ones ([justifyBetween] and its siblings) spread the children of a
 * block too, since they stay stacked. In a [grid] they place the columns, when these do not
 * fill its width.
 */
fun <S : Styled> S.justifyStart(): S = apply { style.justify = Justify.Start }

/** Packs children in the middle of the main axis; in a block, the stack vertically. See [justifyStart]. */
fun <S : Styled> S.justifyCenter(): S = apply { style.justify = Justify.Center }

/** Packs children at the end of the main axis; in a block, at the bottom. See [justifyStart]. */
fun <S : Styled> S.justifyEnd(): S = apply { style.justify = Justify.End }

/** The first child at the start, the last at the end, the space between them shared equally. See [justifyStart]. */
fun <S : Styled> S.justifyBetween(): S = apply { style.justify = Justify.SpaceBetween }

/** Equal space around every child, half of it at the edges. See [justifyStart]. */
fun <S : Styled> S.justifyAround(): S = apply { style.justify = Justify.SpaceAround }

/** Equal space between the children and at both edges. See [justifyStart]. */
fun <S : Styled> S.justifyEvenly(): S = apply { style.justify = Justify.SpaceEvenly }

/**
 * Centers children on both axes, in a flex container or a block, where they stay stacked: an
 * avatar's initials need `size(40.px); roundedFull(); center()`, no [row].
 */
fun <S : Styled> S.center(): S = apply { style.alignItems = Align.Center; style.justify = Justify.Center }

/**
 * Space between the children of a flex container ([row], [col], [flex]), along and across its
 * lines, or between the columns and rows of a [grid]. A block has none: write [col] for a stack
 * with gaps.
 */
fun <S : Styled> S.gap(value: Px): S = apply { style.gapX = value.value; style.gapY = value.value }

/** Space between the columns of a flex container (the children of a [row]) or of a [grid]. See [gap]. */
fun <S : Styled> S.gapX(value: Px): S = apply { style.gapX = value.value }

/** Space between the rows of a flex container (the children of a [col]) or of a [grid]. See [gap]. */
fun <S : Styled> S.gapY(value: Px): S = apply { style.gapY = value.value }

// ---------------------------------------------------------------------------------------------
// Grid
// ---------------------------------------------------------------------------------------------

/**
 * Lays children out in the columns and rows of a grid, as CSS's `display: grid`: [gridCols]
 * gives the columns, and the children fill them row by row, each in the next free cell, unless
 * [colStart] or [rowStart] put one in a place of its own. [gap] separates the cells; a child
 * fills its cell unless `items*`/`self*` (vertically) or `justifyItems*`/`justifySelf*`
 * (horizontally) say otherwise.
 */
fun <S : Styled> S.grid(): S = apply { style.display = Display.Grid }

// Shared, so that styles written with the same count compare equal without comparing tracks.
private val equalTracks = Array(13) { count -> List<GridTrack>(count) { minmax(Px.Zero, Fr(1f)) } }

private fun equalTracks(count: Int): List<GridTrack> {
    require(count >= 0) { "a grid cannot have $count tracks" }
    return if (count < equalTracks.size) equalTracks[count] else List(count) { minmax(Px.Zero, Fr(1f)) }
}

/**
 * Makes this a [grid] of [count] columns of equal width (each `minmax(0.px, 1.fr)`, as
 * Tailwind's `grid-cols-3`), however wide their content is. Unlike the lengths in other
 * functions, [count] is a number of columns, not steps of spacing.
 */
fun <S : Styled> S.gridCols(count: Int): S = apply {
    style.display = Display.Grid
    style.gridColumnFit = 0f
    style.gridColumns = equalTracks(count)
}

/**
 * Makes this a [grid] with the given columns: lengths (`200.px`, `25.percent`), [auto] for as
 * wide as their content, shares of the rest (`1.fr`) and [minmax]:
 * `gridCols(160.px, 1.fr, auto)` is a fixed side column, a column that takes what is left and
 * one as wide as its buttons.
 */
fun <S : Styled> S.gridCols(vararg tracks: GridTrack): S = apply {
    style.display = Display.Grid
    style.gridColumnFit = 0f
    style.gridColumns = tracks.toList()
}

/**
 * Makes this a [grid] of as many equal columns as it has room for when each is at least [min]
 * wide, as CSS's `repeat(auto-fill, minmax(220px, 1fr))`: tiles that stand beside each other on a
 * desktop and under each other on a phone, without a word about the window's size.
 *
 * ```
 * div { gridColsFit(220.px); gap(12.px); for (app in apps) tile(app) }
 * ```
 *
 * The columns share the whole width, also those that stay empty because there are few children, so
 * that grids of one width under each other line up. A grid narrower than [min] has one column.
 */
fun <S : Styled> S.gridColsFit(min: Px): S = apply {
    require(min.value > 0f) { "columns that fit need a width above 0, not $min" }
    style.display = Display.Grid
    style.gridColumns = emptyList()
    style.gridColumnFit = min.value
}

/** Gives a [grid] [count] rows of equal height, sharing its height as [gridCols] shares its width. */
fun <S : Styled> S.gridRows(count: Int): S = apply {
    style.display = Display.Grid
    style.gridRows = equalTracks(count)
}

/**
 * Gives a [grid] the given rows, as [gridCols] gives columns. Rows that its children need
 * beyond these take [gridAutoRows]. Without a height of its own a grid has no space to share,
 * and its `fr` rows are as tall as their content.
 */
fun <S : Styled> S.gridRows(vararg tracks: GridTrack): S = apply {
    style.display = Display.Grid
    style.gridRows = tracks.toList()
}

/** The size of the rows that a [grid]'s children make beyond its [gridRows]: [auto] unless set. */
fun <S : Styled> S.gridAutoRows(track: GridTrack): S = apply { style.gridAutoRows = track }

/** This child covers [count] columns of its [grid]. */
fun <S : Styled> S.colSpan(count: Int): S = apply {
    require(count >= 1) { "a child spans at least one column, not $count" }
    style.gridColumnSpan = count
}

/** This child covers all columns of its [grid], in a row of its own: a heading over a form's fields. */
fun <S : Styled> S.colSpanFull(): S = apply { style.gridColumnStart = 1; style.gridColumnSpan = -1 }

/** This child covers [count] rows of its [grid]. */
fun <S : Styled> S.rowSpan(count: Int): S = apply {
    require(count >= 1) { "a child spans at least one row, not $count" }
    style.gridRowSpan = count
}

/** This child starts in column [column] of its [grid], counted from 1. */
fun <S : Styled> S.colStart(column: Int): S = apply {
    require(column >= 1) { "grid columns are counted from 1, not $column" }
    style.gridColumnStart = column
}

/** This child starts in row [row] of its [grid], counted from 1. */
fun <S : Styled> S.rowStart(row: Int): S = apply {
    require(row >= 1) { "grid rows are counted from 1, not $row" }
    style.gridRowStart = row
}

/** A [grid]'s children at the left of their cells. Vertically they follow [itemsStart] and its siblings. */
fun <S : Styled> S.justifyItemsStart(): S = apply { style.justifyItems = Align.Start }

/** A [grid]'s children centred horizontally in their cells. See [justifyItemsStart]. */
fun <S : Styled> S.justifyItemsCenter(): S = apply { style.justifyItems = Align.Center }

/** A [grid]'s children at the right of their cells. See [justifyItemsStart]. */
fun <S : Styled> S.justifyItemsEnd(): S = apply { style.justifyItems = Align.End }

/** A [grid]'s children as wide as their cells, the default. See [justifyItemsStart]. */
fun <S : Styled> S.justifyItemsStretch(): S = apply { style.justifyItems = Align.Stretch }

/** This child at the left of its grid cell, whatever its grid's `justifyItems*` say. */
fun <S : Styled> S.justifySelfStart(): S = apply { style.justifySelf = Align.Start }

/** This child centred horizontally in its grid cell. See [justifySelfStart]. */
fun <S : Styled> S.justifySelfCenter(): S = apply { style.justifySelf = Align.Center }

/** This child at the right of its grid cell. See [justifySelfStart]. */
fun <S : Styled> S.justifySelfEnd(): S = apply { style.justifySelf = Align.End }

/** This child as wide as its grid cell. See [justifySelfStart]. */
fun <S : Styled> S.justifySelfStretch(): S = apply { style.justifySelf = Align.Stretch }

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

/**
 * `auto` margins on all four sides, as CSS's `margin: auto`: the element keeps its own size and
 * sits in the middle of the space around it, in a flex line, a block, a grid cell, or between
 * the insets of an [absolute] element of a fixed size. See [mxAuto].
 */
fun <S : Styled> S.mAuto(): S = apply { style.margin = Edges.all(Float.NaN) }

/**
 * `auto` margins left and right, as Tailwind's `mx-auto`: in a block, a child with [maxW]
 * fills the width up to it and is centred, the usual way to centre a page's column; in a [row]
 * a child with both takes the free space on either side of it. An `auto` margin takes free
 * space before `justify*` sees any, and across a line it replaces `items*`/`self*`. Without
 * free space it is 0. A later [mx], [ml] or [mr] replaces it.
 */
fun <S : Styled> S.mxAuto(): S = apply { style.margin = style.margin.copy(left = Float.NaN, right = Float.NaN) }

/** `auto` margins at the top and bottom, which centre the element vertically. See [mxAuto]. */
fun <S : Styled> S.myAuto(): S = apply { style.margin = style.margin.copy(top = Float.NaN, bottom = Float.NaN) }

/** An `auto` top margin, which pushes the element to the bottom: a footer under a column's content. See [mxAuto]. */
fun <S : Styled> S.mtAuto(): S = apply { style.margin = style.margin.copy(top = Float.NaN) }

/** An `auto` right margin, which pushes what follows to the right end of a [row]. See [mxAuto]. */
fun <S : Styled> S.mrAuto(): S = apply { style.margin = style.margin.copy(right = Float.NaN) }

/** An `auto` bottom margin, which pushes what follows to the bottom of a [col]. See [mxAuto]. */
fun <S : Styled> S.mbAuto(): S = apply { style.margin = style.margin.copy(bottom = Float.NaN) }

/**
 * An `auto` left margin, which pushes the element, and what follows it, to the right end of a
 * [row]: the actions at the end of a toolbar, without a `spacer()`. See [mxAuto].
 */
fun <S : Styled> S.mlAuto(): S = apply { style.margin = style.margin.copy(left = Float.NaN) }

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

/**
 * Fills a box with [image] as [fit] says, inside its border and its rounded corners and under what is in
 * it. A colour or a gradient of the box ([bg]) stays below and shows where the picture is clear or leaves
 * room. `null` takes the picture away again. The box keeps its size, whatever size the picture has: one that
 * is content is an [img].
 */
fun <S : Styled> S.bgImage(image: Image?, fit: ObjectFit = ObjectFit.Cover): S = apply {
    style.backgroundImage = image?.let { BackgroundImage(it, fit) }
}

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

/**
 * Draws the element and what is in it as one picture that lets [value] of itself through, from
 * 0 (nothing to see) to 1: boxes that overlap inside it do not show through each other. It
 * works on every element, a `text`, an `img`, an `icon` and a `canvas` too.
 *
 * ```
 * div { opacity(0.4f); bg(palette.surface); text("Out of stock") }
 * ```
 *
 * The picture is a layer, which costs a renderer more than what is in it alone. Text or an
 * icon that is only meant fainter is cheaper with a colour that has the alpha,
 * `color(palette.text.withAlpha(0.6f))`. What has faded to 0 is still there and takes the
 * pointer; see [Div.animate] for fading something in and out.
 */
fun <S : Styled> S.opacity(value: Float): S = apply { style.opacity = value.coerceIn(0f, 1f) }

/**
 * Keeps the box at [ratio] of width to height: given a width (or stretched across a column),
 * it is as high as the ratio says, and the other way round. For a page, a photo or a video
 * whose picture, background and marks fill the same box:
 *
 * ```
 * div { wFull(); aspectRatio(210f / 297f); bg(Color.White) }
 * ```
 */
fun <S : Styled> S.aspectRatio(ratio: Float): S = apply {
    require(ratio > 0f) { "an aspect ratio is above zero: $ratio" }
    style.aspectRatio = ratio
}

/**
 * Moves this element's paint by ([x], [y]) from where it is laid out, as a pressed tile sinks
 * a pixel: what is painted and what a press grabs move together, since both come from the box
 * painted.
 */
fun <S : Styled> S.translate(x: Px, y: Px): S = apply { style.translateX = x.value; style.translateY = y.value }

/**
 * Paints this element and everything in it turned by [degrees], clockwise, around the middle
 * of its box, as a map turns with the way one is heading or a needle with what it shows:
 *
 * ```
 * div { size(48.px); rotate(heading); child(arrow) }
 * ```
 *
 * Only the paint turns. The layout stays as it is: the element takes the room of its upright
 * box, and what it covers once turned may lie over its neighbours or be cut by a clip around
 * it. A press, a hover or a finger lands on what is drawn, and the handlers of the element and
 * of what is in it get the position as it is for them, before the turn, so
 * `event.localPosition` and [InputEvent.bounds] go together as they do upright.
 *
 * Canvas renderers (Skia, Android) turn what is drawn itself. The GPU renderers turn a picture
 * of the element as large as the window: what of it lay outside the window before the turn is
 * missing from it.
 */
fun <S : Styled> S.rotate(degrees: Float): S = apply { style.rotation = degrees }

fun <S : Styled> S.overflowHidden(): S = apply {
    style.overflowX = Overflow.Hidden; style.overflowY = Overflow.Hidden
}
fun <S : Styled> S.overflowScroll(): S = apply {
    style.overflowX = Overflow.Scroll; style.overflowY = Overflow.Scroll
}
fun <S : Styled> S.overflowXScroll(): S = apply { style.overflowX = Overflow.Scroll }
fun <S : Styled> S.overflowYScroll(): S = apply { style.overflowY = Overflow.Scroll }

/**
 * Of a scroll container: what is brought into view in it (the caret of a field being written
 * in, a focused control) stays [bottom] (and [top], [right], [left]) clear of its edges, as CSS's
 * `scroll-padding`. For what floats over the container's edge, such as an action button:
 *
 * ```
 * div { overflowYScroll(); pb(76.px); scrollPadding(bottom = 76.px) }
 * ```
 *
 * Give it bottom padding as well, so that the last line can scroll that far.
 */
fun <S : Styled> S.scrollPadding(top: Px = 0.px, right: Px = 0.px, bottom: Px = 0.px, left: Px = 0.px): S =
    apply { style.scrollPadding = Edges(top.value, right.value, bottom.value, left.value) }

/**
 * Of a container that scrolls up and down, a `list` too, above a bar that stays: a tab bar, a
 * message's field, buttons. What goes on below its foot fades out over the last [height] into the
 * colour behind it, instead of being cut at an edge:
 *
 * ```
 * list(count = chats.size, block = { flex1(); fadeFoot() }) { i -> chatRow(chats[i]) }
 * navigationBar { }
 * ```
 *
 * As the content comes to its end the fade shrinks away, so the last row stands there whole;
 * content that fits has none. What is revealed (a caret, a focused control) stays above the fade.
 * It needs a plain colour behind the content; over a picture or a gradient nothing is drawn.
 * Where the container ends at the window's foot, content goes on behind the system's buttons and
 * fades there by itself, and this changes nothing. `fadeFoot(0.px)` takes it back.
 */
fun <S : Styled> S.fadeFoot(height: Px = 24.px): S = apply { style.footFade = height.value.coerceAtLeast(0f) }

fun <S : Styled> S.cursor(cursor: Cursor): S = apply { style.cursor = cursor }
fun <S : Styled> S.cursorPointer(): S = apply { style.cursor = Cursor.Pointer }

// ---------------------------------------------------------------------------------------------
// Text (inherited by descendants)
// ---------------------------------------------------------------------------------------------

fun <S : Styled> S.textColor(color: Color): S = apply { style.textColor = color }

/**
 * A shadow behind the text of this element and its descendants, as CSS's `text-shadow`: the
 * glyphs in [color], blurred by [blur] and moved by ([offsetX], [offsetY]). Light text stays
 * readable on a light background, such as a launcher's clock on a photo.
 * [TextShadow.None] switches an inherited one off.
 */
fun <S : Styled> S.textShadow(color: Color, blur: Px, offsetX: Px = Px.Zero, offsetY: Px = Px.Zero): S =
    apply { style.textShadow = TextShadow(color, offsetX.value, offsetY.value, blur.value) }

/** Sets the text shadow to [shadow]; [TextShadow.None] switches an inherited one off. */
fun <S : Styled> S.textShadow(shadow: TextShadow): S = apply { style.textShadow = shadow }
fun <S : Styled> S.textSize(size: Px): S = apply { style.fontSize = size.value }
fun <S : Styled> S.fontWeight(weight: FontWeight): S = apply { style.fontWeight = weight }
fun <S : Styled> S.fontFamily(family: String): S = apply { style.fontFamily = family }
fun <S : Styled> S.medium(): S = apply { style.fontWeight = FontWeight.Medium }
fun <S : Styled> S.semibold(): S = apply { style.fontWeight = FontWeight.SemiBold }
fun <S : Styled> S.bold(): S = apply { style.fontWeight = FontWeight.Bold }
fun <S : Styled> S.italic(enabled: Boolean = true): S = apply { style.italic = enabled }
fun <S : Styled> S.underline(enabled: Boolean = true): S = apply { style.underline = enabled }
fun <S : Styled> S.lineThrough(enabled: Boolean = true): S = apply { style.strikethrough = enabled }

/**
 * Makes the digits 0 to 9 all as wide as the widest of them, as CSS's `tabular-nums`: a number
 * that counts (a stopwatch, a price, a percentage) stays where it is instead of shifting with
 * every 1, and the numbers of a column stand under each other. Many fonts have such digits
 * anyway; in one that does not, each stands in the middle of its room. Inherited, as the other
 * text styles are. A [Text.span] cannot have it on its own.
 */
fun <S : Styled> S.tabularNums(enabled: Boolean = true): S = apply { style.tabularNums = enabled }

/** Line height as a multiple of the font size, e.g. `1.5f`. */
fun <S : Styled> S.lineHeight(multiplier: Float): S = apply { style.lineHeight = multiplier }
fun <S : Styled> S.textStart(): S = apply { style.textAlign = TextAlign.Start }
fun <S : Styled> S.textCenter(): S = apply { style.textAlign = TextAlign.Center }
fun <S : Styled> S.textEnd(): S = apply { style.textAlign = TextAlign.End }

/**
 * Which way the paragraphs of the text inside run, see [TextDirection]: `textDirection(TextDirection.Rtl)`
 * for an interface in Arabic or Hebrew, [TextDirection.Auto] for what a user wrote. Inherited,
 * as the other text styles are. `textStart()` then means the side a paragraph starts at.
 *
 * [TextDirection.Rtl] mirrors the boxes too, as an interface in those languages is laid out:
 * a row fills from the right, `justifyStart` and `itemsStart` mean the right side, a grid's
 * first column is the rightmost, and left and right of paddings, margins, borders, corners and
 * the insets of an [absolute] child swap. So `pl(16.px)` is the side a row starts at, whichever
 * way it runs. [TextDirection.Auto] decides per paragraph and leaves boxes from the left.
 */
fun <S : Styled> S.textDirection(direction: TextDirection): S = apply { style.textDirection = direction }
