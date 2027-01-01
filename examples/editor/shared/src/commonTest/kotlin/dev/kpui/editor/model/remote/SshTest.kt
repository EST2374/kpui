package dev.kpui.editor.model.remote

import dev.kpui.editor.model.GitAnswer
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.lsp.ServerCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Projects over SSH, against a server in memory ([FakeSftpServer]); the desktop's tests ask a real one. */
class SshTest {
    private fun TestScope.served(): Pair<FakeSftpServer, SshFs> {
        val server = FakeSftpServer(backgroundScope)
        return server to files(server, backgroundScope)
    }

    private fun files(server: FakeSftpServer, scope: CoroutineScope): SshFs = SshFs(scope) { Sftp(server.connect(), scope).also { it.start() } }

    @Test
    fun listsFoldersFirstAndReadsWhatItWrote() = runTest {
        val (server, fs) = served()
        server.put("/home/me/app/src/Main.kt", "fun main() {}\n")
        server.put("/home/me/app/build.gradle.kts", "plugins {}\n")
        server.put("/home/me/app/README.md", "# App\n")
        assertEquals("/home/me", fs.realPath("."))
        assertEquals("/home/me/app", fs.realPath("app"))
        assertEquals(listOf("src", "build.gradle.kts", "README.md"), fs.list("/home/me/app").map { it.name })
        assertEquals(listOf(true, false, false), fs.list("/home/me/app").map { it.isDirectory })
        assertEquals("/home/me/app/src/Main.kt", fs.list("/home/me/app/src").single().path)
        assertEquals("fun main() {}\n", fs.read("/home/me/app/src/Main.kt"))
        fs.write("/home/me/app/src/Main.kt", "fun main() { println(\"grüß dich\") }\n")
        assertEquals("fun main() { println(\"grüß dich\") }\n", server.text("/home/me/app/src/Main.kt"))
        // A shorter text leaves nothing of the longer one behind.
        fs.write("/home/me/app/src/Main.kt", "x")
        assertEquals("x", fs.read("/home/me/app/src/Main.kt"))
        assertEquals(1, server.connections)
    }

    @Test
    fun aLargeFileArrivesWholeHoweverTheServerCutsIt() = runTest {
        val bytes = Random(7).nextBytes(Sftp.PIECE * 40 + 12_345)
        for (most in listOf(Int.MAX_VALUE, 10_000, Sftp.PIECE - 1)) {
            for (sizes in listOf(true, false)) {
                val (server, fs) = served()
                server.mostAtOnce = most
                server.saysSizes = sizes
                server.backwards = true
                server.put("/home/me/big.bin", bytes)
                assertContentEquals(bytes, fs.readBytes("/home/me/big.bin", bytes.size), "at most $most at once, sizes said: $sizes")
            }
        }
        // And one that ends exactly where a piece ends, or has nothing in it.
        val (server, fs) = served()
        server.put("/home/me/even.bin", bytes.copyOf(Sftp.PIECE * 2))
        server.put("/home/me/empty.txt", "")
        assertContentEquals(bytes.copyOf(Sftp.PIECE * 2), fs.readBytes("/home/me/even.bin", bytes.size))
        assertEquals("", fs.read("/home/me/empty.txt"))
    }

    @Test
    fun aLargeTextIsWrittenInPiecesAndReadBack() = runTest {
        val (server, fs) = served()
        val text = buildString { repeat(60_000) { append("line ").append(it).append(" äöü\n") } }
        server.put("/home/me/log.txt", "old")
        fs.write("/home/me/log.txt", text)
        assertEquals(text, server.text("/home/me/log.txt"))
        assertEquals(text, fs.read("/home/me/log.txt"))
    }

    @Test
    fun aFileThatIsTooLargeIsNotFetchedAndAPictureNotSearched() = runTest {
        val (server, fs) = served()
        server.put("/home/me/big.bin", ByteArray(Sftp.PIECE * 10))
        server.put("/home/me/picture.png", ByteArray(Sftp.PIECE * 10).also { it[0] = 'P'.code.toByte() })
        server.put("/home/me/notes.txt", "plain")
        val failure = assertFailsWith<RemoteException> { fs.readBytes("/home/me/big.bin", 1000) }
        assertTrue("larger than" in failure.message.orEmpty(), failure.message)
        // Only the piece that is asked for together with the size was on its way.
        assertEquals(1, server.asked.count { it == Sftp.READ })
        server.asked.clear()
        assertNull(fs.readIfText("/home/me/picture.png"))
        // Its first piece told: the rest was left where it is.
        assertEquals(1, server.asked.count { it == Sftp.READ })
        assertEquals("plain", fs.readIfText("/home/me/notes.txt"))
        // Where the server does not say how large a file is, the reading stops once it is too much.
        server.saysSizes = false
        assertFailsWith<RemoteException> { fs.readBytes("/home/me/big.bin", 1000) }
    }

