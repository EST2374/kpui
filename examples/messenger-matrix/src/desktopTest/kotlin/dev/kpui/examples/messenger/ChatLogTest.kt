package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.store.RoomOutboxMessage
import de.connect2x.trixnity.client.store.TimelineEvent
import de.connect2x.trixnity.client.store.TimelineEvent.Gap.GapBefore
import de.connect2x.trixnity.core.model.EventId
import de.connect2x.trixnity.core.model.RoomId
import de.connect2x.trixnity.core.model.UserId
import de.connect2x.trixnity.core.model.events.ClientEvent.RoomEvent
import de.connect2x.trixnity.core.model.events.MessageEventContent
import de.connect2x.trixnity.core.model.events.RedactedMessageEventContentImpl
import de.connect2x.trixnity.core.model.events.UnsignedRoomEventData.UnsignedMessageEventData
import de.connect2x.trixnity.core.model.events.m.ReactionEventContent
import de.connect2x.trixnity.core.model.events.m.RelatesTo
import de.connect2x.trixnity.core.model.events.m.room.MemberEventContent
import de.connect2x.trixnity.core.model.events.m.room.Membership
import de.connect2x.trixnity.core.model.events.m.room.RedactionEventContent
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent.TextBased.Emote
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent.TextBased.Text
import dev.kpui.examples.apps.chat.MessageState
import dev.kpui.examples.apps.chat.Person
import dev.kpui.examples.apps.chat.Reaction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** What a chat shows of the events a server tells, without a server. */
class ChatLogTest {
    private val anna = UserId("@anna:example.org")
    private val ben = UserId("@ben:example.org")
    private val room = RoomId("!room:example.org")
    private val log = ChatLog()
    private var time = 0L

    private fun event(id: String, from: UserId, content: MessageEventContent, transaction: String? = null, start: Boolean = false) = TimelineEvent(
        RoomEvent.MessageEvent(content, EventId(id), from, room, ++time, UnsignedMessageEventData(transactionId = transaction)),
        previousEventId = if (start) null else EventId("before-$id"), gap = if (start) GapBefore("more") else null,
    )

    private fun say(id: String, from: UserId, text: String, relatesTo: RelatesTo? = null) = log.addLast(event(id, from, Text(text, relatesTo = relatesTo)))

    private fun change(id: String, from: UserId, of: String, text: String) = say(id, from, "* $text", RelatesTo.Replace(EventId(of), Text(text)))

    private fun react(id: String, from: UserId, to: String, emoji: String) =
        log.addLast(event(id, from, ReactionEventContent(RelatesTo.Annotation(EventId(to), emoji))))

    private fun read(group: Boolean = false, seen: Map<UserId, Set<EventId>> = emptyMap(), outbox: List<RoomOutboxMessage<*>> = emptyList()) =
        log.read(anna, group, seen, outbox) { Person(it.localpart.replaceFirstChar(Char::uppercase), 0f, it.full) }

    private fun waiting(transaction: String, text: String, sentAs: String? = null, error: RoomOutboxMessage.SendError? = null) = RoomOutboxMessage(
        room, transaction, Text(text), Instant.fromEpochMilliseconds(++time), sentAt = sentAs?.let { Instant.fromEpochMilliseconds(time) },
        eventId = sentAs?.let(::EventId), sendError = error,
    )

    @Test
    fun aChangeCountsOnlyWhenItIsTheWriters() {
        say("1", ben, "at eight")
        change("2", ben, of = "1", "at nine")
        change("3", anna, of = "1", "never")
        val message = read().messages.single()
        assertEquals("at nine" to true, message.text to message.edited)
        change("4", ben, of = "1", "at ten")
        assertEquals("at ten", read().messages.single().text)
        // A change taken back leaves the one before it.
        log.addLast(event("5", ben, RedactionEventContent(redacts = EventId("4"))))
        assertEquals("at nine", read().messages.single().text)
    }

