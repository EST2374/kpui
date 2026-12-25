package dev.kpui.examples.messenger

import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemoryVault
import dev.kpui.examples.apps.chat.Chat
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.ChatState
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.Message
import dev.kpui.examples.apps.chat.MessageState
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.Person
import dev.kpui.examples.apps.chat.Reaction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The C3 check: people write to each other through a real server, each on a device of their own.
 * The server is the one that [ServerSignInTest] calls `KPUI_MATRIX_URL`, where anybody can make an
 * account; each test makes its own, so that nothing is left over from the one before.
 */
class ServerChatsTest {
    private val address = checkNotNull(System.getenv("KPUI_MATRIX_URL")) { "KPUI_MATRIX_URL is not set, see ServerSignInTest" }
    private val open = ArrayList<MatrixChats>()

    @AfterTest
    fun close() = open.forEach { it.close() }

    private fun chats(vault: MemoryVault = MemoryVault()) =
        MatrixChats(FakeChatBackend().dates, Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault()), vault = vault).also { open += it }

    private suspend fun signedIn(user: String, vault: MemoryVault = MemoryVault()): MatrixChats {
        val chats = chats(vault)
        chats.signIn(ChatServer("probe.test", address, password = true, browser = false), user, TEST_PASSWORD)
        chats.until("the chats") { it.chatsKnown }
        return chats
    }

    private suspend fun MatrixChats.until(what: String, condition: (ChatState) -> Boolean): ChatState =
        withTimeoutOrNull(20_000) { state.first(condition) } ?: error("${state.value.me.address} never saw $what: ${state.value}")

    private suspend fun MatrixChats.chat(id: String, what: String, condition: (Chat) -> Boolean): Chat =
        until(what) { state -> state.chats.firstOrNull { it.id == id }?.let(condition) == true }.chats.first { it.id == id }

    private suspend fun MatrixChats.message(chat: String, text: String): Message =
        chat(chat, "“$text”") { it.messages.any { message -> message.text == text && message.isOut } }.messages.last { it.text == text }

    /** A chat of [this] with [other], who said yes. */
    private suspend fun MatrixChats.meet(other: MatrixChats): String {
        val id = chatWith(other.state.value.me)
        other.accept(other.until("the invite") { state -> state.invites.any { it.id == id } }.invites.first { it.id == id })
        return id
    }

    @Test
    fun twoPeopleWriteToEachOther() = runBlocking {
        val anna = signedIn(account(address, "anna"))
        val ben = signedIn(account(address, "ben"))
        anna.rename("Anna Berger")
        ben.rename("Ben Okafor")

        // By the address alone, as nobody knows anybody yet.
        val found = anna.findPeople(ben.state.value.me.address.substringBefore(':')).single()
        assertEquals("Ben Okafor" to ben.state.value.me.address, found.name to found.address)
        val id = anna.chatWith(found)
        val invite = ben.until("the invite") { it.invites.isNotEmpty() }.invites.single()
        assertEquals(Triple(id, "Anna Berger", null), Triple(invite.id, invite.from.name, invite.group))
        assertEquals(id, ben.accept(invite))
        assertEquals(emptyList(), ben.until("no invite any more") { it.invites.isEmpty() }.invites)

        val here = ben.chat(id, "the chat") { it.people.isNotEmpty() }
        assertEquals("Anna Berger", here.name)
        assertFalse(here.group)
        assertFalse(here.private, "nothing is encrypted yet, and the app must not say so")
        assertEquals(id, ben.chatWith(here.people.single()), "there is one already")

        // Written, on its way, there, counted, read.
        anna.send(id, NewMessage("Hello Ben"))
        val hello = ben.message(id, "Hello Ben")
        assertFalse(hello.mine)
        assertNull(hello.sender, "in a chat of two the name is above it")
        assertEquals(1, ben.chat(id, "one unread") { it.unread == 1 }.unread)
        assertEquals(MessageState.Sent, anna.message(id, "Hello Ben").state)
        ben.markRead(id, tellOthers = true)
        assertEquals(0, ben.state.value.chats.first { it.id == id }.unread, "at once")
        anna.chat(id, "the second tick") { it.last?.state == MessageState.Read }
        assertEquals(0, ben.state.value.chats.first { it.id == id }.unread)

        ben.setTyping(id, true)
        anna.chat(id, "Ben typing") { it.typing }
        ben.setTyping(id, false)
        anna.chat(id, "Ben having stopped") { !it.typing }

        // An answer, a change, an emoji, a deletion: each seen on the other side.
        ben.send(id, NewMessage("Hello Anna", replyTo = hello.id))
        val answer = anna.message(id, "Hello Anna")
        assertEquals(hello.id, answer.replyTo)
        assertEquals(1, anna.chat(id, "one unread") { it.unread == 1 }.unread)
        ben.edit(id, ben.message(id, "Hello Anna").id, "Hello dear Anna")
        assertTrue(anna.message(id, "Hello dear Anna").edited)
        assertEquals(2, anna.state.value.chats.first { it.id == id }.messages.size, "a change is no message")
        anna.react(id, answer.id, "👍")
        ben.chat(id, "the thumb") { it.last?.reactions == listOf(Reaction("👍", 1)) }
        anna.react(id, answer.id, "❤️")
        ben.chat(id, "the heart instead") { it.last?.reactions == listOf(Reaction("❤️", 1)) }
        assertEquals(listOf(Reaction("❤️", 1, mine = true)), anna.chat(id, "her heart") { it.last?.reactions?.singleOrNull()?.emoji == "❤️" }.last?.reactions)
        anna.react(id, answer.id, "❤️")
        ben.chat(id, "no emoji") { it.last?.reactions?.isEmpty() == true }
        // Faster than the server's news of the tap before.
        repeat(3) { anna.react(id, answer.id, "👍") }
        ben.chat(id, "the thumb after three taps") { it.last?.reactions == listOf(Reaction("👍", 1)) }
        ben.delete(id, answer.id)
        assertEquals("This message was deleted", anna.chat(id, "the gap") { it.last?.deleted == true }.last?.summary)

        // Without telling the other: the ticks stay as they are, the count goes.
        anna.send(id, NewMessage("Are you there?"))
        ben.chat(id, "one unread") { it.unread == 1 }
        ben.markRead(id, tellOthers = false)
        ben.send(id, NewMessage("on another matter"))
        anna.message(id, "on another matter")

        anna.setMuted(id, true)
        anna.chat(id, "quiet") { it.muted }
        anna.setMuted(id, false)
        anna.chat(id, "sound") { !it.muted }

        anna.leave(id)
        assertEquals(emptyList(), anna.state.value.chats)
        assertEquals("Anna Berger", ben.chat(id, "still the name") { true }.name)
    }

    @Test
    fun aLongChatComesFromItsEndAndOlderMessagesWhenAskedFor() = runBlocking {
        val vault = MemoryVault()
        val anna = signedIn(account(address, "anna"))
        val name = account(address, "ben")
        val ben = signedIn(name, vault)
        val id = anna.meet(ben)
        for (n in 1..150) anna.send(id, NewMessage("Message $n"))
        ben.message(id, "Message 150")
        ben.close()

        // The app starts again, with nothing but the session.
        val again = chats(vault)
        val end = again.until("the chats") { state -> state.chatsKnown && state.chats.all { it.last != null } }.chats.single()
        assertEquals("Message 150", end.last?.text)
        assertTrue(end.older)
        assertTrue(end.messages.size < 150, "only the end, not ${end.messages.size}")
        again.chat(id, "how many the server says are unread") { it.unread == 150 }
        var rounds = 0
        while (again.state.value.chats.single().older && rounds++ < 20) {
            val before = again.state.value.chats.single().messages.size
            again.loadOlder(id)
            again.chat(id, "more than $before") { it.messages.size > before || !it.older }
        }
        val all = again.state.value.chats.single()
        assertFalse(all.older)
        assertEquals((1..150).map { "Message $it" }, all.messages.map { it.text })
        assertEquals(150, all.unread)
    }

    @Test
    fun aGroupNamesWhoWrites() = runBlocking {
        val anna = signedIn(account(address, "anna"))
        val ben = signedIn(account(address, "ben"))
        val cleo = signedIn(account(address, "cleo"))
        for ((chats, name) in listOf(anna to "Anna", ben to "Ben", cleo to "Cleo")) chats.rename(name)
        val id = anna.newGroup("Hikers", listOf(ben.state.value.me, cleo.state.value.me))
        val asked = ben.until("the invite") { it.invites.isNotEmpty() }.invites.single()
        assertEquals("Hikers" to "Anna", asked.group to asked.from.name)
        ben.accept(asked)
        cleo.decline(cleo.until("the invite") { it.invites.isNotEmpty() }.invites.single())
        assertEquals(emptyList(), cleo.state.value.invites)
        assertEquals(emptyList(), cleo.state.value.chats)

        ben.send(id, NewMessage("Who has a map?"))
        val group = anna.chat(id, "the question") { it.last?.text == "Who has a map?" }
        assertTrue(group.group)
        assertEquals("Hikers", group.name)
        assertEquals("Ben", group.last?.sender?.name)
        assertEquals(listOf("Ben"), anna.chat(id, "who came") { it.people.isNotEmpty() }.people.map(Person::name))
        // The newest first.
        val two = anna.chatWith(cleo.state.value.me)
        anna.until("the new one on top") { state -> state.chats.map { it.id } == listOf(two, id) }
        anna.send(id, NewMessage("I have"))
        anna.until("the group on top") { it.chats.first().id == id }
        ben.leave(id)
        anna.chat(id, "nobody else") { it.people.isEmpty() }
        assertEquals("Ben", anna.state.value.chats.first { it.id == id }.messages.first().sender?.name, "it is still his message")
    }

    @Test
    fun aPauseMissesNothing() = runBlocking {
        val anna = signedIn(account(address, "anna"))
        val ben = signedIn(account(address, "ben"))
        val id = anna.meet(ben)
        anna.send(id, NewMessage("before"))
        ben.message(id, "before")
        ben.pause()
        for (n in 1..80) anna.send(id, NewMessage("Message $n"))
        anna.message(id, "Message 80")
        assertEquals("before", ben.state.value.chats.single().last?.text)
        ben.resume()
        ben.message(id, "Message 80")
        while (ben.state.value.chats.single().older) ben.loadOlder(id)
        assertEquals(listOf("before") + (1..80).map { "Message $it" }, ben.state.value.chats.single().messages.map { it.text })
    }
}
