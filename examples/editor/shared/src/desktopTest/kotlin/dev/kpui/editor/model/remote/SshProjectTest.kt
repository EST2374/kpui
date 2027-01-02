package dev.kpui.editor.model.remote

import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.Shell
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.lsp.ServerCommand
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Projects over SSH against a real server: an `sshd` of this machine, started for the tests on
 * a port of its own with keys of its own, and this machine's `ssh`. Where one of the two is
 * not installed, or the server cannot be started, the tests say so and check nothing.
 */
class SshProjectTest {
    private fun served(test: suspend (server: TestSshd, folder: File) -> Unit) {
        val server = TestSshd.started ?: return println("No sshd to test against: ${TestSshd.why}")
        val folder = Files.createTempDirectory("kpui ssh's project").toFile().canonicalFile
        try {
            runBlocking { withTimeout(120_000) { test(server, folder) } }
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun opensAFolderAndWorksOnItsFiles() = served { server, folder ->
        File(folder, "src").mkdir()
        File(folder, "src/Main.kt").writeText("fun main() {}\n")
        File(folder, "README.md").writeText("# Größe\n")
        File(folder, "script.sh").writeText("#!/bin/sh\n")
        File(folder, "script.sh").setExecutable(true)
        Files.createSymbolicLink(File(folder, "link").toPath(), File(folder, "src").toPath())
        server.open(folder.path).use { project ->
            val fs = project.fs
            assertEquals(folder.path, project.root)
            assertNull(project.file)
            assertEquals(listOf("link", "src", "README.md", "script.sh"), fs.list(project.root).map { it.name })
            assertEquals(listOf(true, true, false, false), fs.list(project.root).map { it.isDirectory })
            assertEquals("# Größe\n", fs.read("${project.root}/README.md"))
            assertEquals("fun main() {}\n", fs.read("${project.root}/link/Main.kt"))

            // A save keeps the file as it was: one that could be run still can.
            fs.write("${project.root}/script.sh", "#!/bin/sh\necho hi\n")
            assertEquals("#!/bin/sh\necho hi\n", File(folder, "script.sh").readText())
            assertTrue(File(folder, "script.sh").canExecute())

            fs.createFile("${project.root}/src/deep/er/New.kt")
            assertTrue(File(folder, "src/deep/er/New.kt").isFile)
            assertFailsWith<RemoteException> { fs.createFile("${project.root}/src/deep/er/New.kt") }
            fs.createFolder("${project.root}/docs")
            fs.rename("${project.root}/src/deep/er/New.kt", "${project.root}/docs/Moved.kt")
            assertTrue(File(folder, "docs/Moved.kt").isFile)
            assertFailsWith<RemoteException> { fs.rename("${project.root}/docs/Moved.kt", "${project.root}/README.md") }
            fs.delete("${project.root}/src")
            assertFalse(File(folder, "src").exists())
            // The link went with its folder's name, not what it led to before: it leads nowhere now.
            fs.delete("${project.root}/link")
            assertEquals(listOf("docs", "README.md", "script.sh"), fs.list(project.root).map { it.name })

            val missing = assertFailsWith<RemoteException> { fs.read("${project.root}/nothing") }
            assertEquals("Cannot read ${project.root}/nothing: there is nothing of that name", missing.message)
            assertEquals(true, fs.isFolder(project.root))
            assertEquals(false, fs.isFolder("${project.root}/README.md"))
            assertNull(fs.isFolder("${project.root}/nothing"))
        }
    }

    @Test
    fun largeFilesArriveAndLeaveWhole() = served { server, folder ->
        val bytes = Random(3).nextBytes(5_000_000)
        File(folder, "big.bin").writeBytes(bytes)
        val text = buildString { repeat(150_000) { append("line ").append(it).append(" äöü €\n") } }
        server.open(folder.path).use { project ->
            assertContentEquals(bytes, project.fs.readBytes("${project.root}/big.bin", bytes.size))
            assertNull(project.fs.readIfText("${project.root}/big.bin"))
            assertTrue("larger than" in assertFailsWith<RemoteException> { project.fs.readBytes("${project.root}/big.bin", 1_000_000) }.message.orEmpty())
            project.fs.write("${project.root}/log.txt", text)
            assertEquals(text, File(folder, "log.txt").readText())
            assertEquals(text, project.fs.read("${project.root}/log.txt"))
            // What the system makes up as it is read says that it is empty, and is read all the same.
            if (File("/proc/version").exists()) assertEquals(File("/proc/version").readText(), project.fs.read("/proc/version"))
        }
    }

    @Test
    fun anAddressCanNameAFileOrAFolderInTheUsersOwn() = served { server, folder ->
        File(folder, "notes.txt").writeText("x")
        server.open("${folder.path}/notes.txt").use { project ->
            assertEquals(folder.path, project.root)
            assertEquals("${folder.path}/notes.txt", project.file)
        }
        server.open(null).use { project -> assertEquals(File(System.getProperty("user.home")).canonicalPath, File(project.root).canonicalPath) }
        val failure = assertFailsWith<RemoteException> { server.open("${folder.path}/nothing") }
        assertEquals("There is no ${folder.path}/nothing on ${TestSshd.NAME}", failure.message)
    }

    @Test
    fun gitRunsOnTheOtherMachine() = served { server, folder ->
        if (!git(folder, "init", "-q")) return@served println("No git to test with")
        git(folder, "config", "user.name", "Test")
        git(folder, "config", "user.email", "test@example.org")
        File(folder, "kept.txt").writeText("kept\n")
        File(folder, "it's changed.txt").writeText("before\n")
        git(folder, "add", ".")
        git(folder, "commit", "-q", "-m", "first")
        File(folder, "it's changed.txt").writeText("after\n")
        File(folder, "new.txt").writeText("new\n")
        server.open(folder.path).use { project ->
            val git = assertNotNull(project.fs.git)
            val status = assertNotNull(git.status(project.root))
            assertEquals(mapOf("${project.root}/it's changed.txt" to GitChange.Modified, "${project.root}/new.txt" to GitChange.Untracked), status.changes)
            // What the file was before, by a name that every shell on the way has to leave alone.
            assertEquals("before\n", git.committed("${project.root}/it's changed.txt", status))
        }
    }

    @Test
    fun aLanguageServerAndAScriptRunInTheProjectsFolderThere() = served { server, folder ->
        val program = File(folder, "fake-server")
        // Says where it runs and what it was given, as one message of the protocol, and waits for the end.
        program.writeText("#!/bin/sh\nbody=\"{\\\"at\\\":\\\"\$(pwd)\\\",\\\"flag\\\":\\\"\$1\\\",\\\"set\\\":\\\"\$FAKE_SETTING\\\"}\"\nprintf 'Content-Length: %d\\r\\n\\r\\n%s' \${#body} \"\$body\"\ncat >/dev/null\n")
        program.setExecutable(true)
        File(folder, "sub dir").mkdir()
        val fake = ServerCommand("Fake", mapOf(".fake" to "fake"), listOf(program.path, "--stdio"), mapOf("FAKE_SETTING" to "it's set"))
        val absent = ServerCommand("Absent", mapOf(".absent" to "absent"), listOf("kpui-no-such-server"))
        server.open(folder.path, listOf(fake, absent)).use { project ->
            assertEquals(listOf("Fake"), project.servers.map { it.name })
            val transport = assertNotNull(project.servers.single().connect("${project.root}/sub dir"))
            try {
                assertEquals("{\"at\":\"${project.root}/sub dir\",\"flag\":\"--stdio\",\"set\":\"it's set\"}", withTimeout(20_000) { transport.receive() })
            } finally {
                transport.close()
            }
            assertTrue(project.machine.home.startsWith("/"))
            assertTrue(project.machine.shell.startsWith("/"))
        }
    }

    @Test
    fun theTerminalsCommandReachesTheFolderThroughEveryShell() = served { server, folder ->
        File(folder, "it's a \"dir\" \\ with \$HOME!").mkdir()
        val started = CopyOnWriteArrayList<String>()
        val local = object : Shells {
            override val name = "sh"

            override suspend fun start(folder: String, columns: Int, rows: Int, command: String?): Shell {
                started += command!!
                throw IllegalStateException("no terminal in a test")
            }
        }
        server.open(folder.path).use { project ->
            val there = "${project.root}/it's a \"dir\" \\ with \$HOME!"
            assertFailsWith<IllegalStateException> { project.shells(local).start(there, 80, 24, "pwd; printf '%s\\n' \"it's \$TERM_PROGRAM\"") }
            // What the terminal would run, run by this machine's sh as the terminal runs it.
            val process = ProcessBuilder("/bin/sh", "-c", started.single()).redirectErrorStream(true).start()
            process.outputStream.close()
            val printed = process.inputStream.readBytes().decodeToString().lines().filter { "Pseudo-terminal" !in it && it.isNotBlank() }
            assertTrue(process.waitFor(30, TimeUnit.SECONDS))
            assertEquals(listOf(there, "it's kpui-editor"), printed.takeLast(2), printed.toString())
        }
    }

    @Test
    fun aWatchedFolderTellsWhatSomeoneElseWrote() = served { server, folder ->
        File(folder, "a.txt").writeText("a")
        server.open(folder.path).use { project ->
            val changed = CopyOnWriteArrayList<String>()
            project.fs.watch(project.root) { changed += it }.use {
                delay(500)
                File(folder, "b.txt").writeText("b")
                withTimeout(20_000) { while (changed.isEmpty()) delay(100) }
                assertEquals(listOf("${project.root}/b.txt"), changed.toList())
            }
        }
    }

    @Test
    fun saysWhyItCouldNotSignIn() = served { server, _ ->
        val stranger = assertFailsWith<RemoteException> { server.open(null, knows = false) }
        assertTrue("has not met ${TestSshd.NAME} before" in stranger.message.orEmpty(), stranger.message)
        val locked = assertFailsWith<RemoteException> { server.open(null, key = false) }
        assertTrue("did not let ${TestSshd.NAME} in" in locked.message.orEmpty(), locked.message)
        val nobody = assertFailsWith<RemoteException> { SshProject.open(SshAddress("127.0.0.1", port = TestSshd.freePort()), emptyList()) }
        assertTrue("refused" in nobody.message.orEmpty(), nobody.message)
    }

    @Test
    fun allThatIsStartedSharesOneConnection() = served { server, folder ->
        File(folder, "a.txt").writeText("a")
        // Not in the folder for temporary files: on macOS its path alone is almost as long as a socket's may be.
        val sockets = Files.createTempDirectory(File("/tmp").toPath(), "kpui").toFile()
        try {
            server.open(folder.path, shared = File(sockets, "%C").path).use { project ->
                assertEquals("a", project.fs.read("${project.root}/a.txt"))
                val made = sockets.listFiles().orEmpty().toList()
                assertEquals(1, made.size, made.toString())
            }
        } finally {
            sockets.deleteRecursively()
        }
    }

    private fun git(folder: File, vararg arguments: String): Boolean = try {
        ProcessBuilder(listOf("git", "-C", folder.path) + arguments).redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor() == 0
    } catch (missing: java.io.IOException) {
        false
    }
}

/** An `sshd` for the tests of one run: its own port, keys and settings in a folder of its own, and the settings for the `ssh` that reaches it. */
internal class TestSshd private constructor(val folder: File, private val process: Process) {
    /** Opens [path] on it; without [knows] this machine has not met the server, without [key] it has no key that the server takes. */
    suspend fun open(path: String?, commands: List<ServerCommand> = emptyList(), knows: Boolean = true, key: Boolean = true, shared: String? = null): SshProject {
        val settings = File(folder, when {
            !knows -> "stranger"
            !key -> "locked"
            else -> "client"
        })
        // Each test signs in by itself, or one that may not get in would ride on the connection of one that did.
        val options = listOf("-F", settings.path) +
            if (shared != null) listOf("-o", "ControlMaster=auto", "-o", "ControlPath=$shared", "-o", "ControlPersist=5") else listOf("-o", "ControlMaster=no", "-o", "ControlPath=none")
        return SshProject.open(SshAddress(NAME, path = path), commands, options = options)
    }

    companion object {
        /** What the server is called in the settings of the tests' `ssh`. */
        const val NAME = "kpui-test-server"

        /** Why there is no server, where there is none. */
        var why: String = ""
            private set

        /** The server, started when the first test asks; `null` where that cannot be done here. */
        val started: TestSshd? by lazy {
            try {
                start()
            } catch (failure: Exception) {
                why = failure.message ?: failure.toString()
                null
            }
        }

        fun freePort(): Int = ServerSocket(0).use { it.localPort }

        private fun find(name: String): String =
            (System.getenv("PATH").orEmpty().split(File.pathSeparatorChar) + listOf("/usr/sbin", "/usr/local/sbin", "/sbin"))
                .map { File(it, name) }.firstOrNull { it.canExecute() }?.path ?: throw IllegalStateException("$name is not installed")

        private fun run(vararg command: String) {
            val process = ProcessBuilder(*command).redirectErrorStream(true).start()
            val said = process.inputStream.readBytes().decodeToString()
            check(process.waitFor() == 0) { "${command.first()}: $said" }
        }

        private fun start(): TestSshd {
            check(File.separatorChar == '/') { "not on this system" }
            val sshd = find("sshd")
            find("ssh")
            val keygen = find("ssh-keygen")
            val folder = Files.createTempDirectory("kpui-sshd").toFile()
            folder.deleteOnExit()
            for (key in listOf("host_key", "client_key", "other_key")) run(keygen, "-q", "-t", "ed25519", "-N", "", "-f", File(folder, key).path)
            for (key in listOf("client_key", "other_key")) File(folder, key).setReadable(false, false).also { File(folder, key).setReadable(true, true) }
            File(folder, "authorized_keys").writeText(File(folder, "client_key.pub").readText())
            val port = freePort()
            File(folder, "known_hosts").writeText("[127.0.0.1]:$port ${File(folder, "host_key.pub").readText()}")
            File(folder, "no_hosts").writeText("")
            val user = System.getProperty("user.name")
            fun client(key: String, hosts: String) =
                "Host $NAME\n  HostName 127.0.0.1\n  Port $port\n  User $user\n  IdentityFile ${File(folder, key).path}\n  IdentitiesOnly yes\n" +
                    "  UserKnownHostsFile ${File(folder, hosts).path}\n  GlobalKnownHostsFile /dev/null\n  StrictHostKeyChecking yes\n  IdentityAgent none\n"
            File(folder, "client").writeText(client("client_key", "known_hosts"))
            File(folder, "stranger").writeText(client("client_key", "no_hosts"))
            File(folder, "locked").writeText(client("other_key", "known_hosts"))
            File(folder, "sshd_config").writeText(
                "Port $port\nListenAddress 127.0.0.1\nHostKey ${File(folder, "host_key").path}\nPidFile ${File(folder, "sshd.pid").path}\n" +
                    "AuthorizedKeysFile ${File(folder, "authorized_keys").path}\nStrictModes no\nUsePAM no\nPasswordAuthentication no\n" +
                    "KbdInteractiveAuthentication no\nPermitRootLogin yes\nSubsystem sftp internal-sftp\nLogLevel ERROR\n",
            )
            // As root it wants this folder, which a machine without a running sshd may lack.
            if (user == "root") File("/run/sshd").mkdirs()
            val process = ProcessBuilder(sshd, "-D", "-e", "-f", File(folder, "sshd_config").path).redirectErrorStream(true)
                .redirectOutput(File(folder, "sshd.log")).start()
            Runtime.getRuntime().addShutdownHook(Thread {
                process.destroy()
                folder.deleteRecursively()
            })
            repeat(100) {
                check(process.isAlive) { "sshd ended: ${File(folder, "sshd.log").readText().trim()}" }
                try {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200) }
                } catch (notYet: java.io.IOException) {
                    Thread.sleep(50)
                    return@repeat
                }
                // A server that runs but lets nobody in (an account that is locked, where it is not root's) is none to test against.
                try {
                    run("ssh", "-F", File(folder, "client").path, "-o", "BatchMode=yes", NAME, "true")
                } catch (refused: IllegalStateException) {
                    process.destroy()
                    throw IllegalStateException("its sshd lets nobody in: ${refused.message?.trim()}")
                }
                return TestSshd(folder, process)
            }
            process.destroy()
            throw IllegalStateException("sshd did not listen")
        }
    }
}
