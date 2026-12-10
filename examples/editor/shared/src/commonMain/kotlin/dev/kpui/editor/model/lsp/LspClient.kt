package dev.kpui.editor.model.lsp

import kotlinx.coroutines.CoroutineScope

/** One change of a document for `didChange`: [range] replaced by [text], or the whole text when [range] is `null`. */
class ContentChange(val range: LspRange?, val text: String) {
    internal fun toJson(): Map<String, Any?> = if (range == null) mapOf("text" to text) else mapOf("range" to range.toJson(), "text" to text)
}

/**
 * A client of the language server protocol: one server, the documents open in it, and the
 * requests the editor makes (hover, definition, references, completion). Everything goes
 * through an [LspTransport], so the server may be a local process or on another machine (EM4).
 *
 * [start] connects and says hello (`initialize`, then `initialized`); [capabilities] says what
 * the server can do, and a request for something it cannot do answers with nothing instead of
 * asking. Notifications are queued in order (see [JsonRpc]), so a change made before a request
 * reaches the server before it.
 */
class LspClient(transport: LspTransport, private val rootUri: String, private val rootName: String = rootUri.substringAfterLast('/')) {
    private val rpc = JsonRpc(transport)

    /** What the server can do; empty until [start] returns. */
    var capabilities: ServerCapabilities = ServerCapabilities(null)
        private set

    /** The server's name, from its answer to `initialize`. */
    var serverName: String? = null
        private set

    /** Called with a document's diagnostics each time the server publishes them, replacing the ones before. */
    var onDiagnostics: (uri: String, diagnostics: List<Diagnostic>) -> Unit = { _, _ -> }

    /** Called with what the server logs or shows (`window/logMessage`, `window/showMessage`). */
    var onMessage: (text: String) -> Unit = {}

    /** Called once when the connection ends, whether the server stopped or [stop] was called. */
    var onClose: () -> Unit
        get() = rpc.onClose
        set(value) {
            rpc.onClose = value
        }

    /** Whether the connection has ended. */
    val isClosed: Boolean get() = rpc.isClosed

    init {
        rpc.onNotification = { method, params ->
            when (method) {
                "textDocument/publishDiagnostics" -> {
                    val uri = params["uri"].asString()
                    if (uri != null) onDiagnostics(uri, params["diagnostics"].asList()?.mapNotNull { Diagnostic.from(it) } ?: emptyList())
                }
                "window/logMessage", "window/showMessage" -> params["message"].asString()?.let(onMessage)
            }
        }
        rpc.onRequest = { method, params ->
            when (method) {
                // No settings of our own: the server's defaults, one null per item asked for.
                "workspace/configuration" -> params["items"].asList()?.map { null } ?: emptyList<Any?>()
                "client/registerCapability", "client/unregisterCapability", "window/workDoneProgress/create" -> null
                "workspace/workspaceFolders" -> listOf(mapOf("uri" to rootUri, "name" to rootName))
                else -> throw LspException(LspException.METHOD_NOT_FOUND, "Unhandled method $method")
            }
        }
    }

    /** Connects in [scope] and initializes the server for the project at [rootUri]; returns what it can do. */
    suspend fun start(scope: CoroutineScope, processId: Int? = null): ServerCapabilities {
        rpc.start(scope)
        val result = rpc.request("initialize", mapOf(
            "processId" to processId,
            "clientInfo" to mapOf("name" to "kpui Editor"),
            "rootUri" to rootUri,
            "workspaceFolders" to listOf(mapOf("uri" to rootUri, "name" to rootName)),
            "capabilities" to CLIENT_CAPABILITIES,
        ))
        capabilities = ServerCapabilities(result["capabilities"])
        serverName = result["serverInfo"]["name"].asString()
        rpc.notify("initialized", emptyMap<String, Any?>())
        return capabilities
    }

