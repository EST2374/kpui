package dev.kpui

import kotlin.math.max
import kotlin.math.min

/**
 * A terminal: a grid of cells that a program writes to with text and VT/ANSI escape sequences
 * (what `xterm` understands), with a scrollback above the screen, a cursor and an alternate
 * screen for full-screen programs. [terminalGrid] shows one and turns keys, typed text, pastes
 * and the mouse into what it sends to the program.
 *
 * The terminal does not run a program itself. Its host connects it to one: what the program
 * prints goes to [write], what the terminal sends goes to [onSend], and [onResize] tells the
 * program the new size (a pseudo-terminal's `TIOCSWINSZ`).
 *
 * ```
 * val terminal = Terminal()
 * terminal.onSend = { bytes -> process.outputStream.write(bytes) }
 * // on the UI thread, with what the program printed:
 * terminal.write(bytes, 0, count)
 * ```
 *
 * Call it on the UI thread ([Kpui.uiDispatcher]): the grids that show it are drawn again after
 * every [write].
 */
class Terminal(
    columns: Int = 80,
    rows: Int = 24,
    /** How many lines that scrolled off the top are kept. */
    val scrollbackLimit: Int = 2000,
) : Entity() {
    /** How many cells a line has. */
    var columns: Int = max(1, columns)
        private set

    /** How many lines the screen has, without the scrollback. */
    var rows: Int = max(1, rows)
        private set

    /** What the program called the window (OSC 0 and 2), empty until it does. */
    var title: String by state("")
        private set

    /** Receives what the terminal sends to the program: keys, typed text, pastes and answers to queries. */
    var onSend: (ByteArray) -> Unit = {}

    /** Called when the size changes, with the new [columns] and [rows]. */
    var onResize: (columns: Int, rows: Int) -> Unit = { _, _ -> }

    /** Called when the program rings the bell (BEL). */
    var onBell: () -> Unit = {}

    // -----------------------------------------------------------------------------------------
    // Cells
    // -----------------------------------------------------------------------------------------

    private var serial = 0

    internal fun nextId(): Int = ++serial

    private var mainScreen = Array(this.rows) { TerminalLine(this.columns, nextId()) }
    private var altScreen = Array(this.rows) { TerminalLine(this.columns, nextId()) }

    /** The lines on the screen now, the main one or the alternate one. */
    internal var screen = mainScreen
        private set

    // Lines that scrolled off the top of the main screen, oldest first, in a ring.
    private var history = arrayOfNulls<TerminalLine>(max(0, scrollbackLimit))
    private var historyStart = 0

    /** How many lines the scrollback holds. */
    var scrollbackSize = 0
        private set

    /** How many lines left the scrollback for good: line numbers of [historyLine] count from here. */
    internal var evicted = 0L
        private set

    /** How many lines went into the scrollback in all, so a grid scrolled back can stay where it is. */
    internal var pushed = 0L
        private set

    // Lines given up by the screen or the scrollback, to be used again before new ones are made.
    private val spare = ArrayList<TerminalLine>()

    // Characters with marks combined onto them ("e" and U+0301) are kept here; a cell refers to
    // one by a negative number, see `TerminalLine.chars`.
    internal val clusters = ArrayList<String>()

    /** The line [index] lines from the top of the scrollback, 0 the oldest kept. */
    internal fun historyLine(index: Int): TerminalLine = history[(historyStart + index) % history.size]!!

    /**
     * The line at [index] of everything a grid can show: the scrollback, then the screen. The
     * alternate screen has no scrollback of its own; the main one's stays above it.
     */
    internal fun lineAt(index: Int): TerminalLine =
        if (index < scrollbackSize) historyLine(index) else screen[index - scrollbackSize]

    // -----------------------------------------------------------------------------------------
    // Cursor and modes
    // -----------------------------------------------------------------------------------------

    /** The cursor's column, from 0. */
    var cursorColumn = 0
        private set

    /** The cursor's line on the screen, from 0. */
    var cursorRow = 0
        private set

    // The cursor is past the last column: the next character goes on a new line (DECAWM).
    private var pendingWrap = false

    /** Whether the program shows the cursor (DECTCEM, `CSI ? 25 h`). */
    var cursorVisible = true
        private set

    /** The shape the program asked for with DECSCUSR (`CSI Ps SP q`). */
    var cursorShape = CursorShape.Block
        private set

    /**
     * Whether the cursor blinks while it rests, as a terminal's does unless the program asks
     * for a steady one: with DECSCUSR's even shapes (`CSI 2 SP q`, 4, 6) or `CSI ? 12 l`.
     */
    var cursorBlinks = true
        private set

    /** Whether the alternate screen is shown, as full-screen programs (`vim`, `less`) use it. */
    val isAlternateScreen: Boolean get() = screen === altScreen

    /** Whether the cursor keys send their application form, `ESC O A` (DECCKM). */
    var applicationCursorKeys = false
        private set

    /** Whether a paste is wrapped in `ESC [200~` and `ESC [201~`, so the program can tell it from typing. */
    var bracketedPaste = false
        private set

    /** Which mouse events the program asked for (modes 1000, 1002 and 1003). */
    var mouseTracking = MouseTracking.None
        private set

    // Mouse reports in the SGR form (mode 1006), which has no limit on the coordinates.
    internal var sgrMouse = false
        private set

    // Focus in and out reported as `ESC [I` and `ESC [O` (mode 1004).
    private var focusEvents = false
    private var autoWrap = true
    private var insertMode = false
    private var originMode = false
    private var newLineMode = false

    private var scrollTop = 0
    private var scrollBottom = this.rows - 1
    private var tabStops = BooleanArray(this.columns) { it % 8 == 0 && it > 0 }

    // What the next character is written with.
    private var penFg = 0
    private var penBg = 0
    private var penAttrs = 0

    // G0 and G1, and which of them is in use: `true` for DEC's line drawing set.
    private var g0Graphics = false
    private var g1Graphics = false
    private var useG1 = false

    private class Saved(
        val column: Int, val row: Int, val fg: Int, val bg: Int, val attrs: Int,
        val g0: Boolean, val g1: Boolean, val useG1: Boolean, val origin: Boolean, val pendingWrap: Boolean,
    )

    private var savedMain: Saved? = null
    private var savedAlt: Saved? = null

    // -----------------------------------------------------------------------------------------
    // Writing
    // -----------------------------------------------------------------------------------------

    private val viewers = ArrayList<TerminalViewer>()
    private var changed = false

    /** Writes what a program printed, UTF-8 encoded; a character cut off at the end is completed by the next call. */
    fun write(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        val end = offset + length
        var i = offset
        while (i < end) {
            val b = bytes[i++].toInt() and 0xFF
            if (utf8Need == 0) {
                when {
                    b < 0x80 -> accept(b)
                    b in 0xC2..0xDF -> { utf8Need = 1; utf8Code = b and 0x1F; utf8Min = 0x80 }
                    b in 0xE0..0xEF -> { utf8Need = 2; utf8Code = b and 0x0F; utf8Min = 0x800 }
                    b in 0xF0..0xF4 -> { utf8Need = 3; utf8Code = b and 0x07; utf8Min = 0x10000 }
                    else -> accept(REPLACEMENT)
                }
            } else if ((b and 0xC0) == 0x80) {
                utf8Code = (utf8Code shl 6) or (b and 0x3F)
                if (--utf8Need == 0) {
                    val code = utf8Code
                    accept(if (code < utf8Min || code > 0x10FFFF || code in 0xD800..0xDFFF) REPLACEMENT else code)
                }
            } else {
                // A sequence cut short: what it had is one bad character, and this byte starts anew.
                utf8Need = 0
                accept(REPLACEMENT)
                i--
            }
        }
        finish()
    }

    /** Writes [text] as if a program had printed it, escape sequences included. */
    fun write(text: String) {
        var i = 0
        while (i < text.length) {
            val code = codePointAt(text, i)
            i += if (code > 0xFFFF) 2 else 1
            accept(code)
        }
        finish()
    }

    private var utf8Need = 0
    private var utf8Code = 0
    private var utf8Min = 0

    private fun finish() {
        if (!changed) return
        changed = false
        for (i in viewers.indices.reversed()) viewers[i].changed()
    }

    /** Has [viewer] told after every change, until the returned subscription is cancelled. */
    internal fun watch(viewer: TerminalViewer): Subscription {
        viewers.add(viewer)
        return Subscription { viewers.remove(viewer) }
    }

    /**
     * Changes the size. With another number of columns the lines are wrapped anew, as far back
     * as the scrollback goes: what a program printed as one line stays one, over as many lines
     * as the width needs, and comes back together on a wider screen, with the cursor on the
     * character it was on. The alternate screen is cut or filled up instead, since its program
     * draws it again. A lower screen moves its top lines into the scrollback, keeping the cursor
     * on the screen, and a taller one brings them back. Calls [onResize] when the size changed.
     */
    fun resize(columns: Int, rows: Int) {
        if (setSize(columns, rows)) {
            onResize(this.columns, this.rows)
            changed = true
            finish()
        }
    }

    /**
     * [resize] for a grid that fits the terminal to its box while it paints: the grids are not
     * told, since the one asking draws the new size in this very paint.
     */
    internal fun resizeFromGrid(columns: Int, rows: Int) {
        if (setSize(columns, rows)) {
            changed = false
            onResize(this.columns, this.rows)
        }
    }

    /**
     * How often the lines were wrapped anew for another width. A line's number from before
     * says nothing after it, so a grid drops its selection when this changed.
     */
    internal var reflows = 0
        private set

    private fun setSize(columns: Int, rows: Int): Boolean {
        val newColumns = max(1, columns)
        val newRows = max(1, rows)
        if (newColumns == this.columns && newRows == this.rows) return false
        val wasAlt = isAlternateScreen
        // The main screen's cursor is the saved one while the alternate screen shows.
        val saved = savedMain
        mainCursorRow = if (wasAlt) (saved?.row ?: 0) else cursorRow
        mainCursorColumn = if (wasAlt) (saved?.column ?: 0) else cursorColumn
        mainPendingWrap = if (wasAlt) (saved?.pendingWrap ?: false) else pendingWrap
        val lines = ArrayList<TerminalLine>(max(newRows, this.rows))
        if (newColumns != this.columns) {
            reflow(newColumns, lines)
            for (line in altScreen) line.resize(newColumns, nextId())
            tabStops = BooleanArray(newColumns) { if (it < tabStops.size) tabStops[it] else it % 8 == 0 && it > 0 }
            this.columns = newColumns
        } else {
            lines.addAll(mainScreen)
        }
        if (lines.size != newRows) {
            // The main screen: what no longer fits goes into the scrollback from the top, after
            // the empty lines below the cursor; more room takes lines back from the scrollback.
            if (newRows < lines.size) {
                while (lines.size > newRows && lines.size - 1 > mainCursorRow && lines.last().isBlank()) spare.add(lines.removeAt(lines.size - 1))
                while (lines.size > newRows) {
                    pushHistory(lines.removeAt(0))
                    mainCursorRow--
                }
            } else {
                while (lines.size < newRows && scrollbackSize > 0) {
                    lines.add(0, popHistory())
                    mainCursorRow++
                }
                while (lines.size < newRows) lines.add(blankLine(0))
            }
        }
        // A line that came out of the scrollback, or that fitted as it was, can be of another width.
        for (line in lines) if (line.chars.size != newColumns) line.resize(newColumns, nextId())
        mainScreen = lines.toTypedArray()
        if (newRows != this.rows) {
            val alt = ArrayList<TerminalLine>(newRows)
            for (i in 0 until min(newRows, altScreen.size)) alt.add(altScreen[i])
            while (alt.size < newRows) alt.add(blankLine(0))
            altScreen = alt.toTypedArray()
            this.rows = newRows
        }
        screen = if (wasAlt) altScreen else mainScreen
        mainCursorRow = mainCursorRow.coerceIn(0, newRows - 1)
        mainCursorColumn = mainCursorColumn.coerceIn(0, newColumns - 1)
        if (wasAlt) {
            if (saved != null) {
                savedMain = Saved(
                    mainCursorColumn, mainCursorRow, saved.fg, saved.bg, saved.attrs,
                    saved.g0, saved.g1, saved.useG1, saved.origin, mainPendingWrap,
                )
            }
            cursorRow = cursorRow.coerceIn(0, newRows - 1)
            cursorColumn = cursorColumn.coerceIn(0, newColumns - 1)
            pendingWrap = false
        } else {
            cursorRow = mainCursorRow
            cursorColumn = mainCursorColumn
            pendingWrap = mainPendingWrap
        }
        scrollTop = 0
        scrollBottom = this.rows - 1
        changed = true
        return true
    }

    // -----------------------------------------------------------------------------------------
    // Wrapping the lines anew for another width
    // -----------------------------------------------------------------------------------------

    // The main screen's cursor while the size changes: [reflow] moves it with its character.
    private var mainCursorRow = 0
    private var mainCursorColumn = 0
    private var mainPendingWrap = false

    // The cells of one line as the program printed it, taken from the lines it was wrapped over.
    private var flatChars = IntArray(0)
    private var flatFg = IntArray(0)
    private var flatBg = IntArray(0)
    private var flatAttrs = IntArray(0)

    /**
     * Wraps the scrollback and the main screen anew for [newColumns]. The scrollback then holds
     * what is above the line the screen began with, [screenLines] gets the rest, which can be
     * more or fewer lines than the screen has, and the cursor is where its character went.
     *
     * A line that was not wrapped and fits is kept as it is, with its id, so a grid draws it
     * from what it kept; most lines of most sessions are such.
     */
    private fun reflow(newColumns: Int, screenLines: ArrayList<TerminalLine>) {
        val oldTop = scrollbackSize
        val total = oldTop + mainScreen.size
        val cursorLine = oldTop + mainCursorRow
        // A cursor that waits to wrap stands behind the last column.
        val cursorOffset = mainCursorColumn + if (mainPendingWrap) 1 else 0
        val out = ArrayList<TerminalLine>(total)
        var newTop = 0
        var newCursorLine = 0
        var newCursorColumn = 0
        var newPendingWrap = false

        var i = 0
        while (i < total) {
            var j = i
            while (j < total - 1 && mainLine(j, oldTop).wrapped) j++
            val first = mainLine(i, oldTop)
            if (j == i && first.contentLength() <= newColumns) {
                if (i == oldTop) newTop = out.size
                if (i == cursorLine) {
                    newCursorLine = out.size
                    newCursorColumn = min(cursorOffset, newColumns - 1)
                    newPendingWrap = autoWrap && cursorOffset == newColumns && first.contentLength() == newColumns
                }
                first.wrapped = false
                out.add(first)
                i++
                continue
            }

            // Lines i to j are one line of the program: its cells in a row.
            var count = 0
            var topIndex = -1
            var cursorIndex = -1
            var cursorPast = 0
            var lastLength = 0
            for (k in i..j) {
                val source = mainLine(k, oldTop)
                val last = k == j
                var length = if (last) source.contentLength() else source.chars.size
                // The cell a wide character left empty when it went to the next line is not text.
                if (!last && length > 0 && source.chars[length - 1] == 0) {
                    val next = mainLine(k + 1, oldTop)
                    if (next.chars.size > 1 && next.chars[1] == WIDE_TAIL) length--
                }
                if (k == oldTop) topIndex = count
                if (k == cursorLine) {
                    cursorIndex = count + min(cursorOffset, length)
                    if (last) cursorPast = max(0, cursorOffset - length)
                }
                ensureFlat(count + length)
                source.chars.copyInto(flatChars, count, 0, length)
                source.fg.copyInto(flatFg, count, 0, length)
                source.bg.copyInto(flatBg, count, 0, length)
                source.attrs.copyInto(flatAttrs, count, 0, length)
                count += length
                if (last) lastLength = length
            }

            var line = TerminalLine(newColumns, nextId())
            var column = 0
            var p = 0
            while (p < count) {
                var c = flatChars[p]
                val width = if (p + 1 < count && flatChars[p + 1] == WIDE_TAIL) 2 else 1
                // One column cannot hold a wide character: an empty cell stands for it.
                if (c == WIDE_TAIL || (width == 2 && newColumns < 2)) c = 0
                if (column + min(width, newColumns) > newColumns) {
                    line.wrapped = true
                    out.add(line)
                    line = TerminalLine(newColumns, nextId())
                    column = 0
                }
                if (p == topIndex || (width == 2 && p + 1 == topIndex)) newTop = out.size
                if (p == cursorIndex) {
                    newCursorLine = out.size
                    newCursorColumn = column
                } else if (width == 2 && p + 1 == cursorIndex) {
                    newCursorLine = out.size
                    newCursorColumn = min(column + 1, newColumns - 1)
                }
                line.chars[column] = c
                line.fg[column] = flatFg[p]
                line.bg[column] = flatBg[p]
                line.attrs[column] = flatAttrs[p]
                if (width == 2 && newColumns >= 2) {
                    line.chars[column + 1] = WIDE_TAIL
                    line.fg[column + 1] = flatFg[p + 1]
                    line.bg[column + 1] = flatBg[p + 1]
                    line.attrs[column + 1] = flatAttrs[p + 1]
                    column += 2
                } else {
                    column++
                }
                p += width
            }
            if (topIndex >= count) newTop = out.size
            if (cursorIndex >= count) {
                newCursorLine = out.size
                newCursorColumn = min(column + cursorPast, newColumns - 1)
                // Right behind a line that is full, the cursor waits to wrap, as it does after
                // the program printed that line at this width.
                newPendingWrap = autoWrap && cursorPast == 0 && column == newColumns
            }
            // What the line ends in without text (a background up to the edge) goes as far as
            // there is room, and makes no line of its own.
            val tail = mainLine(j, oldTop)
            var t = lastLength
            while (t < tail.chars.size && column < newColumns) {
                line.fg[column] = tail.fg[t]
                line.bg[column] = tail.bg[t]
                line.attrs[column] = tail.attrs[t]
                column++
                t++
            }
            out.add(line)
            i = j + 1
        }

        // The scrollback is what is above the screen's first line now, up to its limit.
        history.fill(null)
        historyStart = 0
        val before = scrollbackSize
        val dropped = max(0, newTop - history.size)
        evicted += dropped
        scrollbackSize = newTop - dropped
        for (n in 0 until scrollbackSize) history[n] = out[dropped + n]
        pushed += scrollbackSize - before
        for (n in newTop until out.size) screenLines.add(out[n])
        mainCursorRow = newCursorLine - newTop
        mainCursorColumn = newCursorColumn
        mainPendingWrap = newPendingWrap
        reflows++
    }

    // The line [index] of the scrollback and the main screen, whichever screen shows.
    private fun mainLine(index: Int, top: Int): TerminalLine = if (index < top) historyLine(index) else mainScreen[index - top]

    private fun ensureFlat(size: Int) {
        if (flatChars.size >= size) return
        val grown = max(size, flatChars.size * 2)
        flatChars = flatChars.copyOf(grown)
        flatFg = flatFg.copyOf(grown)
        flatBg = flatBg.copyOf(grown)
        flatAttrs = flatAttrs.copyOf(grown)
    }

    /** Tells the program that the grid got or lost the keyboard's focus, if it asked (mode 1004). */
    fun focusChanged(focused: Boolean) {
        if (focusEvents) send(if (focused) "\u001b[I" else "\u001b[O")
    }

    // -----------------------------------------------------------------------------------------
    // Reading
    // -----------------------------------------------------------------------------------------

    /** The text of the screen's line [row], without the spaces at its end. */
    fun lineText(row: Int): String = screen[row].text(this, 0, columns).trimEnd()

    /** The screen's lines, each without the spaces at its end, joined by line breaks. */
    val screenText: String
        get() = (0 until rows).joinToString("\n") { lineText(it) }

    /** The character in the cell, as a string; empty for an empty cell and for the right half of a wide character. */
    fun charAt(column: Int, row: Int): String {
        val c = screen[row].chars[column]
        return when {
            c == 0 || c == WIDE_TAIL -> ""
            c < 0 -> clusters[-c - 2]
            else -> codePointString(c)
        }
    }

    /** How the cell is drawn: its colours and attributes. */
    fun cellStyle(column: Int, row: Int): TerminalCellStyle {
        val line = screen[row]
        return TerminalCellStyle(line.fg[column], line.bg[column], line.attrs[column])
    }

    /**
     * The text from the cell ([startColumn], [startLine]) up to the cell before ([endColumn],
     * [endLine]), lines counted as in [lineAt] after [evicted]; lines the program wrapped are
     * joined without a break.
     */
    internal fun textBetween(startLine: Long, startColumn: Int, endLine: Long, endColumn: Int): String {
        val out = StringBuilder()
        val total = scrollbackSize + rows
        var line = max(startLine, evicted)
        while (line <= endLine) {
            val index = (line - evicted).toInt()
            if (index >= total) break
            val content = lineAt(index)
            val from = if (line == startLine) startColumn else 0
            val to = if (line == endLine) endColumn else content.chars.size
            val text = content.text(this, from, min(to, content.chars.size))
            when {
                line == endLine -> out.append(text)
                content.wrapped -> out.append(text)
                else -> out.append(text.trimEnd()).append('\n')
            }
            line++
        }
        return out.toString()
    }

    // -----------------------------------------------------------------------------------------
    // Input to the program
    // -----------------------------------------------------------------------------------------

    /**
     * Sends what [key] (a [KeyEvent]'s name) with [modifiers] means to a program, as xterm
     * does: arrows, function keys, Control with a letter, Alt as a leading Escape. Returns
     * `false` for what is typed text instead (a letter without Control or Alt), which comes
     * through [type], and for keys with the meta key (Command), which belong to the app.
     */
    fun press(key: String, modifiers: Modifiers = Modifiers.None): Boolean {
        val bytes = keyBytes(key, modifiers) ?: return false
        onSend(bytes)
        return true
    }

    /** Sends typed text to the program. */
    fun type(text: String) {
        if (text.isNotEmpty()) onSend(text.encodeToByteArray())
    }

    /**
     * Sends pasted text: line breaks become what Enter sends, and in [bracketedPaste] mode the
     * text is marked as pasted, with the marker's own sequence taken out of it.
     */
    fun paste(text: String) {
        var body = text.replace("\r\n", "\r").replace('\n', '\r')
        if (bracketedPaste) body = "\u001b[200~" + body.replace("\u001b[201~", "") + "\u001b[201~"
        type(body)
    }

    internal fun keyBytes(key: String, modifiers: Modifiers): ByteArray? {
        if (modifiers.meta) return null
        val m = modifierParameter(modifiers)
        val prefix = if (modifiers.alt) "\u001b" else ""
        fun cursor(final: Char): String = when {
            m > 1 -> "\u001b[1;$m$final"
            applicationCursorKeys -> "\u001bO$final"
            else -> "\u001b[$final"
        }
        fun tilde(code: Int): String = if (m > 1) "\u001b[$code;$m~" else "\u001b[$code~"
        fun ss3(final: Char): String = if (m > 1) "\u001b[1;$m$final" else "\u001bO$final"
        val text = when (key) {
            Keys.Enter -> prefix + if (newLineMode) "\r\n" else "\r"
            Keys.Backspace -> prefix + if (modifiers.control) "\b" else "\u007f"
            Keys.Tab -> if (modifiers.shift) "\u001b[Z" else prefix + "\t"
            Keys.Escape -> prefix + "\u001b"
            Keys.Up -> cursor('A')
            Keys.Down -> cursor('B')
            Keys.Right -> cursor('C')
            Keys.Left -> cursor('D')
            Keys.Home -> cursor('H')
            Keys.End -> cursor('F')
            "insert" -> tilde(2)
            Keys.Delete -> tilde(3)
            Keys.PageUp -> tilde(5)
            Keys.PageDown -> tilde(6)
            "f1" -> ss3('P')
            "f2" -> ss3('Q')
            "f3" -> ss3('R')
            "f4" -> ss3('S')
            "f5" -> tilde(15)
            "f6" -> tilde(17)
            "f7" -> tilde(18)
            "f8" -> tilde(19)
            "f9" -> tilde(20)
            "f10" -> tilde(21)
            "f11" -> tilde(23)
            "f12" -> tilde(24)
            Keys.Space -> when {
                modifiers.control -> prefix + "\u0000"
                modifiers.alt -> "\u001b "
                else -> return null
            }
            else -> {
                if (key.length != 1) return null
                val c = key[0]
                when {
                    // Control with Alt is AltGr on Windows: the host types the character it makes.
                    modifiers.control && modifiers.alt -> return null
                    modifiers.control -> prefix + (controlCharacter(c) ?: return null)
                    modifiers.alt -> prefix + if (modifiers.shift) c.uppercaseChar() else c
                    else -> return null
                }
            }
        }
        return text.encodeToByteArray()
    }

    private fun controlCharacter(c: Char): String? = when (c) {
        in 'a'..'z' -> (c.code - 'a'.code + 1).toChar().toString()
        in 'A'..'Z' -> (c.code - 'A'.code + 1).toChar().toString()
        '@', '2', ' ' -> "\u0000"
        '[', '3' -> "\u001b"
        '\\', '4' -> "\u001c"
        ']', '5' -> "\u001d"
        '^', '6' -> "\u001e"
        '_', '-', '7' -> "\u001f"
        '8', '?' -> "\u007f"
        else -> null
    }

    private fun modifierParameter(modifiers: Modifiers): Int =
        1 + (if (modifiers.shift) 1 else 0) + (if (modifiers.alt) 2 else 0) + (if (modifiers.control) 4 else 0)

    /**
     * Reports a mouse event to the program in the form it asked for. [button] is 0 to 2 for
     * left, middle and right, 3 for a release in the old form, 64 and 65 for the wheel; with
     * [motion] it is a move. [column] and [row] count from 0.
     */
    internal fun reportMouse(button: Int, column: Int, row: Int, release: Boolean, motion: Boolean, modifiers: Modifiers) {
        var code = button
        if (modifiers.shift) code += 4
        if (modifiers.alt) code += 8
        if (modifiers.control) code += 16
        if (motion) code += 32
        if (sgrMouse) {
            send("\u001b[<$code;${column + 1};${row + 1}${if (release) 'm' else 'M'}")
        } else {
            if (release) code = (code and 3.inv()) or 3
            val x = column + 33
            val y = row + 33
            if (x > 255 || y > 255) return
            onSend(byteArrayOf(0x1b, '['.code.toByte(), 'M'.code.toByte(), (code + 32).toByte(), x.toByte(), y.toByte()))
        }
    }

    private fun send(text: String) = onSend(text.encodeToByteArray())

    // -----------------------------------------------------------------------------------------
    // The parser: Paul Williams' state machine for DEC's terminals, as xterm and VTE follow it
    // -----------------------------------------------------------------------------------------

    private var parserState = GROUND
    private val params = IntArray(MAX_PARAMS)
    private var paramCount = 0
    // Bit i is set when parameter i followed a colon: a sub-parameter, as in `38:2::r:g:b`.
    private var colonMask = 0
    private var privateMarker = 0
    private var intermediate = 0
    private val oscText = StringBuilder()

    private fun accept(code: Int) {
        // Controls act in the middle of a sequence too, except inside a string.
        if (code < 0x20 || code == 0x7F) {
            when (code) {
                0x1B -> {
                    if (parserState == OSC_STRING || parserState == STRING_IGNORE) {
                        parserState = if (parserState == OSC_STRING) OSC_ESCAPE else STRING_ESCAPE
                    } else {
                        clearSequence()
                        parserState = ESCAPE
                    }
                }
                0x18, 0x1A -> parserState = GROUND
                0x07 -> {
                    if (parserState == OSC_STRING) { endOsc(); parserState = GROUND }
                    else if (parserState == STRING_IGNORE) parserState = GROUND
                    else if (parserState == GROUND) onBell()
                }
                0x7F -> {}
                else -> if (parserState != OSC_STRING && parserState != STRING_IGNORE) execute(code)
            }
            return
        }
        when (parserState) {
            GROUND -> print(code)
            ESCAPE -> escape(code)
            ESCAPE_INTERMEDIATE -> {
                if (code in 0x20..0x2F) return
                escapeDispatch(intermediate, code)
                parserState = GROUND
            }
            CSI_ENTRY, CSI_PARAM -> csiParam(code)
            CSI_INTERMEDIATE -> {
                when (code) {
                    in 0x20..0x2F -> intermediate = code
                    in 0x40..0x7E -> { csiDispatch(code); parserState = GROUND }
                    else -> parserState = CSI_IGNORE
                }
            }
            CSI_IGNORE -> if (code in 0x40..0x7E) parserState = GROUND
            OSC_STRING -> if (oscText.length < MAX_OSC) oscText.appendCodePoint(code)
            OSC_ESCAPE -> {
                // ESC \ ends the string; any other ESC starts a sequence of its own.
                endOsc()
                parserState = GROUND
                if (code != '\\'.code) { clearSequence(); parserState = ESCAPE; escape(code) }
            }
            STRING_IGNORE -> {}
            STRING_ESCAPE -> {
                parserState = GROUND
                if (code != '\\'.code) { clearSequence(); parserState = ESCAPE; escape(code) }
            }
        }
    }

    private fun clearSequence() {
        paramCount = 0
        params.fill(0)
        colonMask = 0
        privateMarker = 0
        intermediate = 0
    }

    private fun escape(code: Int) {
        when (code) {
            '['.code -> { clearSequence(); parserState = CSI_ENTRY }
            ']'.code -> { oscText.clear(); parserState = OSC_STRING }
            'P'.code, 'X'.code, '^'.code, '_'.code -> parserState = STRING_IGNORE
            in 0x20..0x2F -> { intermediate = code; parserState = ESCAPE_INTERMEDIATE }
            else -> { escapeDispatch(0, code); parserState = GROUND }
        }
    }

    private fun csiParam(code: Int) {
        when (code) {
            in '0'.code..'9'.code -> {
                if (paramCount == 0) paramCount = 1
                val at = paramCount - 1
                params[at] = min(params[at] * 10 + (code - '0'.code), 65535)
                parserState = CSI_PARAM
            }
            ';'.code, ':'.code -> {
                if (paramCount == 0) paramCount = 1
                if (paramCount < MAX_PARAMS) {
                    if (code == ':'.code) colonMask = colonMask or (1 shl paramCount)
                    params[paramCount++] = 0
                }
                parserState = CSI_PARAM
            }
            '?'.code, '>'.code, '='.code, '<'.code -> {
                if (parserState == CSI_ENTRY) privateMarker = code else parserState = CSI_IGNORE
            }
            in 0x20..0x2F -> { intermediate = code; parserState = CSI_INTERMEDIATE }
            in 0x40..0x7E -> { csiDispatch(code); parserState = GROUND }
            else -> parserState = CSI_IGNORE
        }
    }

    private fun param(index: Int, default: Int): Int {
        val value = if (index < paramCount) params[index] else 0
        return if (value == 0) default else value
    }

    private fun endOsc() {
        val text = oscText.toString()
        val semicolon = text.indexOf(';')
        val command = if (semicolon < 0) text else text.substring(0, semicolon)
        val value = if (semicolon < 0) "" else text.substring(semicolon + 1)
        when (command) {
            "0", "2" -> title = value
        }
        oscText.clear()
    }

    // -----------------------------------------------------------------------------------------
    // What the sequences do
    // -----------------------------------------------------------------------------------------

    private fun execute(code: Int) {
        when (code) {
            0x08 -> { if (cursorColumn > 0) cursorColumn--; pendingWrap = false }
            0x09 -> tab(1)
            0x0A, 0x0B, 0x0C -> { lineFeed(); if (newLineMode) cursorColumn = 0 }
            0x0D -> { cursorColumn = 0; pendingWrap = false }
            0x0E -> useG1 = true
            0x0F -> useG1 = false
        }
        changed = true
    }

    private fun escapeDispatch(intermediate: Int, code: Int) {
        if (intermediate == '('.code || intermediate == ')'.code) {
            val graphics = code == '0'.code
            if (intermediate == '('.code) g0Graphics = graphics else g1Graphics = graphics
            return
        }
        if (intermediate == '#'.code) {
            if (code == '8'.code) fillWithE()
            return
        }
        if (intermediate != 0) return
        when (code) {
            '7'.code -> saveCursor()
            '8'.code -> restoreCursor()
            'D'.code -> lineFeed()
            'E'.code -> { lineFeed(); cursorColumn = 0 }
            'M'.code -> reverseIndex()
            'H'.code -> tabStops[cursorColumn] = true
            'c'.code -> reset()
        }
        changed = true
    }

    private fun csiDispatch(final: Int) {
        changed = true
        if (privateMarker == '?'.code) {
            when (final) {
                'h'.code -> for (i in 0 until max(1, paramCount)) setPrivateMode(params[i], true)
                'l'.code -> for (i in 0 until max(1, paramCount)) setPrivateMode(params[i], false)
            }
            return
        }
        if (privateMarker == '>'.code) {
            if (final == 'c'.code) send("\u001b[>0;10;1c")
            return
        }
        if (privateMarker != 0) return
        if (intermediate == ' '.code) {
            if (final == 'q'.code) {
                val shape = param(0, 1)
                cursorShape = when (shape) {
                    3, 4 -> CursorShape.Underline
                    5, 6 -> CursorShape.Bar
                    else -> CursorShape.Block
                }
                // 0 is the default and 1 its name; both blink, like the odd shapes.
                cursorBlinks = shape == 0 || shape % 2 == 1
            }
            return
        }
        if (intermediate != 0) return
        when (final) {
            'A'.code -> moveCursor(cursorColumn, max(if (cursorRow >= scrollTop) scrollTop else 0, cursorRow - param(0, 1)))
            'B'.code -> moveCursor(cursorColumn, min(if (cursorRow <= scrollBottom) scrollBottom else rows - 1, cursorRow + param(0, 1)))
            'C'.code, 'a'.code -> moveCursor(cursorColumn + param(0, 1), cursorRow)
            'D'.code -> moveCursor(cursorColumn - param(0, 1), cursorRow)
            'E'.code -> moveCursor(0, min(scrollBottom, cursorRow + param(0, 1)))
            'F'.code -> moveCursor(0, max(scrollTop, cursorRow - param(0, 1)))
            'G'.code, '`'.code -> moveCursor(param(0, 1) - 1, cursorRow)
            'H'.code, 'f'.code -> setCursor(param(1, 1) - 1, param(0, 1) - 1)
            'd'.code -> setCursor(cursorColumn, param(0, 1) - 1)
            'I'.code -> tab(param(0, 1))
            'Z'.code -> backTab(param(0, 1))
            'J'.code -> eraseDisplay(param(0, 0))
            'K'.code -> eraseLine(param(0, 0))
            'L'.code -> insertLines(param(0, 1))
            'M'.code -> deleteLines(param(0, 1))
            '@'.code -> insertChars(param(0, 1))
            'P'.code -> deleteChars(param(0, 1))
            'X'.code -> eraseChars(param(0, 1))
            'S'.code -> scrollUp(scrollTop, scrollBottom, param(0, 1))
            'T'.code -> scrollDown(scrollTop, scrollBottom, param(0, 1))
            'b'.code -> repeatLast(param(0, 1))
            'g'.code -> when (param(0, 0)) {
                0 -> tabStops[cursorColumn] = false
                3 -> tabStops.fill(false)
            }
            'h'.code, 'l'.code -> for (i in 0 until max(1, paramCount)) {
                when (params[i]) {
                    4 -> insertMode = final == 'h'.code
                    20 -> newLineMode = final == 'h'.code
                }
            }
            'm'.code -> selectGraphicRendition()
            'n'.code -> when (param(0, 0)) {
                5 -> send("\u001b[0n")
                6 -> send("\u001b[${cursorRow - (if (originMode) scrollTop else 0) + 1};${cursorColumn + 1}R")
            }
            'c'.code -> if (param(0, 0) == 0) send("\u001b[?62;22c")
            'r'.code -> {
                val top = param(0, 1) - 1
                val bottom = min(param(1, rows), rows) - 1
                if (top < bottom) {
                    scrollTop = top
                    scrollBottom = bottom
                    setCursor(0, 0)
                }
            }
            's'.code -> saveCursor()
            'u'.code -> restoreCursor()
        }
    }

    private fun setPrivateMode(mode: Int, on: Boolean) {
        when (mode) {
            1 -> applicationCursorKeys = on
            6 -> { originMode = on; setCursor(0, 0) }
            7 -> autoWrap = on
            12 -> cursorBlinks = on
            25 -> cursorVisible = on
            47, 1047 -> switchScreen(on, clear = mode == 1047 && !on, saveCursor = false)
            1049 -> switchScreen(on, clear = on, saveCursor = true)
            1000 -> mouseTracking = if (on) MouseTracking.Clicks else MouseTracking.None
            1002 -> mouseTracking = if (on) MouseTracking.Drags else MouseTracking.None
            1003 -> mouseTracking = if (on) MouseTracking.Moves else MouseTracking.None
            1004 -> focusEvents = on
            1006 -> sgrMouse = on
            2004 -> bracketedPaste = on
        }
    }

    private fun switchScreen(alternate: Boolean, clear: Boolean, saveCursor: Boolean) {
        if (alternate == isAlternateScreen) return
        if (alternate) {
            if (saveCursor) saveCursor()
            screen = altScreen
            if (clear) for (line in altScreen) line.clear(0, columns, 0, nextId())
        } else {
            if (clear) for (line in altScreen) line.clear(0, columns, 0, nextId())
            screen = mainScreen
            if (saveCursor) restoreCursor()
        }
        scrollTop = 0
        scrollBottom = rows - 1
        pendingWrap = false
    }

    private fun selectGraphicRendition() {
        if (paramCount == 0) {
            penFg = 0; penBg = 0; penAttrs = 0
            return
        }
        var i = 0
        while (i < paramCount) {
            val p = params[i]
            when (p) {
                0 -> { penFg = 0; penBg = 0; penAttrs = 0 }
                1 -> penAttrs = penAttrs or BOLD
                2 -> penAttrs = penAttrs or DIM
                3 -> penAttrs = penAttrs or ITALIC
                4 -> {
                    // `4:0` turns the underline off; the other styles (`4:3` curly) are underlines.
                    val sub = i + 1 < paramCount && (colonMask and (1 shl (i + 1))) != 0
                    penAttrs = if (sub && params[i + 1] == 0) penAttrs and UNDERLINE.inv() else penAttrs or UNDERLINE
                    if (sub) i++
                }
                5, 6 -> penAttrs = penAttrs or BLINK
                7 -> penAttrs = penAttrs or INVERSE
                8 -> penAttrs = penAttrs or HIDDEN
                9 -> penAttrs = penAttrs or STRIKE
                21 -> penAttrs = penAttrs or UNDERLINE
                22 -> penAttrs = penAttrs and (BOLD or DIM).inv()
                23 -> penAttrs = penAttrs and ITALIC.inv()
                24 -> penAttrs = penAttrs and UNDERLINE.inv()
                25 -> penAttrs = penAttrs and BLINK.inv()
                27 -> penAttrs = penAttrs and INVERSE.inv()
                28 -> penAttrs = penAttrs and HIDDEN.inv()
                29 -> penAttrs = penAttrs and STRIKE.inv()
                in 30..37 -> penFg = INDEXED or (p - 30)
                39 -> penFg = 0
                in 40..47 -> penBg = INDEXED or (p - 40)
                49 -> penBg = 0
                in 90..97 -> penFg = INDEXED or (p - 90 + 8)
                in 100..107 -> penBg = INDEXED or (p - 100 + 8)
                38, 48 -> {
                    val (color, used) = extendedColor(i + 1)
                    if (color >= 0) { if (p == 38) penFg = color else penBg = color }
                    i += used
                }
            }
            i++
        }
    }

    // Reads the colour after 38 or 48 from parameter [from] on: `5;n` or `2;r;g;b`, with
    // semicolons or colons, and with the colour space of `2::r:g:b`. Returns it (or -1) and
    // how many parameters it took.
    private fun extendedColor(from: Int): Pair<Int, Int> {
        if (from >= paramCount) return -1 to 0
        val colons = (colonMask and (1 shl from)) != 0
        when (params[from]) {
            5 -> {
                if (from + 1 >= paramCount) return -1 to 1
                return (INDEXED or (params[from + 1] and 0xFF)) to 2
            }
            2 -> {
                var at = from + 1
                if (colons) {
                    var subs = 0
                    while (at + subs < paramCount && (colonMask and (1 shl (at + subs))) != 0) subs++
                    if (subs >= 4) at++
                }
                if (at + 2 >= paramCount) return -1 to (paramCount - from)
                val rgb = ((params[at] and 0xFF) shl 16) or ((params[at + 1] and 0xFF) shl 8) or (params[at + 2] and 0xFF)
                return (RGB or rgb) to (at + 3 - from)
            }
        }
        return -1 to 1
    }

    private fun reset() {
        for (line in mainScreen) line.clear(0, columns, 0, nextId())
        for (line in altScreen) line.clear(0, columns, 0, nextId())
        screen = mainScreen
        clearScrollback()
        cursorColumn = 0; cursorRow = 0; pendingWrap = false
        penFg = 0; penBg = 0; penAttrs = 0
        cursorVisible = true; cursorShape = CursorShape.Block; cursorBlinks = true
        applicationCursorKeys = false; bracketedPaste = false; mouseTracking = MouseTracking.None
        sgrMouse = false; focusEvents = false; autoWrap = true; insertMode = false; originMode = false; newLineMode = false
        scrollTop = 0; scrollBottom = rows - 1
        tabStops = BooleanArray(columns) { it % 8 == 0 && it > 0 }
        g0Graphics = false; g1Graphics = false; useG1 = false
        savedMain = null; savedAlt = null
        title = ""
    }

    private fun saveCursor() {
        val saved = Saved(cursorColumn, cursorRow, penFg, penBg, penAttrs, g0Graphics, g1Graphics, useG1, originMode, pendingWrap)
        if (isAlternateScreen) savedAlt = saved else savedMain = saved
    }

    private fun restoreCursor() {
        val saved = (if (isAlternateScreen) savedAlt else savedMain)
        if (saved == null) {
            cursorColumn = 0; cursorRow = 0; pendingWrap = false
            return
        }
        cursorColumn = min(saved.column, columns - 1)
        cursorRow = min(saved.row, rows - 1)
        penFg = saved.fg; penBg = saved.bg; penAttrs = saved.attrs
        g0Graphics = saved.g0; g1Graphics = saved.g1; useG1 = saved.useG1
        originMode = saved.origin
        pendingWrap = saved.pendingWrap
    }

    // Cursor addressing; [row] counts from the top of the scroll region in origin mode.
    private fun setCursor(column: Int, row: Int) {
        val top = if (originMode) scrollTop else 0
        val bottom = if (originMode) scrollBottom else rows - 1
        cursorColumn = column.coerceIn(0, columns - 1)
        cursorRow = (row + top).coerceIn(top, bottom)
        pendingWrap = false
    }

    private fun moveCursor(column: Int, row: Int) {
        cursorColumn = column.coerceIn(0, columns - 1)
        cursorRow = row.coerceIn(0, rows - 1)
        pendingWrap = false
    }

    private fun tab(count: Int) {
        var left = count
        while (left > 0 && cursorColumn < columns - 1) {
            cursorColumn++
            if (tabStops[cursorColumn]) left--
        }
        pendingWrap = false
    }

    private fun backTab(count: Int) {
        var left = count
        while (left > 0 && cursorColumn > 0) {
            cursorColumn--
            if (tabStops[cursorColumn]) left--
        }
        pendingWrap = false
    }

    private fun lineFeed() {
        pendingWrap = false
        if (cursorRow == scrollBottom) scrollUp(scrollTop, scrollBottom, 1)
        else if (cursorRow < rows - 1) cursorRow++
    }

    private fun reverseIndex() {
        pendingWrap = false
        if (cursorRow == scrollTop) scrollDown(scrollTop, scrollBottom, 1)
        else if (cursorRow > 0) cursorRow--
    }

    private var lastPrinted = -1

    private fun print(code: Int) {
        changed = true
        var c = code
        val graphics = if (useG1) g1Graphics else g0Graphics
        if (graphics && c in 0x5F..0x7E) c = DEC_GRAPHICS[c - 0x5F].code
        val width = charWidth(c)
        if (width == 0) {
            combine(c)
            return
        }
        if (pendingWrap) {
            if (autoWrap) {
                screen[cursorRow].wrapped = true
                lineFeed()
                cursorColumn = 0
            }
            pendingWrap = false
        }
        if (width == 2 && cursorColumn == columns - 1) {
            if (!autoWrap || columns < 2) return
            // A wide character does not fit in the last column: it goes on the next line.
            val line = screen[cursorRow]
            writeCell(line, cursorColumn, 0)
            line.wrapped = true
            lineFeed()
            cursorColumn = 0
        }
        val line = screen[cursorRow]
        if (insertMode) shiftRight(line, cursorColumn, width)
        writeCell(line, cursorColumn, c)
        if (width == 2) writeCell(line, cursorColumn + 1, WIDE_TAIL)
        line.id = nextId()
        lastPrinted = c
        val next = cursorColumn + width
        if (next >= columns) {
            cursorColumn = columns - 1
            pendingWrap = autoWrap
        } else {
            cursorColumn = next
        }
    }

    // Puts [c] into a cell with the pen's colours, taking apart a wide character it cuts in two.
    private fun writeCell(line: TerminalLine, column: Int, c: Int) {
        val chars = line.chars
        if (chars[column] == WIDE_TAIL && column > 0 && c != WIDE_TAIL) chars[column - 1] = 0
        if (column + 1 < chars.size && chars[column + 1] == WIDE_TAIL && c != WIDE_TAIL) {
            // A wide character whose head is overwritten loses its tail too.
            if (chars[column] != WIDE_TAIL) chars[column + 1] = 0
        }
        chars[column] = c
        line.fg[column] = penFg
        line.bg[column] = penBg
        line.attrs[column] = penAttrs
    }

    // A mark that combines with the character before it, which may be wide or wait to wrap.
    private fun combine(mark: Int) {
        val line = screen[cursorRow]
        var column = if (pendingWrap) cursorColumn else cursorColumn - 1
        if (column < 0) return
        if (line.chars[column] == WIDE_TAIL && column > 0) column--
        val base = line.chars[column]
        if (base == 0) return
        val text = when {
            base < 0 -> clusters[-base - 2]
            else -> codePointString(base)
        }
        clusters.add(text + codePointString(mark))
        line.chars[column] = -(clusters.size - 1) - 2
        line.id = nextId()
    }

    private fun repeatLast(count: Int) {
        if (lastPrinted < 0) return
        repeat(min(count, columns * rows)) { print(lastPrinted) }
    }

    private fun shiftRight(line: TerminalLine, from: Int, count: Int) {
        val n = min(count, columns - from)
        if (n <= 0) return
        line.chars.copyInto(line.chars, from + n, from, columns - n)
        line.fg.copyInto(line.fg, from + n, from, columns - n)
        line.bg.copyInto(line.bg, from + n, from, columns - n)
        line.attrs.copyInto(line.attrs, from + n, from, columns - n)
        line.clear(from, from + n, penBg, nextId())
    }

    private fun insertChars(count: Int) {
        shiftRight(screen[cursorRow], cursorColumn, count)
        pendingWrap = false
    }

    private fun deleteChars(count: Int) {
        val line = screen[cursorRow]
        val n = min(count, columns - cursorColumn)
        line.chars.copyInto(line.chars, cursorColumn, cursorColumn + n, columns)
        line.fg.copyInto(line.fg, cursorColumn, cursorColumn + n, columns)
        line.bg.copyInto(line.bg, cursorColumn, cursorColumn + n, columns)
        line.attrs.copyInto(line.attrs, cursorColumn, cursorColumn + n, columns)
        line.clear(columns - n, columns, penBg, nextId())
        pendingWrap = false
    }

    private fun eraseChars(count: Int) {
        screen[cursorRow].clear(cursorColumn, min(columns, cursorColumn + count), penBg, nextId())
        pendingWrap = false
    }

    private fun eraseLine(mode: Int) {
        val line = screen[cursorRow]
        when (mode) {
            0 -> line.clear(cursorColumn, columns, penBg, nextId())
            1 -> line.clear(0, cursorColumn + 1, penBg, nextId())
            2 -> line.clear(0, columns, penBg, nextId())
        }
        if (mode != 1) line.wrapped = false
        pendingWrap = false
    }

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> {
                eraseLine(0)
                for (r in cursorRow + 1 until rows) screen[r].clear(0, columns, penBg, nextId())
            }
            1 -> {
                for (r in 0 until cursorRow) screen[r].clear(0, columns, penBg, nextId())
                eraseLine(1)
            }
            2 -> for (r in 0 until rows) screen[r].clear(0, columns, penBg, nextId())
            3 -> clearScrollback()
        }
        pendingWrap = false
    }

    private fun clearScrollback() {
        for (i in 0 until scrollbackSize) spare.add(historyLine(i))
        history.fill(null)
        evicted += scrollbackSize
        historyStart = 0
        scrollbackSize = 0
        if (spare.size > rows) spare.subList(rows, spare.size).clear()
    }

    private fun insertLines(count: Int) {
        if (cursorRow < scrollTop || cursorRow > scrollBottom) return
        scrollDown(cursorRow, scrollBottom, count)
        cursorColumn = 0
    }

    private fun deleteLines(count: Int) {
        if (cursorRow < scrollTop || cursorRow > scrollBottom) return
        scrollUp(cursorRow, scrollBottom, count)
        cursorColumn = 0
    }

    // Moves the lines from [top] to [bottom] up by [count]; the main screen's lines that leave
    // its top go into the scrollback.
    private fun scrollUp(top: Int, bottom: Int, count: Int) {
        val n = min(count, bottom - top + 1)
        val keep = top == 0 && !isAlternateScreen && history.isNotEmpty()
        val lines = screen
        repeat(n) {
            val gone = lines[top]
            lines.copyInto(lines, top, top + 1, bottom + 1)
            if (keep) pushHistory(gone) else spare.add(gone)
            lines[bottom] = blankLine(penBg)
        }
        pendingWrap = false
        changed = true
    }

    private fun scrollDown(top: Int, bottom: Int, count: Int) {
        val n = min(count, bottom - top + 1)
        val lines = screen
        repeat(n) {
            spare.add(lines[bottom])
            lines.copyInto(lines, top + 1, top, bottom)
            lines[top] = blankLine(penBg)
        }
        pendingWrap = false
        changed = true
    }

    private fun blankLine(bg: Int): TerminalLine {
        val line = if (spare.isEmpty()) TerminalLine(columns, 0) else spare.removeAt(spare.size - 1)
        if (line.chars.size != columns) line.resize(columns, 0)
        line.clear(0, columns, bg, nextId())
        line.wrapped = false
        return line
    }

    private fun pushHistory(line: TerminalLine) {
        pushed++
        if (history.isEmpty()) {
            spare.add(line)
            return
        }
        if (scrollbackSize == history.size) {
            spare.add(history[historyStart]!!)
            history[historyStart] = line
            historyStart = (historyStart + 1) % history.size
            evicted++
        } else {
            history[(historyStart + scrollbackSize) % history.size] = line
            scrollbackSize++
        }
    }

    private fun popHistory(): TerminalLine {
        val at = (historyStart + scrollbackSize - 1) % history.size
        val line = history[at]!!
        history[at] = null
        scrollbackSize--
        pushed--
        return line
    }

    // DECALN: the screen full of "E", for aligning a monitor, and for tests.
    private fun fillWithE() {
        for (line in screen) {
            for (c in 0 until columns) {
                line.chars[c] = 'E'.code; line.fg[c] = 0; line.bg[c] = 0; line.attrs[c] = 0
            }
            line.id = nextId()
        }
        setCursor(0, 0)
    }

    internal companion object {
        const val WIDE_TAIL = -1
        const val REPLACEMENT = 0xFFFD

        // Colours of a cell: 0 the terminal's own, INDEXED plus 0..255, RGB plus 0xRRGGBB.
        const val INDEXED = 0x0100_0000
        const val RGB = 0x0200_0000

        const val BOLD = 1
        const val DIM = 2
        const val ITALIC = 4
        const val UNDERLINE = 8
        const val BLINK = 16
        const val INVERSE = 32
        const val HIDDEN = 64
        const val STRIKE = 128

        private const val MAX_PARAMS = 32
        private const val MAX_OSC = 4096

        private const val GROUND = 0
        private const val ESCAPE = 1
        private const val ESCAPE_INTERMEDIATE = 2
        private const val CSI_ENTRY = 3
        private const val CSI_PARAM = 4
        private const val CSI_INTERMEDIATE = 5
        private const val CSI_IGNORE = 6
        private const val OSC_STRING = 7
        private const val OSC_ESCAPE = 8
        private const val STRING_IGNORE = 9
        private const val STRING_ESCAPE = 10

        // DEC's special graphics, for 0x5F to 0x7E: the line drawing `ESC ( 0` switches to.
        private const val DEC_GRAPHICS = " ◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"
    }
}

