package dev.kpui.examples.messenger

import dev.kpui.SettingsStore
import dev.kpui.backend.Backend
import dev.kpui.backend.DeviceInfo
import dev.kpui.backend.MemoryVault
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.Comparing
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.Locked
import dev.kpui.examples.apps.chat.NOT_THE_SAME
import dev.kpui.examples.apps.chat.NeedsPassword
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.Person
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The C4 check, with the server of [ServerChatsTest]: who can read a chat, on which device, and how a new one is let in. */
class ServerKeysTest {
    private val address = checkNotNull(System.getenv("KPUI_MATRIX_URL")) { "KPUI_MATRIX_URL is not set, see ServerSignInTest" }
    private val folder = createTempDirectory("chats").toFile()
    private val open = ArrayList<MatrixChats>()

    @AfterTest
    fun close() {
        open.forEach { it.close() }
        folder.deleteRecursively()
    }

    /** A device that gets the server's answers to [late] some milliseconds late: with `/sync` it hears of everything late, also of what it sent itself. */
    private inner class Phone(name: String, private val late: Pair<String, Long>? = null) {
        val vault = MemoryVault()
        val files = File(folder, name)
        private fun engine() = OkHttp.create {
            config {
                addInterceptor {
                    it.proceed(it.request()).also { _ -> if (late != null && late.first in it.request().url.encodedPath) Thread.sleep(late.second) }
                }
            }
        }

        fun start() = MatrixChats(
            FakeChatBackend().dates, Backend(SettingsStore.inMemory(), DeviceInfo("Test", "linux"), MemoryVault()), vault = vault, store = FileChatStore(files), engine = engine(),
        ).also { open += it }

        suspend fun signIn(user: String): MatrixChats = start().also {
            it.signIn(ChatServer("probe.test", address, password = true, browser = false), user, TEST_PASSWORD)
            it.until("the chats") { state -> state.chatsKnown }
        }
    }

    private suspend fun first(user: String) = Phone(user).signIn(user).also { it.until("a new key") { state -> state.keyToKeep } }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <S : Comparing.Step> MatrixChats.step(what: String, step: (Comparing.Step?) -> Boolean): S = until(what) { step(it.comparing?.step) }.comparing?.step as S

    private suspend fun MatrixChats.emoji() = step<Comparing.Step.Compare>("the emoji") { it is Comparing.Step.Compare }.emoji

    @Test
    fun theFirstDeviceMakesTheKeyAndASecondOneIsLetInWithIt() = runBlocking {
        val name = account(address, "anna")
        val phone = Phone("anna")
        var anna = phone.signIn(name)
        val key = anna.until("a new key") { it.keyToKeep }.recoveryKey
        assertEquals(12, key.size)
        assertNull(anna.state.value.locked)
        val ben = first(account(address, "ben"))
        val id = anna.meet(ben)
        for (n in 1..5) ben.send(id, NewMessage("Message $n"))
        anna.message(id, "Message 5")
        // Until it is kept the app asks again, at every start.
        anna.close()
        anna = phone.start()
        assertEquals(key, anna.until("the same key") { it.keyToKeep }.recoveryKey)
        anna.keyKept()
        assertFalse(anna.state.value.keyToKeep)

        val computer = Phone("computer")
        var second = computer.signIn(name)
        assertEquals(Locked(byKey = true, byDevice = true), second.until("that it is locked") { it.locked != null }.locked)
        assertFalse(second.state.value.keyToKeep)
        second.chat(id, "that they are locked") { chat -> chat.messages.size == 5 && chat.messages.all { it.unreadable } }
        // Nobody writes to a device that could be anyone's.
        ben.send(id, NewMessage("Message 6"))
        second.chat(id, "the sixth, locked") { chat -> chat.messages.size == 6 && chat.messages.all { it.unreadable } }
        assertEquals("This is not your recovery key. Look for a letter that is not right.", assertFailsWith<ChatProblem> { second.unlock("abc") }.message)
        assertFailsWith<ChatProblem> { second.unlock(first(account(address, "eve")).state.value.recoveryKey.joinToString(" ")) }
        second.unlock(key.joinToString(""))
        assertNull(second.state.value.locked)
        assertEquals(key, second.state.value.recoveryKey)
        assertEquals((1..6).map { "Message $it" }, second.chat(id, "all six") { chat -> chat.messages.none { it.unreadable } }.messages.map { it.text })
        ben.send(id, NewMessage("Message 7"))
        second.message(id, "Message 7")
        second.send(id, NewMessage("From the computer"))
        for (one in listOf(anna, ben)) one.message(id, "From the computer")
        second.close()
        second = computer.start()
        second.message(id, "From the computer")
        assertNull(second.state.value.locked)
        assertEquals(key, second.until("the key") { it.recoveryKey.isNotEmpty() }.recoveryKey)
        Unit
    }