    @Test
    fun makesRenamesAndDeletes() = runTest {
        val (server, fs) = served()
        assertTrue(fs.managesFiles)
        fs.createFile("/home/me/app/src/deep/New.kt")
        assertEquals("", server.text("/home/me/app/src/deep/New.kt"))
        assertTrue("/home/me/app/src" in server.folders)
        assertFailsWith<RemoteException> { fs.createFile("/home/me/app/src/deep/New.kt") }
        fs.createFolder("/home/me/app/docs/pictures")
        assertTrue("/home/me/app/docs/pictures" in server.folders)
        assertFailsWith<RemoteException> { fs.createFolder("/home/me/app/docs") }

        fs.rename("/home/me/app/src/deep/New.kt", "/home/me/app/src/Other.kt")
        assertEquals(listOf("deep", "Other.kt"), fs.list("/home/me/app/src").map { it.name })
        server.put("/home/me/app/src/Taken.kt", "kept")
        val refused = assertFailsWith<RemoteException> { fs.rename("/home/me/app/src/Other.kt", "/home/me/app/src/Taken.kt") }
        assertTrue("already" in refused.message.orEmpty(), refused.message)
        assertEquals("kept", server.text("/home/me/app/src/Taken.kt"))
        fs.rename("/home/me/app/src", "/home/me/app/source")
        assertEquals("kept", fs.read("/home/me/app/source/Taken.kt"))

        assertEquals(true, fs.isFolder("/home/me/app"))
        assertEquals(false, fs.isFolder("/home/me/app/source/Taken.kt"))
        assertNull(fs.isFolder("/home/me/app/nothing"))

        // A folder goes with all that is in it, a link without what it leads to.
        repeat(40) { server.put("/home/me/app/build/out/$it.class", "x") }
        server.put("/home/me/elsewhere/keep.txt", "keep")
        server.links["/home/me/app/build/link"] = "/home/me/elsewhere"
        fs.delete("/home/me/app/build")
        assertFalse(server.files.keys.any { it.startsWith("/home/me/app/build") })
        assertFalse("/home/me/app/build" in server.folders)
        assertEquals("keep", server.text("/home/me/elsewhere/keep.txt"))
        assertFailsWith<RemoteException> { fs.delete("/home/me/app/build") }
    }

    @Test
    fun aLinkToAFolderIsAFolder() = runTest {
        val (server, fs) = served()
        server.put("/srv/shared/data.csv", "a,b")
        server.put("/home/me/app/file.txt", "text")
        server.links["/home/me/app/shared"] = "/srv/shared"
        server.links["/home/me/app/current.txt"] = "/home/me/app/file.txt"
        server.links["/home/me/app/broken"] = "/nowhere"
        val entries = fs.list("/home/me/app").associateBy { it.name }
        assertTrue(entries.getValue("shared").isDirectory && entries.getValue("shared").isLink)
        assertFalse(entries.getValue("current.txt").isDirectory || entries.getValue("current.txt").isLink)
        assertFalse(entries.getValue("broken").isDirectory)
        assertEquals("a,b", fs.read("/home/me/app/shared/data.csv"))
        assertEquals("text", fs.read("/home/me/app/current.txt"))
    }

    @Test
    fun saysWhyTheServerRefused() = runTest {
        val (server, fs) = served()
        server.put("/home/me/locked.txt", "mine")
        server.locked += "/home/me/locked.txt"
        val missing = assertFailsWith<RemoteException> { fs.read("/home/me/nothing.txt") }
        assertEquals("Cannot read /home/me/nothing.txt: there is nothing of that name", missing.message)
        val denied = assertFailsWith<RemoteException> { fs.write("/home/me/locked.txt", "yours") }
        assertEquals("Cannot write /home/me/locked.txt: it is not allowed", denied.message)
        assertEquals("mine", server.text("/home/me/locked.txt"))
        val folder = assertFailsWith<RemoteException> { fs.read("/home/me") }
        assertEquals("Cannot read /home/me: is a directory", folder.message)
        assertFailsWith<RemoteException> { fs.list("/home/me/nothing") }
    }

