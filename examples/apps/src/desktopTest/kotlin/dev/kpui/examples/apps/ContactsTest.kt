package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.contacts.Birthdays
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.ContactLabels
import dev.kpui.examples.apps.contacts.ContactPermissions
import dev.kpui.examples.apps.contacts.DraftEmail
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.EditorProblem
import dev.kpui.examples.apps.contacts.PhoneNumber
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.examples.apps.contacts.SampleContacts
import dev.kpui.examples.apps.contacts.matches
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.PlacedCall
import dev.kpui.examples.apps.phone.SampleLine
import dev.kpui.examples.apps.phone.dialSuggestions
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import java.util.Locale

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
    fun thePhonesCountryIsTheFirstThatNamesOneAndNoneIsNoCrash() {
        // The network's first, then the SIM's, then the language's, in capitals.
        assertEquals("AT", PhoneNumbers.country("at", "de", "DE"))
        assertEquals("DE", PhoneNumbers.country("", "de", "AT"))
        assertEquals("AT", PhoneNumbers.country(null, null, "AT"))
        // A region that is a number (Latin American Spanish, es-419) names no country.
        assertEquals("", PhoneNumbers.country(null, "", "419"))
        // No SIM and a language without a region: the Android apps threw here, a call included.
        assertEquals("", PhoneNumbers.country(null, "", ""))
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
        val austrian = Contact(3, "Lena Gruber", listOf(PhoneNumber("+43 650 1234567")))
        assertTrue(austrian.matches("0650 123"))
        assertTrue(austrian.matches("0043650"))
        assertFalse(austrian.matches("0660"))
    }

    @Test
    fun aNumberTypedFromItsStartOnlyMatchesNumbersThatStartSo() {
        // A national "0151" matched any saved "+.. …" number with 151 further on in it, and an
        // international "+49170" any national number with "70" in it: the dial pad offered
        // people whose numbers have nothing to do with what was typed.
        val berlin = Contact(1, "Paul Weber", listOf(PhoneNumber("+49 30 2151234")))
        val munich = Contact(2, "Eva Roth", listOf(PhoneNumber("089 4470123")))
        assertFalse(berlin.matches("0151"))
        assertFalse(munich.matches("+49170"))
        // From their start they still match, also across the two forms.
        assertTrue(berlin.matches("030 215"))
        assertTrue(munich.matches("+4989447"))
        // Digits without a leading 0 or + are looked for anywhere.
        assertTrue(berlin.matches("151"))
        assertTrue(munich.matches("70"))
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
    fun backFromAContactGoesWhereItWasOpened() {
        val (window, model) = openPhone(SampleContacts())
        val jonas = model.contacts.contacts.first { it.id == 2L }
        // From the calls: back there, with the button and with the system's back.
        for (back in listOf({ window.click("contact-back") }, { window.window.back(); Unit })) {
            window.click("tab-recents")
            window.renderFrame()
            model.open(jonas)
            window.renderFrame()
            assertEquals(PhoneTab.Contacts, model.tab)
            back()
            window.renderFrame()
            assertEquals(PhoneTab.Recents, model.tab)
            assertNull(model.contactId)
        }
        // An edit of it in between changes nothing about that.
        model.open(jonas)
        window.renderFrame()
        window.click("contact-edit")
        window.advance(0)
        window.click("editor-name")
        window.window.textInput("!")
        window.click("editor-save")
        window.advance(0)
        model.closeContact()
        assertEquals(PhoneTab.Recents, model.tab)
        // The tab of the contacts leads to their list, and one opened there goes back to it.
        model.open(jonas)
        window.renderFrame()
        window.click("tab-contacts")
        window.renderFrame()
        assertEquals(PhoneTab.Contacts, model.tab)
        assertNull(model.contactId)
        window.click("contact-1")
        window.renderFrame()
        window.click("contact-back")
        assertEquals(PhoneTab.Contacts, model.tab)
    }

    @Test
    fun theContactsAppSendsItsFeedbackUnderItsOwnName() {
        // A computer's contacts are the app's own, and nothing is asked for them.
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }
        val model = PhoneModel(asker, SampleContacts(), contactsOnly = true).also { it.resume() }
        val window = HeadlessWindow(460, 760, clock = VirtualClock()) { PhoneView(model) }
        host = window
        window.advance(0)
        window.renderFrame()
        window.click("feedback")
        window.advance(300)
        window.renderFrame()
        assertTrue(window.shows("Feedback on Contacts"))
    }

    @Test
    fun whereContactsCannotBeWrittenEditingAndAddingGoThroughThePlatformsEditor() {
        val source = SampleContacts(writes = false)
        val (window, model) = openPhone(source)
        window.click("contact-new")
        window.click("contact-1")
        window.renderFrame()
        window.click("contact-edit")
        assertEquals(listOf<Pair<Long?, String>>(null to "", 1L to ""), source.edits)
        assertEquals(1L, model.openContact?.id)
    }

    // T7: kpui's own editor.

    @Test
    fun aNewContactIsWrittenAndItsPageOpens() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        window.click("contact-new")
        window.advance(0)
        assertTrue(window.shows("New contact"))
        assertTrue(window.shows("Saved to: This phone"))
        assertFalse(window.shows("Keypad"), "the editor lies over the pages and their bar")
        val editor = model.editor!!
        assertFalse(editor.canSave)

        // The name has the focus; a name alone is enough.
        window.window.textInput("Nora Lang")
        assertEquals("Nora Lang", editor.name)
        assertTrue(editor.canSave)
        window.click("editor-number-0")
        window.window.textInput("0660 1234567")
        window.click("editor-label-0-Work")
        // The whole row takes the tap, and so does its switch.
        window.click("editor-star-row")
        assertTrue(editor.starred)
        window.click("editor-star")
        assertFalse(editor.starred)
        window.click("editor-star-row")
        assertTrue(editor.canSave)
        window.click("editor-save")
        window.advance(0)

        assertEquals(listOf(ContactDraft(null, "Nora Lang", listOf(DraftNumber("0660 1234567", "Work")), starred = true)), source.saved)
        assertNull(model.editor)
        assertEquals("Nora Lang", model.openContact?.name)
        assertTrue(window.shows("0660 1234567"))
        assertEquals(emptyList(), source.edits)
    }

    @Test
    fun anEditChangesAddsAndRemovesNumbers() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        // Jonas Anders, further down the list than a window shows.
        model.open(model.contacts.contacts.first { it.id == 2L })
        window.advance(0)
        window.click("contact-edit")
        window.advance(0)
        assertTrue(window.shows("Edit contact"))
        val editor = model.editor!!
        assertEquals(listOf("0170 9876543", "030 1234567"), editor.numbers.map { it.number })
        assertFalse(editor.canSave, "nothing changed yet")

        // The work number goes, a home number comes, and the mobile number becomes "Other".
        val (mobile, work) = editor.numbers.map { it.key }
        window.click("editor-remove-$work")
        window.click("editor-add-number")
        window.advance(0)
        // The new row has the caret, and the first label that is free.
        window.window.textInput("089 555")
        assertEquals(listOf("Mobile", "Home"), editor.numbers.map { it.label })
        window.click("editor-label-$mobile-Other")
        window.click("editor-save")
        window.advance(0)

        val written = source.saved.single()
        assertEquals(2L, written.id)
        assertEquals(listOf(DraftNumber("0170 9876543", "Other", row = 0), DraftNumber("089 555", "Home")), written.numbers)
        assertNull(model.editor)
        val jonas = model.openContact!!
        assertEquals(listOf(PhoneNumber("0170 9876543", "Other"), PhoneNumber("089 555", "Home")), jonas.numbers)
        assertEquals("Jonas Anders", jonas.name)
    }

    @Test
    fun leavingWithChangesAsksAndWithoutDoesNot() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        window.click("contact-1")
        window.renderFrame()
        window.click("contact-edit")
        window.advance(0)
        // Nothing changed: the cross closes at once, back on the contact's page.
        window.click("editor-close")
        window.advance(0)
        assertNull(model.editor)
        assertEquals(1L, model.openContact?.id)

        window.click("contact-edit")
        window.advance(0)
        window.click("editor-name")
        window.window.textInput("!")
        assertTrue(window.window.back())
        window.advance(0)
        assertTrue(window.shows("Discard your changes?"))
        assertTrue(model.editor != null)
        window.clickText("Keep editing")
        window.advance(0)
        assertTrue(model.editor != null)
        window.click("editor-close")
        window.advance(0)
        window.click("confirm-action")
        window.advance(0)
        assertNull(model.editor)
        assertTrue(source.saved.isEmpty())
        assertEquals("Anna Berg", model.openContact?.name)
    }

    @Test
    fun goingOnInThePhonesEditorAsksBeforeItDropsWhatWasTyped() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        window.click("contact-1")
        window.renderFrame()
        window.click("contact-edit")
        window.advance(0)
        window.click("editor-name")
        window.window.textInput("!")
        window.click("editor-elsewhere")
        window.advance(0)
        assertTrue(source.edits.isEmpty())
        window.clickText("Keep editing")
        window.advance(300)
        assertTrue(model.editor?.changed == true)
        window.click("editor-elsewhere")
        window.advance(0)
        window.click("confirm-action")
        window.advance(0)
        assertNull(model.editor)
        assertEquals(listOf<Pair<Long?, String>>(1L to ""), source.edits)
    }

    @Test
    fun aRefusalOrAFailedSaveKeepsTheEditorOpenAndSaysWhy() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        var writing = PermissionState.Denied
        window.answerRequests = { r ->
            if (r is PermissionRequest && ContactPermissions.Write in r.permissions) PermissionAnswer(mapOf(ContactPermissions.Write to writing)) else r.fallback
        }
        window.click("contact-new")
        window.advance(0)
        window.click("editor-number-0")
        window.window.textInput("0151 000")
        window.click("editor-save")
        window.advance(0)
        // The words wrap, so they are looked for line by line.
        fun says(words: String) = window.find { it.text?.contains(words) == true }.isNotEmpty()
        assertEquals(EditorProblem.NotAllowed, model.editor?.problem)
        assertTrue(says("may not change your contacts"))
        assertTrue(source.saved.isEmpty())

        writing = PermissionState.DeniedForGood
        window.click("editor-save")
        window.advance(0)
        assertEquals(EditorProblem.NotAllowedForGood, model.editor?.problem)
        assertTrue(window.shows("Open the settings"))

        writing = PermissionState.Granted
        source.saves = false
        window.click("editor-save")
        window.advance(0)
        assertEquals(EditorProblem.Failed, model.editor?.problem)
        assertTrue(says("could not be saved"))

        // The way on to the platform's editor takes the number along.
        window.click("editor-elsewhere")
        window.advance(0)
        assertNull(model.editor)
        assertEquals(listOf<Pair<Long?, String>>(null to "0151 000"), source.edits)
    }

    @Test
    fun emailAddressesAreAddedLabelledAndRemoved() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        window.click("contact-1")
        window.renderFrame()
        window.click("contact-edit")
        window.advance(0)
        val editor = model.editor!!
        assertEquals(emptyList(), editor.emails, "no empty address row to start with")
        window.click("editor-add-email")
        window.advance(0)
        // The new row has the caret.
        window.window.textInput("anna@example.org")
        val key = editor.emails.single().key
        assertEquals("Home", editor.emails.single().label)
        window.click("editor-email-label-$key-Work")
        assertTrue(editor.canSave)
        window.click("editor-save")
        window.advance(0)
        assertEquals(listOf(DraftEmail("anna@example.org", "Work")), source.saved.single().emails)
        assertEquals(listOf("anna@example.org"), source.emails(1))

        // Read back on the next edit, and taken away again.
        window.click("contact-edit")
        window.advance(0)
        val again = model.editor!!
        assertEquals(listOf("anna@example.org" to "Work"), again.emails.map { it.address to it.label })
        window.click("editor-remove-email-${again.emails.single().key}")
        window.click("editor-save")
        window.advance(0)
        assertEquals(emptyList(), source.emails(1))
        assertEquals(listOf(PhoneNumber("+49 151 23456789", "Mobile")), model.openContact?.numbers, "the numbers stay")
    }

    @Test
    fun labelsAreNamedInEnglishAsTheRestOfTheApp() {
        // Android's type numbers (ContactsContract.CommonDataKinds.Phone and Email).
        assertEquals(listOf("Mobile", "Home", "Work", "Other"), ContactLabels.numberLabels)
        assertEquals(listOf("Home", "Work", "Other"), ContactLabels.emailLabels)
        assertEquals("Work mobile", ContactLabels.number(17, null))
        assertEquals("Mobile", ContactLabels.email(4, null))
        // A label of the user's own stays as written, except one an account wrote in capitals.
        assertEquals("Ferienhaus", ContactLabels.number(ContactLabels.CUSTOM, "Ferienhaus"))
        assertEquals("Mobile", ContactLabels.number(ContactLabels.CUSTOM, "MOBILE"))
        assertEquals("Other", ContactLabels.number(ContactLabels.CUSTOM, " "))
        assertEquals("Other", ContactLabels.number(99, null), "a type newer than the table")
        // Samsung's accounts on the phone and on the SIM are named by their types.
        assertEquals("This phone", ContactLabels.accountName("vnd.sec.contact.phone", "vnd.sec.contact.phone"))
        assertEquals("SIM", ContactLabels.accountName("vnd.sec.contact.sim", "vnd.sec.contact.sim"))
        assertEquals("anna@example.org", ContactLabels.accountName("com.google", "anna@example.org"))
        assertEquals("This phone", ContactLabels.accountName(null, null))
    }

    @Test
    fun theEditorSpeaksEnglishWhateverThePhonesLanguage() {
        val before = Locale.getDefault()
        for (language in listOf(Locale.GERMANY, Locale.UK)) {
            Locale.setDefault(language)
            try {
                val source = SampleContacts()
                val (window, model) = openPhone(source)
                val shown = LinkedHashSet<String>()
                fun look() {
                    window.renderFrame()
                    window.find { it.text != null }.mapTo(shown) { it.text!! }
                }
                window.click("contact-new")
                window.advance(0)
                window.click("editor-add-email")
                window.advance(0)
                look()
                // The question when leaving with changes.
                window.window.textInput("x@example.org")
                window.click("editor-close")
                window.advance(0)
                look()
                window.click("confirm-action")
                window.advance(0)
                // An existing contact, its delete question, and a refused save.
                model.open(model.contacts.contacts.first { it.id == 2L })
                window.advance(0)
                window.click("contact-edit")
                window.advance(0)
                look()
                window.click("editor-delete")
                window.advance(0)
                look()
                window.click("confirm-cancel")
                window.advance(0)
                window.answerRequests = { r -> if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { PermissionState.DeniedForGood }) else r.fallback }
                window.click("editor-add-number")
                window.window.textInput("089 1")
                window.click("editor-save")
                window.advance(0)
                look()

                val text = shown.joinToString(" | ")
                for (word in listOf("Mobile", "Home", "Work", "Other", "Delete this contact?", "Discard your changes?", "Open the settings")) {
                    assertTrue(word in text, "$language: \"$word\" in $text")
                }
                val german = Regex("\\b(Mobil|Privat|Arbeit|Geschäftlich|Sonstige|Andere|Speichern|Abbrechen|Löschen|Verwerfen|Kontakt|Einstellungen|Telefon)\\b|[äöüßÄÖÜ]")
                assertNull(german.find(text), "$language: no German in $text")
                host?.dispose()
                host = null
            } finally {
                Locale.setDefault(before)
            }
        }
    }

    @Test
    fun aContactsPageTakesTheColourOfWhatHeadsIt() {
        fun photo(color: Int): Image {
            val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(96, 96)
            surface.canvas.clear(color)
            return Image(96, 96, surface.makeImageSnapshot())
        }
        val numbers = List(9) { PhoneNumber("0650 123456$it", "Mobile") }
        val source = SampleContacts(
            listOf(
                Contact(1, "Anna Sky", numbers, photo = photo(0xFF2060D0.toInt())),
                Contact(2, "Bert Grey", numbers, photo = photo(0xFF808080.toInt())),
                Contact(3, "Cora Plain", numbers),
            ),
        )
        val (window, model) = openPhone(source)

        /** The page beside the portrait on the left, clear of any text. */
        fun beside(id: Long, before: () -> Unit = {}): Color {
            model.open(model.contacts.contacts.first { it.id == id })
            window.advance(0)
            before()
            val picture = org.jetbrains.skia.Bitmap.makeFromImage(org.jetbrains.skia.Image.makeFromEncoded(window.renderPng()))
            val scale = picture.width / 390
            return Color(picture.getColor(115 * scale, 124 * scale))
        }
        fun strength(color: Color) = maxOf(color.red, color.green, color.blue) - minOf(color.red, color.green, color.blue)

        val plain = beside(2)
        val blue = beside(1)
        assertTrue(blue.blue - blue.red > 15, "the photo's blue: $blue")
        assertTrue(strength(plain) < 10, "a grey photo gives none: $plain")
        assertTrue(strength(beside(3)) > 15, "the colour of the initials")
        // The light goes with the portrait when the page scrolls.
        val scrolled = beside(1) { window.window.scroll(200f, 500f, 0f, 400f); window.advance(16) }
        assertTrue(strength(scrolled) < 10, "$scrolled")
    }

    @Test
    fun deletingAContactAsksFirst() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        model.open(model.contacts.contacts.first { it.id == 2L })
        window.advance(0)
        window.click("contact-edit")
        window.advance(0)

        // Cancel keeps it.
        window.click("editor-delete")
        window.advance(0)
        assertTrue(window.shows("Delete this contact?"))
        window.click("confirm-cancel")
        window.advance(0)
        assertTrue(source.deleted.isEmpty())
        assertTrue(model.editor != null)

        window.click("editor-delete")
        window.advance(0)
        window.click("confirm-action")
        window.advance(0)
        assertEquals(listOf(2L), source.deleted)
        assertNull(model.editor)
        assertNull(model.openContact, "back on the list")
        assertTrue(model.contacts.contacts.none { it.id == 2L })
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertFalse(window.shows("Jonas Anders"))
    }

    @Test
    fun aNewContactHasNothingToDelete() {
        val (window, model) = openPhone(SampleContacts())
        window.click("contact-new")
        window.advance(0)
        assertFalse(model.editor!!.canDelete)
        assertFalse(window.shows("Delete contact"))
    }

    @Test
    fun aRefusedDeleteKeepsTheContactAndSaysWhy() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        var writing = PermissionState.Denied
        window.answerRequests = { r ->
            if (r is PermissionRequest && ContactPermissions.Write in r.permissions) PermissionAnswer(mapOf(ContactPermissions.Write to writing)) else r.fallback
        }
        window.click("contact-1")
        window.renderFrame()
        window.click("contact-edit")
        window.advance(0)
        window.click("editor-delete")
        window.advance(0)
        window.click("confirm-action")
        window.advance(0)
        assertEquals(EditorProblem.NotAllowed, model.editor?.problem)
        assertTrue(source.deleted.isEmpty())

        // Allowed, but the source keeps it (another app's contact).
        writing = PermissionState.Granted
        source.saves = false
        window.click("editor-delete")
        window.advance(0)
        window.click("confirm-action")
        window.advance(0)
        assertEquals(EditorProblem.NotDeleted, model.editor?.problem)
        assertEquals(1L, model.openContact?.id)
    }

    @Test
    fun aContactWithoutANumberIsSavedListedAndFound() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        window.click("contact-new")
        window.advance(0)
        val editor = model.editor!!
        window.click("editor-add-email")
        window.advance(0)
        window.window.textInput("aaron@example.org")
        assertTrue(editor.canSave, "an address is enough")
        window.click("editor-name")
        window.window.textInput("Aaron Abel")
        window.click("editor-save")
        window.advance(0)

        // Their page has the address, and nothing to call.
        val saved = model.openContact!!
        assertEquals("Aaron Abel" to emptyList<PhoneNumber>(), saved.name to saved.numbers)
        assertTrue(window.shows("aaron@example.org"))
        assertEquals(emptyList(), window.find { it.key == "contact-call" })

        // In the list, first by name, the address stands where a number would.
        model.closeContact()
        window.advance(0)
        assertTrue(window.shows("Aaron Abel"))
        assertTrue(window.shows("aaron@example.org"))
        assertEquals(emptyList(), window.find { it.key == "call-${saved.id}" })
        model.contacts.query = "aaron@"
        assertEquals(listOf(saved.id), model.contacts.shown.map { it.id })
        // The keypad suggests numbers: 22766 spells "Aaron", and there is none to dial.
        assertEquals(emptyList(), dialSuggestions(model.contacts.contacts, "22766"))
    }

    @Test
    fun birthdaysAreDaysWithOrWithoutAYear() {
        assertEquals("1990-05-01", Birthdays.of("1", "5", "1990"))
        assertEquals("--02-29", Birthdays.of("29", "02", ""))
        for ((day, month, year) in listOf(Triple("29", "2", "1990"), Triple("31", "4", ""), Triple("1", "13", ""), Triple("0", "1", ""), Triple("1", "5", "90"), Triple("", "5", "1990"))) {
            assertNull(Birthdays.of(day, month, year), "$day.$month.$year")
        }
        assertEquals("1 May 1990", Birthdays.words("1990-05-01"))
        assertEquals("29 February", Birthdays.words("--02-29"))
        assertEquals(Triple("1", "5", ""), Birthdays.parts("--05-01"))
    }

    @Test
    fun aBirthdayIsTypedShownAndTakenAway() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        window.click("contact-1")
        window.renderFrame()
        window.click("contact-edit")
        window.advance(0)
        val editor = model.editor!!
        window.swipe("editor-page", 0f, -500f)
        window.advance(1000)
        window.click("editor-add-birthday")
        window.advance(0)
        assertFalse(editor.canSave, "nothing typed yet")
        // The first field has the caret.
        window.window.textInput("31")
        window.click("editor-birthday-month"); window.window.textInput("4")
        window.renderFrame()
        assertTrue(window.shows("There is no such day."))
        assertTrue(editor.changed, "leaving asks first")
        assertFalse(editor.canSave)
        window.click("editor-birthday-month"); window.window.textInput("2")
        window.renderFrame()
        editor.setBirthday("3", "12", "1990")
        window.renderFrame()
        assertTrue(window.shows("3 December 1990"))
        window.click("editor-save")
        window.advance(0)
        assertEquals("1990-12-03", source.saved.single().birthday)
        assertTrue(window.shows("3 December 1990"), "it is on the contact's page")

        window.click("contact-edit")
        window.advance(0)
        val again = model.editor!!
        assertEquals(Triple("3", "12", "1990"), again.typedBirthday)
        assertFalse(again.changed)
        again.removeBirthday()
        assertTrue(again.canSave)
        window.click("editor-save")
        window.advance(0)
        assertEquals("", source.saved.last().birthday)
        assertFalse(window.shows("Birthday"))
    }

    @Test
    fun aNumberFromTheCallLogStartsANewContact() {
        val source = SampleContacts()
        val (window, model) = openPhone(source)
        model.edit(null, "+43 660 1234567")
        window.advance(0)
        val editor = model.editor!!
        assertEquals(listOf("+43 660 1234567"), editor.numbers.map { it.number })
        assertTrue(editor.canSave, "a number is enough")
        window.click("editor-name")
        window.window.textInput("Lena")
        window.click("editor-save")
        window.advance(0)
        assertEquals("Lena", model.openContact?.name)
        assertEquals(PhoneTab.Contacts, model.tab)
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
        assertTrue(PhoneNumbers.sameAnywhere("0650 1234567", "+43 650 1234567"))
        assertTrue(PhoneNumbers.sameAnywhere("+49 151 23456789", "0151 23456789"))
        assertFalse(PhoneNumbers.sameAnywhere("0650 1234567", "+43 660 1234567"))
        assertFalse(PhoneNumbers.sameAnywhere("112", "+49112"))
    }
}
