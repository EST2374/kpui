package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.Conversation
import dev.kpui.examples.apps.messages.Delivery
import dev.kpui.examples.apps.messages.MessageArrival
import dev.kpui.examples.apps.messages.MessageNotifier
import dev.kpui.examples.apps.messages.MessageStore
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.SmsPart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** S5 of APPS-ROADMAP.md: notifications that answer, with the contact's photo, one per conversation. */
@OptIn(ExperimentalKpuiApi::class)
class MessagesNotificationsTest {
    private val now = SampleDates().now()
    private val notifications = RecordedNotifications()

    private fun replyTo(id: String, text: String?) =
        NotificationResponse(id, MessageNotifier.channel.id, action = MessageNotifier.REPLY, reply = text, target = null)

    @Test
    fun aReplyFromTheNotificationSendsAndShowsUnderWhatItAnswers() = runBlocking {
        val store = SampleMessages()
        val notifier = MessageNotifier(store, notifications)
        MessageArrival(store, notifier) { now }.sms(listOf(SmsPart("+4915123456789", "I'm at the station", now)))
        val id = MessageNotifier.idOf(1)
        val first = assertNotNull(notifications[id])
        assertEquals(false, first.alertOnce, "a new message alerts")
        val reply = first.actions.first { it.id == MessageNotifier.REPLY }
        assertEquals("Message", reply.reply, "the button opens a text field")

        notifier.respond(replyTo(id, "  On my way  "))

        val sent = store.messages(1).last()
        assertTrue(sent.outgoing)
        assertEquals("On my way", sent.text)
        assertEquals(Delivery.Sending, sent.delivery)
        assertEquals(0, store.conversations().first { it.id == 1L }.unread, "answering reads it")
        val after = assertNotNull(notifications[id], "the notification stays, with the reply")
        assertTrue(after.alertOnce, "posting the reply makes no sound")
        assertEquals("You: On my way", after.text)
        val style = assertIs<NotificationStyle.Conversation>(after.style)
        assertEquals(
            listOf("Look where we ended up" to "Anna Berg", "Call me when you're back?" to "Anna Berg", "I'm at the station" to "Anna Berg", "On my way" to null),
            style.messages.map { it.text to it.sender },
        )

        // The next message notifies as before, without the reply, and alerts again.
        MessageArrival(store, notifier) { now + 1 }.sms(listOf(SmsPart("+4915123456789", "Great", now + 1)))
        val next = assertNotNull(notifications[id])
        assertEquals(false, next.alertOnce)
        assertEquals(listOf("Great"), assertIs<NotificationStyle.Conversation>(next.style).messages.map { it.text })
    }

    @Test
    fun anEmptyReplySendsNothingButEndsTheWait() = runBlocking {
        val store = SampleMessages()
        val notifier = MessageNotifier(store, notifications)
        MessageArrival(store, notifier) { now }.sms(listOf(SmsPart("+4915123456789", "Hello?", now)))
        val before = notifications.posted.size
        val messages = store.messages(1).size

        notifier.respond(replyTo(MessageNotifier.idOf(1), "   "))
        assertEquals(messages, store.messages(1).size, "nothing sent")
        assertEquals(before + 1, notifications.posted.size, "posted again, which ends Android's spinner")
        assertEquals("Hello?", notifications[MessageNotifier.idOf(1)]?.text)
    }

    @Test
    fun aReplyKeepsTheDraftOfTheApp() = runBlocking {
        val store = SampleMessages()
        val notifier = MessageNotifier(store, notifications)
        store.saveDraft(1, "Half a thought")
        MessageArrival(store, notifier) { now }.sms(listOf(SmsPart("+4915123456789", "Hello?", now)))
        notifier.respond(replyTo(MessageNotifier.idOf(1), "Yes"))
        assertEquals("Yes", store.messages(1).last().text)
        assertEquals("Half a thought", store.draft(1))
    }

    @Test
    fun theOpenConversationTakesTheReplyWithoutANotification() = runBlocking {
        val store = SampleMessages()
        val notifier = MessageNotifier(store, notifications)
        MessageArrival(store, notifier) { now }.sms(listOf(SmsPart("+4915123456789", "Hello?", now)))
        // The user opened the app while the reply's field was open.
        notifier.visible = 1
        notifier.respond(replyTo(MessageNotifier.idOf(1), "Here"))
        assertEquals("Here", store.messages(1).last().text)
        assertNull(notifications[MessageNotifier.idOf(1)])
    }

    @Test
    fun aGroupIsNotAnsweredFromItsNotification() = runBlocking {
        val store = SampleMessages()
        val notifier = MessageNotifier(store, notifications)
        notifier.update(3)
        val group = assertNotNull(notifications[MessageNotifier.idOf(3)])
        assertEquals(listOf(MessageNotifier.READ), group.actions.map { it.id }, "replies are SMS; a group needs MMS (S4)")
        val style = assertIs<NotificationStyle.Conversation>(group.style)
        assertEquals("3", style.key)
        assertNotNull(style.conversationTitle)

        val messages = store.messages(3).size
        notifier.respond(replyTo(group.id, "Me too"))
        assertEquals(messages, store.messages(3).size, "nothing goes to a group")
    }

    @Test
    fun eachConversationIsOneForTheSystemWithTheContactsPhoto() = runBlocking {
        val photo = Image(96, 96, Any())
        val sample = SampleMessages()
        val store = object : MessageStore by sample {
            override suspend fun conversation(id: Long): Conversation? = sample.conversation(id)?.copy(photo = photo)
        }
        val notifier = MessageNotifier(store, notifications)
        notifier.update(1)
        val shown = assertNotNull(notifications[MessageNotifier.idOf(1)])
        val style = assertIs<NotificationStyle.Conversation>(shown.style)
        assertEquals("1", style.key, "the thread names it, so Android's settings can mute it alone")
        assertSame(photo, style.icon)
        assertTrue(style.messages.all { it.senderIcon === photo })
        assertNull(style.conversationTitle)
    }

    @Test
    fun aConversationsMenuOpensItsOwnNotificationSettings() {
        val store = SampleMessages()
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, SampleDates(), MessageNotifier(store, notifications))
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r -> r.fallback }
        try {
            model.resume()
            window.advance(0)
            window.click("conversation-1")
            window.advance(NAV_SLIDE_MILLIS.toLong())
            window.click("conversation-menu")
            window.advance(0)
            window.clickText("Notifications")
            window.advance(0)
            assertEquals(listOf(MessageNotifier.channel.id to "1"), notifications.settingsOpened)
            assertTrue(!window.shows("Notifications"), "choosing it closes the menu")
        } finally {
            window.dispose()
        }
    }
}
