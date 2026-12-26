package dev.kpui.editor.model

import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.value
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import platform.windows.CloseHandle
import platform.windows.GetExitCodeProcess
import platform.windows.GetTempPathW
import platform.windows.INFINITE
import platform.windows.WaitForSingleObject

@OptIn(ExperimentalForeignApi::class)
class WindowsProjectFsTest {
    private val root: String = memScoped {
        val buffer = allocArray<UShortVar>(1024)
        GetTempPathW(1024u, buffer)
        PathText.normalize(buffer.toKStringFromUtf16()) + "/kpui-editor-fs-" + Random.nextLong().toULong().toString(16)
    }.also { runBlocking { WindowsProjectFs.createFolder(it) } }

    @AfterTest
    fun removeFolder() = runBlocking {
        WindowsProjectFs.recycle = false
        try {
            WindowsProjectFs.delete(root)
        } finally {
            WindowsProjectFs.recycle = true
        }
    }

    @Test
    fun listsFoldersFirstThenFilesByName() = runBlocking {
        WindowsProjectFs.createFolder("$root/src")
        WindowsProjectFs.write("$root/b.kt", "")
        WindowsProjectFs.write("$root/A.kt", "")
        val entries = WindowsProjectFs.list(root)
        assertEquals(listOf("src", "A.kt", "b.kt"), entries.map { it.name })
        assertEquals(listOf(true, false, false), entries.map { it.isDirectory })
        assertEquals("$root/src", entries[0].path)
    }

    @Test
    fun readsWhatWasWrittenAsUtf8() = runBlocking {
        // Larger than one read, with characters of more than one byte, and lines as Linux ends them.
        val text = "fun main() = println(\"Grüße, 世界\")\n".repeat(5000)
        WindowsProjectFs.write("$root/Main.kt", text)
        assertEquals(text, WindowsProjectFs.read("$root/Main.kt"))
        WindowsProjectFs.write("$root/Main.kt", "short")
        assertEquals("short", WindowsProjectFs.read("$root/Main.kt"), "cut after the new text")
    }

    @Test
    fun failsWithThePathInTheMessage() = runBlocking {
        val failure = assertFailsWith<IllegalStateException> { WindowsProjectFs.read("$root/missing.kt") }
        assertTrue("missing.kt" in failure.message.orEmpty(), failure.message)
        Unit
    }

    @Test
    fun saysWhatAPathNamesAlsoThroughAJunction() = runBlocking {
        WindowsProjectFs.createFolder("$root/Über uns 日本")
        WindowsProjectFs.write("$root/Über uns 日本/App.kt", "fun main() {}")
        // A junction is the link to a folder that needs no rights to make.
        run("cmd.exe", "/c", "mklink", "/J", "$root/link".replace('/', '\\'), "$root/Über uns 日本".replace('/', '\\'))
        assertEquals(true, WindowsProjectFs.isFolder("$root/Über uns 日本"))
        assertEquals(false, WindowsProjectFs.isFolder("$root/Über uns 日本/App.kt"))
        assertEquals(true, WindowsProjectFs.isFolder("$root/link"), "a link to a folder is a folder")
        assertEquals(null, WindowsProjectFs.isFolder("$root/gone"))
        assertEquals(listOf("$root/link/App.kt"), WindowsProjectFs.list("$root/link").map { it.path })
        val picker = PathPicker(WindowsProjectFs, PathPicker.Mode.Folder, root, root)
        picker.open()
        assertEquals(listOf("link", "Über uns 日本"), picker.matches.map { it.name })
    }

