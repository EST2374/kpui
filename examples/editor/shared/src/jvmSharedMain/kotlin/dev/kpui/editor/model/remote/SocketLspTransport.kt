package dev.kpui.editor.model.remote

import dev.kpui.editor.model.lsp.ContentLengthFraming
import dev.kpui.editor.model.lsp.LspTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Messages over a TCP connection, framed as the language server protocol frames them, for
 * [RemoteProtocol] on the desktop and on Android. A transport made from [host] and [port]
 * connects when it is first used, off the calling thread, since Android forbids the network on
 * its UI thread; one made from a [Socket] (a host's accepted connection) uses it as it is.
 * When the connection cannot be made, [receive] gives `null` and [problem] says why.
 */
class SocketLspTransport private constructor(private val connect: () -> Socket) : LspTransport, Unreachable {
    /** A transport that connects to [host] at [port] when first used, waiting at most [timeoutMillis]. */
    constructor(host: String, port: Int, timeoutMillis: Int = 10_000) : this({
        Socket().apply {
            connect(InetSocketAddress(host, port), timeoutMillis)
            tcpNoDelay = true
            keepAlive = true
        }
    })

    /** A transport over the connected [socket]. */
    constructor(socket: Socket) : this({ socket.apply { tcpNoDelay = true } })

    private val lock = Any()
    private var socket: Socket? = null
    private var closed = false
    private val messages = Channel<String>(Channel.UNLIMITED)

    override var problem: String? = null
        private set

    // Until [trust]: [RemoteProtocol.STRANGER_BYTES] at most. Asked by the thread that reads the socket.
    @Volatile
    private var trusted = false

    override fun trust() {
        trusted = true
    }

    // Each is counted by one thread at a time: the one that reads, and whoever holds the socket to write.
    @Volatile
    private var received = 0L

    @Volatile
    private var sent = 0L

    override val moved: Long get() = received + sent

    // The socket, connected and read on a thread of its own; `null` once that failed or it was closed.
    private suspend fun opened(): Socket? {
        synchronized(lock) {
            socket?.let { return it }
            if (closed || problem != null) return null
        }
        return withContext(Dispatchers.IO) {
            synchronized(lock) {
                socket?.let { return@withContext it }
                if (closed || problem != null) return@withContext null
                val made = try {
                    connect()
                } catch (failure: IOException) {
                    problem = failure.message ?: failure::class.simpleName
                    messages.close()
                    return@withContext null
                }
                socket = made
                read(made)
                made
            }
        }
    }

    private fun read(socket: Socket) {
        Thread({
            val decoder = ContentLengthFraming.Decoder()
            val buffer = ByteArray(64 * 1024)
            var fromStranger = 0
            try {
                val input = socket.getInputStream()
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    // All that comes counts, not one message: many small ones would pile up too.
                    if (!trusted) {
                        fromStranger += count
                        if (fromStranger > RemoteProtocol.STRANGER_BYTES) break
                    }
                    for (message in decoder.feed(buffer, 0, count)) messages.trySend(message)
                    received += count
                }
            } catch (ended: IOException) {
                // Closed by either side.
            } catch (malformed: IllegalArgumentException) {
                // Not this protocol.
            } finally {
                messages.close()
                runCatching { socket.close() }
            }
        }, "remote ${socket.inetAddress?.hostAddress}").apply { isDaemon = true }.start()
    }

    override suspend fun send(message: String) {
        val socket = opened() ?: throw IOException(problem ?: "The connection is closed")
        val bytes = ContentLengthFraming.frame(message)
        withContext(Dispatchers.IO) {
            synchronized(socket) {
                // The stream is taken once: the peer may answer and close as soon as these bytes
                // arrive, and the reading thread then closes the socket, after which a second
                // getOutputStream() would throw "Socket is closed" for a message already sent.
                val output = socket.getOutputStream()
                // In pieces, so that [moved] shows a long one on its way.
                val piece = 64 * 1024
                for (from in bytes.indices step piece) {
                    val count = minOf(piece, bytes.size - from)
                    output.write(bytes, from, count)
                    sent += count
                }
                output.flush()
            }
        }
    }

    override suspend fun receive(): String? {
        opened() ?: return null
        return messages.receiveCatching().getOrNull()
    }

    override suspend fun lastWords(): String? = problem

    override fun close() {
        val open = synchronized(lock) {
            closed = true
            socket
        }
        messages.close()
        runCatching { open?.close() }
    }
}
