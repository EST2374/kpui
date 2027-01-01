package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Rope

/**
 * A place in a document as the protocol counts: a line and a character in it, both from 0.
 * Characters are UTF-16 code units, the default encoding of the protocol and that of Kotlin's
 * strings, so a column of the editor is a character here without converting.
 */
data class LspPosition(val line: Int, val character: Int) : Comparable<LspPosition> {
    override fun compareTo(other: LspPosition): Int =
        if (line != other.line) line.compareTo(other.line) else character.compareTo(other.character)

    internal fun toJson(): Map<String, Any?> = mapOf("line" to line, "character" to character)

    internal companion object {
        fun from(json: Any?): LspPosition? {
            val line = json["line"].asInt() ?: return null
            val character = json["character"].asInt() ?: return null
            return LspPosition(line, character)
        }
    }
}

/** A stretch of a document, from [start] up to [end], exclusive. */
data class LspRange(val start: LspPosition, val end: LspPosition) {
    internal fun toJson(): Map<String, Any?> = mapOf("start" to start.toJson(), "end" to end.toJson())

    internal companion object {
        fun from(json: Any?): LspRange? {
            val start = LspPosition.from(json["start"]) ?: return null
            val end = LspPosition.from(json["end"]) ?: return null
            return LspRange(start, end)
        }
    }
}

/** A stretch of the document at [uri]: where a definition or a usage is. */
data class LspLocation(val uri: String, val range: LspRange) {
    internal companion object {
        // A Location, or a LocationLink, whose target range is what an editor selects.
        fun from(json: Any?): LspLocation? {
            val uri = json["uri"].asString() ?: json["targetUri"].asString() ?: return null
            val range = LspRange.from(json["range"]) ?: LspRange.from(json["targetSelectionRange"]) ?: LspRange.from(json["targetRange"])
            return range?.let { LspLocation(uri, it) }
        }

        // What `definition` and `references` answer: one location, a list of them, or null.
        fun list(json: Any?): List<LspLocation> = when (json) {
            null -> emptyList()
            is List<*> -> json.mapNotNull { from(it) }
            else -> listOfNotNull(from(json))
        }
    }
}

/** A function in a call hierarchy or a type in one of types: its [name], what the server adds to it ([detail]), and where its name is. */
class HierarchyItem internal constructor(val name: String, val detail: String?, val location: LspLocation, internal val json: Any?) {
    /** Whether both are the same. */
    fun isSame(other: HierarchyItem): Boolean = name == other.name && location == other.location

    internal companion object {
        fun from(json: Any?): HierarchyItem? {
            val uri = json["uri"].asString() ?: return null
            val range = LspRange.from(json["selectionRange"]) ?: LspRange.from(json["range"]) ?: return null
            return HierarchyItem(json["name"].asString() ?: return null, json["detail"].asString(), LspLocation(uri, range), json)
        }

        fun list(json: Any?): List<HierarchyItem> = json.asList()?.mapNotNull { from(it) } ?: emptyList()
    }
}

/**
 * One step in a hierarchy: the function at the other end of a call, [item], and the [places] of the calls, in
 * the file of the one that calls. Between types there is only the [item].
 */
class Call internal constructor(val item: HierarchyItem, val places: List<LspRange>) {
    internal companion object {
        // [end] is "from" where the callers were asked for, "to" for what a function calls.
        fun list(json: Any?, end: String): List<Call> = json.asList()?.mapNotNull { call ->
            HierarchyItem.from(call[end])?.let { Call(it, call["fromRanges"].asList()?.mapNotNull { range -> LspRange.from(range) } ?: emptyList()) }
        } ?: emptyList()
    }
}

/** How bad a [Diagnostic] is. */
enum class Severity { Error, Warning, Information, Hint }

/** A problem the server found: a [message] about a [range], with its [severity] and where it came from. */
data class Diagnostic(
    val range: LspRange,
    val severity: Severity,
    val message: String,
    val source: String? = null,
    val code: String? = null,
) {
    // The diagnostic as the server sent it, `data` and all, for the code actions that fix it.
    internal var json: Any? = null

    internal fun toJson(): Any? = json ?: mapOf("range" to range.toJson(), "severity" to severity.ordinal + 1, "message" to message)

    internal companion object {
        fun from(json: Any?): Diagnostic? {
            val range = LspRange.from(json["range"]) ?: return null
            // A missing severity is up to the client; an error is the cautious reading.
            val severity = when (json["severity"].asInt()) {
                2 -> Severity.Warning
                3 -> Severity.Information
                4 -> Severity.Hint
                else -> Severity.Error
            }
            val code = json["code"]?.let { if (it is Number) it.toLong().toString() else it.toString() }
            return Diagnostic(range, severity, json["message"].asString() ?: "", json["source"].asString(), code).also { it.json = json }
        }
    }
}

