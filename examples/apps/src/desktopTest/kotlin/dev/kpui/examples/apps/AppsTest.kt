package dev.kpui.examples.apps

import dev.kpui.DrawOp
import dev.kpui.Keys
import dev.kpui.Kpui
import dev.kpui.Modifiers
import dev.kpui.StaleRead
import dev.kpui.components.Theme
import dev.kpui.components.ThemeManager
import dev.kpui.components.ThemeMode
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.music.MusicModel
import dev.kpui.examples.apps.music.MusicView
import dev.kpui.examples.apps.music.Page
import dev.kpui.examples.apps.music.NextTrack
import dev.kpui.examples.apps.music.PreviousTrack
import dev.kpui.examples.apps.music.TogglePlayback
import dev.kpui.examples.apps.music.installMusicKeys
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drives the two example apps through a [HeadlessWindow]. Positions come from the fixed row
 * heights in [ChatView] and from the layouts in the screenshots; the models run on their own
 * time, so nothing waits for the wall clock.
 */
class AppsTest {
    private var host: HeadlessWindow? = null

    // Every frame of these tests also checks that the apps' views render only from state.
    private val staleReads = ArrayList<StaleRead>()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    private fun open(width: Int, height: Int, view: () -> dev.kpui.View): HeadlessWindow =
        HeadlessWindow(width, height) { view() }.also { host = it; it.renderPng() }

