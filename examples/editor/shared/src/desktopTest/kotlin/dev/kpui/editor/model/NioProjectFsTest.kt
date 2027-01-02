package dev.kpui.editor.model

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class NioProjectFsTest {
    @Test
    fun listsFoldersFirstAndReadsWhatItWrote() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor")
        root.resolve("b.kt").writeText("val b = 2")
        root.resolve("A.kt").writeText("val a = 1")
        root.resolve("src").createDirectory()

        val entries = NioProjectFs.list(root.toString())
        assertEquals(listOf("src", "A.kt", "b.kt"), entries.map { it.name })
        assertEquals(listOf(true, false, false), entries.map { it.isDirectory })

        val file = entries.single { it.name == "b.kt" }.path
        assertEquals("val b = 2", NioProjectFs.read(file))
        NioProjectFs.write(file, "val b = 3\nüber")
        assertEquals("val b = 3\nüber", NioProjectFs.read(file))
        root.toFile().deleteRecursively()
        Unit
    }

    @Test
    fun aFileKeepsItsRightsWhenItIsWritten() = runBlocking {
        // Windows has other rights, and every file is written in place there.
        assumeTrue(File.separatorChar == '/')
        val root = Files.createTempDirectory("kpui-editor")
        val script = root.resolve("build.sh").also { it.writeText("old") }
        for (rights in listOf("rwxr-x--x", "rw-rw-rw-", "rw-------")) {
            Files.setPosixFilePermissions(script, PosixFilePermissions.fromString(rights))
            val before = Files.getAttribute(script, "unix:ino")
            NioProjectFs.write(script.toString(), "new $rights")
            assertEquals("new $rights", NioProjectFs.read(script.toString()))
            assertEquals(rights, PosixFilePermissions.toString(Files.getPosixFilePermissions(script)))
            assertNotEquals(before, Files.getAttribute(script, "unix:ino"), "another file is in its place")
        }
        // One that may not be written stays, though the folder would let another take its place.
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("r--r--r--"))
        if (!Files.isWritable(script)) {
            val refused = assertFailsWith<IOException> { NioProjectFs.write(script.toString(), "no") }
            assertEquals("Cannot write $script: permission denied", refused.message)
            assertEquals("new rw-------", NioProjectFs.read(script.toString()))
        }
        assertEquals(listOf("build.sh"), NioProjectFs.list(root.toString()).map { it.name })
        root.toFile().deleteRecursively()
        Unit
    }

    @Test
    fun aLinkStaysALinkAndAFileKeepsItsOtherNames() = runBlocking {
        // Windows makes a link only for who may, and every file is written in place there.
        assumeTrue(File.separatorChar == '/')
        val root = Files.createTempDirectory("kpui-editor")
        val file = root.resolve("shared").createDirectory().resolve("config").also { it.writeText("old") }
        val link = Files.createSymbolicLink(root.resolve("config"), file)
        NioProjectFs.write(link.toString(), "through the link")
        assertEquals(file, Files.readSymbolicLink(link))
        assertEquals("through the link", NioProjectFs.read(file.toString()))

        val twin = Files.createLink(root.resolve("twin"), file)
        NioProjectFs.write(file.toString(), "both")
        assertEquals("both", NioProjectFs.read(twin.toString()))
        assertEquals(true, Files.isSameFile(file, twin))

        // Where nothing can be made beside it, it is written all the same.
        Files.delete(twin)
        file.parent.toFile().setWritable(false, false)
        NioProjectFs.write(file.toString(), "in place")
        assertEquals("in place", NioProjectFs.read(file.toString()))
        file.parent.toFile().setWritable(true, false)
        assertEquals(listOf("config"), NioProjectFs.list(file.parent.toString()).map { it.name })
        root.toFile().deleteRecursively()
        Unit
    }

    @Test
    fun aWriteThatFailsLeavesTheOldTextAndNothingBesideIt() = runBlocking {
        // On Windows every file is written in place.
        assumeTrue(File.separatorChar == '/')
        val root = Files.createTempDirectory("kpui-editor")
        val file = root.resolve("Main.kt").also { it.writeText("the old text") }
        assertFailsWith<IOException> {
            NioProjectFs.replace(file) {
                it.write(ByteBuffer.wrap("half".toByteArray()))
                throw IOException("No space left on device")
            }
        }
        assertEquals("the old text", NioProjectFs.read(file.toString()))
        assertEquals(listOf("Main.kt"), NioProjectFs.list(root.toString()).map { it.name })
        root.toFile().deleteRecursively()
        Unit
    }

    @Test
    fun readsAFileAsItIs() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor")
        val bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, -1)
        val file = root.resolve("logo.png").also { it.writeBytes(bytes) }
        assertContentEquals(bytes, NioProjectFs.readBytes(file.toString(), 6))
        val refused = assertFailsWith<IOException> { NioProjectFs.readBytes(file.toString(), 5) }
        assertEquals("Cannot read $file: it is larger than 5 B", refused.message)
        assertEquals("Cannot read $root/no.png: it is not there", assertFailsWith<IOException> { NioProjectFs.readBytes("$root/no.png", 5) }.message)
    }

    @Test
    fun onlyATextIsReadForASearch() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor")
        val path = "$root/file"
        // Longer than what is looked at, with a letter of two bytes across its end.
        val long = "x".repeat(BINARY_START - 1) + "ü".repeat(200_000)
        for (text in listOf("", "short", long, "x".repeat(BINARY_START), "x".repeat(BINARY_START) + "\u0000 far behind")) {
            NioProjectFs.write(path, text)
            assertEquals(text, NioProjectFs.readIfText(path))
        }
        for (binary in listOf("\u0000", "PNG\u0000", "x".repeat(BINARY_START - 1) + "\u0000" + long)) {
            NioProjectFs.write(path, binary)
            assertNull(NioProjectFs.readIfText(path))
        }
    }

    @Test
    fun onlyATextWithAMatchIsReadForASearchForIt() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor")
        val path = "$root/file"
        val wanted = ByteScan.of(SearchQuery("Needle"))!!
        // Longer than what is looked at first, with the match behind that, and at the very end.
        val long = "x".repeat(BINARY_START - 1) + "ü".repeat(200_000)
        for (text in listOf("needle", "a NEEDLE in the hay", long + "needle", "x".repeat(BINARY_START - 3) + "needle")) {
            NioProjectFs.write(path, text)
            assertEquals(text, NioProjectFs.readIfHas(path, wanted))
        }
        for (other in listOf("", "hay", long, "needl", "PNG\u0000needle", "x".repeat(BINARY_START - 1) + "\u0000needle")) {
            NioProjectFs.write(path, other)
            assertNull(NioProjectFs.readIfHas(path, wanted))
        }
    }

    @Test
    fun saysWhatAPathNamesAndWhyAFolderCannotBeListed() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor Über 日本")
        root.resolve("src").createDirectory()
        root.resolve("src/App.kt").writeText("fun main() {}")
        assertEquals(true, NioProjectFs.isFolder(root.resolve("src").toString()))
        assertEquals(false, NioProjectFs.isFolder(root.resolve("src/App.kt").toString()))
        assertNull(NioProjectFs.isFolder(root.resolve("gone").toString()))
        assertNull(NioProjectFs.isFolder("not\u0000a path"))

        val gone = assertFailsWith<IOException> { NioProjectFs.list(root.resolve("gone").toString()) }
        assertEquals("Cannot list ${root.resolve("gone")}: it is not there", gone.message)
        val file = assertFailsWith<IOException> { NioProjectFs.list(root.resolve("src/App.kt").toString()) }
        assertEquals("Cannot list ${root.resolve("src/App.kt")}: it is not a folder", file.message)
        val unread = assertFailsWith<IOException> { NioProjectFs.read(root.resolve("gone.kt").toString()) }
        assertEquals("Cannot read ${root.resolve("gone.kt")}: it is not there", unread.message)

        // A folder without the right to read it: a message, and it still counts as a folder.
        // Root may read everything, so there is nothing to see as root.
        val secret = root.resolve("secret").createDirectory()
        secret.toFile().setReadable(false, false)
        if (!Files.isReadable(secret)) {
            assertEquals(true, NioProjectFs.isFolder(secret.toString()))
            val denied = assertFailsWith<IOException> { NioProjectFs.list(secret.toString()) }
            assertEquals("Cannot list $secret: permission denied", denied.message)
        }
        secret.toFile().setReadable(true, false)
        root.toFile().deleteRecursively()
        Unit
    }

    @Test
    fun thePromptWalksARealDiskWithLinksAndFoldersItMayNotRead() = runBlocking {
        val folder = Files.createTempDirectory("kpui-editor-home")
        val home = folder.invariantSeparatorsPathString
        folder.resolve("Work/kpui/src").createDirectories()
        folder.resolve("Work/kpui/src/App.kt").writeText("fun main() {}")
        folder.resolve("Work/Über uns 日本").createDirectories()
        folder.resolve(".config").createDirectory()
        val secret = folder.resolve("Work/secret").createDirectory()
        // A link to a folder is a folder, listed under the link's own path; one that points nowhere is no folder.
        Files.createSymbolicLink(folder.resolve("Work/link"), folder.resolve("Work/kpui"))
        Files.createSymbolicLink(folder.resolve("Work/dangling"), folder.resolve("Work/nowhere"))
        secret.toFile().setReadable(false, false)

        // The home folder as the system writes it, on Windows with backslashes.
        val picker = PathPicker(NioProjectFs, PathPicker.Mode.Folder, folder.toString(), folder.toString())
        picker.open()
        assertEquals("~/", picker.text)
        assertEquals(listOf("Work"), picker.matches.map { it.name })
        picker.type("~/Work/")
        picker.settle()
        assertEquals(listOf("kpui", "link", "secret", "Über uns 日本"), picker.matches.map { it.name })
        picker.type("~/Work/link")
        assertEquals(PathPicker.Choice.OpenFolder("$home/Work/link"), picker.confirm())
        assertEquals(listOf("src"), NioProjectFs.list("$home/Work/link").map { it.name })
        assertEquals("$home/Work/link/src", NioProjectFs.list("$home/Work/link").single().path)
        picker.type("~/Work/über")
        assertEquals(PathPicker.Choice.OpenFolder("$home/Work/Über uns 日本"), picker.confirm())
        if (!Files.isReadable(secret)) {
            picker.type("~/Work/secret/")
            picker.settle()
            assertEquals("Cannot list $home/Work/secret: permission denied", picker.problem)
            assertNull(picker.confirm())
        }
        // The folder is deleted while the prompt shows it: going on says so, nothing breaks.
        picker.type("~/Work/kpui/")
        picker.settle()
        folder.resolve("Work/kpui").toFile().deleteRecursively()
        picker.type("~/Work/kpui/src/")
        picker.settle()
        assertEquals("Cannot list $home/Work/kpui/src: it is not there", picker.problem)
        picker.up()
        picker.up()
        assertEquals(listOf("secret", "Über uns 日本"), picker.matches.map { it.name }, "the link points nowhere now")

        secret.toFile().setReadable(true, false)
        folder.toFile().deleteRecursively()
        Unit
    }

    @Test
    fun filesAreMadeRenamedAndDeletedOnARealDisk() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor Über 日本")
        val trash = NioProjectFs.gio
        NioProjectFs.gio = null
        try {
            val made = root.resolve("ui/widgets/Knopf ß.kt")
            NioProjectFs.createFile(made.toString())
            assertEquals("", NioProjectFs.read(made.toString()))
            assertEquals("Cannot make $made: it is already there", assertFailsWith<IOException> { NioProjectFs.createFile(made.toString()) }.message)
            NioProjectFs.createFolder(root.resolve("docs").toString())
            assertFailsWith<IOException> { NioProjectFs.createFolder(root.resolve("docs").toString()) }

            NioProjectFs.write(made.toString(), "val x = 1")
            // An empty folder is not taken over, which a plain move would do on Linux.
            assertFailsWith<IOException> { NioProjectFs.rename(root.resolve("ui").toString(), root.resolve("docs").toString()) }
            NioProjectFs.rename(root.resolve("ui").toString(), root.resolve("view").toString())
            assertEquals("val x = 1", NioProjectFs.read(root.resolve("view/widgets/Knopf ß.kt").toString()))
            assertEquals(null, NioProjectFs.isFolder(root.resolve("ui").toString()))
            // To another folder and back; a folder does not go into itself.
            NioProjectFs.rename(root.resolve("view/widgets").toString(), root.resolve("docs/widgets").toString())
            assertEquals("val x = 1", NioProjectFs.read(root.resolve("docs/widgets/Knopf ß.kt").toString()))
            assertFailsWith<IOException> { NioProjectFs.rename(root.resolve("docs").toString(), root.resolve("docs/widgets/docs").toString()) }
            NioProjectFs.rename(root.resolve("docs/widgets").toString(), root.resolve("view/widgets").toString())

            // A link in a deleted folder goes; what it points to stays.
            root.resolve("kept.txt").writeText("kept")
            Files.createSymbolicLink(root.resolve("view/link.txt"), root.resolve("kept.txt"))
            Files.createSymbolicLink(root.resolve("view/up"), root)
            NioProjectFs.delete(root.resolve("view").toString())
            assertEquals(listOf("docs", "kept.txt"), NioProjectFs.list(root.toString()).map { it.name })
            assertFailsWith<IOException> { NioProjectFs.delete(root.resolve("view").toString()) }
        } finally {
            NioProjectFs.gio = trash
            root.toFile().deleteRecursively()
        }
        Unit
    }

    @Test
    fun asksGitWhatChanged() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor-git").toRealPath()
        try {
            for ((name, check) in listOf(
                "git" to ::checkGit, "commits" to ::checkCommits, "worktrees" to ::checkWorktrees,
            )) {
                val folder = Files.createDirectory(root.resolve(name))
                check(NioProjectFs, folder.invariantSeparatorsPathString) { command -> sh(folder.toFile(), command) }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
        Unit
    }

    @Test
    fun startsNoProgramThatARepositoryNames() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor-git").toRealPath()
        try {
            val settings = root.resolve("settings").toString()
            val git = NioProjectFs.gitWith(mapOf("GIT_CONFIG_GLOBAL" to settings, "GIT_CONFIG_SYSTEM" to "/dev/null"))
            checkProgramsOfSettings(git, NioProjectFs, root.toString(), settings) { command ->
                val process = ProcessBuilder("sh", "-c", command).directory(root.toFile()).redirectErrorStream(true).start()
                val said = process.inputStream.bufferedReader().readText()
                assertEquals(0, process.waitFor(), "$command: $said")
            }
        } finally {
            root.toFile().deleteRecursively()
        }
        Unit
    }

    @Test
    fun aWatchedFolderReportsANewFile() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor-watch")
        val seen = java.util.concurrent.LinkedBlockingQueue<String>()
        val watch = NioProjectFs.watch(root.toString()) { seen.add(it) }!!
        root.resolve("New.kt").writeText("val x = 1")
        // The service polls on some systems: up to ten seconds.
        val path = seen.poll(10, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(root.resolve("New.kt").invariantSeparatorsPathString, path)
        watch.close()
        root.toFile().deleteRecursively()
        Unit
    }

    @Test
    fun whatIsWrittenHereIsReportedByItsOwnNameAlone() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor-watch")
        val file = root.resolve("Main.kt").also { it.writeText("old") }
        val seen = java.util.concurrent.LinkedBlockingQueue<String>()
        val watch = NioProjectFs.watch(root.toString()) { seen.add(it) }!!
        NioProjectFs.write(file.toString(), "new")
        root.resolve("Last.kt").writeText("")
        val names = ArrayList<String>()
        while (names.lastOrNull() != "Last.kt") names += (seen.poll(10, java.util.concurrent.TimeUnit.SECONDS) ?: break).let { File(it).name }
        assertEquals(listOf("Main.kt", "Last.kt"), names.distinct())
        watch.close()
        root.toFile().deleteRecursively()
        Unit
    }

    @Test
    fun manyFilesAtOnceAreAllReported() = runBlocking {
        val root = Files.createTempDirectory("kpui-editor-watch")
        val names = (1..3_000).map { "File$it.kt" }
        for (name in names) root.resolve(name).writeText("1")
        val seen = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val blocked = java.util.concurrent.CountDownLatch(1)
        // Java keeps 512 events of a folder for one who does not come to fetch them.
        val watch = NioProjectFs.watch(root.toString()) { path ->
            blocked.await()
            seen.add(path.substringAfterLast('/'))
        }!!
        for (name in names) root.resolve(name).writeText("22")
        blocked.countDown()
        val until = System.nanoTime() + 10_000_000_000
        while (seen.size < names.size && System.nanoTime() < until) Thread.sleep(20)
        assertEquals(emptyList(), names - seen)
        watch.close()
        root.toFile().deleteRecursively()
        Unit
    }
}
