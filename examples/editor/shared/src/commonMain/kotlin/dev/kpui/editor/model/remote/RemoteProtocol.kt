package dev.kpui.editor.model.remote

import dev.kpui.editor.model.lsp.Json
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.lsp.asObject
import dev.kpui.editor.model.lsp.asString
import dev.kpui.editor.model.lsp.get
import kotlin.random.Random

/**
 * The protocol between the editor and a project on another machine (roadmap EM4): a desktop
 * runs the editor as a server for a folder ([RemoteHost]), and a phone opens it
 * ([RemoteProject]). Every connection carries whole messages as an [LspTransport] does (over
 * TCP with the language server protocol's own framing) and starts with a handshake in which
 * both sides show that they know the token, without sending it:
 *
 * 1. The host sends `{"hello": "kpui-editor", "version": 1, "nonce": n1}`.
 * 2. The client answers `{"proof": hmac(token, "client:" + n1), "nonce": n2, "purpose": ...}`,
 *    the purpose being [FILES] or [SERVER] with the `"server"` it wants, and `"client"`, a name
 *    it made up for itself: the host ends what the same client still has of that server, since
 *    it does not notice by itself that a phone left the network.
 * 3. The host checks the proof and answers `{"proof": hmac(token, "server:" + n2), "root": ...,
 *    "servers": [{"name": ..., "languages": {".kt": "kotlin"}}], "managesFiles": true,
 *    "deletesToTrash": true, "git": true, "commits": true, "splits": true, "saysEnd": true}`, or
 *    `{"error": ...}` and ends the connection. The client checks that proof, so a machine that only pretends to be the host
 *    learns nothing that is written.
 *
 * Until its proof is there, the other side is a stranger: it may send [STRANGER_BYTES] in all
 * ([LspTransport.trust]), and a host waits [STRANGER_MILLIS] for it.
 *
 * After that, a [FILES] connection is JSON-RPC: `list`, `read` and `write` requests on paths of
 * the host, where it `managesFiles` (a host from before that says nothing) also `createFile`,
 * `createFolder`, `rename` with the new path in `to`, `delete`, and `ping`, which does nothing;
 * and where it knows `git`, `gitStatus` of the project and `gitCommitted`, a file's text in the
 * last commit. Where it also `commits`, there is a request for each function of [Git][dev.kpui.editor.model.Git]
 * (`gitCommit`, `gitLog`, ...); those that change something answer with what Git has against it.
 * Where it `splits`, `gitCommit` takes the text of files that go in with a part of their changes;
 * `watch` and `unwatch` notifications, and `changed` notifications back. A [SERVER]
 * connection is the named language server's own messages, passed through unchanged, so the
 * phone's client speaks to the desktop's server as if it ran there. A host that `saysEnd` sends
 * [SERVER_ENDED] when the server stopped; a connection that ends without it broke, and is worth
 * making again.
 *
 * Nothing is encrypted: the token keeps strangers out, but whoever can read the network can
 * read the code. On a network that is not one's own, the connection goes through an SSH
 * tunnel (`ssh -L`) or `adb reverse`.
 */
object RemoteProtocol {
    /** The name in the host's greeting. */
    const val NAME = "kpui-editor"

    /** The version of the protocol; a host refuses clients of another. */
    const val VERSION = 1

    /** The purpose of a connection for the project's files. */
    const val FILES = "files"

    /** The purpose of a connection to one of the host's language servers. */
    const val SERVER = "server"

    /** The last message of a [SERVER] connection whose server stopped. */
    const val SERVER_ENDED = "{\"jsonrpc\":\"2.0\",\"method\":\"kpui/serverEnded\"}"

    /** The port a host listens on unless told otherwise. */
    const val DEFAULT_PORT = 7341

    /**
     * How many bytes a connection takes from the other side before that has shown that it knows
     * the token. The greeting and the proof need a few hundred; a welcome names the language
     * servers and what they are for, a few thousand.
     */
    const val STRANGER_BYTES = 64 * 1024

    /** How long a host waits for a client's proof. */
    internal const val STRANGER_MILLIS = 15_000L

    /** How many clients a host waits for at a time; one more is sent away. */
    internal const val STRANGERS = 64

    /** The proof that the client knows [token], for the host's [nonce]. */
    fun clientProof(token: String, nonce: String): String = proof(token, "client:$nonce")

    /** The proof that the host knows [token], for the client's [nonce]. */
    fun hostProof(token: String, nonce: String): String = proof(token, "server:$nonce")

    private fun proof(token: String, message: String): String =
        Sha256.hex(Sha256.hmac(token.trim().encodeToByteArray(), message.encodeToByteArray()))

    /** A token of [length] characters from [randomBytes], easy to type: no `0`, `O`, `1`, `l` or `I`. */
    fun newToken(randomBytes: (Int) -> ByteArray, length: Int = 20): String {
        val bytes = randomBytes(length)
        return buildString { for (byte in bytes) append(TOKEN_ALPHABET[(byte.toInt() and 0xFF) % TOKEN_ALPHABET.length]) }
    }

    /** A nonce of 16 random bytes in hexadecimal. */
    internal fun nonce(randomBytes: (Int) -> ByteArray): String = Sha256.hex(randomBytes(16))

    /** Compares two proofs in time that does not depend on where they differ. */
    internal fun same(a: String?, b: String): Boolean {
        if (a == null || a.length != b.length) return false
        var difference = 0
        for (i in a.indices) difference = difference or (a[i].code xor b[i].code)
        return difference == 0
    }

    internal suspend fun receiveObject(transport: LspTransport): Map<String, Any?>? {
        val text = transport.receive() ?: return null
        return try {
            Json.parse(text).asObject()
        } catch (malformed: Exception) {
            null
        }
    }

    internal fun defaultRandom(size: Int): ByteArray = Random.nextBytes(size)

    // 32 letters and digits that cannot be mistaken for each other; 256 is a multiple, so each is equally likely.
    private const val TOKEN_ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"

    internal fun errorOf(message: Map<String, Any?>): String? = message["error"].asString()
}

/**
 * A host refused the connection or could not be reached; [message] says why, to be shown. One
 * that [refused] would do so again.
 */
class RemoteException(message: String, val refused: Boolean = false) : Exception(message)
