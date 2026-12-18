package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessageAudio
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.NoAudio
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.VoiceListener
import dev.kpui.examples.apps.messages.VoicePlayer
import dev.kpui.examples.apps.messages.clipTime
import dev.kpui.examples.apps.messages.snippetOf
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S4 of APPS-ROADMAP.md: voice messages play in their bubble. */
class MessagesVoiceTest {
    private var host: HeadlessWindow? = null

    /** A player that does what it is told and notes it; the test moves it along. */
    private class FakePlayer(val key: String, val listener: VoiceListener) : VoicePlayer {
        override var position = 0L
        var playing = false
        var released = false
        val seeks = ArrayList<Long>()

        override fun play() { playing = true }
        override fun pause() { playing = false }
        override fun seekTo(millis: Long) {
            seeks += millis
            position = millis
        }
        override fun release() {
            playing = false
            released = true
        }
    }

    private class FakeAudio : MessageAudio {
        val players = ArrayList<FakePlayer>()
        override fun player(key: String, listener: VoiceListener): VoicePlayer = FakePlayer(key, listener).also { players += it }
    }

    private val audio = FakeAudio()

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(sound: MessageAudio = audio): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, SampleMessages(), SampleDates(), audio = sound)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r -> if (r is RoleRequest) true as Any? else r.fallback }
        host = window
        model.resume()
        window.advance(0)
        // The group with Mia's voice message.
        window.click("conversation-3")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        return window to model
    }

    @Test
    fun aTapPlaysItAndTheBubbleShowsWhereItIs() {
        val (window, model) = open()
        assertTrue(window.shows("Voice message · 0:07"), "before it plays, how long it runs")
        window.click("play-voice-mia")
        window.advance(0)
        val player = audio.players.single()
        assertEquals("voice-mia", player.key)
        assertTrue(player.playing)
        assertTrue(model.voice.playing)

        player.listener.prepared(7_200)
        player.position = 3_000
        window.advance(250)
        assertTrue(window.shows("0:03 / 0:07"), "while it plays, where it is")

        window.click("play-voice-mia")
        window.advance(0)
        assertFalse(player.playing, "the same button pauses it")
        assertFalse(model.voice.playing)
        assertEquals(1, audio.players.size, "paused, it keeps its player")
    }

    @Test
    fun playedToItsEndItStartsOverOnTheNextTap() {
        val (window, model) = open()
        window.click("play-voice-mia")
        window.advance(0)
        val player = audio.players.single()
        player.listener.prepared(7_000)
        player.position = 7_000
        player.listener.ended()
        window.advance(0)
        assertFalse(model.voice.playing)
        assertTrue(window.shows("0:07 / 0:07"))

        window.click("play-voice-mia")
        window.advance(0)
        assertEquals(listOf(0L), player.seeks, "from the start again")
        assertTrue(player.playing)
    }

    @Test
    fun aTapOnTheBarMovesItThere() {
        val (window, model) = open()
        window.click("play-voice-mia")
        window.advance(0)
        val player = audio.players.single()
        player.listener.prepared(7_000)
        window.click("seek-voice-mia")
        window.advance(0)
        val to = player.seeks.single()
        assertTrue(to in 3_000L..4_000L, "the middle of the bar is the middle of the clip, was $to")
        assertEquals(to, model.voice.position)
    }

    @Test
    fun leavingTheConversationStopsIt() {
        val (window, model) = open()
        window.click("play-voice-mia")
        window.advance(0)
        val player = audio.players.single()
        model.close()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(player.released, "its decoder is freed")
        assertNull(model.voice.key)
        // A player stopped since says nothing any more.
        player.listener.failed()
        assertFalse(model.voice.failed)
    }

    @Test
    fun goingToTheBackgroundPausesIt() {
        val (window, model) = open()
        window.click("play-voice-mia")
        window.advance(0)
        val player = audio.players.single()
        model.pause()
        assertFalse(player.playing)
        assertFalse(model.voice.playing)
        assertEquals("voice-mia", model.voice.key, "it waits where it was")
    }

    @Test
    fun whereNothingPlaysItSaysSo() {
        val (window, _) = open(NoAudio)
        window.click("play-voice-mia")
        window.advance(0)
        assertTrue(window.shows("Can't play this sound"))
    }

    @Test
    fun theListCallsItAVoiceMessage() {
        val voice = Message("v", listOf(MessagePart.Audio("k")), 0, outgoing = false, mms = true)
        assertEquals("Voice message", snippetOf(voice))
        assertEquals("0:07", clipTime(7_200))
        assertEquals("1:05", clipTime(65_000))
    }
}
