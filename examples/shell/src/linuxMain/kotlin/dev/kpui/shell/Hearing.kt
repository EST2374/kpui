package dev.kpui.shell

import kotlin.concurrent.AtomicInt
import kotlin.concurrent.AtomicReference
import kotlin.concurrent.Volatile
import kotlinx.cinterop.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.linux.*
import platform.posix.*

/**
 * Listens to what the speakers play, for the bars on the desktop: `parec`, which comes with
 * `pactl`, records the monitor of the chosen output, and a thread of its own turns that into the
 * heights of a [Spectrum]. Both are there only while somebody listens. The microphone is never
 * read. Where there is no `parec`, or no sound server, nothing is heard and nothing is said.
 *
 * @param scope runs on the UI thread, as everything here but the reading does.
 * @param onHeights gets the bars some thirty times a second while there is something to hear, and null once it is quiet.
 */
internal class Hearing(private val scope: CoroutineScope, private val onHeights: (FloatArray?) -> Unit) {
    /** One run of `parec`: its process and where it writes. */
    private class Tap(val pid: Int, val fd: Int) {
        @Volatile var wanted = true

        /** Its process is over, or as good as: its number may be another's soon. */
        @Volatile var ended = false
    }

    private var on = false
    private var tap: Tap? = null
    private val latest = AtomicReference<FloatArray?>(null)
    private val telling = AtomicInt(0)

    fun listen(on: Boolean) {
        if (on == this.on) return
        this.on = on
        if (on) return start()
        val before = tap ?: return
        tap = null
        before.wanted = false
        if (!before.ended) kill(before.pid, SIGTERM)
    }

    private fun start() {
        if (tap != null) return
        val now = open() ?: return
        tap = now
        scope.launch {
            val began = seconds()
            Threads.aside { follow(now) }
            if (tap !== now) return@launch
            // It ended by itself. After a while that was the sound server starting anew, and there
            // is one to ask again; at once, there is nothing to ask.
            tap = null
            onHeights(null)
            if (seconds() - began < WORKED_SECONDS) return@launch
            delay(AGAIN_MILLIS)
            if (on) start()
        }
    }

    /** Starts `parec`; null where it cannot be started. To call on the thread that lives as long as the program: the child ends with it. */
    private fun open(): Tap? = memScoped {
        val ends = allocArray<IntVar>(2)
        // Not a pipe: only this is closed for other programs from the start, and the shell's other threads start some at any time.
        if (socketpair(AF_UNIX, SOCK_STREAM or SOCK_CLOEXEC, 0, ends) != 0) return null
        val command = listOf(
            // It ends with the shell, however that ends.
            "setpriv", "--pdeathsig", "TERM",
            "parec", "--device=@DEFAULT_MONITOR@", "--raw", "--format=s16le", "--rate=$RATE", "--channels=1",
            // Without it a sound server may hand over seconds at a time.
            "--latency-msec=30", "--client-name=kpui shell", "--stream-name=The sound's bars on the desktop",
        )
        val words = allocArray<CPointerVar<ByteVar>>(command.size + 1)
        for ((index, word) in command.withIndex()) words[index] = word.cstr.ptr
        words[command.size] = null
        val actions = alloc<posix_spawn_file_actions_t>()
        posix_spawn_file_actions_init(actions.ptr)
        posix_spawn_file_actions_adddup2(actions.ptr, ends[1], STDOUT_FILENO)
        posix_spawn_file_actions_addopen(actions.ptr, STDIN_FILENO, "/dev/null", O_RDONLY, 0u)
        posix_spawn_file_actions_addopen(actions.ptr, STDERR_FILENO, "/dev/null", O_WRONLY, 0u)
        val child = alloc<pid_tVar>()
        val failed = posix_spawnp(child.ptr, command.first(), actions.ptr, null, words, __environ) != 0
        posix_spawn_file_actions_destroy(actions.ptr)
        close(ends[1])
        if (failed) { close(ends[0]); null } else Tap(child.value, ends[0])
    }

    /** Reads what [tap] records until that ends. Blocks, on a thread of its own. */
    private fun follow(tap: Tap) {
        val spectrum = Spectrum(RATE)
        val newest = FloatArray(Spectrum.SIZE)
        val bytes = ByteArray(STEP * 2)
        var quiet = true
        while (readAll(tap.fd, bytes)) {
            newest.copyInto(newest, 0, STEP, Spectrum.SIZE)
            var any = false
            for (i in 0 until STEP) {
                val sample = (bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)
                if (sample != 0) any = true
                newest[Spectrum.SIZE - STEP + i] = sample / 32768f
            }
            // Nothing plays, and the bars are down: there is nothing to work out.
            if (!any && spectrum.silent) continue
            val heights = spectrum.heights(newest, STEP.toFloat() / RATE)
            if (!spectrum.silent) tell(tap, heights.copyOf()) else if (!quiet) tell(tap, null)
            quiet = spectrum.silent
        }
        tap.ended = true
        close(tap.fd)
        memScoped {
            val status = alloc<IntVar>()
            while (waitpid(tap.pid, status.ptr, 0) < 0 && errno == EINTR) { /* again */ }
        }
    }

    /** Hands [heights] to the UI thread. If that is behind, it gets only the newest. */
    private fun tell(tap: Tap, heights: FloatArray?) {
        latest.value = heights
        if (telling.compareAndSet(0, 1)) scope.launch {
            telling.value = 0
            if (tap.wanted) onHeights(latest.value)
        }
    }

    private fun readAll(fd: Int, into: ByteArray): Boolean {
        var have = 0
        into.usePinned { pinned ->
            while (have < into.size) {
                val count = read(fd, pinned.addressOf(have), (into.size - have).convert()).toInt()
                if (count > 0) have += count else if (count == 0 || errno != EINTR) return false
            }
        }
        return true
    }

    private fun seconds(): Long = time(null)

    private companion object {
        /** What most sound servers mix in, so nothing has to be converted for this. */
        const val RATE = 48_000

        /** Samples between two looks at the sound: thirty a second. */
        const val STEP = RATE / 30

        /** A run this long was one that worked. */
        const val WORKED_SECONDS = 5L
        const val AGAIN_MILLIS = 3_000L
    }
}
