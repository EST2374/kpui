package dev.kpui.editor.model

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import platform.posix.mkdir
import platform.posix.mkdtemp
import platform.posix.stat
import platform.posix.system

@OptIn(ExperimentalForeignApi::class)
class PosixProjectFsTest {
    private val root: String = memScoped { mkdtemp("/tmp/kpui-editor-fs-XXXXXX".cstr.getPointer(this))!!.toKString() }

    @AfterTest
    fun removeFolder() {
        system("rm -rf '$root'")
    }

    @Test
    fun listsFoldersFirstThenFilesByName() = runBlocking {
        mkdir("$root/src", 0x1edu)
        PosixProjectFs.write("$root/b.kt", "")
        PosixProjectFs.write("$root/A.kt", "")
        val entries = PosixProjectFs.list(root)
        assertEquals(listOf("src", "A.kt", "b.kt"), entries.map { it.name })
        assertEquals(listOf(true, false, false), entries.map { it.isDirectory })
        assertEquals("$root/src", entries[0].path)
    }

    @Test
    fun readsWhatWasWrittenAsUtf8() = runBlocking {
        // Larger than one read, with characters of more than one byte.
        val text = "fun main() = println(\"Grüße, 世界\")\n".repeat(5000)
        PosixProjectFs.write("$root/Main.kt", text)
        assertEquals(text, PosixProjectFs.read("$root/Main.kt"))
        PosixProjectFs.write("$root/Main.kt", "short")
        assertEquals("short", PosixProjectFs.read("$root/Main.kt"))
    }

    @Test
    fun keepsTheHistoryInAFolderOfTheUsersOwn() = runBlocking {
        checkHistoryStore(FolderHistoryStore("$root/state/history")) {
            memScoped {
                val info = alloc<stat>()
                stat("$root/state/history", info.ptr)
                (info.st_mode.toInt() and 0x1ff).toString(8)
            }
        }
    }

    @Test
    fun onlyATextIsReadForASearch() = runBlocking {
        val path = "$root/file"
        // Longer than what is looked at, with a letter of two bytes across its end.
        val long = "x".repeat(BINARY_START - 1) + "ü".repeat(200_000)
        for (text in listOf("", "short", long, "x".repeat(BINARY_START), "x".repeat(BINARY_START) + "\u0000 far behind")) {
            PosixProjectFs.write(path, text)
            assertEquals(text, PosixProjectFs.readIfText(path))
        }
        for (binary in listOf("\u0000", "PNG\u0000", "x".repeat(BINARY_START - 1) + "\u0000" + long)) {
            PosixProjectFs.write(path, binary)
            assertNull(PosixProjectFs.readIfText(path))
        }
    }

