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
 * both sides show that they know the token, without sending it, and agree on the keys that
 * seal everything after it:
 *
 * 1. The host sends `{"hello": "kpui-editor", "version": 2, "nonce": n1}`.
 * 2. The client answers `{"proof": ..., "nonce": n2, "purpose": ...}`, the purpose being [FILES]
 *    or [SERVER] with the `"server"` it wants, and `"client"`, a name it made up for itself:
 *    the host ends what the same client still has of that server, since it does not notice by
 *    itself that a phone left the network. The proof ([clientProof]) is an HMAC with the token
 *    over both nonces and all the client says there, so nobody on the way can ask for
 *    something else in its name, or end another client's server.
 * 3. The host checks the proof; a wrong one gets `{"error": "Wrong token"}` in the open and the
 *    connection ends. From here on every message is sealed ([SealedTransport]) with keys that
 *    both sides work out from the token and the two nonces ([keys]). The host answers `{"root":
 *    ..., "servers": [{"name": ..., "languages": {".kt": "kotlin"}}], "managesFiles": true,
 *    "deletesToTrash": true, "git": true, "commits": true, "splits": true, "saysEnd": true}`, or
 *    `{"error": ...}` and ends the connection. That
 *    the client can open the answer is the host's proof: a machine that only pretends to be
 *    the host cannot seal one, and learns nothing that is written.
 *
 * Until its proof is there, the other side is a stranger: it may send [STRANGER_BYTES] in all
 * ([LspTransport.trust]), and a host waits [STRANGER_MILLIS] for it.
 *
 * After that, a [FILES] connection is JSON-RPC: `list`, `read` and `write` requests on paths of
 * the host, where it `managesFiles` (a host from before that says nothing) also `createFile`,
 * `createFolder`, `rename` with the new path in `to`, `delete`, and `ping`, which does nothing;
 * and where it knows `git`, `gitStatus` of the project and `gitCommitted`, a file's text in the
 * last commit;
 * `watch` and `unwatch` notifications, and `changed` notifications back. A [SERVER]
 * connection is the named language server's own messages, passed through unchanged, so the
 * phone's client speaks to the desktop's server as if it ran there. A host that `saysEnd` sends
 * [SERVER_ENDED] when the server stopped; a connection that ends without it broke, and is worth
 * making again.
 *
 * What the sealing does and does not: whoever carries the connection (the Wi-Fi, a router)
 * sees how long the messages are and when they go, and can end the connection, but cannot read
 * a message, change one, leave one out or repeat one. The keys are only as secret as the
 * token: it is not sent, but whoever has it, or gets it later, can open a connection that was
 * recorded before (there is no forward secrecy), and a token that a person made up can be
 * guessed from a recorded handshake. So the token is the one [newToken] makes, and it is
 * replaced when it may have leaked. Version 1, in the editors before, sealed nothing; the two
 * do not connect to each other, so that nobody can talk one side into the open protocol.
 */
object RemoteProtocol {
    /** The name in the host's greeting. */
    const val NAME = "kpui-editor"

    /** The version of the protocol; a client refuses a host of another. 2 seals the connection. */
    const val VERSION = 2

    /** The version before, which sealed nothing: a host of it gets its own words from a client. */
    internal const val UNSEALED_VERSION = 1

    /** What a client says of a host of [UNSEALED_VERSION]. */
    internal const val UNSEALED_HOST =
        "The editor on that computer is an older one, which does not encrypt the connection. Update it there, then connect again."

    /** What a host answers a wrong proof with, the one message it sends in the open after its greeting. */
    internal const val WRONG_TOKEN = "Wrong token"

    /** What a client says when the host's answer cannot be opened with the keys of the token. */
    internal const val NOT_THE_HOST = "The host does not know the token"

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

    /**
     * The proof that the client knows [token], for this one connection ([hostNonce], [clientNonce])
     * and for all it says in its answer: the [purpose], for [SERVER] the [server] it wants, and
     * the name it gave itself ([client]). Each of the three goes in with its length, so that no
     * two answers give the same proof.
     */
    fun clientProof(token: String, hostNonce: String, clientNonce: String, purpose: String?, server: String?, client: String? = null): String {
        val said = listOf(purpose, server, client).joinToString("") { it.orEmpty().let { text -> "${text.length}:$text" } }
        return Sha256.hex(mac(token, "client\n$hostNonce\n$clientNonce\n$said"))
    }

    /**
     * The two keys of one connection: what the client sends is sealed with [Keys.client], what
     * the host sends with [Keys.host]. They come from [token] and both nonces, so each
     * connection has its own as long as one of the two sides makes its nonce at random.
     */
    internal fun keys(token: String, hostNonce: String, clientNonce: String): Keys = Keys(
        client = mac(token, "key\nclient\n$hostNonce\n$clientNonce"),
        host = mac(token, "key\nhost\n$hostNonce\n$clientNonce"),
    )

    /** The keys of a connection's two directions, 32 bytes each. */
    internal class Keys(val client: ByteArray, val host: ByteArray)

    private fun mac(token: String, message: String): ByteArray =
        Sha256.hmac(token.trim().encodeToByteArray(), message.encodeToByteArray())

    /** A token of [length] characters from [randomBytes], easy to type: no `0`, `O`, `1`, `l` or `I`. */
    fun newToken(randomBytes: (Int) -> ByteArray, length: Int = 20): String {
        val bytes = randomBytes(length)
        return buildString { for (byte in bytes) append(TOKEN_ALPHABET[(byte.toInt() and 0xFF) % TOKEN_ALPHABET.length]) }
    }

    /** A nonce of 16 random bytes in hexadecimal. */
    internal fun nonce(randomBytes: (Int) -> ByteArray): String = Sha256.hex(randomBytes(16))

    /** Whether [text] can be the other side's [nonce]: nothing else goes into a proof or a key. */
    internal fun isNonce(text: String?): Boolean =
        text != null && text.length == 32 && text.all { it in '0'..'9' || it in 'a'..'f' }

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
