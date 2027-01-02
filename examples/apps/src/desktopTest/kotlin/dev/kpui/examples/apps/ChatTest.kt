package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.backend.Json
import dev.kpui.backend.SavePlace
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.chat.AlertState
import dev.kpui.examples.apps.chat.AlertWay
import dev.kpui.examples.apps.chat.Chat
import dev.kpui.examples.apps.chat.ChatAlerts
import dev.kpui.examples.apps.chat.ChatBackend
import dev.kpui.examples.apps.chat.ChatDevice
import dev.kpui.examples.apps.chat.ChatExport
import dev.kpui.examples.apps.chat.ChatFile
import dev.kpui.examples.apps.chat.ChatFilter
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatPage
import dev.kpui.examples.apps.chat.ChatPicture
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ChatServer
import dev.kpui.examples.apps.chat.ChatSound
import dev.kpui.examples.apps.chat.ChatState
import dev.kpui.examples.apps.chat.ChatTab
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.chat.FakeChatBackend
import dev.kpui.examples.apps.chat.ASK_LINK
import dev.kpui.examples.apps.chat.GROUP_LINK
import dev.kpui.examples.apps.chat.Invite
import dev.kpui.examples.apps.chat.Message
import dev.kpui.examples.apps.chat.MessageState
import dev.kpui.examples.apps.chat.NeedsPassword
import dev.kpui.examples.apps.chat.NewMessage
import dev.kpui.examples.apps.chat.NoAccount
import dev.kpui.examples.apps.chat.Note
import dev.kpui.examples.apps.chat.Person
import dev.kpui.examples.apps.chat.Poll
import dev.kpui.examples.apps.chat.PollOption
import dev.kpui.examples.apps.chat.Reaction
import dev.kpui.examples.apps.chat.ReadyFile
import dev.kpui.examples.apps.chat.Voice
import dev.kpui.examples.apps.chat.dayLabel
import dev.kpui.examples.apps.chat.listTime
import dev.kpui.examples.apps.messages.VoiceListener
import dev.kpui.examples.apps.messages.VoicePlayer
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.jetbrains.skia.Bitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipInputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What the messenger does besides sending (see [AppsTest] for that): the menu on a message,
 * answers, edits, reactions, polls, voice messages, the search in a chat, the people, the
 * user's page and the first start. Driven by what the screen shows.
 */
class ChatTest {
    private var host: HeadlessWindow? = null
    private val staleReads = ArrayList<StaleRead>()
    private val model by lazy { ChatModel() }

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun open(width: Int = 390, height: Int = 844, view: () -> View = { ChatView(model) }): HeadlessWindow =
        HeadlessWindow(width, height, clock = VirtualClock()) { view() }.also { host = it; it.renderPng() }

    /** A phone with the chat [id] open. */
    private fun openChat(id: String): HeadlessWindow {
        val window = open()
        model.select(id)
        window.renderPng()
        return window
    }

    private fun chat(id: String): Chat = model.chats.first { it.id == id }

    private fun message(chatId: String, id: String): Message = chat(chatId).messages.first { it.id == id }

    private fun HeadlessWindow.has(id: String): Boolean = find { it.key == id && it.isVisible }.isNotEmpty()

    /** Right-clicks the bubble of message [id], which opens its menu as a long press does. */
    private fun HeadlessWindow.menuOn(id: String) {
        val at = find { it.key == id && it.isVisible }.first().center
        window.mouseDown(at.x, at.y, MouseButton.Right)
        window.mouseUp(at.x, at.y, MouseButton.Right)
        renderPng()
    }

    // -----------------------------------------------------------------------------------------
    // The menu on a message
    // -----------------------------------------------------------------------------------------

    @Test
    fun aLongPressOnABubbleOpensItsMenu() {
        val window = openChat("1")
        window.drag("9", 0f, 0f, holdMillis = 700)
        window.renderPng()
        assertTrue(window.shows("Reply"))
        assertFalse(window.shows("Delete for everyone"), "nobody deletes what somebody else wrote")
        assertFalse(window.shows("Edit"))
    }

    @Test
    fun aMessageIsDeletedForEveryoneOnlyAfterAQuestion() {
        val window = openChat("1")
        val mine = chat("1").messages.last { it.mine && it.isOut && window.has(it.id) }.id
        window.menuOn(mine)
        window.click("delete")
        window.renderPng()
        assertTrue(window.shows("Delete this message for everyone?"))
        assertFalse(message("1", mine).deleted)
        // Enter answers with the button that has the focus, "Cancel".
        window.window.keyDown(Keys.Enter)
        window.renderPng()
        assertFalse(window.shows("Delete this message for everyone?"))
        assertFalse(message("1", mine).deleted)
        window.menuOn(mine)
        window.click("delete")
        window.renderPng()
        window.click("confirm-action")
        window.renderPng()
        assertTrue(message("1", mine).deleted)
    }

    @Test
    fun theMenuStaysInTheWindowWhereverTheBubbleIs() {
        val window = open(390, 480)
        model.select("1")
        window.renderPng()
        // The newest message is right above the composer: there is no room for the menu below it.
        window.menuOn("9")
        for (key in listOf("reply", "copy", "forward")) {
            val entry = window.boundsOf(key)
            assertTrue(entry.y >= 0f && entry.y + entry.height <= 480f, "$key at $entry")
        }
        window.window.keyDown(Keys.Escape)
        window.renderPng()
        assertFalse(window.shows("Forward"))
    }

    @Test
    fun aReplyQuotesWhatItAnswers() {
        val window = openChat("1")
        window.menuOn("9")
        window.click("reply")
        assertTrue(window.shows("Reply to Maya"))
        // The composer has the focus, so the user just writes.
        window.window.textInput("Yes, at ten")
        window.click("send")
        val sent = chat("1").messages.last()
        assertEquals("Yes, at ten" to "9", sent.text to sent.replyTo)
        assertFalse(window.shows("Reply to Maya"))
        assertNull(model.replyingTo)
    }

    @Test
    fun aMessagePulledToTheRightIsAnswered() {
        val window = openChat("1")
        val before = window.boundsOf("9")
        window.drag("9", 90f, 4f)
        assertEquals("9", model.replyingTo)
        window.renderPng()
        assertTrue(window.shows("Reply to Maya"))
        assertFalse(window.shows("Forward"), "it is no long press")
        assertEquals(before.x, window.boundsOf("9").x, "it is back where it was")
        // The composer has the focus, as after the menu's entry.
        window.window.textInput("Yes, at ten")
        window.click("send")
        assertEquals("9", chat("1").messages.last().replyTo)
        window.renderPng()

        // The user's own can be answered too, and are pulled the same way.
        val mine = chat("1").messages.last { it.mine && it.isOut && it.voice == null && window.has(it.id) }.id
        window.drag(mine, 90f, 0f)
        assertEquals(mine, model.replyingTo)
    }

    @Test
    fun aMessagePulledTooLittleOrAnotherWayIsNotAnswered() {
        val window = openChat("1")
        window.drag("9", 40f, 0f)
        window.drag("9", -90f, 0f)
        assertNull(model.replyingTo)
        // Pulled far and brought back again.
        val at = window.boundsOf("9").center
        window.window.touchDown(1, at.x, at.y, 900_000)
        window.window.touchMove(1, at.x + 90f, at.y, 900_100)
        window.renderPng()
        assertTrue(window.boundsOf("9").center.x > at.x + 50f, "it follows the finger")
        window.window.touchMove(1, at.x + 10f, at.y, 900_200)
        window.window.touchUp(1, at.x + 10f, at.y, 900_300)
        assertNull(model.replyingTo)
        // A mouse has the menu, and may mark something one day.
        window.window.mouseDown(at.x, at.y)
        window.window.mouseMove(at.x + 90f, at.y)
        window.window.mouseUp(at.x + 90f, at.y)
        assertNull(model.replyingTo)
        // A finger that rested has opened the menu; where it goes from there answers nothing.
        window.window.touchDown(1, at.x, at.y, 910_000)
        window.advance(700)
        window.renderPng()
        assertTrue(window.shows("Forward"))
        window.window.touchMove(1, at.x + 90f, at.y, 910_800)
        window.window.touchUp(1, at.x + 90f, at.y, 910_900)
        assertNull(model.replyingTo)
        window.window.keyDown(Keys.Escape)
        window.renderPng()
        // Up and down is the list's, however far aside it ends.
        window.drag("9", 90f, 150f)
        assertNull(model.replyingTo)
    }

    @Test
    fun aTapOnAQuoteLeadsToItsMessage() {
        val window = open(390, 480)
        model.select("1")
        model.replyTo("1")
        model.setDraft("1", "We are")
        window.renderPng()
        window.click("send")
        window.renderPng()
        assertFalse(window.shows("Are we still on for Saturday?") && window.find { it.key == "1" && it.isVisible }.isNotEmpty(), "the first message is far above")
        val quote = window.find { it.key == "quote" && it.isVisible }.last()
        window.click(quote)
        window.renderPng()
        assertTrue(window.find { it.key == "1" && it.isVisible }.isNotEmpty(), "the quoted message is on the screen")
    }

    @Test
    fun editingChangesTheMessageAndGivesTheDraftBack() {
        val window = openChat("1")
        model.setDraft("1", "half a thought")
        window.renderPng()
        window.menuOn("6")
        window.click("edit")
        assertTrue(window.shows("Edit message"))
        window.window.keyDown(Keys.End, Modifiers(control = true))
        window.window.textInput(" Or longer.")
        window.click("send")
        val edited = message("1", "6")
        assertTrue(edited.edited)
        assertTrue(edited.text.endsWith("length. Or longer."), edited.text)
        assertTrue(window.shows("Edited 9:12"))
        assertEquals("half a thought", model.draft("1"))
        assertEquals(9, chat("1").messages.size, "nothing was sent")
    }

    @Test
    fun escapeLeavesAnEditedMessageAsItWas() {
        val window = openChat("1")
        val before = message("1", "6")
        window.menuOn("6")
        window.click("edit")
        window.window.textInput("nonsense")
        window.window.keyDown(Keys.Escape)
        window.renderPng()
        assertEquals(before, message("1", "6"))
        assertEquals("", model.draft("1"))
        assertFalse(window.shows("Edit message"))
    }

    @Test
    fun aDeletedMessageLeavesItsPlace() {
        val window = openChat("1")
        window.menuOn("6")
        window.click("delete")
        window.renderPng()
        window.click("confirm-action")
        window.renderPng()
        assertTrue(window.shows("You deleted this message"))
        assertFalse(window.shows("lake loop"))
        // On one line: the note is as wide as it needs.
        assertTrue(window.boundsOf("9").y > 0f)
        assertEquals(1, window.find { it.text?.startsWith("You deleted this message") == true }.size)
        model.delete("1", "9")
        assertFalse(message("1", "9").deleted, "somebody else's stays")
    }

    @Test
    fun reactionsAreOneForEachPerson() {
        openChat("1")
        assertEquals(1, message("1", "7").reactions.single().count)
        model.react("1", "7", "👍")
        assertEquals(listOf("👍"), message("1", "7").reactions.map { it.emoji }, "the heart was the user's own")
        model.react("1", "7", "👍")
        assertEquals(emptyList(), message("1", "7").reactions)
    }

    @Test
    fun anEmojiOfTheMenuLandsUnderTheBubble() {
        val window = openChat("1")
        window.menuOn("9")
        window.click("emoji-😂")
        window.renderPng()
        assertEquals("😂", message("1", "9").reactions.single().emoji)
        // A tap on it takes it back.
        window.click("reaction-😂")
        assertEquals(emptyList(), message("1", "9").reactions)
    }

    @Test
    fun copyPutsTheWordsOnTheClipboard() {
        val window = openChat("1")
        window.menuOn("9")
        window.click("copy")
        assertEquals("Lake loop it is. Meet at the parking lot?", window.clipboardText)
        assertTrue(window.shows("Copied"))
        window.advance(4_100)
        window.renderPng()
        assertFalse(window.shows("Copied"))
    }

