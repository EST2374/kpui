package dev.kpui.editor.model.debug

import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.lsp.PosixLspTransport
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.posix.AF_INET
import platform.posix.EINTR
import platform.posix.FD_CLOEXEC
import platform.posix.F_SETFD
import platform.posix.IPPROTO_TCP
import platform.posix.MSG_NOSIGNAL
import platform.posix.SHUT_RDWR
import platform.posix.SHUT_WR
import platform.posix.SOCK_STREAM
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.recv
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.sockaddr_in
import platform.posix.socket
import kotlin.concurrent.Volatile

/** Connections to this machine's own ports over TCP, for a debugger in the native editor, as `SocketLinks` on the JVM. */
@OptIn(ExperimentalForeignApi::class)
object PosixLinks : ByteLinks {
    override suspend fun connect(port: Int): ByteLink? = withContext(Dispatchers.IO) {
        val fd = socket(AF_INET, SOCK_STREAM, 0)
        if (fd < 0) return@withContext null
        fcntl(fd, F_SETFD, FD_CLOEXEC)
        val connected = memScoped {
            val address = alloc<sockaddr_in>()
            address.sin_family = AF_INET.convert()
            // Both in the network's order, the highest byte first.
            address.sin_port = (((port and 0xFF) shl 8) or (port ushr 8 and 0xFF)).convert()
            address.sin_addr.s_addr = 0x0100007Fu
            platform.posix.connect(fd, address.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) == 0
        }
        if (!connected) {
            platform.posix.close(fd)
            return@withContext null
        }
        memScoped {
            // Commands are small and wait for each other's answers.
            val on = alloc<IntVar>()
            on.value = 1
            setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, on.ptr, sizeOf<IntVar>().convert())
        }
        PosixLink(fd)
    }

    override suspend fun start(command: List<String>): LspTransport? {
        val program = PosixLspTransport.find(command.first()) ?: return null
        return PosixLspTransport(listOf(program) + command.drop(1), "/")
    }

    private class PosixLink(private val fd: Int) : ByteLink {
        private val came = Channel<ByteArray>(Channel.UNLIMITED)

        @Volatile private var closed = false
        private var isEnding = false

        init {
            CoroutineScope(Dispatchers.IO).launch {
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = buffer.usePinned { recv(fd, it.addressOf(0), buffer.size.convert(), 0) }.toInt()
                    if (count < 0 && errno == EINTR) continue
                    if (count <= 0) break
                    came.trySend(buffer.copyOf(count))
                }
                came.close()
                closed = true
                // Only here: a number that is closed while somebody reads from it may already be another file's.
                platform.posix.close(fd)
            }
        }

        override suspend fun send(bytes: ByteArray) = withContext(Dispatchers.IO) {
            var sent = 0
            while (sent < bytes.size) {
                if (closed) throw IllegalStateException("The connection is closed")
                val count = bytes.usePinned { platform.posix.send(fd, it.addressOf(sent), (bytes.size - sent).convert(), MSG_NOSIGNAL) }.toInt()
                if (count < 0 && errno == EINTR) continue
                if (count < 0) throw IllegalStateException("The connection is closed")
                sent += count
            }
        }

        override suspend fun receive(): ByteArray? = came.receiveCatching().getOrNull()

        override fun close() {
            if (closed) return
            closed = true
            came.close()
            // Wakes the reader, which closes the socket.
            shutdown(fd, SHUT_RDWR)
        }

        override fun close(last: ByteArray) {
            if (closed || isEnding) return
            isEnding = true
            came.close()
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { send(last) }
                // Closed as a whole at once, what is still on its way here would have the system forget what was sent.
                if (!closed) shutdown(fd, SHUT_WR)
                delay(LAST_MILLIS)
                close()
            }
        }
    }

    // <netinet/tcp.h>, which the platform library leaves out.
    private const val TCP_NODELAY = 1
    private const val LAST_MILLIS = 1_000L
}
