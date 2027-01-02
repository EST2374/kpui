package dev.kpui

import kotlin.coroutines.CoroutineContext
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield

/** Monospace stand-in for a real text system: every character is 0.6 em wide, lines are 1.2 em tall. */
internal class FakeTextSystem : TextSystem {
    /** How many layouts were asked for; the window's cache answers repeated questions itself. */
    var layouts = 0

    override fun layout(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean): TextLayout {
        layouts++
        val advance = style.fontSize * 0.6f
        val lineHeight = style.fontSize * (style.lineHeight ?: 1.2f)
        val perLine = if (maxWidth.isFinite()) maxOf(1, (maxWidth / advance).toInt()) else Int.MAX_VALUE
        val lines = if (text.length <= perLine) 1 else minOf(maxLines, (text.length + perLine - 1) / perLine)
        val widest = minOf(text.length, perLine) * advance
        return object : TextLayout {
            override val text = text
            override val width = widest
            override val height = lines * lineHeight
            override val minIntrinsicWidth = (text.split(' ').maxOfOrNull { it.length } ?: 0) * advance
            override val maxIntrinsicWidth = text.length * advance
            override val lineCount = lines
            // Like a real font: the glyphs stand four fifths of the font size below the top of a
            // line's box (half the leading above it), and like real layouts on a whole pixel.
            override val firstBaseline = kotlin.math.floor((lineHeight - style.fontSize) / 2f + style.fontSize * 0.8f + 0.5f)
            override fun caretX(offset: Int) = offset * advance
            override fun offsetAt(x: Float, y: Float) = ((x + advance / 2f) / advance).toInt().coerceIn(0, text.length)
        }
    }
}

internal class FakeHost : WindowHost {
    override val textSystem = FakeTextSystem()
    override var clipboardText: String? = null
    var frames = 0
    var lastCursor = Cursor.Default
    var imeActive = false
    var inputMethodResets = 0
    var backTaken = false

    /** The delays the window asked for a later frame with, oldest first. */
    val laterFrames = ArrayList<Long>()

    override fun requestFrame() { frames++ }
    override fun requestFrameAfter(delayMillis: Long) { laterFrames.add(delayMillis) }
    override fun setCursor(cursor: Cursor) { lastCursor = cursor }
    override fun setTextInputActive(active: Boolean) { imeActive = active }
    override fun resetInputMethod() { inputMethodResets++ }
    override fun setHandlesBack(handles: Boolean) { backTaken = handles }

    /** The touch feedback the window asked for, oldest first. */
    val haptics = ArrayList<Haptic>()
    override fun performHaptic(kind: Haptic) { haptics.add(kind) }
    var closes = 0
    override fun closeWindow() { closes++ }

    /** What the window last said to keep the system's gestures off, and how often it said so. */
    var gestureExclusions: List<Rect> = emptyList()
    var gestureExclusionReports = 0
    override fun setSystemGestureExclusion(areas: List<Rect>) {
        gestureExclusions = areas
        gestureExclusionReports++
    }

    /** What the window last said of the screen, and how often it said so. */
    var screenOn = false
    var screenOnReports = 0
    override fun setKeepScreenOn(on: Boolean) {
        screenOn = on
        screenOnReports++
    }

    /** What placePlatformViews said last, and how often it was called. */
    var platformViews: List<PlatformViewBox> = emptyList()
    var placements = 0
    val takenPresses = ArrayList<Any>()

    override fun placePlatformViews(boxes: List<PlatformViewBox>) {
        platformViews = boxes
        placements++
    }

    override fun takePlatformPress(key: Any) { takenPresses.add(key) }
}

private class TestView(private val content: TestView.() -> Element) : View() {
    var count by state(0)
    var text by state("")
    val log = ArrayList<String>()

    override fun render(): Element = content()
}

/** A view that counts how often it renders, to tell a cached frame from a rendered one. */
private class CountingView(private val content: CountingView.() -> Element) : View() {
    var value by state(0)
    var renders = 0

    override fun render(): Element {
        renders++
        return content()
    }
}

/** State without UI. [plain] changes without anyone being told. */
private class Model : Entity() {
    var value by state(0)
    val plain = ArrayList<Int>()
}

/** A UI thread for tests: runs what was dispatched to it only when asked to. */
private class QueueDispatcher : CoroutineDispatcher() {
    val queue = ArrayDeque<Runnable>()

    override fun dispatch(context: CoroutineContext, block: Runnable) { queue.addLast(block) }

    fun runAll() { while (queue.isNotEmpty()) queue.removeFirst().run() }
}

/** Sets its value a second after [start], as a model waiting for a reply would. */
private class Delayed : Entity() {
    var value by state(0)

    fun start() = launch { delay(1_000); value = 1 }
}

/** Counts up from a coroutine, as an entity that loads something would assign its result. */
private class Loader : Entity() {
    var value by state(0)

    fun start() = launch { value = 1; yield(); value = 2 }
}

/** A row of a list with a height of its own, which counts how often it renders. */
private class ListRow : View() {
    var label by state("")
    var height by state(10)
    var renders = 0

    override fun render(): Element {
        renders++
        return div { h(height.px); text(label) }
    }
}

/** A row a parent shows with `child(key, ...)`: [label] comes from the parent, [clicks] is its own. */
private class KeyedRow : View() {
    var label by state("")
    var clicks by state(0)
    var renders = 0
    var released = false

    override fun render(): Element {
        renders++
        return div { h(10.px); text(label); onClick { clicks++ } }
    }

    override fun release() {
        super.release()
        released = true
    }
}

/** Shows one [KeyedRow] per item, keyed by the item's first part, labelled with its second. */
private class KeyedList : View() {
    var items by state(listOf("a" to "Apple", "b" to "Banana", "c" to "Cherry"))
    var made = 0
    val rows = HashMap<String, KeyedRow>()

    override fun render(): Element = div {
        for ((key, label) in items) {
            child(key, { made++; KeyedRow() }) { it.label = label; rows[key] = it }
        }
    }
}

/**
 * Declares its rows as `object : View()` inside its block. [View] carries no `@KpuiDsl`, so the
 * block's div stays an implicit receiver in the rows' `render`, and their `div { }` adds to it.
 */
private class AnonymousRows(initial: List<Int>) : View() {
    var keys by state(initial)
    var root: Div? = null

    override fun render(): Element = div {
        root = this
        for (key in keys) {
            child(key, {
                object : View() {
                    override fun render(): Element = div { h(2.px); text("$key") }
                }
            })
        }
    }
}

/** The rows of [AnonymousRows], made by a function outside the block, where no div is around. */
private class FunctionRows(initial: List<Int>) : View() {
    var keys by state(initial)

    private fun row(key: Int): View = object : View() {
        override fun render(): Element = div { h(2.px); text("$key") }
    }

    override fun render(): Element = div { for (key in keys) child(key, { row(key) }) }
}

/** [count] keyed rows that all read [shared]: one model with many readers in a window. */
private class SharedReaders(count: Int) : View() {
    val shared = Model()
    var keys by state((0 until count).toList())
    val rows = HashMap<Int, SharedReaderRow>()

    override fun render(): Element = div {
        for (key in keys) child(key, { SharedReaderRow(key, shared) }) { rows[key] = it }
    }
}

private class SharedReaderRow(val key: Int, val shared: Model) : View() {
    var renders = 0

    override fun render(): Element {
        renders++
        return div { h(2.px); text("$key:${shared.value}") }
    }
}

/** Reads a plain field in `render`, the mistake the stale-read check is for. */
private class PlainFieldView : View() {
    var label = "before"

    override fun render(): Element = div { text(label) }
}

/** Passes a plain field on to a keyed child, the same mistake one level up. */
private class PlainParent : View() {
    var label = "before"

    override fun render(): Element = div { child("only", ::KeyedRow) { it.label = label } }
}

private object Save : Action
private object SaveAll : Action
private object Close : Action
private sealed interface EditorAction : Action
private data class GoToLine(val line: Int) : EditorAction

/** An inherited value for the tests, as a density would be. */
private val Density = Inherited("density") { 1f }

/** A row with a popover of its own, to see the popover come back when the row is reused. */
private class PopoverRow : View() {
    var renders = 0

    override fun render(): Element {
        renders++
        return div {
            h(20.px); w(40.px)
            popover(open = true, onClose = {}, takesFocus = false) { size(30.px); bg(rgb(0x00AA00)) }
        }
    }
}

/**
 * A box made from [Div] that paints in its own way, as elements of apps do: it notes where its
 * [paint] was asked to paint and which bounds its overlay was given.
 */
private class OwnPaintDiv : Div() {
    var origin: Point? = null
    var overlay: Rect? = null

    override fun paint(origin: Point, cx: Window) {
        this.origin = origin
        super.paint(origin, cx)
    }

    override fun paintOverlay(bounds: Rect, cx: Window) {
        overlay = bounds
    }
}

/** A box that counts how often it is laid out and painted: a visited element from one that was not. */
private class CountingDiv : Div() {
    var layouts = 0
    var paints = 0

    override fun buildLayout(cx: Window): LayoutNode {
        layouts++
        return super.buildLayout(cx)
    }

    override fun paint(origin: Point, cx: Window) {
        paints++
        super.paint(origin, cx)
    }
}

/**
 * [count] row views in a column, each a [CountingDiv] of 20 px, or 30 with `tall`, coloured
 * by its index and its own `value`. [shared] is read by the rows in [readers].
 */
private class ProbedList(count: Int, val readers: Set<Int> = emptySet()) : View() {
    val shared = Model()
    val probes = arrayOfNulls<CountingDiv>(count)
    val rows = List(count) { index ->
        CountingView {
            val probe = CountingDiv()
            probes[index] = probe
            probe.apply {
                h(if (value >= 10) 30.px else 20.px)
                bg(rgb(0x10000 * (value % 10) + 0x100 + index))
                if (index in readers) text("${shared.value}")
                hover { bg(rgb(0xFFFFFF)) }
                onClick { value++ }
            }
        }
    }

    override fun render(): Element = div { col(); for (row in rows) child(row) }

    fun reset() = probes.forEach { it!!.layouts = 0; it.paints = 0 }

    /** The rows whose elements were laid out or painted since [reset]. */
    fun visited(): List<Int> = probes.indices.filter { probes[it]!!.layouts > 0 || probes[it]!!.paints > 0 }
}

class WindowTest {
    private fun window(content: TestView.() -> Element): Triple<Window, TestView, FakeHost> {
        val host = FakeHost()
        val view = TestView(content)
        val window = Window(host, view)
        window.draw(200f, 200f)
        return Triple(window, view, host)
    }

    private fun Window.redraw() = draw(200f, 200f)

    private fun Scene.quads() = ops.filterIsInstance<DrawOp.Quad>()

    @Test
    fun textsAndATextInputInARowStandOnOneBaseline() {
        val (window, _, _) = window {
            div {
                row(); itemsBaseline()
                // Boxes around the texts, which a test can find; a box stands on its first child's baseline.
                div { id("label"); onClick {}; text("Name") { size(12.px) } }
                div { id("big"); onClick {}; text("Big") { size(24.px) } }
                textInput("", {}) { id("field"); textSize(16.px); p(6.px) }
            }
        }
        // The fake text system puts a line's baseline at 0.9 of its font size from its top, on
        // a whole pixel: 11 for 12 px, 22 for 24 px, 14 for 16 px.
        val line = window.boundsOf("big").y + 22f
        assertEquals(line, window.boundsOf("label").y + 11f)
        assertEquals(line, window.boundsOf("field").y + 6f + 14f)
        // The largest text sets the line: nothing is above the top of the row.
        assertEquals(0f, window.boundsOf("big").y)
    }

    @Test
    fun singleLineTextsTakeTheirExactWidthAndNeverWrap() {
        val (window, _, _) = window {
            div {
                // 7.8 px a character at 13 px. Rounded up, every text is 16 px wide and the third
                // starts at 32; single-line ones start at 15.6 and 31.2 (31 on the pixel grid).
                div {
                    row()
                    text("ab") { size(13.px); singleLine() }
                    text("cd") { size(13.px); singleLine() }
                    div { id("exact"); onClick {}; text("ef") { size(13.px); singleLine() } }
                }
                div {
                    row()
                    text("ab") { size(13.px) }
                    text("cd") { size(13.px) }
                    div { id("rounded"); onClick {}; text("ef") { size(13.px) } }
                }
                div { w(10.px); itemsStart(); div { id("narrow"); onClick {}; text("abcdef") { size(10.px); singleLine() } } }
            }
        }
        assertEquals(31f, window.boundsOf("exact").x)
        assertEquals(32f, window.boundsOf("rounded").x)
        // One line of 12 px however narrow its box, and as wide as its six characters.
        assertEquals(12f, window.boundsOf("narrow").height)
        assertEquals(36f, window.boundsOf("narrow").width)
    }

    @Test
    fun aTestFindsElementsByIdAndTextsByWhatTheySay() {
        val (window, view, _) = window {
            div {
                div { id("send"); w(60.px); h(20.px); onClick { count++ }; text("Send") }
                div { h(20.px); onClick { count += 10 }; text("Twice") }
                div { h(20.px); onClick { count += 10 }; text("Twice") }
                div {
                    id("list"); h(40.px); overflowYScroll()
                    for (i in 0 until 10) div { h(20.px); onClick { count += 100 * (i + 1) }; text("Row $i") }
                }
            }
        }
        assertEquals(Rect(0f, 0f, 60f, 20f), window.boundsOf("send"))
        window.click("send")
        window.clickText("Send")
        assertEquals(2, view.count)

        // Rows below the scroll container's edge are drawn, but not where anyone can see them.
        val rows = window.find { it.text?.startsWith("Row ") == true }
        assertEquals(listOf(true, true, false), rows.take(3).map { it.isVisible })
        window.clickText("Row 1")
        assertEquals(202, view.count)
        val hidden = assertFailsWith<NoSuchElementException> { window.clickText("Row 5") }
        assertTrue("\"Row 1\"" in hidden.message!!, hidden.message)
        val twice = assertFailsWith<IllegalStateException> { window.clickText("Twice") }
        assertTrue(twice.message!!.startsWith("2 matches for text \"Twice\""), twice.message)
        window.click(window.find { it.text == "Twice" }.last())
        assertEquals(212, view.count)

        // A key is one that `id(...)` gave; an index among siblings is not.
        assertFailsWith<NoSuchElementException> { window.boundsOf(1) }
        val missing = assertFailsWith<NoSuchElementException> { window.click("nothing") }
        assertTrue("\"send\"" in missing.message!! && "\"list\"" in missing.message!!, missing.message)
        assertTrue(window.shows("Row 0") && !window.shows("Row 5"))
        window.dispose()
    }

    @Test
    fun aLookupLooksInsideAnElement() {
        val (window, view, _) = window {
            div {
                row()
                for (side in listOf("left", "right")) div {
                    id(side); w(60.px); h(40.px); overflowYScroll()
                    for (i in 0 until 4) div { id("$side-$i"); h(20.px); onClick { log.add("$side $i") }; text("$i") }
                }
            }
        }
        assertFailsWith<IllegalStateException> { window.clickText("1") }
        window.clickText("1", within = "right")
        window.clickText("1", within = "left")
        assertEquals(listOf("right 1", "left 1"), view.log)
        // Elements are the ones inside, not the container; texts the ones that show in it.
        assertEquals(listOf("right-0", "right-1", "right-2", "right-3"), window.find(within = "right") { it.text == null }.map { it.key })
        assertEquals(listOf("0", "1"), window.find(within = "right") { it.text != null }.map { it.text })
        val none = assertFailsWith<NoSuchElementException> { window.clickText("3", within = "right") }
        assertTrue("in \"right\"" in none.message!! && "\"0\"" in none.message!!, none.message)
        assertFailsWith<NoSuchElementException> { window.find(within = "middle") }
        window.dispose()
    }

    @Test
    fun aLookupSaysWhyAnElementThatTakesInputIsNotSeen() {
        val (window, _, _) = window {
            div {
                div { id("flat"); h(0.px); onClick {} }
                div { id("list"); h(40.px); overflowYScroll(); for (i in 0 until 4) div { id("row-$i"); h(20.px); onClick {} } }
            }
        }
        val flat = assertFailsWith<NoSuchElementException> { window.click("flat") }.message!!
        assertTrue("is laid out" in flat && "takes no input" !in flat, flat)
        val away = assertFailsWith<NoSuchElementException> { window.click("row-3") }.message!!
        assertTrue("outside of the element" in away && "list" in away, away)
        window.dispose()
    }

    @Test
    fun popoversAreFoundAboveTheTree() {
        val (window, view, _) = window {
            div {
                div {
                    id("anchor"); size(20.px); onClick { count++ }
                    popover(open = true, onClose = {}, takesFocus = false) {
                        div { id("inside"); w(40.px); h(20.px); onClick { count += 10 }; text("Inside") }
                    }
                }
            }
        }
        // The popover's own box and what is in it are painted after the tree, so they come later.
        val keys = window.find { it.text == null }.map { it.key }
        assertTrue(keys.indexOf("anchor") < keys.indexOf("inside"), keys.toString())
        window.clickText("Inside")
        assertEquals(10, view.count)
        window.dispose()
    }

    @Test
    fun theVirtualClockRunsDelaysInTheOrderTheyAreDue() {
        val clock = VirtualClock()
        val seen = ArrayList<String>()
        val scope = CoroutineScope(clock)
        scope.launch { delay(500); seen.add("b at ${clock.nowMillis}") }
        scope.launch { delay(300); seen.add("a at ${clock.nowMillis}"); delay(500); seen.add("c at ${clock.nowMillis}") }
        val cancelled = scope.launch { delay(100); seen.add("never") }
        assertTrue(seen.isEmpty(), "nothing runs by itself")
        clock.runCurrent()
        cancelled.cancel()
        clock.advance(400)
        assertEquals(listOf("a at 300"), seen)
        clock.advance(1_000)
        assertEquals(listOf("a at 300", "b at 500", "c at 800"), seen)
        assertEquals(1_400L, clock.nowMillis)
        assertTrue(clock.isIdle)

        var timedOut = false
        scope.launch { timedOut = withTimeoutOrNull(1_000) { delay(5_000); false } == null }
        clock.advance(999)
        assertFalse(timedOut)
        clock.advance(1)
        assertTrue(timedOut)
        assertTrue(clock.isIdle)
        assertFailsWith<IllegalArgumentException> { clock.advance(-1) }
    }

    @Test
    fun aWaitWithoutAnEndDoesNotEndOnTheVirtualClock() {
        val clock = VirtualClock()
        val scope = CoroutineScope(clock)
        clock.advance(10)
        // Long.MAX_VALUE from a clock that has moved is past what a Long holds: not "due long ago".
        var finished: Boolean? = false
        scope.launch { finished = withTimeoutOrNull(Long.MAX_VALUE) { delay(100); true } }
        clock.advance(1_000)
        assertEquals(true, finished, "the timeout did not fire")
    }

    @Test
    fun aModelThatWaitsIsTestedThroughTheWindowWithTheVirtualClock() {
        val clock = VirtualClock()
        Kpui.uiDispatcher = clock
        try {
            val model = Delayed()
            val (window, _, host) = window { div { text("Value ${model.value}") } }
            model.start()
            clock.runCurrent()
            val frames = host.frames
            clock.advance(999)
            assertEquals(0, model.value)
            clock.advance(1)
            assertEquals(1, model.value)
            assertTrue(host.frames > frames)
            window.redraw()
            assertTrue(window.shows("Value 1"))
            window.dispose()
        } finally {
            Kpui.hostDispatcher = null
        }
    }

    @Test
    fun aKeyBoundToToggleInspectorShowsAndHidesTheOverlay() {
        val (window, _, _) = window { div { id("root"); size(100.px); onClick { } } }
        window.keymap.bind("ctrl-shift-i", ToggleInspector)
        val plain = window.redraw().size
        assertFalse(window.inspecting)
        assertTrue(window.keyDown("i", Modifiers(control = true, shift = true)))
        assertTrue(window.inspecting)
        assertTrue("Inspector" in window.redraw().texts())
        window.keyDown("i", Modifiers(control = true, shift = true))
        assertFalse(window.inspecting)
        val scene = window.redraw()
        assertEquals(plain, scene.size)
        assertFalse("Inspector" in scene.texts())
        window.dispose()
    }

    @Test
    fun theInspectorOutlinesTheBoxUnderThePointerAndKeepsOutOfTheWay() {
        val (window, view, _) = window {
            div {
                size(200.px)
                div { id("box"); w(50.px); h(20.px); onClick { count++ } }
                // Where the panel goes while the pointer is elsewhere: it must not take the click.
                div { id("corner"); size(200.px); onClick { count += 10 } }
            }
        }
        window.inspecting = true
        window.mouseMove(10f, 10f)
        val texts = window.redraw().texts()
        assertTrue(texts.any { it == "div #box · 50 × 20" }, texts.toString())
        assertTrue(texts.any { it.startsWith("id ") && it.endsWith("/box") }, texts.toString())
        window.click(190f, 190f)
        assertEquals(10, view.count)
        window.dispose()
    }

    @Test
    fun theInspectorSaysWhichViewsRenderedOrWereLaidOutAndWhy() {
        val model = Model()
        val reader = CountingView { div { h(10.px); text("${model.value}") } }
        val hovered = CountingView { div { id("hover"); size(20.px); hover { bg(rgb(0xFF0000)) } } }
        val root = CountingView { div { child(reader); child(hovered) } }
        val (window, _) = open(root)
        window.inspecting = true
        window.redraw()
        model.value = 1
        var texts = window.redraw().texts()
        assertTrue("1 rendered, 1 laid out, 1 reused" in texts, texts.toString())
        assertTrue("CountingView: it read Model, which changed" in texts, texts.toString())
        // The root is laid out again for the view inside it, which rendered.
        assertTrue("CountingView: a view inside it changed" in texts, texts.toString())

        // Hover changes no state: the view is laid out again, not rendered.
        window.mouseMove(5f, 15f)
        texts = window.redraw().texts()
        assertTrue("CountingView: hover, focus, scrolling or time changed in it" in texts, texts.toString())
        assertEquals(2, reader.renders)
        window.inspecting = false
        window.dispose()
    }

    @Test
    fun launchRunsOnTheDispatcherTheHostProvides() {
        val ui = QueueDispatcher()
        Kpui.uiDispatcher = ui
        try {
            val counter = Loader()
            val (window, _, host) = window { div { text("${counter.value}") } }
            counter.start()
            // Nothing runs on the caller's thread: the coroutine waits for the UI thread.
            assertEquals(0, counter.value)
            val before = host.frames
            ui.runAll()
            assertEquals(2, counter.value)
            assertTrue(host.frames > before)
            window.dispose()

            counter.start()
            counter.release()
            ui.runAll()
            assertEquals(2, counter.value, "a released entity's coroutines are cancelled")
        } finally {
            Kpui.hostDispatcher = null
        }
    }

    @Test
    fun clickRunsTheHandlerAndStateChangeRequestsAFrame() {
        val (window, view, host) = window {
            div {
                div { size(50.px); onClick { count++ } }
            }
        }
        val before = host.frames
        window.click(10f, 10f)
        assertEquals(1, view.count)
        assertTrue(host.frames > before)
        window.click(100f, 100f)
        assertEquals(1, view.count)
    }

    @Test
    fun innermostHandlerConsumesTheClickUnlessItPropagates() {
        val (window, view, _) = window {
            div {
                size(100.px)
                onClick { log.add("outer") }
                div { size(40.px); onClick { log.add("inner") } }
                div { size(40.px); onClick { log.add("passes"); it.propagate() } }
            }
        }
        window.click(10f, 10f)
        assertEquals(listOf("inner"), view.log)
        view.log.clear()
        window.click(10f, 50f)
        assertEquals(listOf("passes", "outer"), view.log)
    }

    @Test
    fun releasingOutsideTheElementIsNotAClick() {
        val (window, view, _) = window {
            div { div { size(50.px); onClick { count++ } } }
        }
        window.mouseDown(10f, 10f)
        window.mouseUp(150f, 150f)
        assertEquals(0, view.count)
    }

    @Test
    fun hoverAndActiveStylesApply() {
        val red = rgb(0xFF0000)
        val green = rgb(0x00FF00)
        val blue = rgb(0x0000FF)
        val (window, _, _) = window {
            div {
                div { size(50.px); bg(red); hover { bg(green) }; active { bg(blue) } }
            }
        }
        assertEquals(red, window.redraw().quads().single().fill)
        window.mouseMove(10f, 10f)
        assertEquals(green, window.redraw().quads().single().fill)
        window.mouseDown(10f, 10f)
        assertEquals(blue, window.redraw().quads().single().fill)
        window.mouseUp(10f, 10f)
        window.mouseMove(150f, 150f)
        assertEquals(red, window.redraw().quads().single().fill)
    }

    @Test
    fun disabledElementsIgnoreInputAndUseTheirDisabledStyle() {
        val (window, view, _) = window {
            div {
                div {
                    size(50.px); opacity(1f)
                    enabled(false)
                    whenDisabled { bg(rgb(0x808080)) }
                    onClick { count++ }
                }
            }
        }
        window.click(10f, 10f)
        assertEquals(0, view.count)
        assertEquals(rgb(0x808080), window.redraw().quads().single().fill)
    }

