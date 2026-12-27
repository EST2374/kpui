package dev.kpui.editor.model.remote

import dev.kpui.editor.model.Document
import dev.kpui.editor.model.FsEntry
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.GitStatus
import dev.kpui.editor.model.PictureFile
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.TestDisk
import dev.kpui.editor.model.lsp.FakeLanguageServer
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.ServerOptions
import dev.kpui.editor.model.lsp.LanguageService
import dev.kpui.editor.model.lsp.LspException
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.lsp.MemoryTransport
import dev.kpui.editor.model.lsp.ServerState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The protocol of remote projects (EM4) between a host and a client over pipes in memory. */
class RemoteTest {
    @Test
    fun sha256AndHmacMatchTheStandardsVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hex(Sha256.digest(ByteArray(0))))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex(Sha256.digest("abc".encodeToByteArray())))
        val long = "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"
        assertEquals("248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1", Sha256.hex(Sha256.digest(long.encodeToByteArray())))
        // RFC 4231, test cases 1 and 2.
        assertEquals(
            "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7",
            Sha256.hex(Sha256.hmac(ByteArray(20) { 0x0b }, "Hi There".encodeToByteArray())),
        )
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            Sha256.hex(Sha256.hmac("Jefe".encodeToByteArray(), "what do ya want for nothing?".encodeToByteArray())),
        )
    }

    @Test
    fun tokensAreEasyToType() {
        var counter = 0
        val token = RemoteProtocol.newToken({ size -> ByteArray(size) { (counter++ * 37).toByte() } })
        assertEquals(20, token.length)
        assertTrue(token.none { it in "0O1lI" }, token)
    }

    @Test
    fun aPhoneListsReadsAndWritesTheHostsFiles() = runTest {
        val files = MemoryFs(mapOf("/work/app/src/App.kt" to "fun main() {}\n", "/work/app/README.md" to "# App\n", "/work/secret.txt" to "no"))
        val host = RemoteHost("/work/app", files, TOKEN, emptyList(), ::counting)
        val project = RemoteProject.connect(pipeTo(host), TOKEN, backgroundScope, ::counting)
        assertEquals("/work/app", project.root)
        assertEquals(listOf(FsEntry("src", "/work/app/src", true), FsEntry("README.md", "/work/app/README.md", false)), project.fs.list("/work/app"))
        assertEquals("fun main() {}\n", project.fs.read("/work/app/src/App.kt"))
        project.fs.write("/work/app/src/App.kt", "fun main() = Unit\n")
        assertEquals("fun main() = Unit\n", files.texts["/work/app/src/App.kt"])
        // Only the project's folder is served.
        assertFailsWith<LspException> { project.fs.read("/work/secret.txt") }
        assertFailsWith<LspException> { project.fs.read("/work/app/../secret.txt") }
        assertFailsWith<LspException> { project.fs.read("/work/application/x") }
        project.close()
    }

    @Test
    fun aWrongTokenIsRefusedAndAnImpostorIsFound() = runTest {
        val host = RemoteHost("/work/app", MemoryFs(emptyMap()), TOKEN, emptyList(), ::counting)
        val refused = assertFailsWith<RemoteException> { RemoteProject.connect(pipeTo(host), "wrong", backgroundScope, ::counting) }
        assertEquals("Wrong token", refused.message)
        // A host that knows another token cannot prove itself to the phone.
        val impostor = RemoteHost("/work/app", MemoryFs(emptyMap()), TOKEN, emptyList(), ::counting)
        val fooled = assertFailsWith<RemoteException> {
            RemoteProject.connect(pipeTo(impostor, hostToken = "other"), TOKEN, backgroundScope, ::counting)
        }
        assertTrue("token" in fooled.message.orEmpty(), fooled.message)
    }

    @Test
    fun aPeerThatNeverSpeaksEndsTheHandshakeInTime() = runTest {
        // What a socket that connected to itself, or another service on the port, looks like.
        val silent = Pipe()
        val failed = assertFailsWith<RemoteException> {
            RemoteProject.handshake(silent.client, TOKEN, RemoteProtocol.FILES, null, ::counting, timeoutMillis = 200)
        }
        assertTrue("in time" in failed.message.orEmpty(), failed.message)
        // The transport is closed, so nothing waits on it any more.
        assertEquals(null, silent.host.receive())
    }

    @Test
    fun aHostWaitsForAProofNeitherForEverNorForAnyNumber() = runTest {
        val said = ArrayList<String>()
        val host = RemoteHost("/work/app", MemoryFs(emptyMap()), TOKEN, emptyList(), ::counting) { said += it }
        // Long enough for 64 greetings: each needs a public number, which takes a test program
        // on Kotlin/Native ten milliseconds.
        host.strangerMillis = 1500
        val silent = List(RemoteProtocol.STRANGERS) { Pipe() }
        val waiting = silent.map { pipe -> backgroundScope.launch { host.serve(pipe.host) } }
        for (pipe in silent) assertNotNull(pipe.client.receive(), "each is greeted")
        // One more is sent away at once, without a word.
        val late = Pipe()
        host.serve(late.host)
        assertNull(late.client.receive())
        assertEquals(1, said.size, "$said")
        // The silent ones are let go, and then there is room again.
        waiting.forEach { it.join() }
        for (pipe in silent) assertNull(pipe.client.receive())
        host.strangerMillis = RemoteProtocol.STRANGER_MILLIS
        val project = RemoteProject.connect(pipeTo(host), TOKEN, backgroundScope, ::counting)
        assertEquals("/work/app", project.root)
        project.close()
    }

    @Test
    fun theHostsLanguageServerAnswersThroughItsOwnConnection() = runTest {
        val echo = LanguageServerSpec("Echo", mapOf(".kt" to "kotlin")) { root -> EchoServer(root) }
        val host = RemoteHost("/work/app", MemoryFs(emptyMap()), TOKEN, listOf(echo), ::counting)
        val project = RemoteProject.connect(pipeTo(host), TOKEN, backgroundScope, ::counting)
        val spec = project.servers.single()
        assertEquals("Echo", spec.name)
        assertEquals(mapOf(".kt" to "kotlin"), spec.languages)
        val server = spec.connect(project.root)!!
        server.send("""{"jsonrpc":"2.0","id":1,"method":"initialize"}""")
        assertEquals("""/work/app: {"jsonrpc":"2.0","id":1,"method":"initialize"}""", server.receive())
        server.close()
        project.close()
    }

    @Test
    fun whatAServerIsToldComesFromTheHost() = runTest {
        // Which packages a project has is known where its files are.
        val options = ServerOptions(mapOf("yaml" to mapOf("validate" to false)), snippets = true, initialization = mapOf("provideFormatter" to true), afterStart = listOf("yaml/registerContentRequest"))
        val spec = LanguageServerSpec("Fake", mapOf(".yaml" to "yaml"), options = { root -> options.also { assertEquals("/work/app", root) } }, isExtra = true) { null }
        val host = RemoteHost("/work/app", MemoryFs(emptyMap()), TOKEN, listOf(spec), ::counting)
        val project = RemoteProject.connect(pipeTo(host), TOKEN, backgroundScope, ::counting)
        val there = project.servers.single()
        assertEquals(true, there.isExtra)
        assertEquals(options.toJson(), there.options("elsewhere").toJson())
        project.close()
    }

    @Test
    fun whyTheHostsServerStoppedComesToThePhone() = runTest {
        // One that stops at its first message and leaves lines behind, and one that is not there.
        val expired = LanguageServerSpec("Old", mapOf(".kt" to "kotlin")) {
            object : LspTransport {
                private val ended = CompletableDeferred<String?>()
                override suspend fun send(message: String) {
                    ended.complete(null)
                    throw IllegalStateException("Broken pipe")
                }
                override suspend fun receive(): String? = ended.await()
                override suspend fun lastWords() = "This build has expired."
                override fun close() {
                    ended.complete(null)
                }
            }
        }
        val missing = LanguageServerSpec("None", mapOf(".cs" to "csharp")) { null }
        val host = RemoteHost("/work/app", MemoryFs(emptyMap()), TOKEN, listOf(expired, missing), ::counting)
        val project = RemoteProject.connect(pipeTo(host), TOKEN, backgroundScope, ::counting)
        val service = LanguageService(project.root, project.servers) { backgroundScope }
        suspend fun why(path: String): ServerState.Failed {
            service.attach(path, Document("x"))
            // The handshake runs on the wall clock.
            return withContext(Dispatchers.Default) {
                withTimeout(10_000) {
                    while ((service.stateFor(path) as? ServerState.Failed)?.details == null) delay(5)
                    service.stateFor(path) as ServerState.Failed
                }
            }
        }
        assertEquals("Old stopped" to "This build has expired.", why("/work/app/A.kt").let { it.reason to it.details })
        assertEquals("None stopped" to "None is not installed here", why("/work/app/A.cs").let { it.reason to it.details })
        project.close()
    }

    @Test
    fun aLanguageServersConnectionComesBackAfterItWasLost() = runTest {
        val servers = ArrayList<MemoryTransport>()
        val fake = LanguageServerSpec("Fake", mapOf(".kt" to "kotlin")) {
            val (client, end) = MemoryTransport.pair()
            FakeLanguageServer(end).start(backgroundScope)
            client.also { servers += it }
        }
        val host = RemoteHost("/work/app", MemoryFs(emptyMap()), TOKEN, listOf(fake), ::counting)
        val opened = ArrayList<Pipe>()
        val project = RemoteProject.connect(pipeTo(host, opened = opened), TOKEN, backgroundScope, ::counting)
        val service = LanguageService(project.root, project.servers) { backgroundScope }
        val path = "/work/app/A.kt"
        service.attach(path, Document("x"))
        // The handshake runs on the wall clock.
        suspend fun until(what: String, done: () -> Boolean) = withContext(Dispatchers.Default) {
            assertNotNull(withTimeoutOrNull(10_000) { while (!done()) delay(5); true }, "$what: ${service.stateFor(path)}")
        }
        until("the server") { service.stateFor(path) is ServerState.Running }
        // What Android does to the connections of an app in the background.
        opened.last().client.close()
        until("the end") { service.stateFor(path) is ServerState.Failed }
        assertEquals("Fake: connection lost", (service.stateFor(path) as ServerState.Failed).reason)
        service.comeBack()
        until("the second") { service.stateFor(path) is ServerState.Running }
        assertEquals(2, servers.size)
        assertTrue(servers[0].closed, "the first server went with its connection")
        // One that stops on the host is not started again.
        servers[1].close()
        until("the end") { service.stateFor(path) is ServerState.Failed }
        assertEquals("Fake stopped", (service.stateFor(path) as ServerState.Failed).reason)
        service.comeBack()
        assertEquals(2, servers.size)
        project.close()
    }

    @Test
    fun aConnectionThatWentWithoutAWordIsNoticed() = runTest {
        val servers = ArrayList<MemoryTransport>()
        val fake = LanguageServerSpec("Fake", mapOf(".kt" to "kotlin")) {
            val (client, end) = MemoryTransport.pair()
            FakeLanguageServer(end).start(backgroundScope)
            client.also { servers += it }
        }
        val files = MemoryFs(mapOf("/work/app/A.kt" to "a"))
        val host = RemoteHost("/work/app", files, TOKEN, listOf(fake), ::counting)
        val opened = ArrayList<Pipe>()
        val project = RemoteProject.connect(pipeTo(host, opened = opened), TOKEN, backgroundScope, ::counting)
        val service = LanguageService(project.root, project.servers) { backgroundScope }
        val path = "/work/app/A.kt"
        service.attach(path, Document("x"))
        suspend fun running() = withContext(Dispatchers.Default) {
            assertNotNull(withTimeoutOrNull(10_000) { while (service.stateFor(path) !is ServerState.Running) delay(5); true }, "${service.stateFor(path)}")
        }
        running()
        // While an answer is due.
        project.patience = Patience(quietMillis = 100, idleMillis = 60_000, pingMillis = 60_000)
        for (pipe in opened) pipe.mute = true
        assertEquals("a", project.fs.read(path))
        // The server's connection went the same way. The host still held the old one, and ends
        // it before it starts a server for the same project again.
        assertEquals("Fake: connection lost", (service.stateFor(path) as? ServerState.Failed)?.reason)
        service.comeBack()
        running()
        assertEquals(2, servers.size)
        assertTrue(servers[0].closed)
        assertFalse(servers[1].closed)
        // After a while without a request, sooner.
        project.patience = Patience(quietMillis = 60_000, idleMillis = 0, pingMillis = 100)
        val before = opened.size
        assertEquals("a", project.fs.read(path))
        assertEquals(before, opened.size, "someone answered")
        for (pipe in opened) pipe.mute = true
        project.fs.write(path, "b")
        assertEquals("b", files.texts[path])
        assertEquals(before + 1, opened.size)
        project.close()
    }

    @Test
    fun anAnswerThatTakesLongIsNoLostConnection() = runTest {
        val files = MemoryFs(mapOf("/work/app/A.kt" to "a"))
        val slow = object : ProjectFs by files {
            override suspend fun read(path: String): String {
                withContext(Dispatchers.Default) { delay(1_000) }
                return files.read(path)
            }
        }
        val opened = ArrayList<Pipe>()
        val project = RemoteProject.connect(pipeTo(RemoteHost("/work/app", slow, TOKEN, emptyList(), ::counting), opened = opened), TOKEN, backgroundScope, ::counting)
        project.patience = Patience(quietMillis = 100)
        assertEquals("a", project.fs.read("/work/app/A.kt"))
        assertEquals(1, opened.size)
        project.close()
    }

    @Test
    fun theFilesConnectionComesBackAfterItWasLost() = runTest {
        val files = MemoryFs(mapOf("/work/app/A.kt" to "a"))
        val host = RemoteHost("/work/app", files, TOKEN, emptyList(), ::counting)
        val opened = ArrayList<Pipe>()
        val project = RemoteProject.connect(pipeTo(host, opened = opened), TOKEN, backgroundScope, ::counting)
        assertEquals("a", project.fs.read("/work/app/A.kt"))
        // What Android does to the connections of an app in the background.
        opened.single().client.close()
        yield()
        assertEquals("a", project.fs.read("/work/app/A.kt"))
        assertEquals(2, opened.size)
        project.close()
    }

    @Test
    fun aPhoneMakesRenamesAndDeletesTheHostsFiles() = runTest {
        val disk = TestDisk("/work/app/App.kt" to "a", "/work/secret.txt" to "no")
        val opened = ArrayList<Pipe>()
        val project = RemoteProject.connect(pipeTo(RemoteHost("/work/app", disk, TOKEN, emptyList(), ::counting), opened = opened), TOKEN, backgroundScope, ::counting)
        val fs = project.fs
        assertTrue(fs.managesFiles)
        assertEquals(disk.deletesToTrash, fs.deletesToTrash)
        fs.createFile("/work/app/ui/Button.kt")
        fs.createFolder("/work/app/docs")
        fs.rename("/work/app/App.kt", "/work/app/docs/App.kt")
        fs.rename("/work/app/docs/App.kt", "/work/app/Main.kt")
        assertEquals(setOf("/work/secret.txt", "/work/app/ui/Button.kt", "/work/app/Main.kt"), disk.contents.keys.toSet())
        // What the host's disk says is what the phone shows.
        val refused = assertFailsWith<LspException> { fs.createFile("/work/app/Main.kt") }
        assertTrue("already there" in refused.message.orEmpty(), refused.message)
        // Lost in the background: found out before anything is asked for.
        opened.single().client.close()
        yield()
        fs.delete("/work/app/Main.kt")
        assertEquals(listOf("/work/app/Main.kt"), disk.deleted)
        assertEquals(2, opened.size)
        // Nothing outside the project, and not the project itself.
        assertFailsWith<LspException> { fs.delete("/work/secret.txt") }
        assertFailsWith<LspException> { fs.rename("/work/app/docs", "/work/docs") }
        assertFailsWith<LspException> { fs.rename("/work/app/docs", "/work/app/../docs") }
        assertFailsWith<LspException> { fs.createFile("/work/new.txt") }
        assertFailsWith<LspException> { fs.delete("/work/app") }
        assertFailsWith<LspException> { fs.delete("/work/app/") }
        assertFailsWith<LspException> { fs.rename("/work/app", "/work/app/x") }
        assertEquals(listOf("/work/app/Main.kt"), disk.deleted)
        project.close()
    }

    @Test
    fun aPictureComesOverAsItIs() = runTest {
        val disk = TestDisk("/work/app/App.kt" to "fun main() {}\n")
        val picture = ByteArray(1000) { (it * 7).toByte() }
        disk.pictures["/work/app/logo.png"] = picture
        disk.pictures["/work/secret.png"] = picture
        val project = RemoteProject.connect(pipeTo(RemoteHost("/work/app", disk, TOKEN, emptyList(), ::counting)), TOKEN, backgroundScope, ::counting)
        assertContentEquals(picture, project.fs.readBytes("/work/app/logo.png", 1000))
        val refused = assertFailsWith<LspException> { project.fs.readBytes("/work/app/logo.png", 999) }
        assertTrue("larger than 999 B" in refused.message.orEmpty(), refused.message)
        assertFailsWith<LspException> { project.fs.readBytes("/work/secret.png", 1000) }
        // The computer has a limit of its own.
        disk.pictures["/work/app/huge.png"] = ByteArray(PictureFile.MAX_BYTES + 1)
        assertFailsWith<LspException> { project.fs.readBytes("/work/app/huge.png", Int.MAX_VALUE) }
        project.close()
    }

    @Test
    fun aSearchHearsThatAPictureIsNoText() = runTest {
        val disk = TestDisk("/work/app/App.kt" to "fun main() {}\n", "/work/app/logo.png" to "PNG\u0000", "/work/secret.txt" to "x")
        for (older in listOf(false, true)) {
            var asked = 0
            // An older computer does not know the question. It is counted there: on the way it is sealed.
            val files = object : ProjectFs by disk {
                override suspend fun readIfText(path: String): String? {
                    asked++
                    if (older) throw LspException(LspException.METHOD_NOT_FOUND, "Unhandled method readIfText")
                    return disk.readIfText(path)
                }
            }
            val way = pipeTo(RemoteHost("/work/app", files, TOKEN, emptyList(), ::counting))
            val project = RemoteProject.connect(way, TOKEN, backgroundScope, ::counting)
            repeat(2) {
                assertEquals("fun main() {}\n", project.fs.readIfText("/work/app/App.kt"))
                assertNull(project.fs.readIfText("/work/app/logo.png"))
            }
            assertFailsWith<LspException> { project.fs.readIfText("/work/secret.txt") }
            assertEquals(if (older) 1 else 4, asked, "an older one is asked once")
            project.close()
        }
    }

    @Test
    fun anOlderComputerSaysThatItCannotDoIt() = runTest {
        val unknown: suspend (String, Map<String, Any?>) -> Any? = { method, _ -> throw LspException(LspException.METHOD_NOT_FOUND, "Unknown method $method") }
        val git = RemoteGit(commits = true, splits = true, unknown, unknown)
        assertNull(git.beforeConflict("/work/app/A.kt"))
        assertNull(git.sidesOfConflict("/work/app/A.kt"))
        assertEquals("The editor on the computer is an older one, which cannot do that", git.rewrite("/work/app", null, emptyList()))
        val refused = assertFailsWith<RemoteException> { git.bytesAt("/work/app", "/work/app/logo.png", "c1") }
        assertEquals("The editor on the computer is an older one, which cannot do that", refused.message)
    }

    @Test
    fun theHostsGitAnswersThePhone() = runTest {
        val app = "/work/app/src/App.kt"
        // The project is a folder of a repository, whose own folder is outside it.
        val said = GitStatus(
            "main", "c1", "/work/.git",
            mapOf(app to GitChange.Modified, "/work/app/new" to GitChange.Untracked), mapOf(app to "lib/Old.kt"),
        )
        val disk = TestDisk(app to "two\n", "/work/.git/HEAD" to "x", "/work/secret.txt" to "no")
        var asked: GitStatus? = null
        val git = object : Git {
            override suspend fun status(root: String): GitStatus? = said.takeIf { root == "/work/app" }

            override suspend fun committed(path: String, status: GitStatus): String? {
                asked = status
                return if (path == app) "one\n" else null
            }

            override suspend fun beforeConflict(path: String): String? = "zero\n".takeIf { path == app }

            override suspend fun sidesOfConflict(path: String): Pair<String, String>? = ("one\n" to "").takeIf { path == app }
        }
        val files = object : ProjectFs by disk {
            override val git: Git get() = git
        }
        val opened = ArrayList<Pipe>()
        val project = RemoteProject.connect(pipeTo(RemoteHost("/work/app", files, TOKEN, emptyList(), ::counting), opened = opened), TOKEN, backgroundScope, ::counting)
        val far = assertNotNull(project.fs.git)
        assertEquals(said, far.status("/work/app"))
        // The host takes its own word for the name a file had, not the phone's.
        assertEquals("one\n", far.committed(app, said.copy(renamedFrom = mapOf(app to "secret.txt"))))
        assertEquals(said, asked)
        assertNull(far.committed("/work/app/new/A.kt", said))
        assertFailsWith<LspException> { far.committed("/work/secret.txt", said) }
        assertFailsWith<LspException> { far.status("/work") }
        assertEquals("zero\n" to null, far.beforeConflict(app) to far.beforeConflict("/work/app/new/A.kt"))
        assertFailsWith<LspException> { far.beforeConflict("/work/secret.txt") }
        assertEquals(("one\n" to "") to null, far.sidesOfConflict(app) to far.sidesOfConflict("/work/app/new/A.kt"))
        assertFailsWith<LspException> { far.sidesOfConflict("/work/secret.txt") }

        // Git's folder may be watched, the others outside the project not; also after the
        // connection was lost.
        val changed = ArrayList<String>()
        project.fs.watch("/work/.git") { changed += it }
        project.fs.watch("/work") { changed += it }
        far.status("/work/app")
        assertEquals(setOf("/work/.git"), disk.watched)
        disk.writeElsewhere("/work/.git/HEAD", "y")
        far.status("/work/app")
        assertEquals(listOf("/work/.git/HEAD"), changed)
        opened.last().client.close()
        yield()
        far.status("/work/app")
        far.status("/work/app")
        assertEquals(setOf("/work/.git"), disk.watched)
        project.close()
    }

    @Test
    fun aHostThatOnlyShowsAndWritesFilesOffersNoMore() = runTest {
        val project = RemoteProject.connect(pipeTo(RemoteHost("/work/app", MemoryFs(emptyMap()), TOKEN, emptyList(), ::counting)), TOKEN, backgroundScope, ::counting)
        assertEquals(false, project.fs.managesFiles)
        assertNull(project.fs.git)
        project.close()
    }

    private class MemoryFs(initial: Map<String, String>) : ProjectFs {
        val texts = initial.toMutableMap()

        override suspend fun list(path: String): List<FsEntry> {
            val prefix = "$path/"
            val names = texts.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
            return names.map { it.substringBefore('/') }.distinct().map { name ->
                FsEntry(name, prefix + name, names.any { it.startsWith("$name/") })
            }.sortedWith(compareBy<FsEntry> { !it.isDirectory }.thenBy { it.name })
        }

        override suspend fun read(path: String): String = texts[path] ?: error("No file $path")

        override suspend fun write(path: String, text: String) {
            texts[path] = text
        }
    }

    // A language server that answers each message with the folder it was started in and the message.
    private class EchoServer(private val root: String) : LspTransport {
        private val queue = Channel<String>(Channel.UNLIMITED)

        override suspend fun send(message: String) {
            queue.send("$root: $message")
        }

        override suspend fun receive(): String? = queue.receiveCatching().getOrNull()

        override fun close() {
            queue.close()
        }
    }

    /** Two ends of a connection in memory. */
    class Pipe {
        private val up = Channel<String>(Channel.UNLIMITED)
        private val down = Channel<String>(Channel.UNLIMITED)

        /** Whether what is sent gets lost without an error, as when the phone left the network. */
        var mute = false

        val client: LspTransport = End(up, down)
        val host: LspTransport = End(down, up)

        private inner class End(private val out: Channel<String>, private val into: Channel<String>) : LspTransport {
            override suspend fun send(message: String) {
                if (!mute) out.send(message)
            }

            override suspend fun receive(): String? = into.receiveCatching().getOrNull()

            override fun close() {
                up.close()
                down.close()
            }
        }
    }

    // A new connection to [host] each call, served in the test's background.
    private fun CoroutineScope.pipeTo(host: RemoteHost, hostToken: String? = null, opened: MutableList<Pipe>? = null): () -> LspTransport {
        val serving = if (hostToken == null) host else RemoteHost(host.root, MemoryFs(emptyMap()), hostToken, emptyList(), ::counting)
        return {
            val pipe = Pipe()
            opened?.add(pipe)
            launch {
                try {
                    serving.serve(pipe.host)
                } catch (gone: ClosedSendChannelException) {
                    // The client hung up while it was being told something, as `EditorServer` takes it.
                }
            }
            pipe.client
        }
    }

    private companion object {
        const val TOKEN = "k7m3pq9xw2"
        var next = 0

        fun counting(size: Int): ByteArray = ByteArray(size) { (next++).toByte() }
    }
}
