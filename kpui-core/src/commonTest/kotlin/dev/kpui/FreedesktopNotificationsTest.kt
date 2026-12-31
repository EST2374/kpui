package dev.kpui

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [FreedesktopNotifications] with a desktop made up of its messages: a bus and who shows notifications on it. */
class FreedesktopNotificationsTest {
    /**
     * The other side of the socket. It answers at once, and once everything it said has been read it
     * goes on with the next of [steps]; the connection ends after the last.
     */
    private class Desktop(private val abilities: List<String>, private var there: Boolean = true) : BusSocket {
        val steps = ArrayList<() -> Unit>()

        /** What [FreedesktopNotifications] called, `GetCapabilities` and the bus's own aside. */
        val calls = ArrayList<BusMessage>()
        val notified get() = calls.filter { it.member == "Notify" }.map { it.args }
        val closed get() = calls.filter { it.member == "CloseNotification" }.map { it.args.first() }
        var answers = true
        private val held = ArrayList<BusMessage>()
        private val said = ArrayList<ByteArray>()
        private var serial = 0L
        private var lastNumber = 0L
        var ended = false

        private fun say(message: BusMessage) { said.add(message.encode(++serial)) }

        fun signal(member: String, signature: String, vararg args: Any?) =
            say(BusMessage(BusMessage.SIGNAL, FreedesktopNotifications.PATH, FreedesktopNotifications.SERVICE, member, signature = signature, args = args.toList()))

        /** The program that shows them comes, goes or is another one now. */
        fun owner(there: Boolean) {
            this.there = there
            say(
                BusMessage(
                    BusMessage.SIGNAL, "/org/freedesktop/DBus", BusClient.BUS, "NameOwnerChanged", signature = "sss",
                    args = listOf(FreedesktopNotifications.SERVICE, ":1.1", if (there) ":1.2" else ""),
                ),
            )
        }

        override fun write(bytes: ByteArray): Boolean {
            if (bytes[0] == 0.toByte()) {
                said.add("DATA\r\nOK 1\r\n".encodeToByteArray())
                return true
            }
            val call = BusMessage.decode(bytes, 0, bytes.size)
            if (call.destination == FreedesktopNotifications.SERVICE && call.member != "GetCapabilities") calls.add(call)
            if (answers) answer(call) else held.add(call)
            return true
        }

        fun answerHeld() {
            answers = true
            held.forEach(::answer)
            held.clear()
        }

        private fun answer(call: BusMessage) {
            if (!call.wantsReply) return
            if (call.destination == FreedesktopNotifications.SERVICE && !there) {
                return say(BusMessage(BusMessage.ERROR, error = "org.freedesktop.DBus.Error.ServiceUnknown", replyTo = call.serial))
            }
            val (signature, args) = when (call.member) {
                "GetCapabilities" -> "as" to listOf(abilities)
                "Notify" -> "u" to listOf((call.args[1] as Long).takeIf { it != 0L } ?: ++lastNumber)
                else -> "s" to listOf("")
            }
            say(BusMessage(BusMessage.RETURN, replyTo = call.serial, signature = signature, args = args))
        }

        override fun read(into: ByteArray): Int {
            while (said.isEmpty() && !ended) (steps.removeFirstOrNull() ?: return 0)()
            val next = said.removeFirstOrNull() ?: return 0
            if (next.size > into.size) said.add(0, next.copyOfRange(into.size, next.size))
            next.copyInto(into, 0, 0, minOf(next.size, into.size))
            return minOf(next.size, into.size)
        }

        override fun end() { ended = true }
        override fun close() { ended = true }
    }

    private val responses = ArrayList<NotificationResponse>()
    private var listen: (() -> Unit)? = null
    private val chats = NotificationChannel("chats", "Chats")

    private fun host(desktop: Desktop) = FreedesktopNotifications("chat", "Chat", "chat-icon", { desktop }, { listen = it; {} }, { responses += it })

    private fun plain(id: String = "one", text: String = "Text", alertOnce: Boolean = false, ongoing: Boolean = false) =
        Notification(id, chats, "Title", text, target = "place/$id", actions = listOf(NotificationAction("read", "Mark as read")), alertOnce = alertOnce, ongoing = ongoing)

    private fun hints(args: List<Any?>) = (args[6] as Map<*, *>).mapValues { (it.value as BusVariant).value }

    private val all = listOf("body", "actions", "body-markup")

    @Test
    fun aNotificationIsWhatTheDesktopIsTold() {
        val desktop = Desktop(all)
        val host = host(desktop)
        host.post(plain(text = "-n <b>5 & 6</b>"))
        listen!!()
        val args = desktop.notified.single()
        assertEquals(listOf<Any?>("Chat", 0L, "chat-icon", "Title", "-n &lt;b&gt;5 &amp; 6&lt;/b&gt;", listOf("default", "Open", "read", "Mark as read")), args.take(6))
        assertEquals(mapOf<Any?, Any?>("desktop-entry" to "chat", "urgency" to 1.toByte()), hints(args))
        assertEquals(-1, args[7])
    }

