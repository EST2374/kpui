package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.CustomEventContentSerializerMappings
import de.connect2x.trixnity.core.model.EventId
import de.connect2x.trixnity.core.model.UserId
import de.connect2x.trixnity.core.model.events.MessageEventContent
import de.connect2x.trixnity.core.model.events.m.Mentions
import de.connect2x.trixnity.core.model.events.m.RelatesTo
import de.connect2x.trixnity.core.serialization.events.messageOf
import dev.kpui.examples.apps.chat.Poll
import dev.kpui.examples.apps.chat.PollOption
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/*
 * Polls as the other Matrix messengers have them (MSC3381), which Trixnity does not know. The plain
 * names, such as `m.poll.start`, may be used only in rooms with extensible events, and there are
 * none yet; until then everybody sends the long ones here. A poll is a message, a vote is an event
 * about it, and whoever reads them counts.
 */

/** A question to a chat. Whatever else its sender put into it is left out. */
internal data class PollStart(
    val question: String,
    val answers: List<Answer>,
    /** How many of the [answers] one person may pick. */
    val most: Int = 1,
    /** Whether the votes are to be seen only when it has ended. */
    val secret: Boolean = false,
    override val relatesTo: RelatesTo? = null,
) : MessageEventContent {
    data class Answer(val id: String, val text: String)

    constructor(poll: Poll) : this(poll.question, poll.options.mapIndexed { i, option -> Answer("${i + 1}", option.text) }, poll.most, poll.secret)

    override val mentions: Mentions? get() = null
    override val externalUrl: String? get() = null
    override fun copyWith(relatesTo: RelatesTo?) = copy(relatesTo = relatesTo)

    /** What a chat shows of it, after [votes] by who has picked what, for the user [me]. [unread] people's votes can't be opened. */
    fun shown(me: UserId, votes: Map<UserId, List<String>>, ended: Boolean, unread: Int = 0): Poll {
        val counts = HashMap<String, Int>()
        for (picks in votes.values) for (id in valid(picks)) counts[id] = (counts[id] ?: 0) + 1
        val mine = valid(votes[me].orEmpty())
        return Poll(question, answers.map { PollOption(it.text, counts[it.id] ?: 0, mine = it.id in mine, id = it.id) }, most, secret, ended, unread)
    }

    // One answer that the poll does not have makes the vote none at all.
    private fun valid(picks: List<String>): Set<String> {
        val counted = picks.take(most).toSet()
        return if (counted.all { id -> answers.any { it.id == id } }) counted else emptySet()
    }

    object Serializer : PollSerializer<PollStart>("start") {
        override fun JsonObjectBuilder.write(value: PollStart) {
            put(TEXT, value.question + value.answers.withIndex().joinToString("") { (i, answer) -> "\n${i + 1}. ${answer.text}" })
            putJsonObject(type) {
                put("kind", if (value.secret) SECRET else OPEN)
                put("max_selections", value.most)
                putJsonObject("question") { put(TEXT, value.question) }
                putJsonArray("answers") {
                    for (answer in value.answers) addJsonObject {
                        put("id", answer.id)
                        put(TEXT, answer.text)
                    }
                }
            }
        }

        override fun read(content: JsonObject, relatesTo: RelatesTo?): PollStart {
            // A change does not have to say outside what it says inside.
            val poll = content[type] as? JsonObject
                ?: return ((relatesTo as? RelatesTo.Replace)?.newContent as? PollStart)?.copy(relatesTo = relatesTo) ?: malformed()
            val question = words(poll["question"]) ?: malformed()
            val answers = (poll["answers"] as? JsonArray).orEmpty().mapNotNull { one ->
                Answer(string((one as? JsonObject)?.get("id")) ?: return@mapNotNull null, words(one) ?: return@mapNotNull null)
            }.distinctBy { it.id }.take(MOST_ANSWERS)
            if (answers.isEmpty()) malformed()
            val most = (poll["max_selections"] as? JsonPrimitive)?.intOrNull ?: 1
            // Any other kind is one that nobody here knows, and then the careful one is meant.
            return PollStart(question, answers, most.coerceIn(1, answers.size), secret = string(poll["kind"]) != OPEN, relatesTo)
        }

        private fun words(of: JsonElement?): String? = (of as? JsonObject)?.let { string(it[TEXT]) ?: string(it["body"]) }?.trim()?.takeIf { it.isNotEmpty() }
    }

    private companion object {
        const val OPEN = "org.matrix.msc3381.poll.disclosed"
        const val SECRET = "org.matrix.msc3381.poll.undisclosed"

        /** More are not counted, says the proposal. */
        const val MOST_ANSWERS = 20
    }
}

