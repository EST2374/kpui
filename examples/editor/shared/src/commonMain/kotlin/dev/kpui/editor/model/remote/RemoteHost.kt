package dev.kpui.editor.model.remote

import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.PictureFile
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.lsp.Json
import dev.kpui.editor.model.lsp.JsonRpc
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.LspClient
import dev.kpui.editor.model.lsp.LspException
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.lsp.asInt
import dev.kpui.editor.model.lsp.asString
import dev.kpui.editor.model.lsp.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.io.encoding.Base64

/**
 * The side of [RemoteProtocol] that has the project: it serves the folder [root] of [fs] and
 * the language [servers] to clients that know [token]. [serve] handles one connection; the
 * platform accepts them (`EditorServer` on the JVM) and calls it for each, in parallel.
 *
 * Only what is in [root] is served: a path with a `..` part or outside the folder is refused,
 * and so is one that a link in the project takes out of it. A link itself can be renamed and
 * deleted. Of Git it says and does what the editor's own commands need for the files below
 * [root]. A client is as good as someone at this computer's keyboard: the build files and Git
 * hooks that it can write are run here. So the token is worth as much as a password, and the
 * keys that seal a connection come from it too.
 * [randomBytes] must be a secure source (`SecureRandom`), since the nonces and each
 * connection's secret number come from it. [log]
 * hears who connected and what was refused.
 */
