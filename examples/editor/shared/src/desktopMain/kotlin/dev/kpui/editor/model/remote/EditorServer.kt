package dev.kpui.editor.model.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketException
import java.security.SecureRandom

/**
 * Serves a [RemoteHost] over TCP: accepts connections at [address] and [port] and talks to each
 * on its own, until [close]. Port 0 takes a free one; [port] says which after [start].
 *
 * The loopback address is the default, so that nothing outside this machine connects unless
 * asked for: a phone reaches it through `adb reverse tcp:7341 tcp:7341` or an SSH tunnel, or the
 * server is started on the network's address on purpose. There the token is all that keeps
 * others out, and what seals the connection ([RemoteProtocol]).
 */
class EditorServer(
    private val host: RemoteHost,
    private val requestedPort: Int = RemoteProtocol.DEFAULT_PORT,
    private val address: InetAddress = InetAddress.getLoopbackAddress(),
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var socket: ServerSocket? = null
    private var accepting: Thread? = null

    /** The port connections come to, once started. */
    val port: Int get() = socket?.localPort ?: requestedPort

    /** Starts listening; connections are accepted on a thread of their own. */
    fun start(): EditorServer {
        val listening = ServerSocket()
        listening.reuseAddress = true
        listening.bind(InetSocketAddress(address, requestedPort))
        socket = listening
        accepting = Thread({
            while (true) {
                val client = try {
                    listening.accept()
                } catch (closed: SocketException) {
                    break
                } catch (failure: IOException) {
                    continue
                }
                scope.launch {
                    try {
                        host.serve(SocketLspTransport(client))
                    } catch (gone: IOException) {
                        // The client hung up while it was being told something, a refusal for one.
                    }
                }
            }
        }, "editor-server").apply { isDaemon = true }.also { it.start() }
        return this
    }

    /** Stops listening and ends every connection. */
    override fun close() {
        runCatching { socket?.close() }
        // The port stays open until the thread is out of accept(): a client that came in between
        // would be let in and never answered.
        runCatching { accepting?.join(CLOSE_MILLIS) }
        scope.cancel()
    }

    companion object {
        private const val CLOSE_MILLIS = 1000L
        private val random = SecureRandom()

        /** Secure random bytes, for [RemoteHost]'s nonces and for tokens. */
        fun secureBytes(size: Int): ByteArray = ByteArray(size).also { random.nextBytes(it) }
    }
}
