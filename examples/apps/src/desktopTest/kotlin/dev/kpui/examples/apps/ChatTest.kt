package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.chat.Chat
import dev.kpui.examples.apps.chat.ChatFilter
import dev.kpui.examples.apps.chat.ChatModel
import dev.kpui.examples.apps.chat.ChatPage
import dev.kpui.examples.apps.chat.ChatTab
import dev.kpui.examples.apps.chat.ChatView
import dev.kpui.examples.apps.chat.Message
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
    private fun openChat(id: Int): HeadlessWindow {
        val window = open()
        model.select(id)
        window.renderPng()
        return window
    }

    private fun chat(id: Int): Chat = model.chats.first { it.id == id }

    private fun message(chatId: Int, id: Int): Message = chat(chatId).messages.first { it.id == id }

    /** Right-clicks the bubble of message [id], which opens its menu as a long press does. */
    private fun HeadlessWindow.menuOn(id: Int) {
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
        val window = openChat(1)
        window.drag(9, 0f, 0f, holdMillis = 700)
        window.renderPng()
        assertTrue(window.shows("Reply"))
        assertFalse(window.shows("Delete for everyone"), "nobody deletes what somebody else wrote")
        assertFalse(window.shows("Edit"))
    }

    @Test
    fun theMenuStaysInTheWindowWhereverTheBubbleIs() {
        val window = open(390, 480)
        model.select(1)
        window.renderPng()
        // The newest message is right above the composer: there is no room for the menu below it.
        window.menuOn(9)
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
        val window = openChat(1)
        window.menuOn(9)
        window.click("reply")
        assertTrue(window.shows("Reply to Maya"))
        // The composer has the focus, so the user just writes.
        window.window.textInput("Yes, at ten")
        window.click("send")
        val sent = chat(1).messages.last()
        assertEquals("Yes, at ten" to 9, sent.text to sent.replyTo)
        assertFalse(window.shows("Reply to Maya"))
        assertNull(model.replyingTo)
    }

    @Test
    fun aTapOnAQuoteLeadsToItsMessage() {
        val window = open(390, 480)
        model.select(1)
        model.replyTo(1)
        model.setDraft(1, "We are")
        window.renderPng()
        window.click("send")
        window.renderPng()
        assertFalse(window.shows("Are we still on for Saturday?") && window.find { it.key == 1 && it.isVisible }.isNotEmpty(), "the first message is far above")
        val quote = window.find { it.key == "quote" && it.isVisible }.last()
        window.click(quote)
        window.renderPng()
        assertTrue(window.find { it.key == 1 && it.isVisible }.isNotEmpty(), "the quoted message is on the screen")
    }

    @Test
    fun editingChangesTheMessageAndGivesTheDraftBack() {
        val window = openChat(1)
        model.setDraft(1, "half a thought")
        window.renderPng()
        window.menuOn(6)
        window.click("edit")
        assertTrue(window.shows("Edit message"))
        window.window.keyDown(Keys.End, Modifiers(control = true))
        window.window.textInput(" Or longer.")
        window.click("send")
        val edited = message(1, 6)
        assertTrue(edited.edited)
        assertTrue(edited.text.endsWith("length. Or longer."), edited.text)
        assertTrue(window.shows("Edited 9:12"))
        assertEquals("half a thought", model.draft(1))
        assertEquals(9, chat(1).messages.size, "nothing was sent")
    }

    @Test
    fun escapeLeavesAnEditedMessageAsItWas() {
        val window = openChat(1)
        val before = message(1, 6)
        window.menuOn(6)
        window.click("edit")
        window.window.textInput("nonsense")
        window.window.keyDown(Keys.Escape)
        window.renderPng()
        assertEquals(before, message(1, 6))
        assertEquals("", model.draft(1))
        assertFalse(window.shows("Edit message"))
    }

    @Test
    fun aDeletedMessageLeavesItsPlace() {
        val window = openChat(1)
        window.menuOn(6)
        window.click("delete")
        window.renderPng()
        assertTrue(window.shows("You deleted this message"))
        assertFalse(window.shows("lake loop"))
        // On one line: the note is as wide as it needs.
        assertTrue(window.boundsOf(9).y > 0f)
        assertEquals(1, window.find { it.text?.startsWith("You deleted this message") == true }.size)
        model.delete(1, 9)
        assertFalse(message(1, 9).deleted, "somebody else's stays")
    }

    @Test
    fun reactionsAreOneForEachPerson() {
        openChat(1)
        assertEquals(1, message(1, 7).reactions.single().count)
        model.react(1, 7, "👍")
        assertEquals(listOf("👍"), message(1, 7).reactions.map { it.emoji }, "the heart was the user's own")
        model.react(1, 7, "👍")
        assertEquals(emptyList(), message(1, 7).reactions)
    }

    @Test
    fun anEmojiOfTheMenuLandsUnderTheBubble() {
        val window = openChat(1)
        window.menuOn(9)
        window.click("emoji-😂")
        window.renderPng()
        assertEquals("😂", message(1, 9).reactions.single().emoji)
        // A tap on it takes it back.
        window.click("reaction-😂")
        assertEquals(emptyList(), message(1, 9).reactions)
    }

    @Test
    fun copyPutsTheWordsOnTheClipboard() {
        val window = openChat(1)
        window.menuOn(9)
        window.click("copy")
        assertEquals("Lake loop it is. Meet at the parking lot?", window.clipboardText)
        assertTrue(window.shows("Copied"))
        window.advance(4_100)
        window.renderPng()
        assertFalse(window.shows("Copied"))
    }

    @Test
    fun forwardingAsksForTheChat() {
        val window = openChat(1)
        window.menuOn(9)
        window.click("forward")
        window.renderPng()
        assertTrue(window.shows("Forward to…"))
        window.clickText("Jonas Weber")
        window.renderPng()
        assertEquals(3, model.selectedId)
        val sent = chat(3).messages.last()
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
        assertEquals("one\ntwo", model.draft(1))
        window.window.keyDown(Keys.Enter)
        assertEquals("one\ntwo", chat(1).messages.last().text)
        window.resize(390, 800)
        window.renderPng()
        window.clickText("Message")
        window.window.textInput("three")
        window.window.keyDown(Keys.Enter)
        assertEquals("three\n", model.draft(1))
    }

    @Test
    fun aVoiceMessageIsRecordedSentAndPlayed() {
        val window = openChat(1)
        window.click("record")
        window.advance(3_000)
        window.renderPng()
        assertTrue(window.shows("0:03"))
        window.click("send-recording")
        window.renderPng()
        val sent = chat(1).messages.last()
        assertEquals(3, sent.voice)
        assertFalse(model.recording)

        model.play(sent)
        window.advance(1_500)
        assertEquals(sent.id, model.playing)
        window.advance(2_000)
        assertNull(model.playing, "it ends by itself")
    }

    @Test
    fun aThrownAwayRecordingSendsNothing() {
        val window = openChat(1)
        window.click("record")
        window.advance(2_000)
        window.click("cancel-recording")
        window.renderPng()
        assertEquals(9, chat(1).messages.size)
        assertTrue(window.shows("Message"), "the composer is back")
    }

    @Test
    fun aPictureTakesTheDraftAsItsCaption() {
        val window = openChat(1)
        window.clickText("Message")
        window.window.textInput("Look")
        window.click("attach")
        window.renderPng()
        window.click("picture-Dunes")
        val sent = chat(1).messages.last()
        assertEquals("Look", sent.text)
        assertEquals("Dunes", sent.picture?.name)
        assertEquals("", model.draft(1))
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
        val window = openChat(2)
        window.click("attach")
        window.renderPng()
        window.click("new-poll")
        window.renderPng()
        window.window.textInput("Who drives?")
        window.click("poll-answer-0")
        window.window.textInput("Tom")
        window.click("poll-send")
        assertNull(chat(2).messages.last().poll, "one answer is no choice")
        window.click("poll-answer-1")
        window.window.textInput("Maya")
        window.click("poll-send")
        window.renderPng()
        val poll = chat(2).messages.last().poll!!
        assertEquals("Who drives?" to listOf("Tom", "Maya"), poll.question to poll.options.map { it.text })
        assertTrue(window.shows("Who drives?"))
    }

    @Test
    fun aVoteMovesFromOneAnswerToTheOther() {
        openChat(2)
        val id = chat(2).messages.first { it.poll != null }.id
        fun votes() = message(2, id).poll!!.options.map { it.votes }
        assertEquals(listOf(3, 1), votes())
        model.vote(2, id, 1)
        assertEquals(listOf(2, 2), votes())
        model.vote(2, id, 1)
        assertEquals(listOf(2, 1), votes(), "a second tap takes the vote back")
    }

    @Test
    fun theSearchInAChatWalksThroughItsHits() {
        val window = openChat(1)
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
        assertEquals(1, model.selectedId, "Escape closed the search, not the chat")
    }

    // -----------------------------------------------------------------------------------------
    // The list, the people and the pages
    // -----------------------------------------------------------------------------------------

    @Test
    fun whatIsNewIsMarkedWhereItBegins() {
        val window = openChat(2)
        assertTrue(window.shows("3 new messages"))
        assertEquals("Found it", message(2, model.newSince!!.first).text)
        window.click("back")
        model.select(2)
        window.renderPng()
        assertFalse(window.shows("new messages"), "read once, nothing is new")
    }

    @Test
    fun theFiltersShowUnreadChatsAndGroups() {
        val window = open()
        window.click("filter-Unread")
        assertEquals(listOf(2, 4, 6), model.visibleChats.map { it.id })
        window.click("filter-Groups")
        assertEquals(listOf(2, 6), model.visibleChats.map { it.id })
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
        val other = ChatModel()
        other.decline(other.invites.single())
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
        assertEquals(3, model.selectedId)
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
        window.click("member-@maya")
        window.click("member-@jonas")
        window.click("group-make")
        window.renderPng()
        val group = model.selected!!
        assertTrue(group.group)
        assertEquals("Maya, Jonas", group.name, "without a name it is called after its people")
        assertTrue(window.shows("Only the 3 people here can read this chat"))
    }

    @Test
    fun comparingEmojiChecksAPerson() {
        val window = openChat(3)
        window.click("about-chat")
        window.renderPng()
        window.click("private")
        window.renderPng()
        window.click("compare-yes")
        window.renderPng()
        assertTrue(window.shows("Checked in person"))
    }

    @Test
    fun leavingAGroupAsksFirst() {
        val window = openChat(2)
        model.open(ChatPage.Info)
        window.renderPng()
        window.window.scroll(195f, 600f, 0f, 2_000f)
        window.renderPng()
        window.click("leave")
        window.renderPng()
        window.click("confirm-no")
        window.renderPng()
        assertEquals(2, model.selectedId)
        window.click("leave")
        window.renderPng()
        window.click("confirm-yes")
        window.renderPng()
        assertTrue(model.chats.none { it.id == 2 })
        assertTrue(window.shows("You left Weekend Crew"))
    }

    @Test
    fun theFirstStartEndsWithTheKeyKept() {
        val fresh = ChatModel(signedIn = false)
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
}
