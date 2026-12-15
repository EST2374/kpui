package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.Delivery
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessagePictures
import dev.kpui.examples.apps.messages.MessageRecorder
import dev.kpui.examples.apps.messages.MessagesModel
import dev.kpui.examples.apps.messages.MessagesView
import dev.kpui.examples.apps.messages.MmsNotice
import dev.kpui.examples.apps.messages.SampleMessages
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** S4 of APPS-ROADMAP.md: pictures in messages, group messages, and fetching announced MMS. */
class MessagesMmsTest {
    private var host: HeadlessWindow? = null
    private val dates = SampleDates()
    private var roleHeld = true

    /** A picker that hands over what the test put in [next], and notes what was shown. */
    private class Pictures : MessagePictures {
        var next: List<Attachment> = emptyList()
        val shown = ArrayList<String>()
        var asked = 0

        override suspend fun pick(max: Int): List<Attachment> {
            asked++
            return next.take(max)
        }

        override fun show(key: String) {
            shown += key
        }
    }

    private val pictures = Pictures()

    /** A recorder that hands over what the test put in [next], and notes what it was asked. */
    private class Recorder : MessageRecorder {
        var next: Attachment? = null
        var started = 0
        var stopped = 0
        var cancelled = 0

        override suspend fun start(): Boolean {
            started++
            return true
        }

        override suspend fun stop(): Attachment? {
            stopped++
            return next
        }

        override fun cancel() {
            cancelled++
        }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
    }

    private fun open(store: SampleMessages = SampleMessages(), recorder: Recorder? = null): Pair<HeadlessWindow, MessagesModel> {
        lateinit var window: HeadlessWindow
        val model = MessagesModel(object : PlatformAsker {
            override suspend fun <A> ask(request: PlatformRequest<A>): A = window.window.ask(request)
            override suspend fun openSettings() {}
        }, store, dates, photos = pictures, recorder = recorder)
        window = HeadlessWindow(390, 800, clock = VirtualClock()) { MessagesView(model) }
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
        advance(NAV_SLIDE_MILLIS.toLong())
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
        window.advance(NAV_SLIDE_MILLIS.toLong())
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
}
