package dev.kpui.examples.apps.native

import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.newSingleThreadContext
import platform.linux.sockaddr_un
import platform.posix.AF_UNIX
import platform.posix.EINTR
import platform.posix.FD_CLOEXEC
import platform.posix.F_SETFD
import platform.posix.MSG_NOSIGNAL
import platform.posix.POLLIN
import platform.posix.SHUT_RDWR
import platform.posix.SOCK_CLOEXEC
import platform.posix.SOCK_STREAM
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.connect
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.getenv
import platform.posix.getpwuid
import platform.posix.getuid
import platform.posix.listen
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.recv
import platform.posix.send
import platform.posix.shutdown
import platform.posix.sockaddr
import platform.posix.socket
import platform.posix.unlink

/**
 * One program for a thing that is open, such as a folder of calendars: the one that runs listens on a
 * socket in the session's runtime folder, and one started later says there what it was asked for
 * and ends. It is what the JVM's `ToolboxInstance` does, in the same words, so that the two tell
 * each other.
 *
 * The socket's file outlives a program that was killed. Nobody answers on it then, which the next
 * start takes as its turn.
 */
internal class OneProgram private constructor(private val server: Int, private val path: String) {
    /** Called, off the UI thread, when the program was started again, with what that start asked for. */
    @Volatile var onStartedAgain: (asked: String) -> Unit = {}

    @Volatile private var closed = false

    @OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    private val thread = if (server >= 0) newSingleThreadContext("kpui-one-program") else null

    init {
        if (thread != null) CoroutineScope(thread).launch { answerAll() }
    }

    private fun answerAll() {
        while (!closed) {
            val caller = accept(server, null, null)
            if (caller < 0) {
                if (errno == EINTR) continue
                return
            }
            fcntl(caller, F_SETFD, FD_CLOEXEC)
            val asked = line(caller, LONGEST)
            if (asked != null) {
                if (asked != PING) onStartedAgain(asked)
                say(caller, ANSWER)
            }
            close(caller)
        }
    }

    /** Nobody is answered any more, and the next program started is the one. */
    fun close() {
        if (closed) return
        closed = true
        if (server < 0) return
        unlink(path)
        // Which ends the wait for the next caller.
        shutdown(server, SHUT_RDWR)
        close(server)
    }

    companion object {
        private const val ANSWER = "ok"
        private const val PING = "ping"

        // A path or a web address and a word before it.
        private const val LONGEST = 16_384

        /** Where the program [name] of this session listens: in its runtime folder, or the user's own name in the temporary one. */
        fun socketPath(name: String): String {
            val runtime = getenv("XDG_RUNTIME_DIR")?.toKString()?.takeIf { it.isNotEmpty() } ?: return "/tmp/$name-${userName()}.sock"
            return "${runtime.trimEnd('/')}/$name.sock"
        }

        private fun userName() = getpwuid(getuid())?.pointed?.pw_name?.toKString() ?: getuid().toString()

        /** Whether a program listens at [path]; it takes no notice. */
        fun runs(path: String): Boolean = handOver(path, PING)

        /**
         * This program as the one that listens at [path]; `null` if another one runs and was told what
         * this start [asked] for. Where no socket can be made at all, the program runs without one.
         */
        fun claim(path: String, asked: String): OneProgram? {
            if (handOver(path, asked)) return null
            repeat(2) {
                val server = socket(AF_UNIX, SOCK_STREAM or SOCK_CLOEXEC, 0)
                if (server >= 0) {
                    if (at(path) { address, size -> bind(server, address, size) } == 0 && listen(server, 8) == 0) return OneProgram(server, path)
                    close(server)
                }
                // Taken a moment ago by a program started beside this one, or left by a dead one.
                if (handOver(path, asked)) return null
                unlink(path)
            }
            return OneProgram(-1, path)
        }

        // Tells the program that listens at [path] what was [asked] for; `false` if none answers within two seconds.
        private fun handOver(path: String, asked: String): Boolean {
            val to = socket(AF_UNIX, SOCK_STREAM or SOCK_CLOEXEC, 0)
            if (to < 0) return false
            try {
                return at(path) { address, size -> connect(to, address, size) } == 0 && say(to, asked) && line(to, 16) == ANSWER
            } finally {
                close(to)
            }
        }

        private fun at(path: String, call: (CPointer<sockaddr>, UInt) -> Int): Int = memScoped {
            val address = alloc<sockaddr_un>()
            val bytes = path.encodeToByteArray()
            // With the zero that ends it. A longer one has no socket.
            if (bytes.size >= sizeOf<sockaddr_un>().toInt() - 2) return -1
            address.sun_family = AF_UNIX.convert()
            for (i in bytes.indices) address.sun_path[i] = bytes[i]
            address.sun_path[bytes.size] = 0
            call(address.ptr.reinterpret(), sizeOf<sockaddr_un>().convert())
        }

        private fun say(to: Int, words: String): Boolean {
            val bytes = "$words\n".encodeToByteArray()
            var from = 0
            bytes.usePinned {
                while (from < bytes.size) {
                    val count = send(to, it.addressOf(from), (bytes.size - from).convert(), MSG_NOSIGNAL)
                    if (count > 0) from += count.toInt() else if (errno != EINTR) return false
                }
            }
            return true
        }

        // The line that comes [from] there, of [most] bytes; `null` if it does not within two seconds.
        private fun line(from: Int, most: Int): String? = memScoped {
            val end = TimeSource.Monotonic.markNow() + 2.seconds
            val waiting = alloc<pollfd> {
                fd = from
                events = POLLIN.convert()
            }
            val bytes = ByteArray(most)
            var size = 0
            while (size < most) {
                val left = -end.elapsedNow().inWholeMilliseconds
                if (left <= 0 || poll(waiting.ptr, 1u, left.toInt()) <= 0) return null
                val count = bytes.usePinned { recv(from, it.addressOf(size), (most - size).convert(), 0) }
                if (count <= 0) return null
                size += count.toInt()
                if (bytes[size - 1] == '\n'.code.toByte()) return bytes.decodeToString(0, size - 1)
            }
            null
        }
    }
}
