package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private object SaveNote : Action

/** A menu bar over an editor, and a button with a menu that has submenus. */
private class Menus : View() {
    var openMenu by state<String?>(null)
    var moreOpen by state(false)
    var picturesOpen by state(false)
    var confirming by state(false)
    var paletteOpen by state(false)
    var query by state("")
    var text by state("")
    val log = ArrayList<String>()

    override fun render(): Element = surface {
        col(); sizeFull()
        menuBar(openMenu, onOpen = { openMenu = it }) {
            menu("File", mnemonic = 'f') {
                action(SaveNote, mnemonic = 's')
                item("Close", mnemonic = 'c') { log.add("close") }
                submenu("Open recent", mnemonic = 'r') {
                    item("notes.txt", mnemonic = 'n') { log.add("notes.txt") }
                    item("todo.txt") { log.add("todo.txt") }
                }
            }
            menu("Edit", mnemonic = 'e') { item("Undo", mnemonic = 'u') { log.add("undo") } }
            menu("View") { item("Zoom in") { log.add("zoom") } }
        }
        textField(text, "Write here") { text = it }
        div {
            id("notes"); h(40.px); focusable()
            onAction<SaveNote> { log.add("save") }
        }
        button("More") {
            id("more")
            onClick { moreOpen = !moreOpen }
            menu(moreOpen, onClose = { moreOpen = false }) {
                item("Rename") { log.add("rename") }
                submenu("Move to") {
                    item("Inbox") { log.add("inbox") }
                    submenu("Archive") {
                        item("2025") { log.add("2025") }
                        item("2026") { log.add("2026") }
                    }
                }
                submenu("Share", enabled = false) { item("By mail") { log.add("mail") } }
                item("Delete", danger = true) { log.add("delete") }
            }
        }
        button("Pictures") {
            menu(picturesOpen, onClose = { picturesOpen = false }) {
                item("Copy", shortcut = "Ctrl+C", icon = { div { id("copy-icon"); hover { }; icon(Icons.Check) { size(16.px) } } }) { log.add("copy") }
                item("Wide", icon = { div { id("wide-icon"); hover { }; size(20.px) } }) { log.add("wide") }
                action(SaveNote, icon = { icon(Icons.Check) { size(16.px) } })
                submenu("More of it", icon = { icon(Icons.Check) { size(16.px) } }) { item("Inside") {} }
                item("Plain") { log.add("plain") }
            }
            onClick { picturesOpen = !picturesOpen }
        }
        dialog(confirming, onClose = { confirming = false }, title = "Sure?") {
            button("Yes") { onClick { confirming = false } }
        }
        commandPalette(paletteOpen, onClose = { paletteOpen = false }, query, { query = it })
    }
}

/**
 * Menus as desktop programs have them (roadmap A2's rest): submenus, mnemonics, and the menu
 * bar from the keyboard.
 */
class MenusTest {
    private fun menus(test: (Menus, HeadlessWindow) -> Unit) {
        val view = Menus()
        val window = HeadlessWindow(560, 420) { view }
        window.window.keymap.bind("primary-s", SaveNote)
        try {
            window.renderPng()
            test(view, window)
        } finally {
            window.dispose()
        }
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None): Boolean {
        val used = window.keyDown(key, modifiers)
        renderPng()
        return used
    }

    private val alt = Modifiers(alt = true)

    // -----------------------------------------------------------------------------------------
    // Submenus
    // -----------------------------------------------------------------------------------------

    @Test
    fun aSubmenuOpensBesideItsEntryWhenThePointerRestsThere() {
        menus { _, window ->
            window.clickText("More")
            assertTrue(window.shows("Move to"))
            assertFalse(window.shows("Inbox"), "closed until asked for")
            window.hoverText("Move to")
            window.renderFrame()
            assertFalse(window.shows("Inbox"), "a pointer that passes opens nothing")
            window.advance(200)
            window.renderPng()
            assertTrue(window.shows("Inbox"))
            val entry = window.find { it.text == "Move to" }.single().bounds
            val inside = window.find { it.text == "Inbox" }.single().bounds
            assertTrue(inside.x > entry.right, "to the right of its entry: $inside beside $entry")
            assertTrue(kotlin.math.abs(inside.y - entry.y) < 12f, "and level with it")
        }
    }