/** How a terminal's cursor is drawn, as the program asked with DECSCUSR. */
enum class CursorShape { Block, Underline, Bar }

/** Which mouse events a terminal's program asked for; the grid sends them instead of selecting text. */
enum class MouseTracking {
    None,

    /** Presses and releases (mode 1000). */
    Clicks,

    /** And moves while a button is held (mode 1002). */
    Drags,

    /** And every move (mode 1003). */
    Moves,
}

/**
 * How a terminal cell is drawn. A colour is [TerminalCellStyle.DEFAULT] (the terminal's own),
 * one of the 256 of the palette, or a colour of its own.
 */
class TerminalCellStyle internal constructor(private val fg: Int, private val bg: Int, private val attrs: Int) {
    /** The index of the text's colour in the 256-colour palette, or -1. */
    val foregroundIndex: Int get() = if ((fg and 0x0F00_0000) == Terminal.INDEXED) fg and 0xFF else -1

    /** The index of the background's colour in the 256-colour palette, or -1. */
    val backgroundIndex: Int get() = if ((bg and 0x0F00_0000) == Terminal.INDEXED) bg and 0xFF else -1

    /** The text's colour if the program gave one as red, green and blue (`38;2;r;g;b`), else `null`. */
    val foregroundRgb: Color? get() = if ((fg and 0x0F00_0000) == Terminal.RGB) Color(fg and 0xFFFFFF or 0xFF000000.toInt()) else null

