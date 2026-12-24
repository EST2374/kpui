package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.remote.EditorServer
import dev.kpui.editor.model.remote.RemoteException
import dev.kpui.editor.model.remote.RemoteHost
import dev.kpui.editor.model.remote.RemoteProject
import dev.kpui.editor.model.remote.SocketLspTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** EM4: the IDE on a phone, with a project that lives on a desktop, over a real TCP connection. */
class RemoteProjectTest {
    private val clock = VirtualClock().also {
        // The files' messages are read on the UI thread, as in the editor: this test's clock.
        Kpui.uiDispatcher = it
    }
    private val folder: File = Files.createTempDirectory("kpui-remote").toFile()
    private val scope = CoroutineScope(Kpui.uiDispatcher + SupervisorJob())
    private var server: EditorServer? = null
    private var window: HeadlessWindow? = null

    @AfterTest
    fun cleanUp() {
        window?.dispose()
        scope.cancel()
        server?.close()
        folder.deleteRecursively()
    }

    private fun serve(servers: List<LanguageServerSpec> = emptyList()): Int {
        File(folder, "src").mkdirs()
        File(folder, "src/App.kt").writeText("fun main() {\n    println(\"Hello\")\n}\n")
        File(folder, "README.md").writeText("# App\n")
        val host = RemoteHost(folder.path, NioProjectFs, TOKEN, servers, EditorServer::secureBytes)
        return EditorServer(host, requestedPort = 0).start().also { server = it }.port
    }

    private fun connect(port: Int, token: String = TOKEN): RemoteProject = runBlocking {
        RemoteProject.connect({ SocketLspTransport("127.0.0.1", port) }, token, scope)
    }

