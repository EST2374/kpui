package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Document
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.Edit
import dev.kpui.editor.model.Rope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/**
 * A language server the editor starts for files whose name ends in one of the keys of
 * [languages] (`".kt"`), each mapped to the protocol's language id for them (`"kotlin"`), with
 * a [name] to show. [connect] starts the server (or connects to it) and returns the
 * transport, or `null` when it is not there (not installed); it is called once, when the first
 * such file opens, and again when it is restarted. [help] says how to install it. [options]
 * gives what else the server is told, for the project in a folder. One that [isExtra] is good to
 * have, but nobody is told where it is missing.
 */
class LanguageServerSpec(
    val name: String,
    val languages: Map<String, String>,
    val help: String? = null,
    val options: (rootPath: String) -> ServerOptions = { ServerOptions() },
    val isExtra: Boolean = false,
    val connect: (rootPath: String) -> LspTransport?,
) {
    /** Whether this server is for the file at [path]. */
    fun handles(path: String): Boolean = languages.keys.any { path.endsWith(it) }

    /** The language id of the file at [path]. */
    fun languageIdOf(path: String): String = languages.entries.first { path.endsWith(it.key) }.value
}

/**
 * What a server is told of the editor's: the [settings] it may ask for, by section (`"python"`), as
 * maps in maps, where what is not in there stays as the server has it; whether its proposals may
 * have places to fill in ([snippets]), without which some servers propose nothing at all;
 * the [initialization] options of its own that it gets at the start; and the notifications it
 * gets right [afterStart], by name. A server without [findsSubtypes] says that it can and names none.
 */
class ServerOptions(
    val settings: Map<String, Any?> = emptyMap(),
    val snippets: Boolean = false,
    val initialization: Map<String, Any?>? = null,
    val afterStart: List<String> = emptyList(),
    val findsSubtypes: Boolean = true,
) {
    internal fun toJson(): Map<String, Any?> =
        mapOf("settings" to settings, "snippets" to snippets, "initialization" to initialization, "afterStart" to afterStart, "findsSubtypes" to findsSubtypes)

    internal companion object {
        fun from(json: Any?): ServerOptions = ServerOptions(
            json["settings"].asObject() ?: emptyMap(),
            json["snippets"].asBoolean() ?: false,
            json["initialization"].asObject(),
            json["afterStart"].asList()?.mapNotNull { it.asString() } ?: emptyList(),
            json["findsSubtypes"].asBoolean() ?: true,
        )
    }
}

/** The problems a server found in one file: its [uri], its [path] when the project's file system has it, and the [diagnostics]. */
class FileProblems(val uri: String, val path: String?, val diagnostics: List<Diagnostic>)

/** Where a language server is: starting, ready, or not there and why. */
sealed class ServerState {
    object Starting : ServerState()
    class Running(val name: String) : ServerState()

    /**
     * Not there, for the short [reason]. [details] are lines to read where there are some: what
     * the server wrote before it stopped, or how to install one that [isMissing].
     */
    class Failed(val reason: String, val details: String? = null, val isMissing: Boolean = false) : ServerState()
}

/**
 * The language servers of one project: started when the first file of their language opens
 * ([attach]), told about every change of the files open in the editor, and asked for hover,
 * definitions and the rest through the [LspDocument] each file gets. Kept per project, as
 * servers index a whole project.
 *
 * A server that stopped stays so, and says why, until it is started again ([restart]). One that
 * the connection to was lost ([LspTransport.isLost]) comes back by itself: at once the first
 * time, and while that fails, when the editor has use for it (another file opens, someone
 * types, [comeBack]), not on a timer that keeps a phone awake.
 *
 * Paths are the [dev.kpui.editor.model.ProjectFs]'s; [uris] turns them into the protocol's
 * URIs and back. [scope] gives the scope the connections run in, asked for when the first
 * server starts (in the editor, the UI dispatcher's, which exists only once a window does).
 *
 * Where the project's files can all be watched ([files], [ProjectFs.watchesProjects]), a server
 * that wants to hears of each that changes on the disk, whoever wrote it.
 */
