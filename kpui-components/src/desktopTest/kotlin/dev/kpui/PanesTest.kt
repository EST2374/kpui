package dev.kpui

import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [splitPane], [tabBar] with its [tab]s and [tree], driven through a window. */
class PanesTest {
    private class Layout : View() {
        var width by state(200f)
        var tabs by state(listOf("a.kt", "b.kt", "c.kt"))
        var active by state(0)
        var expanded by state(setOf<String>())
        var selected: Any? by state(null)
        var opened = ""

        // A folder "src" with two files, and a file beside it.
        fun rows(): List<TreeRow> = buildList {
            val open = "src" in expanded
            add(TreeRow("src", "src", 0, expandable = true, expanded = open))
            if (open) {
                add(TreeRow("src/A.kt", "A.kt", 1))
                add(TreeRow("src/B.kt", "B.kt", 1))
            }
            add(TreeRow("README", "README", 0))
        }

        override fun render(): Element = div {
            sizeFull(); col()
            splitPane(width, { width = it }, minSize = 100f, maxSize = 300f, first = {
                tree(rows(), selected,
                    onSelect = { selected = it.key },
                    onToggle = { expanded = if (it.key in expanded) expanded - (it.key as String) else expanded + (it.key as String) },
                    onOpen = { opened = it.key as String },
                    style = { flex1() })
            }, second = {
                tabBar {
                    for ((i, name) in tabs.withIndex()) {
                        tab(name, selected = i == active, modified = name == "b.kt", onClose = { tabs = tabs - name }) { active = i }.id("tab-$name")
                    }
                }
            })
        }
    }

    private val view = Layout()
    private val host = HeadlessWindow(600, 400) { view }
    private val window get() = host.window

    @AfterTest
    fun dispose() = host.dispose()

    private fun key(key: String) {
        window.keyDown(key)
        host.renderFrame()
    }

    @Test
    fun aRightClickSelectsARowAndFoldsNothing() {
        host.renderFrame()
        fun press(at: Point, button: MouseButton, clicks: Int) {
            window.mouseDown(at.x, at.y, button, clickCount = clicks)
            window.mouseUp(at.x, at.y, button, clickCount = clicks)
            host.renderFrame()
        }
        val arrow = host.find { it.text == "▸" }.single().bounds.center
        press(arrow, MouseButton.Right, 1)
        assertEquals("src", view.selected, "a menu is about the row it was opened on")
        val name = host.find { it.text == "README" }.single().bounds.center
        press(name, MouseButton.Right, 1)
        press(name, MouseButton.Right, 2)
        assertEquals("README", view.selected)
        assertEquals("", view.opened)
        assertEquals(emptySet(), view.expanded)
        press(arrow, MouseButton.Left, 1)
        assertEquals(setOf("src"), view.expanded)
    }

    @Test
    fun theTreeIsWalkedWithTheKeysLikeAFileManager() {
        host.renderFrame()
        host.clickText("src")
        assertEquals("src", view.selected)
        key(Keys.Right)
        assertEquals(setOf("src"), view.expanded, "Right unfolds")
        key(Keys.Right)
        assertEquals("src/A.kt", view.selected, "Right again goes to the first child")
        key(Keys.Down)
        assertEquals("src/B.kt", view.selected)
        key(Keys.Enter)
        assertEquals("src/B.kt", view.opened)
        key(Keys.Left)
        assertEquals("src", view.selected, "Left goes to the parent")
        key(Keys.Left)
        assertEquals(emptySet(), view.expanded, "and then folds it")
        key(Keys.End)
        assertEquals("README", view.selected)
    }

    @Test
    fun aDoubleClickOpensAFileAndAClickOnTheArrowUnfolds() {
        host.renderFrame()
        val readme = window.find { it.text == "README" }.single().center
        window.mouseDown(readme.x, readme.y, clickCount = 2)
        window.mouseUp(readme.x, readme.y, clickCount = 2)
        assertEquals("README", view.opened)
        host.clickText("▸")
        host.renderFrame()
        assertTrue(host.shows("A.kt"))
        assertTrue(host.shows("▾"))
    }

