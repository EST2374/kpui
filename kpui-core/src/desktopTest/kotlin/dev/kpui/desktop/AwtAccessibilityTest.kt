package dev.kpui.desktop

import dev.kpui.*
import java.awt.Canvas
import java.awt.Point
import java.beans.PropertyChangeEvent
import javax.accessibility.AccessibleAction
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.accessibility.AccessibleState
import javax.accessibility.AccessibleText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private class FormView : View() {
    var presses by state(0)
    var agreed by state(true)
    var volume by state(40)
    var name by state("hello world")
    var extra by state(false)

    override fun render(): Element = div {
        sizeFull(); col()
        text("Settings") { role(Role.Heading) }
        div { h(24.px); onClick { presses++ }; text("Save") }
        div { h(24.px); role(Role.Checkbox); checked(agreed); onClick { agreed = !agreed }; text("Agree") }
        div {
            h(24.px); role(Role.Slider); label("Volume"); valueText("$volume %"); rangeValue(volume.toFloat(), 0f..100f)
            onAccessibilityAction(AccessibilityAction.Increment) { volume += 10 }
            onAccessibilityAction(AccessibilityAction.Decrement) { volume -= 10 }
        }
        textInput(name, { name = it }) { w(160.px) }
        div {
            id("list"); h(48.px); overflowYScroll()
            for (i in 0 until 6) div { h(24.px); onClick {}; text("Row $i") }
            if (extra) div { h(24.px); onClick {}; text("Extra") }
        }
    }
}

class AwtAccessibilityTest {
    private val view = FormView()
    private val headless = HeadlessWindow(320, 320) { view }
    private val window = headless.window
    private val root = AwtAccessibility(window, Canvas(), onUiThread = { true }).root

    @AfterTest
    fun close() = headless.dispose()

    private fun frame() {
        headless.renderFrame()
    }

    private fun children(context: AccessibleContext): List<AccessibleContext> =
        (0 until context.accessibleChildrenCount).map { context.getAccessibleChild(it)!!.accessibleContext }

    private fun named(name: String, context: AccessibleContext = root): AccessibleContext =
        children(context).firstOrNull { it.accessibleName == name }
            ?: children(context).firstNotNullOf { runCatching { named(name, it) }.getOrNull() }

    @Test
    fun theWindowsNodesAreChildrenWithAwtsRolesNamesAndStates() {
        frame()
        val top = children(root)
        assertEquals(
            listOf(
                AccessibleRole.HEADER, AccessibleRole.PUSH_BUTTON, AccessibleRole.CHECK_BOX, AccessibleRole.SLIDER,
                AccessibleRole.TEXT, AccessibleRole.SCROLL_PANE,
            ),
            top.map { it.accessibleRole },
        )
        assertEquals(listOf("Settings", "Save", "Agree", "Volume", null, null), top.map { it.accessibleName })
        assertTrue(top[2].accessibleStateSet.contains(AccessibleState.CHECKED))
        assertTrue(top[1].accessibleStateSet.contains(AccessibleState.ENABLED))
        assertEquals("40 %", top[3].accessibleDescription, "the value in words")
        assertEquals(40f, top[3].accessibleValue!!.currentAccessibleValue)
        assertEquals(100f, top[3].accessibleValue!!.maximumAccessibleValue)
        assertTrue(top[4].accessibleStateSet.contains(AccessibleState.EDITABLE))
        assertEquals(6, top[5].accessibleChildrenCount)
        assertTrue(top[0].accessibleParent is Canvas, "a node at the top hangs under the window's component")
        assertSame(top[5], children(top[5])[0].accessibleParent?.accessibleContext)
        assertEquals(2, top[2].accessibleIndexInParent)
    }

    @Test
    fun boundsAreRelativeToTheParentAndPointsFindTheNodeOnTop() {
        frame()
        val list = named("Row 0").accessibleParent!!.accessibleContext
        val listBox = list.accessibleComponent.bounds
        val row = named("Row 1").accessibleComponent
        assertEquals(java.awt.Rectangle(0, 24, listBox.width, 24), row.bounds)
        val inside = list.accessibleComponent.getAccessibleAt(Point(4, 30))
        assertEquals("Row 1", inside?.accessibleContext?.accessibleName)
        val save = named("Save").accessibleComponent.bounds
        assertEquals("Save", root.accessibleComponent.getAccessibleAt(Point(save.x + 2, save.y + 2))?.accessibleContext?.accessibleName)
    }

    @Test
    fun boundsAndPointsAreInAwtUnitsWhenKpuiDrawsLargerThanAwt() {
        frame()
        // As on XWayland unscaled by the compositor: AWT's units are pixels, kpui's scale is 2.
        val scaled = AwtAccessibility(window, Canvas(), onUiThread = { true }, unitsPerPixel = { 2f }).root
        val save = named("Save").accessibleComponent.bounds
        val twice = named("Save", scaled).accessibleComponent.bounds
        assertEquals(java.awt.Rectangle(save.x * 2, save.y * 2, save.width * 2, save.height * 2), twice)
        val hit = scaled.accessibleComponent.getAccessibleAt(Point(twice.x + 4, twice.y + 4))
        assertEquals("Save", hit?.accessibleContext?.accessibleName)
    }

    @Test
    fun actionsPressStepAndSetValues() {
        frame()
        val save = named("Save").accessibleAction!!
        assertEquals(1, save.accessibleActionCount)
        assertEquals(AccessibleAction.CLICK, save.getAccessibleActionDescription(0))
        assertTrue(save.doAccessibleAction(0))
        assertEquals(1, view.presses)

        val volume = named("Volume")
        assertEquals(listOf(AccessibleAction.INCREMENT, AccessibleAction.DECREMENT), (0 until volume.accessibleAction.accessibleActionCount).map { volume.accessibleAction.getAccessibleActionDescription(it) })
        assertTrue(volume.accessibleValue.setCurrentAccessibleValue(75))
        assertEquals(50, view.volume, "a value set moves one step towards it")
        frame()
        assertEquals(50f, volume.accessibleValue.currentAccessibleValue, "the same context tells the next frame")
    }

