package dev.kpui

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalKpuiApi::class)
class NotificationsTest {
    private val messages = NotificationChannel("messages", "Messages", NotificationImportance.High)
    private val calls = NotificationChannel("calls", "Calls", sound = false)
    private val recorded = RecordedNotifications()
    private lateinit var before: NotificationHost

    @BeforeTest
    fun setUp() {
        before = Kpui.notifications.host
        Kpui.notifications.host = recorded
    }

    @AfterTest
    fun tearDown() {
        Kpui.notifications.host = before
        Kpui.notifications.onResponse("messages", null)
        Kpui.notifications.onResponse("calls", null)
    }

    @Test
    fun postingTheSameIdReplacesAndCancelTakesAway() {
        Kpui.notifications.post(Notification("a", messages, "Anna", "Hi"))
        Kpui.notifications.post(Notification("b", messages, "Ben", "Yo"))
        Kpui.notifications.post(Notification("a", messages, "Anna", "Hi again", alertOnce = true))

        assertEquals(listOf("a", "b"), recorded.shown.map { it.id })
        assertEquals("Hi again", recorded["a"]?.text)
        assertEquals(3, recorded.posted.size)

        Kpui.notifications.cancel("a")
        assertEquals(listOf("b"), recorded.shown.map { it.id })
        assertNull(recorded["a"])
    }

    @Test
    fun responsesGoToTheHandlerOfTheirChannel() {
        val got = ArrayList<String>()
        Kpui.notifications.onResponse("messages") { got.add("messages:${it.action}:${it.reply}") }
        Kpui.notifications.onResponse("calls") { got.add("calls:${it.action}") }

        Kpui.notifications.respond(NotificationResponse("a", "messages", action = "reply", reply = "On my way"))
        Kpui.notifications.respond(NotificationResponse("call", "calls", action = "answer"))
        Kpui.notifications.respond(NotificationResponse("a", "messages", target = "conversation/42"))

        assertEquals(listOf("messages:reply:On my way", "calls:answer", "messages:null:null"), got)
    }

    @Test
    fun aResponseWaitsForItsChannelsHandler() {
        // A reply that starts the process anew arrives before the app registers its handler.
        Kpui.notifications.respond(NotificationResponse("a", "messages", action = "read"))
        Kpui.notifications.respond(NotificationResponse("call", "calls", action = "decline"))
        Kpui.notifications.respond(NotificationResponse("b", "messages", action = "reply", reply = "Yes"))

        val got = ArrayList<NotificationResponse>()
        Kpui.notifications.onResponse("messages") { got.add(it) }
        assertEquals(listOf("a", "b"), got.map { it.id })

        // Handed over once; the other channel's response still waits.
        Kpui.notifications.onResponse("messages") { got.add(it) }
        assertEquals(2, got.size)
        val callResponses = ArrayList<NotificationResponse>()
        Kpui.notifications.onResponse("calls") { callResponses.add(it) }
        assertEquals(listOf(NotificationResponse("call", "calls", action = "decline")), callResponses)
    }

    @Test
    fun aRemovedHandlerLetsResponsesWaitAgain() {
        val got = ArrayList<NotificationResponse>()
        Kpui.notifications.onResponse("messages") { got.add(it) }
        Kpui.notifications.onResponse("messages", null)
        Kpui.notifications.respond(NotificationResponse("a", "messages"))
        assertTrue(got.isEmpty())
        Kpui.notifications.onResponse("messages") { got.add(it) }
        assertEquals(1, got.size)
    }

    @Test
    fun aCallNamesActionsItHas() {
        val answer = NotificationAction("answer", "Answer")
        val decline = NotificationAction("decline", "Decline")
        val ringing = Notification(
            "call", calls, "Anna", "Incoming call",
            actions = listOf(decline, answer), style = NotificationStyle.Call("Anna", answer = "answer", decline = "decline"),
            ongoing = true, fullScreen = true,
        )
        assertTrue((ringing.style as NotificationStyle.Call).incoming)

        assertFailsWith<IllegalArgumentException> {
            Notification("call", calls, "Anna", actions = listOf(decline), style = NotificationStyle.Call("Anna", hangUp = "hang-up"))
        }
        assertFailsWith<IllegalArgumentException> {
            Notification("x", messages, "Two", actions = listOf(NotificationAction("a", "A"), NotificationAction("a", "B")))
        }
    }

    @Test
    fun aConversationIsNamedForTheSystemWithItsPictures() {
        val photo = Image(48, 48, Any())
        val style = NotificationStyle.Conversation(
            listOf(NotificationMessage("See you", 1L, "Anna", senderIcon = photo), NotificationMessage("Yes", 2L, sender = null)),
            key = "42", icon = photo,
        )
        assertEquals("42", style.key)
        assertSame(photo, style.icon)
        assertSame(photo, style.messages.first().senderIcon)
        assertNull(style.messages.last().senderIcon)
        assertEquals(NotificationMessage("See you", 1L, "Anna", photo), style.messages.first())
        assertNotEquals(NotificationMessage("See you", 1L, "Anna"), style.messages.first(), "another picture is another message")
        assertFailsWith<IllegalArgumentException> { NotificationStyle.Conversation(emptyList(), key = "") }
    }

    @Test
    fun settingsOpenForAChannelOrOneConversation() {
        assertTrue(Kpui.notifications.openSettings(messages))
        assertTrue(Kpui.notifications.openSettings(messages, conversationKey = "42", conversationName = "Anna"))
        assertEquals(listOf("messages" to null, "messages" to "42"), recorded.settingsOpened)
        Kpui.notifications.host = Notifications.None
        assertFalse(Kpui.notifications.openSettings(messages), "no page where the platform has none")
    }

    @Test
    fun withoutAHostPostingDoesNothing() {
        Kpui.notifications.host = Notifications.None
        Kpui.notifications.post(Notification("a", messages, "Anna"))
        Kpui.notifications.cancel("a")
        assertTrue(Kpui.notifications.permissions.isEmpty())
        assertTrue(recorded.posted.isEmpty())
    }
}
