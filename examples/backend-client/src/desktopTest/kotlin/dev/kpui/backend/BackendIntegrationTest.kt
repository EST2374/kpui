package dev.kpui.backend

import dev.kpui.SettingsStore
import kotlinx.coroutines.runBlocking
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The B4 check against a real kpui-backend: runs only when `KPUI_BACKEND_URL`,
 * `KPUI_BACKEND_USER` and `KPUI_BACKEND_PASSWORD` name a server and an account on it, as with
 *
 * ```
 * docker compose -f deploy/compose.yaml up --build        # in kpui-backend
 * docker compose -f deploy/compose.yaml exec server /opt/kpui-backend/bin/kpui-backend admin create-user anna Anna
 * KPUI_BACKEND_URL=http://localhost:8080 KPUI_BACKEND_USER=anna KPUI_BACKEND_PASSWORD=... \
 *     ./gradlew :examples:backend-client:desktopTest --tests '*BackendIntegrationTest*'
 * ```
 *
 * With `KPUI_BACKEND_CERTIFICATE`, the SHA-256 of the server's own certificate in hexadecimal
 * digits, the address may be that of a server at home (`https://192.168.1.5:8443`).
 *
 * It writes notes into the account, signs two devices in, and deletes its notes again at the end.
 */
class BackendIntegrationTest {
    private val url = System.getenv("KPUI_BACKEND_URL")
    private val user = System.getenv("KPUI_BACKEND_USER")
    private val password = System.getenv("KPUI_BACKEND_PASSWORD")

    // The network, with a switch to take a device offline.
    private class Switch(server: String) : HttpTransport {
        private val real = UrlTransport(server, System.getenv("KPUI_BACKEND_CERTIFICATE"))
        var online = true
        override suspend fun send(request: HttpRequest): HttpResponse =
            if (online) real.send(request) else throw IOException("offline")
        override suspend fun events(path: String, token: String, onEvent: (name: String, data: String) -> Unit) =
            if (online) real.events(path, token, onEvent) else throw IOException("offline")
    }

    private inner class Device(name: String) {
        val net = Switch(url!!)
        val notes = MapCollection("notes")
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo(name, "linux"), MemoryVault()) { net }
        val sync = Sync(backend, listOf(notes), MemorySyncStore(), listen = false)

        fun signIn() = runBlocking { assertTrue(backend.signIn(url!!, user!!, password!!), backend.signInError) }
        fun syncNow() = runBlocking { sync.syncNow() }
    }

    @Test
    fun aRealServerKeepsTwoDevicesInStep() {
        if (url.isNullOrBlank() || user.isNullOrBlank() || password.isNullOrBlank()) {
            println("BackendIntegrationTest skipped: KPUI_BACKEND_URL, _USER and _PASSWORD are not set")
            return
        }
        val run = Sync.uuid7().takeLast(8)
        val phone = Device("Phone $run")
        val desktop = Device("Desktop $run")
        phone.signIn(); desktop.signIn()
        phone.syncNow(); desktop.syncNow()
        val title = "B4 check $run"
        try {
            // Written offline on the phone, it reaches the desktop once the phone is back.
            phone.net.online = false
            phone.notes.items[title] = mapOf("title" to title, "body" to "- milk\n- bread\n- eggs", "pinned" to false)
            phone.syncNow()
            assertTrue(phone.sync.status is SyncStatus.Offline, "${phone.sync.status}")
            phone.net.online = true
            phone.syncNow(); desktop.syncNow()
            assertEquals("- milk\n- bread\n- eggs", desktop.notes.items[title]?.get("body"))

            // Both offline, both change it: what does not collide merges field by field.
            phone.net.online = false; desktop.net.online = false
            phone.notes.items[title] = phone.notes.items.getValue(title) + ("pinned" to true)
            desktop.notes.items[title] = desktop.notes.items.getValue(title) + ("body" to "- oat milk\n- bread\n- eggs")
            phone.net.online = true; desktop.net.online = true
            phone.syncNow(); desktop.syncNow(); phone.syncNow()
            val expected = mapOf("title" to title, "body" to "- oat milk\n- bread\n- eggs", "pinned" to true)
            assertEquals(expected, phone.notes.items[title]?.filterKeys { it in expected })
            assertEquals(expected, desktop.notes.items[title]?.filterKeys { it in expected })

            // The desktop signs the phone out; the phone learns of it at its next call.
            runBlocking { desktop.backend.loadDevices() }
            val phoneDevice = desktop.backend.devices.first { it.name == "Phone $run" }
            runBlocking { desktop.backend.revoke(phoneDevice) }
            phone.notes.items["$title 2"] = mapOf("title" to "$title 2", "body" to "")
            phone.syncNow()
            assertFalse(phone.backend.signedIn)
            assertNotNull(phone.backend.signedOutBecause)
        } finally {
            desktop.notes.items.keys.removeAll { it.startsWith(title) }
            desktop.syncNow()
            runBlocking { desktop.backend.signOut() }
        }
    }
}