/**
 * A server's answer to being asked for a file's problems: its [diagnostics], or `null` when they
 * are those of the answer before; [resultId] names this answer for the next time it is asked.
 */
class AskedDiagnostics(val diagnostics: List<Diagnostic>?, val resultId: String?) {
    internal companion object {
        fun from(json: Any?): AskedDiagnostics {
            val unchanged = json["kind"].asString() == "unchanged"
            val found = if (unchanged) null else json["items"].asList()?.mapNotNull { Diagnostic.from(it) } ?: emptyList()
            return AskedDiagnostics(found, json["resultId"].asString())
        }
    }
}

/** What the server says about the code under the pointer: [text] to show, and the [range] it is about. */
data class HoverInfo(val text: String, val range: LspRange?) {
    internal companion object {
        fun from(json: Any?): HoverInfo? {
            if (json == null) return null
            val text = contents(json["contents"]).trim()
            return if (text.isEmpty()) null else HoverInfo(text, LspRange.from(json["range"]))
        }

        // MarkupContent, a MarkedString (a string or {language, value}), or a list of those;
        // shown as plain text, with the fences of Markdown's code blocks taken out.
        fun contents(json: Any?): String = when (json) {
            null -> ""
            is String -> plain(json)
            is List<*> -> json.map { contents(it) }.filter { it.isNotBlank() }.joinToString("\n\n")
            else -> {
                val value = json["value"].asString() ?: ""
                if (json["kind"] == "markdown") plain(value) else value
            }
        }

        private fun plain(markdown: String): String =
            markdown.lineSequence().filterNot { it.trimStart().startsWith("```") }.joinToString("\n")
    }
}

/** One replacement in a document: [range] becomes [newText]. */
data class TextEdit(val range: LspRange, val newText: String) {
    internal companion object {
        fun from(json: Any?): TextEdit? {
            val range = LspRange.from(json["range"]) ?: LspRange.from(json["replace"]) ?: return null
            return TextEdit(range, json["newText"].asString() ?: return null)
        }
    }
}

/**
 * Edits of several files at once, as a rename gives them: the [TextEdit]s of each file, by URI,
 * in the protocol's order. Creating, renaming and deleting files is not asked for; a server
 * that sends such operations anyway has them counted in [skipped].
 */
data class WorkspaceEdit(val changes: Map<String, List<TextEdit>>, val skipped: Int = 0) {
    /** Whether nothing is to change. */
    val isEmpty: Boolean get() = changes.values.all { it.isEmpty() }

    internal companion object {
        fun from(json: Any?): WorkspaceEdit? {
            if (json == null) return null
            val changes = LinkedHashMap<String, MutableList<TextEdit>>()
            var skipped = 0
            // `documentChanges` wins over `changes` when a server sends both.
            val documentChanges = json["documentChanges"].asList()
            if (documentChanges != null) {
                for (change in documentChanges) {
                    val uri = change["textDocument"]["uri"].asString()
                    if (uri == null || change["kind"] != null) {
                        skipped++
                        continue
                    }
                    changes.getOrPut(uri) { ArrayList() } += change["edits"].asList()?.mapNotNull { TextEdit.from(it) } ?: emptyList()
                }
            } else {
                val byUri = json["changes"] as? Map<*, *> ?: emptyMap<Any?, Any?>()
                for ((uri, edits) in byUri) {
                    if (uri !is String) continue
                    changes.getOrPut(uri) { ArrayList() } += edits.asList()?.mapNotNull { TextEdit.from(it) } ?: emptyList()
                }
            }
            return WorkspaceEdit(changes, skipped)
        }
    }
}

/**
 * Where a rename may happen, as the server's `prepareRename` says: the [range] of the name, and
 * a [placeholder] to start the new name from. Both are `null` when the server leaves it to the
 * editor (the word at the caret).
 */
data class RenameTarget(val range: LspRange?, val placeholder: String?) {
    internal companion object {
        // A Range, {range, placeholder}, or {defaultBehavior}.
        fun from(json: Any?): RenameTarget? {
            if (json == null) return null
            LspRange.from(json)?.let { return RenameTarget(it, null) }
            return RenameTarget(LspRange.from(json["range"]), json["placeholder"].asString())
        }
    }
}

