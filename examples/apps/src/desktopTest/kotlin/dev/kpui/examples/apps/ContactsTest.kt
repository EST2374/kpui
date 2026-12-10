package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.PhoneNumber
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.contacts.matches
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.PlacedCall
import dev.kpui.examples.apps.phone.SampleLine
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** U3 of APPS-ROADMAP.md: contacts as a source, looked up by number and searched, in the phone app. */
class ContactsTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null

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

    @Test
    fun aNumberWrittenInAnyFormFindsTheSameContact() = runBlocking {
        val source = SampleContacts()
        for (written in listOf("+49 151 23456789", "0151 23456789", "0049151/23456789", "+4915123456789")) {
            assertEquals("Anna Berg", source.lookup(written)?.name, written)
        }
        assertEquals("Jonas Anders", source.lookup("+49 30 1234567")?.name)
        assertNull(source.lookup("0151 23456780"))
        // Short numbers stay as they are and match only themselves.
        assertEquals("112", PhoneNumbers.normalized("112"))
        assertFalse(PhoneNumbers.same("112", "0112"))
    }

    @Test
    fun searchFindsWordsOfNamesAndDigitsOfNumbers() {
        val anna = Contact(1, "Anna Berg", listOf(PhoneNumber("+49 151 23456789")))
        val jonas = Contact(2, "Jonas Anders", listOf(PhoneNumber("0170 9876543")))
        assertTrue(anna.matches("an"))
        assertTrue(jonas.matches("an"))
        assertTrue(anna.matches("berg"))
        assertFalse(anna.matches("erg"))
        assertTrue(anna.matches("0151"))
        assertTrue(anna.matches("151 234"))
        assertTrue(jonas.matches("+49170"))
        assertFalse(jonas.matches("0151"))
        assertFalse(anna.matches("5"))
        // National form in another country, without knowing its code.
        val austrian = Contact(3, "Lena Gruber", listOf(PhoneNumber("+43 650 4201076")))
        assertTrue(austrian.matches("0650 420"))
        assertTrue(austrian.matches("0043650"))
        assertFalse(austrian.matches("0660"))
    }

    private fun openPhone(source: SampleContacts, line: SampleLine = SampleLine()): Pair<HeadlessWindow, PhoneModel> {
        lateinit var window: HeadlessWindow
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }
        val model = PhoneModel(asker, source, line)
        model.tab = PhoneTab.Contacts
        // The desktop's answer: permissions are granted.
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { PhoneView(model) }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    @Test
    fun allowedThePhoneAppListsTheContactsUnderTheirInitials() {
        val (window, model) = openPhone(SampleContacts())
        assertTrue(model.contacts.loaded)
        assertTrue(window.shows("Anna Berg"))
        assertTrue(window.shows("A"))
        assertTrue(window.shows("B"))
        assertTrue(window.shows("Mobile · +49 151 23456789"))
    }

    @Test
    fun nothingIsReadBeforeTheAppMay() {
        var read = 0
        val source = object : dev.kpui.examples.apps.contacts.ContactSource {
            override suspend fun contacts(): List<Contact> { read++; return emptyList() }
            override suspend fun lookup(number: String): Contact? = null
        }
        lateinit var window: HeadlessWindow
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }
        val model = PhoneModel(asker, source)
        model.tab = PhoneTab.Contacts
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { PhoneView(model) }
        host = window
        window.answerRequests = { r ->
            if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.Denied }) else r.fallback
        }
        model.resume()
        window.advance(0)
        assertEquals(0, read)
        assertFalse(model.contacts.loaded)
    }

    @Test
    fun theSearchFieldNarrowsTheList() {
        val (window, model) = openPhone(SampleContacts())
        window.click("contact-search")
        window.window.textInput("an")
        window.renderFrame()
        assertEquals("an", model.contacts.query)
        assertTrue(window.shows("Anna Berg"))
        assertTrue(window.shows("Jonas Anders"))
        assertFalse(window.shows("Mia Schneider"))
        window.window.textInput("x")
        window.renderFrame()
        assertTrue(window.shows("No contact matches."))
    }

    @Test
    fun theLetterBarJumpsToALetter() {
        // Five contacts for each letter: far more than one screen holds.
        val people = ('A'..'Z').flatMap { letter ->
            (1..5).map { n -> Contact(letter.code * 10L + n, "$letter${"x".repeat(n)} Person", listOf(PhoneNumber("0151 ${letter.code}$n", "Mobile"))) }
        }
        val (window, model) = openPhone(SampleContacts(people))
        assertTrue(window.shows("Ax Person"))
        assertFalse(window.shows("Zxxxxx Person"))
        val bar = window.boundsOf("letter-bar")
        // The last slot of the bar is Z.
        window.click(bar.x + bar.width / 2, bar.bottom - 10f)
        window.renderFrame()
        assertTrue(window.shows("Zx Person"))
        assertFalse(window.shows("Ax Person"))
        // A search hides the bar: there is nothing to jump between.
        model.contacts.query = "Ax"
        window.renderFrame()
        assertTrue(window.find { it.key == "letter-bar" }.isEmpty())
    }

    @Test
    fun aContactSavedElsewhereShowsAtOnce() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        model.contacts.query = "zoe"
        window.renderFrame()
        assertTrue(window.shows("No contact matches."))
        source.add(Contact(99, "Zoe Lange", listOf(PhoneNumber("0151 0000000", "Mobile"))))
        window.advance(0)
        assertTrue(window.shows("Zoe Lange"))
    }

    // T7: a contact's page.

    @Test
    fun aTapOnAContactOpensItsPageWithNumbersAndCalls() {
        val line = SampleLine()
        val (window, model) = openPhone(SampleContacts(), line)
        // Jonas is below the favourites: the search brings him up.
        model.contacts.query = "jonas"
        window.renderFrame()
        window.click("contact-2")
        window.advance(0)
        assertEquals(2L, model.contactId)
        model.contacts.query = ""
        // Jonas has two numbers, each its own row, and the made-up log has calls with him.
        assertTrue(window.shows("Jonas Anders"))
        assertTrue(window.shows("0170 9876543"))
        assertTrue(window.shows("Work"))
        assertTrue(window.shows("Calls"))
        assertFalse(window.shows("Anna Berg"))
        // Nothing was called by opening it; the second number calls that one.
        assertEquals(emptyList(), line.calls)
        window.click("number-030 1234567")
        assertEquals(listOf(PlacedCall("030 1234567", true)), line.calls)
        window.click("message-0170 9876543")
        assertEquals(listOf("0170 9876543"), line.messages)
        // Back goes to the list.
        window.click("contact-back")
        window.renderFrame()
        assertNull(model.contactId)
        assertTrue(window.shows("Anna Berg"))
    }

    @Test
    fun editingAndAddingGoThroughThePlatformsEditor() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        window.click("contact-new")
        window.click("contact-1")
        window.renderFrame()
        window.click("contact-edit")
        assertEquals(listOf<Pair<Long?, String>>(null to "", 1L to ""), source.edits)
        assertEquals(1L, model.openContact?.id)
    }

    @Test
    fun aCallFromAContactLeadsToTheirPage() {
        val (window, model) = openPhone(SampleContacts())
        window.click("tab-recents")
        window.advance(0)
        window.clickText("Anna Berg (2)")
        window.renderFrame()
        window.click("call-contact")
        window.renderFrame()
        assertEquals(PhoneTab.Contacts, model.tab)
        assertEquals(1L, model.contactId)
        assertTrue(window.shows("Mobile"))
    }

    @Test
    fun callsMatchAContactInAnotherCountrysForm() {
        // An Austrian phone: the log has "0650 …", the contact "+43 650 …".
        assertTrue(PhoneNumbers.sameAnywhere("0650 4201076", "+43 650 4201076"))
        assertTrue(PhoneNumbers.sameAnywhere("+49 151 23456789", "0151 23456789"))
        assertFalse(PhoneNumbers.sameAnywhere("0650 4201076", "+43 660 4201076"))
        assertFalse(PhoneNumbers.sameAnywhere("112", "+49112"))
    }
}