    @Test
    fun tabMovesFocusAndEnterActivates() {
        val (window, view, _) = window {
            div {
                div { size(20.px); focusable(); onClick { log.add("first") } }
                div { size(20.px); focusable(); onClick { log.add("second") } }
            }
        }
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Enter)
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Space)
        window.keyDown(Keys.Tab, Modifiers(shift = true))
        window.keyDown(Keys.Enter)
        assertEquals(listOf("first", "second", "first"), view.log)
    }

    @Test
    fun aSpaceTypedIntoWhatTakesClicksTooIsText() {
        val (window, view, _) = window {
            div { size(20.px); onTextInput { log.add("typed '$it'") }; onClick { log.add("click") } }
        }
        window.click(10f, 10f)
        // A host whose text comes on its own, as a browser's, keeps the text of a key that was used.
        assertFalse(window.keyDown(Keys.Space))
        window.textInput(" ")
        assertTrue(window.keyDown(Keys.Enter))
        assertEquals(listOf("click", "typed ' '", "click"), view.log)
    }

    @Test
    fun tabGoesOnFromAFocusedElementThatIsNoTabStop() {
        val (window, view, _) = window {
            div {
                col()
                div { size(20.px); focusable(); onClick { log.add("first") } }
                readOnlyText("read me") { w(100.px) }
                div { size(20.px); focusable(); onClick { log.add("second") } }
            }
        }
        // A click focuses the text that only shows, to select in it; Tab passes it by, and goes
        // on to what comes after it, not back to the window's first element.
        window.click(10f, 25f)
        window.redraw()
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Enter)
        assertEquals(listOf("second"), view.log)
        window.click(10f, 25f)
        window.redraw()
        window.keyDown(Keys.Tab, Modifiers(shift = true))
        window.keyDown(Keys.Enter)
        assertEquals(listOf("second", "first"), view.log)
    }

    @Test
    fun shortcutsOnTheRootWorkWithoutFocus() {
        val (window, view, _) = window {
            div {
                sizeFull()
                onKey("ctrl-s") { log.add("save") }
                onKey("escape") { log.add("escape") }
            }
        }
        assertTrue(window.keyDown("s", Modifiers(control = true)))
        assertTrue(window.keyDown(Keys.Escape))
        assertFalse(window.keyDown("s"))
        assertEquals(listOf("save", "escape"), view.log)
    }

    /**
     * A workspace (the root, context "Workspace") with an editor (context "Editor", focusable,
     * at y 0 to 50) and another focusable element below it (y 50 to 100).
     */
    private fun workspace(editorHandles: Div.(MutableList<String>) -> Unit = {}): Triple<Window, TestView, FakeHost> =
        window {
            div {
                sizeFull()
                keyContext("Workspace")
                onAction<Save> { log.add("workspace save") }
                onKeyDown { log.add("key ${it.key}") }
                div {
                    h(50.px); keyContext("Editor"); focusable()
                    onAction<Save> { log.add("editor save") }
                    onAction<GoToLine> { log.add("line ${it.line}") }
                    editorHandles(log)
                }
                div { h(50.px); focusable() }
            }
        }

    @Test
    fun aBindingInTheFocusedContextWinsOverOneWithoutContext() {
        val (window, view, _) = workspace()
        window.keymap
            .bind("ctrl-s", Save)
            .bind("ctrl-g", GoToLine(1))
            .context("Editor") { bind("ctrl-g", GoToLine(42)) }
        val ctrl = Modifiers(control = true)

        // Without focus the keys go to the root, outside the editor. Nobody there handles
        // GoToLine, so the root's own key handler gets the key.
        assertTrue(window.keyDown("s", ctrl))
        assertTrue(window.keyDown("g", ctrl))
        assertEquals(listOf("workspace save", "key g"), view.log)
        view.log.clear()

        window.click(10f, 10f)
        assertTrue(window.keyDown("g", ctrl))
        assertTrue(window.keyDown("s", ctrl))
        assertEquals(listOf("line 42", "editor save"), view.log)
        view.log.clear()

        // Outside the editor its binding does not apply, and nobody there handles GoToLine.
        window.click(10f, 60f)
        window.keyDown("g", ctrl)
        assertEquals(listOf("key g"), view.log)
    }

    @Test
    fun laterKeymapsOverrideEarlierOnesAndUnbindHandsTheKeyOn() {
        val (window, view, _) = workspace { log -> onAction<SaveAll> { log.add("save all") } }
        val ctrl = Modifiers(control = true)
        window.click(10f, 10f)
        try {
            Kpui.keymap.bind("ctrl-s", Save)
            window.keyDown("s", ctrl)
            // The window's keymap counts as later than the process-wide one.
            window.keymap.add(Keymap { bind("ctrl-s", SaveAll) })
            window.keyDown("s", ctrl)
            window.keymap.add(Keymap { unbind("ctrl-s") })
            window.keyDown("s", ctrl)
        } finally {
            Kpui.keymap.clear()
        }
        assertEquals(listOf("editor save", "save all", "key s"), view.log)
    }

    @Test
    fun anActionNobodyTakesLeavesTheKeyToTheNextBinding() {
        val (window, view, _) = workspace { log ->
            onAction<EditorAction> { log.add("editor action, passed on"); propagate() }
        }
        window.keymap.bind("ctrl-s", Save).context("Editor") { bind("ctrl-s", Close) }
        window.click(10f, 10f)
        // Close has no handler on the focus path, so the binding without context gets the key.
        assertTrue(window.keyDown("s", Modifiers(control = true)))
        assertEquals(listOf("editor save"), view.log)
        view.log.clear()

        // The first handler of a subtype that matches runs first; it passes the action on.
        assertTrue(window.dispatch(GoToLine(7)))
        assertEquals(listOf("line 7"), view.log)
        view.log.clear()
        assertFalse(window.dispatch(Close))
    }

    /** The handler hears both, and a binding still goes by the key's name. */
    @Test
    fun aKeyTellsWhatItTypesBesideItsName() {
        val (window, view, _) = workspace { log -> onKeyDown { log.add("${it.key} ${it.text}") } }
        window.keymap.context("Editor") { bind("shift-9", GoToLine(9)) }
        window.click(10f, 10f)
        val shift = Modifiers(shift = true)
        window.keyDown("8", shift, text = "*")
        window.keyDown(Keys.Left)
        window.keyDown("9", shift, text = ")")
        assertEquals(listOf("8 *", "left null", "line 9"), view.log)
    }

    @Test
    fun anElementKeepsItsOwnKeysBeforeTheBindingsAroundIt() {
        val (window, view, _) = workspace { log ->
            onKeyDown { if (it.key == "a") log.add("editor a") else it.propagate() }
            onKey("ctrl-g") { log.add("editor shortcut") }
        }
        window.keymap.context("Editor") { bind("a", Close); bind("ctrl-g", GoToLine(3)) }
        window.keymap.bind("b", GoToLine(9))
        window.click(10f, 10f)
        window.keyDown("a")
        window.keyDown("g", Modifiers(control = true))
        // A binding without context belongs to the outermost element and comes before its handler.
        window.keyDown("b")
        assertEquals(listOf("editor a", "editor shortcut", "line 9"), view.log)
    }

    @Test
    fun keysTheFocusedElementUsesGoToNoBinding() {
        val (window, view, _) = window {
            div {
                sizeFull()
                onAction<Close> { log.add("close") }
                textInput(text, { text = it }) { w(100.px); h(20.px) }
                div { h(20.px); focusable(); onClick { log.add("click") } }
                div { h(20.px); focusable() }
            }
        }
        window.keymap.bind("space", Close).bind("x", Close).bind("ctrl-k", Close)
        window.click(10f, 10f)
        for (key in listOf("x", Keys.Space)) {
            assertFalse(window.keyDown(key))
            window.textInput(if (key == Keys.Space) " " else key)
        }
        // With Ctrl the key types nothing, and the field leaves it to the binding.
        window.keyDown("k", Modifiers(control = true))
        assertEquals("x ", view.text)
        assertEquals(listOf("close"), view.log)
        view.log.clear()

        // The first click is the mouse's, the second Space's.
        window.click(10f, 30f)
        window.keyDown(Keys.Space)
        window.keyDown("x")
        window.click(10f, 50f)
        window.keyDown(Keys.Space)
        assertEquals(listOf("click", "click", "close", "close"), view.log)
    }

    @Test
    fun aKeySequenceWaitsForItsNextKey() {
        val (window, view, _) = workspace { log ->
            onAction<SaveAll> { log.add("save all") }
            onAction<Close> { log.add("close") }
        }
        window.keymap.bind("ctrl-k ctrl-s", SaveAll).bind("ctrl-k", Close).bind("ctrl-s", Save)
        val ctrl = Modifiers(control = true)
        window.click(10f, 10f)
        window.testNanos = 0L

        assertTrue(window.keyDown("k", ctrl))
        assertEquals(emptyList(), view.log)
        assertTrue(window.keyDown("s", ctrl))
        assertEquals(listOf("save all"), view.log)
        view.log.clear()

        // Nothing follows in time: the frame the window asked for ends it as the shorter binding.
        window.keyDown("k", ctrl)
        window.testNanos = 2_000_000_000L
        window.redraw()
        assertEquals(listOf("close"), view.log)
        view.log.clear()

        // A key that continues no binding ends the sequence; both keys count on their own.
        window.keyDown("k", ctrl)
        window.keyDown("x")
        assertEquals(listOf("close", "key x"), view.log)
        view.log.clear()

        // The next key after the time is up is not part of the sequence.
        window.keyDown("k", ctrl)
        window.testNanos = 4_000_000_000L
        window.keyDown("s", ctrl)
        assertEquals(listOf("close", "editor save"), view.log)
        view.log.clear()

        // Moving focus drops a sequence in progress.
        window.keyDown("k", ctrl)
        window.click(10f, 60f)
        window.click(10f, 10f)
        window.keyDown("s", ctrl)
        assertEquals(listOf("editor save"), view.log)
    }

    @Test
    fun dispatchAndAvailableActionsFollowTheFocusPath() {
        val (window, view, _) = workspace()
        window.keymap.bind("ctrl-g", GoToLine(1)).context("Editor") { bind("ctrl-l", GoToLine(1)) }

        assertTrue(window.dispatch(Save))
        assertEquals(listOf("workspace save"), view.log)
        assertEquals(listOf(Save::class), window.availableActions())
        assertFalse(window.isActionAvailable(GoToLine(1)))
        assertEquals(listOf("ctrl-g"), window.keyBindingsFor(GoToLine(1)).map { it.toString() })

        window.click(10f, 10f)
        assertEquals(listOf(Save::class, GoToLine::class), window.availableActions())
        assertTrue(window.isActionAvailable(GoToLine(5)))
        assertEquals(listOf("ctrl-l", "ctrl-g"), window.keyBindingsFor(GoToLine(1)).map { it.toString() })
        assertTrue(window.dispatch(GoToLine(5)))
        assertEquals(listOf("workspace save", "line 5"), view.log)

        // Keys that send something else, or nothing, are not offered for the action.
        window.keymap.unbind("ctrl-g").context("Editor") { bind("ctrl-l", Close) }
        assertEquals(emptyList(), window.keyBindingsFor(GoToLine(1)))
    }

    @Test
    fun keystrokesAndSequencesParseAndPrintTheWayKeymapsWriteThem() {
        assertEquals("ctrl--", Keystroke.parse("Ctrl--").toString())
        assertEquals("-", Keystroke.parse("-").toString())
        assertEquals("ctrl-shift-p", Keystroke.parse("shift-ctrl-p").toString())
        assertTrue(Keystroke.parse("ctrl--").matches(KeyEvent("-", Modifiers(control = true))))
        assertEquals("ctrl-k ctrl-s", KeySequence.parse("  ctrl-k   ctrl-s ").toString())
        assertEquals("GoToLine", GoToLine(3).name)
        assertEquals(listOf("ctrl-g"), Keymap { bind("ctrl-g", GoToLine(3)) }.bindingsFor(GoToLine(3)).map { it.keys.toString() })
        assertTrue(Keymap { bind("ctrl-g", GoToLine(3)) }.bindingsFor(GoToLine(4)).isEmpty())
        assertTrue(runCatching { Keymap().bind("ctrl-g", Save, context = "Two words") }.isFailure)
        assertTrue(runCatching { Keystroke.parse("hyper-x") }.isFailure)
    }

    @Test
    fun keysAndActionsHaveLabelsForMenus() {
        assertEquals("Ctrl+Shift+P", Keystroke.parse("primary-shift-p").label())
        assertEquals("⇧⌘P", Keystroke.parse("primary-shift-p").label(mac = true))
        assertEquals("Ctrl+K Ctrl+S", KeySequence.parse("ctrl-k ctrl-s").label())
        assertEquals("Alt+↑", Keystroke.parse("alt-up").label())
        assertEquals("Esc", Keystroke.parse("escape").label())
        assertEquals("F2", Keystroke.parse("f2").label())
        assertEquals("Go to line", GoToLine(1).label)
        assertEquals("Save all", SaveAll.label)
        assertEquals("Open URL in tab", labelOf("OpenURLInTab"))
        assertEquals("Export to PDF", labelOf("ExportToPDF"))
    }

    @Test
    fun actionsFromAPopoverGoToWhatWasFocusedBeforeItOpened() {
        val (window, view, _) = window {
            div {
                sizeFull()
                onAction<Save> { log.add("root save") }
                div {
                    // A menu bar's title: a press there leaves focus in the editor.
                    id("title"); h(20.px); keepFocus()
                    onClick { count = 1 - count }
                    popover(count == 1, onClose = { count = 0 }) {
                        div { id("entry"); w(80.px); h(20.px); focusable() }
                    }
                }
                div {
                    id("editor"); h(50.px); focusable()
                    onAction<Save> { log.add("editor save") }
                }
            }
        }
        window.click("editor")
        val editor = window.focused
        window.click("title")
        window.redraw()
        // The popover took focus; what it sends goes behind it.
        assertEquals("entry", window.focused?.key)
        assertEquals(editor, window.focusBehindPopovers)
        assertTrue(window.isActionAvailable(Save, window.focusBehindPopovers))
        assertTrue(window.dispatch(Save, window.focusBehindPopovers))
        assertEquals(listOf("editor save"), view.log)
        // Sent from the root it misses the editor.
        window.dispatch(Save, null)
        assertEquals(listOf("editor save", "root save"), view.log)

        // A press on the title closes the popover and lets focus return to the editor.
        window.click("title")
        assertEquals(0, view.count)
        window.redraw()
        assertEquals(editor, window.focused)
        assertEquals(editor, window.focusBehindPopovers)
    }

    // -----------------------------------------------------------------------------------------
    // Popovers
    // -----------------------------------------------------------------------------------------

    @Test
    fun tabInAMenuDoesNotScrollTheListItsAnchorIsIn() {
        // The menu is painted above the window, not inside the list: an entry below the list's
        // visible part is in view, and scrolling the list for it moved the menu's anchor out
        // of view, which closed the menu and lost focus.
        val (window, _, _) = window {
            div {
                sizeFull()
                div {
                    id("list"); h(60.px); overflowYScroll()
                    div {
                        id("anchor"); h(20.px); onClick {}
                        popover(open = true, onClose = {}) {
                            for (i in 0 until 3) div { id("entry$i"); w(80.px); h(30.px); focusable() }
                        }
                    }
                    div { h(200.px) }
                }
            }
        }
        window.redraw()
        assertEquals("entry0", window.focused?.key)
        val top = window.boundsOf("anchor").y
        repeat(2) {
            window.keyDown(Keys.Tab)
            window.redraw()
        }
        assertEquals("entry2", window.focused?.key)
        assertEquals(top, window.boundsOf("anchor").y, "the list stays where it was")
    }

    @Test
    fun aPopoverIsPaintedAboveEverythingAndTakesInputFirstWithoutTakingRoom() {
        val (window, view, _) = window {
            div {
                sizeFull()
                div {
                    h(20.px); w(50.px)
                    popover(open = true, onClose = {}, takesFocus = false) {
                        w(60.px); h(40.px); bg(rgb(0xFF0000)); onClick { log.add("menu") }
                    }
                }
                div { h(100.px); bg(rgb(0x0000FF)); onClick { log.add("below") } }
            }
        }
        val scene = window.redraw()
        val ops = scene.ops
        val menu = ops.indexOfFirst { it is DrawOp.Quad && it.fill == rgb(0xFF0000) }
        val below = ops.indexOfFirst { it is DrawOp.Quad && it.fill == rgb(0x0000FF) }
        assertTrue(menu > below, "the popover is drawn after what it covers")
        // Below its anchor, with the gap, kept 8 px from the window's edge, and taking no room
        // from the elements after it.
        assertEquals(Rect(8f, 24f, 60f, 40f), scene.quad(rgb(0xFF0000)).bounds)
        assertEquals(20f, scene.quad(rgb(0x0000FF)).bounds.y)
        window.click(10f, 30f)
        window.click(100f, 30f)
        assertEquals(listOf("menu", "below"), view.log)
    }

    @Test
    fun anItemThatChangesInAnOpenPopoverIsLaidOutAgain() {
        val (window, _, _) = window {
            div {
                sizeFull()
                div {
                    h(20.px); w(50.px)
                    popover(open = true, onClose = {}, takesFocus = false) {
                        col()
                        div { h(20.px); w(60.px); bg(rgb(0x110000)); hover { bg(rgb(0x220000)) } }
                        div { h(20.px); w(60.px); bg(rgb(0x001100)); hover { bg(rgb(0x002200)) } }
                    }
                }
            }
        }
        window.redraw()
        window.mouseMove(20f, 50f)
        val scene = window.redraw()
        assertEquals(24f, scene.quad(rgb(0x110000)).bounds.y)
        assertEquals(44f, scene.quad(rgb(0x002200)).bounds.y, "the hovered second item stays below the first")
    }

    @Test
    fun aPopoverIsNotCutOffByTheContainersAroundItsAnchor() {
        val (window, view, _) = window {
            div {
                sizeFull()
                div {
                    h(30.px); w(40.px); overflowHidden()
                    div {
                        h(20.px)
                        popover(open = true, onClose = {}, takesFocus = false) {
                            size(80.px); bg(rgb(0xFF0000)); onClick { log.add("menu") }
                        }
                    }
                }
            }
        }
        val scene = window.redraw()
        val ops = scene.ops
        val menu = ops.indexOfFirst { it is DrawOp.Quad && it.fill == rgb(0xFF0000) }
        val clipsOpen = ops.subList(0, menu).count { it is DrawOp.PushClip } - ops.subList(0, menu).count { it == DrawOp.PopClip }
        assertEquals(0, clipsOpen, "no clip of the tree is in effect for the popover")
        window.click(70f, 90f)
        assertEquals(listOf("menu"), view.log)
    }

    @Test
    fun aPopoverOpensWithFocusOnTheElementThatAsksForIt() {
        val (window, view, _) = window {
            div {
                sizeFull()
                div {
                    h(20.px); w(50.px); focusable()
                    onClick { count = 1 }
                    popover(open = count == 1, onClose = { count = 0 }) {
                        for (name in listOf("first", "chosen", "last")) {
                            div {
                                h(20.px); w(50.px); focusable()
                                if (name == "chosen") autoFocus()
                                onFocusChange { if (it) log.add(name) }
                            }
                        }
                    }
                }
            }
        }
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Enter)
        window.redraw()
        assertTrue(window.hasOpenPopover)
        assertEquals(listOf("chosen"), view.log, "not the first one")
    }

    @Test
    fun aBarOverTheContentComesFirstForTheKeyboard() {
        val (window, view, _) = window {
            fun Div.stop(name: String) = div {
                h(20.px); w(50.px); focusable()
                onFocusChange { if (it) log.add(name) }
            }
            div {
                sizeFull()
                stop("before")
                div {
                    relative()
                    div { stop("field"); stop("row") }
                    div { absolute(); focusBeforeSiblings(); stop("back"); stop("more") }
                }
                stop("after")
            }
        }
        repeat(6) { window.keyDown(Keys.Tab); window.redraw() }
        assertEquals(listOf("before", "back", "more", "field", "row", "after"), view.log)
        view.log.clear()
        repeat(2) { window.keyDown(Keys.Tab, Modifiers(shift = true)); window.redraw() }
        assertEquals(listOf("row", "field"), view.log)
    }

    @Test
    fun aPopoverWithABarOverItsContentFocusesTheBar() {
        val (window, view, _) = window {
            div {
                sizeFull()
                div {
                    h(20.px); w(50.px); focusable()
                    onClick { count = 1 }
                    popover(open = count == 1, onClose = { count = 0 }) {
                        for (name in listOf("field", "back")) div {
                            if (name == "back") focusBeforeSiblings()
                            div {
                                h(20.px); w(50.px); focusable()
                                onFocusChange { if (it) log.add(name) }
                            }
                        }
                    }
                }
            }
        }
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Enter)
        window.redraw()
        assertEquals(listOf("back"), view.log)
    }

    @Test
    fun escapeAndAPressOutsideCloseAPopoverAndFocusReturnsToWhereItWas() {
        val (window, view, _) = window {
            div {
                sizeFull()
                div {
                    h(20.px); w(50.px); focusable()
                    onFocusChange { if (it) log.add("button") }
                    onClick { count = if (count == 0) 1 else 0 }
                    popover(open = count == 1, onClose = { count = 0 }) {
                        div { h(20.px); w(50.px); focusable(); onFocusChange { if (it) log.add("item") } }
                    }
                }
            }
        }
        // By keyboard: Enter opens it, focus goes in, Escape closes it, focus comes back.
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Enter)
        window.redraw()
        assertTrue(window.hasOpenPopover)
        assertTrue(window.keyDown(Keys.Escape))
        assertEquals(0, view.count)
        window.redraw()
        assertFalse(window.hasOpenPopover)
        assertEquals(listOf("button", "item", "button"), view.log)
        view.log.clear()

        // A press on the anchor is the anchor's: the button closes the popover itself.
        window.click(10f, 10f)
        window.redraw()
        assertEquals(1, view.count)
        window.click(10f, 10f)
        assertEquals(0, view.count)
        window.redraw()

        // A press outside closes it, and focus stays where the press put it (nowhere).
        window.click(10f, 10f)
        window.redraw()
        view.log.clear()
        window.click(150f, 150f)
        assertEquals(0, view.count)
        window.redraw()
        assertFalse(window.hasOpenPopover)
        assertEquals(emptyList(), view.log)
        assertFalse(window.keyDown(Keys.Escape), "Escape with nothing open is nobody's")
    }

    @Test
    fun aModalPopoverKeepsTabInsideAndItsScrimTakesPresses() {
        val (window, view, _) = window {
            div {
                sizeFull()
                div { h(20.px); focusable(); onClick { log.add("behind") } }
                popover(open = count == 0, onClose = { count = 1 }, placement = Placement.Center, modal = true) {
                    div { size(20.px); id("first"); focusable(); onFocusChange { if (it) log.add("first") } }
                    div { size(20.px); id("second"); focusable(); onFocusChange { if (it) log.add("second") } }
                }
            }
        }
        window.redraw()
        window.keyDown(Keys.Tab)
        window.keyDown(Keys.Tab)
        assertEquals(listOf("first", "second", "first"), view.log)
        view.log.clear()
        // The scrim covers the element behind and closes the popover.
        window.click(10f, 10f)
        assertEquals(1, view.count)
        assertEquals(emptyList(), view.log)
    }

    @Test
    fun backClosesTheTopmostPopoverBeforeAnyPage() {
        val (window, view, host) = window {
            div {
                sizeFull()
                onBack { log.add("page back") }
                popover(open = count == 0, onClose = { count = 1 }, placement = Placement.Bottom, modal = true) {
                    h(40.px)
                }
            }
        }
        window.redraw()
        assertTrue(window.back())
        assertEquals(1, view.count)
        window.redraw()
        assertTrue(window.back())
        assertEquals(listOf("page back"), view.log)
        assertTrue(host.backTaken)
    }

    @Test
    fun aPressThatTheSystemCancelsTellsTheElementsThatHadIt() {
        val (window, view) = window {
            div {
                sizeFull()
                onMouseDown { log.add("outer down") }
                onMouseUp { log.add("outer up") }
                onPressCancel { log.add("outer cancel") }
                div {
                    h(40.px)
                    onMouseDown { event -> log.add("inner down"); event.propagate() }
                    onPressCancel { log.add("inner cancel") }
                    onClick { log.add("click") }
                }
            }
        }
        window.redraw()
        window.touchDown(0, 10f, 10f, 0L)
        window.touchMove(0, 10f, 40f, 50L)
        window.touchCancel()
        // Innermost first, and neither a release nor a click.
        assertEquals(listOf("inner down", "outer down", "inner cancel", "outer cancel"), view.log)

        // A press that ends with a lift is no cancel.
        view.log.clear()
        window.touchDown(0, 10f, 10f, 1000L)
        window.touchUp(0, 10f, 10f, 1050L)
        assertEquals(listOf("inner down", "outer down", "outer up", "click"), view.log)
    }

    @Test
    fun aFingerOnTheScrimClosesTheSheetWhenItLiftsAndNotWhenThePlatformTakesItBack() {
        val (window, view) = window {
            div {
                sizeFull()
                onBack { log.add("page back") }
                popover(open = count == 0, onClose = { count++ }, placement = Placement.Bottom, modal = true) {
                    h(40.px)
                }
            }
        }
        window.redraw()
        // Android's back gesture: the window gets the finger landing at its edge, then the system
        // takes it back and sends back. Only the sheet closes, not the page behind it as well.
        window.touchDown(0, 1f, 10f, 0L)
        window.touchMove(0, 30f, 10f, 50L)
        window.touchCancel()
        assertEquals(0, view.count)
        assertTrue(window.back())
        assertEquals(1, view.count)
        assertEquals(emptyList(), view.log)

        // A tap on the scrim closes the sheet as the finger lifts.
        view.count = 0
        window.redraw()
        window.touchDown(0, 10f, 10f, 1000L)
        assertEquals(0, view.count)
        window.touchUp(0, 10f, 10f, 1050L)
        assertEquals(1, view.count)
    }

    @Test
    fun aSheetFollowsADragDownClosesPastAQuarterAndElseGlidesBack() {
        val (window, view, _) = window {
            div {
                sizeFull()
                popover(open = count == 0, onClose = { count = 1 }, placement = Placement.Bottom, modal = true) {
                    h(80.px)
                    div { id("action"); h(40.px); onClick { log.add("action") } }
                }
            }
        }
        var now = 1_000_000_000L
        fun frame() = window.draw(200f, 200f, timeNanos = now)
        frame()
        val top = window.boundsOf("box").y
        assertEquals(120f, top)
        // A drag that starts on a button: the sheet follows the finger, past the slop.
        val start = window.boundsOf("action").center
        window.mouseDown(start.x, start.y)
        window.mouseMove(start.x, start.y + 4f)
        frame()
        assertEquals(top, window.boundsOf("box").y, "within the slop it stays")
        window.mouseMove(start.x, start.y + 18f)
        frame()
        assertEquals(top + 10f, window.boundsOf("box").y)
        // Let go short of a quarter of its height: no click, and it glides back.
        window.mouseUp(start.x, start.y + 18f)
        assertEquals(emptyList<String>(), view.log, "the button under the finger was not tapped")
        assertEquals(0, view.count)
        frame()
        now += 100_000_000L
        frame()
        val halfWay = window.boundsOf("box").y
        assertTrue(halfWay > top && halfWay < top + 10f, "on its way back: $halfWay")
        now += 200_000_000L
        frame()
        assertEquals(top, window.boundsOf("box").y)
        // Pulled down past a quarter, it closes.
        window.mouseDown(100f, 130f)
        window.mouseMove(100f, 150f)
        window.mouseMove(100f, 160f)
        frame()
        window.mouseUp(100f, 160f)
        assertEquals(1, view.count)
        // A tap on the button still is one.
        view.count = 0
        frame()
        window.click("action")
        assertEquals(listOf("action"), view.log)
    }

    @Test
    fun aDrawerSlidesInFromTheLeftAndADragToTheLeftClosesIt() {
        val (window, view, _) = window {
            div {
                sizeFull()
                popover(open = count == 1, onClose = { count = 0 }, placement = Placement.Start, modal = true) {
                    w(80.px)
                    div { id("action"); h(40.px); onClick { log.add("action") } }
                }
            }
        }
        var now = 1_000_000_000L
        fun frame() = window.draw(200f, 200f, timeNanos = now)
        frame()
        view.count = 1
        frame()
        // A frame's time on its way in the frame it opens in, hitboxes and all.
        val first = window.boundsOf("box").x
        assertTrue(first > -80f && first < -60f, "it starts at the window's left edge: $first")
        now += 300_000_000L
        frame()
        // Along the left edge, as tall as the window.
        assertEquals(Rect(0f, 0f, 80f, 200f), window.boundsOf("box"))
        // A drag to the left that starts on a button: it follows, and short of a quarter glides back.
        val start = window.boundsOf("action").center
        window.mouseDown(start.x, start.y)
        window.mouseMove(start.x - 4f, start.y)
        frame()
        assertEquals(0f, window.boundsOf("box").x, "within the slop it stays")
        window.mouseMove(start.x - 18f, start.y)
        frame()
        assertEquals(-10f, window.boundsOf("box").x)
        window.mouseUp(start.x - 18f, start.y)
        assertEquals(emptyList<String>(), view.log, "the button under the finger was not tapped")
        assertEquals(1, view.count)
        frame()
        now += 300_000_000L
        frame()
        assertEquals(0f, window.boundsOf("box").x)
        // A drag up and down is not the drawer's.
        window.mouseDown(40f, 100f)
        window.mouseMove(40f, 160f)
        frame()
        assertEquals(0f, window.boundsOf("box").x)
        window.mouseUp(40f, 160f)
        // Past a quarter of its width, it closes.
        window.mouseDown(60f, 100f)
        window.mouseMove(40f, 100f)
        window.mouseMove(20f, 100f)
        frame()
        window.mouseUp(20f, 100f)
        assertEquals(0, view.count)
    }

    @Test
    fun theSystemIsToldWhereToLeaveGesturesToTheApp() {
        val (window, view, host) = window {
            div {
                sizeFull(); relative()
                if (count == 0) div { id("edge"); absolute(); left(0.px); top(0.px); bottom(0.px); w(16.px); systemGestureExclusion() }
            }
        }
        assertEquals(listOf(Rect(0f, 0f, 16f, 200f)), host.gestureExclusions)
        window.redraw()
        assertEquals(1, host.gestureExclusionReports, "told again only when it changes")
        view.count = 1
        window.redraw()
        assertEquals(emptyList(), host.gestureExclusions)
        assertEquals(2, host.gestureExclusionReports)
    }

    @Test
    fun aSheetSlidesUpWhenItOpensAndItsScrimFadesIn() {
        val (window, view, _) = window {
            div {
                sizeFull()
                popover(open = count == 1, onClose = { count = 0 }, placement = Placement.Bottom, modal = true) {
                    h(80.px)
                    div { id("action"); h(40.px); onClick { log.add("action") } }
                }
            }
        }
        var now = 1_000_000_000L
        fun frame() = window.draw(200f, 200f, timeNanos = now)
        frame()
        view.count = 1
        frame()
        // A frame's time on its way in the frame it opens in, hitboxes and all.
        val first = window.boundsOf("box").y
        assertTrue(first > 180f && first < 200f, "it starts at the window's bottom edge: $first")
        now += 100_000_000L
        frame()
        val halfWay = window.boundsOf("box").y
        assertTrue(halfWay > 120f && halfWay < first, "on its way up: $halfWay")
        now += 200_000_000L
        frame()
        assertEquals(120f, window.boundsOf("box").y)
        // Closed and, once it is gone, opened again, it slides up again.
        view.count = 0
        frame(); now += 16_000_000L; frame(); now += 300_000_000L; frame()
        view.count = 1
        frame()
        assertTrue(window.boundsOf("box").y > 180f)
    }

    @Test
    fun placementFlipsShiftsAndShrinksAtTheWindowsEdges() {
        val window = Rect(0f, 0f, 200f, 200f)
        val area = Rect(8f, 8f, 184f, 184f)
        fun place(placement: Placement, anchor: Rect, w: Float, h: Float) =
            placePopover(placement, anchor, w, h, area, window, gap = 4f)

        assertEquals(Rect(10f, 34f, 50f, 40f), place(Placement.BelowStart, Rect(10f, 10f, 30f, 20f), 50f, 40f))
        // No room below: above.
        assertEquals(Rect(10f, 116f, 50f, 40f), place(Placement.BelowStart, Rect(10f, 160f, 30f, 20f), 50f, 40f))
        // Too wide for where it starts: shifted back into the window.
        assertEquals(Rect(112f, 34f, 80f, 40f), place(Placement.BelowStart, Rect(150f, 10f, 30f, 20f), 80f, 40f))
        assertEquals(Rect(20f, 34f, 40f, 40f), place(Placement.BelowCenter, Rect(20f, 10f, 40f, 20f), 40f, 40f))
        assertEquals(Rect(20f, 34f, 40f, 40f), place(Placement.BelowEnd, Rect(20f, 10f, 40f, 20f), 40f, 40f))
        // Room on neither side: the larger one, with that height.
        assertEquals(Rect(10f, 8f, 50f, 88f), place(Placement.BelowStart, Rect(10f, 100f, 30f, 20f), 50f, 300f))
        assertEquals(Rect(10f, 114f, 50f, 78f), place(Placement.BelowStart, Rect(10f, 90f, 30f, 20f), 50f, 300f))
        // Beside the anchor, flipped to the left at the right edge.
        assertEquals(Rect(44f, 10f, 50f, 40f), place(Placement.RightStart, Rect(10f, 10f, 30f, 20f), 50f, 40f))
        assertEquals(Rect(96f, 10f, 50f, 40f), place(Placement.RightStart, Rect(150f, 10f, 30f, 20f), 50f, 40f))
        assertEquals(Rect(75f, 80f, 50f, 40f), place(Placement.Center, Rect.Zero, 50f, 40f))
        assertEquals(Rect(0f, 140f, 200f, 60f), place(Placement.Bottom, Rect.Zero, 200f, 60f))
        // A palette below the top by a tenth of the room; one too tall for that moves up, at most to the top.
        assertEquals(Rect(75f, 26.4f, 50f, 40f), place(Placement.Top, Rect.Zero, 50f, 40f))
        assertEquals(Rect(75f, 12f, 50f, 180f), place(Placement.Top, Rect.Zero, 50f, 180f))
        assertEquals(Rect(75f, 8f, 50f, 184f), place(Placement.Top, Rect.Zero, 50f, 300f))
        // A drawer along the left edge, as tall as the window.
        assertEquals(Rect(0f, 0f, 80f, 200f), place(Placement.Start, Rect.Zero, 80f, 50f))
        assertEquals(Rect(0f, 0f, 200f, 200f), place(Placement.Fill, Rect.Zero, 80f, 50f))
    }

    @Test
    fun aPopoverInAViewThatIsReusedIsShownAgain() {
        val row = PopoverRow()
        val (window, view, _) = window {
            div {
                sizeFull()
                text("count ${count}")
                child(row)
            }
        }
        assertEquals(1, row.renders)
        view.count = 1
        val scene = window.redraw()
        assertEquals(1, row.renders, "the row was reused")
        assertTrue(scene.quads().any { it.fill == rgb(0x00AA00) })
        assertTrue(window.hasOpenPopover)
    }

    @Test
    fun aPopoverOnHoverShowsAfterThePointerRested() {
        val (window, _, _) = window {
            div {
                sizeFull()
                div { h(20.px); w(40.px); popoverOnHover(delayMillis = 300) { size(30.px); bg(rgb(0x00AA00)) } }
            }
        }
        fun shown(nanos: Long) = window.draw(200f, 200f, timeNanos = nanos).quads().any { it.fill == rgb(0x00AA00) }
        window.mouseMove(10f, 10f)
        assertFalse(shown(1_000_000_000L))
        assertFalse(shown(1_200_000_000L))
        assertTrue(shown(1_400_000_000L))
        window.mouseMove(150f, 150f)
        assertFalse(shown(1_500_000_000L))
    }

    @Test
    fun aRightClickAndShiftF10AskForAContextMenu() {
        val (window, view, _) = window {
            div {
                sizeFull()
                div {
                    h(20.px); w(40.px); focusable()
                    onContextMenu { log.add("menu at ${it.position.x},${it.position.y}") }
                }
            }
        }
        window.mouseDown(10f, 5f, MouseButton.Right)
        window.mouseUp(10f, 5f, MouseButton.Right)
        window.keyDown(Keys.Tab)
        window.keyDown("f10", Modifiers(shift = true))
        assertEquals(listOf("menu at 10.0,5.0", "menu at 20.0,10.0"), view.log)
    }

    @Test
    fun wheelScrollsTheContainerUnderThePointerAndClamps() {
        val (window, _, _) = window {
            div {
                div {
                    size(100.px); overflowYScroll()
                    for (i in 0 until 10) div { h(40.px); bg(rgb(i)) }
                }
            }
        }
        fun firstRowY() = window.redraw().quads().first { it.fill == rgb(0) }.bounds.y
        assertEquals(0f, firstRowY())
        assertTrue(window.scroll(10f, 10f, 0f, 60f))
        assertEquals(-60f, firstRowY())
        window.scroll(10f, 10f, 0f, 10_000f)
        assertEquals(-300f, firstRowY())
        assertFalse(window.scroll(10f, 10f, 0f, 10f))
    }

    // Ten rows of 40 px in a box of 100 px, and what tells where the first row is in the frame at [millis].
    private fun rowsToGlide(handle: ScrollHandle = ScrollHandle()): Pair<Window, (Long) -> Float> {
        val (window, _, _) = window {
            div {
                div {
                    id("rows"); size(100.px); overflowYScroll(); trackScroll(handle)
                    for (i in 0 until 10) div { h(40.px); bg(rgb(i)) }
                }
            }
        }
        window.testNanos = 0L
        return window to { millis: Long ->
            window.testNanos = millis * 1_000_000L
            window.redraw().quads().first { it.fill == rgb(0) }.bounds.y
        }
    }

    @Test
    fun aNotchOfTheWheelGoesItsWayOverSomeFrames() {
        val (window, rowAt) = rowsToGlide()
        assertEquals(0f, rowAt(0))
        assertTrue(window.scrollInFrames(10f, 10f, 0f, 48f))
        // The first frame moves already, each one less than the one before, and the way ends where one step would.
        val ways = listOf(1L, 17L, 33L, 49L, 65L).map { rowAt(it) }
        assertTrue(ways[0] < -10f && ways[0] > -48f, "$ways")
        for (i in 1 until ways.size) assertTrue(ways[i] < ways[i - 1], "$ways")
        for (i in 2 until ways.size) assertTrue(ways[i - 1] - ways[i] <= ways[i - 2] - ways[i - 1], "$ways")
        rowAt(150)
        assertEquals(-48f, rowAt(166))
        assertEquals(-48f, rowAt(500))
        // Notches that come on the way add up, and the end of the content is the end.
        repeat(3) { window.scrollInFrames(10f, 10f, 0f, 48f) }
        rowAt(510)
        window.scrollInFrames(10f, 10f, 0f, -48f)
        rowAt(700)
        assertEquals(-144f, rowAt(716))
        assertTrue(window.scrollInFrames(10f, 10f, 0f, 1000f))
        assertFalse(window.scrollInFrames(10f, 10f, 0f, 48f), "on its way to the end already")
        rowAt(1000)
        assertEquals(-300f, rowAt(1300))
        window.dispose()
    }

    @Test
    fun whatElseScrollsEndsTheWayOfANotch() {
        val handle = ScrollHandle()
        val (window, rowAt) = rowsToGlide(handle)
        rowAt(0)
        window.scrollInFrames(10f, 10f, 0f, 48f)
        rowAt(1)
        // A precise step takes what is left with it.
        window.scroll(10f, 10f, 0f, 2f)
        assertEquals(-50f, rowAt(2))
        assertEquals(-50f, rowAt(100))
        window.scrollInFrames(10f, 10f, 0f, 48f)
        rowAt(101)
        handle.scrollToY(200f)
        assertEquals(-200f, rowAt(102))
        assertEquals(-200f, rowAt(300))
        // A press holds on to what is under the pointer.
        window.scrollInFrames(10f, 10f, 0f, 48f)
        val pressed = rowAt(301)
        window.mouseDown(10f, 10f)
        assertEquals(pressed, rowAt(400))
        window.mouseUp(10f, 10f)
        assertEquals(pressed, rowAt(500))
        window.dispose()
    }

    @Test
    fun aHandlerGetsANotchOfTheWheelAtOnce() {
        val steps = ArrayList<Float>()
        val (window, _, _) = window { div { size(100.px); onScrollWheel { steps += it.deltaY } } }
        window.scrollInFrames(10f, 10f, 0f, 48f)
        window.redraw()
        window.redraw()
        assertEquals(listOf(48f), steps)
        window.dispose()
    }

    @Test
    fun aTouchMovesFocusWhenTheFingerLiftsAndNotWhenItBecomesAScroll() {
        val (window, _, host) = window {
            div {
                textInput(text, { text = it }) { w(100.px); h(20.px) }
                div { size(100.px); bg(rgb(0x808080)) }
            }
        }
        window.mouseDown(10f, 10f, touch = true)
        assertEquals(null, window.focused, "nothing moves while the finger is down")
        window.mouseUp(10f, 10f)
        assertTrue(host.imeActive)

        // A touch on the box below that turns into a scroll leaves the field focused.
        window.mouseDown(10f, 60f, touch = true)
        window.cancelPress()
        window.mouseUp(10f, 20f)
        assertTrue(host.imeActive)

        window.mouseDown(10f, 60f, touch = true)
        window.mouseUp(10f, 60f)
        assertEquals(null, window.focused)
        assertFalse(host.imeActive)
    }

    @Test
    fun aTapOnTheFocusedFieldAsksForTheKeyboardAgain() {
        val (window, _, host) = window {
            textInput(text, { text = it }) { w(100.px); h(20.px) }
        }
        window.mouseDown(10f, 10f, touch = true)
        window.mouseUp(10f, 10f)
        assertTrue(host.imeActive)
        // The user closes the keyboard with the back key; the field keeps focus.
        host.imeActive = false
        window.mouseDown(10f, 10f, touch = true)
        window.mouseUp(10f, 10f)
        assertTrue(host.imeActive)
    }

    @Test
    fun aHeldPressNeverBecomesAScroll() {
        val moves = ArrayList<Boolean>()
        val (window, _, _) = window {
            div {
                div {
                    size(100.px); overflowYScroll()
                    onMouseMove { moves.add(it.isDragging) }
                    for (i in 0 until 10) div { h(40.px); bg(rgb(i)) }
                }
            }
        }
        window.mouseDown(10f, 10f, touch = true)
        assertTrue(window.canScroll(10f, 10f, 0f, 20f), "a touch host would scroll the list")
        window.holdPress()
        assertFalse(window.canScroll(10f, 10f, 0f, 20f), "a held press stays a drag")
        window.mouseMove(10f, 40f)
        assertEquals(listOf(true), moves)
        window.mouseUp(10f, 40f)
        assertTrue(window.canScroll(10f, 10f, 0f, 20f), "the next press may scroll again")

        // Without a press there is nothing to hold.
        window.holdPress()
        assertTrue(window.canScroll(10f, 10f, 0f, 20f))
        window.mouseDown(10f, 10f, touch = true)
        window.holdPress()
        window.cancelPress()
        assertTrue(window.canScroll(10f, 10f, 0f, 20f), "nor after the host cancelled it")
    }

    @Test
    fun aFrameShowsThatSomethingInsideItHasFocus() {
        val black = Color.Black
        // The field is in a view of its own, so that what focus changes is painted by another.
        val field = CountingView { div { id("field"); size(20.px); focusable() } }
        val frame = CountingView {
            div {
                div {
                    id("frame"); size(100.px); bg(Color.White)
                    focusWithin { bg(black) }
                    child(field)
                    div { id("other"); size(20.px); focusable() }
                }
                div { id("outside"); size(20.px); focusable() }
            }
        }
        val (window, _) = open(frame)
        fun shown(): Boolean = window.draw(400f, 300f).ops.any { it is DrawOp.Quad && it.fill == black }
        assertFalse(shown())
        window.click("field")
        assertTrue(shown())
        window.click("other")
        assertTrue(shown(), "from one thing inside to another")
        window.click("outside")
        assertFalse(shown())
        window.click("field")
        assertTrue(shown())
        window.blur()
        assertFalse(shown())
        window.dispose()
    }

    @Test
    fun aCopySaysSoForAMoment() {
        val word = CountingView { div { text(if (justCopied("link")) "Copied" else "Copy") } }
        val other = CountingView { div { text(if (justCopied(7)) "Seven" else "None") } }
        val (window, host) = open(CountingView { div { child(word); child(other) } })
        fun texts(millis: Long): List<String> =
            window.draw(400f, 300f, timeNanos = millis * 1_000_000L).ops.filterIsInstance<DrawOp.Text>().map { it.layout.text }
        assertEquals(listOf("Copy", "None"), texts(1_000))
        window.copy("link")
        assertEquals("link", host.clipboardText)
        assertEquals(listOf("Copied", "None"), texts(1_100))
        assertEquals(listOf("Copied", "None"), texts(2_600))
        assertEquals(listOf("Copy", "None"), texts(2_700))
        // The same text by a name of its own, and another copy before that is over.
        window.copy("link", key = 7)
        assertEquals(listOf("Copy", "Seven"), texts(3_000))
        window.copy("link")
        assertEquals(listOf("Copied", "None"), texts(4_000))
        assertEquals(listOf("Copied", "None"), texts(5_500))
        assertEquals(listOf("Copy", "None"), texts(5_600))
        assertFalse(justCopied("link"), "outside a window's frame")
        window.dispose()
    }

    @Test
    fun focusVisibleStylesFollowTheKeyboardAndNotThePointer() {
        val plain = rgb(0xFF0000)
        val ring = rgb(0x00FF00)
        val (window, _, _) = window {
            div {
                div { size(50.px); bg(plain); focusable(); focusVisible { bg(ring) } }
            }
        }
        window.click(10f, 10f)
        assertEquals(plain, window.redraw().quads().single().fill, "a click focuses without a ring")
        window.keyDown(Keys.Right)
        assertEquals(ring, window.redraw().quads().single().fill, "a key shows where focus is")
        window.click(10f, 10f)
        assertEquals(plain, window.redraw().quads().single().fill)
        window.blur()
        window.keyDown(Keys.Tab)
        assertEquals(ring, window.redraw().quads().single().fill)
    }

    @Test
    fun focusByKeyboardOrByTheHostScrollsTheElementIntoView() {
        val (window, _, _) = window {
            div {
                div {
                    size(100.px); overflowYScroll()
                    for (i in 0 until 10) div { h(40.px); bg(rgb(i)); focusable() }
                }
            }
        }
        fun firstRowY() = window.redraw().quads().first { it.fill == rgb(0) }.bounds.y
        repeat(4) { window.keyDown(Keys.Tab) }
        window.redraw()
        // The fourth row ends at 160; with 8 px to spare below it, the list moves up by 68.
        assertEquals(-68f, firstRowY())

        // Clicking the second row, of which 12 px show at the top, does not move the list...
        window.click(10f, 2f)
        window.redraw()
        assertEquals(-68f, firstRowY())
        // ...but a host that asks for it gets the row revealed, as when a keyboard opened:
        // it starts at 40, 8 px below the top.
        window.revealFocused()
        window.redraw()
        assertEquals(-32f, firstRowY())
    }

    @Test
    fun theFontScaleResizesAllTextAndNothingElse() {
        val (window, _, _) = window {
            div { div { size(50.px); bg(rgb(1)) }; text("abcd") }
        }
        fun textWidth() = window.redraw().ops.filterIsInstance<DrawOp.Text>().single().layout.width
        assertEquals(14f * 0.6f * 4, textWidth())
        try {
            SystemAppearance.fontScale = FontScale { it * 2f }
            assertEquals(28f * 0.6f * 4, textWidth(), "kept views lay their text out again")
            assertEquals(50f, window.redraw().quads().single().bounds.width)
        } finally {
            SystemAppearance.fontScale = FontScale.Unscaled
        }
        assertEquals(14f * 0.6f * 4, textWidth())
    }

    @Test
    fun textInputEditsThroughOnChange() {
        val (window, view, host) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        window.click(5f, 5f)
        assertTrue(host.imeActive)
        // Two events before the next frame must both land.
        window.textInput("h")
        window.textInput("i")
        assertEquals("hi", view.text)
        window.redraw()
        window.keyDown(Keys.Left)
        window.textInput("o")
        window.redraw()
        assertEquals("hoi", view.text)
        window.keyDown(Keys.Backspace)
        window.keyDown("a", Modifiers(control = true))
        window.keyDown("c", Modifiers(control = true))
        assertEquals("hi", host.clipboardText)
        window.keyDown(Keys.End)
        window.keyDown("v", Modifiers(control = true))
        assertEquals("hihi", view.text)
    }

    @Test
    fun linesThatReachASingleLineAtOnceKeepTheirWordsApart() {
        val (window, view, host) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        window.click(5f, 5f)
        host.clipboardText = "Mill Road 5\r\n1040 Vienna"
        window.keyDown("v", Modifiers(control = true))
        assertEquals("Mill Road 5 1040 Vienna", view.text)
        // A soft keyboard's own clipboard commits its text like a word that was typed.
        window.redraw()
        window.textInput("\nMill Road 5\r\n1040\tVienna\n")
        assertEquals("Mill Road 5 1040 ViennaMill Road 5 1040 Vienna", view.text)
        window.redraw()
        window.textInput("\n")
        assertEquals("Mill Road 5 1040 ViennaMill Road 5 1040 Vienna", view.text, "a line break alone types nothing")
    }

    @Test
    fun altGrWithALetterTypesItAndIsNoShortcut() {
        val (window, view, host) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        window.click(5f, 5f)
        window.textInput("abc")
        host.clipboardText = "pasted"
        // Windows reports AltGr as Control and Alt. On a Polish keyboard AltGr with A, C, X and
        // V types letters: the key comes first, then the character it made.
        val altGr = Modifiers(control = true, alt = true)
        assertFalse(window.keyDown("a", altGr), "not select all")
        window.textInput("ą")
        assertEquals("abcą", view.text, "the letter did not replace a selection of everything")
        window.keyDown("a", Modifiers(control = true))
        assertFalse(window.keyDown("x", altGr), "not cut")
        assertFalse(window.keyDown("c", altGr), "not copy")
        assertFalse(window.keyDown("v", altGr), "not paste")
        assertEquals("abcą", view.text)
        assertEquals("pasted", host.clipboardText)
    }

    @Test
    fun aLiteralFieldTellsKeyboardsToLeaveItAlone() {
        val (window, view) = window {
            div { textInput(text, { text = it }) { w(150.px); literal(text.startsWith(">")) } }
        }
        window.click(5f, 5f)
        assertEquals(TextKind.Line, window.focusedTextKind)
        window.textInput(">df")
        window.redraw()
        assertEquals(TextKind.Literal, window.focusedTextKind, "it changes while the field has the focus")
        assertEquals(">df", view.text)
    }

    @Test
    fun aPasswordShowsDotsAndKeepsItsTextInside() {
        val (window, view, host) = window {
            div { textInput(text, { text = it }) { w(150.px); password(); placeholder("Token") } }
        }
        window.click(5f, 5f)
        assertEquals(TextKind.Password, window.focusedTextKind, "keyboards are told not to suggest or learn")
        window.textInput("s3c")
        window.textInput("ret")
        assertEquals("s3cret", view.text, "the value is what was typed")
        val scene = window.redraw()
        assertEquals(listOf("••••••"), scene.ops.filterIsInstance<DrawOp.Text>().map { it.layout.text })
        // The caret stands behind the sixth dot, as behind the sixth character.
        val caret = scene.quads().single { it.bounds.width == 1.5f }
        assertEquals(6 * 8.4f, caret.bounds.x, 0.5f, "on a whole pixel")
        // Carets move and keys edit by the characters the dots stand for.
        window.keyDown(Keys.Home)
        window.keyDown(Keys.Right)
        window.keyDown(Keys.Right)
        window.textInput("x")
        assertEquals("s3xcret", view.text)
        assertEquals(ImeText("s3xcret", 3, 3), window.imeText, "input methods still edit the real text")

        // Nothing of it leaves the field: copy and cut do nothing.
        host.clipboardText = "before"
        window.keyDown("a", Modifiers(control = true))
        window.keyDown("c", Modifiers(control = true))
        window.keyDown("x", Modifiers(control = true))
        assertEquals("before", host.clipboardText)
        assertEquals("s3xcret", view.text, "cut removes nothing either")
        // A word step goes to the start or the end: words would tell the password's shape.
        window.keyDown(Keys.End)
        window.keyDown(Keys.Left, Modifiers(control = true))
        window.textInput("<")
        assertEquals("<s3xcret", view.text)
        // A screen reader reads the dots, not the text.
        window.redraw()
        assertEquals("••••••••", window.semantics().find("Token")!!.value)
        // Pasting into it still works.
        window.keyDown("a", Modifiers(control = true))
        window.keyDown("v", Modifiers(control = true))
        assertEquals("before", view.text)
    }

    @Test
    fun aPasswordsDotsKeepASurrogatePairOneCharacter() {
        val shown = masked("a😀b")
        assertEquals(4, shown.length, "offsets into the text are offsets into the dots")
        assertEquals("•͏", shown.substring(1, 3))
        assertEquals('•', shown[0])
        assertEquals('•', shown[3])
    }

    @Test
    fun aCompositionIsShownUnderlinedAndBecomesTextWhenCommitted() {
        val (window, view, _) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        window.click(5f, 5f)
        window.textInput("ab")
        assertTrue(window.setComposition("にほ", cursor = 1))
        assertEquals("ab", view.text, "the owner does not see a composition")
        assertEquals("にほ", window.composition)
        val scene = window.redraw()
        assertTrue("abにほ" in scene.ops.filterIsInstance<DrawOp.Text>().map { it.layout.text })
        // Characters are 8.4 px wide: the underline goes under the two composed ones.
        val underline = scene.quads().single { it.bounds.height == 1f }
        assertEquals(2 * 8.4f, underline.bounds.x, 0.01f)
        assertEquals(2 * 8.4f, underline.bounds.width, 0.01f)
        assertEquals(16.8f, underline.bounds.y + underline.bounds.height, 0.01f)
        // The input method's caret is inside the composition, and the host is told where.
        val caret = window.imeCursorRect!!
        assertEquals(3 * 8.4f, caret.x, 0.01f)
        assertEquals(0f, caret.y)
        assertEquals(17f, caret.height, "as tall as the field's text box, on whole pixels")

        window.keyDown(Keys.Backspace)
        window.setComposition("日本")
        assertEquals("ab", view.text, "keys do not edit around a composition")
        assertTrue(window.commitComposition())
        assertEquals("ab日本", view.text)
        assertEquals(null, window.composition)
        window.textInput("x")
        assertEquals("ab日本x", view.text)
        assertTrue(window.redraw().quads().none { it.bounds.height == 1f }, "no underline once committed")
    }

    @Test
    fun includeCompositionReportsWhatIsComposedAsItIsTyped() {
        val (window, view, host) = window {
            div { textInput(text, { text = it; log.add(it) }) { w(150.px); includeComposition() } }
        }
        window.click(5f, 5f)
        window.textInput("a ")
        // Android's keyboards compose every word; a search must see it at once, also when two
        // steps come before the next frame.
        window.setComposition("c")
        window.setComposition("cl")
        assertEquals("a cl", view.text)
        window.setComposition("cla")
        window.redraw()
        assertEquals("a cla", view.text)
        val shown = window.redraw().ops.filterIsInstance<DrawOp.Text>().map { it.layout.text }
        assertTrue("a cla" in shown, "the composition is shown once, not on top of the owner's copy: $shown")
        assertEquals(ImeText("a cla", 5, 5, 2, 5), window.imeText)
        // Committed, the text stays as the owner has it; nothing is reported twice.
        assertTrue(window.commitComposition())
        window.redraw()
        assertEquals("a cla", view.text)
        assertEquals(listOf("a ", "a c", "a cl", "a cla"), view.log)
        window.textInput("y")
        assertEquals("a clay", view.text)

        // A keyboard composes a committed word again (on Backspace into it): nothing changes.
        assertTrue(window.setCompositionRange(2, 6))
        window.redraw()
        assertEquals("a clay", view.text)
        assertEquals(ImeText("a clay", 6, 6, 2, 6), window.imeText)
        window.setComposition("cla")
        window.redraw()
        assertEquals("a cla", view.text)
        // Cancelled, what was there before the composition is back.
        window.cancelComposition()
        window.redraw()
        assertEquals("a clay", view.text)

        // An owner that puts other text in place ends the composition.
        window.keyDown(Keys.End)
        window.setComposition("x", cursor = 1)
        window.redraw()
        assertEquals("a clayx", view.text)
        view.text = ""
        window.redraw()
        assertEquals(null, window.composition)
        assertEquals(1, host.inputMethodResets)
        window.textInput("z")
        assertEquals("z", view.text)
    }

    @Test
    fun aCompositionTakesThePlaceOfTheSelection() {
        val (window, view, _) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        window.click(5f, 5f)
        window.textInput("hello")
        window.keyDown("a", Modifiers(control = true))
        window.setComposition("漢")
        assertEquals("hello", view.text)
        assertTrue("漢" in window.redraw().ops.filterIsInstance<DrawOp.Text>().map { it.layout.text })
        // Cancelled, the selection is back as it was.
        assertTrue(window.cancelComposition())
        assertEquals(null, window.composition)
        assertTrue("hello" in window.redraw().ops.filterIsInstance<DrawOp.Text>().map { it.layout.text })
        // Committed without composing first, as input methods do with some characters.
        window.commitComposition("字")
        assertEquals("字", view.text)
    }

    @Test
    fun movingFocusInsertsWhatWasComposedAndResetsTheInputMethod() {
        val (window, view, host) = window {
            div {
                col()
                textInput(text, { text = it }) { w(150.px) }
                textInput("", { log.add(it) }) { w(150.px) }
            }
        }
        window.click(5f, 5f)
        window.setComposition("かな")
        // The second field starts 16.8 px further down.
        window.click(5f, 25f)
        assertEquals("かな", view.text, "the composition stays in the field it was typed into")
        assertEquals(null, window.composition)
        assertEquals(1, host.inputMethodResets)
        window.textInput("y")
        assertEquals(listOf("y"), view.log)

        // Tab moves focus past a composition too.
        window.setComposition("ど")
        window.keyDown(Keys.Tab)
        assertEquals(listOf("y", "yど"), view.log)
        assertEquals(2, host.inputMethodResets)
        window.dispose()
    }

    @Test
    fun aClickIntoTheComposingFieldInsertsTheCompositionWhereItWasComposed() {
        val (window, view, host) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        window.click(5f, 5f)
        window.textInput("abc")
        window.setComposition("x")
        window.redraw()
        window.click(1f, 5f)
        assertEquals("abcx", view.text)
        assertEquals(1, host.inputMethodResets)
        window.textInput("Z")
        assertEquals("Zabcx", view.text, "and then the click moves the caret")
    }

    @Test
    fun anInputMethodThatCommitsWhatTheWindowInsertedIsNotHeardTwice() {
        val (window, view, _) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        window.click(5f, 5f)
        window.setComposition("かな")
        window.endComposition()
        assertEquals("かな", view.text)
        // Told to forget it, the input method commits it all the same: once is dropped.
        window.commitComposition("かな")
        assertEquals("かな", view.text)
        window.commitComposition("かな")
        assertEquals("かなかな", view.text)

        // A key first means the input method had nothing to say; what is typed then counts.
        window.setComposition("x")
        window.endComposition()
        window.keyDown("x")
        window.textInput("x")
        assertEquals("かなかなxx", view.text)
    }

    @Test
    fun anElementThatOnlyTakesTypedTextGetsTheCommittedComposition() {
        val (window, view, _) = window {
            div { div { size(50.px); onTextInput { log.add(it) } } }
        }
        assertEquals(null, window.imeCursorRect, "nothing is focused")
        window.click(5f, 5f)
        assertTrue(window.setComposition("ka"))
        assertEquals(emptyList(), view.log)
        assertEquals(null, window.imeCursorRect, "the element does not say where its caret is")
        window.commitComposition("か")
        assertEquals(listOf("か"), view.log)
        window.blur()
        assertFalse(window.setComposition("ka"), "nothing takes text")
    }

    @Test
    fun aButtonThatKeepsFocusInTheFieldGetsTheCompositionInItsValue() {
        val (window, view, host) = window {
            div {
                col()
                textInput(text, { text = it }) { w(150.px) }
                div { id("send"); size(40.px); keepFocus(); onClick { log.add("send $text") } }
            }
        }
        window.click(5f, 5f)
        window.textInput("hello ")
        window.setComposition("world")
        window.redraw()
        window.click("send")
        assertEquals(listOf("send hello world"), view.log)
        assertEquals(null, window.composition)
        assertEquals(1, host.inputMethodResets)
        assertEquals(ImeText("hello world", 11, 11), window.imeText, "the field kept focus")
    }

    @Test
    fun aCompositionThatIsFinishedBeforeEnterIsSubmitted() {
        // What Android's host does when a keyboard sends Done with the last word still composed.
        val (window, view, _) = window {
            textInput(text, { text = it }) { w(150.px); onSubmit { log.add("submit $text") } }
        }
        window.click(5f, 5f)
        window.setComposition("docs")
        window.redraw()
        assertEquals("", view.text)
        window.finishComposition()
        window.keyDown(Keys.Enter)
        assertEquals(listOf("submit docs"), view.log)
        // With nothing composed there is nothing to finish, and nothing goes in twice.
        window.redraw()
        window.finishComposition()
        window.keyDown(Keys.Enter)
        assertEquals(listOf("submit docs", "submit docs"), view.log)
    }

    @Test
    fun anInputMethodReadsTheTextSelectionAndComposition() {
        val (window, view, _) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        assertEquals(null, window.imeText, "nothing is focused")
        window.click(5f, 5f)
        window.textInput("hi there")
        assertEquals(ImeText("hi there", 8, 8), window.imeText)
        assertTrue(window.setImeSelection(3, 8))
        assertEquals(ImeText("hi there", 3, 8), window.imeText)
        // Composed in place of the selection: the text shows it, the caret is the input method's.
        window.setComposition("you", cursor = 1)
        assertEquals(ImeText("hi you", 4, 4, 3, 6), window.imeText)
        assertEquals("hi ", window.imeText!!.committedText)
        assertEquals("hi there", view.text)
        // A caret inside the composition moves the input method's caret; outside it, the
        // composition is inserted first and the offsets still mean the same text.
        assertTrue(window.setImeSelection(6, 6))
        assertEquals(ImeText("hi you", 6, 6, 3, 6), window.imeText)
        assertEquals("you", window.composition)
        assertTrue(window.setImeSelection(0, 2))
        assertEquals(null, window.composition)
        assertEquals("hi you", view.text)
        assertEquals(ImeText("hi you", 0, 2), window.imeText)
    }

    @Test
    fun anInputMethodComposesAWordAgainAndCorrectsIt() {
        val (window, view, host) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        window.click(5f, 5f)
        // How Android's keyboards type: a word composed letter by letter, corrected on Space.
        window.setComposition("t")
        window.setComposition("teh")
        assertEquals("", view.text)
        assertTrue(window.commitComposition("the "))
        assertEquals("the ", view.text)
        // Back to the word: the keyboard composes it again to offer others, without changing it.
        window.deleteSurroundingText(1, 0)
        assertEquals("the", view.text)
        assertTrue(window.setCompositionRange(0, 3))
        assertEquals("the", window.composition)
        assertEquals("the", view.text)
        assertEquals(ImeText("the", 3, 3, 0, 3), window.imeText)
        assertTrue("the" in window.redraw().ops.filterIsInstance<DrawOp.Text>().map { it.layout.text })
        window.setComposition("then")
        assertEquals("the", view.text, "the owner sees the word once it is committed")
        assertTrue(window.finishComposition())
        assertEquals("then", view.text)
        assertEquals(null, window.composition)
        assertTrue(window.finishComposition(), "with nothing composed it changes nothing")
        assertEquals("then", view.text)
        // Composing a word away (an empty composition committed) deletes it.
        window.setCompositionRange(0, 4)
        window.commitComposition("")
        assertEquals("", view.text)
        assertEquals(0, host.inputMethodResets, "none of this is the window's doing")
    }

    @Test
    fun aWordMarkedBesideTheCaretLeavesTheCaretWhereItIs() {
        val (window, view, _) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        window.click(5f, 5f)
        // How Gboard follows a hardware keyboard: it marks the word it saw, when the next letter is typed already.
        window.textInput("m")
        window.textInput("i")
        window.setCompositionRange(0, 1)
        assertEquals(ImeText("mi", 2, 2, 0, 1), window.imeText)
        window.redraw()
        assertTrue(window.finishComposition())
        window.textInput("n")
        assertEquals("min", view.text)
        // The word marked whole, and a key after it.
        window.setCompositionRange(0, 3)
        window.finishComposition()
        window.textInput(" ")
        assertEquals("min ", view.text)
        window.setCompositionRange(0, 3)
        window.finishComposition()
        window.keyDown(Keys.Backspace)
        assertEquals("min", view.text)
        // Within a word, too.
        window.setImeSelection(1, 1)
        window.setCompositionRange(0, 3)
        window.finishComposition()
        window.textInput("a")
        assertEquals("main", view.text)
        // Marked after the caret, and deleted around the caret instead of around the word.
        window.setImeSelection(2, 2)
        window.setCompositionRange(3, 4)
        assertEquals(ImeText("main", 2, 2, 3, 4), window.imeText)
        window.deleteSurroundingText(1, 0)
        assertEquals("min", view.text)
        assertEquals(ImeText("min", 1, 1), window.imeText)
        // What is composed next takes the place of the marked word, and the caret goes with it.
        window.setCompositionRange(2, 3)
        window.setComposition("st")
        assertEquals(ImeText("mist", 4, 4, 2, 4), window.imeText)
    }

    @Test
    fun anInputMethodDeletesAroundTheSelectionAndTheComposition() {
        val (window, view, _) = window {
            div { textInput(text, { text = it }) { w(150.px) } }
        }
        window.click(5f, 5f)
        window.textInput("abcdef")
        assertTrue(window.deleteSurroundingText(2, 0))
        assertEquals("abcd", view.text)
        window.setImeSelection(1, 1)
        window.deleteSurroundingText(1, 1)
        assertEquals("cd", view.text)
        assertEquals(ImeText("cd", 0, 0), window.imeText)
        // Around a composition the composition stays, and is inserted where it was.
        window.setImeSelection(1, 1)
        window.setComposition("X")
        window.deleteSurroundingText(1, 1)
        assertEquals("", view.text)
        assertEquals(ImeText("X", 1, 1, 0, 1), window.imeText)
        window.finishComposition()
        assertEquals("X", view.text)
        // More than there is deletes what there is.
        window.deleteSurroundingText(5, 5)
        assertEquals("", view.text)
        // In code points, a character outside the Basic Multilingual Plane is one.
        window.textInput("a😀b")
        window.setImeSelection(3, 3)
        window.deleteSurroundingText(1, 0, codePoints = true)
        assertEquals("ab", view.text)
        assertEquals(ImeText("ab", 1, 1), window.imeText)
        // "Everything before and after", as input methods clear a field: the largest numbers
        // there are must not wrap around to nothing.
        window.textInput("cdef")
        window.setImeSelection(3, 3)
        window.deleteSurroundingText(0, Int.MAX_VALUE)
        assertEquals("acd", view.text)
        window.setImeSelection(1, 1)
        window.deleteSurroundingText(Int.MAX_VALUE, Int.MAX_VALUE)
        assertEquals("", view.text)
        window.textInput("a😀b")
        window.setImeSelection(1, 1)
        window.deleteSurroundingText(Int.MAX_VALUE, Int.MAX_VALUE, codePoints = true)
        assertEquals("", view.text)
    }

    @Test
    fun theTextAroundTheSelectionIsReadEvenWhenAllOfItIsAskedFor() {
        // Android's input methods read around the caret with getTextAfterCursor and its kin; one
        // that asked for everything (Int.MAX_VALUE) made the end wrap around, which threw.
        val field = ImeText("hello world", 5, 6)
        assertEquals("world", field.textAfter(Int.MAX_VALUE))
        assertEquals("hello", field.textBefore(Int.MAX_VALUE))
        assertEquals("wo", field.textAfter(2))
        assertEquals("lo", field.textBefore(2))
        assertEquals("", field.textAfter(-1))
        assertEquals("", ImeText("", 0, 0).textAfter(Int.MAX_VALUE))
    }

    @Test
    fun anInputMethodEditsATextAreaAcrossLines() {
        val (window, view, _) = window {
            div { textArea(text, { text = it }) { w(150.px); h(60.px) } }
        }
        window.click(5f, 5f)
        window.textInput("one\ntwo")
        assertEquals(ImeText("one\ntwo", 7, 7), window.imeText)
        window.setCompositionRange(4, 7)
        window.setComposition("three")
        assertEquals(ImeText("one\nthree", 9, 9, 4, 9), window.imeText)
        window.commitComposition("three\n")
        assertEquals("one\nthree\n", view.text, "a line break committed into a text area stays")
        window.deleteSurroundingText(5, 0)
        assertEquals("one\nt", view.text)
    }

    @Test
    fun anElementThatOnlyTakesTypedTextGetsKeysForWhatAnInputMethodDeletes() {
        val (window, view, _) = window {
            div { div { size(50.px); onTextInput { log.add(it) }; onKeyDown { log.add("key ${it.key}") } } }
        }
        assertFalse(window.deleteSurroundingText(1, 0), "nothing is focused")
        window.click(5f, 5f)
        assertEquals(null, window.imeText, "the element does not say what it holds")
        assertFalse(window.setImeSelection(0, 0))
        assertFalse(window.setCompositionRange(0, 1))
        assertTrue(window.deleteSurroundingText(2, 1))
        assertEquals(listOf("key ${Keys.Backspace}", "key ${Keys.Backspace}", "key ${Keys.Delete}"), view.log)
        // An input method that clears the field asks for more than any text holds: the keys end.
        view.log.clear()
        assertTrue(window.deleteSurroundingText(Int.MAX_VALUE, 0))
        assertEquals(4096, view.log.size)
    }

    // A long text of its own, of which input methods see the part from 100 on: an editor's
    // [ImeEditable], as kpui's code view gives one.
    private class LongText : ImeEditable {
        val text = StringBuilder("x".repeat(100) + "hello world")
        var start = 106
        var end = 106
        var composed = -1..-1
        override val textKind get() = TextKind.Code
        override fun imeText(): ImeText =
            if (composed.first < 0) ImeText(text.substring(100), start - 100, end - 100, offset = 100)
            else ImeText(text.substring(100), start - 100, end - 100, composed.first - 100, composed.last - 100, offset = 100)
        override fun imeSelect(start: Int, end: Int) {
            this.start = start
            this.end = end
        }
        override fun imeCompose(start: Int, end: Int): String {
            composed = start..end
            return text.substring(start, end)
        }
        override fun imeDelete(before: Int, after: Int) {
            text.deleteRange(end, end + after)
            text.deleteRange(start - before, start)
            start -= before
            end -= before
        }
    }

    @Test
    fun anElementOfItsOwnTellsInputMethodsWhatItHoldsByOffsetsInTheWholeText() {
        val editable = LongText()
        val (window, view, _) = window {
            div { div { size(50.px); onComposition { log.add("${it.text} ${it.isCommit}") }; imeEditable(editable) } }
        }
        window.click(5f, 5f)
        assertEquals(TextKind.Code, window.focusedTextKind)
        assertTrue(window.acceptsMultiLineText, "code takes line breaks")
        assertEquals(ImeText("hello world", 6, 6, offset = 100), window.imeText)
        // Input methods select in the whole text.
        assertTrue(window.setImeSelection(100, 105))
        assertEquals(100 to 105, editable.start to editable.end)
        // They pick a word to compose again by its place in the whole text too.
        assertTrue(window.setCompositionRange(106, 111))
        assertEquals("world", window.composition)
        assertEquals(106..111, editable.composed)
        // A caret inside the composition moves the input method's caret, by the whole text's offsets.
        editable.start = 111
        editable.end = 111
        assertTrue(window.setImeSelection(108, 108))
        assertEquals(listOf("world false"), view.log)
        window.cancelComposition()
        editable.composed = -1..-1
        view.log.clear()
        editable.start = 111
        editable.end = 111
        assertTrue(window.deleteSurroundingText(5, 0))
        assertEquals("x".repeat(100) + "hello ", editable.text.toString())
    }

    @Test
    fun aPopoverAnchoredInsideItsElementFollowsWhatTheAnchorSays() {
        var caretX = 10f
        val (window, view, _) = window {
            div {
                p(20.px); size(100.px)
                text("$count")
                popover(open = true, onClose = {}, takesFocus = false, placement = Placement.BelowStart, gap = 0f) { id("handle"); size(10.px) }
                    .anchorIn { bounds -> if (caretX < 0f) null else Rect(bounds.x + caretX, bounds.y + 5f, 0f, 10f) }
            }
        }
        assertEquals(Rect(10f, 15f, 10f, 10f), window.boundsOf("handle"), "below the anchor, from the element's corner")
        // Painted again (here because the view changed; a scroll inside it would do as well).
        caretX = 40f
        view.count++
        window.redraw()
        assertEquals(40f, window.boundsOf("handle").x, "asked again when painted")
        caretX = -1f
        view.count++
        window.redraw()
        assertTrue(window.find { it.key == "handle" }.isEmpty(), "null hides it")
    }

    @Test
    fun iconsFromTheSameSvgDataShareTheirPathAcrossRenders() {
        // The GPU atlas knows a path's mask by the path object: a new one in every render would be
        // drawn into it again, and the renderers would build their own path again too.
        val icons = ArrayList<Icon>()
        val view = TestView {
            div {
                text("$count")
                icons += icon("M0 0L10 0L10 10Z")
                icons += icon("M0 0L10 0L10 10Z")
            }
        }
        val window = Window(FakeHost(), view)
        window.draw(100f, 100f)
        view.count = 1
        window.draw(100f, 100f)
        assertEquals(4, icons.size)
        assertTrue(icons.all { it.path === icons[0].path })
        // Someone changed the path: the next render parses the data again.
        icons[0].path.lineTo(5f, 5f)
        view.count = 2
        window.draw(100f, 100f)
        assertTrue(icons[4].path !== icons[0].path)
        assertEquals(4, icons[4].path.verbCount, "the data's outline, without the added line")
        // Outside a frame there is no window to keep it.
        assertTrue(icon("M0 0L1 1").path !== icon("M0 0L1 1").path)
    }

    @Test
    fun animatedStylesMoveTowardsTheirTarget() {
        val host = FakeHost()
        val view = TestView {
            div { div { size(10.px); bg(Color.Black); animate(if (count > 0) 100f else 0f, 100) { ml(it.px) } } }
        }
        val window = Window(host, view)
        fun x(time: Long) = window.draw(200f, 200f, 1f, time * 1_000_000L).quads().single().bounds.x
        assertEquals(0f, x(0))
        view.count = 1
        assertEquals(0f, x(10))
        val midway = x(60)
        assertTrue(midway > 0f && midway < 100f)
        assertEquals(100f, x(200))
    }

    @Test
    fun anAnimatedStyleFollowsATargetThatKeepsChanging() {
        val host = FakeHost()
        val view = TestView {
            div { div { size(10.px); bg(Color.Black); animate(count * 10f, 100) { ml(it.px) } } }
        }
        val window = Window(host, view)
        fun x(time: Long) = window.draw(200f, 200f, 1f, time * 1_000_000L).quads().single().bounds.x
        assertEquals(0f, x(0))
        view.count = 1
        assertEquals(0f, x(10), "a single change glides")
        // As a progress bar does behind a dragged slider: a frame later, the next value.
        view.count = 2
        assertEquals(20f, x(20), "a change soon after the last is taken at once")
        view.count = 3
        assertEquals(30f, x(30))
        view.count = 10
        assertEquals(30f, x(200), "after a rest it glides again")
        val midway = x(250)
        assertTrue(midway > 30f && midway < 100f)
        assertEquals(100f, x(400))
    }

    @Test
    fun aGlideAfterChangesWithoutOneStaysAGlide() {
        val host = FakeHost()
        // A panel that follows a finger (no duration) and settles with a glide when it lifts.
        val view = TestView {
            div { div { size(10.px); bg(Color.Black); animate(count.toFloat(), if (count < 50) 0 else 100) { ml(it.px) } } }
        }
        val window = Window(host, view)
        fun x(time: Long) = window.draw(200f, 200f, 1f, time * 1_000_000L).quads().single().bounds.x
        assertEquals(0f, x(0))
        view.count = 1
        assertEquals(1f, x(10))
        view.count = 2
        assertEquals(2f, x(20))
        view.count = 100
        assertEquals(2f, x(30), "the finger lifted: the settling glides")
        val midway = x(80)
        assertTrue(midway > 2f && midway < 100f)
        assertEquals(100f, x(200))
    }

    @Test
    fun anAnimatedStyleWithAStartGlidesInWhenItsElementAppears() {
        val host = FakeHost()
        val view = TestView {
            div {
                if (count > 0) div { size(10.px); bg(Color.Black); animate(100f, 100, from = 0f) { ml(it.px) } }
            }
        }
        val window = Window(host, view)
        fun x(time: Long) = window.draw(200f, 200f, 1f, time * 1_000_000L).quads().singleOrNull()?.bounds?.x
        assertEquals(null, x(0))
        view.count = 1
        assertEquals(0f, x(10), "it starts at `from`")
        val midway = x(60)!!
        assertTrue(midway > 0f && midway < 100f)
        assertEquals(100f, x(200))
        view.count = 2
        assertEquals(100f, x(210), "once there it stays, as without `from`")
    }

    @Test
    fun uniformListShowsTheRowsWhereAScrollHandleMovedIt() {
        val handle = ScrollHandle()
        val (window, _, host) = window {
            div {
                uniformList(count = 10_000, itemHeight = 20.px, block = { h(100.px); trackScroll(handle) }) { index ->
                    text("Row $index")
                }
            }
        }
        window.redraw()
        // The offset is applied as the list is painted, after it chose its rows: the next frame
        // builds the rows for where it went, without anything else asking for one.
        handle.scrollTo(0f, 20_000f)
        val before = host.frames
        window.redraw()
        assertTrue(host.frames > before, "the list asks for another frame")
        val scene = window.redraw()
        assertTrue(scene.ops.filterIsInstance<DrawOp.Text>().any { it.layout.text == "Row 1000" })
    }

    @Test
    fun uniformListKeptAtItsEndShowsNewLastRowsInTheFrameThatAddsThem() {
        val (window, view, _) = window {
            div {
                uniformList(count = 200 + count, itemHeight = 20.px, block = { h(100.px); stickToBottom() }) { index ->
                    text("Row $index")
                }
            }
        }
        window.redraw()
        window.redraw()
        // The list moves to its new end while it is painted; the rows down there come in the
        // same frame, not after a blank one (FEEDBACK.md, apps 115).
        view.count = 200
        val shown = window.redraw().ops.filterIsInstance<DrawOp.Text>().map { it.layout.text }
        assertTrue("Row 399" in shown, "shown: $shown")
    }

    @Test
    fun aLookupOfAnElementWithoutHandlersSaysWhyItFindsNone() {
        val (window, _, _) = window {
            div {
                // Neither takes input, so neither has a hitbox (FEEDBACK.md, apps 114).
                div { id("details"); h(30.px); text("Details") }
                div { id("hidden"); h(30.px); hidden() }
            }
        }
        window.redraw()
        val error = assertFailsWith<NoSuchElementException> { window.boundsOf("details") }
        assertTrue("takes no input" in error.message!!, error.message)
        // One that is not shown, or not there, is reported as before.
        for (key in listOf("hidden", "nothing")) {
            val other = assertFailsWith<NoSuchElementException> { window.boundsOf(key) }
            assertTrue("No visible element" in other.message!!, other.message)
        }
    }

    @Test
    fun hapticsGoToTheHostFromAHandlerAndFromTheView() {
        val (window, view, host) = window {
            div {
                div { id("lift"); h(20.px); onClick { event -> event.window.performHaptic(Haptic.LongPress) } }
            }
        }
        window.click("lift")
        view.performHaptic(Haptic.Tick)
        assertEquals(listOf(Haptic.LongPress, Haptic.Tick), host.haptics)
        window.dispose()
        window.performHaptic(Haptic.Drop)
        assertEquals(2, host.haptics.size, "a closed window plays nothing")
    }

    @Test
    fun aUniformListScrolledAwayAndBackHasItsRowsWhereTheyBelong() {
        // The boxes that stand for the rows out of sight are kept and resized, taken out at
        // either end of the list and put back: the rows follow every time.
        val (window, _, _) = window {
            div {
                uniformList(count = 1_000, itemHeight = 20.px, block = { h(100.px) }) { index -> text("Row $index") }
            }
        }
        fun tops() = window.redraw().ops.filterIsInstance<DrawOp.Text>().associate { it.layout.text to it.y }
        assertEquals(0f, tops()["Row 0"])
        window.scroll(10f, 10f, 0f, 2_000f)
        assertEquals(0f, tops()["Row 100"])
        window.scroll(10f, 10f, 0f, 30f)
        assertEquals(-10f, tops()["Row 101"])
        // To the end, where no row is left below: the last one ends at the foot of the list.
        window.scroll(10f, 10f, 0f, 1_000_000f)
        assertEquals(80f, tops()["Row 999"])
        // To the top, where none is left above, and down again to where it was first.
        window.scroll(10f, 10f, 0f, -1_000_000f)
        assertEquals(0f, tops()["Row 0"])
        window.scroll(10f, 10f, 0f, 2_000f)
        val again = tops()
        assertEquals(0f, again["Row 100"])
        assertEquals(80f, again["Row 104"])
    }

    @Test
    fun hoverFollowsWhatIsScrolledUnderAPointerThatRests() {
        val (window, view, host) = window {
            div {
                div {
                    size(100.px); overflowYScroll()
                    div { h(100.px); flexNone(); onHover { log.add("a $it") } }
                    div { h(100.px); flexNone(); cursorPointer(); onHover { log.add("b $it") } }
                }
            }
        }
        window.mouseMove(10f, 10f)
        window.redraw()
        assertEquals(listOf("a true"), view.log)
        // Frames in which nothing moved say nothing again.
        window.redraw()
        window.redraw()
        assertEquals(listOf("a true"), view.log)
        assertEquals(Cursor.Default, host.lastCursor)
        window.scroll(10f, 10f, 0f, 100f)
        window.redraw()
        assertEquals(listOf("a true", "a false", "b true"), view.log)
        assertEquals(Cursor.Pointer, host.lastCursor)
        window.scroll(10f, 10f, 0f, -100f)
        window.redraw()
        assertEquals(listOf("a true", "a false", "b true", "b false", "a true"), view.log)
        assertEquals(Cursor.Default, host.lastCursor)
    }

    @Test
    fun uniformListOnlyBuildsVisibleRows() {
        var built = 0
        val (window, _, _) = window {
            div {
                uniformList(count = 10_000, itemHeight = 20.px, block = { h(100.px) }) { index ->
                    built++
                    text("Row $index")
                }
            }
        }
        // The first frame does not know how tall the list is and builds for the window's height.
        assertTrue(built in 5..15, "built $built rows at first")
        built = 0
        window.redraw()
        assertEquals(0, built, "rows that stay in view are kept, with their layout")
        window.scroll(10f, 10f, 0f, 20_000f)
        val scene = window.redraw()
        assertTrue(built in 5..15, "built $built rows after a jump")
        assertTrue(scene.ops.filterIsInstance<DrawOp.Text>().any { it.layout.text == "Row 1002" })

        // One row further: one row comes into reach and is all that is built.
        built = 0
        window.scroll(10f, 10f, 0f, 20f)
        val next = window.redraw()
        assertEquals(1, built)
        val rows = next.ops.filterIsInstance<DrawOp.Text>().associate { it.layout.text to it.y }
        assertEquals(0f, rows["Row 1001"])
        assertEquals(20f, rows["Row 1002"])
    }

    @Test
    fun entitiesNotifyObserversAndSubscribers() {
        class Changed(val value: Int)
        class Model : Entity() {
            var value by state(0)
            fun bump() { value++; emit(Changed(value)) }
        }
        class Watcher(model: Model) : Entity() {
            var seen = 0
            var events = 0
            init {
                observe(model) { seen = it.value }
                subscribe<Changed>(model) { events += it.value }
            }
        }
        val model = Model()
        val watcher = Watcher(model)
        model.bump()
        model.bump()
        assertEquals(2, watcher.seen)
        assertEquals(3, watcher.events)
        watcher.release()
        model.bump()
        assertEquals(2, watcher.seen)
    }

    @Test
    fun keystrokesParseAndMatch() {
        val save = Keystroke.parse("ctrl-shift-s")
        assertTrue(save.matches(KeyEvent("s", Modifiers(control = true, shift = true))))
        assertFalse(save.matches(KeyEvent("s", Modifiers(control = true))))
        val primary = Keystroke.parse("primary-c")
        assertTrue(primary.matches(KeyEvent("c", Modifiers(meta = true))))
        assertTrue(primary.matches(KeyEvent("c", Modifiers(control = true))))
    }

    @Test
    fun theThreadThatHoldsALockMayTakeItAgain() {
        // A key's equals runs under KeyedViews' lock and may subscribe to something, which takes
        // Kpui.exclusive: a thread must not wait for a lock it holds itself.
        val lock = ThreadLock()
        assertEquals(3, lock.locked { lock.locked { 1 } + Kpui.exclusive { Kpui.exclusive { 2 } } })
        // Released as often as taken, so another round finds both free.
        assertEquals(1, lock.locked { 1 })
        // Cancelling twice removes the observer once, and only that one.
        val model = Model()
        var calls = 0
        val first = model.observe { calls++ }
        val second = model.observe { calls += 10 }
        first.cancel()
        first.cancel()
        model.notify()
        assertEquals(10, calls)
        second.cancel()
        model.notify()
        assertEquals(10, calls)
    }

    @Test
    fun svgPathsParse() {
        val check = Path.svg("M20 6 9 17l-5-5")
        assertEquals(listOf(Path.Verb.Move, Path.Verb.Line, Path.Verb.Line), List(check.verbCount) { check.verb(it) })
        assertEquals(listOf(20f, 6f, 9f, 17f, 4f, 12f), List(check.coordinateCount) { check.coordinate(it) })
        val circle = Path.svg("M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z")
        val verbs = List(circle.verbCount) { circle.verb(it) }
        assertEquals(Path.Verb.Close, verbs.last())
        assertTrue(verbs.count { it == Path.Verb.Cubic } >= 4)
        // Two points per cubic, x and y each, after the move's one.
        assertEquals(2 + 6 * verbs.count { it == Path.Verb.Cubic }, circle.coordinateCount)
    }

    @Test
    fun aPathIsReadWithoutBoxingAndChangedOnlyByItsBuilders() {
        val path = Path()
        // More than the first arrays hold, so that they grow.
        repeat(20) { path.lineTo(it.toFloat(), -it.toFloat()) }
        path.close()
        assertEquals(21, path.verbCount)
        assertEquals(40, path.coordinateCount)
        assertEquals(19f, path.coordinate(38))
        assertEquals(-19f, path.coordinate(39))
        assertEquals(Path.Verb.Close, path.verb(20))
        assertFailsWith<IndexOutOfBoundsException> { path.coordinate(40) }
        assertFailsWith<IndexOutOfBoundsException> { path.verb(21) }
        assertEquals(21, path.revision)
        // The lists of before stay readable for a version, and follow the path.
        @Suppress("DEPRECATION")
        val points = path.points
        @Suppress("DEPRECATION")
        assertEquals(21, path.verbs.size)
        path.moveTo(1f, 2f)
        assertEquals(42, points.size)
        assertEquals(2f, points.last())
        // Same outline, same hash for the stale-read check; another outline, most likely another.
        val copy = Path()
        repeat(20) { copy.lineTo(it.toFloat(), -it.toFloat()) }
        copy.close().moveTo(1f, 2f)
        assertEquals(path.outlineHash(), copy.outlineHash())
        assertTrue(path.outlineHash() != copy.lineTo(0f, 0f).outlineHash())
        // The rule it is filled by is a change like any other, once.
        val before = path.revision
        val hash = path.outlineHash()
        path.platformPath = "made by the non-zero rule"
        assertTrue(path.evenOdd().isEvenOdd)
        assertEquals(null, path.platformPath)
        assertEquals(before + 1, path.evenOdd().revision)
        assertTrue(hash != path.outlineHash())
        assertEquals(hash, path.evenOdd(false).outlineHash())
        // So is a soft edge.
        val sharp = path.revision
        assertEquals(sharp + 1, path.blurred(3f).blurred(3f).revision)
        assertTrue(hash != path.outlineHash())
        assertEquals(0f, path.blurred(-1f).blur)
        assertEquals(hash, path.outlineHash())
    }

    @Test
    fun frameStatsAreReportedOnlyWhileACallbackIsSet() {
        val inner = TestView { div { size(20.px); bg(Color.Black) } }
        val (window, _, _) = window {
            div {
                div { size(50.px); bg(Color.Black) }
                child(inner)
            }
        }
        var calls = 0
        var ops = -1
        var views = -1
        var rendered = emptyList<View>()
        window.onFrameStats = { stats ->
            calls++
            ops = stats.drawOps
            views = stats.viewsRendered
            rendered = stats.rendered.toList()
            assertTrue(stats.renderNanos >= 0 && stats.layoutNanos >= 0 && stats.paintNanos >= 0)
            assertTrue(stats.renderNanos + stats.layoutNanos + stats.paintNanos <= stats.totalNanos)
        }
        window.refresh()
        val scene = window.redraw()
        assertEquals(1, calls)
        assertEquals(scene.ops.size, ops)
        assertEquals(2, views, "the root view and the one it embeds")
        assertTrue(inner in rendered && rendered.size == 2, "and which they were")

        window.redraw()
        assertEquals(2, calls)
        assertEquals(emptyList(), rendered)
        assertEquals(0, views, "counters start again with every frame, and unchanged views do not render")
        assertEquals(scene.ops.size, ops)

        window.onFrameStats = null
        window.redraw()
        assertEquals(2, calls)
    }

    // -----------------------------------------------------------------------------------------
    // View caching
    // -----------------------------------------------------------------------------------------

    private fun open(root: View): Pair<Window, FakeHost> {
        val host = FakeHost()
        val window = Window(host, root)
        window.draw(200f, 200f)
        return window to host
    }

    private fun Scene.quad(fill: Color) = quads().single { it.fill == fill }

    private fun Scene.texts() = ops.filterIsInstance<DrawOp.Text>().map { it.layout.text }

    @Test
    fun aChangeRendersTheViewButNeitherTheViewAroundItNorItsSiblings() {
        val changing = CountingView { div { size(20.px); bg(rgb(0x100 + value)) } }
        val sibling = CountingView { div { size(20.px); bg(Color.Black) } }
        val root = CountingView { div { child(changing); child(sibling) } }
        val (window, host) = open(root)
        assertEquals(listOf(1, 1, 1), listOf(root.renders, changing.renders, sibling.renders))

        val frames = host.frames
        changing.value = 7
        assertTrue(host.frames > frames)
        val scene = window.redraw()
        // The root's elements say "this view goes here"; that is still true.
        assertEquals(listOf(1, 2, 1), listOf(root.renders, changing.renders, sibling.renders))
        assertEquals(Rect(0f, 0f, 20f, 20f), scene.quad(rgb(0x107)).bounds)
        assertEquals(Rect(0f, 20f, 20f, 20f), scene.quad(Color.Black).bounds)

        // A frame nobody asked for, e.g. because the window was uncovered: same picture, no work.
        val again = window.redraw()
        assertEquals(listOf(1, 2, 1), listOf(root.renders, changing.renders, sibling.renders))
        assertEquals(2, again.quads().size)
        window.dispose()
    }

    @Test
    fun aChangeTwoViewsDeepRepaintsAroundItInBothViewsAroundIt() {
        // Each view paints something before and after the one inside it, of other kinds, so
        // that a picture copied from the wrong place shows. A video's controls inside the
        // viewer inside the gallery crashed this way (APPS-ROADMAP.md, G3).
        val red = rgb(0xFF0000)
        val green = rgb(0x00FF00)
        val blue = rgb(0x0000FF)
        // Its size stays, so nothing around it is laid out again: they only repaint around it.
        val inner = CountingView { div { size(20.px); for (i in 0..value) div { absolute(); size(4.px); bg(rgb(0x101 + i)) } } }
        val middle = CountingView {
            div {
                div { size(10.px); bg(green) }
                child(inner)
                text("middle")
                div { size(10.px); bg(Color.Black); onClick { } }
            }
        }
        val root = CountingView {
            div {
                text("before")
                div { size(10.px); bg(red); onClick { } }
                child(middle)
                div { size(10.px); bg(blue) }
                text("after")
            }
        }
        val (window, _) = open(root)
        window.redraw()
        for (n in 1..3) {
            inner.value = n
            val scene = window.redraw()
            assertEquals(listOf(1, 1, n + 1), listOf(root.renders, middle.renders, inner.renders))
            assertEquals(listOf("before", "middle", "after"), scene.texts())
            assertEquals(
                listOf(red, green) + (0..n).map { rgb(0x101 + it) } + listOf(Color.Black, blue),
                scene.quads().map { it.fill },
            )
        }
        window.dispose()
    }

    @Test
    fun hoverRestylesAnElementInsideACachedView() {
        val red = rgb(0xFF0000)
        val green = rgb(0x00FF00)
        val hoverable = CountingView { div { size(50.px); bg(red); hover { bg(green) } } }
        val sibling = CountingView { div { size(50.px); bg(Color.Black) } }
        val (window, _) = open(CountingView { div { child(hoverable); child(sibling) } })

        window.mouseMove(10f, 10f)
        assertEquals(green, window.redraw().quads().first().fill)
        window.mouseMove(10f, 150f)
        assertEquals(red, window.redraw().quads().first().fill)
        // `render` cannot see the pointer, so the elements it returned are styled again as they are.
        assertEquals(1, hoverable.renders)
        assertEquals(1, sibling.renders)
        window.dispose()
    }

    @Test
    fun aViewThatGrowsMovesWhatFollowsItWithoutRenderingTheViewAroundIt() {
        val red = rgb(0xFF0000)
        val growing = CountingView { div { w(30.px); h((10 + 10 * value).px); bg(Color.Black) } }
        val below = CountingView { div { size(30.px); bg(red); onClick { value++ } } }
        val root = CountingView {
            div {
                child(growing)
                div { h(5.px) }
                child(below)
            }
        }
        val (window, _) = open(root)
        assertEquals(15f, window.redraw().quad(red).bounds.y)

        growing.value = 2
        val scene = window.redraw()
        assertEquals(30f, scene.quad(Color.Black).bounds.height)
        assertEquals(35f, scene.quad(red).bounds.y)
        assertEquals(listOf(1, 2, 1), listOf(root.renders, growing.renders, below.renders))

        // Input follows as well.
        window.click(5f, 40f)
        assertEquals(1, below.value)
        window.dispose()
    }

    @Test
    fun elementsLaidOutAgainKeepTheirTextAndAskForNoNewLayouts() {
        val green = rgb(0x00FF00)
        val view = CountingView {
            div {
                textSize(10.px)
                div { size(50.px); hover { bg(green) } }
                div { p(4.px); text("some text that is laid out once") }
                text("and more of it") { w(40.px) }
            }
        }
        val (window, host) = open(view)
        val texts = window.redraw().texts()
        val layouts = host.textSystem.layouts
        // Often enough for the window's own cache of text layouts to have forgotten them.
        repeat(4) {
            window.mouseMove(10f, 10f)
            assertEquals(green, window.redraw().quads().single().fill)
            window.mouseMove(150f, 150f)
            assertEquals(texts, window.redraw().texts())
        }
        assertEquals(1, view.renders)
        assertEquals(layouts, host.textSystem.layouts)
        window.dispose()
    }

    @Test
    fun aViewThatRendersAfterALongTimeLaysOutOnlyTheTextThatChanged() {
        val labelled = CountingView {
            div {
                text("a label that stays")
                text("another one that stays") { w(60.px) }
                text("count $value")
            }
        }
        val other = CountingView { div { size(10.px); bg(rgb(0x100 + value)) } }
        val (window, host) = open(CountingView { div { child(labelled); child(other) } })
        val layouts = host.textSystem.layouts
        // Frames that reuse the view, more of them than the window's text cache looks back.
        repeat(4) {
            other.value++
            window.redraw()
        }
        assertEquals(layouts, host.textSystem.layouts)

        labelled.value = 1
        assertTrue("count 1" in window.redraw().texts())
        assertEquals(2, labelled.renders)
        val added = host.textSystem.layouts - layouts
        assertTrue(added in 1..2, "$added layouts for one new text, measured and painted")
        window.dispose()
    }

    @Test
    fun aCascadedTextStyleReachesTheElementsOfAKeptView() {
        val red = rgb(0xFF0000)
        val label = CountingView { div { text("label") } }
        val root = CountingView {
            div {
                div {
                    size(60.px); hover { textColor(red) }
                    child(label)
                }
            }
        }
        val (window, _) = open(root)
        fun colour(scene: Scene) = scene.ops.filterIsInstance<DrawOp.Text>().single().layout
        val plain = colour(window.redraw())
        window.mouseMove(10f, 10f)
        val hovered = colour(window.redraw())
        assertTrue(plain !== hovered, "the text is laid out again in the colour it inherits now")
        window.mouseMove(150f, 150f)
        window.redraw()
        assertEquals(listOf(1, 1), listOf(root.renders, label.renders))
        window.dispose()
    }

    @Test
    fun aViewRendersAgainWhenAnEntityItReadChanges() {
        val model = Model()
        val reader = CountingView { div { text("value ${model.value}") } }
        val other = CountingView { div { text("fixed") } }
        val (window, host) = open(CountingView { div { child(reader); child(other) } })

        val frames = host.frames
        model.value = 5
        assertTrue(host.frames > frames)
        assertTrue("value 5" in window.redraw().texts())
        assertEquals(2, reader.renders)
        assertEquals(1, other.renders)
        window.dispose()
    }

    @Test
    fun onlyWindowsThatShowTheChangedEntityAreAskedForAFrame() {
        val shared = Model()
        val first = CountingView { div { text("${shared.value}") } }
        val second = CountingView { div { size(10.px) } }
        val (firstWindow, firstHost) = open(first)
        val (secondWindow, secondHost) = open(second)
        val firstFrames = firstHost.frames
        val secondFrames = secondHost.frames

        first.value++
        shared.value++
        assertTrue(firstHost.frames >= firstFrames + 2)
        assertEquals(secondFrames, secondHost.frames)

        second.value++
        assertTrue(secondHost.frames > secondFrames)

        // A window that is gone does not hear from the entities it showed.
        firstWindow.dispose()
        val afterDispose = firstHost.frames
        first.value++
        shared.value++
        assertEquals(afterDispose, firstHost.frames)
        secondWindow.dispose()
    }

    @Test
    fun aViewThatIsNotCacheableRendersInEveryFrameAndFollowsEveryChange() {
        val model = Model()
        val uncached = CountingView { div { text("${model.plain.size} items") } }
        uncached.cacheable = false
        val (window, host) = open(CountingView { div { child(uncached) } })

        model.plain.add(1)
        val frames = host.frames
        model.notify()
        assertTrue(host.frames > frames, "the window cannot know what the view reads, so it draws")
        assertTrue("1 items" in window.redraw().texts())
        window.redraw()
        assertEquals(3, uncached.renders)
        window.dispose()
    }

    @Test
    fun refreshRendersEveryViewAgain() {
        val inner = CountingView { div { size(10.px) } }
        val root = CountingView { div { child(inner) } }
        val (window, host) = open(root)
        val frames = host.frames
        window.refresh()
        assertTrue(host.frames > frames)
        window.redraw()
        Kpui.invalidate()
        window.redraw()
        assertEquals(listOf(3, 3), listOf(root.renders, inner.renders))
        // So does a new scale, since pixel snapping depends on it; a new size does not (D2).
        window.draw(300f, 200f)
        assertEquals(listOf(3, 3), listOf(root.renders, inner.renders))
        window.draw(300f, 200f, scale = 2f)
        assertEquals(listOf(4, 4), listOf(root.renders, inner.renders))
        window.dispose()
    }

    @Test
    fun onlyViewsThatReadTheWindowSizeRenderWhenItChanges() {
        val reader = CountingView { div { text("${windowSize().width.toInt()} wide") } }
        val other = CountingView { div { size(10.px) } }
        val root = CountingView { div { child(reader); child(other) } }
        val (window, _) = open(root)
        assertEquals(listOf(1, 1, 1), listOf(root.renders, reader.renders, other.renders))
        val scene = window.draw(300f, 200f)
        assertEquals(listOf(1, 2, 1), listOf(root.renders, reader.renders, other.renders))
        assertTrue(scene.ops.any { it is DrawOp.Text && it.layout.text == "300 wide" })
        // The same size again is no change.
        window.draw(300f, 200f)
        assertEquals(2, reader.renders)
        assertEquals(Size(300f, 200f), window.info.size)
        window.dispose()
    }

    @Test
    fun aViewCanReadHowDenseTheScreenIs() {
        val densities = ArrayList<Float>()
        val (window, _) = open(CountingView { div { densities.add(windowDensity()) } })
        window.draw(300f, 200f, scale = 2f)
        window.draw(300f, 200f, scale = 2f)
        assertEquals(listOf(1f, 2f), densities)
        assertEquals(2f, window.info.density)
        assertEquals(1f, windowDensity(), "outside a window's frame")
        window.dispose()
    }

    @Test
    fun aViewThatReadsTheSizeClassRendersOnlyWhenItChanges() {
        val classes = ArrayList<SizeClass>()
        val reader = CountingView { div { classes.add(windowSizeClass()) } }
        val (window, _) = open(reader)
        window.draw(400f, 200f)
        window.draw(599f, 200f)
        window.draw(600f, 200f)
        window.draw(839f, 200f)
        window.draw(840f, 200f)
        window.draw(2000f, 200f)
        assertEquals(listOf(SizeClass.Compact, SizeClass.Medium, SizeClass.Expanded), classes)
        try {
            // New breakpoints render every view again, and this one is medium now.
            Kpui.breakpoints = Breakpoints(medium = 1000f, expanded = 3000f)
            window.draw(2000f, 200f)
            assertEquals(SizeClass.Medium, classes.last())
        } finally {
            Kpui.breakpoints = Breakpoints()
        }
        window.dispose()
    }

    @Test
    fun theContentHasWhatTheSystemsBarsLeave() {
        val sizes = ArrayList<Size>()
        val reader = CountingView { div { sizes.add(contentSize()) } }
        val (window, _) = open(reader)
        window.draw(390f, 800f)
        try {
            SystemAppearance.safeArea = Edges(30f, 0f, 48f, 0f)
            window.draw(390f, 800f)
            SystemAppearance.safeArea = Edges(30f, 10f, 900f, 10f)
            window.draw(390f, 800f)
        } finally {
            SystemAppearance.safeArea = Edges.Zero
        }
        assertEquals(listOf(Size(390f, 800f), Size(390f, 722f), Size(370f, 0f)), sizes.takeLast(3))
        window.dispose()
    }

    @Test
    fun outsideAFrameTheWindowHasNoSize() {
        assertEquals(Size(0f, 0f), windowSize())
        assertEquals(SizeClass.Compact, windowSizeClass())
        assertEquals(SizeClass.Expanded, Breakpoints().classOf(900f))
        assertTrue(runCatching { Breakpoints(medium = 900f, expanded = 600f) }.isFailure)
    }

    @Test
    fun aProvidedValueReachesItsBlockAndTheViewsInside() {
        val seen = ArrayList<String>()
        val inner = CountingView { seen.add("inner ${Density.current}"); div { size(10.px) } }
        val root = CountingView {
            div {
                seen.add("root ${Density.current}")
                provide(Density, 2f) {
                    seen.add("block ${Density.current}")
                    child(inner)
                }
                seen.add("after ${Density.current}")
            }
        }
        val reports = ArrayList<StaleRead>()
        Kpui.staleReadCheck = { reports.add(it) }
        try {
            val (window, _) = open(root)
            assertEquals(listOf("root 1.0", "block 2.0", "after 1.0", "inner 2.0"), seen)
            // The check renders the reused views again with the values they rendered under.
            seen.clear()
            window.redraw()
            assertEquals(listOf("after 1.0", "block 2.0", "inner 2.0", "root 1.0"), seen.sorted())
            assertEquals(emptyList(), reports)
            window.dispose()
        } finally {
            Kpui.staleReadCheck = null
        }
    }

    @Test
    fun theWindowsValueHoldsWhereNoElementProvidesAnother() {
        var outside = 0f
        var below = 0f
        val inner = CountingView { below = Density.current; div { size(10.px) } }
        val other = CountingView { div { size(10.px) } }
        val root = CountingView {
            outside = Density.current
            div { child(other); provide(Density, 2f) { child(inner) } }
        }
        val (window, host) = open(root)
        assertEquals(1f, window[Density])
        val frames = host.frames
        window[Density] = 3f
        assertTrue(host.frames > frames)
        assertEquals(3f, window[Density])
        window.redraw()
        assertEquals(3f to 2f, outside to below)
        // A view under a changed value renders, whether it reads it or not; one under a value
        // that stayed does not.
        assertEquals(listOf(2, 1, 2), listOf(root.renders, inner.renders, other.renders))
        window[Density] = 3f
        window.redraw()
        assertEquals(2, root.renders)
        window.dispose()
    }

    @Test
    fun aViewRendersAgainOnlyWhenTheValueProvidedAroundItChanges() {
        var seen = 0f
        val inner = CountingView { seen = Density.current; div { size(10.px) } }
        val root = CountingView {
            div { provide(Density, if (value >= 2) 5f else 2f) { child(inner) } }
        }
        val (window, _) = open(root)
        root.value = 1
        window.redraw()
        // The parent rendered and provided an equal value: the child is reused.
        assertEquals(listOf(2, 1), listOf(root.renders, inner.renders))
        root.value = 2
        window.redraw()
        assertEquals(listOf(3, 2), listOf(root.renders, inner.renders))
        assertEquals(5f, seen)
        window.dispose()
    }

    @Test
    fun popoversAndListRowsSeeTheValueWhereTheyAre() {
        var inPopover = 0f
        val rows = ArrayList<Float>()
        var painted = 0f
        val content = CountingView { inPopover = Density.current; div { size(10.px) } }
        val (window, _) = window {
            div {
                provide(Density, 2f) {
                    div {
                        size(20.px)
                        popover(open = true, onClose = {}, takesFocus = false) { child(content) }
                    }
                    uniformList(count = 3, itemHeight = 10.px, block = { size(100.px) }) { index ->
                        div { rows.add(Density.current); text("Row $index") }
                    }
                    canvas(block = { size(10.px) }) { painted = Density.current }
                }
            }
        }
        assertEquals(2f, inPopover)
        assertEquals(listOf(2f, 2f, 2f), rows)
        assertEquals(2f, painted)
        window.dispose()
    }

    @Test
    fun outsideAFrameAProvidedValueHoldsInItsBlockOnly() {
        assertEquals(1f, Density.current)
        var inside = 0f
        val box = provide(Density, 4f) { inside = Density.current }
        assertEquals(4f, inside)
        assertEquals(1f, Density.current)
        assertTrue(box.children.isEmpty())
        assertEquals("density", Density.toString())
    }

    @Test
    fun aChangeInOneRowVisitsThatRowAlone() {
        val list = ProbedList(40)
        val host = FakeHost()
        val window = Window(host, list)
        window.draw(200f, 1000f)
        list.reset()

        // A new colour, same size: the row paints again, the picture around it is copied.
        list.rows[5].value = 1
        val scene = window.draw(200f, 1000f)
        assertEquals(listOf(5), list.visited())
        assertEquals(2, list.rows[5].renders)
        assertEquals(40, scene.quads().size)
        assertEquals(Rect(0f, 100f, 200f, 20f), scene.quad(rgb(0x10105)).bounds)
        assertEquals(Rect(0f, 120f, 200f, 20f), scene.quad(rgb(0x106)).bounds)
        // The hitboxes of the rows that were not visited are still there, and in order.
        window.click(10f, 30f * 20f + 5f)
        assertEquals(1, list.rows[30].value)
        window.click(10f, 105f)
        assertEquals(2, list.rows[5].value)
        window.dispose()
    }

    @Test
    fun aRowThatGrowsMovesTheRowsAfterItWithoutVisitingThem() {
        val list = ProbedList(40)
        val window = Window(FakeHost(), list)
        window.draw(200f, 1000f)
        list.reset()

        list.rows[5].value = 10
        val scene = window.draw(200f, 1000f)
        assertEquals(listOf(5), list.visited())
        assertEquals(Rect(0f, 100f, 200f, 30f), scene.quad(rgb(0x105)).bounds)
        assertEquals(Rect(0f, 130f, 200f, 20f), scene.quad(rgb(0x106)).bounds)
        assertEquals(Rect(0f, 790f, 200f, 20f), scene.quad(rgb(0x100 + 39)).bounds)
        // Input goes to where the rows are now.
        window.click(10f, 135f)
        assertEquals(1, list.rows[6].value)
        window.dispose()
    }

    @Test
    fun hoverInOneRowVisitsThatRowAlone() {
        val list = ProbedList(40)
        val window = Window(FakeHost(), list)
        window.draw(200f, 1000f)
        list.reset()

        window.mouseMove(10f, 65f)
        val scene = window.draw(200f, 1000f)
        assertEquals(listOf(3), list.visited())
        assertEquals(Rect(0f, 60f, 200f, 20f), scene.quad(rgb(0xFFFFFF)).bounds)
        list.reset()
        window.mouseMove(10f, 205f)
        window.draw(200f, 1000f)
        assertEquals(listOf(3, 10), list.visited())
        assertEquals(1, list.rows.sumOf { it.renders } / 40)
        window.dispose()
    }

    @Test
    fun aChangedEntityVisitsTheRowsThatReadItAlone() {
        val list = ProbedList(40, readers = setOf(2, 30))
        val window = Window(FakeHost(), list)
        window.draw(200f, 1000f)
        list.reset()

        list.shared.value = 7
        window.draw(200f, 1000f)
        assertEquals(listOf(2, 30), list.visited())
        assertEquals(listOf(2, 30), list.rows.indices.filter { list.rows[it].renders == 2 })
        window.dispose()
    }

    @Test
    fun aModelThatManyRowsReadReachesThoseThatStayAsRowsComeAndGo() {
        val list = SharedReaders(300)
        val window = Window(FakeHost(), list)
        window.draw(200f, 1000f)

        // Rows go from the middle, the start and the end, so that the readers left are moved about.
        fun change(value: Int, keys: List<Int>) {
            list.keys = keys
            window.draw(200f, 1000f)
            val before = list.rows.mapValues { it.value.renders }
            list.shared.value = value
            assertEquals(keys.map { "$it:$value" }, window.draw(200f, 1000f).texts())
            assertEquals(keys.sorted(), list.rows.keys.filter { list.rows.getValue(it).renders != before[it] }.sorted())
        }
        change(1, (0 until 300).filter { it % 3 != 1 })
        change(2, (0 until 300).filter { it % 3 == 0 && it > 30 && it < 270 })
        change(3, listOf(150))
        // A row that comes back is a new view, which reads the model as well.
        change(4, listOf(150, 1, 299))
        window.dispose()
    }

    @Test
    fun rowsThatAreNotVisitedStayWhenTheirParentIsLaidOutInFull() {
        val list = ProbedList(10)
        val window = Window(FakeHost(), list)
        window.draw(200f, 1000f)
        list.rows[2].value = 1
        window.draw(200f, 1000f)
        // A new width lays everything out again; the picture of row 2 is the new one.
        val scene = window.draw(150f, 1000f)
        assertEquals(Rect(0f, 40f, 150f, 20f), scene.quad(rgb(0x10102)).bounds)
        assertEquals(10, scene.quads().size)
        assertEquals(1, list.rows[0].renders)
        window.dispose()
    }

    @Test
    fun aRowThatChangesOutOfSightShowsTheChangeWhenScrolledTo() {
        val rows = List(20) { index -> CountingView { div { h(40.px); bg(rgb(0x10000 * value + 0x100 + index)); onClick { value++ } } } }
        val root = CountingView {
            div {
                div {
                    size(100.px); overflowYScroll()
                    for (row in rows) child(row)
                }
            }
        }
        val (window, _) = open(root)
        // Row 10 is far below the clip; it was left out of the scene and changes there.
        rows[10].value = 1
        window.redraw()
        assertTrue(window.scroll(10f, 10f, 0f, 400f))
        val scene = window.redraw()
        assertEquals(Rect(0f, 0f, 100f, 40f), scene.quad(rgb(0x1010A)).bounds)
        window.click(10f, 10f)
        assertEquals(2, rows[10].value)
        // And a visible row next to it still paints around the change.
        rows[11].value = 1
        assertEquals(Rect(0f, 40f, 100f, 40f), window.redraw().quad(rgb(0x1010B)).bounds)
        assertEquals(1, root.renders)
        window.dispose()
    }

    // -----------------------------------------------------------------------------------------
    // Semantics (M8)
    // -----------------------------------------------------------------------------------------

    @Test
    fun theSemanticsTreeReadsRolesLabelsAndLooseTexts() {
        val (window, _, _) = window {
            div {
                sizeFull()
                text("Settings") { role(Role.Heading) }
                div { h(20.px); onClick { count++ }; text("Save"); text("now") }
                div { h(20.px); onClick {}; label("Close"); text("×") }
                div { h(20.px); role(Role.Checkbox); checked(true); text("Agree") }
                div {
                    h(40.px); overflowYScroll()
                    text("Inside")
                    div { h(30.px); onClick {}; text("Deep") }
                }
                textInput(text, { text = it }) { w(80.px); placeholder("Name") }
            }
        }
        assertEquals(
            """
            Heading "Settings"
            Button "Save now"
            Button "Close"
            Checkbox "Agree" checked
            ScrollView
              Text "Inside"
              Button "Deep"
            TextField "Name" value=""
            """.trimIndent() + "\n",
            window.semantics().dump(),
        )
        val save = window.semantics().find("Save now")!!
        assertEquals(Rect(0f, window.semantics().find("Settings")!!.bounds.bottom, 200f, 20f), save.bounds)
        assertEquals(setOf(AccessibilityAction.Default), save.actions)
    }

    @Test
    fun aButtonReadsTheLabelsOfWhatOnlyShowsInItButNotOfWhatTakesInput() {
        val (window, _, _) = window {
            div {
                sizeFull()
                div {
                    h(20.px); onClick {}; text("Inbox")
                    // A badge: a node of its own outside, a part of the button's label inside.
                    div { role(Role.Text); label("3 unread"); text("3") }
                    div { onClick {}; label("Mark all read") }
                }
            }
        }
        assertEquals("Button \"Inbox 3 unread\"\nButton \"Mark all read\"\n", window.semantics().dump())
    }

    @Test
    fun aControlInsideAButtonIsReadAfterItAndCanBePressed() {
        var closed = 0
        val (window, view, _) = window {
            div {
                sizeFull()
                div {
                    h(20.px); role(Role.Tab); label("App.kt"); onClick { count++ }
                    text("App.kt")
                    div { size(10.px); role(Role.Button); label("Close App.kt"); onClick { closed++ } }
                }
                // A settings row: its switch says only whether it is on.
                div {
                    h(20.px); onClick { count += 10 }
                    text("Bluetooth")
                    div { size(10.px); role(Role.Switch); checked(true); onClick { closed += 10 } }
                }
                // A checkbox's box takes the click for the row and has nothing to say.
                div {
                    h(20.px); role(Role.Checkbox); checked(false); onAccessibilityAction(AccessibilityAction.Default) {}
                    div { size(10.px); onClick {} }
                    text("Agree")
                }
            }
        }
        val tree = window.semantics()
        assertEquals(
            """
            Tab "App.kt"
            Button "Close App.kt"
            Button "Bluetooth"
            Switch "Bluetooth" checked
            Checkbox "Agree" unchecked
            """.trimIndent() + "\n",
            tree.dump(),
        )
        assertTrue(window.performAccessibilityAction(tree.find("Close App.kt")!!.id, AccessibilityAction.Default))
        assertTrue(window.performAccessibilityAction(tree.nodes.single { it.role == Role.Switch }.id, AccessibilityAction.Default))
        assertEquals(11, closed)
        assertEquals(0, view.count, "what is around them was not pressed")
    }

    @Test
    fun aControlIsFoundDeepInsideAButtonButNotInWhatIsOnlyText() {
        val (window, _, _) = window {
            div {
                sizeFull()
                div {
                    h(20.px); onClick {}
                    text("Ada")
                    div {
                        label("2 reactions")
                        text("2")
                        div { size(10.px); onClick {}; label("React") }
                    }
                }
                // Each character takes a click, to put the caret there.
                div {
                    h(20.px); onClick {}
                    div {
                        role(Role.Text); label("1+2")
                        for (char in "1+2") div { size(10.px); onClick {}; text(char.toString()) }
                    }
                }
            }
        }
        assertEquals(
            """
            Button "Ada 2 reactions"
            Button "React"
            Button "1+2"
            """.trimIndent() + "\n",
            window.semantics().dump(),
        )
    }

    @Test
    fun aPageThatClosesWhenClickedBesideItsCardHidesNothingOnTheCard() {
        val (window, view, _) = window {
            div {
                sizeFull(); onClick { count = -1 }
                div {
                    // Only so that a click between its parts does not close it.
                    w(100.px); onClick {}
                    textInput(text, { text = it }) { w(80.px); h(20.px); placeholder("Name") }
                    div {
                        h(20.px); overflowYScroll()
                        div { h(20.px); onClick { count++ }; text("Mail") }
                        div { h(20.px); onClick { count++ }; text("Maps") }
                    }
                }
            }
        }
        val tree = window.semantics()
        assertEquals(
            """
            None
              None
                TextField "Name" value=""
                ScrollView
                  Button "Mail"
                  Button "Maps"
            """.trimIndent() + "\n",
            tree.dump(),
        )
        assertTrue(window.performAccessibilityAction(tree.find("Maps")!!.id, AccessibilityAction.Default))
        assertEquals(1, view.count)
    }

    @Test
    fun aScreenReaderPressesScrollsAndTypesThroughTheTree() {
        val (window, view, _) = window {
            div {
                sizeFull()
                div { h(20.px); onClick { count++ }; text("Add") }
                div {
                    id("list"); h(40.px); overflowYScroll()
                    for (i in 0 until 10) div { h(20.px); onClick {}; text("Row $i") }
                }
                textInput(text, { text = it }) { w(80.px) }
            }
        }
        val tree = window.semantics()
        assertTrue(window.performAccessibilityAction(tree.find("Add")!!.id, AccessibilityAction.Default))
        assertEquals(1, view.count)

        val list = tree.nodes.single { it.role == Role.ScrollView }
        assertEquals(setOf(AccessibilityAction.ScrollForward), list.actions)
        assertTrue(window.performAccessibilityAction(list.id, AccessibilityAction.ScrollForward))
        window.redraw()
        // 0.8 of the 40 px it shows.
        assertEquals(Rect(0f, 20f + 40f - 32f, 200f, 20f), window.semantics().find("Row 2")!!.bounds)
        assertTrue(list.id == window.semantics().nodes.single { it.role == Role.ScrollView }.id, "the id stays")

        val field = window.semantics().nodes.single { it.role == Role.TextField }
        assertTrue(field.editable)
        assertTrue(window.setTextFromAccessibility(field.id, "hello"))
        assertEquals("hello", view.text)
        assertTrue(window.focusAccessibilityNode(field.id))
        window.redraw()
        assertTrue(window.semantics().node(field.id)!!.focused)
        assertFalse(window.performAccessibilityAction(12345, AccessibilityAction.Default))
    }

    @Test
    fun aTextFieldTellsAScreenReaderItsSelectionAndWhereItsCharactersAre() {
        val (window, _, _) = window {
            div {
                p(10.px)
                textInput("hello world", {}) { w(150.px); px(4.px) }
            }
        }
        val updates = ArrayList<SemanticsUpdate>()
        window.onSemanticsChanged = { updates.add(it) }
        window.redraw()
        val field = window.semantics().nodes.single { it.role == Role.TextField }
        val text = field.text!!
        assertEquals(11, text.selectionFocus, "the caret starts at the end")
        assertEquals(14f, text.caretX(0), "inside the field's padding")
        assertEquals(field.bounds.y, text.line.y, 2f)
        val advance = text.caretX(1) - text.caretX(0)
        assertTrue(advance > 0f)
        assertEquals(text.caretX(0) + 11 * advance, text.caretX(11), 0.01f)
        assertEquals(11 * advance, text.line.width, 0.01f)

        updates.clear()
        assertTrue(window.setTextSelectionFromAccessibility(field.id, 6, 11))
        window.redraw()
        val selected = window.semantics().node(field.id)!!.text!!
        assertEquals(6, selected.selectionAnchor)
        assertEquals(11, selected.selectionFocus)
        assertTrue(updates.any { field.id in it.changed }, "a moved caret is news for the screen reader")
        assertFalse(window.setTextSelectionFromAccessibility(12345, 0, 0))
    }

    @Test
    fun anElementThatDrawsItsOwnTextGivesItLineByLine() {
        val chosen = ArrayList<Pair<Int, Int>>()
        val typed = ArrayList<String>()
        val (window, _, _) = window {
            div {
                p(10.px)
                div {
                    h(40.px); w(100.px); focusable(); label("Code")
                    // Two lines of 8 px wide characters, 20 px apart, the caret after "c".
                    accessibilityText {
                        AccessibilityText(
                            "ab\ncd", 4, 4,
                            floatArrayOf(0f, 8f, 16f, 0f, 8f, 16f), intArrayOf(0, 3), floatArrayOf(0f, 20f, 20f, 20f),
                        )
                    }
                    onAccessibilitySelect { anchor, focus -> chosen.add(anchor to focus) }
                    onAccessibilitySetText { typed.add(it) }
                }
            }
        }
        val code = window.semantics().find("Code")!!
        assertEquals(Role.TextField, code.role, "a drawn text is a text field")
        assertEquals("ab\ncd", code.value)
        assertTrue(code.editable)
        val text = code.text!!
        assertEquals(2, text.lineCount)
        assertEquals(3, text.lineStart(1))
        assertEquals(3, text.lineEnd(0), "a line ends after its line break")
        assertEquals(1, text.lineOf(4))
        assertEquals(0, text.lineOf(2))
        // Placed in the element's box, which the padding moved.
        assertEquals(Rect(10f, 30f, 16f, 20f), text.lineBounds(1))
        assertEquals(18f, text.caretX(4))
        assertEquals(Rect(10f, 10f, 16f, 40f), text.line)

        assertTrue(window.setTextSelectionFromAccessibility(code.id, 3, 5))
        assertEquals(listOf(3 to 5), chosen)
        assertTrue(window.setTextFromAccessibility(code.id, "xy"))
        assertEquals(listOf("xy"), typed)
    }

    @Test
    fun aFocusedListLendsItsFocusToTheSelectedRow() {
        val (window, _, _) = window {
            div {
                sizeFull()
                div {
                    id("tree"); focusable(); role(Role.Tree)
                    div { h(20.px); role(Role.TreeItem); level(1); expanded(true); text("src") }
                    div { h(20.px); role(Role.TreeItem); level(2); selected(true); text("Main.kt") }
                }
            }
        }
        assertEquals(
            """
            Tree
              TreeItem "src" expanded level=1
              TreeItem "Main.kt" selected level=2
            """.trimIndent() + "\n",
            window.semantics().dump(),
        )
        window.click("tree")
        window.redraw()
        val tree = window.semantics()
        assertFalse(tree.nodes.first { it.role == Role.Tree }.focused, "the keys go to the tree, the screen reader to its row")
        assertTrue(tree.find("Main.kt")!!.focused)
        assertFalse(tree.find("src")!!.focused)
    }

    @Test
    fun aScreenReaderScrollsALooseTextIntoView() {
        val (window, _, _) = window {
            div {
                div {
                    col(); h(60.px); overflowYScroll()
                    for (i in 0 until 10) text("Line $i") { h(20.px) }
                }
            }
        }
        val line = window.semantics().find("Line 7")!!
        assertTrue(line.visibleBounds.isEmpty)
        assertTrue(window.showAccessibilityNode(line.id))
        window.redraw()
        val shown = window.semantics().node(line.id)!!
        assertEquals(shown.bounds, shown.visibleBounds, "the whole line is in view")
        assertFalse(window.showAccessibilityNode(12345))
    }

    @Test
    fun aHostHearsWhatChangedAfterEachFrame() {
        val rows = List(5) { index -> CountingView { div { h(20.px); onClick { value++ }; text("Row $index: $value") } } }
        val root = CountingView { div { for (row in rows) child(row) } }
        val (window, _) = open(root)
        val updates = ArrayList<SemanticsUpdate>()
        window.onSemanticsChanged = { updates.add(it) }
        window.redraw()
        assertEquals(1, updates.size)
        assertTrue(updates[0].structure)
        val third = window.semantics().find("Row 2: 0")!!.id

        // Only one row changes; the others are reused, and still in the tree.
        rows[2].value = 1
        window.redraw()
        assertEquals(2, updates.size)
        assertEquals(listOf(third), updates[1].changed)
        assertFalse(updates[1].structure)
        assertEquals(5, window.semantics().nodes.size)
        assertEquals("Row 2: 1", window.semantics().node(third)!!.label)

        // A frame without a change tells nothing.
        window.redraw()
        assertEquals(2, updates.size)
        window.dispose()
    }

    @Test
    fun aCachedViewFollowsWhenItIsMoved() {
        val red = rgb(0xFF0000)
        val moved = CountingView { div { size(30.px); bg(red); onClick { value++ } } }
        val root = CountingView {
            div {
                div { w(30.px); h((10 + 10 * value).px) }
                child(moved)
            }
        }
        val (window, _) = open(root)
        assertEquals(10f, window.redraw().quad(red).bounds.y)

        root.value = 2
        assertEquals(30f, window.redraw().quad(red).bounds.y)
        assertEquals(1, moved.renders)

        // Input goes to where the view is now.
        window.click(5f, 15f)
        assertEquals(0, moved.value)
        window.click(5f, 35f)
        assertEquals(1, moved.value)
        window.dispose()
    }

    @Test
    fun aCachedViewMovedByAFractionOfAPixelIsPaintedAgainWithoutRendering() {
        val red = rgb(0xFF0000)
        val moved = CountingView { div { size(30.px); bg(red) } }
        val root = CountingView {
            div {
                div { h((10f + 0.5f * value).px) }
                child(moved)
            }
        }
        val (window, _) = open(root)
        root.value = 1
        // 10.5 snaps to 11, as it does when the view is painted from scratch.
        assertEquals(Rect(0f, 11f, 30f, 30f), window.redraw().quad(red).bounds)
        assertEquals(1, moved.renders)
        window.dispose()
    }

    @Test
    fun aCachedViewIsLaidOutAgainWhenItsSpaceChanges() {
        val red = rgb(0xFF0000)
        val flexible = CountingView { div { flex1(); h(10.px); bg(red) } }
        val root = CountingView {
            div {
                div {
                    row(); w(100.px)
                    div { w((20 * (1 + value)).px); h(10.px) }
                    child(flexible)
                }
            }
        }
        val (window, _) = open(root)
        assertEquals(Rect(20f, 0f, 80f, 10f), window.redraw().quad(red).bounds)
        root.value = 1
        assertEquals(Rect(40f, 0f, 60f, 10f), window.redraw().quad(red).bounds)
        assertEquals(1, flexible.renders)
        window.dispose()
    }

    @Test
    fun elementStateOfACachedViewSurvivesFramesThatDoNotVisitIt() {
        val list = CountingView {
            div {
                size(100.px); overflowYScroll()
                for (i in 0 until 10) div { h(40.px); bg(rgb(0x100 + i)) }
            }
        }
        val other = CountingView { div { size(10.px); bg(rgb(0x200 + value)) } }
        val (window, _) = open(CountingView { div { child(list); child(other) } })

        assertTrue(window.scroll(10f, 10f, 0f, 60f))
        assertEquals(-60f, window.redraw().quad(rgb(0x100)).bounds.y)
        repeat(5) {
            other.value++
            window.redraw()
        }
        assertEquals(-60f, window.redraw().quad(rgb(0x100)).bounds.y)
        assertEquals(1, list.renders, "scrolling lays out and paints, it does not render")
        window.dispose()
    }

    @Test
    fun cachedViewsOutsideTheClipAreLeftOutOfTheSceneAndComeBack() {
        val rows = List(10) { index -> CountingView { div { h(40.px); bg(rgb(0x100 + index)); onClick { value++ } } } }
        val root = CountingView {
            div {
                div {
                    size(100.px); overflowYScroll()
                    for (row in rows) child(row)
                }
            }
        }
        val (window, _) = open(root)
        fun fills(scene: Scene) = scene.quads().map { it.fill }.filter { fill -> rows.indices.any { fill == rgb(0x100 + it) } }

        assertTrue(window.scroll(10f, 10f, 0f, 60f))
        // Rows 1 to 3 are in view; row 4 starts exactly at the lower edge and is kept to be safe.
        assertEquals((1..4).map { rgb(0x100 + it) }, fills(window.redraw()))
        assertEquals(10, rows.sumOf { it.renders })

        // A row that is not drawn still takes input once it is back.
        assertTrue(window.scroll(10f, 10f, 0f, -60f))
        val back = window.redraw()
        assertEquals(0f, back.quad(rgb(0x100)).bounds.y)
        window.click(10f, 10f)
        assertEquals(1, rows[0].value)
        assertEquals(10, rows.sumOf { it.renders })
        window.dispose()
    }

    @Test
    fun aTextInputInAMovedCachedViewPlacesTheCaretWhereItWasClicked() {
        val field = TestView { div { textInput(text, { text = it }) { w(150.px) } } }
        field.text = "hello"
        val root = CountingView {
            div {
                row()
                div { w((20 * value).px); h(10.px) }
                child(field)
            }
        }
        val (window, _) = open(root)
        root.value = 1
        window.redraw()
        // Characters are 8.4 px wide here and the field now starts at x = 20.
        window.click(20f + 2 * 8.4f + 1f, 5f)
        window.textInput("X")
        assertEquals("heXllo", field.text)
        window.dispose()
    }

    @Test
    fun aViewPaintedWhileViewsInsideItWereClippedShowsThemOnceItScrolls() {
        val rows = List(10) { index -> CountingView { div { h(40.px); bg(rgb(0x100 + index)) } } }
        val section = CountingView {
            div {
                div { h(10.px); bg(rgb(0x300 + value)) }
                for (row in rows) child(row)
            }
        }
        val (window, _) = open(CountingView { div { div { size(100.px); overflowYScroll(); child(section) } } })
        fun shown(scene: Scene) = rows.indices.filter { index -> scene.quads().any { it.fill == rgb(0x100 + index) } }

        // The section renders with only its first rows in view, the others are left out.
        section.value = 1
        assertEquals(listOf(0, 1, 2), shown(window.redraw()))

        // Scrolling moves the section as a whole. What it painted then lacks the rows that
        // are in view now (row i spans 10 + 40 i to 50 + 40 i, the view shows 200 to 300).
        assertTrue(window.scroll(10f, 10f, 0f, 200f))
        val scrolled = window.redraw()
        assertEquals(listOf(4, 5, 6, 7), shown(scrolled))
        assertEquals(-30f, scrolled.quad(rgb(0x104)).bounds.y)
        assertEquals(10, rows.sumOf { it.renders })
        assertEquals(2, section.renders)

        // Scrolled back, the first rows are there again.
        assertTrue(window.scroll(10f, 10f, 0f, -200f))
        assertEquals(listOf(0, 1, 2), shown(window.redraw()))
        assertEquals(10, rows.sumOf { it.renders })
        window.dispose()
    }

    @Test
    fun aViewPaintedWhileAViewInsideItWasOffScreenShowsItOnceItMovesUp() {
        val red = rgb(0xFF0000)
        val inner = CountingView { div { size(20.px); bg(red) } }
        val section = CountingView {
            div {
                div { h(10.px); bg(rgb(0x300 + value)) }
                child(inner)
            }
        }
        val root = CountingView {
            div {
                div { h((300 - 250 * value).px) }
                child(section)
            }
        }
        val (window, _) = open(root)
        // The section renders again while the inner view is below the 200 px of the window.
        section.value = 1
        assertEquals(0, window.redraw().quads().count { it.fill == red })
        root.value = 1
        assertEquals(Rect(0f, 60f, 20f, 20f), window.redraw().quad(red).bounds)
        assertEquals(1, inner.renders)
        window.dispose()
    }

    @Test
    fun theSameViewTwiceUnderOneElementIsLaidOutTwice() {
        val red = rgb(0xFF0000)
        val twice = CountingView { div { size(20.px); bg(rgb(0xFF0000 + value)) } }
        val root = CountingView { div { child(twice); child(twice) } }
        val (window, _) = open(root)
        fun positions(scene: Scene) = scene.quads().map { it.bounds.y }
        assertEquals(listOf(0f, 20f), positions(window.redraw()))
        root.value = 1
        assertEquals(listOf(0f, 20f), positions(window.redraw()))
        twice.value = 1
        val scene = window.redraw()
        assertEquals(listOf(0f, 20f), positions(scene))
        assertTrue(scene.quads().all { it.fill == rgb(0xFF0001) })
        assertTrue(red != rgb(0xFF0001))
        window.dispose()
    }

    @Test
    fun aCacheDoesNotHoldOnToTheCacheAroundIt() {
        val row = CountingView { div { size(10.px) } }
        val sibling = CountingView { div { size(10.px); bg(rgb(value)) } }
        val (window, _) = open(CountingView { div { child(row); child(sibling) } })
        repeat(3) {
            sibling.value++
            window.redraw()
        }
        assertEquals(null, row.cache?.outer)
        assertEquals(null, sibling.cache?.outer)
        window.dispose()
    }

    @Test
    fun aPaintThatThrowsIsNotKeptAsThePictureOfTheView() {
        val red = rgb(0xFF0000)
        var fail = true
        val painter = CountingView {
            div {
                div { size(10.px); bg(Color.Black) }
                canvas({ size(20.px) }) {
                    if (fail) throw IllegalStateException("not ready")
                    quad(Rect(0f, 0f, 20f, 20f), red)
                }
            }
        }
        val host = FakeHost()
        val window = Window(host, CountingView { div { child(painter) } })
        assertTrue(runCatching { window.draw(200f, 200f) }.isFailure)
        fail = false
        assertEquals(Rect(0f, 10f, 20f, 20f), window.draw(200f, 200f).quad(red).bounds)
        window.dispose()
    }

    // -----------------------------------------------------------------------------------------
    // Canvases that move by themselves
    // -----------------------------------------------------------------------------------------

    @Test
    fun aCanvasThatAsksForALaterFrameIsPaintedThenAndNotBefore() {
        var paints = 0
        val clouds = CountingView {
            canvas({ size(20.px) }) {
                paints++
                quad(Rect(0f, 0f, 20f, 20f), rgb(paints))
                nextFrame(40)
            }
        }
        val host = FakeHost()
        val window = Window(host, CountingView { div { child(clouds) } })
        fun frame(millis: Long): Scene {
            window.testNanos = millis * 1_000_000L
            return window.draw(200f, 200f, timeNanos = millis * 1_000_000L)
        }
        frame(1000)
        assertEquals(1, paints)
        // Asked of the host once, a little early, since a frame comes with the next refresh.
        assertEquals(listOf(36L), host.laterFrames)
        val asked = host.frames
        // A frame that comes sooner, for something else, shows the canvas as it was painted.
        assertEquals(rgb(1), frame(1016).quads().single().fill)
        assertEquals(1, paints)
        assertEquals(listOf(36L), host.laterFrames, "the frame is asked for already")
        assertEquals(asked, host.frames, "and no frame at once")
        // The frame it waited for paints it again, and it asks for the one after.
        assertEquals(rgb(2), frame(1040).quads().single().fill)
        assertEquals(2, paints)
        assertEquals(listOf(36L, 36L), host.laterFrames)
        assertEquals(1, clouds.renders, "painted again, not rendered")
        window.dispose()
    }

    @Test
    fun aCanvasThatAsksForAFrameInAFewMillisecondsGetsTheNextOne() {
        for (delay in 0L..6L) {
            val host = FakeHost()
            val window = Window(host, CountingView { div { canvas({ size(20.px) }) { nextFrame(delay) } } })
            window.testNanos = 1_000_000_000L
            window.draw(200f, 200f, timeNanos = 1_000_000_000L)
            val asked = host.frames + host.laterFrames.size
            window.testNanos = 1_016_000_000L
            window.draw(200f, 200f, timeNanos = 1_016_000_000L)
            assertTrue(host.frames + host.laterFrames.size > asked, "in $delay ms: it would stand still")
            window.dispose()
        }
    }

    @Test
    fun aLaterFrameThatComesAMomentEarlyStillPaintsTheCanvas() {
        var paints = 0
        val clouds = CountingView {
            canvas({ size(20.px) }) {
                paints++
                quad(Rect(0f, 0f, 20f, 20f), rgb(paints))
                nextFrame(33)
            }
        }
        val host = FakeHost()
        val window = Window(host, CountingView { div { child(clouds) } })
        // A frame at a time, and how long it took until the window asks for the next.
        fun frame(micros: Long, took: Long = 0) {
            window.testNanos = (micros + took) * 1_000L
            window.draw(200f, 200f, timeNanos = micros * 1_000L)
        }
        frame(1_000_000)
        assertEquals(listOf(29L), host.laterFrames)
        // A timer counts whole milliseconds and a browser's may fire a little before its time:
        // the frame it brings is the one that was asked for, 0.3 ms early or not. Were it
        // taken as too early, no other would be asked for and the canvas would stand still.
        frame(1_028_700, took = 400)
        assertEquals(2, paints)
        // 28.6 ms are left then, and all of them are waited for: 29, not 28.
        assertEquals(listOf(29L, 29L), host.laterFrames)
        // A frame well before its time shows the canvas as it was, and the one asked for still comes.
        frame(1_045_000)
        assertEquals(2, paints)
        assertEquals(2, host.laterFrames.size)
        frame(1_057_700)
        assertEquals(3, paints)
        window.dispose()
    }

    @Test
    fun onACalmScreenTheTimerLeavesRoomForTheRefreshItAimsAt() {
        var paints = 0
        var every = 33L
        val clouds = CountingView {
            canvas({ size(20.px) }) {
                paints++
                quad(Rect(0f, 0f, 20f, 20f), rgb(paints))
                nextFrame(every)
            }
        }
        val host = FakeHost()
        val window = Window(host, CountingView { div { child(clouds) } })
        fun frame(millis: Long) {
            window.testNanos = millis * 1_000_000L
            window.draw(200f, 200f, timeNanos = millis * 1_000_000L)
        }
        // 30 pictures a second at 30 Hz: 4 ms before a refresh, a busy phone's timer missed it.
        window.calmRefreshNanos = 33_333_333L
        frame(1_000)
        frame(1_033)
        assertEquals(listOf(17L, 17L), host.laterFrames)
        assertEquals(2, paints)
        // 24 at 48 Hz: between the refresh meant and the one before it, which paints nothing.
        window.calmRefreshNanos = 20_833_333L
        every = 41L
        frame(1_066)
        assertEquals(31L, host.laterFrames.last())
        frame(1_087)
        assertEquals(3, paints)
        frame(1_108)
        assertEquals(4, paints)
        // A screen that is fast again has its next refresh soon.
        window.calmRefreshNanos = 0L
        frame(1_150)
        assertEquals(37L, host.laterFrames.last())
        window.dispose()
    }

    @Test
    fun aCanvasOutOfSightAsksForNoFrameAndMovesOnOnceItIsSeen() {
        var paints = 0
        var seen = false
        // One that moves with every frame, and one that moves slowly.
        for (delay in listOf(0L, 40L)) {
            paints = 0
            val spinner = CountingView {
                canvas({ h(20.px) }) {
                    paints++
                    seen = inSight
                    quad(Rect(0f, 0f, 20f, 20f), rgb(0xAA0000))
                    if (delay == 0L) nextFrame() else nextFrame(delay)
                }
            }
            val host = FakeHost()
            val root = CountingView {
                div {
                    div {
                        size(100.px); overflowYScroll()
                        div { h(300.px); flexNone() }
                        child(spinner)
                    }
                }
            }
            val window = Window(host, root)
            var now = 0L
            fun frame(): Scene {
                now += 16
                window.testNanos = now * 1_000_000L
                return window.draw(200f, 200f, timeNanos = now * 1_000_000L)
            }
            frame()
            assertFalse(seen, "300 px down in a box of 100")
            assertEquals(1, paints)
            val asked = host.frames
            frame()
            assertEquals(asked, host.frames, "no frame for what nobody sees")
            assertEquals(emptyList<Long>(), host.laterFrames)
            // A frame that comes anyway looks at it again: scrolled to, it is in sight and moves.
            assertTrue(window.scroll(10f, 10f, 0f, 300f))
            val scene = frame()
            assertTrue(seen)
            assertEquals(Rect(0f, 80f, 20f, 20f), scene.quad(rgb(0xAA0000)).bounds)
            if (delay == 0L) assertTrue(host.frames > asked, "it asks for the next frame")
            else assertEquals(listOf(36L), host.laterFrames)
            // Scrolled away again, it rests, the slow one after the frame it had asked for.
            assertTrue(window.scroll(10f, 10f, 0f, -300f))
            repeat(3) { frame() }
            assertFalse(seen)
            val resting = host.frames
            val later = host.laterFrames.size
            frame()
            assertEquals(resting, host.frames)
            assertEquals(later, host.laterFrames.size)
            window.dispose()
        }
    }

    @Test
    fun theWindowKnowsHowFarApartItsFramesAreWhileOnlySlowCanvasesMove() {
        var fast = false
        var every = 33L
        val sea = CountingView {
            canvas({ size(20.px) }) { quad(Rect(0f, 0f, 20f, 20f), rgb(0x0000AA)); if (fast) nextFrame() else nextFrame(every) }
        }
        val clouds = CountingView { canvas({ size(20.px) }) { quad(Rect(0f, 0f, 20f, 20f), rgb(0xAAAAAA)); nextFrame(50) } }
        val list = CountingView { div { h(20.px) } }
        val window = Window(FakeHost(), CountingView { div { child(sea); child(clouds); child(list) } })
        var now = 1000L
        fun pace(after: Long = 34): Long {
            now += after
            window.testNanos = now * 1_000_000L
            window.draw(200f, 200f, timeNanos = now * 1_000_000L)
            return window.paceNanos / 1_000_000L
        }
        pace()
        assertEquals(33L, pace(), "the faster of the two")
        assertEquals(33L, pace(16), "also in a frame that came for nothing")
        // A finger that drags a list has a frame drawn for each of its moves, and asks for none after.
        repeat(3) {
            list.value++
            assertEquals(0L, pace(8), "something else changed")
        }
        assertEquals(33L, pace())
        fast = true
        assertEquals(0L, pace(), "as fast as the screen can")
        assertEquals(0L, pace(8))
        fast = false
        every = 100L
        pace(8)
        assertEquals(50L, pace(100), "the other is the faster one now")
        window.dispose()

        val still = Window(FakeHost(), CountingView { div { size(20.px) } })
        still.draw(200f, 200f)
        assertEquals(0L, still.paceNanos, "nothing moves")
        still.dispose()
    }

    @Test
    fun onlyFrameRatesThatGoEvenlyIntoAScreenAreAskedFor() {
        fun rate(millis: Long) = steadyFrameRate(millis * 1_000_000L)
        assertEquals(listOf(30, 30, 20, 15, 12, 10), listOf(33L, 34L, 50L, 66L, 83L, 100L).map(::rate))
        // None at all, every frame of a screen, 24 a second, once a second.
        for (millis in listOf(0L, 8L, 16L, 40L, 41L, 42L, 500L, 1000L)) assertEquals(0, rate(millis), "$millis ms")
    }

    @Test
    fun aCalmScreenRefreshesAsSeldomAsThePictureAllows() {
        val phone = floatArrayOf(120f, 96f, 60f, 48f, 30f, 24f, 10f)
        fun rate(millis: Long, rates: FloatArray = phone) = calmRefreshRate(millis * 1_000_000L, rates)
        assertEquals(listOf(30f, 60f, 48f, 48f, 48f), listOf(33L, 50L, 41L, 42L, 83L).map(::rate))
        assertEquals(60f, rate(33, floatArrayOf(60f, 90f, 120f)))
        assertEquals(59.94f, rate(33, floatArrayOf(119.88f, 59.94f)), "a screen that is a little off")
        assertEquals(0f, rate(41, floatArrayOf(60f, 120f)), "24 a second need the fast one")
        assertEquals(0f, rate(33, floatArrayOf(60f)), "nothing slower to ask for")
        assertEquals(0f, rate(0))
    }

    @Test
    fun aScreenIsCalmOnceOnlyASlowCanvasMovedForAWhile() {
        val calm = CalmScreen()
        var now = 0L
        fun frames(count: Int, pace: Long = 33L, touched: Boolean = false): Long {
            repeat(count) {
                now += if (pace == 0L) 8L else pace
                val before = calm.paceNanos
                assertEquals(calm.frame(pace * 1_000_000L, now * 1_000_000L, touched), calm.paceNanos != before)
            }
            return calm.paceNanos / 1_000_000L
        }
        assertEquals(0L, frames(20), "not at once")
        assertEquals(33L, frames(20))
        assertEquals(33L, frames(1, pace = 0L), "a clock shows its next minute")
        assertEquals(33L, frames(1))
        assertEquals(0L, frames(2, pace = 0L), "something moves")
        assertEquals(0L, frames(20))
        assertEquals(33L, frames(20))
        assertEquals(0L, frames(1, touched = true))
        assertEquals(0L, frames(60, touched = true), "a finger that rests")
        assertEquals(33L, frames(40))
        assertTrue(calm.stop())
        assertFalse(calm.stop())
        assertEquals(0L, frames(20))
    }

    @Test
    fun aCanvasThatMovesByItselfDoesNotHaveTheSemanticsBuiltAgain() {
        // A screen reader is told about the frame after each one while a host listens. A sky of
        // drifting clouds paints 24 frames a second in which nothing it could be told changes.
        var paints = 0
        val clouds = CountingView {
            canvas({ size(20.px) }) {
                paints++
                quad(Rect(0f, 0f, 20f, 20f), rgb(paints))
                nextFrame(40)
            }
        }
        val root = CountingView {
            div {
                div { h(20.px); w(100.px); focusable(); label("Day $value") }
                child(clouds)
            }
        }
        val window = Window(FakeHost(), root)
        val updates = ArrayList<SemanticsUpdate>()
        window.onSemanticsChanged = { updates.add(it) }
        var now = 1000L
        fun frame(after: Long) {
            now += after
            window.testNanos = now * 1_000_000L
            window.draw(200f, 200f, timeNanos = now * 1_000_000L)
        }
        frame(0)
        val first = window.semantics()
        assertEquals("Day 0", first.nodes.single { it.focusable }.label)
        assertEquals(1, updates.size, "the first tree is news")
        // The canvas's own frames: painted anew, and the tree is the one that was built.
        repeat(5) { frame(40) }
        assertEquals(6, paints)
        assertSame(first, window.semantics())
        assertEquals(1, updates.size)
        // Something a screen reader is told about changes, in a frame of the canvas or between two.
        root.value = 1
        frame(40)
        val second = window.semantics()
        assertEquals("Day 1", second.nodes.single { it.focusable }.label)
        assertEquals(2, updates.size)
        frame(40)
        assertSame(second, window.semantics())
        root.value = 2
        frame(16)
        assertEquals("Day 2", window.semantics().nodes.single { it.focusable }.label)
        assertEquals(3, updates.size)
        // A new size moves what it tells of, whatever else the frame did.
        frame(40)
        val before = window.semantics()
        now += 40
        window.testNanos = now * 1_000_000L
        window.draw(300f, 200f, timeNanos = now * 1_000_000L)
        assertNotSame(before, window.semantics())
        window.dispose()
    }

    // -----------------------------------------------------------------------------------------
    // Scrolling into view and scrollbars (roadmap I2)
    // -----------------------------------------------------------------------------------------

    /** A 100 px tall list of ten 40 px rows that take focus, coloured rgb(0) to rgb(9). */
    private fun TestView.focusableRows(): Element = div {
        div {
            size(100.px); overflowYScroll()
            for (i in 0 until 10) div { h(40.px); bg(rgb(i)); focusable(); onClick { log.add("row $i") } }
        }
    }

    @Test
    fun tabScrollsTheFocusedElementIntoView() {
        val (window, _, _) = window { focusableRows() }
        fun rowY(i: Int) = window.redraw().quad(rgb(i)).bounds.y
        repeat(4) { window.keyDown(Keys.Tab) }
        // Row 3 spans 120 to 160: scrolled just far enough that it ends 8 px (the margin) above
        // the list's bottom.
        assertEquals(52f, rowY(3))
        // In view with its margin: nothing moves.
        window.keyDown(Keys.Tab, Modifiers(shift = true))
        assertEquals(12f, rowY(2))
        window.keyDown(Keys.Tab, Modifiers(shift = true))
        window.keyDown(Keys.Tab, Modifiers(shift = true))
        assertEquals(0f, rowY(0))
    }

    @Test
    fun scrollPaddingKeepsWhatIsRevealedClearOfTheEdge() {
        val (window, _, _) = window {
            div {
                div {
                    size(100.px); overflowYScroll(); scrollPadding(bottom = 30.px)
                    for (i in 0 until 10) div { h(40.px); bg(rgb(i)); focusable() }
                }
            }
        }
        fun rowY(i: Int) = window.redraw().quad(rgb(i)).bounds.y
        repeat(2) { window.keyDown(Keys.Tab) }
        // Row 1 spans 40 to 80 and ends 8 px above 70, where the padding starts.
        assertEquals(22f, rowY(1))
    }

    // The fades at the feet of what scrolls, from the scene drawn last.
    private fun Scene.fades() = ops.filterIsInstance<DrawOp.Quad>().filter { it.fill is LinearGradient }

    @Test
    fun aFootFadesOutIntoThePageWhileThereIsMoreBelow() {
        val page = rgb(0x203040)
        val (window, _, _) = window {
            div {
                bg(page)
                div {
                    size(100.px); overflowYScroll(); fadeFoot(20.px)
                    for (i in 0 until 5) div { h(40.px); flexNone(); bg(rgb(i)) }
                }
            }
        }
        var fade = window.redraw().fades().single()
        assertEquals(Rect(0f, 80f, 100f, 20f), fade.bounds)
        val stops = (fade.fill as LinearGradient).stops
        assertEquals(page.withAlpha(0f), stops.first().color)
        // Closed at the foot, so that no edge is left there.
        assertEquals(page, stops.last().color)
        // 8 px before the end only those 8 are still to come, and it shrinks to them.
        window.scroll(10f, 10f, 0f, 92f)
        fade = window.redraw().fades().single()
        assertEquals(Rect(0f, 92f, 100f, 8f), fade.bounds)
        // At the end the last row stands there whole.
        window.scroll(10f, 10f, 0f, 1000f)
        assertTrue(window.redraw().fades().isEmpty())
    }

    @Test
    fun aFootHasNoFadeWhereNothingScrollsOrNoPlainColourIsBehind() {
        val (window, _, _) = window {
            div {
                div {
                    bg(rgb(0x203040)); size(100.px); overflowYScroll(); fadeFoot()
                    div { h(40.px); flexNone(); bg(rgb(1)) }
                }
                div {
                    size(100.px); overflowYScroll(); fadeFoot()
                    div { h(400.px); flexNone() }
                }
            }
        }
        assertTrue(window.redraw().fades().isEmpty())
    }

    @Test
    fun aListFadesAtItsFootToo() {
        val (window, _, _) = window {
            div {
                bg(rgb(0x203040))
                list(count = 50, estimatedHeight = 20.px, block = { size(100.px); fadeFoot() }) { i -> h(20.px); bg(rgb(i)) }
            }
        }
        window.redraw()
        assertEquals(Rect(0f, 76f, 100f, 24f), window.redraw().fades().single().bounds)
    }

    @Test
    fun whatIsRevealedStaysAboveTheFadeAtTheFoot() {
        val (window, _, _) = window {
            div {
                bg(rgb(0x203040))
                div {
                    size(100.px); overflowYScroll(); fadeFoot(30.px)
                    for (i in 0 until 10) div { h(40.px); bg(rgb(i)); focusable() }
                }
            }
        }
        repeat(2) { window.keyDown(Keys.Tab) }
        // As with a scrollPadding of 30: row 1 ends 8 px above where the fade begins.
        assertEquals(22f, window.redraw().quad(rgb(1)).bounds.y)
    }

    @Test
    fun focusByPressDoesNotScroll() {
        val (window, view, _) = window { focusableRows() }
        // Row 2 spans 80 to 120, so its upper half shows; scrolling it into view on the press
        // would move it away from under the pointer before the release.
        window.click(10f, 90f)
        assertEquals(80f, window.redraw().quad(rgb(2)).bounds.y)
        assertEquals(listOf("row 2"), view.log)
    }

    @Test
    fun aBoxMadeFromDivIsPaintedThroughItsOwnPaint() {
        // A plain box paints its children from numbers, without a Point and a Rect each. What
        // an app made from Div overrides `paint` and `paintOverlay`, and must still be asked.
        val box = OwnPaintDiv()
        val (window, _, _) = window {
            div {
                p(10.px)
                div { h(20.px) }
                div { add(box).apply { size(30.px); bg(rgb(0x123456)) } }
            }
        }
        val scene = window.redraw()
        assertEquals(Point(10f, 30f), box.origin)
        assertEquals(Rect(10f, 30f, 30f, 30f), box.overlay)
        assertEquals(Rect(10f, 30f, 30f, 30f), scene.quad(rgb(0x123456)).bounds)
    }

    @Test
    fun focusFromCodeScrollsIntoView() {
        var target: ElementId? = null
        val (window, _, _) = window {
            div {
                div {
                    size(100.px); overflowYScroll()
                    div { h(250.px) }
                    add(object : Div() {
                        override fun prepare(cx: Window) { target = elementId }
                    }).apply { h(30.px); bg(rgb(0xABCDEF)); focusable() }
                }
            }
        }
        window.focus(target!!)
        // The last thing in the list: it scrolls to its end, with no room left for the margin.
        assertEquals(70f, window.redraw().quad(rgb(0xABCDEF)).bounds.y)
    }

    @Test
    fun nestedContainersScrollInnerFirst() {
        val (window, _, _) = window {
            div {
                div {
                    size(100.px); overflowYScroll()
                    div { h(150.px) }
                    div {
                        h(60.px); overflowYScroll()
                        for (i in 0 until 5) div { h(40.px); bg(rgb(i)); focusable() }
                    }
                    div { h(150.px) }
                }
            }
        }
        repeat(5) { window.keyDown(Keys.Tab) }
        // The inner list scrolls to its end, which leaves no room for the margin (row 4 then
        // ends 210 down the outer content), and the outer list shows that with the margin.
        val row = window.redraw().quad(rgb(4)).bounds
        assertEquals(52f, row.y)
        assertEquals(92f, row.bottom)
    }

    /** A 100 px page holding a 60 px list of ten rows 150 px down, between two spacers. */
    private fun listInPage(): Element = div {
        div {
            size(100.px); overflowYScroll()
            div { h(150.px) }
            div {
                h(60.px); overflowYScroll()
                for (i in 0 until 10) div { h(40.px); bg(rgb(i)) }
            }
            div { h(150.px) }
        }
    }

    @Test
    fun aWheelGestureStaysWithThePageWhenAListScrollsUnderThePointer() {
        val (window, _, _) = window { listInPage() }
        window.testNanos = 0L
        fun rowY(i: Int) = window.redraw().quad(rgb(i)).bounds.y
        // The third step brings the list under the pointer; the fourth still moves the page.
        repeat(4) { assertTrue(window.scroll(10f, 20f, 0f, 40f)) }
        assertEquals(-10f, rowY(0))
        // Moving the pointer ends the gesture: the next one starts on the list.
        window.mouseMove(10f, 24f)
        window.mouseMove(10f, 40f)
        window.scroll(10f, 40f, 0f, 20f)
        assertEquals(10f, rowY(1))
        // A list at its end hands the rest of the gesture to the page around it.
        window.scroll(10f, 40f, 0f, -1000f)
        assertEquals(-10f, rowY(0))
        window.scroll(10f, 40f, 0f, -40f)
        assertEquals(30f, rowY(0))
        // After a pause the wheel starts over with what is under the pointer: the page here.
        window.testNanos = 600_000_000L
        window.scroll(10f, 10f, 0f, 20f)
        assertEquals(10f, rowY(0))
    }

    @Test
    fun aDragAndItsFlingStayWithThePageUntilTheNextTouch() {
        val (window, _, _) = window { listInPage() }
        window.testNanos = 0L
        fun rowY(i: Int) = window.redraw().quad(rgb(i)).bounds.y
        // The host scrolls at the point where the finger went down; a slow drag has pauses.
        window.mouseDown(10f, 20f, touch = true)
        window.cancelPress()
        repeat(4) {
            window.testNanos += 2_000_000_000L
            assertTrue(window.scroll(10f, 20f, 0f, 40f, touch = true))
        }
        assertEquals(-10f, rowY(0))
        window.mouseDown(10f, 20f, touch = true)
        window.cancelPress()
        window.scroll(10f, 20f, 0f, 20f, touch = true)
        assertEquals(10f, rowY(1))
    }

    /** A list with a field 150 px down, between two spacers, filling the window above the safe area. */
    private fun TestView.fieldInList(): Element = div {
        col(); h(200.px); pb(SystemAppearance.safeArea.bottom.px)
        div {
            grow(); basis(Px.Zero); overflowYScroll()
            div { h(150.px) }
            textInput(text, { text = it }) { w(80.px); h(20.px); bg(rgb(0xABCDEF)) }
            div { h(300.px) }
        }
    }

    @Test
    fun typingBringsTheCaretBackIntoView() {
        val (window, view, _) = window { fieldInList() }
        fun fieldY() = window.redraw().quad(rgb(0xABCDEF)).bounds.y
        window.click(10f, 160f)
        assertEquals(150f, fieldY())
        // Scrolled away with the wheel, the field stays away...
        window.scroll(10f, 10f, 0f, 190f)
        assertEquals(-40f, fieldY())
        // ...until the caret moves.
        window.textInput("a")
        assertEquals(8f, fieldY())
        assertEquals("a", view.text)
        // What an input method composes counts as typing.
        window.scroll(10f, 10f, 0f, 100f)
        assertEquals(-92f, fieldY())
        window.setComposition("か")
        assertEquals(8f, fieldY())
        assertEquals("a", view.text)
    }

    @Test
    fun aTappedFieldScrollsIntoViewOnceTheFingerLifts() {
        val (window, _, _) = window { fieldInList() }
        // A window 160 px tall cuts the field (150 to 170) off at the bottom.
        fun fieldY() = window.draw(200f, 160f).quad(rgb(0xABCDEF)).bounds.y
        assertEquals(150f, fieldY())
        window.touchDown(0, 10f, 155f, 0)
        // A touch focuses when it lifts, and the caret waits for the focus.
        assertEquals(150f, fieldY())
        window.touchUp(0, 10f, 155f, 50)
        assertEquals(132f, fieldY())
    }

    @Test
    fun theFocusedFieldStaysInViewWhenTheSafeAreaGrows() {
        try {
            val (window, _, _) = window { fieldInList() }
            fun fieldY() = window.redraw().quad(rgb(0xABCDEF)).bounds.y
            window.click(10f, 160f)
            assertEquals(150f, fieldY())
            // The soft keyboard opens and covers the lower 120 px.
            SystemAppearance.safeArea = Edges(0f, 0f, 120f, 0f)
            assertEquals(52f, fieldY())
            SystemAppearance.safeArea = Edges.Zero
            assertEquals(52f, fieldY())
        } finally {
            SystemAppearance.safeArea = Edges.Zero
        }
    }

    @Test
    fun theFocusedFieldStaysInViewWhenTheWindowShrinks() {
        val (window, _, _) = window {
            div {
                col(); size(full)
                div {
                    grow(); basis(Px.Zero); overflowYScroll()
                    div { h(150.px) }
                    textInput(text, { text = it }) { w(80.px); h(20.px); bg(rgb(0xABCDEF)) }
                    div { h(300.px) }
                }
            }
        }
        window.click(10f, 160f)
        assertEquals(150f, window.redraw().quad(rgb(0xABCDEF)).bounds.y)
        assertEquals(72f, window.draw(200f, 100f).quad(rgb(0xABCDEF)).bounds.y)
    }

    @Test
    fun draggingTheThumbScrollsInProportion() {
        val (window, view, _) = window { focusableRows() }
        fun firstRowY() = window.redraw().quad(rgb(0)).bounds.y
        window.mouseMove(95f, 50f)
        window.redraw()
        // A track of 96 px with a thumb of 24 at the top, 92 to 98 across: 72 px of travel for 300 of scrolling.
        window.mouseDown(95f, 10f)
        window.mouseMove(95f, 46f)
        assertEquals(-150f, firstRowY())
        // Out of the list, the drag goes on.
        window.mouseMove(95f, 500f)
        assertEquals(-300f, firstRowY())
        window.mouseMove(95f, 10f)
        window.mouseUp(95f, 10f)
        assertEquals(0f, firstRowY())
        // Neither the press nor the release reached the rows, nor did focus move.
        assertEquals(emptyList(), view.log)
        assertEquals(null, window.focused)
    }

    @Test
    fun aPressOnTheTrackPages() {
        val (window, view, _) = window { focusableRows() }
        fun firstRowY() = window.redraw().quad(rgb(0)).bounds.y
        window.mouseMove(95f, 50f)
        window.redraw()
        window.click(95f, 90f)
        assertEquals(-100f, firstRowY())
        // The thumb is now 24 px further down, at 26 to 50: below it pages on, above it back.
        window.click(95f, 90f)
        assertEquals(-200f, firstRowY())
        window.click(95f, 5f)
        assertEquals(-100f, firstRowY())
        assertEquals(emptyList(), view.log)
    }

    @Test
    fun aScrollbarThatIsNotShownTakesNoPress() {
        // Shown only while the pointer is over the list, so a press that arrives first (a
        // touch) goes to the row under it.
        val (window, view, _) = window { focusableRows() }
        window.click(95f, 90f)
        assertEquals(listOf("row 2"), view.log)
        assertEquals(0f, window.redraw().quad(rgb(0)).bounds.y)

        val (hidden, hiddenView, _) = window {
            div {
                div {
                    size(100.px); overflowYScroll(); scrollbars(false)
                    for (i in 0 until 10) div { h(40.px); bg(rgb(i)); onClick { log.add("row $i") } }
                }
            }
        }
        hidden.mouseMove(95f, 50f)
        hidden.redraw()
        hidden.click(95f, 90f)
        assertEquals(listOf("row 2"), hiddenView.log)
        assertEquals(0f, hidden.redraw().quad(rgb(0)).bounds.y)
    }

    // -----------------------------------------------------------------------------------------
    // Scrolling from code and sticking to the bottom
    // -----------------------------------------------------------------------------------------

    @Test
    fun aStickyListStartsAtItsEndAndFollowsNewRows() {
        val (window, view, _) = window {
            div {
                div {
                    size(100.px); overflowYScroll(); stickToBottom()
                    for (i in 0 until 5 + count) div { h(40.px); bg(rgb(i)) }
                }
            }
        }
        fun rowY(i: Int) = window.redraw().quad(rgb(i)).bounds.y
        // Five rows of 40 px in 100: the last one ends at the bottom from the first frame on.
        assertEquals(60f, rowY(4))
        view.count = 1
        assertEquals(60f, rowY(5))
        // Scrolled up, the list stays where it is while rows are added...
        window.scroll(10f, 10f, 0f, -50f)
        assertEquals(-90f, rowY(0))
        view.count = 2
        assertEquals(-90f, rowY(0))
        // ...and follows them again once it is back at the end.
        window.scroll(10f, 10f, 0f, 10_000f)
        view.count = 3
        assertEquals(60f, rowY(7))
    }

    @Test
    fun aStickyListKeepsItsEndInViewWhenItGetsShorter() {
        val (window, _, _) = window {
            div {
                col(); size(full)
                div {
                    grow(); basis(Px.Zero); overflowYScroll(); stickToBottom()
                    for (i in 0 until 10) div { h(40.px); bg(rgb(i)) }
                }
            }
        }
        assertEquals(160f, window.redraw().quad(rgb(9)).bounds.y)
        // A soft keyboard takes the lower half: the last row moves up with the bottom edge.
        assertEquals(60f, window.draw(200f, 100f).quad(rgb(9)).bounds.y)
        assertEquals(160f, window.redraw().quad(rgb(9)).bounds.y)
    }

    @Test
    fun aHiddenElementKeepsTheStateOfItsContent() {
        val (window, view, _) = window {
            div {
                when (count) {
                    0 -> div {
                        id("page")
                        div {
                            size(100.px); overflowYScroll()
                            for (i in 0 until 10) div { h(40.px); bg(rgb(i)) }
                        }
                    }
                    // Hidden and empty: what was inside it is not rendered at all.
                    1 -> div { id("page"); hidden() }
                    else -> {}
                }
            }
        }
        fun firstRowY() = window.redraw().quad(rgb(0)).bounds.y
        window.scroll(10f, 10f, 0f, 120f)
        assertEquals(-120f, firstRowY())

        view.count = 1
        repeat(4) { window.redraw() }
        view.count = 0
        assertEquals(-120f, firstRowY(), "shown again, the list is where it was scrolled to")

        view.count = 2
        repeat(4) { window.redraw() }
        view.count = 0
        assertEquals(0f, firstRowY(), "gone rather than hidden, it starts afresh")
    }

    @Test
    fun anElementThatWasHiddenOnceLetsGoOfWhatLeavesIt() {
        // The page keeps state of its own (it scrolls), so it outlives being hidden and shown.
        val (window, view, _) = window {
            div {
                id("page"); size(100.px); overflowYScroll()
                if (count == 0) hidden()
                if (count == 1 || count == 3) div { id("field"); size(20.px); autoFocus() }
            }
        }
        view.count = 1
        window.redraw()
        val field = window.focused
        assertEquals("field", field?.key)
        view.count = 2
        repeat(4) { window.redraw() }
        assertEquals(null, window.focused)
        view.count = 3
        window.redraw()
        assertEquals(field, window.focused, "it appears anew, and asks for the focus as the first time")
    }

    @Test
    fun aScrollHandleGlidesToAnElement() {
        val handle = ScrollHandle()
        val (window, view, _) = window {
            div {
                div {
                    size(100.px); overflowYScroll(); trackScroll(handle); pt(10.px)
                    for (i in 0 until 10 + count) div {
                        h(40.px)
                        // Inside a row, without anything that takes input.
                        div { id("part-$i"); mt(20.px); h(10.px) }
                    }
                }
            }
        }
        var time = 0L
        fun later(millis: Long) {
            time += millis * 1_000_000L
            window.draw(200f, 200f, 1f, time)
        }
        later(0)
        // The row's 10 + 5 * 40 px, 20 more to the part and its 10, and 8 of margin below.
        handle.reveal("part-5")
        later(16)
        later(100)
        assertTrue(handle.scrollY in 1f..147f, "on its way: ${handle.scrollY}")
        later(400)
        assertEquals(148f, handle.scrollY)
        // What shows already stays where it is, and what is above comes in at the top.
        handle.reveal("part-4")
        later(400)
        later(400)
        assertEquals(148f, handle.scrollY)
        handle.reveal("part-0", glide = false)
        later(16)
        assertEquals(22f, handle.scrollY)

        // The user's wheel ends a glide.
        handle.reveal("part-9")
        later(16)
        later(100)
        window.scroll(10f, 10f, 0f, -300f)
        later(400)
        later(400)
        assertEquals(0f, handle.scrollY)

        // A row that is not there yet is waited for.
        handle.reveal("part-11", glide = false)
        later(16)
        assertEquals(0f, handle.scrollY)
        view.count = 2
        later(16)
        assertEquals(388f, handle.scrollY)
        // Unless something else scrolls meanwhile.
        handle.reveal("part-13", glide = false)
        handle.scrollToTop()
        view.count = 4
        later(16)
        assertEquals(0f, handle.scrollY)
    }

    @Test
    fun aScrollHandleShowsAnElementFromTheFirstFrame() {
        val handle = ScrollHandle()
        handle.reveal("row-9")
        window {
            div {
                div {
                    size(100.px); overflowYScroll(); trackScroll(handle)
                    for (i in 0 until 20) div { id("row-$i"); h(40.px) }
                }
            }
        }.first.redraw()
        assertEquals(308f, handle.scrollY, "nothing to glide from")
    }

    @Test
    fun aRowIsRevealedOnceWhenItShows() {
        val handle = ScrollHandle()
        val (window, view, _) = window {
            div {
                div {
                    size(100.px); overflowYScroll(); trackScroll(handle)
                    for (i in 0 until 20) div { id("row-$i"); h(40.px); revealOnShow(i == 9 + count) }
                }
            }
        }
        window.redraw()
        assertEquals(308f, handle.scrollY)
        window.scroll(10f, 10f, 0f, -300f)
        window.redraw()
        assertEquals(8f, handle.scrollY, "the user goes where they like")
        assertEquals(null, window.focused)
        view.count = 1
        window.redraw()
        assertEquals(348f, handle.scrollY)
    }

    @Test
    fun aScrollHandleReadsAndMovesItsContainer() {
        val handle = ScrollHandle()
        // Asked before the list was ever painted: it waits for the first paint.
        handle.scrollToBottom()
        val (window, view, host) = window {
            div {
                div {
                    size(100.px); overflowYScroll(); trackScroll(handle)
                    for (i in 0 until 10 + count) div { h(40.px); bg(rgb(i)) }
                }
            }
        }
        fun firstRowY() = window.redraw().quad(rgb(0)).bounds.y
        assertEquals(300f, handle.maxScrollY)
        assertEquals(300f, handle.scrollY)
        assertTrue(handle.isAtBottom)

        // A request asks for a frame by itself, and is kept within the content.
        val frames = host.frames
        handle.scrollToY(50f)
        assertTrue(host.frames > frames)
        assertEquals(-50f, firstRowY())
        assertFalse(handle.isAtBottom)
        handle.scrollTo(0f, -20f)
        assertEquals(0f, firstRowY())

        // What the wheel does reads back.
        window.scroll(10f, 10f, 0f, 30f)
        assertEquals(30f, handle.scrollY)

        // Rows added in the same handler: the end is the one that includes them.
        view.count = 2
        handle.scrollToBottom()
        assertEquals(-380f, firstRowY())
        assertEquals(380f, handle.scrollY)
    }

    // -----------------------------------------------------------------------------------------
    // Back
    // -----------------------------------------------------------------------------------------

    @Test
    fun backGoesToTheHandlerPaintedLast() {
        val (window, view, host) = window {
            div {
                onBack { log.add("page") }
                div { size(20.px); if (count == 1) onBack { log.add("details") } }
                if (count == 1) div { size(20.px) }
            }
        }
        assertTrue(host.backTaken)
        assertTrue(window.back())
        // The details are inside the page and painted after it: they take back while shown.
        view.count = 1
        window.redraw()
        assertTrue(window.back())
        view.count = 0
        window.redraw()
        assertTrue(window.back())
        assertEquals(listOf("page", "details", "page"), view.log)
    }

    @Test
    fun withoutAHandlerBackIsTheHostsAgain() {
        val (window, view, host) = window {
            div { size(20.px); if (count == 0) onBack { count = 1 } }
        }
        assertTrue(host.backTaken)
        assertTrue(window.back())
        window.redraw()
        // The handler went with the state it changed; the host does what back does there.
        assertFalse(host.backTaken)
        assertFalse(window.handlesBack)
        assertFalse(window.back())
        assertEquals(1, view.count)
    }

    @Test
    fun aViewThatIsNotRenderedAgainKeepsItsBackHandler() {
        val inner = CountingView { div { size(20.px); onBack { value++ } } }
        val outer = CountingView { div { div { size(10.px); bg(rgb(value)) }; child(inner) } }
        val (window, host) = open(outer)
        // The outer view renders again; the inner one is painted from what it kept.
        outer.value = 1
        window.redraw()
        assertEquals(1, inner.renders)
        assertTrue(host.backTaken)
        assertTrue(window.back())
        assertEquals(1, inner.value)
        window.dispose()
    }

    @Test
    fun escapeThatNoElementUsedIsBack() {
        val (window, view) = window {
            div {
                sizeFull()
                if (text != "no page") onBack { log.add("page") }
                // A field that has a meaning for Escape while count is 0.
                div {
                    size(20.px); focusable()
                    onKeyDown { if (it.key == Keys.Escape && count == 0) log.add("field") else it.propagate() }
                }
                popover(open = count == 2, onClose = { count = 1 }) { h(20.px) }
            }
        }
        window.keyDown(Keys.Tab)
        assertTrue(window.keyDown(Keys.Escape))
        assertEquals(listOf("field"), view.log)

        // The field lets it pass: Escape goes back, unless a modifier is held.
        view.count = 1
        window.redraw()
        assertTrue(window.keyDown(Keys.Escape))
        assertFalse(window.keyDown(Keys.Escape, Modifiers(shift = true)))
        assertEquals(listOf("field", "page"), view.log)

        // A popover that back closes comes first.
        view.count = 2
        window.redraw()
        assertTrue(window.keyDown(Keys.Escape))
        assertEquals(1, view.count)
        assertEquals(listOf("field", "page"), view.log)

        // Without anywhere to go back to, Escape is not used.
        view.text = "no page"
        window.redraw()
        assertFalse(window.keyDown(Keys.Escape))
    }

    @Test
    fun theBackGestureGoesToTheElementThatBackWouldGoTo() {
        val (window, view) = window {
            div {
                onBack { log.add("page back") }
                onBackProgress { log.add("page ${it.phase} ${(it.progress * 10).toInt()} ${it.edge}") }
                div {
                    size(20.px)
                    if (count == 1) {
                        onBack { log.add("details back") }
                        // The gesture renders the view again, as a screen that follows it does.
                        onBackProgress { log.add("details ${it.phase}"); text = "${it.progress}" }
                    }
                }
            }
        }
        window.backStarted(0f, BackEdge.Left)
        window.backProgressed(0.5f, BackEdge.Left)
        window.backProgressed(2f, BackEdge.Left)
        window.backCancelled()
        assertEquals(
            listOf("page Started 0 Left", "page Moved 5 Left", "page Moved 10 Left", "page Cancelled 0 None"),
            view.log,
        )
        view.log.clear()

        // The details are painted last: the whole gesture is theirs, also after they rendered again.
        view.count = 1
        window.redraw()
        window.backStarted(0f, BackEdge.Right)
        window.redraw()
        window.backProgressed(0.3f, BackEdge.Right)
        window.redraw()
        assertTrue(window.back())
        // Over: what comes after it reaches nobody.
        window.backProgressed(0.4f, BackEdge.Right)
        window.backCancelled()
        assertEquals(listOf("details Started", "details Moved", "details back"), view.log)
    }

    @Test
    fun aBackGestureWhileAPopoverIsOpenIsThePopovers() {
        val (window, view) = window {
            div {
                sizeFull()
                onBack { log.add("page back") }
                onBackProgress { log.add("page ${it.phase}") }
                popover(open = count == 0, onClose = { count = 1 }) { h(20.px) }
            }
        }
        window.backStarted(0f, BackEdge.Left)
        window.backProgressed(0.5f, BackEdge.Left)
        assertTrue(window.back())
        assertEquals(1, view.count)
        assertEquals(emptyList(), view.log)

        // An onBack without onBackProgress hears nothing of the gesture, and back still goes there.
        val (other, otherView) = window { div { size(20.px); onBack { log.add("back") } } }
        other.backStarted(0f, BackEdge.None)
        other.backProgressed(1f, BackEdge.None)
        assertTrue(other.back())
        assertEquals(listOf("back"), otherView.log)
    }

    // -----------------------------------------------------------------------------------------
    // Keyed child views and the stale-read check (roadmap D1)
    // -----------------------------------------------------------------------------------------

    @Test
    fun aKeyedChildViewKeepsItsStateAndRendersOnlyWhenItsDataChanges() {
        val list = KeyedList()
        val (window, host) = open(list)
        val (apple, banana, cherry) = listOf("a", "b", "c").map { list.rows.getValue(it) }
        assertEquals(3, list.made)
        assertEquals(listOf(1, 1, 1), listOf(apple, banana, cherry).map { it.renders })
        apple.clicks = 5
        window.redraw()

        // New data for one row: that row renders, the others are reused, and the update in the
        // middle of the frame asks for no frame after it.
        list.items = listOf("a" to "Apple", "b" to "Blueberry", "c" to "Cherry")
        val frames = host.frames
        val scene = window.redraw()
        assertEquals(frames, host.frames)
        assertTrue("Blueberry" in scene.texts())
        assertEquals(listOf(2, 2, 1), listOf(apple, banana, cherry).map { it.renders })
        assertEquals(3, list.made)
        assertEquals(listOf(apple, banana, cherry), listOf("a", "b", "c").map { list.rows.getValue(it) })
        assertEquals(5, apple.clicks, "a row keeps its own state while its parent renders")

        // The same keys in another order are the same views, with nothing new to show.
        list.items = listOf("c" to "Cherry", "a" to "Apple", "b" to "Blueberry")
        assertEquals(listOf("Cherry", "Apple", "Blueberry"), window.redraw().texts())
        assertEquals(listOf(2, 2, 1), listOf(apple, banana, cherry).map { it.renders })

        // A key that is left out takes its view with it; when it comes back, it gets a new one.
        list.items = listOf("c" to "Cherry", "a" to "Apple")
        window.redraw()
        assertTrue(banana.released)
        assertFalse(apple.released || cherry.released)
        list.items = listOf("c" to "Cherry", "a" to "Apple", "b" to "Banana")
        window.redraw()
        val again = list.rows.getValue("b")
        assertTrue(again !== banana)
        assertEquals(4, list.made)
        assertEquals(0, again.clicks)

        // Releasing the parent releases the views it made.
        list.release()
        assertTrue(apple.released && cherry.released && again.released)
        window.dispose()
    }

    @Test
    fun aKeyedChildViewInAUniformListIsReleasedOnceItIsScrolledAway() {
        val rows = HashMap<Int, KeyedRow>()
        val (window, _) = window {
            div {
                uniformList(count = 100, itemHeight = 10.px, block = { size(100.px) }) { index ->
                    child(index, ::KeyedRow) { it.label = "Row $index"; rows[index] = it }
                }
            }
        }
        window.redraw()
        val first = rows.getValue(0)
        window.scroll(10f, 10f, 0f, 10_000f)
        window.redraw()
        assertTrue(first.released)
        assertFalse(rows.getValue(99).released)
        window.scroll(10f, 10f, 0f, -10_000f)
        assertTrue("Row 0" in window.redraw().texts())
        assertTrue(rows.getValue(0) !== first, "a row that comes back is a new view")
        window.dispose()
    }

    @Test
    fun aListScrollsOnAfterItsOnlyRowThatIsAViewIsOutOfSight() {
        // A header that is a view above rows that are not: scrolled away, the list's view
        // embeds no view any more, and is laid out again with every step.
        val header = KeyedRow().also { it.label = "Header" }
        val (window, _) = window {
            div {
                sizeFull()
                uniformList(count = 200, itemHeight = 10.px, block = { sizeFull() }) { index ->
                    if (index == 0) child(header) else text("Row $index")
                }
            }
        }
        assertTrue("Header" in window.scene.texts())
        // Out of sight in one step, as a flick or a jump to the end takes it.
        window.scroll(10f, 10f, 0f, 600f)
        window.redraw()
        repeat(3) {
            window.scroll(10f, 10f, 0f, 100f)
            window.redraw()
        }
        assertTrue("Row 90" in window.redraw().texts())
        // And back to it.
        window.scroll(10f, 10f, 0f, -10_000f)
        assertTrue("Header" in window.redraw().texts())
        window.dispose()
    }

    @Test
    fun aRowThatChangesByItselfFindsTheListWithNewBoxesForTheRowsOutOfSight() {
        // The rows are views of several heights. Scrolling brings two more of them in below
        // the bottom edge; the list learns their heights when it paints, and with them a new
        // guess for the rows it does not show. Then one row changes by itself: only the way to
        // it is laid out, on which the list makes new boxes above and below its rows. They
        // have to be laid out too, although no mark leads to them.
        val rows = HashMap<Int, ListRow>()
        val (window, view) = window {
            div {
                sizeFull(); col()
                text("Shown $count times")
                list(count = 100, estimatedHeight = 10.px, block = { flex1() }) { index ->
                    child(index, ::ListRow) { it.label = "Row $index"; it.height = 10 + index % 7 * 3; rows[index] = it }
                }
            }
        }
        // Rendered again, the list knows the heights of its rows and measures none.
        view.count++
        window.redraw()
        window.scroll(50f, 100f, 0f, 40f)
        assertTrue("Row 15" !in window.redraw().texts().take(12), "came in below the edge")
        rows.getValue(5).label = "Changed"
        val texts = window.redraw().texts()
        assertTrue("Changed" in texts && "Row 6" in texts, "painted with the row that changed: $texts")
        window.dispose()
    }

    @Test
    fun aRowOfAListThatIsAViewRendersOnceAndChangesByItself() {
        // A list measures the rows that come into view and then places them: two layouts of
        // the same element in one frame, which is not the view shown at two places.
        val rows = HashMap<Int, ListRow>()
        val beside = CountingDiv().apply { h(10.px) }
        val (window, _) = window {
            div {
                sizeFull(); col()
                child(beside)
                list(count = 100, estimatedHeight = 10.px, block = { flex1() }) { index ->
                    child(index, ::ListRow) { it.label = "Row $index"; it.height = 10 + index % 7 * 3; rows[index] = it }
                }
            }
        }
        assertTrue("Row 5" in window.redraw().texts())
        assertEquals(setOf(1), rows.values.map { it.renders }.toSet(), "each row rendered once")
        window.scroll(50f, 100f, 0f, 150f)
        assertTrue("Row 18" in window.redraw().texts())
        assertEquals(setOf(1), rows.values.map { it.renders }.toSet(), "and so did those that scrolled in")

        // So the view around the list is not laid out in full when one row changes.
        beside.layouts = 0
        rows.getValue(12).label = "Changed"
        assertTrue("Changed" in window.redraw().texts())
        assertEquals(2, rows.getValue(12).renders)
        assertEquals(1, rows.getValue(13).renders)
        assertEquals(0, beside.layouts, "only the way to the row is visited")
        window.dispose()
    }

    @Test
    fun rowsAListMeasuredFromTheBottomUpAreRepaintedInTheirPlaces() {
        // Scrolling back, a list measures the rows that come in at the top from the lowest one
        // up and then places them from the top down. Two of them that change by themselves are
        // painted into the picture of the view around the list, which is taken apart in the
        // order the rows were placed in.
        val rows = HashMap<Int, ListRow>()
        val (window, _) = window {
            div {
                sizeFull(); col()
                list(count = 100, estimatedHeight = 10.px, block = { flex1() }) { index ->
                    child(index, ::ListRow) { it.label = "Row $index"; it.height = 10 + index % 7 * 3; rows[index] = it }
                }
            }
        }
        window.scroll(50f, 100f, 0f, 2000f)
        window.redraw()
        window.redraw()
        window.scroll(50f, 100f, 0f, -150f)
        window.redraw()
        // The first change after scrolling has the view around the list painted in full, from
        // the pictures of the rows; that is the picture the next changes are painted into.
        // What is in sight, with where it is: rows above and below the edges may be left out.
        fun shown() = window.scene.ops.filterIsInstance<DrawOp.Text>()
            .filter { it.y + it.layout.height > 0f && it.y < 200f }.map { it.layout.text to it.y }
        val first = shown()[0].first.removePrefix("Row ").toInt()
        rows.getValue(first + 4).label = "Row ${first + 4}!"
        window.redraw()
        val before = shown()
        assertTrue(first < 90 && before.any { it.first == "Row ${first + 4}!" }, "rows came in at the top: $before")
        rows.getValue(first + 1).label = "First"
        rows.getValue(first + 2).label = "Second"
        window.redraw()
        val expected = before.map { (text, y) ->
            (if (text == "Row ${first + 1}") "First" else if (text == "Row ${first + 2}") "Second" else text) to y
        }
        assertEquals(expected, shown())
        assertEquals(1, rows.getValue(first + 3).renders)
        window.dispose()
    }

    @Test
    fun aViewInsideAViewThatWasScrolledIsPaintedWhereItIsNow() {
        // A group of rows, each a view, in a scroll container. Scrolling moves the group's
        // picture as a whole. A row that changes afterwards (the one that comes under the
        // pointer lights up) is painted alone into that picture, at the place it has now and
        // not at the one it had when the picture was taken.
        val rows = List(4) { index ->
            CountingView { div { id("row"); h(12.px); bg(rgb(0x100 + index)); hover { bg(rgb(0xFFFFFF)) }; text("Row $index") } }
        }
        val group = CountingView { div { col(); div { h(10.px); text("Group") }; for (row in rows) child(row) } }
        val (window, _) = window {
            div {
                size(100.px, 50.px); overflowYScroll()
                child(group)
                div { h(200.px) }
            }
        }
        fun tops() = window.scene.quads().filter { it.bounds.height == 12f }.map { it.bounds.y to it.fill }
        window.mouseMove(10f, 30f)
        window.redraw()
        assertEquals(listOf(10f to rgb(0x100), 22f to rgb(0xFFFFFF), 34f to rgb(0x102), 46f to rgb(0x103)), tops())
        // Seven pixels up: the third row is under the pointer now.
        window.scroll(10f, 30f, 0f, 7f)
        window.redraw()
        window.redraw()
        assertEquals(listOf(3f to rgb(0x100), 15f to rgb(0x101), 27f to rgb(0xFFFFFF), 39f to rgb(0x103)), tops())
        assertEquals(listOf(1, 1, 1, 1, 1), (rows + group).map { it.renders }, "nothing rendered for that")
        window.dispose()
    }

    @Test
    fun aKeyedChildViewMadeOutsideAFrameIsNewEveryTime() {
        // A test that calls render() itself has no window to keep the views in.
        val list = KeyedList()
        list.render()
        list.render()
        assertEquals(6, list.made)
    }

    private fun checkingStaleReads(test: (List<StaleRead>) -> Unit) {
        val reports = ArrayList<StaleRead>()
        Kpui.staleReadCheck = { reports.add(it) }
        try {
            test(reports)
        } finally {
            Kpui.staleReadCheck = null
        }
    }

    @Test
    fun theStaleReadCheckNamesAViewWhoseRenderReadAPlainField() = checkingStaleReads { reports ->
        val reader = PlainFieldView()
        val other = CountingView { div { size(10.px); bg(rgb(0x100 + value)) } }
        val (window, _) = open(CountingView { div { child(reader); child(other) } })
        window.redraw()
        assertEquals(emptyList<String>(), reports.map { it.message })

        // Nobody is told, so the reader is reused when something else draws a frame.
        reader.label = "after"
        other.value++
        assertTrue("before" in window.redraw().texts())
        val report = reports.single()
        assertTrue(report.view === reader)
        assertEquals("div > text[0]", report.path)
        assertEquals("content=\"before\" became content=\"after\"", report.difference)
        assertTrue(report.message.startsWith("PlainFieldView shows out-of-date elements"), report.message)

        // Once per view, not in every frame after.
        other.value++
        window.redraw()
        assertEquals(1, reports.size)
        window.dispose()
    }

    @Test
    fun theStaleReadCheckSeesAPlainFieldPassedToAKeyedChild() = checkingStaleReads { reports ->
        val parent = PlainParent()
        val other = CountingView { div { size(10.px); bg(rgb(0x100 + value)) } }
        val (window, _) = open(CountingView { div { child(parent); child(other) } })
        parent.label = "after"
        other.value++
        window.redraw()
        val report = reports.single()
        assertTrue(report.view === parent)
        assertEquals("child(only) KeyedRow", report.path)
        window.dispose()
    }

    @Test
    fun theStaleReadCheckFindsAStyleThatChangedAndSaysWhatChanged() = checkingStaleReads { reports ->
        var width = 10
        val reader = CountingView { div { div { w(width.px); h(10.px) } } }
        val other = CountingView { div { size(10.px); bg(rgb(0x100 + value)) } }
        val (window, _) = open(CountingView { div { child(reader); child(other) } })
        width = 20
        other.value++
        window.redraw()
        val report = reports.single()
        assertEquals("div > div[0]", report.path)
        assertEquals("style: width=10.0px became width=20.0px", report.difference)
        window.dispose()
    }

    @Test
    fun theStaleReadCheckIsQuietForViewsThatReadOnlyState() = checkingStaleReads { reports ->
        val list = KeyedList()
        val root = CountingView {
            div {
                child(list)
                // A view made in every render is a new object each time; that is no stale read.
                child(KeyedRow().also { it.label = "made in render $value" })
                // So is a path parsed in every render.
                icon("M0 0L10 0L10 10Z") { size(10.px) }
                div { size(20.px); bg(Color.Black); hover { bg(rgb(0x00FF00)) }; onClick { value++ } }
                text("Count $value")
            }
        }
        val (window, _) = open(root)
        window.redraw()
        list.items = listOf("b" to "Banana", "a" to "Avocado")
        window.redraw()
        window.mouseMove(5f, 45f)
        window.redraw()
        window.click(5f, 45f)
        window.redraw()
        list.rows.getValue("a").clicks++
        window.redraw()
        assertEquals(emptyList<String>(), reports.map { it.message })
        assertTrue("Count 1" in window.redraw().texts())
        window.dispose()
    }

    @Test
    fun aViewDeclaredAsAnObjectInsideABlockFailsInsteadOfBeingDrawnTwice() {
        // The rows' `div { }` is the adding builder of the parent's div: each root would be a
        // child of that div as well as the root of its row, and was drawn twice.
        val failure = assertFailsWith<IllegalStateException> {
            Window(FakeHost(), AnonymousRows(listOf(0))).draw(200f, 1000f)
        }
        val message = failure.message.orEmpty()
        assertTrue("drawn twice" in message && "object : View()" in message, message)

        // The same with `child(view)` and a root made by `text(...)`, whose result goes there too.
        val inline = CountingView { div { child(object : View() { override fun render(): Element = text("inline") }) } }
        assertFailsWith<IllegalStateException> { Window(FakeHost(), inline).draw(200f, 200f) }

        // Rows that turn up later fail as well, and leave the parent's elements as they were.
        val later = AnonymousRows(emptyList())
        val window = Window(FakeHost(), later)
        window.draw(200f, 1000f)
        later.keys = listOf(0)
        assertFailsWith<IllegalStateException> { window.redraw() }
        assertEquals(listOf("ViewElement"), later.root!!.children.map { it::class.simpleName })

        // Made in a function outside the block, or as a class, the same rows are drawn once each.
        assertEquals(listOf("0", "1"), Window(FakeHost(), FunctionRows(listOf(0, 1))).draw(200f, 1000f).texts())
        val named = CountingView { div { for (key in 0..1) child(key, ::KeyedRow) { it.label = "$key" } } }
        assertEquals(listOf("0", "1"), Window(FakeHost(), named).draw(200f, 1000f).texts())
    }

    // -----------------------------------------------------------------------------------------
    // list: rows of any height
    // -----------------------------------------------------------------------------------------

    /** Where each text was drawn, by what it says. */
    private fun Scene.textTops() = ops.filterIsInstance<DrawOp.Text>().associate { it.layout.text to it.y }

    /** Rows of 10, 20 and 30 pixels in turn. */
    private fun mixedHeight(index: Int) = 10 + index % 3 * 10

    @Test
    fun aListPlacesRowsOfTheirOwnHeightAndBuildsOnlyThoseInView() {
        var built = 0
        val (window, _, _) = window {
            div {
                list(count = 10_000, block = { h(100.px) }) { index ->
                    built++
                    h(mixedHeight(index).px)
                    text("Row $index")
                }
            }
        }
        val rows = window.redraw().textTops()
        assertEquals(0f, rows["Row 0"])
        assertEquals(10f, rows["Row 1"])
        assertEquals(30f, rows["Row 2"])
        assertEquals(60f, rows["Row 3"])
        assertTrue(built < 30, "built $built rows")

        // The wheel moves by pixels, across rows of different heights.
        built = 0
        window.scroll(10f, 10f, 0f, 15f)
        val scrolled = window.redraw().textTops()
        assertEquals(-5f, scrolled["Row 1"])
        assertEquals(15f, scrolled["Row 2"])
        assertEquals(45f, scrolled["Row 3"])
        assertTrue(built <= 2, "only rows coming into reach are built, not $built")
        window.scroll(10f, 10f, 0f, -15f)
        assertEquals(0f, window.redraw().textTops()["Row 0"])
    }

    @Test
    fun aListScrolledUpIntoItsPaddingHasItsRowsThereToo() {
        // A list that begins under a bar floating over it (underTop) leaves the bar's room as
        // padding at its top, and its rows scroll up under the bar: those have to be built,
        // not only the two above the first row in its box.
        val (window, _, _) = window {
            div {
                list(count = 1_000, block = { h(200.px); pt(100.px) }) { index ->
                    h(10.px)
                    text("Row $index")
                }
            }
        }
        assertEquals(100f, window.redraw().textTops()["Row 0"])
        window.scroll(10f, 150f, 0f, 600f)
        val rows = window.redraw().textTops()
        // Row k is at 100 + 10 k - 600: rows 50 to 59 lie in the padding.
        for (k in 50..59) assertEquals(10f * k - 500f, rows["Row $k"], "row $k is under the bar")
        assertEquals(100f, rows["Row 60"])
    }

    @Test
    fun aUniformListScrolledUpIntoItsPaddingHasItsRowsThereToo() {
        // The same for rows of one height, which are chosen by where the list is scrolled to.
        val (window, _, _) = window {
            div {
                uniformList(count = 1_000, itemHeight = 10.px, block = { h(200.px); pt(100.px) }) { index ->
                    text("Row $index")
                }
            }
        }
        assertEquals(100f, window.redraw().textTops()["Row 0"])
        window.scroll(10f, 150f, 0f, 600f)
        val rows = window.redraw().textTops()
        for (k in 50..59) assertEquals(10f * k - 500f, rows["Row $k"], "row $k is under the bar")
        assertEquals(100f, rows["Row 60"])
    }

    @Test
    fun aListScrolledAwayAndBackHasItsRowsWhereTheyBelong() {
        // As for the uniform list: the boxes for the rows out of sight are kept and resized.
        val (window, _, _) = window {
            div {
                list(count = 300, block = { h(100.px) }) { index ->
                    h(mixedHeight(index).px)
                    text("Row $index")
                }
            }
        }
        assertEquals(0f, window.redraw().textTops()["Row 0"])
        // Rows 0 to 29 are 600 tall together.
        repeat(20) {
            window.scroll(10f, 10f, 0f, 30f)
            window.redraw()
        }
        assertEquals(0f, window.redraw().textTops()["Row 30"])
        // Twice: the rows down there are measured only when they are built, which moves the
        // end by what their heights differ from the guess.
        repeat(2) {
            window.scroll(10f, 10f, 0f, 1_000_000f)
            window.redraw()
        }
        // The last row is 30 tall and ends at the foot.
        assertEquals(70f, window.redraw().textTops()["Row 299"])
        window.scroll(10f, 10f, 0f, -1_000_000f)
        window.redraw()
        val top = window.redraw().textTops()
        assertEquals(0f, top["Row 0"])
        assertEquals(10f, top["Row 1"])
        assertEquals(30f, top["Row 2"])
    }

    @Test
    fun aListShorterThanTheWindowButTallerThanItsBoxStartsAtItsFirstRow() {
        // The first layout guesses the viewport as the window's 200 px; eight rows of 20 fit in
        // that, but not in the list's own 100 px, so they must not be taken for a list that ends
        // above its bottom edge.
        val (window, _, _) = window {
            div {
                list(count = 8, estimatedHeight = 40.px, block = { h(100.px) }) { index ->
                    h(20.px)
                    text("Row $index")
                }
            }
        }
        val rows = window.redraw().textTops()
        assertEquals(0f, rows["Row 0"])
        assertEquals(20f, rows["Row 1"])
    }

    @Test
    fun rowsAboveTheViewThatChangeHeightDoNotMoveIt() {
        val handle = ListHandle()
        val (window, view, _) = window {
            div {
                val tall = count
                list(count = 1_000, handle = handle, block = { h(100.px) }) { index ->
                    h((if (index == tall) 50 else 20).px)
                    text("Row $index")
                }
            }
        }
        handle.scrollToItem(50)
        assertEquals(0f, window.redraw().textTops()["Row 50"])
        assertEquals(50, handle.firstVisibleIndex)

        view.count = 49 // built above the view, so laid out with it
        val near = window.redraw().textTops()
        assertEquals(0f, near["Row 50"])
        assertEquals(-50f, near["Row 49"])
        view.count = 5 // far above, never built
        assertEquals(0f, window.redraw().textTops()["Row 50"])
        assertEquals(50, handle.firstVisibleIndex)
    }

    @Test
    fun aKeyedListStaysOnItsItemWhenItemsAreInsertedAbove() {
        val items = ArrayList((0 until 100).map { "Item $it" })
        val handle = ListHandle()
        val (window, view, _) = window {
            div {
                count
                val source = items.toList()
                list(count = source.size, key = { source[it] }, handle = handle, block = { h(100.px) }) { index ->
                    h(mixedHeight(index).px)
                    text(source[index])
                }
            }
        }
        handle.scrollToItem(30, offset = 5f)
        assertEquals(-5f, window.redraw().textTops()["Item 30"])

        items.addAll(0, listOf("New 1", "New 2", "New 3"))
        view.count++
        window.redraw()
        assertEquals(-5f, window.redraw().textTops()["Item 30"])
        assertEquals(33, handle.firstVisibleIndex)
    }

    @Test
    fun aKeyedListScrolledWhileItemsComeOrGoAboveStaysAmongItsItems() {
        val items = ArrayList((100 until 200).map { "Item $it" })
        val handle = ListHandle()
        val (window, view, _) = window {
            div {
                count
                val source = items.toList()
                list(count = source.size, key = { source[it] }, handle = handle, block = { h(100.px) }) { index ->
                    h(20.px)
                    text(source[index])
                }
            }
        }
        handle.scrollToItem(50)
        assertEquals(0f, window.redraw().textTops()["Item 150"])
        // Both before the next frame, as while a finger moves and older items are read.
        window.scroll(50f, 50f, 0f, -40f)
        items.addAll(0, (0 until 100).map { "Item $it" })
        view.count++
        assertEquals(0f, window.redraw().textTops()["Item 148"])
        assertEquals(148, handle.firstVisibleIndex)
        window.scroll(50f, 50f, 0f, 30f)
        repeat(100) { items.removeAt(0) }
        view.count++
        assertEquals(-10f, window.redraw().textTops()["Item 149"])
        assertEquals(49, handle.firstVisibleIndex)
    }

    @Test
    fun aKeyedListAtItsTopShowsItemsInsertedAbove() {
        // An inbox: a conversation that gets a message moves to the top.
        val items = ArrayList((0 until 100).map { "Item $it" })
        val (window, view, _) = window {
            div {
                count
                val source = items.toList()
                list(count = source.size, key = { source[it] }, block = { h(100.px) }) { index ->
                    h(mixedHeight(index).px)
                    text(source[index])
                }
            }
        }
        assertEquals(0f, window.redraw().textTops()["Item 0"])
        items.add(0, items.removeAt(40))
        view.count++
        window.redraw()
        val tops = window.redraw().textTops()
        assertEquals(0f, tops["Item 40"], "what moved up is in view")
        assertTrue(tops.getValue("Item 0") > 0f)
    }

    @Test
    fun aListKeepsItsPlaceInAWindowThatGetsLower() {
        val handle = ListHandle()
        val window = Window(FakeHost(), object : View() {
            // Reads the size, as a page does that is laid out in another way on its side: then
            // the list is made again for the new one.
            override fun render() = div {
                val wide = windowSize().width >= 300f
                col()
                list(count = if (wide) 5 else 9, handle = handle, block = { flex1() }) { index ->
                    h(20.px); text("$index")
                }
            }
        })
        fun shown(height: Float, width: Float = 200f) = repeat(3) { window.draw(width, height) }
        // All of them fit, as on a phone held upright; turned, they do not any more.
        shown(200f)
        shown(60f)
        assertEquals(0 to 0f, handle.firstVisibleIndex to handle.firstVisibleOffset)

        // Scrolled down: the first one in view stays that.
        shown(120f)
        handle.scrollToItem(2, 5f)
        shown(120f)
        assertEquals(2 to 5f, handle.firstVisibleIndex to handle.firstVisibleOffset)
        shown(60f)
        assertEquals(2 to 5f, handle.firstVisibleIndex to handle.firstVisibleOffset)

        // Higher again: no gap below the last one.
        shown(160f)
        assertEquals(1 to 0f, handle.firstVisibleIndex to handle.firstVisibleOffset)

        // Fewer rows in a wide window: they would fit in the height it had, not in the new one.
        shown(60f, width = 400f)
        assertEquals(1 to 0f, handle.firstVisibleIndex to handle.firstVisibleOffset)
        shown(200f)
        shown(60f, width = 400f)
        assertEquals(0 to 0f, handle.firstVisibleIndex to handle.firstVisibleOffset)
    }

    @Test
    fun aListThatSticksToTheBottomStartsThereAndFollowsNewItems() {
        val messages = ArrayList((0 until 50).map { "Message $it" })
        val (window, view, _) = window {
            div {
                count
                val source = messages.toList()
                list(count = source.size, block = { h(100.px); stickToBottom() }) { index ->
                    h(mixedHeight(index).px)
                    text(source[index])
                }
            }
        }
        // Message 49 is 20 tall and ends at the bottom edge.
        assertEquals(80f, window.redraw().textTops()["Message 49"])

        messages.add("Message 50") // 30 tall
        view.count++
        val followed = window.redraw().textTops()
        assertEquals(70f, followed["Message 50"])
        assertEquals(50f, followed["Message 49"])

        // Scrolled up, it stays where the user put it.
        window.scroll(10f, 10f, 0f, -30f)
        assertEquals(80f, window.redraw().textTops()["Message 49"])
        messages.add("Message 51")
        view.count++
        assertEquals(80f, window.redraw().textTops()["Message 49"])
    }

    @Test
    fun aListFilledFromItsBottomHasItsFewRowsThere() {
        val messages = ArrayList((0 until 2).map { "Message $it" })
        val handle = ListHandle()
        val clicked = ArrayList<Int>()
        val (window, view, _) = window {
            div {
                count
                val source = messages.toList()
                list(count = source.size, key = { source[it] }, handle = handle,
                    block = { h(100.px); py(10.px); fillFromBottom(); stickToBottom() }) { index ->
                    h(20.px)
                    onClick { clicked += index }
                    text(source[index])
                }
            }
        }
        // In the first frame already: a jump would be seen.
        assertEquals(mapOf("Message 0" to 50f, "Message 1" to 70f), window.scene.textTops())
        assertEquals(mapOf("Message 0" to 50f, "Message 1" to 70f), window.redraw().textTops())
        assertTrue(handle.isAtEnd)
        window.click(10f, 55f)
        window.click(10f, 20f)
        assertEquals(listOf(0), clicked, "above the rows there is nothing")

        // One more goes under them, and once they fill the list it scrolls as any other.
        messages += "Message 2"
        view.count++
        assertEquals(mapOf("Message 0" to 30f, "Message 1" to 50f, "Message 2" to 70f), window.redraw().textTops())
        for (i in 3 until 50) messages += "Message $i"
        view.count++
        window.redraw()
        assertEquals(70f, window.redraw().textTops()["Message 49"])
        window.scroll(10f, 50f, 0f, -10_000f)
        window.redraw()
        assertEquals(10f, window.redraw().textTops()["Message 0"], "its top is the first row's, with no gap above")

        // And back to a short one.
        while (messages.size > 1) messages.removeAt(messages.size - 1)
        view.count++
        window.redraw()
        assertEquals(mapOf("Message 0" to 70f), window.redraw().textTops())
    }

    @Test
    fun aListThatStartsAtTheEndDoesNotFollow() {
        val messages = ArrayList((0 until 50).map { "Message $it" })
        val (window, view, _) = window {
            div {
                count
                val source = messages.toList()
                list(count = source.size, block = { h(100.px); startAtEnd() }) { index ->
                    h(20.px)
                    text(source[index])
                }
            }
        }
        assertEquals(80f, window.redraw().textTops()["Message 49"])
        messages.add("Message 50")
        view.count++
        val rows = window.redraw().textTops()
        assertEquals(80f, rows["Message 49"])
        assertFalse(rows.getOrElse("Message 50") { 200f } < 100f, "the new item is below the view")
    }

    @Test
    fun aListHandleRevealsItemsAndScrollsToTheEnd() {
        val handle = ListHandle()
        val (window, _, _) = window {
            div {
                list(count = 100, handle = handle, block = { h(100.px) }) { index ->
                    h(20.px)
                    text("Row $index")
                }
            }
        }
        handle.revealItem(10)
        assertEquals(80f, window.redraw().textTops()["Row 10"], "below: its bottom at the bottom edge")
        handle.revealItem(8)
        assertEquals(40f, window.redraw().textTops()["Row 8"], "in view: nothing moves")
        handle.revealItem(2)
        assertEquals(0f, window.redraw().textTops()["Row 2"], "above: its top at the top edge")
        assertFalse(handle.isAtEnd)

        handle.scrollToEnd()
        assertEquals(80f, window.redraw().textTops()["Row 99"])
        assertTrue(handle.isAtEnd)
        handle.scrollToTop()
        assertEquals(0f, window.redraw().textTops()["Row 0"])
        assertEquals(0, handle.firstVisibleIndex)
    }

    @Test
    fun aJumpFarIntoAListFillsTheView() {
        val (window, _, _) = window {
            div {
                list(count = 100_000, block = { h(100.px) }) { index ->
                    h(mixedHeight(index).px)
                    text("Row $index")
                }
            }
        }
        window.redraw()
        window.scroll(10f, 10f, 0f, 1_000_000f)
        window.redraw()
        val rows = window.redraw().textTops()
            .map { (text, top) -> text.removePrefix("Row ").toInt() to top }
            .sortedBy { it.first }
        assertTrue(rows.first().first > 1_000, "jumped to ${rows.first().first}")
        // Rows follow each other without gaps and cover the view from edge to edge.
        for (i in 1 until rows.size) {
            val (index, top) = rows[i - 1]
            assertEquals(index + 1, rows[i].first)
            assertEquals(top + mixedHeight(index), rows[i].second)
        }
        assertTrue(rows.any { it.second <= 0f } && rows.any { it.second + mixedHeight(it.first) >= 100f })

        // And to the very end: the last row ends at the bottom edge.
        window.scroll(10f, 10f, 0f, 100_000_000f)
        window.redraw()
        window.redraw()
        window.scroll(10f, 10f, 0f, 100_000_000f)
        window.redraw()
        assertEquals(100f - mixedHeight(99_999), window.redraw().textTops()["Row 99999"])
    }

    @Test
    fun aListMeasuresItsRowsAgainWhenItGetsNarrower() {
        val long = "x".repeat(30) // 180 wide at 10 pixels: one line at 200, two at 100
        val host = FakeHost()
        val window = Window(host, TestView {
            div {
                sizeFull()
                list(count = 50, block = { flex1() }) { index ->
                    textSize(10.px)
                    text(if (index == 0) long else "Row $index")
                }
            }
        })
        window.draw(200f, 200f)
        assertEquals(12f, window.draw(200f, 200f).textTops()["Row 1"])
        window.draw(100f, 200f)
        assertEquals(24f, window.draw(100f, 200f).textTops()["Row 1"])
        window.dispose()
    }

    // -----------------------------------------------------------------------------------------
    // Platform views (roadmap K2)
    // -----------------------------------------------------------------------------------------

    @Test
    fun aPlatformViewTellsTheHostWhereItIsOnlyWhenThatChanges() {
        val (window, view, host) = window {
            div {
                div { h(30.px) }
                platformView("map") { w(100.px); h((40 + count).px); bg(rgb(0x808080)); text("Map") }
            }
        }
        val box = host.platformViews.single()
        assertEquals("map", box.key)
        assertEquals(Rect(0f, 30f, 100f, 40f), box.bounds)
        assertEquals(box.bounds, box.visible)
        assertTrue(box.shown)
        assertEquals(listOf(box), window.platformViews)
        // What it paints is what shows where there is no native view.
        assertEquals(listOf("Map"), window.find { it.text != null }.map { it.text })
        val placements = host.placements
        window.redraw()
        assertEquals(placements, host.placements, "an unchanged frame tells the host nothing")
        view.count = 10
        window.redraw()
        assertEquals(Rect(0f, 30f, 100f, 50f), host.platformViews.single().bounds)
        window.dispose()
    }

    @Test
    fun aPlatformViewThatMovesKeepsItsSizeInPixels() {
        // A widget on a page that is swiped, a tenth of a pixel at a time, whatever fraction of one it is wide.
        for (fraction in listOf(0f, 0.2f, 0.5f, 0.7f, 0.95f)) {
            val (window, view, host) = window {
                div {
                    relative()
                    div {
                        absolute(); left((-count / 10f).px); top((count / 7f).px)
                        platformView("widget") { w((361 + fraction).px); h((91 - fraction).px) }
                    }
                }
            }
            var width = 0
            var height = 0
            var sizes = 0
            for (step in 0..200) {
                view.count = step
                window.redraw()
                val box = host.platformViews.single().bounds
                val wide = box.right.roundToInt() - box.x.roundToInt()
                val high = box.bottom.roundToInt() - box.y.roundToInt()
                val newWidth = steadyPixels(width, wide)
                val newHeight = steadyPixels(height, high)
                if (newWidth != width || newHeight != height) sizes++
                width = newWidth
                height = newHeight
                assertTrue(width - wide in 0..1 && height - high in 0..1, "covers its box at step $step, fraction $fraction")
            }
            assertTrue(sizes <= 3, "the first size and at most a pixel more each way, not $sizes with fraction $fraction")
            // A box that really gets another size gives it to the view.
            assertEquals(width - 2, steadyPixels(width, width - 2))
            assertEquals(width + 1, steadyPixels(width, width + 1))
            window.dispose()
        }
    }

    @Test
    fun aPlatformViewThatIsNoLongerPaintedIsGoneFromTheList() {
        val (window, view, host) = window {
            div { if (count == 0) platformView("video") { size(50.px) } }
        }
        assertEquals(1, host.platformViews.size)
        view.count = 1
        window.redraw()
        assertTrue(host.platformViews.isEmpty())
        assertTrue(window.platformViews.isEmpty())
        window.dispose()
    }

    @Test
    fun aPlatformViewIsClippedByTheContainersAroundIt() {
        val (window, _, host) = window {
            div {
                div {
                    id("list"); h(60.px); overflowYScroll()
                    div { h(40.px) }
                    platformView("web") { h(50.px) }
                    div { h(200.px) }
                }
            }
        }
        val box = host.platformViews.single()
        assertEquals(Rect(0f, 40f, 200f, 50f), box.bounds)
        assertEquals(Rect(0f, 40f, 200f, 20f), box.visible)
        assertTrue(box.shown)
        // Scrolled out of the list: still painted, but nothing of it shows.
        window.scroll(10f, 10f, 0f, 120f)
        window.redraw()
        val scrolled = host.platformViews.single()
        assertTrue(scrolled.visible.isEmpty, scrolled.toString())
        assertFalse(scrolled.shown)
        window.dispose()
    }

    @Test
    fun whatIsPaintedAfterAPlatformViewOverItHidesIt() {
        val (window, view, host) = window {
            val clear = this.text == "clear"
            div {
                sizeFull()
                platformView("widget") { w(100.px); h(60.px); div { sizeFull(); bg(rgb(0x00FF00)) } }
                // A drawer: painted later and over the widget once it slides in.
                div {
                    absolute(); left(0.px); top((200 - count).px); w(200.px); h(200.px)
                    bg(if (clear) null else rgb(0x202020))
                }
                div { absolute(); left(0.px); top(70.px); w(200.px); h(10.px); bg(rgb(0xFF0000)) }
            }
        }
        // Its own content and a box below it, which touches nothing of it, do not count.
        assertFalse(host.platformViews.single().covered)
        view.count = 150
        window.redraw()
        assertTrue(host.platformViews.single().covered)
        assertFalse(host.platformViews.single().shown)
        // A box that paints nothing covers nothing.
        view.text = "clear"
        window.redraw()
        assertTrue(host.platformViews.single().shown)
        window.dispose()
    }

    @Test
    fun aPopoverOverAPlatformViewHidesIt() {
        val (window, view, host) = window {
            div {
                platformView("widget") {
                    size(100.px)
                    popover(open = count == 1, onClose = { count = 0 }, takesFocus = false, placement = Placement.Top) {
                        div { w(40.px); h(20.px); bg(rgb(0xFFFFFF)) }
                    }
                }
            }
        }
        assertTrue(host.platformViews.single().shown)
        view.count = 1
        window.redraw()
        // A popover that does not fit above goes below the anchor: over the box here.
        assertTrue(host.platformViews.single().covered)
        window.dispose()
    }

    @Test
    fun aFadedPlatformViewReportsItsOpacityAndATransparentOneIsHidden() {
        val (window, view, host) = window {
            div {
                opacity(if (count == 0) 0.5f else 0f)
                platformView("video") { size(50.px) }
            }
        }
        assertEquals(0.5f, host.platformViews.single().opacity)
        view.count = 1
        window.redraw()
        assertFalse(host.platformViews.single().shown)
        window.dispose()
    }

    @Test
    fun aPlatformViewInACachedViewMovesWithIt() {
        val inner = CountingView { div { platformView("map") { size(40.px) } } }
        val outer = CountingView { div { div { h(value.px) }; child(inner) } }
        val host = FakeHost()
        val window = Window(host, outer)
        window.draw(200f, 200f)
        assertEquals(Rect(0f, 0f, 40f, 40f), host.platformViews.single().bounds)
        outer.value = 25
        window.draw(200f, 200f)
        assertEquals(1, inner.renders, "the inner view is reused, not rendered")
        assertEquals(Rect(0f, 25f, 40f, 40f), host.platformViews.single().bounds)
        window.dispose()
    }

    @Test
    fun aPressOnAPlatformViewIsSharedAndMakesNoClick() {
        val (window, view, host) = window {
            div {
                sizeFull()
                onMouseDown { log.add("down") }
                onMouseMove { log.add("move") }
                onMouseUp { log.add("up") }
                onClick { log.add("click") }
                platformView("widget") { size(100.px) }
                // Takes presses where it lies, over the widget, but paints nothing.
                div { absolute(); left(0.px); top(80.px); size(20.px); onClick { count++ } }
            }
        }
        assertEquals("widget", window.platformViewAt(50f, 50f))
        assertEquals(null, window.platformViewAt(10f, 90f), "an element above takes presses there")
        assertEquals(null, window.platformViewAt(150f, 150f))
        window.mouseDown(50f, 50f, touch = true, sharedWith = "widget")
        window.mouseMove(52f, 50f)
        window.mouseUp(52f, 50f)
        assertEquals(listOf("down", "move", "up"), view.log, "the elements around see it, but no click")
        assertTrue(host.takenPresses.isEmpty())
        // An element that makes the press its own takes it from the native view, once.
        view.log.clear()
        window.mouseDown(50f, 50f, touch = true, sharedWith = "widget")
        window.holdPress()
        window.holdPress()
        assertEquals(listOf<Any>("widget"), host.takenPresses)
        window.mouseUp(50f, 50f)
        assertEquals(listOf("down", "up"), view.log)
        // Without a native view (the desktop), a press there is an ordinary one.
        view.log.clear()
        window.mouseDown(50f, 50f)
        window.mouseUp(50f, 50f)
        assertEquals(listOf("down", "up", "click"), view.log)
        window.dispose()
    }

    @Test
    fun aCoveredPlatformViewTakesNoPress() {
        val (window, view, _) = window {
            div {
                sizeFull()
                platformView("widget") { size(100.px) }
                if (count == 1) div { absolute(); left(0.px); top(0.px); size(200.px); bg(rgb(0x000000)) }
            }
        }
        assertEquals("widget", window.platformViewAt(50f, 50f))
        view.count = 1
        window.redraw()
        assertEquals(null, window.platformViewAt(50f, 50f))
        window.dispose()
    }

    @Test
    fun aCaretAtTheEndStaysThereWhenTheOwnerChangesTheText() {
        // As a password typed on one monitor and shown on another: this field did not type it.
        var text = ""
        val (window, view, _) = window { textInput(text, { text = it }) { id("field"); w(150.px); h(20.px) } }
        window.click("field")
        fun put(value: String) { text = value; view.notify(); window.redraw() }
        put("ab")
        window.textInput("c")
        view.notify(); window.redraw()
        assertEquals("abc", text)
        put("abc def")
        window.textInput("!")
        view.notify(); window.redraw()
        assertEquals("abc def!", text)
        // One in the middle is somewhere for a reason.
        window.keyDown(Keys.Left)
        window.keyDown(Keys.Left)
        put("abc def! more")
        window.textInput("-")
        assertEquals("abc de-f! more", text)
        window.dispose()
    }

    @Test
    fun aCaretWhereTheOldTextEndedIsNotMovedByTyping() {
        var text = "abc"
        val (window, view, _) = window { textInput(text, { text = it }) { id("field"); w(150.px); h(20.px) } }
        window.click("field")
        window.keyDown(Keys.End)
        window.keyDown(Keys.Left)
        // After "x" the caret is at 3, as long as the text was before.
        window.textInput("x")
        view.notify(); window.redraw()
        window.textInput("y")
        assertEquals("abxyc", text)
        window.dispose()
    }

    @Test
    fun aRightClickOnTheSelectionKeepsItForTheMenu() {
        // 16 px text is 9.6 px a character here: "hello" ends at 48, "world" goes from 57.6 to 105.6.
        val (window, view, host) = window {
            div {
                onContextMenu { log.add("menu") }
                textInput("hello world", {}) { id("field"); w(180.px); h(20.px); textSize(16.px) }
            }
        }
        fun press(x: Float, button: MouseButton, clicks: Int = 1) {
            window.mouseDown(x, 10f, button, clickCount = clicks)
            window.mouseUp(x, 10f, button, clickCount = clicks)
            window.redraw()
        }
        fun copied(): String? {
            host.clipboardText = null
            window.keyDown("c", Modifiers(control = true))
            return host.clipboardText
        }
        press(80f, MouseButton.Left, clicks = 2)
        assertEquals("world", copied())
        press(80f, MouseButton.Right)
        assertEquals(listOf("menu"), view.log)
        assertEquals("world", copied())
        // A quick second one is no double click, and the middle button leaves it alone as well.
        press(70f, MouseButton.Right, clicks = 2)
        press(70f, MouseButton.Middle)
        assertEquals("world", copied())
        // Beside it the caret goes where the press was, for Paste, and does not take the word.
        press(20f, MouseButton.Right, clicks = 2)
        assertNull(copied())
        window.keyDown(Keys.Right, Modifiers(shift = true))
        assertEquals("l", copied(), "the caret was put between the second and the third letter")
    }
}
