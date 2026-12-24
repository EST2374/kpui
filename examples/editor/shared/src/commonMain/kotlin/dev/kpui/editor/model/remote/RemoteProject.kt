package dev.kpui.editor.model.remote

import dev.kpui.editor.model.FsEntry
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.GitChange
import dev.kpui.editor.model.GitStatus
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.lsp.Json
import dev.kpui.editor.model.lsp.JsonRpc
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.LspException
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.lsp.asBoolean
import dev.kpui.editor.model.lsp.asList
import dev.kpui.editor.model.lsp.asObject
import dev.kpui.editor.model.lsp.asString
import dev.kpui.editor.model.lsp.get
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A project on another machine, opened through [RemoteProtocol]: its [root] there, its files as
 * a [ProjectFs] whose paths are the host's, and the host's language servers as
 * [LanguageServerSpec]s, ready for an `IdeView`. Since the paths are the host's, the servers
 * there understand the URIs the editor sends.
 *
 * [open] makes a new, not yet connected transport to the host each time it is called
 * (a socket, in the editor; it connects when first used). The files' connection comes back by
 * itself when it was lost, as Android drops connections of apps in the background: the next
 * request opens a new one and watches again what was watched.
 */
class RemoteProject private constructor(
    private val open: () -> LspTransport,
    private val token: String,
    private val scope: CoroutineScope,
    private val randomBytes: (Int) -> ByteArray,
    /** The project's folder on the host. */
    val root: String,
    servers: List<Pair<String, Map<String, String>>>,
    private val managesFiles: Boolean,
    private val deletesToTrash: Boolean,
    private val knowsGit: Boolean,
    first: JsonRpc,
) : AutoCloseable {
    /** The project's files, through the host. */
    val fs: ProjectFs = Files(first)

    /** The host's language servers, each reached through a connection of its own. */
    val servers: List<LanguageServerSpec> = servers.map { (name, languages) ->
        LanguageServerSpec(name, languages) { ServerTransport(name) }
    }

    /** Ends the files' connection; language servers end with their own. */
    override fun close() {
        (fs as Files).close()
    }

    private inner class Files(private var rpc: JsonRpc) : ProjectFs {
        private val reconnecting = Mutex()
        private val watches = HashMap<String, Pair<String, (String) -> Unit>>()
        private var nextWatch = 0
        private var closed = false

        init {
            listen(rpc)
        }

        private fun listen(connection: JsonRpc) {
            connection.onNotification = { method, params ->
                if (method == "changed") {
                    val path = params["path"].asString()
                    val watch = params["id"].asString()?.let { watches[it] }
                    if (path != null && watch != null) watch.second(path)
                }
            }
        }

        private suspend fun connection(): JsonRpc = reconnecting.withLock {
            if (!rpc.isClosed || closed) return rpc
            val fresh = handshake(open(), token, RemoteProtocol.FILES, null, randomBytes).let { (transport, _) ->
                JsonRpc(transport).also { listen(it); it.start(scope) }
            }
            rpc = fresh
            for ((id, watch) in watches) fresh.notify("watch", mapOf("id" to id, "path" to watch.first))
            fresh
        }

        private suspend fun request(method: String, params: Map<String, Any?>): Any? {
            try {
                return connection().request(method, params)
            } catch (lost: LspException) {
                // Lost while the request was on its way: once more over a new connection.
                if (lost.code != LspException.CONNECTION_CLOSED || closed) throw lost
                return connection().request(method, params)
            }
        }

        override suspend fun list(path: String): List<FsEntry> =
            request("list", mapOf("path" to path)).asList().orEmpty().mapNotNull { entry ->
                val name = entry["name"].asString() ?: return@mapNotNull null
                val at = entry["path"].asString() ?: return@mapNotNull null
                FsEntry(name, at, entry["directory"].asBoolean() == true)
            }

        override suspend fun read(path: String): String =
            request("read", mapOf("path" to path)).asString() ?: throw RemoteException("The host sent no text for $path")

        override suspend fun write(path: String, text: String) {
            request("write", mapOf("path" to path, "text" to text))
        }

        override val managesFiles: Boolean get() = this@RemoteProject.managesFiles

        override val deletesToTrash: Boolean get() = this@RemoteProject.deletesToTrash

        override suspend fun createFile(path: String) = once("createFile", mapOf("path" to path))

        override suspend fun createFolder(path: String) = once("createFolder", mapOf("path" to path))

        override suspend fun rename(from: String, to: String) = once("rename", mapOf("path" to from, "to" to to))

        override suspend fun delete(path: String) = once("delete", mapOf("path" to path))

        // Unlike a Git on this machine it throws when the host cannot be reached: that says
        // nothing about the project.
        override val git: Git? = if (!knowsGit) null else object : Git {
            override suspend fun status(root: String): GitStatus? {
                val status = request("gitStatus", mapOf("path" to root)).asObject() ?: return null
                val changes = HashMap<String, GitChange>()
                for ((path, name) in status["changes"].asObject().orEmpty()) {
                    changes[path] = GitChange.entries.firstOrNull { it.name == name } ?: continue
                }
                val renamed = HashMap<String, String>()
                for ((path, old) in status["renamedFrom"].asObject().orEmpty()) renamed[path] = old.asString() ?: continue
                return GitStatus(status["branch"].asString().orEmpty(), status["commit"].asString(), status["folder"].asString().orEmpty(), changes, renamed)
            }

            override suspend fun committed(path: String, status: GitStatus): String? =
                request("gitCommitted", mapOf("path" to path)).asString()
        }

        // Asked twice, these would fail the second time although the first one worked. So a
        // request that may be repeated finds out first whether the connection was lost in the
        // background, and this one is sent once.
        private suspend fun once(method: String, params: Map<String, Any?>) {
            request("ping", emptyMap())
            connection().request(method, params)
        }

        override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable {
            val id = "w${nextWatch++}"
            watches[id] = folder to changed
            rpc.notify("watch", mapOf("id" to id, "path" to folder))
            return AutoCloseable {
                watches.remove(id)
                rpc.notify("unwatch", mapOf("id" to id))
            }
        }

        fun close() {
            closed = true
            rpc.close()
        }
    }

    // A language server's messages over a connection of their own; the handshake happens when
    // the client first sends or receives, since the editor asks for the transport on its UI
    // thread, where a phone must not wait for the network.
    private inner class ServerTransport(private val name: String) : LspTransport {
        private val connecting = Mutex()
        private var transport: LspTransport? = null
        private var problem: String? = null
        private var closed = false

        private suspend fun connected(): LspTransport? = connecting.withLock {
            transport?.let { return it }
            if (problem != null || closed) return null
            return try {
                handshake(open(), token, RemoteProtocol.SERVER, name, randomBytes).first.also { transport = it }
            } catch (failure: RemoteException) {
                problem = failure.message ?: "$name is not reachable"
                null
            }
        }

        override suspend fun send(message: String) {
            (connected() ?: throw RemoteException("$name is not reachable")).send(message)
        }

        override suspend fun receive(): String? = connected()?.receive()

        // What the server itself wrote comes as a message, see [RemoteHost].
        override suspend fun lastWords(): String? = problem

        override fun close() {
            closed = true
            transport?.close()
        }
    }

    companion object {
        /**
         * Connects to the host [open] reaches, shows it [token], and returns its project; throws
         * [RemoteException] with a message to show when the host cannot be reached or refuses.
         * The files' messages are read in [scope] (the UI's, in the editor: the editor's own
         * calls come from there). [randomBytes] gives the client's nonces.
         */
        suspend fun connect(
            open: () -> LspTransport,
            token: String,
            scope: CoroutineScope,
            randomBytes: (Int) -> ByteArray = RemoteProtocol::defaultRandom,
        ): RemoteProject {
            val (transport, welcome) = handshake(open(), token, RemoteProtocol.FILES, null, randomBytes)
            val root = welcome["root"].asString() ?: throw RemoteException("The host named no folder")
            val servers = welcome["servers"].asList().orEmpty().mapNotNull { server ->
                val name = server["name"].asString() ?: return@mapNotNull null
                val languages = server["languages"].asObject()?.mapNotNull { (ext, id) -> id.asString()?.let { ext to it } }?.toMap()
                if (languages.isNullOrEmpty()) null else name to languages
            }
            val rpc = JsonRpc(transport).also { it.start(scope) }
            val managesFiles = welcome["managesFiles"].asBoolean() == true
            val deletesToTrash = welcome["deletesToTrash"].asBoolean() == true
            val knowsGit = welcome["git"].asBoolean() == true
            return RemoteProject(open, token, scope, randomBytes, root, servers, managesFiles, deletesToTrash, knowsGit, rpc)
        }

        /** How long a handshake may take, connecting included, before it counts as no answer. */
        internal const val HANDSHAKE_TIMEOUT_MILLIS = 15_000L

        // The client's part of the handshake; returns the transport, ready, and the host's welcome.
        // Something that accepts the connection but never speaks (another service on the port, or
        // a socket that connected to itself on a port nobody listens on) would otherwise keep the
        // form at "Connecting…" for good. The limit runs on the wall clock, on Default: the
        // caller's dispatcher may be a test's virtual clock, which nothing moves while it waits.
        internal suspend fun handshake(
            transport: LspTransport,
            token: String,
            purpose: String,
            server: String?,
            randomBytes: (Int) -> ByteArray,
            timeoutMillis: Long = HANDSHAKE_TIMEOUT_MILLIS,
        ): Pair<LspTransport, Map<String, Any?>> {
            val done = withContext(Dispatchers.Default) {
                withTimeoutOrNull(timeoutMillis) { exchange(transport, token, purpose, server, randomBytes) }
            }
            if (done == null) {
                transport.close()
                throw RemoteException("No kpui editor answered there in time: is it running with --serve?")
            }
            return done
        }

        private suspend fun exchange(
            transport: LspTransport,
            token: String,
            purpose: String,
            server: String?,
            randomBytes: (Int) -> ByteArray,
        ): Pair<LspTransport, Map<String, Any?>> {
            try {
                val hello = RemoteProtocol.receiveObject(transport)
                    ?: throw RemoteException((transport as? Unreachable)?.problem ?: "No editor answered there: is it running with --serve?")
                if (hello["hello"].asString() != RemoteProtocol.NAME) throw RemoteException("That is no kpui editor")
                if (hello["version"] != RemoteProtocol.VERSION.toLong() && hello["version"] != RemoteProtocol.VERSION) {
                    throw RemoteException("The host speaks another version (${hello["version"]})")
                }
                val nonce = hello["nonce"].asString() ?: throw RemoteException("The host sent no nonce")
                val mine = RemoteProtocol.nonce(randomBytes)
                val answer = mutableMapOf<String, Any?>(
                    "proof" to RemoteProtocol.clientProof(token, nonce),
                    "nonce" to mine,
                    "purpose" to purpose,
                )
                if (server != null) answer["server"] = server
                transport.send(Json.write(answer))
                val welcome = RemoteProtocol.receiveObject(transport) ?: throw RemoteException("The host ended the connection")
                RemoteProtocol.errorOf(welcome)?.let { throw RemoteException(it) }
                if (!RemoteProtocol.same(welcome["proof"].asString(), RemoteProtocol.hostProof(token, mine))) {
                    throw RemoteException("The host does not know the token")
                }
                return transport to welcome
            } catch (failure: Exception) {
                transport.close()
                if (failure is RemoteException) throw failure
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                throw RemoteException(failure.message ?: failure::class.simpleName ?: "Connection failed")
            }
        }
    }
}

/** A transport that can say why it could not connect, for the message a failed handshake shows. */
interface Unreachable {
    /** Why the connection could not be made, or `null` while nothing went wrong. */
    val problem: String?
}
