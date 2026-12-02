package dev.kpui.desktop

import dev.kpui.Element
import dev.kpui.Entity
import dev.kpui.Kpui
import dev.kpui.View
import dev.kpui.VirtualClock
import dev.kpui.div
import dev.kpui.h
import dev.kpui.px
import dev.kpui.text
import dev.kpui.w
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.delay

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
}
