package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.Delivery
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagePictures
import dev.kpui.examples.apps.messages.MessageRecorder
import dev.kpui.examples.apps.messages.MessageStore
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesScreen
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.MmsNotice
import dev.kpui.examples.apps.messages.SampleMessages
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking

/** S4 of APPS-ROADMAP.md: pictures in messages, group messages, and fetching announced MMS. */
class MessagesMmsTest {
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()
    private var roleHeld = true

    /** A picker that hands over what the test put in [next], and notes what was shown. */
    private class Pictures : MessagePictures {
        var next: List<Attachment> = emptyList()
        var nextFiles: List<Attachment> = emptyList()
        val shown = ArrayList<String>()
        var asked = 0

        override suspend fun pick(max: Int): List<Attachment> {
            asked++
            return next.take(max)
        }

        override suspend fun pickFiles(max: Int): List<Attachment> = nextFiles.take(max)

        override fun show(key: String) {
            shown += key
        }
    }

    private val pictures = Pictures()

    /** A recorder that hands over what the test put in [next], and notes what it was asked. */
    private class Recorder : MessageRecorder {
        var next: Attachment? = null
        var started = 0

        /** Whether [start] gets the microphone. */
        var starts = true
        var stopped = 0
        var cancelled = 0
        val discarded = ArrayList<String>()

        /** The limits the last [start] was given. */
        var limits: Pair<Long, Long>? = null

        /** When set, [start] waits for it: the recorder is still starting. */
        var starting: CompletableDeferred<Unit>? = null

        override suspend fun start(maxMillis: Long, maxBytes: Long): Boolean {
            started++
            limits = maxMillis to maxBytes
            starting?.await()
            return starts
        }

        override suspend fun stop(): Attachment? {
            stopped++
            return next
        }

        override fun cancel() {
            cancelled++
        }