    /** The background's colour as red, green and blue, else `null`. */
    val backgroundRgb: Color? get() = if ((bg and 0x0F00_0000) == Terminal.RGB) Color(bg and 0xFFFFFF or 0xFF000000.toInt()) else null

    val bold: Boolean get() = (attrs and Terminal.BOLD) != 0
    val dim: Boolean get() = (attrs and Terminal.DIM) != 0
    val italic: Boolean get() = (attrs and Terminal.ITALIC) != 0
    val underline: Boolean get() = (attrs and Terminal.UNDERLINE) != 0
    val inverse: Boolean get() = (attrs and Terminal.INVERSE) != 0
    val hidden: Boolean get() = (attrs and Terminal.HIDDEN) != 0
    val strikethrough: Boolean get() = (attrs and Terminal.STRIKE) != 0

    /** Whether both colours are the terminal's own. */
    val isDefaultColors: Boolean get() = fg == 0 && bg == 0
}

/**
 * One line of a terminal. [chars] holds a code point per cell, 0 for an empty one,
 * [Terminal.WIDE_TAIL] for the right half of a wide character, and below that a character with
 * combining marks, `-2 - i` for `Terminal.clusters[i]`. [id] changes with every change of the
 * line and is new for every line, so a grid knows which lines it has drawn already.
 */
