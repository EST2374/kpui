package dev.kpui.editor.model.debug

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Connections to this machine's own ports over TCP, for a debugger on the JVM. */
object SocketLinks : ByteLinks {
    override suspend fun connect(port: Int): ByteLink? = withContext(Dispatchers.IO) {
        val socket = Socket()
        try {
            // A program that waits for a debugger listens here and nowhere else.
            socket.connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), port), TIMEOUT)
            // Commands are small and wait for each other's answers.
            socket.tcpNoDelay = true
            SocketLink(socket)
        } catch (refused: IOException) {
            socket.close()
            null
        }
    }

    private class SocketLink(private val socket: Socket) : ByteLink {
        private val came = Channel<ByteArray>(Channel.UNLIMITED)

        init {
            Thread({
                val buffer = ByteArray(64 * 1024)
                try {
                    val input = socket.getInputStream()
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        came.trySend(buffer.copyOf(count))
                    }
                } catch (ended: IOException) {
                    // Closed by either side.
                } finally {
                    came.close()
                    runCatching { socket.close() }
                }
            }, "debugger").apply { isDaemon = true }.start()
        }

        override suspend fun send(bytes: ByteArray) = withContext(Dispatchers.IO) { socket.getOutputStream().write(bytes) }

        override suspend fun receive(): ByteArray? = came.receiveCatching().getOrNull()

        override fun close() {
            came.close()
            runCatching { socket.close() }
        }
    }

    private const val TIMEOUT = 2_000
}
