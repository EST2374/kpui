package dev.kpui.examples.messenger

import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemoryVault
import dev.kpui.examples.apps.chat.Chat
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.Message
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.Poll
import dev.kpui.examples.apps.chat.PollOption
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The polls of C13, with the Matrix server of [ServerSignInTest]. */
class ServerPollsTest {
    private val address = checkNotNull(System.getenv("KPUI_MATRIX_URL")) { "KPUI_MATRIX_URL is not set, see ServerSignInTest" }
    private val folder = createTempDirectory("chats").toFile()
    private val open = ArrayList<MatrixChats>()

    @AfterTest
    fun close() {
        open.forEach { it.close() }
        folder.deleteRecursively()
    }

    private fun device(vault: MemoryVault, files: String): MatrixChats {
        val backend = Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault())
        return MatrixChats(FakeChatBackend().dates, backend, vault = vault, store = FileChatStore(File(folder, files))).also { open += it }
    }

    private suspend fun signedIn(name: String, vault: MemoryVault = MemoryVault()): MatrixChats = device(vault, name).also {
        it.signIn(ChatServer("probe.test", address, password = true, browser = false), account(address, name), TEST_PASSWORD)
        it.until("the chats") { state -> state.chatsKnown }
        it.keyed()
    }

    private fun Chat.asked(): Message = messages.last { it.poll != null }

    private suspend fun MatrixChats.poll(id: String, what: String, condition: (Poll) -> Boolean): Message =
        chat(id, what) { chat -> chat.messages.any { it.poll != null && it.isOut } && condition(chat.asked().poll!!) }.asked()

    private fun Poll.votes() = options.map { it.votes }

    @Test
    fun everybodyVotesAndSeesTheSame() = runBlocking<Unit> {
        val vault = MemoryVault()
        val anna = signedIn("anna", vault)
        val ben = signedIn("ben")
        val cleo = signedIn("cleo")
        val id = anna.newGroup("Hikers", listOf(ben.state.value.me, cleo.state.value.me))
        for (one in listOf(ben, cleo)) one.accept(one.until("the invite") { it.invites.isNotEmpty() }.invites.single())
        anna.chat(id, "both") { it.people.size == 2 }

        anna.send(id, NewMessage("", poll = Poll("Which day?", listOf(PollOption("Saturday"), PollOption("Sunday")))))
        val hers = anna.poll(id, "her poll") { true }
        val his = ben.poll(id, "the poll") { true }
        assertEquals(hers.id, his.id)
        assertEquals("Which day?" to listOf("Saturday", "Sunday"), his.poll!!.question to his.poll!!.options.map { it.text })
        assertEquals(1, ben.state.value.chats.single().unread)

        ben.vote(id, his.id, 0)
        assertEquals(listOf(true, false), ben.state.value.chats.single().asked().poll!!.options.map { it.mine }, "at once")
        cleo.poll(id, "the poll") { true }
        cleo.vote(id, his.id, 0)
        anna.vote(id, his.id, 1)
        for (one in listOf(anna, ben, cleo)) one.poll(id, "three votes") { it.votes() == listOf(2, 1) }
        cleo.vote(id, his.id, 1)
        for (one in listOf(anna, ben, cleo)) one.poll(id, "her other vote") { it.votes() == listOf(1, 2) }
        cleo.vote(id, his.id, 1)
        for (one in listOf(anna, ben, cleo)) one.poll(id, "her vote taken back") { it.votes() == listOf(1, 1) }
        assertEquals(1, anna.state.value.chats.single().messages.size, "votes are no messages")

        // It is all still there after a start, and in what is saved.
        anna.close()
        val later = device(vault, "anna")
        later.poll(id, "the votes that were kept") { it.votes() == listOf(1, 1) }
        assertEquals(listOf(1, 1), later.wholeChat(id).asked().poll!!.votes())

        // Ben can't end it, whatever his app says.
        ben.endPoll(id, his.id)
        ben.send(id, NewMessage("Is it over?"))
        later.message(id, "Is it over?")
        assertFalse(later.state.value.chats.single().messages.first { it.id == his.id }.poll!!.ended)
        later.endPoll(id, his.id)
        assertTrue(later.state.value.chats.single().messages.first { it.id == his.id }.poll!!.ended)
        for (one in listOf(ben, cleo)) {
            val over = one.chat(id, "the end") { chat -> chat.messages.first { it.id == his.id }.poll!!.ended }
            assertEquals(1, over.notes.count { "ended the poll “Which day?”" in it.text })
        }
        ben.vote(id, his.id, 1)
        assertEquals(listOf(1, 1), ben.state.value.chats.single().messages.first { it.id == his.id }.poll!!.votes())
    }

    /** What another messenger sends, in a chat that is not encrypted: the server has to be asked for it. */
    @Test
    fun aPollFromAnotherMessengerIsRead() = runBlocking<Unit> {
        val anna = signedIn("anna")
        val user = account(address, "ben")
        val login = call("POST", "login", """{"type":"m.login.password","identifier":{"type":"m.id.user","user":"$user"},"password":"$TEST_PASSWORD"}""")
        val token = login.part("access_token")
        val room = call("POST", "createRoom", """{"name":"Party","invite":["${anna.state.value.me.address}"]}""", token).part("room_id")
        anna.accept(anna.until("the invite") { it.invites.isNotEmpty() }.invites.single())
        val poll = call(
            "PUT", "rooms/$room/send/org.matrix.msc3381.poll.start/1",
            """{"org.matrix.msc1767.text":"What?\n1. Pizza\n2. Poutine","org.matrix.msc3381.poll.start":{"kind":"org.matrix.msc3381.poll.undisclosed","max_selections":2,
               "question":{"org.matrix.msc1767.text":"What?"},"answers":[{"id":"pizza","org.matrix.msc1767.text":"Pizza"},{"id":"poutine","org.matrix.msc1767.text":"Poutine"}]}}""",
            token,
        ).part("event_id")
        val about = """"m.relates_to":{"rel_type":"m.reference","event_id":"$poll"}"""
        call("PUT", "rooms/$room/send/org.matrix.msc3381.poll.response/2", """{$about,"org.matrix.msc3381.poll.response":{"answers":["poutine"]}}""", token)
        val shown = anna.poll(room, "the poll") { it.votes() == listOf(0, 1) }.poll!!
        assertEquals(listOf(true, false), listOf(shown.secret, shown.showsVotes))
        anna.vote(room, poll, 0)
        anna.vote(room, poll, 1)
        anna.poll(room, "both her answers") { it.votes() == listOf(1, 2) }
        call("PUT", "rooms/$room/send/org.matrix.msc3381.poll.end/3", """{$about,"org.matrix.msc1767.text":"Over","org.matrix.msc3381.poll.end":{}}""", token)
        assertEquals(listOf("Poutine"), anna.poll(room, "the end") { it.ended }.poll!!.winners.map { it.text })
    }

    private fun String.part(name: String) = Regex("\"$name\"\\s*:\\s*\"([^\"]+)\"").find(this)!!.groupValues[1]

    private fun call(method: String, path: String, body: String, token: String? = null): String = (URI("$address/_matrix/client/v3/$path").toURL().openConnection() as HttpURLConnection).run {
        requestMethod = method
        doOutput = true
        token?.let { setRequestProperty("Authorization", "Bearer $it") }
        outputStream.use { it.write(body.encodeToByteArray()) }
        check(responseCode == 200) { "$path: $responseCode ${errorStream?.reader()?.readText()}" }
        inputStream.reader().readText()
    }
}
