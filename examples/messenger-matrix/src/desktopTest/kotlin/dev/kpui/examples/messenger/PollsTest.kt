package dev.kpui.examples.messenger

import de.connect2x.trixnity.core.model.EventId
import de.connect2x.trixnity.core.model.UserId
import de.connect2x.trixnity.core.model.events.ClientEvent.RoomEvent
import de.connect2x.trixnity.core.model.events.MessageEventContent
import de.connect2x.trixnity.core.model.events.RedactedMessageEventContent
import de.connect2x.trixnity.core.model.events.m.RelatesTo
import de.connect2x.trixnity.core.serialization.createMatrixEventJson
import de.connect2x.trixnity.core.serialization.events.EventContentSerializerMappings
import de.connect2x.trixnity.core.serialization.events.default
import dev.kpui.examples.apps.chat.Poll
import dev.kpui.examples.apps.chat.PollOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What a poll is to the other Matrix messengers. The events are the examples of MSC3381, "Unstable prefix". */
class PollsTest {
    private val json = createMatrixEventJson(EventContentSerializerMappings.default + pollEvents)
    private val me = UserId("@me:example.org")

    private fun event(kind: String, content: String) =
        """{"type":"org.matrix.msc3381.poll.$kind","event_id":"${'$'}1","sender":"@ben:example.org","room_id":"!r:example.org","origin_server_ts":1,"content":$content}"""

    private fun read(kind: String, content: String): MessageEventContent =
        assertIs<RoomEvent.MessageEvent<*>>(json.decodeFromString(assertNotNull(json.serializersModule.getContextual(RoomEvent::class)), event(kind, content))).content

    private fun question(poll: String) = read("start", """{"org.matrix.msc1767.text":"Question","org.matrix.msc3381.poll.start":$poll}""")

    @Test
    fun whatOthersSendIsRead() {
        val party = """{
            "org.matrix.msc1767.text": "What should we order for the party?\n1. Pizza 🍕\n2. Poutine 🍟",
            "org.matrix.msc3381.poll.start": {
              "kind": "org.matrix.msc3381.poll.disclosed", "max_selections": 1,
              "question": {"org.matrix.msc1767.text": "What should we order for the party?"},
              "answers": [{"id": "pizza", "org.matrix.msc1767.text": "Pizza 🍕"}, {"id": "poutine", "org.matrix.msc1767.text": "Poutine 🍟"}]
            }}"""
        val poll = assertIs<PollStart>(read("start", party))
        assertEquals(PollStart("What should we order for the party?", listOf(PollStart.Answer("pizza", "Pizza 🍕"), PollStart.Answer("poutine", "Poutine 🍟"))), poll)
        val vote = assertIs<PollVote>(read("response", """{"m.relates_to":{"rel_type":"m.reference","event_id":"${'$'}poll"},"org.matrix.msc3381.poll.response":{"answers":["pizza"]}}"""))
        assertEquals(PollVote(EventId("${'$'}poll"), listOf("pizza")), vote)
        val end = """{"m.relates_to":{"rel_type":"m.reference","event_id":"${'$'}poll"},"org.matrix.msc1767.text":"The poll has ended.","org.matrix.msc3381.poll.end":{}}"""
        assertEquals(PollEnd("The poll has ended.", RelatesTo.Reference(EventId("${'$'}poll"))), read("end", end))
        // A change says it all once more inside.
        val change = assertIs<PollStart>(read("start", """{"m.new_content":$party,"m.relates_to":{"rel_type":"m.replace","event_id":"${'$'}poll"}}"""))
        assertEquals(poll, assertIs<RelatesTo.Replace>(change.relatesTo).newContent)
    }

    @Test
    fun whatIsSentIsReadTheSame() {
        val poll = PollStart(Poll("Which \"evening\"?", listOf(PollOption("Friday", 3, mine = true), PollOption("Saturday")), most = 2, secret = true))
        for ((kind, content) in listOf("start" to poll, "response" to PollVote(EventId("${'$'}poll"), listOf("1", "2")), "end" to PollEnd(EventId("${'$'}poll"), poll.shown(me, emptyMap(), false)))) {
            val written = when (content) {
                is PollStart -> json.encodeToString(PollStart.Serializer, content)
                is PollVote -> json.encodeToString(PollVote.Serializer, content)
                else -> json.encodeToString(PollEnd.Serializer, content as PollEnd)
            }
            assertEquals<Any>(content, read(kind, written))
        }
        // Those who don't know polls see at least what was asked, and that it is over.
        assertTrue("Which \\\"evening\\\"?\\n1. Friday\\n2. Saturday" in json.encodeToString(PollStart.Serializer, poll))
        val votes = mapOf(me to listOf("1"), UserId("@ben:example.org") to listOf("2", "1"))
        assertEquals("The poll has ended. Most votes: Friday", PollEnd(EventId("${'$'}poll"), poll.shown(me, votes, false)).words)
    }

    @Test
    fun whatIsNoPollIsNone() {
        assertIs<RedactedMessageEventContent>(read("start", "{}"))
        assertIs<RedactedMessageEventContent>(read("response", "{}"))
        for (bad in listOf("3", "{}", """{"question":{"org.matrix.msc1767.text":" "},"answers":[]}""", """{"question":{"org.matrix.msc1767.text":"Well?"},"answers":[{"id":1},7,{"id":"a"}]}""")) {
            assertTrue(question(bad) !is PollStart, bad)
        }
        // Any kind that nobody knows keeps the votes to itself, and nobody gets more than there is to pick.
        val odd = """{"question":{"body":"Well?"},"kind":"org.example.loud","max_selections":1000000,"answers":[{"id":"a","org.matrix.msc1767.text":"A"},{"id":"a","org.matrix.msc1767.text":"B"},{"id":"c","org.matrix.msc1767.text":"C"}]}"""
        assertEquals(PollStart("Well?", listOf(PollStart.Answer("a", "A"), PollStart.Answer("c", "C")), most = 2, secret = true), question(odd))
        val many = (1..500).joinToString(",") { """{"id":"$it","org.matrix.msc1767.text":"$it"}""" }
        assertEquals(20, assertIs<PollStart>(question("""{"question":{"body":"Well?"},"max_selections":-3,"answers":[$many]}""")).also { assertEquals(1, it.most) }.answers.size)
        assertEquals(listOf(""), assertIs<PollVote>(read("response", """{"org.matrix.msc3381.poll.response":{"answers":[{}]}}""")).picks)
    }
}
