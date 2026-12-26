package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.FsEntry
import dev.kpui.editor.model.ProjectFs
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Stage E1 through a window with Skia's text: the keys, the mouse, the clipboard, the input
 * method, the find bar and saving drive the editor as a person would, and pictures of it
 * editing go to `build/editor/`.
 */
class EditingTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun open(editor: EditorView, width: Int = 900, height: Int = 600, theme: Theme = Theme.light(), clock: VirtualClock? = null): HeadlessWindow =
        (if (clock != null) HeadlessWindow(width, height, clock = clock) { Themed(theme, editor) } else HeadlessWindow(width, height) { Themed(theme, editor) })
            .also { host = it; it.renderFrame() }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        renderFrame()
    }

    private fun HeadlessWindow.type(text: String) {
        for (c in text) {
            if (c == '\n') key(Keys.Enter) else window.textInput(c.toString())
        }
        renderFrame()
    }

    private val ctrl = Modifiers(control = true)
    private val shift = Modifiers(shift = true)

    @Test
    fun blocksOfEveryLanguageFold() {
        val editor = EditorView()
        editor.show("a.py", "class A:\n    def f(self):\n        return 1\n\n    def g(self):\n        return 2\n\nprint(A())\n")
        val window = open(editor)
        val document = editor.code.document
        window.window.mouseDown(300f, 200f)
        window.window.mouseUp(300f, 200f)
        document.setCaret(document.rope.toString().indexOf("return 1"))
        editor.code.refresh()
        window.key("-", ctrl)
        assertEquals("    def f(self):...", document.rowText(document.rowOf(document.primary.head)))
        window.key("-", ctrl)
        assertEquals("class A:...", document.rowText(0), "again takes the block around")
        window.key("+", ctrl)
        assertEquals("class A:", document.rowText(0))
        window.key("+", Modifiers(control = true, shift = true))
        window.key("-", Modifiers(control = true, shift = true))
        assertTrue(document.rowText(0).endsWith("..."))

        editor.show("page.html", "<body>\n  <p>\n    a\n  </p>\n</body>\n")
        window.renderFrame()
        editor.code.document.setCaret(12)
        editor.code.refresh()
        window.key("-", ctrl)
        window.renderFrame()
        assertTrue(window.shows("..."))
        assertEquals("  <p>...</p>", editor.code.document.rowText(1))
        window.screenshot(File("build/editor/folded-tags.png").also { it.parentFile.mkdirs() })
    }

    @Test
    fun tagsCloseThemselvesWhileTyping() {
        val editor = EditorView()
        editor.show("page.html", "")
        val window = open(editor)
        val document = editor.code.document
        window.window.mouseDown(300f, 200f)
        window.window.mouseUp(300f, 200f)
        window.type("<ul>")
        assertEquals("<ul></ul>", document.rope.toString())
        assertEquals(4, document.primary.head)
        window.type("\n<li>")
        window.type("one</")
        assertEquals("<ul>\n    <li>one</li>\n</ul>", document.rope.toString(), "typed all the same, it is there once")
        window.type("\n<b>")
        assertEquals("<ul>\n    <li>one</li>\n    <b></b>\n</ul>", document.rope.toString())
        // Undo takes back what was added and leaves what was typed.
        window.key("z", ctrl)
        assertEquals("<ul>\n    <li>one</li>\n    <b>\n</ul>", document.rope.toString())
        assertEquals("<ul>\n    <li>one</li>\n    <b>".length, document.primary.head)
    }

    @Test
    fun theOtherTagOfAnElementFollowsItsName() {
        val editor = EditorView()
        editor.show("page.html", "<div>\n    text\n</div>\n")
        val window = open(editor)
        val document = editor.code.document
        window.window.mouseDown(300f, 200f)
        window.window.mouseUp(300f, 200f)
        document.setCaret(4)
        editor.code.refresh()
        repeat(3) { window.key("backspace") }
        assertEquals("<>\n    text\n</>\n", document.rope.toString())
        for (letter in "main") window.type(letter.toString())
        assertEquals("<main>\n    text\n</main>\n", document.rope.toString())
        assertEquals(5, document.primary.head)
        // From the end too, and one step takes both back.
        document.setCaret("<main>\n    text\n</main".length)
        editor.code.refresh()
        window.type("s")
        assertEquals("<mains>\n    text\n</mains>\n", document.rope.toString())
        window.key("z", ctrl)
        assertEquals("<main>\n    text\n</main>\n", document.rope.toString())
        assertEquals("<main>\n    text\n</main".length, document.primary.head)
    }

    // Where character [index] of the first [piece] of code is, from the advance of a monospace
    // font: the window reads a row's texts as one line.
    private fun HeadlessWindow.pointIn(piece: String, index: Int): Point {
        val code = boundsOf("code")
        val found = find { it.text?.contains(piece) == true && it.bounds.x > code.x + 20f && it.bounds.y >= code.y }.first()
        val text = found.text!!
        val advance = found.bounds.width / text.length
        return Point(found.bounds.x + advance * (text.indexOf(piece) + index) + 1f, found.bounds.y + found.bounds.height / 2)
    }

    private fun waitFor(window: HeadlessWindow, clock: VirtualClock, condition: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000L
        while (!condition() && System.nanoTime() < until) {
            Thread.sleep(2)
            clock.advance(10)
            window.renderFrame()
        }
        clock.advance(10)
        window.renderFrame()
    }

    private fun EditorView.text() = code.document.rope.toString()

    @Test
    fun typingEnterAndBackspaceEditTheFile() {
        val editor = EditorView()
        editor.show("Main.kt", "fun main() {}")
        val window = open(editor)
        // Click right after `{`: the caret goes between the braces.
        val at = window.pointIn("{}", 1)
        window.click(at.x, at.y)
        window.type("\nprintln(\"hi\")")
        assertEquals("fun main() {\n    println(\"hi\")\n}", editor.text())
        assertTrue(window.shows("Main.kt •"))
        assertTrue(window.shows("Ln 2, Col 18"), "status shows the caret")
        assertTrue(window.shows("3 lines"))
        // Ctrl+Backspace takes the run of punctuation before the caret.
        window.key(Keys.Backspace, ctrl)
        assertEquals("fun main() {\n    println(\"hi\n}", editor.text())
        while (editor.code.document.canUndo) window.key("z", ctrl)
        assertEquals("fun main() {}", editor.text())
        assertFalse(window.shows("•"))
        window.key("z", Modifiers(control = true, shift = true))
        assertEquals("fun main() {\n    \n}", editor.text())
    }

    @Test
    fun intellijsLineKeysStartAndSplitLines() {
        val editor = EditorView()
        editor.show("Main.kt", "fun main() {\n    val a = 1\n}")
        val window = open(editor)
        val at = window.pointIn("a = 1", 1)
        window.click(at.x, at.y)
        // Shift+Enter: a new line below, the caret on it, whatever is after the caret.
        window.key(Keys.Enter, shift)
        window.type("b")
        assertEquals("fun main() {\n    val a = 1\n    b\n}", editor.text())
        // Ctrl+Alt+Enter: a new line above.
        window.key(Keys.Enter, Modifiers(control = true, alt = true))
        window.type("c")
        assertEquals("fun main() {\n    val a = 1\n    c\n    b\n}", editor.text())
        // Ctrl+Enter: the line breaks and the caret stays.
        window.key(Keys.Left)
        window.key(Keys.Enter, ctrl)
        window.type("d")
        assertEquals("fun main() {\n    val a = 1\n    d\n    c\n    b\n}", editor.text())
    }

    @Test
    fun readOnlyCodeTakesNoTextButCopies() {
        val editor = EditorView()
        editor.show("Main.kt", "val x = 1")
        editor.code.readOnly = true
        val window = open(editor)
        val at = window.pointIn("x ", 0)
        window.click(at.x, at.y)
        assertFalse(window.window.acceptsTextInput, "a phone opens no keyboard for it")
        window.type("y")
        window.key(Keys.Backspace)
        window.key("v", ctrl)
        assertEquals("val x = 1", editor.text())
        window.key(Keys.End, shift)
        window.key("c", ctrl)
        assertEquals("x = 1", window.window.clipboardText)
    }

    @Test
    fun theMouseSelectsByCharacterWordAndLine() {
        val editor = EditorView()
        editor.show("Main.kt", "val answer = 42\nval other = 1")
        val window = open(editor)
        val start = window.pointIn("answer ", 0)
        val end = window.pointIn("answer ", 3)
        window.window.mouseDown(start.x, start.y)
        window.window.mouseMove(end.x, end.y)
        window.window.mouseUp(end.x, end.y)
        window.renderFrame()
        assertEquals("ans", editor.code.document.textOf(editor.code.document.primary))

        window.window.mouseDown(end.x, end.y, clickCount = 2)
        window.window.mouseUp(end.x, end.y)
        window.renderFrame()
        assertEquals("answer", editor.code.document.textOf(editor.code.document.primary))

        window.window.mouseDown(end.x, end.y, clickCount = 3)
        window.window.mouseUp(end.x, end.y)
        window.renderFrame()
        assertEquals("val answer = 42\n", editor.code.document.textOf(editor.code.document.primary))

        // Shift extends from the caret, Alt adds a caret.
        window.click(start.x, start.y)
        val other = window.pointIn("other ", 5)
        window.window.mouseDown(other.x, other.y, modifiers = shift)
        window.window.mouseUp(other.x, other.y)
        window.renderFrame()
        assertEquals("answer = 42\nval other", editor.code.document.textOf(editor.code.document.primary))
        window.click(start.x, start.y)
        window.window.mouseDown(other.x, other.y, modifiers = Modifiers(alt = true))
        window.window.mouseUp(other.x, other.y)
        window.renderFrame()
        window.type("_")
        assertEquals("val _answer = 42\nval other_ = 1", editor.text())
        assertTrue(window.shows("2 carets"))
    }

    @Test
    fun draggingWithAltSelectsColumns() {
        val alt = Modifiers(alt = true)
        val editor = EditorView()
        editor.show("Main.kt", "val one = 1\nval two = 2\nx\nval six = 6\n")
        val window = open(editor)
        val doc = editor.code.document
        val start = window.pointIn("val one", 4)
        val end = window.pointIn("val six", 7)
        window.window.mouseDown(start.x, start.y, modifiers = alt)
        window.window.mouseMove((start.x + end.x) / 2, (start.y + end.y) / 2, modifiers = alt)
        window.window.mouseMove(end.x, end.y, modifiers = alt)
        window.window.mouseUp(end.x, end.y, modifiers = alt)
        window.renderFrame()
        // The line that ends before them is not in it.
        assertEquals(listOf("one", "two", "six"), doc.selections.map { doc.textOf(it) })
        assertEquals(doc.selections.size - 1, doc.primaryIndex)
        File("build/editor").apply { mkdirs() }.resolve("columns-light.png").writeBytes(window.renderPng())
        window.type("n")
        assertEquals("val n = 1\nval n = 2\nx\nval n = 6\n", editor.text())
        // Behind the ends of the lines columns go on; straight down there are carets alone.
        val behind = window.pointIn("val n = 1", 9)
        window.window.mouseDown(behind.x + 40f, behind.y, modifiers = alt)
        window.window.mouseMove(behind.x, behind.y + editor.code.lineHeight, modifiers = alt)
        window.window.mouseUp(behind.x, behind.y + editor.code.lineHeight, modifiers = alt)
        window.renderFrame()
        window.type(";")
        assertEquals("val n = 1;\nval n = 2;\nx\nval n = 6\n", editor.text())
    }

    @Test
    fun aClickPastTheEndOfALineGoesToItsEnd() {
        val editor = EditorView()
        editor.show("Main.kt", "ab\nabcdef")
        val window = open(editor)
        val code = window.boundsOf("code")
        val line = window.pointIn("abcdef", 0)
        window.click(code.right - 20f, line.y - editor.code.lineHeight)
        window.type("!")
        assertEquals("ab!\nabcdef", editor.text())
    }

    @Test
    fun theClipboardCopiesCutsAndPastes() {
        val editor = EditorView()
        editor.show("Main.kt", "one\ntwo")
        val window = open(editor)
        val at = window.pointIn("one", 1)
        window.click(at.x, at.y)
        // A caret copies its line; pasted, the line goes above the caret's.
        window.key("c", ctrl)
        assertEquals("one\n", window.window.clipboardText)
        window.key(Keys.Down)
        window.key("v", ctrl)
        assertEquals("one\none\ntwo", editor.text())
        window.key("a", ctrl)
        window.key("x", ctrl)
        assertEquals("", editor.text())
        assertEquals("one\none\ntwo", window.window.clipboardText)
    }

    @Test
    fun intellijsLineKeysEditTheCode() {
        val editor = EditorView()
        editor.show("Main.kt", "fun main() {\n    first(1)\n    second()\n}")
        val window = open(editor)
        val at = window.pointIn("first", 2)
        window.click(at.x, at.y)
        window.key("d", ctrl)
        assertEquals("fun main() {\n    first(1)\n    first(1)\n    second()\n}", editor.text())
        window.key("y", ctrl)
        assertEquals("fun main() {\n    first(1)\n    second()\n}", editor.text())
        // The caret went on to the line after the deleted one, "second()".
        window.key(Keys.Up, Modifiers(alt = true, shift = true))
        assertEquals("fun main() {\n    second()\n    first(1)\n}", editor.text())
        window.key(Keys.Down, Modifiers(control = true, shift = true))
        assertEquals("fun main() {\n    first(1)\n    second()\n}", editor.text())
        window.key("/", ctrl)
        assertEquals("fun main() {\n    first(1)\n//    second()\n}", editor.text())
        window.key(Keys.Up)
        window.key("7", Modifiers(control = true, shift = true))
        assertEquals("fun main() {\n    first(1)\n    second()\n}", editor.text(), "Ctrl+Shift+7 on a German keyboard")
        val again = window.pointIn("first", 2)
        window.click(again.x, again.y)
        // Ctrl+W from the caret in "first": the word, then the call, then the line.
        window.key("w", ctrl)
        assertEquals("first", editor.code.document.let { it.textOf(it.primary) })
        window.key("w", ctrl)
        assertEquals("first(1)", editor.code.document.let { it.textOf(it.primary) })
        window.key("w", ctrl)
        assertEquals("    first(1)", editor.code.document.let { it.textOf(it.primary) })
        window.key("w", Modifiers(control = true, shift = true))
        window.key("w", Modifiers(control = true, shift = true))
        assertEquals("first", editor.code.document.let { it.textOf(it.primary) }, "Ctrl+Shift+W goes back")
        window.key("u", Modifiers(control = true, shift = true))
        assertEquals("fun main() {\n    FIRST(1)\n    second()\n}", editor.text())
        window.key("z", ctrl)
        window.key(Keys.Escape)
        window.key("j", Modifiers(control = true, shift = true))
        assertEquals("fun main() {\n    first(1) second()\n}", editor.text())
        // Each is one step for undo.
        window.key("z", ctrl)
        assertEquals("fun main() {\n    first(1)\n    second()\n}", editor.text())
    }

    @Test
    fun keysMoveSelectAndAddCarets() {
        val editor = EditorView()
        editor.show("Main.kt", "    first line\n    second\n    third")
        val window = open(editor)
        val at = window.pointIn("line", 2)
        window.click(at.x, at.y)
        window.key(Keys.Home)
        window.type("#")
        assertEquals("    #first line\n    second\n    third", editor.text())
        window.key(Keys.Down, Modifiers(control = true, alt = true, shift = true))
        window.key(Keys.Down, Modifiers(control = true, alt = true, shift = true))
        window.type("*")
        assertEquals("    #*first line\n    s*econd\n    t*hird", editor.text())
        window.key(Keys.Escape)
        assertEquals(1, editor.code.document.selections.size)
        window.key(Keys.End, Modifiers(control = true, shift = true))
        window.key(Keys.Tab)
        assertTrue(editor.text().endsWith("\n        t*hird"), editor.text())
        window.key(Keys.Tab, shift)
        window.key(Keys.Right)
        window.key(Keys.Left, Modifiers(control = true, shift = true))
        assertEquals("hird", editor.code.document.textOf(editor.code.document.primary))
    }

    @Test
    fun theCaretStaysInViewInALongFile() {
        val editor = EditorView()
        editor.show("Long.kt", SampleCode.lines(5_000))
        val window = open(editor, height = 400)
        val code = window.boundsOf("code")
        window.click(code.x + 100f, code.y + 10f)
        window.key(Keys.End, ctrl)
        assertTrue(window.find { it.text == "5000" }.single().bounds.bottom <= code.bottom + 1f)
        window.key(Keys.PageUp)
        window.key(Keys.Home, ctrl)
        assertTrue(window.find { it.text == "1" }.single().bounds.y >= code.y - 1f)
        // A long line: End scrolls sideways so that the caret shows.
        editor.show("Wide.kt", "x".repeat(400))
        window.renderFrame()
        window.click(code.x + 100f, code.y + 10f)
        window.key(Keys.End)
        window.type("!")
        val piece = window.find { it.text?.endsWith("x!") == true }.single().bounds
        assertTrue(piece.right in code.x..code.right, "line ends at ${piece.right}, code ${code.x}..${code.right}")
    }

    @Test
    fun theCaretStaysAtTheTextOfALineOfManyTokens() {
        // Brackets are tokens of their own: a line of them is many pieces of text in a row.
        val line = "if (a) { f(b[c]) } else { g({ h(i) }, [j]) } // {} () []"
        val editor = EditorView()
        editor.show("Main.kt", line)
        val window = open(editor, width = 1200)
        val at = window.pointIn("if", 0)
        window.click(at.x, at.y)
        window.key(Keys.End)
        val caret = assertNotNull(window.window.imeCursorRect)
        val last = window.find { it.text?.endsWith("[]") == true }.single().bounds
        assertTrue(abs(caret.x - last.right) <= 1f, "caret at ${caret.x}, the line's text ends at ${last.right}")
    }

    @Test
    fun anInputMethodComposesAtTheCaret() {
        val editor = EditorView()
        editor.show("Main.kt", "val s = \"\"")
        val window = open(editor)
        val at = window.pointIn("\"\"", 1)
        window.click(at.x, at.y)
        window.window.setComposition("にほ")
        window.renderFrame()
        assertEquals("val s = \"にほ\"", editor.text())
        val caret = assertNotNull(window.window.imeCursorRect)
        assertTrue(caret.x > at.x, "the candidate window goes after the composed text: $caret, click at $at")
        window.window.setComposition("日本")
        window.window.commitComposition("日本")
        window.renderFrame()
        assertEquals("val s = \"日本\"", editor.text())
        window.key("z", ctrl)
        assertEquals("val s = \"\"", editor.text())
    }

    @Test
    fun theFindBarOpensWithTheSelectionToTypeOver() {
        val editor = EditorView()
        editor.show("a.txt", "one two\none two\n")
        val window = open(editor)
        val document = editor.code.document
        editor.focus()
        window.renderFrame()
        document.select(0, 3)
        editor.code.refresh()
        window.key("f", ctrl)
        window.renderFrame()
        assertTrue(window.shows("1 of 2"))
        window.type("two")
        assertEquals("two", editor.code.search?.text, "typing takes the place of the selection")
        assertEquals(4, document.primary.start)
        // From the code, with the bar still open, the field has the focus again.
        editor.focus()
        document.select(0, 3)
        editor.code.refresh()
        window.key("f", ctrl)
        window.renderFrame()
        window.type("t")
        assertEquals("t", editor.code.search?.text)
        assertEquals("one two\none two\n", document.rope.toString())
        // And from the field itself all of it is selected once more.
        window.type("wo")
        document.setCaret(0)
        window.key("f", ctrl)
        window.type("o")
        assertEquals("o", editor.code.search?.text)
        window.key(Keys.Escape)
        window.renderFrame()
        assertTrue(editor.isFocused, "closed, the code has the focus again")
    }

    @Test
    fun theFindBarFindsSelectsAndReplaces() {
        val editor = EditorView()
        editor.show("Main.kt", "val a = foo\nval b = foo + Foo\nfoo()")
        val window = open(editor)
        val at = window.pointIn("val ", 0)
        window.click(at.x, at.y)
        window.key("f", ctrl)
        assertTrue(editor.findOpen)
        window.type("foo")
        assertTrue(window.shows("1 of 4"))
        assertEquals(8, editor.code.document.primary.start)
        window.key(Keys.Enter)
        assertTrue(window.shows("2 of 4"))
        window.click(window.find { it.text == "Aa" }.single())
        assertTrue(window.shows("of 3"))
        window.key(Keys.Escape)
        assertFalse(editor.findOpen)
        // Focus is back in the code: typing replaces the selected match.
        window.type("bar")
        assertEquals("val a = foo\nval b = bar + Foo\nfoo()", editor.text())

        window.key("r", ctrl)
        window.key("a", ctrl)
        window.type("foo")
        window.click("replace-text")
        window.type("baz")
        window.clickText("All")
        // Aa is still on: Foo stays.
        assertEquals("val a = baz\nval b = bar + Foo\nbaz()", editor.text())
        window.clickText("×")
        window.key("z", ctrl)
        assertEquals("val a = foo\nval b = bar + Foo\nfoo()", editor.text())
    }

    @Test
    fun ctrlSWritesTheFileBack() {
        val written = ArrayList<String>()
        val fs = object : ProjectFs {
            override suspend fun list(path: String) = emptyList<FsEntry>()
            override suspend fun read(path: String) = "x"
            override suspend fun write(path: String, text: String) {
                written.add("$path=$text")
            }
        }
        val editor = EditorView(fs)
        val clock = VirtualClock()
        val window = open(editor, clock = clock)
        editor.open("/tmp/X.kt")
        // Reading and writing go through Dispatchers.Default, on real threads: wait for them.
        waitFor(window, clock) { editor.fileName == "X.kt" && !editor.loading }
        val at = window.pointIn("x", 1)
        window.click(at.x, at.y)
        window.type("y")
        assertTrue(window.shows("X.kt •"))
        window.key("s", ctrl)
        waitFor(window, clock) { !editor.code.document.isModified }
        assertEquals(listOf("/tmp/X.kt=xy"), written)
        assertFalse(window.shows("•"))
    }

    @Test
    fun typingInAHundredThousandLinesStaysCheap() {
        // Measured against the same typing in a file of a thousand lines, in the same process and
        // window size: a fixed budget in milliseconds failed on slow Windows runners although
        // nothing grew with the file there. A cost that grows with the file makes a key in the
        // large one about a hundred times dearer; frame, JIT and machine speed cost both alike.
        val large = Typing(100_000)
        val small = Typing(1_000)
        // The fastest of five rounds each, the two files taking turns, so that a collection or
        // another test's process on a runner with two cores lands in one or two rounds of each.
        var largePerKey = Double.MAX_VALUE
        var smallPerKey = Double.MAX_VALUE
        repeat(5) {
            largePerKey = minOf(largePerKey, large.round())
            smallPerKey = minOf(smallPerKey, small.round())
        }
        assertTrue(large.window.shows("100010 lines"))
        // The small one is the last window opened, which reset() disposes.
        large.window.dispose()
        val budget = smallPerKey * 4 + 2.0
        assertTrue(
            largePerKey < budget,
            "a key and its frame took $largePerKey ms in 100,000 lines and $smallPerKey ms in 1,000 " +
                "(budget ${"%.2f".format(budget)} ms)",
        )
    }

    /** An editor on a generated file of [lines] lines, scrolled into it and warmed up by typing. */
    private inner class Typing(lines: Int) {
        val window: HeadlessWindow
        private var typed = 0

        init {
            val editor = EditorView()
            editor.show("Large.kt", SampleCode.lines(lines))
            window = open(editor)
            val code = window.boundsOf("code")
            window.click(code.x + 100f, code.y + 10f)
            repeat(50) { window.key(Keys.PageDown) }
            repeat(20) { window.type("x") }
        }

        /** Types twenty keys, one in ten a new line, and returns the cost of one in milliseconds. */
        fun round(): Double {
            val started = System.nanoTime()
            repeat(20) { window.type(if (typed++ % 10 == 9) "\n" else "a") }
            return (System.nanoTime() - started) / 1_000_000.0 / 20
        }
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("editing-light" to Theme.light(), "editing-dark" to Theme.dark())) {
            val editor = EditorView()
            editor.show("Sample.kt", SampleCode.kotlin)
            val window = HeadlessWindow(900, 700, scale = 2f) { Themed(theme, editor) }
            window.renderFrame()
            val code = window.boundsOf("code")
            window.click(code.x + 200f, code.y + 5f)
            // A selected word with its next occurrence, two carets below, and the bracket pair at one.
            val doc = editor.code.document
            val text = doc.rope.toString()
            val word = text.indexOf("notes")
            doc.select(word, word + "notes".length)
            doc.selectNextOccurrence()
            val brace = text.indexOf("{\n", text.indexOf("fun "))
            doc.addSelection(brace + 1)
            doc.addCaretBelow()
            editor.code.refresh()
            window.screenshot(File(out, "$name.png"))
            // The find bar over it, its matches marked.
            window.key(Keys.Escape)
            window.key("f", ctrl)
            window.type("note")
            window.screenshot(File(out, "$name-find.png"))
            window.dispose()
        }
        assertTrue(File(out, "editing-dark.png").length() > 0)
    }
}
