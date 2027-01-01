package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.music.MusicModel
import dev.kpui.examples.apps.music.MusicView
import dev.kpui.examples.apps.music.NextTrack
import dev.kpui.examples.apps.music.Page
import dev.kpui.examples.apps.music.PreviousTrack
import dev.kpui.examples.apps.music.TogglePlayback
import dev.kpui.examples.apps.music.installMusicKeys
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drives the two example apps through a [HeadlessWindow], clicking what the screen shows: a
 * label with `clickText`, a control without one by the `id` its view gave it. Each window runs
 * on a [VirtualClock], so the models' `delay`s (a reply, a playing track) pass when a test
 * calls `advance`, never on the wall clock.
 */
class AppsTest {
    private var host: HeadlessWindow? = null

    // Every frame of these tests also checks that the apps' views render only from state.
    private val staleReads = ArrayList<StaleRead>()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    /**
     * A window on a clock of its own. A model starts its coroutines on the clock there is at the
     * time, so a test makes the window before it sends a message or plays a track.
     */
    private fun open(width: Int, height: Int, view: () -> View): HeadlessWindow =
        HeadlessWindow(width, height, clock = VirtualClock()) { view() }.also { host = it; it.renderPng() }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        Kpui.keymap.clear()
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    @Test
    fun theAppsBringTheirLooksAlongAndLeaveTheProcessAlone() {
        val chat = HeadlessWindow(1200, 780) { ChatView(ChatModel()) }
        val music = HeadlessWindow(1280, 800) { MusicView(MusicModel()) }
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

    /** The keys of the chat rows the list shows, top to bottom. */
    private fun HeadlessWindow.chatRows(): List<Any?> =
        find { (it.key as? String)?.startsWith("chat-") == true && it.isVisible }.sortedBy { it.bounds.y }.map { it.key }

    /** Whether the chat row [key] shows [text], its unread count for instance. */
    private fun HeadlessWindow.rowShows(key: String, text: String): Boolean {
        val row = boundsOf(key)
        return find { it.text == text && it.isVisible }.any { row.contains(it.center) }
    }

    @Test
    fun sendingFromTheComposerAddsABubbleAndBringsAReply() {
        val model = ChatModel()
        val window = open(1200, 780) { ChatView(model) }
        val before = model.chats.first { it.id == "1" }.messages.size

        window.clickText("Message")
        window.window.textInput("See you there")
        window.window.keyDown(Keys.Enter)
        assertTrue(window.shows("See you there"))

        val sent = model.chats.first { it.id == "1" }
        assertEquals(before + 1, sent.messages.size)
        assertEquals("See you there", sent.messages.last().text)
        assertTrue(sent.messages.last().mine)
        assertFalse(sent.messages.last().read)
        assertEquals("9:41", model.dates.time(sent.messages.last().at))
        assertEquals("", model.draft("1"), "the composer is empty after sending")

        // Read after a second, and typing shortly after.
        window.advance(999)
        assertFalse(model.chats.first { it.id == "1" }.messages.last().read)
        window.advance(501)
        val reading = model.chats.first { it.id == "1" }
        assertTrue(reading.messages.last().read)
        assertTrue(reading.typing)
        assertTrue(window.shows("typing…"))

        // The answer three seconds after sending.
        window.advance(1_500)
        val answered = model.chats.first { it.id == "1" }
        assertEquals(before + 2, answered.messages.size)
        assertFalse(answered.messages.last().mine)
        assertFalse(answered.typing)
        assertTrue(window.shows(answered.messages.last().text.take(12)))
        assertFalse(window.shows("typing…"))
    }

    @Test
    fun theClockGoesOnAMinuteAtATimeOnceAMessageIsSent() {
        val model = ChatModel()
        val window = open(1200, 780) { ChatView(model) }
        window.clickText("Message")
        window.window.textInput("First")
        window.click("send")
        window.advance(61_000)
        window.clickText("Message")
        window.window.textInput("A minute later")
        window.click("send")
        val mine = model.chats.first { it.id == "1" }.messages.filter { it.mine }.takeLast(2)
        assertEquals(listOf("First" to "9:41", "A minute later" to "9:42"), mine.map { it.text to model.dates.time(it.at) })
    }

    @Test
    fun clickingAChatOpensItAndClearsItsUnreadCount() {
        val model = ChatModel()
        val window = open(1200, 780) { ChatView(model) }
        assertEquals(3, model.chats.first { it.id == "2" }.unread)
        assertTrue(window.rowShows("chat-2", "3"))

        window.clickText("Weekend Crew")
        assertEquals("2", model.selectedId)
        assertEquals(0, model.chats.first { it.id == "2" }.unread)
        assertFalse(window.rowShows("chat-2", "3"))
    }

    @Test
    fun aReplyInAnotherChatCountsAsUnreadAndMovesItToTheTop() {
        val model = ChatModel()
        val window = open(1200, 780) { ChatView(model) }
        assertEquals("chat-1", window.chatRows().first())

        window.clickText("Jonas Weber")
        window.clickText("Message")
        window.window.textInput("Yes, I'll bring it")
        window.window.keyDown(Keys.Enter)
        // Away to another chat before the answer comes.
        window.clickText("Maya Lindqvist")
        window.advance(5_000)

        assertEquals("chat-3", window.chatRows().first())
        assertEquals(1, model.chats.first { it.id == "3" }.unread)
        assertTrue(window.rowShows("chat-3", "1"), "the unread count")
    }

    @Test
    fun onAPhoneTheListAndTheConversationTakeTurns() {
        val model = ChatModel()
        val window = open(390, 800) { ChatView(model) }

        window.clickText("Maya Lindqvist")
        assertEquals("1", model.selectedId)
        assertFalse(window.shows("Search chats and messages"), "the conversation alone")

        // The back arrow is the first thing in the conversation's header.
        window.click("back")
        assertNull(model.selectedId)
        assertTrue(window.shows("Search chats and messages"))

        // The system's back does the same, and with the list showing it is the platform's.
        window.clickText("Maya Lindqvist")
        assertTrue(window.window.handlesBack)
        assertTrue(window.window.back())
        assertNull(model.selectedId)
        window.renderPng()
        assertFalse(window.window.handlesBack)
        assertFalse(window.window.back())
    }

    @Test
    fun aChatWindowMadeNarrowTurnsIntoThePhoneLayout() {
        val model = ChatModel()
        val window = open(1200, 780) { ChatView(model) }
        // Wide: the list and the first conversation side by side, without a way back.
        val first = model.chats.first().name
        assertTrue(window.shows("Search chats and messages"))
        assertEquals(2, window.find { it.text == first }.size, "in the list and in the conversation's header")
        assertFalse(window.window.handlesBack)

        window.resize(390, 780)
        assertEquals(1, window.find { it.text == first }.size, "the list alone")
        window.clickText(first)
        assertEquals(model.chats.first().id, model.selectedId)
        // Narrow: the conversation alone, and back returns to the list.
        assertFalse(window.shows("Search chats and messages"))
        assertTrue(window.window.handlesBack)

        window.resize(1200, 780)
        window.renderPng()
        assertTrue(window.shows("Search chats and messages"))
        assertFalse(window.window.handlesBack)
    }

    @Test
    fun aConversationOpensAtItsNewestMessageAndShowsWhatIsSent() {
        val model = ChatModel()
        val window = open(390, 400) { ChatView(model) }
        window.clickText("Maya Lindqvist")
        assertEquals("1", model.selectedId)
        // What the conversation's scrolling clips away does not show.
        assertTrue(window.shows("Lake loop it is"), "the newest message")
        assertFalse(window.shows("Are we still on"), "the oldest message")

        // Scrolled up to the first message, sending still shows the message just sent.
        val messages = window.boundsOf("messages-1").center
        window.window.scroll(messages.x, messages.y, 0f, -10_000f)
        assertTrue(window.shows("Are we still on"))
        assertFalse(window.shows("Lake loop it is"))
        window.clickText("Message")
        window.window.textInput("On my way")
        window.click("send")
        assertTrue(window.shows("On my way"))

        // The reply arrives below it and the conversation follows.
        window.advance(3_000)
        val reply = model.selected!!.messages.last()
        assertFalse(reply.mine)
        assertTrue(window.shows(reply.text.take(12)), "the reply")
    }

    @Test
    fun searchFindsNamesAndMessages() {
        val model = ChatModel()
        model.search = "kyoto"
        assertEquals(listOf("8"), model.visibleChats.map { it.id })
        model.search = "maya"
        assertEquals(listOf("1"), model.visibleChats.map { it.id })
    }

    @Test
    fun theCrossInTheSearchPillEmptiesTheSearch() {
        val model = ChatModel()
        val window = open(1200, 780) { ChatView(model) }
        assertTrue(window.find { it.key == "clear" }.isEmpty(), "no cross while the search is empty")
        model.search = "kyoto"
        window.renderPng()
        window.click("clear")
        assertEquals("", model.search)
        window.renderPng()
        assertTrue(window.find { it.key == "clear" }.isEmpty())
    }

    // -----------------------------------------------------------------------------------------
    // Music
    // -----------------------------------------------------------------------------------------

    @Test
    fun aPlayingTrackMovesOnToTheNextAtItsEnd() {
        val model = MusicModel()
        val window = open(1280, 800) { MusicView(model) }
        model.play(1, 0)
        window.advance(2_000)
        assertTrue(window.shows("0:02"), "the position in the player")

        window.advance(model.current.seconds * 1000L - 1_000L)
        assertEquals(1, model.index)
        assertEquals(1f, model.position, 0.01f)
        assertTrue(model.playing)
        assertTrue(window.shows(model.current.title))
    }

    @Test
    fun aPlaylistKeepsTheTabItWasOpenedFrom() {
        val model = MusicModel()
        assertEquals(Page.Home, model.tab)
        model.open(Page.OfPlaylist(1))
        assertEquals(Page.Home, model.tab, "opened from Home")
        model.back()
        model.open(Page.Library)
        model.open(Page.OfPlaylist(1))
        assertEquals(Page.Library, model.tab, "opened from the library")
        model.open(Page.OfPlaylist(2))
        assertEquals(Page.Library, model.tab, "and from a playlist there")
    }

    @Test
    fun pausingHoldsThePosition() {
        val model = MusicModel()
        val window = open(1280, 800) { MusicView(model) }
        model.play(1, 0)
        window.advance(3_000)
        window.click("play")
        assertFalse(model.playing)
        window.advance(10_000)
        assertEquals(3f, model.position)

        window.click("play")
        window.advance(1_000)
        assertEquals(4f, model.position)
    }

    @Test
    fun thePlayerStopsAfterTheLastTrackUnlessItRepeats() {
        val model = MusicModel()
        val window = open(1280, 800) { MusicView(model) }
        model.play(4, 3)
        window.advance(model.current.seconds * 1000L)
        assertFalse(model.playing)
        assertEquals(0, model.index)
        window.advance(5_000)
        assertEquals(0f, model.position, "a stopped player stays where it stopped")

        window.click("repeat")
        assertTrue(model.repeat)
        model.play(4, 3)
        window.advance(model.current.seconds * 1000L)
        assertTrue(model.playing)
        assertEquals(0, model.index)
    }

    @Test
    fun previousRestartsATrackThatHasRunForAWhile() {
        val model = MusicModel()
        val window = open(1280, 800) { MusicView(model) }
        model.play(1, 2)
        window.advance(10_000)
        window.click("previous")
        assertEquals(2, model.index)
        assertEquals(0f, model.position)
        window.click("previous")
        assertEquals(1, model.index)
        window.click("next")
        window.click("next")
        assertEquals(3, model.index)
    }

    @Test
    fun theMiniPlayerAndTheTabsWorkOnAPhone() {
        val model = MusicModel()
        val window = open(390, 800) { MusicView(model) }
        assertFalse(model.playing)

        // The play button at the right end of the mini player, above the tab bar.
        window.click("mini-play")
        assertTrue(model.playing)
        window.click("mini-play")
        assertFalse(model.playing)

        window.clickText("Search")
        assertEquals(Page.Search, model.page)
        window.clickText("Your Library")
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
        val model = MusicModel()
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
        window.clickText("What do you want to play?")
        window.window.keyDown(Keys.Space)
        window.window.textInput(" ")
        window.renderPng()
        assertEquals(" ", model.search)
        assertTrue(model.playing)
    }

    @Test
    fun searchFindsTracksByArtist() {
        val model = MusicModel()
        model.search = "nordlys"
        assertEquals(listOf("Tidal", "Glass Rain"), model.searchResults.map { it.second.title })
    }
}
