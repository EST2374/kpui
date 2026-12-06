package dev.kpui.examples.apps.messages

import dev.kpui.Image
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
 * [snippet] is the last message as the list shows it, [at] when it came.
 */
data class Conversation(
    val id: Long,
    val people: List<Person>,
    val snippet: String,
    val at: Long,
    val unread: Int = 0,
    val photo: Image? = null,
) {
    /** The names of [people], as the list's title. */
    val title: String get() = people.joinToString(", ") { it.shown }.ifEmpty { "Unknown sender" }

    /** Whether it is a group conversation. */
    val group: Boolean get() = people.size > 1

    /** Whether the one person has a contact, so that the list shows initials, not a silhouette. */
    val named: Boolean get() = people.size == 1 && people.first().name != null
}

/** How far a message the user sent has come. */
enum class Delivery { Sending, Sent, Delivered, Failed }

/** A part of a message: its text, or an attachment of an MMS. */
sealed class MessagePart {
    data class Text(val text: String) : MessagePart()

    /**
     * A picture, loaded only when it scrolls into view ([MessageStore.picture]). [key] names it
     * in the store; [width] and [height] are its size where the store knows it, for the space
     * it takes before it is there.
     */
    data class Picture(val key: String, val width: Int = 0, val height: Int = 0) : MessagePart()

    /** Any other attachment (a vCard, an audio clip), shown by its kind. */
    data class File(val kind: String, val name: String = "") : MessagePart()
}

/**
 * One message of a conversation, an SMS or an MMS. [outgoing] ones carry their [delivery];
 * [from] is the sender of an incoming message in a group conversation.
 */
data class Message(
    val id: String,
    val parts: List<MessagePart>,
    val at: Long,
    val outgoing: Boolean,
    val mms: Boolean = false,
    val delivery: Delivery = Delivery.Sent,
    val from: Person? = null,
) {
    /** The text of the message, its text parts joined. */
    val text: String get() = parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text }
}

/**
 * Where the messages app reads the phone's messages (APPS-ROADMAP.md, S1). On Android it reads
 * `Telephony.Sms` and `Telephony.Mms`; the desktop, the tests and the screenshots use
 * [SampleMessages]. RCS chats are not in these providers, so no app but the system's shows them:
 * a conversation whose last message was one has a [Conversation.at] later than its last message
 * here, and an empty [Conversation.snippet].
 */
interface MessageStore {
    /** Every conversation, the one with the latest message first. */
    suspend fun conversations(): List<Conversation>

    /** The messages of conversation [id], oldest first: the latest ones, as many as fit. */
    suspend fun messages(id: Long): List<Message>

    /** The picture [key] of an MMS, made to be shown at most [maxSide] pixels wide and high. */
    suspend fun picture(key: String, maxSide: Int): Image? = null

    /** Calls [onChange] when a message came, was sent, read or deleted. */
    fun observe(onChange: () -> Unit): Subscription = Subscription {}
}

/** Made-up conversations for the desktop, the tests and the screenshots. */
class SampleMessages(now: Long = SampleDates.DEC_6_2026_NOON) : MessageStore {
    private var listeners = emptyList<() -> Unit>()
    private val threads = LinkedHashMap<Long, MutableList<Message>>()
    private val people = HashMap<Long, List<Person>>()
    private val unread = HashMap<Long, Int>()

    /** The pictures of the made-up MMS, by key. */
    val pictures = HashMap<String, Image>()

    init {
        val minute = 60_000L
        val hour = 60 * minute
        val day = 24 * hour
        fun person(number: String) = Person(
            number,
            SampleContacts.defaults.firstOrNull { c -> c.numbers.any { PhoneNumbers.same(it.number, number) } }?.name,
        )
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
        threads[id] = messages.toMutableList()
        people[id] = who
        unread[id] = unreadCount
    }

    override suspend fun conversations(): List<Conversation> = threads.map { (id, messages) ->
        val last = messages.last()
        Conversation(id, people.getValue(id), snippetOf(last), last.at, unread.getValue(id))
    }.sortedByDescending { it.at }

    override suspend fun messages(id: Long): List<Message> = threads[id].orEmpty().sortedBy { it.at }

    override suspend fun picture(key: String, maxSide: Int): Image? = pictures[key]

    override fun observe(onChange: () -> Unit): Subscription {
        listeners = listeners + onChange
        return Subscription { listeners = listeners - onChange }
    }

    /** Adds [message] to conversation [id] as one arriving would, and tells the observers. */
    fun receive(id: Long, message: Message) {
        threads.getValue(id) += message
        if (!message.outgoing) unread[id] = unread.getValue(id) + 1
        for (listener in listeners) listener()
    }
}

/** What the list shows of [message]: its text, or what it carries. */
fun snippetOf(message: Message): String {
    val text = message.text
    val prefix = if (message.outgoing) "You: " else ""
    return when {
        text.isNotBlank() -> prefix + text.replace('\n', ' ')
        message.parts.any { it is MessagePart.Picture } -> prefix + "Picture"
        message.parts.any { it is MessagePart.File } -> prefix + "Attachment"
        else -> prefix + "Message"
    }
}