    @Test
    fun aDesktopIsAskedOnlyForWhatItCan() {
        val desktop = Desktop(listOf("body"))
        val host = host(desktop)
        host.post(plain(text = "a < b & c"))
        listen!!()
        val args = desktop.notified.single()
        assertEquals("a < b & c", args[4], "it reads no marks, so there are none to be told from")
        assertEquals(emptyList<String>(), args[5])
    }

    @Test
    fun clicksAndButtonsComeBackAsResponses() {
        val desktop = Desktop(all)
        val host = host(desktop)
        host.post(plain("one"))
        host.post(plain("two"))
        desktop.steps += { desktop.signal("ActionInvoked", "us", 2L, "default") }
        desktop.steps += { desktop.signal("NotificationClosed", "uu", 2L, 2L) }
        desktop.steps += { desktop.signal("ActionInvoked", "us", 1L, "read") }
        // Somebody else's, one that is gone, and a button it does not have.
        desktop.steps += { desktop.signal("ActionInvoked", "us", 99L, "default") }
        desktop.steps += { desktop.signal("ActionInvoked", "us", 2L, "default") }
        desktop.steps += { desktop.signal("ActionInvoked", "us", 1L, "other") }
        listen!!()
        assertEquals(
            listOf(NotificationResponse("two", "chats", target = "place/two"), NotificationResponse("one", "chats", "read", target = "place/one")),
            responses,
        )
    }

    @Test
    fun theSameIdTakesThePlaceOfTheOneBefore() {
        val desktop = Desktop(all)
        val host = host(desktop)
        host.post(plain(text = "First", alertOnce = true))
        desktop.steps += { host.post(plain(text = "Second", alertOnce = true)) }
        desktop.steps += { host.cancel("one") }
        desktop.steps += { host.post(plain(text = "Third", alertOnce = true)) }
        // The user puts it away, so the next one is new again.
        desktop.steps += { desktop.signal("NotificationClosed", "uu", 2L, 2L) }
        desktop.steps += { host.post(plain(text = "Fourth", alertOnce = true)) }
        listen!!()
        assertEquals(listOf<Any?>("First" to 0L, "Second" to 1L, "Third" to 0L, "Fourth" to 0L), desktop.notified.map { it[4] to it[1] })
        assertEquals(listOf(null, true, null, null), desktop.notified.map { hints(it)["suppress-sound"] }, "only an update is quiet")
        assertEquals(listOf<Any?>(1L), desktop.closed)
    }

    @Test
    fun ofManyPostsInARowTheLastOneGoesOut() {
        val desktop = Desktop(all)
        val host = host(desktop)
        host.post(plain(text = "0 %"))
        desktop.steps += {
            desktop.answers = false
            for (i in 1..50) host.post(plain(text = "$i %"))
        }
        desktop.steps += { desktop.answerHeld() }
        listen!!()
        assertEquals(listOf<Any?>("0 %" to 0L, "1 %" to 1L, "50 %" to 1L), desktop.notified.map { it[4] to it[1] })
    }

    @Test
    fun oneCancelledBeforeItsNumberCameGoesAllTheSame() {
        val desktop = Desktop(all)
        val host = host(desktop)
        host.post(plain("first"))
        desktop.steps += { desktop.answers = false; host.post(plain("one")); host.cancel("one") }
        desktop.steps += { desktop.answerHeld() }
        listen!!()
        assertEquals(listOf<Any?>(2L), desktop.closed)
    }

    @Test
    fun aConversationIsItsMessagesWithAPicture() {
        val desktop = Desktop(all + "inline-reply")
        val host = host(desktop)
        // Red on the left and nothing on the right.
        val picture = imageOfPixels(256, 128, IntArray(256 * 128) { if (it % 256 < 128) 0xffff0000.toInt() else 0 })
        fun chat(title: String?) = Notification(
            "chat", chats, title ?: "Maya", "the newest", target = "chat/1",
            actions = listOf(NotificationAction("answer", "Reply", reply = "Message"), NotificationAction("default", "Mute")),
            style = NotificationStyle.Conversation(
                listOf(NotificationMessage("Who comes?", 0L, "Maya"), NotificationMessage("Me", 0L, null)), conversationTitle = title, icon = picture,
            ),
        )
        host.post(chat("Crew"))
        desktop.steps += { host.post(chat(null)) }
        desktop.steps += { desktop.signal("NotificationReplied", "us", 1L, "On my way") }
        desktop.steps += { desktop.signal("ActionInvoked", "us", 1L, "kpui-default") }
        listen!!()
        val (group, single) = desktop.notified
        assertEquals("Maya: Who comes?\nYou: Me", group[4])
        assertEquals("Who comes?\nYou: Me", single[4])
        assertEquals(listOf("default", "Open", "inline-reply", "Reply", "kpui-default", "Mute"), group[5], "a click stays one, whatever a button is called")
        val hints = hints(group)
        assertEquals("im.received", hints["category"])
        assertEquals("Message", hints["x-kde-reply-placeholder-text"])
        val image = hints["image-data"] as List<*>
        assertEquals(listOf<Any?>(128, 64, 512, true, 8, 4), image.take(6))
        val bytes = image[6] as ByteArray
        assertContentEquals(byteArrayOf(-1, 0, 0, -1), bytes.copyOfRange(0, 4))
        assertContentEquals(ByteArray(4), bytes.copyOfRange(bytes.size - 4, bytes.size))
        assertEquals(
            listOf(
                NotificationResponse("chat", "chats", "answer", "On my way", "chat/1"),
                NotificationResponse("chat", "chats", "default", target = "chat/1"),
            ),
            responses,
        )
    }

