package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.FakeServer
import dev.kpui.backend.MemorySyncStore
import dev.kpui.backend.MemoryVault
import dev.kpui.backend.SyncStatus
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.stored.ContactsSync
import dev.kpui.examples.apps.contacts.DraftEmail
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.stored.StoredContacts
import dev.kpui.examples.apps.contacts.stored.VCard
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.apps.phone.phoneThemes
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.util.Base64
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** The contacts in a folder ([StoredContacts]), their vCards, and their sync, against a server made up in memory. */
class ContactsSyncTest {
    private var now = 1_796_000_000_000L
    // The sync's own rounds wait for this clock: they would run beside the test's on another thread.
    private val clock = VirtualClock().also { Kpui.uiDispatcher = it }
    private val server = FakeServer { now }
    private val account = server.addUser("anna", "secret-password")
    private val folder = createTempDirectory("kpui-contacts").toFile()
    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    private inner class Device(val name: String) {
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo(name, "linux"), MemoryVault()) { server.transport(name) }
        val source = open()
        val sync = ContactsSync(source, backend, MemorySyncStore(), { now }, listen = false)

        fun open() = StoredContacts(JavaFolder(File(folder, name)), { now }, Dispatchers.Unconfined) { ContactsSync.place(backend, name) }

        fun signIn() = runBlocking { assertTrue(backend.signIn("localhost:8080", "anna", "secret-password"), backend.signInError) }

        fun syncNow() = runBlocking {
            now += 1000
            sync.sync.syncNow()
            assertTrue(sync.sync.status is SyncStatus.Synced, "$name: ${sync.sync.status}")
        }

        fun save(draft: ContactDraft): Long = runBlocking {
            now += 1000
            assertNotNull(source.save(draft))
        }

        fun edit(person: String, change: (ContactDraft) -> ContactDraft) = runBlocking {
            val id = source.contacts().first { it.name == person }.id
            save(change(source.draft(id)!!))
        }

        fun shows(from: StoredContacts = source): List<String> = runBlocking {
            from.contacts().map { c -> (if (c.starred) "*" else "") + c.name + (c.numbers + c.emails).joinToString("") { " ${it.label}:${it.number}" } }
        }

