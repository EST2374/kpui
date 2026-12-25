package dev.kpui.desktop

import dev.kpui.Element
import dev.kpui.Entity
import dev.kpui.FrameStats
import dev.kpui.InternalKpuiApi
import dev.kpui.Kpui
import dev.kpui.ScrollHandle
import dev.kpui.overflowYScroll
import dev.kpui.View
import dev.kpui.VirtualClock
import dev.kpui.col
import dev.kpui.div
import dev.kpui.h
import dev.kpui.px
import dev.kpui.text
import dev.kpui.w
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Sends a message and gets a reply two seconds later, as the chat example's model would. */
private class Conversation : Entity() {
    var lines by state(listOf<String>())

    fun send(text: String) {
        lines = lines + text
        launch {
            delay(1_000)
            lines = lines + "typing…"
            delay(1_000)
            lines = lines.dropLast(1) + "Re: $text"
        }
    }
}

private class ConversationView(val conversation: Conversation) : View() {
    override fun render(): Element = div {
        div { id("send"); w(80.px); h(24.px); onClick { conversation.send("Hi") }; text("Send") }
        for (line in conversation.lines) text(line)
    }
}

class HeadlessWindowTest {
    @AfterTest
    fun reset() {
        Kpui.hostDispatcher = null
    }

    @Test
    fun aDragScrollsAndASwipeFlicksOn() {
        val handle = ScrollHandle()
        var clicks = 0
        val window = HeadlessWindow(200, 200) {
            object : View() {
                override fun render(): Element = div {
                    id("list"); h(200.px); overflowYScroll(); trackScroll(handle)
                    for (i in 0 until 100) div { h(40.px); onClick { clicks++ }; text("Row $i") }
                }
            }
        }
        try {
            window.renderFrame()
            // Held still before the lift: it stops where the finger stopped, with no click.
            window.drag("list", 0f, -100f, holdMillis = 300)
            assertEquals(100f, handle.scrollY, 1f)
            assertEquals(0, clicks, "a drag is no click")
            window.swipe("list", 0f, -100f)
            // The frame after the lift is drawn at the lift's time: the flick goes on anyway.
            window.renderPng()
            assertTrue(handle.scrollY > 250f, "a flick goes on after the lift: ${handle.scrollY}")
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aModelThatWaitsIsTestedThroughTheWindowInNoTime() {
        val clock = VirtualClock()
        val conversation = Conversation()
        val window = HeadlessWindow(240, 160, clock = clock) { ConversationView(conversation) }
        try {
            assertTrue(Kpui.uiDispatcher === clock)
            window.clickText("Send")
            assertTrue(window.shows("Hi"))
            window.advance(999)
            assertFalse(window.shows("typing…"))
            window.advance(1)
            assertTrue(window.shows("typing…"))
            window.advance(1_000)
            assertFalse(window.shows("typing…"))
            assertTrue(window.shows("Re: Hi"))
            assertEquals(2_000L, clock.nowMillis)
            assertTrue(clock.isIdle)
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aRowIsScrolledToAndHeldDown() {
        val log = ArrayList<String>()
        val window = HeadlessWindow(200, 100) {
            object : View() {
                override fun render(): Element = div {
                    id("list"); h(100.px); overflowYScroll()
                    for (i in 0 until 20) div {
                        id("row-$i"); h(30.px)
                        onClick { log.add("click $i") }
                        onLongPress { log.add("held $i") }
                        text("Row $i")
                    }
                }
            }
        }
        try {
            window.longPress("row-1")
            window.longPressText("Row 0")
            assertEquals(listOf("held 1", "held 0"), log, "and no click")
            assertFailsWith<NoSuchElementException> { window.click("row-15") }
            window.scrollTo("row-15")
            window.click("row-15")
            assertEquals("click 15", log.last())
            assertFailsWith<NoSuchElementException> { window.scrollTo("row-99") }
        } finally {
            window.dispose()
        }
    }

    @Test
    fun aTextThatWrapsIsFoundWhole() {
        var clicks = 0
        val notice = "The app may not read where the photos were taken. Allow it in the settings."
        val window = HeadlessWindow(200, 400) {
            object : View() {
                override fun render(): Element = div {
                    col()
                    div { id("allow"); w(160.px); onClick { clicks++ }; text(notice) }
                    div { w(160.px); text("The app may not read where the photos were taken either, says this one.") { maxLines(2); ellipsis() } }
                    div { id("list"); w(160.px); h(20.px); overflowYScroll(); text("This one scrolls and shows its first line of several.") }
                }
            }
        }
        try {
            assertTrue(window.find { it.text != null }.none { it.text == notice }, "it takes several lines")
            assertTrue(window.shows(notice))
            assertTrue(window.shows("photos were taken. Allow it"))
            window.clickText(notice)
            assertEquals(1, clicks, "in its middle")
            // Only what shows counts: not what an ellipsis stands for, nor what is scrolled away.
            assertTrue(window.shows("The app may not read"))
            assertFalse(window.shows("says this one"))
            assertTrue(window.shows("This one"))
            assertFalse(window.shows("line of several"))
        } finally {
            window.dispose()
        }
    }

    @Test
    fun whatIsLaunchedRunsBeforeTheNextFrame() {
        val clock = VirtualClock()
        val conversation = Conversation()
        val window = HeadlessWindow(240, 160, clock = clock) { ConversationView(conversation) }
        try {
            window.click("send")
            // The coroutine started; nothing waits on the wall clock, and the window has the
            // message without moving time.
            assertEquals(listOf("Hi"), conversation.lines)
            assertFalse(clock.isIdle)
            assertEquals(0L, clock.nowMillis)
        } finally {
            window.dispose()
        }
    }

    @Test
    fun awaitUntilWaitsForWorkOfOtherThreads() {
        val entity = object : Entity() {
            var name by state("Reading")

            fun read() {
                launch { name = withContext(Dispatchers.IO) { Thread.sleep(30); "Read" } }
            }
        }
        val clock = VirtualClock()
        val window = HeadlessWindow(240, 160, clock = clock) {
            object : View() {
                override fun render(): Element = div { text(entity.name) }
            }
        }
        try {
            entity.read()
            assertTrue(window.shows("Reading"))
            window.awaitUntil { shows("Read") && !shows("Reading") }
            assertEquals(0L, clock.nowMillis, "the window's own time stands still")
            val failure = assertFailsWith<AssertionError> { window.awaitUntil(20) { shows("Written") } }
            assertTrue("\"Read\"" in failure.message!!, failure.message)
        } finally {
            window.dispose()
        }
    }

    @Test
    fun semanticsKnowOfAChangeJustMade() {
        val conversation = Conversation()
        val window = HeadlessWindow(240, 160, clock = VirtualClock()) { ConversationView(conversation) }
        try {
            window.renderFrame()
            conversation.lines = listOf("Hello")
            assertTrue(window.semantics().find("Hello") != null)
        } finally {
            window.dispose()
        }
    }

    @OptIn(InternalKpuiApi::class)
    @Test
    fun frameStatsMeasureRealTimeWhileTheWindowsClockIsSimulated() {
        // The window reads its simulated time for animations and timeouts; how long a frame
        // took must still come from a real clock, or every phase of the benchmarks reads 0.
        val window = HeadlessWindow(240, 160) {
            object : View() {
                override fun render(): Element = div { repeat(200) { text("Row $it of the list") } }
            }
        }
        try {
            var last: FrameStats? = null
            var total = 0L
            var render = 0L
            var layout = 0L
            window.window.onFrameStats = { stats ->
                last = stats
                total = stats.totalNanos
                render = stats.renderNanos
                layout = stats.layoutNanos
            }
            window.renderFrame()
            assertTrue(last != null)
            assertTrue(total > 0, "the frame's total time is measured")
            assertTrue(render > 0, "rendering the root view is measured")
            assertTrue(layout > 0, "shaping 200 texts in layout is measured")
        } finally {
            window.dispose()
        }
    }
}