/** What the server proposes at a place: its [items], and whether typing on should ask again ([isIncomplete]). */
data class CompletionList(val items: List<CompletionItem>, val isIncomplete: Boolean) {
    internal companion object {
        fun from(json: Any?): CompletionList {
            val items = if (json is List<*>) json else json["items"].asList() ?: emptyList()
            return CompletionList(items.mapNotNull { CompletionItem.from(it) }, json["isIncomplete"].asBoolean() ?: false)
        }
    }
}

/** A proposal of the server's completion: what the list shows ([label], [detail]) and what choosing it does. */
data class CompletionItem(
    val label: String,
    val detail: String?,
    /** The protocol's CompletionItemKind (3 a function, 6 a variable, 7 a class, 14 a keyword, ...), or 0. */
    val kind: Int,
    /** What to insert when there is no [edit]: replaces the word before the caret. */
    val insertText: String,
    /** The replacement to make, when the server gives one. */
    val edit: TextEdit?,
    val sortText: String,
    val filterText: String,
    /** Edits elsewhere in the file that come with it, such as an import. */
    val additionalEdits: List<TextEdit> = emptyList(),
    /**
     * What to run on the server once the edits are made. `kotlin-lsp` sends an empty edit and
     * makes the real one in answer to its command, through `workspace/applyEdit`.
     */
    val command: LspCommand? = null,
    /** The parameters part of the label, `(message: Any?) (kotlin.io)`, where the server gives it. */
    val labelDetail: String? = null,
) {
    /** Whether this proposal is a call that takes arguments, so the caret goes between its parentheses. */
    val takesArguments: Boolean
        get() = labelDetail != null && labelDetail.startsWith("(") && !labelDetail.startsWith("()")

    /**
     * What the proposal writes with its places to fill in marked ([ServerSnippet]), where it has
     * any; [insertText] and [edit] are the same without the marks.
     */
    internal var snippet: String? = null

    // The proposal as the server sent it, for asking it about the rest (`completionItem/resolve`).
    internal var json: Any? = null

    internal companion object {
        fun from(json: Any?): CompletionItem? {
            val label = json["label"].asString() ?: return null
            val isSnippet = json["insertTextFormat"].asInt() == 2
            fun clean(text: String) = if (isSnippet) ServerSnippet.expand(text).text else text
            val written = TextEdit.from(json["textEdit"])
            val edit = written?.let { it.copy(newText = clean(it.newText)) }
            return CompletionItem(
                label = label,
                detail = json["detail"].asString() ?: json["labelDetails"]["description"].asString(),
                kind = json["kind"].asInt() ?: 0,
                insertText = json["insertText"].asString()?.let(::clean) ?: label,
                edit = edit,
                sortText = json["sortText"].asString() ?: label,
                filterText = json["filterText"].asString() ?: label,
                additionalEdits = json["additionalTextEdits"].asList()?.mapNotNull { TextEdit.from(it) } ?: emptyList(),
                command = LspCommand.from(json["command"]),
                labelDetail = json["labelDetails"]["detail"].asString(),
            ).also {
                it.json = json
                if (isSnippet) it.snippet = written?.newText ?: json["insertText"].asString()
            }
        }
    }
}

/** A command of the server's, run with `workspace/executeCommand`: its [title] to show, its name and [arguments]. */
data class LspCommand(val title: String, val command: String, val arguments: List<Any?>) {
    internal companion object {
        fun from(json: Any?): LspCommand? {
            val command = json["command"].asString() ?: return null
            return LspCommand(json["title"].asString() ?: command, command, json["arguments"].asList() ?: emptyList())
        }
    }
}

/**
 * One way to call a function, as parameter info shows it: its [label] (`fun twice(x: Int): Int`),
 * where in the label each parameter is ([parameters], as ranges of the label), and which of them
 * the caret is in ([activeParameter], -1 for none).
 */
class SignatureInfo(val label: String, val documentation: String?, val parameters: List<IntRange>, val activeParameter: Int)

/**
 * What the server says about the call around the caret: every [signatures] the called name may
 * have (its overloads), the one that fits the arguments so far first in the server's view
 * ([active]).
 */
