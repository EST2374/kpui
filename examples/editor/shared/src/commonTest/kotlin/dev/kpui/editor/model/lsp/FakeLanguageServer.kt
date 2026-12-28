package dev.kpui.editor.model.lsp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.launch

/** Two ends of a connection in memory: what one sends, the other receives. */
class MemoryTransport(private val incoming: Channel<String>, private val outgoing: Channel<String>) : LspTransport {
    var closed = false
        private set

    /** What [lastWords] gives. */
    var words: String? = null

    override suspend fun lastWords(): String? = words

    override var isLost = false
        private set

    /** Ends the connection as a network that broke does. */
    fun lose() {
        isLost = true
        close()
    }

    override suspend fun send(message: String) {
        outgoing.send(message)
    }

    override suspend fun receive(): String? = incoming.receiveCatching().getOrNull()

    override fun close() {
        closed = true
        incoming.close()
        outgoing.close()
    }

    companion object {
        /** A client's end and a server's end, connected. */
        fun pair(): Pair<MemoryTransport, MemoryTransport> {
            val toServer = Channel<String>(Channel.UNLIMITED)
            val toClient = Channel<String>(Channel.UNLIMITED)
            return MemoryTransport(toClient, toServer) to MemoryTransport(toServer, toClient)
        }
    }
}

/**
 * A language server for tests: answers `initialize` with [capabilities], keeps the text of
 * each open document by applying the changes it is sent (so a test can compare it with the
 * editor's), records every message, and answers requests with [answer].
 */
class FakeLanguageServer(
    private val transport: MemoryTransport,
    private val capabilities: Map<String, Any?> = mapOf(
        "textDocumentSync" to mapOf("openClose" to true, "change" to 2, "save" to mapOf("includeText" to false)),
        "hoverProvider" to true,
        "definitionProvider" to true,
        "referencesProvider" to true,
        "implementationProvider" to true,
        "callHierarchyProvider" to true,
        "typeHierarchyProvider" to true,
        "inlayHintProvider" to true,
        "typeDefinitionProvider" to mapOf<String, Any?>(),
        "completionProvider" to mapOf("triggerCharacters" to listOf(".")),
        "signatureHelpProvider" to mapOf("triggerCharacters" to listOf("(", ",")),
        "renameProvider" to mapOf("prepareProvider" to true),
        "documentFormattingProvider" to true,
        "workspace" to mapOf("fileOperations" to mapOf("willRename" to mapOf("filters" to listOf(mapOf("scheme" to "file", "pattern" to mapOf("glob" to "**/*.{ts,rs}")))))),
        "codeActionProvider" to mapOf("resolveProvider" to true),
        "semanticTokensProvider" to mapOf(
            "legend" to mapOf("tokenTypes" to listOf("class", "property", "parameter", "function", "variable"), "tokenModifiers" to emptyList<String>()),
            "full" to true,
        ),
    ),
) {
    /** The text of each open document, by URI, after the changes sent so far. */
    val texts = HashMap<String, String>()

    /** The version of each open document. */
    val versions = HashMap<String, Int>()

    /** The methods of every message received, in order. */
    val methods = ArrayList<String>()

    /** Every message received. */
    val messages = ArrayList<Any?>()

    /** Answers a request: its method and params in, the result out. */
    var answer: (method: String, params: Any?) -> Any? = { _, _ -> null }

    /** Methods whose requests get no answer, as a server busy with them. */
    val unanswered = HashSet<String>()

    /** Whether `exit` came. */
    var exited = false
        private set

    /** Reads and answers in [scope] until the connection ends. */
    fun start(scope: CoroutineScope) {
        scope.launch {
            while (true) {
                val text = transport.receive() ?: break
                val message = Json.parse(text)
                messages.add(message)
                val method = message["method"].asString() ?: continue
                methods.add(method)
                val params = message["params"]
                when (method) {
                    "textDocument/didOpen" -> {
                        val doc = params["textDocument"]
                        texts[doc["uri"].asString()!!] = doc["text"].asString()!!
                        versions[doc["uri"].asString()!!] = doc["version"].asInt()!!
                    }
                    "textDocument/didChange" -> {
                        val uri = params["textDocument"]["uri"].asString()!!
                        versions[uri] = params["textDocument"]["version"].asInt()!!
                        for (change in params["contentChanges"].asList()!!) {
                            val range = LspRange.from(change["range"])
                            val newText = change["text"].asString()!!
                            texts[uri] = if (range == null) newText else apply(texts[uri]!!, range, newText)
                        }
                    }
                    "textDocument/didClose" -> texts.remove(params["textDocument"]["uri"].asString())
                    "exit" -> exited = true
                }
                val id = message["id"] ?: continue
                if (method in unanswered) continue
                val reply = try {
                    val result = when (method) {
                        "initialize" -> mapOf("capabilities" to capabilities, "serverInfo" to mapOf("name" to "fake"))
                        else -> answer(method, params)
                    }
                    mapOf("jsonrpc" to "2.0", "id" to id, "result" to result)
                } catch (refused: Refused) {
                    mapOf("jsonrpc" to "2.0", "id" to id, "error" to mapOf("code" to refused.code, "message" to refused.message))
                }
                try {
                    transport.send(Json.write(reply))
                } catch (_: ClosedSendChannelException) {
                    // The client went while its question was being answered.
                    break
                }
            }
        }
    }

    /** Sends a notification to the client. */
    suspend fun notify(method: String, params: Any?) {
        transport.send(Json.write(mapOf("jsonrpc" to "2.0", "method" to method, "params" to params)))
    }

    /** Stops, as a server that crashed does. */
    fun end() = transport.close()

    /** Asks the client something, with [id]. */
    suspend fun request(id: Int, method: String, params: Any?) {
        transport.send(Json.write(mapOf("jsonrpc" to "2.0", "id" to id, "method" to method, "params" to params)))
    }

    /** Publishes [diagnostics] (JSON objects) for [uri]. */
    suspend fun publish(uri: String, vararg diagnostics: Map<String, Any?>) {
        notify("textDocument/publishDiagnostics", mapOf("uri" to uri, "diagnostics" to diagnostics.toList()))
    }

    /** Thrown from [answer] to answer with an error instead of a result. */
    class Refused(override val message: String, val code: Int = -32803) : Exception(message)

    /** Asks the client to make [edit] (`workspace/applyEdit`), with [id]. */
    suspend fun applyEdit(id: Int, edit: Map<String, Any?>) = request(id, "workspace/applyEdit", mapOf("edit" to edit))

    /** Every reply the client sent to a request of the server's, by id. */
    fun replyTo(id: Int): Any? = messages.lastOrNull { it["method"] == null && it["id"].asInt() == id }

    companion object {
        /** A range as the protocol writes it. */
        fun range(line: Int, from: Int, toLine: Int = line, to: Int): Map<String, Any?> =
            mapOf("start" to mapOf("line" to line, "character" to from), "end" to mapOf("line" to toLine, "character" to to))

        // Applies one change the way a server does: by lines and UTF-16 characters.
        private fun apply(text: String, range: LspRange, newText: String): String {
            fun offset(p: LspPosition): Int {
                var line = 0
                var i = 0
                while (line < p.line && i < text.length) {
                    if (text[i] == '\n') line++
                    i++
                }
                return (i + p.character).coerceAtMost(text.length)
            }
            return text.substring(0, offset(range.start)) + newText + text.substring(offset(range.end))
        }
    }
}