    /** Tells the server that the document at [uri] is open, with its [text]. */
    fun didOpen(uri: String, languageId: String, version: Int, text: String) {
        rpc.notify("textDocument/didOpen", mapOf(
            "textDocument" to mapOf("uri" to uri, "languageId" to languageId, "version" to version, "text" to text),
        ))
    }

    /** Tells the server what changed in the document at [uri], in the order the changes were made. */
    fun didChange(uri: String, version: Int, changes: List<ContentChange>) {
        if (changes.isEmpty()) return
        rpc.notify("textDocument/didChange", mapOf(
            "textDocument" to mapOf("uri" to uri, "version" to version),
            "contentChanges" to changes.map { it.toJson() },
        ))
    }

    /** Tells the server that the document at [uri] was written to disk. */
    fun didSave(uri: String, text: () -> String) {
        val params = HashMap<String, Any?>()
        params["textDocument"] = mapOf("uri" to uri)
        if (capabilities.saveWithText) params["text"] = text()
        rpc.notify("textDocument/didSave", params)
    }

    /** Tells the server that the document at [uri] is closed; the file on disk is what counts again. */
    fun didClose(uri: String) {
        rpc.notify("textDocument/didClose", mapOf("textDocument" to mapOf("uri" to uri)))
    }

    private fun at(uri: String, position: LspPosition) = mapOf("textDocument" to mapOf("uri" to uri), "position" to position.toJson())

    /** What the server says about the code at [position], or `null`. */
    suspend fun hover(uri: String, position: LspPosition): HoverInfo? {
        if (!capabilities.hover) return null
        return HoverInfo.from(rpc.request("textDocument/hover", at(uri, position)))
    }

    /** Where what is at [position] is declared; often one place, sometimes none or several. */
    suspend fun definition(uri: String, position: LspPosition): List<LspLocation> {
        if (!capabilities.definition) return emptyList()
        return LspLocation.list(rpc.request("textDocument/definition", at(uri, position)))
    }

    /** Where what is at [position] is used, with its declaration if [includeDeclaration]. */
    suspend fun references(uri: String, position: LspPosition, includeDeclaration: Boolean = true): List<LspLocation> {
        if (!capabilities.references) return emptyList()
        val params = at(uri, position) + ("context" to mapOf("includeDeclaration" to includeDeclaration))
        return LspLocation.list(rpc.request("textDocument/references", params))
    }

    /** What could be typed at [position], in the server's order. */
    suspend fun completion(uri: String, position: LspPosition): List<CompletionItem> {
        if (!capabilities.completion) return emptyList()
        val result = rpc.request("textDocument/completion", at(uri, position))
        val items = if (result is List<*>) result else result["items"].asList() ?: emptyList()
        return items.mapNotNull { CompletionItem.from(it) }
    }

    /**
     * Asks the server to stop (`shutdown`, then `exit`) and ends the connection. A server that
     * does not answer is left behind: the transport's [LspTransport.close] stops it.
     */
    suspend fun stop() {
        if (rpc.isClosed) return
        try {
            rpc.request("shutdown")
            rpc.notify("exit")
            rpc.closeAfterSending()
        } catch (failure: LspException) {
            rpc.close()
        }
    }

    /** Ends the connection at once, without asking the server. */
    fun close() = rpc.close()

    private companion object {
        val CLIENT_CAPABILITIES = mapOf(
            "general" to mapOf("positionEncodings" to listOf("utf-16")),
            "workspace" to mapOf("workspaceFolders" to true, "configuration" to true),
            "textDocument" to mapOf(
                "synchronization" to mapOf("didSave" to true, "dynamicRegistration" to false),
                "hover" to mapOf("contentFormat" to listOf("plaintext", "markdown")),
                "definition" to mapOf("linkSupport" to true),
                "references" to emptyMap<String, Any?>(),
                "completion" to mapOf(
                    "completionItem" to mapOf("snippetSupport" to false, "labelDetailsSupport" to true),
                    "contextSupport" to false,
                ),
                "publishDiagnostics" to mapOf("relatedInformation" to false),
            ),
        )
    }
}