    @Test
    fun tabsSelectAndCloseByButtonOrMiddleClick() {
        host.renderFrame()
        host.click("tab-c.kt")
        assertEquals(2, view.active)
        val b = host.boundsOf("tab-b.kt")
        window.mouseDown(b.x + 10f, b.center.y, button = MouseButton.Middle)
        window.mouseUp(b.x + 10f, b.center.y, button = MouseButton.Middle)
        host.renderFrame()
        assertEquals(listOf("a.kt", "c.kt"), view.tabs)
        val close = window.find { it.key == "close" }.first()
        window.click(close)
        host.renderFrame()
        assertEquals(listOf("c.kt"), view.tabs)
        assertTrue(window.semantics().find("c.kt") != null)
    }

    @Test
    fun tabsAreReachedAndChosenWithTheKeyboard() {
        host.renderFrame()
        fun focused(): Any? = window.find { found -> found.id?.let { window.isFocused(it) } == true }.singleOrNull()?.key
        window.focus(window.find { it.key == "tab-a.kt" }.single().id!!)
        host.renderFrame()
        assertEquals("tab-a.kt", focused())
        key(Keys.Tab)
        assertEquals("tab-b.kt", focused(), "Tab stops at every tab, not at the close buttons")
        assertEquals(0, view.active, "the focus alone chooses nothing")
        key(Keys.Enter)
        assertEquals(1, view.active)
        key(Keys.Right)
        assertEquals("tab-c.kt", focused())
        key(Keys.Right)
        assertEquals("tab-c.kt", focused(), "the focus stays among the tabs")
        key(Keys.Space)
        assertEquals(2, view.active)
        key(Keys.Home)
        assertEquals("tab-a.kt", focused())
        key(Keys.Left)
        assertEquals("tab-a.kt", focused())
        key(Keys.End)
        assertEquals("tab-c.kt", focused())
    }

    @Test
    fun theFocusedTabShowsItOnlyForTheKeyboard() {
        host.renderFrame()
        val ring = theme.palette.focusRing
        fun ringed() = host.renderFrame().ops.any { it is DrawOp.Quad && it.fill == ring }
        host.click("tab-b.kt")
        assertFalse(ringed(), "a click needs no ring")
        key(Keys.Right)
        assertTrue(ringed())
    }

    @Test
    fun aModifiedTabSaysSo() {
        host.renderFrame()
        assertTrue(window.semantics().find("b.kt, modified") != null)
        assertTrue(host.shows("•"))
    }

    @Test
    fun theDividerFollowsTheMouseAndTheArrowKeysWithinItsLimits() {
        host.renderFrame()
        val divider = host.boundsOf("divider")
        assertEquals(200f, divider.x)
        window.mouseDown(divider.center.x, 200f)
        window.mouseMove(divider.center.x + 50f, 200f)
        window.mouseUp(divider.center.x + 50f, 200f)
        host.renderFrame()
        assertEquals(250f, view.width)
        host.click("divider")
        key(Keys.Right)
        key(Keys.Right)
        key(Keys.Right)
        key(Keys.Right)
        assertEquals(300f, view.width, "no wider than maxSize")
        key(Keys.Left)
        assertEquals(284f, view.width)
    }

    @Test
    fun aScreenReaderHearsTheTreesLevelsFoldsAndTheChosenTab() {
        view.expanded = setOf("src")
        view.selected = "src/A.kt"
        host.renderFrame()
        assertEquals(
            """
            Tree
              TreeItem "src" expanded level=1
              TreeItem "A.kt" selected level=2
              TreeItem "B.kt" level=2
              TreeItem "README" level=1
            Slider "Resize"
            TabList
              Tab "a.kt" selected
              Button "Close a.kt"
              Tab "b.kt, modified"
              Button "Close b.kt"
              Tab "c.kt"
              Button "Close c.kt"
            """.trimIndent() + "\n",
            window.semantics().dump(),
        )
        assertTrue(window.semantics().find("a.kt")!!.selected == true)
        assertTrue(window.semantics().find("c.kt")!!.selected == false)
    }
}