    @Test
    fun twoDevicesCompareEmoji() = runBlocking {
        val name = account(address, "anna")
        val anna = first(name)
        val ben = first(account(address, "ben"))
        val id = anna.meet(ben)
        ben.send(id, NewMessage("Old news"))
        anna.message(id, "Old news")
        val second = Phone("computer").signIn(name)
        second.until("that it is locked") { it.locked?.byDevice == true }

        second.compare(null)
        assertNull(anna.until("the question") { it.comparing?.step == Comparing.Step.Asked }.comparing?.with)
        anna.acceptComparing()
        val emoji = anna.emoji()
        assertEquals(7, emoji.size)
        assertEquals(emoji, second.emoji())
        val there = async { second.emojiMatch() }
        assertTrue(anna.emojiMatch())
        assertTrue(there.await())
        assertNull(second.until("that it is let in") { it.locked == null }.comparing)
        second.message(id, "Old news")
        Unit
    }

    @Test
    fun aDeviceThatSignsInWhileTheListIsOnItsWayIsLetInToo() = runBlocking {
        val name = account(address, "anna")
        val anna = Phone("phone", late = "/keys/query" to 3_000L).signIn(name)
        anna.until("a new key") { it.keyToKeep }
        val second = Phone("computer").signIn(name)
        second.until("that it is locked") { it.locked?.byDevice == true }
        second.compare(null)
        anna.until("the question") { it.comparing?.step == Comparing.Step.Asked }
        anna.acceptComparing()
        assertEquals(anna.emoji(), second.emoji())
        val there = async { second.emojiMatch() }
        assertTrue(anna.emojiMatch())
        assertTrue(there.await())
        second.until("that it is let in") { it.locked == null }
        Unit
    }

    @Test
    fun twoPeopleCompareEmojiAndNoticeWhenTheyDiffer() = runBlocking {
        val anna = first(account(address, "anna"))
        val benAddress = account(address, "ben")
        val ben = first(benAddress)
        val id = anna.meet(ben)
        val toBen = anna.chat(id, "Ben") { it.people.isNotEmpty() }.people.single()
        val toAnna = ben.chat(id, "Anna") { it.people.isNotEmpty() }.people.single()

        anna.compare(toBen)
        assertEquals(toAnna, ben.until("the question") { it.comparing?.step == Comparing.Step.Asked }.comparing?.with)
        ben.acceptComparing()
        assertEquals(anna.emoji(), ben.emoji())
        ben.emojiDiffer()
        for (one in listOf(anna, ben)) assertEquals(NOT_THE_SAME, one.step<Comparing.Step.Failed>("the warning") { it is Comparing.Step.Failed }.why)
        assertEquals(emptySet(), anna.state.value.checked)
        for (one in listOf(anna, ben)) one.stopComparing()

        ben.compare(toAnna)
        anna.until("the question") { it.comparing?.step == Comparing.Step.Asked }
        anna.acceptComparing()
        assertEquals(anna.emoji(), ben.emoji())
        val there = async { ben.emojiMatch() }
        assertTrue(anna.emojiMatch())
        assertTrue(there.await())
        anna.until("that Ben is checked") { it.checked == setOf(toBen.address) }
        ben.until("that Anna is checked") { it.checked == setOf(toAnna.address) }

        // Nothing of this is a message.
        anna.send(id, NewMessage("Now I know"))
        assertEquals(listOf("Now I know"), ben.chat(id, "it") { it.messages.isNotEmpty() }.messages.map { it.text })
        // Stopped by one is stopped for both.
        anna.compare(toBen)
        ben.until("the question") { it.comparing?.step == Comparing.Step.Asked }
        ben.stopComparing()
        assertTrue("has stopped it" in anna.step<Comparing.Step.Failed>("that Ben stopped") { it is Comparing.Step.Failed }.why)
        assertNull(ben.state.value.comparing)
    }