    @Test
    fun goesOnOverANewConnectionAfterOneWasLost() = runTest {
        val (server, fs) = served()
        server.put("/home/me/a.txt", "one")
        assertEquals("one", fs.read("/home/me/a.txt"))
        server.drop()
        runCurrent()
        assertEquals("one", fs.read("/home/me/a.txt"))
        fs.write("/home/me/a.txt", "two")
        assertEquals("two", server.text("/home/me/a.txt"))
        assertEquals(2, server.connections)
        // A closed one stays closed.
        fs.close()
        assertFailsWith<RemoteException> { fs.read("/home/me/a.txt") }
        assertEquals(2, server.connections)
    }

    @Test
    fun whatAShellPrintsBeforeTheServerIsNamedAsTheReason() = runTest {
        val server = FakeSftpServer(backgroundScope)
        server.greeting = "Welcome back, friend!\n"
        val failure = assertFailsWith<RemoteException> { files(server, backgroundScope).read("/home/me/a.txt") }
        assertTrue("print something whenever it starts" in failure.message.orEmpty(), failure.message)
        // And where nobody answers, what ssh said about it.
        val silent = Sftp(server.connect().also { it.close() }, backgroundScope)
        val told = assertFailsWith<RemoteException> { silent.start { "No route to the machine" } }
        assertEquals("No route to the machine", told.message)
    }

    @Test
    fun replacesAFileInOneStepWhereTheServerCan() = runTest {
        for (can in listOf(true, false)) {
            val server = FakeSftpServer(backgroundScope)
            server.replaces = can
            server.put("/home/me/new.txt", "new")
            server.put("/home/me/old.txt", "old")
            val sftp = Sftp(server.connect(), backgroundScope).also { it.start() }
            sftp.rename("/home/me/new.txt", "/home/me/old.txt", replace = true)
            assertEquals("new", server.text("/home/me/old.txt"))
            assertNull(server.text("/home/me/new.txt"))
            assertEquals(can, Sftp.EXTENDED in server.asked)
        }
    }

    @Test
    fun aWatchedFolderTellsWhatChangedInIt() = runTest {
        val (server, fs) = served()
        server.put("/home/me/app/a.txt", "a")
        server.put("/home/me/app/b.txt", "b")
        fs.list("/home/me/app")
        val changed = ArrayList<String>()
        val watch = fs.watch("/home/me/app") { changed += it }
        runCurrent()
        advanceTimeBy(SshFs.LOOKS_EVERY + 1)
        assertEquals(emptyList(), changed)
        server.put("/home/me/app/a.txt", "changed")
        server.put("/home/me/app/c.txt", "new")
        server.files.remove("/home/me/app/b.txt")
        server.put("/home/me/app/below/d.txt", "not in this folder")
        advanceTimeBy(SshFs.LOOKS_EVERY)
        assertEquals(setOf("/home/me/app/a.txt", "/home/me/app/c.txt", "/home/me/app/b.txt", "/home/me/app/below"), changed.toSet())
        changed.clear()
        // A connection that is gone is not opened for looking; after the next request the watch goes on.
        server.drop()
        advanceTimeBy(SshFs.LOOKS_EVERY * 3)
        assertEquals(1, server.connections)
        fs.read("/home/me/app/a.txt")
        server.put("/home/me/app/e.txt", "e")
        advanceTimeBy(SshFs.LOOKS_EVERY * 2)
        assertEquals(listOf("/home/me/app/e.txt"), changed)
        watch.close()
        server.put("/home/me/app/f.txt", "f")
        advanceTimeBy(SshFs.LOOKS_EVERY * 2)
        assertEquals(listOf("/home/me/app/e.txt"), changed)
    }

