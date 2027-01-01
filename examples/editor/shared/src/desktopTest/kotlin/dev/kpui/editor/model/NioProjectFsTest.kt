package dev.kpui.editor.model

import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
        val home = Files.createTempDirectory("kpui-editor-home")
        home.resolve("Work/kpui/src").createDirectories()
        home.resolve("Work/kpui/src/App.kt").writeText("fun main() {}")
        home.resolve("Work/Über uns 日本").createDirectories()
        home.resolve(".config").createDirectory()
        val secret = home.resolve("Work/secret").createDirectory()
        // A link to a folder is a folder, listed under the link's own path; one that points nowhere is no folder.
        Files.createSymbolicLink(home.resolve("Work/link"), home.resolve("Work/kpui"))
        Files.createSymbolicLink(home.resolve("Work/dangling"), home.resolve("Work/nowhere"))
        secret.toFile().setReadable(false, false)

        val picker = PathPicker(NioProjectFs, PathPicker.Mode.Folder, home.toString(), home.toString())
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
            assertEquals("Cannot list $secret: permission denied", picker.problem)
            assertNull(picker.confirm())
        }
        // The folder is deleted while the prompt shows it: going on says so, nothing breaks.
        picker.type("~/Work/kpui/")
        picker.settle()
        home.resolve("Work/kpui").toFile().deleteRecursively()
        picker.type("~/Work/kpui/src/")
        picker.settle()
        assertEquals("Cannot list $home/Work/kpui/src: it is not there", picker.problem)
        picker.up()
        picker.up()
        assertEquals(listOf("secret", "Über uns 日本"), picker.matches.map { it.name }, "the link points nowhere now")

        secret.toFile().setReadable(true, false)
        home.toFile().deleteRecursively()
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
            val shell = { command: String ->
                val process = ProcessBuilder("sh", "-c", command).directory(root.toFile()).redirectErrorStream(true).start()
                val said = process.inputStream.bufferedReader().readText()
                assertEquals(0, process.waitFor(), "$command: $said")
            }
            checkGit(NioProjectFs, root.toString(), shell)
            root.toFile().deleteRecursively()
            Files.createDirectory(root)
            checkCommits(NioProjectFs, root.toString(), shell)
            root.toFile().deleteRecursively()
            Files.createDirectory(root)
            checkWorktrees(NioProjectFs, root.toString(), shell)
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
        assertEquals(root.resolve("New.kt").toString(), path)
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
