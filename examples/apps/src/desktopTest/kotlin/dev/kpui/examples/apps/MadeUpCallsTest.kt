package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.phone.CallType
import dev.kpui.examples.apps.phone.MadeUpCalls
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.PhoneWithCalls
import dev.kpui.examples.apps.phone.SampleCalls
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The phone app where there is no network: "Call" shows a made-up call instead of nothing. */
class MadeUpCallsTest {
    private var host: HeadlessWindow? = null
    private var model: PhoneModel? = null

    /** A clock the test moves; the call's timer and the log read it. */
    private var now = SampleDates.DEC_6_2026_NOON

    private val dates = object : Dates by SampleDates() {
        override fun now(): Long = now
    }
    private val log = SampleCalls(now)

    @AfterTest
    fun dispose() {
        host?.dispose()
        model?.release()
    }

    private fun open(): Triple<HeadlessWindow, PhoneModel, MadeUpCalls> {
        lateinit var window: HeadlessWindow
        lateinit var phone: PhoneModel
        val line = MadeUpCalls(dates, log) { phone.contacts.contacts }
        phone = PhoneModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, SampleContacts(), line, log, dates)
        model = phone
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { PhoneWithCalls(PhoneView(phone), line) }
        window.answerRequests = { r -> if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Granted }) else r.fallback }
        host = window
        phone.resume()
        window.advance(0)
        return Triple(window, phone, line)
    }

    private fun HeadlessWindow.wait(millis: Long) {
        now += millis
        advance(millis)
    }

    @Test
    fun aCallIsAnsweredGoesOnAndIsInTheLogAfterIt() {
        val (window, phone, line) = open()
        val anna = SampleContacts.defaults.first { it.numbers.isNotEmpty() }
        val before = runBlocking { log.calls() }.size
        phone.dial.call(anna.numbers.first().number)
        window.wait(300)
        assertTrue(window.shows("Calling…"), "the call screen is over the dial pad")
        assertTrue(window.shows(anna.name), "the contact's name")
        assertEquals(anna.numbers.first().number, line.call.number, "a contact's number as the contact has it")
        assertFalse(window.window.semantics().nodes.any { it.label == "Call" && it.role == Role.Button }, "the app behind it is out of reach")

        window.wait(MadeUpCalls.ANSWERS)
        assertEquals(CallPhase.Active, line.call.phase)
        window.wait(7_000)
        assertTrue(window.shows("0:07"), "the timer runs")

        window.click("call-hold")
        assertEquals(CallPhase.Holding, line.call.phase)
        window.click("call-hold")
        assertEquals(CallPhase.Active, line.call.phase)

        window.click("call-hang-up")
        window.wait(100)
        assertTrue(window.shows("Call ended"))
        window.wait(MadeUpCalls.CLOSES)
        assertNull(line.call.control)
        assertTrue(window.find { it.key == "made-up-call" }.isEmpty(), "the phone app shows again")

        val calls = runBlocking { log.calls() }
        assertEquals(before + 1, calls.size)
        val noted = calls.first()
        assertEquals(CallType.Outgoing, noted.type)
        assertEquals(anna.name, noted.name)
        assertEquals(7, noted.seconds)
    }

    @Test
    fun hungUpBeforeTheAnswerTheCallNeverConnects() {
        val (window, phone, line) = open()
        phone.dial.call("01701234567")
        window.wait(500)
        assertEquals("0170 1234567", line.call.number, "typed digits are written as the dial pad writes them")
        window.click("call-hang-up")
        // The answer that was on its way does not come after the end.
        window.wait(MadeUpCalls.ANSWERS + MadeUpCalls.CLOSES)
        assertNull(line.call.control)
        assertEquals(0, runBlocking { log.calls() }.first().seconds)
        // And the next call starts afresh. Back ends it, as there is nowhere else to go from it.
        phone.dial.call("0650 1234567")
        window.wait(300)
        assertEquals(CallPhase.Dialing, line.call.phase)
        assertTrue(window.shows("Calling…"))
        assertTrue(window.window.back())
        window.wait(100)
        assertEquals(CallPhase.Ended, line.call.phase)
        window.wait(MadeUpCalls.CLOSES)
        assertNull(line.call.control)
    }
}