    @Test
    fun gitIsThereWhereItCanBeRun() = runTest {
        val server = FakeSftpServer(backgroundScope)
        server.put("/home/me/app/a.txt", "a")
        assertNull(files(server, backgroundScope).git)
        val calls = ArrayList<List<String>>()
        val fs = SshFs(backgroundScope, { call -> calls += call.arguments; GitAnswer(false, "") }) { Sftp(server.connect(), backgroundScope).also { it.start() } }
        assertNull(assertNotNull(fs.git).status("/home/me/app"))
        assertEquals("/home/me/app", calls.first().let { it[it.indexOf("-C") + 1] })
    }

    @Test
    fun readsAddresses() {
        fun read(text: String) = SshAddress.parse(text)?.let { Triple(it.destination, it.port, it.path) }
        assertEquals(Triple("est@server", null, "/srv/app"), read("est@server:/srv/app"))
        assertEquals(Triple("server", null, "work/app"), read("server:work/app"))
        assertEquals(Triple("server", null, "work/app"), read("server:~/work/app"))
        assertEquals(Triple("server", null, null), read("server"))
        assertEquals(Triple("server", null, null), read(" server: "))
        assertEquals(Triple("est@server.example.org", 2222, "/srv/app"), read("ssh://est@server.example.org:2222/srv/app"))
        assertEquals(Triple("server", null, "work"), read("ssh://server/~/work"))
        assertEquals(Triple("server", 22, null), read("ssh://server:22"))
        assertEquals(Triple("est@fe80::1", 2222, "/srv"), read("ssh://est@[fe80::1]:2222/srv"))
        assertEquals(Triple("fe80::1", null, "/srv"), read("[fe80::1]:/srv"))
        assertEquals(Triple("server", null, "/srv/with space/ünï"), read("server:/srv/with space/ünï"))
        // Nothing that ssh would take for an option, and nothing without a machine.
        for (bad in listOf("", "-oProxyCommand=evil:/x", "ssh://-oProxyCommand=evil/x", "@server:/x", ":/x", "two words:/x", "ssh://server:port/x", "ssh://server:0/x")) assertNull(read(bad), bad)

        for (text in listOf("ssh://est@server:2222/srv/app", "ssh://server/~/work", "ssh://server", "ssh://est@[fe80::1]:2222/srv")) assertEquals(text, SshAddress.parse(text).toString())
        assertEquals("ssh://est@server/srv/other", SshAddress.parse("est@server:/srv/app")!!.url("/srv/other"))
    }

    @Test
    fun startsSshSoThatItAsksNobodyAndSharesOneConnection() {
        val address = SshAddress.parse("ssh://est@server:2222/srv/app")!!
        val files = address.command(subsystem = "sftp", shared = "/run/user/1000/kpui-editor-%C")
        assertEquals(listOf("-s", "--", "est@server", "sftp"), files.takeLast(4))
        assertTrue(files.zipWithNext().containsAll(listOf("-o" to "BatchMode=yes", "-o" to "ControlMaster=auto", "-o" to "ControlPath=/run/user/1000/kpui-editor-%C", "-p" to "2222")), files.toString())
        // At a terminal, and where the desktop has a window for it, a password can be typed.
        assertFalse("BatchMode=yes" in address.command(remote = "ls", terminal = true))
        assertFalse("BatchMode=yes" in address.command(remote = "ls", askable = true))
        assertEquals(listOf("-t", "--", "est@server", "ls"), address.command(remote = "ls", terminal = true).takeLast(4))
        assertFalse(SshAddress("server").command(remote = "ls").any { it.startsWith("ControlPath") || it == "-p" })
    }

    @Test
    fun quotesWordsForShells() {
        assertEquals("plain-word_1.2/x:y", ShellWords.quoted("plain-word_1.2/x:y"))
        assertEquals("''", ShellWords.quoted(""))
        assertEquals("'two words'", ShellWords.quoted("two words"))
        assertEquals("'it'\\''s'", ShellWords.quoted("it's"))
        assertEquals("'HEAD~1'", ShellWords.quoted("HEAD~1"))
        assertEquals("'ünï'", ShellWords.quoted("ünï"))
        assertEquals("git -C '/srv/my app' status '--porcelain=v2;rm'", ShellWords.line(listOf("git", "-C", "/srv/my app", "status", "--porcelain=v2;rm")))
        // For any shell the script is one word with nothing in it that a shell reads its own way.
        val line = ShellWords.forAnyShell("cd -- 'it'\\''s' && echo \"a\\b\"\necho done!")
        val word = line.removePrefix("exec sh -c 'eval \"\$(printf %b \"\$0\")\"' '").removeSuffix("'")
        assertTrue(line.startsWith("exec sh -c '") && line.endsWith("'"))
        assertFalse(word.any { it == '\'' || it == '\n' || it == '!' }, word)
        assertFalse(Regex("""\\[^0n]""").containsMatchIn(word), word)
    }

