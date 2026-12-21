package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.Delivery
import dev.kpui.examples.apps.messages.MessageRecorder
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.SampleMessages
import dev.kpui.examples.apps.messages.SmsLength
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** S3 of APPS-ROADMAP.md: writing and sending SMS, their delivery, and drafts. */
class MessagesWritingTest {
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()
    private var roleHeld = true

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(store: SampleMessages = SampleMessages(), recorder: MessageRecorder? = null): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, dates, recorder = recorder)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r -> if (r is RoleRequest) roleHeld else r.fallback }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    private fun HeadlessWindow.openConversation(id: Long) {
        click("conversation-$id")
        advance(Nav.SLIDE_MILLIS.toLong())
    }

    @Test
    fun theLengthOfATextCountsAsTheNetworkDoes() {
        assertEquals(SmsLength(1, 155, unicode = false), SmsLength.of("Hello"))
        assertEquals(SmsLength(1, 0, unicode = false), SmsLength.of("a".repeat(160)))
        // One more, and each part carries the header that joins them: 153 a part.
        assertEquals(SmsLength(2, 145, unicode = false), SmsLength.of("a".repeat(161)))
        // German letters are in the GSM alphabet, the euro sign takes two places.
        assertEquals(SmsLength(1, 160 - 5, unicode = false), SmsLength.of("Grüße"))
        assertEquals(SmsLength(1, 160 - 5, unicode = false), SmsLength.of("10 €"))
        // An emoji makes it UCS-2: 70 a message, and it is two units.
        assertEquals(SmsLength(1, 70 - 5, unicode = true), SmsLength.of("Ok 🎂"))
        assertEquals(SmsLength(2, 2 * 67 - 71, unicode = true), SmsLength.of("ü".repeat(70) + "ł"))
        assertEquals(SmsLength(1, 160, unicode = false), SmsLength.of(""))
    }

    @Test
    fun aMessageIsSentFromTheComposerAndShowsHowFarItGot() {
        val store = SampleMessages()
        val (window, model) = open(store)
        window.openConversation(2)
        window.click("composer")
        window.window.textInput("I'm at the café now")
        window.advance(0)
        window.click("send")
        window.advance(0)
        assertEquals("", model.draft, "the composer is empty again")
        assertTrue(window.shows("I'm at the café now"))
        assertTrue(window.shows("Sending…"))
        assertEquals(1, store.sent.size)
        assertNotNull(window.window.focusedTextKind, "the field keeps the focus, and the keyboard with it")

        store.report(store.sent.single(), Delivery.Delivered)
        window.advance(0)
        assertFalse(window.shows("Sending…"))
        assertTrue(window.shows("12:00 · Delivered"))
    }

    @Test
    fun aFailedMessageIsSentAgainWithATap() {
        val store = SampleMessages()
        val (window, _) = open(store)
        window.openConversation(2)
        assertTrue(window.shows("Not sent · Tap to retry"))
        window.clickText("Running out of battery, see you at 6")
        window.advance(0)
        assertTrue(window.shows("Sending…"))
        assertFalse(window.shows("Not sent"))
    }

    @Test
    fun theCounterShowsOnceTheTextNearsTheEndOfAnSms() {
        val (window, model) = open()
        window.openConversation(1)
        window.click("composer")
        window.window.textInput("a".repeat(130))
        window.advance(0)
        assertFalse(window.shows(" / 1"), "far from the end, no counter")
        window.window.textInput("a".repeat(15))
        window.advance(0)
        assertTrue(window.shows("15 / 1"))
        window.window.textInput("a".repeat(20))
        window.advance(0)
        assertEquals(165, model.draft.length)
        assertTrue(window.shows("141 / 2"))
    }

    @Test
    fun aDraftStaysWithItsConversation() {
        val store = SampleMessages()
        val (window, model) = open(store)
        window.openConversation(1)
        window.click("composer")
        window.window.textInput("Half a thought")
        window.advance(0)
        assertTrue(window.window.back())
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals("Half a thought", runBlocking { store.draft(1) })
        window.advance(0)
        assertTrue(window.shows("Draft:"), "the list says there is a draft")

        // Another conversation has its own, empty composer.
        window.openConversation(2)
        assertEquals("", model.draft)
        window.click("back")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.openConversation(1)
        window.advance(0)
        assertEquals("Half a thought", model.draft)
        assertTrue(window.shows("Half a thought"))
    }

    @Test
    fun onlyTheDefaultAppWrites() {
        roleHeld = false
        val store = SampleMessages()
        val (window, _) = open(store)
        window.openConversation(1)
        assertFalse(window.shows("Text message"))
        assertTrue(window.shows("To reply, make kpui"))
        host?.dispose()

        roleHeld = true
        val (group, _) = open(SampleMessages())
        group.openConversation(3)
        // A group is written to with MMS (S4).
        assertNotNull(group.boundsOf("composer"))
        assertFalse(group.shows("Text message"))
        assertTrue(group.shows("MMS"))
        group.click("back")
        group.advance(Nav.SLIDE_MILLIS.toLong())
        group.openConversation(1)
        assertNotNull(group.boundsOf("composer"))
        assertTrue(group.shows("Text message"))
    }

    // A finger held on the message that says [text], past the long-press time.
    private fun HeadlessWindow.hold(text: String) {
        renderFrame()
        val bounds = window.find { it.isVisible && it.text == text }.single().bounds
        val x = bounds.x + bounds.width / 2
        val y = bounds.y + bounds.height / 2
        // The window looks for a long press before a frame.
        window.touchDown(0, x, y, timeNanos / 1_000_000)
        advance(TouchSettings().longPressMillis + 100)
        renderFrame()
        window.touchUp(0, x, y, timeNanos / 1_000_000)
        advance(SHEET_MILLIS)
    }

    @Test
    fun aLongPressCopiesTheText() {
        val (window, model) = open()
        window.openConversation(2)
        window.hold("The train is 20 minutes late, sorry")
        assertNotNull(model.chosen)
        assertTrue(window.shows("Copy text"))
        window.click("message-copy")
        window.advance(SHEET_MILLIS)
        assertEquals("The train is 20 minutes late, sorry", window.window.clipboardText)
        assertEquals(null, model.chosen)
    }

    @Test
    fun aDeletedMessageIsGoneAfterTheQuestion() {
        val store = SampleMessages()
        val (window, _) = open(store)
        window.openConversation(2)
        window.hold("The train is 20 minutes late, sorry")
        window.click("message-delete")
        window.advance(0)
        assertTrue(window.shows("Delete this message?"))
        window.click("delete-confirm")
        window.advance(SHEET_MILLIS)
        assertFalse(window.shows("The train is 20 minutes late, sorry"))
        assertTrue(runBlocking { store.messages(2) }.none { it.id == "m2-1" })
    }

    @Test
    fun aForwardedTextGoesIntoTheComposerOfTheChosenConversation() {
        val (window, model) = open()
        window.openConversation(2)
        window.hold("The train is 20 minutes late, sorry")
        window.click("message-forward")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertTrue(window.shows("Forward to…"))
        window.openConversation(1)
        window.advance(0)
        assertEquals("The train is 20 minutes late, sorry", model.draft)
        assertEquals(null, model.forwarding)
    }

    @Test
    fun theDetailsSayWhatAndWhen() {
        val (window, _) = open()
        window.openConversation(2)
        window.hold("No problem, I'll wait at the café")
        window.click("message-details")
        window.advance(0)
        assertTrue(window.shows("Text message (SMS)"))
        assertTrue(window.shows("Delivered"))
        assertTrue(window.shows("0170 9876543"))
    }

    @Test
    fun withoutTheRoleNothingIsDeleted() {
        roleHeld = false
        val (window, _) = open()
        window.openConversation(2)
        window.hold("The train is 20 minutes late, sorry")
        assertTrue(window.shows("Copy text"))
        assertFalse(window.shows("Delete"))
    }

    private companion object {
        const val SHEET_MILLIS = 400L
    }

    @Test
    fun theFocusedComposerShowsNoFrameInsideItsRoundField() {
        val (window, _) = open()
        window.openConversation(1)
        window.click("composer")
        window.advance(0)
        // The text area's focus ring, with its own corners, inside the round field (#342).
        val area = window.boundsOf("composer")
        val rings = window.renderFrame().ops.filterIsInstance<DrawOp.Shadow>()
            .filter { it.shadow.color.alpha > 0 && it.bounds.bottom > area.y && it.bounds.y < area.bottom && it.bounds.x < area.right }
        assertTrue(rings.isEmpty(), "no focus ring around the composer: $rings")
    }

    @Test
    fun theRoundButtonRecordsWhileEmptyAndSendsOnceThereIsText() {
        var started = 0
        val recorder = object : MessageRecorder {
            override suspend fun start(maxMillis: Long, maxBytes: Long): Boolean { started++; return true }
            override suspend fun stop(): Attachment? = null
            override fun cancel() {}
            override fun discard(attachment: Attachment) {}
        }
        val store = SampleMessages()
        val (window, model) = open(store, recorder)
        window.answerRequests = { r ->
            when (r) {
                is RoleRequest -> roleHeld
                is PermissionRequest -> PermissionAnswer(r.permissions.associateWith { PermissionState.Granted })
                else -> r.fallback
            }
        }
        window.openConversation(2)
        // As in the chat apps: with nothing to send, the one round button beside the field records.
        assertTrue(window.find { it.key == "send" }.isEmpty(), "nothing to send, no send button")
        assertEquals(1, window.find { it.key == "record" }.size, "the round button is the microphone")
        assertTrue(window.find { it.key == "attach" }.isNotEmpty() && window.find { it.key == "attach-file" }.isNotEmpty(),
            "the field holds the buttons for pictures and files")

        window.click("composer")
        window.window.textInput("See you")
        window.advance(0)
        assertTrue(window.find { it.key == "record" }.isEmpty(), "with text, the microphone is gone")
        window.click("send")
        window.advance(0)
        assertEquals(1, store.sent.size, "the round button sent the text")
        assertEquals("", model.draft)

        window.click("record")
        window.advance(0)
        assertEquals(1, started, "empty again, the round button records")
        assertTrue(model.recording)
        model.cancelRecording()
        window.advance(0)
    }
}
