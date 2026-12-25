package dev.kpui.backend

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.InetAddress
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Finding a server at home: reading the answers, the button, and a server that got another address. */
class ServerSearchTest {
    private val clock = VirtualClock()
    private val windows = ArrayList<HeadlessWindow>()

    init {
        Kpui.uiDispatcher = clock
    }

    @AfterTest
    fun close() {
        windows.forEach { it.dispose() }
    }

    // ---- packets ----

    private val laptop = InetAddress.getByName("192.168.1.5")

    // What kpui-backend answered to ServerSearch's question, byte by byte.
    private val answer = ("00078400000100040000000005" + hex("_kpui") + "04" + hex("_tcp") + "05" + hex("local") + "00000c0001" +
        "05" + hex("_kpui") + "04" + hex("_tcp") + "05" + hex("local") + "00000c00010000000a0028" + INSTANCE +
        INSTANCE + "002100010000000a001c0000000020fb0e" + hex("kpui-xjzb-5ykv") + "05" + hex("local") + "00" +
        INSTANCE + "001000010000000a001918" + hex("code=XJZB-5YKV-9ZZN-JECX") +
        "0e" + hex("kpui-xjzb-5ykv") + "05" + hex("local") + "00000100010000000a0004c0000202")
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun theAnswerOfAServerSaysWhereItIs() {
        assertEquals(FoundServer("https://192.168.1.5:8443", "XJZB-5YKV-9ZZN-JECX"), ServerSearch.serverIn(answer, laptop))
    }

    @Test
    fun otherAndBrokenAnswersAreNone() {
        assertNull(ServerSearch.serverIn(ServerSearch.question(), laptop), "a question")
        for (size in 0 until answer.size - 30) assertNull(ServerSearch.serverIn(answer.copyOf(size), laptop), "$size bytes")
        val random = Random(5)
        repeat(20_000) {
            val packet = answer.copyOf()
            repeat(random.nextInt(1, 6)) { packet[random.nextInt(packet.size)] = random.nextInt().toByte() }
            ServerSearch.serverIn(packet, laptop)
        }
    }

    // ---- the button ----

    /** A phone whose search finds [found]; [servers] is what stands at an address and which certificate it shows. */
    private inner class Phone {
        val server = FakeServer().also { it.addUser("anna", "secret-password") }
        val servers = HashMap<String, String>()
        var found = listOf<FoundServer>()
        var searches = 0
        val settings = SettingsStore.inMemory()
        val finder = ServerFinder { enough -> searches++; found.firstOrNull(enough)?.let(::listOf) ?: found }
        val backend = Backend(settings, DeviceInfo("Phone", "android"), MemoryVault(), finder = finder) { address ->
            val real = server.transport("Phone")
            object : HttpTransport by real {
                override suspend fun send(request: HttpRequest): HttpResponse {
                    val shown = servers[address] ?: throw IOException("Nothing at $address")
                    val taken = settings["trusted-certificates"]?.let { Json.parseObject(it)[address] as? String }
                    if (taken != shown) throw UnknownServerException(UnknownServer(address, shown, changed = taken != null))
                    return real.send(request)
                }
            }
        }
        val sync = Sync(backend, listOf(MapCollection()), MemorySyncStore(), listen = false)

        fun view() = HeadlessWindow(390, 800, clock = clock) { AccountView(backend, sync, now = { 0L }) }.also { windows += it; it.advance(0) }

        /** Signs in at [A], where the server with the certificate [MINE] stands. */
        fun signIn() = runBlocking {
            servers[A] = MINE
            assertFalse(backend.signIn(A, "anna", "secret-password"))
            backend.trust(backend.unknownServer!!)
            assertTrue(backend.signIn(A, "anna", "secret-password"), backend.signInError)
        }
    }

    @Test
    fun theOnlyServerThatAnswersIsFilledIn() {
        val phone = Phone()
        phone.found = listOf(FoundServer(A, code(MINE)))
        phone.servers[A] = MINE
        val shown = phone.view()
        shown.click("server-search")
        shown.advance(20)
        assertTrue(shown.shows(A))
        shown.click("account-name"); shown.window.textInput("anna")
        shown.click("account-password"); shown.window.textInput("secret-password")
        shown.advance(0)
        shown.click("sign-in")
        shown.advance(20)
        assertTrue(shown.shows("Is this your server?"), "a server is found by what it says, and known only by its certificate")
    }

    @Test
    fun amongSeveralServersTheUserChooses() {
        val phone = Phone()
        phone.found = listOf(FoundServer(A, code(MINE)), FoundServer(B, code(OTHER)))
        val shown = phone.view()
        shown.click("server-search")
        shown.advance(20)
        assertFalse(shown.shows(A))
        shown.clickText("192.168.1.77:8443  ·  ${code(OTHER)}")
        shown.advance(20)
        assertTrue(shown.shows(B))
    }

    @Test
    fun nothingFoundSaysWhatToLookAt() {
        val shown = Phone().view()
        shown.click("server-search")
        shown.advance(20)
        assertTrue(shown.shows("No kpui server answered."))
    }

    // ---- another address ----

    @Test
    fun aServerWithANewAddressIsFoundAndTheSyncGoesOn() {
        val phone = Phone()
        phone.signIn()
        phone.servers.remove(A)
        phone.servers[B] = MINE
        phone.found = listOf(FoundServer(B, code(MINE)))
        runBlocking { phone.sync.syncNow() }
        assertTrue(phone.sync.status is SyncStatus.Synced, "${phone.sync.status}")
        assertEquals(B, phone.backend.server)
        assertEquals(B, phone.settings["server"])
        assertNull(phone.backend.unknownServer)
    }

    @Test
    fun itIsAlsoFoundWhenAnotherMachineHasItsOldAddress() {
        val phone = Phone()
        phone.signIn()
        phone.servers[A] = OTHER
        phone.servers[B] = MINE
        phone.found = listOf(FoundServer(B, code(MINE)))
        runBlocking { phone.sync.syncNow() }
        assertEquals(B, phone.backend.server)
        assertNull(phone.backend.unknownServer)
    }

    @Test
    fun whoOnlySaysToBeTheServerIsNotTaken() {
        val phone = Phone()
        phone.signIn()
        phone.servers.remove(A)
        phone.servers[B] = OTHER
        phone.found = listOf(FoundServer(B, code(MINE)))
        val calls = phone.server.calls
        runBlocking { phone.sync.syncNow() }
        assertTrue(phone.sync.status is SyncStatus.Offline)
        assertEquals(A, phone.backend.server)
        assertEquals(calls, phone.server.calls)
        assertFalse(B in phone.settings["trusted-certificates"]!!)
        // Away from home every round fails: the network is not asked each time.
        runBlocking { repeat(3) { phone.sync.syncNow() } }
        assertEquals(1, phone.searches)
    }

    private companion object {
        const val A = "https://192.168.1.5:8443"
        const val B = "https://192.168.1.77:8443"
        val MINE = "1".repeat(64)
        val OTHER = "2".repeat(64)
        fun code(certificate: String) = UnknownServer(A, certificate, false).code
        fun hex(text: String) = text.toByteArray().joinToString("") { "%02x".format(it) }
        val INSTANCE = "15" + hex("kpui server XJZB-5YKV") + "05" + hex("_kpui") + "04" + hex("_tcp") + "05" + hex("local") + "00"
    }
}