internal class TerminalLine(columns: Int, var id: Int) {
    var chars = IntArray(columns)
    var fg = IntArray(columns)
    var bg = IntArray(columns)
    var attrs = IntArray(columns)

    /** The program's text went on past the end of this line: copying joins it with the next. */
    var wrapped = false

    fun clear(from: Int, to: Int, background: Int, newId: Int) {
        if (from >= to) return
        chars.fill(0, from, to)
        fg.fill(0, from, to)
        bg.fill(background, from, to)
        attrs.fill(0, from, to)
        if (to < chars.size && chars[to] == Terminal.WIDE_TAIL) chars[to] = 0
        id = newId
    }

    fun resize(columns: Int, newId: Int) {
        if (columns == chars.size) return
        // A wide character whose tail is cut off is no longer a whole one.
        if (columns in 1 until chars.size && chars[columns] == Terminal.WIDE_TAIL) chars[columns - 1] = 0
        chars = chars.copyOf(columns)
        fg = fg.copyOf(columns)
        bg = bg.copyOf(columns)
        attrs = attrs.copyOf(columns)
        id = newId
    }

    fun isBlank(): Boolean {
        for (i in chars.indices) if (chars[i] != 0 || bg[i] != 0) return false
        return true
    }

    /** How many cells there are up to the last one that holds a character. */
    fun contentLength(): Int {
        var n = chars.size
        while (n > 0 && chars[n - 1] == 0) n--
        return n
    }

