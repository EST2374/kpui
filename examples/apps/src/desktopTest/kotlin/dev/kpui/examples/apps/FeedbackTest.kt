package dev.kpui.examples.apps

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.examples.apps.weather.Json
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The apps' feedback button (Feedback.kt, docs/USER-FEEDBACK.md): a report goes to the
 * project's feedback service where there is one, else into a mail, and for who has an account
 * there into an issue on GitHub. None of the first two asks for an account.
 */
class FeedbackTest {
    private val opened = ArrayList<String>()
    private val mailed = ArrayList<String>()
    private val posted = ArrayList<Pair<String, String>>()
    private var host: HeadlessWindow? = null
    private val post = Feedback.post

    @AfterTest
    fun reset() {
        host?.dispose()
        Feedback.open = {}
        Feedback.openMail = null
        Feedback.server = null
        Feedback.post = post
        Feedback.platform = "unknown"
        Feedback.version = "unknown"
    }

    private class Form(val window: HeadlessWindow, val button: FeedbackButton)

    private fun form(app: String = "Notes"): Form {
        Feedback.open = { opened.add(it) }
        Feedback.openMail = { mailed.add(it) }
        Feedback.platform = "Android 17"
        Feedback.version = "0.3.0"
        val button = FeedbackButton(app)
        val window = HeadlessWindow(390, 800, clock = VirtualClock()) { button }
        host = window
        window.renderFrame()
        window.click("feedback")
        window.renderFrame()
        assertTrue(window.shows("Feedback on $app"))
        return Form(window, button)
    }

    private fun HeadlessWindow.settle() {
        advance(0)
        renderFrame()
    }

    @Test
    fun withoutAServiceAReportOpensAsAMailAndNeedsNoAccount() {
        val form = form()
        assertEquals(FeedbackWay.Mail, Feedback.way)
        assertTrue(form.window.shows("your e-mail address."), "who writes a mail is not anonymous")
        assertTrue(form.window.shows("Send by e-mail"))
        form.window.click("feedback-bug")
        form.button.text = "The list jumps when I delete a note.\nIt happens every time."
        form.window.renderFrame()
        form.window.click("feedback-send")
        form.window.renderFrame()
        val address = mailed.single()
        assertTrue(address.startsWith("mailto:${Feedback.MAIL}?subject="), address)
        assertTrue("subject=" + Feedback.encode("[Notes] Bug: The list jumps when I delete a note.") + "&body=" in address, address)
        assertTrue(Feedback.encode("delete a note.\r\nIt happens every time.") in address, "lines end as mail wants them")
        assertTrue(Feedback.encode("kpui: 0.3.0\r\nPlatform: Android 17") in address, "the details go along")
        assertTrue(opened.isEmpty(), "the browser stays out of it")

        // The mail is only written: the form says who sends it, and opens it once more on request.
        assertTrue(form.window.shows("Now press send in your mail app."))
        assertFalse(form.window.shows("Send by e-mail"))
        form.window.click("feedback-again")
        form.window.renderFrame()
        assertEquals(listOf(address, address), mailed)
        form.window.click("feedback-done")
        form.window.renderFrame()
        assertFalse(form.button.open, "the form closes")
        assertEquals("", form.button.text, "emptied for the next one")
    }

    @Test
    fun aWordStillBeingComposedCanBeSent() {
        val form = form()
        form.window.click("feedback-text")
        form.window.renderFrame()
        // As a phone's keyboard does it: the word is composed until a space comes, and none has.
        form.window.window.setComposition("Dunkelmodus")
        form.window.renderFrame()
        assertEquals("Dunkelmodus", form.button.text)
        form.window.click("feedback-send")
        form.window.renderFrame()
        assertTrue(Feedback.encode("[Notes] Wish: Dunkelmodus") in mailed.single(), mailed.toString())
        assertTrue(form.button.mailed)
    }

    @Test
    fun whoHasAnAccountOpensTheReportAsAFilledInIssue() {
        val form = form()
        form.window.click("feedback-bug")
        form.button.text = "The list jumps when I delete a note.\nIt happens every time."
        form.window.renderFrame()
        form.window.click("feedback-github")
        form.window.renderFrame()
        val address = opened.single()
        assertTrue(address.startsWith(Feedback.ISSUES + "?title="))
        assertTrue(Feedback.encode("[Notes] Bug: The list jumps when I delete a note.") in address, address)
        assertTrue(Feedback.encode("Platform: Android 17") in address, "the details go along")
        assertTrue(address.endsWith("&labels=" + Feedback.encode("feedback,bug")))
        assertTrue(mailed.isEmpty())
        assertFalse(form.button.open, "the form closes")
        assertEquals("", form.button.text)
    }

