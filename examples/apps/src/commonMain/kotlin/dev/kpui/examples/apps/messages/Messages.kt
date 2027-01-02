package dev.kpui.examples.apps.messages

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.Subscription
import dev.kpui.examples.apps.SampleDates
import dev.kpui.examples.apps.contacts.PhoneNumbers
import dev.kpui.examples.apps.contacts.SampleContacts

/**
 * Someone a conversation is with: the number, the contact's name where it has one, and the
 * number as the phone's country writes it ([formatted]).
 */
data class Person(val number: String, val name: String? = null, val formatted: String = number) {
    /** The name, or the number when there is none. */
    val shown: String get() = name ?: formatted

    /** A colour for the initials that stays the same for the same person. */
    val hue: Float get() = ((shown.hashCode() % 360 + 360) % 360).toFloat()
}

/**
 * One conversation of the phone's messages: with one person, or with several in a group MMS.
 * [snippet] is the last message as the list shows it, [at] when it came; [draft] what the user
 * typed there and did not send (S3), which the list shows instead.
 */
data class Conversation(
    val id: Long,
    val people: List<Person>,
    val snippet: String,
    val at: Long,
    val unread: Int = 0,
    val photo: Image? = null,
    val draft: String = "",
    /**
     * Set for a conversation that exists only as chats seen in the notifications of the phone's
     * own messages app (S8): a group chat, or a sender whose number the notification did not
     * say. The phone's messages have no thread for it, so its [id] is below zero.
     */
    val chat: ChatInfo? = null,
) {
    /** The names of [people], as the list's title; a captured chat has the title its notification had. */
    val title: String get() = chat?.title ?: people.joinToString(", ") { it.shown }.ifEmpty { "Unknown sender" }

    /** Whether it is a group conversation. */
    val group: Boolean get() = chat?.group ?: (people.size > 1)

    /** Whether the one person has a contact, so that the list shows initials, not a silhouette. */
    val named: Boolean get() = people.size == 1 && people.first().name != null
}

/** What a notification said of a captured chat (S8): its [title], and whether it is a [group]. */
data class ChatInfo(val title: String, val group: Boolean)

/** How far a message the user sent has come. */
enum class Delivery { Sending, Sent, Delivered, Failed }

/** A part of a message: its text, or an attachment of an MMS. */
sealed class MessagePart {
    data class Text(val text: String) : MessagePart()

    /**
     * A picture, loaded only when it scrolls into view ([MessageStore.picture]). [key] names it
     * in the store; [width] and [height] are its size where the store knows it, for the space
     * it takes before it is there. [mayMove] is set for a type that can hold an animation, which
     * the bubble then plays ([MessageStore.movingPicture]).
     */
    data class Picture(val key: String, val width: Int = 0, val height: Int = 0, val mayMove: Boolean = false) : MessagePart()

    /**
     * A voice message or other sound (S4), played in its bubble through [MessageAudio]. [key]
     * names it in the store; [durationMillis] is how long it runs where the store knows it.
     */
    data class Audio(val key: String, val name: String = "", val durationMillis: Long = 0) : MessagePart()

    /**
     * A video (S4), shown by a frame of it that [MessageStore.picture] makes, with its play
     * button; a tap opens it in the viewer. [key] names it in the store; [durationMillis] is
     * how long it runs where the store knows it.
     */
    data class Video(val key: String, val name: String = "", val durationMillis: Long = 0) : MessagePart()

    /** Any other attachment (a contact card, a PDF), shown by its kind. */
    data class File(val kind: String, val name: String = "") : MessagePart()

    /**
     * An MMS that the network announced but that is not fetched yet (S4): its [size] in bytes
     * where the announcement says, until when the network keeps it ([expires], in
     * milliseconds since 1970, `0` when not said), and how far fetching it has come.
     */
    data class NotFetched(val size: Long = 0, val expires: Long = 0, val fetch: Fetch = Fetch.Waiting) : MessagePart()
}

/** How far fetching an announced MMS has come (S4). */
enum class Fetch {
    /** Not started: it arrived while kpui was not the default app, or the phone was restarted. */
    Waiting,

    /** On its way from the network. */
    Fetching,

    /** The network did not hand it over; the user can try again until it expires. */
    Failed,
}

/**
 * A picture, a video, a sound or a file the user picked or recorded to send in an MMS (S4):
 * [key] names it for [MessageStore.picture], which shows it in the composer, and for
 * [MessageStore.sendMms], which reads it and shrinks a picture. [type] is its content type,
 * [name] what it is called, and [size] its length in bytes, `-1` where the platform does not
 * say.
 */