class RemoteHost(
    val root: String,
    private val fs: ProjectFs,
    private val token: String,
    private val servers: List<LanguageServerSpec>,
    private val randomBytes: (Int) -> ByteArray,
    private val log: (String) -> Unit = {},
) {
    /** How long a client has for its proof; tests wait less. */
    internal var strangerMillis = RemoteProtocol.STRANGER_MILLIS

    private val base = root.replace('\\', '/').trimEnd('/')

    private val git = GitHost(root, fs, ::below)

    // One place for each client whose proof is still to come.
    private val strangers = Semaphore(RemoteProtocol.STRANGERS)

    // The connection a client has to a server here, by the client's name for itself and the server's.
    private class Served(val transport: LspTransport) {
        val ended = CompletableDeferred<Unit>()
    }

    private val serving = Mutex()
    private val served = HashMap<String, Served>()

    /** Talks to the client at the other end of [transport] until the connection ends, then closes it. */
    suspend fun serve(transport: LspTransport) {
        try {
            val nonce = RemoteProtocol.nonce(randomBytes)
            // A number for this connection alone, forgotten with it: what is recorded stays closed.
            val secret = RemoteProtocol.secret(randomBytes)
            var key = ""
            val answer = answerOfStranger(transport, nonce) { RemoteProtocol.publicKey(secret).also { key = it } } ?: return
            val clientNonce = answer["nonce"].asString()
            val clientKey = answer["key"].asString()
            val purpose = answer["purpose"].asString()
            val wanted = answer["server"].asString()
            val client = answer["client"].asString()
            val exchange = if (clientNonce != null && RemoteProtocol.isNonce(clientNonce)) {
                RemoteProtocol.exchange(nonce, clientNonce, key, clientKey, secret, clientKey)
            } else {
                null
            }
            if (exchange == null || !RemoteProtocol.same(answer["proof"].asString(), RemoteProtocol.clientProof(token, exchange, purpose, wanted, client))) {
                log("Refused a client with a wrong token")
                // In the open: a client that does not know the token could not read it sealed.
                refuse(transport, RemoteProtocol.WRONG_TOKEN)
                return
            }
            transport.trust()
            val keys = RemoteProtocol.keys(token, exchange)
            val sealed = SealedTransport(transport, sendKey = keys.host, receiveKey = keys.client) {
                log("Ended a connection: a message did not come as the client sealed it")
            }
            val server = if (purpose == RemoteProtocol.SERVER) {
                servers.firstOrNull { it.name == wanted } ?: return refuse(sealed, "No language server $wanted here")
            } else {
                null
            }
            if (purpose != RemoteProtocol.FILES && server == null) return refuse(sealed, "Unknown purpose $purpose")
            val welcome = mapOf(
                "root" to root,
                "servers" to servers.map { mapOf("name" to it.name, "languages" to it.languages, "extra" to it.isExtra, "options" to it.options(root).toJson()) },
                "managesFiles" to fs.managesFiles,
                "deletesToTrash" to fs.deletesToTrash,
                "git" to (fs.git != null),
                "commits" to (fs.git?.commits == true),
                "splits" to (fs.git?.splits == true),
                "saysEnd" to true,
            )
            if (server == null) {
                sealed.send(Json.write(welcome))
                log("A client opened the files")
                files(sealed)
            } else {
                val mine = Served(transport)
                val key = client?.let { "$it ${server.name}" }
                val before = if (key == null) null else serving.withLock { served.put(key, mine) }
                try {
                    // A project's index is for one server at a time.
                    if (before != null) {
                        before.transport.close()
                        withTimeoutOrNull(GOODBYE_MILLIS) { before.ended.await() }
                    }
                    val connection = server.connect(root) ?: return refuse(sealed, "${server.name} is not installed here")
                    sealed.send(Json.write(welcome))
                    log("A client started ${server.name}")
                    relay(sealed, connection)
                } finally {
                    mine.ended.complete(Unit)
                    // Also when this one was cancelled.
                    if (key != null) withContext(NonCancellable) { serving.withLock { if (served[key] === mine) served.remove(key) } }
                }
            }
        } finally {
            transport.close()
        }
    }

    // Greets a client and waits for its proof, but neither for ever nor for any number of them:
    // each connection keeps a thread and a socket, and whoever can reach the port can open one.
    // The host's public number is worked out only once the client has its place, and before its
    // time runs: it takes longer than all the rest of a greeting.
    private suspend fun answerOfStranger(transport: LspTransport, nonce: String, key: () -> String): Map<String, Any?>? {
        if (!strangers.tryAcquire()) {
            log("Refused a client: too many others have not shown the token yet")
            return null
        }
        try {
            // On the wall clock, as the client's side of the handshake.
            return withContext(Dispatchers.Default) {
                val shown = key()
                withTimeoutOrNull(strangerMillis) {
                    transport.send(Json.write(mapOf("hello" to RemoteProtocol.NAME, "version" to RemoteProtocol.VERSION, "nonce" to nonce, "key" to shown)))
                    RemoteProtocol.receiveObject(transport)
                }
            }
        } finally {
            strangers.release()
        }
    }

    private suspend fun refuse(transport: LspTransport, reason: String) {
        transport.send(Json.write(mapOf("error" to reason)))
    }

    private suspend fun files(transport: LspTransport) {
        val watches = HashMap<String, AutoCloseable>()
        val ended = CompletableDeferred<Unit>()
        coroutineScope {
            val rpc = JsonRpc(transport)
            rpc.onRequest = request@{ method, params ->
                if (method == "ping") return@request null
                val asked = params["path"].asString()
                // These are about the entry of that name, which [below] looks at; all others about what a link leads to.
                val path = if (method == "rename" || method == "delete" || method.startsWith("git")) inside(asked) else reached(asked)
                when (method) {
                    // A search goes through every folder that it is told of, and would fail at one that is refused.
                    "list" -> fs.list(path).filterNot { it.isLink && fs.leadsOut(root, it.path) }.map { mapOf("name" to it.name, "path" to it.path, "directory" to it.isDirectory) }
                    "read" -> fs.read(path)
                    "readIfText" -> fs.readIfText(path)
                    // Asked for by whoever has the token, but never more than a picture may have.
                    "readBytes" -> Base64.encode(fs.readBytes(path, (params["atMost"].asInt() ?: 0).coerceIn(0, PictureFile.MAX_BYTES)))
                    "write" -> {
                        fs.write(path, params["text"].asString() ?: throw LspException(INVALID, "No text"))
                        null
                    }
                    "createFile" -> {
                        fs.createFile(path)
                        null
                    }
                    "createFolder" -> {
                        fs.createFolder(path)
                        null
                    }
                    "rename" -> {
                        fs.rename(below(path), below(params["to"].asString()))
                        null
                    }
                    "delete" -> {
                        fs.delete(below(path))
                        null
                    }
                    else -> git.answer(method, path, params)
                }
            }
            rpc.onNotification = { method, params ->
                val id = params["id"].asString()
                when {
                    id == null -> {}
                    method == "watch" -> {
                        val folder = params["path"].asString()
                        val watch = { path: String ->
                            val handle = fs.watch(path) { changed -> rpc.notify("changed", mapOf("id" to id, "path" to changed)) }
                            if (handle != null) watches.put(id, handle)?.close()
                        }
                        if (runCatching { reached(folder) }.isSuccess) folder?.let(watch)
                        // Git's own folder is above a project that is only a part of its repository.
                        else launch { if (folder != null && folder == git.folder()) watch(folder) }
                    }
                    method == "unwatch" -> watches.remove(id)?.close()
                }
            }
            rpc.onClose = { ended.complete(Unit) }
            rpc.start(this)
            ended.await()
            for (watch in watches.values) runCatching { watch.close() }
            rpc.close()
        }
    }

    // Passes messages both ways, unchanged, until either side ends; then both end.
    private suspend fun relay(client: LspTransport, server: LspTransport) {
        try {
            coroutineScope {
                val down = launch {
                    while (true) client.send(server.receive() ?: break)
                    // Its error output stays here; why it stopped goes over as an error it shows.
                    server.lastWords()?.let { words ->
                        val params = mapOf("type" to LspClient.ERROR, "message" to words)
                        client.send(Json.write(mapOf("jsonrpc" to "2.0", "method" to "window/showMessage", "params" to params)))
                    }
                    client.send(RemoteProtocol.SERVER_ENDED)
                }
                val up = launch {
                    while (true) {
                        val message = client.receive() ?: break
                        try {
                            server.send(message)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (gone: Exception) {
                            // It stopped; its last words are still to be sent.
                            down.join()
                            break
                        }
                    }
                }
                // Whichever direction ends first ends the other.
                launch {
                    up.join()
                    down.cancel()
                }
                launch {
                    down.join()
                    up.cancel()
                }
            }
        } finally {
            server.close()
        }
    }

    /** [path] if by its text it is [root] or inside it; else the request fails. */
    internal fun inside(path: String?): String {
        if (path == null) throw LspException(INVALID, "No path")
        val slashed = path.replace('\\', '/')
        val parts = slashed.split('/')
        if (".." in parts || (slashed != base && !slashed.startsWith("$base/"))) {
            log("Refused a path outside the project: $path")
            throw LspException(INVALID, "Not in the project: $path")
        }
        return path
    }

    // [path] if what is there, or would be made there, is in the project.
    private fun reached(path: String?): String = inside(path).also { stays(it, it) }

    // [path] if its entry is in a folder of the project, whatever that entry links to. The project's
    // own folder is served, but it is not the client's to rename or delete.
    private fun below(path: String?): String {
        val entry = inside(path)
        if (entry.replace('\\', '/').trimEnd('/') == base) throw LspException(INVALID, "That is the project itself: $path")
        stays(PathText.parent(entry) ?: root, entry)
        return entry
    }

    private fun stays(place: String, asked: String) {
        if (!fs.leadsOut(root, place)) return
        log("Refused a path that a link takes out of the project: $asked")
        throw LspException(INVALID, "A link leads out of the project: $asked")
    }

    private companion object {
        const val INVALID = -32602

        // How long a server whose client came anew may take to go.
        const val GOODBYE_MILLIS = 3000L
    }
}