    @Test
    fun forwardingAsksForTheChat() {
        val window = openChat("1")
        window.menuOn("9")
        window.click("forward")
        window.renderPng()
        assertTrue(window.shows("Forward to…"))
        window.clickText("Jonas Weber")
        window.renderPng()
        assertEquals("3", model.selectedId)
        val sent = chat("3").messages.last()
        assertEquals("Lake loop it is. Meet at the parking lot?" to true, sent.text to sent.forwarded)
        assertTrue(window.shows("Forwarded"))
    }

    // -----------------------------------------------------------------------------------------
    // What goes into a chat besides words
    // -----------------------------------------------------------------------------------------

    @Test
    fun enterSendsAtADeskAndBreaksTheLineOnAPhone() {
        val window = open(1200, 780)
        window.clickText("Message")
        window.window.textInput("one")
        window.window.keyDown(Keys.Enter, Modifiers(shift = true))
        window.window.textInput("two")
        assertEquals("one\ntwo", model.draft("1"))
        window.window.keyDown(Keys.Enter)
        assertEquals("one\ntwo", chat("1").messages.last().text)
        window.resize(390, 800)
        window.renderPng()
        window.clickText("Message")
        window.window.textInput("three")
        window.window.keyDown(Keys.Enter)
        assertEquals("three\n", model.draft("1"))
    }

    @Test
    fun aVoiceMessageIsRecordedSentAndPlayed() {
        val window = openChat("1")
        window.click("record")
        window.advance(3_000)
        window.renderPng()
        assertTrue(window.shows("0:03"))
        window.click("send-recording")
        window.renderPng()
        val sent = chat("1").messages.last()
        assertEquals(3, sent.voice?.seconds)
        assertFalse(model.recording)

        model.play(sent)
        window.advance(1_500)
        assertTrue(model.voice.playing)
        assertEquals(sent.id, model.voice.key)
        window.advance(2_000)
        assertFalse(model.voice.playing, "it ends by itself")
    }

    /** A microphone and a loudspeaker that only note what is asked of them. */
    private class Sound(private val clock: () -> Long) : ChatSound {
        var problem: String? = null
        var recording: Recording? = null
        val played = ArrayList<Player>()

        inner class Recording : ChatSound.Recording {
            private val began = clock()
            var held = false
            var cancelled = false
            override var millis = 0L
                get() = if (held) field else (clock() - began).also { field = it }
            override val loudness = 0.5f

            override fun hold() {
                millis
                held = true
            }

            override suspend fun end() = ChatSound.Recorded(Voice(millis, listOf(0f, 1f, 0.5f)), ReadyFile(ChatFile("Voice message.ogg", ChatFile.Kind.Sound, "audio/ogg", 3), byteArrayOf(1, 2, 3)))

            override fun cancel() {
                cancelled = true
            }
        }

        class Player(val bytes: ByteArray, val listener: VoiceListener) : VoicePlayer {
            override var position = 0L
            var plays = false
            var released = false

            override fun play() {
                plays = true
            }

            override fun pause() {
                plays = false
            }

            override fun seekTo(millis: Long) {
                position = millis
            }

            override fun release() {
                released = true
            }
        }

        override suspend fun record(): ChatSound.Recording {
            problem?.let { throw ChatProblem(it) }
            return Recording().also { recording = it }
        }

        override fun player(bytes: ByteArray, type: String?, listener: VoiceListener): VoicePlayer = Player(bytes, listener).also { played += it }
    }

    /** A server that takes sounds, and has no samples to send. */
    private class SoundServer(private val chats: FakeChatBackend = FakeChatBackend()) : ChatBackend by chats {
        override val state = MutableStateFlow(chats.state.value.copy(sendsMore = false))
        var reachable = true

        override fun send(chatId: String, message: NewMessage) {
            chats.send(chatId, message)
            state.value = chats.state.value.copy(sendsMore = false)
        }

        override suspend fun file(chatId: String, messageId: String): ByteArray =
            if (reachable) chats.file(chatId, messageId) else throw ChatProblem("The server can't be reached")
    }

    /** A phone with a chat on [SoundServer] open, and a [Sound]. */
    private fun withSound(test: (HeadlessWindow, ChatModel, SoundServer, Sound) -> Unit) {
        val server = SoundServer()
        val clock = VirtualClock()
        val sound = Sound { clock.nowMillis }
        val model = ChatModel(server, sound = sound)
        val window = HeadlessWindow(390, 844, clock = clock) { ChatView(model) }.also { host = it }
        model.select("1")
        window.renderPng()
        test(window, model, server, sound)
    }

    @Test
    fun aRealVoiceMessageIsWhatTheMicrophoneHeard() = withSound { window, model, _, sound ->
        window.click("record")
        window.advance(4_000)
        window.renderPng()
        assertTrue(model.recordedWave.isNotEmpty() && model.recordedWave.all { it == 0.5f })
        // Out of sight nobody listens, and what was said stays.
        model.holdRecording()
        val millis = model.recordedMillis
        window.advance(3_000)
        window.renderPng()
        assertTrue(model.recording && model.recordedMillis - millis <= 100, "${model.recordedMillis} after $millis")
        window.click("send-recording")
        window.renderPng()
        val sent = model.chats.first { it.id == "1" }.messages.last()
        assertEquals(listOf(0f, 1f, 0.5f), sent.voice?.wave)
        assertEquals("audio/ogg", sent.file?.type)
        assertEquals("Voice message, 0:04", sent.summary)

        // Play, which gets the sound first, go to the middle, stop, go on, and hear the end.
        window.click(window.find { it.key == "play" && it.isVisible }.maxBy { it.bounds.y })
        window.advance(300)
        val player = sound.played.single()
        assertContentEquals(byteArrayOf(1, 2, 3), player.bytes)
        assertTrue(player.plays && model.voice.playing)
        player.listener.prepared(4_100)
        window.renderPng()
        val wave = window.find { it.key == "wave" && it.isVisible }.maxBy { it.bounds.y }.bounds
        window.window.mouseDown(wave.x + wave.width / 2, wave.y + 5f)
        window.window.mouseUp(wave.x + wave.width / 2, wave.y + 5f)
        assertEquals(2_050L, player.position)
        model.play(sent)
        assertFalse(player.plays)
        model.play(sent)
        assertTrue(player.plays, "where it was")
        assertEquals(2_050L, player.position)
        player.listener.ended()
        assertFalse(model.voice.playing)
        model.closeChat()
        assertTrue(player.released)
    }

    @Test
    fun voiceMessagesInARowPlayOneAfterTheOther() = withSound { window, model, server, sound ->
        fun said(millis: Long) = NewMessage("", voice = Voice(millis), file = ReadyFile(ChatFile("a.ogg", ChatFile.Kind.Sound, "audio/ogg"), byteArrayOf((millis / 1_000).toByte())))
        for (millis in listOf(5_000L, 6_000L, 7_000L)) server.send("1", said(millis))
        server.send("1", NewMessage("That is all"))
        server.send("1", said(8_000))
        window.advance(100)
        window.renderPng()
        val (first, second, third) = model.chats.first { it.id == "1" }.messages.takeLast(5)

        model.play(first)
        window.advance(100)
        sound.played.single().listener.ended()
        window.advance(100)
        window.renderPng()
        assertEquals(second.id to true, model.voice.key to model.voice.playing)
        assertEquals(listOf(5, 6), sound.played.map { it.bytes.single().toInt() })
        assertTrue(sound.played[0].released && sound.played[1].plays)

        // Stopped is stopped, and the user's own choice counts.
        model.play(second)
        window.advance(100)
        assertFalse(model.voice.playing)
        model.play(first)
        window.advance(100)
        model.play(third)
        window.advance(100)
        assertEquals(third.id to true, model.voice.key to model.voice.playing)
        assertEquals(3, sound.played.count { it.released }, "only one at a time")

        // Words end the row: the next one may be about them.
        sound.played.last().listener.ended()
        window.advance(500)
        assertEquals(third.id to false, model.voice.key to model.voice.playing)
        assertEquals(4, sound.played.size)
    }

    @Test
    fun aRecordingThatCannotBeIsSaid() = withSound { window, model, _, sound ->
        sound.problem = "No microphone here."
        window.click("record")
        window.advance(200)
        window.renderPng()
        assertFalse(model.recording)
        assertTrue(window.shows("No microphone here."))
        sound.problem = null
        window.click("record")
        window.advance(2_000)
        window.renderPng()
        assertTrue(model.recording, "and the next try works")
        val recording = sound.recording!!
        model.closeChat()
        assertTrue(recording.cancelled, "nobody listens once the chat is left")
        assertFalse(model.recording)
    }

    @Test
    fun aSoundThatCannotBeHadIsTriedAgainWithTheNextTap() = withSound { window, model, server, sound ->
        val file = ReadyFile(ChatFile("a.ogg", ChatFile.Kind.Sound, "audio/ogg"), ByteArray(2))
        server.send("1", NewMessage("", voice = Voice(5_000), file = file))
        window.advance(100)
        window.renderPng()
        val sent = model.chats.first { it.id == "1" }.messages.last()
        server.reachable = false
        model.play(sent)
        window.advance(200)
        window.renderPng()
        assertTrue(window.shows("Can't be played") && window.shows("The server can't be reached"))
        server.reachable = true
        model.play(sent)
        window.advance(200)
        window.renderPng()
        assertTrue(sound.played.single().plays)
        assertFalse(window.shows("Can't be played"))
    }

    @Test
    fun aThrownAwayRecordingSendsNothing() {
        val window = openChat("1")
        window.click("record")
        window.advance(2_000)
        window.click("cancel-recording")
        window.renderPng()
        assertEquals(9, chat("1").messages.size)
        assertTrue(window.shows("Message"), "the composer is back")
    }

    @Test
    fun aPictureTakesTheDraftAsItsCaption() {
        val window = openChat("1")
        window.clickText("Message")
        window.window.textInput("Look")
        window.click("attach")
        window.renderPng()
        window.click("picture-Dunes")
        val sent = chat("1").messages.last()
        assertEquals("Look", sent.text)
        assertEquals("Dunes", sent.picture?.name)
        assertEquals("", model.draft("1"))
        // Tapped, it shows large.
        window.renderPng()
        window.click(window.find { it.key == "picture" && it.isVisible }.last())
        window.renderPng()
        window.click("close-viewer")
        window.renderPng()
        assertTrue(window.find { it.key == "close-viewer" }.isEmpty())
    }

    @Test
    fun aPollNeedsAQuestionAndTwoAnswers() {
        val window = openChat("2")
        window.click("attach")
        window.renderPng()
        window.click("new-poll")
        window.renderPng()
        window.window.textInput("Who drives?")
        window.click("poll-answer-0")
        window.window.textInput("Tom")
        window.click("poll-send")
        assertNull(chat("2").messages.last().poll, "one answer is no choice")
        window.click("poll-answer-1")
        window.window.textInput("Maya")
        window.click("poll-send")
        window.renderPng()
        val poll = chat("2").messages.last().poll!!
        assertEquals("Who drives?" to listOf("Tom", "Maya"), poll.question to poll.options.map { it.text })
        assertTrue(window.shows("Who drives?"))
    }

    @Test
    fun aVoteMovesFromOneAnswerToTheOther() {
        openChat("2")
        val id = chat("2").messages.first { it.poll != null }.id
        fun votes() = message("2", id).poll!!.options.map { it.votes }
        assertEquals(listOf(3, 1), votes())
        model.vote("2", id, 1)
        assertEquals(listOf(2, 2), votes())
        model.vote("2", id, 1)
        assertEquals(listOf(2, 1), votes(), "a second tap takes the vote back")
    }

    /** The samples, with [poll] in place of theirs. */
    private fun asking(poll: Poll) = MutableStateFlow(
        FakeChatBackend().state.value.let { it.copy(chats = it.chats.map { chat -> chat.copy(messages = chat.messages.map { one -> if (one.poll == null) one else one.copy(poll = poll) }) }) },
    )

