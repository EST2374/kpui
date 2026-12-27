package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.BackupMessage
import dev.kpui.examples.apps.messages.BackupSource
import dev.kpui.examples.apps.messages.ChatAccess
import dev.kpui.examples.apps.messages.ChatActions
import dev.kpui.examples.apps.messages.ChatArrival
import dev.kpui.examples.apps.messages.ChatCapture
import dev.kpui.examples.apps.messages.ChatMessages
import dev.kpui.examples.apps.messages.ChatNotice
import dev.kpui.examples.apps.messages.MemoryChatFile
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessageNotifier
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagesMode
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesScreen
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.NoticeMessage
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.SmsBackupXml
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * S8 of APPS-ROADMAP.md: RCS chats seen in the notifications of the phone's own messages app,
 * kept, shown among the SMS and MMS, and answered through the notification.
 */
@OptIn(ExperimentalKpuiApi::class)
class MessagesChatsTest {
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()
    private val now = dates.now()
    private val minute = 60_000L

    // What kpui pressed on the system app's notifications.
    private val pressed = ArrayList<String>()
    private val actions = object : ChatActions {
        override fun reply(key: String, text: String): Boolean {
            pressed += "reply $key: $text"
            return true
        }

        override fun markRead(key: String): Boolean {
            pressed += "read $key"
            return true
        }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private val anna = "+4915123456789"

    /** A message of Anna Berg, who has the first of the made-up threads. */
    private fun fromAnna(text: String, ago: Long) = NoticeMessage(text, now - ago, "Anna Berg", anna)

    private fun notice(key: String, title: String, vararg messages: NoticeMessage, group: Boolean = false, buttons: Boolean = true) =
        ChatNotice(key, title, messages.toList(), group, canReply = buttons, canMarkRead = buttons)

    private fun chats(store: SampleMessages = SampleMessages(), capture: ChatCapture = ChatCapture()) =
        ChatMessages(store, capture, actions) { now }

    // -----------------------------------------------------------------------------------------
    // What is kept
    // -----------------------------------------------------------------------------------------

    @Test
    fun anUpdateRepeatsItsMessagesAndEachIsKeptOnce() {
        val capture = ChatCapture()
        val first = fromAnna("Are you there?", 3 * minute)
        val second = fromAnna("I found the keys", 2 * minute)
        assertEquals(listOf("Are you there?"), capture.take(notice("a", "Anna Berg", first)).map { it.text })
        assertEquals(listOf("I found the keys"), capture.take(notice("a", "Anna Berg", first, second)).map { it.text })
        assertTrue(capture.take(notice("a", "Anna Berg", first, second)).isEmpty(), "an update that says nothing new")

        val kept = capture.messages("a")
        assertEquals(listOf("Are you there?", "I found the keys"), kept.map { it.text })
        assertTrue(kept.none { it.read }, "what came in is unread")
        assertEquals(anna, capture.chat("a")?.number)
        // The same words a minute later are another message.
        assertEquals(1, capture.take(notice("a", "Anna Berg", fromAnna("I found the keys", minute))).size)
    }

    @Test
    fun whatWasCapturedIsThereAfterARestart() {
        val file = MemoryChatFile()
        val capture = ChatCapture(file)
        capture.take(notice("a", "Anna Berg", fromAnna("One\ttab, a \\ and\ntwo lines", 5 * minute), fromAnna("Read me", 4 * minute)))
        capture.markRead("a")
        capture.take(notice("g", "Hiking", NoticeMessage("Sunday at 9?", now - 3 * minute, "Mia"), group = true))
        val gone = capture.take(notice("a", "Anna Berg", fromAnna("Delete me", 2 * minute))).single()
        capture.drop(listOf(gone.id))
        capture.sent("a", "On my way", now - minute)

        val again = ChatCapture(file)
        assertEquals(capture.chats(), again.chats(), "the conversations, with the ids they had")
        assertEquals(listOf(-1L, -2L), again.chats().map { it.id })
        assertEquals(capture.messages("a"), again.messages("a"))
        assertEquals(listOf("One\ttab, a \\ and\ntwo lines", "Read me", "On my way"), again.messages("a").map { it.text })
        assertEquals(listOf(true, true, true), again.messages("a").map { it.read })
        assertEquals(listOf(false), again.messages("g").map { it.read })
        // A message taken after the restart gets an id of its own.
        val next = again.take(notice("g", "Hiking", NoticeMessage("I'm in", now, "Tom"), group = true)).single()
        assertTrue(capture.messages("a").none { it.id == next.id } && next.id != gone.id)
    }

    @Test
    fun aMarkAndADeleteReachOnlyWhatCameBeforeThem() {
        val file = MemoryChatFile()
        file.lines += listOf(
            "kpui-chats\t1",
            "c\t-1\ta\t0\t\tAnna",
            "m\t1\ta\t10\t0\t\t\tread, it came before the mark",
            "m\t2\ta\t30\t0\t\t\tunread, it is later than the mark says",
            "r\ta\t20",
            "m\t3\ta\t15\t0\t\t\tunread, it came after the mark",
            "m\t4\ta\t16\t0\t\t\tdeleted",
            "x\t4",
            "m\t4\ta\t17\t0\t\t\tkept, the delete was for the one before",
            "r\ta\t16",
            "x\t9",
        )
        val messages = ChatCapture(file).messages("a")
        assertEquals(listOf("chat:1", "chat:3", "chat:4", "chat:2"), messages.map { it.id }, "by their time")
        assertEquals(listOf(true, true, false, false), messages.map { it.read })
        assertEquals("kept, the delete was for the one before", messages[2].text)
    }

    @Test
    fun aLongFileOfMarksAndDeletesIsReadAtOnce() {
        // A year of a busy group, and what a process that lived for weeks added: each mark and each
        // delete went through every message, nine seconds for this file.
        val file = MemoryChatFile()
        file.lines += listOf("kpui-chats\t1") + List(100_000) { "m\t$it\tk${it % 20}\t$it\t0\t\t\thi there" } +
            List(5_000) { "r\tk${it % 20}\t${90_000 + it}" } + List(5_000) { "x\t${it * 7}" }
        val began = System.nanoTime()
        val capture = ChatCapture(file)
        assertEquals(95_000, capture.count())
        assertTrue((System.nanoTime() - began) / 1_000_000 < 3_000, "${(System.nanoTime() - began) / 1_000_000} ms")
        assertEquals(listOf(true, false), capture.messages("k0").filter { it.id == "chat:94980" || it.id == "chat:95000" }.map { it.read })
    }

    // -----------------------------------------------------------------------------------------
    // Where a chat belongs
    // -----------------------------------------------------------------------------------------

    @Test
    fun aChatJoinsTheThreadOfItsSendersNumberByTime() = runBlocking {
        val store = SampleMessages()
        val chats = chats(store)
        assertEquals(1L, chats.take(notice("a", "Anna Berg", fromAnna("Running late", 10 * minute))))
        store.receive(1, Message("later", listOf(MessagePart.Text("An SMS after it")), now - 5 * minute, outgoing = false, read = false))

        val messages = chats.messages(1)
        assertEquals(listOf("Call me when you're back?", "Running late", "An SMS after it"), messages.takeLast(3).map { it.text })
        assertEquals(listOf(false, true, false), messages.takeLast(3).map { it.chat })

        val conversation = chats.conversations().first { it.id == 1L }
        assertEquals(5, chats.conversations().size, "no conversation of its own")
        assertNull(conversation.chat)
        assertEquals(4, conversation.unread, "two SMS, the chat and the SMS after it")

        // With the chat as the latest, the list shows its words and its time.
        val alone = chats(SampleMessages())
        alone.take(notice("a", "Anna Berg", fromAnna("Running late", 10 * minute)))
        val first = alone.conversations().first()
        assertEquals(1L, first.id)
        assertEquals("Running late", first.snippet)
        assertEquals(now - 10 * minute, first.at)
    }

    @Test
    fun anSmsTheSystemAppNotifiedOfIsNotKeptTwice() = runBlocking {
        val store = SampleMessages()
        val capture = ChatCapture()
        val chats = chats(store, capture)
        store.receive(1, Message("sms", listOf(MessagePart.Text("On my way")), now - minute, outgoing = false, read = false))

        // The notification has the SMS a moment later, and a chat message with the same words.
        val thread = chats.take(notice("a", "Anna Berg", fromAnna("On my way", minute - 4_000), fromAnna("On my way", 20_000)))
        assertEquals(1L, thread, "it is news all the same, for kpui's notification")
        assertEquals(listOf(false, true), chats.messages(1).filter { it.text == "On my way" }.map { it.chat })
        assertEquals(1, capture.messages("a").size, "the copy of the SMS is gone for good")
    }

    @Test
    fun aGroupIsAConversationOfItsOwnMarkedAsAChat() = runBlocking {
        val chats = chats()
        val id = assertNotNull(chats.take(notice(
            "g", "Hiking",
            NoticeMessage("Sunday at 9?", now - 3 * minute, "Mia Roth", "+49 160 5550123"),
            NoticeMessage("I'm in", now - 2 * minute, "Tom"),
            group = true,
        )))
        assertTrue(id < 0, "not one of the phone's threads")

        val conversation = chats.conversations().first()
        assertEquals(id, conversation.id)
        assertEquals("Hiking", conversation.title)
        assertTrue(conversation.group)
        assertNotNull(conversation.chat)
        assertEquals(listOf("Mia Roth", "Tom"), conversation.people.map { it.shown })
        assertEquals("I'm in", conversation.snippet)
        assertEquals(2, conversation.unread)
        assertEquals(listOf("Mia Roth", "Tom"), chats.messages(id).map { it.from?.shown })
        assertEquals(conversation, chats.conversation(id))
    }

    @Test
    fun aSenderWithoutANumberJoinsTheOneContactOfThatName() = runBlocking {
        val chats = chats()
        // The notification names a contact, not a number.
        assertEquals(2L, chats.take(notice("j", "Jonas Anders", NoticeMessage("Hi", now - minute, "Jonas Anders"))))
        assertEquals("Hi", chats.messages(2).last().text)

        // Nobody the phone's messages know: a conversation of its own.
        val id = assertNotNull(chats.take(notice("n", "Somebody New", NoticeMessage("Hello!", now, "Somebody New"))))
        assertTrue(id < 0)
        val conversation = assertNotNull(chats.conversation(id))
        assertEquals("Somebody New", conversation.title)
        assertFalse(conversation.group)
        assertTrue(conversation.named)

        // A number in place of a name is the number.
        val other = assertNotNull(chats.take(notice("x", "+43 664 1234567", NoticeMessage("Code 1234", now, "+43 664 1234567"))))
        assertEquals(5L, other, "the thread of that number")
    }

    // -----------------------------------------------------------------------------------------
    // Answering and reading
    // -----------------------------------------------------------------------------------------

    @Test
    fun anAnswerGoesThroughTheNotificationWhileItIsShown() = runBlocking {
        val store = SampleMessages()
        val capture = ChatCapture()
        val chats = chats(store, capture)
        assertFalse(chats.sendsChat(1))
        chats.take(notice("a", "Anna Berg", fromAnna("Are you coming?", minute)))
        assertTrue(chats.sendsChat(1))

        chats.send(1, anna, "Yes, at eight")
        assertEquals(listOf("reply a: Yes, at eight"), pressed)
        assertTrue(store.sent.isEmpty(), "no SMS")
        val sent = chats.messages(1).last()
        assertTrue(sent.outgoing && sent.chat)
        assertEquals("Yes, at eight", sent.text)

        // The system app shows the answer in its notification, with the time it gave it.
        val repeated = notice("a", "Anna Berg", fromAnna("Are you coming?", minute), NoticeMessage("Yes, at eight", now + 3_000, own = true))
        assertNull(chats.take(repeated))
        assertEquals(1, chats.messages(1).count { it.text == "Yes, at eight" })

        // Once the notification is gone, the answer is an SMS.
        chats.removed("a", readThere = true)
        assertFalse(chats.sendsChat(1))
        chats.send(1, anna, "See you")
        assertEquals(1, pressed.size)
        assertEquals(1, store.sent.size)
    }

    @Test
    fun aNotificationWithoutAReplyActionIsNotAnswered() = runBlocking {
        val store = SampleMessages()
        val chats = chats(store)
        chats.take(notice("a", "Anna Berg", fromAnna("Hi", minute), buttons = false))
        assertFalse(chats.sendsChat(1))
        chats.send(1, anna, "Hello")
        assertTrue(pressed.isEmpty())
        assertEquals(1, store.sent.size)
    }

    @Test
    fun aGroupWithoutItsNotificationCannotBeAnswered() = runBlocking {
        val chats = chats()
        val id = assertNotNull(chats.take(notice("g", "Hiking", NoticeMessage("Sunday at 9?", now, "Mia"), group = true)))
        chats.send(id, "", "Yes")
        assertEquals(listOf("reply g: Yes"), pressed)

        chats.removed("g", readThere = false)
        assertFailsWith<IllegalStateException> { chats.send(id, "", "Still there?") }
        assertEquals(1, pressed.size)
    }

    @Test
    fun readingMarksTheChatReadAndPressesTheSystemAppsButton() = runBlocking {
        val chats = chats()
        chats.take(notice("a", "Anna Berg", fromAnna("Hi", minute)))
        assertEquals(3, chats.conversation(1)?.unread)
        chats.markRead(1)
        assertEquals(0, chats.conversation(1)?.unread)
        assertEquals(listOf("read a"), pressed)

        // Read in the system app instead: it takes its notification away itself.
        val id = assertNotNull(chats.take(notice("g", "Hiking", NoticeMessage("Sunday?", now, "Mia"), group = true)))
        assertEquals(id, chats.removed("g", readThere = true))
        assertEquals(0, chats.conversation(id)?.unread)
        // Swiped away, the next one stays unread.
        chats.take(notice("g", "Hiking", NoticeMessage("Hello?", now + minute, "Mia"), group = true))
        assertNull(chats.removed("g", readThere = false))
        assertEquals(1, chats.conversation(id)?.unread)
    }

    @Test
    fun aCapturedChatNotifiesAndIsAnsweredFromKpuisNotification() = runBlocking {
        val store = SampleMessages()
        val chats = chats(store)
        val notifications = RecordedNotifications()
        val notifier = MessageNotifier(chats, notifications)
        val arrival = ChatArrival(chats, notifier)

        arrival.posted(notice("a", "Anna Berg", fromAnna("Are you coming?", minute)))
        val id = MessageNotifier.idOf(1)
        val posted = assertNotNull(notifications[id])
        assertEquals("Are you coming?", posted.text)
        val before = notifications.posted.size
        arrival.posted(notice("a", "Anna Berg", fromAnna("Are you coming?", minute)))
        assertEquals(before, notifications.posted.size, "an update without news makes no sound")

        notifier.respond(NotificationResponse(id, MessageNotifier.channel.id, action = MessageNotifier.REPLY, reply = "Yes", target = null))
        assertEquals("reply a: Yes", pressed.first())
        assertTrue(store.sent.isEmpty())
        assertEquals("You: Yes", notifications[id]?.text)

        // The system app takes its notification away after the answer: kpui's goes too.
        arrival.removed("a", readThere = true)
        assertNull(notifications[id])

        // A group's notification has no reply of kpui's, but shows who wrote.
        arrival.posted(notice("g", "Hiking", NoticeMessage("Sunday at 9?", now, "Mia"), group = true))
        val group = notifications.shown.single()
        assertEquals("Hiking", group.title)
        assertEquals(listOf("Mia"), assertIs<NotificationStyle.Conversation>(group.style).messages.map { it.sender })
        assertEquals(listOf(MessageNotifier.READ), group.actions.map { it.id })
    }

    @Test
    fun aSearchFindsCapturedChats() = runBlocking {
        val chats = chats()
        chats.take(notice("a", "Anna Berg", fromAnna("The ferry leaves at noon", minute)))
        val id = assertNotNull(chats.take(notice("g", "Hiking", NoticeMessage("Ferry or train?", now, "Mia"), group = true)))
        val hits = chats.search("ferry", 10)
        assertEquals(listOf(id, 1L), hits.map { it.conversation })
        assertEquals(listOf("Ferry or train?", "The ferry leaves at noon"), hits.map { it.text })
    }

    // -----------------------------------------------------------------------------------------
    // Backup (S7)
    // -----------------------------------------------------------------------------------------

    @Test
    fun aBackupCarriesTheChatsAndARestorePutsThemBack() = runBlocking {
        val chats = chats()
        chats.take(notice("a", "Anna Berg", fromAnna("Running late", 10 * minute)))
        chats.take(notice("g", "Hiking", NoticeMessage("Sunday at 9?", now - minute, "Mia"), group = true))
        chats.send(1, anna, "No problem")
        val plain = SampleMessages().backupCount()
        assertEquals(plain + 3, chats.backupCount())

        val xml = StringBuilder(SmsBackupXml.header(chats.backupCount(), now))
        val order = ArrayList<Pair<Long, String>>()
        chats.backUp { conversation, message ->
            xml.append(SmsBackupXml.element(message, dates))
            if (message is BackupMessage.Sms) order += conversation.id to message.body
        }
        xml.append(SmsBackupXml.FOOTER)
        // A thread's chats come with its SMS, the group's at the end.
        val anna = order.indexOfFirst { it.second == "Running late" }
        assertEquals(1L, order[anna].first)
        assertEquals("No problem", order[anna + 1].second)
        assertEquals("Sunday at 9?", order.last().second)
        assertTrue(order.last().first < 0)

        // On a phone that has the SMS but lost kpui's own store, only the chats come back.
        val fresh = ChatCapture()
        val restored = ChatMessages(SampleMessages(), fresh, actions) { now }
        fun readInto(target: ChatMessages) = runBlocking {
            target.restore { keep -> SmsBackupXml.read(source(xml.toString())) { keep(it) } }
        }
        assertEquals(3, readInto(restored))
        assertEquals(listOf("Running late", "No problem"), fresh.messages("a").map { it.text })
        assertEquals(listOf(false, true), fresh.messages("a").map { it.own })
        val group = fresh.chats().first { it.group }
        assertEquals("Hiking", group.title)
        assertEquals("Mia", fresh.messages(group.key).single().sender)
        assertEquals("Running late", restored.messages(1).first { it.chat }.text)
        assertEquals(0, readInto(restored), "a second restore finds everything there")
    }

    private fun source(text: String): BackupSource = object : BackupSource {
        private var at = 0

        override fun read(buffer: CharArray): Int {
            if (at >= text.length) return -1
            val n = minOf(buffer.size, text.length - at)
            text.toCharArray(buffer, 0, at, at + n)
            at += n
            return n
        }

        override fun close() {}
    }

    // -----------------------------------------------------------------------------------------
    // On the screen
    // -----------------------------------------------------------------------------------------

    private class Access(var on: Boolean) : ChatAccess {
        var opened = 0

        override fun allowed() = on

        override fun openSettings() {
            opened++
        }
    }

    private fun open(store: ChatMessages, access: Access, default: Boolean = false): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, dates, chats = access)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r -> if (r is RoleRequest) default as Any? else r.fallback }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.has(key: String) = find { it.key == key }.isNotEmpty()

    @Test
    fun theChatsPageSaysHowTheAppRunsAndLeadsToTheAccess() {
        val access = Access(on = false)
        val (window, model) = open(chats(), access)
        assertEquals(MessagesMode.Reading, model.mode)
        assertTrue(window.shows("New messages go to another app."))

        window.click("list-menu")
        window.advance(0)
        window.clickText("Chat messages (RCS)")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(MessagesScreen.Chats, model.nav.top)
        assertTrue(window.shows("Now: SMS and MMS only"))
        assertTrue(window.shows("What it cannot do"))

        window.click("chat-access")
        assertEquals(1, access.opened)
        // The user turned it on in the system's page and came back.
        access.on = true
        model.resume()
        window.advance(0)
        assertEquals(MessagesMode.Beside, model.mode)
        assertTrue(window.shows("Now: beside Google Messages"))
        assertTrue(window.shows("kpui sees the notifications"))

        model.nav.pop()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertFalse(window.shows("New messages go to another app."), "nothing is missing beside the system's app")
    }

    @Test
    fun thePageAboutBecomingTheDefaultLeadsToKeepingChat() {
        val (window, model) = open(chats(), Access(on = false))
        window.click("not-default")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(MessagesScreen.BecomeDefault, model.nav.top)
        window.click("keep-chat")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(MessagesScreen.Chats, model.nav.top)
        assertTrue(window.shows("Now: SMS and MMS only"))
    }

    @Test
    fun besideTheSystemAppAChatIsMarkedAndAnsweredAsChat() {
        val store = SampleMessages()
        val chats = chats(store)
        runBlocking { chats.take(notice("a", "Anna Berg", fromAnna("Are you coming?", minute))) }
        val (window, model) = open(chats, Access(on = true))
        assertTrue(window.shows("Are you coming?"), "the list shows the chat's words")

        window.click("conversation-1")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("11:59 · Chat"), "the mark of a message from the notification")
        assertEquals(listOf("read a"), pressed, "opening it reads it in the system app too")
        assertTrue(model.repliesAsChat(model.open!!))
        assertFalse(window.has("attach"), "a reply action takes words alone")
        assertFalse(window.has("record"))

        window.click("composer")
        window.window.textInput("Yes, at eight")
        window.advance(0)
        window.click("send")
        window.advance(0)
        assertEquals("reply a: Yes, at eight", pressed.last())
        assertTrue(store.sent.isEmpty())
        assertTrue(window.shows("Yes, at eight"))
        assertEquals("", model.draft)

        // The system app took its notification away: the next answer is an SMS, and says so first.
        runBlocking { chats.removed("a", readThere = true) }
        window.advance(0)
        assertFalse(model.repliesAsChat(model.open!!))
        assertTrue(window.shows("Your message goes as SMS."))
        window.click("composer")
        window.window.textInput("Leaving now")
        window.advance(0)
        window.click("send")
        window.advance(0)
        assertEquals(1, store.sent.size)
        assertEquals(2, pressed.size)
    }

    @Test
    fun aChatOfItsOwnShowsInTheListAndSaysWhenItCannotBeAnswered() {
        val chats = chats()
        val id = runBlocking {
            chats.take(notice("g", "Hiking", NoticeMessage("Sunday at 9?", now - minute, "Mia"), NoticeMessage("I'm in", now, "Tom"), group = true))
        }!!
        val (window, model) = open(chats, Access(on = true))
        assertTrue(window.shows("Hiking"))
        assertTrue(window.shows("Chat"))

        window.click("conversation-$id")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Mia") && window.shows("Tom"), "who wrote, above their messages")
        assertTrue(window.has("composer"))

        runBlocking { chats.removed("g", readThere = false) }
        window.advance(0)
        assertFalse(window.has("composer"))
        assertTrue(window.shows("You can answer here while"))
        assertFalse(model.canWrite(model.open!!))

        // A long press deletes a captured message, which is kpui's own, without the role.
        model.choose(model.messages.last())
        window.advance(0)
        window.click("message-delete")
        window.advance(0)
        window.click("delete-confirm")
        window.advance(0)
        assertEquals(listOf("Sunday at 9?"), runBlocking { chats.messages(id) }.map { it.text })
    }

    @Test
    fun asTheDefaultAppNothingChangesAndThePageSaysWhy() {
        val (window, model) = open(chats(), Access(on = true), default = true)
        assertEquals(MessagesMode.Default, model.mode)
        model.showChats()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Now: kpui is your messages app"))
        assertFalse(window.has("chat-access"))
    }

    @Test
    fun theChatsPageComesBackAfterAndroidDroppedTheApp() {
        // Issue #28: the activity made again has a new model, which opens on the page left open.
        val (window, model) = open(chats(), Access(on = true))
        model.showChats()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        val saver = model.stateSaver()
        window.dispose()

        val (again, restored) = open(chats(), Access(on = true))
        saver.saveInto(restored.stateSaver())
        again.advance(0)
        assertEquals(listOf(MessagesScreen.Conversations, MessagesScreen.Chats), restored.nav.stack)
        assertTrue(again.shows("Now: beside Google Messages"))
    }
}
