package dev.kpui.native

import dev.kpui.AccessibilityAction
import dev.kpui.AccessibilityText
import dev.kpui.Element
import dev.kpui.Role
import dev.kpui.View
import dev.kpui.div
import dev.kpui.h
import dev.kpui.native.accesskit.*
import dev.kpui.native.sdl.SDL_GetCurrentVideoDriver
import kotlinx.cinterop.toKString
import dev.kpui.overflowYScroll
import dev.kpui.px
import dev.kpui.sizeFull
import dev.kpui.text
import dev.kpui.textInput
import dev.kpui.w
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.CpuArchitecture
import kotlin.native.Platform
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Screen readers on the native desktop (roadmap M8, part 2): the window's semantics as
 * AccessKit's tree, and what a screen reader asks for reaching the view. AccessKit's adapter
 * runs for real, but no screen reader listens in a test; requests go into its queue as
 * AccessKit's thread puts them there. On Windows the adapter needs a real window
 * ([accessibilityVideoDriver]), which shows for a moment.
 */
class NativeAccessibilityTest {
    private class Form : View() {
        var count by state(0)
        var name by state("")
        var volume by state(4)
        var lines by state(false)
        var selection = 0 to 0
        val log = ArrayList<String>()

        override fun render(): Element = div {
            sizeFull()
            text("Settings") { role(Role.Heading) }
            div { h(20.px); onClick { count++; log.add("save") }; text("Save"); text("$count") }
            div { h(20.px); role(Role.Checkbox); checked(true); label("Agree"); onClick { log.add("agree") } }
            div {
                h(20.px); role(Role.Slider); label("Volume"); valueText("$volume of 10"); rangeValue(volume.toFloat(), 0f..10f)
                onAccessibilityAction(AccessibilityAction.Increment) { volume++ }
                onAccessibilityAction(AccessibilityAction.Decrement) { volume-- }
            }
            div {
                h(40.px); overflowYScroll()
                text("Inside")
                for (i in 0 until 5) div { h(20.px); onClick {}; text("Row $i") }
            }
            textInput(name, { name = it }) { w(80.px); placeholder("Name") }
            if (lines) {
                // A text the element draws itself, of two lines, as a code view gives it (E4).
                div {
                    h(40.px); w(100.px); focusable(); label("Code")
                    accessibilityText {
                        AccessibilityText(
                            "ab\ncd", selection.first, selection.second,
                            floatArrayOf(0f, 8f, 16f, 0f, 8f, 16f), intArrayOf(0, 3), floatArrayOf(0f, 20f, 20f, 20f),
                        )
                    }
                    onAccessibilitySelect { anchor, focus -> selection = anchor to focus; log.add("select $anchor $focus") }
                }
                div {
                    role(Role.Tree)
                    div { h(20.px); role(Role.TreeItem); level(1); expanded(true); selected(true); text("src") }
                }
            }
        }
    }

    private lateinit var loop: EventLoop
    private lateinit var form: Form
    private lateinit var host: SdlWindow

    @BeforeTest
    fun open() {
        loop = EventLoop.start(videoDriver = accessibilityVideoDriver)
        // A loop another test left running keeps its driver; on Windows this test needs SDL's own.
        if (SDL_GetCurrentVideoDriver()?.toKString() != accessibilityVideoDriver) {
            loop.shutdown()
            loop = EventLoop.start(videoDriver = accessibilityVideoDriver)
        }
        form = Form()
        host = ApplicationScope(loop).window(title = "Form", width = 240, height = 300) { form }
        loop.step(0)
    }

    @AfterTest
    fun close() {
        host.close()
        // The other tests expect SDL's offscreen driver, which only a new loop picks.
        if (accessibilityVideoDriver != "offscreen") loop.shutdown()
    }

    private fun idOf(label: String): Int = host.window.semantics().find(label)!!.id

    /**
     * Whether AccessKit is there to test. It must be on x86-64, where the build fetches it; it
     * has no aarch64 build, so on linuxArm64 (roadmap M11) these tests have nothing to run.
     */
    @OptIn(ExperimentalNativeApi::class)
    private fun accessKitHere(): Boolean {
        if (Platform.cpuArchitecture == CpuArchitecture.ARM64 && !accessKitAvailable) return false
        assertTrue(accessKitAvailable)
        return true
    }

    @Test
    fun theLibraryIsLoadedFromWhereTheBuildFetchedIt() {
        if (!accessKitHere()) return
        assertNotNull(host.accessibility)
    }

    /** The update for [changed] (all of it for null), as AccessKit prints it. */
    private fun printed(changed: List<Int>?): String {
        val update = accessKitUpdate(host.window.semantics(), changed, title = "Form", scale = 2.0)
        return try {
            accessKitDebug(update)
        } finally {
            kpui_ak_update_free(update)
        }
    }

