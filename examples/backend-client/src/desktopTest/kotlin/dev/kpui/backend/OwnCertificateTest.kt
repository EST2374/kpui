package dev.kpui.backend

import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ProxySelector
import java.nio.file.Files
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.Base64
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A server at home that vouches for itself: over real TLS, and the question about it on the screen. */
class OwnCertificateTest {
    private val clock = VirtualClock()
    private val servers = ArrayList<HttpsServer>()
    private val windows = ArrayList<HeadlessWindow>()

    // The servers are on this machine: a proxy that it uses for the internet has no way to them.
    private val proxies = ProxySelector.getDefault()

    init {
        Kpui.uiDispatcher = clock
        ProxySelector.setDefault(ProxySelector.of(null))
    }

    @AfterTest
    fun close() {
        ProxySelector.setDefault(proxies)
        servers.forEach { it.stop(0) }
        windows.forEach { it.dispose() }
    }

    @Test
    fun theCodeIsTheOneThatTheServerShows() {
        // A certificate of kpui-backend's, and what its live view said about it.
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(
            Base64.getDecoder().decode(
                "MIIBJDCBywIQXHMuu/hNzPxGUD+UqdhPjjAKBggqhkjOPQQDAjAWMRQwEgYDVQQDDAtrcHVpIHNlcnZlcjAgFw0yNjEyMjIxMTMz" +
                "MzJaGA85OTk5MTIzMTIzNTk1OVowFjEUMBIGA1UEAwwLa3B1aSBzZXJ2ZXIwWTATBgcqhkjOPQIBBggqhkjOPQMBBwNCAARRh/90" +
                "p5UkZJLThYIlhFm9XJLQxRWPWm+uCYEExSm/lNGLCYq3Pxw4adBlvkk/UKji20RR3hVro3JNmHU/BVT7MAoGCCqGSM49BAMCA0gA" +
                "MEUCIG8ru3uRc0bZfF4/ocUiOl9vTtZcDREdRTUNwu4kMYn2AiEAh24BshXU+PuyWcC9ARUKI08POhXjRlcOB0pI44a7hFY=",
            ).inputStream(),
        )
        assertEquals("XJZB-5YKV-9ZZN-JECX", UnknownServer("https://192.168.1.5:8443", OwnCertificate.hashOf(certificate), changed = false).code)
    }

    // ---- over TLS ----

    /** A key and its certificate, as a server makes them for itself. */
    private fun identity(): KeyStore {
        val file = Files.createTempDirectory("kpui-tls").resolve("identity.p12").toString()
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val made = ProcessBuilder(
            keytool, "-genkeypair", "-alias", "kpui", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=kpui server",
            "-storetype", "PKCS12", "-keystore", file, "-storepass", "password",
        ).redirectErrorStream(true).start()
        val said = made.inputStream.bufferedReader().readText()
        assertEquals(0, made.waitFor(), said)
        return KeyStore.getInstance("PKCS12").apply { File(file).inputStream().use { load(it, "password".toCharArray()) } }
    }

    private class Served(val port: Int, val certificate: String, val tokens: List<String?>)

    /** Serves "hello" on every address, and keeps the tokens that came with the requests. */
    private fun serve(identity: KeyStore = identity(), port: Int = 0): Served {
        val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(identity, "password".toCharArray()) }
        val context = SSLContext.getInstance("TLS").apply { init(keys.keyManagers, null, null) }
        val tokens = java.util.Collections.synchronizedList(ArrayList<String?>())
        val server = HttpsServer.create(InetSocketAddress(port), 0)
        server.httpsConfigurator = HttpsConfigurator(context)
        server.createContext("/") { exchange ->
            tokens += exchange.requestHeaders.getFirst("Authorization")
            val body = "hello".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        servers += server
        return Served(server.address.port, OwnCertificate.hashOf(identity.getCertificate("kpui")), tokens)
    }