    @Test
    fun saysWhatToDoWhereSshCouldNotSignIn() {
        val address = SshAddress.parse("est@server:/srv/app")!!
        assertNull(ShellWords.reason("", address))
        assertNull(ShellWords.reason("Warning: Permanently added 'server' (ED25519) to the list of known hosts.\n", address))
        assertTrue("ssh-copy-id est@server" in ShellWords.reason("est@server: Permission denied (publickey,password).\n", address)!!)
        assertTrue("Connect once in a terminal (ssh est@server)" in ShellWords.reason("Host key verification failed.\n", address)!!)
        assertTrue("another key" in ShellWords.reason("@@@@\n@ WARNING: REMOTE HOST IDENTIFICATION HAS CHANGED! @\n@@@@\nHost key verification failed.\n", address)!!)
        assertEquals("There is no machine called server", ShellWords.reason("ssh: Could not resolve hostname server: Name or service not known\n", address))
        assertEquals("Connect to host server port 22: Connection refused", ShellWords.reason("ssh: connect to host server port 22: Connection refused\n", address))
    }

    @Test
    fun readsWhatAMachineHas() {
        val script = SshMachine.script(listOf("kotlin-lsp", "clangd", "tsc", "git", "git"))
        assertTrue("for name in kotlin-lsp clangd tsc git; do" in script, script)
        assertTrue(".cargo/bin" in script)
        val machine = assertNotNull(SshMachine.parse(
            "path\t/home/me/.local/bin:/usr/bin\nhome\t/home/me\nshell\t/usr/bin/fish\n" +
                "found\tclangd\t/usr/bin/clangd\nreal\t/usr/bin/clangd\t/usr/lib/llvm-19/bin/clangd\n" +
                "found\ttsc\t/usr/bin/tsc\nreal\t/usr/bin/tsc\t/usr/lib/node_modules/typescript/bin/tsc\n" +
                "there\t/usr/lib/node_modules/typescript/bin/../lib/tsserver.js\nfound\tgit\t/usr/bin/git\n",
        ))
        assertEquals("/home/me", machine.home)
        assertEquals("/usr/bin/fish", machine.shell)
        assertEquals("PATH=/home/me/.local/bin:/usr/bin; export PATH; ls", machine.withPath("ls"))
        val servers = ServerCommand.defaults.associateBy { it.name }
        assertEquals(listOf("/usr/bin/clangd"), machine.installed(servers.getValue("clangd")))
        assertNull(machine.installed(servers.getValue("Kotlin LSP")))
        // An older TypeScript, whose `tsc` knows nothing of the protocol, is not started as a server.
        assertNull(machine.installed(servers.getValue("TypeScript 7"))?.takeIf { it.first().endsWith("/tsc") })
        assertNull(SshMachine.parse("bash: line 1: printf: command not found\n"))
    }

    @Test
    fun theTerminalIsTheShellOfTheOtherMachine() = runTest {
        val started = ArrayList<Pair<String, String?>>()
        val local = object : Shells {
            override val name = "bash"

            override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell {
                started += folder to command
                throw IllegalStateException("no terminal here")
            }
        }
        val address = SshAddress.parse("est@server:/srv/app")!!
        val shells = SshShells(local, "/home/est", "/usr/bin/fish") { remote -> address.command(remote = remote, terminal = true) }
        assertEquals("fish", shells.name)
        assertFailsWith<IllegalStateException> { shells.start("/srv/my app", 80, 24) }
        assertFailsWith<IllegalStateException> { shells.start("/srv/app", 80, 24, "make test") }
        // Started in a folder of this machine: the project's is on the other one.
        assertEquals(listOf("/home/est", "/home/est"), started.map { it.first })
        val (shell, run) = started.map { it.second!! }
        assertTrue(shell.startsWith("exec ssh ") && " -t -- est@server " in shell, shell)
        assertTrue("/srv/my app" in shell && "make test" in run && "KPUI_EDITOR_RUN" in run, run)
    }
}
