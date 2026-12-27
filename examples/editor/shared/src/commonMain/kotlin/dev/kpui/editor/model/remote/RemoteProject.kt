package dev.kpui.editor.model.remote

import dev.kpui.editor.model.FsEntry
import dev.kpui.editor.model.Git
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.lsp.Json
import dev.kpui.editor.model.lsp.JsonRpc
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.LspException
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.lsp.ServerOptions
import dev.kpui.editor.model.lsp.asBoolean
import dev.kpui.editor.model.lsp.asList
import dev.kpui.editor.model.lsp.asObject
import dev.kpui.editor.model.lsp.asString
import dev.kpui.editor.model.lsp.get
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64
import kotlin.time.TimeSource

/**
 * A project on another machine, opened through [RemoteProtocol]: its [root] there, its files as
 * a [ProjectFs] whose paths are the host's, and the host's language servers as
 * [LanguageServerSpec]s, ready for an `IdeView`. Since the paths are the host's, the servers
 * there understand the URIs the editor sends.
 *
 * [open] makes a new, not yet connected transport to the host each time it is called
 * (a socket, in the editor; it connects when first used). The files' connection comes back by
 * itself when it was lost, as Android drops connections of apps in the background: the next
 * request opens a new one and watches again what was watched. A language server's says that it
 * was lost ([LspTransport.isLost]), and the `LanguageService` makes a new one.
 *
 * A network that goes away does not say so: a phone that left the wireless network waits for
 * an answer until TCP gives up, a quarter of an hour later. So a request that hears nothing
 * asks whether anyone is there, and takes the connections for lost where nobody answers.
 */