    @Test
    fun aSlowPhoneComparesTooAndDoesNotAskAgainAfterAStart() = runBlocking {
        val anna = first(account(address, "anna"))
        val name = account(address, "ben")
        val phone = Phone("slow", late = "/sync" to 5_000L)
        val ben = phone.signIn(name)
        ben.keyed()
        val id = anna.meet(ben)
        anna.compare(anna.chat(id, "Ben") { it.people.isNotEmpty() }.people.single())
        ben.until("the question") { it.comparing?.step == Comparing.Step.Asked }
        ben.acceptComparing()
        assertEquals(anna.emoji(), ben.emoji())
        val there = async { anna.emojiMatch() }
        assertTrue(ben.emojiMatch())
        assertTrue(there.await())
        ben.close()
        val again = phone.start()
        val asked = async { withTimeoutOrNull(6_000) { again.state.first { it.comparing != null } } }
        again.until("that Anna is checked") { it.checked.isNotEmpty() }
        assertNull(asked.await()?.comparing)
    }

    @Test
    fun whoeverLostEverythingGetsANewKeyWithThePassword() = runBlocking {
        val name = account(address, "anna")
        val anna = first(name)
        val old = anna.state.value.recoveryKey
        val ben = first(account(address, "ben"))
        val id = anna.meet(ben)
        ben.send(id, NewMessage("Before"))
        anna.message(id, "Before")
        // At once: the key of the message must get into the backup first.
        anna.signOut()

        val second = Phone("new").signIn(name)
        second.until("that it is locked") { it.locked != null }
        assertFailsWith<NeedsPassword> { second.newKey(null) }
        assertEquals("The password is wrong.", assertFailsWith<ChatProblem> { second.newKey("wrong") }.message)
        // So far nothing has changed: the old key still counts.
        val third = Phone("third").signIn(name)
        third.until("that it is locked") { it.locked != null }
        third.unlock(old.joinToString(" "))
        third.message(id, "Before")

        second.newKey(TEST_PASSWORD)
        val now = second.until("the new key") { it.keyToKeep }
        assertNull(now.locked)
        assertNotEquals(old, now.recoveryKey)
        ben.send(id, NewMessage("After"))
        second.message(id, "After")
        // The other device has to be let in again, and forgets the old key.
        assertEquals(emptyList(), third.until("that it is locked") { it.locked != null }.recoveryKey)
        third.unlock(now.recoveryKey.joinToString(" "))
        third.message(id, "After")
        Unit
    }

    @Test
    fun aGroupReadsWhatIsWrittenBeforeSomebodySaysYes() = runBlocking {
        val anna = first(account(address, "anna"))
        val ben = first(account(address, "ben"))
        val cleo = first(account(address, "cleo"))
        val id = anna.newGroup("Hikers", listOf<Person>(ben.state.value.me, cleo.state.value.me))
        anna.send(id, NewMessage("Welcome"))
        anna.message(id, "Welcome")
        for (one in listOf(ben, cleo)) {
            one.accept(one.until("the invite") { it.invites.isNotEmpty() }.invites.single())
            assertTrue(one.chat(id, "the welcome") { chat -> chat.messages.any { it.text == "Welcome" } }.private)
        }
        cleo.send(id, NewMessage("Thanks"))
        for (one in listOf(anna, ben)) one.message(id, "Thanks")
        Unit
    }
}