    // -----------------------------------------------------------------------------------------
    // Icons
    // -----------------------------------------------------------------------------------------

    @Test
    fun anEntrysIconStandsInFrontOfItsLabel() {
        menus { view, window ->
            window.clickText("Pictures")
            window.renderPng()
            fun label(text: String) = window.find { it.text == text }.single().bounds
            val icon = window.window.boundsOf("copy-icon")
            assertTrue(icon.right <= label("Copy").x - 12f, "$icon before ${label("Copy")}")
            assertTrue(kotlin.math.abs(icon.center.y - label("Copy").center.y) < 1.5f, "on its line")
            // A narrow icon has the room of a wide one, so the labels stand under each other.
            for (other in listOf("Wide", "Save note", "More of it")) assertEquals(label("Copy").x, label(other).x, other)
            assertEquals(window.window.boundsOf("wide-icon").x, label("Plain").x, "without one, the label is where the icons are")
            // A click on the picture is one on the entry.
            window.window.mouseDown(icon.center.x, icon.center.y, MouseButton.Left)
            window.window.mouseUp(icon.center.x, icon.center.y, MouseButton.Left)
            assertEquals(listOf("copy"), view.log)
            assertFalse(view.picturesOpen)
        }
    }

    @Test
    fun choosingInASubmenuClosesTheWholeMenu() {
        menus { view, window ->
            window.clickText("More")
            window.clickText("Move to")
            window.renderPng()
            assertTrue(window.shows("Inbox"), "a click opens it at once, as a finger has no pointer that rests")
            assertTrue(view.moreOpen, "and leaves the menu open")
            window.clickText("Inbox")
            window.renderPng()
            assertEquals(listOf("inbox"), view.log)
            assertFalse(view.moreOpen)
            assertFalse(window.shows("Inbox"))
            assertFalse(window.shows("Move to"))
        }
    }

    @Test
    fun aSubmenuATapOpenedStaysWhenTheFingerLifts() {
        menus { view, window ->
            fun tap(text: String) {
                val at = window.find { it.text == text }.single().bounds
                window.window.touchDown(0, at.center.x, at.center.y, 0)
                window.window.touchUp(0, at.center.x, at.center.y, 60)
                window.renderPng()
            }
            tap("More")
            assertTrue(view.moreOpen)
            // A lifted finger leaves the window's pointer nowhere (seen on a Galaxy S24, where
            // the submenu closed before it was ever drawn); that is no move to something else.
            tap("Move to")
            assertTrue(window.shows("Inbox"), "the tap opened it")
            window.advance(600)
            window.renderPng()
            assertTrue(window.shows("Inbox"), "and it stays without a pointer over it")
            tap("Inbox")
            assertEquals(listOf("inbox"), view.log)
            assertFalse(view.moreOpen)
        }
    }

    @Test
    fun aSubmenuAClickOpenedGoesWhenThePointerMovesOnToAnotherEntry() {
        menus { _, window ->
            window.clickText("More")
            window.clickText("Move to")
            window.renderPng()
            assertTrue(window.shows("Inbox"))
            window.hoverText("Rename")
            window.advance(600)
            window.renderPng()
            assertFalse(window.shows("Inbox"))
            assertTrue(window.shows("Rename"), "the menu itself stays")
        }
    }

    @Test
    fun aSubmenuStaysWhileThePointerCrossesToItAndGoesWhenItMovesOn() {
        menus { _, window ->
            window.clickText("More")
            window.hoverText("Move to")
            window.advance(200)
            window.renderPng()
            // On the way to "Archive" the pointer crosses the entry below "Move to".
            window.hoverText("Delete")
            window.advance(100)
            window.renderFrame()
            assertTrue(window.shows("Inbox"), "it lingers")
            window.hoverText("Archive")
            window.advance(600)
            window.renderPng()
            assertTrue(window.shows("Inbox"), "the pointer arrived")
            assertTrue(window.shows("2025"), "and its own submenu opened")
            window.hoverText("Rename")
            window.advance(600)
            window.renderPng()
            assertFalse(window.shows("Inbox"))
            assertFalse(window.shows("2025"))
            assertTrue(window.shows("Rename"), "the menu itself stays")
        }
    }

