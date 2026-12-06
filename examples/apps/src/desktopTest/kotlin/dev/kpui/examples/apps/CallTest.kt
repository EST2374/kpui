package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.phone.CallModel
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.phone.CallView
import dev.kpui.examples.apps.phone.SampleCallControl
import dev.kpui.examples.apps.phone.callTimer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T3 of APPS-ROADMAP.md: the call screen. */
class CallTest {
    private var host: HeadlessWindow? = null

    /** A clock the test moves; the call's timer reads it. */
    private var now = SampleDates.DEC_6_2026_NOON

    private val dates = object : Dates by SampleDates() {
        override fun now(): Long = now
    }

    @AfterTest
    fun dispose() {
        host?.dispose()
    }

    private fun open(): Pair<HeadlessWindow, CallModel> {
        val model = CallModel(dates)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { CallView(model) }
        host = window
        window.advance(0)
        return window to model
    }

    @Test
    fun timerCountsHoursMinutesAndSeconds() {
        assertEquals("0:00", callTimer(0))
        assertEquals("0:07", callTimer(7))
        assertEquals("12:30", callTimer(750))
        assertEquals("1:02:03", callTimer(3723))
    }

    @Test
    fun aRingingCallIsAnsweredOrDeclined() {
        val (window, model) = open()
        val control = SampleCallControl()
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Ringing)
        window.advance(0)
        assertTrue(window.shows("Anna Berg"))
        assertTrue(window.shows("Incoming call"))
        window.click("call-answer")
        assertEquals(listOf("answer"), control.asked)
        // The screen waits for the network: still ringing until the platform reports otherwise.
        assertEquals(CallPhase.Ringing, model.phase)
        window.click("call-decline")
        assertEquals(listOf("answer", "decline"), control.asked)
    }

    @Test
    fun anActiveCallCountsAndHasItsButtons() {
        val (window, model) = open()
        val control = SampleCallControl()
        model.show(control, "+43 650 1234567", null, CallPhase.Dialing)
        window.advance(0)
        assertTrue(window.shows("Calling…"))
        model.show(control, "+43 650 1234567", null, CallPhase.Active, connectedAt = now)
        now += 65_000
        window.advance(65_000)
        assertTrue(window.shows("1:05"), "the timer follows the clock")
        window.click("call-mute")
        assertTrue(model.muted, "mute shows at once")
        window.click("call-speaker")
        window.click("call-hold")
        window.click("call-hang-up")
        assertEquals(listOf("mute on", "speaker on", "hold on", "hang up"), control.asked)
        model.show(control, "+43 650 1234567", null, CallPhase.Holding, connectedAt = now - 65_000)
        window.advance(0)
        assertTrue(window.shows("On hold · 1:05"))
        window.click("call-hold")
        assertEquals("hold off", control.asked.last())
    }

    @Test
    fun theKeypadSendsTones() {
        val (window, model) = open()
        val control = SampleCallControl()
        model.show(control, "0800 100100", null, CallPhase.Active, connectedAt = now)
        window.advance(0)
        window.click("call-keypad")
        window.click("tone-1")
        window.click("tone-#")
        assertEquals(listOf("tone 1", "tone #"), control.asked)
        assertTrue(window.shows("1#"))
        window.click("call-keypad-close")
        assertFalse(model.keypadOpen)
        // The next call starts with the buttons again and no tones.
        model.keypadOpen = true
        model.show(SampleCallControl(), "112", null, CallPhase.Dialing)
        assertFalse(model.keypadOpen)
        assertEquals("", model.tones)
    }

    @Test
    fun anUnknownCallerIsSaidSo() {
        val (window, model) = open()
        model.show(SampleCallControl(), "", null, CallPhase.Ringing, others = 1)
        window.advance(0)
        assertTrue(window.shows("Unknown number"))
        assertTrue(window.shows("1 other call"))
    }
}
