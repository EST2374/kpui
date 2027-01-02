package dev.kpui.examples.apps

import dev.kpui.Kpui
import dev.kpui.SettingsStore
import dev.kpui.VirtualClock
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemorySyncStore
import dev.kpui.backend.MemoryVault
import dev.kpui.backend.Sync
import dev.kpui.backend.SyncStatus
import dev.kpui.backend.UrlTransport
import dev.kpui.examples.apps.contacts.ContactDraft
import dev.kpui.examples.apps.contacts.stored.ContactsSync
import dev.kpui.examples.apps.contacts.DraftEmail
import dev.kpui.examples.apps.contacts.DraftNumber
import dev.kpui.examples.apps.contacts.stored.StoredContacts
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The contacts against a real kpui-backend, as [CalendarSyncIntegrationTest] for the calendar:
 * only when `KPUI_BACKEND_URL`, `KPUI_BACKEND_USER` and `KPUI_BACKEND_PASSWORD` are set. The
 * server reads every vCard and refuses what it does not allow. What the test wrote is deleted
 * at the end.
 */
class ContactsSyncIntegrationTest {
    private val url = System.getenv("KPUI_BACKEND_URL")
    private val user = System.getenv("KPUI_BACKEND_USER")
    private val password = System.getenv("KPUI_BACKEND_PASSWORD")

    init {
        // The sync's own rounds wait for this clock: they would run beside the test's on another thread.
        Kpui.uiDispatcher = VirtualClock()
    }

    @Test
    fun twoAddressBooksAgreeThroughARealServer() {
        if (url.isNullOrBlank() || user.isNullOrBlank() || password.isNullOrBlank()) {
            println("ContactsSyncIntegrationTest skipped: KPUI_BACKEND_URL, _USER and _PASSWORD are not set")
            return
        }
        val run = Sync.uuid7().takeLast(8)
        val folder = createTempDirectory("kpui-contacts").toFile()

        class App(val name: String) {
            val backend = Backend(SettingsStore.inMemory(), DeviceInfo("$name $run", "linux"), MemoryVault()) { UrlTransport(it, System.getenv("KPUI_BACKEND_CERTIFICATE")) }
            val source = StoredContacts(JavaFolder(File(folder, name)), io = Dispatchers.Unconfined)
            val sync = ContactsSync(source, backend, MemorySyncStore(), listen = false)

            fun syncNow() = runBlocking {
                sync.sync.syncNow()
                assertTrue(sync.sync.status is SyncStatus.Synced, "$name: ${sync.sync.status}")
            }

            fun save(draft: ContactDraft): Long = runBlocking { assertNotNull(source.save(draft)) }

            fun edit(person: String, change: (ContactDraft) -> ContactDraft) = runBlocking {
                save(change(source.draft(source.contacts().first { it.name == "$person $run" }.id)!!))
            }

            /** This run's people with their numbers and addresses. */
            fun mine(): List<String> = runBlocking {
                source.contacts().filter { run in it.name }.map { c ->
                    (if (c.starred) "*" else "") + c.name.removeSuffix(" $run") + (c.numbers + c.emails).joinToString("") { " ${it.label}:${it.number}" }
                }
            }
        }
        val pc = App("pc")
        val phone = App("phone")
        val apps = listOf(pc, phone)
        try {
            // Written before there was an account; a name and labels with what vCard has to escape.
            pc.save(ContactDraft(null, "Anna, \"Änni\"; Berg $run", listOf(DraftNumber("+43 660 1234567", "Mobile"), DraftNumber("01 234", "Oma, Opa"))))
            pc.save(ContactDraft(null, "Ben $run", emails = listOf(DraftEmail("ben@example.org", "Work"))))
            for (app in apps) runBlocking { assertTrue(app.backend.signIn(url, user, password), app.backend.signInError) }
            pc.syncNow(); phone.syncNow()
            assertEquals(listOf("Anna, \"Änni\"; Berg Mobile:+43 660 1234567 Oma, Opa:01 234", "Ben Work:ben@example.org"), phone.mine())

            // Both change the same person while apart, and both changes stay.
            phone.edit("Ben") { it.copy(numbers = listOf(DraftNumber("0650 1", "Mobile"))) }
            pc.edit("Ben") { it.copy(starred = true) }
            phone.syncNow(); pc.syncNow(); phone.syncNow()
            assertEquals("*Ben Mobile:0650 1 Work:ben@example.org", pc.mine().last())
            assertEquals(pc.mine(), phone.mine())

            assertTrue(runBlocking { phone.source.delete(phone.source.contacts().first { it.name == "Ben $run" }.id) })
            phone.syncNow(); pc.syncNow()
            assertEquals(1, pc.mine().size, "${pc.mine()}")
        } finally {
            runBlocking {
                for (person in pc.source.contacts().filter { run in it.name }) pc.source.delete(person.id)
                if (pc.backend.signedIn) pc.sync.sync.syncNow()
                for (app in apps) { app.backend.signOut(); app.sync.release() }
            }
            folder.deleteRecursively()
        }
    }
}
