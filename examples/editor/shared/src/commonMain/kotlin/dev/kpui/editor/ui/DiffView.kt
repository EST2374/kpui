package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.DiffRow
import dev.kpui.editor.model.FileDiff
import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whoever has a file with two texts to compare in a [DiffView]. */
internal interface DiffSource {
    /** The file, or `null` when none shows. */
    val path: String?

    /** The size of the code, and how wide its tabs are. */
    val fontSize: Float
    val tabSize: Int

    /**
     * The changes that are to stay out of what is done with the file, by their
     * [FileDiff.changeStarts], each with a tick that puts it in; `null` where there is no choice.
     */
    val leftOut: Set<Int>? get() = null

    /** Puts the change that starts at the line [start] of the old text in, or leaves it out. */
    fun toggle(start: Int) {}

    /** Shows the editors again. */
    fun close()

    /** Adds what can be done with the file to the [row] over the lines, in buttons as high as [height]. */
    fun buttons(row: Div, height: Px)
}

/**
 * What differs between two texts of a file, over the editors: the lines that are gone and
 * those in their place one under the other, with the number of each in the old and the new text.
 * Lines far from a change are left out behind a row that shows them with a click.
 */
internal class DiffView(private val source: DiffSource) : View() {
    /** What shows, or `null` until it is there. */
    var diff: FileDiff? by state(null)
        private set
    private var said: String? by state(null)
    private var opened: Set<Int> by state(emptySet())
    private var rows: List<DiffRow> = emptyList()
    private var oldCode: Highlighter? = null
    private var newCode: Highlighter? = null
    private val tokens = Tokens()
    private val scratch = StringBuilder()

    fun clear() {
        diff = null
        said = null
    }

    /**
     * Reads both texts of the file [name] and shows how they differ, or says why it cannot. What
     * showed stays until then. [keepOpened] leaves the rows open that were opened.
     */
    suspend fun compare(name: String, keepOpened: Boolean, old: suspend () -> String, new: suspend () -> String) {
        try {
            val before = old()
            val after = new()
            if ('\u0000' in before || '\u0000' in after) return say("Not a text")
            show(withContext(Dispatchers.Default) { FileDiff(before, after) }, name, keepOpened)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            say(failure.message ?: "Could not read $name")
        }
    }

    private fun say(text: String) {
        diff = null
        said = text
    }

    private fun show(found: FileDiff, name: String, keepOpened: Boolean) {
        val tokenizer = Tokenizer.forFile(name)
        oldCode = Highlighter(found.old, tokenizer)
        newCode = Highlighter(found.new, tokenizer)
        if (!keepOpened) opened = emptySet()
        rows = found.rows(opened = opened)
        said = if (rows.isEmpty()) "The text is the same" else null
        diff = found
    }

    private fun open(gap: DiffRow.Gap) {
        opened = opened + gap.new
        rows = diff?.rows(opened = opened).orEmpty()
    }

    override fun render(): Element {
        val palette = theme.palette
        val path = source.path
        val found = diff
        val note = said
        opened
        val phone = windowSizeClass() == SizeClass.Compact
        return div {
            id("comparison")
            col(); sizeFull(); minW(0.px); minH(0.px); bg(palette.surface)
            label("Changes in ${path?.let { PathText.name(it) }.orEmpty()}")
            if (path == null) return@div
            div {
                row(); itemsCenter(); gap(if (phone) 4.px else 8.px); h(if (phone) 48.px else 32.px); pl(12.px); pr(6.px); shrink0(); borderB(1.px); borderColor(palette.border)
                text(PathText.name(path)) { medium(); maxLines(1); minW(0.px); ellipsis() }
                if (found != null) {
                    val colors = CodeColors.forTheme(theme)
                    if (found.added > 0) text("+${found.added}") { textColor(colors.addedName); shrink0(); textSize(12.px) }
                    if (found.removed > 0) text("−${found.removed}") { textColor(palette.danger); shrink0(); textSize(12.px) }
                }
                spacer()
                source.buttons(this, if (phone) 40.px else 26.px)
                button("×", ButtonVariant.Ghost) { id("closeComparison"); label("Back"); if (phone) { size(44.px); textSize(20.px) } else h(26.px); shrink0(); onClick { source.close() } }
            }
            if (found != null && rows.isNotEmpty()) lines(this, found)
            else if (note != null) div { flex1(); center(); text(note) { textColor(palette.textMuted) } }
        }
    }

