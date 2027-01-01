package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitApply
import dev.kpui.editor.model.GitBranch
import dev.kpui.editor.model.GitCommit
import dev.kpui.editor.model.GitExchange
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.RewritePlan
import dev.kpui.editor.model.RewriteStep
import dev.kpui.editor.model.lsp.ContentLengthFraming
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.LspException
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.remote.EditorServer
import dev.kpui.editor.model.remote.Patience
import dev.kpui.editor.model.remote.RemoteException
import dev.kpui.editor.model.remote.RemoteHost
import dev.kpui.editor.model.remote.RemoteProject
import dev.kpui.editor.model.remote.SocketLspTransport
import dev.kpui.editor.model.sh
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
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
        val host = RemoteHost(folder.invariantSeparatorsPath, NioProjectFs, TOKEN, servers, EditorServer::secureBytes)
        return EditorServer(host, requestedPort = 0).start().also { server = it }.port
    }

    private fun connect(port: Int, token: String = TOKEN): RemoteProject = runBlocking {
        RemoteProject.connect({ SocketLspTransport("127.0.0.1", port) }, token, scope, EditorServer::secureBytes)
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
        assertEquals(folder.invariantSeparatorsPath, project.root)
        val ide = IdeView(project.fs, project.root, project.servers)
        val shown = HeadlessWindow(412, 892, clock = clock) { ide }.also { window = it }
        shown.until("the project's tree") { ide.tree.rows.any { it.entry.name == "src" } }
        val app = File(folder, "src/App.kt").invariantSeparatorsPath
        ide.open(app)
        shown.until("the file") { shown.shows("println") }
        val document = ide.editorOf(app)!!.code.document
        document.setCaret(0)
        document.type("// ")
        ide.saveAll()
        shown.until("the file on the desktop") { File(app).readText().startsWith("// fun main") }
        project.close()
    }

    private fun run(command: String) {
        // Long ago, or "1 second ago" becomes two between two questions.
        val dates = "GIT_AUTHOR_DATE='2020-01-02 03:04:05 +0100' GIT_COMMITTER_DATE='2020-01-02 03:04:05 +0100'"
        sh(folder, "export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null $dates; $command")
    }

    // Waits for what a request in the UI's scope answers, whose clock this moves.
    private fun <T> answer(ask: suspend () -> T): T {
        val answer = scope.async { ask() }
        val end = System.currentTimeMillis() + 5000
        while (!answer.isCompleted) {
            check(System.currentTimeMillis() < end) { "No answer" }
            clock.advance(16)
            Thread.sleep(2)
        }
        return runBlocking { answer.await() }
    }

    @Test
    fun gitSaysThePhoneWhatItSaysTheDesktop() {
        val port = serve()
        run("git init -q -b main && git config user.name T && git config user.email t@example.org && git config commit.gpgsign false && git config core.autocrlf false && git add . && git commit -q -m first")
        run("printf 'fun main() {\\n    println(1)\\n}\\n' > src/App.kt && git mv README.md 'Read ü.md' && git commit -q -a -m 'second one' -m 'With a body' && git tag v1 && git branch side")
        run("git init -q --bare .git/far && git remote add origin .git/far && git push -q -u origin main && git commit -q --allow-empty -m third && echo x > New.kt && echo '// x' >> src/App.kt")
        val project = connect(port)
        val far = project.fs.git!!
        val near = NioProjectFs.git
        val root = folder.invariantSeparatorsPath
        val app = "$root/src/App.kt"
        assertTrue(far.commits)
        assertEquals(1 to "origin", answer { far.files(root) }!!.let { it.ahead to it.remote })
        val status = answer { near.files(root) }!!
        // Each question gets the same answer from both. A commit made just now is a second older when the second one is asked.
        val age = Regex("\\d+ seconds? ago")
        fun <T> same(what: String, ask: suspend (Git) -> T): T =
            answer { ask(near) }.also { assertEquals(it.toString().replace(age, "now"), answer { ask(far) }.toString().replace(age, "now"), what) }
        same("status") { it.status(root) }
        same("files") { it.files(root) }
        same("committed") { it.committed(app, status) }
        same("branches") { it.branches(root) }
        val commits = same("log") { it.log(root, 10) }
        assertEquals(listOf("third", "second one", "first"), commits.map { it.subject })
        same("page") { it.log(root, 1, skip = 1) }
        same("search") { it.log(root, 10, search = "SECOND") }
        assertEquals(listOf("$root/Read ü.md", "$root/README.md"), same("history") { it.log(root, 10, path = "$root/Read ü.md") }.map { it.path })
        for (commit in commits) same("changes of ${commit.subject}") { it.changes(root, commit) }
        same("text") { it.textAt(root, app, commits[2].id) }
        same("bytes") { git -> git.bytesAt(root, app, commits[2].id)!!.toList() }
        same("committed bytes") { git -> git.committedBytes("$root/Read ü.md", status)!!.toList() }
        assertNull(answer { far.bytesAt(root, "$root/New.kt", commits[2].id) })
        assertFailsWith<LspException> { answer { far.bytesAt(root, app, "--batch") } }
        assertEquals(3, same("authors") { it.annotate(root, app, status) }!!.size)
        same("message") { it.lastMessage(root) }

        // And what the phone tells it to do is done, also with a part of a file.
        val whole = File(app).readText()
        assertNull(answer { far.commit(root, listOf(app), status, "A part", parts = mapOf(app to "// first\n" + whole)) })
        assertEquals("// first\n" + whole, answer { near.committed(app, near.files(root)!!) })
        assertEquals(whole, File(app).readText())
        assertTrue(answer { far.commit(root, listOf(app), status, "Late", parts = mapOf(app to "x\n")) }.orEmpty().startsWith("There is another commit since"))
        assertFailsWith<LspException> { answer { far.commit(root, listOf(app), status, "no", parts = mapOf("/etc/passwd" to "x")) } }
        assertNull(answer { far.commit(root, listOf(app, "$root/New.kt"), status, "From the phone") })
        assertEquals("From the phone", answer { near.lastMessage(root) })
        assertEquals(emptyMap(), answer { near.status(root) }!!.changes)
        assertNull(answer { far.exchange(root, GitExchange.Push) })
        assertEquals(0, answer { near.files(root) }!!.ahead)
        File(app).writeText("other\n")
        assertNull(answer { far.rollback(root, app, answer { far.files(root) }!!) })
        assertTrue(File(app).readText().startsWith("fun main"))
        assertNull(answer { far.createBranch(root, "feat/phone") })
        assertNull(answer { far.switch(root, GitBranch("side")) })
        assertEquals("side", answer { near.status(root) }!!.branch)
        assertTrue(answer { far.createBranch(root, "main") }.orEmpty().contains("already exists"))
        // Nothing that is no branch, no commit or no file of the project gets as far as Git.
        assertEquals("There is no branch --orphan any more", answer { far.switch(root, GitBranch("--orphan")) })
        assertEquals("'-f' is not a valid branch name", answer { far.createBranch(root, "-f") })
        assertFailsWith<LspException> { answer { far.textAt(root, app, "--batch") } }
        assertFailsWith<LspException> { answer { far.changes(root, GitCommit("--output=x")) } }
        assertFailsWith<LspException> { answer { far.commit(root, listOf("/etc/passwd"), status, "no") } }
        assertFailsWith<LspException> { answer { far.log(root, 1, path = "$root/../x") } }
        // A merge that the phone does not know of is not committed by it.
        run("echo a > src/App.kt && git commit -q -a -m a && git switch -q main && echo b > src/App.kt && git commit -q -a -m b && ! git merge -q side > /dev/null 2>&1")
        assertTrue(answer { far.commit(root, listOf(app), status, "no merge") }.orEmpty().startsWith("A merge was started"))
        assertNull(answer { far.abortMerge(root) })
        // Its own stops at the same place, for the phone to go on with.
        assertTrue(answer { far.merge(root, GitBranch("side")) }.orEmpty().contains("App.kt"))
        assertTrue(answer { far.files(root) }!!.merging)
        assertNull(answer { far.abortMerge(root) })
        // Put away from the phone, new files too, and looked at and brought back there.
        File(app).writeText("half\n")
        File(root, "Half.kt").writeText("new\n")
        assertNull(answer { far.stash(root, listOf(app, "$root/Half.kt"), answer { far.files(root) }!!, "Half done") })
        assertEquals(emptyMap(), answer { near.files(root) }!!.changes)
        val away = same("the stashes") { it.stashes(root) }.single()
        assertEquals("Half done" to "main", away.message to away.branch)
        assertEquals(setOf("Half.kt", "App.kt"), same("its files") { away.files(it, root) }.map { it.path.substringAfterLast('/') }.toSet())
        assertEquals(listOf("half\n", "new\n"), same("its texts") { git -> away.files(git, root).map { away.after(git, root, it) } })
        assertFailsWith<LspException> { answer { far.dropStash(root, away.copy(id = "--all")) } }
        assertFailsWith<LspException> { answer { far.stash(root, listOf("/etc/passwd"), answer { far.files(root) }!!, "") } }
        assertNull(answer { far.unstash(root, away) })
        assertEquals("half\n" to true, File(app).readText() to File(root, "Half.kt").exists())
        assertEquals("The stash is not there any more", answer { far.dropStash(root, away) })
        run("git checkout -q -- . && rm Half.kt")
        // The last commit gets another message.
        val last = same("the last ones") { it.log(root, 2) }
        val unpushed = same("what is not pushed") { it.unpushed(root) }
        assertTrue(unpushed > 0)
        assertFailsWith<LspException> { answer { far.rewrite(root, last[1].id, listOf(RewriteStep("--root"))) } }
        assertFailsWith<LspException> { answer { far.rewrite(root, "--exec=x", listOf(RewriteStep(last[0].id))) } }
        val plan = RewritePlan(last).say(0, "b, said from the phone")
        assertNull(answer { far.rewrite(root, plan.onto, plan.steps) })
        assertEquals(listOf("b, said from the phone", last[1].subject), same("the new ones") { it.log(root, 2) }.map { it.subject })
        assertEquals("There are other commits now. Look at them again.", answer { far.rewrite(root, plan.onto, plan.steps) })
        run("git reset -q --hard ${last[0].id}")
        // What another branch has, a commit of it brought over, and one taken back.
        val side = GitBranch("side")
        val theirs = same("the other branch") { it.log(root, 9, branch = side, onlyNew = true) }
        assertEquals(1, theirs.size)
        assertEquals(theirs, same("all of it") { it.log(root, 9, branch = side) }.take(1))
        assertTrue(theirs[0] in same("all branches") { it.log(root, 99, everywhere = true) })
        assertEquals(false, same("whether it is here") { it.has(root, theirs[0]) })
        val seen = answer { far.files(root) }!!
        assertTrue(answer { far.apply(root, theirs[0], GitApply.CherryPick) }.orEmpty().contains("App.kt"))
        assertEquals(GitApply.CherryPick, same("what waits") { it.files(root) }!!.applying)
        assertTrue(answer { far.commit(root, listOf(app), seen, "no commit") }.orEmpty().startsWith("A cherry-pick was started"))
        assertTrue(answer { far.stash(root, listOf(app), seen, "") }.orEmpty().startsWith("A cherry-pick was started"))
        assertNull(answer { far.abortApply(root, GitApply.CherryPick) })
        assertNull(answer { far.apply(root, last[0], GitApply.Revert) })
        assertEquals("Revert \"${last[0].subject}\"", same("the new one") { it.log(root, 1) }.single().subject)
        assertFailsWith<LspException> { answer { far.apply(root, last[0].copy(id = "--all"), GitApply.Revert) } }
        assertEquals(emptyList(), same("no branch") { it.log(root, 9, branch = GitBranch("--all")) })
        run("git reset -q --hard ${last[0].id}")
        // A rebase the same way, commit by commit.
        assertEquals(3, same("replaced commits") { it.replacedBy(root, GitBranch("side")) })
        val before = answer { far.files(root) }!!
        assertTrue(answer { far.rebase(root, GitBranch("side")) }.orEmpty().contains("App.kt"))
        val stopped = same("the rebase") { it.files(root) }!!
        assertEquals("side" to "main", stopped.rebasing?.onto to stopped.branch)
        assertTrue(answer { far.commit(root, listOf(app), before, "no commit") }.orEmpty().startsWith("A rebase was started"))
        assertTrue(answer { far.continueRebase(root, listOf(app), before) }.orEmpty().startsWith("The rebase went on"))
        assertNull(answer { far.abortRebase(root) })
        assertEquals(before, answer { near.files(root) })
        answer { far.rebase(root, GitBranch("side")) }
        val stops = ArrayList<Int>()
        while (true) {
            stops += (answer { far.files(root) }!!.rebasing ?: break).step
            File(app).writeText("both, ${stops.size}\n")
            answer { far.continueRebase(root, listOf(app), answer { far.files(root) }!!) }
        }
        assertTrue(stops.size > 1 && stops == stops.sorted().distinct(), "$stops")
        assertNull(same("after it") { it.files(root) }!!.rebasing)
        run("git reset -q --hard ${before.commit}")
        assertEquals(1, same("lost commits") { it.onlyOn(root, GitBranch("side")) })
        assertEquals("'-D' is not a valid branch name", answer { far.renameBranch(root, GitBranch("side"), "-D") })
        assertNull(answer { far.renameBranch(root, GitBranch("side"), "aside") })
        assertEquals("There is no branch side any more", answer { far.deleteBranch(root, GitBranch("side")) })
        assertNull(answer { far.deleteBranch(root, GitBranch("aside")) })
        assertEquals(setOf("main", "feat/phone", "origin/main"), answer { near.branches(root) }.map { it.name }.toSet())
        // What is on the remote goes away there.
        run("git push -q origin feat/phone")
        assertNull(answer { far.deleteBranch(root, GitBranch("origin/feat/phone", isRemote = true)) })
        assertEquals(setOf("main", "feat/phone", "origin/main"), same("the branches left") { it.branches(root) }.map { it.name }.toSet())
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
        val path = File(folder, "src/Large.kt").invariantSeparatorsPath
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
    fun aSocketThatFallsSilentIsReplaced() {
        val port = serve()
        // Between the two: it passes everything on until told to stop, and then just holds the connections.
        val silent = AtomicBoolean()
        val between = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val sockets = CopyOnWriteArrayList<Socket>()
        fun pass(from: Socket, to: Socket, isOld: () -> Boolean) = thread(isDaemon = true) {
            runCatching {
                val buffer = ByteArray(8192)
                while (true) {
                    val count = from.getInputStream().read(buffer)
                    if (count < 0) break
                    if (!isOld()) to.getOutputStream().write(buffer, 0, count)
                }
            }
        }
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val near = between.accept()
                    val far = Socket("127.0.0.1", port)
                    sockets += listOf(near, far)
                    val isFirst = sockets.size == 2
                    pass(near, far) { isFirst && silent.get() }
                    pass(far, near) { isFirst && silent.get() }
                }
            }
        }
        try {
            val project = connect(between.localPort)
            project.patience = Patience(quietMillis = 150)
            silent.set(true)
            val path = File(folder, "README.md").invariantSeparatorsPath
            val written = scope.async { project.fs.write(path, "# After the network came back\n") }
            val end = System.currentTimeMillis() + 10_000
            while (!written.isCompleted && System.currentTimeMillis() < end) {
                clock.advance(16)
                Thread.sleep(5)
            }
            assertTrue(written.isCompleted, "it still waits")
            assertEquals("# After the network came back\n", File(path).readText())
            assertEquals(4, sockets.size, "a second connection")
            project.close()
        } finally {
            between.close()
            for (socket in sockets) socket.close()
        }
    }

    @Test
    fun aPhoneSeesWhatChangedOnTheDesktopSinceTheLastCommit() {
        val port = serve()
        run("git init -q -b main && git config user.name T && git config user.email t@example.org && git add . && git commit -q -m first")
        val app = File(folder, "src/App.kt")
        app.writeText("fun main() {\n    println(\"Hello, phone\")\n    println()\n}\n")
        val project = connect(port)
        val ide = IdeView(project.fs, project.root, project.servers)
        val out = File("build/editor").apply { mkdirs() }
        val shown = HeadlessWindow(412, 892, scale = 2f, clock = clock) { Themed(Theme.light(), ide) }.also { window = it }
        val path = app.invariantSeparatorsPath
        ide.open(path)
        shown.until("the mark") { shown.find { it.key == "change-1" }.isNotEmpty() }
        shown.click("change-1")
        shown.until("the old line") { shown.shows("    println(\"Hello\")") }
        val card = shown.boundsOf("change")
        assertTrue(card.x >= 0f && card.right <= 412f, "$card")
        repeat(20) { clock.advance(16); shown.renderFrame() }
        shown.screenshot(File(out, "git-phone.png"))
        // A commit on the desktop reaches the phone by itself.
        run("git commit -q -a -m second && git switch -q -c feat/phone")
        shown.until("the commit") { ide.gitStatus?.branch == "feat/phone" && ide.editorOf(path)!!.code.lineChanges().isEmpty() }
        project.close()
    }

    @Test
    fun filesAreReadFromEveryThreadAtOnce() {
        val port = serve()
        val project = connect(port)
        val path = File(folder, "src/App.kt").invariantSeparatorsPath
        val text = File(path).readText()
        // As the search over a project does, while the window asks too.
        val asked = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val searches = List(8) { asked.async { (1..200).count { project.fs.read(path) == text } } } + scope.async { (1..200).count { project.fs.read(path) == text } }
        val end = System.currentTimeMillis() + 30_000
        while (searches.any { !it.isCompleted } && System.currentTimeMillis() < end) {
            clock.advance(1)
            Thread.sleep(1)
        }
        try {
            assertEquals(0, searches.count { !it.isCompleted }, "an answer was lost")
            assertEquals(List(9) { 200 }, runBlocking { searches.map { it.await() } })
        } finally {
            asked.cancel()
            project.close()
        }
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
    fun aLinkInTheProjectDoesNotLeadThePhoneOutOfIt() {
        val port = serve()
        val beside = Files.createTempDirectory("kpui-beside").toFile()
        try {
            val secret = File(beside, "secret.txt").apply { writeText("secret") }
            val root = folder.path
            for ((name, to) in listOf("out" to beside.path, "file.txt" to secret.path, "nothing.txt" to "${beside.path}/new.txt", "in" to "$root/src")) {
                Files.createSymbolicLink(File(folder, name).toPath(), File(to).toPath())
            }
            val project = connect(port)
            val fs = project.fs
            fun refused(what: String, ask: suspend () -> Any?) {
                val failure = assertFailsWith<LspException>(what) { answer { ask() } }
                assertTrue("leads out of the project" in failure.message.orEmpty(), "$what: ${failure.message}")
            }
            refused("list") { fs.list("$root/out") }
            refused("read") { fs.read("$root/out/secret.txt") }
            refused("read a link") { fs.read("$root/file.txt") }
            refused("read for a search") { fs.readIfText("$root/file.txt") }
            refused("read bytes") { fs.readBytes("$root/file.txt", 100) }
            refused("write") { fs.write("$root/out/secret.txt", "changed") }
            refused("write to a link") { fs.write("$root/file.txt", "changed") }
            refused("write to a link to nothing") { fs.write("$root/nothing.txt", "new") }
            refused("make a file") { fs.createFile("$root/out/deep/New.kt") }
            refused("make a folder") { fs.createFolder("$root/out/deep") }
            refused("rename there") { fs.rename("$root/README.md", "$root/out/README.md") }
            refused("rename from there") { fs.rename("$root/out/secret.txt", "$root/secret.txt") }
            refused("delete") { fs.delete("$root/out/secret.txt") }
            refused("ask Git") { fs.git!!.beforeConflict("$root/out/secret.txt") }
            assertEquals(listOf("secret.txt"), beside.list().orEmpty().toList())
            assertEquals("secret", secret.readText())
            // A search goes through what it is told of; the folder outside is not in there.
            assertEquals(listOf("in", "src", "file.txt", "nothing.txt", "README.md"), answer { fs.list(root) }.map { it.name })

            // A link that stays in the project is as good as what it leads to, and a new file as before.
            answer { fs.write("$root/in/App.kt", "changed") }
            assertEquals("changed", File(folder, "src/App.kt").readText())
            answer { fs.createFile("$root/new/deep/New.kt") }
            assertTrue(File(folder, "new/deep/New.kt").isFile)
            // The link itself belongs to the project: it can go, and what it led to stays.
            val trash = NioProjectFs.gio
            NioProjectFs.gio = null
            try {
                answer { fs.rename("$root/file.txt", "$root/other.txt") }
                answer { fs.delete("$root/other.txt") }
                answer { fs.delete("$root/out") }
            } finally {
                NioProjectFs.gio = trash
            }
            assertEquals("secret", secret.readText())
            assertEquals(false, Files.isSymbolicLink(File(folder, "out").toPath()))
            project.close()
        } finally {
            beside.deleteRecursively()
        }
    }

    @Test
    fun aProjectServedThroughALinkIsThatProject() {
        serve()
        val link = File(folder.parentFile, folder.name + "-link").toPath()
        Files.createSymbolicLink(link, folder.toPath())
        try {
            server?.close()
            val port = EditorServer(RemoteHost(link.toString(), NioProjectFs, TOKEN, emptyList(), EditorServer::secureBytes), requestedPort = 0).start().also { server = it }.port
            val project = connect(port)
            assertEquals("# App\n", answer { project.fs.read("$link/README.md") })
            answer { project.fs.write("$link/src/New.kt", "new") }
            assertEquals("new", File(folder, "src/New.kt").readText())
            project.close()
        } finally {
            Files.delete(link)
        }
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
                opened += RemoteProject.connect({ SocketLspTransport(host, at.toInt()) }, token, scope, EditorServer::secureBytes)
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
        assertEquals(folder.invariantSeparatorsPath, opened.first().root)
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