    fun text(terminal: Terminal, from: Int, to: Int): String {
        val out = StringBuilder(to - from)
        for (i in from until to) {
            val c = chars[i]
            when {
                c == 0 -> out.append(' ')
                c == Terminal.WIDE_TAIL -> {}
                c < 0 -> out.append(terminal.clusters[-c - 2])
                else -> out.appendCodePoint(c)
            }
        }
        return out.toString()
    }
}

/** A grid that shows a terminal and is told when it changed. */
internal fun interface TerminalViewer {
    fun changed()
}

internal fun codePointAt(text: String, index: Int): Int {
    val high = text[index]
    if (high.isHighSurrogate() && index + 1 < text.length) {
        val low = text[index + 1]
        if (low.isLowSurrogate()) return ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000
    }
    return high.code
}

internal fun codePointString(code: Int): String = StringBuilder(2).appendCodePoint(code).toString()

internal fun StringBuilder.appendCodePoint(code: Int): StringBuilder {
    if (code < 0x10000) {
        append(code.toChar())
    } else {
        val v = code - 0x10000
        append((0xD800 + (v shr 10)).toChar())
        append((0xDC00 + (v and 0x3FF)).toChar())
    }
    return this
}

/**
 * How many cells [code] takes: 2 for East Asian wide and full-width characters and emoji, 0
 * for marks that combine with the character before, 1 for the rest. Close to `wcwidth`, with
 * fewer ranges; a program that disagrees about a character's width puts the cursor elsewhere
 * than the terminal does, so these follow what common programs assume.
 */
