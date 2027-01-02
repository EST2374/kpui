package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** S1 of APPS-ROADMAP.md: a short conversation sits at the bottom, above the bar, as in Google's Messages. */
class MessagesShortThreadTest {
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(store: SampleMessages, conversation: Long): HeadlessWindow {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, SampleDates())
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        host = window
        model.resume()
        window.advance(0)
        model.openConversation(conversation)
        // Past the screen's slide in.
        window.advance(1000)
        window.renderFrame()
        return window
    }

    private fun HeadlessWindow.line(start: String): Rect =
        window.find { it.isVisible && it.text?.startsWith(start) == true }.single().bounds

    @Test
    fun aConversationOfOneMessageSitsAboveTheBar() {
        // The parcel service's single message.
        val window = open(SampleMessages(), 4)
        val message = window.line("Your parcel")
        val bar = window.line("To reply")
        assertTrue(message.top > 600f, "at the bottom, not under the header: ${message.top}")
        // Only its time and the bar's padding between the message and the bar.
        assertTrue(bar.top - message.bottom < BESIDE_THE_BAR, "right above the bar: ${message.bottom} / ${bar.top}")
        assertTrue(window.line("Friday").top > message.top - 80f, "its day's header goes along with it")
    }

    @Test
    fun aLongConversationStartsAtItsEnd() {
        val store = SampleMessages()
        val start = SampleDates.DEC_6_2026_NOON - 60 * 60_000L
        for (i in 1..60) {
            store.receive(2, Message("many-$i", listOf(MessagePart.Text("Message number $i")), start + i * 30_000L, outgoing = i % 3 == 0))
        }
        val window = open(store, 2)
        assertTrue(window.window.shows("Message number 60"), "the latest is in view")
        assertFalse(window.window.shows("The train is 20 minutes late"), "the first is far above")
        val last = window.line("Message number 60")
        val bar = window.line("To reply")
        assertTrue(bar.top - last.bottom < BESIDE_THE_BAR)
    }

    private companion object {
        /** How far a message may be from the text in the bar: two lines of padding and one of text, whose height is the system's font's. */
        const val BESIDE_THE_BAR = 100f
    }
}
