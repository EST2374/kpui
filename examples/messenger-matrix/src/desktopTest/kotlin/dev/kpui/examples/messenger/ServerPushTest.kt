package dev.kpui.examples.messenger

import com.sun.net.httpserver.HttpServer
import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemoryVault
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.NewMessage
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The C8 check, with the server of [ServerChatsTest]: the server wakes an app that has stopped
 * asking for news. This test is the push server, which [ServerSignInTest]'s container can reach.
 */
class ServerPushTest {
    private val address = checkNotNull(System.getenv("KPUI_MATRIX_URL")) { "KPUI_MATRIX_URL is not set, see ServerSignInTest" }
    private val folder = createTempDirectory("chats").toFile()
    private val open = ArrayList<MatrixChats>()

    /** What the push server got from the chat server. */
    private val pushed = LinkedBlockingQueue<String>()
    private var gateway = """{"unifiedpush":{"gateway":"matrix"}}"""
    private val pushServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { call ->
            val body = call.requestBody.readBytes().decodeToString()
            val answer = if (call.requestMethod == "GET") gateway else """{"rejected":[]}""".also { pushed += body }
            call.responseHeaders.add("Content-Type", "application/json")
            call.sendResponseHeaders(200, answer.length.toLong())
            call.responseBody.use { it.write(answer.encodeToByteArray()) }
        }
        start()
    }
    private val endpoint = "http://127.0.0.1:${pushServer.address.port}/upAnna?up=1"

    @AfterTest
    fun close() {
        open.forEach { it.close() }
        pushServer.stop(0)
        folder.deleteRecursively()
    }

    private inner class Phone(private val name: String) {
        val vault = MemoryVault()

        fun start() = MatrixChats(
            FakeChatBackend().dates, Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault()), vault = vault, store = FileChatStore(File(folder, name)),
        ).also { open += it }

        suspend fun signIn(): MatrixChats = start().also {
            it.signIn(ChatServer("probe.test", address, password = true, browser = false), account(address, name), TEST_PASSWORD)
            it.until("the chats") { state -> state.chatsKnown }
            it.keyed()
        }
    }

    private fun push(): String? = pushed.poll(10, TimeUnit.SECONDS)

    @Test
    fun aMessageWakesAClosedAppAndAnAnswerGoesOutWithoutOpeningIt() = runBlocking {
        val phone = Phone("anna")
        var anna = phone.signIn()
        val ben = Phone("ben").signIn()
        val id = anna.meet(ben)
        ben.send(id, NewMessage("Before"))
        anna.message(id, "Before")
        anna.pushTo(endpoint)
        anna.pause()

        ben.send(id, NewMessage("Are you there?"))
        val body = assertNotNull(push(), "the server said nothing")
        assertTrue(id in body, body)
        for (secret in listOf("Are you there", ben.state.value.me.address, ben.state.value.me.name)) assertFalse(secret in body, body)
        assertEquals("Before", anna.state.value.chats.single().last?.text)
        assertTrue(anna.catchUp())
        assertEquals("Are you there?", anna.state.value.chats.single().last?.text)
        assertEquals(2, anna.state.value.chats.single().unread)

        // The phone has ended the app, and the push starts it.
        anna.close()
        ben.send(id, NewMessage("Hello?"))
        assertNotNull(push())
        anna = phone.start().also { it.pause() }
        assertTrue(anna.catchUp())
        assertEquals(listOf("Before", "Are you there?", "Hello?"), anna.state.value.chats.single().messages.map { it.text })
        anna.send(id, NewMessage("Yes"))
        anna.resume()
        assertTrue(anna.sent())
        anna.pause()
        ben.message(id, "Yes")
        Unit
    }

    @Test
    fun theServerSaysNothingAnyMoreOnceItShouldNot() = runBlocking {
        val anna = Phone("anna").signIn()
        val ben = Phone("ben").signIn()
        val id = anna.meet(ben)
        anna.pushTo(endpoint)
        anna.pause()
        ben.send(id, NewMessage("One"))
        assertNotNull(push())
        anna.pushTo(null)
        pushed.clear()
        ben.send(id, NewMessage("Two"))
        ben.message(id, "Two")
        delay(3_000)
        assertNull(pushed.poll())
        anna.pushTo(endpoint)
        ben.send(id, NewMessage("Three"))
        assertNotNull(push())
        anna.signOut()
        pushed.clear()
        ben.send(id, NewMessage("Four"))
        ben.message(id, "Four")
        delay(3_000)
        assertNull(pushed.poll())
        assertFalse(anna.catchUp(), "nobody is signed in")
    }

    @Test
    fun aPushServerThatDoesNotTakeMatrixIsNotUsed() = runBlocking {
        val anna = Phone("anna").signIn()
        for (says in listOf("{}", "It works!", """{"unifiedpush":{"version":1}}""")) {
            gateway = says
            assertFailsWith<ChatProblem> { anna.pushTo(endpoint) }
        }
        assertFailsWith<ChatProblem> { anna.pushTo("http://push.example.org/upAnna") }
        Unit
    }
}