class RemoteProject private constructor(
    private val open: () -> LspTransport,
    private val token: String,
    private val scope: CoroutineScope,
    private val randomBytes: (Int) -> ByteArray,
    /** The project's folder on the host. */
    val root: String,
    servers: List<Served>,
    private val managesFiles: Boolean,
    private val deletesToTrash: Boolean,
    private val knowsGit: Boolean,
    private val commits: Boolean,
    private val splits: Boolean,
    saysEnd: Boolean,
    first: LspTransport,
) : AutoCloseable {
    // Milliseconds from any start.
    private val started = TimeSource.Monotonic.markNow()
    private fun now(): Long = started.elapsedNow().inWholeMilliseconds

    /** How long silence is taken for a computer that thinks; tests are less patient. */
    internal var patience = Patience()

    private val home: CoroutineContext = scope.coroutineContext[ContinuationInterceptor] ?: EmptyCoroutineContext

    // What this project calls itself to the host.
    private val client = RemoteProtocol.nonce(randomBytes)

    // The connections to language servers that are open: they go the way of the files'.
    private val serverWays = ArrayList<ServerTransport>()

    /** The project's files, through the host. */
    val fs: ProjectFs = Files(first)

    /** The host's language servers, each reached through a connection of its own. */
    val servers: List<LanguageServerSpec> = servers.map { server ->
        LanguageServerSpec(server.name, server.languages, options = { server.options }, isExtra = server.isExtra) { ServerTransport(server.name, saysEnd) }
    }

    /** A language server as the host describes it; what it is told is worked out there, where its files are. */
    private class Served(val name: String, val languages: Map<String, String>, val isExtra: Boolean, val options: ServerOptions)

    /** Ends the files' connection; language servers end with their own. */
    override fun close() {
        (fs as Files).close()
    }

    private inner class Files(first: LspTransport) : ProjectFs {
        private var way = Way(first)
        private val reconnecting = Mutex()
        private val watches = HashMap<String, Pair<String, (String) -> Unit>>()
        private var nextWatch = 0
        private var closed = false

        // One connection, and the watch over it while requests wait for their answers.
        private inner class Way(private val transport: LspTransport) {
            val rpc = JsonRpc(transport)
            private var asking = 0
            private var guard: Job? = null
            private var heardAt = now()

            init {
                rpc.onNotification = { method, params ->
                    if (method == "changed") {
                        val path = params["path"].asString()
                        val watch = params["id"].asString()?.let { watches[it] }
                        if (path != null && watch != null) watch.second(path)
                    }
                }
                rpc.start(scope)
            }

            suspend fun ask(method: String, params: Map<String, Any?>): Any? {
                if (asking++ == 0) guard = scope.launch { watchOver() }
                try {
                    return rpc.request(method, params).also { heardAt = now() }
                } finally {
                    if (--asking == 0) guard?.cancel()
                }
            }

            /** Whether someone answers, asked only after a while without a word. */
            suspend fun isAlive(): Boolean {
                if (rpc.isClosed) return false
                if (asking > 0 || now() - heardAt < patience.idleMillis) return true
                val ping = scope.async { runCatching { rpc.request("ping") } }
                val answered = withContext(Dispatchers.Default) { withTimeoutOrNull(patience.pingMillis) { ping.await() } }
                if (answered == null) lose() else heardAt = now()
                ping.cancel()
                return !rpc.isClosed
            }

            // After a time in which nothing went either way it asks whether anyone is there; what
            // takes long, a pull or a large file, is no silence, since the host answers beside it.
            private suspend fun watchOver() {
                var before = rpc.heard to transport.moved
                var silent = 0
                while (true) {
                    // On the wall clock, as the handshake.
                    withContext(Dispatchers.Default) { delay(patience.quietMillis) }
                    val now = rpc.heard to transport.moved
                    // The question itself is something that went, so silence has to last once more.
                    if (now.first != before.first || silent != 1 && now.second != before.second) silent = 0 else silent++
                    before = now
                    if (silent == 1) scope.launch { runCatching { rpc.request("ping") } }
                    if (silent == 3) return lose()
                }
            }

            // Nobody is there: whoever waits hears it now, and the servers' connections went the same way.
            private fun lose() {
                rpc.close()
                for (way in serverWays.toList()) way.lose()
            }
        }

        private suspend fun connection(): Way = reconnecting.withLock {
            if (closed || way.isAlive()) return way
            val fresh = Way(handshake(open(), token, RemoteProtocol.FILES, null, randomBytes).first)
            way = fresh
            for ((id, watch) in watches) fresh.rpc.notify("watch", mapOf("id" to id, "path" to watch.first))
            fresh
        }

        // A search or a picture asks from other threads than the window, and nothing here is
        // guarded against several: all of it happens where the answers are read.
        private suspend fun request(method: String, params: Map<String, Any?>): Any? = withContext(home) {
            try {
                connection().ask(method, params)
            } catch (lost: LspException) {
                // Lost while the request was on its way: once more over a new connection.
                if (lost.code != LspException.CONNECTION_CLOSED || closed) throw lost
                connection().ask(method, params)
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

        // Whether the computer's editor knows the question; an older one sends every picture whole.
        private var knowsTexts = true

        override suspend fun readIfText(path: String): String? {
            if (knowsTexts) try {
                return request("readIfText", mapOf("path" to path)).asString()
            } catch (failure: LspException) {
                if (failure.code != LspException.METHOD_NOT_FOUND) throw failure
                knowsTexts = false
            }
            return super.readIfText(path)
        }

        override suspend fun readBytes(path: String, atMost: Int): ByteArray = try {
            val sent = request("readBytes", mapOf("path" to path, "atMost" to atMost)).asString() ?: throw RemoteException("The host sent nothing for $path")
            Base64.decode(sent)
        } catch (failure: LspException) {
            throw if (failure.code == LspException.METHOD_NOT_FOUND) RemoteException(OLDER_HOST) else failure
        }

        override suspend fun write(path: String, text: String) {
            request("write", mapOf("path" to path, "text" to text))
        }

        override val managesFiles: Boolean get() = this@RemoteProject.managesFiles

        override val deletesToTrash: Boolean get() = this@RemoteProject.deletesToTrash

        override suspend fun createFile(path: String) {
            once("createFile", mapOf("path" to path))
        }

        override suspend fun createFolder(path: String) {
            once("createFolder", mapOf("path" to path))
        }

        override suspend fun rename(from: String, to: String) {
            once("rename", mapOf("path" to from, "to" to to))
        }

        override suspend fun delete(path: String) {
            once("delete", mapOf("path" to path))
        }

        override val git: Git? = if (knowsGit) RemoteGit(commits, splits, ::request, ::once) else null

        // Asked twice, these would fail the second time although the first one worked. So a
        // request that may be repeated finds out first whether the connection was lost in the
        // background, and this one is sent once.
        private suspend fun once(method: String, params: Map<String, Any?>): Any? = withContext(home) {
            request("ping", emptyMap())
            connection().ask(method, params)
        }

        override fun watch(folder: String, changed: (path: String) -> Unit): AutoCloseable {
            val id = "w${nextWatch++}"
            watches[id] = folder to changed
            way.rpc.notify("watch", mapOf("id" to id, "path" to folder))
            return AutoCloseable {
                watches.remove(id)
                way.rpc.notify("unwatch", mapOf("id" to id))
            }
        }

        fun close() {
            closed = true
            way.rpc.close()
        }
    }

    // A language server's messages over a connection of their own; the handshake happens when
    // the client first sends or receives, since the editor asks for the transport on its UI
    // thread, where a phone must not wait for the network.
    // One that ends without a word from the host was lost, if this host [saysEnd].
    private inner class ServerTransport(private val name: String, private val saysEnd: Boolean) : LspTransport {
        private val connecting = Mutex()
        private var transport: LspTransport? = null
        private var problem: String? = null
        private var closed = false
        private var ended = false

        override var isLost: Boolean = false
            private set

        private suspend fun connected(): LspTransport? = connecting.withLock {
            transport?.let { return it }
            if (problem != null || closed) return null
            return try {
                handshake(open(), token, RemoteProtocol.SERVER, name, randomBytes, client = client).first.also {
                    transport = it
                    serverWays += this
                }
            } catch (failure: RemoteException) {
                problem = failure.message ?: "$name is not reachable"
                isLost = !failure.refused && !closed
                null
            }
        }

        override suspend fun send(message: String) {
            val way = connected() ?: throw RemoteException("$name is not reachable")
            try {
                way.send(message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                broke()
                throw failure
            }
        }

        override suspend fun receive(): String? {
            val message = (connected() ?: return null).receive()
            if (message == null) broke()
            if (message != RemoteProtocol.SERVER_ENDED) return message
            ended = true
            return null
        }

        private fun broke() {
            if (saysEnd && !ended && !closed) isLost = true
            serverWays -= this
        }

        /** Nobody is at the other end any more, as the files' connection found out. */
        fun lose() {
            broke()
            transport?.close()
        }

        // What the server itself wrote comes as a message, see [RemoteHost].
        override suspend fun lastWords(): String? = problem

        override fun close() {
            closed = true
            serverWays -= this
            transport?.close()
        }
    }

    companion object {
        /**
         * Connects to the host [open] reaches, shows it [token], and returns its project; throws
         * [RemoteException] with a message to show when the host cannot be reached or refuses.
         * The files' messages are read in [scope] (the UI's, in the editor: the editor's own
         * calls come from there). [randomBytes] gives the client's nonces and the secret number of
         * each connection, which go into the keys that seal it: a program gives its platform's
         * secure source.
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
                // A host from before says neither of the other two.
                if (languages.isNullOrEmpty()) null
                else Served(name, languages, server["extra"].asBoolean() == true, ServerOptions.from(server["options"]))
            }
            val managesFiles = welcome["managesFiles"].asBoolean() == true
            val deletesToTrash = welcome["deletesToTrash"].asBoolean() == true
            val knowsGit = welcome["git"].asBoolean() == true
            // A host from before only says what changed.
            val commits = welcome["commits"].asBoolean() == true
            // And one that does not know of parts would commit the whole file.
            val splits = welcome["splits"].asBoolean() == true
            val saysEnd = welcome["saysEnd"].asBoolean() == true
            return RemoteProject(open, token, scope, randomBytes, root, servers, managesFiles, deletesToTrash, knowsGit, commits, splits, saysEnd, transport)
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
            client: String? = null,
        ): Pair<LspTransport, Map<String, Any?>> {
            val done = withContext(Dispatchers.Default) {
                withTimeoutOrNull(timeoutMillis) { exchange(transport, token, purpose, server, randomBytes, client) }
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
            client: String?,
        ): Pair<LspTransport, Map<String, Any?>> {
            try {
                val hello = RemoteProtocol.receiveObject(transport)
                    ?: throw RemoteException((transport as? Unreachable)?.problem ?: "No editor answered there: is it running with --serve?")
                if (hello["hello"].asString() != RemoteProtocol.NAME) throw RemoteException("That is no kpui editor", refused = true)
                val version = (hello["version"] as? Number)?.toLong()
                if (version == RemoteProtocol.UNSEALED_VERSION.toLong()) throw RemoteException(RemoteProtocol.UNSEALED_HOST, refused = true)
                if (version != RemoteProtocol.VERSION.toLong()) {
                    throw RemoteException("The host speaks another version (${hello["version"]})", refused = true)
                }
                val nonce = hello["nonce"].asString()?.takeIf(RemoteProtocol::isNonce) ?: throw RemoteException("The host sent no nonce")
                val mine = RemoteProtocol.nonce(randomBytes)
                val secret = RemoteProtocol.secret(randomBytes)
                val key = RemoteProtocol.publicKey(secret)
                val hostKey = hello["key"].asString()
                val exchange = RemoteProtocol.exchange(nonce, mine, hostKey, key, secret, hostKey) ?: throw RemoteException("The host sent no key")
                val answer = mutableMapOf<String, Any?>(
                    "proof" to RemoteProtocol.clientProof(token, exchange, purpose, server, client),
                    "nonce" to mine,
                    "key" to key,
                    "purpose" to purpose,
                )
                if (server != null) answer["server"] = server
                if (client != null) answer["client"] = client
                transport.send(Json.write(answer))
                val reply = transport.receive() ?: throw RemoteException("The host ended the connection")
                val keys = RemoteProtocol.keys(token, exchange)
                val opened = SealedTransport.open(keys.host, 0, reply) ?: throw RemoteException(refusal(reply), refused = true)
                val welcome = try {
                    Json.parse(opened).asObject()
                } catch (malformed: Exception) {
                    null
                } ?: throw RemoteException("The host ended the connection")
                // Sealed, so these are the host's own words.
                RemoteProtocol.errorOf(welcome)?.let { throw RemoteException(it, refused = true) }
                transport.trust()
                return SealedTransport(transport, sendKey = keys.client, receiveKey = keys.host, received = 1) to welcome
            } catch (failure: Exception) {
                transport.close()
                if (failure is RemoteException) throw failure
                if (failure is CancellationException) throw failure
                throw RemoteException(failure.message ?: failure::class.simpleName ?: "Connection failed")
            }
        }
    }
}

/** How long a [RemoteProject] waits in silence, in milliseconds. */
internal class Patience(
    /** While an answer is due: after this it asks whether anyone is there, and gives up after two more. */
    val quietMillis: Long = 10_000,
    /** Without a request: after this the next one makes sure first that someone is there. */
    val idleMillis: Long = 30_000,
    /** How long that may take. */
    val pingMillis: Long = 3_000,
)

// What to say of an answer that is not sealed with the token's keys. A host that knows another
// token says so in the open; whatever else comes there can be anyone's words, and is not shown.
private fun refusal(reply: String): String {
    val error = try {
        Json.parse(reply).asObject()?.let(RemoteProtocol::errorOf)
    } catch (malformed: Exception) {
        null
    }
    return if (error == RemoteProtocol.WRONG_TOKEN) RemoteProtocol.WRONG_TOKEN else RemoteProtocol.NOT_THE_HOST
}

/** A transport that can say why it could not connect, for the message a failed handshake shows. */
interface Unreachable {
    /** Why the connection could not be made, or `null` while nothing went wrong. */
    val problem: String?
}

/** What a phone says when the computer does not know a request that came with a newer editor. */
internal const val OLDER_HOST = "The editor on the computer is an older one, which cannot do that"
