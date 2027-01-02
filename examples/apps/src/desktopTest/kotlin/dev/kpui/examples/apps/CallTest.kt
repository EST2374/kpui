package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.phone.AudioRoute
import dev.kpui.examples.apps.phone.AudioRouteKind
import dev.kpui.examples.apps.phone.CallModel
import dev.kpui.examples.apps.phone.CallParty
import dev.kpui.examples.apps.phone.CallPhase
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.phone.CallView
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.SampleLine
import dev.kpui.examples.apps.phone.SampleCallControl
import dev.kpui.examples.apps.phone.callTimer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T3 and T5 of APPS-ROADMAP.md: the call screen. */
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
        window.click("call.accept")
        assertEquals(listOf("answer"), control.asked)
        // The screen waits for the network: still ringing until the platform reports otherwise.
        assertEquals(CallPhase.Ringing, model.phase)
        window.click("call.decline")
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
        // The notification is posted once: it says what goes on and leaves the counting to
        // Android, from when the call was answered, or it would stand at 0:00 throughout.
        assertEquals("Ongoing call", model.notice)
        assertEquals(now - 65_000, model.connectedAt)
        window.click("call.mute")
        assertTrue(model.muted, "mute shows at once")
        window.click("call.audio")
        window.click("call.hold")
        window.click("call.end")
        assertEquals(listOf("mute on", "route Speaker", "hold on", "hang up"), control.asked)
        model.show(control, "+43 650 1234567", null, CallPhase.Holding, connectedAt = now - 65_000)
        window.advance(0)
        assertTrue(window.shows("On hold · 1:05"))
        assertEquals("On hold", model.notice)
        window.click("call.hold")
        assertEquals("hold off", control.asked.last())
    }

    @Test
    fun theKeypadSendsTones() {
        val (window, model) = open()
        val control = SampleCallControl()
        model.show(control, "0800 100100", null, CallPhase.Active, connectedAt = now)
        window.advance(0)
        window.click("call.keypad")
        window.click("call.tone.1")
        window.click("call.tone.hash")
        assertEquals(listOf("tone 1", "tone #"), control.asked)
        assertTrue(window.shows("1#"))
        window.click("call.keypad-close")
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
        model.show(SampleCallControl(), "", null, CallPhase.Ringing)
        window.advance(0)
        assertTrue(window.shows("Unknown number"))
        assertTrue(window.shows("Incoming call"))
    }

    private fun HeadlessWindow.has(key: String): Boolean = find { it.key == key }.isNotEmpty()

    @Test
    fun theSpeakerButtonGoesBackToHeadphonesOnACable() {
        val (window, model) = open()
        val control = SampleCallControl()
        val cable = AudioRoute("wired", AudioRouteKind.Wired)
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = now)
        model.showAudio(listOf(cable, AudioRoute.Speaker), cable)
        window.advance(0)
        assertFalse(model.choosesRoute, "two places are a switch, not a list")
        window.click("call.audio")
        assertTrue(model.speaker, "it shows at once")
        window.click("call.audio")
        assertEquals(listOf("route Speaker", "route Headphones"), control.asked)
        assertFalse(model.routesOpen)
    }

    @Test
    fun withBluetoothTheButtonNamesTheDeviceAndOpensAList() {
        val (window, model) = open()
        val control = SampleCallControl()
        val buds = AudioRoute("bt:1", AudioRouteKind.Bluetooth, "Galaxy Buds")
        val car = AudioRoute("bt:2", AudioRouteKind.Bluetooth, "")
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = now)
        model.showAudio(listOf(AudioRoute.Earpiece, buds, car, AudioRoute.Speaker), buds)
        window.settle()
        assertTrue(window.shows("Galaxy Buds"), "the button says where the call is heard")
        assertFalse(window.shows("Hear the call on"))
        window.click("call.audio")
        window.settle()
        assertTrue(window.shows("Hear the call on"))
        // A device without a name is still one to choose.
        assertTrue(window.shows("Bluetooth"))
        window.clickText("Phone", within = "call-routes")
        window.settle()
        assertEquals(listOf("route Phone"), control.asked)
        assertFalse(model.routesOpen, "choosing closes the list")
        assertEquals(AudioRoute.Earpiece, model.route)
        // The one it is on already asks the phone nothing.
        window.click("call.audio")
        window.settle()
        window.clickText("Phone", within = "call-routes")
        window.settle()
        assertEquals(listOf("route Phone"), control.asked)
        // The headphones go back into their case: two places are left, and the switch.
        model.routesOpen = true
        model.showAudio(listOf(AudioRoute.Earpiece, AudioRoute.Speaker), AudioRoute.Earpiece)
        window.settle()
        assertFalse(model.routesOpen)
        assertTrue(window.shows("Speaker"))
        window.click("call.audio")
        assertEquals("route Speaker", control.asked.last())
    }

    @Test
    fun thePhonePutsRightWhatItDidNotDo() {
        val (window, model) = open()
        model.show(SampleCallControl(), "0650 1234567", null, CallPhase.Active, connectedAt = now)
        window.advance(0)
        window.click("call.audio")
        assertTrue(model.speaker)
        // The phone refused, and says where the call is.
        model.showAudio(listOf(AudioRoute.Earpiece, AudioRoute.Speaker), AudioRoute.Earpiece)
        assertFalse(model.speaker)
    }

    @Test
    fun aSecondCallSaysWhatAnsweringDoes() {
        val (window, model) = open()
        val anna = SampleCallControl()
        val ben = SampleCallControl()
        model.show(ben, "0660 7654321", "Ben Huber", CallPhase.Ringing, others = listOf(CallParty(anna, "0650 1234567", "Anna Berg")))
        window.advance(0)
        assertTrue(window.shows("Second call"))
        assertTrue(window.shows("Answering puts Anna Berg on hold"))
        assertTrue(window.shows("Call goes on"))
        window.click("call.accept")
        assertEquals(listOf("answer"), ben.asked)
        // A call the phone cannot hold gets no such promise.
        model.show(ben, "0660 7654321", "Ben Huber", CallPhase.Ringing, others = listOf(CallParty(anna, "112", null, holds = false)))
        assertNull(model.answerHint)
        // Its row does not take the call up, since it is not on hold; its red button ends it.
        window.advance(0)
        assertFalse(window.has("call-other-0"))
        window.click("call-other-0-end")
        assertEquals(listOf("hang up"), anna.asked)
    }

    @Test
    fun twoCallsAreSwappedAndEndedOneByOne() {
        val (window, model) = open()
        val anna = SampleCallControl()
        val ben = SampleCallControl()
        model.show(
            ben, "0660 7654321", "Ben Huber", CallPhase.Active, connectedAt = now,
            others = listOf(CallParty(anna, "0650 1234567", "Anna Berg", CallPhase.Holding)),
        )
        window.advance(0)
        assertTrue(window.shows("Anna Berg"))
        assertTrue(window.shows("On hold"))
        assertTrue(window.has("call.swap"))
        assertFalse(window.has("call.hold"), "with two calls, hold is swap")
        window.click("call.swap")
        window.click("call-other-0")
        assertEquals(listOf("hold off", "hold off"), anna.asked, "taking the held one up; the phone holds the other")
        window.click("call-other-0-end")
        assertEquals("hang up", anna.asked.last())
        assertEquals(emptyList(), ben.asked)
        window.click("call.end")
        assertEquals(listOf("hang up"), ben.asked)
        // The phone tells that one is left: hold is back.
        model.show(anna, "0650 1234567", "Anna Berg", CallPhase.Holding, connectedAt = now)
        window.advance(0)
        assertTrue(window.has("call.hold"))
        assertFalse(window.has("call-parties"))
    }

    @Test
    fun twoCallsAreJoinedAndAConferenceNamesItsPeople() {
        val (window, model) = open()
        val anna = SampleCallControl()
        val ben = SampleCallControl()
        model.show(
            ben, "0660 7654321", "Ben Huber", CallPhase.Active, connectedAt = now,
            others = listOf(CallParty(anna, "0650 1234567", "Anna Berg", CallPhase.Holding)), canMerge = true,
        )
        window.advance(0)
        assertFalse(window.has("call.add"), "what joins the two is where one more call was")
        window.click("call.merge")
        assertEquals(listOf("merge"), ben.asked)
        val both = SampleCallControl()
        model.show(
            both, "", null, CallPhase.Active, connectedAt = now,
            people = listOf(CallParty(anna, "0650 1234567", "Anna Berg"), CallParty(null, "0660 7654321", null)),
        )
        window.advance(0)
        assertTrue(model.conference)
        assertTrue(window.shows("Conference call"))
        assertTrue(window.shows("Anna Berg"))
        assertTrue(window.shows("0660 7654321"))
        // Both of them whole, above the buttons: the page makes room, as for a small phone.
        val second = window.find { it.text == "0660 7654321" }.single().bounds
        assertTrue(second.bottom + 8f <= window.boundsOf("call.mute").y, "the second row is cut off: $second")
        window.click("call-person-0-end")
        assertEquals("hang up", anna.asked.last())
        assertFalse(window.has("call-person-1-end"), "whom the network does not let go alone has no button")
        window.click("call.end")
        assertEquals(listOf("hang up"), both.asked)
    }

    @Test
    fun oneMoreCallOnlyWhileThePhoneTakesOne() {
        val (window, model) = open()
        val control = SampleCallControl()
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Dialing)
        window.advance(0)
        // In its place, pale, and without effect.
        assertTrue(window.shows("Add call"))
        window.click("call.add")
        assertEquals(emptyList(), control.asked)
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = now, canAdd = true)
        window.advance(0)
        window.click("call.add")
        assertEquals(listOf("add call"), control.asked)
    }

    @Test
    fun aRingingOrEndedCallHasNoListOfPlaces() {
        val (_, model) = open()
        val control = SampleCallControl()
        val buds = AudioRoute("bt:1", AudioRouteKind.Bluetooth, "Galaxy Buds")
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Active, connectedAt = now)
        model.showAudio(listOf(AudioRoute.Earpiece, buds, AudioRoute.Speaker), buds)
        model.toggleSpeaker()
        assertTrue(model.routesOpen)
        model.show(control, "0650 1234567", "Anna Berg", CallPhase.Ended)
        assertFalse(model.routesOpen)
    }

    @Test
    fun thePhoneAppLeadsBackToACallBehindIt() {
        val call = CallModel(dates)
        val phone = PhoneModel(
            object : PlatformAsker {
                override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
                override suspend fun openSettings() {}
            },
            SampleContacts(), SampleLine(),
        )
        var shown = 0
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { PhoneView(phone, call = call, onShowCall = { shown++ }) }
        host = window
        window.advance(0)
        assertFalse(window.has("back-to-call"), "no call, no bar")
        call.show(SampleCallControl(), "0650 1234567", "Anna Berg", CallPhase.Holding, connectedAt = now)
        window.advance(0)
        assertTrue(window.shows("Back to the call with Anna Berg"))
        window.click("back-to-call")
        assertEquals(1, shown)
        call.clear()
        window.advance(0)
        assertFalse(window.has("back-to-call"))
        phone.release()
        call.release()
    }
}
