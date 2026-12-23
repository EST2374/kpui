package dev.kpui.backend

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A collection of plain maps, keyed by name: what an app's collection does, without an app. */
class MapCollection(override val name: String = "tasks") : SyncedCollection {
    val items = LinkedHashMap<String, Map<String, Any?>>()
    var changes = 0

    override suspend fun snapshot(base: (key: String) -> Map<String, Any?>?) = LinkedHashMap(items)

    override fun put(key: String?, id: String, payload: Map<String, Any?>, updatedAt: Long, unsynced: Set<String>): String {
        val fields = payload.filterKeys { it != FieldClocks.FIELD_CLOCK }
        val name = key ?: unsynced.firstOrNull { items[it] == fields } ?: (fields["title"] as? String ?: id)
        items[name] = fields
        return name
    }

    override fun delete(key: String) {
        items.remove(key)
    }

    override fun changed() {
        changes++
    }
}

/** A device: its backend link, its sync and its collection. */
class TestDevice(val name: String, server: FakeServer, val vault: MemoryVault = MemoryVault()) {
    val collection = MapCollection()
    val settings = SettingsStore.inMemory()
    val backend = Backend(settings, DeviceInfo(name, "linux"), vault) { server.transport(name) }
    val sync = Sync(backend, listOf(collection), MemorySyncStore(), listen = false)

    fun syncNow() = runBlocking { sync.syncNow() }
}

class SyncTest {
    private val clock = VirtualClock()
    private val server = FakeServer()
    private val windows = ArrayList<HeadlessWindow>()

