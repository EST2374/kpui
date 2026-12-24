package dev.kpui.editor.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Runs [start]ed programs at a real pseudo-terminal in [folder]; the same for the JVM and natively. */
internal suspend fun checkShells(folder: String, start: (command: List<String>, columns: Int, rows: Int) -> Shell) = withContext(Dispatchers.Default) {
    // What a command prints until it ends, and its code.
    suspend fun printed(vararg command: String): Pair<String, Int> {
        val out = StringBuilder()
        val code = withTimeout(20_000) { start(command.toList(), 80, 24).run { out.append(it.decodeToString()) } }
        return out.toString().replace("\r\n", "\n") to code
    }

    // A terminal, its own session's, of the size asked for.
    assertEquals("24 80\nyes\n" to 7, printed("/bin/sh", "-c", "stty size; test -t 0 && test -t 1 && : > /dev/tty && echo yes; exit 7"))
    // SIGPIPE ends a program as it should, and no file of the editor's is open in it.
    assertEquals("0" to 0, printed("/bin/sh", "-c", "sleep 0; sh -c 'kill -PIPE $$'; test $? = 141 && printf 0"))
    // The command of the editor: the folder, the variables, and a shell that is not there.
    val command = PtyShell.command(folder, "/bin/sh")
    assertEquals("xterm-256color\n" to 0, printed(*(command.dropLast(1) + listOf("sh", "-c", "echo \$TERM")).toTypedArray()))
    assertEquals(127, printed(*PtyShell.command(folder, "/no/such/shell").toTypedArray()).second)

    // One command, in the words of `sh` whatever shell starts it.
    val line = "out='a b'; echo \"\$out\" \"it's\" \$((1+2)); test -t 0 && exit 3"
    assertEquals("a b it's 3\n" to 3, printed(*PtyShell.command(folder, "/bin/sh", line).toTypedArray()))

    // Typed at, made larger, and interrupted.
    coroutineScope {
        val shell = start(command, 80, 24)
        val out = StringBuilder()
        val running = async { shell.run { out.append(it.decodeToString()) } }
        suspend fun until(text: String) = withTimeout(20_000) { while (text !in out) delay(5) }
        shell.send("PS1=; pwd; echo re\"\"ady\n".encodeToByteArray())
        until("ready")
        assertTrue(folder in out, "$out")
        shell.resize(120, 40)
        shell.send("stty size\n".encodeToByteArray())
        until("40 120")
        shell.send("sleep 100; echo inter\"\"rupted\n".encodeToByteArray())
        delay(300)
        shell.send(byteArrayOf(3))
        shell.send("echo go\"\"es on\n".encodeToByteArray())
        until("goes on")
        // More than the terminal takes at once, in one paste.
        shell.send("stty -echo; wc -c <<'END'\n".encodeToByteArray())
        shell.send("${"x".repeat(99)}\n".repeat(2000).encodeToByteArray())
        shell.send("END\n".encodeToByteArray())
        until("200000")
        // Closing the terminal ends the shell and what runs in it.
        shell.send("echo pid=$$; sleep 100\n".encodeToByteArray())
        until("pid=")
        delay(200)
        shell.hangUp()
        assertEquals(129, withTimeout(20_000) { running.await() }, "ended by SIGHUP")
    }

    // A lot of output, slowly taken: nothing is lost.
    var bytes = 0L
    var steps = 0
    withTimeout(60_000) {
        start(listOf("/bin/sh", "-c", "yes 123456789 | head -n 200000"), 80, 24).run {
            bytes += it.size
            if (steps++ % 50 == 0) delay(1)
        }
    }
    assertEquals(200_000L * 11, bytes)
}
