package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.store.RoomOutboxMessage
import de.connect2x.trixnity.client.store.TimelineEvent
import de.connect2x.trixnity.client.store.eventId
import de.connect2x.trixnity.client.store.isEncrypted
import de.connect2x.trixnity.client.store.isFirst
import de.connect2x.trixnity.client.store.originTimestamp
import de.connect2x.trixnity.client.store.sender
import de.connect2x.trixnity.client.store.unsigned
import de.connect2x.trixnity.core.model.EventId
import de.connect2x.trixnity.core.model.UserId
import de.connect2x.trixnity.core.model.events.ClientEvent.RoomEvent.MessageEvent
import de.connect2x.trixnity.core.model.events.ClientEvent.RoomEvent.StateEvent
import de.connect2x.trixnity.core.model.events.MessageEventContent
import de.connect2x.trixnity.core.model.events.RedactedMessageEventContent
import de.connect2x.trixnity.core.model.events.m.ReactionEventContent
import de.connect2x.trixnity.core.model.events.m.RelatesTo
import de.connect2x.trixnity.core.model.events.m.room.MemberEventContent
import de.connect2x.trixnity.core.model.events.m.room.Membership
import de.connect2x.trixnity.core.model.events.m.room.RedactionEventContent
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent
import de.connect2x.trixnity.core.model.events.m.room.bodyWithoutFallback
import dev.kpui.examples.apps.chat.ChatFile
import dev.kpui.examples.apps.chat.Message
import dev.kpui.examples.apps.chat.MessageState
import dev.kpui.examples.apps.chat.Note
import dev.kpui.examples.apps.chat.Person
import dev.kpui.examples.apps.chat.Poll
import dev.kpui.examples.apps.chat.Reaction

/**
 * The end of a chat as the server tells it: its events without a gap, oldest first. An edit, a
 * reaction and a deletion are events of their own, always later than the message they are about,
 * so all that is known of a message here is in this list too. Not for two threads at once.
 */
internal class ChatLog {
    private val order = ArrayDeque<EventId>()
    private val events = HashMap<EventId, TimelineEvent>()

    val first: TimelineEvent? get() = order.firstOrNull()?.let(events::get)
    val last: EventId? get() = order.lastOrNull()

    /** Everybody who did something in here. */
    val senders: Set<UserId> get() = events.values.mapTo(HashSet()) { it.sender }

    /** Everybody who ended a poll in here, or tried to. */
    val enders: Set<UserId> get() = events.values.filter { it.content?.getOrNull() is PollEnd }.mapTo(HashSet()) { it.sender }

    /** Whether the server has nothing before [first]. */
    val fromTheStart: Boolean get() = first?.isFirst == true

    operator fun contains(id: EventId): Boolean = id in events

    fun clear() {
        order.clear()
        events.clear()
    }

    fun addLast(event: TimelineEvent) {
        if (events.put(event.eventId, event) == null) order.addLast(event.eventId)
    }

    fun addFirst(event: TimelineEvent) {
        if (events.put(event.eventId, event) == null) order.addFirst(event.eventId)
    }

    /** Takes [event] in place of what was known of it: it could be opened by now, or there is more before it. */
    fun update(event: TimelineEvent) {
        if (event.eventId in events) events[event.eventId] = event
    }

    /** What a chat shows of this. */
    class Reading(
        val messages: List<Message>,
        val unread: Int,
        /** Whether [unread] is right: how far the user has read is in here, or everything is. */
        val unreadKnown: Boolean,
        /** When the last thing happened, in milliseconds since 1970. */
        val at: Long,
        /** What happened in a group between the messages. */
        val notes: List<Note> = emptyList(),
    )