        fun card(person: String) = File(folder, name).walk().filter { it.extension == "vcf" }.map { it.readText() }.first { person in it }
    }

    private fun person(name: String, vararg numbers: Pair<String, String>) = ContactDraft(null, name, numbers.map { DraftNumber(it.second, it.first) })

    @Test
    fun whatAnotherProgramWroteIsThereOnceReadAgain() = runBlocking {
        val phone = Device("phone")
        phone.save(person("Anna", "Mobile" to "0650 1"))
        val anna = phone.source.contacts().single().id
        var told = 0
        phone.source.observe { told++ }

        val book = File(folder, "phone/personal")
        File(book, "zoe.vcf").writeText(VCard.create(person("Zoe", "Home" to "01 2"), "zoe", now))
        assertEquals(listOf("Anna Mobile:0650 1"), phone.shows())
        phone.source.store.loadAgain()
        assertEquals(listOf("Anna Mobile:0650 1", "Zoe Home:01 2"), phone.shows())
        assertEquals(1, told)
        assertEquals(anna, phone.source.contacts().first().id)

        File(book, "zoe.vcf").delete()
        phone.source.store.loadAgain()
        assertEquals(listOf("Anna Mobile:0650 1"), phone.shows())
    }

    // As an iPhone writes a card, with a picture and a label of its own.
    private val apple = """
        BEGIN:VCARD
        VERSION:3.0
        PRODID:-//Apple Inc.//iPhone OS 18.0//EN
        UID:apple-1
        N:van der Berg;Anna;Maria;Dr.;
        FN:Dr. Anna Maria van der Berg
        ORG:Müller\, Söhne & Co;Einkauf
        item1.TEL;type=pref:+43 660 1234567
        item1.X-ABLabel:Ferienhaus
        TEL;type=CELL;type=VOICE;type=pref:0650 7654321
        item2.EMAIL;type=INTERNET:anna@example.org
        item2.X-ABLabel:_${'$'}!<School>!${'$'}_
        item3.ADR;type=HOME:;;Hauptstraße 1;Wien;;1010;Österreich
        item3.X-ABADR:at
        BDAY:1990-05-01
        PHOTO;ENCODING=b;TYPE=PNG:${Base64.getEncoder().encodeToString(ByteArray(120) { it.toByte() })}
        REV:2026-01-01T10:00:00Z
        END:VCARD
    """.trimIndent().replace("\n", "\r\n") + "\r\n"

    @Test
    fun aCardOfAnotherProgramKeepsWhatItHas() {
        val card = VCard(apple)
        assertEquals("Dr. Anna Maria van der Berg", card.name)
        assertEquals(listOf("Ferienhaus" to "+43 660 1234567", "Mobile" to "0650 7654321"), card.numbers.map { it.label to it.number })
        assertEquals(listOf("School" to "anna@example.org"), card.emails.map { it.label to it.number })
        assertEquals(120, card.photo!!.size)

        val numbers = listOf(DraftNumber("+43 660 1234567", "Ferienhaus", 0), DraftNumber("0650 7654322", "Work", 1), DraftNumber("01 23", "Oma, Opa"))
        val changed = card.with(ContactDraft(1, card.name, numbers, true, listOf(DraftEmail("anna@example.org", "School", 0)), "1990-05-01"), now)
        val after = VCard(changed)
        assertEquals(card.name, after.name)
        assertTrue(after.starred)
        assertEquals(listOf("Ferienhaus" to "+43 660 1234567", "Work" to "0650 7654322", "Oma, Opa" to "01 23"), after.numbers.map { it.label to it.number })
        for (kept in listOf("N:van der Berg;Anna;Maria;Dr.;", "BDAY:1990-05-01", "ORG:Müller\\, Söhne & Co;Einkauf", "X-ABADR:at", "TEL;TYPE=WORK;TYPE=PREF:0650 7654322")) {
            assertTrue(kept in changed, changed)
        }
        assertEquals(card.photo!!.toList(), after.photo!!.toList())
        assertFalse("2026-01-01" in changed)

        // Another name, without a number and an address.
        val renamed = VCard(after.with(ContactDraft(1, "Anna Huber"), now))
        assertEquals("Anna Huber", renamed.name)
        assertEquals(emptyList(), renamed.numbers + renamed.emails)
        assertTrue("N:Huber;Anna;;;" in renamed.text && "Hauptstraße" in renamed.text)
    }

    @Test
    fun aBirthdayIsWrittenChangedAndTakenAway() {
        val card = VCard(apple)
        fun with(day: String, on: VCard = card) = VCard(on.with(ContactDraft(1, on.name, birthday = day), now))
        assertEquals("1991-06-02", with("1991-06-02").person.birthday)
        assertFalse("1990-05-01" in with("1991-06-02").text)
        // Without a year as Apple's programs read it.
        val yearless = with("--02-29")
        assertTrue("BDAY;X-APPLE-OMIT-YEAR=1604:1604-02-29" in yearless.text, yearless.text)
        assertEquals("--02-29", yearless.person.birthday)
        assertFalse("BDAY" in with("", yearless).text)
        // What this app cannot read is not lost by a change of something else.
        val words = VCard("BEGIN:VCARD\nFN:Zoë\nBDAY;VALUE=text:in spring\nEND:VCARD")
        assertEquals("", words.person.birthday)
        assertTrue("in spring" in with("", words).text)
        assertEquals("1990-05-01", VCard(VCard.create(ContactDraft(null, "Zoë", birthday = "1990-05-01"), "x", now)).person.birthday)

        val pc = Device("pc")
        pc.save(ContactDraft(null, "Anna Berg", birthday = "1990-05-01"))
        assertEquals(listOf("1990-05-01"), runBlocking { pc.source.contacts() }.map { it.birthday })
        pc.edit("Anna Berg") { assertEquals("1990-05-01", it.birthday); it.copy(starred = true) }
        assertEquals("1990-05-01", runBlocking { pc.source.contacts() }.single().birthday)
    }

    @Test
    fun olderCardsAndNoNamesAreRead() {
        val old = VCard("BEGIN:VCARD\nVERSION:2.1\nN:Doe;John\nTEL;HOME;VOICE:123\nTEL;WORK;FAX:456\nTEL;TYPE=\"cell,work\":789\nEND:VCARD\n")
        assertEquals("John Doe", old.name)
        assertEquals(listOf("Home", "Work fax", "Work mobile"), old.numbers.map { it.label })
        val nameless = VCard(VCard.create(person("", "Mobile" to "0650 1"), "x", now))
        assertEquals("", nameless.name)
        assertTrue("FN:0650 1" in nameless.text)
        assertEquals("Zoë", VCard(nameless.with(ContactDraft(1, "Zoë"), now)).name)
        assertEquals("", VCard("nonsense").name)
        assertNull(VCard("BEGIN:VCARD\nPHOTO;VALUE=uri:http://example.org/x.png\nEND:VCARD").photo)
    }

    @Test
    fun peopleStayInTheFolder() {
        val pc = Device("pc")
        pc.save(person("Ben Hoffmann", "Home" to "089 7654321").copy(starred = true))
        val mail = pc.save(ContactDraft(null, "", emails = listOf(DraftEmail("news@example.org", "Work"))))
        assertEquals(listOf("*Ben Hoffmann Home:089 7654321", "news@example.org Work:news@example.org"), pc.shows())
        assertEquals(pc.shows(), pc.shows(pc.open()))
        assertEquals("Ben Hoffmann", runBlocking { pc.source.lookup("+49 89 7654321") }?.name)
        assertTrue(runBlocking { pc.open().delete(mail) }, "the ids are the same after a restart")
        assertEquals(1, pc.shows(pc.open()).size)
    }

    @Test
    fun twoDevicesHaveTheSamePeople() {
        val pc = Device("pc")
        val phone = Device("phone")
        pc.save(person("Anna Berg", "Mobile" to "1"))
        phone.save(person("Ben Hoffmann", "Mobile" to "2"))
        pc.signIn(); phone.signIn()
        pc.syncNow(); phone.syncNow(); pc.syncNow()
        assertEquals(listOf("Anna Berg Mobile:1", "Ben Hoffmann Mobile:2"), pc.shows())
        assertEquals(pc.shows(), phone.shows())
        assertEquals(1, server.items(account, "address_books").size)

        // Apart, both add a number, one gives an address and the other a star: all of it stays.
        pc.edit("Anna Berg") { it.copy(numbers = it.numbers + DraftNumber("11", "Work"), emails = listOf(DraftEmail("a@example.org", "Home"))) }
        phone.edit("Anna Berg") { it.copy(numbers = it.numbers + DraftNumber("12", "Home"), starred = true) }
        phone.edit("Ben Hoffmann") { it.copy(numbers = emptyList(), emails = listOf(DraftEmail("b@example.org", "Home"))) }
        phone.syncNow(); pc.syncNow(); phone.syncNow()
        assertEquals(listOf("*Anna Berg Mobile:1 Home:12 Work:11 Home:a@example.org", "Ben Hoffmann Home:b@example.org"), pc.shows())
        assertEquals(pc.shows(), phone.shows())

        // The same number changed on both: it is there both ways. The same name: the later one.
        pc.edit("Anna Berg") { it.copy(numbers = it.numbers.map { n -> if (n.number == "1") n.copy(number = "100") else n }) }
        phone.edit("Anna Berg") { it.copy(numbers = it.numbers.map { n -> if (n.number == "1") n.copy(number = "101") else n }) }
        pc.edit("Ben Hoffmann") { it.copy(name = "Benjamin Hoffmann") }
        phone.edit("Ben Hoffmann") { it.copy(name = "Benno Hoffmann") }
        pc.syncNow(); phone.syncNow(); pc.syncNow()
        assertEquals(pc.shows(), phone.shows())
        assertTrue(pc.shows()[0].let { "100" in it && "101" in it }, "${pc.shows()}")
        assertTrue(pc.shows()[1].startsWith("Benno"), "${pc.shows()}")

        // Deleted on one while the other changes it: it stays deleted, as the contract has it.
        runBlocking { pc.source.delete(pc.source.contacts().first { it.name.startsWith("Benno") }.id) }
        phone.edit("Benno Hoffmann") { it.copy(starred = true) }
        pc.syncNow(); phone.syncNow(); pc.syncNow()
        assertEquals(1, pc.shows().size)
        assertEquals(pc.shows(), phone.shows())
    }

    @Test
    fun theContactsAppOfAComputer() {
        val pc = Device("pc")
        val model = PhoneModel(
            object : PlatformAsker {
                @Suppress("UNCHECKED_CAST")
                override suspend fun <A> ask(request: PlatformRequest<A>): A = PermissionAnswer((request as PermissionRequest).permissions.associateWith { PermissionState.Granted }) as A
                override suspend fun openSettings() {}
            },
            pc.source, contactsOnly = true,
        )
        val window = HeadlessWindow(420, 760, clock = clock) { PhoneView(model, phoneThemes(ThemeMode.Light), pc.sync.account()) }
        fun tap(id: String) { window.click(id); window.advance(400) }
        fun type(id: String, text: String) { tap(id); window.window.textInput(text); window.advance(100) }
        val pictures = File("build/contacts").apply { mkdirs() }
        try {
            window.advance(0)
            model.resume()
            window.advance(0)
            assertTrue(window.shows("No contacts yet."))
            assertTrue(window.find { it.key == "tab-keypad" }.isEmpty())
            tap("contact-new")
            type("editor-name", "Anna Berg")
            tap("editor-add-email")
            val email = model.editor!!.emails.single()
            type("editor-email-${email.key}", "anna@example.org")
            window.screenshot(File(pictures, "editor.png"))
            // Without a number, which a phone's list would want.
            tap("editor-save")
            assertTrue(window.shows("anna@example.org"))
            tap("email-anna@example.org")
            assertEquals("anna@example.org", window.window.clipboardText)
            window.screenshot(File(pictures, "page.png"))
            tap("contact-back")
            pc.save(person("Ben Hoffmann", "Home" to "089 7654321").copy(starred = true))
            window.advance(0)
            window.screenshot(File(pictures, "list.png"))
            assertTrue(window.shows("Ben Hoffmann"))
            assertTrue(window.find { (it.key as? String).orEmpty().startsWith("call-") }.isEmpty())

            tap("contacts-sync")
            type("account-server", "localhost:8080")
            type("account-name", "anna")
            type("account-password", "secret-password")
            tap("sign-in")
            pc.syncNow()
            tap("account-back")
            assertTrue(window.shows("Contacts"))
            assertEquals(2, server.items(account, "contacts").size)
            window.clickText("Anna Berg"); window.advance(400)
            tap("contact-edit"); tap("editor-delete")
            assertTrue(window.shows("on all your"))
            tap("confirm-action")
            pc.syncNow()
            assertEquals(1, server.items(account, "contacts").size)
        } finally {
            window.dispose()
            model.release()
            pc.sync.release()
        }
    }

    // R9 of docs/UPDATES-ROADMAP.md: a server from before it kept contacts.
    @Test
    fun aServerWithoutContactsIsNamedAboveTheListAndGetsThemOnceItIsUpdated() {
        val pc = Device("pc")
        server.unknown += listOf("address_books", "contacts")
        pc.save(person("Anna Berg", "Mobile" to "0660 1"))
        val asker = object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = request.fallback
            override suspend fun openSettings() {}
        }
        val model = PhoneModel(asker, pc.source, contactsOnly = true)
        val window = HeadlessWindow(420, 760, clock = clock) { PhoneView(model, phoneThemes(ThemeMode.Light), pc.sync.account()) }
        try {
            model.resume()
            window.advance(0)
            pc.signIn()
            repeat(2) { runBlocking { pc.sync.sync.syncNow() } }
            window.advance(0)
            assertTrue(window.shows("Your server needs an update"))
            assertTrue(window.shows("Anna Berg"))
            server.unknown.clear()
            pc.syncNow()
            window.advance(0)
            assertFalse(window.shows("Your server needs an update"))
            val phone = Device("phone")
            phone.signIn(); phone.syncNow()
            assertEquals(pc.shows(), phone.shows())
        } finally {
            window.dispose()
        }
    }
}