        override fun discard(attachment: Attachment) {
            discarded += attachment.key
        }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(store: MessageStore = SampleMessages(), recorder: Recorder? = null, width: Int = 390): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, dates, photos = pictures, recorder = recorder)
        window = HeadlessWindow(width, 800, clock = VirtualClock()) { MessagesView(model) }
        window.answerRequests = { r -> if (r is RoleRequest) roleHeld else r.fallback }
        host = window
        model.resume()
        window.advance(0)
        return window to model
    }

    /** The requests answer granted: the microphone needs no dialog in the test. */
    private fun HeadlessWindow.grantEverything() {
        answerRequests = { r ->
            when (r) {
                is RoleRequest -> roleHeld
                is PermissionRequest -> PermissionAnswer(r.permissions.associateWith { PermissionState.Granted })
                else -> r.fallback
            }
        }
    }

    private fun HeadlessWindow.openConversation(id: Long) {
        click("conversation-$id")
        advance(Nav.SLIDE_MILLIS.toLong())
    }

    @Test
    fun aPickedPictureGoesAsMmsWithTheText() {
        val store = SampleMessages()
        val (window, model) = open(store)
        window.openConversation(2)
        assertTrue(window.shows("Text message"), "a text alone goes as SMS")
        pictures.next = listOf(Attachment("pick:1", "image/jpeg", "IMG_1.jpg"))
        window.click("attach")
        window.advance(0)
        assertEquals(1, model.attachments.size)
        assertTrue(window.find { it.key == "detach-0" }.isNotEmpty(), "the picture shows above the field")
        assertTrue(window.shows("MMS"), "with a picture it is an MMS")

        window.click("composer")
        window.window.textInput("The view from here")
        window.advance(0)
        window.click("send")
        window.advance(0)
        val (id, to) = store.sentMms.single()
        assertEquals(listOf("0170 9876543"), to)
        assertTrue(model.attachments.isEmpty(), "the composer is empty again")
        val sent = model.messages.single { it.id == id }
        assertEquals(listOf(MessagePart.Picture("pick:1"), MessagePart.Text("The view from here")), sent.parts)
        assertTrue(window.shows("Sending…"))
    }

    @Test
    fun aPictureTakenOutAgainLeavesAnSms() {
        val store = SampleMessages()
        val (window, model) = open(store)
        window.openConversation(2)
        pictures.next = listOf(Attachment("pick:1"), Attachment("pick:2"))
        window.click("attach")
        window.advance(0)
        assertEquals(2, model.attachments.size)
        window.click("detach-0")
        window.click("detach-0")
        window.advance(0)
        assertTrue(model.attachments.isEmpty())
        window.click("composer")
        window.window.textInput("Never mind")
        window.advance(0)
        window.click("send")
        window.advance(0)
        assertTrue(store.sentMms.isEmpty())
        assertEquals(1, store.sent.size)
    }

    @Test
    fun picturesStayWithTheirConversation() {
        val (window, model) = open()
        window.openConversation(2)
        pictures.next = listOf(Attachment("pick:1"))
        window.click("attach")
        window.advance(0)
        model.close()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.openConversation(1)
        assertTrue(model.attachments.isEmpty())
    }

    @Test
    fun aGroupGetsItsAnswerAsOneMmsToEveryone() {
        val store = SampleMessages()
        val (window, model) = open(store)
        window.openConversation(3)
        assertTrue(window.find { it.key == "composer" }.isNotEmpty(), "a group can be written to")
        assertTrue(window.shows("MMS"))
        window.click("composer")
        window.window.textInput("I'll bring candles")
        window.advance(0)
        window.click("send")
        window.advance(0)
        val (_, to) = store.sentMms.single()
        assertEquals(listOf("+49 89 12345", "+49 160 5550123", "+39 347 1234567"), to)
        assertTrue(store.sent.size == 1 && model.draft.isEmpty())
    }

    @Test
    fun anAnnouncedMmsIsFetchedByATap() {
        val store = SampleMessages()
        val notice = MmsNotice("0170 9876543", "http://mmsc/1", "T1", size = 48_000, expiry = 3 * 24 * 3600)
        runBlocking { store.storeMmsNotice(notice, SampleDates.DEC_6_2026_NOON) }
        val (window, model) = open(store)
        window.openConversation(2)
        val id = model.messages.last().id
        assertTrue(window.shows("Picture message · 47 KB"))
        assertTrue(window.shows("Tap to download"))
        window.click("fetch-$id")
        window.advance(0)
        assertEquals(listOf(id), store.fetches)
        assertTrue(window.shows("Downloading…"))
        // While it is on its way, it takes no taps, and asking again does nothing.
        assertTrue(window.find { it.key == "fetch-$id" }.isEmpty())
        model.fetch(model.messages.last())
        window.advance(0)
        assertEquals(1, store.fetches.size)

        store.fetched(id, null)
        window.advance(0)
        assertTrue(window.shows("Couldn't download · Tap to try again"))
        window.click("fetch-$id")
        window.advance(0)
        assertEquals(2, store.fetches.size)
        store.fetched(id, listOf(MessagePart.Picture("lake"), MessagePart.Text("Look at this")))
        window.advance(0)
        assertTrue(window.shows("Look at this"))
        assertFalse(window.shows("Downloading…"))
    }

    @Test
    fun anExpiredMmsIsNotAskedFor() {
        val store = SampleMessages()
        // Announced a week ago, kept for three days.
        val notice = MmsNotice("0170 9876543", "http://mmsc/1", "T1", expiry = 3 * 24 * 3600)
        runBlocking { store.storeMmsNotice(notice, SampleDates.DEC_6_2026_NOON - 7 * 24 * 3600_000L) }
        val (window, model) = open(store)
        window.openConversation(2)
        val id = model.messages.first { it.mms }.id
        assertTrue(window.shows("Expired: the network no longer keeps it"))
        assertTrue(window.find { it.key == "fetch-$id" }.isEmpty(), "it takes no taps")
        model.fetch(model.messages.first { it.id == id })
        window.advance(0)
        assertTrue(store.fetches.isEmpty())
    }

    @Test
    fun withoutTheRoleNothingIsFetchedOrSent() {
        roleHeld = false
        val store = SampleMessages()
        runBlocking { store.storeMmsNotice(MmsNotice("0170 9876543", "http://mmsc/1", "T1"), SampleDates.DEC_6_2026_NOON) }
        val (window, model) = open(store)
        window.openConversation(2)
        assertTrue(window.shows("Not fetched yet"))
        assertTrue(window.find { it.key == "fetch-${model.messages.last().id}" }.isEmpty())
        model.fetch(model.messages.last())
        window.advance(0)
        assertTrue(store.fetches.isEmpty())
        assertTrue(window.find { it.key == "attach" }.isEmpty())
    }

    @Test
    fun aTapOnAPictureShowsItWhole() {
        val (window, _) = open()
        window.openConversation(1)
        window.click("picture-lake")
        assertEquals(listOf("lake"), pictures.shown)
    }

    @Test
    fun aRecordedVoiceMessageGoesAsMms() {
        val store = SampleMessages()
        val recorder = Recorder().apply { next = Attachment("rec:1", "audio/mp4", "voice.m4a") }
        val (window, model) = open(store, recorder)
        window.grantEverything()
        window.openConversation(2)
        assertTrue(window.find { it.key == "record" }.isNotEmpty(), "where there is a recorder, there is its button")
        window.click("record")
        window.advance(0)
        assertTrue(model.recording, "it records once the microphone is allowed")
        assertTrue(window.shows("Recording a voice message"))
        window.advance(1000)
        assertEquals(1000, model.recordedMillis, "its time counts with the clock")
        window.click("stop-recording")
        window.advance(0)
        assertFalse(model.recording)
        assertEquals(1, recorder.stopped)
        assertEquals(1, model.attachments.size)
        assertTrue(window.shows("MMS"), "with a recording it is an MMS")
        window.click("send")
        window.advance(0)
        val (id, _) = store.sentMms.single()
        val sent = model.messages.single { it.id == id }
        assertEquals(listOf(MessagePart.Audio("rec:1", "voice.m4a")), sent.parts)
        assertTrue(model.attachments.isEmpty(), "the composer is empty again")
    }

    @Test
    fun aRecordingThrownAwayKeepsNothing() {
        val store = SampleMessages()
        val recorder = Recorder()
        val (window, model) = open(store, recorder)
        window.grantEverything()
        window.openConversation(2)
        window.click("record")
        window.advance(0)
        assertTrue(model.recording)
        window.click("cancel-recording")
        window.advance(0)
        assertFalse(model.recording)
        assertTrue(model.attachments.isEmpty())
        assertEquals(0, recorder.stopped, "nothing was kept")
        assertEquals(1, recorder.cancelled)
        window.click("composer")
        window.window.textInput("In words instead")
        window.advance(0)
        window.click("send")
        window.advance(0)
        assertTrue(store.sentMms.isEmpty(), "a text alone goes as SMS")
    }

    @Test
    fun aVoiceMessageIsNotLostWithoutAsking() {
        val recorder = Recorder().apply { next = Attachment("rec:1", "audio/mp4", "voice.m4a", 30_000) }
        val (window, model) = open(SampleMessages(), recorder)
        window.grantEverything()
        window.openConversation(2)
        window.click("record")
        window.advance(0)
        window.advance(3_000)
        // The cross and the way back both ask, and it goes on recording meanwhile.
        window.click("cancel-recording")
        window.renderFrame()
        assertTrue(window.shows("Delete the voice message?"))
        window.click("confirm-cancel")
        window.advance(500)
        assertTrue(model.recording)
        window.window.back()
        window.renderFrame()
        assertTrue(window.shows("Delete the voice message?"))
        assertTrue(model.recording)
        window.click("confirm-cancel")
        window.advance(500)
        window.click("stop-recording")
        window.advance(0)
        assertEquals(1, model.attachments.size)
        // Recorded and not sent: the cross on it and the way back ask too.
        window.click("detach-0")
        window.renderFrame()
        window.click("confirm-cancel")
        window.advance(500)
        assertEquals(1, model.attachments.size)
        window.window.back()
        window.renderFrame()
        assertTrue(model.nav.top is MessagesScreen.Thread)
        window.click("confirm-action")
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertEquals(MessagesScreen.Conversations, model.nav.top)
    }

    @Test
    fun theListBesideAConversationAsksBeforeAVoiceMessageIsLost() {
        val recorder = Recorder().apply { next = Attachment("rec:1", "audio/mp4", "voice.m4a", 30_000) }
        val (window, model) = open(SampleMessages(), recorder, width = 1280)
        window.grantEverything()
        window.openConversation(2)
        window.click("record")
        window.advance(0)
        window.advance(3_000)
        // Another conversation, and a page that would end the recording.
        window.click("conversation-1")
        window.renderFrame()
        assertTrue(window.shows("Delete the voice message?"))
        window.click("confirm-cancel")
        window.advance(500)
        window.click("list-menu")
        window.advance(500)
        window.clickText("Archived")
        window.renderFrame()
        assertTrue(window.shows("Delete the voice message?"))
        window.click("confirm-cancel")
        window.advance(500)
        assertTrue(model.recording)
        // Its own row leaves nothing.
        window.click("conversation-2")
        window.advance(500)
        assertFalse(window.shows("Delete the voice message?"))
        assertTrue(model.recording)
        window.click("conversation-1")
        window.renderFrame()
        window.click("confirm-action")
        window.advance(500)
        assertEquals(MessagesScreen.Thread(1), model.nav.top)
        assertFalse(model.recording)
        assertFalse(model.holdsVoiceMessage)
    }

    @Test
    fun aRecordingStopsByItselfAtTheLengthOneMessageTakes() {
        val store = SampleMessages()
        val recorder = Recorder().apply { next = Attachment("rec:1", "audio/mp4", "voice.m4a") }
        val (window, model) = open(store, recorder)
        window.grantEverything()
        window.openConversation(2)
        window.click("record")
        window.advance(0)
        window.advance(3 * 60_000L)
        assertFalse(model.recording, "three minutes are all one message takes")
        window.advance(0)
        assertEquals(1, model.attachments.size)
    }

    @Test
    fun aDeliveredMmsSaysSoUnderItsBubble() {
        val store = SampleMessages()
        // Conversation 2 has no picture message of its own; this one arrives sent, without a report yet.
        store.receive(
            2, Message("m9", listOf(MessagePart.Text("I'll bring candles")), SampleDates.DEC_6_2026_NOON - 500, outgoing = true, mms = true, delivery = Delivery.Sent),
        )
        val (window, model) = open(store)
        window.openConversation(2)
        assertTrue(window.shows("· MMS"), "while no report came, it is only an MMS")
        assertFalse(window.shows("· MMS · Delivered"))
        store.report("m9", Delivery.Delivered)
        window.advance(0)
        assertTrue(window.shows("· MMS · Delivered"))
    }

    @Test
    fun aVideoOfAnMmsShowsAndOpensInTheViewer() {
        val store = SampleMessages()
        store.receive(
            1, Message("v1", listOf(MessagePart.Video("vid", "clip.mp4", 5_000)), SampleDates.DEC_6_2026_NOON - 1000, outgoing = false, mms = true),
        )
        val (window, _) = open(store)
        window.openConversation(1)
        assertTrue(window.find { it.key == "video-vid" }.isNotEmpty(), "the video shows in its bubble")
        window.click("video-vid")
        assertEquals(listOf("vid"), pictures.shown, "a tap plays it in the viewer")
    }

    // A recording, made and handed over, in the composer of the open conversation.
    private fun HeadlessWindow.record(model: MessagesModel) {
        click("record")
        advance(0)
        assertTrue(model.recording)
        advance(1000)
        click("stop-recording")
        advance(0)
    }

    @Test
    fun aFileIsAttachedFromTheFilePicker() {
        val store = SampleMessages()
        val (window, model) = open(store)
        window.openConversation(2)
        pictures.nextFiles = listOf(Attachment("file:1", "application/pdf", "plan.pdf", 40_000))
        window.click("attach-file")
        window.advance(0)
        assertEquals(listOf("file:1"), model.attachments.map { it.key }, "the file picker's file is attached")
        window.click("send")
        window.advance(0)
        val (id, _) = store.sentMms.single()
        assertEquals(listOf(MessagePart.File("Attachment", "plan.pdf")), model.messages.single { it.id == id }.parts)
    }

    @Test
    fun aRecordingEndsWhenItsConversationCloses() {
        val recorder = Recorder().apply { next = Attachment("rec:1", "audio/mp4", "voice.m4a") }
        val (window, model) = open(SampleMessages(), recorder)
        window.grantEverything()
        window.openConversation(2)
        window.click("record")
        window.advance(0)
        assertTrue(model.recording)
        model.close()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertFalse(model.recording, "leaving the conversation throws the recording away")
        assertEquals(1, recorder.cancelled)
        // Another conversation opened straight from a notification does the same.
        window.openConversation(2)
        window.click("record")
        window.advance(0)
        assertTrue(model.recording)
        model.openConversation(1L)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertFalse(model.recording)
        assertEquals(2, recorder.cancelled)
        assertEquals(0, recorder.stopped, "nothing was handed over")
        assertTrue(model.attachments.isEmpty())
    }

    @Test
    fun aDoubleTapStartsOneRecording() {
        val recorder = Recorder()
        val (window, model) = open(SampleMessages(), recorder)
        window.grantEverything()
        window.openConversation(2)
        // The recorder takes a moment to start, as the microphone's dialog does on a phone.
        recorder.starting = CompletableDeferred()
        window.click("record")
        window.advance(0)
        assertEquals(1, recorder.started)
        assertFalse(model.recording)
        window.click("record")
        window.advance(0)
        assertEquals(1, recorder.started, "a second tap while it starts starts no second recorder")
        recorder.starting!!.complete(Unit)
        window.advance(0)
        assertTrue(model.recording)
        window.click("cancel-recording")
        window.advance(0)
        assertEquals(1, recorder.cancelled)
        // Its conversation closed while the recorder started: it gives the microphone back.
        recorder.starting = CompletableDeferred()
        window.click("record")
        window.advance(0)
        assertEquals(2, recorder.started)
        model.close()
        window.advance(0)
        recorder.starting!!.complete(Unit)
        window.advance(Nav.SLIDE_MILLIS.toLong())
        assertFalse(model.recording)
        assertEquals(2, recorder.cancelled, "the recording that started after its conversation closed is let go")
    }

    @Test
    fun recordingsAreDeletedOnceSentOrTakenOut() {
        val store = SampleMessages()
        val recorder = Recorder().apply { next = Attachment("rec:1", "audio/mp4", "voice.m4a", 30_000) }
        val (window, model) = open(store, recorder)
        window.grantEverything()
        window.openConversation(2)
        window.record(model)
        window.click("send")
        window.advance(0)
        assertEquals(1, store.sentMms.size)
        assertEquals(listOf("rec:1"), recorder.discarded, "a sent recording's file goes")

        recorder.next = Attachment("rec:2", "audio/mp4", "voice.m4a", 30_000)
        window.record(model)
        window.click("detach-0")
        window.renderFrame()
        window.click("confirm-action")
        window.advance(0)
        assertEquals(listOf("rec:1", "rec:2"), recorder.discarded, "so does one taken out")

        recorder.next = Attachment("rec:3", "audio/mp4", "voice.m4a", 30_000)
        window.record(model)
        model.close()
        window.advance(Nav.SLIDE_MILLIS.toLong())
        window.openConversation(1)
        assertEquals(listOf("rec:1", "rec:2", "rec:3"), recorder.discarded, "and one left in a conversation the user left")
    }

    @Test
    fun anAttachmentTooLargeForAnMmsIsRefusedWithAWord() {
        val store = SampleMessages()
        val (window, model) = open(store)
        window.openConversation(2)
        pictures.next = listOf(Attachment("pick:video", "video/mp4", "holiday.mp4", 40_000_000))
        window.click("attach")
        window.advance(0)
        assertTrue(model.attachments.isEmpty(), "a video of 40 MB does not go into an MMS")
        // The window finds a text by its lines, and the notice takes two.
        assertTrue(window.shows("“holiday.mp4” is too large for a picture message"))
        assertEquals("“holiday.mp4” is too large for a picture message, which takes at most 300 KB.", model.notice)
        window.click("dismiss-notice")
        window.advance(0)
        assertFalse(window.shows("too large"))
        // Pictures are shrunk to fit, whatever their size.
        pictures.next = listOf(Attachment("pick:1", "image/jpeg", "IMG_1.jpg", 9_000_000))
        window.click("attach")
        window.advance(0)
        assertEquals(1, model.attachments.size)
    }

    @Test
    fun aMessageTheStoreCannotSendComesBackToTheComposer() {
        val store = SampleMessages()
        // The picker did not say how large the video is; the store finds out as it reads it.
        val read = Attachment("file:big", "video/mp4", "long.mp4", 5_000_000)
        val reading = object : MessageStore by store {
            override suspend fun sendMms(thread: Long, to: List<String>, text: String, attachments: List<Attachment>) =
                store.sendMms(thread, to, text, attachments.map { if (it.key == read.key) read else it })
        }
        val (window, model) = open(reading)
        window.openConversation(2)
        pictures.nextFiles = listOf(Attachment("file:big", "video/mp4", "long.mp4"))
        window.click("attach-file")
        window.advance(0)
        assertEquals(1, model.attachments.size, "a size nobody said is let in")
        window.click("composer")
        window.window.textInput("Watch this")
        window.advance(0)
        window.click("send")
        window.advance(0)
        assertTrue(store.sentMms.isEmpty(), "nothing went without the video")
        assertEquals("Watch this", model.draft, "the text is back in the composer")
        assertEquals(listOf("file:big"), model.attachments.map { it.key }, "and so is the video, to be taken out")
        assertTrue(window.shows("“long.mp4” is too large for a picture message"))
    }

    @Test
    fun aRecordingLastsAsLongAsTheMessageHasRoom() {
        val store = SampleMessages()
        val recorder = Recorder().apply { next = Attachment("rec:1", "audio/mp4", "voice.m4a") }
        val (window, model) = open(store, recorder)
        window.grantEverything()
        window.openConversation(2)
        window.click("record")
        window.advance(0)
        val (millis, bytes) = recorder.limits!!
        // 300 KB less the message's own 8 KB, at 3000 bytes a second: a minute and a half.
        assertEquals(300 * 1024 - 8 * 1024L, bytes)
        assertTrue(millis in 90_000..100_000, "$millis")
        assertEquals(millis, model.recordLimitMillis)
        assertTrue(window.shows("/ 1:40"), "the bar says how long it may run")
        window.advance(millis)
        assertFalse(model.recording, "it stops where the message is full")
        // With a large file already in the composer, a recording has less room.
        window.click("detach-0")
        window.renderFrame()
        window.click("confirm-action")
        window.advance(500)
        pictures.nextFiles = listOf(Attachment("file:1", "application/pdf", "plan.pdf", 290_000))
        window.click("attach-file")
        window.advance(0)
        window.click("record")
        window.advance(0)
        assertFalse(model.recording, "no room for five seconds")
        assertTrue(window.shows("No room is left in this message for a voice message."))
    }

    @Test
    fun aRecordingThatCannotBeSaysWhy() {
        val recorder = Recorder()
        val (window, model) = open(recorder = recorder)
        window.openConversation(2)
        fun answer(state: PermissionState) {
            window.answerRequests = { r ->
                if (r is PermissionRequest) PermissionAnswer(r.permissions.associateWith { state }) else roleHeld
            }
        }
        fun tapped(): String? {
            window.click("record")
            window.advance(0)
            assertFalse(model.recording)
            return model.notice
        }
        answer(PermissionState.Denied)
        assertEquals("A voice message needs the microphone. Tap it again and allow it.", tapped())
        // Android shows no question any more.
        answer(PermissionState.DeniedForGood)
        assertEquals("A voice message needs the microphone. Allow it for this app in the phone's settings.", tapped())
        assertTrue(window.shows("A voice message needs the microphone."))
        assertEquals(0, recorder.started)
        answer(PermissionState.Granted)
        recorder.starts = false
        assertEquals("The microphone did not start. Another app may be using it, a call for example.", tapped())
        // It ran, but gave nothing.
        recorder.starts = true
        window.record(model)
        assertEquals("Nothing was recorded. Try again, and speak a little longer.", model.notice)
        assertTrue(model.attachments.isEmpty())
    }
}