    @Test
    fun readsAFileAsItIs() = runBlocking {
        system("printf '\\211PNG\\000\\377' > '$root/logo.png'")
        assertContentEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, -1), PosixProjectFs.readBytes("$root/logo.png", 6))
        val refused = assertFailsWith<IllegalStateException> { PosixProjectFs.readBytes("$root/logo.png", 5) }
        assertEquals("Cannot read $root/logo.png: it is larger than 5 B", refused.message)
    }

    @Test
    fun failsWithThePathInTheMessage() = runBlocking {
        val failure = assertFailsWith<IllegalStateException> { PosixProjectFs.read("$root/missing.kt") }
        assertTrue("missing.kt" in failure.message.orEmpty(), failure.message)
        Unit
    }

    @Test
    fun saysWhatAPathNamesAlsoThroughALink() = runBlocking {
        mkdir("$root/Über uns 日本", 0x1edu)
        PosixProjectFs.write("$root/Über uns 日本/App.kt", "fun main() {}")
        system("ln -s '$root/Über uns 日本' '$root/link'")
        assertEquals(true, PosixProjectFs.isFolder("$root/Über uns 日本"))
        assertEquals(false, PosixProjectFs.isFolder("$root/Über uns 日本/App.kt"))
        assertEquals(true, PosixProjectFs.isFolder("$root/link"), "a link to a folder is a folder")
        assertEquals(null, PosixProjectFs.isFolder("$root/gone"))
        assertEquals(listOf("$root/link/App.kt"), PosixProjectFs.list("$root/link").map { it.path })
        // The prompt on the real disk: the link among the folders, and a folder that is not there says so.
        val picker = PathPicker(PosixProjectFs, PathPicker.Mode.Folder, root, root)
        picker.open()
        assertEquals(listOf("link", "Über uns 日本"), picker.matches.map { it.name })
        picker.type("~/gone/")
        picker.settle()
        assertTrue("gone" in picker.problem.orEmpty(), picker.problem)
        assertEquals(null, picker.confirm())
    }

    @Test
    fun filesAreMadeRenamedAndDeleted() = runBlocking {
        val trash = PosixProjectFs.gio
        PosixProjectFs.gio = null
        try {
            val made = "$root/ui/widgets/Knopf ß.kt"
            PosixProjectFs.createFile(made)
            assertEquals("", PosixProjectFs.read(made))
            val twice = assertFailsWith<IllegalStateException> { PosixProjectFs.createFile(made) }
            assertTrue(made in twice.message.orEmpty(), twice.message)
            PosixProjectFs.createFolder("$root/docs")
            assertFailsWith<IllegalStateException> { PosixProjectFs.createFolder("$root/docs") }

            PosixProjectFs.write(made, "val x = 1")
            // Neither an empty folder nor a file is taken over, which rename(2) would do.
            assertFailsWith<IllegalStateException> { PosixProjectFs.rename("$root/ui", "$root/docs") }
            PosixProjectFs.write("$root/kept.txt", "kept")
            assertFailsWith<IllegalStateException> { PosixProjectFs.rename(made, "$root/kept.txt") }
            PosixProjectFs.rename("$root/ui", "$root/view")
            assertEquals("val x = 1", PosixProjectFs.read("$root/view/widgets/Knopf ß.kt"))
            assertEquals(null, PosixProjectFs.isFolder("$root/ui"))
            // To another folder and back; a folder does not go into itself.
            PosixProjectFs.rename("$root/view/widgets", "$root/docs/widgets")
            assertEquals("val x = 1", PosixProjectFs.read("$root/docs/widgets/Knopf ß.kt"))
            assertFailsWith<IllegalStateException> { PosixProjectFs.rename("$root/docs", "$root/docs/widgets/docs") }
            PosixProjectFs.rename("$root/docs/widgets", "$root/view/widgets")

            // A link in a deleted folder goes; what it points to stays.
            system("ln -s '$root/kept.txt' '$root/view/link.txt'; ln -s '$root' '$root/view/up'; ln -s /nowhere '$root/view/broken'")
            PosixProjectFs.delete("$root/view")
            assertEquals(listOf("docs", "kept.txt"), PosixProjectFs.list(root).map { it.name })
            assertEquals("kept", PosixProjectFs.read("$root/kept.txt"))
            assertFailsWith<IllegalStateException> { PosixProjectFs.delete("$root/view") }
        } finally {
            PosixProjectFs.gio = trash
        }
        Unit
    }

    @Test
    fun deletingGoesToTheTrashWhereThereIsOne() = runBlocking {
        val trash = PosixProjectFs.gio
        try {
            // Stands in for gio: writes down what it was asked, and moves nothing.
            system("printf '#!/bin/sh\\nprintf \"%%s|\" \"$@\" > \"$root/asked\"\\n[ ! -e \"$root/full\" ]\\n' > '$root/gio'; chmod +x '$root/gio'")
            PosixProjectFs.gio = "$root/gio"
            assertTrue(PosixProjectFs.deletesToTrash)
            val odd = "$root/-a \$(b) 'c'.txt"
            PosixProjectFs.write(odd, "")
            PosixProjectFs.delete(odd)
            assertEquals("trash|--|$odd|", PosixProjectFs.read("$root/asked"))
            PosixProjectFs.write("$root/full", "")
            val refused = assertFailsWith<IllegalStateException> { PosixProjectFs.delete(odd) }
            assertTrue("trash" in refused.message.orEmpty(), refused.message)
            assertEquals("", PosixProjectFs.read(odd), "not deleted for good instead")
        } finally {
            PosixProjectFs.gio = trash
        }
        Unit
    }

    @Test
    fun asksGitWhatChanged() = runBlocking {
        checkGit(PosixProjectFs, root) { command -> assertEquals(0, system("cd '$root'; $command"), command) }
    }

    @Test
    fun commitsAndRollsBack() = runBlocking {
        checkCommits(PosixProjectFs, root) { command -> assertEquals(0, system("cd '$root'; $command"), command) }
        assertEquals(0, system("rm -rf '$root' && mkdir '$root'"))
        checkWorktrees(PosixProjectFs, root) { command -> assertEquals(0, system("cd '$root'; $command"), command) }
    }

    @Test
    fun watchReportsAddedAndWrittenFiles() = runBlocking {
        val changes = Channel<String>(Channel.UNLIMITED)
        val watch = PosixProjectFs.watch(root) { changes.trySend(it) }!!
        PosixProjectFs.write("$root/New.kt", "x")
        assertEquals("$root/New.kt", withTimeout(5000) { changes.receive() })
        watch.close()
    }

    /** The kernel keeps so many events and no more, as when another branch is checked out. */
    @Test
    fun whereEventsWereLostEveryWatchedFileIsReported() = runBlocking {
        for (path in listOf("src/App.kt", "src/Util.kt", "docs/Guide.md", "other/Notes.md")) {
            system("mkdir -p '$root/${path.substringBefore('/')}'")
            PosixProjectFs.write("$root/$path", "")
        }
        val src = ArrayList<String>()
        val docs = ArrayList<String>()
        val watches = listOf(PosixProjectFs.watch("$root/src") { src += it }!!, PosixProjectFs.watch("$root/docs") { docs += it }!!)
        // As the kernel writes it: the descriptor -1, which is no folder's, IN_Q_OVERFLOW, and no name.
        val overflow = ByteArray(16)
        for (i in 0..3) overflow[i] = -1
        overflow[5] = 0x40
        PosixProjectFs.deliver(overflow, overflow.size)
        assertEquals(listOf("$root/src/App.kt", "$root/src/Util.kt"), src.sorted())
        assertEquals(listOf("$root/docs/Guide.md"), docs)
        for (watch in watches) watch.close()
        PosixProjectFs.deliver(overflow, overflow.size)
        assertEquals(2, src.size, "nobody watches any more")
    }
}
