package dev.kpui

enum class Display { Block, Flex, None }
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
    /** Gap between columns, i.e. along the horizontal axis. */
    var gapX: Float = 0f,
    /** Gap between rows, i.e. along the vertical axis. */
    var gapY: Float = 0f,
    var padding: Edges = Edges.Zero,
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
) {
    internal val hasTextProperties: Boolean
        get() = textColor != null || fontSize != null || fontWeight != null || fontFamily != null ||
            italic != null || lineHeight != null || textAlign != null || underline != null || strikethrough != null ||
            textShadow != null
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
        )
    }
}
