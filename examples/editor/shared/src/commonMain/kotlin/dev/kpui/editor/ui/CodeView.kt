package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.PlainTokenizer
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens
import kotlin.math.ceil

/** The colours of code, per [TokenKind]; [forTheme] picks the light or the dark set. */
class CodeColors(
    val text: Color,
    val gutter: Color,
    val keyword: Color,
    val type: Color,
    val function: Color,
    val number: Color,
    val string: Color,
    val template: Color,
    val comment: Color,
    val annotation: Color,
    val punctuation: Color,
) {
    /** The colour of a token of [kind]. */
    fun of(kind: TokenKind): Color = when (kind) {
        TokenKind.Keyword -> keyword
        TokenKind.Type -> type
        TokenKind.Function -> function
        TokenKind.Number -> number
        TokenKind.String -> string
        TokenKind.Template -> template
        TokenKind.Comment -> comment
        TokenKind.Annotation -> annotation
        TokenKind.Operator, TokenKind.Punctuation -> punctuation
        TokenKind.Whitespace, TokenKind.Identifier -> text
    }

    companion object {
        // Calm and close to the neutral palettes of kpui's apps: green for keywords, as the
        // apps' accent, and muted hues for the rest, so that code does not look like a fairground.
        val Light = CodeColors(
            text = rgb(0x1F2328), gutter = rgb(0x9AA0A6), keyword = rgb(0x22764A), type = rgb(0x3B5A99),
            function = rgb(0x1D6382), number = rgb(0x0B6FA8), string = rgb(0x8A5A12), template = rgb(0xB0473A),
            comment = rgb(0x7E848C), annotation = rgb(0x8A6D1F), punctuation = rgb(0x5A6068),
        )
        val Dark = CodeColors(
            text = rgb(0xD8DCE0), gutter = rgb(0x5F656D), keyword = rgb(0x6CC894), type = rgb(0xA3B4E8),
            function = rgb(0x86C3E3), number = rgb(0x7CB9E8), string = rgb(0xD9A866), template = rgb(0xE88A7A),
            comment = rgb(0x7D838C), annotation = rgb(0xD4BE6A), punctuation = rgb(0x9AA0A8),
        )

        /** [Dark] for a dark theme, else [Light]. */
        fun forTheme(theme: Theme): CodeColors = if (theme.isDark) Dark else Light
    }
}

/**
 * Shows the text of a [Rope] read-only, with line numbers and highlighting: the code viewer of
 * the editor's stage E0. Only the lines in view become elements (a [uniformList] with one
 * monospace line per row), so a file of a hundred thousand lines opens and scrolls as fast as
 * one of a hundred. Each line is tokenized when it comes into view, by a [Highlighter] that
 * knows the states of the lines before it.
 *
 * ```
 * val code = CodeView()
 * code.rope = Rope.of(text)
 * code.tokenizer = Tokenizer.forFile("Main.kt")
 * ```
 */
class CodeView : View() {
    /** The text shown. */
    var rope: Rope by state(Rope.Empty)

    /** How lines are split into tokens; [PlainTokenizer] colours nothing. */
    var tokenizer: Tokenizer by state(PlainTokenizer)

    /** The font size of the code, in logical pixels. */
    var fontSize: Float by state(13f)

    /** Spaces per tab stop. */
    var tabSize: Int by state(4)

    /**
     * Which document is shown. A new key starts at the top, as a newly opened file should; an
     * edit of the same document (E1) keeps the key, and with it where the view is scrolled to.
     */
    var documentKey: Any by state(0)

    private var highlighter = Highlighter(Rope.Empty, PlainTokenizer)
    private var highlighterFor: Tokenizer = PlainTokenizer

    /** The height of a line, from the font size; rows are this tall. */
    val lineHeight: Float get() = ceil(fontSize * LINE_SPACING)

    override fun render(): Element {
        val text = rope
        if (highlighterFor !== tokenizer) {
            highlighter = Highlighter(text, tokenizer)
            highlighterFor = tokenizer
        } else if (highlighter.rope !== text) {
            highlighter.rope = text
        }
        val lines = highlighter
        val colors = CodeColors.forTheme(theme)
        val size = fontSize
        val rowHeight = lineHeight
        val tab = tabSize
        // Wide enough for the largest number, plus room on both sides; a digit of a monospace
        // font is about 0.6 em wide.
        val digits = text.lineCount.toString().length
        val gutter = ceil(digits * size * DIGIT_WIDTH) + GUTTER_PADDING * 2
        val tokens = Tokens()
        val pieces = StringBuilder()
        val key = documentKey

        val box = Div()
        box.apply {
            col(); flex1(); minW(0.px)
            bg(theme.palette.window)
            fontFamily(MONOSPACE); textSize(size.px); textColor(colors.text)
            // The list keeps where it is scrolled to in its element state, which is keyed by the
            // chain of ids: under another document key it is a list that starts at the top.
            val document = div { id(key); col(); flex1(); minW(0.px) }
            // Long lines scroll sideways; `itemsStart` makes each row as wide as its text, which
            // is what gives the list something to scroll (FEEDBACK.md 3 and 4).
            document.uniformList(count = text.lineCount, itemHeight = rowHeight.px, block = { flex1(); overflowXScroll(); itemsStart(); id("code") }) { line ->
                row(); itemsCenter(); h(rowHeight.px)
                text("${line + 1}") {
                    w(gutter.px); shrink0(); pr(GUTTER_PADDING.px); textEnd(); color(colors.gutter)
                }
                val content = lines.tokens(line, tokens)
                addPieces(this, content, tokens, colors, tab, pieces)
            }
        }
        return box
    }

    /**
     * Adds the tokens of a line as texts, a space after a token in the same text as the token,
     * so a line of code is a handful of elements and not one per space.
     */
    private fun addPieces(row: Div, line: String, tokens: Tokens, colors: CodeColors, tab: Int, scratch: StringBuilder) {
        var column = 0
        var index = 0
        while (index < tokens.count) {
            scratch.setLength(0)
            val kind = tokens.kind(index)
            column = expand(line, tokens.start(index), tokens.end(index), column, tab, scratch)
            index++
            // Spaces before the first token are a piece of their own; after a token they join it.
            if (kind != TokenKind.Whitespace && index < tokens.count && tokens.kind(index) == TokenKind.Whitespace) {
                column = expand(line, tokens.start(index), tokens.end(index), column, tab, scratch)
                index++
            }
            val piece = Text(scratch.toString())
            piece.shrink0()
            if (kind == TokenKind.Comment) piece.italic()
            piece.color(colors.of(kind))
            row.add(piece)
        }
    }

    /** Appends [line] from [start] to [end] to [out] with tabs as spaces; returns the column after it. */
    private fun expand(line: String, start: Int, end: Int, column: Int, tab: Int, out: StringBuilder): Int {
        var col = column
        for (i in start until end) {
            val c = line[i]
            if (c == '\t') {
                val spaces = tab - col % tab
                repeat(spaces) { out.append(' ') }
                col += spaces
            } else {
                out.append(c)
                col++
            }
        }
        return col
    }

    private companion object {
        const val MONOSPACE = "monospace"
        const val LINE_SPACING = 1.5f
        const val DIGIT_WIDTH = 0.62f
        const val GUTTER_PADDING = 12f
    }
}
