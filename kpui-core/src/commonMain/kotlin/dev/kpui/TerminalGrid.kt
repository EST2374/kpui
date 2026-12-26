package dev.kpui

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The colours a [TerminalGrid] draws with: the terminal's own text and background, the cursor,
 * the selection, and the 16 colours programs name (SGR 30 to 37 and 90 to 97). The other 240
 * of the 256 are xterm's: a 6×6×6 cube and 24 greys.
 */
class TerminalPalette(
    val foreground: Color,
    val background: Color,
    val cursor: Color,
    val selection: Color,
    /** Black, red, green, yellow, blue, magenta, cyan and white, then the bright ones in that order. */
    val ansi: List<Color>,
) {
    init {
        require(ansi.size == 16) { "A terminal palette has 16 colours, not ${ansi.size}" }
    }

    private val table = IntArray(256) { index ->
        when {
            index < 16 -> ansi[index].argb
            index < 232 -> {
                val i = index - 16
                fun level(v: Int) = if (v == 0) 0 else 55 + v * 40
                (0xFF shl 24) or (level(i / 36) shl 16) or (level(i / 6 % 6) shl 8) or level(i % 6)
            }
            else -> {
                val v = 8 + (index - 232) * 10
                (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }
    }

    /** Colour [index] of the 256. */
    fun color(index: Int): Color = Color(table[index and 0xFF])

    // A cell's colour as ARGB: the terminal's own [default], one of the 256, or its own.
    internal fun resolve(cell: Int, default: Int): Int = when (cell and 0x0F00_0000) {
        Terminal.INDEXED -> table[cell and 0xFF]
        Terminal.RGB -> (cell and 0xFFFFFF) or (0xFF shl 24)
        else -> default
    }

    companion object {
        /** Light text on a dark grey, in kpui's neutral colours with its calm green for the cursor. */
        val Dark = TerminalPalette(
            foreground = Color(0xFFD4D6D9.toInt()),
            background = Color(0xFF1E1F22.toInt()),
            cursor = Color(0xFF8FC9A0.toInt()),
            selection = Color(0x664F7D60),
            ansi = listOf(
                0xFF3B3D41, 0xFFE06C6C, 0xFF7FBF8F, 0xFFD7BA7D, 0xFF6FA0D8, 0xFFC58FD0, 0xFF5FB8B8, 0xFFC8CCD0,
                0xFF6B6F75, 0xFFF08A8A, 0xFF9AD6A8, 0xFFEBD49A, 0xFF8DB8EC, 0xFFDBA9E3, 0xFF7FD4D4, 0xFFF2F4F6,
            ).map { Color(it.toInt()) },
        )

        /** Dark text on a light background. */
        val Light = TerminalPalette(
            foreground = Color(0xFF2B2D30.toInt()),
            background = Color(0xFFFAFAF9.toInt()),
            cursor = Color(0xFF3E8E5E.toInt()),
            selection = Color(0x4D7FBF8F),
            ansi = listOf(
                0xFF2B2D30, 0xFFC03E3E, 0xFF3E8E5E, 0xFF9A7A1C, 0xFF3A6EB5, 0xFF9A4FA8, 0xFF2A8A8A, 0xFFB8BCC0,
                0xFF6B6F75, 0xFFD95757, 0xFF4FA86F, 0xFFB08E2A, 0xFF4F86CC, 0xFFB366C2, 0xFF3AA3A3, 0xFF8E9297,
            ).map { Color(it.toInt()) },
        )
    }
}

/**
 * Something in a terminal's output that a click opens (see [TerminalGrid.links]): the characters
 * of the line from [start] up to [end], and what [open] does with them.
 */
class TerminalLink(val start: Int, val end: Int, val open: () -> Unit) {
    init {
        require(start in 0..<end) { "A link from $start to $end holds nothing" }
    }
}

/**
 * Shows a [Terminal] as a grid of monospace cells, and makes the terminal as large as the grid's
 * box: give the box a size (`flex1()`, `size(...)`), not the terminal.
 *
 * While it has the focus, keys go to the program through [Terminal.press] and typed text
 * through [Terminal.type]. Control with Shift and C copies the selection, Control with Shift and
 * V (or Shift with Insert) pastes, Shift with Page Up and Page Down scrolls through the
 * scrollback, as the wheel does. A mouse drag selects, a double click a word and a triple
 * click a line; a program that asked for the mouse (`htop`, `vim` with `mouse=a`) gets it
 * instead, unless Shift is held.
 *
 * The font is the text style's, `monospace` unless a family is set (`fontFamily(...)`), at its
 * size (`textSize(...)`). The grid draws only lines that changed since it drew them last; a
 * frame that draws a whole screen it drew before allocates nothing.
 */
class TerminalGrid(val terminal: Terminal) : Div() {
    private var palette = TerminalPalette.Dark
    private var textStyle = TextStyle()

    private var cursorBlink = true

    /** The colours to draw with; [TerminalPalette.Dark] by default. */
    fun palette(value: TerminalPalette): TerminalGrid = apply {
        palette = value
        bg(value.background)
    }

    /**
     * Whether the cursor may blink: it does while the grid has focus and the cursor rests,
     * unless the program asked for a steady one ([Terminal.cursorBlinks]). `false` keeps it
     * steady whatever the program says, which also spares the two frames a second.
     */
    fun cursorBlink(enabled: Boolean): TerminalGrid = apply { cursorBlink = enabled }

    private var findLinks: ((line: String) -> List<TerminalLink>)? = null

    /**
     * Makes parts of the output open something, as a path in a compiler's message opens the
     * file. [find] gets the line under the pointer, joined where it ran on over the edge, and
     * says what in it are links; the one the pointer is on is underlined, and a click opens it.
     * [find] runs whenever the pointer comes to another cell, so it should be quick: where an
     * answer takes time (is there such a file?), say nothing, and let the view render again
     * once it is known, which asks anew.
     * A program that asked for the mouse gets the click instead, unless Shift is held.
     */
    fun links(find: (line: String) -> List<TerminalLink>): TerminalGrid = apply { findLinks = find }

    init {
        bg(palette.background)
        focusable()
        onKeyDown(::keyDown)
        onTextInput(::textInput)
        onMouseDown(::mouseDown)
        onMouseMove(::mouseMove)
        onMouseUp(::mouseUp)
        onScrollWheel(::scrollWheel)
        onFocusChange { focused -> terminal.focusChanged(focused) }
        onHover { inside -> if (!inside) grid?.let { it.pointerColumn = -1; if (it.link != null) it.window?.invalidate(elementId) } }
        caretBounds {
            val grid = grid ?: return@caretBounds null
            val (left, top) = contentOffset()
            Rect(
                left + terminal.cursorColumn * grid.cellWidth,
                top + terminal.cursorRow * grid.cellHeight,
                grid.cellWidth,
                grid.cellHeight,
            )
        }
    }

    override val kind: String get() = "terminal"

    override fun describe(into: MutableList<String>) {
        super.describe(into)
        into.add("palette=${palette.hashCode()}")
    }

    override fun prepare(cx: Window) {
        val from = cx.textStyle
        textStyle = if (from.fontFamily == null) from.copy(fontFamily = MONOSPACE) else from
    }

    // The grid's state, found again in every frame through the element's id; `null` before
    // the first paint.
    private var grid: GridState? = null

    // -----------------------------------------------------------------------------------------
    // Painting
    // -----------------------------------------------------------------------------------------

    override fun paintOverlay(bounds: Rect, cx: Window) {
        val state = cx.state(elementId)
        var grid = state.slots[GRID] as GridState?
        if (grid == null) {
            val created = GridState()
            state.slots[GRID] = created
            state.onDrop { created.subscription?.cancel() }
            grid = created
        }
        this.grid = grid
        if (grid.terminal !== terminal) {
            grid.subscription?.cancel()
            val window = cx
            val id = elementId
            grid.subscription = terminal.watch { if (!window.isDisposed) window.invalidate(id) }
            grid.terminal = terminal
            grid.forgetRows()
            grid.seenPushed = terminal.pushed
            grid.seenReflows = terminal.reflows
            grid.scroll = 0
            grid.selection = false
        }
        if (grid.style != textStyle || grid.scale != cx.scale) measure(grid, cx)
        if (grid.palette !== palette) grid.usePalette(palette)

        // Fit the terminal to the box, in whole cells.
        val s = style
        val insetLeft = s.padding.left + s.borderWidths.left
        val insetTop = s.padding.top + s.borderWidths.top
        val innerWidth = node.width - insetLeft - s.padding.right - s.borderWidths.right
        val innerHeight = node.height - insetTop - s.padding.bottom - s.borderWidths.bottom
        if (innerWidth > 0f && innerHeight > 0f) {
            terminal.resizeFromGrid(
                max(1, floor(innerWidth / grid.cellWidth).toInt()),
                max(1, floor(innerHeight / grid.cellHeight).toInt()),
            )
        }
        val rows = terminal.rows
        val columns = terminal.columns
        if (grid.rows.size != rows) grid.rows = arrayOfNulls(rows)
        if (grid.seenReflows != terminal.reflows) {
            // Another width wrapped the lines anew: the numbers of a selection's lines, and how
            // many lines came since, are of the lines before.
            grid.seenReflows = terminal.reflows
            grid.seenPushed = terminal.pushed
            grid.selection = false
            grid.selecting = false
            grid.forgetRows()
        }

        // Lines that went into the scrollback while it was scrolled back move what is shown down.
        val pushed = terminal.pushed
        if (grid.scroll > 0) grid.scroll += (pushed - grid.seenPushed).toInt()
        grid.seenPushed = pushed
        grid.scroll = if (terminal.isAlternateScreen) 0 else grid.scroll.coerceIn(0, terminal.scrollbackSize)

        // What was printed or scrolled since may have moved another line under the pointer.
        findLink(grid)
        val scale = cx.paintScale()
        paintCells(grid, bounds, insetLeft * scale, insetTop * scale, scale, rows, columns, cx)
    }

    private fun paintCells(
        grid: GridState,
        bounds: Rect,
        insetLeft: Float,
        insetTop: Float,
        scale: Float,
        rows: Int,
        columns: Int,
        cx: Window,
    ) {
        val scene = cx.scene
        val left = cx.snap(bounds.x + insetLeft)
        val top = cx.snap(bounds.y + insetTop)
        val cellWidth = grid.cellWidth * scale
        val cellHeight = grid.cellHeight * scale
        val first = terminal.scrollbackSize - grid.scroll
        val firstLine = terminal.evicted + first
        val selectionShown = grid.selection
        var selStartLine = 0L
        var selStartColumn = 0
        var selEndLine = 0L
        var selEndColumn = 0
        if (selectionShown) {
            val anchorFirst = grid.anchorLine < grid.headLine || (grid.anchorLine == grid.headLine && grid.anchorColumn <= grid.headColumn)
            selStartLine = if (anchorFirst) grid.anchorLine else grid.headLine
            selStartColumn = if (anchorFirst) grid.anchorColumn else grid.headColumn
            selEndLine = if (anchorFirst) grid.headLine else grid.anchorLine
            selEndColumn = (if (anchorFirst) grid.headColumn else grid.anchorColumn) + 1
        }
        for (r in 0 until rows) {
            val line = terminal.lineAt(first + r)
            val row = grid.row(r, line, this, columns, cx)
            val y = cx.snap(top + r * cellHeight)
            val bottom = cx.snap(top + (r + 1) * cellHeight)
            val height = bottom - y
            for (i in 0 until row.bgCount) {
                val x0 = cx.snap(left + row.bgStart[i] * cellWidth)
                val x1 = cx.snap(left + row.bgEnd[i] * cellWidth)
                scene.fill(x0, y, x1 - x0, height, row.bgFill[i])
            }
            if (selectionShown) {
                val lineNumber = firstLine + r
                if (lineNumber in selStartLine..selEndLine) {
                    val from = if (lineNumber == selStartLine) selStartColumn else 0
                    val to = if (lineNumber == selEndLine) min(selEndColumn, columns) else columns
                    if (to > from) {
                        val x0 = cx.snap(left + from * cellWidth)
                        val x1 = cx.snap(left + to * cellWidth)
                        scene.fill(x0, y, x1 - x0, height, grid.selectionFill!!)
                    }
                }
            }
            val cursorHere = grid.scroll == 0 && r == terminal.cursorRow && terminal.cursorVisible &&
                cursorLit(grid, line, cx)
            if (cursorHere) paintCursor(grid, line, left, y, cellWidth, height, cx)
            for (i in 0 until row.runs.size) {
                scene.glyphs(row.runs[i], left, y, row.runX[i] * scale, grid.baseline, Color(row.runColor[i]))
            }
            for (i in 0 until row.layouts.size) {
                scene.text(row.layouts[i], cx.snap(left + row.layoutX[i] * scale), y)
            }
            for (i in 0 until row.boxCount) {
                val x0 = cx.snap(left + row.boxColumn[i] * cellWidth)
                val x1 = cx.snap(left + (row.boxColumn[i] + 1) * cellWidth)
                scene.terminalBox(row.boxChar[i], x0, y, x1 - x0, height, boxLine(grid, scale, cx), cx.scale, row.boxFill[i], Color(row.boxColor[i]))
            }
            for (i in 0 until row.decoCount) {
                val x0 = cx.snap(left + row.decoStart[i] * cellWidth)
                val x1 = cx.snap(left + row.decoEnd[i] * cellWidth)
                val thickness = max(1f / cx.scale, grid.lineThickness * scale)
                val at = if (row.decoKind[i] == DECO_UNDERLINE) y + grid.underlineY * scale else y + grid.strikeY * scale
                scene.fill(x0, cx.snap(at), x1 - x0, thickness, row.decoFill[i])
            }
            val linkLine = firstLine + r
            if (grid.link != null && linkLine in grid.linkFirstLine..grid.linkLastLine) {
                val from = if (linkLine == grid.linkFirstLine) grid.linkFirstColumn else 0
                val to = if (linkLine == grid.linkLastLine) grid.linkEndColumn else line.contentLength()
                val x0 = cx.snap(left + from * cellWidth)
                val x1 = cx.snap(left + to * cellWidth)
                scene.fill(x0, cx.snap(y + grid.underlineY * scale), x1 - x0, max(1f / cx.scale, grid.lineThickness * scale), grid.linkFill!!)
            }
            if (cursorHere && hasKeyboard(cx) && terminal.cursorShape == CursorShape.Block) {
                // What stands under a block is drawn again, in the background's colour.
                val column = terminal.cursorColumn
                val x0 = cx.snap(left + column * cellWidth)
                val box = if (column < line.chars.size) line.chars[column] else 0
                if (grid.cursorGlyph != null) {
                    scene.text(grid.cursorGlyph!!, x0, y)
                } else if (isTerminalBox(box) && box !in 0x2591..0x2593) {
                    // But for a shade, which would hide the cursor.
                    val x1 = cx.snap(left + (column + 1) * cellWidth)
                    scene.terminalBox(box, x0, y, x1 - x0, height, boxLine(grid, scale, cx), cx.scale, grid.backgroundFill!!, palette.background)
                }
            }
        }
    }

    // How wide a light line of a box-drawing character is: the underline's width in whole
    // pixels, the lower number when it is half way (one pixel at a scale of 1.5), as the strokes
    // of the letters beside it look.
    private fun boxLine(grid: GridState, scale: Float, cx: Window): Float =
        max(1f, ceil(grid.lineThickness * scale * cx.scale - 0.5f)) / cx.scale

    /**
     * Whether what is typed arrives here: the grid has the focus, in the window the user works
     * in. Otherwise the cursor is that of a terminal without the focus, which does not blink.
     */
    private fun hasKeyboard(cx: Window): Boolean = cx.isFocused(elementId) && cx.isWindowActive

    /**
     * Whether a cursor on [line] shows in this frame. One that blinks is dark every other half
     * second, but only while it rests: when it moved or its line changed since the last frame
     * it starts lit again, so it is seen while typing and while a program prints.
     */
    private fun cursorLit(grid: GridState, line: TerminalLine, cx: Window): Boolean {
        if (!cursorBlink || !terminal.cursorBlinks || !hasKeyboard(cx)) {
            grid.blinkLineId = -1
            return true
        }
        val now = cx.frameTimeNanos
        if (grid.blinkLineId != line.id || grid.blinkColumn != terminal.cursorColumn || grid.blinkRow != terminal.cursorRow) {
            grid.blinkLineId = line.id
            grid.blinkColumn = terminal.cursorColumn
            grid.blinkRow = terminal.cursorRow
            grid.blinkStart = now
        }
        val elapsed = max(0L, (now - grid.blinkStart) / 1_000_000L)
        cx.requestFrameAfter(CURSOR_BLINK_MILLIS - elapsed % CURSOR_BLINK_MILLIS)
        return (elapsed / CURSOR_BLINK_MILLIS) % 2L == 0L
    }

    private fun paintCursor(grid: GridState, line: TerminalLine, left: Float, y: Float, cellWidth: Float, height: Float, cx: Window) {
        val column = terminal.cursorColumn
        val wide = column + 1 < line.chars.size && line.chars[column + 1] == Terminal.WIDE_TAIL
        val x0 = cx.snap(left + column * cellWidth)
        val x1 = cx.snap(left + (column + if (wide) 2 else 1) * cellWidth)
        val fill = grid.cursorFill!!
        val px = 1f / cx.scale
        val thick = max(px, cx.snap(height / 8f))
        val scene = cx.scene
        if (!hasKeyboard(cx)) {
            // Without the focus a hollow box, as most terminals draw it.
            scene.fill(x0, y, x1 - x0, px, fill)
            scene.fill(x0, y + height - px, x1 - x0, px, fill)
            scene.fill(x0, y, px, height, fill)
            scene.fill(x1 - px, y, px, height, fill)
            return
        }
        when (terminal.cursorShape) {
            CursorShape.Block -> {
                scene.fill(x0, y, x1 - x0, height, fill)
                grid.cursorChar(line, column, textStyle, palette, cx)
            }
            CursorShape.Underline -> scene.fill(x0, y + height - thick, x1 - x0, thick, fill)
            CursorShape.Bar -> scene.fill(x0, y, max(px, thick / 2f), height, fill)
        }
    }

    private fun measure(grid: GridState, cx: Window) {
        val probe = cx.text.layout("MMMMMMMMMM", textStyle)
        val dev = max(cx.scale, 0.01f)
        grid.style = textStyle
        grid.scale = cx.scale
        grid.cellWidth = probe.width / 10f
        grid.cellHeight = ceil(probe.height * dev) / dev
        grid.baseline = (probe.firstBaseline * dev).roundToInt() / dev
        grid.lineThickness = max(1f / dev, textStyle.fontSize / 14f)
        grid.underlineY = min(grid.cellHeight - grid.lineThickness, grid.baseline + max(1f, textStyle.fontSize / 10f))
        grid.strikeY = grid.baseline - textStyle.fontSize * 0.3f
        grid.styles.clear()
        grid.forgetRows()
    }

    // Where the cells start inside the element's box, in its layout units.
    private fun contentOffset(): Pair<Float, Float> =
        (style.padding.left + style.borderWidths.left) to (style.padding.top + style.borderWidths.top)

    // -----------------------------------------------------------------------------------------
    // Input
    // -----------------------------------------------------------------------------------------

    // The cell under [event]'s pointer: column and line of the screen, both kept inside it.
    private fun cellAt(event: MouseEvent, grid: GridState): Pair<Int, Int> {
        val (left, top) = contentOffset()
        val x = event.position.x - event.bounds.x - left
        val y = event.position.y - event.bounds.y - top
        val column = floor(x / grid.cellWidth).toInt().coerceIn(0, terminal.columns - 1)
        val row = floor(y / grid.cellHeight).toInt().coerceIn(0, terminal.rows - 1)
        return column to row
    }

    private fun lineNumber(grid: GridState, row: Int): Long = terminal.evicted + terminal.scrollbackSize - grid.scroll + row

    private fun refresh(event: InputEvent) = event.window.invalidate(elementId)

    /**
     * Finds the link under the pointer, where it is kept in [grid], and the shape of the pointer
     * that goes with it. Nothing is looked at while pointer and line are the same as before.
     */
    private fun findLink(grid: GridState) {
        val find = findLinks
        val column = grid.pointerColumn
        val row = grid.pointerRow
        if (find == null || column < 0 || row >= terminal.rows) {
            grid.link = null
            grid.linkFind = null
        } else {
            val number = lineNumber(grid, row)
            val id = terminal.lineAt((number - terminal.evicted).toInt()).id
            if (grid.linkFind !== find || grid.linkSeenId != id || grid.linkSeenLine != number || grid.linkSeenColumn != column) {
                grid.linkFind = find
                grid.linkSeenId = id
                grid.linkSeenLine = number
                grid.linkSeenColumn = column
                lookForLink(grid, find, number, column)
            }
        }
        // The hand stays for as long as the link does, whatever the grid's own pointer is.
        if (grid.link != null) {
            if (!pointing) ownCursor = style.cursor
            pointing = true
            style.cursor = Cursor.Pointer
        } else if (pointing) {
            pointing = false
            style.cursor = ownCursor
        }
    }

    private var pointing = false
    private var ownCursor: Cursor? = null

    private fun lookForLink(grid: GridState, find: (String) -> List<TerminalLink>, number: Long, column: Int) {
        grid.link = null
        val here = (number - terminal.evicted).toInt()
        val total = terminal.scrollbackSize + terminal.rows
        // The whole line as the program printed it, over the rows it was wrapped into.
        var first = here
        while (first > 0 && here - first < MAX_LINK_ROWS && terminal.lineAt(first - 1).wrapped) first--
        var last = here
        while (last + 1 < total && last - here < MAX_LINK_ROWS && terminal.lineAt(last).wrapped) last++
        val text = StringBuilder()
        // Where each cell's character starts in the text: a wide one's second cell with its first.
        val starts = IntArray((last - first + 1) * terminal.columns)
        var cell = 0
        for (index in first..last) {
            val line = terminal.lineAt(index)
            for (c in 0 until terminal.columns) {
                val char = if (c < line.chars.size) line.chars[c] else 0
                starts[cell++] = if (char == Terminal.WIDE_TAIL) max(0, text.length - 1) else text.length
                when {
                    char == 0 -> text.append(' ')
                    char == Terminal.WIDE_TAIL -> {}
                    char < 0 -> text.append(terminal.clusters[-char - 2])
                    else -> text.appendCodePoint(char)
                }
            }
        }
        val at = starts[(here - first) * terminal.columns + column]
        val link = find(text.toString().trimEnd()).firstOrNull { at >= it.start && at < it.end } ?: return
        var from = 0
        while (from < starts.size - 1 && starts[from] < link.start) from++
        var to = from
        while (to < starts.size && starts[to] < link.end) to++
        grid.link = link
        grid.linkFirstLine = terminal.evicted + first + from / terminal.columns
        grid.linkFirstColumn = from % terminal.columns
        grid.linkLastLine = terminal.evicted + first + (to - 1) / terminal.columns
        grid.linkEndColumn = (to - 1) % terminal.columns + 1
    }

    // The pointer is over [column] and [row], or over nothing it could open (-1).
    private fun pointAt(grid: GridState, column: Int, row: Int, event: InputEvent) {
        if (findLinks == null) return
        grid.window = event.window
        val before = grid.link
        grid.pointerColumn = column
        grid.pointerRow = row
        findLink(grid)
        if (before !== grid.link) refresh(event)
    }

    private fun keyDown(event: KeyEvent) {
        val grid = grid
        val m = event.modifiers
        grid?.swallow = null
        if (m.control && m.shift && !m.alt && event.key == "c") {
            if (grid != null && grid.selection) event.window.clipboardText = selectedText(grid)
            return
        }
        if ((m.control && m.shift && !m.alt && event.key == "v") || (m.shift && !m.control && event.key == "insert")) {
            event.window.clipboardText?.let { terminal.paste(it) }
            toBottom(event)
            return
        }
        if (m.shift && !m.control && !m.alt && grid != null && !terminal.isAlternateScreen &&
            (event.key == Keys.PageUp || event.key == Keys.PageDown)
        ) {
            val page = max(1, terminal.rows - 1)
            grid.scroll = (grid.scroll + if (event.key == Keys.PageUp) page else -page).coerceIn(0, terminal.scrollbackSize)
            refresh(event)
            return
        }
        if (!terminal.press(event.key, m)) {
            event.propagate()
            return
        }
        // Alt with a character: the host may still type the character it makes.
        if (m.alt && !m.control && event.key.length == 1) grid?.swallow = if (m.shift) event.key.uppercase() else event.key
        toBottom(event)
    }

    private fun textInput(text: String) {
        val grid = grid
        if (grid != null && grid.swallow != null) {
            val swallowed = grid.swallow == text
            grid.swallow = null
            if (swallowed) return
        }
        terminal.type(text)
        if (grid != null && grid.scroll != 0) {
            grid.scroll = 0
            grid.window?.invalidate(elementId)
        }
    }

    private fun toBottom(event: InputEvent) {
        val grid = grid ?: return
        grid.window = event.window
        if (grid.scroll != 0) {
            grid.scroll = 0
            refresh(event)
        }
    }

    private fun reportsMouse(event: MouseEvent): Boolean =
        terminal.mouseTracking != MouseTracking.None && !event.modifiers.shift

    private fun buttonCode(button: MouseButton): Int = when (button) {
        MouseButton.Left -> 0
        MouseButton.Middle -> 1
        MouseButton.Right -> 2
    }

    private fun mouseDown(event: MouseEvent) {
        val grid = grid ?: return
        grid.window = event.window
        val (column, row) = cellAt(event, grid)
        if (reportsMouse(event)) {
            val button = buttonCode(event.button)
            grid.mouseButton = button
            grid.lastColumn = column
            grid.lastRow = row
            terminal.reportMouse(button, column, row, release = false, motion = false, modifiers = event.modifiers)
            return
        }
        if (event.button != MouseButton.Left) {
            event.propagate()
            return
        }
        val line = lineNumber(grid, row)
        grid.selecting = true
        pointAt(grid, column, row, event)
        grid.pressedLink = if (event.clickCount == 1) grid.link else null
        when {
            event.clickCount >= 3 -> {
                grid.anchorLine = line; grid.anchorColumn = 0
                grid.headLine = line; grid.headColumn = terminal.columns - 1
                grid.selection = true
            }
            event.clickCount == 2 -> {
                val content = terminal.lineAt((line - terminal.evicted).toInt())
                var from = column
                var to = column
                while (from > 0 && isWordCell(content, from - 1)) from--
                while (to + 1 < content.chars.size && isWordCell(content, to + 1)) to++
                if (!isWordCell(content, column)) { from = column; to = column }
                grid.anchorLine = line; grid.anchorColumn = from
                grid.headLine = line; grid.headColumn = to
                grid.selection = true
            }
            else -> {
                grid.anchorLine = line; grid.anchorColumn = column
                grid.headLine = line; grid.headColumn = column
                grid.selection = false
            }
        }
        refresh(event)
    }

    private fun mouseMove(event: MouseEvent) {
        val grid = grid ?: return
        val (column, row) = cellAt(event, grid)
        // While something is dragged, or the program has the mouse, nothing here is a link.
        if (event.isDragging || grid.mouseButton >= 0 || reportsMouse(event)) {
            if (grid.pressedLink == null) pointAt(grid, -1, row, event)
        } else {
            pointAt(grid, column, row, event)
        }
        if (grid.mouseButton >= 0 || (reportsMouse(event) && terminal.mouseTracking == MouseTracking.Moves)) {
            if (column == grid.lastColumn && row == grid.lastRow) return
            grid.lastColumn = column
            grid.lastRow = row
            val tracking = terminal.mouseTracking
            if (grid.mouseButton >= 0 && event.isDragging && tracking >= MouseTracking.Drags) {
                terminal.reportMouse(grid.mouseButton, column, row, release = false, motion = true, modifiers = event.modifiers)
            } else if (!event.isDragging && tracking == MouseTracking.Moves) {
                terminal.reportMouse(3, column, row, release = false, motion = true, modifiers = event.modifiers)
            }
            return
        }
        if (!grid.selecting || !event.isDragging) {
            event.propagate()
            return
        }
        val line = lineNumber(grid, row)
        // A hand that shakes on a link still clicks it: within the cell nothing is selected.
        if (line == grid.headLine && column == grid.headColumn && (grid.selection || grid.pressedLink != null)) return
        grid.pressedLink = null
        grid.headLine = line
        grid.headColumn = column
        grid.selection = true
        refresh(event)
    }

    private fun mouseUp(event: MouseEvent) {
        val grid = grid ?: return
        if (grid.mouseButton >= 0) {
            val (column, row) = cellAt(event, grid)
            terminal.reportMouse(grid.mouseButton, column, row, release = true, motion = false, modifiers = event.modifiers)
            grid.mouseButton = -1
            return
        }
        if (!grid.selecting) {
            event.propagate()
            return
        }
        grid.selecting = false
        val link = grid.pressedLink ?: return
        grid.pressedLink = null
        if (!grid.selection) link.open()
    }

    private fun scrollWheel(event: ScrollEvent) {
        val grid = grid ?: return
        grid.wheel += event.deltaY / grid.cellHeight
        val lines = grid.wheel.toInt()
        if (lines == 0) return
        grid.wheel -= lines
        val count = if (lines < 0) -lines else lines
        when {
            terminal.mouseTracking != MouseTracking.None && !event.modifiers.shift -> {
                val (left, top) = contentOffset()
                val column = floor((event.position.x - event.bounds.x - left) / grid.cellWidth).toInt().coerceIn(0, terminal.columns - 1)
                val row = floor((event.position.y - event.bounds.y - top) / grid.cellHeight).toInt().coerceIn(0, terminal.rows - 1)
                repeat(count) {
                    terminal.reportMouse(if (lines < 0) 64 else 65, column, row, release = false, motion = false, modifiers = event.modifiers)
                }
            }
            // A full-screen program scrolls with the arrow keys, as xterm's alternateScroll does.
            terminal.isAlternateScreen -> repeat(count) { terminal.press(if (lines < 0) Keys.Up else Keys.Down) }
            else -> {
                val before = grid.scroll
                grid.scroll = (grid.scroll - lines).coerceIn(0, terminal.scrollbackSize)
                if (grid.scroll != before) refresh(event) else event.propagate()
            }
        }
    }

    private fun isWordCell(line: TerminalLine, column: Int): Boolean {
        val c = line.chars[column]
        if (c == Terminal.WIDE_TAIL || c < 0) return true
        if (c == 0) return false
        val ch = if (c > 0xFFFF) 'x' else c.toChar()
        return ch.isLetterOrDigit() || ch in WORD_CHARS || c > 0xFFFF
    }

    private fun selectedText(grid: GridState): String {
        val anchorFirst = grid.anchorLine < grid.headLine || (grid.anchorLine == grid.headLine && grid.anchorColumn <= grid.headColumn)
        return if (anchorFirst) terminal.textBetween(grid.anchorLine, grid.anchorColumn, grid.headLine, grid.headColumn + 1)
        else terminal.textBetween(grid.headLine, grid.headColumn, grid.anchorLine, grid.anchorColumn + 1)
    }

    /** The selected text, or `null` when nothing is selected; what Control with Shift and C copies. */
    val selection: String?
        get() {
            val grid = grid ?: return null
            return if (grid.selection) selectedText(grid) else null
        }

    private companion object {
        val GRID = Any()
        const val MONOSPACE = "monospace"
        const val WORD_CHARS = "_-./~:@+%#?=&"
        const val DECO_UNDERLINE = 0
        const val DECO_STRIKE = 1
        const val SPACE = 0x20

        /** Half a blink of the cursor, the same as a text field's caret. */
        const val CURSOR_BLINK_MILLIS = 530L

        /** How many rows up and down a link's line is followed: a path is not longer, a minified file is. */
        const val MAX_LINK_ROWS = 20
    }

    // -----------------------------------------------------------------------------------------
    // What a grid keeps between frames
    // -----------------------------------------------------------------------------------------

    private class GridState {
        var terminal: Terminal? = null
        var subscription: Subscription? = null
        var window: Window? = null

        var style: TextStyle? = null
        var scale = 0f
        var cellWidth = 8f
        var cellHeight = 16f
        var baseline = 12f
        var lineThickness = 1f
        var underlineY = 14f
        var strikeY = 8f

        // The text style for a cell's bold and italic, by those two bits.
        val styles = HashMap<Int, TextStyle>()

        var palette: TerminalPalette? = null
        var cursorFill: Fill? = null
        var selectionFill: Fill? = null
        var backgroundFill: Fill? = null
        // Boxed colours, made once each, so that painting passes them without allocating.
        val fills = HashMap<Int, Fill>()

        var rows: Array<RowPaint?> = arrayOfNulls(0)

        // Lines back from the bottom the grid shows; 0 shows the screen.
        var scroll = 0
        var seenPushed = 0L
        var seenReflows = 0
        var wheel = 0f

        var selecting = false
        var selection = false
        var anchorLine = 0L
        var anchorColumn = 0
        var headLine = 0L
        var headColumn = 0

        var mouseButton = -1
        var lastColumn = -1
        var lastRow = -1

        var swallow: String? = null

        // The cell the pointer is over (a column of -1: none), and the link found there, from
        // its first cell up to the one before its end, in lines numbered like a selection's.
        var pointerColumn = -1
        var pointerRow = 0
        var link: TerminalLink? = null
        var pressedLink: TerminalLink? = null
        var linkFirstLine = 0L
        var linkFirstColumn = 0
        var linkLastLine = 0L
        var linkEndColumn = 0
        var linkFill: Fill? = null

        // For which cell of which line that was found, and by what.
        var linkFind: ((String) -> List<TerminalLink>)? = null
        var linkSeenId = -1
        var linkSeenLine = 0L
        var linkSeenColumn = 0

        // The character under a block cursor, in the background's colour.
        var cursorGlyph: TextLayout? = null
        var cursorLineId = -1
        var cursorColumn = -1

        // Where the cursor was when it last started to blink, and when that was.
        var blinkLineId = -1
        var blinkColumn = -1
        var blinkRow = -1
        var blinkStart = 0L

        fun forgetRows() {
            for (row in rows) row?.lineId = -1
            cursorLineId = -1
        }

        fun usePalette(value: TerminalPalette) {
            palette = value
            fills.clear()
            cursorFill = fill(value.cursor.argb)
            selectionFill = fill(value.selection.argb)
            linkFill = fill(value.foreground.argb)
            backgroundFill = fill(value.background.argb)
            forgetRows()
        }

        fun fill(argb: Int): Fill = fills.getOrPut(argb) { Color(argb) }

        fun styleFor(base: TextStyle, bold: Boolean, italic: Boolean, color: Int = base.color.argb): TextStyle {
            val key = (if (bold) 1 else 0) or (if (italic) 2 else 0)
            val plain = styles.getOrPut(key) {
                base.copy(fontWeight = if (bold) FontWeight.Bold else base.fontWeight, italic = italic || base.italic, underline = false, strikethrough = false)
            }
            return if (plain.color.argb == color) plain else plain.copy(color = Color(color))
        }

        /** The paint of screen row [r], showing [line]: kept, taken from another row, or made anew. */
        fun row(r: Int, line: TerminalLine, owner: TerminalGrid, columns: Int, cx: Window): RowPaint {
            val kept = rows[r]
            if (kept != null && kept.lineId == line.id) return kept
            // After a scroll the line is drawn in another row already.
            for (k in rows.indices) {
                val other = rows[k]
                if (other != null && other.lineId == line.id) {
                    rows[k] = kept
                    rows[r] = other
                    if (kept != null) kept.lineId = -1
                    return other
                }
            }
            val row = kept ?: RowPaint().also { rows[r] = it }
            row.build(line, owner.terminal, this, owner.textStyle, palette!!, columns, cx)
            return row
        }

        fun cursorChar(line: TerminalLine, column: Int, base: TextStyle, palette: TerminalPalette, cx: Window) {
            if (cursorLineId == line.id && cursorColumn == column) return
            cursorLineId = line.id
            cursorColumn = column
            val c = if (column < line.chars.size) line.chars[column] else 0
            cursorGlyph = if (c == 0 || c == Terminal.WIDE_TAIL || isTerminalBox(c)) {
                null
            } else {
                val text = if (c < 0) terminal!!.clusters[-c - 2] else codePointString(c)
                val attrs = line.attrs[column]
                val style = styleFor(base, (attrs and Terminal.BOLD) != 0, (attrs and Terminal.ITALIC) != 0, palette.background.argb)
                cx.text.layout(text, style)
            }
        }
    }

    /**
     * What one line of the grid draws, made when the line changes: runs of background,
     * glyphs placed in their cells, and underlines.
     */
    private class RowPaint {
        var lineId = -1

        var bgCount = 0
        var bgStart = IntArray(4)
        var bgEnd = IntArray(4)
        val bgFill = ArrayList<Fill>()

        val runs = ArrayList<GlyphRun>()
        var runX = FloatArray(4)
        var runColor = IntArray(4)

        // A text system that does not say where its glyphs are (Android before 12) draws whole
        // layouts, one per stretch of a style.
        val layouts = ArrayList<TextLayout>()
        var layoutX = FloatArray(4)

        // Line-drawing and block characters, which the grid draws itself (TerminalBoxes.kt).
        var boxCount = 0
        var boxColumn = IntArray(4)
        var boxChar = IntArray(4)
        var boxColor = IntArray(4)
        val boxFill = ArrayList<Fill>()

        var decoCount = 0
        var decoStart = IntArray(4)
        var decoEnd = IntArray(4)
        var decoKind = IntArray(4)
        val decoFill = ArrayList<Fill>()

        private val text = StringBuilder()
        private var columnOf = IntArray(16)
        private var fgOf = IntArray(16)
        private var bgOf = IntArray(16)

        fun build(line: TerminalLine, terminal: Terminal, grid: GridState, base: TextStyle, palette: TerminalPalette, columns: Int, cx: Window) {
            lineId = line.id
            bgCount = 0
            bgFill.clear()
            runs.clear()
            layouts.clear()
            decoCount = 0
            decoFill.clear()
            boxCount = 0
            boxFill.clear()
            val n = min(columns, line.chars.size)
            if (fgOf.size < n) {
                fgOf = IntArray(n)
                bgOf = IntArray(n)
            }
            val defaultFg = palette.foreground.argb
            val defaultBg = palette.background.argb
            for (c in 0 until n) {
                val attrs = line.attrs[c]
                var fg = palette.resolve(line.fg[c], defaultFg)
                var bg = palette.resolve(line.bg[c], defaultBg)
                if ((attrs and Terminal.INVERSE) != 0) {
                    val t = fg; fg = bg; bg = t
                }
                if ((attrs and Terminal.DIM) != 0) fg = mix(fg, bg)
                if ((attrs and Terminal.HIDDEN) != 0) fg = bg
                fgOf[c] = fg
                bgOf[c] = bg
            }

            // Backgrounds other than the grid's own, one box per stretch of one colour.
            var c = 0
            while (c < n) {
                val bg = bgOf[c]
                var end = c + 1
                while (end < n && bgOf[end] == bg) end++
                if (bg != defaultBg) addBackground(c, end, grid.fill(bg))
                c = end
            }

            // Line-drawing and block characters, which the grid draws itself: in the text
            // below they are gaps.
            c = 0
            while (c < n) {
                val ch = line.chars[c]
                if (isTerminalBox(ch)) {
                    val color = when (ch) {
                        0x2591 -> faded(fgOf[c], 64)
                        0x2592 -> faded(fgOf[c], 128)
                        0x2593 -> faded(fgOf[c], 191)
                        else -> fgOf[c]
                    }
                    addBox(c, ch, color, grid.fill(color))
                }
                c++
            }

            // Glyphs, one layout per stretch of cells with the same colour, weight and slant.
            c = 0
            while (c < n) {
                val ch = line.chars[c]
                if (ch == 0 || ch == SPACE || ch == Terminal.WIDE_TAIL || isTerminalBox(ch)) {
                    c++
                    continue
                }
                val fg = fgOf[c]
                val font = line.attrs[c] and (Terminal.BOLD or Terminal.ITALIC)
                var end = c
                text.setLength(0)
                var count = 0
                while (end < n) {
                    var e = line.chars[end]
                    if (isTerminalBox(e)) e = 0
                    if (e != Terminal.WIDE_TAIL && e != 0 && e != SPACE && (fgOf[end] != fg || (line.attrs[end] and (Terminal.BOLD or Terminal.ITALIC)) != font)) break
                    if (e != Terminal.WIDE_TAIL) {
                        val at = text.length
                        when {
                            e == 0 -> text.append(' ')
                            e < 0 -> text.append(terminal.clusters[-e - 2])
                            else -> text.appendCodePoint(e)
                        }
                        if (columnOf.size < text.length + 1) columnOf = columnOf.copyOf(max(text.length + 1, columnOf.size * 2))
                        for (k in at until text.length) columnOf[k] = end - c
                        if (e != 0 && e != SPACE) count = text.length
                    }
                    end++
                }
                // Spaces at the end of the stretch draw nothing.
                text.setLength(count)
                if (count > 0) {
                    val style = grid.styleFor(base, (font and Terminal.BOLD) != 0, (font and Terminal.ITALIC) != 0, fg)
                    addText(text.toString(), c, style, grid.cellWidth, fg, cx)
                }
                c = max(end, c + 1)
            }

            // Underlines and strike-throughs.
            c = 0
            while (c < n) {
                val attrs = line.attrs[c] and (Terminal.UNDERLINE or Terminal.STRIKE)
                if (attrs == 0) {
                    c++
                    continue
                }
                val fg = fgOf[c]
                var end = c + 1
                while (end < n && (line.attrs[end] and (Terminal.UNDERLINE or Terminal.STRIKE)) == attrs && fgOf[end] == fg) end++
                if ((attrs and Terminal.UNDERLINE) != 0) addDecoration(c, end, DECO_UNDERLINE, grid.fill(fg))
                if ((attrs and Terminal.STRIKE) != 0) addDecoration(c, end, DECO_STRIKE, grid.fill(fg))
                c = end
            }
        }

        private fun addBackground(start: Int, end: Int, fill: Fill) {
            if (bgCount == bgStart.size) {
                bgStart = bgStart.copyOf(bgCount * 2)
                bgEnd = bgEnd.copyOf(bgCount * 2)
            }
            bgStart[bgCount] = start
            bgEnd[bgCount] = end
            bgCount++
            bgFill.add(fill)
        }

        private fun addBox(column: Int, ch: Int, color: Int, fill: Fill) {
            if (boxCount == boxColumn.size) {
                boxColumn = boxColumn.copyOf(boxCount * 2)
                boxChar = boxChar.copyOf(boxCount * 2)
                boxColor = boxColor.copyOf(boxCount * 2)
            }
            boxColumn[boxCount] = column
            boxChar[boxCount] = ch
            boxColor[boxCount] = color
            boxCount++
            boxFill.add(fill)
        }

        private fun addDecoration(start: Int, end: Int, kind: Int, fill: Fill) {
            if (decoCount == decoStart.size) {
                decoStart = decoStart.copyOf(decoCount * 2)
                decoEnd = decoEnd.copyOf(decoCount * 2)
                decoKind = decoKind.copyOf(decoCount * 2)
            }
            decoStart[decoCount] = start
            decoEnd[decoCount] = end
            decoKind[decoCount] = kind
            decoCount++
            decoFill.add(fill)
        }

        // Shapes [segment], which starts in cell [startColumn], and puts every glyph into the
        // cell of the character it stands for: a font's fallback for a character it lacks is
        // seldom as wide as a cell, and the columns must stay straight.
        private fun addText(segment: String, startColumn: Int, style: TextStyle, cellWidth: Float, color: Int, cx: Window) {
            val layout = cx.text.layout(segment, style)
            val x = startColumn * cellWidth
            if (layout !is ShapedTextLayout || layout.lines.isEmpty()) {
                if (layouts.size == layoutX.size) layoutX = layoutX.copyOf(layouts.size * 2)
                layoutX[layouts.size] = x
                layouts.add(layout)
                return
            }
            val line = layout.lines[0]
            for (i in line.runs.indices) {
                val run = line.runs[i]
                if (run.glyphs.isEmpty()) continue
                val positions = run.positions.copyOf()
                var cluster = -1
                var clusterX = 0f
                var clusterStart = 0f
                for (g in run.glyphs.indices) {
                    val at = line.runX[i] + run.positions[g * 2]
                    val offset = run.clusters[g]
                    if (offset != cluster) {
                        cluster = offset
                        clusterStart = at
                        clusterX = (if (offset in 0 until segment.length) columnOf[offset] else 0) * cellWidth
                    }
                    positions[g * 2] = clusterX + (at - clusterStart)
                }
                val placed = GlyphRun(run.text, run.start, run.end, run.font, run.size, run.level, run.glyphs, positions, run.clusters, run.advance)
                if (runs.size == runX.size) {
                    runX = runX.copyOf(runs.size * 2)
                    runColor = runColor.copyOf(runs.size * 2)
                }
                runX[runs.size] = x
                runColor[runs.size] = color
                runs.add(placed)
            }
        }

        // [argb] let through as much as [alpha] of 255 says: a shade.
        private fun faded(argb: Int, alpha: Int): Int = (argb and 0x00FFFFFF) or ((((argb ushr 24) * alpha + 127) / 255) shl 24)

        // Half way between the two colours: dim text (SGR 2).
        private fun mix(a: Int, b: Int): Int {
            fun channel(shift: Int) = (((a shr shift) and 0xFF) + ((b shr shift) and 0xFF)) / 2
            return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }
    }
}

/** A grid that shows [terminal] (see [TerminalGrid]). */
fun terminalGrid(terminal: Terminal, block: TerminalGrid.() -> Unit = {}): TerminalGrid = TerminalGrid(terminal).apply(block)

/** Adds a grid that shows [terminal] (see [TerminalGrid]). */
fun ParentElement.terminalGrid(terminal: Terminal, block: TerminalGrid.() -> Unit = {}): TerminalGrid =
    add(TerminalGrid(terminal).apply(block))
