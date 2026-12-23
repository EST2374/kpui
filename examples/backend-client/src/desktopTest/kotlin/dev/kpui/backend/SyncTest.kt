package dev.kpui.backend

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlinx.coroutines.runBlocking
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

    @Test
    fun aPasswordForAnotherProgramIsMadeShownOnceAndDeleted() {
        val account = server.addUser("anna", "secret-password")
        val laptop = device("Laptop")
        signIn(laptop)
        val shown = HeadlessWindow(390, 1200, clock = clock) { AccountView(laptop.backend, laptop.sync, now = { 0L }) }.also { windows += it }
        shown.advance(100)
        assertTrue(shown.shows("Passwords for other programs"))
        shown.click("app-password-new")
        shown.advance(0)
        shown.window.textInput("Evolution")
        shown.click("app-password-contacts")
        shown.click("app-password-account"); shown.window.textInput("wrong")
        shown.click("app-password-create")
        shown.advance(100)
        assertTrue(shown.shows("The password of your account is wrong."))
        assertTrue(laptop.backend.signedIn, "a wrong password here signs nobody out")
        assertTrue(server.appPasswords(account).isEmpty())

        shown.click("app-password-account"); shown.window.textInput("x")
        shown.click("app-password-cancel")
        shown.click("app-password-new")
        shown.advance(0)
        shown.window.textInput("Evolution")
        shown.click("app-password-contacts")
        shown.click("app-password-account"); shown.window.textInput("secret-password")
        shown.click("app-password-create")
        shown.advance(100)
        val made = server.appPasswords(account).single()
        assertEquals("Evolution" to listOf("calendar:read", "calendar:write"), made.name to made.scopes)
        assertTrue(shown.shows("Enter this in Evolution"))
        shown.click("app-password-copy-secret")
        assertEquals("kpui_pat_" + made.id, shown.window.clipboardText)
        assertTrue(shown.find { "no https" in it.text.orEmpty() }.isNotEmpty())
        shown.click("app-password-done")
        shown.advance(0)
        assertFalse(shown.shows("Enter this in Evolution"))
        assertTrue(shown.shows("Evolution"))

        shown.click("app-password-delete-${made.id}")
        shown.advance(0)
        shown.click("app-password-delete-confirm")
        shown.advance(100)
        assertTrue(server.appPasswords(account).isEmpty())
        assertFalse(shown.shows("Evolution"))
    }

    @Test
    fun aNewPasswordGoesFromTheScreenWithTheAccount() {
        server.addUser("anna", "secret-password")
        val laptop = device("Laptop")
        signIn(laptop)
        val shown = HeadlessWindow(390, 1200, clock = clock) { AccountView(laptop.backend, laptop.sync, now = { 0L }) }.also { windows += it }
        shown.advance(100)
        shown.click("app-password-new")
        shown.advance(0)
        shown.window.textInput("DAVx5")
        shown.click("app-password-account"); shown.window.textInput("secret-password")
        shown.click("app-password-create")
        shown.advance(100)
        assertTrue(shown.shows("Enter this in DAVx5"))
        shown.click("sign-out")
        shown.advance(100)
        assertTrue(shown.shows("Sign in"))
        signIn(laptop)
        shown.advance(100)
        assertTrue(shown.shows("DAVx5"), "it is listed again")
        assertFalse(shown.shows("Enter this in DAVx5"))
    }

    @Test
    fun aServerWithoutPasswordsForProgramsShowsNone() {
        server.hasAppPasswords = false
        server.addUser("anna", "secret-password")
        val laptop = device("Laptop")
        signIn(laptop)
        val shown = window(laptop)
        shown.advance(100)
        assertTrue(shown.shows("Laptop (this device)"))
        assertNull(laptop.backend.appPasswords)
        assertFalse(shown.shows("Passwords for other programs"))
    }

    // A phone that guards the home network, as Android 17 does: out of reach until it is allowed.
    private inner class Guarded {
        var allowed = false
            set(value) { field = value; if (value) server.offline -= "Phone" else server.offline += "Phone" }
        private val guard = object : HomeNetwork {
            override val permission = "home"
            override val allowed get() = this@Guarded.allowed
        }
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo("Phone", "android"), MemoryVault(), guard) { server.transport("Phone") }
        val sync = Sync(backend, listOf(MapCollection()), MemorySyncStore(), listen = false)
        val shown = HeadlessWindow(390, 800, clock = clock) { AccountView(backend, sync, now = { 0L }) }.also { windows += it }
        var answer = PermissionState.Granted

        init {
            server.addUser("anna", "secret-password")
            allowed = false
            shown.answerRequests = { request ->
                if (answer == PermissionState.Granted) allowed = true
                PermissionAnswer((request as PermissionRequest).permissions.associateWith { answer })
            }
        }

        fun signInTo(address: String) {
            shown.advance(0)
            shown.click("account-server"); shown.window.textInput(address)
            shown.click("account-name"); shown.window.textInput("anna")
            shown.click("account-password"); shown.window.textInput("secret-password")
            shown.advance(0)
            shown.click("sign-in")
        }

        // The address is looked up on a thread of its own, which the clock does not move.
        fun until(what: String, done: () -> Boolean) {
            repeat(200) {
                shown.advance(20)
                if (done()) return
                Thread.sleep(10)
            }
            error("Never came: $what")
        }
    }

    @Test
    fun aServerAtHomeIsAskedForBeforeSigningIn() {
        val phone = Guarded()
        phone.signInTo("192.168.1.5:8080")
        phone.until("signed in") { phone.backend.signedIn }
        assertEquals(listOf("home"), (phone.shown.requests.single() as PermissionRequest).permissions)
        assertNull(phone.backend.barredBy)
    }

    @Test
    fun aRefusedHomeNetworkSaysSoAndCanBeAllowedLater() {
        val phone = Guarded()
        phone.answer = PermissionState.DeniedForGood
        phone.signInTo("192.168.1.5:8080")
        phone.until("the reason") { phone.shown.shows("Allow the devices near you") }
        assertFalse(phone.backend.signedIn)
        assertEquals("The server is in your own network, which this app may not reach.", phone.backend.signInError)
        assertTrue(phone.shown.shows("Try again"), "asking again would show nothing")
        phone.answer = PermissionState.Granted
        phone.shown.click("home-network-allow")
        phone.until("signed in") { phone.backend.signedIn }
        // Taken away again in the phone's settings: the sync says why it is offline.
        phone.allowed = false
        runBlocking { phone.sync.syncNow() }
        assertEquals("home", phone.backend.barredBy)
        phone.until("the note") { phone.shown.shows("Allow the devices near you") }
        phone.shown.click("home-network-allow")
        phone.until("synced") { phone.sync.status is SyncStatus.Synced }
        phone.until("no note") { !phone.shown.shows("Allow the devices near you") }
    }

    @Test
    fun aServerElsewhereIsNotAskedFor() {
        val phone = Guarded()
        phone.signInTo("127.0.0.1:8080")
        phone.until("the error") { phone.backend.signInError != null }
        assertTrue(phone.shown.requests.isEmpty())
        assertNull(phone.backend.barredBy)
        fun near(address: String) = HomeNetwork.isNear(java.net.InetAddress.getByName(address))
        for (home in listOf("10.0.2.2", "172.20.0.1", "192.168.178.20", "169.254.3.4", "100.64.0.9", "fd00::5", "fe80::1")) assertTrue(near(home), home)
        for (away in listOf("127.0.0.1", "::1", "8.8.8.8", "100.128.0.1", "172.32.0.1", "2001:db8::1")) assertFalse(near(away), away)
        // The editor asks for a computer's name and no web address (EditorActivity).
        for ((server, home) in listOf("tcp://192.168.1.5" to true, "tcp://127.0.0.1" to false, "tcp://[fd00::5]" to true, "tcp://pc.local" to true, "tcp://not a name" to false)) {
            assertEquals(home, runBlocking { HomeNetwork.has(server) }, server)
        }
        fun bytes(address: String) = java.net.InetAddress.getByName(address).address
        assertTrue(HomeNetwork.covers(bytes("2001:db8:1:2::7"), 64, bytes("2001:db8:1:2:ffff::1")))
        assertFalse(HomeNetwork.covers(bytes("2001:db8:1:2::7"), 64, bytes("2001:db8:1:3::7")))
    }
}