data class Attachment(val key: String, val type: String = "image/jpeg", val name: String = "", val size: Long = -1)

/** Whether [attachment] is a picture, which the store shrinks to fit; anything else goes as it is. */
fun isPicture(attachment: Attachment): Boolean = attachment.type.startsWith("image/", ignoreCase = true)

/**
 * What the platform needs to record a voice message (S4). The model asks for the microphone
 * first; the recording lives with the platform until [stop] hands it over as an attachment for
 * the composer, or [cancel] throws it away. A recording handed over stays a file of the
 * platform's until the model [discard]s it: once it was sent, or taken out of the composer.
 */
interface MessageRecorder {
    /**
     * About how many bytes a second of recording takes, from which the model works out how
     * long a recording still fits in one MMS.
     */
    val bytesPerSecond: Int get() = 3_000

    /**
     * Starts recording, at most [maxMillis] long and [maxBytes] large; `false` when the
     * platform cannot record. A recording still running is thrown away first. One that
     * reaches a limit stops itself and stays what [stop] then hands over.
     */
    suspend fun start(maxMillis: Long, maxBytes: Long): Boolean

    /** Stops and returns the recording, or `null` when nothing was kept (too short, failed). */
    suspend fun stop(): Attachment?

    /** Throws the recording away and frees the microphone. */
    fun cancel()

    /** Deletes [attachment], a recording [stop] handed over, which is no longer needed. */
    fun discard(attachment: Attachment) {}
}

/** No recording: where there is no microphone (the desktop, the tests that need none). */
object NoRecorder : MessageRecorder {
    override suspend fun start(maxMillis: Long, maxBytes: Long): Boolean = false
    override suspend fun stop(): Attachment? = null
    override fun cancel() {}
}

/**
 * What the messages app needs of the platform's pictures and files (S4): picking some to send,
 * and showing a picture or a video of a message on the whole screen.
 */
interface MessagePictures {
    /** Lets the user pick up to [max] pictures and videos; empty when they picked none. */
    suspend fun pick(max: Int): List<Attachment>

    /**
     * Lets the user pick up to [max] files of any kind (a video the photo picker does not take,
     * a PDF, a contact card); empty when they picked none, or where there is no such picker.
     */
    suspend fun pickFiles(max: Int): List<Attachment> = emptyList()

    /** Shows picture [key] of a message on the whole screen. */
    fun show(key: String)
}

/** No pictures to pick or show: where the platform has no picker. */
object NoPictures : MessagePictures {
    override suspend fun pick(max: Int): List<Attachment> = emptyList()
    override fun show(key: String) {}
}

/**
 * One message of a conversation, an SMS or an MMS. [outgoing] ones carry their [delivery];
 * [from] is the sender of an incoming message in a group conversation. [read] is `false` for
 * an incoming message the user has not seen yet.
 */
data class Message(
    val id: String,
    val parts: List<MessagePart>,
    val at: Long,
    val outgoing: Boolean,
    val mms: Boolean = false,
    val delivery: Delivery = Delivery.Sent,
    val from: Person? = null,
    val read: Boolean = true,
    /** The [Sim] it came in on or went with (S6), by id; `null` where the phone does not say. */
    val sim: Int? = null,
    /**
     * Whether it is a chat message (RCS) that kpui saw in a notification of the phone's own
     * messages app (S8), rather than an SMS or MMS of the phone's store.
     */
    val chat: Boolean = false,
) {
    /** The text of the message, its text parts joined. */
    val text: String get() = parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text }
}

/**
 * A message that a search found (S6): in conversation [conversation], with its [text] and when
 * it came ([at]).
 */
data class MessageHit(val conversation: Long, val messageId: String, val text: String, val at: Long, val outgoing: Boolean)

/**
 * How much later than its last message here a conversation has to be before something else came
 * after it: the phone writes a message down a moment after the time it bears.
 */
const val LATER_MILLIS = 60_000L

/**
 * When the last message of a conversation came. The phone keeps a date for each of its threads
 * ([thread]), but that is when something was last written into it, whatever it was: a draft, or a
 * message of last year that a backup brought back. So it is the time of the [newest] message here,
 * except after a chat message (RCS), which moves the thread on, leaves it without a [snippet] and
 * is nowhere else. A restored MMS leaves it without one too, so the date that a restore left on
 * the thread is known ([restored]) and not taken for a message's.
 */
