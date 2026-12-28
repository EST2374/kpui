package dev.kpui.examples.apps

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Notification
import dev.kpui.NotificationResponse
import dev.kpui.NotificationStyle
import dev.kpui.RecordedNotifications
import dev.kpui.SettingsStore
import dev.kpui.examples.apps.chat.Chat
import dev.kpui.examples.apps.chat.ChatBackend
import dev.kpui.examples.apps.chat.ChatNotifier
import dev.kpui.examples.apps.chat.ChatState
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.Invite
import dev.kpui.examples.apps.chat.Message
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.Person
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the user is told of the chats while the app is closed (MESSENGER-ROADMAP C8). */
@OptIn(ExperimentalKpuiApi::class)
class ChatNotifierTest {
    private val now = MutableStateFlow(ChatState(signedIn = true))
    private val sent = ArrayList<String>()
    private val read = ArrayList<Pair<String, Boolean>>()
    private val server = object : ChatBackend by FakeChatBackend() {
        override val state = now
        override fun send(chatId: String, message: NewMessage) {
            sent += "$chatId: ${message.text}"
            write(chatId, message.text, mine = true)
        }

        override fun markRead(chatId: String, tellOthers: Boolean) {
            read += chatId to tellOthers
            change(chatId) { it.copy(unread = 0) }
        }
    }
    private val settings = SettingsStore.inMemory()
    private val notifications = RecordedNotifications()
    private var notifier = ChatNotifier(server, notifications, settings)
    private var time = 1_000L

    private fun change(chat: String, change: (Chat) -> Chat) {
        now.value = now.value.copy(chats = now.value.chats.map { if (it.id == chat) change(it) else it })
    }

    private fun write(chat: String, text: String, mine: Boolean = false, by: Person? = null, unreadable: Boolean = false) {
        time += 1_000
        change(chat) { it.copy(messages = it.messages + Message("m$time", text, mine, time, sender = by, unreadable = unreadable), unread = if (mine) it.unread else it.unread + 1) }
    }

    private fun chats(vararg names: String) {
        now.value = now.value.copy(chats = names.map { Chat(it, it, 0f, emptyList()) })
    }

    private fun told(chat: String): Notification? = notifications[ChatNotifier.idOf(chat)]
    private val Notification.lines get() = (style as NotificationStyle.Conversation).messages.map { "${it.sender ?: "You"}: ${it.text}" }

    @Test
    fun eachChatTellsOfItsNewMessagesUntilTheyAreRead() {
        chats("Maya", "Tom")
        write("Maya", "Hi")
        write("Maya", "Are you there?")
        write("Tom", "Lunch?")
        notifier.show()
        assertEquals(listOf("Maya: Hi", "Maya: Are you there?"), told("Maya")?.lines)
        assertEquals("Lunch?", told("Tom")?.text)
        // Read on another device.
        change("Maya") { it.copy(unread = 0) }
        notifier.show()
        assertNull(told("Maya"))
        assertNotNull(told("Tom"))
        assertEquals(2, notifications.posted.size, "nothing is said twice")
    }

    @Test
    fun aGroupSaysWhoWroteAndAMutedChatNothing() {
        now.value = now.value.copy(chats = listOf(Chat("Crew", "Crew", 0f, emptyList(), group = true), Chat("Loud", "Loud", 0f, emptyList(), muted = true)))
        write("Crew", "Who comes?", by = Person("Priya", 0f))
        write("Loud", "Hey")
        notifier.show()
        assertEquals(listOf("Priya: Who comes?"), told("Crew")?.lines)
        assertNull(told("Loud"))
        // Muted from now on, and loud again: what came meanwhile is old.
        change("Crew") { it.copy(muted = true) }
        notifier.show()
        assertNull(told("Crew"))
        change("Loud") { it.copy(muted = false) }
        notifier.show()
        assertNull(told("Loud"))
    }

    @Test
    fun whatTheUserSawOrPutAwayDoesNotComeBack() {
        chats("Maya")
        notifier.onScreen = true
        write("Maya", "Hi")
        notifier.show()
        notifier.onScreen = false
        notifier.show()
        assertEquals(0, notifications.posted.size)
        write("Maya", "Still here?")
        notifier.show()
        assertEquals("Still here?", told("Maya")?.text)
        // The user swipes it away, and later the phone starts the app's process anew.
        notifications.cancel(ChatNotifier.idOf("Maya"))
        notifier = ChatNotifier(server, notifications, settings)
        notifier.show()
        assertNull(told("Maya"))
        write("Maya", "Hello?")
        notifier.show()
        assertEquals(3, told("Maya")?.lines?.size)
    }

