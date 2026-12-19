package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.Sim
import dev.kpui.examples.apps.messages.simFor
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S6 of APPS-ROADMAP.md: a phone with two SIMs, each conversation sending with its own. */
class MessagesSimsTest {
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()

    private val work = Sim(11, 0, "Work", default = false)
    private val home = Sim(12, 1, "Home", default = true)

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(store: SampleMessages): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, dates)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r -> if (r is RoleRequest) true as Any? else r.fallback }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.openConversation(model: MessagesModel, id: Long) {
        model.openConversation(id)
        advance(Nav.SLIDE_MILLIS.toLong())
        renderFrame()
    }

    @Test
    fun aConversationSendsWithItsChoiceThenItsLastSimThenTheDefault() {
        val sims = listOf(work, home)
        assertNull(simFor(1, listOf(home), emptyMap(), null), "one SIM leaves nothing to choose")
        assertEquals(home.id, simFor(1, sims, emptyMap(), null))
        assertEquals(work.id, simFor(1, sims, emptyMap(), work.id))
        assertEquals(home.id, simFor(1, sims, mapOf(1L to home.id), work.id))
        // A SIM taken out is no choice any more.
        assertEquals(work.id, simFor(1, sims, mapOf(1L to 99), work.id))
        assertEquals(work.id, simFor(1, listOf(work, home.copy(default = false)), emptyMap(), 99))
    }

    @Test
    fun onePhoneOneSimShowsNothingOfThem() {
        val (window, model) = open(SampleMessages(simCards = listOf(home)))
        window.openConversation(model, 2)
        assertNull(model.sim)
        assertTrue(window.find { it.key == "sim" }.isEmpty())
    }

    @Test
    fun theComposerShowsTheSimAndTheChoiceStays() {
        val store = SampleMessages(simCards = listOf(work, home)).apply { receivedOn[1] = work.id }
        val (window, model) = open(store)

        // Jonas's conversation has no SIM of its own: the phone's default.
        window.openConversation(model, 2)
        assertEquals(home, model.sim)
        assertTrue(window.shows("SIM 2"))

        window.click("sim")
        window.advance(0)
        assertTrue(window.shows("SIM 1 · Work"))
        window.clickText("SIM 1 · Work")
        window.advance(0)
        window.renderFrame()
        assertEquals(work, model.sim)
        assertEquals(work.id, store.chosenSims[2])
        assertTrue(window.shows("SIM 1"))
        assertFalse(window.shows("SIM 1 · Work"), "choosing closes the list")

        // What is sent goes with it.
        window.click("composer")
        window.window.textInput("On my way")
        window.advance(0)
        window.click("send")
        window.advance(0)
        assertEquals(listOf(work.id), store.sentWith.values.toList())

        // Anna wrote on the work SIM, so her conversation answers on it.
        model.close()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.openConversation(model, 1)
        assertEquals(work, model.sim)

        // Back in Jonas's, the choice is still there.
        model.close()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.openConversation(model, 2)
        assertEquals(work, model.sim)
    }

    @Test
    fun aMessageSaysWhichSimItCameInOn() {
        val store = SampleMessages(simCards = listOf(work, home))
        store.receive(2, Message("w1", listOf(MessagePart.Text("Are you at the office?")), dates.now(), outgoing = false, sim = work.id))
        val (window, model) = open(store)
        window.openConversation(model, 2)
        assertTrue(window.shows("· SIM 1"))

        // With one SIM there is nothing to tell apart.
        val single = SampleMessages(simCards = listOf(work))
        single.receive(2, Message("w1", listOf(MessagePart.Text("Are you at the office?")), dates.now(), outgoing = false, sim = work.id))
        host?.dispose()
        val (other, otherModel) = open(single)
        other.openConversation(otherModel, 2)
        assertFalse(other.shows("SIM 1"))
    }
}
