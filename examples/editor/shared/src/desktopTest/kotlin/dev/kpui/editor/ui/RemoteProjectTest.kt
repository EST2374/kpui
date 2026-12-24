package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.lsp.ContentLengthFraming
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.remote.EditorServer
import dev.kpui.editor.model.remote.RemoteException
import dev.kpui.editor.model.remote.RemoteHost
import dev.kpui.editor.model.remote.RemoteProject
import dev.kpui.editor.model.remote.SocketLspTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.OutputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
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
    fun aStrangerCannotFillTheHostsMemory() {
        val port = serve()
        fun strangers(write: (OutputStream) -> Unit) = Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5000
            val sent = runCatching { write(socket.getOutputStream()) }
            // The host hangs up: the end of the stream, or an error since it left bytes unread.
            val ended = runCatching { socket.getInputStream().readAllBytes() }
            assertTrue(ended.exceptionOrNull() !is SocketTimeoutException, "the host still listens")
            sent
        }
        // One message that never ends, a header that never ends, and more messages than anyone needs.
        val piece = ByteArray(64 * 1024) { ' '.code.toByte() }
        val endless = strangers { out ->
            out.write("Content-Length: 2000000000\r\n\r\n".toByteArray())
            repeat(2000) { out.write(piece) }
        }
        assertTrue(endless.isFailure, "128 MB were taken")
        assertTrue(strangers { out -> repeat(2000) { out.write(piece) } }.isFailure)
        strangers { out -> repeat(200_000) { out.write("Content-Length: 2\r\n\r\n{}".toByteArray()) } }
        // Whoever knows the token may send as much as a file needs, both ways.
        val project = connect(port)
        val large = "// a line of a large file\n".repeat(40_000)
        val path = File(folder, "src/Large.kt").path
        val read = scope.async {
            project.fs.write(path, large)
            project.fs.read(path)
        }
        val end = System.currentTimeMillis() + 10_000
        while (!read.isCompleted && System.currentTimeMillis() < end) {
            clock.advance(16)
            Thread.sleep(5)
        }
        assertTrue(read.isCompleted)
        @OptIn(ExperimentalCoroutinesApi::class)
        assertEquals(large, read.getCompleted())
        project.close()
    }

    @Test
    fun aStrangerThatHangsUpAtOnceIsNoErrorOfTheHost() {
        val port = serve()
        val errors = CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> errors += error }
        try {
            repeat(50) {
                Socket("127.0.0.1", port).use { socket ->
                    socket.getInputStream().read()
                    // Closed without a goodbye, so that the refusal finds nobody.
                    socket.setSoLinger(true, 0)
                    socket.getOutputStream().write(ContentLengthFraming.frame("{\"proof\":\"wrong\"}"))
                }
            }
            // By the time a client that knows the token was served, the others were.
            connect(port).close()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        assertEquals(emptyList(), errors.toList())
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
        assertTrue(gone.message.orEmpty().isNotEmpty())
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