    @Test
    fun severalAnswersArePickedWhereThePollSaysSo() {
        val poll = Poll("Who brings what?", listOf(PollOption("Bread"), PollOption("Cheese", 1), PollOption("Fruit")), most = 2)
        val two = poll.voted(0).voted(1)
        assertEquals(listOf(1, 2, 0), two.options.map { it.votes })
        assertEquals(two, two.voted(2), "a third one is too many")
        assertEquals(listOf(0, 2, 1), two.voted(0).voted(2).options.map { it.votes })
        assertEquals(listOf("Cheese"), two.winners.map { it.text })
        assertEquals(emptyList(), Poll("?", listOf(PollOption("a"), PollOption("b"))).winners)
        val over = two.copy(ended = true)
        assertEquals(over, over.voted(0))
        assertEquals(Poll("Who brings what?", listOf(PollOption("Bread"), PollOption("Cheese"), PollOption("Fruit")), most = 2), over.again())
        // The one who picks too many is told.
        val state = asking(two)
        val model = ChatModel(object : ChatBackend by FakeChatBackend() { override val state = state })
        model.vote("2", state.value.chats.first { it.id == "2" }.messages.first { it.poll != null }.id, 2)
        assertEquals("You can pick up to 2 answers.", model.said)
    }

    @Test
    fun onesOwnPollIsEndedForGood() {
        val window = openChat("2")
        assertTrue(model.sendPoll("2", "Who drives?", listOf("Tom", "Maya")))
        val id = chat("2").messages.last().id
        window.advance(3_000)
        window.renderPng()
        model.vote("2", id, 1)
        window.renderPng()
        window.menuOn(id)
        window.click("end-poll")
        window.renderPng()
        assertFalse(message("2", id).poll!!.ended, "it asks first")
        window.click("confirm-yes")
        window.renderPng()
        assertTrue(message("2", id).poll!!.ended)
        assertTrue(window.shows("Ended, 1 vote"))
        assertTrue(window.shows("You ended the poll “Who drives?”"))
        model.vote("2", id, 0)
        assertEquals(listOf(0, 1), message("2", id).poll!!.options.map { it.votes })
        // Nobody else's can be ended.
        window.menuOn(chat("2").messages.first { it.poll != null }.id)
        assertTrue(window.has("forward"))
        assertFalse(window.has("end-poll"))
    }

    @Test
    fun secretVotesShowWhenThePollHasEnded() {
        val secret = Poll("Which film?", listOf(PollOption("The long one", 3), PollOption("The short one", 1, mine = true)), secret = true)
        val state = asking(secret)
        val model = ChatModel(object : ChatBackend by FakeChatBackend() { override val state = state })
        val window = open { ChatView(model) }
        model.select("2")
        window.renderPng()
        assertTrue(window.shows("Votes show when it ends"))
        fun read() = window.window.semantics().dump()
        assertTrue("The long one" in read() && "3 votes" !in read(), read())
        state.value = asking(secret.copy(ended = true)).value
        window.advance(100)
        window.renderPng()
        assertTrue(window.shows("Ended, 4 votes"))
        assertTrue("The long one, 3 votes" in read(), read())
    }

    @Test
    fun aPollSaysHowManyVotesCanNotBeRead() {
        val poll = Poll("Which film?", listOf(PollOption("The long one", 3), PollOption("The short one", 1)))
        val state = asking(poll)
        val model = ChatModel(object : ChatBackend by FakeChatBackend() { override val state = state })
        val window = open { ChatView(model) }
        model.select("2")
        window.renderPng()
        assertTrue(window.shows("4 votes"))
        assertFalse(window.shows("on this device"))
        state.value = asking(poll.copy(unread = 1)).value
        window.advance(100)
        window.renderPng()
        assertTrue(window.shows("1 more vote can't be read on this device"))
        state.value = asking(poll.copy(unread = 2, ended = true)).value
        window.advance(100)
        window.renderPng()
        assertTrue(window.shows("Ended, 4 votes"))
        assertTrue(window.shows("2 more votes can't be read on this device"))
    }

    @Test
    fun theSearchInAChatWalksThroughItsHits() {
        val window = openChat("1")
        window.click("search-chat")
        window.renderPng()
        window.window.textInput("lake")
        window.renderPng()
        assertTrue(window.shows("1 of 2"))
        window.click("older")
        window.renderPng()
        assertTrue(window.shows("2 of 2"))
        window.window.keyDown(Keys.Escape)
        window.renderPng()
        assertFalse(window.shows("2 of 2"))
        assertEquals("1", model.selectedId, "Escape closed the search, not the chat")
    }

    // -----------------------------------------------------------------------------------------
    // What the server says
    // -----------------------------------------------------------------------------------------

    @Test
    fun aMessageThatDidNotGetThroughIsSentAgain() {
        val server = FakeChatBackend().apply { offline = true }
        val model = ChatModel(server)
        val window = open { ChatView(model) }
        model.select("1")
        model.setDraft("1", "On my way")
        window.renderPng()
        window.click("send")
        fun sent() = model.chats.first { it.id == "1" }.messages.single { it.text == "On my way" }
        assertEquals(MessageState.Sending, sent().state)
        window.advance(5_000)
        window.renderPng()
        assertEquals(MessageState.Failed, sent().state)
        assertTrue(window.shows("Not sent."))
        assertEquals("On my way", model.chats.first().messages.last().text, "nobody answers what they don't have")
        window.drag(sent().id, 90f, 0f)
        assertNull(model.replyingTo, "nor does the user answer it")

        // Still without a way out, then with one.
        window.clickText("Try again")
        window.advance(1_000)
        assertEquals(MessageState.Failed, sent().state)
        server.offline = false
        window.renderPng()
        window.clickText("Try again")
        window.renderPng()
        assertFalse(window.shows("Not sent."))
        window.advance(500)
        assertEquals(MessageState.Sent, sent().state)
        window.advance(600)
        assertEquals(MessageState.Read, sent().state)
        window.advance(3_000)
        assertFalse(model.chats.first().messages.last().mine, "the answer")
    }

    @Test
    fun theMenuOnAnUnsentMessageDropsItOrTriesAgain() {
        val server = FakeChatBackend().apply { offline = true }
        val model = ChatModel(server)
        val window = open { ChatView(model) }
        model.select("1")
        model.setDraft("1", "Never mind")
        window.renderPng()
        window.click("send")
        window.advance(1_000)
        window.renderPng()
        window.menuOn(model.chats.first().messages.last().id)
        assertTrue(window.find { it.key == "again" }.isNotEmpty())
        assertFalse(window.shows("Reply"), "nobody else has it yet")
        assertTrue(window.find { it.key == "all-emoji" }.isEmpty())
        window.click("delete")
        window.renderPng()
        // What was written is lost with it, so it is asked first.
        assertEquals(10, model.chats.first().messages.size)
        window.click("confirm-action")
        window.renderPng()
        assertEquals(9, model.chats.first().messages.size)
        assertFalse(window.shows("You deleted this message"), "it leaves no trace")
    }

    @Test
    fun whatComesIntoAClosedChatCountsAndIsMarkedInIt() {
        val window = open()
        model.select("3")
        model.setDraft("3", "Done")
        window.renderPng()
        window.click("send")
        window.click("back")
        window.advance(4_000)
        window.renderPng()
        assertEquals(1, chat("3").unread)
        assertEquals("chat-3", window.find { (it.key as? String)?.startsWith("chat-") == true && it.isVisible }.minBy { it.bounds.y }.key)
        window.clickText("Jonas Weber")
        window.renderPng()
        assertTrue(window.shows("1 new message"))
        assertEquals(0, chat("3").unread)
    }

    @Test
    fun whatComesIntoTheOpenChatIsRead() {
        val window = openChat("1")
        model.setDraft("1", "Hello")
        window.renderPng()
        window.click("send")
        window.advance(4_000)
        assertFalse(chat("1").messages.last().mine)
        assertEquals(0, chat("1").unread)
    }

    @Test
    fun othersLearnThatTheUserWritesOnlyIfTheUserWantsIt() {
        val server = FakeChatBackend()
        val model = ChatModel(server)
        open { ChatView(model) }
        model.select("1")
        model.setDraft("1", "Hel")
        assertNull(server.userTypesIn, "off until it is turned on")
        model.showsTyping = true
        model.setDraft("1", "Hell")
        assertEquals("1", server.userTypesIn)
        model.setDraft("1", "")
        assertNull(server.userTypesIn)
        model.setDraft("1", "Hello")
        model.send("1")
        assertNull(server.userTypesIn)
        model.setDraft("1", "Bye")
        model.closeChat()
        assertNull(server.userTypesIn)
    }

    @Test
    fun whoStopsInTheMiddleOfASentenceIsNotWriting() {
        val server = FakeChatBackend()
        val model = ChatModel(server)
        val window = open { ChatView(model) }
        model.showsTyping = true
        model.select("1")
        model.setDraft("1", "Hel")
        window.advance(4_000)
        model.setDraft("1", "Hell")
        window.advance(4_000)
        assertEquals("1", server.userTypesIn, "the last key is not long ago")
        window.advance(3_000)
        assertNull(server.userTypesIn)
    }

    @Test
    fun whatTheServerRefusesIsSaid() {
        val refusing = object : ChatBackend by FakeChatBackend() {
            override suspend fun leave(chatId: String) = throw ChatProblem("The server can't be reached")
        }
        val model = ChatModel(refusing)
        val window = open { ChatView(model) }
        model.remove("2")
        window.renderPng()
        assertTrue(window.shows("The server can't be reached"))
        assertEquals(8, model.chats.size, "the chat stays")
    }

    @Test
    fun olderDaysAreNamedByTheirWeekdayOrDate() {
        val dates = model.dates
        fun ago(days: Int) = dates.now() - days * SampleDates.DAY
        assertEquals(listOf("Today", "Yesterday", "Monday", "Thursday", "Wednesday, 16 December"), listOf(0, 1, 2, 6, 7).map { dates.dayLabel(ago(it)) })
        assertEquals(listOf("9:41", "Yesterday", "Mon", "Thu", "16 Dec"), listOf(0, 1, 2, 6, 7).map { dates.listTime(ago(it)) })
    }

    // -----------------------------------------------------------------------------------------
    // The list, the people and the pages
    // -----------------------------------------------------------------------------------------

    @Test
    fun whatIsNewIsMarkedWhereItBegins() {
        val window = openChat("2")
        assertTrue(window.shows("3 new messages"))
        assertEquals("Found it", message("2", model.newSince!!.first).text)
        window.click("back")
        model.select("2")
        window.renderPng()
        assertFalse(window.shows("new messages"), "read once, nothing is new")
    }

    /** A server with one long chat, of which only the end is here at first. */
    private class Server(chat: (Chat) -> Chat = { it }, private val known: FakeChatBackend = FakeChatBackend()) : ChatBackend by known {
        private val all = (1..200).map { Message("m$it", "Message $it", mine = it % 7 == 0, at = known.dates.now() - (200 - it) * 60_000L) }
        override val state = MutableStateFlow(
            known.state.value.let { it.copy(chats = listOf(chat(it.chats.first().copy(messages = all.takeLast(60), older = true, unread = 0)))) },
        )
        var asked = 0
        var reachable = true

        override suspend fun loadOlder(chatId: String) {
            asked++
            if (!reachable) throw ChatProblem("The server can't be reached")
            state.update { now ->
                val here = now.chats.single()
                val messages = all.takeLast(here.messages.size + 60)
                now.copy(chats = listOf(here.copy(messages = messages, older = messages.size < all.size)))
            }
        }
    }

    @Test
    fun olderMessagesComeBeforeAnybodyWaitsForThem() {
        val server = Server()
        val model = ChatModel(server)
        val window = open { ChatView(model) }
        model.select("1")
        window.renderPng()
        assertTrue(window.shows("Message 200"))
        assertEquals(0, server.asked, "nobody looks for them")
        fun top() = window.find { (it.key as? String)?.matches(Regex("m\\d+")) == true && it.isVisible }.minBy { it.bounds.y }
        // Up in small steps: what is read stays in its place while others come in above it.
        var before = top()
        repeat(400) {
            window.window.scroll(195f, 400f, 0f, -60f)
            window.renderPng()
            window.find { it.key == before.key }.firstOrNull()?.let { assertTrue(it.bounds.y - before.bounds.y in -1f..61f, "${it.key} jumped from ${before.bounds.y} to ${it.bounds.y}") }
            before = top()
        }
        assertEquals("m1", before.key)
        assertEquals(3, server.asked)
        assertTrue(window.shows("Only you and ${model.chats.single().firstName} can read this chat"))
    }