    @Test
    fun theTreeBecomesAccessKitsNodeForNode() {
        if (!accessKitHere()) return
        val tree = printed(changed = null)
        // The window is the root, scaling logical pixels to its own, with the semantics' roots as children.
        assertContains(tree, "(#0, Node { role: Window, children: [#1, #2, #3, #4, #5, #12], label: \"Form\", transform: Affine([2.0, 0.0, 0.0, 2.0, 0.0, 0.0]) })")
        assertContains(tree, "tree: Some(TreeInfo { root: #0, toolkit_name: Some(\"kpui\")")
        assertContains(tree, "role: Heading, actions: [ScrollIntoView], label: \"Settings\", bounds: Rect { x0: 0.0, y0: 0.0, x1: 240.0, y1: 19.0 }")
        assertContains(tree, "role: Button, actions: [Click, ScrollIntoView], label: \"Save 0\"")
        assertContains(tree, "role: CheckBox, actions: [Click, ScrollIntoView], label: \"Agree\", toggled: True")
        assertContains(tree, "role: Slider, actions: [Decrement, Increment, ScrollIntoView, SetValue], label: \"Volume\", value: \"4 of 10\", numeric_value: 4.0, min_numeric_value: 0.0, max_numeric_value: 10.0")
        // A scroll container clips what it holds; it can scroll on, not back.
        assertContains(tree, "role: ScrollView, actions: [ScrollDown, ScrollIntoView], clips_children: true, children: [#6, #7, #8, #9, #10, #11]")
        // A loose text is static text: its words are the label's value.
        assertContains(tree, "role: Label, actions: [ScrollIntoView], value: \"Inside\"")
        assertContains(tree, "role: TextInput, actions: [Focus, ScrollIntoView, SetTextSelection, SetValue], children: [#${accessKitRunId(12, 0)}], label: \"Name\", value: \"\"")
        assertContains(tree, "focus: #0")
    }

    @Test
    fun aFrameSendsWhatChangedAndTheFocus() {
        if (!accessKitHere()) return
        host.window.focusAccessibilityNode(idOf("Name"))
        loop.step(0)
        val name = idOf("Name")
        val update = printed(changed = listOf(name))
        // Only that node with its text run, no new tree, and the focus on it.
        assertEquals(2, Regex("Node \\{").findAll(update).count(), update)
        assertContains(update, "(#$name, Node { role: TextInput")
        assertContains(update, "tree: None")
        assertContains(update, "focus: #$name")
    }

    @Test
    fun aScreenReaderPressesStepsAndTypes() {
        if (!accessKitHere()) return
        val accessibility = (host.accessibility as NativeAccessibility)
        accessibility.simulate(KPUI_AK_ACTION, KPUI_AK_ACTION_CLICK, idOf("Save 0"))
        accessibility.simulate(KPUI_AK_ACTION, KPUI_AK_ACTION_CLICK, idOf("Agree"))
        accessibility.simulate(KPUI_AK_ACTION, KPUI_AK_ACTION_INCREMENT, idOf("Volume"))
        accessibility.simulate(KPUI_AK_ACTION, KPUI_AK_ACTION_SET_VALUE, idOf("Name"), "Ada")
        // AT-SPI's Value interface sets a number: the slider steps towards it.
        accessibility.simulate(KPUI_AK_ACTION, KPUI_AK_ACTION_SET_VALUE, idOf("Volume"), number = 9.0)
        // The queue woke the loop with an event for the window, as AccessKit's thread does.
        loop.step(0)
        assertEquals(listOf("save", "agree"), form.log)
        assertEquals(1, form.count)
        assertEquals(6, form.volume)
        assertEquals("Ada", form.name)
        loop.step(0)
        assertEquals("6 of 10", host.window.semantics().find("Volume")!!.value)
    }

    @Test
    fun aTextFieldIsReadThroughItsTextRuns() {
        if (!accessKitHere()) return
        form.name = "Ada Lovelace"
        loop.step(0)
        val name = host.window.semantics().nodes.single { it.role == Role.TextField }.id
        val run = accessKitRunId(name, 0)
        val tree = printed(changed = null)
        // The field holds one run; the caret was at the end of the empty field and is at the end of this text.
        assertContains(tree, "(#$name, Node { role: TextInput, actions: [Focus, ScrollIntoView, SetTextSelection, SetValue], children: [#$run]")
        assertContains(tree, "text_selection: TextSelection { anchor: TextPosition { node: #$run, character_index: 12 }, focus: TextPosition { node: #$run, character_index: 12 } }")
        assertContains(tree, "(#$run, Node { role: TextRun, value: \"Ada Lovelace\"")
        assertContains(tree, "character_lengths: [1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1]")
        assertContains(tree, "word_starts: [0, 4]")
        // Positions count from the run's left edge, which is where the field's text starts, and the
        // run ends where its last character does (how far depends on the system's font).
        assertContains(tree, "character_positions: [0.0, ")
        val positions = Regex("character_positions: \\[([^\\]]*)]").find(tree)!!.groupValues[1].split(", ").map { it.toDouble() }
        val widths = Regex("character_widths: \\[([^\\]]*)]").find(tree)!!.groupValues[1].split(", ").map { it.toDouble() }
        val end = Regex("role: TextRun.*?bounds: Rect \\{ x0: 0\\.0, y0: 119\\.0, x1: ([0-9.]+)").find(tree)!!.groupValues[1].toDouble()
        assertEquals(positions.last() + widths.last(), end, 0.01)
    }

