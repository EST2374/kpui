package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private object Cut : Action
private object Build : Action
private data class Jump(val to: Int) : Action

/**
 * Bindings that apply under a condition on key contexts (the rest of roadmap A1):
 * `Editor && !ReadOnly`, `mode == insert`, `Workspace > Editor`.
 */
class KeyContextConditionTest {
    private val ctrl = Modifiers(control = true)

    private class Panes(private val editor: Div.() -> Unit) : View() {
        val log = ArrayList<String>()

        // A workspace with an editor (y 0 to 50), a terminal (50 to 100) that holds a focusable
        // line without a context of its own (50 to 70), and a plain focusable box (100 to 150).
        override fun render(): Element = div {
            sizeFull(); keyContext("Workspace")
            onAction<Cut> { log.add("cut") }
            onAction<Build> { log.add("build") }
            onAction<Jump> { log.add("jump ${it.to}") }
            div { h(50.px); keyContext("Editor"); focusable(); editor() }
            div {
                h(50.px); keyContext("Terminal"); focusable()
                div { h(20.px); focusable() }
            }
            div { h(50.px); focusable() }
        }
    }

    private fun panes(editor: Div.() -> Unit = {}): Pair<Window, Panes> {
        val view = Panes(editor)
        val window = Window(FakeHost(), view)
        window.draw(200f, 200f)
        return window to view
    }

    private fun Window.focusEditor() = click(10f, 10f)
    private fun Window.focusTerminalLine() = click(10f, 60f)
    private fun Window.focusTerminal() = click(10f, 90f)
    private fun Window.focusPlain() = click(10f, 110f)

    private fun Div.described(): List<String> = ArrayList<String>().also { describe(it) }

    /** The level a condition holds at, on a chain of key contexts written innermost first. */
    private fun level(condition: String, vararg contexts: List<String>?, reach: Int = contexts.size): Int =
        KeyContextCondition.parse(condition).level(contexts.toList(), reach)

    @Test
    fun aBindingAsksForOneContextWithoutAnother() {
        val (window, view) = panes()
        window.keymap.context("Editor && !ReadOnly") { bind("ctrl-d", Cut) }
        window.focusEditor()
        assertTrue(window.keyDown("d", ctrl))
        assertEquals(listOf("cut"), view.log)
        assertEquals(listOf("ctrl-d"), window.keyBindingsFor(Cut).map { it.toString() })

        // The same editor, read-only: the key is not bound there, and a menu shows no key for it.
        val (locked, lockedView) = panes { keyContext("ReadOnly") }
        locked.keymap.context("Editor && !ReadOnly") { bind("ctrl-d", Cut) }
        locked.focusEditor()
        assertFalse(locked.keyDown("d", ctrl))
        assertEquals(emptyList(), lockedView.log)
        assertEquals(emptyList(), locked.keyBindingsFor(Cut))
    }

    @Test
    fun notIsSaidOfTheWholeFocusPath() {
        val (window, view) = panes()
        window.keymap.bind("ctrl-b", Build, context = "!Terminal")
        // Without focus, in the editor and in the plain box: everywhere but in the terminal.
        assertTrue(window.keyDown("b", ctrl))
        window.focusEditor()
        assertTrue(window.keyDown("b", ctrl))
        window.focusPlain()
        assertTrue(window.keyDown("b", ctrl))
        assertEquals(listOf("build", "build", "build"), view.log)
        // In the terminal, and in a line inside it that says nothing of itself, the key is the
        // terminal's: that the workspace around it is no terminal does not count.
        window.focusTerminal()
        assertFalse(window.keyDown("b", ctrl))
        window.focusTerminalLine()
        assertFalse(window.keyDown("b", ctrl))
        assertEquals(3, view.log.size)
    }

    @Test
    fun aContextCanHaveAValue() {
        val (window, view) = panes { keyContext("mode", "insert") }
        window.keymap
            .bind("ctrl-1", Jump(1), context = "mode == insert")
            .bind("ctrl-2", Jump(2), context = "mode == normal")
            .bind("ctrl-3", Jump(3), context = "mode != normal")
            .bind("ctrl-4", Jump(4), context = "mode != insert")
            .bind("ctrl-5", Jump(5), context = "Editor && mode")
        window.focusEditor()
        for (key in listOf("1", "2", "3", "4", "5")) window.keyDown(key, ctrl)
        assertEquals(listOf("jump 1", "jump 3", "jump 5"), view.log)
        view.log.clear()
        // Outside the editor nothing has a mode: only "is not" holds, for both values.
        window.focusPlain()
        for (key in listOf("1", "2", "3", "4", "5")) window.keyDown(key, ctrl)
        assertEquals(listOf("jump 3", "jump 4"), view.log)
        // The element's description shows the context once, with its value.
        val described = Div().keyContext("mode", "insert").keyContext("Editor").described()
        assertTrue("keyContext=mode=insert Editor" in described, described.toString())
    }