    @Test
    fun emojisAreCountedByWhoGaveThem() {
        say("1", ben, "Look")
        react("2", anna, "1", "👍")
        react("3", ben, "1", "👍")
        react("4", ben, "1", "👍")
        react("5", ben, "1", "🎉")
        assertEquals(listOf(Reaction("👍", 2, mine = true), Reaction("🎉", 1)), read().messages.single().reactions)
        assertEquals(EventId("2") to "👍", log.reaction(EventId("1"), anna))
        assertNull(log.reaction(EventId("1"), anna, "🎉"))
        log.addLast(event("6", anna, RedactionEventContent(redacts = EventId("2"))))
        assertEquals(listOf(Reaction("👍", 1), Reaction("🎉", 1)), read().messages.single().reactions)
        assertNull(log.reaction(EventId("1"), anna), "it was taken back")
    }

    @Test
    fun whatWasDeletedLeavesAGap() {
        say("1", ben, "secret")
        react("2", anna, "1", "👍")
        log.addLast(event("3", ben, RedactionEventContent(redacts = EventId("1"))))
        // As the server tells it later, when the words are gone there too.
        log.addLast(event("4", ben, RedactedMessageEventContentImpl("m.room.message")))
        log.addLast(event("5", ben, RedactedMessageEventContentImpl("m.reaction")))
        val messages = read().messages
        assertEquals(listOf("1", "4"), messages.map { it.id }, "an emoji taken back is no message")
        assertTrue(messages.all { it.deleted && it.text.isEmpty() && it.reactions.isEmpty() })
    }

    @Test
    fun unreadIsWhatCameAfterTheLastThingReadOrWritten() {
        say("1", ben, "one")
        say("2", ben, "two")
        say("3", ben, "three")
        assertFalse(read().unreadKnown, "how far the user has read could be further back")
        assertEquals(1, read(seen = mapOf(anna to setOf(EventId("2")))).unread)
        say("4", anna, "four")
        say("5", ben, "five")
        change("6", ben, of = "5", "5")
        val reading = read(seen = mapOf(anna to setOf(EventId("2"))))
        assertEquals(1 to true, reading.unread to reading.unreadKnown)
    }

    @Test
    fun theSecondTickNeedsAReader() {
        say("1", anna, "one")
        // Somebody who comes in has not read what was said.
        log.addLast(TimelineEvent(RoomEvent.StateEvent(MemberEventContent(membership = Membership.JOIN), EventId("2"), ben, room, ++time, stateKey = ben.full), previousEventId = EventId("1")))
        assertEquals(listOf(MessageState.Sent), read().messages.map { it.state })
        assertEquals(listOf(MessageState.Read), read(seen = mapOf(ben to setOf(EventId("2")))).messages.map { it.state })
        say("3", ben, "two")
        say("4", anna, "three")
        assertEquals(listOf(MessageState.Read, MessageState.Sent), read().messages.filter { it.mine }.map { it.state }, "who answers has read")
    }

    @Test
    fun whatWaitsIsShownOnce() {
        val outbox = listOf(waiting("t1", "one", sentAs = "1"), waiting("t2", "two"), waiting("t3", "three", error = RoomOutboxMessage.SendError.NoEventPermission))
        assertEquals(
            listOf("1" to MessageState.Sent, "t2" to MessageState.Sending, "t3" to MessageState.Failed),
            read(outbox = outbox).messages.map { it.id to it.state },
        )
        log.addLast(event("1", anna, Text("one")))
        // The server's list can be faster than its answer: then only the transaction tells.
        log.addLast(event("2", anna, Text("two"), transaction = "t2"))
        assertEquals(listOf("1", "2", "t3"), read(outbox = outbox).messages.map { it.id })
    }

    @Test
    fun aGroupNamesWhoWrote() {
        say("1", ben, "Hello")
        say("2", anna, "Hello", RelatesTo.Reply(RelatesTo.ReplyTo(EventId("1"))))
        log.addLast(event("3", ben, Emote("waves")))
        val group = read(group = true).messages
        assertEquals(listOf("Ben", null, "Ben"), group.map { it.sender?.name })
        assertEquals("1", group[1].replyTo)
        assertEquals("* Ben waves", group[2].text)
        assertTrue(read().messages.all { it.sender == null })
    }
}