    @Test
    fun withoutAFieldInTheNotificationThereIsNoButtonForAnAnswer() {
        val desktop = Desktop(all)
        val host = host(desktop)
        host.post(Notification("chat", chats, "Maya", "Hi", actions = listOf(NotificationAction("answer", "Reply", reply = "Message"))))
        listen!!()
        assertEquals(listOf("default", "Open"), desktop.notified.single()[5])
        assertFalse("x-kde-reply-placeholder-text" in hints(desktop.notified.single()))
    }

    @Test
    fun aCallStaysAndACountInTheBackgroundIsQuiet() {
        val desktop = Desktop(all)
        val host = host(desktop)
        val calls = NotificationChannel("calls", "Calls", NotificationImportance.High, sound = false)
        val answers = listOf(NotificationAction("yes", "Answer"), NotificationAction("no", "Decline"))
        host.post(Notification("call", calls, "Anna", "Incoming call", actions = answers, style = NotificationStyle.Call("Anna", answer = "yes", decline = "no")))
        host.post(Notification("load", NotificationChannel("loads", "Downloads", NotificationImportance.Low), "Loading", ongoing = true))
        listen!!()
        val (call, load) = desktop.notified
        assertEquals(0, call[7])
        assertEquals(mapOf<Any?, Any?>("desktop-entry" to "chat", "urgency" to 2.toByte(), "category" to "call.incoming", "suppress-sound" to true), hints(call))
        assertEquals(0, load[7])
        assertEquals(mapOf<Any?, Any?>("desktop-entry" to "chat", "urgency" to 0.toByte(), "resident" to true), hints(load))
    }

    @Test
    fun whileNobodyShowsThemTheyWait() {
        val desktop = Desktop(all, there = false)
        val host = host(desktop)
        host.post(plain("one"))
        host.post(plain("two"))
        desktop.steps += { assertEquals(0, desktop.calls.size); host.cancel("one"); desktop.owner(there = true) }
        listen!!()
        assertEquals(listOf<Any?>("place" to 0L), desktop.notified.map { "place" to it[1] })
        assertNull(responses.firstOrNull())
    }

    @Test
    fun theyDoNotWaitWithoutEnd() {
        val desktop = Desktop(all, there = false)
        val host = host(desktop)
        for (i in 1..100) host.post(plain("$i", text = "$i"))
        desktop.steps += { desktop.owner(there = true) }
        listen!!()
        assertEquals((69..100).map { "$it" }, desktop.notified.map { it[4] })
    }

    @Test
    fun whoeverComesNextKnowsNoneOfTheOldOnes() {
        val desktop = Desktop(all)
        val host = host(desktop)
        host.post(plain("one"))
        desktop.steps += { desktop.owner(there = false) }
        desktop.steps += { desktop.owner(there = true) }
        // The number is another program's now.
        desktop.steps += { desktop.signal("ActionInvoked", "us", 1L, "default") }
        desktop.steps += { host.post(plain("one")) }
        listen!!()
        assertTrue(responses.isEmpty())
        assertEquals(listOf<Any?>(0L, 0L), desktop.notified.map { it[1] })
    }

    @Test
    fun theProgramTakesItsNotificationsAlong() {
        for (keep in listOf(false, true)) {
            val desktop = Desktop(all)
            val host = host(desktop)
            host.post(plain("one"))
            desktop.steps += { host.post(plain("two")); host.close(keep); host.post(plain("three")) }
            desktop.steps += { error("the connection has ended with the last answer") }
            listen!!()
            assertTrue(desktop.ended)
            assertEquals(2, desktop.notified.size)
            assertEquals(if (keep) emptyList() else listOf<Any?>(1L, 2L), desktop.closed)
        }
    }

    @Test
    fun aProgramThatShowedNothingEndsAtOnce() {
        val desktop = Desktop(all)
        host(desktop).close()
        assertNull(listen, "no thread was started for it")
        // Nobody shows them, and nobody will: the end does not wait for that.
        val none = Desktop(all, there = false)
        val host = host(none)
        host.post(plain())
        none.steps += { host.close() }
        none.steps += { error("it still listens") }
        assertNotNull(listen)()
        assertTrue(none.ended)
    }

    @Test
    fun withoutABusNothingHappens() {
        val host = FreedesktopNotifications("chat", "Chat", "", { null }, { listen = it; {} }, { responses += it })
        host.post(plain())
        listen!!()
        listen = null
        host.post(plain())
        assertNotNull(listen, "the next one looks again")()
        host.cancel("one")
        host.close()
    }
}