    // Frames until [done], with time for the network in between; at most five seconds.
    private fun HeadlessWindow.until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "Waited in vain for $what" }
            this@RemoteProjectTest.clock.advance(16)
            renderFrame()
            Thread.sleep(5)
        }
    }

    @Test
    fun aPhoneEditsAProjectOnTheDesktopOverTheNetwork() {
        val project = connect(serve())
        assertEquals(folder.path, project.root)
        val ide = IdeView(project.fs, project.root, project.servers)
        val shown = HeadlessWindow(412, 892, clock = clock) { ide }.also { window = it }
        shown.until("the project's tree") { ide.tree.rows.any { it.entry.name == "src" } }
        val app = File(folder, "src/App.kt").path
        ide.open(app)
        shown.until("the file") { shown.shows("println") }
        val document = ide.editorOf(app)!!.code.document
        document.setCaret(0)
        document.type("// ")
        ide.saveAll()
        shown.until("the file on the desktop") { File(app).readText().startsWith("// fun main") }
        project.close()
    }

    @Test
    fun aPhoneSeesWhatChangedOnTheDesktopSinceTheLastCommit() {
        fun run(command: String) {
            val process = ProcessBuilder("sh", "-c", "export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null; $command")
                .directory(folder).redirectErrorStream(true).start()
            val said = process.inputStream.bufferedReader().readText()
            assertEquals(0, process.waitFor(), "$command: $said")
        }
        val port = serve()
        run("git init -q -b main && git config user.name T && git config user.email t@example.org && git add . && git commit -q -m first")
        val app = File(folder, "src/App.kt")
        app.writeText("fun main() {\n    println(\"Hello, phone\")\n    println()\n}\n")
        val project = connect(port)
        val ide = IdeView(project.fs, project.root, project.servers)
        val out = File("build/editor").apply { mkdirs() }
        val shown = HeadlessWindow(412, 892, scale = 2f, clock = clock) { Themed(Theme.light(), ide) }.also { window = it }
        ide.open(app.path)
        shown.until("the mark") { shown.find { it.key == "change-1" }.isNotEmpty() }
        shown.click("change-1")
        shown.until("the old line") { shown.shows("    println(\"Hello\")") }
        val card = shown.boundsOf("change")
        assertTrue(card.x >= 0f && card.right <= 412f, "$card")
        repeat(20) { clock.advance(16); shown.renderFrame() }
        shown.screenshot(File(out, "git-phone.png"))
        // A commit on the desktop reaches the phone by itself.
        run("git commit -q -a -m second && git switch -q -c feat/phone")
        shown.until("the commit") { ide.gitStatus?.branch == "feat/phone" && ide.editorOf(app.path)!!.code.lineChanges().isEmpty() }
        project.close()
    }

    @Test
    fun aWrongTokenSaysSo() {
        val port = serve()
        val refused = assertFailsWith<RemoteException> { connect(port, "wrong") }
        assertEquals("Wrong token", refused.message)
        server?.close()
        val gone = assertFailsWith<RemoteException> { connect(port) }
        assertEquals("127.0.0.1 is there, but no editor answers at port $port. Is it running with --serve?", gone.message)
        assertEquals("70000 is no port: they go from 1 to 65535.", assertFailsWith<RemoteException> { connect(70000) }.message)
    }

    @Test
    fun aFailedConnectionIsSaidInWords() {
        // As Android's messages read.
        fun words(failure: Exception) = SocketLspTransport.unreachable(failure, "pc", 7341)
        val refused = java.net.ConnectException("failed to connect to /192.168.1.5 (port 7341) from /192.168.1.7 (port 40000) after 10000ms: isConnected failed: ECONNREFUSED (Connection refused)")
        assertEquals("pc is there, but no editor answers at port 7341. Is it running with --serve?", words(refused))
        assertEquals("pc cannot be reached. Is this device in the same network?", words(java.net.ConnectException("failed to connect to pc: connect failed: ENETUNREACH (Network is unreachable)")))
        assertEquals("pc cannot be reached. Is this device in the same network?", words(java.net.NoRouteToHostException("No route to host")))
        assertEquals("pc does not answer. Is it on, and in the same network?", words(java.net.SocketTimeoutException("failed to connect to /192.168.1.5 after 10000ms")))
        assertEquals("No computer called \"pc\" was found. Check the address.", words(java.net.UnknownHostException("Unable to resolve host")))
    }

    @Test
    fun aLanguageServerOnTheDesktopAnswersThePhone() {
        val upper = LanguageServerSpec("Upper", mapOf(".kt" to "kotlin")) { Upper() }
        val project = connect(serve(listOf(upper)))
        val transport = project.servers.single().connect(project.root)!!
        runBlocking {
            transport.send("hello")
            assertEquals("HELLO", transport.receive())
        }
        transport.close()
        project.close()
    }

    @Test
    fun theFormSaysWhyAComputerRefusedAndOpensTheProjectWhenItAccepts() {
        val port = serve()
        val opened = ArrayList<RemoteProject>()
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("phone-connect" to Theme.light(), "phone-connect-dark" to Theme.dark())) {
            val form = ConnectView("127.0.0.1:$port", "wrong", { address, token ->
                val (host, at) = address.split(':')
                opened += RemoteProject.connect({ SocketLspTransport(host, at.toInt()) }, token, scope)
            }, cancel = {})
            val shown = HeadlessWindow(412, 892, scale = 2f, clock = clock) { Themed(theme, form) }.also { window = it }
            shown.renderFrame()
            shown.clickText("Connect")
            shown.until("the refusal") { shown.shows("Wrong token") }
            shown.screenshot(File(out, "$name.png"))
            form.token = TOKEN
            shown.renderFrame()
            shown.clickText("Connect")
            shown.until("the project") { opened.size == (if (name == "phone-connect") 1 else 2) }
            shown.dispose()
            window = null
        }
        assertEquals(folder.path, opened.first().root)
        for (project in opened) project.close()
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    // A language server that answers each message in capitals.
    private class Upper : LspTransport {
        private val queue = Channel<String>(Channel.UNLIMITED)

        override suspend fun send(message: String) {
            queue.send(message.uppercase())
        }

        override suspend fun receive(): String? = queue.receiveCatching().getOrNull()

        override fun close() {
            queue.close()
        }
    }

    private companion object {
        const val TOKEN = "k7m3pq9xw2"
    }
}