    init {
        // A device's sync starts its rounds with `launch` once it signs in. Without a window that
        // installs this clock they ran on the real UI thread (Dispatchers.Main), at the same time
        // as the rounds a test runs itself, depending on which test came first; on CI the queue
        // test now and then found the wrong number of items on the server. The tests drive every
        // round, so nothing moves this clock but a window's advance.
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun close() {
        windows.forEach { it.dispose() }
    }

    private fun device(name: String): TestDevice = TestDevice(name, server)

    private fun signIn(device: TestDevice) = runBlocking {
        assertTrue(device.backend.signIn("localhost:8080", "anna", "secret-password"), device.backend.signInError)
    }

    private fun window(device: TestDevice): HeadlessWindow =
        HeadlessWindow(390, 800, clock = clock) { AccountView(device.backend, device.sync, now = { 0L }) }.also { windows += it }

    @Test
    fun aChangeMadeOfflineArrivesOnceTheDeviceIsBack() {
        val account = server.addUser("anna", "secret-password")
        val phone = device("Phone")
        val laptop = device("Laptop")
        signIn(phone); signIn(laptop)
        server.offline += "Phone"
        phone.collection.items["Milk"] = mapOf("title" to "Milk", "done" to false)
        phone.syncNow()
        assertTrue(phone.sync.status is SyncStatus.Offline)
        assertTrue(server.items(account, "tasks").isEmpty())
        server.offline -= "Phone"
        phone.syncNow()
        laptop.syncNow()
        assertEquals(mapOf("title" to "Milk", "done" to false), laptop.collection.items["Milk"])
        assertTrue(laptop.sync.status is SyncStatus.Synced)
    }

    @Test
    fun fieldsChangedOnTwoDevicesOfflineBothSurvive() {
        server.addUser("anna", "secret-password")
        val phone = device("Phone")
        val laptop = device("Laptop")
        signIn(phone); signIn(laptop)
        phone.collection.items["Milk"] = mapOf("title" to "Milk", "done" to false, "notes" to "")
        phone.syncNow(); laptop.syncNow()
        phone.collection.items["Milk"] = mapOf("title" to "Milk", "done" to true, "notes" to "")
        laptop.collection.items["Milk"] = mapOf("title" to "Milk", "done" to false, "notes" to "oat")
        phone.syncNow(); laptop.syncNow(); phone.syncNow()
        val expected = mapOf("title" to "Milk", "done" to true, "notes" to "oat")
        assertEquals(expected, phone.collection.items["Milk"])
        assertEquals(expected, laptop.collection.items["Milk"])
    }

    @Test
    fun aDeletionWinsOverAnEditMadeOffline() {
        val account = server.addUser("anna", "secret-password")
        val phone = device("Phone")
        val laptop = device("Laptop")
        signIn(phone); signIn(laptop)
        phone.collection.items["Milk"] = mapOf("title" to "Milk")
        phone.syncNow(); laptop.syncNow()
        laptop.collection.items.remove("Milk")
        laptop.syncNow()
        phone.collection.items["Milk"] = mapOf("title" to "Milk", "done" to true)
        phone.syncNow()
        assertNull(phone.collection.items["Milk"])
        assertTrue(server.items(account, "tasks").isEmpty())
    }

    @Test
    fun anAnswerLostOnTheWayIsSentAgainAndAppliesOnce() {
        val account = server.addUser("anna", "secret-password")
        val phone = device("Phone")
        signIn(phone)
        phone.collection.items["Milk"] = mapOf("title" to "Milk")
        phone.syncNow()
        phone.collection.items["Milk"] = mapOf("title" to "Milk", "done" to true)
        // The push reaches the server, but its answer does not reach the phone.
        server.loseAnswers += "Phone"
        phone.syncNow()
        server.loseAnswers -= "Phone"
        phone.syncNow()
        assertEquals(1, server.items(account, "tasks").size)
        assertEquals(true, server.items(account, "tasks").values.single()["done"])
        assertEquals(mapOf("title" to "Milk", "done" to true), phone.collection.items["Milk"])
    }

    @Test
    fun anExpiredAccessTokenIsRenewedWithoutTheUser() {
        val account = server.addUser("anna", "secret-password")
        val phone = device("Phone")
        signIn(phone)
        val before = phone.vault.saved.values.toSet()
        server.expireAccessTokens()
        phone.collection.items["Milk"] = mapOf("title" to "Milk")
        phone.syncNow()
        assertTrue(phone.backend.signedIn)
        assertEquals(1, server.items(account, "tasks").size)
        assertTrue(phone.vault.saved.values.none { it in before }, "both tokens were replaced")
    }

    @Test
    fun twoAppsOfOneDeviceShareTheirTokens() = runBlocking {
        server.addUser("anna", "secret-password")
        val vault = MemoryVault()
        val settings = SettingsStore.inMemory()
        val notes = Backend(settings, DeviceInfo("Phone", "android"), vault) { server.transport("Phone") }
        assertTrue(notes.signIn("localhost:8080", "anna", "secret-password"))
        val calendar = Backend(settings, DeviceInfo("Phone", "android"), vault) { server.transport("Phone") }
        assertTrue(calendar.signedIn)
        calendar.authorized { api, token -> api.devices(token) }
        // One renews; the other takes the tokens it left, and renews itself when those expired too.
        server.expireAccessTokens()
        notes.authorized { api, token -> api.devices(token) }
        val renewed = vault.saved
        calendar.authorized { api, token -> api.devices(token) }
        assertEquals(renewed, vault.saved)
        server.expireAccessTokens()
        notes.authorized { api, token -> api.devices(token) }
        server.expireAccessTokens()
        assertEquals(1, calendar.authorized { api, token -> api.devices(token) }.size)
        assertTrue(calendar.signedIn && notes.signedIn)
    }

    @Test
    fun twoProgramsRenewTheirTokensOneAfterTheOther() = runBlocking {
        server.addUser("anna", "secret-password")
        val vault = MemoryVault()
        val settings = SettingsStore.inMemory()
        val turns = File.createTempFile("kpui-backend", ".lock").apply { deleteOnExit() }
        // The answer of a server far away: long enough for the other program to ask too.
        fun program() = Backend(settings, DeviceInfo("Computer", "linux"), vault) {
            val near = server.transport("Computer")
            object : HttpTransport by near {
                override suspend fun send(request: HttpRequest): HttpResponse = near.send(request).also { delay(100) }
            }
        }.also { it.turns = turns }
        val notes = program()
        assertTrue(notes.signIn("localhost:8080", "anna", "secret-password"))
        val calendar = program()
        calendar.authorized { api, token -> api.devices(token) }
        repeat(3) {
            server.expireAccessTokens()
            listOf(notes, calendar).map { program -> async { program.authorized { api, token -> api.devices(token) } } }.awaitAll()
            assertTrue(calendar.signedIn && notes.signedIn)
        }
    }

    @Test
    fun aFirstSyncMatchesWhatTheDeviceAlreadyHas() {
        val account = server.addUser("anna", "secret-password")
        val phone = device("Phone")
        signIn(phone)
        phone.collection.items["Milk"] = mapOf("title" to "Milk")
        phone.syncNow()
        // The laptop had the same item before it ever synced: one item, not two.
        val laptop = device("Laptop")
        laptop.collection.items["Milk"] = mapOf("title" to "Milk")
        signIn(laptop)
        laptop.syncNow()
        assertEquals(1, server.items(account, "tasks").size)
        assertEquals(1, laptop.collection.items.size)
    }

    @Test
    fun signingInShowsTheDevicesAndRevokingOneSignsItOut() {
        val account = server.addUser("anna", "secret-password")
        val phone = device("Phone")
        val laptop = device("Laptop")
        signIn(phone)
        val shown = window(laptop)
        shown.advance(0)
        assertTrue(shown.shows("Sign in"))
        shown.click("account-server"); shown.window.textInput("localhost:8080")
        shown.click("account-name"); shown.window.textInput("anna")
        shown.click("account-password"); shown.window.textInput("secret-password")
        shown.advance(0)
        shown.click("sign-in")
        shown.advance(100)
        assertTrue(laptop.backend.signedIn)
        assertTrue(shown.shows("Laptop (this device)"), "the device list shows")
        assertTrue(shown.shows("Phone"))
        // The phone is lost: the laptop signs it out.
        val phoneId = laptop.backend.devices.first { it.name == "Phone" }.id
        shown.click("revoke-$phoneId")
        shown.advance(0)
        shown.click("revoke-confirm")
        shown.advance(100)
        assertEquals(listOf("Laptop"), server.devices(account))
        assertFalse(shown.shows("Phone"))
        // The phone learns of it at its next call, and keeps its data.
        phone.collection.items["Milk"] = mapOf("title" to "Milk")
        phone.syncNow()
        assertFalse(phone.backend.signedIn)
        assertNotNull(phone.backend.signedOutBecause)
        assertEquals(SyncStatus.Off, phone.sync.status)
        assertTrue("Milk" in phone.collection.items)
        assertTrue(phone.vault.saved.isEmpty(), "the tokens are gone")
    }

    @Test
    fun aWrongPasswordSaysSo() {
        server.addUser("anna", "secret-password")
        val phone = device("Phone")
        runBlocking { assertFalse(phone.backend.signIn("localhost:8080", "anna", "nope")) }
        assertEquals("The name or the password is wrong.", phone.backend.signInError)
        assertFalse(phone.backend.signedIn)
    }

    @Test
    fun theQueueSurvivesARestart() {
        val account = server.addUser("anna", "secret-password")
        val phone = device("Phone")
        signIn(phone)
        val store = MemorySyncStore()
        val first = Sync(phone.backend, listOf(phone.collection), store, listen = false)
        server.offline += "Phone"
        phone.collection.items["Milk"] = mapOf("title" to "Milk")
        runBlocking { first.syncNow() }
        val queued = Json.parseObject(store.text!!).list("pending")
        assertEquals(1, queued.size)
        first.release()
        server.offline -= "Phone"
        val again = Sync(phone.backend, listOf(phone.collection), store, listen = false)
        runBlocking { again.syncNow() }
        assertEquals(1, server.items(account, "tasks").size)
        assertTrue(Json.parseObject(store.text!!).list("pending").isEmpty())
    }
}
