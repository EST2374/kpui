package dev.kpui.backend

import com.sun.net.httpserver.HttpServer
import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import java.io.File
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Apps and servers of different age (docs/UPDATES-ROADMAP.md, R9). */
class VersionsTest {
    private val clock = VirtualClock()
    private val server = FakeServer()
    private val windows = ArrayList<HeadlessWindow>()
    private var updates = 0

    // The contract the app under test was written for.
    private var written = CONTRACT

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun close() {
        windows.forEach { it.dispose() }
    }

    private val account = server.addUser("anna", "secret-password")
    private val tasks = MapCollection()
    private val backend = Backend(SettingsStore.inMemory(), DeviceInfo("Phone", "android"), MemoryVault(), app = AppInfo("notes", "1.0.0", "Android") { updates++ }) {
        server.transport("Phone") { written }
    }
    private val sync = Sync(backend, listOf(tasks), MemorySyncStore(), intervalMillis = 60_000, delayMillis = 100, listen = false)

    private fun signIn() = runBlocking { assertTrue(backend.signIn("localhost:8080", "anna", "secret-password"), backend.signInError) }

    private fun syncNow() = runBlocking { sync.syncNow() }

    private fun window() = HeadlessWindow(390, 800, clock = clock) { AccountView(backend, sync, now = { 0L }) }.also { windows += it; it.advance(0) }

    @Test
    fun theContractIsTheOneOfTheCopyBesideTheClient() {
        val version = File("openapi.yaml").readLines().first { it.startsWith("  version:") }.substringAfter(':').trim()
        assertEquals(version, CONTRACT)
    }

    @Test
    fun everyRequestNamesTheAppAndTheContract() {
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val seen = ArrayList<Pair<String?, String?>>()
        http.createContext("/") { exchange ->
            seen += exchange.requestHeaders.getFirst("User-Agent") to exchange.requestHeaders.getFirst("Kpui-Contract")
            exchange.responseHeaders.add("Kpui-Contract", "0.21.0")
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        http.start()
        try {
            val url = "http://127.0.0.1:${http.address.port}"
            val app = AppInfo("notes", "1.2.0-dev", "Android\r\nX-Other: 1")
            val answer = runBlocking {
                UrlTransport(url, app = app).events("/events", "token") { _, _ -> }
                UrlTransport(url, app = app).send(HttpRequest("GET", "/"))
            }
            assertEquals("0.21.0", answer.contract)
            assertEquals(List(2) { "kpui-notes/1.2.0-dev (AndroidX-Other1)" to CONTRACT }, seen.toList())
        } finally {
            http.stop(0)
        }
    }

    @Test
    fun anAppThatIsTooOldKeepsEverythingAndSaysWhereItsUpdateIs() {
        signIn()
        tasks.items["Milk"] = mapOf("title" to "Milk")
        syncNow()
        val window = window()
        assertFalse(window.shows("Update to keep syncing"))
        server.contract = "2.0.0"
        server.oldest = "1.0.0"
        tasks.items["Bread"] = mapOf("title" to "Bread")
        syncNow()
        window.advance(0)
        assertEquals(SyncStatus.Outdated(Outdated.App), sync.status)
        assertTrue(window.shows("Update to keep syncing"))
        assertTrue(window.shows("Sync version: app $CONTRACT, server 2.0.0"))
        window.click("get-update")
        assertEquals(1, updates)
        assertEquals(setOf("Milk", "Bread"), tasks.items.keys.toSet())
        assertTrue(backend.signedIn)
        assertTrue(sync.waiting)
        // The updated app sends what waited.
        written = "2.0.0"
        syncNow()
        window.advance(0)
        assertTrue(sync.status is SyncStatus.Synced)
        assertFalse(window.shows("Update to keep syncing"))
        assertEquals(2, server.items(account, "tasks").size)
    }

    @Test
    fun aRefusedAppAsksAgainOnlyWhenItStartsOrItsUserSaysSo() {
        window()
        signIn()
        clock.advance(0)
        var asked = 0
        val counted = object : SyncedCollection by tasks {
            override suspend fun snapshot(base: (key: String) -> Map<String, Any?>?) = tasks.snapshot(base).also { asked++ }
        }
        val sync = Sync(backend, listOf(counted), MemorySyncStore(), intervalMillis = 60_000, delayMillis = 100, listen = false)
        server.oldest = "1.0.0"
        sync.start()
        clock.advance(0)
        assertEquals(Outdated.App, sync.outdated)
        val before = asked
        sync.requestSync()
        clock.advance(600_000)
        assertEquals(before, asked)
        // The app comes back to the screen: one more try, and then the timer again.
        server.oldest = "0.1.0"
        sync.pause()
        sync.start()
        clock.advance(0)
        assertNull(sync.outdated)
        val after = asked
        clock.advance(61_000)
        assertTrue(asked > after)
        // And "Sync now" takes the timer up as well.
        server.oldest = "1.0.0"
        clock.advance(61_000)
        assertEquals(Outdated.App, sync.outdated)
        server.oldest = "0.1.0"
        runBlocking { sync.syncNow() }
        clock.advance(0)
        val again = asked
        clock.advance(61_000)
        assertTrue(asked > again)
        sync.release()
    }

    @Test
    fun aServerThatIsTooOldGetsEverythingOnceItIsUpdated() {
        signIn()
        server.unknown += "tasks"
        server.contract = null
        tasks.items["Milk"] = mapOf("title" to "Milk")
        val window = window()
        repeat(3) { syncNow() }
        window.advance(0)
        assertEquals(SyncStatus.Outdated(Outdated.Server), sync.status)
        assertTrue(window.shows("Your server needs an update"))
        assertTrue(window.shows("Sync version: app $CONTRACT, server before 0.21.0"))
        assertFalse(window.shows("Get the update"))
        server.unknown.clear()
        server.contract = CONTRACT
        syncNow()
        window.advance(0)
        assertNull(sync.outdated)
        assertFalse(window.shows("Your server needs an update"))
        assertEquals("Milk", server.items(account, "tasks").values.single()["title"])
    }

    @Test
    fun aChangeRefusedAsUnknownIsSentAgainAfterTheServersUpdate() {
        signIn()
        tasks.items["Milk"] = mapOf("title" to "Milk")
        syncNow()
        // Set back to an older version, the server refuses changes to what it had taken before.
        server.unknown += "tasks"
        tasks.items["Milk"] = mapOf("title" to "Oat milk")
        repeat(2) { syncNow() }
        assertEquals(Outdated.Server, sync.outdated)
        server.unknown.clear()
        syncNow()
        assertEquals("Oat milk", server.items(account, "tasks").values.single()["title"])
    }

    @Test
    fun signingInWithAnAppThatIsTooOldLeadsToTheUpdate() {
        server.oldest = "1.0.0"
        val window = window()
        assertFalse(runBlocking { backend.signIn("localhost:8080", "anna", "secret-password") })
        window.advance(0)
        assertTrue(window.shows("This version of the app is too old for the server."))
        window.click("get-update")
        assertEquals(1, updates)
        server.oldest = "0.1.0"
        signIn()
        assertFalse(backend.signInOutdated)
    }
}