    /**
     * Reads the log for the user [me]. [seen] is how far everybody has read, [outbox] what [me]
     * wrote and the server may not have yet. In a [group] the messages name their senders. The
     * [moderators] may end polls that are not theirs.
     */
    fun read(
        me: UserId, group: Boolean, seen: Map<UserId, Set<EventId>>, outbox: List<RoomOutboxMessage<*>>, moderators: Set<UserId> = emptySet(), person: (UserId) -> Person,
    ): Reading {
        val place = HashMap<EventId, Int>(order.size * 2)
        val edits = HashMap<EventId, MessageEventContent>()
        val votes = HashMap<EventId, ArrayList<TimelineEvent>>()
        val ends = HashMap<EventId, TimelineEvent>()
        val reactions = HashMap<EventId, LinkedHashMap<String, LinkedHashSet<UserId>>>()
        val deleted = HashSet<EventId>()
        for (id in order) (content(id) as? RedactionEventContent)?.let { deleted += it.redacts }
        // Who writes has read what was there.
        var readByMe = -1
        var readByOthers = -1
        for ((index, id) in order.withIndex()) {
            place[id] = index
            val event = events.getValue(id)
            // Coming into a chat is an event too, and reads nothing of it.
            if (event.sender == me) readByMe = index else if (event.event is MessageEvent<*>) readByOthers = index
            if (id in deleted) continue
            val content = content(id)
            val about = (content as? MessageEventContent)?.relatesTo
            if (content is ReactionEventContent && about is RelatesTo.Annotation) {
                about.key?.let { reactions.getOrPut(about.eventId, ::LinkedHashMap).getOrPut(it, ::LinkedHashSet) += event.sender }
            } else if (about is RelatesTo.Replace) {
                // Anybody can send a change, but it counts only when it is the writer's.
                val new = about.newContent
                if (new != null && events[about.eventId]?.sender == event.sender) edits[about.eventId] = new
            } else if (content is PollVote && about != null) {
                votes.getOrPut(about.eventId, ::ArrayList) += event
            } else if (content is PollEnd && about != null && (event.sender == events[about.eventId]?.sender || event.sender in moderators)) {
                // The first one counts, by the servers' clocks and not by when it got here.
                val before = ends[about.eventId]
                if (before == null || event.originTimestamp < before.originTimestamp) ends[about.eventId] = event
            } else if (content == null && event.content != null && event.isEncrypted) {
                // It can't be opened, but says what it is about: if that is a poll, it is most likely a vote.
                ((event.event.content as? MessageEventContent)?.relatesTo as? RelatesTo.Reference)?.let { votes.getOrPut(it.eventId, ::ArrayList) += event }
            }
        }
        for ((user, ids) in seen) for (id in ids) {
            val index = place[id] ?: continue
            if (user == me) readByMe = maxOf(readByMe, index) else readByOthers = maxOf(readByOthers, index)
        }

        val messages = ArrayList<Message>()
        var unread = 0
        val sent = HashSet<String>()
        val notes = if (group) GroupNotes(me, person) else null
        val came = cameAt(me)
        fun poll(of: EventId, asked: PollStart): Poll {
            val until = ends[of]?.originTimestamp
            // The newest vote of everybody counts. Where that one can't be opened, what they picked before no longer does.
            val newest = votes[of].orEmpty().filter { until == null || it.originTimestamp <= until }.sortedBy { it.originTimestamp }
                .associate { it.sender to it.content?.getOrNull() as? PollVote }
            val counted = HashMap<UserId, List<String>>()
            for ((sender, vote) in newest) if (vote != null) counted[sender] = vote.picks
            return ((edits[of] as? PollStart) ?: asked).shown(me, counted, ended = until != null, unread = newest.size - counted.size)
        }
        for ((index, id) in order.withIndex()) {
            val event = events.getValue(id)
            notes?.add(event)
            val ending = (content(id) as? PollEnd)?.relatesTo?.eventId
            if (ending != null && ends[ending] === event && ending !in deleted) (content(ending) as? PollStart)?.let { notes?.ended(event, poll(ending, it).question) }
            event.unsigned?.transactionId?.let(sent::add)
            val mine = event.sender == me
            val message = message(event, mine, id in deleted, edits[id], person, ::poll) ?: continue
            // Nobody gives somebody new the keys to what was written before they came.
            if (message.unreadable && index < came) continue
            notes?.message(message.id)
            if (!mine && index > readByMe && !message.deleted) unread++
            messages += message.copy(
                state = if (mine && index <= readByOthers) MessageState.Read else MessageState.Sent,
                sender = if (group && !mine) person(event.sender) else null,
                reactions = if (message.deleted) emptyList() else reactions[id].orEmpty().map { (emoji, users) -> Reaction(emoji, users.size, mine = me in users) },
            )
        }
        for (waiting in outbox.sortedBy { it.createdAt }) {
            // The server's list may have it before its answer to the sending is here, or after.
            if (waiting.transactionId in sent || waiting.eventId in events || waiting.isDraft) continue
            val content = waiting.content
            if (content !is RoomMessageEventContent && content !is PollStart || content.relatesTo is RelatesTo.Replace) continue
            messages += Message(
                waiting.eventId?.full ?: waiting.transactionId, if (content is RoomMessageEventContent) words(content, me, person) else "", mine = true,
                at = waiting.createdAt.toEpochMilliseconds(), file = (content as? RoomMessageEventContent)?.let(::file), voice = (content as? RoomMessageEventContent)?.let(::voiceOf), poll = (content as? PollStart)?.shown(me, emptyMap(), ended = false),
                state = if (waiting.sendError != null) MessageState.Failed else if (waiting.sentAt != null) MessageState.Sent else MessageState.Sending,
                progress = if (waiting.sendError == null && waiting.sentAt == null) waiting.uploaded() else null,
                replyTo = content.relatesTo?.replyTo?.eventId?.full,
            )
        }
        return Reading(messages, unread, unreadKnown = readByMe >= 0 || fromTheStart, at = messages.lastOrNull()?.at ?: last?.let(events::get)?.originTimestamp ?: 0L, notes = notes?.read().orEmpty())
    }