    @Test
    fun filesAreMadeRenamedAndDeleted() = runBlocking {
        WindowsProjectFs.recycle = false
        try {
            val made = "$root/ui/widgets/Knopf ß.kt"
            WindowsProjectFs.createFile(made)
            assertEquals("", WindowsProjectFs.read(made))
            val twice = assertFailsWith<IllegalStateException> { WindowsProjectFs.createFile(made) }
            assertTrue(made in twice.message.orEmpty(), twice.message)
            WindowsProjectFs.createFolder("$root/docs")
            assertFailsWith<IllegalStateException> { WindowsProjectFs.createFolder("$root/docs") }

            WindowsProjectFs.write(made, "val x = 1")
            // Neither a folder nor a file is taken over.
            assertFailsWith<IllegalStateException> { WindowsProjectFs.rename("$root/ui", "$root/docs") }
            WindowsProjectFs.write("$root/kept.txt", "kept")
            assertFailsWith<IllegalStateException> { WindowsProjectFs.rename(made, "$root/kept.txt") }
            WindowsProjectFs.rename("$root/ui", "$root/view")
            assertEquals("val x = 1", WindowsProjectFs.read("$root/view/widgets/Knopf ß.kt"))
            assertEquals(null, WindowsProjectFs.isFolder("$root/ui"))
            // Only other letters: the same file to Windows, renamed all the same.
            WindowsProjectFs.rename("$root/view/widgets/Knopf ß.kt", "$root/view/widgets/KNOPF ß.kt")
            assertEquals(listOf("KNOPF ß.kt"), WindowsProjectFs.list("$root/view/widgets").map { it.name })

            // A junction in a deleted folder goes; what it points to stays. A read-only file goes too.
            run("cmd.exe", "/c", "mklink", "/J", "$root/view/up".replace('/', '\\'), "$root/docs".replace('/', '\\'))
            WindowsProjectFs.write("$root/docs/inside.txt", "inside")
            WindowsProjectFs.write("$root/view/locked.txt", "")
            run("attrib.exe", "+R", "$root/view/locked.txt".replace('/', '\\'))
            WindowsProjectFs.delete("$root/view")
            assertEquals(listOf("docs", "kept.txt"), WindowsProjectFs.list(root).map { it.name })
            assertEquals("inside", WindowsProjectFs.read("$root/docs/inside.txt"))
            assertFailsWith<IllegalStateException> { WindowsProjectFs.delete("$root/view") }
        } finally {
            WindowsProjectFs.recycle = true
        }
        Unit
    }

    @Test
    fun asksGitWhatChanged() = runBlocking {
        val sh = gitShell() ?: return@runBlocking println("no Git for Windows: skipped")
        checkGit(WindowsProjectFs, root) { command -> assertEquals(0, run(sh, "-c", "cd \"\$0\" && $command", root), command) }
    }

    // checkCommits names a file Star*.kt, which Windows has no room for: a commit of its own here,
    // whose message goes to git on its input.
    @Test
    fun commitsWithAMessageOnItsInput() = runBlocking {
        val sh = gitShell() ?: return@runBlocking println("no Git for Windows: skipped")
        val git = assertNotNull(WindowsProjectFs.git)
        assertEquals(0, run(sh, "-c", "cd \"\$0\" && export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null && git init -q -b main && git config user.name T && git config user.email t@example.org && git config commit.gpgsign false", root))
        WindowsProjectFs.write("$root/One.kt", "one\n")
        val status = assertNotNull(git.files(root))
        val message = "First\n\nWith \"quotes\", # a hash and Grüße " + "long ".repeat(20_000)
        assertNull(git.commit(root, listOf("$root/One.kt"), status, message))
        assertEquals(message.trim(), git.lastMessage(root)?.trim())
    }

    @Test
    fun watchReportsAddedAndWrittenFiles() = runBlocking {
        val changes = Channel<String>(Channel.UNLIMITED)
        val watch = WindowsProjectFs.watch(root) { changes.trySend(it) }!!
        WindowsProjectFs.write("$root/New.kt", "x")
        assertEquals("$root/New.kt", withTimeout(5000) { changes.receive() })
        watch.close()
        // A second watch of the folder after the first was closed works as the first did.
        val again = WindowsProjectFs.watch(root) { changes.trySend(it) }!!
        while (changes.tryReceive().isSuccess) Unit
        WindowsProjectFs.write("$root/Other.kt", "y")
        assertEquals("$root/Other.kt", withTimeout(5000) { changes.receive() })
        again.close()
    }

    // Git for Windows' sh, beside its git.
    private fun gitShell(): String? {
        val git = WindowsPrograms.find("git") ?: return null
        val top = PathText.parent(PathText.parent(PathText.normalize(git)) ?: return null) ?: return null
        return listOf("$top/bin/sh.exe", "$top/usr/bin/sh.exe").firstOrNull { runBlocking { WindowsProjectFs.isFolder(it) } == false }
    }

    // Runs a program to its end and gives its exit code.
    private fun run(vararg command: String): Int {
        val process = WindowsPrograms.start(command.toList(), null, emptyMap(), null, null, null)
        WaitForSingleObject(process, INFINITE)
        val code = memScoped {
            val exit = alloc<UIntVar>()
            GetExitCodeProcess(process, exit.ptr)
            exit.value.toInt()
        }
        CloseHandle(process)
        return code
    }
}
