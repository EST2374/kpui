package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.IncomingSms
import dev.kpui.examples.apps.messages.MessageArrival
import dev.kpui.examples.apps.messages.MessageNotifier
import dev.kpui.examples.apps.messages.MessageRecorder
import dev.kpui.examples.apps.messages.MessageStore
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.SmsPart
import java.io.File
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking

/** What becomes of messages the phone does not take: what was typed or recorded comes back, and what came in is shown. */
@OptIn(ExperimentalKpuiApi::class)
class MessagesNotTakenTest {
    private var host: HeadlessWindow? = null
    private val now = SampleDates().now()

    /** The phone's messages, which take nothing while there is a [refusal]. */
    private class Refusing(val phone: SampleMessages = SampleMessages()) : MessageStore by phone {
        var refusal: Exception? = IOException("database or disk is full")

        /** When set, sending waits for it. */
        var sending: CompletableDeferred<Unit>? = null

        /** Whether drafts are refused too. */
        var refusesDrafts = false

        override suspend fun send(thread: Long, to: String, text: String) {
            sending?.await()
            refusal?.let { throw it }
            phone.send(thread, to, text)
        }

        override suspend fun sendMms(thread: Long, to: List<String>, text: String, attachments: List<Attachment>): List<Attachment> {
            sending?.await()
            refusal?.let { throw it }
            return phone.sendMms(thread, to, text, attachments)
        }

        override suspend fun saveDraft(thread: Long, text: String) {
            if (refusesDrafts) refusal?.let { throw it }
            phone.saveDraft(thread, text)
        }

        override suspend fun storeIncoming(sms: IncomingSms, receivedAt: Long): Long {
            refusal?.let { throw it }
            return phone.storeIncoming(sms, receivedAt)
        }
    }