/** What somebody picks in a poll now, whatever it was before: the ids of the answers, or none. */
internal data class PollVote(val picks: List<String>, override val relatesTo: RelatesTo?) : MessageEventContent {
    constructor(poll: EventId, picks: List<String>) : this(picks, RelatesTo.Reference(poll))

    override val mentions: Mentions? get() = null
    override val externalUrl: String? get() = null
    override fun copyWith(relatesTo: RelatesTo?) = copy(relatesTo = relatesTo)

    object Serializer : PollSerializer<PollVote>("response") {
        override fun JsonObjectBuilder.write(value: PollVote) {
            putJsonObject(type) { putJsonArray("answers") { value.picks.forEach(::add) } }
        }

        override fun read(content: JsonObject, relatesTo: RelatesTo?): PollVote {
            val vote = content[type] as? JsonObject ?: malformed()
            // What is no answer counts as one that the poll does not have.
            return PollVote((vote["answers"] as? JsonArray).orEmpty().map { string(it).orEmpty() }, relatesTo)
        }
    }
}

/** From now on no vote counts any more. [words] are for those who don't know polls. */
internal data class PollEnd(val words: String, override val relatesTo: RelatesTo?) : MessageEventContent {
    constructor(id: EventId, poll: Poll) : this(
        "The poll has ended. " + if (poll.winners.isEmpty()) "Nobody voted." else "Most votes: ${poll.winners.joinToString(", ") { it.text }}", RelatesTo.Reference(id),
    )

    override val mentions: Mentions? get() = null
    override val externalUrl: String? get() = null
    override fun copyWith(relatesTo: RelatesTo?) = copy(relatesTo = relatesTo)

    object Serializer : PollSerializer<PollEnd>("end") {
        override fun JsonObjectBuilder.write(value: PollEnd) {
            put(TEXT, value.words)
            putJsonObject(type) {}
        }

        override fun read(content: JsonObject, relatesTo: RelatesTo?): PollEnd {
            if (type !in content) malformed()
            return PollEnd(string(content[TEXT]).orEmpty(), relatesTo)
        }
    }
}

/** Reads and writes one [kind] of a poll's events by hand: the project has no serialization plugin, and anybody can send anything. */
internal abstract class PollSerializer<T : MessageEventContent>(kind: String) : KSerializer<T> {
    /** The event's type, which is also the name of the main thing in it. */
    val type = "org.matrix.msc3381.poll.$kind"

    override val descriptor: SerialDescriptor = buildClassSerialDescriptor(type)

    /** Puts everything into the event but what it relates to. */
    protected abstract fun JsonObjectBuilder.write(value: T)

    /** Fails where [content] is no such event, such as one that was deleted: then it is empty. */
    protected abstract fun read(content: JsonObject, relatesTo: RelatesTo?): T

    final override fun serialize(encoder: Encoder, value: T) = (encoder as JsonEncoder).encodeJsonElement(
        buildJsonObject {
            write(value)
            value.relatesTo?.let { put(RELATES_TO, encoder.json.encodeToJsonElement(RelatesTo.Serializer, it)) }
        },
    )

    final override fun deserialize(decoder: Decoder): T {
        val content = (decoder as JsonDecoder).decodeJsonElement() as? JsonObject ?: malformed()
        return read(content, relation(decoder.json, content))
    }

    private fun relation(json: Json, content: JsonObject): RelatesTo? = (content[RELATES_TO] as? JsonObject)?.let { json.decodeFromJsonElement(RelatesTo.Serializer, it) }

    protected fun string(of: JsonElement?): String? = (of as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    protected fun malformed(): Nothing = throw SerializationException("This is no $type")

    protected companion object {
        const val TEXT = "org.matrix.msc1767.text"
        private const val RELATES_TO = "m.relates_to"
    }
}

/** Tells the client of the three, so that it asks the server for them and opens them. */
internal val pollEvents = CustomEventContentSerializerMappings {
    messageOf(PollStart.Serializer.type, PollStart.Serializer)
    messageOf(PollVote.Serializer.type, PollVote.Serializer)
    messageOf(PollEnd.Serializer.type, PollEnd.Serializer)
}
