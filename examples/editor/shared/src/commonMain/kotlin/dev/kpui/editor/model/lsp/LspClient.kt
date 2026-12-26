package dev.kpui.editor.model.lsp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One change of a document for `didChange`: [range] replaced by [text], or the whole text when [range] is `null`. */
class ContentChange(val range: LspRange?, val text: String) {
    internal fun toJson(): Map<String, Any?> = if (range == null) mapOf("text" to text) else mapOf("range" to range.toJson(), "text" to text)
}

/**
 * A client of the language server protocol: one server, the documents open in it, and the
 * requests the editor makes (hover, definition, references, completion, rename, colouring). Everything goes
 * through an [LspTransport], so the server may be a local process or on another machine (EM4).
 *
 * [start] connects and says hello (`initialize`, then `initialized`); [capabilities] says what
 * the server can do, and a request for something it cannot do answers with nothing instead of
 * asking. Notifications are queued in order (see [JsonRpc]), so a change made before a request
 * reaches the server before it.
 */
class LspClient(
    transport: LspTransport,
    private val rootUri: String,
    private val rootName: String = rootUri.substringAfterLast('/'),
    private val options: ServerOptions = ServerOptions(),
    /** Whether [filesChanged] will be called, so that a server need not watch the disk itself. */
    private val tellsFiles: Boolean = false,
) {
    private val rpc = JsonRpc(transport)

    /** Whether the server finds what extends a type; see [ServerOptions]. */
    val findsSubtypes: Boolean get() = options.findsSubtypes

    /** What the server can do; empty until [start] returns. */
    var capabilities: ServerCapabilities = ServerCapabilities(null)
        private set

    /** The server's name, from its answer to `initialize`. */
    var serverName: String? = null
        private set

    /** Called with a document's diagnostics each time the server publishes them, replacing the ones before. */
    var onDiagnostics: (uri: String, diagnostics: List<Diagnostic>) -> Unit = { _, _ -> }

    /** The last error the server showed (`window/showMessage`), or `null`. */
    var lastError: String? = null
        private set

    /** Called with what the server logs or shows (`window/logMessage`, `window/showMessage`). */
    var onMessage: (text: String) -> Unit = {}

    /**
     * Makes edits the server asks for on its own (`workspace/applyEdit`, after a command of
     * its); returns whether they were made. Refused until set.
     */
    var onApplyEdit: suspend (edit: WorkspaceEdit) -> Boolean = { false }

    /** Called when the server asks for its semantic tokens to be fetched again (`workspace/semanticTokens/refresh`). */
    var onSemanticTokensRefresh: () -> Unit = {}

    /** Called when the server asks for its hints to be fetched again (`workspace/inlayHint/refresh`). */
    var onInlayHintsRefresh: () -> Unit = {}

    /** Called when the server asks for the problems of its files to be asked for again (`workspace/diagnostic/refresh`). */
    var onDiagnosticsRefresh: () -> Unit = {}

    /** Called when the server begins to want to hear of files that change on the disk. */
    var onWatchFiles: () -> Unit = {}

    // What the server wants to hear of, by the name it gave to its wish.
    private val wishes = HashMap<String, List<FileWish>>()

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
                "window/logMessage", "window/showMessage" -> params["message"].asString()?.let { text ->
                    if (method == "window/showMessage" && params["type"].asInt() == ERROR) lastError = text
                    onMessage(text)
                }
            }
        }
        rpc.onRequest = { method, params ->
            when (method) {
                // Where there is no setting of ours, the server's own: null for the item asked for.
                "workspace/configuration" -> params["items"].asList()?.map { item ->
                    val section = item["section"].asString()
                    if (section.isNullOrEmpty()) options.settings.takeIf { it.isNotEmpty() } else section.split('.').fold<String, Any?>(options.settings) { found, name -> found[name] }
                } ?: emptyList<Any?>()
                // The servers for JSON and YAML ask for a schema that a file names by its address on the
                // web. The editor loads nothing unasked: anything is allowed by this one.
                "vscode/content" -> "{}"
                "window/workDoneProgress/create" -> null
                "client/registerCapability" -> {
                    for (one in params["registrations"].asList() ?: emptyList()) {
                        if (one["method"].asString() != WATCHED_FILES) continue
                        wishes[one["id"].asString() ?: continue] = one["registerOptions"]["watchers"].asList()?.mapNotNull { FileWish.from(it, FileUris::pathOf) } ?: emptyList()
                        onWatchFiles()
                    }
                    null
                }
                "client/unregisterCapability" -> {
                    // The protocol itself has the word spelled wrong.
                    for (one in params["unregisterations"].asList() ?: emptyList()) wishes.remove(one["id"].asString())
                    null
                }
                "workspace/workspaceFolders" -> listOf(mapOf("uri" to rootUri, "name" to rootName))
                "workspace/applyEdit" -> {
                    val edit = WorkspaceEdit.from(params["edit"])
                    mapOf("applied" to (edit != null && onApplyEdit(edit)))
                }
                "workspace/semanticTokens/refresh" -> {
                    onSemanticTokensRefresh()
                    null
                }
                "workspace/inlayHint/refresh" -> {
                    onInlayHintsRefresh()
                    null
                }
                "workspace/diagnostic/refresh" -> {
                    onDiagnosticsRefresh()
                    null
                }
                else -> throw LspException(LspException.METHOD_NOT_FOUND, "Unhandled method $method")
            }
        }
    }

    /** Connects in [scope] and initializes the server for the project at [rootUri]; returns what it can do. */
    suspend fun start(scope: CoroutineScope, processId: Int? = null): ServerCapabilities {
        rpc.start(scope)
        val result = rpc.request("initialize", mapOfNotNull(
            "processId" to processId,
            "clientInfo" to mapOf("name" to "kpui Editor"),
            "rootUri" to rootUri,
            "workspaceFolders" to listOf(mapOf("uri" to rootUri, "name" to rootName)),
            "capabilities" to capabilitiesOf(tellsFiles, options.snippets),
            options.initialization?.let { "initializationOptions" to it },
        ))
        capabilities = ServerCapabilities(result["capabilities"])
        serverName = result["serverInfo"]["name"].asString()
        rpc.notify("initialized", emptyMap<String, Any?>())
        for (name in options.afterStart) rpc.notify(name, null)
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

    /** Tells the server of those of [changes] on the disk that it wants to hear of. */
    fun filesChanged(changes: List<FileChange>) {
        val wished = changes.filter { change -> wishes.values.any { list -> list.any { it.covers(change) } } }
        if (wished.isEmpty()) return
        rpc.notify(WATCHED_FILES, mapOf("changes" to wished.map { mapOf("uri" to FileUris.uriOf(it.path), "type" to it.kind.number) }))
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

    /** Where what is at [position] is implemented: a type's subtypes, the functions that override one. */
    suspend fun implementation(uri: String, position: LspPosition): List<LspLocation> {
        if (!capabilities.implementation) return emptyList()
        return LspLocation.list(rpc.request("textDocument/implementation", at(uri, position)))
    }

    /** Where the type of what is at [position] is declared. */
    suspend fun typeDefinition(uri: String, position: LspPosition): List<LspLocation> {
        if (!capabilities.typeDefinition) return emptyList()
        return LspLocation.list(rpc.request("textDocument/typeDefinition", at(uri, position)))
    }

    /** The function at [position], to ask for its [incomingCalls] and [outgoingCalls]; several where a name stands for more than one. */
    suspend fun prepareCallHierarchy(uri: String, position: LspPosition): List<HierarchyItem> {
        if (!capabilities.callHierarchy) return emptyList()
        return HierarchyItem.list(rpc.request("textDocument/prepareCallHierarchy", at(uri, position)))
    }

    /** Who calls [item]. */
    suspend fun incomingCalls(item: HierarchyItem): List<Call> = Call.list(rpc.request("callHierarchy/incomingCalls", mapOf("item" to item.json)), "from")

    /** What [item] calls. */
    suspend fun outgoingCalls(item: HierarchyItem): List<Call> = Call.list(rpc.request("callHierarchy/outgoingCalls", mapOf("item" to item.json)), "to")

    /** The type at [position], to ask for its [subtypes] and [supertypes]. */
    suspend fun prepareTypeHierarchy(uri: String, position: LspPosition): List<HierarchyItem> {
        if (!capabilities.typeHierarchy) return emptyList()
        return HierarchyItem.list(rpc.request("textDocument/prepareTypeHierarchy", at(uri, position)))
    }

    /** What extends or implements [item]. */
    suspend fun subtypes(item: HierarchyItem): List<HierarchyItem> = HierarchyItem.list(rpc.request("typeHierarchy/subtypes", mapOf("item" to item.json)))

    /** What [item] extends and implements. */
    suspend fun supertypes(item: HierarchyItem): List<HierarchyItem> = HierarchyItem.list(rpc.request("typeHierarchy/supertypes", mapOf("item" to item.json)))

    /** Where what is at [position] is used, with its declaration if [includeDeclaration]. */
    suspend fun references(uri: String, position: LspPosition, includeDeclaration: Boolean = true): List<LspLocation> {
        if (!capabilities.references) return emptyList()
        val params = at(uri, position) + ("context" to mapOf("includeDeclaration" to includeDeclaration))
        return LspLocation.list(rpc.request("textDocument/references", params))
    }

    /** What could be typed at [position], in the server's order (its `sortText`). */
    suspend fun completion(uri: String, position: LspPosition): CompletionList {
        if (!capabilities.completion) return CompletionList(emptyList(), false)
        val answer = rpc.request("textDocument/completion", at(uri, position))
        fun sorted(): CompletionList {
            val list = CompletionList.from(answer)
            return CompletionList(list.items.sortedBy { it.sortText }, list.isIncomplete)
        }
        // Thousands of proposals are read and sorted away from the thread that draws.
        val items = (answer as? Map<*, *>)?.get("items") ?: answer
        return if (items is List<*> && items.size > MANY_PROPOSALS) withContext(Dispatchers.Default) { sorted() } else sorted()
    }

    /**
     * [item] with what the server leaves out of its list. TypeScript's proposes a thousand names
     * from other files and works out the import of one of them only when asked for it.
     */
    suspend fun resolve(item: CompletionItem): CompletionItem {
        if (!capabilities.resolveCompletion || item.json == null) return item
        return CompletionItem.from(rpc.request("completionItem/resolve", item.json)) ?: item
    }

    /**
     * Runs [command] on the server, as a completion proposal asks; the edits it makes come back
     * as `workspace/applyEdit` before the answer (see [onApplyEdit]).
     */
    suspend fun executeCommand(command: LspCommand): Any? =
        rpc.request("workspace/executeCommand", mapOf("command" to command.command, "arguments" to command.arguments))

    /**
     * Whether what is at [position] can be renamed, and which stretch the new name replaces:
     * `null` when it cannot. A server that does not say beforehand leaves it to the editor
     * ([RenameTarget] without a range). A server that says why not answers with an error,
     * which is thrown as an [LspException] with its message.
     */
    suspend fun prepareRename(uri: String, position: LspPosition): RenameTarget? {
        if (!capabilities.rename) return null
        if (!capabilities.prepareRename) return RenameTarget(null, null)
        return RenameTarget.from(rpc.request("textDocument/prepareRename", at(uri, position)))
    }

    /** The edits that rename what is at [position] to [newName], in every file the server knows. */
    suspend fun rename(uri: String, position: LspPosition, newName: String): WorkspaceEdit? {
        if (!capabilities.rename) return null
        return WorkspaceEdit.from(rpc.request("textDocument/rename", at(uri, position) + ("newName" to newName)))
    }

    /** The edits that go with the files' new names, each from a URI to another, asked for before they get them. */
    suspend fun willRename(files: List<Pair<String, String>>): WorkspaceEdit? =
        WorkspaceEdit.from(rpc.request("workspace/willRenameFiles", mapOf("files" to files.map { (from, to) -> mapOf("oldUri" to from, "newUri" to to) })))

    /** The signatures of the call around [position], or `null` outside a call. */
    suspend fun signatureHelp(uri: String, position: LspPosition): SignatureHelp? {
        if (!capabilities.signatureHelp) return null
        return SignatureHelp.from(rpc.request("textDocument/signatureHelp", at(uri, position)))
    }

    /**
     * What the server offers to do at [range] of the document at [uri], with the [diagnostics]
     * there, which its fixes refer to; fixes first. Empty when it offers nothing.
     */
    suspend fun codeActions(uri: String, range: LspRange, diagnostics: List<Diagnostic>): List<CodeAction> {
        if (!capabilities.codeActions) return emptyList()
        val answer = rpc.request("textDocument/codeAction", mapOf(
            "textDocument" to mapOf("uri" to uri),
            "range" to range.toJson(),
            "context" to mapOf("diagnostics" to diagnostics.map { it.toJson() }, "triggerKind" to 1),
        ))
        return CodeAction.list(answer)
    }

    /** [action] with its edit filled in by the server, when it leaves that until an action is chosen. */
    suspend fun resolve(action: CodeAction): CodeAction {
        if (!action.needsResolve || !capabilities.resolveCodeActions || action.json == null) return action
        return CodeAction.from(rpc.request("codeAction/resolve", action.json)) ?: action
    }

    /**
     * The edits that format the document at [uri] in the server's style, with tabs [tabSize]
     * columns wide and spaces for them if [insertSpaces]; only the lines of [range] if it is
     * given. `null` when the server does not format (that much).
     */
    suspend fun formatting(uri: String, tabSize: Int, insertSpaces: Boolean, range: LspRange? = null): List<TextEdit>? {
        val options = mapOf("tabSize" to tabSize, "insertSpaces" to insertSpaces, "trimTrailingWhitespace" to true)
        val textDocument = mapOf("uri" to uri)
        val answer = when {
            range != null && capabilities.rangeFormatting ->
                rpc.request("textDocument/rangeFormatting", mapOf("textDocument" to textDocument, "range" to range.toJson(), "options" to options))
            range == null && capabilities.formatting ->
                rpc.request("textDocument/formatting", mapOf("textDocument" to textDocument, "options" to options))
            else -> return null
        }
        return answer.asList()?.mapNotNull { TextEdit.from(it) } ?: emptyList()
    }

    /** The server's colouring of the whole document at [uri], or `null` when it does not colour. */
    suspend fun semanticTokens(uri: String): SemanticTokens? {
        val types = capabilities.semanticTokenTypes ?: return null
        val result = rpc.request("textDocument/semanticTokens/full", mapOf("textDocument" to mapOf("uri" to uri))) ?: return null
        return SemanticTokens.decode(result["data"].asList() ?: emptyList(), types)
    }

    /** The hints of [range] in the document at [uri], as the server sends them; see [InlayHints.from]. */
    internal suspend fun inlayHints(uri: String, range: LspRange): Any? =
        rpc.request("textDocument/inlayHint", mapOf("textDocument" to mapOf("uri" to uri), "range" to range.toJson()))

    /**
     * The problems of the document at [uri], for a server that is asked for them
     * ([ServerCapabilities.asksForDiagnostics]); `null` from one that is not. [previous] is the
     * [AskedDiagnostics.resultId] of the answer before, so that the same problems need not come again.
     */
    suspend fun diagnostics(uri: String, previous: String? = null): AskedDiagnostics? {
        if (!capabilities.asksForDiagnostics) return null
        val params = HashMap<String, Any?>()
        params["textDocument"] = mapOf("uri" to uri)
        capabilities.diagnosticsIdentifier?.let { params["identifier"] = it }
        previous?.let { params["previousResultId"] = it }
        return AskedDiagnostics.from(rpc.request("textDocument/diagnostic", params))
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

    internal companion object {
        /** The protocol's number for a message that is an error. */
        const val ERROR = 1

        private const val WATCHED_FILES = "workspace/didChangeWatchedFiles"

        private fun mapOfNotNull(vararg pairs: Pair<String, Any?>?): Map<String, Any?> = pairs.filterNotNull().toMap()

        /**
         * What the editor says it can do. That it [tellsFiles] is said only where it is true: some
         * servers watch the disk themselves for an editor that does not.
         */
        private fun capabilitiesOf(tellsFiles: Boolean, snippets: Boolean): Map<String, Any?> = mapOf(
            "general" to mapOf("positionEncodings" to listOf("utf-16")),
            "workspace" to mapOfNotNull(
                "workspaceFolders" to true,
                "configuration" to true,
                "applyEdit" to true,
                "workspaceEdit" to mapOf("documentChanges" to true),
                "fileOperations" to mapOf("willRename" to true),
                "semanticTokens" to mapOf("refreshSupport" to true),
                "diagnostics" to mapOf("refreshSupport" to true),
                "inlayHint" to mapOf("refreshSupport" to true),
                if (tellsFiles) "didChangeWatchedFiles" to mapOf("dynamicRegistration" to true, "relativePatternSupport" to true) else null,
            ),
            "textDocument" to mapOf(
                "synchronization" to mapOf("didSave" to true, "dynamicRegistration" to false),
                "hover" to mapOf("contentFormat" to listOf("plaintext", "markdown")),
                "definition" to mapOf("linkSupport" to true),
                "implementation" to mapOf("linkSupport" to true),
                "callHierarchy" to emptyMap<String, Any?>(),
                "typeHierarchy" to emptyMap<String, Any?>(),
                "inlayHint" to emptyMap<String, Any?>(),
                "typeDefinition" to mapOf("linkSupport" to true),
                "references" to emptyMap<String, Any?>(),
                "completion" to mapOf(
                    "completionItem" to mapOf("snippetSupport" to snippets, "labelDetailsSupport" to true),
                    "contextSupport" to false,
                ),
                "rename" to mapOf("prepareSupport" to true),
                "formatting" to emptyMap<String, Any?>(),
                "signatureHelp" to mapOf(
                    "signatureInformation" to mapOf(
                        "documentationFormat" to listOf("plaintext", "markdown"),
                        "parameterInformation" to mapOf("labelOffsetSupport" to true),
                        "activeParameterSupport" to true,
                    ),
                ),
                "codeAction" to mapOf(
                    "codeActionLiteralSupport" to mapOf("codeActionKind" to mapOf("valueSet" to listOf(
                        "", "quickfix", "refactor", "refactor.extract", "refactor.inline", "refactor.rewrite", "source", "source.organizeImports",
                    ))),
                    "isPreferredSupport" to true,
                    "disabledSupport" to true,
                    "dataSupport" to true,
                    "resolveSupport" to mapOf("properties" to listOf("edit")),
                ),
                "rangeFormatting" to emptyMap<String, Any?>(),
                "semanticTokens" to mapOf(
                    "requests" to mapOf("full" to true),
                    "tokenTypes" to SemanticTokens.TYPES,
                    "tokenModifiers" to emptyList<String>(),
                    "formats" to listOf("relative"),
                    "overlappingTokenSupport" to false,
                    "multilineTokenSupport" to false,
                ),
                "publishDiagnostics" to mapOf("relatedInformation" to false),
                "diagnostic" to mapOf("dynamicRegistration" to false, "relatedDocumentSupport" to false),
            ),
        )
    }
}

// From this many proposals a completion list is read on another thread.
private const val MANY_PROPOSALS = 200
