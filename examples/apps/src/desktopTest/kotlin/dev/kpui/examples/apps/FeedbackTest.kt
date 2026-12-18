package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The apps' feedback button (Feedback.kt). */
class FeedbackTest {
    private val opened = ArrayList<String>()
    private var host: HeadlessWindow? = null

    @AfterTest
    fun reset() {
        host?.dispose()
        Feedback.open = {}
        Feedback.platform = "unknown"
    }

    @Test
    fun aReportOpensAsAFilledInIssue() {
        Feedback.open = { opened.add(it) }
        Feedback.platform = "Android 17"
        val button = FeedbackButton("Notes")
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { button }
        host = window
        window.renderFrame()
        window.click("feedback")
        window.renderFrame()
        assertTrue(window.shows("Feedback on Notes"))
        window.click("feedback-bug")
        window.renderFrame()
        button.text = "The list jumps when I delete a note.\nIt happens every time."
        window.renderFrame()
        window.click("feedback-send")
        window.renderFrame()
        val address = opened.single()
        assertTrue(address.startsWith(Feedback.ISSUES + "?title="))
        assertTrue(Feedback.encode("[Notes] Bug: The list jumps when I delete a note.") in address, address)
        assertTrue(Feedback.encode("Platform: Android 17") in address, "the details go along")
        assertTrue(address.endsWith("&labels=" + Feedback.encode("feedback,bug")))
        assertFalse(button.open, "the form closes")
        assertEquals("", button.text, "emptied for the next one")
    }

    @Test
    fun nothingIsSentEmptyOrWithoutDetailsWhenTheyAreLeftOut() {
        Feedback.open = { opened.add(it) }
        val button = FeedbackButton("Clock")
        button.send()
        assertTrue(opened.isEmpty(), "an empty report is not sent")
        val address = Feedback.issueAddress("Clock", FeedbackKind.Wish, "A " + "very ".repeat(20) + "long wish", details = false)
        assertFalse("Platform" in address)
        assertTrue(Feedback.encode("…") in address, "a long first line is cut in the title")
        assertEquals("a%20b%26c%3D%C3%A4", Feedback.encode("a b&c=ä"))
    }

    @Test
    fun everyAppHasTheButton() {
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) {
            dev.kpui.examples.apps.notes.NotesView(dev.kpui.examples.apps.notes.NotesModel())
        }
        host = window
        window.renderFrame()
        assertTrue(window.window.boundsOf("feedback").width > 0f)
    }
}
