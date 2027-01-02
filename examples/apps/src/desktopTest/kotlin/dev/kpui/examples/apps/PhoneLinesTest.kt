package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.messages.MemoryBlockedNumbers
import dev.kpui.examples.apps.messages.Sim
import dev.kpui.examples.apps.phone.CallScreening
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.PlacedCall
import dev.kpui.examples.apps.phone.SampleCalls
import dev.kpui.examples.apps.phone.SampleLine
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T6 of APPS-ROADMAP.md: the mailbox, the SIM a call goes with, and the callers kept away. */
class PhoneLinesTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val line = SampleLine()
    private val blockedNumbers = MemoryBlockedNumbers()
    private val settings = SettingsStore.inMemory()
    private var isDefault = true

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun open(height: Int = 800): Pair<HeadlessWindow, PhoneModel> {
        lateinit var window: HeadlessWindow
        val model = PhoneModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, SampleContacts(), line, SampleCalls(), settings = settings, blocker = blockedNumbers, isDefault = { isDefault })
        window = HeadlessWindow(390, height, clock = VirtualClock()) { PhoneView(model) }
        window.answerRequests = { request ->
            if (request is PermissionRequest) PermissionAnswer(request.permissions.associateWith { PermissionState.Granted }) else request.fallback
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.hold(key: Any, millis: Long) {
        val bounds = boundsOf(key)
        window.mouseDown(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2, touch = true)
        advance(millis)
        window.mouseUp(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2)
        renderFrame()
    }

    private val twoSims = listOf(Sim(11, 0, "Magenta", default = true), Sim(12, 1, "Work"))

    @Test
    fun holdingOneCallsTheMailbox() {
        val (window, model) = open()
        window.hold("dial.key.1", 100)
        assertEquals("1", model.dial.typed, "a tap types the digit")
        assertTrue(line.calls.isEmpty())
        model.dial.backspace(); model.dial.lift()
        window.hold("dial.key.1", 700)
        window.advance(0)
        assertEquals("", model.dial.typed, "the digit does not stay")
        assertEquals(listOf(PlacedCall("+49 151 3311", mayCall = true)), line.calls)
        // After other digits the 1 is a digit, however long it is held.
        window.click("dial.key.0")
        window.hold("dial.key.1", 700)
        assertEquals("01", model.dial.typed)
        assertEquals(1, line.calls.size)
    }

    @Test
    fun aSimWithoutAMailboxSaysSo() {
        line.voicemail = null
        val (window, _) = open()
        window.hold("dial.key.1", 700)
        window.advance(0)
        assertTrue(line.calls.isEmpty())
        assertTrue(window.shows("Your SIM has no mailbox number. Your network operator can tell you which number to call."))
        window.advance(6000)
        assertFalse(window.shows("Your SIM has no mailbox number. Your network operator can tell you which number to call."), "it goes by itself")
    }

    @Test
    fun onePhoneOneSimNothingToChoose() {
        val (window, model) = open()
        assertTrue(window.find { it.key == "dial.sim" }.isEmpty())
        model.dial.enter("0170 9876543")
        window.renderFrame()
        window.click("dial.call")
        window.advance(0)
        assertEquals(listOf(PlacedCall("01709876543", mayCall = true, sim = null)), line.calls)
    }

    @Test
    fun aCallGoesWithTheSimChosenAndTheNumberKeepsIt() {
        line.simCards = twoSims
        val (window, model) = open()
        assertTrue(window.shows("SIM 1") && window.shows("Magenta"), "the phone's default first")
        model.dial.enter("0170 9876543")
        window.renderFrame()
        window.click("dial.sim")
        assertTrue(window.shows("SIM 2") && window.shows("Work"))
        window.click("dial.call")
        window.advance(0)
        assertEquals(PlacedCall("01709876543", mayCall = true, sim = 12), line.calls.last())
        assertTrue(window.shows("SIM 1"), "the next number starts with the default again")

        // Another number goes with the default, this one with the SIM chosen for it, in any form.
        model.dial.call("0221 4455667")
        window.advance(0)
        assertEquals(11, line.calls.last().sim)
        model.dial.enter("+49 170 9876543")
        window.renderFrame()
        assertTrue(window.shows("SIM 2"), "the pad shows the SIM this number keeps")
        window.click("dial.call")
        window.advance(0)
        assertEquals(12, line.calls.last().sim)
        // The mailbox is the default SIM's.
        model.dial.callVoicemail()
        window.advance(0)
        assertEquals(PlacedCall("+49 151 3311", mayCall = true, sim = 11), line.calls.last())

        File("build/phone").mkdirs()
        model.dial.enter("0170 9876543")
        window.renderFrame()
        window.screenshot(File("build/phone/dial-two-sims.png"))
    }

    @Test
    fun aCallersNumberIsBlockedFromTheCallsAfterAsking() {
        val (window, model) = open()
        model.tab = PhoneTab.Recents
        window.renderFrame()
        window.clickText("0221 4455667")
        window.click("call-block")
        window.settle()
        assertTrue(window.shows("Block 0221 4455667?"))
        assertTrue(blockedNumbers.list.isEmpty(), "not before the answer")
        window.click("confirm-cancel")
        window.settle()
        assertTrue(blockedNumbers.list.isEmpty())
        window.click("call-block")
        window.settle()
        window.click("confirm-action")
        window.settle()
        assertEquals(listOf("0221 4455667"), blockedNumbers.list)
        assertTrue(window.shows("Unblock"))

        window.click("phone-more")
        window.settle()
        window.click("blocked-numbers")
        window.renderFrame()
        assertTrue(window.shows("Blocked numbers") && window.shows("0221 4455667"))
        File("build/phone").mkdirs()
        window.screenshot(File("build/phone/blocked-numbers.png"))
        window.click("unblock-0")
        window.advance(0)
        assertTrue(blockedNumbers.list.isEmpty())
        assertTrue(window.shows("No numbers are blocked."))
    }

    @Test
    fun aNumberIsBlockedByTypingItAndCallersAreTurnedAway() {
        val (window, model) = open()
        model.tab = PhoneTab.Recents
        window.renderFrame()
        window.click("phone-more")
        window.settle()
        window.click("blocked-numbers")
        window.renderFrame()
        window.click("block-number")
        window.window.textInput("+49 151 23456789")
        window.renderFrame()
        window.click("block-add")
        window.advance(0)
        assertEquals(listOf("+49 151 23456789"), blockedNumbers.list)
        assertTrue(window.shows("Anna Berg"), "with the contact's name")
        assertTrue(model.isBlocked("0151 23456789"), "in any of its forms")

        assertFalse(model.rejectsHidden)
        window.click("reject-hidden")
        window.renderFrame()
        assertTrue(model.rejectsHidden)
        assertEquals("true", settings[CallScreening.Hidden], "where the phone's call screening reads it")
        assertEquals(null, settings[CallScreening.Strangers])
        window.click("back")
        window.renderFrame()
        assertTrue(window.shows("Recents"))
    }

    @Test
    fun onlyTheDefaultPhoneAppBlocks() {
        isDefault = false
        val (window, model) = open()
        model.block("0221 4455667")
        window.advance(0)
        assertTrue(blockedNumbers.list.isEmpty())
        assertTrue(window.shows("Only the phone's default phone app can block numbers. Make kpui Phone the default first."))
        model.showsBlocked = true
        window.renderFrame()
        assertTrue(window.find { it.key == "block-number" }.isEmpty(), "nothing to change there")
    }

    @Test
    fun whoIsTurnedAway() {
        // Nothing chosen: every call rings.
        assertFalse(CallScreening.rejects("", inContacts = false, hidden = false, strangers = false))
        assertFalse(CallScreening.rejects("0221 1", inContacts = false, hidden = false, strangers = false))
        // Hidden numbers only.
        assertTrue(CallScreening.rejects("", inContacts = false, hidden = true, strangers = false))
        assertFalse(CallScreening.rejects("0221 1", inContacts = false, hidden = true, strangers = false))
        // Strangers only: a hidden number is not a stranger's number, it has its own switch.
        assertTrue(CallScreening.rejects("0221 1", inContacts = false, hidden = false, strangers = true))
        assertFalse(CallScreening.rejects("0221 1", inContacts = true, hidden = false, strangers = true))
        assertFalse(CallScreening.rejects("", inContacts = false, hidden = false, strangers = true))
    }
}