    @Test
    fun olderMessagesAreAskedForAgainWithoutBeingTapped() {
        val server = Server()
        server.reachable = false
        val model = ChatModel(server)
        val window = open { ChatView(model) }
        model.select("1")
        model.loadOlder("1")
        window.advance(100)
        assertEquals(1, server.asked)
        model.loadOlder("1")
        window.advance(100)
        assertEquals(1, server.asked, "one at a time")
        server.reachable = true
        window.advance(2_500)
        assertEquals(120, model.chats.single().messages.size)
        // Nobody looks at a chat that was closed.
        server.reachable = false
        model.loadOlder("1")
        window.advance(100)
        model.closeChat()
        val asked = server.asked
        window.advance(60_000)
        assertEquals(asked, server.asked)
    }

    @Test
    fun theFirstOfManyNewMessagesIsMarkedOnceItIsHere() {
        val model = ChatModel(Server({ it.copy(unread = 100) }))
        open { ChatView(model) }
        model.select("1")
        host!!.renderPng()
        assertNull(model.newSince, "it is not here yet")
        model.loadOlder("1")
        host!!.advance(100)
        assertEquals("m101" to 100, model.newSince)
    }

    @Test
    fun aChatThatIsNotPrivateSaysSo() {
        val server = Server({ it.copy(private = false) })
        val model = ChatModel(server)
        val window = open { ChatView(model) }
        model.select("1")
        window.renderPng()
        assertTrue(window.shows("Not private"))
        assertFalse(window.shows("Private"))
        assertTrue(window.has("composer-1"))
        server.state.update { now -> now.copy(chats = now.chats.map { it.copy(private = true, closed = "This chat can't be read here yet.") }) }
        window.advance(100)
        window.renderPng()
        assertTrue(window.shows("This chat can't be read here yet."))
        assertFalse(window.has("composer-1"), "nothing can be written")
        window.drag("m200", 90f, 0f)
        assertNull(model.replyingTo, "so nothing can be answered")
    }

    @Test
    fun aServerWithoutVoiceMessagesOffersNone() {
        val server = Server()
        server.state.update { it.copy(sendsMore = false) }
        val model = ChatModel(server)
        val window = open { ChatView(model) }
        model.select("1")
        window.renderPng()
        assertFalse(window.has("record"))
        window.tap("attach")
        assertTrue(window.shows("Files, as they are") && window.shows("Ask a question"))
        assertFalse(window.has("picture-Lake"))
        server.state.update { it.copy(sendsMore = true) }
        window.advance(100)
        window.renderPng()
        assertTrue(window.has("picture-Lake"))
    }

    @Test
    fun theListSaysWhetherItsChatsAreStillToCome() {
        val server = Server()
        server.state.update { it.copy(chats = emptyList(), invites = emptyList(), chatsKnown = false) }
        val model = ChatModel(server)
        val window = open { ChatView(model) }
        assertTrue(window.shows("Getting your chats…"))
        server.state.update { it.copy(offline = true) }
        window.advance(100)
        window.renderPng()
        assertTrue(window.shows("Your chats come once your server can be reached."))
        assertFalse(window.shows("What you write is sent"), "said once")
        server.state.update { it.copy(chats = listOf(FakeChatBackend().state.value.chats.first().copy(messages = emptyList(), older = true))) }
        window.advance(100)
        assertTrue(window.shows("Getting messages…"))
        assertFalse(window.shows("Nothing written yet"), "nobody knows that yet")
        server.state.update { it.copy(chats = FakeChatBackend().state.value.chats, chatsKnown = true) }
        window.advance(100)
        window.renderPng()
        assertTrue(window.shows("What you write is sent"))
        server.state.update { it.copy(offline = false) }
        window.advance(100)
        window.renderPng()
        assertFalse(window.shows("What you write is sent"))
    }

    @Test
    fun aGroupsInviteNamesTheGroupAndWhoAsks() {
        val server = Server()
        val nora = server.state.value.invites.single().from
        server.state.update { it.copy(invites = listOf(Invite("hikers", nora, "Hikers"))) }
        val window = open { ChatView(ChatModel(server)) }
        assertTrue(window.shows("Hikers"))
        assertTrue(window.shows("Nora asks you to join"))
    }

    @Test
    fun peopleOnTheServerAreFoundWhileTyping() {
        val asked = ArrayList<String>()
        val server = object : ChatBackend by FakeChatBackend() {
            override suspend fun findPeople(query: String): List<Person> {
                asked += query
                return listOf(Person("Zoe Park", 10f, "@zoe:chat.example"), state.value.me, state.value.people.first())
            }
        }
        val model = ChatModel(server)
        val window = open { ChatView(model) }
        model.lookFor("z")
        window.advance(500)
        assertEquals(emptyList<String>(), asked, "one letter fits everybody")
        model.lookFor("zo")
        window.advance(100)
        model.lookFor("zoe ")
        window.advance(500)
        assertEquals(listOf("zoe"), asked)
        assertEquals(listOf("Zoe Park"), model.found.map { it.name }, "neither the user nor who is known already")
    }

    @Test
    fun theSearchStaysWhileTheChatsScroll() {
        val window = open(390, 480)
        val field = window.boundsOf("search-chats")
        val chips = window.boundsOf("filter-All")
        assertTrue(chips.y >= field.bottom, "the filters begin below it")
        window.window.scroll(195f, 400f, 0f, 200f)
        window.renderPng()
        assertEquals(field, window.boundsOf("search-chats"))
        assertTrue(window.find { it.key == "filter-All" && it.isVisible }.all { it.bounds.y < chips.y }, "the filters go with the list")
        window.click("search-chats")
        window.window.textInput("maya")
        window.renderPng()
        assertEquals(listOf("1"), model.visibleChats.map { it.id })
    }

    /** Grey signs beside a black way back read as switched off; grey is only what stands beside the words one writes. */
    @Test
    fun theSignsInTheBarsAreInTheTextsColour() {
        val window = open()
        // The darkest a sign gets, of its red, on the light page.
        fun darkest(key: String): Int {
            val at = window.boundsOf(key)
            val picture = javax.imageio.ImageIO.read(window.renderPng().inputStream())
            val scale = picture.width / 390f
            return (at.left.toInt()..at.right.toInt()).minOf { x ->
                (at.top.toInt()..at.bottom.toInt()).minOf { y -> picture.getRGB((x * scale).toInt(), (y * scale).toInt()) shr 16 and 0xFF }
            }
        }
        for (key in listOf("new-chat", "list-menu", "feedback")) assertTrue(darkest(key) < 0x40, "$key: ${darkest(key)}")
        model.select("1")
        window.renderPng()
        for (key in listOf("search-chat", "conversation-menu", "back")) assertTrue(darkest(key) < 0x40, "$key: ${darkest(key)}")
        assertTrue(darkest("emoji") > 0x50, "beside the message: ${darkest("emoji")}")
    }

    @Test
    fun theFiltersShowUnreadChatsAndGroups() {
        val window = open()
        window.click("filter-Unread")
        assertEquals(listOf("2", "4", "6"), model.visibleChats.map { it.id })
        window.click("filter-Groups")
        assertEquals(listOf("2", "6"), model.visibleChats.map { it.id })
        window.renderPng()
        assertFalse(window.shows("Nora Haddad"), "an invite is no group")
        model.filter = ChatFilter.All
        window.renderPng()
        assertTrue(window.shows("Nora Haddad"))
    }

    @Test
    fun anInviteIsAcceptedOrDeclined() {
        val window = open()
        window.click("accept")
        window.renderPng()
        assertEquals("Nora Haddad", model.chats.first().name)
        assertFalse(window.shows("wants to write to you"))
        // Declining cannot be taken back, so it is asked first, and Enter alone declines nothing.
        host?.dispose()
        val other = ChatModel()
        val second = open { ChatView(other) }
        second.click("decline")
        second.renderPng()
        assertTrue(second.shows("Decline Nora Haddad?"))
        second.window.keyDown(Keys.Enter)
        second.renderPng()
        assertEquals(1, other.invites.size)
        second.click("decline")
        second.renderPng()
        second.click("confirm-action")
        second.renderPng()
        assertEquals(0, other.invites.size)
        assertEquals(8, other.chats.size)
    }

    @Test
    fun theTabsAndTheWayBack() {
        val window = open()
        window.clickText("You")
        window.renderPng()
        window.click("recovery")
        window.renderPng()
        assertTrue(window.shows("EsTb"))
        assertTrue(window.window.back())
        assertEquals(ChatTab.You to null, model.tab to model.page)
        window.renderPng()
        assertTrue(window.window.back())
        assertEquals(ChatTab.Chats, model.tab)
        window.renderPng()
        assertFalse(window.window.handlesBack)
    }

    @Test
    fun aPersonsRowOpensTheChatThereIsAlready() {
        val window = open()
        window.clickText("People")
        window.renderPng()
        window.clickText("Jonas Weber")
        assertEquals("3", model.selectedId)
        model.write(model.peopleHere("tom").single())
        assertEquals("Tom Keller" to 9, model.selected!!.name to model.chats.size)
        window.renderPng()
        assertTrue(window.shows("Only you and Tom can read this chat"))
    }

    @Test
    fun aGroupIsMadeOfWhoWasPicked() {
        val window = open()
        model.show(ChatTab.People)
        window.renderPng()
        window.click("new-group")
        window.renderPng()
        window.click("pick-@maya")
        window.click("pick-@jonas")
        window.click("group-make")
        window.renderPng()
        val group = model.selected!!
        assertTrue(group.group)
        assertEquals("Maya, Jonas", group.name, "without a name it is called after its people")
        assertTrue(window.shows("Only the 3 people here can read this chat"))
    }

    @Test
    fun aGroupIsMadeWithAPicture() {
        val window = open()
        model.show(ChatTab.People)
        window.renderPng()
        window.click("new-group")
        window.renderPng()
        window.pick(listOf(PickedFile("notes.txt", null) { byteArrayOf(1) }))
        window.click("group-picture")
        assertEquals("notes.txt can't be shown here. Choose another picture.", model.said)
        assertNull(model.groupPicture)

        window.pick(listOf(PickedFile("peak.png", null) { picture() }))
        window.click("group-picture")
        window.until("the picture") { model.groupPicture != null }
        window.renderPng()
        assertTrue(window.shows("Everybody in the group sees the picture, and so does your server."))
        window.click("group-no-picture")
        window.renderPng()
        assertFalse(window.shows("Everybody in the group sees the picture, and so does your server."))
        window.click("group-picture")
        window.until("the picture again") { model.groupPicture != null }
        window.renderPng()
        window.click("pick-@maya")
        window.click("group-make")
        window.until("the group") { model.selected?.picture != null }
        assertEquals("Maya", model.selected!!.name)
        assertEquals(listOf("You made this group"), model.selected!!.notes.map { it.text })

        // The next one starts without it.
        model.closeChat()
        window.renderPng()
        model.show(ChatTab.People)
        window.renderPng()
        window.click("new-group")
        window.renderPng()
        assertNull(model.groupPicture)
    }

    /** A phone, tall enough to show all of it, with the page about the group [id] open. */
    private fun openGroup(id: String): HeadlessWindow {
        val window = open(height = 1_400)
        model.select(id)
        model.open(ChatPage.Info)
        window.renderPng()
        return window
    }

    @Test
    fun aGroupGetsAnotherNameAndPicture() {
        val window = openGroup("2")
        window.click("change-group")
        window.renderPng()
        assertTrue(window.shows("Everybody in the group sees both"), "it is said who sees the picture")
        window.write("profile-name", "Weekend Crew!")
        window.pick(listOf(PickedFile("peak.png", null) { picture() }))
        window.click("pick-picture")
        window.until("the picture") { chat("2").picture != null }
        assertEquals("Weekend Crew", chat("2").name, "only the picture so far")
        window.click("profile-save")
        window.renderPng()
        assertEquals("Weekend Crew!", chat("2").name)
        assertFalse(window.has("profile-form"))
        window.click("change-group")
        window.renderPng()
        window.click("drop-picture")
        window.renderPng()
        assertNull(chat("2").picture)
        window.click("profile-cancel")
        model.closePage()
        window.renderPng()
        assertTrue(window.shows("You called the group “Weekend Crew!”"))
    }