    @Test
    fun aContextInsideAnother() {
        val (window, view) = panes()
        window.keymap
            .bind("ctrl-1", Jump(1), context = "Workspace > Editor")
            .bind("ctrl-2", Jump(2), context = "Terminal > Editor")
            .bind("ctrl-3", Jump(3), context = "Editor > Workspace")
        window.focusEditor()
        for (key in listOf("1", "2", "3")) window.keyDown(key, ctrl)
        assertEquals(listOf("jump 1"), view.log)
    }

    @Test
    fun theInnermostElementAConditionHoldsAtDecidesWhoseTurnItIs() {
        val (window, view) = panes()
        // Added first, but it holds at the editor, further in than the workspace.
        window.keymap
            .bind("ctrl-s", Cut, context = "Editor || Terminal")
            .bind("ctrl-s", Build, context = "Workspace")
        window.focusEditor()
        window.keyDown("s", ctrl)
        window.focusPlain()
        window.keyDown("s", ctrl)
        assertEquals(listOf("cut", "build"), view.log)
    }

    @Test
    fun unbindingUnderAConditionTakesTheKeyAwayOnlyThere() {
        val (window, view) = panes { keyContext("ReadOnly") }
        window.keymap.bind("ctrl-d", Cut).unbind("ctrl-d", context = "Editor && ReadOnly")
        window.focusEditor()
        assertFalse(window.keyDown("d", ctrl))
        window.focusPlain()
        assertTrue(window.keyDown("d", ctrl))
        assertEquals(listOf("cut"), view.log)
    }

    @Test
    fun conditionsReadAsTheyAreWritten() {
        val editor = listOf("Editor", "mode", "mode=insert")
        val chain = arrayOf(editor, null, listOf("Pane"), listOf("Workspace"))
        assertEquals(0, level("Editor", *chain))
        assertEquals(2, level("Pane", *chain))
        assertEquals(-1, level("Terminal", *chain))
        // Inside: anywhere around, not only the next one out; the last word is the element asked.
        assertEquals(0, level("Workspace > Editor", *chain))
        assertEquals(0, level("Workspace > Pane > Editor", *chain))
        assertEquals(-1, level("Pane > Workspace > Editor", *chain))
        assertEquals(-1, level("Editor > Pane", *chain))
        // "and" binds tighter than "or", which binds tighter than ">".
        assertEquals(-1, level("Terminal || Pane && Editor", *chain))
        assertEquals(2, level("(Terminal || Pane) && !Terminal", *chain))
        assertEquals(-1, level("(Terminal || Pane) && !Editor", *chain))
        assertEquals(0, level("Workspace > Terminal || Editor", *chain))
        assertEquals(0, level("Workspace>Editor&&mode==insert", *chain))
        assertEquals(0, level("!mode == normal", *chain))
        assertEquals(0, level("!!Editor", *chain))
        // What only says "not" holds at the innermost element that says anything of itself,
        // and at the outermost one when none does.
        assertEquals(0, level("!Terminal", *chain))
        assertEquals(1, level("!Terminal", null, null))
        assertEquals(-1, level("Editor", null, null))
        // A disabled element stops keys: nothing beyond it is asked.
        assertEquals(-1, level("Workspace", *chain, reach = 3))
        assertEquals(2, level("Pane", *chain, reach = 3))
    }

    @Test
    fun aConditionThatCannotBeReadFailsWhereItIsWritten() {
        for (wrong in listOf(
            "Two words", "Editor &&", "&& Editor", "Editor & ReadOnly", "Editor | Terminal", "(Editor", "Editor)",
            "mode ==", "mode = insert", "== insert", "Editor >", "!", "()", "",
        )) {
            val failure = assertFailsWith<IllegalArgumentException>("\"$wrong\"") { Keymap().bind("ctrl-g", Cut, context = wrong) }
            assertTrue(wrong.isEmpty() || wrong in failure.message!!, "the message names what was written: ${failure.message}")
            assertFailsWith<IllegalArgumentException>("\"$wrong\"") { Keymap().context(wrong) { } }
        }
        // An element's own context is a word, without the signs conditions are written with.
        assertFailsWith<IllegalArgumentException> { Div().keyContext("Editor&&ReadOnly") }
        assertFailsWith<IllegalArgumentException> { Div().keyContext("Two words") }
        assertFailsWith<IllegalArgumentException> { Div().keyContext("mode", "in sert") }
        assertFailsWith<IllegalArgumentException> { Div().keyContext("mo=de", "insert") }
        // Saying the same twice is saying it once.
        assertTrue("keyContext=Editor" in Div().keyContext("Editor").keyContext("Editor").described())
    }
}