    private class Recorder : MessageRecorder {
        val discarded = ArrayList<String>()
        override suspend fun start(maxMillis: Long, maxBytes: Long) = true
        override suspend fun stop() = Attachment("rec:1", "audio/mp4", "voice.m4a")
        override fun cancel() {}
        override fun discard(attachment: Attachment) {
            discarded += attachment.key
        }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(store: MessageStore, recorder: MessageRecorder? = null): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, SampleDates(), recorder = recorder)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r ->
            when (r) {
                is RoleRequest -> true
                is PermissionRequest -> PermissionAnswer(r.permissions.associateWith { PermissionState.Granted })
                else -> r.fallback
            }
        }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.openConversation(id: Long) {
        click("conversation-$id")
        advance(Nav.SLIDE_MILLIS.toLong())
    }

    private fun HeadlessWindow.write(text: String) {
        click("composer")
        window.textInput(text)
        advance(0)
        click("send")
        advance(0)
    }

    private fun HeadlessWindow.picture(name: String) =
        File("build/messages/$name.png").apply { parentFile.mkdirs() }.writeBytes(renderPng())

    @Test
    fun aTextThatIsNotTakenIsInTheComposerAgain() {
        val store = Refusing()
        val (window, model) = open(store)
        window.openConversation(2)
        window.write("I'm at the café now")
        assertEquals("I'm at the café now", model.draft)
        assertTrue(window.shows("Not sent. There is not enough free space."))
        assertTrue(store.phone.sent.isEmpty())
        window.picture("not-sent")

        store.refusal = null
        window.click("send")
        window.advance(0)
        assertEquals("", model.draft)
        assertNull(model.notice)
        assertEquals(1, store.phone.sent.size)
    }

    @Test
    fun whatIsTypedMeanwhileStaysBelowIt() {
        val store = Refusing().apply { sending = CompletableDeferred() }
        val (window, model) = open(store)
        window.openConversation(2)
        window.write("First")
        window.window.textInput("Second")
        window.advance(0)
        store.sending!!.complete(Unit)
        window.advance(0)
        assertEquals("First\nSecond", model.draft)
    }

    @Test
    fun aRecordingThatIsNotTakenIsNotDeleted() {
        val store = Refusing()
        val recorder = Recorder()
        val (window, model) = open(store, recorder)
        window.openConversation(2)
        window.click("record")
        window.advance(1_000)
        window.click("stop-recording")
        window.advance(0)
        window.click("send")
        window.advance(0)
        assertEquals(listOf("rec:1"), model.attachments.map { it.key })
        assertEquals(emptyList(), recorder.discarded)
        assertTrue(window.shows("Not sent."))

        store.refusal = null
        window.click("send")
        window.advance(0)
        assertEquals(1, store.phone.sentMms.size)
        assertEquals(listOf("rec:1"), recorder.discarded, "sent, its file can go")
    }

    @Test
    fun aMessageThatFailsOnceTheConversationIsLeftWaitsThere() {
        val store = Refusing().apply { sending = CompletableDeferred() }
        val recorder = Recorder()
        val (window, model) = open(store, recorder)
        window.openConversation(2)
        window.click("record")
        window.advance(1_000)
        window.click("stop-recording")
        window.advance(0)
        window.write("Listen to this")
        window.click("back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        // Another conversation takes the composer in between.
        window.openConversation(1)
        window.click("back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        store.sending!!.complete(Unit)
        window.advance(1_000)
        val name = model.conversationOf(2)!!.title
        assertTrue(window.shows("Your message to $name was not sent"))
        assertEquals("Listen to this", runBlocking { store.draft(2) }, "it outlives the app")
        window.picture("not-sent-list")

        window.clickText("Open")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals("Listen to this", model.draft)
        assertEquals(listOf("rec:1"), model.attachments.map { it.key })
        assertEquals(emptyList(), recorder.discarded)
        assertTrue(window.shows("Not sent. There is not enough free space."))
    }

    @Test
    fun aMessageThatFailsWhileAnotherConversationIsOpenIsToldOfThere() {
        val store = Refusing().apply { sending = CompletableDeferred(); refusesDrafts = true }
        val (window, model) = open(store)
        window.openConversation(2)
        window.write("On my way")
        window.click("back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.openConversation(1)
        store.sending!!.complete(Unit)
        window.advance(0)
        assertEquals("", model.draft, "not in this conversation's composer")
        assertTrue(window.shows("was not sent. It is back in that conversation."))
        window.click("back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.openConversation(2)
        assertEquals("On my way", model.draft, "also when the draft could not be kept")
    }

    private val notifications = RecordedNotifications()

    @Test
    fun aMessageThatCannotBeStoredIsShownAndStays() {
        val store = Refusing()
        val notifier = MessageNotifier(store, notifications)
        val arrival = MessageArrival(store, notifier) { now }
        val text = "The code for the door is 4711, the key is under the blue pot"
        assertFailsWith<IOException>("for the log") { runBlocking { arrival.sms(listOf(SmsPart("+4915123456789", text, now))) } }
        val shown = notifications.shown.single()
        assertEquals("+4915123456789", shown.title)
        assertEquals(text, shown.text)
        assertTrue(shown.ongoing, "a stray tap or swipe does not lose it")
        val messages = assertIs<NotificationStyle.Conversation>(shown.style).messages
        assertTrue("could not be saved" in messages.first().text)
        assertEquals(text, messages.last().text, "the one that shows while it is folded up")

        // A tap leads to no conversation, and leaves it.
        fun press(action: String?) = runBlocking { notifier.respond(NotificationResponse(shown.id, shown.channel.id, action = action, reply = null, target = shown.target)) }
        press(null)
        assertEquals(1, notifications.shown.size)
        press(shown.actions.single().id)
        assertEquals(emptyList(), notifications.shown)
    }

    @Test
    fun aReplyFromTheNotificationThatIsNotTakenIsTheDraft() = runBlocking {
        val store = Refusing().apply { refusal = null }
        val notifier = MessageNotifier(store, notifications)
        MessageArrival(store, notifier) { now }.sms(listOf(SmsPart("+4915123456789", "Are you coming?", now)))
        val id = MessageNotifier.idOf(1)
        val before = notifications.posted.count { it.id == id }
        store.refusal = IOException("database or disk is full")
        notifier.respond(NotificationResponse(id, MessageNotifier.channel.id, action = MessageNotifier.REPLY, reply = "In ten minutes", target = null))

        assertTrue(store.phone.sent.isEmpty())
        assertEquals("In ten minutes", store.draft(1))
        val told = assertNotNull(notifications.shown.singleOrNull { it.id != id })
        assertEquals("In ten minutes", told.text)
        assertTrue(told.title.startsWith("Not sent to "))
        assertEquals("conversation/1", told.target, "a tap opens the conversation with the draft")
        assertFalse(told.ongoing)
        assertEquals(before + 1, notifications.posted.count { it.id == id }, "posted again, which ends Android's spinner")

        // Where the app has a draft already, that one stays, and so does the notification.
        store.phone.saveDraft(1, "Half a thought")
        notifier.respond(NotificationResponse(id, MessageNotifier.channel.id, action = MessageNotifier.REPLY, reply = "Later", target = null))
        assertEquals("Half a thought", store.draft(1))
        val second = notifications.shown.single { it.id != id && it.id != told.id }
        assertEquals("Later", second.text)
        assertTrue(second.ongoing)
    }
}
