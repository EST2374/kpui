package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.store.RoomOutboxMessage
import de.connect2x.trixnity.client.store.TimelineEvent
import de.connect2x.trixnity.client.store.TimelineEvent.Gap.GapBefore
import de.connect2x.trixnity.clientserverapi.model.media.FileTransferProgress
import de.connect2x.trixnity.core.model.EventId
import de.connect2x.trixnity.core.model.RoomId
import de.connect2x.trixnity.core.model.UserId
import de.connect2x.trixnity.core.model.events.ClientEvent.RoomEvent
import de.connect2x.trixnity.core.model.events.MessageEventContent
import de.connect2x.trixnity.core.model.events.RedactedMessageEventContentImpl
import de.connect2x.trixnity.core.model.events.StateEventContent
import de.connect2x.trixnity.core.model.events.UnsignedRoomEventData.UnsignedMessageEventData
import de.connect2x.trixnity.core.model.events.UnsignedRoomEventData.UnsignedStateEventData
import de.connect2x.trixnity.core.model.events.m.ReactionEventContent
import de.connect2x.trixnity.core.model.events.m.RelatesTo
import de.connect2x.trixnity.core.model.events.m.room.AvatarEventContent
import de.connect2x.trixnity.core.model.events.m.room.CreateEventContent
import de.connect2x.trixnity.core.model.events.m.room.EncryptedMessageEventContent
import de.connect2x.trixnity.core.model.events.m.room.JoinRulesEventContent
import de.connect2x.trixnity.core.model.keys.MegolmMessageValue
import de.connect2x.trixnity.core.model.events.m.room.MemberEventContent
import de.connect2x.trixnity.core.model.events.m.room.Membership
import de.connect2x.trixnity.core.model.events.m.room.NameEventContent
import de.connect2x.trixnity.core.model.events.m.room.PowerLevelsEventContent
import de.connect2x.trixnity.core.model.events.m.room.RedactionEventContent
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent.TextBased.Emote
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent.TextBased.Text
import de.connect2x.trixnity.core.model.keys.EncryptionAlgorithm
import dev.kpui.examples.apps.chat.MessageState
import dev.kpui.examples.apps.chat.Person
import dev.kpui.examples.apps.chat.Reaction
import kotlinx.serialization.json.buildJsonObject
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

    private fun ask(id: String, from: UserId, most: Int = 1, secret: Boolean = false) =
        log.addLast(event(id, from, PollStart("Which evening?", listOf(PollStart.Answer("a", "Friday"), PollStart.Answer("b", "Saturday")), most, secret)))

    private fun vote(id: String, from: UserId, poll: String, vararg picks: String) = log.addLast(event(id, from, PollVote(EventId(poll), picks.toList())))

    private fun end(id: String, from: UserId, poll: String) = log.addLast(event(id, from, PollEnd("Over", RelatesTo.Reference(EventId(poll)))))

    private fun votes(poll: String, moderators: Set<UserId> = emptySet()) = poll(poll, moderators).options.map { it.votes }

    private fun poll(id: String, moderators: Set<UserId> = emptySet()) =
        log.read(anna, group = true, emptyMap(), emptyList(), moderators) { Person(it.localpart, 0f, it.full) }.messages.first { it.id == id }.poll!!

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
    fun theNewestVoteOfEverybodyCounts() {
        ask("1", ben)
        vote("2", anna, "1", "a")
        vote("3", ben, "1", "a")
        assertEquals(listOf(2, 0), votes("1"))
        vote("4", anna, "1", "b")
        assertEquals(listOf(1, 1), votes("1"))
        assertEquals(listOf(false, true), poll("1").options.map { it.mine })
        // One answer too many is cut off, and one that nobody was offered is no vote.
        vote("5", ben, "1", "b", "a")
        assertEquals(listOf(0, 2), votes("1"))
        vote("6", ben, "1", "c")
        assertEquals(listOf(0, 1), votes("1"))
        // Whoever takes a vote back has the one before it, and an empty one is none.
        log.addLast(event("7", ben, RedactionEventContent(redacts = EventId("6"))))
        assertEquals(listOf(0, 2), votes("1"))
        vote("8", anna, "1")
        assertEquals(listOf(0, 1), votes("1"))
        val reading = read(group = true)
        assertEquals(listOf("Poll: Which evening?"), reading.messages.map { it.summary }, "votes are no messages")
    }

    @Test
    fun severalAnswersOfOnePersonCountWhereTheyMayPickThem() {
        ask("1", ben, most = 2)
        vote("2", anna, "1", "b", "a")
        vote("3", ben, "1", "b", "b")
        assertEquals(listOf(1, 2), votes("1"))
    }

    @Test
    fun aVoteThatCanNotBeOpenedIsSaidToBeMissing() {
        fun locked(id: String, from: UserId, about: RelatesTo?) = log.addLast(
            event(id, from, EncryptedMessageEventContent.MegolmEncryptedMessageEventContent(MegolmMessageValue("x"), sessionId = "s", relatesTo = about)).copy(content = Result.failure(Exception("no key"))),
        )
        ask("1", ben)
        vote("2", ben, "1", "a")
        vote("3", cleo, "1", "a")
        assertEquals(listOf(2, 0) to 0, votes("1") to poll("1").unread)
        // What she picked before may no longer be her vote.
        locked("4", cleo, RelatesTo.Reference(EventId("1")))
        locked("5", cleo, RelatesTo.Reference(EventId("1")))
        assertEquals(listOf(1, 0) to 1, votes("1") to poll("1").unread)
        // Something else that can't be read is about nothing here.
        locked("6", ben, null)
        locked("7", ben, RelatesTo.Reference(EventId("2")))
        assertEquals(listOf(1, 0) to 1, votes("1") to poll("1").unread)
        vote("8", cleo, "1", "b")
        assertEquals(listOf(1, 1) to 0, votes("1") to poll("1").unread)
        end("9", ben, "1")
        locked("10", anna, RelatesTo.Reference(EventId("1")))
        assertEquals(0, poll("1").unread, "too late to be a vote")
    }

    @Test
    fun aPollEndsWhenItsWriterSaysSo() {
        ask("1", ben, secret = true)
        vote("2", ben, "1", "a")
        end("3", anna, "1")
        assertEquals(false to false, poll("1").ended to poll("1").showsVotes)
        end("4", ben, "1")
        vote("5", anna, "1", "b")
        end("6", ben, "1")
        val over = poll("1")
        assertEquals(true to true, over.ended to over.showsVotes)
        assertEquals(listOf("Friday"), over.winners.map { it.text }, "a vote after the end is none")
        assertEquals(listOf("Ben ended the poll “Which evening?”"), read(group = true).notes.map { it.text })
        // Whoever may delete the poll may end it too.
        assertEquals(setOf(anna, ben), log.enders)
        assertEquals(listOf(1, 0), votes("1", setOf(anna)))
    }

    @Test
    fun aPollIsChangedAndDeletedAsAMessage() {
        ask("1", ben)
        val new = PollStart("Which morning?", listOf(PollStart.Answer("a", "Sunday")))
        log.addLast(event("2", anna, new.copy(relatesTo = RelatesTo.Replace(EventId("1"), new))))
        assertEquals("Which evening?", poll("1").question, "it is not hers")
        log.addLast(event("3", ben, new.copy(relatesTo = RelatesTo.Replace(EventId("1"), new))))
        assertEquals("Which morning?" to true, read().messages.single().let { it.poll!!.question to it.edited })
        log.addLast(event("4", ben, RedactionEventContent(redacts = EventId("1"))))
        log.addLast(event("5", ben, RedactedMessageEventContentImpl("org.matrix.msc3381.poll.start")))
        log.addLast(event("6", ben, RedactedMessageEventContentImpl("org.matrix.msc3381.poll.response")))
        val left = read().messages
        assertEquals(listOf("1", "5"), left.map { it.id })
        assertTrue(left.all { it.deleted && it.poll == null })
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
    fun aFileOnItsWaySaysHowMuchOfItIsThere() {
        val file = waiting("t1", "one")
        fun progress(outbox: RoomOutboxMessage<*> = file) = read(outbox = listOf(outbox)).messages.single().progress
        assertEquals(null, progress(), "it waits")
        file.mediaUploadProgress.value = FileTransferProgress(5_000_000, 10_000_000)
        assertEquals(0.28f, progress(), "in steps, and only what has left for certain")
        file.mediaUploadProgress.value = FileTransferProgress(500_000, 500_000)
        assertEquals(0f, progress(), "it may still be here")
        file.mediaUploadProgress.value = FileTransferProgress(30_000, null)
        assertEquals(null, progress())
        val failed = waiting("t2", "two", error = RoomOutboxMessage.SendError.NoMediaPermission)
        failed.mediaUploadProgress.value = FileTransferProgress(30_000, 100_000)
        assertEquals(null, progress(failed))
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

    private val cleo = UserId("@cleo:example.org")

    /** What the server tells besides messages: [content] from [from], and what was there before. */
    private fun state(from: UserId, content: StateEventContent, before: StateEventContent? = null, of: UserId? = null) {
        val id = "s${++time}"
        log.addLast(TimelineEvent(RoomEvent.StateEvent(content, EventId(id), from, room, time, UnsignedStateEventData(previousContent = before), of?.full.orEmpty()), previousEventId = EventId("before-$id")))
    }

    private fun member(from: UserId, of: UserId, now: Membership, before: Membership? = null) =
        state(from, MemberEventContent(membership = now), before?.let { MemberEventContent(membership = it) }, of)

    private fun notes() = read(group = true).notes.map { it.text }

    @Test
    fun aGroupSaysWhoComesAndGoes() {
        state(ben, CreateEventContent())
        member(ben, ben, Membership.JOIN)
        state(ben, PowerLevelsEventContent(users = mapOf(ben to 100)))
        state(ben, NameEventContent("Hikers"))
        assertEquals(listOf("Ben made this group"), notes(), "all of it is one thing to a person")
        member(ben, anna, Membership.INVITE)
        member(ben, cleo, Membership.INVITE)
        member(anna, anna, Membership.JOIN, Membership.INVITE)
        member(cleo, cleo, Membership.JOIN, Membership.INVITE)
        say("1", ben, "Hello")
        // Another name is no news, in the words of a server that says what was before and of one that doesn't.
        state(cleo, MemberEventContent(displayName = "Cleo M.", membership = Membership.JOIN), MemberEventContent(membership = Membership.JOIN), cleo)
        member(cleo, cleo, Membership.JOIN)
        member(cleo, cleo, Membership.LEAVE, Membership.JOIN)
        member(ben, cleo, Membership.INVITE, Membership.LEAVE)
        member(cleo, cleo, Membership.LEAVE, Membership.INVITE)
        member(anna, cleo, Membership.INVITE, Membership.LEAVE)
        member(anna, cleo, Membership.LEAVE, Membership.INVITE)
        member(ben, anna, Membership.LEAVE, Membership.JOIN)
        assertEquals(
            listOf(
                "Ben made this group", "Ben asked you and Cleo to join", "You and Cleo joined",
                "Cleo left", "Ben asked Cleo to join", "Cleo said no", "You asked Cleo to join", "You took back the invite for Cleo", "Ben removed you",
            ),
            notes(),
        )
        assertEquals(listOf(null, null, null) + List(6) { "1" }, read(group = true).notes.map { it.after })
        assertEquals(emptyList(), read().notes, "a chat of two needs none of it")
        assertEquals(1, read(group = true).messages.size)
    }

    @Test
    fun aGroupSaysWhatItIsCalledAndWhoRunsIt() {
        say("1", ben, "Hello")
        state(ben, NameEventContent("Hikers"), NameEventContent("Hiking"))
        state(ben, AvatarEventContent("mxc://example.org/1"))
        state(anna, AvatarEventContent(null), AvatarEventContent("mxc://example.org/1"))
        val before = PowerLevelsEventContent(users = mapOf(ben to 100))
        val both = PowerLevelsEventContent(users = mapOf(ben to 100, anna to 100, cleo to 100))
        state(ben, both, before)
        state(ben, both.copy(invite = 50), both)
        state(ben, PowerLevelsEventContent(users = mapOf(ben to 100, cleo to 100)), both)
        state(ben, before, PowerLevelsEventContent(users = mapOf(ben to 100, cleo to 50)))
        assertEquals(
            listOf(
                "Ben called the group “Hikers”", "Ben changed the group's picture", "You took the group's picture away", "Ben made you and Cleo admins", "You are no longer an admin",
                "Cleo is no longer a moderator",
            ),
            notes(),
        )
    }

    @Test
    fun aGroupSaysWhoKeepsOrderAndWhoIsOutForGood() {
        say("1", ben, "Hello")
        val alone = PowerLevelsEventContent(users = mapOf(ben to 100))
        val helped = PowerLevelsEventContent(users = mapOf(ben to 100, cleo to 50))
        val shared = PowerLevelsEventContent(users = mapOf(ben to 100, cleo to 100))
        state(ben, helped, alone)
        say("2", ben, "Hello")
        state(ben, shared, helped)
        say("3", ben, "Hello")
        // What they are now is what is said, not what they are no more.
        state(ben, helped, shared)
        say("4", ben, "Hello")
        state(ben, PowerLevelsEventContent(users = mapOf(ben to 100, anna to 75)), helped)
        say("5", ben, "Hello")
        state(ben, alone, PowerLevelsEventContent(users = mapOf(ben to 100, anna to 75)))
        member(ben, cleo, Membership.BAN, Membership.JOIN)
        member(ben, UserId("@eli:example.org"), Membership.BAN)
        member(anna, cleo, Membership.LEAVE, Membership.BAN)
        say("6", ben, "Hello")
        val asked = JoinRulesEventContent(JoinRulesEventContent.JoinRule.Invite)
        val anybody = JoinRulesEventContent(JoinRulesEventContent.JoinRule.Public)
        state(ben, anybody, asked)
        state(ben, anybody, anybody)
        say("7", ben, "Hello")
        state(anna, asked, anybody)
        // A server that does not say what was before: a group that is closed was closed.
        state(anna, asked)
        assertEquals(listOf("Ben turned on joining by link", "You turned off joining by link"), notes().takeLast(2))
        assertEquals(
            listOf(
                "Ben made Cleo a moderator", "Ben made Cleo an admin", "Ben made Cleo a moderator", "Ben made you a moderator", "Cleo is no longer a moderator",
                "You are no longer a moderator", "Ben removed Cleo and Eli for good", "You allowed Cleo back",
            ),
            notes().dropLast(2),
        )
    }

    @Test
    fun aGroupSaysWhoAskedToBeLetIn() {
        val eli = UserId("@eli:example.org")
        fun rule(rule: JoinRulesEventContent.JoinRule) = JoinRulesEventContent(rule)
        say("1", ben, "Hello")
        state(ben, rule(JoinRulesEventContent.JoinRule.Knock), rule(JoinRulesEventContent.JoinRule.Invite))
        member(cleo, cleo, Membership.KNOCK)
        member(eli, eli, Membership.KNOCK)
        member(anna, cleo, Membership.INVITE, Membership.KNOCK)
        member(cleo, cleo, Membership.JOIN, Membership.INVITE)
        member(ben, eli, Membership.LEAVE, Membership.KNOCK)
        // A server that does not say what was before.
        member(eli, eli, Membership.KNOCK)
        member(eli, eli, Membership.LEAVE)
        state(ben, rule(JoinRulesEventContent.JoinRule.Public), rule(JoinRulesEventContent.JoinRule.Knock))
        say("2", ben, "Hello")
        state(ben, rule(JoinRulesEventContent.JoinRule.Invite), rule(JoinRulesEventContent.JoinRule.KnockRestricted))
        assertEquals(
            listOf(
                "Ben turned on asking to join by link", "Cleo and Eli asked to be let in", "You let Cleo in", "Cleo joined", "Ben did not let Eli in",
                "Eli asked to be let in", "Eli stopped asking to be let in", "Ben turned on joining by link", "Ben turned off joining by link",
            ),
            notes(),
        )
    }

    @Test
    fun manyAreCounted() {
        member(UserId("@eli:example.org"), UserId("@eli:example.org"), Membership.JOIN)
        val many = (1..6).map { UserId("@p$it:example.org") }
        say("1", ben, "Hello")
        for (one in many) member(ben, one, Membership.INVITE)
        for (one in many.take(4)) member(one, one, Membership.JOIN, Membership.INVITE)
        // As their owners write their names, at the start of a line too.
        val notes = log.read(anna, group = true, emptyMap(), emptyList()) { Person(it.localpart, 0f, it.full) }.notes
        assertEquals(listOf("eli joined", "ben asked p1, p2, p3 and 3 others to join", "p1, p2, p3 and p4 joined"), notes.map { it.text })
    }

    @Test
    fun whatWasWrittenBeforeOneCameIsNotSaidToBeUnreadable() {
        fun locked(id: String) = log.addLast(event(id, ben, EncryptedMessageEventContent.Unknown(EncryptionAlgorithm.Megolm, buildJsonObject { })).copy(content = Result.failure(Exception("no key"))))
        locked("1")
        member(ben, anna, Membership.INVITE)
        locked("2")
        member(anna, anna, Membership.JOIN, Membership.INVITE)
        locked("3")
        // Another name, and what was written before it still can't be read.
        member(anna, anna, Membership.JOIN, Membership.JOIN)
        assertEquals(listOf("2", "3"), read(group = true).messages.map { it.id })
    }
}
