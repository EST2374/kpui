package dev.kpui.editor.model

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Starts shells for the editor's terminal, and programs in the same way. */
interface Shells {
    /** What the user's shell is called, as `fish`. */
    val name: String

    /**
     * Starts it in [folder] at a terminal of [columns] by [rows]; throws where it cannot. With a
     * [command] it runs that, in the words of `sh` whatever the user's shell is, and ends with it.
     */
    suspend fun start(folder: String, columns: Int, rows: Int, command: String? = null): Shell
}

/** A shell that runs at a terminal of its own. */
interface Shell {
    /**
     * Gives [output] what the shell and its programs print until it ends, and returns its exit
     * code. While [output] works nothing more is read, so a program that prints faster than
     * the terminal shows waits. Called once for every shell that was started, also after
     * [hangUp], since it gives back what the terminal took; for the same reason it cannot be cancelled.
     */
    suspend fun run(output: suspend (ByteArray) -> Unit): Int

    /** Hands it what was typed. */
    fun send(bytes: ByteArray)

    /** Tells it that the terminal has another size. */
    fun resize(columns: Int, rows: Int)

    /** Takes the terminal away, which ends the shell and what runs in front in it, as closing a window does. */
    fun hangUp()
}

/**
 * What a [PtyShell] needs of the system: the editor's side of a pseudo-terminal that a program
 * was started at. Nothing but [wait] waits; the calls come one at a time.
 */
interface PtyCalls {
    /** Where [wait] may block a thread. */
    val dispatcher: CoroutineDispatcher

    /**
     * Waits until there is something to read or the program is gone ([READ]), until it takes
     * input where [writing] ([WRITE]), or until [wake] was called; the answer says which.
     */
    fun wait(writing: Boolean): Int

    /** Reads into [buffer] from [offset]: how many bytes, 0 when there are none now, -1 when there will be none. */
    fun read(buffer: ByteArray, offset: Int): Int

    /** Writes [bytes] from [offset], and says how many of them went. */
    fun write(bytes: ByteArray, offset: Int): Int

    /** Sets the terminal's size. */
    fun resize(columns: Int, rows: Int)

    /** Ends the [wait] that is on or comes next; the one call that comes from any thread. */
    fun wake()

    /** Closes the terminal, which hangs up on the program. */
    fun close()

    /** The program's exit code once it has ended, or `null`; 128 and more for a signal, as shells say it. */
    fun exitCode(): Int?

    companion object {
        /** There is something to read, or an end. */
        const val READ = 1

        /** Input would be taken. */
        const val WRITE = 2
    }
}

/**
 * A [Shell] at a pseudo-terminal, the same on the JVM and natively: one thread waits for the
 * program's output, for room for its input, and for what the editor wants, so nothing wakes
 * up while nothing happens.
 */
class PtyShell(private val calls: PtyCalls) : Shell {
    private val input = Channel<ByteArray>(Channel.UNLIMITED)
    private val size = Channel<Pair<Int, Int>>(Channel.CONFLATED)

    @Volatile private var ending = false

    // Whoever wakes the thread must not do so on a terminal that was just closed: its number
    // may be another file's by then.
    private val open = Mutex()
    private var closed = false

    private inline fun alone(work: () -> Unit) {
        while (!open.tryLock()) Unit
        try {
            work()
        } finally {
            open.unlock()
        }
    }

    private fun wake() = alone { if (!closed) calls.wake() }

    override fun send(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        input.trySend(bytes)
        wake()
    }

    override fun resize(columns: Int, rows: Int) {
        size.trySend(columns to rows)
        wake()
    }

    override fun hangUp() {
        ending = true
        wake()
    }

    override suspend fun run(output: suspend (ByteArray) -> Unit): Int = withContext(NonCancellable + calls.dispatcher) {
        try {
            shuttle(output)
        } finally {
            alone {
                closed = true
                calls.close()
            }
        }
        ended()
    }

    private suspend fun shuttle(output: suspend (ByteArray) -> Unit) {
        val buffer = ByteArray(BUFFER)
        var waiting = ByteArray(0)
        var sent = 0
        while (true) {
            if (sent == waiting.size) {
                waiting = input.tryReceive().getOrNull() ?: ByteArray(0)
                sent = 0
            }
            val ready = calls.wait(writing = sent < waiting.size)
            if (ending) return
            size.tryReceive().getOrNull()?.let { (columns, rows) -> calls.resize(columns, rows) }
            if (ready and PtyCalls.READ != 0) {
                // A terminal hands out a few thousand bytes at a time: together they are one
                // step of the editor's.
                var count = 0
                var over = false
                while (count < BUFFER && !over) {
                    val got = calls.read(buffer, count)
                    if (got == 0) break
                    if (got < 0) over = true else count += got
                }
                if (count > 0) output(buffer.copyOf(count))
                if (over) return
            }
            if (ready and PtyCalls.WRITE != 0) sent += calls.write(waiting, sent)
        }
    }

    // A shell that was hung up on ends in a moment. One that does not want to is left alone.
    private suspend fun ended(): Int {
        repeat(ENDING_TRIES) {
            calls.exitCode()?.let { return it }
            delay(ENDING_STEP)
        }
        return calls.exitCode() ?: -1
    }

    companion object {
        private const val BUFFER = 64 * 1024
        private const val ENDING_TRIES = 100
        private const val ENDING_STEP = 20L

        /**
         * The command that starts [shell] in [folder] as at a terminal like xterm. `posix_spawn`
         * takes no folder on older systems, so `sh` goes there and makes way for the shell; the
         * folder and the shell are arguments, never read as code.
         *
         * A [run] command is for `sh`, but starts from the user's shell, which knows where the
         * tools are: an editor started from the desktop's menu has not read its settings. The
         * shells quote differently, so it goes there in a variable, which they all read alike.
         */
        fun command(folder: String, shell: String, run: String? = null): List<String> = listOf(
            "/bin/sh", "-c", "cd -- \"\$0\" && exec env \"\$@\"", folder,
            "TERM=xterm-256color", "COLORTERM=truecolor", "TERM_PROGRAM=kpui-editor",
        ) + if (run == null) listOf(shell) else listOf("$RUN=$run", shell, "-l", "-c", "exec /bin/sh -c \"\$$RUN\"")

        private const val RUN = "KPUI_EDITOR_RUN"

        /** What `waitpid` says about an ended process, as an exit code. */
        fun exitCodeOf(status: Int): Int = if (status and 0x7F == 0) (status shr 8) and 0xFF else 128 + (status and 0x7F)
    }
}
