package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.IncomingSms
import dev.kpui.examples.apps.messages.MessageArrival
import dev.kpui.examples.apps.messages.MessageNotifier
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagePermissions
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesScreen
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.MmsNotice
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.SmsPart
import dev.kpui.examples.apps.messages.joinParts
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** S2 of APPS-ROADMAP.md: the messages app as the default SMS app. */
@OptIn(ExperimentalKpuiApi::class)
class MessagesDefaultAppTest {
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()
    private val now = dates.now()
    private val notifications = RecordedNotifications()
    private var roleHeld = false
    private val asked = ArrayList<String>()

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(store: SampleMessages, notifier: MessageNotifier?): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, dates, notifier)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r ->
            asked += r.toString()
            if (r is RoleRequest) {
                if (r.ask) roleHeld = true
                roleHeld
            } else {
                r.fallback
            }
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    // -----------------------------------------------------------------------------------------
    // What the radio hands over
    // -----------------------------------------------------------------------------------------

    @Test
    fun thePartsOfALongMessageAreJoined() {
        val parts = listOf(
            SmsPart("+43 664 1", "The first half, ", 1000, 2),
            SmsPart("+43 664 1", "and the second.", 1000, 2),
            SmsPart("DHL", "Your parcel", 2000),
        )
        assertEquals(
            listOf(IncomingSms("+43 664 1", "The first half, and the second.", 1000, 2), IncomingSms("DHL", "Your parcel", 2000)),
            joinParts(parts),
        )
    }

    /** An `M-Notification.ind` as a network sends it, with a header the parser does not know. */
    private fun notificationPdu(type: Int = 0x82): ByteArray {
        val out = ArrayList<Int>()
        fun text(s: String) {
            out += s.encodeToByteArray().map { it.toInt() and 0xFF }
            out += 0
        }
        out += listOf(0x8C, type)
        out += 0x98; text("T-4711")
        out += listOf(0x8D, 0x92)
        val from = "+436641234567/TYPE=PLMN".encodeToByteArray()
        out += listOf(0x89, from.size + 2, 0x80); text("+436641234567/TYPE=PLMN")
        val subject = "Grüße".encodeToByteArray()
        out += listOf(0x96, subject.size + 2, 0xEA); text("Grüße")
        out += listOf(0x8A, 0x80)
        // The date, which the notice does not need, and a header named by text.
        out += listOf(0x85, 0x04, 0x69, 0x33, 0x1A, 0x00)
        text("X-Unknown"); text("whatever")
        out += listOf(0x8E, 0x03, 0x01, 0xD4, 0xC0)
        out += listOf(0x88, 0x05, 0x81, 0x03, 0x09, 0x3A, 0x80)
        out += 0x83; text("http://mmsc.example/m/abc")
        return ByteArray(out.size) { out[it].toByte() }
    }

    @Test
    fun anMmsNoticeIsReadFromItsPdu() {
        val notice = assertNotNull(MmsNotice.parse(notificationPdu()))
        assertEquals("+436641234567", notice.from)
        assertEquals("http://mmsc.example/m/abc", notice.contentLocation)
        assertEquals("T-4711", notice.transactionId)
        assertEquals("Grüße", notice.subject)
        assertEquals(120_000L, notice.size)
        assertEquals(18, notice.version)
        assertEquals("personal", notice.messageClass)
        assertEquals(1_000L + 604_800_000L, notice.expiresAt(1_000L), "a week after it came")
        // A delivery report comes the same way, and is not a message.
        assertNull(MmsNotice.parse(notificationPdu(type = 0x86)))
        assertNull(MmsNotice.parse(byteArrayOf(0x8C.toByte())))
    }

    // -----------------------------------------------------------------------------------------
    // Storing first, then the notification
    // -----------------------------------------------------------------------------------------

    @Test
    fun anSmsIsStoredUnreadAndNotifiedWithTheConversation() = runBlocking {
        val store = SampleMessages()
        val notifier = MessageNotifier(store, notifications)
        val arrival = MessageArrival(store, notifier) { now }
        // Anna's number, written as the network writes it.
        arrival.sms(listOf(SmsPart("+4915123456789", "I'm at the station", now - 5_000)))
        val anna = store.conversations().first()
        assertEquals(1L, anna.id, "the message goes into Anna's conversation")
        assertEquals(3, anna.unread)
        val shown = assertNotNull(notifications[MessageNotifier.idOf(1)])
        assertEquals("Anna Berg", shown.title)
        assertEquals("I'm at the station", shown.text)
        val style = assertIs<NotificationStyle.Conversation>(shown.style)
        assertEquals(
            listOf("Look where we ended up", "Call me when you're back?", "I'm at the station"),
            style.messages.map { it.text },
        )
        assertEquals("Anna Berg", style.messages.last().sender)
        assertEquals(listOf("reply", "read"), shown.actions.map { it.id })

        // "Mark as read" from the notification, without the app.
        notifier.respond(NotificationResponse(shown.id, MessageNotifier.channel.id, action = MessageNotifier.READ, target = shown.target))
        assertEquals(0, store.conversations().first().unread)
        assertNull(notifications[MessageNotifier.idOf(1)])
    }

    @Test
    fun aStrangerStartsANewConversation() = runBlocking {
        val store = SampleMessages()
        val arrival = MessageArrival(store, MessageNotifier(store, notifications)) { now }
        arrival.sms(listOf(SmsPart("+43 650 9998877", "Hi, it's the plumber", now)))
        val first = store.conversations().first()
        assertEquals("+43 650 9998877", first.title)
        assertEquals("Hi, it's the plumber", first.snippet)
        assertEquals(1, first.unread)
        assertEquals("+43 650 9998877", notifications.shown.single().title)
    }

    @Test
    fun anMmsShowsAsAnnouncedUntilItIsFetched() = runBlocking {
        val store = SampleMessages()
        val arrival = MessageArrival(store, MessageNotifier(store, notifications)) { now }
        assertTrue(arrival.mms(notificationPdu()))
        assertFalse(arrival.mms(notificationPdu(type = 0x86)), "a report stores nothing")
        val conversation = store.conversations().first()
        assertEquals("Grüße", conversation.snippet)
        val (window, model) = open(store, null)
        model.openConversation(conversation.id)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Picture message · 120 KB"))
        assertTrue(window.shows("Not fetched yet"))
        assertEquals(MessagePart.NotFetched(120_000L, now + 604_800_000L), model.messages.last().parts.last())
    }

    // -----------------------------------------------------------------------------------------
    // The app
    // -----------------------------------------------------------------------------------------

    @Test
    fun theOpenConversationIsMarkedReadInsteadOfNotified() {
        roleHeld = true
        val store = SampleMessages()
        val notifier = MessageNotifier(store, notifications)
        val (window, model) = open(store, notifier)
        window.click("conversation-1")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(0, model.conversations.first { it.id == 1L }.unread, "opening it marks it read")

        runBlocking { MessageArrival(store, notifier) { now }.sms(listOf(SmsPart("+49 151 23456789", "Are you there?", now))) }
        window.advance(0)
        assertTrue(window.shows("Are you there?"))
        assertEquals(emptyList(), notifications.shown, "no notification for what is on screen")
        assertEquals(0, model.conversations.first { it.id == 1L }.unread)

        // In the background the same conversation notifies.
        model.pause()
        runBlocking { MessageArrival(store, notifier) { now }.sms(listOf(SmsPart("+49 151 23456789", "Hello?", now + 1))) }
        window.advance(0)
        assertEquals("Hello?", notifications.shown.single().text)
        // Coming back to it takes the notification away.
        model.resume()
        window.advance(0)
        assertEquals(emptyList(), notifications.shown)
    }

    @Test
    fun withoutTheRoleNothingIsMarkedRead() {
        val store = SampleMessages()
        val (window, model) = open(store, MessageNotifier(store, notifications))
        window.click("conversation-1")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(2, model.conversations.first { it.id == 1L }.unread)
        assertTrue(window.shows("To reply, make kpui your"))
    }

    @Test
    fun aTapOnTheNotificationOpensItsConversation() {
        val store = SampleMessages()
        val notifier = MessageNotifier(store, notifications)
        val (window, model) = open(store, notifier)
        runBlocking { notifier.respond(NotificationResponse(MessageNotifier.idOf(3), MessageNotifier.channel.id, target = "conversation/3")) }
        window.advance(0)
        assertEquals(listOf(MessagesScreen.Conversations, MessagesScreen.Thread(3L)), model.nav.stack)
        assertTrue(window.shows("Grazie!"))
    }

    @Test
    fun theWholeBarLeadsToBecomingTheDefault() {
        val store = SampleMessages()
        val (window, model) = open(store, MessageNotifier(store, notifications))
        window.click("not-default")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(MessagesScreen.BecomeDefault, model.nav.stack.last())
        assertTrue(window.shows("You can switch back"))
    }

    @Test
    fun becomingTheDefaultSaysWhatChangesFirst() {
        val store = SampleMessages()
        val (window, model) = open(store, MessageNotifier(store, notifications))
        assertTrue(window.shows("New messages go to another app."))
        window.click("become-default-banner")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Chat messages (RCS) stop"))
        assertTrue(window.shows("You can switch back"))
        assertFalse(asked.any { it.startsWith("RoleRequest") && it.contains("ask=true") }, "nothing is asked before the button")

        window.click("become-default-button")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(RoleRequest(MessagePermissions.SmsRole).toString() in asked)
        assertEquals(true, model.role.held)
        assertEquals(listOf(MessagesScreen.Conversations), model.nav.stack, "back to the list once granted")
        assertFalse(window.shows("New messages go to another app."))
    }

    @Test
    fun aLinkFromAnotherAppOpensTheConversationWithThatNumber() {
        val store = SampleMessages()
        val (window, model) = open(store, null)
        // A number with a conversation already, written differently.
        model.openAddress("0049 170 9876543")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(MessagesScreen.Thread(2L), model.nav.top)
        // A new one: an empty conversation, which the list leaves out until it holds a message.
        model.openAddress("+43 1 5880")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val thread = assertIs<MessagesScreen.Thread>(model.nav.top)
        assertEquals("+43 1 5880", model.open?.title)
        assertTrue(window.shows("+43 1 5880"))
        assertTrue(runBlocking { store.conversations() }.none { it.id == thread.id })
    }
}