fun conversationTime(thread: Long, newest: Long?, snippet: String, restored: Long?): Long = when {
    newest == null -> thread
    snippet.isNotBlank() || thread == restored || thread <= newest + LATER_MILLIS -> newest
    else -> thread
}

/** How many messages of a conversation are read at once; the older ones follow as the user scrolls up to them. */
const val MESSAGES_PAGE = 500

/**
 * Where the messages app keeps the phone's messages (APPS-ROADMAP.md, S1 and S2). On Android it
 * reads and writes `Telephony.Sms` and `Telephony.Mms`; the desktop, the tests and the
 * screenshots use [SampleMessages]. RCS chats are not in these providers, so no app but the
 * system's shows them: a conversation whose last message was one has a [Conversation.at] later
 * than its last message here, and an empty [Conversation.snippet].
 *
 * Only the default SMS app may write (S2): Android ignores the writes of any other app.
 */
interface MessageStore {
    /** Every conversation, the one with the latest message first. */
    suspend fun conversations(): List<Conversation>

    /** The conversation [id], or `null` when there is none (or it holds no message yet). */
    suspend fun conversation(id: Long): Conversation? = conversations().firstOrNull { it.id == id }

    /**
     * The conversation with [address], made when there is none yet (an empty one, which the
     * list leaves out until it holds a message): where "send a message to this number" lands.
     */
    suspend fun conversationWith(address: String): Conversation

    /**
     * Stores [sms], which arrived at [receivedAt], as an unread message, and returns the
     * conversation it went into. It throws when the message could not be stored.
     */
    suspend fun storeIncoming(sms: IncomingSms, receivedAt: Long): Long

    /**
     * Stores the network's announcement of an MMS ([notice]), which arrived at [receivedAt], as
     * an unread message that is not fetched yet, and returns its conversation.
     */
    suspend fun storeMmsNotice(notice: MmsNotice, receivedAt: Long): Long

    /** Marks every message of conversation [id] read. */
    suspend fun markRead(id: Long)

    /**
     * Sends [text] as SMS to [to] in conversation [thread] (S3): the message goes into the
     * outbox at once, shows as [Delivery.Sending], and moves to sent, delivered or failed as
     * the network reports. A long text goes as several parts that the phone at the other end
     * puts together. Clears the conversation's draft.
     *
     * It throws when the phone did not take the message: then nothing was sent and nothing here
     * holds the text, which is for the caller to keep. What goes wrong later is the message's
     * [Delivery.Failed].
     */
    suspend fun send(thread: Long, to: String, text: String)

    /**
     * Sends [text] and [attachments] (pictures, videos, sounds, files) as one MMS to [to] in
     * conversation [thread] (S4): to everyone of a group, or to one person. It goes into the
     * outbox at once as [Delivery.Sending], each picture shrunk to what the network takes, and
     * moves to sent or failed as the network answers. Clears the conversation's draft.
     *
     * Returns the attachments that do not fit in one MMS of [mmsMaxBytes] (or could not be
     * read); then it sent nothing, so that nothing goes without the user knowing. It throws as
     * [send] does when the phone did not take the message.
     */
    suspend fun sendMms(thread: Long, to: List<String>, text: String, attachments: List<Attachment>): List<Attachment>

    /** The largest MMS the network takes, in bytes, as the carrier says. */
    val mmsMaxBytes: Int get() = MMS_MAX_BYTES

    /**
     * Fetches the announced MMS [id] from the network (S4), which a new one does by itself:
     * this is for one that failed or waited. Its [MessagePart.NotFetched] shows how it goes.
     */
    suspend fun fetch(id: String)

    /** Sends the failed message [id] again, as it was. */
    suspend fun retry(id: String)

    /** Deletes message [id] from the phone (only the default app may). */
    suspend fun delete(id: String)

    /** The draft of conversation [thread]: what was typed and not sent; empty when none. */
    suspend fun draft(thread: Long): String

    /** Keeps [text] as the draft of conversation [thread]; an empty one removes it. */
    suspend fun saveDraft(thread: Long, text: String)

    /** The messages of conversation [id], oldest first: the latest ones, at most about [MESSAGES_PAGE]. */
    suspend fun messages(id: Long): List<Message>

    /**
     * The messages of conversation [id] that are no later than [before], oldest first: the
     * latest of those, at most about [MESSAGES_PAGE]. Those of the very moment [before], which
     * the caller has, are among them, so that none of two messages in one moment gets lost.
     */
    suspend fun messagesBefore(id: Long, before: Long): List<Message> = emptyList()

