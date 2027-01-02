package dev.kpui.backend

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.IOException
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

    // Types into the fields by their ids, over what they had.
    private fun HeadlessWindow.fill(vararg fields: Pair<String, String>) {
        advance(0)
        for ((id, text) in fields) {
            click(id); window.keyDown("a", Modifiers(control = true)); window.textInput(text)
        }
        advance(0)
    }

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
        assertEquals("The username or the password is wrong.", phone.backend.signInError)
        assertFalse(phone.backend.signedIn)
    }

    @Test
    fun capitalLettersInAUsernameDoNotMatter() {
        server.addUser("anna_92", "secret-password")
        val phone = device("Phone")
        runBlocking { assertTrue(phone.backend.signIn("localhost:8080", " Anna_92 ", "secret-password"), phone.backend.signInError) }
        assertEquals("anna_92", phone.backend.account?.username)
    }

    @Test
    fun anAccountWithAnAuthenticatorAppIsAskedForItsCode() {
        server.addUser("anna", "secret-password")
        server.askForCode("anna", "123456")
        val phone = device("Phone")
        val shown = window(phone)
        shown.fill("account-server" to "localhost:8080", "account-name" to "anna", "account-password" to "secret-password")
        assertFalse(shown.shows("Code from your authenticator app"))
        shown.click("sign-in")
        shown.advance(100)
        assertTrue(shown.shows("Code from your authenticator app"))
        assertNull(phone.backend.signInError, "asking is no failure")
        // The field has focus by itself, and Enter signs in.
        shown.window.textInput("000 000")
        shown.window.keyDown(Keys.Enter)
        shown.advance(100)
        assertEquals("This code is wrong, or was used already. Take the one that the app shows now.", phone.backend.signInError)
        assertFalse(shown.shows("000 000"), "the field is empty for the next one")
        shown.window.textInput("123 456")
        shown.window.keyDown(Keys.Enter)
        shown.advance(100)
        assertTrue(phone.backend.signedIn, phone.backend.signInError)
        assertFalse(phone.backend.needsCode)
    }

    @Test
    fun aCodeIsNotLostToABadConnectionAndGoesWithItsAccount() {
        server.addUser("anna", "secret-password")
        server.askForCode("anna", "123456")
        server.addUser("ben", "another-password")
        val phone = device("Phone")
        val shown = window(phone)
        shown.fill("account-server" to "localhost:8080", "account-name" to "anna", "account-password" to "secret-password")
        shown.click("sign-in")
        shown.advance(100)
        shown.window.textInput("123456")
        server.offline += "Phone"
        shown.window.keyDown(Keys.Enter)
        shown.advance(100)
        assertTrue("cannot be reached" in phone.backend.signInError.orEmpty())
        assertTrue(shown.shows("123456"), "the code was not used up")
        server.offline -= "Phone"
        // Another account is asked for its own.
        shown.click("account-name"); shown.window.keyDown("a", Modifiers(control = true)); shown.window.textInput("ben")
        shown.advance(0)
        assertFalse(shown.shows("Code from your authenticator app"))
        assertNull(phone.backend.signInError)
    }

    @Test
    fun anInviteMakesAnAccount() {
        server.addUser("anna", "secret-password")
        val phone = device("Phone")
        val shown = window(phone)
        shown.advance(0)
        shown.click("account-other-form")
        shown.fill(
            "account-server" to "localhost:8080", "account-invite" to " ${server.invite()} ", "account-display-name" to "Ben Hoffmann",
            "account-name" to "Anna", "account-password" to "too-short",
        )
        shown.click("sign-in")
        shown.advance(100)
        assertEquals("This password is too short. Add at least 1 more character.", phone.backend.signInError)
        assertFalse(shown.shows("too-short"))
        shown.click("account-show-password")
        shown.advance(0)
        assertTrue(shown.shows("too-short"))
        shown.fill("account-password" to "long-enough-now")
        shown.click("sign-in")
        shown.advance(100)
        assertEquals("Another account has this username. Choose a different one.", phone.backend.signInError)
        shown.fill("account-name" to "Ben.H")
        shown.click("sign-in")
        shown.advance(100)
        assertTrue(phone.backend.signedIn, phone.backend.signInError)
        assertEquals("ben.h", phone.backend.account?.username)
        assertTrue(shown.shows("Ben Hoffmann"))
        // Signed out, the form asks to sign in to the account there is now.
        runBlocking { phone.backend.signOut() }
        shown.advance(100)
        assertFalse(shown.shows("Your name"))
        assertFalse(shown.shows("long-enough-now"))
    }

    @Test
    fun anAdminsInviteIsPastedWhole() {
        server.addUser("anna", "secret-password")
        val phone = device("Phone")
        runBlocking { assertTrue(phone.backend.signIn("https://kpui.example.org", "anna", "secret-password"), phone.backend.signInError) }
        // Tall enough for the invite, below everything else about the account.
        val shown = HeadlessWindow(390, 1200, clock = clock) { AccountView(phone.backend, phone.sync, now = { 0L }) }.also { windows += it }
        shown.advance(0)
        shown.click("invite-someone")
        shown.advance(100)
        shown.click("invite-copy")
        shown.advance(0)
        assertTrue(shown.shows("Copied"))
        val message = shown.clipboardText.orEmpty()
        assertTrue("Server: https://kpui.example.org\nInvite: invite-" in message, message)

        val laptop = device("Laptop")
        val other = window(laptop)
        other.advance(0)
        other.click("account-other-form")
        other.fill("account-invite" to message)
        other.fill("account-display-name" to "Ben", "account-name" to "ben", "account-password" to "long-enough-now")
        other.click("sign-in")
        other.advance(100)
        assertTrue(laptop.backend.signedIn, laptop.backend.signInError)
        assertEquals("https://kpui.example.org", laptop.backend.server)
        // Who came by an invite is no admin, and makes none.
        assertFalse(other.shows("Invite someone"))
    }

    @Test
    fun anInviteToAServerOnThisDeviceNamesNoAddress() {
        assertEquals("An invite to my kpui server, until 2026-12-30.\nInvite: abc", Invite("abc", "2026-12-30T10:00:00Z").message("http://localhost:8080"))
        assertEquals("abc", Invite.read("abc").token)
        for (between in listOf("\n", " ", "")) {
            val pasted = Invite.read("An invite to my kpui server, until 2026-12-30.${between}Server: https://a.example:8443${between}Invite: abc")
            assertEquals(listOf("https://a.example:8443", "abc"), listOf(pasted.server, pasted.token))
        }
    }

    @Test
    fun anInviteWorksOnce() {
        val invite = server.invite()
        fun register(device: TestDevice, name: String) =
            runBlocking { device.backend.register("localhost:8080", invite, name, name, "long-enough-now") }
        assertTrue(register(device("Phone"), "anna"))
        val other = device("Laptop")
        assertFalse(register(other, "ben"))
        assertTrue("invite was used already" in other.backend.signInError.orEmpty(), other.backend.signInError)
    }

    @Test
    fun whatANewAccountCannotHaveIsSaidBeforeAnythingIsSent() {
        fun problem(username: String = "anna", name: String = "Anna", password: String = "long-enough-now", invite: String = "abc") =
            Backend.problemOf(invite, username, name, password)
        assertNull(problem())
        assertNull(problem(username = " EST_2374 "))
        assertEquals("Enter the invite that you got from the server's admin.", problem(invite = " "))
        assertEquals("Enter your name, as people read it.", problem(name = " "))
        assertEquals("A username cannot have spaces. Use letters from a to z, digits, dots, _ or - instead.", problem(username = "anna b"))
        assertEquals("A username cannot have the character ä. Use letters from a to z, digits, dots, _ or - instead.", problem(username = "jäger"))
        assertEquals("This username is too short. Use at least 2 characters.", problem(username = "a"))
        assertEquals("This username is too long. Use at most 32 characters.", problem(username = "a".repeat(33)))
        assertEquals("Start the username with a letter or a digit.", problem(username = "_anna"))
        assertEquals("This password is too short. Add at least 7 more characters.", problem(password = "abc"))
    }

    @Test
    fun aFailedSignInSaysWhatToDo() {
        fun answered(answer: () -> HttpResponse): String? {
            val transport = object : HttpTransport {
                override suspend fun send(request: HttpRequest) = answer()
                override suspend fun events(path: String, token: String, onEvent: (name: String, data: String) -> Unit) = Unit
            }
            val backend = Backend(SettingsStore.inMemory(), DeviceInfo("Phone", "android"), MemoryVault()) { transport }
            runBlocking { assertFalse(backend.signIn("kpui.example.org", "anna", "secret-password")) }
            return backend.signInError
        }

        val otherPage = "There is no kpui server at this address. Check it for a typing mistake."
        assertEquals(otherPage, answered { HttpResponse(404, "<html>Not found</html>") })
        assertEquals(otherPage, answered { HttpResponse(200, "<html>Welcome</html>") })
        assertEquals("The server has a problem at the moment. Try again later.", answered { HttpResponse(502, "<html>Bad gateway</html>") })
        assertEquals(
            "https://kpui.example.org cannot be reached. Check the address, and that the server is running. (Connection refused)",
            answered { throw IOException("Connection refused") },
        )
        val problem = Problem(401, "auth.something_new", "Unauthorized", "The account is locked.")
        assertEquals("The account is locked.", answered { HttpResponse(401, Json.write(problem.json())) })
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
    fun aStateOfAnotherVersionIsKeptBeforeItIsWrittenOver() {
        server.addUser("anna", "secret-password")
        val phone = device("Phone")
        signIn(phone)
        phone.syncNow()
        fun startedWith(text: String?): MemorySyncStore {
            val store = MemorySyncStore(text)
            val sync = Sync(phone.backend, listOf(phone.collection), store, listen = false)
            runBlocking { sync.syncNow() }
            sync.release()
            return store
        }
        val own = startedWith(null)
        assertTrue(own.kept.isEmpty(), "a first start has nothing to keep")
        assertTrue(startedWith(own.text).kept.isEmpty(), "nor has a state of this version")

        val newer = own.text!!.replace("\"version\":1", "\"version\":4,\"shelves\":3")
        assertTrue("shelves" in newer, own.text)
        assertEquals(mapOf("v4" to newer), startedWith(newer).kept)
        assertEquals(mapOf("unreadable" to "{\"version\":1,\"tok"), startedWith("{\"version\":1,\"tok").kept, "one that was cut short")

        val file = File.createTempFile("kpui-sync", ".json").apply { writeText(newer) }
        val copy = File(file.parentFile, "${file.name}.v4")
        try {
            val store = FileSyncStore(file)
            store.keep("v4", newer)
            store.keep("v4", "later")
            assertEquals(newer, copy.readText(), "the first one stays")
        } finally {
            file.delete()
            copy.delete()
        }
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
        assertTrue(shown.shows("Sign out on this device?"))
        assertTrue(laptop.backend.signedIn, "asked first")
        shown.click("confirm-action")
        shown.advance(100)
        assertTrue(shown.shows("Sign in"))
        signIn(laptop)
        shown.advance(100)
        assertTrue(shown.shows("DAVx5"), "it is listed again")
        assertFalse(shown.shows("Enter this in DAVx5"))
    }

    @Test
    fun theAccountsPageRunsOnUnderItsTitle() {
        server.addUser("anna", "secret-password")
        val laptop = device("Laptop")
        signIn(laptop)
        var left = 0
        val shown = HeadlessWindow(390, 500, clock = clock) { AccountView(laptop.backend, laptop.sync, title = "Sync", onBack = { left++ }, now = { 0L }) }.also { windows += it }
        shown.advance(100)
        assertEquals(0f, shown.boundsOf("account").y, "the page begins at the window's top edge")
        fun who() = shown.find { it.text?.contains("localhost") == true }.minByOrNull { it.bounds.y }?.bounds
        val who = who()!!
        assertTrue(who.y >= 60f, "what it shows first is below the bar: $who")
        val title = shown.find { it.text == "Sync" && it.isVisible }.first().bounds
        shown.window.scroll(195f, 400f, 0f, 120f)
        shown.advance(400)
        assertTrue((who()?.y ?: 0f) < who.y, "it scrolls")
        assertEquals(title, shown.find { it.text == "Sync" && it.isVisible }.minBy { it.bounds.y }.bounds, "the title stays")
        shown.click("back")
        assertEquals(1, left)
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
        var calls = 0
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo("Phone", "android"), MemoryVault(), guard) { calls++; server.transport("Phone") }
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
        assertEquals(0, phone.calls, "it says so at once, not after a call ran into its time limit")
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