    @Test
    fun aFrameTellsTheBridgeWhatChanged() {
        frame()
        val agree = named("Agree")
        val volume = named("Volume")
        val events = ArrayList<PropertyChangeEvent>()
        agree.addPropertyChangeListener { events.add(it) }
        volume.addPropertyChangeListener { events.add(it) }
        root.addPropertyChangeListener { events.add(it) }

        view.agreed = false
        view.volume = 60
        frame()
        assertTrue(
            events.any { it.source === agree && it.propertyName == AccessibleContext.ACCESSIBLE_STATE_PROPERTY && it.oldValue == AccessibleState.CHECKED },
            "unchecked: $events",
        )
        assertTrue(events.any { it.source === volume && it.propertyName == AccessibleContext.ACCESSIBLE_VALUE_PROPERTY && it.newValue == 60f })
        assertTrue(events.any { it.source === volume && it.propertyName == AccessibleContext.ACCESSIBLE_DESCRIPTION_PROPERTY && it.newValue == "60 %" })

        // A node that comes is a child for its parent; the others keep their objects.
        val list = named("Row 0").accessibleParent!!.accessibleContext
        list.addPropertyChangeListener { events.add(it) }
        events.clear()
        view.extra = true
        frame()
        val added = events.single { it.propertyName == AccessibleContext.ACCESSIBLE_CHILD_PROPERTY }
        assertSame(list, added.source)
        assertEquals("Extra", (added.newValue as AccessibleContext).accessibleName)
        assertSame(agree, named("Agree"))

        // A frame without a change tells nothing.
        events.clear()
        frame()
        assertEquals(emptyList(), events)
    }

    @Test
    fun focusIsTheWindowsActiveDescendant() {
        frame()
        val field = children(root)[4]
        val events = ArrayList<PropertyChangeEvent>()
        root.addPropertyChangeListener { events.add(it) }
        field.accessibleComponent.requestFocus()
        frame()
        assertTrue(field.accessibleStateSet.contains(AccessibleState.FOCUSED))
        val moved = events.single { it.propertyName == AccessibleContext.ACCESSIBLE_ACTIVE_DESCENDANT_PROPERTY }
        assertSame(field, moved.newValue)
    }

    @Test
    fun aTextFieldReadsAndEditsThroughAccessibleText() {
        frame()
        val field = children(root)[4]
        val text = field.accessibleText!!
        assertEquals(11, text.charCount)
        assertEquals(11, text.caretPosition)
        assertEquals("world", text.getAtIndex(AccessibleText.WORD, 7))
        assertEquals("w", text.getAtIndex(AccessibleText.CHARACTER, 6))
        val first = text.getCharacterBounds(0)!!
        val second = text.getCharacterBounds(1)!!
        assertTrue(first.width > 0 && second.x >= first.x + first.width - 1, "$first $second")
        assertEquals(1, text.getIndexAtPoint(Point(second.x + 1, second.y + 1)))

        val events = ArrayList<PropertyChangeEvent>()
        field.addPropertyChangeListener { events.add(it) }
        field.accessibleEditableText!!.selectText(0, 5)
        frame()
        assertEquals("hello", text.selectedText)
        assertTrue(events.any { it.propertyName == AccessibleContext.ACCESSIBLE_CARET_PROPERTY })

        events.clear()
        field.accessibleEditableText.replaceText(6, 11, "there")
        frame()
        assertEquals("hello there", view.name)
        val edit = events.single { it.propertyName == AccessibleContext.ACCESSIBLE_TEXT_PROPERTY }
        assertEquals(6, edit.newValue, "where the texts begin to differ, as Swing tells it")
        assertNull(named("Save").accessibleText, "a button has no text interface")
    }

    @Test
    fun nothingIsBuiltUntilABridgeAsks() {
        frame()
        assertNull(window.onSemanticsChanged)
        assertNotNull(root.accessibleRole)
        assertNull(window.onSemanticsChanged, "the role of the window needs no tree")
        root.accessibleChildrenCount
        assertNotNull(window.onSemanticsChanged)
    }

    @Test
    fun textPartsStepByCharacterWordAndSentence() {
        val text = "One two. Three."
        assertEquals("two", textPart(text, AccessibleText.WORD, 5, 0))
        assertEquals(".", textPart(text, AccessibleText.WORD, 5, 1))
        assertEquals(" ", textPart(text, AccessibleText.WORD, 5, -1))
        assertEquals("Three.", textPart(text, AccessibleText.SENTENCE, 10, 0))
        assertEquals("One two. ", textPart(text, AccessibleText.SENTENCE, 10, -1))
        assertNull(textPart(text, AccessibleText.SENTENCE, 10, 1))
        assertEquals("O", textPart(text, AccessibleText.CHARACTER, 0, 0))
        assertNull(textPart(text, AccessibleText.CHARACTER, 0, -1))
        assertFalse(textPart("", AccessibleText.WORD, 0, 0) != null)
    }

    @Test
    fun linuxsBridgeGetsNoSurrogatesButTheSameOffsets() {
        assertEquals("a\uFFFD\uFFFDb", forBridge("a😀b", replaceSurrogates = true))
        assertEquals("a😀b", forBridge("a😀b", replaceSurrogates = false))
        assertSame("plain", forBridge("plain", replaceSurrogates = true))
    }
}
