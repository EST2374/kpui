package dev.kpui

/**
 * How an element lays out its children: stacked ([Block]), in flex lines ([Flex]), in the
 * columns and rows of a grid ([Grid]), or not at all, itself included ([None]).
 */
enum class Display { Block, Flex, Grid, None }
enum class Position { Relative, Absolute }
enum class FlexDirection { Row, Column }
/**
 * Where items sit across a flex line. [Baseline] lines up the first baselines of the items that
 * have one (texts, text inputs and boxes that hold them) in a row; in a column or a block it
 * acts as [Start].
 */
enum class Align { Start, Center, End, Stretch, Baseline }
enum class Justify { Start, Center, End, SpaceBetween, SpaceAround, SpaceEvenly }
enum class Overflow { Visible, Hidden, Scroll }
enum class TextAlign { Start, Center, End }

/**
 * Which way a paragraph of text runs: where its lines start, where the words of a sentence go
 * that mixes scripts, and on which side a full stop or an ellipsis ends up. A word of Hebrew or
 * Arabic reads right to left whatever this says; this is about the paragraph around it.
 */
enum class TextDirection {
    /** From the left: lines start at the left edge. What text is unless told otherwise. */
    Ltr,

    /** From the right, as Arabic, Hebrew and Persian are written: lines start at the right edge. */
    Rtl,

    /**
     * As the paragraph's first letter says: one of a script written right to left makes it
     * [Rtl], any other, or none at all, [Ltr]. For text whose language is not known, as what a
     * user typed; every paragraph of a text decides for itself.
     */
    Auto,
}
enum class Cursor { Default, Pointer, Text, Grab, Grabbing, ResizeHorizontal, ResizeVertical, NotAllowed }

@kotlin.jvm.JvmInline
value class FontWeight(val value: Int) {
    companion object {
        val Thin = FontWeight(100)
        val Light = FontWeight(300)
        val Normal = FontWeight(400)
        val Medium = FontWeight(500)
        val SemiBold = FontWeight(600)
        val Bold = FontWeight(700)
        val Black = FontWeight(900)
    }
}

data class BoxShadow(
    val color: Color,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val blur: Float = 0f,
    val spread: Float = 0f,
)

/**
 * A shadow behind the glyphs of a text, as CSS's `text-shadow`: the glyphs in [color], moved by
 * ([offsetX], [offsetY]) and blurred by [blur] (about the radius over which it fades out).
 * [None] switches off a shadow that a parent's style passes down.
 */
data class TextShadow(
    val color: Color,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val blur: Float = 0f,
) {
    companion object {
        /** No shadow; for overriding one that is inherited. */
        val None = TextShadow(Color.Transparent)
    }
}

/** An [image] that fills the ground of a box as [fit] says ([bgImage]). */
data class BackgroundImage(val image: Image, val fit: ObjectFit = ObjectFit.Cover)

/**
 * Everything that describes how an element is laid out and painted. Mutable on purpose: the
 * styling DSL in `Styled.kt` writes into it, and [copy] gives refinements such as `hover { }`
 * a private instance to modify.
 */