    @Test
    fun withAServiceTheAppSendsTheReportItself() {
        Feedback.server = "https://feedback.example.org/reports"
        Feedback.post = { address, json ->
            posted.add(address to json)
            201
        }
        val form = form("Maps")
        assertEquals(FeedbackWay.Server, Feedback.way)
        // A long text wraps, and `shows` reads a line: its words are looked for in two.
        assertTrue(form.window.shows("It goes straight to the people") && form.window.shows("your name or e-mail"))
        assertTrue(form.window.shows("Send") && !form.window.shows("Send by e-mail"))
        form.button.text = "  Show \"bike lanes\"\ton the map\n"
        form.button.contact = " anna@example.org "
        form.window.renderFrame()
        form.window.click("feedback-send")
        form.window.settle()
        assertEquals(
            "https://feedback.example.org/reports" to
                """{"app":"Maps","kind":"wish","text":"Show \"bike lanes\"\ton the map","kpui":"0.3.0","platform":"Android 17","contact":"anna@example.org"}""",
            posted.single(),
        )
        assertTrue(mailed.isEmpty() && opened.isEmpty(), "no other app is needed")
        assertTrue(form.window.shows("Thank you. Your report has arrived."))
        assertTrue(form.button.open, "the form stays to say so")
        assertEquals("", form.button.text)
        form.window.click("feedback-close")
        form.window.renderFrame()
        assertFalse(form.button.open)

        // Without the details and without a contact the report is the three things asked for.
        assertEquals("""{"app":"Maps","kind":"other","text":"Hi"}""", Feedback.report("Maps", FeedbackKind.Other, "Hi", details = false))
    }

    @Test
    fun whenTheServiceFailsTheSameFormSendsAMail() {
        Feedback.server = "https://feedback.example.org/reports"
        var answer = 503
        Feedback.post = { _, _ -> if (answer == 0) throw IOException("no route") else answer }
        val form = form()
        form.button.text = "Dark mode for the list"
        form.window.renderFrame()
        form.window.click("feedback-send")
        form.window.settle()
        assertEquals("The feedback service answered 503. You can send it by e-mail instead.", form.button.problem)
        assertTrue(form.window.shows("The feedback service answered 503."))
        assertEquals("Dark mode for the list", form.button.text, "what was written stays")
        assertTrue(form.window.shows("Send by e-mail"))
        form.window.click("feedback-send")
        form.window.renderFrame()
        assertTrue(Feedback.encode("Dark mode for the list") in mailed.single())
        assertTrue(form.button.mailed)
        form.window.click("feedback-done")
        form.window.renderFrame()

        // The next report tries the service again; no answer at all and a refusal read differently.
        answer = 0
        form.window.click("feedback")
        form.button.text = "Again"
        form.window.renderFrame()
        form.window.click("feedback-send")
        form.window.settle()
        assertEquals("The feedback service did not answer. You can send it by e-mail instead.", form.button.problem)
        form.window.click("feedback-cancel")
        answer = 429
        form.window.click("feedback")
        form.window.renderFrame()
        form.window.click("feedback-send")
        form.window.settle()
        assertEquals("Too many reports came in just now. You can send it by e-mail instead.", form.button.problem)
    }

    @Test
    fun withoutAMailAppTheAddressAndACopyAreOffered() {
        val form = form()
        Feedback.openMail = { false }
        form.button.text = "The weather is wrong"
        form.window.renderFrame()
        form.window.click("feedback-send")
        form.window.renderFrame()
        assertTrue(form.button.open, "the report is not lost")
        assertEquals("The weather is wrong", form.button.text)
        assertTrue(Feedback.MAIL in form.button.problem.orEmpty(), "where to write to")
        form.window.click("feedback-copy")
        assertEquals("The weather is wrong\n\n---\nApp: Notes\nkpui: 0.3.0\nPlatform: Android 17\n", form.window.window.clipboardText)

        // A host that only knows how to open addresses gets the mail's address as one.
        Feedback.openMail = null
        form.window.click("feedback-send")
        form.window.renderFrame()
        assertTrue(opened.single().startsWith("mailto:"))
        assertTrue(form.button.mailed)
        assertEquals(null, form.button.problem)
    }

    @Test
    fun insultsStayInTheFormWhicheverWayTheReportGoes() {
        Feedback.server = "https://feedback.example.org/reports"
        Feedback.post = { address, json ->
            posted.add(address to json)
            201
        }
        val form = form()
        form.window.click("feedback-text")
        form.window.window.textInput("Ihr Idioten, die Liste springt")
        form.window.renderFrame()
        form.window.click("feedback-send")
        form.window.settle()
        assertTrue(form.window.shows("Please say it without insults or threats:"))
        form.window.click("feedback-github")
        form.window.settle()
        assertTrue(posted.isEmpty() && opened.isEmpty() && mailed.isEmpty(), "nothing leaves the form")
        assertTrue(form.button.open)
        assertEquals("Ihr Idioten, die Liste springt", form.button.text, "nothing written is lost")
        form.window.click("feedback-text")
        form.window.window.textInput("!")
        form.window.renderFrame()
        assertNull(form.button.problem, "the next change takes the message away")
        form.button.text = "Die Liste springt"
        form.window.renderFrame()
        form.window.click("feedback-send")
        form.window.settle()
        assertTrue("Die Liste springt" in posted.single().second)
    }