    @Test
    fun peopleComeIntoAGroupAndGoAgain() {
        val window = openGroup("2")
        window.click("add-people")
        window.renderPng()
        assertFalse(window.has("pick-@maya"), "she is there")
        window.click("add-yes")
        assertEquals(3, chat("2").people.size, "nobody was picked")
        window.click("pick-@jonas")
        window.click("add-yes")
        window.renderPng()
        assertEquals("Jonas Weber", chat("2").people.last().name)
        assertFalse(window.has("add-form"))
        assertEquals("You added Jonas", chat("2").notes.last().text)
        assertEquals(chat("2").last!!.id, chat("2").notes.last().after)

        window.manage("@jonas", "Make admin")
        assertTrue("@jonas" in chat("2").rights!!.admins)
        window.manage("@jonas", "No longer an admin")
        assertFalse("@jonas" in chat("2").rights!!.admins)
        window.manage("@jonas", "Remove from the group")
        window.click("confirm-no")
        window.renderPng()
        assertEquals(4, chat("2").people.size)
        window.manage("@jonas", "Remove from the group")
        window.click("confirm-yes")
        window.renderPng()
        assertEquals(3, chat("2").people.size)
        assertEquals("You removed Jonas", chat("2").notes.last().text)
    }

    @Test
    fun aModeratorIsMadeAndSomebodyIsRemovedForGood() {
        val window = openGroup("2")
        assertFalse(window.shows("Moderator"))
        window.manage("@tom", "Make moderator")
        assertEquals(setOf("@tom"), chat("2").rights!!.moderators)
        assertTrue(window.shows("Moderator"))
        assertEquals("You made Tom a moderator", chat("2").notes.last().text)
        window.manage("@tom", "No longer a moderator")
        assertEquals(emptySet(), chat("2").rights!!.moderators)
        // An admin is no moderator besides.
        window.manage("@tom", "Make moderator")
        window.manage("@tom", "Make admin")
        assertEquals(emptySet(), chat("2").rights!!.moderators)
        assertTrue("@tom" in chat("2").rights!!.admins)

        window.manage("@tom", "Remove for good")
        assertTrue(window.shows("Remove Tom Keller for good?"))
        window.click("confirm-no")
        window.renderPng()
        assertEquals(3, chat("2").people.size)
        assertFalse(window.shows("Removed for good"))
        window.manage("@tom", "Remove for good")
        window.click("confirm-yes")
        window.renderPng()
        assertEquals(2, chat("2").people.size)
        assertEquals(listOf("Tom Keller"), chat("2").keptOut.map { it.name })
        assertFalse("@tom" in chat("2").rights!!.admins)
        assertEquals("You removed Tom for good", chat("2").notes.last().text)
        assertTrue(window.shows("Removed for good"))
        assertTrue(window.has("let-in"))
        window.click("add-people")
        window.renderPng()
        assertFalse(window.has("pick-@tom"), "nobody can ask him in")
        window.click("add-cancel")
        window.renderPng()

        window.click("let-in")
        window.renderPng()
        assertEquals(emptyList(), chat("2").keptOut)
        assertEquals("You allowed Tom back", chat("2").notes.last().text)
        assertFalse(window.shows("Removed for good"))
        window.click("add-people")
        window.renderPng()
        assertTrue(window.has("pick-@tom"))
    }

    @Test
    fun aGroupIsOpenedToWhoeverHasItsLink() {
        val window = openGroup("2")
        assertNull(chat("2").link)
        assertTrue(window.shows("Only who is asked can join"))
        assertFalse(window.has("copy-link"))
        window.click("open")
        window.renderPng()
        val link = assertNotNull(chat("2").link)
        assertTrue(window.shows("Anybody with the link can join"))
        assertEquals("You turned on joining by link", chat("2").notes.last().text)
        window.click("copy-link")
        window.renderPng()
        assertEquals(link, window.window.clipboardText)
        assertEquals("Link copied. Anybody who has it can join.", model.said)
        window.click("open")
        window.renderPng()
        assertNull(chat("2").link)
        assertFalse(window.has("copy-link"))

        // Whoever may not decide it sees the link, and no switch.
        assertFalse(openGroup("6").has("open"))
    }

    @Test
    fun aPastedLinkLeadsIntoItsGroup() {
        val window = open()
        model.show(ChatTab.People)
        window.renderPng()
        assertFalse(window.has("join-group"))
        val before = model.chats.size
        window.clickText("Name, @address or a group's link")
        window.window.textInput("  ${GROUP_LINK}readers ")
        window.advance(1_000)
        window.renderPng()
        assertTrue(window.shows("Join this group"))
        assertFalse(window.shows("Nobody by that name."))
        window.click("join-group")
        window.advance(1_000)
        window.renderPng()
        assertEquals(before + 1, model.chats.size)
        assertEquals("Book Club", model.shown?.name)
        assertEquals("${GROUP_LINK}readers", model.shown?.link)
        // The same link again is the same group.
        model.joinGroup("${GROUP_LINK}readers")
        assertEquals(before + 1, model.chats.size)
        model.joinGroup("https://example.org/")
        assertEquals("There is no group behind this link.", model.said)
    }

    @Test
    fun somebodyInTheGroupLetsInWhoeverAsks() {
        val window = openGroup("2")
        assertFalse(window.has("ask-first"), "there is no link yet")
        window.click("open")
        window.renderPng()
        window.click("ask-first")
        window.renderPng()
        assertTrue(chat("2").asksFirst)
        assertTrue(window.shows("Anybody with the link can ask to join"))
        assertEquals("You turned on asking to join by link", chat("2").notes.last().text)
        window.click("copy-link")
        assertEquals("Link copied. Anybody who has it can ask to join.", model.said)

        window.advance(3_000)
        window.renderPng()
        assertEquals(listOf("Nora Haddad"), chat("2").knocking.map { it.name })
        assertTrue(window.shows("Wants to join"))
        // In the chat it stands over the messages, and leads here.
        model.closePage()
        window.renderPng()
        assertTrue(window.shows("Nora Haddad wants to join"))
        window.click("answer-knocking")
        window.renderPng()
        assertEquals(ChatPage.Info, model.page)
        window.click("let-in")
        window.renderPng()
        assertEquals(emptyList(), chat("2").knocking)
        assertTrue(chat("2").people.any { it.name == "Nora Haddad" })
        assertEquals("You let Nora in", chat("2").notes.last().text)
        assertFalse(window.shows("Wants to join"))

        // Without asking first the link is an open door again.
        window.click("ask-first")
        window.renderPng()
        assertFalse(chat("2").asksFirst)
        assertNotNull(chat("2").link)
    }

    @Test
    fun whoeverIsNotLetInIsNotInTheGroup() {
        val window = openGroup("2")
        val before = chat("2").people
        model.setOpen("2", open = true, asksFirst = true)
        window.advance(3_000)
        window.renderPng()
        window.click("refuse")
        window.renderPng()
        assertEquals(emptyList(), chat("2").knocking)
        assertEquals(before, chat("2").people)
        assertEquals("You did not let Nora in", chat("2").notes.last().text)
    }

    @Test
    fun aLinkMayLeadToAQuestion() {
        val window = open()
        model.joinGroup("${ASK_LINK}choir")
        window.advance(500)
        window.renderPng()
        assertNull(model.selectedId)
        assertEquals("You asked to join. You are in once somebody there says yes.", model.said)
        assertEquals(listOf("Choir"), model.requests.map { it.group })
        assertTrue(window.shows("You asked to join"))
        // The same link again is the same question.
        model.joinGroup("${ASK_LINK}choir")
        window.advance(500)
        assertEquals(1, model.requests.size)
        window.click("take-back")
        window.renderPng()
        assertEquals(emptyList(), model.requests)
        window.advance(10_000)
        assertTrue(model.chats.none { it.name == "Choir" }, "nobody lets in who does not ask any more")

        model.joinGroup("${ASK_LINK}choir")
        window.advance(10_000)
        window.renderPng()
        assertEquals(emptyList(), model.requests)
        assertEquals("Choir", model.chats.first().name)
    }

    /** Puts [text] into the field [id], in place of what is there. */
    private fun HeadlessWindow.write(id: String, text: String) {
        click(id)
        window.keyDown("a", Modifiers(control = true))
        window.textInput(text)
        renderPng()
    }

    private fun HeadlessWindow.manage(address: String, what: String) {
        click("manage-$address")
        renderPng()
        clickText(what)
        renderPng()
    }

    @Test
    fun anAdminForGoodIsMadeOnlyAfterAQuestion() {
        val inside = FakeChatBackend()
        val state = MutableStateFlow(inside.state.value)
        state.value = state.value.copy(chats = state.value.chats.map { if (it.id == "2") it.copy(rights = it.rights!!.copy(above = false)) else it })
        val made = ArrayList<String>()
        val model = ChatModel(object : ChatBackend by inside {
            override val state = state

            override suspend fun setAdmin(chatId: String, person: Person, admin: Boolean) {
                made += person.address
            }
        })
        val window = open(height = 1_400) { ChatView(model) }
        model.select("2")
        model.open(ChatPage.Info)
        window.renderPng()
        window.manage("@tom", "Make admin")
        assertTrue(window.shows("Make Tom Keller an admin?"))
        window.click("confirm-no")
        window.renderPng()
        assertEquals(emptyList<String>(), made)
        window.manage("@tom", "Make admin")
        window.click("confirm-yes")
        window.renderPng()
        assertEquals(listOf("@tom"), made)
    }

    @Test
    fun whoeverMayNotChangeAGroupIsNotOfferedIt() {
        val window = openGroup("6")
        val group = chat("6")
        assertTrue(group.group && group.rights?.change == false)
        assertFalse(window.has("change-group"))
        assertTrue(group.people.none { window.has("manage-${it.address}") })
        assertTrue(window.shows("Admin"), "whom to ask")
    }

    @Test
    fun whoeverWasAskedIsShownUntilTheyCome() {
        val inside = FakeChatBackend()
        val state = MutableStateFlow(inside.state.value)
        val asked = Person("Eli Stone", 20f, "@eli")
        val chats = state.value.chats.map { if (it.id == "2") it.copy(asked = listOf(asked), rights = it.rights!!.copy(below = setOf("@eli"))) else it }
        state.value = state.value.copy(chats = chats)
        var tookBack: Person? = null
        val server = object : ChatBackend by inside {
            override val state = state

            override suspend fun removePerson(chatId: String, person: Person) {
                tookBack = person
            }
        }
        val model = ChatModel(server)
        val window = open { ChatView(model) }
        model.select("2")
        model.open(ChatPage.Info)
        window.renderPng()
        window.window.scroll(195f, 600f, 0f, 2_000f)
        window.renderPng()
        assertTrue(window.shows("Asked, and not here yet"))
        window.click("take-back")
        window.renderPng()
        assertEquals(asked, tookBack)
        window.window.scroll(195f, 600f, 0f, -2_000f)
        window.renderPng()
        window.click("add-people")
        window.renderPng()
        assertTrue(window.has("pick-@jonas"))
        assertFalse(window.has("pick-@eli"), "nobody is asked twice")
    }

    @Test
    fun ownNameAndPictureChange() {
        val window = open()
        model.show(ChatTab.You)
        window.renderPng()
        window.click("rename")
        window.renderPng()
        window.pick(listOf(PickedFile("notes.txt", null) { "no picture".encodeToByteArray() }))
        window.click("pick-picture")
        window.until("why not") { model.said != null }
        assertEquals("notes.txt can't be shown here.", model.said)
        window.pick(listOf(PickedFile("me.png", null) { picture() }))
        window.click("pick-picture")
        window.until("the picture") { model.me.picture != null }
        window.write("profile-name", "Kim")
        window.click("profile-save")
        window.renderPng()
        assertEquals("Kim", model.me.name)
        val row = window.find { it.key == "rename" }.first().center
        window.until("it on the screen") { Bitmap.makeFromImage(org.jetbrains.skia.Image.makeFromEncoded(window.renderPng())).getColor(52, row.y.toInt()) == 0xFF2060C0.toInt() }
    }