internal fun charWidth(code: Int): Int {
    if (code < 0x300) return 1
    if (inRanges(ZERO_WIDTH, code)) return 0
    if (code < 0x1100) return 1
    return if (inRanges(WIDE, code)) 2 else 1
}

private fun inRanges(ranges: IntArray, code: Int): Boolean {
    var low = 0
    var high = ranges.size / 2 - 1
    while (low <= high) {
        val mid = (low + high) ushr 1
        when {
            code < ranges[mid * 2] -> high = mid - 1
            code > ranges[mid * 2 + 1] -> low = mid + 1
            else -> return true
        }
    }
    return false
}

// Start and end, both included, sorted.
private val ZERO_WIDTH = intArrayOf(
    0x0300, 0x036F, 0x0483, 0x0489, 0x0591, 0x05BD, 0x05BF, 0x05BF, 0x05C1, 0x05C2, 0x05C4, 0x05C5,
    0x05C7, 0x05C7, 0x0610, 0x061A, 0x064B, 0x065F, 0x0670, 0x0670, 0x06D6, 0x06DC, 0x06DF, 0x06E4,
    0x06E7, 0x06E8, 0x06EA, 0x06ED, 0x0900, 0x0902, 0x093A, 0x093A, 0x093C, 0x093C, 0x0941, 0x0948,
    0x094D, 0x094D, 0x0951, 0x0957, 0x0962, 0x0963, 0x0E31, 0x0E31, 0x0E34, 0x0E3A, 0x0E47, 0x0E4E,
    0x1AB0, 0x1AFF, 0x1DC0, 0x1DFF, 0x200B, 0x200F, 0x202A, 0x202E, 0x2060, 0x2064, 0x20D0, 0x20FF,
    0xFE00, 0xFE0F, 0xFE20, 0xFE2F, 0xFEFF, 0xFEFF, 0x1F3FB, 0x1F3FF, 0xE0020, 0xE007F, 0xE0100, 0xE01EF,
)