    /** Where [user] was asked into the chat or came by themselves, or 0 where that is not in here. */
    private fun cameAt(user: UserId): Int = order.indexOfLast { id ->
        val event = events.getValue(id).event as? StateEvent<*>
        event != null && event.stateKey == user.full && event.content.isHere() && !event.before.isHere()
    }.coerceAtLeast(0)

    // Whoever is asked gets the keys too.
    private fun Any?.isHere() = this is MemberEventContent && (membership == Membership.JOIN || membership == Membership.INVITE)

    /** The event of the reaction [emoji] that [user] put under [message], or with any emoji. */
    fun reaction(message: EventId, user: UserId, emoji: String? = null): Pair<EventId, String>? {
        val deleted = order.mapNotNullTo(HashSet()) { (content(it) as? RedactionEventContent)?.redacts }
        for (id in order.asReversed()) {
            val about = (content(id) as? ReactionEventContent)?.relatesTo ?: continue
            val key = about.key ?: continue
            if (about.eventId == message && id !in deleted && events.getValue(id).sender == user && (emoji == null || key == emoji)) return id to key
        }
        return null
    }

    private fun content(id: EventId) = events[id]?.content?.getOrNull()

    private fun message(
        event: TimelineEvent, mine: Boolean, deleted: Boolean, edit: MessageEventContent?, person: (UserId) -> Person, poll: (EventId, PollStart) -> Poll,
    ): Message? {
        val id = event.eventId.full
        val at = event.originTimestamp
        val raw = event.event.content
        val content = event.content?.getOrNull()
        return when {
            // Without its content only its kind is left. An encrypted one does not say what it was.
            content is RedactedMessageEventContent ->
                if (content.eventType == MESSAGE || content.eventType == ENCRYPTED || content.eventType == PollStart.Serializer.type) Message(id, "", mine, at, deleted = true) else null
            content is RoomMessageEventContent -> when {
                content.relatesTo is RelatesTo.Replace -> null
                content is RoomMessageEventContent.VerificationRequest -> null
                deleted -> Message(id, "", mine, at, deleted = true)
                else -> Message(
                    id, words(edit as? RoomMessageEventContent ?: content, event.sender, person), mine, at, file = file(content), voice = voiceOf(content), replyTo = content.relatesTo?.replyTo?.eventId?.full, edited = edit != null,
                )
            }
            content is PollStart -> when {
                content.relatesTo is RelatesTo.Replace -> null
                deleted -> Message(id, "", mine, at, deleted = true)
                else -> Message(id, "", mine, at, poll = poll(event.eventId, content), replyTo = content.relatesTo?.replyTo?.eventId?.full, edited = edit != null)
            }
            // It says what it is about, but not what it is. Without a content nobody has tried to open
            // it yet.
            content == null && event.content != null && event.isEncrypted &&
                (raw as? MessageEventContent)?.relatesTo.let { it !is RelatesTo.Replace && it !is RelatesTo.Annotation && it !is RelatesTo.Reference } ->
                Message(id, "", mine, at, unreadable = true)
            else -> null
        }
    }

    private fun words(content: RoomMessageEventContent, from: UserId, person: (UserId) -> Person): String = when (content) {
        is RoomMessageEventContent.TextBased.Emote -> "* ${person(from).firstName} ${content.bodyWithoutFallback}"
        is RoomMessageEventContent.TextBased -> content.bodyWithoutFallback
        is RoomMessageEventContent.FileBased -> MatrixFiles.words(content)
        else -> content.body
    }

    private fun file(content: RoomMessageEventContent): ChatFile? = (content as? RoomMessageEventContent.FileBased)?.let(MatrixFiles::about)

    private companion object {
        const val MESSAGE = "m.room.message"
        const val ENCRYPTED = "m.room.encrypted"
    }
}

/**
 * How much of its file the server has at least, 0 to 1, or `null` while nothing is under way. It
 * goes in steps: each is a new state of the chat, and nobody sees more of them.
 */
internal fun RoomOutboxMessage<*>.uploaded(): Float? {
    val progress = mediaUploadProgress.value ?: return null
    val total = progress.total?.takeIf { it > 0 } ?: return null
    return ((progress.transferred - READ_AHEAD) * UPLOAD_STEPS / total).coerceIn(0, UPLOAD_STEPS) / UPLOAD_STEPS.toFloat()
}

private const val UPLOAD_STEPS = 25L

// What Ktor counts as sent although it only waits to be: two buffers of a megabyte each. Without this
// a photo would look sent at once and then take its time.
private const val READ_AHEAD = 2L shl 20
