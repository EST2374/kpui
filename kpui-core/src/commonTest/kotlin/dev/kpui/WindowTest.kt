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
        window.refresh()
        val scene = window.redraw()
        assertEquals(1, calls)
        assertEquals(scene.ops.size, ops)
        assertEquals(2, views, "the root view and the one it embeds")

        window.redraw()
        assertEquals(2, calls)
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
    fun aChangeRendersTheViewAndItsAncestorsButNotItsSiblings() {
        val changing = CountingView { div { size(20.px); bg(rgb(0x100 + value)) } }
        val sibling = CountingView { div { size(20.px); bg(Color.Black) } }
        val root = CountingView { div { child(changing); child(sibling) } }
        val (window, host) = open(root)
        assertEquals(listOf(1, 1, 1), listOf(root.renders, changing.renders, sibling.renders))

        val frames = host.frames
        changing.value = 7
        assertTrue(host.frames > frames)
        val scene = window.redraw()
        assertEquals(listOf(2, 2, 1), listOf(root.renders, changing.renders, sibling.renders))
        assertEquals(Rect(0f, 0f, 20f, 20f), scene.quad(rgb(0x107)).bounds)
        assertEquals(Rect(0f, 20f, 20f, 20f), scene.quad(Color.Black).bounds)

        // A frame nobody asked for, e.g. because the window was uncovered: same picture, no work.
        val again = window.redraw()
        assertEquals(listOf(2, 2, 1), listOf(root.renders, changing.renders, sibling.renders))
        assertEquals(2, again.quads().size)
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
        assertEquals(3, hoverable.renders)
        assertEquals(1, sibling.renders)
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
        // So does a new window size, since elements may depend on it.
        window.draw(300f, 200f)
        assertEquals(listOf(4, 4), listOf(root.renders, inner.renders))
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
        assertEquals(2, list.renders, "once at first and once for the scroll")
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
}
