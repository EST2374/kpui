package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.Conflict
import dev.kpui.editor.model.ConflictSide
import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.ThreeSides
import dev.kpui.editor.model.Tokenizer
import dev.kpui.editor.model.Tokens

/**
 * The conflicts of the file in [code] with its three sides beside each other ([ThreeSides]):
 * mine, what the merge has now, and theirs. A side's lines are taken with the arrow at them, or
 * with the bar over it as in the text, and each step is one of the text's to undo. It shows in the
 * place of the text, which is where anything else is typed.
 */
internal class ThreeSidesView(private val code: CodeView, private val fileName: () -> String?) : View() {
    /** Where the keyboard is while this shows. */
    val focus = FocusHandle()

    // The colours of mine, the result and theirs, each for as long as its text is the same.
    private val colored = arrayOfNulls<Highlighter>(3)
    private val tokens = Tokens()
    private val scratch = StringBuilder()
    private val scroll = ScrollHandle()

    // How far the lines are moved to the left, in all three at once: what is compared stays beside each other.
    private var aside: Float by state(0f)
    private var width = 0f

    // The widest line that was drawn, as far as a list knows that which only builds what is in view.
    private var widest = 0f

    // The conflict that was last brought into view, by its row, and what the marks called the sides.
    private var shownRow = -1
    private var names: Pair<String, String> = "" to ""

    /** Forgets what was looked at, for the next time it shows. */
    fun reset() {
        aside = 0f
        widest = 0f
        shownRow = -1
        names = "" to ""
    }

    private fun highlighter(index: Int, rope: Rope): Highlighter {
        val kept = colored[index] ?: return Highlighter(rope, Tokenizer.forFile(fileName().orEmpty())).also { colored[index] = it }
        if (kept.rope !== rope) kept.rope = rope
        return kept
    }

    private fun move(by: Float) {
        val sides = code.threeSides() ?: return
        val end = widest + numberWidth(sides) + TAKE + 12f - width / 3f
        aside = (aside + by).coerceIn(0f, end.coerceAtLeast(0f))
    }

    private fun numberWidth(sides: ThreeSides): Float = maxOf(sides.mine.lineCount, sides.result.lineCount, sides.theirs.lineCount).toString().length * code.fontSize * CHAR_WIDTH + 14f

    // Brings the conflict that the caret is in into view, once it is another one.
    private fun follow(sides: ThreeSides, current: Int, lineHeight: Float) {
        val block = if (current < 0) null else sides.blocks.firstOrNull { it.conflict == current }
        val row = block?.firstRow ?: -1
        if (row == shownRow) return
        shownRow = row
        if (block != null) scroll.scrollToY((row - LINES_ABOVE).coerceAtLeast(0) * lineHeight)
    }

    private fun onKey(event: KeyEvent) {
        val primary = event.modifiers.control || event.modifiers.meta
        when {
            event.key == Keys.Escape -> {
                code.showsSides = false
                code.focus.focus()
            }
            primary && event.key == "z" -> if (event.modifiers.shift) code.redo() else code.undo()
            primary || event.modifiers.alt -> event.propagate()
            event.key == Keys.Up -> code.goToConflict(forward = false)
            event.key == Keys.Down -> code.goToConflict()
            event.key == Keys.Left -> move(-STEP)
            event.key == Keys.Right -> move(STEP)
            event.key == Keys.PageUp -> scroll.scrollToY(scroll.scrollY - PAGE)
            event.key == Keys.PageDown -> scroll.scrollToY(scroll.scrollY + PAGE)
            else -> event.propagate()
        }
    }