class SignatureHelp(val signatures: List<SignatureInfo>, val active: Int) {
    internal companion object {
        fun from(json: Any?): SignatureHelp? {
            val list = json["signatures"].asList() ?: return null
            val activeParameter = json["activeParameter"].asInt() ?: 0
            val signatures = list.mapNotNull { signature ->
                val label = signature["label"].asString() ?: return@mapNotNull null
                // A parameter's label is its text, found in the signature's, or its offsets there.
                var from = 0
                val parameters = signature["parameters"].asList()?.map { parameter ->
                    val name = parameter["label"]
                    val offsets = name.asList()
                    if (offsets != null && offsets.size == 2) {
                        // Within the label, whatever the server counted: the range is cut out of it.
                        val start = (offsets[0].asInt() ?: 0).coerceIn(0, label.length)
                        (start until (offsets[1].asInt() ?: start).coerceIn(start, label.length)).also { from = it.last + 1 }
                    } else {
                        val text = name.asString() ?: ""
                        val at = if (text.isEmpty()) -1 else label.indexOf(text, from)
                        if (at < 0) IntRange.EMPTY else (at until at + text.length).also { from = it.last + 1 }
                    }
                } ?: emptyList()
                SignatureInfo(label, HoverInfo.contents(signature["documentation"]).trim().ifEmpty { null }, parameters, signature["activeParameter"].asInt() ?: activeParameter)
            }
            if (signatures.isEmpty()) return null
            return SignatureHelp(signatures, (json["activeSignature"].asInt() ?: 0).coerceIn(0, signatures.size - 1))
        }
    }
}

/**
 * Something the server offers to do at a place, as IntelliJ's Alt+Enter lists it: a fix for a
 * problem there ([kind] `quickfix`), a refactoring or a change to the whole file. It makes
 * [edit], then runs [command]; a server may leave both out until it is chosen ([resolve]).
 */
class CodeAction(
    val title: String,
    val kind: String?,
    val isPreferred: Boolean,
    val edit: WorkspaceEdit?,
    val command: LspCommand?,
    // The action as the server sent it, for `codeAction/resolve`.
    internal val json: Any?,
) {
    /** Whether this fixes a problem, rather than refactoring or tidying code. */
    val isFix: Boolean get() = kind == "quickfix" || kind?.startsWith("quickfix.") == true

    /** Whether the server still has to say what it does, [edit] and [command] both missing. */
    val needsResolve: Boolean get() = edit == null && command == null

    internal companion object {
        // A CodeAction, or a bare Command (older servers); one the server disabled is left out.
        fun from(json: Any?): CodeAction? {
            val title = json["title"].asString() ?: return null
            if (json["disabled"] != null) return null
            val command = json["command"]
            if (command is String) return CodeAction(title, null, false, null, LspCommand.from(json), json)
            return CodeAction(
                title,
                json["kind"].asString(),
                json["isPreferred"].asBoolean() ?: false,
                WorkspaceEdit.from(json["edit"]),
                LspCommand.from(command),
                json,
            )
        }

        // What `codeAction` answers, fixes first and the server's preferred ones before them.
        fun list(json: Any?): List<CodeAction> {
            val all = json.asList()?.mapNotNull { from(it) } ?: return emptyList()
            return all.sortedBy { if (it.isPreferred) 0 else if (it.isFix) 1 else 2 }
        }
    }
}

/** What a server said it can do in its answer to `initialize`; only what the editor uses. */
class ServerCapabilities internal constructor(json: Any?) {
    /** How the server wants changes: 0 not at all, 1 the whole text, 2 the changed ranges. */
    val sync: Int = when (val sync = json["textDocumentSync"]) {
        is Number -> sync.toInt()
        null -> 0
        else -> sync["change"].asInt() ?: 0
    }

    /** Whether the server wants `didSave`, and with the text. */
    val saveWithText: Boolean = json["textDocumentSync"]["save"]["includeText"].asBoolean() ?: false

    val hover: Boolean = enabled(json["hoverProvider"])
    val definition: Boolean = enabled(json["definitionProvider"])
    val references: Boolean = enabled(json["referencesProvider"])
    val implementation: Boolean = enabled(json["implementationProvider"])
    val typeDefinition: Boolean = enabled(json["typeDefinitionProvider"])
    val inlayHints: Boolean = enabled(json["inlayHintProvider"])
    val callHierarchy: Boolean = enabled(json["callHierarchyProvider"])
    val typeHierarchy: Boolean = enabled(json["typeHierarchyProvider"])
    val rename: Boolean = enabled(json["renameProvider"])

    /** Whether the server tells the signatures of a call (`textDocument/signatureHelp`). */
    val signatureHelp: Boolean = json["signatureHelpProvider"] != null