    /** The picture [key] of an MMS, made to be shown at most [maxSide] pixels wide and high. */
    suspend fun picture(key: String, maxSide: Int): Image? = null

    /** The picture [key] as a request that can play it, for a GIF, a WebP or a PNG; `null` where the store has none. */
    fun movingPicture(key: String): ImageRequest? = null

    /**
     * The messages of every conversation whose text holds [query], whatever its case, the
     * latest first and at most [limit] of them (S6). Drafts are not messages.
     */
    suspend fun search(query: String, limit: Int): List<MessageHit> = emptyList()

    /**
     * The phone's SIMs that can send (S6), in the order of their slots. Fewer than two leave
     * nothing to choose, and the app shows nothing of them.
     */
    suspend fun sims(): List<Sim> = emptyList()

    /**
     * The id of the [Sim] that conversation [thread] sends with, and which [send] and
     * [sendMms] use: the one chosen for it with [chooseSim], else the one its latest received
     * message came in on, else the phone's default. `null` with fewer than two SIMs.
     */
    suspend fun simOf(thread: Long): Int? = null

    /** Makes SIM [sim] the one that conversation [thread] sends with from now on. */
    suspend fun chooseSim(thread: Long, sim: Int) {}

    /**
     * The conversations the user reported as spam (S6): the app's own mark, kept apart from
     * the messages, since the provider has no column for it. Their messages do not notify.
     */
    suspend fun spam(): Set<Long> = emptySet()

    /** Marks conversation [thread] as spam, or takes the mark away. */
    suspend fun markSpam(thread: Long, spam: Boolean) {}

    /**
     * The conversations the user archived (S1), each with the time of its latest message when
     * it was archived: the app's own mark, kept apart from the messages, which stay as they
     * are. A conversation with a later message than its mark is back in the list, as in
     * Google's Messages, without anyone having to take the mark away first.
     */
    suspend fun archived(): Map<Long, Long> = emptyMap()

    /** Archives conversation [thread] as of its latest message at [at], or takes the mark away with `null`. */
    suspend fun markArchived(thread: Long, at: Long?) {}

    /**
     * Whether [send] in conversation [thread] goes as a chat message through the phone's own
     * messages app (S8): only while that app shows a notification of the conversation that
     * takes a reply.
     */
    suspend fun sendsChat(thread: Long): Boolean = false

    /** Calls [onChange] when a message came, was sent, read or deleted. */
    fun observe(onChange: () -> Unit): Subscription = Subscription {}
}

