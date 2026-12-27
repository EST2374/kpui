package dev.kpui.examples.messenger

import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemoryVault
import dev.kpui.examples.apps.chat.Chat
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.ChatState
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.MessageState
import dev.kpui.examples.apps.chat.NewMessage
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The C5 check, with the server of [ServerChatsTest]: an app that ends and starts again, with a network and without. */
class ServerStoreTest {
    private val address = checkNotNull(System.getenv("KPUI_MATRIX_URL")) { "KPUI_MATRIX_URL is not set, see ServerSignInTest" }
    private val folder = createTempDirectory("chats").toFile()
    private val open = ArrayList<MatrixChats>()

    /** A device of somebody's: what stays on it when the app ends, and its network. */
    private inner class Phone(name: String) {
        val vault = MemoryVault()
        val files = File(folder, name)

        @Volatile
        var offline = false

        /** How often it tried in vain. */
        val refused = MutableStateFlow(0)

        fun start(): MatrixChats {
            val engine = OkHttp.create {
                config {
                    addInterceptor {
                        if (offline) {
                            refused.update { tries -> tries + 1 }
                            throw IOException("airplane mode")
                        }
                        it.proceed(it.request())
                    }
                }
            }
            val backend = Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault())
            return MatrixChats(FakeChatBackend().dates, backend, vault = vault, store = FileChatStore(files), engine = engine).also { open += it }
        }