    /** Characters after which the server's parameter info opens on its own, `(` and `,` for most. */
    val signatureTriggers: Set<Char> =
        json["signatureHelpProvider"]["triggerCharacters"].asList()?.mapNotNull { it.asString()?.firstOrNull() }?.toSet() ?: emptySet()

    /** Whether the server offers code actions (`textDocument/codeAction`). */
    val codeActions: Boolean = enabled(json["codeActionProvider"])

    /** Whether the server fills in a code action's edit only when it is chosen (`codeAction/resolve`). */
    val resolveCodeActions: Boolean = json["codeActionProvider"]["resolveProvider"].asBoolean() ?: false

    /** Whether the server formats a whole document (`textDocument/formatting`). */
    val formatting: Boolean = enabled(json["documentFormattingProvider"])

    /** Whether the server formats a part of one (`textDocument/rangeFormatting`). */
    val rangeFormatting: Boolean = enabled(json["documentRangeFormattingProvider"])

    /** Whether the server says before a rename what may be renamed (`prepareRename`). */
    val prepareRename: Boolean = json["renameProvider"]["prepareProvider"].asBoolean() ?: false
    val completion: Boolean = json["completionProvider"] != null

    /** Whether the server tells more about a proposal once it is chosen (`completionItem/resolve`). */
    val resolveCompletion: Boolean = json["completionProvider"]["resolveProvider"].asBoolean() ?: false

    /** Characters after which the server offers completion on its own, `.` for most languages. */
    val completionTriggers: Set<Char> =
        json["completionProvider"]["triggerCharacters"].asList()?.mapNotNull { it.asString()?.firstOrNull() }?.toSet() ?: emptySet()

    /**
     * The names of the server's semantic token types, by index, when it colours whole
     * documents (`semanticTokens/full`); `null` when it does not.
     */
    val semanticTokenTypes: List<String>? = json["semanticTokensProvider"].let { provider ->
        val full = provider["full"]
        if (full == true || full is Map<*, *>) provider["legend"]["tokenTypes"].asList()?.map { it.asString() ?: "" } else null
    }

    /**
     * Whether the server wants to be asked for a file's problems (`textDocument/diagnostic`)
     * instead of publishing them on its own; some do both, for different problems.
     */
    val asksForDiagnostics: Boolean = json["diagnosticProvider"] is Map<*, *>

    /** What the server wants to be asked under, where it says so. */
    internal val diagnosticsIdentifier: String? = json["diagnosticProvider"]["identifier"].asString()

    /** Whether a change in one file can change the problems of another, for a server that is asked for them. */
    val problemsCrossFiles: Boolean = json["diagnosticProvider"]["interFileDependencies"].asBoolean() ?: false

    // The names of files whose renaming the server wants to hear of beforehand. What it says of folders
    // is not to be relied on: TypeScript's names none and yet knows what a folder's new name means.
    private val renames: List<Regex> = json["workspace"]["fileOperations"]["willRename"]["filters"].asList()?.mapNotNull { filter ->
        val pattern = filter["pattern"]["glob"].asString()?.takeIf { filter["pattern"]["matches"].asString() != "folder" }
        pattern?.let { runCatching { Regex(FileWish.regexOf(it)) }.getOrNull() }
    } ?: emptyList()

    /** Whether the server says what other files must say once the file at [path] is elsewhere (`workspace/willRenameFiles`). */
    fun tellsRename(path: String): Boolean = path.replace('\\', '/').let { slashed -> renames.any { it.matches(slashed) } }

    private fun enabled(value: Any?): Boolean = value == true || value is Map<*, *>
}

/** The protocol's position of [offset] in this text. */
fun Rope.positionOf(offset: Int): LspPosition {
    val at = offset.coerceIn(0, length)
    val line = lineOf(at)
    return LspPosition(line, at - lineStart(line))
}

/** The offset of [position] in this text; a position past a line's end is that end, past the last line the text's end. */
fun Rope.offsetOf(position: LspPosition): Int {
    if (position.line < 0) return 0
    if (position.line >= lineCount) return length
    val start = lineStart(position.line)
    return start + position.character.coerceIn(0, lineEnd(position.line) - start)
}

/** The offsets of [range] in this text; one whose end is before its start is read the other way round, as the editors servers are written for do. */
fun Rope.offsetsOf(range: LspRange): IntRange {
    val start = offsetOf(range.start)
    val end = offsetOf(range.end)
    return minOf(start, end) until maxOf(start, end)
}
