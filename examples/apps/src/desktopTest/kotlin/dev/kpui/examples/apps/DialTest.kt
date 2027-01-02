package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.PhoneNumber
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhonePermissions
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.PlacedCall
import dev.kpui.examples.apps.phone.SampleLine
import dev.kpui.examples.apps.phone.T9
import dev.kpui.examples.apps.phone.dialSuggestions
import dev.kpui.examples.apps.phone.t9
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** T1 of APPS-ROADMAP.md: the dial pad, its suggestions, and placing a call. */
class DialTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val line = SampleLine()

    /** What the made-up user answers to `CALL_PHONE`; contacts and calls are allowed. */
    private var callPhone = PermissionState.Granted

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

    private fun open(contactsAllowed: Boolean = true): Pair<HeadlessWindow, PhoneModel> {
        lateinit var window: HeadlessWindow
        val model = PhoneModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, SampleContacts(), line)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { PhoneView(model) }
        window.answerRequests = { request ->
            if (request is PermissionRequest) {
                PermissionAnswer(request.permissions.associateWith {
                    when {
                        it == PhonePermissions.CallPhone -> callPhone
                        contactsAllowed -> PermissionState.Granted
                        else -> PermissionState.Denied
                    }
                })
            } else {
                request.fallback
            }
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.type(keys: String) {
        for (key in keys) click("dial.key.$key")
    }

    private fun HeadlessWindow.hold(key: Any, millis: Long) {
        val bounds = boundsOf(key)
        window.mouseDown(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2, touch = true)
        advance(millis)
        window.mouseUp(bounds.x + bounds.width / 2, bounds.y + bounds.height / 2)
        renderFrame()
    }

    private fun HeadlessWindow.callAsks(): List<PermissionRequest> =
        requests.filterIsInstance<PermissionRequest>().filter { PhonePermissions.CallPhone in it.permissions }

    @Test
    fun keysSpellTheStartOfANameOrItsInitials() {
        val anna = Contact(1, "Anna Berg", listOf(PhoneNumber("+49 151 23456789")))
        val joerg = Contact(2, "Jörg Müller-Lüdenscheidt", listOf(PhoneNumber("0170 1")))
        assertEquals("2662", T9.keysOf("Anna"))
        assertTrue(anna.t9("2662"))
        assertTrue(anna.t9("2374"))
        assertTrue(anna.t9("2"))
        assertTrue(anna.t9("22"), "the initials A and B")
        assertFalse(anna.t9("26623"), "a word ends where the name's does")
        assertFalse(anna.t9("3"))
        assertTrue(joerg.t9("5674"), "ö counts as o")
        assertTrue(joerg.t9("6855"), "Müller, ü as u")
        assertTrue(joerg.t9("5833"), "Lüdenscheidt after the hyphen")
        assertTrue(joerg.t9("565"), "the initials J, M and L")
        assertFalse(anna.t9("2*"))
    }

    @Test
    fun suggestionsByNumberComeBeforeThoseByName() {
        val contacts = SampleContacts.defaults
        // 0151 is part of Anna's number; 0, 1 and 5 spell no name.
        assertEquals(listOf("Anna Berg"), dialSuggestions(contacts, "0151").map { it.contact.name })
        // 2662: no number holds it, Anna's name does.
        assertEquals(listOf("Anna Berg"), dialSuggestions(contacts, "2662").map { it.contact.name })
        // 236: Ben Hoffmann's name (BEN), and Ben's 089 7654321 does not hold it.
        assertEquals(listOf("Ben Hoffmann"), dialSuggestions(contacts, "236").map { it.contact.name })
        // Jonas has two numbers; each that matches is offered, the work number for 030.
        val jonas = dialSuggestions(contacts, "030").single()
        assertEquals("Jonas Anders", jonas.contact.name)
        assertEquals("030 1234567", jonas.number.number)
        assertEquals(emptyList(), dialSuggestions(contacts, ""))
    }

    @Test
    fun numbersAreFormattedWhileTyped() {
        val cases = mapOf(
            "0" to "0", "01" to "01", "015" to "015", "0151" to "0151", "01512" to "0151 2",
            "015123456789" to "0151 23456789", "030" to "030", "0301" to "030 1",
            "+49" to "+49", "+4915" to "+49 15", "+49151234" to "+49 151 234",
            "*100#" to "*100#", "112" to "112", "+39347" to "+39347",
        )
        for ((typed, shown) in cases) assertEquals(shown, line.formatTyping(typed), typed)
    }

    @Test
    fun theKeypadTypesFormatsAndSuggests() {
        val (window, model) = open()
        assertEquals(PhoneTab.Keypad, model.tab)
        window.type("0151")
        assertEquals("0151", model.dial.typed)
        assertTrue(window.shows("Anna Berg"))
        window.type("23")
        assertTrue(window.shows("0151 23"))
        window.click("dial.backspace")
        assertEquals("01512", model.dial.typed)
        // A tap on the suggestion takes its whole number.
        window.clickText("Anna Berg")
        assertEquals("+4915123456789", model.dial.typed)
        assertTrue(window.shows("+49 151 23456789"))
    }

    @Test
    fun holdingZeroTypesPlusAndHoldingBackspaceClears() {
        val (window, model) = open()
        window.hold("dial.key.0", 100)
        assertEquals("0", model.dial.typed, "a short press is a 0")
        window.hold("dial.key.0", 700)
        assertEquals("0+", model.dial.typed)
        window.type("49")
        window.hold("dial.backspace", 100)
        assertEquals("0+4", model.dial.typed)
        window.hold("dial.backspace", 700)
        assertEquals("", model.dial.typed)
    }

    @Test
    fun theFirstCallAsksForCallPhoneAndARefusalStillCalls() {
        val (window, model) = open()
        window.type("01701234")
        window.click("dial.call")
        window.advance(0)
        assertEquals(listOf(PlacedCall("01701234", mayCall = true)), line.calls)
        assertEquals(1, window.callAsks().size)
        assertEquals("", model.dial.typed)
        // Refused: the platform's dialer places it.
        callPhone = PermissionState.DeniedForGood
        window.type("0301")
        window.click("dial.call")
        window.advance(0)
        assertEquals(PlacedCall("0301", mayCall = false), line.calls.last())
        // Nothing typed: the call button brings back the last number.
        window.click("dial.call")
        assertEquals("0301", model.dial.typed)
        assertEquals(2, line.calls.size)
    }

    @Test
    fun emergencyNumbersAreCalledWithoutAsking() {
        val (window, _) = open()
        callPhone = PermissionState.DeniedForGood
        window.type("112")
        window.click("dial.call")
        window.advance(0)
        assertEquals(listOf(PlacedCall("112", mayCall = false)), line.calls)
        assertEquals(emptyList(), window.callAsks())
    }

    @Test
    fun theKeypadWorksBeforeContactsMayBeRead() {
        val (window, model) = open(contactsAllowed = false)
        window.type("0151")
        assertFalse(window.shows("Anna Berg"))
        assertFalse(window.shows("Your contacts and calls"))
        window.click("dial.call")
        window.advance(0)
        assertEquals(listOf(PlacedCall("0151", mayCall = true)), line.calls)
        window.click("tab-contacts")
        assertTrue(window.shows("Your contacts and calls"))
        assertEquals(PhoneTab.Contacts, model.tab)
    }

    @Test
    fun aContactsCallButtonCallsItsFirstNumber() {
        val (window, _) = open()
        window.click("tab-contacts")
        window.click("call-1")
        window.advance(0)
        assertEquals(listOf(PlacedCall("+49 151 23456789", mayCall = true)), line.calls)
    }
}