    @Test
    fun whatHappenedInAGroupStandsWhereItHappened() {
        val inside = FakeChatBackend()
        val state = MutableStateFlow(inside.state.value)
        val group = state.value.chats.first { it.id == "2" }
        val first = group.messages.first()
        val notes = listOf(Note("n1", "Maya made this group", first.at - 1, null), Note("n2", "Priya joined", first.at + 1, first.id))
        state.value = state.value.copy(chats = state.value.chats.map { if (it.id == "2") it.copy(notes = notes) else it })
        val model = ChatModel(object : ChatBackend by inside { override val state = state })
        val window = open(height = 3_000) { ChatView(model) }
        model.select("2")
        window.renderPng()
        fun top(id: String) = window.find { it.key == id && it.isVisible }.first().bounds.y
        val made = window.find { it.text == "Maya made this group" }.first().bounds.y
        val came = window.find { it.text == "Priya joined" }.first().bounds.y
        assertTrue(made < top(first.id) && top(first.id) < came && came < top(group.messages[1].id))
        val text = ChatExport(model.me, inside.dates).text(model.chats.first { it.id == "2" })
        assertTrue("Maya made this group\n" in text && text.indexOf("Priya joined") > text.indexOf(first.text), text)
    }

    @Test
    fun comparingEmojiChecksAPerson() {
        val window = openChat("3")
        window.click("about-chat")
        window.renderPng()
        window.click("private")
        window.renderPng()
        window.click("compare-yes")
        window.renderPng()
        assertTrue(window.shows("Checked in person"))
    }

    @Test
    fun emojiThatDifferCheckNobodyAndWarn() {
        val window = openChat("3")
        model.compare(model.selected!!.people.single())
        window.renderPng()
        assertTrue(window.shows("Rocket"))
        window.click("compare-no")
        window.renderPng()
        assertTrue(window.shows("somebody may be in between"))
        window.click("compare-later")
        window.renderPng()
        assertNull(model.comparing)
        assertFalse(model.selected!!.people.single().address in model.checked)
    }

    @Test
    fun whoeverAsksToCompareIsShownWhereverTheUserIs() {
        val server = FakeChatBackend()
        val asked = ChatModel(server)
        val window = open { ChatView(asked) }
        val jonas = server.state.value.people.first { it.firstName == "Jonas" }
        server.askToCompare(jonas)
        window.renderPng()
        assertTrue(window.shows("Jonas wants to make sure"))
        window.click("compare-start")
        window.renderPng()
        window.click("compare-yes")
        window.renderPng()
        assertTrue(window.shows("Jonas is checked"))
        assertTrue(jonas.address in asked.checked)
    }

    @Test
    fun aNewDeviceIsLetInWithTheRecoveryKey() {
        val server = FakeChatBackend(signedIn = false, locked = true)
        val fresh = ChatModel(server)
        val window = open { ChatView(fresh) }
        window.click("sign-in")
        window.renderPng()
        assertFalse(fresh.keepingKey, "there is a key already, and it is not here")
        window.click("unlock-key")
        window.window.textInput("EsTb 7cQd")
        window.renderPng()
        window.click("unlock-go")
        window.renderPng()
        assertTrue(window.shows("This is not your recovery key"))
        // Written down in one piece it is the same key.
        window.click("unlock-key")
        window.window.textInput(server.state.value.recoveryKey.drop(2).joinToString(""))
        window.renderPng()
        window.click("unlock-go")
        window.renderPng()
        assertNull(fresh.locked)
        assertTrue(window.shows("Chats"))
    }

    @Test
    fun unlockingCanWaitAndAnotherDeviceDoesItToo() {
        val fresh = ChatModel(FakeChatBackend(signedIn = false, locked = true))
        val window = open { ChatView(fresh) }
        window.click("sign-in")
        window.renderPng()
        fresh.unlockLater()
        window.renderPng()
        assertTrue(window.shows("Your messages can't be read"))
        window.click("unlock")
        window.renderPng()
        window.click("unlock-device")
        window.renderPng()
        window.click("compare-yes")
        window.renderPng()
        assertNull(fresh.locked)
        assertFalse(window.shows("Your messages can't be read"))
    }

    @Test
    fun whoeverLostTheKeyAndEveryDeviceMakesANewKey() {
        val fresh = ChatModel(FakeChatBackend(signedIn = false, locked = true))
        val window = open { ChatView(fresh) }
        window.click("sign-in")
        window.renderPng()
        window.click("unlock-lost")
        window.renderPng()
        assertTrue(window.shows("Make a new key?"))
        window.click("new-key-go")
        window.renderPng()
        // The server wants the password before it takes another key.
        window.click("new-key-password")
        window.window.textInput("secret")
        window.renderPng()
        window.click("new-key-go")
        window.renderPng()
        assertTrue(fresh.keepingKey, "the new key has to be kept like the first one")
    }

    /** A server that wants the password "right" before it signs a device out or deletes the account. */
    private class Careful(private val inside: FakeChatBackend = FakeChatBackend()) : ChatBackend by inside {
        private fun prove(password: String?) {
            if (password == null) throw NeedsPassword()
            if (password != "right") throw ChatProblem("The password is wrong.")
        }

        override suspend fun signOutDevice(device: ChatDevice, password: String?) {
            prove(password)
            inside.signOutDevice(device, password)
        }

        override suspend fun deleteAccount(password: String?) {
            prove(password)
            inside.deleteAccount(password)
        }
    }

    private fun HeadlessWindow.tap(id: String) {
        click(id)
        renderPng()
    }

    @Test
    fun aServerThatAsksForThePasswordGetsItBeforeADeviceIsSignedOut() {
        val careful = ChatModel(Careful())
        val window = open { ChatView(careful) }
        careful.show(ChatTab.You)
        careful.open(ChatPage.Devices)
        window.renderPng()
        window.tap("sign-out-computer")
        assertTrue(window.shows("Sign out Computer?"))
        window.click("proof-password")
        window.window.textInput("wrong")
        window.renderPng()
        window.tap("proof-go")
        assertTrue(window.shows("The password is wrong."))
        assertEquals(1, careful.devices.size)
        window.click("proof-password")
        window.window.textInput("right")
        window.renderPng()
        window.tap("proof-go")
        assertEquals(emptyList(), careful.devices)
        assertNull(careful.asksPassword)
        assertTrue(window.shows("Computer is signed out"))
    }

    @Test
    fun whoeverGivesUpProvingKeepsTheDevice() {
        val careful = ChatModel(Careful())
        val window = open { ChatView(careful) }
        careful.show(ChatTab.You)
        careful.open(ChatPage.Devices)
        window.renderPng()
        window.tap("sign-out-computer")
        window.tap("proof-cancel")
        assertNull(careful.asksPassword)
        assertEquals(1, careful.devices.size)
    }

    @Test
    fun aServerThatAsksInTheBrowserCanBeGivenUp() {
        val asks = object : ChatBackend by FakeChatBackend() {
            private val inside = FakeChatBackend().state.value
            override val state = MutableStateFlow(inside)
            override suspend fun signOutDevice(device: ChatDevice, password: String?) {
                state.update { it.copy(asksInBrowser = true) }
                try {
                    awaitCancellation()
                } finally {
                    state.update { it.copy(asksInBrowser = false) }
                }
            }
        }
        val model = ChatModel(asks)
        val window = open { ChatView(model) }
        model.show(ChatTab.You)
        model.open(ChatPage.Devices)
        window.renderPng()
        window.tap("sign-out-computer")
        assertTrue(window.shows("Your server asks for that in your browser."))
        window.tap("proof-cancel")
        window.renderPng()
        assertFalse(model.asksInBrowser)
        assertFalse(model.proving, "the next question is asked again")
    }

    @Test
    fun anAccountIsDeletedOnlyAfterTwoQuestions() {
        val careful = ChatModel(Careful())
        val window = open { ChatView(careful) }
        careful.show(ChatTab.You)
        window.renderPng()
        window.window.scroll(195f, 600f, 0f, 2_000f)
        window.renderPng()
        window.tap("delete-account")
        assertTrue(window.shows("Delete your account?"))
        window.tap("confirm-no")
        assertTrue(careful.signedIn)
        window.tap("delete-account")
        window.tap("confirm-yes")
        assertTrue(careful.signedIn, "the server has not said yes")
        window.click("proof-password")
        window.window.textInput("right")
        window.renderPng()
        window.tap("proof-go")
        assertFalse(careful.signedIn)
        assertTrue(window.shows("Your account on chat.example is deleted."))
    }

    @Test
    fun signingOutSaysWhatWasNotSentYet() {
        val held = FakeChatBackend().state.value
        val waits = Message("w1", "Later", mine = true, at = 0, state = MessageState.Sending)
        val model = ChatModel(object : ChatBackend by FakeChatBackend() {
            override val state = MutableStateFlow(held.copy(chats = held.chats.mapIndexed { i, chat -> if (i == 0) chat.copy(messages = chat.messages + waits) else chat }))
        })
        val window = open { ChatView(model) }
        model.show(ChatTab.You)
        window.renderPng()
        window.window.scroll(195f, 600f, 0f, 2_000f)
        window.renderPng()
        window.tap("sign-out")
        assertTrue(window.shows("A message that was not"))
    }

    @Test
    fun theServersPageSaysWhoRunsItAndWhoElseIsAsked() {
        val window = open()
        model.show(ChatTab.You)
        window.renderPng()
        window.tap("server")
        assertTrue(window.shows("hello@chat.example"))
        assertTrue(window.shows("Your chat server."))
        assertTrue(window.shows("Nobody else."))
        window.click("copy-hello@chat.example")
        assertEquals("hello@chat.example", window.window.clipboardText)
    }

    /** Keeps the files in memory; [room] is how many bytes there are for one. */
    private class Folder(private val room: Int = Int.MAX_VALUE) : SavePlace {
        val files = HashMap<String, ByteArray>()

        override suspend fun save(window: Window, name: String, write: suspend (OutputStream) -> Unit): Boolean {
            val out = object : ByteArrayOutputStream() {
                override fun write(b: ByteArray, off: Int, len: Int) = if (size() + len > room) throw IOException("full") else super.write(b, off, len)
            }
            write(out)
            files[name] = out.toByteArray()
            return true
        }
    }

    private fun HeadlessWindow.export(model: ChatModel) {
        model.show(ChatTab.You)
        renderPng()
        window.scroll(195f, 600f, 0f, 300f)
        renderPng()
        tap("export")
        assertTrue(shows("Whoever has the file can"))
        tap("export-yes")
        // The file is written on another thread.
        val end = System.nanoTime() + 5_000_000_000
        while (model.exported != null || model.said == null) {
            check(System.nanoTime() < end) { "the file is never done" }
            Thread.sleep(5)
            renderPng()
        }
    }