    private fun lines(box: Div, found: FileDiff) {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val size = source.fontSize
        val tab = source.tabSize
        val shownRows = rows
        val out = if (found.splits) source.leftOut else null
        // A line is not as high as a finger needs it; on a phone all of the change takes a tap.
        val phone = windowSizeClass() == SizeClass.Compact
        val lineHeight = size * 1.5f
        val digits = maxOf(found.old.lineCount, found.new.lineCount).toString().length
        val numberWidth = (digits * size * 0.62f + 14f).px
        val newBack = colors.added.withAlpha(if (theme.isDark) 0.16f else 0.2f)
        val goneBack = palette.danger.withAlpha(if (theme.isDark) 0.16f else 0.1f)
        // Behind the lines that stay out.
        val fadedNew = colors.added.withAlpha(if (theme.isDark) 0.06f else 0.08f)
        val fadedGone = palette.danger.withAlpha(if (theme.isDark) 0.06f else 0.04f)
        box.uniformList(shownRows.size, lineHeight.px, block = {
            // The keys stay with the list of files, whose next file they show.
            id("diffLines"); keepFocus(); flex1(); minH(0.px); overflowXScroll(); py(4.px)
            fontFamily("monospace"); textSize(size.px)
        }) { index ->
            row(); itemsCenter(); h(lineHeight.px); minW(100.percent)
            when (val line = shownRows[index]) {
                is DiffRow.Gap -> {
                    id("gap-${line.new}")
                    px(12.px); bg(palette.window); cursorPointer(); keepFocus()
                    role(Role.Button); label("Show ${line.count} lines")
                    hover { bg(palette.surfaceHover) }
                    text("⋯ ${line.count} lines") { textColor(palette.textMuted); singleLine() }
                    onClick { open(line) }
                }
                is DiffRow.Line -> {
                    val change = if (out == null) -1 else found.changeOf(line)
                    val goes = out == null || change !in out
                    if (line.isAdded) bg(if (goes) newBack else fadedNew)
                    else if (line.isRemoved) bg(if (goes) goneBack else fadedGone)
                    if (out != null && change >= 0 && phone) {
                        keepFocus(); onClick { source.toggle(change) }
                    }
                    div {
                        row(); itemsCenter(); h(lineHeight.px); shrink0()
                        if (out != null) {
                            if (change >= 0) {
                                // The numbers are part of the tick.
                                id("change"); cursorPointer(); keepFocus(); onClick { source.toggle(change) }
                            }
                            div {
                                row(); justifyEnd(); w((TICK + 8f).px); shrink0()
                                val before = (shownRows.getOrNull(index - 1) as? DiffRow.Line)?.let { found.changeOf(it) } ?: -1
                                if (change >= 0 && before != change) checkbox(goes, style = {
                                    id("tick"); label("Commit the change at line ${(if (line.isRemoved) line.old else line.new) + 1}"); shrink0()
                                }) { source.toggle(change) }
                            }
                        }
                        number(this, line.old, numberWidth, colors)
                        number(this, line.new, numberWidth, colors)
                    }
                    // The sign says it as well, for whoever does not tell the colours apart.
                    text(if (line.isAdded) "+" else if (line.isRemoved) "−" else " ") {
                        w((size * 1.4f).px); shrink0(); textCenter(); textColor(if (line.isAdded) colors.addedName else palette.danger)
                    }
                    val code = if (line.isRemoved) oldCode else newCode
                    if (code != null) addPieces(this, code.tokens(if (line.isRemoved) line.old else line.new, tokens), tokens, colors, tab, scratch)
                    div { w(12.px); shrink0() }
                }
            }
        }
    }

    private companion object {
        // How wide the box of a tick is.
        const val TICK = 16f
    }

    private fun number(row: Div, line: Int, width: Px, colors: CodeColors) {
        row.div {
            row(); justifyEnd(); w(width); shrink0()
            if (line >= 0) text("${line + 1}") { textColor(colors.gutter); singleLine() }
        }
    }
}