class LanguageService(
    private val rootPath: String,
    private val specs: List<LanguageServerSpec>,
    private val uris: FileUris = FileUris,
    private val files: ProjectFs? = null,
    private val scope: () -> CoroutineScope,
) {
    /** Called when the state of a server changes, on the scope's dispatcher. */
    var onChange: () -> Unit = {}

    /** Called when a server publishes diagnostics, for any file, open or not; [problems] has them all. */
    var onProblems: () -> Unit = {}

    /**
     * Makes edits a server asks for on its own (`workspace/applyEdit`); returns whether they
     * were made. Refused until set.
     */
    var onApplyEdit: suspend (WorkspaceEdit) -> Boolean = { false }

    /**
     * How long after a change the editor waits before asking for a file's colouring and its
     * problems again, so that typing does not ask once per key. Tests set it to 0.
     */
    var colourDelayMillis: Long = 250

    // Milliseconds from any start; tests have their own.
    internal var now: () -> Long = TimeSource.Monotonic.markNow().let { start -> { start.elapsedNow().inWholeMilliseconds } }

    /** The diagnostics of every file the servers published some for, files without any left out, ordered by path. */
    fun problems(): List<FileProblems> {
        val all = ArrayList<FileProblems>()
        for (server in servers.values) {
            for (uri in server.filesWithDiagnostics()) all += FileProblems(uri, uris.pathOf(uri), server.diagnosticsOf(uri))
        }
        all.sortBy { it.path ?: it.uri }
        return all
    }

    private val servers = HashMap<LanguageServerSpec, Server>()
    private var started: CoroutineScope? = null
    private var watch: ProjectWatch? = null

    /** How long changes on the disk are gathered before the servers hear of them. Tests set it to 0. */
    var watchPauseMillis: Long = 200

    // Begins when the first server asks: going through a large project is not for nothing.
    private fun watchFiles() {
        val fs = files ?: return
        if (watch != null) return
        watch = ProjectWatch(fs, rootPath, started ?: return, watchPauseMillis) { changes ->
            for (server in servers.values) server.client?.filesChanged(changes)
        }.also { it.start() }
    }

    /** The state of the server for files like [path], or `null` when there is none for them, it has not been asked for, or it is an extra that is missing or never ran. */
    fun stateFor(path: String): ServerState? {
        val spec = specs.firstOrNull { it.handles(path) } ?: return null
        val server = servers[spec] ?: return null
        return server.state.takeUnless { spec.isExtra && it is ServerState.Failed && !server.hasRun }
    }

    /** The URI of the file at [path]. */
    fun uriOf(path: String): String = uris.uriOf(path)

    /** The path of the file at [uri], or `null` if it is not a file this project's file system knows. */
    fun pathOf(uri: String): String? = uris.pathOf(uri)

    /**
     * Connects [document], the open file at [path], to the server for its language, starting
     * that server the first time; `null` when no server is for it. The document's changes go
     * to the server until [LspDocument.detach].
     */
    fun attach(path: String, document: Document): LspDocument? {
        val spec = specs.firstOrNull { it.handles(path) } ?: return null
        val server = servers.getOrPut(spec) { Server(spec).also { it.start() } }
        return LspDocument(server, path, uris.uriOf(path), spec.languageIdOf(path), document).also { server.add(it) }
    }

    /**
     * Starts the server for files like [path] again, whether it stopped, was installed only now
     * or runs and is stuck; the open files are told to the new one. Does nothing before the
     * first such file opened.
     */
    fun restart(path: String) {
        specs.firstOrNull { it.handles(path) }?.let { servers[it] }?.restart()
    }

    /**
     * Connects again to the servers whose connection was lost, for when there may be a way to
     * them again: the editor came back to the front. Nothing happens to the others.
     */
    fun comeBack() {
        for (server in servers.values) server.comeBack(asked = true)
    }

    /** Whether a server that runs says what the code must say once one of [files] is elsewhere ([willRename]). */
    fun tellsRenames(files: List<String>): Boolean = servers.any { (spec, server) -> server.isReady && files.any { spec.handles(it) && server.capabilities.tellsRename(it) } }

    /**
     * What the servers that run would change in the code when files or folders go where [moves]
     * says, each from a path to another, and [files] are all that go. To be asked before they
     * do: the places are in the files as they are, under the names they have.
     */
    suspend fun willRename(moves: List<Pair<String, String>>, files: List<String>): WorkspaceEdit {
        val changes = LinkedHashMap<String, List<TextEdit>>()
        var skipped = 0
        for ((spec, server) in servers.toList()) {
            if (!server.isReady || files.none { spec.handles(it) && server.capabilities.tellsRename(it) }) continue
            val edit = server.client?.willRename(moves.map { (from, to) -> uris.uriOf(from) to uris.uriOf(to) }) ?: continue
            // Two servers' edits of one file would not know of each other: the first one's count.
            for ((uri, edits) in edit.changes) if (edits.isNotEmpty() && uri !in changes) changes[uri] = edits
            skipped += edit.skipped
        }
        return WorkspaceEdit(changes, skipped)
    }

    /** Stops every server. */
    suspend fun stop() {
        watch?.close()
        watch = null
        for (server in servers.values.toList()) server.client?.stop()
        servers.clear()
    }

    internal inner class Server(private val spec: LanguageServerSpec) {
        var state: ServerState = ServerState.Starting
            private set(value) {
                field = value
                onChange()
            }

        var client: LspClient? = null
            private set
        private val documents = ArrayList<LspDocument>()

        // Counts the starts: one that a later one overtook must not report anything.
        private var starts = 0

        // Whether the connection was lost, when it was last made, and how long to leave it then.
        private var lost = false
        private var tried = 0L
        private var pause = FIRST_PAUSE_MILLIS

        // The last diagnostics per URI: a file opened later shows those the server published already.
        private val published = HashMap<String, List<Diagnostic>>()

        // Those of the open files that the server said when it was asked, and the names of its answers.
        private val asked = HashMap<String, List<Diagnostic>>()
        private val answers = HashMap<String, String>()

        // Whether the server publishes all by itself what it says when asked, as Kotlin's does
        // although it wants to be asked: then it is not. The two come at different times, and
        // while one is about the text before the last change, each mistake would show twice.
        private var tellsAll = false

        /** The files the server found something in. */
        fun filesWithDiagnostics(): Set<String> = (published.keys + asked.keys).filterTo(LinkedHashSet()) { diagnosticsOf(it).isNotEmpty() }

        /**
         * What the server said about the file at [uri], on its own and when asked. rust-analyzer
         * does both, and tells what the compiler said and what it found itself about one mistake.
         */
        fun diagnosticsOf(uri: String): List<Diagnostic> {
            val told = published[uri] ?: return asked[uri] ?: emptyList()
            val answered = asked[uri] ?: return told
            return told + answered.filter { one -> told.none { it.range == one.range && it.code == one.code } }
        }

        /** The scope the connection runs in, once it started. */
        val scope: CoroutineScope? get() = started
        val colourDelayMillis: Long get() = this@LanguageService.colourDelayMillis

        val capabilities: ServerCapabilities get() = client?.capabilities ?: ServerCapabilities(null)
        val isReady: Boolean get() = state is ServerState.Running

        /** Whether it ever got as far as answering. */
        var hasRun = false
            private set

        fun start() {
            val runIn = started ?: scope().also { started = it }
            val start = ++starts
            runIn.launch { connect(runIn, start) }
        }

        fun restart() {
            val runIn = started ?: return
            val old = client
            val start = ++starts
            client = null
            lost = false
            published.clear()
            asked.clear()
            answers.clear()
            tellsAll = false
            for (document in documents) document.closed()
            onProblems()
            state = ServerState.Starting
            runIn.launch {
                // A project's index is for one server at a time, so the old one goes first; one
                // that does not answer is not waited for.
                if (old != null) {
                    withTimeoutOrNull(GOODBYE_MILLIS) { old.stop() }
                    old.close()
                }
                connect(runIn, start)
            }
        }

        /** Connects again if the connection was lost, and was not only just tried unless this was [asked] for. */
        fun comeBack(asked: Boolean = false) {
            if (!lost) return
            if (asked) pause = FIRST_PAUSE_MILLIS else if (now() - tried < pause) return
            restart()
        }

        private suspend fun connect(runIn: CoroutineScope, start: Int) {
            if (start != starts) return
            tried = now()
            val transport = try {
                spec.connect(rootPath)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                state = ServerState.Failed("${spec.name}: ${failure.message ?: failure::class.simpleName}")
                return
            }
            if (transport == null) {
                state = ServerState.Failed("${spec.name} is not installed", spec.help, isMissing = true)
                return
            }
            val lsp = LspClient(transport, uris.uriOf(rootPath), rootPath.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\'), spec.options(rootPath), files?.watchesProjects == true)
            lsp.onDiagnostics = { uri, found ->
                published[uri] = found
                compare(uri)
                publish(uri)
            }
            lsp.onApplyEdit = { edit -> onApplyEdit(edit) }
            lsp.onSemanticTokensRefresh = { for (document in documents) document.colourSoon() }
            lsp.onInlayHintsRefresh = { for (document in documents) document.hintSoon() }
            lsp.onWatchFiles = ::watchFiles
            lsp.onDiagnosticsRefresh = { for (document in documents) document.checkSoon() }
            lsp.onClose = {
                if (start == starts) {
                    val ran = state is ServerState.Running
                    lost = transport.isLost
                    if (state !is ServerState.Failed) state = ServerState.Failed(if (lost) "${spec.name}: connection lost" else "${spec.name} stopped")
                    runIn.launch {
                        val words = transport.lastWords() ?: lsp.lastError
                        val now = state
                        if (words != null && start == starts && now is ServerState.Failed) state = ServerState.Failed(now.reason, words)
                    }
                    if (lost) {
                        // Longer from one failure to the next; a server that ran starts anew.
                        pause = if (ran) FIRST_PAUSE_MILLIS else minOf(pause * 2, LONGEST_PAUSE_MILLIS)
                        if (ran) comeBack()
                    }
                }
            }
            client = lsp
            try {
                lsp.start(runIn)
                if (start != starts) return
                hasRun = true
                state = ServerState.Running(lsp.serverName ?: spec.name)
                for (document in documents) document.opened()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // One that ended has said so already, in [LspClient.onClose].
                if (start == starts && !lsp.isClosed) state = ServerState.Failed("${spec.name}: ${failure.message ?: failure::class.simpleName}")
                lsp.close()
            }
        }

        private fun publish(uri: String) {
            val found = diagnosticsOf(uri)
            for (document in documents) if (document.uri == uri) document.publish(found)
            onProblems()
        }

        // Whether what the server published about [uri] holds all it said when asked, word for word.
        private fun compare(uri: String) {
            val answered = asked[uri]
            val told = published[uri]
            if (answered.isNullOrEmpty() || told == null || !told.containsAll(answered)) return
            tellsAll = true
            asked.clear()
            answers.clear()
        }

        /** Asks for the problems of the file at [uri] and shows them, for a server that wants to be asked. */
        suspend fun check(uri: String) {
            val lsp = client ?: return
            if (tellsAll) return
            var tries = 0
            while (true) {
                try {
                    val answer = lsp.diagnostics(uri, answers[uri]) ?: return
                    // Closed, restarted or known to publish it all while it answered.
                    if (client !== lsp || tellsAll || documents.none { it.uri == uri }) return
                    if (answer.resultId == null) answers.remove(uri) else answers[uri] = answer.resultId
                    // Said again also where they stayed the same: the editor moved the old ones along
                    // with what was typed since.
                    answer.diagnostics?.let { asked[uri] = it }
                    compare(uri)
                    publish(uri)
                    return
                } catch (failure: LspException) {
                    // It is busy and wants to be asked again. Any other failure is about a text
                    // that changed meanwhile, and that change asks anew.
                    if (failure.code != LspException.SERVER_CANCELLED || ++tries == MOST_TRIES) return
                    delay(BUSY_MILLIS)
                }
            }
        }

        /** Asks again for the other open files' problems when what is in [changed] can matter to them. */
        fun checkOthers(changed: LspDocument) {
            if (!capabilities.problemsCrossFiles) return
            for (document in documents) if (document.uri != changed.uri) document.checkSoon()
        }

        fun add(document: LspDocument) {
            documents.add(document)
            diagnosticsOf(document.uri).let { if (it.isNotEmpty()) document.publish(it) }
            if (isReady) document.opened() else comeBack()
        }

        fun remove(document: LspDocument) {
            documents.remove(document)
            // The same file may be open twice (in both editor groups); the server hears of it once.
            if (documents.any { it.uri == document.uri }) return
            if (isReady) client?.didClose(document.uri)
            // Nobody asks about a file that is not open, so what was said about it would stay for good.
            answers.remove(document.uri)
            if (!asked.remove(document.uri).isNullOrEmpty()) onProblems()
        }
    }

    private companion object {
        // How long a server that is restarted may take to say goodbye.
        const val GOODBYE_MILLIS = 2000L

        // How often a server that is busy is asked for a file's problems, and how long is waited in between.
        const val MOST_TRIES = 20
        const val BUSY_MILLIS = 500L

        // How long a lost connection is left alone after it was made or tried, at first and at most.
        const val FIRST_PAUSE_MILLIS = 5_000L
        const val LONGEST_PAUSE_MILLIS = 60_000L
    }
}

/**
 * One open file as a language server sees it: its changes are sent as they are made, and the
 * editor asks about places in it by offset. [diagnostics] are the server's last ones for it;
 * [onDiagnostics] hears of new ones.
 */
class LspDocument internal constructor(
    private val server: LanguageService.Server,
    /** The file's path in the project's file system. */
    val path: String,
    /** The file's URI as the server knows it. */
    val uri: String,
    /** The protocol's id of the file's language. */
    val languageId: String,
    /** The text the editor edits. */
    val document: Document,
) {
    private var version = 0
    private var isOpen = false
    private var attached = true
    private var colouring: Job? = null
    private var checking: Job? = null
    private var hinting: Job? = null

    /** The server's last diagnostics for this file, from before any change made since. */
    var diagnostics: List<Diagnostic> = emptyList()
        private set

    /** Called with new [diagnostics], on the dispatcher the server runs on. */
    var onDiagnostics: (List<Diagnostic>) -> Unit = {}

    /**
     * The server's colouring of this file, moved along with the edits made since it came;
     * empty when the server does not colour.
     */
    var semanticTokens: SemanticTokens = SemanticTokens.Empty
        private set

    /** Called when [semanticTokens] changes: a new answer of the server, or an edit that moved them. */
    var onSemanticTokens: (SemanticTokens) -> Unit = {}

    /** What the server adds to the code for the reader, moved along with the edits made since it came; empty unless [wantsHints]. */
    var inlayHints: InlayHints = InlayHints.Empty
        private set(value) {
            if (field === value) return
            field = value
            onInlayHints(value)
        }

    /** Called when [inlayHints] changes. */
    var onInlayHints: (InlayHints) -> Unit = {}

    /** Whether the server is asked for [inlayHints]. */
    var wantsHints: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            hintSoon()
        }

    init {
        document.onEdit = { before, edits -> changed(before, edits) }
    }

    /** Whether the server is running and has this file open, so that asking it makes sense. */
    val isReady: Boolean get() = isOpen && server.isReady

    /** Whether the server runs or is about to; not where it is missing or has stopped. */
    val isServed: Boolean get() = server.state !is ServerState.Failed

    /** What the server can do. */
    val capabilities: ServerCapabilities get() = server.capabilities

    /** Whether what the server says of what extends a type can be believed ([ServerOptions.findsSubtypes]). */
    val findsSubtypes: Boolean get() = server.client?.findsSubtypes ?: true

    internal fun publish(found: List<Diagnostic>) {
        diagnostics = found
        onDiagnostics(found)
    }

    // The server is gone or goes: what it said about the file goes with it.
    internal fun closed() {
        isOpen = false
        colouring?.cancel()
        checking?.cancel()
        hinting?.cancel()
        inlayHints = InlayHints.Empty
        if (semanticTokens.count > 0) {
            semanticTokens = SemanticTokens.Empty
            onSemanticTokens(semanticTokens)
        }
        if (diagnostics.isNotEmpty()) publish(emptyList())
    }

    internal fun opened() {
        if (isOpen || !attached) return
        isOpen = true
        version = 1
        server.client?.didOpen(uri, languageId, version, document.rope.toString())
        colourSoon()
        checkSoon()
        hintSoon()
    }

    /** Asks the server for this file's problems after [LanguageService.colourDelayMillis], where it wants to be asked. */
    internal fun checkSoon() {
        checking?.cancel()
        checking = null
        if (!isReady || !capabilities.asksForDiagnostics) return
        checking = server.scope?.launch {
            val wait = server.colourDelayMillis
            if (wait > 0) delay(wait)
            server.check(uri)
        }
    }

    /** Asks the server for this file's colouring after [LanguageService.colourDelayMillis], instead of an answer still to come. */
    internal fun colourSoon() {
        colouring?.cancel()
        colouring = null
        if (!isReady || capabilities.semanticTokenTypes == null) return
        val scope = server.scope ?: return
        colouring = scope.launch {
            val wait = server.colourDelayMillis
            if (wait > 0) delay(wait)
            val found = try {
                server.client?.semanticTokens(uri)
            } catch (failure: LspException) {
                // Content modified, or the server cannot right now: the next change asks again.
                null
            } ?: return@launch
            semanticTokens = found
            onSemanticTokens(found)
        }
    }

    /** Asks the server for this file's hints after [LanguageService.colourDelayMillis], where they are wanted. */
    internal fun hintSoon() {
        hinting?.cancel()
        hinting = null
        if (!wantsHints || !isReady || !capabilities.inlayHints) {
            inlayHints = InlayHints.Empty
            return
        }
        hinting = server.scope?.launch {
            val wait = server.colourDelayMillis
            if (wait > 0) delay(wait)
            val rope = document.rope
            // Of a very long file only the beginning: some servers work each hint out one by one.
            val end = if (rope.lineCount > HINTED_LINES) rope.lineStart(HINTED_LINES) else rope.length
            val answer = try {
                server.client?.inlayHints(uri, LspRange(LspPosition(0, 0), position(end)))
            } catch (failure: LspException) {
                // Changed meanwhile, or not ready: the next change or the server's own wish asks again.
                return@launch
            }
            // An edit cancels this, so the answer is about the text as it is.
            inlayHints = InlayHints.from(answer, rope)
        }
    }

    private fun changed(before: Rope, edits: List<Edit>?) {
        server.comeBack()
        val client = server.client ?: return
        if (!isOpen) return
        if (semanticTokens.count > 0) {
            // Undo and redo put a whole text in place: kept while the lines stay where they
            // were, dropped when they moved, as tokens on the wrong lines would colour nonsense.
            semanticTokens = when {
                edits != null -> semanticTokens.shifted(before, edits)
                before.lineCount == document.rope.lineCount -> semanticTokens
                else -> SemanticTokens.Empty
            }
            onSemanticTokens(semanticTokens)
        }
        if (inlayHints.count > 0) inlayHints = if (edits == null) InlayHints.Empty else inlayHints.shifted(edits)
        val changes = when {
            capabilities.sync == 0 -> return
            capabilities.sync == 1 || edits == null -> listOf(ContentChange(null, document.rope.toString()))
            // Last first: each change is then in the offsets of the text before all of them,
            // as the protocol applies them one after the other.
            else -> edits.asReversed().map { ContentChange(LspRange(before.positionOf(it.start), before.positionOf(it.end)), it.text) }
        }
        client.didChange(uri, ++version, changes)
        colourSoon()
        checkSoon()
        hintSoon()
    }

    /** Tells the server that the file was written. */
    fun saved() {
        if (!isReady) return
        val text = document.rope
        server.client?.didSave(uri) { text.toString() }
        // A linter that reads the file on the disk has something new to say only now.
        checkSoon()
        server.checkOthers(this)
    }

    /** Stops telling the server about this file. */
    fun detach() {
        if (!attached) return
        attached = false
        if (document.onEdit != null) document.onEdit = null
        colouring?.cancel()
        checking?.cancel()
        hinting?.cancel()
        server.remove(this)
        isOpen = false
    }

    private fun position(offset: Int) = document.rope.positionOf(offset)

    /** What the server says about the code at [offset], or `null`. */
    suspend fun hover(offset: Int): HoverInfo? = if (!isReady) null else server.client?.hover(uri, position(offset))

    /** Where what is at [offset] is declared. */
    suspend fun definition(offset: Int): List<LspLocation> = if (!isReady) emptyList() else server.client?.definition(uri, position(offset)) ?: emptyList()

    /** Where what is at [offset] is implemented. */
    suspend fun implementation(offset: Int): List<LspLocation> = if (!isReady) emptyList() else server.client?.implementation(uri, position(offset)) ?: emptyList()

    /** Where the type of what is at [offset] is declared. */
    suspend fun typeDefinition(offset: Int): List<LspLocation> = if (!isReady) emptyList() else server.client?.typeDefinition(uri, position(offset)) ?: emptyList()

    /** The type at [offset], from which [around] goes on; see [LspClient.prepareTypeHierarchy]. */
    suspend fun typeHierarchy(offset: Int): List<HierarchyItem> = if (!isReady) emptyList() else server.client?.prepareTypeHierarchy(uri, position(offset)) ?: emptyList()

    /** The function at [offset], from which [around] goes on; see [LspClient.prepareCallHierarchy]. */
    suspend fun callHierarchy(offset: Int): List<HierarchyItem> = if (!isReady) emptyList() else server.client?.prepareCallHierarchy(uri, position(offset)) ?: emptyList()

    /** What is one step from [item] on that [side]; also once this file is closed. */
    suspend fun around(item: HierarchyItem, side: HierarchySide): List<Call> {
        val client = server.client ?: return emptyList()
        return when (side) {
            HierarchySide.Callers -> client.incomingCalls(item)
            HierarchySide.Callees -> client.outgoingCalls(item)
            HierarchySide.Subtypes -> client.subtypes(item).map { Call(it, emptyList()) }
            HierarchySide.Supertypes -> client.supertypes(item).map { Call(it, emptyList()) }
        }
    }

    /** Where what is at [offset] is used. */
    suspend fun references(offset: Int): List<LspLocation> = if (!isReady) emptyList() else server.client?.references(uri, position(offset)) ?: emptyList()

    /** What could be typed at [offset]. */
    suspend fun completion(offset: Int): CompletionList =
        (if (!isReady) null else server.client?.completion(uri, position(offset))) ?: CompletionList(emptyList(), false)

    /** [item] with the edits elsewhere in the file that come with it, from a server that tells them only for a chosen one. */
    suspend fun resolve(item: CompletionItem): CompletionItem = (if (!isReady) null else server.client?.resolve(item)) ?: item

    /** Runs [command] on the server; what it edits arrives through [onApplyEdit]. */
    suspend fun executeCommand(command: LspCommand): Any? = if (!isReady) null else server.client?.executeCommand(command)

    /**
     * Whether what is at [offset] can be renamed: the offsets of the name to replace and the
     * name to start from, or `null` when it cannot. A server that does not say beforehand gets
     * the word at [offset]. Throws an [LspException] with the server's reason when it says why not.
     */
    suspend fun prepareRename(offset: Int): Pair<IntRange, String>? {
        if (!isReady || !capabilities.rename) return null
        val target = server.client?.prepareRename(uri, position(offset)) ?: return null
        val rope = document.rope
        val range = target.range?.let { rope.offsetsOf(it) } ?: document.wordAt(offset).let { (start, end) -> start until end }
        if (range.isEmpty()) return null
        return range to (target.placeholder ?: rope.substring(range.first, range.last + 1))
    }

    /** The signatures of the call around [offset], or `null` outside one or without a server that tells. */
    suspend fun signatureHelp(offset: Int): SignatureHelp? = if (!isReady) null else server.client?.signatureHelp(uri, position(offset))

    /**
     * What the server offers to do from [start] to [end] (the caret, or a selection), with the
     * problems found there; fixes first.
     */
    suspend fun codeActions(start: Int, end: Int = start): List<CodeAction> {
        if (!isReady || !capabilities.codeActions) return emptyList()
        val rope = document.rope
        val here = diagnostics.filter {
            val range = rope.offsetsOf(it.range)
            start <= maxOf(range.first, range.last + 1) && end >= range.first
        }
        return server.client?.codeActions(uri, LspRange(position(start), position(end)), here) ?: emptyList()
    }

    /** [action] with what it does filled in, for a server that says so only once it is chosen. */
    suspend fun resolve(action: CodeAction): CodeAction = server.client?.resolve(action) ?: action

    /**
     * The server's edits that format this file, or the lines from [start] to [end] when they
     * are given; `null` when the server does not format (that much).
     */
    suspend fun format(tabSize: Int, insertSpaces: Boolean, start: Int = -1, end: Int = -1): List<TextEdit>? {
        if (!isReady) return null
        val range = if (start < 0) null else LspRange(position(start), position(end))
        return server.client?.formatting(uri, tabSize, insertSpaces, range)
    }

    /** The edits that rename what is at [offset] to [newName], or `null` when the server cannot. */
    suspend fun rename(offset: Int, newName: String): WorkspaceEdit? =
        if (!isReady) null else server.client?.rename(uri, position(offset), newName)

    /** The diagnostics whose range covers [offset] (or touches it, for an empty range). */
    fun diagnosticsAt(offset: Int): List<Diagnostic> {
        val rope = document.rope
        return diagnostics.filter {
            val range = rope.offsetsOf(it.range)
            offset in range.first..maxOf(range.first, range.last + 1)
        }
    }

    private companion object {
        const val HINTED_LINES = 5000
    }
}

