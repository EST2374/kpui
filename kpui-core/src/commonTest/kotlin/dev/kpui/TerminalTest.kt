package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TerminalTest {
    private fun terminal(columns: Int = 10, rows: Int = 4, scrollback: Int = 100): Pair<Terminal, StringBuilder> {
        val sent = StringBuilder()
        val terminal = Terminal(columns, rows, scrollback)
        terminal.onSend = { sent.append(it.decodeToString()) }
        return terminal to sent
    }

    private val esc = "\u001b"

    // -----------------------------------------------------------------------------------------
    // Text, lines and wrapping
    // -----------------------------------------------------------------------------------------

    @Test
    fun textGoesWhereTheCursorIs() {
        val (t, _) = terminal()
        t.write("ab\r\ncd")
        assertEquals("ab\ncd\n\n", t.screenText)
        assertEquals(2, t.cursorColumn)
        assertEquals(1, t.cursorRow)
    }

    @Test
    fun aLineFeedKeepsTheColumnAndCarriageReturnGoesBack() {
        val (t, _) = terminal()
        t.write("ab\ncd")
        assertEquals("ab\n  cd", t.screenText.lines().take(2).joinToString("\n"))
    }

    @Test
    fun theLastColumnWrapsOnlyWithTheNextCharacter() {
        val (t, _) = terminal(columns = 4)
        t.write("abcd")
        assertEquals(3, t.cursorColumn)
        assertEquals(0, t.cursorRow)
        t.write("e")
        assertEquals("abcd", t.lineText(0))
        assertEquals("e", t.lineText(1))
        assertEquals(1, t.cursorColumn)
    }

    @Test
    fun withoutAutoWrapTheLastColumnIsOverwritten() {
        val (t, _) = terminal(columns = 4)
        t.write("$esc[?7labcdef")
        assertEquals("abcf", t.lineText(0))
        assertEquals("", t.lineText(1))
    }

    @Test
    fun linesThatScrollOffTheTopGoIntoTheScrollback() {
        val (t, _) = terminal(rows = 2)
        t.write("1\r\n2\r\n3\r\n4")
        assertEquals("3\n4", t.screenText)
        assertEquals(2, t.scrollbackSize)
        assertEquals("1", t.lineAt(0).text(t, 0, t.columns).trim())
        assertEquals("2", t.lineAt(1).text(t, 0, t.columns).trim())
    }

    @Test
    fun theScrollbackKeepsOnlyItsLimit() {
        val (t, _) = terminal(rows = 2, scrollback = 3)
        for (i in 1..10) t.write("$i\r\n")
        assertEquals(3, t.scrollbackSize)
        assertEquals(6L, t.evicted)
        assertEquals("7", t.lineAt(0).text(t, 0, t.columns).trim())
    }

    @Test
    fun aTabGoesToTheNextStop() {
        val (t, _) = terminal(columns = 20)
        t.write("a\tb")
        assertEquals("a       b", t.lineText(0))
        t.write("\r$esc[3g\t")
        assertEquals(19, t.cursorColumn)
    }

    @Test
    fun backspaceMovesLeftWithoutErasing() {
        val (t, _) = terminal()
        t.write("abc\b\bX")
        assertEquals("aXc", t.lineText(0))
    }

    @Test
    fun wideCharactersTakeTwoCells() {
        val (t, _) = terminal(columns = 5)
        t.write("a日b")
        assertEquals("a日b", t.lineText(0))
        assertEquals(4, t.cursorColumn)
        assertEquals("日", t.charAt(1, 0))
        assertEquals("", t.charAt(2, 0))
    }

    @Test
    fun aWideCharacterThatDoesNotFitGoesOnTheNextLine() {
        val (t, _) = terminal(columns = 3)
        t.write("ab日")
        assertEquals("ab", t.lineText(0))
        assertEquals("日", t.lineText(1))
    }

    @Test
    fun overwritingHalfOfAWideCharacterTakesItApart() {
        val (t, _) = terminal(columns = 5)
        t.write("日本\r$esc[Cx")
        assertEquals(" x本", t.lineText(0))
    }

    @Test
    fun combiningMarksJoinTheCharacterBefore() {
        val (t, _) = terminal()
        t.write("éx")
        assertEquals("é", t.charAt(0, 0))
        assertEquals("x", t.charAt(1, 0))
        assertEquals(2, t.cursorColumn)
    }

    @Test
    fun utf8SplitAcrossWritesIsJoined() {
        val (t, _) = terminal()
        val bytes = "ä日😀".encodeToByteArray()
        for (b in bytes) t.write(byteArrayOf(b))
        assertEquals("ä日😀", t.lineText(0))
    }

    @Test
    fun brokenUtf8BecomesAReplacementCharacter() {
        val (t, _) = terminal()
        t.write(byteArrayOf(0xC3.toByte(), 'a'.code.toByte(), 0xFF.toByte()))
        assertEquals("�a�", t.lineText(0))
    }

    // -----------------------------------------------------------------------------------------
    // Cursor movement and erasing
    // -----------------------------------------------------------------------------------------

    @Test
    fun cursorPositionCountsFromOne() {
        val (t, _) = terminal()
        t.write("$esc[3;5HX")
        assertEquals("    X", t.lineText(2))
        t.write("$esc[HY$esc[2;2fZ")
        assertEquals("Y", t.lineText(0))
        assertEquals(" Z", t.lineText(1))
    }

    @Test
    fun cursorMovesStopAtTheEdges() {
        val (t, _) = terminal(columns = 10, rows = 4)
        t.write("$esc[99B$esc[99C")
        assertEquals(3, t.cursorRow)
        assertEquals(9, t.cursorColumn)
        t.write("$esc[2A$esc[4D")
        assertEquals(1, t.cursorRow)
        assertEquals(5, t.cursorColumn)
        t.write("$esc[3G$esc[4d")
        assertEquals(2, t.cursorColumn)
        assertEquals(3, t.cursorRow)
    }

    @Test
    fun eraseInLineAndDisplay() {
        val (t, _) = terminal(columns = 6, rows = 3)
        t.write("abcdef\r\nghijkl\r\nmnopqr")
        t.write("$esc[2;3H$esc[K")
        assertEquals("gh", t.lineText(1))
        t.write("$esc[1K")
        assertEquals("", t.lineText(1))
        t.write("$esc[J")
        assertEquals("abcdef\n\n", t.screenText)
        t.write("$esc[1;3H$esc[1J")
        assertEquals("   def", t.lineText(0))
        t.write("$esc[2J")
        assertEquals("\n\n", t.screenText)
    }

    @Test
    fun eraseThreeClearsTheScrollback() {
        val (t, _) = terminal(rows = 2)
        t.write("1\r\n2\r\n3\r\n")
        assertTrue(t.scrollbackSize > 0)
        t.write("$esc[3J")
        assertEquals(0, t.scrollbackSize)
    }

    @Test
    fun insertAndDeleteCharacters() {
        val (t, _) = terminal(columns = 6)
        t.write("abcdef\r$esc[2C$esc[2@")
        assertEquals("ab  cd", t.lineText(0))
        t.write("$esc[3P")
        assertEquals("abd", t.lineText(0))
        t.write("\r$esc[2X")
        assertEquals("  d", t.lineText(0))
    }

    @Test
    fun insertModeShiftsWhatFollows() {
        val (t, _) = terminal(columns = 6)
        t.write("abc\r$esc[4hX$esc[4lY")
        assertEquals("XYbc", t.lineText(0))
    }

    @Test
    fun saveAndRestoreTheCursor() {
        val (t, _) = terminal()
        t.write("$esc[2;3H${esc}7$esc[H${esc}8X")
        assertEquals("  X", t.lineText(1))
        t.write("$esc[3;4H$esc[s$esc[H$esc[uY")
        assertEquals("   Y", t.lineText(2))
    }

    // -----------------------------------------------------------------------------------------
    // Scroll regions and lines
    // -----------------------------------------------------------------------------------------

    @Test
    fun aScrollRegionScrollsOnlyItsLines() {
        val (t, _) = terminal(columns = 4, rows = 4)
        t.write("a\r\nb\r\nc\r\nd")
        t.write("$esc[2;3r")
        assertEquals(0, t.cursorRow)
        t.write("$esc[3;1H\n")
        assertEquals("a\nc\n\nd", t.screenText)
        assertEquals(0, t.scrollbackSize)
    }

    @Test
    fun reverseIndexAtTheTopScrollsDown() {
        val (t, _) = terminal(columns = 4, rows = 3)
        t.write("a\r\nb\r\nc$esc[H${esc}M")
        assertEquals("\na\nb", t.screenText)
    }

    @Test
    fun insertAndDeleteLines() {
        val (t, _) = terminal(columns = 4, rows = 4)
        t.write("a\r\nb\r\nc\r\nd$esc[2;1H$esc[L")
        assertEquals("a\n\nb\nc", t.screenText)
        t.write("$esc[2M")
        assertEquals("a\nc\n\n", t.screenText)
    }

    @Test
    fun scrollUpAndDown() {
        val (t, _) = terminal(columns = 4, rows = 3)
        t.write("a\r\nb\r\nc$esc[S")
        assertEquals("b\nc\n", t.screenText)
        t.write("$esc[2T")
        assertEquals("\n\nb", t.screenText)
    }

    // -----------------------------------------------------------------------------------------
    // Colours and attributes
    // -----------------------------------------------------------------------------------------

    @Test
    fun sgrSetsColoursAndAttributes() {
        val (t, _) = terminal()
        t.write("$esc[1;3;4;31;42ma$esc[0mb$esc[91;104mc$esc[7;9md")
        val a = t.cellStyle(0, 0)
        assertTrue(a.bold && a.italic && a.underline)
        assertEquals(1, a.foregroundIndex)
        assertEquals(2, a.backgroundIndex)
        assertTrue(t.cellStyle(1, 0).isDefaultColors)
        assertFalse(t.cellStyle(1, 0).bold)
        assertEquals(9, t.cellStyle(2, 0).foregroundIndex)
        assertEquals(12, t.cellStyle(2, 0).backgroundIndex)
        assertTrue(t.cellStyle(3, 0).inverse && t.cellStyle(3, 0).strikethrough)
    }

    @Test
    fun colours256AndTrueColour() {
        val (t, _) = terminal()
        t.write("$esc[38;5;208ma$esc[48;2;10;20;30mb$esc[38:2::1:2:3mc$esc[38:2:4:5:6md")
        assertEquals(208, t.cellStyle(0, 0).foregroundIndex)
        assertEquals(Color(0xFF0A141E.toInt()), t.cellStyle(1, 0).backgroundRgb)
        assertEquals(Color(0xFF010203.toInt()), t.cellStyle(2, 0).foregroundRgb)
        assertEquals(Color(0xFF040506.toInt()), t.cellStyle(3, 0).foregroundRgb)
    }

    @Test
    fun attributesTurnOffOneByOne() {
        val (t, _) = terminal()
        t.write("$esc[1;2;3;4;7;9m$esc[22;23;24;27;29;39;49mx$esc[4m$esc[4:0my")
        val x = t.cellStyle(0, 0)
        assertFalse(x.bold || x.dim || x.italic || x.underline || x.inverse || x.strikethrough)
        assertFalse(t.cellStyle(1, 0).underline)
    }

    @Test
    fun erasingUsesTheBackgroundColour() {
        val (t, _) = terminal(columns = 4)
        t.write("$esc[44m$esc[K")
        assertEquals(4, t.cellStyle(3, 0).backgroundIndex)
    }

    // -----------------------------------------------------------------------------------------
    // Modes, screens, answers
    // -----------------------------------------------------------------------------------------

    @Test
    fun theAlternateScreenKeepsTheMainOne() {
        val (t, _) = terminal(columns = 6, rows = 2)
        t.write("main$esc[?1049h")
        assertTrue(t.isAlternateScreen)
        assertEquals("\n", t.screenText)
        t.write("alt")
        t.write("$esc[?1049l")
        assertFalse(t.isAlternateScreen)
        assertEquals("main", t.lineText(0))
        assertEquals(4, t.cursorColumn)
        t.write("$esc[?1049h")
        assertEquals("", t.lineText(0), "1049 clears the alternate screen when it comes back")
    }

    @Test
    fun theAlternateScreenHasNoScrollback() {
        val (t, _) = terminal(rows = 2)
        t.write("$esc[?1049h1\r\n2\r\n3\r\n4")
        assertEquals(0, t.scrollbackSize)
    }

    @Test
    fun modesTheGridReads() {
        val (t, _) = terminal()
        t.write("$esc[?1h$esc[?2004h$esc[?25l$esc[?1002h$esc[?1006h$esc[5 q")
        assertTrue(t.applicationCursorKeys)
        assertTrue(t.bracketedPaste)
        assertFalse(t.cursorVisible)
        assertEquals(MouseTracking.Drags, t.mouseTracking)
        assertEquals(CursorShape.Bar, t.cursorShape)
        t.write("$esc[?1l$esc[?2004l$esc[?25h$esc[?1002l$esc[0 q")
        assertFalse(t.applicationCursorKeys)
        assertFalse(t.bracketedPaste)
        assertTrue(t.cursorVisible)
        assertEquals(MouseTracking.None, t.mouseTracking)
        assertEquals(CursorShape.Block, t.cursorShape)
    }

    @Test
    fun theProgramSaysWhetherTheCursorBlinks() {
        val (t, _) = terminal()
        assertTrue(t.cursorBlinks, "as a terminal's cursor does until told otherwise")
        // DECSCUSR: the even shapes are the steady ones, 0 is the default again.
        t.write("$esc[2 q")
        assertFalse(t.cursorBlinks)
        assertEquals(CursorShape.Block, t.cursorShape)
        t.write("$esc[3 q")
        assertTrue(t.cursorBlinks)
        assertEquals(CursorShape.Underline, t.cursorShape)
        t.write("$esc[6 q")
        assertFalse(t.cursorBlinks)
        assertEquals(CursorShape.Bar, t.cursorShape)
        t.write("$esc[0 q")
        assertTrue(t.cursorBlinks)
        // The mode of its own, and a reset.
        t.write("$esc[?12l")
        assertFalse(t.cursorBlinks)
        t.write("$esc[?12h")
        assertTrue(t.cursorBlinks)
        t.write("$esc[4 q${esc}c")
        assertTrue(t.cursorBlinks)
        assertEquals(CursorShape.Block, t.cursorShape)
    }

    @Test
    fun theTerminalAnswersQueries() {
        val (t, sent) = terminal()
        t.write("$esc[2;3H$esc[6n")
        assertEquals("$esc[2;3R", sent.toString())
        sent.clear()
        t.write("$esc[c")
        assertTrue(sent.startsWith("$esc[?"))
        sent.clear()
        t.write("$esc[5n")
        assertEquals("$esc[0n", sent.toString())
    }

    @Test
    fun theTitleComesFromOsc() {
        val (t, _) = terminal()
        t.write("$esc]0;hello\u0007x")
        assertEquals("hello", t.title)
        t.write("$esc]2;world$esc\\y")
        assertEquals("world", t.title)
        assertEquals("xy", t.lineText(0))
    }

    @Test
    fun stringsTheTerminalDoesNotKnowAreLeftOut() {
        val (t, _) = terminal()
        t.write("a${esc}Pq#0;2;0;0;0$esc\\b${esc}_apc$esc\\c$esc]777;notify;x\u0007d")
        assertEquals("abcd", t.lineText(0))
    }

    @Test
    fun aSequenceSplitAcrossWritesIsJoined() {
        val (t, _) = terminal()
        for (part in listOf("$esc", "[", "3", ";", "4", "H", "X")) t.write(part)
        assertEquals("   X", t.lineText(2))
    }

    @Test
    fun theBellRings() {
        val (t, _) = terminal()
        var rung = 0
        t.onBell = { rung++ }
        t.write("a\u0007b")
        assertEquals(1, rung)
        assertEquals("ab", t.lineText(0))
    }

    @Test
    fun lineDrawingCharacters() {
        val (t, _) = terminal()
        t.write("$esc(0lqk$esc(Bx")
        assertEquals("┌─┐x", t.lineText(0))
    }

    @Test
    fun resetClearsEverything() {
        val (t, _) = terminal()
        t.write("$esc[31mabc$esc[?1049h$esc[?2004h${esc}c")
        assertEquals("\n\n\n", t.screenText)
        assertFalse(t.isAlternateScreen)
        assertFalse(t.bracketedPaste)
        t.write("x")
        assertTrue(t.cellStyle(0, 0).isDefaultColors)
    }

    @Test
    fun repeatTheLastCharacter() {
        val (t, _) = terminal()
        t.write("a$esc[3b")
        assertEquals("aaaa", t.lineText(0))
    }

    // -----------------------------------------------------------------------------------------
    // Resizing
    // -----------------------------------------------------------------------------------------

    @Test
    fun aLowerScreenMovesTopLinesIntoTheScrollback() {
        val (t, _) = terminal(columns = 4, rows = 4)
        var told = ""
        t.onResize = { c, r -> told = "$c×$r" }
        t.write("a\r\nb\r\nc")
        t.resize(4, 2)
        assertEquals("4×2", told)
        assertEquals("b\nc", t.screenText)
        assertEquals(1, t.cursorRow)
        assertEquals(1, t.scrollbackSize)
        t.resize(4, 4)
        assertEquals("a\nb\nc\n", t.screenText, "a taller screen takes the lines back")
        assertEquals(2, t.cursorRow)
    }

    @Test
    fun aNarrowerScreenWrapsItsLinesAndAWiderOneJoinsThem() {
        val (t, _) = terminal(columns = 6, rows = 3)
        t.write("abcdef")
        t.resize(3, 3)
        assertEquals("abc\ndef\n", t.screenText)
        // Behind a line that is full the cursor waits to wrap, as after printing it at this width.
        assertEquals(1, t.cursorRow)
        assertEquals(2, t.cursorColumn)
        t.write("g")
        assertEquals("abc\ndef\ng", t.screenText)
        t.resize(6, 3)
        assertEquals("abcdef\ng\n", t.screenText)
        assertEquals(1, t.cursorRow)
        assertEquals(1, t.cursorColumn)
        t.resize(7, 3)
        assertEquals("abcdefg\n\n", t.screenText)
    }

    @Test
    fun linesThatWrapOutOfTheScreenGoIntoTheScrollbackAndComeBack() {
        val (t, _) = terminal(columns = 6, rows = 2)
        t.write("abcdef\r\nxy")
        t.resize(3, 2)
        assertEquals("def\nxy", t.screenText)
        assertEquals(1, t.scrollbackSize)
        assertEquals(1, t.cursorRow)
        assertEquals(2, t.cursorColumn)
        t.resize(6, 2)
        assertEquals("abcdef\nxy", t.screenText)
        assertEquals(0, t.scrollbackSize)
        assertEquals(1, t.cursorRow)
    }

    @Test
    fun theCursorStaysOnItsCharacterWhenLinesWrapAnew() {
        val (t, _) = terminal(columns = 20, rows = 4)
        t.write("hello world$esc[1;7H")
        assertEquals("w", t.charAt(t.cursorColumn, t.cursorRow))
        t.resize(5, 4)
        assertEquals("hello\n worl\nd\n", t.screenText)
        assertEquals("w", t.charAt(t.cursorColumn, t.cursorRow))
        t.resize(8, 4)
        assertEquals("hello wo\nrld\n\n", t.screenText)
        assertEquals("w", t.charAt(t.cursorColumn, t.cursorRow))
    }

    @Test
    fun aCursorBehindTheTextStaysOnTheScreenWhenItsLineGetsNarrower() {
        val (t, _) = terminal(columns = 20, rows = 2)
        t.write("ab$esc[1;15H")
        t.resize(4, 2)
        assertEquals("ab\n", t.screenText, "the empty cells up to the cursor make no lines")
        assertEquals(0, t.cursorRow)
        assertEquals(3, t.cursorColumn)
        t.write("c")
        assertEquals("ab c", t.lineText(0))
    }

    @Test
    fun aWideCharacterIsNotCutWhenLinesWrapAnew() {
        val (t, _) = terminal(columns = 4, rows = 3)
        t.write("ab\u4e16c")
        assertEquals("ab\u4e16\nc\n", t.screenText)
        t.resize(3, 3)
        assertEquals("ab\n\u4e16c\n", t.screenText, "it goes to the next line whole")
        assertEquals("\u4e16", t.charAt(0, 1))
        assertEquals("", t.charAt(1, 1))
        t.resize(4, 3)
        assertEquals("ab\u4e16\nc\n", t.screenText, "and the cell it left empty is not text")
        t.resize(1, 3)
        t.resize(5, 3)
        assertEquals("ab c", t.lineText(0), "one column cannot hold it: an empty cell stands for it")
    }

    @Test
    fun cellsKeepTheirColoursWhenLinesWrapAnew() {
        val (t, _) = terminal(columns = 6, rows = 3)
        t.write("abc$esc[31mdef")
        t.resize(4, 3)
        assertEquals("abcd\nef\n", t.screenText)
        assertEquals(-1, t.cellStyle(2, 0).foregroundIndex)
        assertEquals(1, t.cellStyle(3, 0).foregroundIndex)
        assertEquals(1, t.cellStyle(1, 1).foregroundIndex)
    }

    @Test
    fun aBackgroundUpToTheEdgeMakesNoLineOfItsOwn() {
        val (t, _) = terminal(columns = 8, rows = 3)
        t.write("$esc[44mab$esc[K")
        t.resize(4, 3)
        assertEquals("ab\n\n", t.screenText)
        assertEquals(4, t.cellStyle(3, 0).backgroundIndex)
        assertEquals(-1, t.cellStyle(0, 1).backgroundIndex)
        // Also behind a line that had to be wrapped: the background goes as far as there is room.
        t.write("\r$esc[44mabcdef$esc[K")
        t.resize(5, 3)
        assertEquals("abcde\nf\n", t.screenText)
        assertEquals(4, t.cellStyle(2, 1).backgroundIndex)
        assertEquals(-1, t.cellStyle(0, 2).backgroundIndex)
    }

    @Test
    fun wrappingAnewKeepsTheScrollbackWithinItsLimit() {
        val (t, _) = terminal(columns = 6, rows = 2, scrollback = 3)
        t.write("abcdef\r\nghijkl\r\nmnopqr\r\nst")
        assertEquals(2, t.scrollbackSize)
        t.resize(2, 2)
        assertEquals("qr\nst", t.screenText)
        assertEquals(3, t.scrollbackSize)
        assertEquals("kl", t.lineAt(0).text(t, 0, 2))
        assertEquals("op", t.lineAt(2).text(t, 0, 2))
        // What left the scrollback is gone; the rest comes back together.
        t.resize(6, 4)
        assertEquals("kl\nmnopqr\nst\n", t.screenText)
        assertEquals(0, t.scrollbackSize)
    }

    @Test
    fun aTerminalWithoutAScrollbackWrapsItsScreenOnly() {
        val (t, _) = terminal(columns = 6, rows = 2, scrollback = 0)
        t.write("abcdef\r\nxy")
        t.resize(3, 2)
        assertEquals("def\nxy", t.screenText)
        assertEquals(0, t.scrollbackSize)
        t.resize(6, 2)
        assertEquals("def\nxy", t.screenText)
    }

    @Test
    fun theAlternateScreenIsCutAndTheMainOneWrapsBehindIt() {
        val (t, _) = terminal(columns = 6, rows = 3)
        t.write("abcdef$esc[?1049h$esc[HXYZXYZ")
        t.resize(3, 3)
        assertEquals("XYZ\n\n", t.screenText)
        t.write("$esc[?1049l")
        assertEquals("abc\ndef\n", t.screenText)
        assertEquals(1, t.cursorRow)
        assertEquals(2, t.cursorColumn)
    }

    @Test
    fun aLineThatFitsKeepsItsIdWhenTheWidthChanges() {
        val (t, _) = terminal(columns = 6, rows = 2)
        t.write("ab\r\ncdefgh\r\nij\r\nkl")
        // "ab" and "cdefgh" are in the scrollback now.
        val kept = t.lineAt(0)
        val id = kept.id
        val reflows = t.reflows
        t.resize(4, 2)
        assertEquals(reflows + 1, t.reflows)
        assertTrue(t.lineAt(0) === kept && kept.id == id, "a grid draws it from what it kept")
        assertEquals(3, t.scrollbackSize, "cdef and gh")
        t.resize(4, 3)
        assertEquals(reflows + 1, t.reflows, "another height wraps nothing anew")
    }

    @Test
    fun copiedTextJoinsWhatWasWrappedAnew() {
        val (t, _) = terminal(columns = 8, rows = 3)
        t.write("abcdefgh\r\nxy")
        t.resize(4, 3)
        assertEquals("abcdefgh\nxy", t.textBetween(t.evicted, 0, t.evicted + 2, 2))
    }

    @Test
    fun sameSizeIsNoResize() {
        val (t, _) = terminal()
        var calls = 0
        t.onResize = { _, _ -> calls++ }
        t.resize(10, 4)
        assertEquals(0, calls)
    }

    // -----------------------------------------------------------------------------------------
    // Keys and pastes
    // -----------------------------------------------------------------------------------------

    private fun Terminal.keys(key: String, modifiers: Modifiers = Modifiers.None): String? =
        keyBytes(key, modifiers)?.decodeToString()

    @Test
    fun keysBecomeWhatXtermSends() {
        val (t, _) = terminal()
        assertEquals("\r", t.keys(Keys.Enter))
        assertEquals("\u007f", t.keys(Keys.Backspace))
        assertEquals("\t", t.keys(Keys.Tab))
        assertEquals("$esc[Z", t.keys(Keys.Tab, Modifiers(shift = true)))
        assertEquals("$esc[A", t.keys(Keys.Up))
        assertEquals("$esc[1;5C", t.keys(Keys.Right, Modifiers(control = true)))
        assertEquals("$esc[3~", t.keys(Keys.Delete))
        assertEquals("$esc[5;2~", t.keys(Keys.PageUp, Modifiers(shift = true)))
        assertEquals("${esc}OP", t.keys("f1"))
        assertEquals("$esc[15~", t.keys("f5"))
        assertEquals("\u0003", t.keys("c", Modifiers(control = true)))
        assertEquals("\u001b", t.keys("[", Modifiers(control = true)))
        assertEquals("${esc}x", t.keys("x", Modifiers(alt = true)))
        assertEquals("${esc}X", t.keys("x", Modifiers(alt = true, shift = true)))
        assertEquals("\u0000", t.keys(Keys.Space, Modifiers(control = true)))
    }

    @Test
    fun typedCharactersAndAppShortcutsAreNotKeys() {
        val (t, _) = terminal()
        assertNull(t.keys("a"))
        assertNull(t.keys(Keys.Space))
        assertNull(t.keys("c", Modifiers(meta = true)))
        assertNull(t.keys("q", Modifiers(control = true, alt = true)), "AltGr types its character")
    }

    @Test
    fun applicationCursorKeys() {
        val (t, _) = terminal()
        t.write("$esc[?1h")
        assertEquals("${esc}OA", t.keys(Keys.Up))
        assertEquals("${esc}OH", t.keys(Keys.Home))
        assertEquals("$esc[1;2A", t.keys(Keys.Up, Modifiers(shift = true)))
    }

    @Test
    fun pressSendsAndTypeEncodes() {
        val (t, sent) = terminal()
        assertTrue(t.press(Keys.Left))
        assertFalse(t.press("a"))
        t.type("äb")
        assertEquals("$esc[Däb", sent.toString())
    }

    @Test
    fun pastesAreBracketedWhenTheProgramAsks() {
        val (t, sent) = terminal()
        t.paste("a\nb")
        assertEquals("a\rb", sent.toString())
        sent.clear()
        t.write("$esc[?2004h")
        t.paste("x$esc[201~y")
        assertEquals("$esc[200~xy$esc[201~", sent.toString())
    }

    @Test
    fun focusIsReportedWhenAsked() {
        val (t, sent) = terminal()
        t.focusChanged(true)
        assertEquals("", sent.toString())
        t.write("$esc[?1004h")
        t.focusChanged(true)
        t.focusChanged(false)
        assertEquals("$esc[I$esc[O", sent.toString())
    }

    @Test
    fun mouseReports() {
        val (t, sent) = terminal()
        t.write("$esc[?1000h$esc[?1006h")
        t.reportMouse(0, 2, 3, release = false, motion = false, modifiers = Modifiers.None)
        t.reportMouse(0, 2, 3, release = true, motion = false, modifiers = Modifiers.None)
        assertEquals("$esc[<0;3;4M$esc[<0;3;4m", sent.toString())
        sent.clear()
        t.write("$esc[?1006l")
        t.reportMouse(64, 0, 0, release = false, motion = false, modifiers = Modifiers(control = true))
        assertEquals("$esc[M${(64 + 16 + 32).toChar()}!!", sent.toString())
    }

    // -----------------------------------------------------------------------------------------
    // Copying
    // -----------------------------------------------------------------------------------------

    @Test
    fun textBetweenJoinsWrappedLines() {
        val (t, _) = terminal(columns = 4, rows = 3)
        t.write("abcdef\r\ngh")
        assertEquals("abcdef\ngh", t.textBetween(0, 0, 2, 2))
        assertEquals("cdef\ng", t.textBetween(0, 2, 2, 1))
    }

    @Test
    fun linesChangeTheirIdWhenTheyChange() {
        val (t, _) = terminal()
        val first = t.lineAt(0).id
        val second = t.lineAt(1).id
        t.write("x")
        assertTrue(t.lineAt(0).id != first)
        assertEquals(second, t.lineAt(1).id)
    }
}