private val WIDE = intArrayOf(
    0x1100, 0x115F, 0x231A, 0x231B, 0x2329, 0x232A, 0x23E9, 0x23EC, 0x23F0, 0x23F0, 0x23F3, 0x23F3,
    0x25FD, 0x25FE, 0x2614, 0x2615, 0x2648, 0x2653, 0x267F, 0x267F, 0x2693, 0x2693, 0x26A1, 0x26A1,
    0x26AA, 0x26AB, 0x26BD, 0x26BE, 0x26C4, 0x26C5, 0x26CE, 0x26CE, 0x26D4, 0x26D4, 0x26EA, 0x26EA,
    0x26F2, 0x26F3, 0x26F5, 0x26F5, 0x26FA, 0x26FA, 0x26FD, 0x26FD, 0x2705, 0x2705, 0x270A, 0x270B,
    0x2728, 0x2728, 0x274C, 0x274C, 0x274E, 0x274E, 0x2753, 0x2755, 0x2757, 0x2757, 0x2795, 0x2797,
    0x27B0, 0x27B0, 0x27BF, 0x27BF, 0x2B1B, 0x2B1C, 0x2B50, 0x2B50, 0x2B55, 0x2B55, 0x2E80, 0x303E,
    0x3041, 0x33FF, 0x3400, 0x4DBF, 0x4E00, 0x9FFF, 0xA000, 0xA4CF, 0xA960, 0xA97F, 0xAC00, 0xD7A3,
    0xF900, 0xFAFF, 0xFE10, 0xFE19, 0xFE30, 0xFE6F, 0xFF00, 0xFF60, 0xFFE0, 0xFFE6, 0x16FE0, 0x16FE4,
    0x17000, 0x18AFF, 0x1B000, 0x1B2FF, 0x1F004, 0x1F004, 0x1F0CF, 0x1F0CF, 0x1F18E, 0x1F18E,
    0x1F191, 0x1F19A, 0x1F200, 0x1F202, 0x1F210, 0x1F23B, 0x1F240, 0x1F248, 0x1F250, 0x1F251,
    0x1F260, 0x1F265, 0x1F300, 0x1F320, 0x1F32D, 0x1F335, 0x1F337, 0x1F37C, 0x1F37E, 0x1F393,
    0x1F3A0, 0x1F3CA, 0x1F3CF, 0x1F3D3, 0x1F3E0, 0x1F3F0, 0x1F3F4, 0x1F3F4, 0x1F3F8, 0x1F3FA,
    0x1F400, 0x1F43E, 0x1F440, 0x1F440, 0x1F442, 0x1F4FC, 0x1F4FF, 0x1F53D, 0x1F54B, 0x1F54E,
    0x1F550, 0x1F567, 0x1F57A, 0x1F57A, 0x1F595, 0x1F596, 0x1F5A4, 0x1F5A4, 0x1F5FB, 0x1F64F,
    0x1F680, 0x1F6C5, 0x1F6CC, 0x1F6CC, 0x1F6D0, 0x1F6D2, 0x1F6D5, 0x1F6D7, 0x1F6DC, 0x1F6DF,
    0x1F6EB, 0x1F6EC, 0x1F6F4, 0x1F6FC, 0x1F7E0, 0x1F7EB, 0x1F7F0, 0x1F7F0, 0x1F90C, 0x1F93A,
    0x1F93C, 0x1F945, 0x1F947, 0x1F9FF, 0x1FA70, 0x1FAFF, 0x20000, 0x2FFFD, 0x30000, 0x3FFFD,
)
