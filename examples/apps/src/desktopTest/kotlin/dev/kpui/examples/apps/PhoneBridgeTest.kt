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
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.stored.Person
import dev.kpui.examples.apps.contacts.stored.PersonName
import dev.kpui.examples.apps.contacts.stored.PhoneBook
import dev.kpui.examples.apps.contacts.stored.PhoneBridge
import dev.kpui.examples.apps.contacts.stored.PhoneContacts
import dev.kpui.examples.apps.contacts.PhoneNumber
import dev.kpui.examples.apps.contacts.stored.PictureChange
import dev.kpui.examples.apps.contacts.stored.PostalAddress
import dev.kpui.examples.apps.contacts.stored.StoredContacts
import dev.kpui.examples.apps.contacts.stored.VCard
import dev.kpui.examples.apps.phone.PhoneModel
import dev.kpui.examples.apps.phone.PhoneTab
import dev.kpui.examples.apps.phone.PhoneView
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** The synced contacts in a phone's own store ([PhoneBridge]), which here is one made up in memory. */
class PhoneBridgeTest {
    private var now = 1_796_000_000_000L
    // The sync's own rounds wait for this clock: they would run beside the test's on another thread.
    private val clock = VirtualClock().also { Kpui.uiDispatcher = it }
    private val server = FakeServer { now }
    private val account = server.addUser("anna", "secret-password")
    private val folder = createTempDirectory("kpui-phone").toFile()

    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    /** What Android's store does of what [PhoneBridge] relies on: versions, marks for changes, deleted entries that stay. */
    private class Book : PhoneBook {
        class Row(val key: String?, val stamp: String?, val version: Long, val changed: Boolean, val deleted: Boolean, val person: Person, val picture: ByteArray?, val newPicture: Boolean = false)

        val rows = LinkedHashMap<Long, Row>()
        val theirs = LinkedHashMap<Long, Person>()
        val joined = LinkedHashMap<String, Long>()
        var writes = 0
        private var next = 1L
        override var on = false

        override suspend fun turn(on: Boolean): Boolean {
            this.on = on
            rows.clear()
            return true
        }

        override suspend fun entries() = rows.map { (id, it) -> PhoneBook.Entry(id, it.key, it.stamp, it.version, it.changed, it.deleted) }
        override suspend fun read(id: Long) = rows[id]?.let { PhoneBook.Reading(it.person, if (it.newPicture) PictureChange(it.picture) else null) }

        override suspend fun write(id: Long?, key: String, stamp: String, person: Person, picture: ByteArray?) {
            writes++
            val row = id ?: next++
            rows[row] = Row(key, stamp, (rows[row]?.version ?: 0) + 1, false, false, person, picture)
        }

        override suspend fun taken(entry: PhoneBook.Entry, key: String, stamp: String) {
            val row = rows[entry.id] ?: return
            rows[entry.id] = Row(key, stamp, row.version, row.version != entry.version, row.deleted, row.person, row.picture)
        }

        override suspend fun remove(id: Long) {
            rows -= id
        }

        override suspend fun others() = theirs.keys.filter { it !in joined.values }
        override suspend fun readOther(id: Long) = theirs[id]?.let { PhoneBook.Reading(it, null) }
        override suspend fun join(key: String, id: Long) {
            joined[key] = id
        }

        // What the user does in any contacts app of the phone.
        fun edit(name: String, change: (Person) -> Person) {
            val (id, row) = rows.entries.first { it.value.person.name?.whole == name }
            rows[id] = Row(row.key, row.stamp, row.version + 1, true, false, change(row.person), row.picture)
        }

        fun add(person: Person) {
            rows[next++] = Row(null, null, 1, true, false, person, null)
        }

        fun delete(name: String) {
            val (id, row) = rows.entries.first { it.value.person.name?.whole == name }
            rows[id] = Row(row.key, row.stamp, row.version + 1, true, true, row.person, row.picture)
        }

        fun shows() = rows.values.filter { !it.deleted }.map { row -> (row.person.name?.whole ?: "-") + row.person.numbers.joinToString("") { " ${it.label}:${it.number}" } }.sorted()
    }

    private inner class Device(val name: String, val book: Book = Book()) {
        val files = File(folder, name)
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo(name, "android"), MemoryVault()) { server.transport(name) }
        val source = StoredContacts(JavaFolder(files), { now }, Dispatchers.Unconfined)
        val sync = ContactsSync(source, backend, MemorySyncStore(), { now }, listen = false)
        val bridge = PhoneBridge(source, book, files) { now }

        fun signIn() = runBlocking { assertTrue(backend.signIn("localhost:8080", "anna", "secret-password"), backend.signInError) }

        fun syncNow() = runBlocking {
            now += 1000
            bridge.exchange()
            sync.sync.syncNow()
            assertTrue(sync.sync.status is SyncStatus.Synced, "$name: ${sync.sync.status}")
            bridge.exchange()
        }

        fun save(draft: ContactDraft) = runBlocking { now += 1000; assertNotNull(source.save(draft)) }

