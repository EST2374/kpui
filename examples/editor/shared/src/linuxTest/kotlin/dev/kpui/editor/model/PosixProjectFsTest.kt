package dev.kpui.editor.model

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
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
import platform.linux.getrlimit
import platform.linux.rlimit
import platform.linux.setrlimit
import platform.posix.SIGXFSZ
import platform.posix.SIG_IGN
import platform.posix.W_OK
import platform.posix.access
import platform.posix.getenv
import platform.posix.mkdir
import platform.posix.mkdtemp
import platform.posix.setenv
import platform.posix.signal
import platform.posix.stat
import platform.posix.system
import platform.posix.unsetenv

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

    // The number and the rights of the file at path.
    private fun marks(path: String): Pair<ULong, String> = memScoped {
        val info = alloc<stat>()
        assertEquals(0, stat(path, info.ptr), path)
        info.st_ino to (info.st_mode.toInt() and 0xfff).toString(8)
    }

    @Test
    fun aFileKeepsItsRightsWhenItIsWritten() = runBlocking {
        val script = "$root/build.sh"
        PosixProjectFs.write(script, "old")
        for (rights in listOf("751", "666", "600")) {
            system("chmod $rights '$script'")
            val (before) = marks(script)
            PosixProjectFs.write(script, "new $rights")
            assertEquals("new $rights", PosixProjectFs.read(script))
            assertEquals(rights, marks(script).second)
            assertNotEquals(before, marks(script).first, "another file is in its place")
        }
        // One that may not be written stays, though the folder would let another take its place.
        system("chmod 444 '$script'")
        if (access(script, W_OK) != 0) {
            assertFailsWith<IllegalStateException> { PosixProjectFs.write(script, "no") }
            assertEquals("new 600", PosixProjectFs.read(script))
        }
        assertEquals(listOf("build.sh"), PosixProjectFs.list(root).map { it.name })
    }

    @Test
    fun aLinkStaysALinkAndAFileKeepsItsOtherNames() = runBlocking {
        system("mkdir '$root/shared'; echo old > '$root/shared/config'; ln -s shared/config '$root/config'")
        PosixProjectFs.write("$root/config", "through the link")
        assertEquals(0, system("[ -L '$root/config' ]"))
        assertEquals("through the link", PosixProjectFs.read("$root/shared/config"))

        system("ln '$root/shared/config' '$root/twin'")
        PosixProjectFs.write("$root/shared/config", "both")
        assertEquals("both", PosixProjectFs.read("$root/twin"))
        assertEquals(marks("$root/twin").first, marks("$root/shared/config").first)

        // Where nothing can be made beside it, it is written all the same.
        system("rm '$root/twin'; chmod 555 '$root/shared'")
        PosixProjectFs.write("$root/shared/config", "in place")
        assertEquals("in place", PosixProjectFs.read("$root/shared/config"))
        system("chmod 755 '$root/shared'")
        assertEquals(listOf("config"), PosixProjectFs.list("$root/shared").map { it.name })
    }

    /** A limit on how large a file may get stands for a disk that is full. */
    @Test
    fun aWriteThatFailsLeavesTheOldTextAndNothingBesideIt() = runBlocking {
        PosixProjectFs.write("$root/Main.kt", "the old text")
        // RLIMIT_FSIZE, which Kotlin's bindings leave out.
        val fileSize = 1
        memScoped {
            val before = alloc<rlimit>()
            assertEquals(0, getrlimit(fileSize, before.ptr))
            val little = alloc<rlimit>()
            little.rlim_cur = 4096u
            little.rlim_max = before.rlim_max
            // Else it ends the program.
            val handler = signal(SIGXFSZ, SIG_IGN)
            assertEquals(0, setrlimit(fileSize, little.ptr))
            try {
                val full = assertFailsWith<IllegalStateException> { PosixProjectFs.write("$root/Main.kt", "x".repeat(10_000)) }
                assertTrue("$root/Main.kt" in full.message.orEmpty(), full.message)
            } finally {
                setrlimit(fileSize, before.ptr)
                signal(SIGXFSZ, handler)
            }
        }
        assertEquals("the old text", PosixProjectFs.read("$root/Main.kt"))
        assertEquals(listOf("Main.kt"), PosixProjectFs.list(root).map { it.name })
    }

    @Test
    fun whatIsWrittenHereIsReportedByItsOwnNameAlone() = runBlocking {
        PosixProjectFs.write("$root/Main.kt", "old")
        val changes = Channel<String>(Channel.UNLIMITED)
        val watch = PosixProjectFs.watch(root) { changes.trySend(it) }!!
        PosixProjectFs.write("$root/Main.kt", "new")
        PosixProjectFs.write("$root/Last.kt", "")
        val names = ArrayList<String>()
        withTimeout(5000) { while (names.lastOrNull() != "Last.kt") names += changes.receive().substringAfterLast('/') }
        assertEquals(listOf("Main.kt", "Last.kt"), names.distinct())
        watch.close()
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
    fun onlyATextWithAMatchIsReadForASearchForIt() = runBlocking {
        val path = "$root/file"
        val wanted = ByteScan.of(SearchQuery("Needle"))!!
        // Longer than what is looked at first, with the match behind that, and at the very end.
        val long = "x".repeat(BINARY_START - 1) + "ü".repeat(200_000)
        for (text in listOf("needle", "a NEEDLE in the hay", long + "needle", "x".repeat(BINARY_START - 3) + "needle")) {
            PosixProjectFs.write(path, text)
            assertEquals(text, PosixProjectFs.readIfHas(path, wanted))
        }
        for (other in listOf("", "hay", long, "needl", "PNG\u0000needle", "x".repeat(BINARY_START - 1) + "\u0000needle")) {
            PosixProjectFs.write(path, other)
            assertNull(PosixProjectFs.readIfHas(path, wanted))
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
    fun saysWhereALinkLeadsOutOfAFolder() {
        assertEquals(0, system("cd '$root' && mkdir -p app/src beside && ln -s ../beside app/out && ln -s ../beside/new app/nothing && ln -s src app/in && ln -s app link"))
        for (inside in listOf("app", "app/src", "app/in", "app/in/New.kt", "app/new/deep/New.kt")) assertEquals(false, PosixProjectFs.leadsOut("$root/app", "$root/$inside"), inside)
        for (outside in listOf("app/out", "app/out/x", "app/out/deep/x", "app/nothing", "beside")) assertEquals(true, PosixProjectFs.leadsOut("$root/app", "$root/$outside"), outside)
        assertEquals(false, PosixProjectFs.leadsOut("$root/link", "$root/link/src"))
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
    fun startsNoProgramThatARepositoryNames() = runBlocking {
        val before = listOf("GIT_CONFIG_GLOBAL", "GIT_CONFIG_SYSTEM").associateWith { getenv(it)?.toKString() }
        try {
            setenv("GIT_CONFIG_GLOBAL", "$root/settings", 1)
            setenv("GIT_CONFIG_SYSTEM", "/dev/null", 1)
            checkProgramsOfSettings(assertNotNull(PosixProjectFs.git), PosixProjectFs, root, "$root/settings") { command -> assertEquals(0, system("cd '$root'; $command"), command) }
        } finally {
            for ((name, value) in before) if (value == null) unsetenv(name) else setenv(name, value, 1)
        }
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
