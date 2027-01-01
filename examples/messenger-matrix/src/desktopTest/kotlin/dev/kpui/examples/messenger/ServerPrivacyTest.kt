package dev.kpui.examples.messenger

import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemoryVault
import dev.kpui.examples.apps.chat.AboutServer
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.NeedsPassword
import dev.kpui.examples.apps.chat.NewMessage
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.runBlocking
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The C10 check, with the servers of [ServerSignInTest]: what a user takes away again, and whom the app asks meanwhile. */
class ServerPrivacyTest {
    private fun named(name: String) = checkNotNull(System.getenv(name)) { "$name is not set, see ServerSignInTest" }

    private val address = named("KPUI_MATRIX_URL")
    private val open = ArrayList<MatrixChats>()

    /** The names of all servers that any device here asked anything. */
    private val hosts: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @AfterTest
    fun close() = open.forEach { it.close() }

    private fun device(kpui: Backend = Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault())): MatrixChats {
        val engine = OkHttp.create {
            config {
                addInterceptor {
                    hosts += it.request().url.host
                    it.proceed(it.request())
                }
            }
        }
        return MatrixChats(FakeChatBackend().dates, kpui, vault = MemoryVault(), engine = engine).also { open += it }
    }

    private suspend fun signedIn(user: String): MatrixChats = device().also {
        it.signIn(ChatServer("probe.test", address, password = true, browser = false), user, TEST_PASSWORD)
        it.until("the chats") { state -> state.chatsKnown }
        it.keyed()
    }

    @Test
    fun aWholeChatIsReadAndOnlyTheUsersServerIsAsked() = runBlocking {
        val anna = signedIn(account(address, "anna"))
        val ben = signedIn(account(address, "ben"))
        val id = anna.meet(ben)
        val words = (1..70).map { "Message $it" }
        for (word in words) ben.send(id, NewMessage(word))
        ben.message(id, words.last())
        anna.message(id, words.last())
        val whole = anna.wholeChat(id)
        assertEquals(words, whole.messages.map { it.text })
        assertFalse(whole.older)
        assertEquals(words, ben.wholeChat(id).messages.map { it.text })
        assertTrue(ben.wholeChat(id).messages.all { it.mine })
        // Nobody answers for this name, so there is nothing to say.
        assertEquals(AboutServer(), anna.aboutServer())
        assertEquals(setOf(URI(address).host, "probe.test"), hosts)
        assertEquals(hosts, anna.state.value.contacted.map { it.server }.toSet(), "the page says so")
    }

    @Test
    fun anotherDeviceIsSignedOutAndTheAccountIsDeleted() = runBlocking {
        val name = account(address, "anna")
        val phone = signedIn(name)
        val computer = signedIn(name)
        val ben = signedIn(account(address, "ben"))
        val id = phone.meet(ben)
        phone.send(id, NewMessage("Before I go"))
        ben.message(id, "Before I go")

        phone.loadDevices()
        val other = phone.state.value.devices.single()
        assertFailsWith<NeedsPassword> { phone.signOutDevice(other) }
        assertEquals("The password is wrong.", assertFailsWith<ChatProblem> { phone.signOutDevice(other, "not this one") }.message)
        phone.signOutDevice(other, TEST_PASSWORD)
        assertEquals(emptyList(), phone.state.value.devices)
        assertFalse(computer.until("that it is signed out") { it.signedOutBecause != null }.signedIn)

        assertFailsWith<NeedsPassword> { phone.deleteAccount() }
        assertTrue(phone.state.value.signedIn)
        phone.deleteAccount(TEST_PASSWORD)
        assertEquals("Your account on probe.test is deleted.", phone.state.value.signedOutBecause)
        assertEquals("Before I go", ben.chat(id, "that nobody else is there") { it.closed != null }.messages.single().text, "it stays with whom it was written to")
        val again = assertFailsWith<ChatProblem> { signedIn(name) }
        assertTrue(again.message in setOf("This account no longer exists.", "The name or the password is wrong."), again.message)
    }

    @Test
    fun aKpuiAccountProvesItWithoutAQuestion() = runBlocking<Unit> {
        val url = named("KPUI_BACKEND_URL")
        val owner = Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault())
        assertTrue(owner.signIn(url, named("KPUI_BACKEND_USER"), named("KPUI_BACKEND_PASSWORD")), owner.signInError)
        val name = "anna${System.nanoTime() % 100_000_000}"
        val account = Backend(SettingsStore.inMemory(), DeviceInfo("Phone", "android"), MemoryVault())
        assertTrue(account.register(url, owner.invite().token, name, "Anna", TEST_PASSWORD), account.signInError)
        owner.signOut()

        val phone = device(account)
        phone.signIn()
        phone.until("the chats") { it.chatsKnown }
        val key = phone.keyed().recoveryKey
        val computer = device(account)
        computer.signIn()
        computer.until("that it is locked") { it.locked != null }
        phone.loadDevices()
        phone.signOutDevice(phone.state.value.devices.single())
        assertFalse(computer.until("that it is signed out") { it.signedOutBecause != null }.signedIn)

        // Whoever lost the key gets a new one, without a page in a browser.
        val tablet = device(account)
        tablet.signIn()
        tablet.until("that it is locked") { it.locked != null }
        tablet.newKey()
        val new = tablet.until("the new key") { it.locked == null && it.keyToKeep }.recoveryKey
        assertTrue(new.isNotEmpty() && new != key)

        tablet.deleteAccount()
        assertFalse(tablet.state.value.signedIn)
        // The kpui account is still there, but its chats are over.
        assertFailsWith<ChatProblem> { device(account).signIn() }
        assertTrue(account.signedIn)
        account.signOut()
    }
}