    @Test
    fun aScreenReaderMovesTheCaretAndSelects() {
        if (!accessKitHere()) return
        form.name = "Ada Lovelace"
        loop.step(0)
        val name = host.window.semantics().nodes.single { it.role == Role.TextField }.id
        val run = accessKitRunId(name, 0)
        (host.accessibility as NativeAccessibility).simulateSelection(name, run, 4, run, 12)
        loop.step(0)
        loop.step(0)
        val text = host.window.semantics().node(name)!!.text!!
        assertEquals(4, text.selectionAnchor)
        assertEquals(12, text.selectionFocus)
        assertContains(printed(listOf(name)), "anchor: TextPosition { node: #$run, character_index: 4 }")
    }

    @Test
    fun aTextIsCutIntoCharactersAndRunsAsAccessKitCountsThem() {
        if (!accessKitHere()) return
        val runs = AccessKitTextRuns("a\uD83D\uDE00 b")
        assertEquals(4, runs.count, "a surrogate pair is one character")
        assertEquals(listOf(1, 4, 1, 1), (0 until runs.count).map { runs.utf8Length(it) })
        assertEquals(2, runs.position(3).toInt(), "after the pair")
        assertEquals(5, runs.offset(0, 4))

        val empty = AccessKitTextRuns("")
        assertEquals(1, empty.runCount)
        assertEquals(0L, empty.position(0))

        // Long texts are cut before the last word that fits; positions at the cut start the later run.
        val long = AccessKitTextRuns("word ".repeat(60))
        assertEquals(2, long.runCount)
        assertEquals(255, long.runFirsts[1])
        assertEquals((1L shl 32) or 0L, long.position(255))
        assertEquals(255, long.offset(1, 0))
        assertEquals(300, long.offset(1, 45))
        assertEquals(1, accessKitRunOf(accessKitRunId(7, 1)))
        assertEquals(-1, accessKitRunOf(7uL))
    }

    @Test
    fun aTextOfSeveralLinesIsCutAtItsLines() {
        if (!accessKitHere()) return
        // Lines start at 0, 4 and 5: "one\n", "\n" and "three"; a run ends with its line break.
        val runs = AccessKitTextRuns("one\n\nthree", intArrayOf(0, 4, 5))
        assertEquals(3, runs.runCount)
        assertEquals(listOf("one\n", "\n", "three"), (0 until runs.runCount).map { runs.runText(it) })
        assertEquals(listOf(0, 1, 2), runs.runLines.toList())
        // The caret before the line break is in the first run, after it at the start of the next.
        assertEquals(3L, runs.position(3))
        assertEquals(1L shl 32, runs.position(4))
        assertEquals((2L shl 32) or 2L, runs.position(7))
        assertEquals(7, runs.offset(2, 2))
        // A text that ends with a line break has an empty last line, where a caret can be.
        val trailing = AccessKitTextRuns("a\n", intArrayOf(0, 2))
        assertEquals(2, trailing.runCount)
        assertEquals("", trailing.runText(1))
        assertEquals(1L shl 32, trailing.position(2))
    }

    @Test
    fun aDrawnTextOfSeveralLinesIsAMultiLineInputWithARunPerLine() {
        if (!accessKitHere()) return
        form.selection = 4 to 4
        form.lines = true
        loop.step(0)
        val code = idOf("Code")
        val tree = printed(changed = null)
        val first = accessKitRunId(code, 0)
        val second = accessKitRunId(code, 1)
        assertContains(tree, "(#$code, Node { role: MultilineTextInput")
        assertContains(tree, "(#$first, Node { role: TextRun, value: \"ab\\n\"")
        assertContains(tree, "(#$second, Node { role: TextRun, value: \"cd\"")
        assertContains(tree, "focus: TextPosition { node: #$second, character_index: 1 }")
        // Each run lies on its own line.
        val y = host.window.semantics().node(code)!!.bounds.y
        assertContains(tree, "y0: ${y + 20f}")
        (host.accessibility as NativeAccessibility).simulateSelection(code, second, 0, second, 2)
        loop.step(0)
        loop.step(0)
        assertEquals(3 to 5, form.selection)
    }

    @Test
    fun aTreeItemSaysItsLevelAndWhetherItIsExpandedAndSelected() {
        if (!accessKitHere()) return
        form.lines = true
        loop.step(0)
        val tree = printed(changed = null)
        assertContains(tree, "Node { role: Tree,")
        assertContains(tree, "Node { role: TreeItem, actions: [ScrollIntoView], label: \"src\", level: 1, is_expanded: true, is_selected: true")
    }
}