    @Test
    fun theKeysGoIntoASubmenuAndBackOut() {
        menus { view, window ->
            window.click("more")
            window.renderPng()
            // Rename, Move to.
            window.key(Keys.Down)
            window.key(Keys.Right)
            assertTrue(window.shows("Inbox"))
            // Inbox has focus: Down goes to Archive, Right into its submenu, Enter chooses 2025.
            window.key(Keys.Down)
            window.key(Keys.Right)
            assertTrue(window.shows("2025"))
            window.key(Keys.Left)
            assertFalse(window.shows("2025"), "Left closes the innermost")
            assertTrue(window.shows("Inbox"))
            window.key(Keys.Right)
            window.key(Keys.Down)
            window.key(Keys.Enter)
            assertEquals(listOf("2026"), view.log)
            assertFalse(view.moreOpen)
        }
    }

    @Test
    fun escapeClosesASubmenuFirstAndTheMenuNext() {
        menus { view, window ->
            window.click("more")
            window.renderPng()
            window.key(Keys.Down)
            window.key(Keys.Enter)
            assertTrue(window.shows("Inbox"), "Enter opens a submenu like Right")
            window.key(Keys.Escape)
            assertFalse(window.shows("Inbox"))
            assertTrue(view.moreOpen)
            // Focus is back on "Move to": Up is "Rename".
            window.key(Keys.Up)
            window.key(Keys.Enter)
            assertEquals(listOf("rename"), view.log)
            window.click("more")
            window.renderPng()
            window.key(Keys.Escape)
            assertFalse(view.moreOpen)
        }
    }

