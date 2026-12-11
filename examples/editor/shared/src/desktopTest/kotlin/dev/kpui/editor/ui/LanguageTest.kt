package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.MemoryFs
import dev.kpui.editor.model.lsp.FakeLanguageServer
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.MemoryTransport
import dev.kpui.editor.model.lsp.get
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Stage E3 in the IDE: a language server's problems, hover and declarations, against a server in memory. */
class LanguageTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()
    private val serverScope = CoroutineScope(SupervisorJob() + clock)
    private lateinit var server: FakeLanguageServer
    private val app = "file:///work/kpui/src/main/App.kt"
    private val util = "file:///work/kpui/src/main/Util.kt"

    @BeforeTest
    fun setUp() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    // A server for each IDE: an IDE that is disposed stops its server and ends the connection.
    private fun newServer(): MemoryTransport {
        val (client, end) = MemoryTransport.pair()
        server = FakeLanguageServer(end)
        server.start(serverScope)
        server.answer = { method, params ->
            when (method) {
                "textDocument/hover" -> mapOf("contents" to mapOf("kind" to "markdown", "value" to "```kotlin\nfun twice(x: Int): Int\n```\nDoubles a number."))
                "textDocument/definition" ->
                    if (params["position"]["line"] == 1L) listOf(mapOf("uri" to util, "range" to FakeLanguageServer.range(0, 4, to = 9)))
                    else listOf(mapOf("uri" to app, "range" to FakeLanguageServer.range(0, 4, to = 8)))
                else -> null
            }
        }
        return client
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        serverScope.cancel()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun project() = MemoryFs(
        "/work/kpui/src/main/App.kt" to "fun main() {\n    println(twice(2) + unknown)\n}\n",
        "/work/kpui/src/main/Util.kt" to "fun twice(x: Int) = 2 * x\n",
    )

    private fun ide(installed: Boolean = true): IdeView {
        val transport = newServer()
        return IdeView(project(), "/work/kpui", listOf(LanguageServerSpec("Fake", mapOf(".kt" to "kotlin")) { if (installed) transport else null }))
    }

    private fun open(ide: IdeView, theme: Theme = Theme.light(), scale: Float = 1f): HeadlessWindow {
        val window = HeadlessWindow(1000, 560, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        ide.open("/work/kpui/src/main/App.kt")
        settle(window)
        return window
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    // Lets the coroutines run: the server, listing on the UI thread, reading a file on another one.
    private fun settle(window: HeadlessWindow, millis: Long = 80) {
        repeat((millis / 10).toInt()) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    private fun publishProblems(window: HeadlessWindow) {
        kotlinx.coroutines.runBlocking {
            server.publish(app,
                mapOf("range" to FakeLanguageServer.range(1, 23, to = 30), "severity" to 1, "message" to "Unresolved reference 'unknown'", "source" to "fake"),
                mapOf("range" to FakeLanguageServer.range(0, 4, to = 8), "severity" to 2, "message" to "Function 'main' could be private"),
            )
        }
        settle(window)
    }

    // Where character [index] of the first [piece] of code is (the window reads a row's texts as one line).
    private fun HeadlessWindow.pointIn(piece: String, index: Int): Point {
        val code = boundsOf("code")
        val found = find { it.text?.contains(piece) == true && it.bounds.x > code.x + 20f && it.bounds.y >= code.y }.first()
        val text = found.text!!
        val advance = found.bounds.width / text.length
        return Point(found.bounds.x + advance * (text.indexOf(piece) + index) + 1f, found.bounds.y + found.bounds.height / 2)
    }

    @Test
    fun theFileReachesTheServerAndEveryChangeFollows() {
        val ide = ide()
        val window = open(ide)
        assertEquals(listOf("initialize", "initialized", "textDocument/didOpen"), server.methods.take(3))
        assertTrue(window.shows("fake"), "the status bar names the server")
        val at = window.pointIn("twice", 0)
        window.window.click(at.x, at.y)
        window.window.textInput("2 * ")
        settle(window)
        assertEquals(ide.activeEditor!!.code.document.rope.toString(), server.texts[app])
        ide.close(0)
        settle(window)
        assertEquals("textDocument/didClose", server.methods.last())
    }

    @Test
    fun problemsAreMarkedAndCounted() {
        val ide = ide()
        val window = open(ide)
        publishProblems(window)
        assertTrue(window.shows("1 error"))
        assertTrue(window.shows("1 warning"))
        assertEquals(2, ide.activeEditor!!.code.diagnostics.size)
    }

    @Test
    fun hoverShowsWhatTheServerSaysAndTheProblemThere() {
        val ide = ide()
        val window = open(ide)
        publishProblems(window)
        // In the code, so that keys go there.
        val start = window.pointIn("fun main", 0)
        window.window.click(start.x, start.y)
        val unknown = window.pointIn("unknown", 2)
        window.window.mouseMove(unknown.x, unknown.y)
        settle(window, 200)
        assertFalse(window.shows("Doubles a number."), "not before the pause")
        settle(window, 500)
        assertTrue(window.shows("Unresolved reference 'unknown'"))
        assertTrue(window.shows("Doubles a number."))
        // A key closes the card.
        window.window.keyDown(Keys.Right)
        settle(window)
        assertFalse(window.shows("Doubles a number."))
    }

    @Test
    fun ctrlBOpensTheDeclarationInItsFile() {
        val ide = ide()
        val window = open(ide)
        val at = window.pointIn("twice", 2)
        window.window.click(at.x, at.y)
        window.window.keyDown("b", Modifiers(control = true))
        settle(window, 150)
        assertEquals("/work/kpui/src/main/Util.kt", ide.files.activePath)
        val editor = ide.activeEditor!!
        assertEquals(4, editor.code.document.primary.head, "the caret is at the declared name")
        // Ctrl+click in the same file moves the caret there.
        ide.activate(0)
        settle(window)
        val main = window.pointIn("main", 1)
        window.window.mouseDown(main.x, main.y, modifiers = Modifiers(control = true))
        window.window.mouseUp(main.x, main.y, modifiers = Modifiers(control = true))
        settle(window, 150)
        assertEquals("/work/kpui/src/main/App.kt", ide.files.activePath)
        assertEquals(4, ide.activeEditor!!.code.document.primary.head)
    }

    @Test
    fun aServerThatIsNotInstalledIsNamedInTheStatusBar() {
        val window = open(ide(installed = false))
        assertTrue(window.shows("Fake is not installed"))
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("ide-problems" to Theme.light(), "ide-problems-dark" to Theme.dark())) {
            val ide = ide()
            val window = open(ide, theme, scale = 2f)
            publishProblems(window)
            val unknown = window.pointIn("unknown", 2)
            window.window.mouseMove(unknown.x, unknown.y)
            settle(window, 700)
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "ide-problems.png").length() > 0)
    }
}
