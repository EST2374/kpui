package dev.kpui.editor.model

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** What goes to and from a terminal in which order; real shells run in the platforms' tests. */
class PtyShellTest {
    // A program that prints [prints], one a wait, and takes [takes] bytes at a time.
    private class Script(val prints: MutableList<ByteArray?>, val takes: Int) : PtyCalls {
        val got = ArrayList<Byte>()
        val log = ArrayList<String>()
        override val dispatcher: CoroutineDispatcher get() = Dispatchers.Default

        private var printing: ByteArray? = null

        override fun wait(writing: Boolean): Int {
            if (writing) return PtyCalls.WRITE
            printing = null
            return PtyCalls.READ
        }

        // Three bytes at most, as a terminal gives a line in parts.
        override fun read(buffer: ByteArray, offset: Int): Int {
            val rest = printing ?: run {
                if (prints.isEmpty()) return -1
                prints.removeAt(0) ?: return 0
            }
            val count = minOf(3, rest.size)
            rest.copyInto(buffer, offset, 0, count)
            printing = rest.copyOfRange(count, rest.size)
            return count
        }

        override fun write(bytes: ByteArray, offset: Int): Int {
            val count = minOf(takes, bytes.size - offset)
            for (i in 0 until count) got += bytes[offset + i]
            return count
        }

        override fun resize(columns: Int, rows: Int) {
            log += "$columns×$rows"
        }

        override fun wake() {
            check("closed" !in log)
        }

        override fun close() {
            log += "closed"
        }

        private var asked = 0
        override fun exitCode(): Int? = if (asked++ < 2) null else 3
    }

    @Test
    fun printsInPiecesAndEndsWithTheCode() = runTest {
        val script = Script(mutableListOf("hello\n".encodeToByteArray(), null, "bye".encodeToByteArray()), takes = 100)
        val shown = ArrayList<String>()
        assertEquals(3, PtyShell(script).run { shown += it.decodeToString() })
        assertEquals(listOf("hello\n", "bye"), shown)
        assertEquals(listOf("closed"), script.log)
    }

    @Test
    fun whatIsTypedGoesWholeAndInOrder() = runTest {
        val script = Script(mutableListOf(null, null, null), takes = 2)
        val shell = PtyShell(script)
        shell.send("echo".encodeToByteArray())
        shell.send(ByteArray(0))
        shell.send(" one\n".encodeToByteArray())
        shell.resize(100, 30)
        shell.resize(120, 40)
        shell.run { }
        assertEquals("echo one\n", script.got.toByteArray().decodeToString())
        assertEquals(listOf("120×40", "closed"), script.log, "only the last size counts")
        // Late keys reach nobody.
        shell.send("x".encodeToByteArray())
        shell.hangUp()
    }

    @Test
    fun readsWhatEndedAProcess() {
        assertEquals(0, PtyShell.exitCodeOf(0))
        assertEquals(127, PtyShell.exitCodeOf(127 shl 8))
        assertEquals(129, PtyShell.exitCodeOf(1))
    }
}
