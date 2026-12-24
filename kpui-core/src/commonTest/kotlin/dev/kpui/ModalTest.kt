package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What lies behind a modal popover or an element with [Div.modal] is out of reach of a screen reader and of Tab. */
class ModalTest {
    private class Home : View() {
        var folder by state(false)
        var asks by state(false)
        var dialog by state(false)
        var hint by state(false)
        var status by state("3 new")
        val pressed = ArrayList<String>()
        private val apps = Apps(this)
        private val games = Folder(this)

        override fun render(): Element = div {
            col(); w(300.px); h(300.px)
            div {
                id("page"); col(); flex1(); relative()
                child(apps)
                div { id("status"); liveRegion(); text(status) }
                if (folder) child(games)
                if (asks) button("Yes")
            }
            // Beside the page, not under what covers it.
            button("Settings")
            popover(hint, {}, Placement.Center, takesFocus = false) { text("Hint") }
            popover(dialog, { dialog = false }, Placement.Center, modal = true) {
                role(Role.Dialog); label("Question")
                button("OK")
            }
        }

        fun ParentElement.button(name: String) = div {
            id(name); h(30.px); focusable(); label(name); role(Role.Button)
            onClick { pressed.add(name) }
        }
    }

    // Views of their own, as a launcher has them: what is modal is the root of one.
    private class Apps(val home: Home) : View() {
        override fun render(): Element = with(home) { div { col(); button("Mail"); button("Maps") } }
    }

    private class Folder(val home: Home) : View() {
        override fun render(): Element = with(home) {
            div { id("folder"); absolute(); inset(0.px); modal(); role(Role.Dialog); label("Games"); button("Chess"); button("Go") }
        }
    }

    private fun Window.labels(): List<String> = semantics().nodes.map { it.label }.filter { it.isNotEmpty() }

    private fun Window.redraw() = draw(300f, 300f)

    @Test
    fun aScreenReaderDoesNotReadBehindAModalPopover() {
        val home = Home()
        val window = Window(FakeHost(), home)
        window.redraw()
        val before = listOf("Mail", "Maps", "3 new", "Settings")
        assertEquals(before, window.labels())
        home.hint = true
        window.redraw()
        assertEquals(before + "Hint", window.labels(), "a popover that is not modal leaves the page in reach")
        home.dialog = true
        window.redraw()
        assertEquals(listOf("Question", "OK"), window.labels())
        home.dialog = false
        window.redraw()
        assertEquals(before + "Hint", window.labels())
    }

    @Test
    fun anElementCoversTheSiblingsBeforeItAndNoOthers() {
        val home = Home().apply { folder = true }
        val window = Window(FakeHost(), home)
        window.redraw()
        assertEquals(listOf("Games", "Chess", "Go", "Settings"), window.labels())
        // What comes after it lies above it.
        home.asks = true
        window.redraw()
        assertEquals(listOf("Games", "Chess", "Go", "Yes", "Settings"), window.labels())
    }

    @Test
    fun whatWasBehindIsTheSameAgainAfterwards() {
        val home = Home()
        val window = Window(FakeHost(), home)
        window.redraw()
        val mail = assertNotNull(window.semantics().find("Mail")).id
        val status = assertNotNull(window.semantics().find("3 new")).id
        home.folder = true
        window.redraw()
        assertNull(window.semantics().node(mail))
        assertFalse(window.performAccessibilityAction(mail, AccessibilityAction.Default), "it cannot be pressed from there")
        assertFalse(window.focusAccessibilityNode(mail))
        assertTrue(home.pressed.isEmpty())
        home.folder = false
        window.redraw()
        assertEquals(mail, window.semantics().find("Mail")?.id)
        assertEquals(status, window.semantics().find("3 new")?.id)
        assertTrue(window.performAccessibilityAction(mail, AccessibilityAction.Default))
        assertEquals(listOf("Mail"), home.pressed)
    }

    @Test
    fun aLiveRegionSpeaksAfterADialogOnlyIfItChanged() {
        val home = Home()
        val window = Window(FakeHost(), home)
        val said = ArrayList<String>()
        window.onSemanticsChanged = { update -> update.live.mapTo(said) { window.semantics().spokenText(it) } }
        window.redraw()
        for (open in listOf(true, false)) {
            home.dialog = open
            window.redraw()
        }
        assertEquals(emptyList<String>(), said)
        home.dialog = true
        window.redraw()
        home.status = "4 new"
        window.redraw()
        assertEquals(emptyList<String>(), said, "behind the dialog it waits")
        home.dialog = false
        window.redraw()
        assertEquals(listOf("4 new"), said)
    }

    @Test
    fun tabStaysOutOfWhatIsCovered() {
        val home = Home().apply { folder = true }
        val window = Window(FakeHost(), home)
        window.redraw()
        fun next(): String? {
            window.focusNext()
            window.redraw()
            return window.semantics().nodes.singleOrNull { it.focused }?.label
        }
        assertEquals(listOf("Chess", "Go", "Settings", "Chess"), List(4) { next() })
    }

    @Test
    fun tabGoesOnFromCoveredFocusIntoWhatCoversIt() {
        val home = Home()
        val window = Window(FakeHost(), home)
        window.redraw()
        window.focusNext()
        window.redraw()
        assertEquals("Mail", window.semantics().nodes.single { it.focused }.label)
        home.folder = true
        window.redraw()
        window.focusNext()
        window.redraw()
        assertEquals("Chess", window.semantics().nodes.single { it.focused }.label)
    }

    @Test
    fun aClickDoesNotGoThroughIt() {
        val home = Home()
        val window = Window(FakeHost(), home)
        window.redraw()
        window.click(20f, 45f)
        assertEquals(listOf("Maps"), home.pressed)
        home.folder = true
        window.redraw()
        window.click(20f, 145f)
        assertEquals(listOf("Maps"), home.pressed)
    }

    private fun Window.click(x: Float, y: Float) {
        mouseMove(x, y)
        mouseDown(x, y)
        mouseUp(x, y)
        redraw()
    }
}