    @Test
    fun aDisabledSubmenuOpensNothing() {
        menus { view, window ->
            window.clickText("More")
            window.hoverText("Share")
            window.advance(400)
            window.renderPng()
            assertFalse(window.shows("By mail"))
            window.clickText("Share")
            window.renderPng()
            assertFalse(window.shows("By mail"))
            assertTrue(view.moreOpen)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Mnemonics and the menu bar from the keyboard
    // -----------------------------------------------------------------------------------------

    @Test
    fun altWithAMenusLetterOpensItFromAnywhere() {
        menus { view, window ->
            window.clickText("Write here")
            window.renderPng()
            assertTrue(window.key("e", alt), "from the text field")
            assertEquals("Edit", view.openMenu)
            assertTrue(window.shows("Undo"))
            window.key("f", alt)
            assertEquals("File", view.openMenu, "another menu's letter moves there")
            window.key("f", alt)
            assertNull(view.openMenu, "its own closes it")
            assertFalse(window.key("v", alt), "a menu without a mnemonic has none")
            assertEquals("", view.text, "nothing was typed")
        }
    }

    @Test
    fun f10OpensTheFirstMenuAndClosesTheOpenOne() {
        menus { view, window ->
            window.click("notes")
            window.renderPng()
            val notes = window.window.focused
            assertTrue(window.key("f10"))
            assertEquals("File", view.openMenu)
            // Opened by a key, the first entry shows that the keys are on it; Enter runs it.
            window.key(Keys.Enter)
            assertEquals(listOf("save"), view.log)
            assertNull(view.openMenu)
            assertEquals(notes, window.window.focused, "focus is back where it was")
            window.key("f10")
            window.key(Keys.Right)
            assertEquals("Edit", view.openMenu)
            window.key("f10")
            assertNull(view.openMenu)
        }
    }

    @Test
    fun aLetterChoosesTheEntryWithThatMnemonic() {
        menus { view, window ->
            window.click("notes")
            window.renderPng()
            window.key("f", alt)
            window.key("c")
            assertEquals(listOf("close"), view.log)
            assertNull(view.openMenu)
            // An action's entry, and a submenu's with an entry in it.
            window.key("f", alt)
            window.key("S", Modifiers(shift = true))
            assertEquals(listOf("close", "save"), view.log)
            window.key("f", alt)
            window.key("r")
            assertTrue(window.shows("todo.txt"), "the submenu's letter opens it")
            window.key("n")
            assertEquals(listOf("close", "save", "notes.txt"), view.log)
            assertNull(view.openMenu)
        }
    }

    @Test
    fun aLetterThatIsNoMnemonicDoesNothingInAMenu() {
        menus { view, window ->
            window.key("f", alt)
            window.key("x")
            assertEquals("File", view.openMenu)
            assertEquals(emptyList<String>(), view.log)
            // Control with the letter is a shortcut, not a mnemonic.
            window.key("c", Modifiers(control = true))
            assertEquals(emptyList<String>(), view.log)
        }
    }

    @Test
    fun rightInASubmenuOfTheBarGoesToTheNextMenuOnlyFromALeaf() {
        menus { view, window ->
            window.click("notes")
            window.renderPng()
            window.key("f", alt)
            // Save note, Close, Open recent.
            window.key(Keys.Down)
            window.key(Keys.Down)
            window.key(Keys.Right)
            assertEquals("File", view.openMenu, "Right on a submenu's entry opens the submenu")
            assertTrue(window.shows("todo.txt"))
            window.key(Keys.Left)
            assertEquals("File", view.openMenu, "Left inside it closes it")
            assertFalse(window.shows("todo.txt"))
            window.key(Keys.Right)
            window.key(Keys.Right)
            assertEquals("Edit", view.openMenu, "Right on an entry that opens nothing is the next menu")
            assertFalse(window.shows("todo.txt"))
        }
    }

    @Test
    fun theMnemonicIsUnderlinedInItsLabel() {
        menus { _, window ->
            // In the bar's titles all the time, in an entry while its menu is open.
            assertNotNull(underlineOf(window, "File"), "the F of File")
            assertNull(underlineOf(window, "View"), "View has none")
            window.key("f", alt)
            val close = window.find { it.text == "Close" }.single().bounds
            val line = assertNotNull(underlineOf(window, "Close"))
            assertTrue(line.x >= close.x - 1f && line.right < close.x + close.width / 2f, "under the C: $line in $close")
            // The r of "Open recent" is in its second word.
            val recent = window.find { it.text == "Open recent" }.single().bounds
            val under = assertNotNull(underlineOf(window, "Open recent"))
            assertTrue(under.x > recent.x + recent.width / 3f, "under the r: $under in $recent")
        }
    }

    /** The thin line drawn just under the text [text], if there is one. */
    private fun underlineOf(window: HeadlessWindow, text: String): Rect? {
        val bounds = window.find { it.text == text }.single().bounds
        return window.renderFrame().ops.filterIsInstance<DrawOp.Quad>().map { it.bounds }.firstOrNull {
            it.height <= 2f && it.width in 3f..14f && it.x >= bounds.x - 1f && it.right <= bounds.right + 1f &&
                it.y > bounds.y + bounds.height / 2f && it.y < bounds.bottom + 6f
        }
    }

    @Test
    fun aDialogKeepsTheBarsKeysOut() {
        menus { view, window ->
            view.confirming = true
            window.renderPng()
            assertFalse(window.key("f", alt))
            assertFalse(window.key("f10"))
            assertNull(view.openMenu)
        }
    }

    // -----------------------------------------------------------------------------------------
    // The palette's matches
    // -----------------------------------------------------------------------------------------

    @Test
    fun thePaletteHighlightsTheLettersThatMatched() {
        menus { view, window ->
            window.click("notes")
            view.paletteOpen = true
            view.query = "sn"
            window.renderPng()
            val label = window.find { it.text == "Save note" }.single().bounds
            val wash = Theme.light().palette.accent.withAlpha(0.22f)
            val marks = window.renderFrame().ops.filterIsInstance<DrawOp.Quad>().filter { it.fill == wash }.map { it.bounds }
            assertEquals(2, marks.size, "the S and the n, apart: $marks")
            assertTrue(marks[0].x >= label.x - 1f && marks[0].right < marks[1].x, "in the order of the text: $marks in $label")
            assertTrue(marks[1].right <= label.right + 1f)
            view.query = ""
            window.renderPng()
            assertTrue(window.renderFrame().ops.filterIsInstance<DrawOp.Quad>().none { it.fill == wash }, "nothing to mark without a query")
        }
    }

    @Test
    fun theMatchedLettersAreWhereTheScoreFoundThem() {
        assertEquals(listOf(0, 3, 6), fuzzyPositions("gtl", "Go to line")!!.toList())
        assertEquals(listOf(0, 1, 2), fuzzyPositions("new", "New note")!!.toList())
        assertEquals(listOf(0, 5), fuzzyPositions("n o", "New note")!!.toList(), "spaces in the query count for nothing")
        assertEquals(emptyList(), fuzzyPositions("", "New note")!!.toList())
        assertNull(fuzzyPositions("xyz", "New note"))
    }
}
