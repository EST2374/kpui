package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Monospace stand-in for a real text system: every character is 0.6 em wide, lines are 1.2 em tall. */
internal class FakeTextSystem : TextSystem {
    override fun layout(text: String, style: TextStyle, maxWidth: Float, maxLines: Int, ellipsis: Boolean): TextLayout {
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

    override fun requestFrame() { frames++ }
    override fun requestFrameAfter(delayMillis: Long) {}
    override fun setCursor(cursor: Cursor) { lastCursor = cursor }
    override fun setTextInputActive(active: Boolean) { imeActive = active }
}

private class TestView(private val content: TestView.() -> Element) : View() {
    var count by state(0)
    var text by state("")
    val log = ArrayList<String>()

    override fun render(): Element = content()
}

class WindowTest {
    private fun window(content: TestView.() -> Element): Triple<Window, TestView, FakeHost> {
        val host = FakeHost()
        val view = TestView(content)
        val window = Window(host, view)
        window.draw(200f, 200f)
        return Triple(window, view, host)
    }

    private fun Window.click(x: Float, y: Float) {
        mouseDown(x, y)
        mouseUp(x, y)
    }

    private fun Window.redraw() = draw(200f, 200f)

    private fun Scene.quads() = ops.filterIsInstance<DrawOp.Quad>()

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
        built = 0
        window.redraw()
        assertTrue(built in 5..12, "built $built rows")
        window.scroll(10f, 10f, 0f, 20_000f)
        built = 0
        val scene = window.redraw()
        assertTrue(built in 5..15, "built $built rows")
        assertTrue(scene.ops.filterIsInstance<DrawOp.Text>().any { it.layout.text == "Row 1002" })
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
    fun svgPathsParse() {
        val check = Path.svg("M20 6 9 17l-5-5")
        assertEquals(listOf(Path.Verb.Move, Path.Verb.Line, Path.Verb.Line), check.verbs)
        assertEquals(listOf(20f, 6f, 9f, 17f, 4f, 12f), check.points)
        val circle = Path.svg("M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z")
        assertEquals(Path.Verb.Close, circle.verbs.last())
        assertTrue(circle.verbs.count { it == Path.Verb.Cubic } >= 4)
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
        window.onFrameStats = { stats ->
            calls++
            ops = stats.drawOps
            views = stats.viewsRendered
            assertTrue(stats.renderNanos >= 0 && stats.layoutNanos >= 0 && stats.paintNanos >= 0)
            assertTrue(stats.renderNanos + stats.layoutNanos + stats.paintNanos <= stats.totalNanos)
        }
        val scene = window.redraw()
        assertEquals(1, calls)
        assertEquals(scene.ops.size, ops)
        assertEquals(2, views, "the root view and the one it embeds")

        window.redraw()
        assertEquals(2, calls)
        assertEquals(2, views, "counters start again with every frame")

        window.onFrameStats = null
        window.redraw()
        assertEquals(2, calls)
    }
}