    override fun render(): Element {
        val palette = theme.palette
        val colors = CodeColors.forTheme(theme)
        val sides = code.threeSides()
        val all = code.conflicts()
        val here = code.conflictAtCaret()
        val current = if (here == null) -1 else all.indexOf(here)
        val size = code.fontSize
        val lineHeight = size * 1.5f
        all.firstOrNull()?.let { names = it.mine to it.theirs }
        val (mine, theirs) = names
        return div {
            id("mergeSides"); label("Three sides of ${fileName().orEmpty()}")
            col(); flex1(); minW(0.px); minH(0.px); bg(palette.surface)
            trackFocus(focus); onKeyDown { onKey(it) }
            onSizeChange { width = it.width }
            if (sides == null) return@div
            follow(sides, current, lineHeight)
            val numbers = numberWidth(sides).px
            div {
                row(); h(24.px); shrink0(); borderB(1.px); borderColor(palette.border); textSize(12.px); textColor(palette.textMuted)
                fun heading(text: String, first: Boolean = false) = div {
                    row(); itemsCenter(); flex1(); minW(0.px); px(10.px)
                    if (!first) { borderL(1.px); borderColor(palette.border) }
                    text(text) { maxLines(1); ellipsis(); minW(0.px) }
                }
                // "HEAD" says nothing to people, and in a rebase the wrong thing.
                heading(if (mine.isEmpty() || mine == "HEAD") "Mine" else "Mine, $mine", first = true)
                heading("Result")
                heading(if (theirs.isEmpty() || theirs == "HEAD") "Theirs" else "Theirs, $theirs")
            }
            val mineBack = colors.changed.withAlpha(if (theme.isDark) 0.2f else 0.22f)
            val theirsBack = colors.added.withAlpha(if (theme.isDark) 0.16f else 0.2f)
            val openBack = colors.warning.withAlpha(if (theme.isDark) 0.12f else 0.14f)
            val hereBack = colors.warning.withAlpha(if (theme.isDark) 0.26f else 0.3f)
            div {
                col(); flex1(); minH(0.px)
                // Down to the end of the view, also under the last line.
                for (part in 1..2) div { absolute(); left((part * 33.333f).percent); top(0.px); bottom(0.px); w(1.px); bg(palette.border) }
                uniformList(sides.size, lineHeight.px, block = {
                    id("sideLines"); flex1(); minH(0.px); py(4.px); trackScroll(scroll); keepFocus()
                    fontFamily("monospace"); textSize(size.px); textColor(colors.text)
                    onScrollWheel { event ->
                        val by = if (event.deltaX != 0f) event.deltaX else if (event.modifiers.shift) event.deltaY else 0f
                        if (by != 0f) move(by) else event.propagate()
                    }
                }) { index ->
                    val block = sides.blockAt(index)
                    val conflict = block?.conflict ?: -1
                    val isOpen = conflict >= 0
                    row(); h(lineHeight.px); wFull()
                    if (isOpen) onClick { all.getOrNull(conflict)?.let { showConflict(it) } }
                    val isFirst = isOpen && index == block!!.firstRow
                    cell(this, 0, sides.mine, sides.mineAt(index), numbers, if (block != null && (block.mine || isOpen)) mineBack else null, colors)
                    cell(this, 1, sides.result, sides.resultAt(index), numbers, if (!isOpen) null else if (conflict == current) hereBack else openBack, colors)
                    cell(this, 2, sides.theirs, sides.theirsAt(index), numbers, if (block != null && (block.theirs || isOpen)) theirsBack else null, colors)
                    if (isFirst) {
                        take(this, "takeMine", "→", "Keep my lines", lineHeight) { left((33.33f).percent); ml((-TAKE - 2f).px) }.onClick { keep(all.getOrNull(conflict), ConflictSide.Mine) }
                        take(this, "takeTheirs", "←", "Keep their lines", lineHeight) { left((66.67f).percent); ml(2.px) }.onClick { keep(all.getOrNull(conflict), ConflictSide.Theirs) }
                    }
                }
            }
        }
    }

    private fun showConflict(conflict: Conflict) {
        // The one that was clicked is in view.
        shownRow = code.threeSides()?.blocks?.firstOrNull { it.conflict == code.conflicts().indexOf(conflict) }?.firstRow ?: -1
        code.goTo(conflict)
    }

    private fun keep(conflict: Conflict?, side: ConflictSide) {
        code.goTo(conflict ?: return)
        code.resolveConflict(side)
    }

    private fun take(row: Div, key: String, sign: String, says: String, height: Float, place: Div.() -> Unit): Div = row.div {
        id(key); role(Role.Button); label(says); tooltip(says); keepFocus(); cursorPointer()
        absolute(); top(0.px); place()
        center(); w(TAKE.px); h(height.px); rounded(4.px); bg(theme.palette.accent)
        hover { opacity(0.85f) }
        text(sign) { textColor(theme.palette.onAccent); singleLine() }
    }

    private fun cell(row: Div, index: Int, rope: Rope, line: Int, numbers: Px, back: Color?, colors: CodeColors) {
        row.div {
            row(); itemsCenter(); flex1(); minW(0.px); hFull(); overflowHidden()
            // The line between the sides is under it.
            if (index > 0) ml(1.px)
            if (back != null) bg(back)
            if (line < 0) return@div
            // Room for the arrows, which stand at the middle: they cover no number and no letter.
            if (index == 0) pr((TAKE + 4f).px)
            div {
                row(); justifyEnd(); w(if (index == 2) numbers + (TAKE - 4f).px else numbers); pr(8.px); shrink0()
                text("${line + 1}") { textColor(colors.gutter); singleLine() }
            }
            div {
                row(); itemsCenter(); flex1(); minW(0.px); hFull(); overflowHidden()
                div {
                    row(); shrink0(); ml((-aside).px)
                    onSizeChange { widest = maxOf(widest, it.width) }
                    addPieces(this, highlighter(index, rope).tokens(line, tokens), tokens, colors, code.tabSize, scratch)
                }
            }
        }
    }

    private companion object {
        // How wide a digit is at most, in the size of the text.
        const val CHAR_WIDTH = 0.62f

        // How wide the arrow at a side's lines is.
        const val TAKE = 22f

        // How many lines show above a conflict that is gone to.
        const val LINES_ABOVE = 4

        // How far an arrow key and a page go, in logical pixels.
        const val STEP = 40f
        const val PAGE = 320f
    }
}
