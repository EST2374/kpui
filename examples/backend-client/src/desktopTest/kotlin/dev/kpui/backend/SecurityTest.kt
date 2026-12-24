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

/** The account page's part about the password and the authenticator app. */
class SecurityTest {
    private val clock = VirtualClock()
    private val server = FakeServer()
    private val phone: TestDevice
    private val shown: HeadlessWindow

    init {
        Kpui.uiDispatcher = clock
        server.addUser("anna", "secret-password")
        phone = TestDevice("Phone", server)
        assertTrue(signIn(phone, "secret-password"))
        // As high as all of the page, so that every button can be clicked, and as wide as its longest line.
        shown = HeadlessWindow(1200, 1400, clock = clock) { AccountView(phone.backend, phone.sync, now = { 0L }) }
        shown.advance(100)
    }

    @AfterTest
    fun close() = shown.dispose()

    private fun signIn(device: TestDevice, password: String, code: String? = null) =
        runBlocking { device.backend.signIn("localhost:8080", "anna", password, code) }

    private fun press(id: String) {
        shown.shows("")
        shown.click(id)
        shown.advance(100)
    }

    // Types over what a field has; the window is drawn in between, as on a screen.
    private fun fill(id: String, text: String) {
        shown.shows("")
        shown.click(id)
        shown.window.keyDown("a", Modifiers(control = true))
        shown.window.textInput(text)
        shown.advance(0)
    }

    @Test
    fun thePasswordIsChanged() {
        press("change-password")
        // The first field has the focus.
        shown.window.textInput("not-the-password")
        fill("security-new", "short")
        press("security-go")
        assertTrue(shown.shows("This password is too short. Add at least 5 more characters."))
        fill("security-new", "a-better-password")
        assertFalse(shown.shows("a-better-password"))
        press("security-show")
        assertTrue(shown.shows("a-better-password"))
        press("security-go")
        assertTrue(shown.shows("This is not the password of your account."))
        fill("security-password", "secret-password")
        press("security-go")
        assertTrue(shown.shows("Your password is changed. Your devices stay signed in."))

        val laptop = TestDevice("Laptop", server)
        assertFalse(signIn(laptop, "secret-password"))
        assertTrue(signIn(laptop, "a-better-password"))
        // Nothing typed is left when it is opened again.
        press("change-password")
        assertTrue(shown.shows("At least 10 characters"))
    }

    @Test
    fun aNewPasswordCanSignTheOtherDevicesOut() {
        val laptop = TestDevice("Laptop", server)
        assertTrue(signIn(laptop, "secret-password"))
        runBlocking { phone.backend.loadDevices() }
        assertEquals(2, phone.backend.devices.size)
        press("change-password")
        fill("security-password", "secret-password")
        fill("security-new", "a-better-password")
        press("security-others")
        press("security-go")
        assertTrue(shown.shows("Your password is changed, and your other devices are signed out."))
        assertEquals(listOf("Phone"), phone.backend.devices.map { it.name })
        laptop.syncNow()
        assertFalse(laptop.backend.signedIn)
        assertNotNull(laptop.backend.signedOutBecause)
    }

    @Test
    fun anAuthenticatorAppIsTurnedOnAndOff() {
        press("totp-on")
        fill("security-password", "secret-password")
        press("security-go")
        assertTrue(shown.shows("JBSW Y3DP EHPK 3PXP"))
        press("security-copy")
        assertEquals("JBSWY3DPEHPK3PXP", shown.clipboardText)
        shown.shows("")
        fill("security-code", "000000")
        press("security-go")
        assertTrue(shown.shows("This code is wrong, or was used already. Take the one that the app shows now."))
        assertFalse(shown.shows("000000"))
        fill("security-code", server.authenticatorCode)
        press("security-go")
        assertTrue(shown.shows("Keep these recovery codes"))
        press("security-copy")
        val codes = shown.clipboardText!!.lines()
        assertEquals(10, codes.size)
        press("codes-kept")
        assertFalse(shown.shows(codes[0]), "shown only once")
        assertTrue(shown.shows("Signing in takes a code of your authenticator app. 10 recovery codes are left."))

        val laptop = TestDevice("Laptop", server)
        assertFalse(signIn(laptop, "secret-password"))
        assertTrue(laptop.backend.needsCode)
        assertTrue(signIn(laptop, "secret-password", codes[0]), laptop.backend.signInError)

        press("totp-codes")
        fill("security-password", "secret-password")
        press("security-go")
        assertFalse(shown.shows(codes[1]), "new ones")
        press("codes-kept")

        press("totp-off")
        fill("security-password", "secret-password")
        press("security-go")
        assertTrue(shown.shows("The authenticator app is off. You can delete kpui's entry in it."))
        assertTrue(signIn(TestDevice("Tablet", server), "secret-password"))
    }

    @Test
    fun anOlderServerSaysSo() {
        val transport = object : HttpTransport by server.transport("Old") {
            override suspend fun send(request: HttpRequest) =
                if (request.path == "/api/v1/account/password") HttpResponse(404, Json.write(Problem(404, "not_found", "Not found").json()))
                else server.transport("Old").send(request)
        }
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo("Old", "linux"), MemoryVault()) { transport }
        runBlocking { backend.signIn("localhost:8080", "anna", "secret-password") }
        val window = HeadlessWindow(1200, 1400, clock = clock) { AccountView(backend) }
        window.advance(100); window.shows("")
        window.click("change-password"); window.advance(0); window.shows("")
        window.window.textInput("secret-password")
        window.shows(""); window.click("security-new"); window.window.textInput("a-better-password")
        window.advance(0); window.shows(""); window.click("security-go"); window.advance(100)
        assertTrue(window.shows("This server is too old to change passwords. Update it first."))
        window.dispose()
    }

    @Test
    fun signingOutLeavesNothingTyped() {
        press("change-password")
        fill("security-password", "secret-password")
        runBlocking { phone.backend.signOut() }
        shown.advance(100)
        assertNull(phone.backend.totp)
        assertTrue(signIn(phone, "secret-password"))
        shown.advance(100)
        assertFalse(shown.shows("Present password"))
        assertTrue(shown.shows("Use an authenticator app"))
    }
}