/** Made-up conversations for the desktop, the tests and the screenshots. */
class SampleMessages(
    now: Long = SampleDates.DEC_6_2026_NOON,
    /** The SIMs of the made-up phone (S6); none by default, as most phones have one. */
    private val simCards: List<Sim> = emptyList(),
    /** The time a message sent now gets; it stands still unless a page that people use lets it run. */
    private val clock: () -> Long = { now },
) : MessageStore, MessageArchive {
    /** The SIM each conversation was given with [chooseSim]. */
    val chosenSims = HashMap<Long, Int>()

    /** The SIM each conversation's latest message came in on, where the test says so. */
    val receivedOn = HashMap<Long, Int>()

    /** The SIM each sent message went with, by its id; absent where there was no choice. */
    val sentWith = HashMap<String, Int>()

    private var listeners = emptyList<() -> Unit>()
    private val threads = LinkedHashMap<Long, MutableList<Message>>()
    private val people = HashMap<Long, List<Person>>()
    private var nextId = 1000

    private fun personOf(number: String) = Person(
        number,
        SampleContacts.defaults.firstOrNull { c -> c.numbers.any { PhoneNumbers.same(it.number, number) } }?.name,
    )

    /** The pictures of the made-up MMS, by key. */
    val pictures = HashMap<String, Image>()

    init {
        val minute = 60_000L
        val hour = 60 * minute
        val day = 24 * hour
        fun person(number: String) = personOf(number)
        fun text(t: String) = listOf(MessagePart.Text(t))
        var next = 0
        fun msg(parts: List<MessagePart>, ago: Long, outgoing: Boolean, mms: Boolean = false, delivery: Delivery = Delivery.Delivered, from: Person? = null) =
            Message("s${next++}", parts, now - ago, outgoing, mms, if (outgoing) delivery else Delivery.Sent, from)

        val anna = person("+49 151 23456789")
        add(1, listOf(anna), 2,
            msg(text("Are we still on for Saturday?"), 2 * day + 3 * hour, outgoing = false),
            msg(text("Yes! 10 at the market?"), 2 * day + 2 * hour, outgoing = true),
            msg(text("Perfect. I'll bring the bags."), 2 * day + 2 * hour - 5 * minute, outgoing = false),
            msg(listOf(MessagePart.Picture("lake", 640, 480), MessagePart.Text("Look where we ended up")), 3 * hour, outgoing = false, mms = true),
            msg(text("Call me when you're back?"), 50 * minute, outgoing = false),
        )
        val jonas = person("0170 9876543")
        add(2, listOf(jonas), 0,
            msg(text("The train is 20 minutes late, sorry"), 26 * hour, outgoing = false),
            msg(text("No problem, I'll wait at the café"), 26 * hour - 3 * minute, outgoing = true),
            msg(text("Running out of battery, see you at 6"), 25 * hour, outgoing = true, delivery = Delivery.Failed),
        )
        add(3, listOf(Person("+49 89 12345"), person("+49 160 5550123"), person("+39 347 1234567")), 1,
            msg(text("Who brings the cake on Sunday?"), 4 * day, outgoing = false, mms = true, from = person("+49 160 5550123")),
            msg(text("I can do it"), 4 * day - 20 * minute, outgoing = true, mms = true),
            msg(listOf(MessagePart.Audio("voice-mia", "recording.m4a", 7_000)), 4 * day - 25 * minute, outgoing = false, mms = true, from = person("+49 160 5550123")),
            msg(text("Grazie! 🎂"), 3 * day, outgoing = false, mms = true, from = person("+39 347 1234567")),
        )
        add(4, listOf(Person("DHL")), 0,
            msg(text("Your parcel 00340434 arrives today between 10:00 and 13:00."), 9 * day, outgoing = false),
        )
        add(5, listOf(Person("+43 664 1234567")), 0,
            msg(text("Your verification code is 481 516. Do not share it."), 40 * day, outgoing = false),
        )
    }

    private fun add(id: Long, who: List<Person>, unreadCount: Int, vararg messages: Message) {
        // The last of them are the unread ones, as on a phone.
        val incoming = messages.withIndex().filter { !it.value.outgoing }.map { it.index }.takeLast(unreadCount).toSet()
        threads[id] = messages.mapIndexed { i, m -> if (i in incoming) m.copy(read = false) else m }.toMutableList()
        people[id] = who
    }

    override suspend fun conversations(): List<Conversation> = threads.filterValues { it.isNotEmpty() }.map { (id, messages) ->
        val last = messages.last()
        Conversation(id, people.getValue(id), snippetOf(last), last.at, messages.count { !it.read }, draft = drafts[id].orEmpty())
    }.sortedByDescending { it.at }

    override suspend fun conversationWith(address: String): Conversation {
        val id = threadOf(address)
        val messages = threads.getValue(id)
        val last = messages.lastOrNull()
        return Conversation(id, people.getValue(id), last?.let(::snippetOf).orEmpty(), last?.at ?: 0L, messages.count { !it.read })
    }

    private fun threadOf(address: String): Long {
        people.entries.firstOrNull { (_, who) -> who.size == 1 && PhoneNumbers.same(who[0].number, address) }?.let { return it.key }
        val id = (threads.keys.maxOrNull() ?: 0L) + 1
        threads[id] = ArrayList()
        people[id] = listOf(personOf(address))
        return id
    }

    override suspend fun storeIncoming(sms: IncomingSms, receivedAt: Long): Long {
        val id = threadOf(sms.from)
        receive(id, Message("s${nextId++}", listOf(MessagePart.Text(sms.body)), receivedAt, outgoing = false, read = false))
        return id
    }

    override suspend fun storeMmsNotice(notice: MmsNotice, receivedAt: Long): Long {
        val id = threadOf(notice.from)
        val parts = listOfNotNull(
            notice.subject?.let { MessagePart.Text(it) },
            MessagePart.NotFetched(notice.size, notice.expiresAt(receivedAt)),
        )
        receive(id, Message("s${nextId++}", parts, receivedAt, outgoing = false, mms = true, read = false))
        return id
    }

    private val drafts = HashMap<Long, String>()

    /** The messages [send] sent, by id, for a test to report on with [report]. */
    val sent = ArrayList<String>()

    override suspend fun sims(): List<Sim> = simCards

    override suspend fun simOf(thread: Long): Int? = simFor(thread, simCards, chosenSims, receivedOn[thread])

    override suspend fun chooseSim(thread: Long, sim: Int) {
        chosenSims[thread] = sim
    }

    /** The conversations marked as spam. */
    val spamThreads = LinkedHashSet<Long>()

    override suspend fun spam(): Set<Long> = spamThreads.toSet()

    override suspend fun markSpam(thread: Long, spam: Boolean) {
        if (spam) spamThreads += thread else spamThreads -= thread
        changed()
    }

    /** The archived conversations, each with the time of its latest message when it was archived. */
    val archivedThreads = LinkedHashMap<Long, Long>()

    override suspend fun archived(): Map<Long, Long> = archivedThreads.toMap()

    override suspend fun markArchived(thread: Long, at: Long?) {
        if (at != null) archivedThreads[thread] = at else archivedThreads -= thread
        changed()
    }

    override suspend fun send(thread: Long, to: String, text: String) {
        val id = "s${nextId++}"
        sent += id
        val sim = simOf(thread)?.also { sentWith[id] = it }
        drafts.remove(thread)
        receive(thread, Message(id, listOf(MessagePart.Text(text)), clock(), outgoing = true, delivery = Delivery.Sending, sim = sim))
    }

    /** The MMS [sendMms] sent, by id, with what they carried, for a test to look at. */
    val sentMms = ArrayList<Pair<String, List<String>>>()

    override suspend fun sendMms(thread: Long, to: List<String>, text: String, attachments: List<Attachment>): List<Attachment> {
        // What a real network refuses: more than one message takes, apart from pictures,
        // which are shrunk.
        val tooLarge = attachments.filter { !isPicture(it) && it.size > mmsMaxBytes - MMS_OVERHEAD_BYTES }
        if (tooLarge.isNotEmpty()) return tooLarge
        val id = "s${nextId++}"
        sent += id
        sentMms += id to to
        simOf(thread)?.let { sentWith[id] = it }
        drafts.remove(thread)
        val parts = attachments.map { partOf(it) } + listOfNotNull(text.takeIf { it.isNotBlank() }?.let { MessagePart.Text(it) })
        receive(thread, Message(id, parts, clock(), outgoing = true, mms = true, delivery = Delivery.Sending))
        return emptyList()
    }

    /** The announced MMS that [fetch] was asked for, by id. */
    val fetches = ArrayList<String>()

    override suspend fun fetch(id: String) {
        fetches += id
        replaceNotice(id) { it.copy(fetch = Fetch.Fetching) }
    }

    /**
     * Ends the fetch of the announced MMS [id], as the network would: with what it carried, or
     * failed when [parts] is `null`.
     */
    fun fetched(id: String, parts: List<MessagePart>?) {
        if (parts == null) {
            replaceNotice(id) { it.copy(fetch = Fetch.Failed) }
            return
        }
        for (messages in threads.values) {
            val i = messages.indexOfFirst { it.id == id }
            if (i >= 0) {
                messages[i] = messages[i].copy(parts = parts)
                changed()
                return
            }
        }
    }

    private fun replaceNotice(id: String, change: (MessagePart.NotFetched) -> MessagePart.NotFetched) {
        for (messages in threads.values) {
            val i = messages.indexOfFirst { it.id == id }
            if (i >= 0) {
                messages[i] = messages[i].copy(parts = messages[i].parts.map { if (it is MessagePart.NotFetched) change(it) else it })
                changed()
                return
            }
        }
    }

    override suspend fun retry(id: String) = report(id, Delivery.Sending)

    override suspend fun delete(id: String) {
        for (messages in threads.values) {
            if (messages.removeAll { it.id == id }) {
                changed()
                return
            }
        }
    }

    override suspend fun draft(thread: Long): String = drafts[thread].orEmpty()

    override suspend fun saveDraft(thread: Long, text: String) {
        if (text.isEmpty()) drafts.remove(thread) else drafts[thread] = text
        changed()
    }

    /** Moves the sent message [id] to [delivery], as the network's report would. */
    fun report(id: String, delivery: Delivery) {
        for (messages in threads.values) {
            val i = messages.indexOfFirst { it.id == id }
            if (i >= 0) {
                messages[i] = messages[i].copy(delivery = delivery)
                changed()
                return
            }
        }
    }

    override suspend fun markRead(id: Long) {
        val messages = threads[id] ?: return
        if (messages.none { !it.read }) return
        for (i in messages.indices) if (!messages[i].read) messages[i] = messages[i].copy(read = true)
        changed()
    }

    override suspend fun messages(id: Long): List<Message> = threads[id].orEmpty().sortedBy { it.at }.takeLast(MESSAGES_PAGE)

    override suspend fun messagesBefore(id: Long, before: Long): List<Message> =
        threads[id].orEmpty().filter { it.at <= before }.sortedBy { it.at }.takeLast(MESSAGES_PAGE)

    override suspend fun picture(key: String, maxSide: Int): Image? = pictures[key]

    override suspend fun search(query: String, limit: Int): List<MessageHit> {
        val wanted = query.trim()
        if (wanted.isEmpty()) return emptyList()
        return threads.flatMap { (id, messages) ->
            messages.filter { it.text.contains(wanted, ignoreCase = true) }.map { MessageHit(id, it.id, it.text, it.at, it.outgoing) }
        }.sortedByDescending { it.at }.take(limit)
    }

    override fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        return Subscription { listeners = listeners - onChange }
    }

    // -----------------------------------------------------------------------------------------
    // Backup and restore (S7)
    // -----------------------------------------------------------------------------------------

    /** The bytes of the made-up attachments, by key, which a backup carries. */
    val files = HashMap<String, ByteArray>()

    override suspend fun backupCount(): Int = threads.values.sumOf { list -> list.count { kept(it) } }

    // What a backup leaves out: messages on their way, and MMS that were never fetched.
    private fun kept(m: Message): Boolean =
        m.delivery != Delivery.Sending && m.parts.none { it is MessagePart.NotFetched }

    override suspend fun backUp(each: (Conversation, BackupMessage) -> Unit) {
        for (conversation in conversations()) {
            for (m in threads.getValue(conversation.id).sortedBy { it.at }) {
                if (kept(m)) each(conversation, backupOf(conversation, m))
            }
        }
    }

    private fun backupOf(conversation: Conversation, m: Message): BackupMessage {
        val name = if (conversation.group) null else conversation.people.first().name
        if (!m.mms) {
            val type = when {
                !m.outgoing -> SmsBox.INBOX
                m.delivery == Delivery.Failed -> SmsBox.FAILED
                else -> SmsBox.SENT
            }
            return BackupMessage.Sms(
                conversation.people.first().number, m.text, m.at, type, read = m.read,
                status = if (m.delivery == Delivery.Delivered) 0 else -1, contactName = name,
            )
        }
        val addresses = if (m.outgoing) {
            listOf(MmsAddress(MmsAddress.OWN_TOKEN, MmsAddress.FROM)) + conversation.people.map { MmsAddress(it.number, MmsAddress.TO) }
        } else {
            val from = m.from ?: conversation.people.first()
            listOf(MmsAddress(from.number, MmsAddress.FROM)) +
                conversation.people.filter { it.number != from.number }.map { MmsAddress(it.number, MmsAddress.TO) }
        }
        val parts = m.parts.mapNotNull { part ->
            when (part) {
                is MessagePart.Text -> BackupPart("text/plain", "text_0.txt", "text_0", text = part.text)
                is MessagePart.Picture -> BackupPart("image/jpeg", "${part.key}.jpg", part.key, data = files[part.key])
                is MessagePart.Video -> BackupPart("video/mp4", part.name, part.key, data = files[part.key])
                is MessagePart.Audio -> BackupPart("audio/mp4", part.name, part.key, data = files[part.key])
                is MessagePart.File -> BackupPart("application/octet-stream", part.name)
                is MessagePart.NotFetched -> null
            }
        }
        return BackupMessage.Mms(addresses, m.at, if (m.outgoing) MmsBox.SENT else MmsBox.INBOX, parts, read = m.read, contactName = name)
    }

    override suspend fun restore(read: (keep: (BackupMessage) -> Boolean) -> Unit): Int {
        // What the phone has, by what a backup of it says: the same message twice is left out.
        val known = HashSet<String>()
        for ((id, list) in threads) {
            val conversation = Conversation(id, people.getValue(id), "", 0)
            for (m in list) known += keyOf(backupOf(conversation, m))
        }
        var stored = 0
        read keep@{ message ->
            if (!known.add(keyOf(message))) return@keep false
            store(message)
            stored++
            true
        }
        if (stored > 0) changed()
        return stored
    }

    private fun keyOf(m: BackupMessage): String = when (m) {
        is BackupMessage.Sms -> "sms|${m.outgoing}|${m.date}|${m.body}"
        is BackupMessage.Mms -> "mms|${m.outgoing}|${m.date / 1000}|${m.text}"
    }

    private fun store(m: BackupMessage) {
        when (m) {
            is BackupMessage.Sms -> {
                val delivery = when (m.type) {
                    SmsBox.FAILED -> Delivery.Failed
                    else -> if (m.status == 0) Delivery.Delivered else Delivery.Sent
                }
                threads.getValue(threadOf(m.address)) +=
                    Message("s${nextId++}", listOf(MessagePart.Text(m.body)), m.date, m.outgoing, delivery = delivery, read = m.read || m.outgoing)
            }
            is BackupMessage.Mms -> {
                val from = m.from
                val others = m.addresses.map { it.address }.filter { it != MmsAddress.OWN_TOKEN }.distinct()
                val thread = if (others.size <= 1) threadOf(others.firstOrNull() ?: "Unknown") else groupOf(others)
                val parts = m.parts.filter { !it.layout }.map { part ->
                    val type = part.contentType.lowercase()
                    val key = "restored-${nextId}-${part.name}"
                    part.data?.let { files[key] = it }
                    when {
                        part.text != null -> MessagePart.Text(part.text)
                        type.startsWith("image/") -> MessagePart.Picture(key, mayMove = mayMove(type))
                        type.startsWith("video/") -> MessagePart.Video(key, part.name)
                        type.startsWith("audio/") -> MessagePart.Audio(key, part.name)
                        else -> MessagePart.File(kindOf(type), part.name)
                    }
                }
                threads.getValue(thread) += Message(
                    "s${nextId++}", parts, m.date, m.outgoing, mms = true,
                    from = if (m.outgoing || from == null) null else personOf(from), read = m.read || m.outgoing,
                )
            }
        }
    }

    // The group conversation of exactly [numbers], made when there is none.
    private fun groupOf(numbers: List<String>): Long {
        people.entries.firstOrNull { (_, who) ->
            who.size == numbers.size && numbers.all { n -> who.any { PhoneNumbers.same(it.number, n) } }
        }?.let { return it.key }
        val id = (threads.keys.maxOrNull() ?: 0L) + 1
        threads[id] = ArrayList()
        people[id] = numbers.map { personOf(it) }
        return id
    }

    /**
     * Adds [message] to conversation [id] as one arriving would, and tells the observers. An
     * incoming one counts as unread unless it says otherwise.
     */
    fun receive(id: Long, message: Message) {
        threads.getValue(id) += message
        changed()
    }

    private fun changed() {
        for (listener in listeners) listener()
    }
}