    @Test
    fun aStartOfTheAppTakesAwayWhatWasReadElsewhereMeanwhile() {
        chats("Maya")
        write("Maya", "Hi")
        notifier.show()
        notifier = ChatNotifier(server, notifications, settings)
        change("Maya") { it.copy(unread = 0) }
        notifier.show()
        assertNull(told("Maya"))
    }

    @Test
    fun aMessageThatOpensLaterOrChangesIsPutRightQuietly() {
        chats("Maya")
        write("Maya", "", unreadable = true)
        notifier.show()
        assertEquals("New message", told("Maya")?.text)
        change("Maya") { it.copy(messages = it.messages.map { message -> message.copy(text = "See you at eight", unreadable = false) }) }
        notifier.show()
        assertEquals("See you at eight", told("Maya")?.text)
        assertTrue(told("Maya")!!.alertOnce)
        // Taken back by its sender, who wrote another one before.
        write("Maya", "Oops")
        notifier.show()
        assertFalse(told("Maya")!!.alertOnce)
        change("Maya") { it.copy(messages = it.messages.dropLast(1) + it.messages.last().copy(deleted = true), unread = 1) }
        notifier.show()
        assertEquals("See you at eight", told("Maya")?.text)
        assertTrue(told("Maya")!!.alertOnce)
    }

    @Test
    fun withoutPreviewsItOnlySaysThatSomebodyWrote() {
        settings["previews"] = false
        chats("Maya")
        write("Maya", "A secret")
        write("Maya", "Another one")
        notifier.show()
        assertEquals(listOf("Maya: 2 new messages"), told("Maya")?.lines)
        assertFalse("secret" in told("Maya").toString())
    }

    @Test
    fun anAnswerIsSentAndStaysUnderWhatItAnswers() = runBlocking {
        settings["read-ticks"] = false
        chats("Maya")
        write("Maya", "Eight?")
        notifier.show()
        notifier.respond(NotificationResponse(told("Maya")!!.id, "chats", ChatNotifier.REPLY, " Yes! ", told("Maya")!!.target))
        assertEquals(listOf("Maya: Yes!"), sent)
        assertEquals(listOf("Maya" to false), read, "the others are not told that it was read")
        notifier.show()
        assertEquals(listOf("Maya: Eight?", "You: Yes!"), told("Maya")?.lines)
        assertTrue(told("Maya")!!.alertOnce)
        write("Maya", "Good")
        notifier.show()
        assertEquals(listOf("Maya: Good"), told("Maya")?.lines)
        notifier.respond(NotificationResponse(told("Maya")!!.id, "chats", ChatNotifier.REPLY, "Bye", told("Maya")!!.target))
        notifier.onScreen = true
        assertNull(told("Maya"), "the app shows it now")
    }

    @Test
    fun markAsReadAndATapDoWhatTheySay() = runBlocking {
        var opened: String? = null
        notifier.onOpen = { opened = it }
        chats("Maya")
        write("Maya", "Hi")
        notifier.show()
        val shown = told("Maya")!!
        notifier.respond(NotificationResponse(shown.id, "chats", null, null, shown.target))
        assertEquals("Maya", opened)
        notifier.respond(NotificationResponse(shown.id, "chats", ChatNotifier.READ, null, shown.target))
        assertEquals(listOf("Maya" to true), read)
        assertNull(told("Maya"))
    }

    @Test
    fun whoeverAsksToWriteIsToldOnce() {
        now.value = now.value.copy(invites = listOf(Invite("i1", Person("Priya", 0f)), Invite("i2", Person("Tom", 0f), "Weekend Crew")))
        notifier.show()
        assertEquals("Wants to write to you", told("i1")?.text)
        assertEquals("Asks you into Weekend Crew", told("i2")?.text)
        notifier.show()
        assertEquals(2, notifications.posted.size)
        now.value = now.value.copy(invites = emptyList())
        notifier.show()
        assertEquals(emptyList(), notifications.shown)
    }

    @Test
    fun signingOutLeavesNothingBehind() {
        chats("Maya")
        write("Maya", "Hi")
        notifier.show()
        // A start reads the session first, and the list may be on its way.
        now.value = ChatState(ready = false)
        notifier.show()
        now.value = ChatState(signedIn = true, chatsKnown = false)
        notifier.show()
        assertNotNull(told("Maya"))
        now.value = ChatState()
        notifier.show()
        assertEquals(emptyList(), notifications.shown)
        assertEquals(emptyList(), settings.lines("told"))
    }
}