        suspend fun signIn(user: String): MatrixChats = start().also {
            it.signIn(ChatServer("probe.test", address, password = true, browser = false), user, TEST_PASSWORD)
            it.until("the chats") { state -> state.chatsKnown }
            it.keyed()
        }
    }

    @AfterTest
    fun close() {
        open.forEach { it.close() }
        folder.deleteRecursively()
    }

    private val Chat.words get() = messages.map { it.text }

    @Test
    fun whoeverIsLetIntoAGroupWhileTheirAppIsClosedIsInAtItsNextStart() = runBlocking {
        val anna = Phone("anna").signIn(account(address, "anna"))
        val ben = Phone("ben").signIn(account(address, "ben"))
        val id = anna.newGroup("Hikers", listOf(ben.state.value.me))
        anna.chat(id, "her rights") { it.rights?.opens == true }
        anna.setOpen(id, open = true, asksFirst = true)
        val phone = Phone("dora")
        val dora = phone.signIn(account(address, "dora"))
        assertNull(dora.join(anna.state.value.chats.single().link!!))
        val person = dora.state.value.me
        dora.close()
        anna.chat(id, "her") { it.knocking.size == 1 }
        anna.addPeople(id, listOf(person))
        val again = phone.start()
        again.chat(id, "the group") { it.name == "Hikers" }
        assertEquals(emptyList(), again.state.value.invites)
        assertEquals(emptyList(), again.state.value.requests)
    }

    @Test
    fun inAirplaneModeTheChatsAreThereAndWhatIsWrittenArrivesInOrder() = runBlocking {
        val phone = Phone("anna")
        var anna = phone.signIn(account(address, "anna"))
        val ben = Phone("ben").signIn(account(address, "ben"))
        val id = anna.meet(ben)
        anna.rename("Anna Berger")
        for (n in 1..70) ben.send(id, NewMessage("Message $n"))
        anna.chat(id, "all of them") { it.last?.text == "Message 70" }
        assertEquals(70, anna.state.value.chats.single().unread)
        val key = phone.vault.saved.values.single()
        anna.close()

        phone.offline = true
        anna = phone.start()
        // They come from the file, so nothing says before that they wait for the server.
        val loading = launch { anna.state.takeWhile { !it.chatsKnown }.collect { assertFalse(it.offline) } }
        val kept = anna.until("what was kept") { it.chatsKnown && it.chats.single().last?.text == "Message 70" }
        loading.join()
        assertTrue(kept.signedIn)
        assertEquals("Anna Berger", kept.me.name)
        anna.until("that there is no network") { it.offline }
        while (anna.state.value.chats.single().older) anna.loadOlder(id)
        assertEquals((1..70).map { "Message $it" }, anna.state.value.chats.single().words)
        assertEquals(70, anna.state.value.chats.single().unread)
        anna.markRead(id, tellOthers = true)
        anna.send(id, NewMessage("First, without a network"))
        anna.send(id, NewMessage("Second"))
        anna.chat(id, "both waiting") { chat -> chat.messages.takeLast(2).all { it.state == MessageState.Sending } && chat.last?.text == "Second" }
        anna.close()

        anna = phone.start()
        val waiting = anna.chat(id, "both still waiting") { it.last?.text == "Second" }.messages.takeLast(2)
        assertEquals(listOf("First, without a network" to MessageState.Sending, "Second" to MessageState.Sending), waiting.map { it.text to it.state })
        phone.offline = false
        assertEquals(listOf("Message 70", "First, without a network", "Second"), ben.chat(id, "both") { it.messages.size == 72 && it.last?.text == "Second" }.words.takeLast(3))
        anna.chat(id, "that they were sent") { chat -> chat.messages.takeLast(2).all { it.state == MessageState.Sent } }
        anna.until("the server") { !it.offline }
        // Nothing came twice.
        assertEquals(1, ben.state.value.chats.single().words.count { it == "Second" })
        assertEquals(key, phone.vault.saved.values.single(), "the same session and the same key")
    }

    @Test
    fun nobodyReadsTheFileAndSigningOutRemovesIt() = runBlocking {
        val phone = Phone("anna")
        val anna = phone.signIn(account(address, "anna"))
        val ben = Phone("ben").signIn(account(address, "ben"))
        val id = anna.meet(ben)
        ben.send(id, NewMessage("Nobody else reads this"))
        anna.chat(id, "it") { it.last?.text == "Nobody else reads this" }
        anna.close()
        val again = phone.start()
        again.chat(id, "it") { it.last?.text == "Nobody else reads this" }
        for (file in phone.files.walk().filter { it.isFile }) {
            val bytes = file.readBytes().toString(Charsets.ISO_8859_1)
            for (word in listOf("Nobody else", id, "m.room.message")) assertFalse(word in bytes, "“$word” is in ${file.name}")
        }
        again.signOut()
        assertEquals(listOf("chats.lock"), phone.files.list()?.toList())
        assertEquals(emptyMap(), phone.vault.saved)
    }

    @Test
    fun aSecondWindowWaitsAndALostStoreNeedsANewSignIn() = runBlocking {
        val phone = Phone("anna")
        val name = account(address, "anna")
        val anna = phone.signIn(name)
        val key = anna.until("a new key") { it.keyToKeep }.recoveryKey
        val ben = Phone("ben").signIn(account(address, "ben"))
        val id = anna.meet(ben)
        ben.send(id, NewMessage("Hello"))
        anna.chat(id, "it") { it.last?.text == "Hello" }
        anna.close()
        val again: MatrixChats
        RandomAccessFile(File(phone.files, "chats.lock"), "rw").use { other ->
            // The one before may take a moment to let go.
            withTimeout(10_000) { while (runCatching { other.channel.tryLock() }.getOrNull() == null) delay(20) }
            again = phone.start()
            again.until("why there is nothing") { it.waitsFor != null && !it.chatsKnown }
        }
        again.chat(id, "it") { it.last?.text == "Hello" }
        assertNull(again.state.value.waitsFor)
        // Keys get into the backup a second after they came.
        delay(3_000)
        again.close()
        withTimeout(10_000) { while (phone.files.listFiles().orEmpty().any { it.name != "chats.lock" && !it.delete() }) delay(20) }
        // The keys were in it, and others would go on writing for them. So it is a new device from here on.
        phone.start().until("why it is signed out") { "damaged" in it.signedOutBecause.orEmpty() }
        val third = phone.signIn(name)
        assertEquals(true, third.until("that it is locked") { it.locked != null }.locked?.byKey)
        third.unlock(key.joinToString(" "))
        third.chat(id, "it") { it.last?.text == "Hello" }
        third.send(id, NewMessage("And hello again"))
        ben.chat(id, "the answer") { it.last?.text == "And hello again" }
        Unit
    }

    @Test
    fun aReadChatStaysReadThoughTheServerHearsOfItLater() = runBlocking {
        val phone = Phone("anna")
        val anna = phone.signIn(account(address, "anna"))
        val ben = Phone("ben").signIn(account(address, "ben"))
        val id = anna.meet(ben)
        ben.send(id, NewMessage("Are you there?"))
        anna.chat(id, "it") { it.unread == 1 }
        phone.offline = true
        anna.markRead(id, tellOthers = true)
        // A question for news from before can hang for half a minute, so the app may not know yet that it is offline.
        withTimeout(20_000) { phone.refused.first { it > 0 } }
        anna.chat(id, "that it is read") { it.unread == 0 }
        assertEquals(MessageState.Sent, ben.state.value.chats.single().last?.state)
        phone.offline = false
        ben.chat(id, "that it was read") { it.last?.state == MessageState.Read }
        Unit
    }
}