        fun shows() = runBlocking { source.contacts().map { c -> c.name + c.numbers.joinToString("") { " ${it.label}:${it.number}" } }.sorted() }
    }

    private fun person(name: String, vararg numbers: String) = Person(PersonName(name), numbers = numbers.map { PhoneNumber(it, "Mobile") })
    private fun draft(name: String, number: String) = ContactDraft(null, name, listOf(DraftNumber(number, "Mobile")))

    @Test
    fun theServersContactsAreThePhonesToo() {
        val pc = Device("pc")
        val phone = Device("phone")
        pc.save(draft("Anna Berg", "1")); pc.save(draft("Ben Hoffmann", "2"))
        pc.signIn(); pc.syncNow()
        phone.signIn(); phone.syncNow()
        // Only where the user wants it.
        assertEquals(emptyList(), phone.book.shows())
        assertTrue(runBlocking { phone.bridge.turnOn() })
        assertEquals(pc.shows(), phone.book.shows())
        val writes = phone.book.writes
        phone.syncNow()
        assertEquals(writes, phone.book.writes)

        // Changed, made and deleted on the phone, in whatever app.
        phone.book.edit("Anna Berg") { it.copy(numbers = it.numbers + PhoneNumber("11", "Work"), note = "Allergic to nuts") }
        phone.book.add(person("Clara", "3"))
        phone.book.delete("Ben Hoffmann")
        phone.syncNow(); pc.syncNow()
        assertEquals(listOf("Anna Berg Mobile:1 Work:11", "Clara Mobile:3"), pc.shows())
        assertEquals(pc.shows(), phone.book.shows())
        assertEquals(2, phone.book.rows.size)
        assertTrue(File(folder, "pc").walk().any { it.isFile && "Allergic to nuts" in it.readText() })

        // And the other way.
        runBlocking { pc.source.delete(pc.source.contacts().first { it.name == "Clara" }.id) }
        pc.save(draft("Dora", "4"))
        pc.syncNow(); phone.syncNow()
        assertEquals(listOf("Anna Berg Mobile:1 Work:11", "Dora Mobile:4"), phone.book.shows())
    }

    @Test
    fun aChangeOnThePhoneAndOneOnTheServerBothStay() {
        val pc = Device("pc")
        val phone = Device("phone")
        pc.save(draft("Anna Berg", "1"))
        pc.signIn(); pc.syncNow(); phone.signIn(); phone.syncNow()
        runBlocking { phone.bridge.turnOn() }

        pc.save(runBlocking { pc.source.draft(pc.source.contacts().single().id)!! }.let { it.copy(numbers = it.numbers + DraftNumber("2", "Home")) })
        pc.syncNow()
        phone.book.edit("Anna Berg") { it.copy(nickname = "Anni") }
        phone.syncNow()
        val row = phone.book.rows.values.single()
        assertEquals("Anni", row.person.nickname)
        assertEquals(listOf("1", "2"), row.person.numbers.map { it.number })
    }

    @Test
    fun theAppsDataGoneIsNotEverybodyDeleted() {
        val pc = Device("pc")
        pc.save(draft("Anna Berg", "1"))
        pc.signIn(); pc.syncNow()
        val phone = Device("phone")
        phone.signIn(); phone.syncNow()
        runBlocking { phone.bridge.turnOn() }
        phone.book.edit("Anna Berg") { it.copy(numbers = it.numbers + PhoneNumber("9", "Home")) }

        // The same phone's store, and an app that knows nothing any more.
        val again = Device("again", phone.book)
        runBlocking { again.bridge.exchange() }
        assertEquals(listOf("Anna Berg Mobile:1 Home:9"), again.book.shows())
        assertEquals(again.book.shows(), again.shows())
        again.signIn(); again.syncNow(); pc.syncNow()
        assertEquals(1, pc.shows().size)
        assertEquals(1, again.book.shows().size)

        // The account taken away in the system's settings leaves the contacts of the server alone.
        runBlocking { again.book.turn(false) }
        again.syncNow(); pc.syncNow()
        assertEquals(1, pc.shows().size)
    }

    @Test
    fun thePhonesOwnContactsAreCopiedOnce() {
        val phone = Device("phone")
        phone.book.theirs[7] = person("Oma", "0650 1")
        phone.book.theirs[8] = Person(numbers = listOf(PhoneNumber("0650 2", "Mobile")))
        phone.signIn()
        runBlocking { phone.bridge.turnOn() }
        assertEquals(2, runBlocking { phone.bridge.others() })
        assertEquals(2, runBlocking { phone.bridge.copyOthers() })
        assertEquals(setOf(7L, 8L), phone.book.joined.values.toSet())
        assertEquals(listOf("- Mobile:0650 2", "Oma Mobile:0650 1"), phone.book.shows())
        assertEquals(0, runBlocking { phone.bridge.copyOthers() })
        phone.syncNow()
        val pc = Device("pc")
        pc.signIn(); pc.syncNow()
        assertEquals(listOf("0650 2 Mobile:0650 2", "Oma Mobile:0650 1"), pc.shows())
    }

    @Test
    fun everythingAPhoneKnowsFitsIntoACard() {
        val all = Person(
            PersonName("Dr. Anna Maria Berg jun.", "Dr.", "Anna", "Maria", "Berg", "jun."), true,
            listOf(PhoneNumber("1", "Work fax"), PhoneNumber("2", "Oma, Opa; \"x\""), PhoneNumber("3", "Other"), PhoneNumber("4", "Assistant")),
            listOf(PhoneNumber("a@example.org", "Home"), PhoneNumber("b@example.org", "Other"), PhoneNumber("c@example.org", "Verein")),
            listOf(PostalAddress("Hauptstraße 1\nTür 2", "Wien", "W", "1010", "Österreich", "12", "Innere Stadt", "Work"), PostalAddress(city = "Graz", label = "Oma")),
            listOf(PhoneNumber("https://example.org/a;b,c", "Homepage"), PhoneNumber("example.org", "Other")),
            "1990-05-01", "Müller, Söhne & Co", "Ein;kauf", "Chefin", "Anni", "Zeile 1\nZeile 2; Ende",
        )
        val text = VCard.create(all, PictureChange(byteArrayOf(1, 2, 3)), "x", now)
        val card = VCard(text)
        assertEquals(all, card.person)
        assertEquals(listOf<Byte>(1, 2, 3), card.photo!!.toList())
        // Nothing changed: not a letter is written, not even the time.
        assertEquals(text, card.with(all, null, now + 1000))
        assertEquals(Person(), VCard(card.with(Person(), PictureChange(null), now)).person)
        for (day in listOf("1990-05-01", "--02-29", "")) assertEquals(day, VCard(card.with(all.copy(birthday = day), null, now)).person.birthday)
        for ((written, day) in listOf("19900501" to "1990-05-01", "1990-05-01T00:00:00Z" to "1990-05-01", "--0501" to "--05-01", "tomorrow" to ""))
            assertEquals(day, VCard("BEGIN:VCARD\nBDAY:$written\nEND:VCARD").person.birthday)

        // What the phone has no place for stays, and so do the lines nobody touched.
        val rich = "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:y\r\nFN:Ben\r\nTEL;TYPE=CELL;TYPE=PREF;X-A=1:5\r\nX-ANNIVERSARY:2001-01-01\r\nORG:Firma;Abteilung;Team\r\nKEY:abc\r\nEND:VCARD\r\n"
        val ben = VCard(rich)
        val edited = ben.with(ben.person.copy(title = "Koch", numbers = ben.person.numbers + PhoneNumber("6", "Home")), null, now)
        for (kept in listOf("TEL;TYPE=CELL;TYPE=PREF;X-A=1:5", "X-ANNIVERSARY:2001-01-01", "ORG:Firma;Abteilung;Team", "KEY:abc", "TITLE:Koch", "TEL;TYPE=HOME:6")) assertTrue(kept in edited, edited)
        assertNull(ben.person.copy(name = null).name)
    }

    @Test
    fun theAccountScreenPutsThemOnThePhone() {
        val pc = Device("pc")
        pc.save(draft("Anna Berg", "1"))
        pc.signIn(); pc.syncNow()
        val phone = Device("phone")
        phone.book.theirs[7] = person("Oma", "0650 1")
        phone.signIn(); phone.syncNow()
        var allowed = false
        val asker = object : PlatformAsker {
            @Suppress("UNCHECKED_CAST")
            override suspend fun <A> ask(request: PlatformRequest<A>): A =
                if (allowed) request.fallback else PermissionAnswer((request as PermissionRequest).permissions.associateWith { PermissionState.Denied }) as A
            override suspend fun openSettings() {}
        }
        val model = PhoneModel(asker, phone.source, contactsOnly = true).apply { tab = PhoneTab.Contacts }
        val window = HeadlessWindow(390, 800, clock = clock) { PhoneView(model, account = phone.sync.account(PhoneContacts(phone.bridge, asker))) }
        fun shows(text: String) {
            val end = System.currentTimeMillis() + 5_000
            while (!window.shows(text) && System.currentTimeMillis() < end) { Thread.sleep(5); window.advance(20) }
            assertTrue(window.shows(text), "no \"$text\"")
        }
        model.resume()
        window.click("contacts-sync")
        window.click("on-phone-switch")
        shows("Allow kpui to change")
        assertEquals(emptyList(), phone.book.shows())
        allowed = true
        window.click("on-phone-switch")
        shows("1 contact of this phone")
        assertEquals(listOf("Anna Berg Mobile:1"), phone.book.shows())
        window.screenshot(File("build/contacts/onphone.png"))
        window.click("copy-others")
        shows("1 contact copied.")
        assertEquals(listOf("Anna Berg Mobile:1", "Oma Mobile:0650 1"), phone.book.shows())
        window.click("on-phone-row")
        shows("Puts these contacts")
        assertEquals(emptyList(), phone.book.shows())
        assertEquals(2, phone.shows().size)
        window.dispose()
    }
}