    private fun HeadlessWindow.click(x: Float, y: Float) {
        window.mouseDown(x, y)
        window.mouseUp(x, y)
        renderPng()
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        Kpui.keymap.clear()
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    @Test
    fun theAppsBringTheirLooksAlongAndLeaveTheProcessAlone() {
        val chat = HeadlessWindow(1200, 780) { ChatView(ChatModel(realTime = false)) }
        val music = HeadlessWindow(1280, 800) { MusicView(MusicModel(realTime = false)) }
        try {
            chat.renderPng()
            music.renderPng()
            // Side by side, each with its own theme and its own system bars.
            assertEquals(false, chat.window.contentIsDark)
            assertEquals(true, music.window.contentIsDark)
            assertEquals(Theme.light(), ThemeManager.light)
            assertEquals(Theme.dark(), ThemeManager.dark)
            assertEquals(ThemeMode.System, ThemeManager.mode)
        } finally {
            chat.dispose()
            music.dispose()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Chat
    // -----------------------------------------------------------------------------------------

    /** The middle of the list row at [index], counted from the top of the window. */
    private fun rowY(index: Int): Float =
        (ChatView.HEADER_HEIGHT + ChatView.SEARCH_HEIGHT + ChatView.ROW_HEIGHT * index + ChatView.ROW_HEIGHT / 2).toFloat()

    @Test
    fun sendingFromTheComposerAddsABubbleAndBringsAReply() {
        val model = ChatModel(realTime = false)
        val window = open(1200, 780) { ChatView(model) }
        val before = model.chats.first { it.id == 1 }.messages.size

        window.click(800f, 752f)
        window.window.textInput("See you there")
        window.window.keyDown(Keys.Enter)
        window.renderPng()

        val sent = model.chats.first { it.id == 1 }
        assertEquals(before + 1, sent.messages.size)
        assertEquals("See you there", sent.messages.last().text)
        assertTrue(sent.messages.last().mine)
        assertFalse(sent.messages.last().read)
        assertEquals("", model.draft(1), "the composer is empty after sending")

        model.advance(1_500)
        val reading = model.chats.first { it.id == 1 }
        assertTrue(reading.messages.last().read)
        assertTrue(reading.typing)

        model.advance(2_000)
        val answered = model.chats.first { it.id == 1 }
        assertEquals(before + 2, answered.messages.size)
        assertFalse(answered.messages.last().mine)
        assertFalse(answered.typing)
    }

    @Test
    fun clickingAChatOpensItAndClearsItsUnreadCount() {
        val model = ChatModel(realTime = false)
        val window = open(1200, 780) { ChatView(model) }
        assertEquals(3, model.chats[1].unread)

        window.click(200f, rowY(1))
        assertEquals(2, model.selectedId)
        assertEquals(0, model.chats.first { it.id == 2 }.unread)
    }

    @Test
    fun aReplyInAnotherChatCountsAsUnreadAndMovesItToTheTop() {
        val model = ChatModel(realTime = false)
        model.select(1)
        model.setDraft(7, "Yes, I'll bring it")
        model.send(7)
        model.advance(5_000)
        assertEquals(7, model.chats.first().id)
        assertEquals(1, model.chats.first().unread)
    }

    @Test
    fun onAPhoneTheListAndTheConversationTakeTurns() {
        val model = ChatModel(realTime = false)
        val window = open(390, 800) { ChatView(model) }

        window.click(195f, rowY(0))
        assertEquals(1, model.selectedId)

        // The back arrow is the first thing in the conversation's header.
        window.click(36f, ChatView.HEADER_HEIGHT / 2f)
        assertNull(model.selectedId)

        // The system's back does the same, and with the list showing it is the platform's.
        window.click(195f, rowY(0))
        assertTrue(window.window.handlesBack)
        assertTrue(window.window.back())
        assertNull(model.selectedId)
        window.renderPng()
        assertFalse(window.window.handlesBack)
        assertFalse(window.window.back())
    }

    @Test
    fun aChatWindowMadeNarrowTurnsIntoThePhoneLayout() {
        val model = ChatModel(realTime = false)
        val window = open(1200, 780) { ChatView(model) }
        // Wide: the list and the first conversation side by side, without a way back.
        assertNotNull(window.baselineOf("Search"))
        assertNotNull(window.baselineOf(model.chats.first().name))
        assertFalse(window.window.handlesBack)

        window.resize(390, 780)
        window.renderPng()
        window.click(195f, rowY(0))
        assertEquals(model.chats.first().id, model.selectedId)
        // Narrow: the conversation alone, and back returns to the list.
        assertTrue(window.window.handlesBack)

        window.resize(1200, 780)
        window.renderPng()
        assertFalse(window.window.handlesBack)
    }

    /** The baseline of the glyphs that contain [text] in the last frame, if they were drawn. */
    private fun HeadlessWindow.baselineOf(text: String): Float? =
        window.scene.ops.firstNotNullOfOrNull { op -> (op as? DrawOp.Glyphs)?.takeIf { text in it.text }?.y }

    /** Whether [text] shows between the conversation's header and its composer (about 56 px). */
    private fun HeadlessWindow.showsMessage(text: String): Boolean =
        baselineOf(text)?.let { it > ChatView.HEADER_HEIGHT && it < height - 56 } ?: false

    @Test
    fun aConversationOpensAtItsNewestMessageAndShowsWhatIsSent() {
        val model = ChatModel(realTime = false)
        val window = open(390, 400) { ChatView(model) }
        window.click(195f, rowY(0))
        assertEquals(1, model.selectedId)
        assertTrue(window.showsMessage("Lake loop it is"), "the newest message")
        assertFalse(window.showsMessage("Are we still on"), "the oldest message")

        // Scrolled up to the first message, sending still shows the message just sent.
        window.window.scroll(195f, 200f, 0f, -10_000f)
        window.renderPng()
        assertTrue(window.showsMessage("Are we still on"))
        window.click(195f, 372f)
        window.window.textInput("On my way")
        window.window.keyDown(Keys.Enter)
        window.renderPng()
        assertTrue(window.showsMessage("On my way"))

        // The reply arrives below it and the conversation follows.
        model.advance(3_000)
        window.renderPng()
        val reply = model.selected!!.messages.last()
        assertFalse(reply.mine)
        assertTrue(window.showsMessage(reply.text.take(12)), "the reply")
    }

    @Test
    fun searchFindsNamesAndMessages() {
        val model = ChatModel(realTime = false)
        model.search = "kyoto"
        assertEquals(listOf(8), model.visibleChats.map { it.id })
        model.search = "maya"
        assertEquals(listOf(1), model.visibleChats.map { it.id })
    }

    // -----------------------------------------------------------------------------------------
    // Music
    // -----------------------------------------------------------------------------------------

    @Test
    fun aPlayingTrackMovesOnToTheNextAtItsEnd() {
        val model = MusicModel(realTime = false)
        model.play(1, 0)
        val first = model.current.seconds
        model.advance(first * 1000L + 1_000L)
        assertEquals(1, model.index)
        assertEquals(1f, model.position, 0.01f)
        assertTrue(model.playing)
    }

    @Test
    fun thePlayerStopsAfterTheLastTrackUnlessItRepeats() {
        val model = MusicModel(realTime = false)
        model.play(4, 3)
        model.advance(model.current.seconds * 1000L)
        assertFalse(model.playing)
        assertEquals(0, model.index)

        model.repeat = true
        model.play(4, 3)
        model.advance(model.current.seconds * 1000L)
        assertTrue(model.playing)
        assertEquals(0, model.index)
    }

    @Test
    fun previousRestartsATrackThatHasRunForAWhile() {
        val model = MusicModel(realTime = false)
        model.play(1, 2)
        model.advance(10_000)
        model.previous()
        assertEquals(2, model.index)
        assertEquals(0f, model.position)
        model.previous()
        assertEquals(1, model.index)
    }

    @Test
    fun theMiniPlayerAndTheTabsWorkOnAPhone() {
        val model = MusicModel(realTime = false)
        val window = open(390, 800) { MusicView(model) }
        assertFalse(model.playing)

        // The play button at the right end of the mini player, above the tab bar.
        window.click(354f, 706f)
        assertTrue(model.playing)
        window.click(354f, 706f)
        assertFalse(model.playing)

        window.click(195f, 770f)
        assertEquals(Page.Search, model.page)
        window.click(325f, 770f)
        assertEquals(Page.Library, model.page)

        // Back retraces the tabs, then leaves back to the platform.
        assertTrue(window.window.back())
        window.renderPng()
        assertEquals(Page.Search, model.page)
        assertTrue(window.window.back())
        window.renderPng()
        assertEquals(Page.Home, model.page)
        assertFalse(window.window.back())
    }

    @Test
    fun keysAndActionsDriveThePlayerButNotTheSearchField() {
        installMusicKeys()
        installMusicKeys()
        val model = MusicModel(realTime = false)
        val window = open(1280, 800) { MusicView(model) }
        val ctrl = Modifiers(control = true)

        // Nothing has focus: the keys go to the player at the root.
        assertTrue(window.window.keyDown(Keys.Space))
        assertTrue(model.playing)
        window.window.keyDown(Keys.Right, ctrl)
        window.window.keyDown(Keys.Right, ctrl)
        assertEquals(2, model.index)
        assertTrue(window.window.dispatch(PreviousTrack))
        assertEquals(1, model.index)
        assertEquals(listOf(TogglePlayback::class, NextTrack::class, PreviousTrack::class), window.window.availableActions())
        assertEquals(listOf("space"), window.window.keyBindingsFor(TogglePlayback).map { it.toString() })

        // In the search field Space types a space and leaves the player alone.
        model.open(Page.Search)
        window.renderPng()
        val placeholder = window.window.scene.ops.firstNotNullOf { op ->
            (op as? DrawOp.Glyphs)?.takeIf { "What do you want" in it.text }
        }
        window.click(placeholder.x + 20f, placeholder.y - 5f)
        window.window.keyDown(Keys.Space)
        window.window.textInput(" ")
        window.renderPng()
        assertEquals(" ", model.search)
        assertTrue(model.playing)
    }

    @Test
    fun searchFindsTracksByArtist() {
        val model = MusicModel(realTime = false)
        model.search = "nordlys"
        assertEquals(listOf("Tidal", "Glass Rain"), model.searchResults.map { it.second.title })
    }
}
