package dev.kpui.editor.model.lsp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An error a server answered a request with, or the end of the connection while one waited. */
class LspException(val code: Int, message: String) : Exception(message) {
    companion object {
        /** The server does not know the method. */
        const val METHOD_NOT_FOUND = -32601

        /** The request was cancelled, by the client or because the content changed. */
        const val REQUEST_CANCELLED = -32800

        /** The server gave up on a request that it could answer a little later, as while it still reads the project. */
        const val SERVER_CANCELLED = -32802

        /** The connection ended before the answer came. */
        const val CONNECTION_CLOSED = -32099
    }
}

/**
 * JSON-RPC 2.0 over an [LspTransport]: [request]s wait for their answer, [notify] sends and
 * forgets, and what the server sends on its own goes to [onNotification] and [onRequest].
 *
 * Messages leave in the order they were sent from here: a change of a document that was
 * notified before a request is with the server before that request is. So [notify] does not
 * suspend; it queues, and [start]'s writer sends the queue.
 *
 * Use it from one dispatcher (the UI's in the editor): the table of waiting requests is not
 * guarded against threads. [start] runs the loops that read and write in a scope.
 *
 * With [isPlain] messages do not say which version they are: Node's inspector, which else
 * speaks the same, refuses a member it does not know.
 */
class JsonRpc(private val transport: LspTransport, private val isPlain: Boolean = false) {
    /** Called for each notification of the server, with its method and params. */
    var onNotification: (method: String, params: Any?) -> Unit = { _, _ -> }

    /**
     * Answers a request of the server. The default knows none: the server gets
     * [LspException.METHOD_NOT_FOUND], which the protocol allows for anything optional.
     */
    var onRequest: suspend (method: String, params: Any?) -> Any? = { method, _ ->
        throw LspException(LspException.METHOD_NOT_FOUND, "Unhandled method $method")
    }

    /** Called once when the connection has ended, from the reading loop. */
    var onClose: () -> Unit = {}

    private val waiting = HashMap<Long, CompletableDeferred<Any?>>()
    private var nextId = 1L
    private var reader: Job? = null
    private var writer: Job? = null
    private val outgoing = Channel<String>(Channel.UNLIMITED)

    /** How many messages came so far. */
    var heard: Long = 0
        private set

    /** Whether the connection has ended. */
    var isClosed: Boolean = false
        private set

    /**
     * Starts reading the server's messages and writing the queued ones in [scope], until the
     * connection ends or the scope is cancelled.
     */
    fun start(scope: CoroutineScope) {
        check(reader == null) { "Already started" }
        writer = scope.launch {
            try {
                for (message in outgoing) transport.send(message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // A server that went away; the reader sees the end as well.
                transport.close()
            }
        }
        reader = scope.launch {
            try {
                while (true) {
                    val text = transport.receive() ?: break
                    heard++
                    // A large one off the scope's thread, which is the UI's in the editor: a
                    // completion list can be a megabyte, and comes at every letter typed.
                    val message = try {
                        if (text.length < LARGE_MESSAGE) Json.parse(text) else withContext(Dispatchers.Default) { Json.parse(text) }
                    } catch (bad: IllegalArgumentException) {
                        continue
                    }
                    dispatch(message, scope)
                }
            } finally {
                closed()
            }
        }
    }

    private fun closed() {
        if (isClosed) return
        isClosed = true
        outgoing.close()
        writer?.cancel()
        val pending = waiting.values.toList()
        waiting.clear()
        for (answer in pending) answer.completeExceptionally(LspException(LspException.CONNECTION_CLOSED, "The language server is gone"))
        onClose()
    }

    private fun dispatch(message: Any?, scope: CoroutineScope) {
        val method = message["method"].asString()
        val id = message["id"]
        when {
            method != null && id != null -> scope.launch { answer(id, method, message["params"]) }
            method != null -> onNotification(method, message["params"])
            id != null -> {
                val answer = waiting.remove((id as? Number)?.toLong() ?: return) ?: return
                val error = message["error"]
                if (error != null) {
                    answer.completeExceptionally(LspException(error["code"].asInt() ?: 0, error["message"].asString() ?: "Error"))
                } else {
                    answer.complete(message["result"])
                }
            }
        }
    }

    private suspend fun answer(id: Any, method: String, params: Any?) {
        val reply = try {
            mapOf("jsonrpc" to "2.0", "id" to id, "result" to onRequest(method, params))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val code = (failure as? LspException)?.code ?: -32603
            mapOf("jsonrpc" to "2.0", "id" to id, "error" to mapOf("code" to code, "message" to (failure.message ?: "Error")))
        }
        send(reply)
    }

    /**
     * Sends a request and waits for its result. Cancelling the waiting coroutine tells the
     * server with `$/cancelRequest`; an error answer throws [LspException].
     */
    suspend fun request(method: String, params: Any? = null): Any? {
        if (isClosed) throw LspException(LspException.CONNECTION_CLOSED, "The language server is gone")
        val id = nextId++
        val answer = CompletableDeferred<Any?>()
        waiting[id] = answer
        try {
            send(mapOf("jsonrpc" to "2.0", "id" to id, "method" to method, "params" to params))
            return answer.await()
        } catch (cancelled: CancellationException) {
            if (waiting.remove(id) != null) notify("$/cancelRequest", mapOf("id" to id))
            throw cancelled
        }
    }

    /** Queues a notification; it is sent after everything queued before it. */
    fun notify(method: String, params: Any? = null) {
        send(mapOf("jsonrpc" to "2.0", "method" to method, "params" to params))
    }

    private fun send(message: Map<String, Any?>) {
        if (isClosed) return
        // A message without params leaves the member out, as the protocol prefers.
        val given = if (isPlain) message - "jsonrpc" else message
        val clean = if (given.containsKey("params") && given["params"] == null) given - "params" else given
        outgoing.trySend(Json.write(clean))
    }

    /** Sends what is queued, then ends the connection: after `exit`, so that the server hears it. */
    suspend fun closeAfterSending() {
        outgoing.close()
        writer?.join()
        close()
    }

    /** Ends the connection now; what is still queued is not sent. */
    fun close() {
        transport.close()
        reader?.cancel()
        closed()
    }
}

// From this size on a message is parsed on another thread: below, the hop would cost more than
// it saves (about 50 completion proposals).
private const val LARGE_MESSAGE = 32 * 1024