    @Test
    fun nothingIsSentEmptyOrWithoutDetailsWhenTheyAreLeftOut() {
        Feedback.open = { opened.add(it) }
        Feedback.openMail = { mailed.add(it) }
        val button = FeedbackButton("Clock")
        button.send()
        button.sendToGitHub()
        assertTrue(opened.isEmpty() && mailed.isEmpty(), "an empty report is not sent")
        val address = Feedback.issueAddress("Clock", FeedbackKind.Wish, "A " + "very ".repeat(20) + "long wish", details = false)
        assertFalse("Platform" in address)
        assertTrue(Feedback.encode("…") in address, "a long first line is cut in the title")
        assertFalse("Platform" in Feedback.mailAddress("Clock", FeedbackKind.Wish, "Hi", details = false))
        assertEquals("a%20b%26c%3D%C3%A4", Feedback.encode("a b&c=ä"))
        assertEquals("\"a\\\\b\\\"c\\n\\u0001ä\"", Feedback.quote("a\\b\"c\n\u0001ä"))
        val long = Feedback.report("Clock", FeedbackKind.Bug, "q".repeat(Feedback.TEXT_LIMIT + 50), details = false)
        assertEquals(Feedback.TEXT_LIMIT, long.count { it == 'q' }, "a report has an end")
    }

    /** A report as it arrived at a service on this machine. */
    private class Arrived(val method: String, val path: String, val headers: Map<String, String>, val body: ByteArray)

    @Test
    fun aServiceGetsTheReportAsItsContractSays() = runBlocking {
        val arrived = ArrayList<Arrived>()
        var status = 201
        val service = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        service.createContext("/") { call ->
            val headers = call.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString() }
            arrived.add(Arrived(call.requestMethod, call.requestURI.path, headers, call.requestBody.readBytes()))
            if (status == 302) call.responseHeaders.add("Location", "/elsewhere")
            val answer = """{"issue":7,"url":"https://github.com/EST2374/kpui/issues/7"}""".toByteArray()
            call.sendResponseHeaders(status, answer.size.toLong())
            call.responseBody.use { it.write(answer) }
        }
        service.start()
        try {
            // The backend's route (kpui-backend's api/openapi.yaml, sendFeedback).
            Feedback.server = "http://127.0.0.1:${service.address.port}/api/v1/feedback"
            Feedback.platform = "Android 17 (API 37, SM-S928B)"
            Feedback.version = "0.3.0"
            val text = "Grüße aus Wien 🚋\n\"Straßen\" \\ Namen\u0001"
            assertNull(Feedback.send(Feedback.report("Maps", FeedbackKind.Bug, text, details = true, contact = "anna@example.org\t")))
            val report = arrived.single()
            assertEquals("POST", report.method)
            assertEquals("/api/v1/feedback", report.path)
            assertEquals("application/json; charset=utf-8", report.headers["content-type"])
            assertTrue(report.headers.getValue("user-agent").startsWith("kpui-feedback/1"))
            assertFalse("cookie" in report.headers || "authorization" in report.headers)
            assertEquals(
                mapOf(
                    "app" to "Maps", "kind" to "bug", "text" to text, "kpui" to "0.3.0",
                    "platform" to "Android 17 (API 37, SM-S928B)", "contact" to "anna@example.org",
                ),
                Json.parse(String(report.body, Charsets.UTF_8)),
            )

            // The longest report there is stays within the 128 KB the service reads, also in the
            // characters that take the most room: six for each once escaped.
            for (widest in listOf("語", "\u0001")) {
                assertTrue(Feedback.report("Maps", FeedbackKind.Bug, "a" + widest.repeat(9_000), true, "x".repeat(300)).toByteArray().size < 128 * 1024)
            }

            // What the service answers when it does not take a report, in the sender's words.
            for ((answer, words) in listOf(
                400 to "The feedback service answered 400.",
                404 to "The feedback service answered 404.",
                429 to "Too many reports came in just now.",
                502 to "The feedback service answered 502.",
                302 to "The feedback service answered 302.",
            )) {
                status = answer
                assertEquals(words, Feedback.send(Feedback.report("Maps", FeedbackKind.Wish, "Hi", details = false)))
            }
            assertTrue(arrived.none { it.path == "/elsewhere" }, "a report goes nowhere but to the service")
        } finally {
            service.stop(0)
        }
        assertEquals("The feedback service did not answer.", Feedback.send("{}"))
    }

    @Test
    fun onlyASafeAddressIsAService() {
        assertTrue(Feedback.usableServer("https://feedback.example.org/reports"))
        assertTrue(Feedback.usableServer("http://localhost:8080/feedback"), "to try a service out")
        assertFalse(Feedback.usableServer("http://feedback.example.org/reports"), "a report is not sent in the clear")
        assertFalse(Feedback.usableServer("http://localhost.example.org/reports"), "which is not this machine")
        assertTrue(Feedback.usableServer("http://127.0.0.1"))
        assertFalse(Feedback.usableServer(""))
        assertFalse(Feedback.usableServer(null))
        assertFalse(Feedback.usableServer("https://"))
        Feedback.server = "http://feedback.example.org"
        assertEquals(FeedbackWay.Mail, Feedback.way)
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