/** What most networks take in one MMS, where the carrier does not say: 300 KB. */
const val MMS_MAX_BYTES = 300 * 1024

/** Room in an MMS for its headers, its layout and its text, besides what it carries. */
const val MMS_OVERHEAD_BYTES = 8 * 1024

/** Whether a picture of [type] can hold an animation that kpui plays. */
fun mayMove(type: String): Boolean = MOVING_TYPES.any { type.startsWith(it, ignoreCase = true) }

private val MOVING_TYPES = listOf("image/gif", "image/webp", "image/png", "image/apng")

/** The parts an attachment of the composer becomes in a sent message, by its type. */
private fun partOf(attachment: Attachment): MessagePart = when {
    attachment.type.startsWith("image/", ignoreCase = true) -> MessagePart.Picture(attachment.key, mayMove = mayMove(attachment.type))
    attachment.type.startsWith("video/", ignoreCase = true) -> MessagePart.Video(attachment.key, attachment.name)
    attachment.type.startsWith("audio/", ignoreCase = true) -> MessagePart.Audio(attachment.key, attachment.name)
    else -> MessagePart.File(kindOf(attachment.type), attachment.name)
}

private fun kindOf(type: String): String = when {
    type.startsWith("audio/", ignoreCase = true) -> "Audio"
    type.startsWith("video/", ignoreCase = true) -> "Video"
    type.contains("vcard", ignoreCase = true) -> "Contact card"
    else -> "Attachment"
}

/** What the list shows of [message]: its text, or what it carries. */
fun snippetOf(message: Message): String {
    val text = message.text
    val prefix = if (message.outgoing) "You: " else ""
    return when {
        text.isNotBlank() -> prefix + text.replace('\n', ' ')
        message.parts.any { it is MessagePart.Picture } -> prefix + "Picture"
        message.parts.any { it is MessagePart.Video } -> prefix + "Video"
        message.parts.any { it is MessagePart.Audio } -> prefix + "Voice message"
        message.parts.any { it is MessagePart.NotFetched } -> prefix + "Picture message"
        message.parts.any { it is MessagePart.File } -> prefix + "Attachment"
        else -> prefix + "Message"
    }
}