data class Style(
    var display: Display = Display.Block,
    var position: Position = Position.Relative,
    var left: Length = Auto,
    var top: Length = Auto,
    var right: Length = Auto,
    var bottom: Length = Auto,
    var width: Length = Auto,
    var height: Length = Auto,
    var minWidth: Length = Auto,
    var minHeight: Length = Auto,
    var maxWidth: Length = Auto,
    var maxHeight: Length = Auto,
    var direction: FlexDirection = FlexDirection.Row,
    var wrap: Boolean = false,
    var grow: Float = 0f,
    var shrink: Float = 1f,
    var basis: Length = Auto,
    var alignItems: Align = Align.Stretch,
    var alignSelf: Align? = null,
    var justify: Justify = Justify.Start,
    /** Where a grid's children sit across their cell, horizontally; `alignItems` places them vertically. */
    var justifyItems: Align = Align.Stretch,
    /** This child's horizontal place in its grid cell, in place of its grid's [justifyItems]. */
    var justifySelf: Align? = null,
    /** A grid's columns; none makes one column as wide as the grid. */
    var gridColumns: List<GridTrack> = emptyList(),
    /** A grid's rows; rows beyond these, which its children make as they fill it, are [gridAutoRows]. */
    var gridRows: List<GridTrack> = emptyList(),
    /** The size of a grid's rows beyond [gridRows]. */
    var gridAutoRows: GridTrack = Auto,
    /** The first column of this child in its grid, from 1; 0 lets the grid place it. */
    var gridColumnStart: Int = 0,
    /** How many columns this child covers in its grid; -1 for all of its grid's [gridColumns]. */
    var gridColumnSpan: Int = 1,
    /** The first row of this child in its grid, from 1; 0 lets the grid place it. */
    var gridRowStart: Int = 0,
    /** How many rows this child covers in its grid. */
    var gridRowSpan: Int = 1,
    /** Gap between columns, i.e. along the horizontal axis. */
    var gapX: Float = 0f,
    /** Gap between rows, i.e. along the vertical axis. */
    var gapY: Float = 0f,
    var padding: Edges = Edges.Zero,
    /** Space outside the border; a side that is NaN is `auto` (`mxAuto()` and its siblings). */
    var margin: Edges = Edges.Zero,
    var borderWidths: Edges = Edges.Zero,
    var borderColor: Color = Color.Transparent,
    var background: Fill? = null,
    var radii: Corners = Corners.Zero,
    var shadows: List<BoxShadow> = emptyList(),
    var opacity: Float = 1f,
    var overflowX: Overflow = Overflow.Visible,
    var overflowY: Overflow = Overflow.Visible,
    var cursor: Cursor? = null,
    // Text properties cascade to descendants; `null` means "inherit".
    var textColor: Color? = null,
    var fontSize: Float? = null,
    var fontWeight: FontWeight? = null,
    var fontFamily: String? = null,
    var italic: Boolean? = null,
    var lineHeight: Float? = null,
    var textAlign: TextAlign? = null,
    var underline: Boolean? = null,
    var strikethrough: Boolean? = null,
    var textShadow: TextShadow? = null,
    // Last, so that the constructor and the components of the properties before stay as they
    // were for code compiled against an earlier release.
    /** How far this element's paint is moved right from where it is laid out ([translate]). */
    var translateX: Float = 0f,
    /** How far this element's paint is moved down from where it is laid out ([translate]). */
    var translateY: Float = 0f,
    /** Which way paragraphs of text run; a text property, so `null` means "inherit". */
    var textDirection: TextDirection? = null,
    /**
     * Width divided by height ([aspectRatio]): when only one of the two is known, by a size of
     * its own, a stretch or its parent, the other follows from it. NaN for none.
     */
    var aspectRatio: Float = Float.NaN,
    /**
     * Of a scroll container: how much of its edges something revealed in it keeps clear of
     * ([scrollPadding]), such as the part a floating button covers. Zero for none.
     */
    var scrollPadding: Edges = Edges.Zero,
    /**
     * By how many degrees, clockwise, this element is painted turned around the middle of its
     * box ([rotate]). Its layout stays as it is; 0 for upright.
     */
    var rotation: Float = 0f,
    /** Whether all digits are as wide as the widest ([tabularNums]); a text property, so `null` means "inherit". */
    var tabularNums: Boolean? = null,
    /**
     * Of a grid: how wide its columns are at least, of which it then has as many as fit, in place
     * of [gridColumns] ([gridColsFit]). 0 for a grid that says its columns.
     */
    var gridColumnFit: Float = 0f,
    /**
     * Of a scroll container: over how much of its foot, in logical pixels, its content fades out
     * while there is more of it below ([fadeFoot]). 0 for an edge.
     */
    var footFade: Float = 0f,
    /** Of a box: the picture on its [background], under what is in it ([bgImage]). */
    var backgroundImage: BackgroundImage? = null,
) {
    internal val hasTextProperties: Boolean
        get() = textColor != null || fontSize != null || fontWeight != null || fontFamily != null ||
            italic != null || lineHeight != null || textAlign != null || underline != null || strikethrough != null ||
            textShadow != null || textDirection != null || tabularNums != null

    /** What a scroll container keeps clear of what is revealed in it: its [scrollPadding], and its fade at the foot. */
    internal val coveredEdges: Edges
        get() = if (footFade <= scrollPadding.bottom) scrollPadding
        else Edges(scrollPadding.top, scrollPadding.right, footFade, scrollPadding.left)
}

/** Fully resolved text attributes, the result of cascading [Style] text properties down the tree. */
data class TextStyle(
    val color: Color = Color.Black,
    val fontSize: Float = 14f,
    val fontWeight: FontWeight = FontWeight.Normal,
    val fontFamily: String? = null,
    val italic: Boolean = false,
    /** Line height as a multiple of the font size; `null` uses the font's natural line height. */
    val lineHeight: Float? = null,
    val align: TextAlign = TextAlign.Start,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    /** The shadow behind the glyphs; `null` (or a transparent one) draws none. */
    val shadow: TextShadow? = null,
    /**
     * Which way the paragraphs run. In one that runs right to left, [TextAlign.Start] is the
     * right edge and [TextAlign.End] the left.
     */
    val direction: TextDirection = TextDirection.Ltr,
    /** Whether the digits 0 to 9 are all as wide as the widest of them ([tabularNums]). */
    val tabularNums: Boolean = false,
) {
    fun refine(style: Style): TextStyle {
        if (!style.hasTextProperties) return this
        return TextStyle(
            color = style.textColor ?: color,
            fontSize = style.fontSize ?: fontSize,
            fontWeight = style.fontWeight ?: fontWeight,
            fontFamily = style.fontFamily ?: fontFamily,
            italic = style.italic ?: italic,
            lineHeight = style.lineHeight ?: lineHeight,
            align = style.textAlign ?: align,
            underline = style.underline ?: underline,
            strikethrough = style.strikethrough ?: strikethrough,
            shadow = (style.textShadow ?: shadow)?.takeIf { it.color.alpha != 0 },
            direction = style.textDirection ?: direction,
            tabularNums = style.tabularNums ?: tabularNums,
        )
    }
}

/**
 * A stretch of a text that looks its own way: the characters from where the stretch before it
 * ends (or the text starts) up to [end], drawn as [style] says with [background] behind them.
 * A [Text] makes these from its spans ([Text.span]); a text system gets them in the order of
 * the text, the last one ending where the text ends.
 *
 * Of [style] a stretch has its own colour, weight, family, slant, underline and strikethrough.
 * Size, line height, alignment, direction, shadow and [TextStyle.tabularNums] are those of the
 * whole text.
 */
@ExperimentalKpuiApi
data class StyleRun(val end: Int, val style: TextStyle, val background: Fill? = null)