    @Test
    fun allChatsGoIntoOneFile() {
        val folder = Folder()
        val model = ChatModel(place = folder)
        val window = open { ChatView(model) }
        window.export(model)
        assertEquals("Your chats are in the file", model.said)
        val (name, bytes) = folder.files.entries.single()
        assertTrue(Regex("chats-2026-\\d\\d-\\d\\d\\.zip").matches(name), name)
        val entries = HashMap<String, String>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) entries[(zip.nextEntry ?: break).name] = zip.readBytes().decodeToString()
        }
        assertEquals(model.chats.flatMap { listOf("${it.name}.txt", "data/${it.name}.json") }.toSet(), entries.keys)
        for (chat in model.chats) for (message in chat.messages) {
            if (message.text.isNotEmpty() && !message.deleted) assertTrue(message.text.lines().first() in entries.getValue("${chat.name}.txt"), message.text)
        }
    }

    @Test
    fun aFileWithoutRoomIsSaid() {
        val folder = Folder(room = 100)
        val model = ChatModel(place = folder)
        open { ChatView(model) }.export(model)
        assertEquals("The file could not be written. Is there enough room for it?", model.said)
        assertEquals(emptyMap(), folder.files)
    }

    @Test
    fun aChatIsAFileToRead() {
        val dates = SampleDates()
        val me = Person("Anna", 0f, "@anna:example.org")
        val maya = Person("Maya", 90f, "@maya:example.org")
        val day = dates.day(dates.now()) * SampleDates.DAY
        val chat = Chat(
            "1", "Maya", 90f, people = listOf(maya),
            messages = listOf(
                Message("a", "Hi\nthere", mine = false, at = day - SampleDates.DAY + 34_200_000, sender = maya, reactions = listOf(Reaction("👍", 2))),
                Message("b", "Yes", mine = true, at = day + 36_000_000, replyTo = "a", edited = true),
            ),
        )
        val export = ChatExport(me, dates)
        assertEquals(
            """
            |Maya
            |
            |Saturday, 5 December 2026
            |
            | 9:30  Maya: Hi
            |       there  👍 2
            |
            |Sunday, 6 December 2026
            |
            |10:00  You: (to “Hi there”) Yes (changed)
            |
            """.trimMargin(),
            export.text(chat),
        )
        val data = Json.parse(export.json(chat)) as Map<*, *>
        val second = (data["messages"] as List<*>).last() as Map<*, *>
        assertEquals("2026-12-06T10:00:00.000Z", second["at"])
        assertEquals("@anna:example.org", second["from"])
        assertEquals("a", second["answers"])
        assertFalse("deleted" in second)
    }

    @Test
    fun everyChatHasAFileNameOfItsOwn() {
        val taken = HashSet<String>()
        assertEquals("A_B_ C", ChatExport.fileName("A/B: C", taken))
        assertEquals("Maya", ChatExport.fileName("Maya", taken))
        assertEquals("maya 2", ChatExport.fileName("maya", taken))
        assertEquals("Chat", ChatExport.fileName("..", taken))
        assertEquals("Chat 2", ChatExport.fileName(" ", taken))
        assertEquals("_.._secrets", ChatExport.fileName("/../secrets", taken))
    }

    @Test
    fun leavingAGroupAsksFirst() {
        val window = openChat("2")
        model.open(ChatPage.Info)
        window.renderPng()
        window.window.scroll(195f, 600f, 0f, 2_000f)
        window.renderPng()
        window.click("leave")
        window.renderPng()
        window.click("confirm-no")
        window.renderPng()
        assertEquals("2", model.selectedId)
        window.click("leave")
        window.renderPng()
        window.click("confirm-yes")
        window.renderPng()
        assertTrue(model.chats.none { it.id == "2" })
        assertTrue(window.shows("You left Weekend Crew"))
    }

    @Test
    fun theFirstStartEndsWithTheKeyKept() {
        val fresh = ChatModel(FakeChatBackend(signedIn = false))
        val window = open { ChatView(fresh) }
        assertTrue(window.shows("Write to the people"))
        window.click("sign-in")
        window.renderPng()
        window.click("key-done")
        assertTrue(fresh.keepingKey, "not before the user says the key is kept")
        window.click("kept")
        window.click("key-done")
        window.renderPng()
        assertFalse(fresh.keepingKey)
        assertTrue(window.shows("Chats"))
    }

    /** A server that lets nobody in before [open], and that this device has no account for. */
    private class Door(private val inside: FakeChatBackend = FakeChatBackend(signedIn = false)) : ChatBackend by inside {
        var open = false
        var hasAccount = false
        var back: (() -> Unit)? = null
        var signedIn: (() -> Unit)? = null

        override suspend fun signIn() = if (hasAccount) inside.signIn() else throw NoAccount()

        override fun accountView(onBack: () -> Unit, onSignedIn: () -> Unit): View {
            back = onBack
            signedIn = onSignedIn
            return AccountPage()
        }

        override suspend fun findServer(name: String): ChatServer =
            if (open) ChatServer(name, "https://$name", password = true, browser = false) else throw ChatProblem("The server can't be reached")

        override suspend fun signIn(server: ChatServer, username: String, password: String) =
            if (password == "right") inside.signIn(server, username, password) else throw ChatProblem("The name or the password is wrong.")
    }

    @Test
    fun theStartPromisesOnlyWhatTheServerKeeps() {
        assertTrue(open { ChatView(ChatModel(Door())) }.shows("can't read them"))
        host!!.dispose()
        val plain = object : ChatBackend by Door() {
            override val encrypts: Boolean get() = false
        }
        val window = open { ChatView(ChatModel(plain)) }
        assertFalse(window.shows("can't read them"))
        assertTrue(window.shows("could read them"))
    }

    private class AccountPage : View() {
        override fun render(): Element = div { text("The account's page") }
    }

    @Test
    fun anotherServerIsNamedAndAsksForAPassword() {
        val door = Door()
        val fresh = ChatModel(door)
        val window = open { ChatView(fresh) }
        window.click("other-server")
        window.renderPng()
        window.window.textInput("chat.example")
        window.click("start-go")
        window.renderPng()
        assertTrue(window.shows("The server can't be reached"))
        door.open = true
        window.click("start-answer")
        window.window.textInput("chat.example")
        window.click("start-go")
        window.renderPng()
        assertFalse(window.shows("can't be reached"))
        assertTrue(window.shows("Sign in to chat.example"))
        window.click("start-name")
        window.window.textInput("anna")
        window.click("start-password")
        window.window.textInput("wrong")
        window.click("start-go")
        window.renderPng()
        assertTrue(window.shows("The name or the password is wrong."))
        // Giving up forgets the server and what went wrong there.
        window.click("start-cancel")
        window.renderPng()
        assertNull(fresh.entryServer)
        assertNull(fresh.entryProblem)
        assertFalse(fresh.signedIn)
    }

    /** A page in a browser has no kpui account: a server's name is the way in, and its own page takes this page's place. */
    @Test
    fun aPageInABrowserBeginsWithTheServersName() {
        val inside = FakeChatBackend(signedIn = false)
        var went: ChatServer? = null
        val page = object : ChatBackend by inside {
            override val inPage: Boolean get() = true

            override suspend fun findServer(name: String) = ChatServer(name, "https://$name", password = false, browser = true)

            override suspend fun signInWithBrowser(server: ChatServer) {
                went = server
                inside.signInWithBrowser(server)
            }
        }
        val fresh = ChatModel(page)
        val window = open { ChatView(fresh) }
        assertFalse(window.shows("kpui account"))
        assertFalse(window.shows("I have an invite"))
        window.click("other-server")
        window.renderPng()
        window.window.textInput("chat.example")
        window.click("start-go")
        window.renderPng()
        assertTrue(window.shows("Go to its page"))
        assertFalse(window.shows("Open the browser"))
        window.click("start-go")
        window.renderPng()
        assertEquals("chat.example", went?.name)
        assertTrue(fresh.signedIn)
    }

    @Test
    fun aDeviceWithoutAnAccountGetsOneFirst() {
        val door = Door()
        val fresh = ChatModel(door)
        val window = open { ChatView(fresh) }
        window.click("sign-in")
        window.renderPng()
        assertTrue(window.shows("The account's page"))
        door.back!!()
        window.renderPng()
        assertTrue(window.shows("Write to the people"))
        // An invite is for the account as well.
        window.click("have-invite")
        window.renderPng()
        assertTrue(window.shows("The account's page"))
        door.hasAccount = true
        door.signedIn!!()
        window.renderPng()
        assertTrue(fresh.signedIn, "nobody has to press the button again")
        assertFalse(window.shows("The account's page"))
    }

    @Test
    fun theStartWaitsForTheSessionAndSaysWhyThereIsNone() {
        val now = MutableStateFlow(ChatState(ready = false))
        val server = object : ChatBackend by FakeChatBackend() {
            override val state = now
        }
        val window = open { ChatView(ChatModel(server)) }
        assertFalse(window.shows("Write to the people"), "somebody may be signed in")
        now.value = ChatState(signedOutBecause = "example.org signed this device out.")
        window.advance(100)
        window.renderPng()
        assertTrue(window.shows("example.org signed this device out."))
        now.value = ChatState(signedIn = true, server = "example.org")
        window.advance(100)
        window.renderPng()
        assertTrue(window.shows("No chats"))
    }

    @Test
    fun oldChatsComeAlongOneAfterTheOther() {
        val window = open()
        model.open(ChatPage.Import)
        window.renderPng()
        window.click("import-start")
        window.advance(3_000)
        assertEquals(100, model.imported[0].percent)
        assertTrue(model.imported[1].percent in 1..99)
        assertEquals(0, model.imported[2].percent)
        window.advance(4_000)
        window.renderPng()
        assertTrue(model.importDone)
        window.click("import-done")
        assertNull(model.page)
    }

    @Test
    fun aNotificationOpensItsChatAsSoonAsThatIsThere() {
        val all = FakeChatBackend().state.value
        // As after a start: the chats are still being read.
        val now = MutableStateFlow(all.copy(chats = emptyList(), chatsKnown = false))
        val model = ChatModel(object : ChatBackend by FakeChatBackend() { override val state = now })
        val window = open { ChatView(model) }
        val chat = all.chats[1]
        model.showFromOutside(chat.id)
        window.renderPng()
        assertNull(model.selectedId)
        now.value = all
        window.renderPng()
        assertEquals(chat.id, model.selectedId)
        // The next one while that is open, then one that leads to the list.
        model.showFromOutside(all.chats[0].id)
        assertEquals(all.chats[0].id, model.selectedId)
        model.show(ChatTab.You)
        model.showFromOutside(null)
        assertNull(model.selectedId)
        assertEquals(ChatTab.Chats, model.tab)
    }

    @Test
    fun whatComesWhileNobodyLooksIsNotReadAndMarkedOnceTheyDo() {
        val all = FakeChatBackend().state.value.let { it.copy(chats = it.chats.map { chat -> chat.copy(unread = 0) }) }
        val now = MutableStateFlow(all)
        val told = ArrayList<String>()
        val model = ChatModel(object : ChatBackend by FakeChatBackend() {
            override val state = now
            override fun markRead(chatId: String, tellOthers: Boolean) {
                told += chatId
                now.update { it.copy(chats = it.chats.map { chat -> if (chat.id == chatId) chat.copy(unread = 0) else chat }) }
            }
        })
        val window = open { ChatView(model) }
        val id = all.chats[1].id
        fun comes(message: String) = now.update {
            it.copy(chats = it.chats.map { chat -> if (chat.id == id) chat.copy(messages = chat.messages + Message(message, message, false, chat.messages.last().at + 1), unread = chat.unread + 1) else chat })
        }
        model.select(id)
        comes("seen")
        window.advance(100)
        assertEquals(listOf(id), told)
        // The window is behind another one.
        model.watched = false
        comes("first")
        comes("second")
        window.advance(100)
        assertEquals(1, told.size, "nobody may be told that it was read")
        assertEquals(2, model.selected?.unread)
        model.watched = true
        assertEquals(listOf(id, id), told)
        assertEquals(0, model.selected?.unread)
        assertEquals("first" to 2, model.newSince)
    }

    /** Ways for messages to come, as a phone has them, or a [computer]. */
    private class Alerts(vararg ways: AlertWay, computer: Boolean = false) : ChatAlerts {
        override val state = MutableStateFlow(AlertState(ways = ways.toList(), computer = computer))
        override suspend fun choose(way: AlertWay) = state.update { it.copy(way = way) }
    }

    @Test
    fun aPhoneAsksOnceHowMessagesShouldComeWhileTheAppIsClosed() {
        val alerts = Alerts(AlertWay.Through("org.example.wake", "Wake"), AlertWay.Connection)
        val model = ChatModel(alerting = alerts)
        val window = open { ChatView(model) }
        window.click("change-alerts")
        window.renderPng()
        assertTrue(window.shows("Through Wake"))
        window.clickText("On its own")
        window.renderPng()
        assertEquals(AlertWay.Connection, alerts.state.value.way)
        model.closePage()
        window.renderPng()
        assertFalse(window.has("ask-alerts"))
        window.clickText("You")
        window.renderPng()
        assertTrue(window.shows("They come at once"))
        alerts.state.update { it.copy(trouble = "Your phone does not let the app stay connected.") }
        window.advance(100)
        window.renderPng()
        assertTrue(window.shows("Does not work at the moment"))
        window.click("alerts")
        window.renderPng()
        assertTrue(window.shows("does not let the app stay connected"))
    }

    @Test
    fun aComputerSpeaksOfItsWindowAndNotOfABattery() {
        val alerts = Alerts(AlertWay.Connection, computer = true)
        val model = ChatModel(alerting = alerts)
        val window = open { ChatView(model) }
        window.click("change-alerts")
        window.renderPng()
        assertTrue(window.shows("while the window is closed"))
        assertFalse(window.shows("battery"))
        assertFalse(window.shows("ntfy"), "no other app wakes this one")
        window.clickText("At once")
        window.renderPng()
        assertEquals(AlertWay.Connection, alerts.state.value.way)
        model.closePage()
        window.renderPng()
        window.clickText("You")
        window.renderPng()
        assertTrue(window.shows("While the window is closed"))
        assertTrue(window.shows("They come at once"))
    }

    @Test
    fun whereMessagesComeByThemselvesNobodyIsAsked() {
        val window = open()
        assertFalse(window.has("ask-alerts"))
        window.clickText("You")
        window.renderPng()
        assertFalse(window.has("alerts"))
    }

    @Test
    fun whatOthersMaySeeIsRememberedAtTheNextStart() {
        val settings = SettingsStore.inMemory()
        val model = ChatModel(settings = settings)
        assertTrue(model.readTicks)
        model.readTicks = false
        model.showsTyping = true
        val next = ChatModel(settings = settings)
        assertFalse(next.readTicks)
        assertTrue(next.showsTyping)
        assertTrue(next.previews)
    }

    // -----------------------------------------------------------------------------------------
    // Pictures and files
    // -----------------------------------------------------------------------------------------

    private fun picture(width: Int = 60, height: Int = 90): ByteArray = org.jetbrains.skia.Surface.makeRasterN32Premul(width, height).run {
        canvas.clear(0xFF2060C0.toInt())
        makeImageSnapshot().encodeToData()!!.bytes
    }

    private fun HeadlessWindow.pick(files: List<PickedFile>) {
        answerRequests = { request -> if (request is PickFilesRequest) PickFilesAnswer(files) else request.fallback }
    }

    private fun HeadlessWindow.until(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "$what never came" }
            Thread.sleep(5)
            renderPng()
        }
    }

    @Test
    fun aPictureWaitsBesideTheDraftAndGoesWithItsWords() {
        val window = open()
        model.select("2")
        window.renderPng()
        window.pick(listOf(PickedFile("tree.png", null) { picture() }))
        window.tap("attach")
        window.tap("attach-pictures")
        window.until("the picture") { model.attached("2").singleOrNull()?.ready != null }
        val before = model.chats.first { it.id == "2" }.messages.size
        assertTrue(window.has("send"), "there is something to send without words")
        model.setDraft("2", "Look")
        window.renderPng()
        window.tap("send")
        val chat = model.chats.first { it.id == "2" }
        assertEquals(before + 1, chat.messages.size)
        val sent = chat.messages.last()
        assertEquals("Look", sent.text)
        assertEquals(ChatFile.Kind.Picture to (60 to 90), sent.file!!.let { it.kind to (it.width to it.height) })
        assertTrue(model.attached("2").isEmpty())

        window.advance(2_000)
        window.until("the picture in its bubble") { Kpui.images.cached(ChatPicture.Key(sent.id, false)) != null }
        window.tap("picture")
        window.until("the picture large") { window.has("large") }
        window.advance(1_000)
        val fits = window.renderPng()
        val stage = window.boundsOf("large").center
        window.window.scroll(stage.x, stage.y, 0f, -120f)
        assertFalse(fits.contentEquals(window.renderPng()), "the wheel comes closer")
        window.window.scroll(stage.x, stage.y, 0f, 120f)
        assertTrue(fits.contentEquals(window.renderPng()), "and goes back")
        window.tap("close-viewer")
        window.advance(1_000)
        window.renderPng()
        assertFalse(window.has("large"))
    }

    @Test
    fun aFileOnItsWayCanBeStopped() {
        val window = open()
        model.select("2")
        val before = model.chats.first { it.id == "2" }.messages
        fun last() = model.chats.first { it.id == "2" }.messages.last()
        for ((name, original) in listOf("tree.png" to false, "plan.pdf" to true)) {
            model.attach("2", listOf(PickedFile(name, null) { picture() }), original)
            window.until("the file") { !model.attaching("2") }
            model.send("2")
            window.advance(130)
            window.renderPng()
            assertEquals(0.4f, last().progress)
            File("build/chat").mkdirs()
            File("build/chat/sending-$name.png").writeBytes(window.renderPng())
            window.tap("stop-sending")
            assertEquals(before, model.chats.first { it.id == "2" }.messages)
            window.advance(5_000)
            assertEquals(before, model.chats.first { it.id == "2" }.messages, "nobody answers what was never sent")
        }

        model.setDraft("2", "Too early")
        model.send("2")
        model.delete("2", last().id)
        window.advance(5_000)
        assertEquals(before, model.chats.first { it.id == "2" }.messages)

        model.attach("2", listOf(PickedFile("plan.pdf", 3) { byteArrayOf(1, 2, 3) }), originals = true)
        window.until("the file") { !model.attaching("2") }
        model.send("2")
        window.advance(320)
        window.renderPng()
        assertTrue(last().isOut && last().progress == null && !window.has("stop-sending"), "${last()}")
    }

    @Test
    fun filesDroppedOnAChatWaitBesideItsDraft() {
        val folder = kotlin.io.path.createTempDirectory("chat").toFile()
        val picture = File(folder, "tree.png").apply { writeBytes(picture()) }
        val window = open()
        model.select("2")
        window.renderPng()
        val before = model.chats.first { it.id == "2" }.messages
        assertFalse(window.shows("Nothing is sent yet"))
        window.window.dragFiles(200f, 300f)
        window.advance(300)
        val held = window.renderPng()
        File("build/chat").mkdirs()
        File("build/chat/drop.png").writeBytes(held)
        assertTrue(window.shows("Nothing is sent yet"))
        assertTrue(window.window.dropFiles(200f, 300f, listOf(folder.path, picture.path)))
        window.until("the picture") { model.attached("2").singleOrNull()?.ready != null }
        assertEquals("tree.png" to "Folders can't be sent", model.attached("2").single().name to model.said)
        window.advance(300)
        window.renderPng()
        assertFalse(window.shows("Nothing is sent yet"))
        assertEquals(before, model.chats.first { it.id == "2" }.messages)

        // Not while something else is written, which takes no files along.
        model.edit("2", before.last { it.mine }.id)
        window.renderPng()
        assertFalse(window.window.dropFiles(200f, 300f, listOf(picture.path)))
        folder.deleteRecursively()
    }

    @Test
    fun severalFilesGoBeforeTheirWordsAndOneCanBeLeftOut() {
        val window = open()
        model.select("2")
        val files = listOf("one.pdf", "two.pdf", "three.pdf").map { PickedFile(it, 3) { byteArrayOf(1, 2, 3) } }
        window.renderPng()
        model.attach("2", files, originals = true)
        window.until("the files") { !model.attaching("2") }
        window.renderPng()
        window.tap("detach-${model.attached("2")[1].id}")
        model.setDraft("2", "Both of them")
        model.send("2")
        val last = model.chats.first { it.id == "2" }.messages.takeLast(3)
        assertEquals(listOf("one.pdf", "three.pdf", null), last.map { it.file?.name })
        assertEquals(listOf("", "", "Both of them"), last.map { it.text })
        assertEquals("one.pdf", last[0].summary)
    }

    @Test
    fun whatCantBeReadIsLeftOutWithAWord() {
        val backend = FakeChatBackend()
        val model = ChatModel(object : ChatBackend by backend {
            override suspend fun prepare(file: PickedFile, original: Boolean) = throw ChatProblem("${file.name} is too large.")
        })
        val window = open { ChatView(model) }
        model.select("2")
        model.attach("2", listOf(PickedFile("film.mp4", null) { ByteArray(1) }), originals = false)
        window.until("the answer") { model.said != null }
        assertEquals("film.mp4 is too large.", model.said)
        assertTrue(model.attached("2").isEmpty())
    }

    @Test
    fun aVideoShowsItsPictureAndHowLongItIs() {
        val shown = decodeImage(picture(320, 180))
        val folder = Folder()
        val model = ChatModel(FakeChatBackend(still = { file -> shown.takeIf { file.name == "lake.mp4" } }), place = folder)
        val window = open { ChatView(model) }
        model.select("2")
        fun last() = model.chats.first { it.id == "2" }.messages.last()

        model.attach("2", listOf(PickedFile("lake.mp4", null) { byteArrayOf(1, 2, 3) }), originals = false)
        window.until("the video") { !model.attaching("2") }
        window.renderPng()
        // Beside the draft it is its picture, as a photo is.
        assertEquals(72f, window.find { it.key == "attached-${model.attached("2").single().id}" }.single().bounds.width)
        model.send("2")
        window.advance(130)
        window.renderPng()
        assertTrue(window.has("video") && window.has("stop-sending") && !window.has("file"))
        window.advance(500)
        window.until("its picture") { Kpui.images.cached(ChatPicture.Key(last().id, whole = false)) != null }
        window.renderPng()
        File("build/chat").mkdirs()
        File("build/chat/video.png").writeBytes(window.renderPng())
        assertEquals(ChatFile("lake.mp4", ChatFile.Kind.Video, "video/mp4", 3, 320, 180, still = true, millis = 12_000), last().file)
        assertTrue(window.shows("0:12") && !window.has("stop-sending") && !window.shows("lake.mp4"))
        // As wide as a photo, and as flat as the video. Its edges are on whole pixels: 150.75 is 150 or
        // 151 high, as the lines of text above it leave it.
        val bounds = window.find { it.key == "video" }.single().bounds
        assertEquals(bounds.width * 180 / 320, bounds.height, 1f)

        // A tap saves it, as it does other files: nothing here plays one.
        window.tap("video")
        window.until("that it is saved") { folder.files.isNotEmpty() }
        assertContentEquals(byteArrayOf(1, 2, 3), folder.files["lake.mp4"])

        // It goes on to another chat with its picture.
        model.forward(last())
        model.forwardTo("1")
        assertEquals(last().file, model.chats.first { it.id == "1" }.messages.last().file)
        model.select("2")

        // As a file, and where nobody can look into it, it is a name as before.
        for (originals in listOf(true, false)) {
            val name = if (originals) "lake.mp4" else "sea.mp4"
            model.attach("2", listOf(PickedFile(name, null) { byteArrayOf(1, 2, 3) }), originals)
            window.until("the video") { !model.attaching("2") }
            model.send("2")
            window.advance(500)
            window.renderPng()
            assertEquals(false, last().file?.still, name)
            assertEquals(1, window.find { it.key == "video" }.size)
        }
        assertTrue(window.shows("sea.mp4"))
    }

    @Test
    fun aFileIsSavedForwardedAndGoesIntoTheExport() {
        val folder = Folder()
        val model = ChatModel(place = folder)
        val window = open { ChatView(model) }
        model.select("2")
        model.attach("2", listOf(PickedFile("plan.pdf", 3) { byteArrayOf(1, 2, 3) }), originals = true)
        window.until("the file") { !model.attaching("2") }
        model.send("2")
        window.advance(500)
        window.renderPng()
        window.tap("file")
        window.until("that it is saved") { folder.files.isNotEmpty() }
        assertContentEquals(byteArrayOf(1, 2, 3), folder.files["plan.pdf"])

        model.forward(model.chats.first { it.id == "2" }.messages.last { it.file != null })
        assertTrue(model.asksForChat)
        assertEquals("plan.pdf", model.goesOn)
        model.forwardTo("1")
        assertEquals("plan.pdf", model.chats.first { it.id == "1" }.messages.last().file?.name)

        // Another app gives something: it waits beside the draft until the user sends it.
        model.share(listOf(PickedFile("shared.png", null) { picture() }))
        window.renderPng()
        assertTrue(window.shows("Send to…"))
        model.forwardTo("3")
        assertFalse(model.asksForChat)
        window.until("the shared one") { model.attached("3").singleOrNull()?.ready != null }

        folder.files.clear()
        model.closeChat()
        window.advance(10_000)
        window.export(model)
        val zip = java.util.zip.ZipInputStream(folder.files.values.single().inputStream())
        val entries = generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes() }
        val names = model.chats.filter { chat -> chat.messages.any { it.file != null } }.map { it.name }
        for (name in names) {
            assertContentEquals(byteArrayOf(1, 2, 3), entries["$name/plan.pdf"], entries.keys.toString())
            assertTrue("[$name/plan.pdf]" in entries.getValue("$name.txt").decodeToString())
        }
        assertEquals(2, names.size)
    }
}
