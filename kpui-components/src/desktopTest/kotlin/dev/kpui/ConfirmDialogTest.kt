package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConfirmDialogTest {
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

    private class Asks : View() {
        var asking by state<Confirmation?>(null)
        val done = ArrayList<String>()

        fun ask(danger: Boolean = true, next: Confirmation? = null) {
            asking = Confirmation("Delete the note?", "It cannot be brought back.", "Delete", danger) {
                done += "deleted"
                asking = next
            }
        }

        override fun render() = surface {
            size(320.px, 400.px)
            button("Page") { id("page"); onClick { done += "page" } }
            confirmDialog(asking, onClose = { asking = null })
        }
    }

    private fun open(view: Asks, themes: Themes = Themes(mode = ThemeMode.Light)): HeadlessWindow =
        HeadlessWindow(320, 400, scale = 2f) { view }.also {
            it.window.themes = themes
            host = it
        }

    @Test
    fun theActionRunsOnlyWhenItsButtonIsPressed() {
        val view = Asks()
        val window = open(view)
        assertFalse(window.shows("Delete"))
        for (leave in listOf<() -> Unit>(
            { window.click("confirm-cancel") },
            { window.window.keyDown(Keys.Escape) },
            // Beside the dialog, over the page's button.
            { window.boundsOf("page").center.let { window.click(it.x, it.y) } },
        )) {
            view.ask()
            assertTrue(window.shows("It cannot be brought back."))
            leave()
            assertEquals(null, view.asking)
            assertEquals(emptyList<String>(), view.done)
        }
        view.ask()
        window.click("confirm-action")
        assertEquals(listOf("deleted"), view.done)
        assertEquals(null, view.asking)
    }

    @Test
    fun enterRightAfterItOpenedDoesNothing() {
        val view = Asks()
        val window = open(view)
        view.ask()
        window.renderPng()
        window.window.keyDown(Keys.Enter)
        window.window.keyUp(Keys.Enter)
        window.renderPng()
        assertEquals(null, view.asking, "the cancel button had the focus")
        assertEquals(emptyList<String>(), view.done)
    }

    @Test
    fun anAnswerCanAskTheNextQuestion() {
        val view = Asks()
        val window = open(view)
        view.ask(next = Confirmation("In every calendar?", null, "Everywhere", cancel = "Only here") { view.done += "everywhere" })
        window.click("confirm-action")
        assertTrue(window.shows("In every calendar?"))
        assertTrue(window.shows("Only here"))
        window.click("confirm-action")
        assertEquals(listOf("deleted", "everywhere"), view.done)
        assertEquals(null, view.asking)
    }

    @Test
    fun longNamesStandOneUnderTheOther() {
        val view = Asks()
        val window = open(view)
        view.ask()
        val short = window.boundsOf("confirm-cancel") to window.boundsOf("confirm-action")
        assertEquals(short.first.y, short.second.y)
        assertTrue(short.first.right < short.second.x)
        view.asking = Confirmation("Leave?", "Your changes are kept.", "Leave without sending it", danger = false, cancel = "Go on writing the message") {}
        val cancel = window.boundsOf("confirm-cancel")
        val action = window.boundsOf("confirm-action")
        assertTrue(cancel.bottom <= action.y, "$cancel over $action")
        assertTrue(action.x >= 0f && action.right <= 320f && cancel.x >= 0f)
        window.screenshot(File("build/confirm/long.png"))
    }

    /** The dialog looks the same wherever it is added: a button's text is heavier than a page's. */
    @Test
    fun itLooksTheSameInsideAButton() {
        val question = Confirmation("Delete the note?", "It cannot be brought back.", "Delete") {}
        fun widthOfDetail(inButton: Boolean): Float {
            val window = HeadlessWindow(320, 400) {
                object : View() {
                    override fun render() = div {
                        size(320.px, 400.px)
                        if (inButton) button("Delete…") { confirmDialog(question, onClose = {}) } else confirmDialog(question, onClose = {})
                    }
                }
            }
            window.renderPng()
            return window.find { it.text == question.detail }.single().bounds.width.also { window.dispose() }
        }
        assertEquals(widthOfDetail(inButton = false), widthOfDetail(inButton = true))
    }

    @Test
    fun theColourSaysWhetherSomethingIsLost() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) for (danger in listOf(true, false)) {
            val view = Asks()
            val window = open(view, Themes(mode = mode))
            view.ask(danger)
            window.renderPng()
            val palette = window.window.themes.current.palette
            val at = window.boundsOf("confirm-action")
            val fill = if (danger) palette.danger else palette.accent
            assertTrue(
                window.window.scene.ops.any { it is DrawOp.Quad && it.fill == fill && it.bounds.width == at.width },
                "$mode, danger $danger",
            )
            window.screenshot(File("build/confirm/$mode-${if (danger) "danger" else "plain"}.png"))
            window.dispose()
        }
        host = null
    }
}