    /** This machine's address in its network, where it is a server at home; `null` without a network. */
    private val home: String? = NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.asSequence() }.firstOrNull { it is Inet4Address }?.hostAddress

    private fun get(address: String, certificate: String? = null): String =
        runBlocking { UrlTransport(address, certificate).send(HttpRequest("GET", "/", token = "secret")).body }

    @Test
    fun aTakenCertificateIsEnoughAndTheOnlyOne() {
        val mine = serve()
        val address = "https://127.0.0.1:${mine.port}"
        assertEquals("hello", get(address, mine.certificate))
        assertEquals(listOf<String?>("Bearer secret"), mine.tokens.toList())

        val other = serve()
        val met = assertFailsWith<UnknownServerException> { get("https://127.0.0.1:${other.port}", mine.certificate) }.server
        assertEquals(other.certificate, met.certificate)
        assertTrue(met.changed)
        assertEquals(emptyList(), other.tokens.toList(), "the token went to a server that was not taken")
    }

    @Test
    fun aServerAtHomeIsAskedAboutAndOneElsewhereIsRefused() {
        val served = serve()
        // This device itself is no home network: nothing to ask there, as with a server on the internet.
        assertFalse(assertFailsWith<java.io.IOException> { get("https://127.0.0.1:${served.port}") } is UnknownServerException)
        if (home != null) {
            val met = assertFailsWith<UnknownServerException> { get("https://$home:${served.port}") }.server
            assertEquals("https://$home:${served.port}", met.address)
            assertEquals(served.certificate, met.certificate)
            assertFalse(met.changed)
        }
        assertEquals(emptyList(), served.tokens.toList())
    }

    // ---- the question ----

    /** A device whose way to the server shows [certificate], as [UrlTransport] would. */
    private inner class Phone(val server: FakeServer = FakeServer()) {
        var certificate = "ecbeb2fa7b4fff59399d" + "0".repeat(44)
        val settings = SettingsStore.inMemory()
        private val trusted = { address: String -> settings["trusted-certificates"]?.let { Json.parseObject(it)[address] as? String } }
        val backend = Backend(settings, DeviceInfo("Phone", "android"), MemoryVault()) { address ->
            val real = server.transport("Phone")
            object : HttpTransport by real {
                override suspend fun send(request: HttpRequest): HttpResponse {
                    val taken = trusted(address)
                    if (taken != certificate) throw UnknownServerException(UnknownServer(address, certificate, changed = taken != null))
                    return real.send(request)
                }
            }
        }
        val sync = Sync(backend, listOf(MapCollection()), MemorySyncStore(), listen = false)
        val shown = HeadlessWindow(390, 800, clock = clock) { AccountView(backend, sync, now = { 0L }) }.also { windows += it }

        init {
            server.addUser("anna", "secret-password")
        }

        fun signInTo(address: String) {
            shown.advance(0)
            shown.click("account-server"); shown.window.textInput(address)
            shown.click("account-name"); shown.window.textInput("anna")
            shown.click("account-password"); shown.window.textInput("secret-password")
            shown.advance(0)
            shown.click("sign-in")
            shown.advance(20)
        }
    }

    @Test
    fun theUserComparesTheCodeOnceAndIsSignedIn() {
        val phone = Phone()
        phone.signInTo("192.168.1.5:8443")
        assertTrue(phone.shown.shows("Is this your server?"))
        assertTrue(phone.shown.shows("XJZB-5YKV-9ZZN-JECX"))
        assertNull(phone.backend.signInError)
        assertFalse(phone.backend.signedIn)
        phone.shown.click("server-trust")
        phone.shown.advance(20)
        assertTrue(phone.backend.signedIn)
        assertFalse(phone.shown.shows("Is this your server?"))
    }

    @Test
    fun aServerWithAnotherCodeIsNotTaken() {
        val phone = Phone()
        phone.signInTo("192.168.1.5:8443")
        phone.shown.click("server-distrust")
        phone.shown.advance(20)
        assertFalse(phone.shown.shows("Is this your server?"))
        assertFalse(phone.backend.signedIn)
        assertNull(phone.settings["trusted-certificates"])
    }

    @Test
    fun theSameServerAtANewAddressIsNoQuestion() {
        val phone = Phone()
        phone.signInTo("192.168.1.5:8443")
        phone.shown.click("server-trust")
        phone.shown.advance(20)
        runBlocking {
            phone.backend.signOut()
            assertTrue(phone.backend.signIn("192.168.1.77:8443", "anna", "secret-password"), phone.backend.signInError)
        }
    }

    @Test
    fun anotherServerAtTheAddressStopsTheSyncAndSaysSo() {
        val phone = Phone()
        phone.signInTo("192.168.1.5:8443")
        phone.shown.click("server-trust")
        phone.shown.advance(20)
        val before = phone.server.calls
        phone.certificate = "f".repeat(64)
        runBlocking { phone.sync.syncNow() }
        phone.shown.advance(20)
        assertTrue(phone.sync.status is SyncStatus.Offline)
        assertEquals(before, phone.server.calls)
        assertTrue(phone.shown.shows("Your server has a new code"))
        assertTrue(phone.shown.shows("ZZZZ-ZZZZ-ZZZZ-ZZZZ"))
        phone.shown.click("server-trust")
        phone.shown.advance(20)
        assertTrue(phone.sync.status is SyncStatus.Synced, "${phone.sync.status}")
        assertNotEquals(before, phone.server.calls)
        assertFalse(phone.shown.shows("Your server has a new code"))
    }
}
