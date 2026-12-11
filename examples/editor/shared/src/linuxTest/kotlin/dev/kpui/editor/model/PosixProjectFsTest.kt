package dev.kpui.editor.model

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import platform.posix.mkdir
import platform.posix.mkdtemp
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
    fun failsWithThePathInTheMessage() = runBlocking {
        val failure = assertFailsWith<IllegalStateException> { PosixProjectFs.read("$root/missing.kt") }
        assertTrue("missing.kt" in failure.message.orEmpty(), failure.message)
        Unit
    }

    @Test
    fun watchReportsAddedAndWrittenFiles() = runBlocking {
        val changes = Channel<String>(Channel.UNLIMITED)
        val watch = PosixProjectFs.watch(root) { changes.trySend(it) }!!
        PosixProjectFs.write("$root/New.kt", "x")
        assertEquals("$root/New.kt", withTimeout(5000) { changes.receive() })
        watch.close()
    }
}