/**
 * Turns the paths of a local file system into `file:` URIs and back, percent-encoding what a
 * URI may not hold. A Windows path (`C:\src\A.kt`) becomes `file:///C:/src/A.kt`, and comes back
 * as the editor writes it, `C:/src/A.kt`.
 */
open class FileUris {
    /** The URI of [path]. */
    open fun uriOf(path: String): String {
        val slashed = path.replace('\\', '/')
        val absolute = if (slashed.startsWith("/")) slashed else "/$slashed"
        val out = StringBuilder("file://")
        for (byte in absolute.encodeToByteArray()) {
            val c = (byte.toInt() and 0xFF).toChar()
            if (c.isLetterOrDigit() && c.code < 128 || c in "-._~/:") {
                out.append(c)
            } else {
                out.append('%')
                out.append(HEX[c.code shr 4])
                out.append(HEX[c.code and 15])
            }
        }
        return out.toString()
    }

    /** The path of [uri], or `null` when it is not a `file:` URI. */
    open fun pathOf(uri: String): String? {
        if (!uri.startsWith("file:")) return null
        var rest = uri.removePrefix("file:")
        if (rest.startsWith("//")) rest = rest.substring(2).let { it.substring(it.indexOf('/').coerceAtLeast(0)) }
        val bytes = ArrayList<Byte>(rest.length)
        var i = 0
        while (i < rest.length) {
            val c = rest[i]
            // A percent sign that no two hexadecimal digits follow is itself: some servers leave the one of a folder "100%" as it is.
            val code = if (c == '%' && i + 2 < rest.length) hexOf(rest[i + 1]) * 16 + hexOf(rest[i + 2]) else -1
            if (code >= 0) {
                bytes.add(code.toByte())
                i += 3
            } else {
                for (b in c.toString().encodeToByteArray()) bytes.add(b)
                i++
            }
        }
        val path = bytes.toByteArray().decodeToString()
        // file:///C:/src is the Windows path C:/src.
        return if (path.length >= 3 && path[0] == '/' && path[2] == ':' && path[1].isLetter()) path.substring(1) else path
    }

    private fun hexOf(char: Char): Int = when (char) {
        in '0'..'9' -> char - '0'
        in 'a'..'f' -> char - 'a' + 10
        in 'A'..'F' -> char - 'A' + 10
        // So far below that no second digit brings a sum back above zero.
        else -> -1000
    }

    /** The default, for local paths. */
    companion object Default : FileUris() {
        private const val HEX = "0123456789ABCDEF"
    }
}
