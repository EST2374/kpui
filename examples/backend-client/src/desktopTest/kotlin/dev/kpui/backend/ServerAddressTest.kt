package dev.kpui.backend

import dev.kpui.Kpui
import dev.kpui.SettingsStore
import dev.kpui.VirtualClock
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which addresses the client signs in to: a password never leaves this device without https. */
class ServerAddressTest {
    init {
        Kpui.uiDispatcher = VirtualClock()
    }

    @Test
    fun anAddressWithoutASchemeGetsHttps() {
        assertEquals("https://kpui.example.org", Backend.normalize(" kpui.example.org/ "))
        assertEquals("https://192.168.1.77:8443", Backend.normalize("192.168.1.77:8443"))
        assertEquals("https://kpui.example.org", Backend.normalize("HTTPS://kpui.example.org"))
        // A host that java.net.URI does not read is still an address, with https.
        assertEquals("https://my_server:8443", Backend.normalize("my_server:8443"))
    }

    @Test
    fun plainHttpIsForThisDeviceOnly() {
        assertEquals("http://localhost:8080", Backend.normalize("localhost:8080"))
        assertEquals("http://127.0.0.1:8080", Backend.normalize("127.0.0.1:8080"))
        assertEquals("http://10.0.2.2:8080", Backend.normalize("10.0.2.2:8080"))
        assertEquals("http://LOCALHOST:8080", Backend.normalize("HTTP://LOCALHOST:8080/"))
        assertEquals("http://[::1]:8080", Backend.normalize("http://[::1]:8080"))
    }

    @Test
    fun plainHttpToAnotherMachineIsRefused() {
        for (address in listOf(
            "http://kpui.example.org",
            "HTTP://kpui.example.org",
            "http://192.168.1.77:8080",
            // Addresses that only start like this device's.
            "http://localhost.example.org",
            "http://127.0.0.1.example.org:8080",
            "http://10.0.2.20:8080",
            "http://localhost@example.org",
            "http://localhost:8080@example.org",
            "http://my_server:8080",
        )) {
            assertNull(Backend.normalize(address), address)
            assertTrue(Backend.unprotected(address), address)
        }
    }

    @Test
    fun aNameThatStartsLikeThisDeviceGetsHttps() {
        assertEquals("https://localhost.example.org", Backend.normalize("localhost.example.org"))
        assertEquals("https://127.0.0.1.example.org", Backend.normalize("127.0.0.1.example.org"))
        assertEquals("https://10.0.2.20:8080", Backend.normalize("10.0.2.20:8080"))
        assertEquals("https://localhost@example.org", Backend.normalize("localhost@example.org"))
    }

    @Test
    fun whatIsNoAddressIsNone() {
        assertNull(Backend.normalize(""))
        assertNull(Backend.normalize("my server"))
        assertNull(Backend.normalize("kpui.example.org\tx"))
        assertNull(Backend.normalize("ftp://kpui.example.org"))
        assertFalse(Backend.unprotected("ftp://kpui.example.org"))
        assertFalse(Backend.unprotected("https://kpui.example.org"))
        assertFalse(Backend.unprotected("http://localhost:8080"))
    }

    @Test
    fun signingInOverPlainHttpAsksNoServerAndSaysWhy() {
        val asked = ArrayList<String>()
        val server = FakeServer()
        server.addUser("anna", "secret-password")
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo("Laptop", "linux"), MemoryVault()) {
            asked += it
            server.transport("Laptop")
        }
        runBlocking {
            assertFalse(backend.signIn("http://kpui.example.org", "anna", "secret-password"))
            assertEquals(Backend.UNPROTECTED, backend.signInError)
            assertFalse(backend.signIn("http://localhost.example.org:8080", "anna", "secret-password"))
            assertEquals(Backend.UNPROTECTED, backend.signInError)
            assertEquals(emptyList(), asked, "no transport was made, so nothing was sent")
            assertNull(backend.account)

            assertTrue(backend.signIn("http://localhost:8080", "anna", "secret-password"), backend.signInError)
            assertEquals(listOf("http://localhost:8080"), asked.distinct())
        }
    }

    // A session kept from before such addresses were refused: its token stays on this device.
    @Test
    fun theTransportSendsNothingOverPlainHttpToAnotherMachine() {
        runBlocking {
            val refused = assertFailsWith<UnprotectedServerException> {
                UrlTransport("http://kpui.example.org").send(HttpRequest("GET", "/api/v1/account", token = "secret"))
            }
            assertEquals("http://kpui.example.org", refused.server)
            assertFailsWith<UnprotectedServerException> {
                UrlTransport("http://localhost.example.org:8080").events("/api/v1/events", "secret") { _, _ -> }
            }
        }
    }
}
