package dev.kpui.editor.model.remote

import dev.kpui.editor.model.FsEntry
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.lsp.Json
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.LspTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** That a remote project's connection cannot be read or changed by whoever carries it. */
class SealedTest {
    @Test
    fun chaCha20Poly1305MatchesTheStandardsVector() {
        // RFC 8439, 2.8.2.
        val key = ByteArray(32) { (0x80 + it).toByte() }
        val nonce = bytes("070000004041424344454647")
        val aad = bytes("50515253c0c1c2c3c4c5c6c7")
        val plain = "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it."
        val expected = "d31a8d34648e60db7b86afbc53ef7ec2a4aded51296e08fea9e2b5a736ee62d63dbea45e8ca9671282fafb69da92728b" +
            "1a71de0a9e060b2905d6a5b67ecd3b3692ddbd7f2d778b8c9803aee328091b58fab324e4fad675945585808b4831d7bc" +
            "3ff4def08e4b7a9de576d26586cec64b6116" + "1ae10b594f09e26a7e902ecbd0600691"
        val sealed = ChaCha20Poly1305.seal(key, nonce, plain.encodeToByteArray(), aad)
        assertEquals(expected, Sha256.hex(sealed))
        assertEquals(plain, ChaCha20Poly1305.open(key, nonce, sealed, aad)?.decodeToString())
    }

    @Test
    fun whatWasChangedDoesNotOpen() {
        val key = ByteArray(32) { (7 * it).toByte() }
        val nonce = ByteArray(12) { it.toByte() }
        // Around the sizes of the cipher's and the tag's blocks, and nothing at all.
        for (size in listOf(0, 1, 15, 16, 17, 63, 64, 65, 127, 128, 129, 1000)) {
            val plain = ByteArray(size) { (it * 31 + size).toByte() }
            val sealed = ChaCha20Poly1305.seal(key, nonce, plain)
            assertEquals(size + ChaCha20Poly1305.TAG, sealed.size)
            assertContentEquals(plain, ChaCha20Poly1305.open(key, nonce, sealed), "$size bytes")
            for (at in sealed.indices) {
                val changed = sealed.copyOf().also { it[at] = (it[at].toInt() xor 0x20).toByte() }
                assertNull(ChaCha20Poly1305.open(key, nonce, changed), "$size bytes, byte $at changed")
            }
            assertNull(ChaCha20Poly1305.open(key, nonce, sealed.copyOf(sealed.size - 1)), "cut")
            assertNull(ChaCha20Poly1305.open(key.copyOf().also { it[31]++ }, nonce, sealed), "another key")
            assertNull(ChaCha20Poly1305.open(key, nonce.copyOf().also { it[4]++ }, sealed), "another number")
            assertNull(ChaCha20Poly1305.open(key, nonce, sealed, byteArrayOf(1)), "other data beside it")
        }
        assertNull(ChaCha20Poly1305.open(key, nonce, ByteArray(3)), "shorter than a tag")
    }

    @Test
    fun aSealedConnectionCarriesMessagesThatTheWireCannotRead() = runTest {
        val wire = Wire()
        val keys = RemoteProtocol.keys(TOKEN, "00".repeat(16), "11".repeat(16))
        val phone = SealedTransport(wire.client, sendKey = keys.client, receiveKey = keys.host)
        val computer = SealedTransport(wire.host, sendKey = keys.host, receiveKey = keys.client)
        phone.send("fun main() {}")
        phone.send("fun main() {}")
        phone.send("")
        computer.send("Grüße, 你好")
        assertEquals("fun main() {}", computer.receive())
        assertEquals("fun main() {}", computer.receive())
        assertEquals("", computer.receive())
        assertEquals("Grüße, 你好", phone.receive())
        assertEquals(4, wire.seen.size)
        assertTrue(wire.seen.none { "main" in it || "Gr" in it }, "${wire.seen}")
        // The same text twice does not look the same twice.
        assertTrue(wire.seen[0] != wire.seen[1])
        // The keys are one connection's, and one direction's.
        val other = RemoteProtocol.keys(TOKEN, "00".repeat(16), "22".repeat(16))
        assertTrue(!keys.client.contentEquals(keys.host) && !keys.client.contentEquals(other.client) && !keys.host.contentEquals(other.host))
        assertTrue(!keys.client.contentEquals(RemoteProtocol.keys("another", "00".repeat(16), "11".repeat(16)).client))
        assertEquals(32, keys.client.size)
    }

    @Test
    fun aMessageThatWasChangedRepeatedLeftOutOrSwappedEndsTheConnection() = runTest {
        // What whoever carries the connection can do to the second of three messages.
        val meddling = mapOf<String, (List<String>) -> List<String>>(
            "changed" to { sent -> listOf(sent[0], sent[1].replaceFirst(sent[1][5], if (sent[1][5] == 'A') 'B' else 'A'), sent[2]) },
            "repeated" to { sent -> listOf(sent[0], sent[0], sent[1]) },
            "left out" to { sent -> listOf(sent[0], sent[2]) },
            "swapped" to { sent -> listOf(sent[0], sent[2], sent[1]) },
            "from the other direction" to { sent -> listOf(sent[0], sent[3]) },
            "in the open" to { sent -> listOf(sent[0], "{\"jsonrpc\":\"2.0\",\"method\":\"write\"}") },
            "no Base64" to { sent -> listOf(sent[0], "Content-Length: 5") },
        )
        for ((what, meddle) in meddling) {
            val wire = Wire()
            val keys = RemoteProtocol.keys(TOKEN, "00".repeat(16), "11".repeat(16))
            var noticed = 0
            val phone = SealedTransport(wire.client, sendKey = keys.client, receiveKey = keys.host)
            val computer = SealedTransport(wire.host, sendKey = keys.host, receiveKey = keys.client)
            for (text in listOf("one", "two", "three")) phone.send(text)
            computer.send("back")
            val sent = wire.seen.toList()
            // Sent again to a host that has opened nothing yet.
            val again = Wire()
            val fresh = SealedTransport(again.host, sendKey = keys.host, receiveKey = keys.client) { noticed++ }
            for (message in meddle(sent)) again.client.send(message)
            assertEquals("one", fresh.receive(), what)
            assertNull(fresh.receive(), what)
            assertEquals(1, noticed, what)
            // And the connection is over: nothing that comes later is taken.
            assertNull(again.client.receive(), what)
            assertEquals("one", computer.receive())
        }
    }

    @Test
    fun nothingOfAProjectCrossesTheNetworkInTheOpen() = runTest {
        val files = Files(mapOf("/work/secret-project/src/Key.kt" to "val password = \"hunter2\"\n"))
        val upper = LanguageServerSpec("Upper", mapOf(".kt" to "kotlin")) { Echo() }
        val host = RemoteHost("/work/secret-project", files, TOKEN, listOf(upper), ::counting)
        val wires = ArrayList<Wire>()
        val project = RemoteProject.connect(wireTo(host, wires), TOKEN, backgroundScope, ::counting)
        assertEquals("/work/secret-project", project.root)
        assertEquals("val password = \"hunter2\"\n", project.fs.read("/work/secret-project/src/Key.kt"))
        project.fs.write("/work/secret-project/src/Key.kt", "val password = \"correct horse\"\n")
        assertEquals("val password = \"correct horse\"\n", files.texts["/work/secret-project/src/Key.kt"])
        val server = project.servers.single().connect(project.root)!!
        server.send("textDocument/didOpen hunter2")
        assertEquals("TEXTDOCUMENT/DIDOPEN HUNTER2", server.receive())
        server.close()
        project.close()
        assertEquals(2, wires.size)
        for (wire in wires) {
            // The greeting and the client's answer; all after them is sealed.
            assertTrue(wire.seen.size >= 4, "${wire.seen}")
            assertTrue("\"hello\"" in wire.seen[0])
            for (message in wire.seen.drop(2)) assertTrue(message.none { it == '{' || it == '"' || it == ' ' }, message)
            val all = wire.seen.joinToString("\n")
            for (secret in listOf("secret-project", "hunter2", "HUNTER2", "correct horse", "Key.kt", "didOpen", TOKEN)) {
                assertTrue(secret !in all, "$secret in $all")
            }
        }
    }

    @Test
    fun aMachineThatOnlyPretendsToBeTheHostIsFound() = runTest {
        // It greets, takes whatever proof comes and welcomes in the open, as a host from before did.
        suspend fun pretend(wire: Wire, answer: (Map<String, Any?>) -> String) {
            wire.host.send(Json.write(mapOf("hello" to RemoteProtocol.NAME, "version" to RemoteProtocol.VERSION, "nonce" to "ab".repeat(16))))
            val proof = RemoteProtocol.receiveObject(wire.host)!!
            wire.host.send(answer(proof))
        }
        val welcome = Json.write(mapOf("proof" to "00".repeat(32), "root" to "/work/app", "servers" to emptyList<Any>()))
        val answers = mapOf<String, (Map<String, Any?>) -> String>(
            "a welcome in the open" to { welcome },
            "an error in the open with its own words" to { Json.write(mapOf("error" to "Type your token at example.org")) },
            "a welcome sealed with another token" to { proof ->
                val keys = RemoteProtocol.keys("another", "ab".repeat(16), proof["nonce"] as String)
                Base64.encode(ChaCha20Poly1305.seal(keys.host, ByteArray(ChaCha20Poly1305.NONCE), welcome.encodeToByteArray()))
            },
        )
        for ((what, answer) in answers) {
            val wire = Wire()
            backgroundScope.launch { pretend(wire, answer) }
            val fooled = assertFailsWith<RemoteException>(what) { RemoteProject.handshake(wire.client, TOKEN, RemoteProtocol.FILES, null, ::counting) }
            assertEquals("The host does not know the token", fooled.message, what)
            // And the phone has ended the connection.
            assertNull(wire.host.receive(), what)
        }
        // A host with another token says so itself, in the two words a phone shows from the open.
        val wire = Wire()
        backgroundScope.launch { pretend(wire) { Json.write(mapOf("error" to "Wrong token")) } }
        val refused = assertFailsWith<RemoteException> { RemoteProject.handshake(wire.client, TOKEN, RemoteProtocol.FILES, null, ::counting) }
        assertEquals("Wrong token", refused.message)
    }

    @Test
    fun anEditorFromBeforeAndANewOneDoNotConnect() = runTest {
        // A host from before greets with version 1; the phone says which side to update.
        val wire = Wire()
        wire.host.send(Json.write(mapOf("hello" to RemoteProtocol.NAME, "version" to 1, "nonce" to "ab".repeat(16))))
        val old = assertFailsWith<RemoteException> { RemoteProject.handshake(wire.client, TOKEN, RemoteProtocol.FILES, null, ::counting) }
        assertTrue("older" in old.message.orEmpty() && "Update" in old.message.orEmpty(), old.message)
        // It has not shown a proof to a host that would not seal.
        assertNull(wire.host.receive())

        // A phone from before answers a new host with the old proof, which only covers the host's nonce.
        val said = ArrayList<String>()
        val host = RemoteHost("/work/app", Files(emptyMap()), TOKEN, emptyList(), ::counting) { said += it }
        val before = Wire()
        backgroundScope.launch { host.serve(before.host) }
        val hello = RemoteProtocol.receiveObject(before.client)!!
        assertEquals(2L, (hello["version"] as Number).toLong())
        val oldProof = Sha256.hex(Sha256.hmac(TOKEN.encodeToByteArray(), "client:${hello["nonce"]}".encodeToByteArray()))
        before.client.send(Json.write(mapOf("proof" to oldProof, "nonce" to "cd".repeat(16), "purpose" to RemoteProtocol.FILES)))
        assertEquals("Wrong token", RemoteProtocol.receiveObject(before.client)?.get("error"))
        assertNull(before.client.receive())
        assertEquals(listOf("Refused a client with a wrong token"), said)
    }

    @Test
    fun nobodyOnTheWayAsksForSomethingElseInThePhonesName() = runTest {
        val upper = LanguageServerSpec("Upper", mapOf(".kt" to "kotlin")) { Echo() }
        val lower = LanguageServerSpec("Lower", mapOf(".kt" to "kotlin")) { Echo() }
        val changes = mapOf<String, (MutableMap<String, Any?>) -> Unit>(
            "the files instead of a server" to { it["purpose"] = RemoteProtocol.FILES },
            "another server" to { it["server"] = "Lower" },
            "another client's name, whose server the host would end" to { it["client"] = "someone else" },
            "no name" to { it.remove("client") },
            "another nonce" to { it["nonce"] = "ef".repeat(16) },
            "no nonce" to { it.remove("nonce") },
            "a nonce that is none" to { it["nonce"] = "\n" + "e".repeat(31) },
        )
        for ((what, change) in changes) {
            val said = ArrayList<String>()
            val host = RemoteHost("/work/app", Files(emptyMap()), TOKEN, listOf(upper, lower), ::counting) { said += it }
            val toHost = Wire()
            val toPhone = Wire()
            backgroundScope.launch { host.serve(toHost.host) }
            // Whoever sits in between passes the greeting on, changes the phone's answer, and passes the rest on.
            backgroundScope.launch {
                toPhone.host.send(toHost.client.receive()!!)
                val answer = RemoteProtocol.receiveObject(toPhone.host)!!.toMutableMap().also(change)
                toHost.client.send(Json.write(answer))
                while (true) toPhone.host.send(toHost.client.receive() ?: break)
                toPhone.host.close()
            }
            val failed = assertFailsWith<RemoteException>(what) { RemoteProject.handshake(toPhone.client, TOKEN, RemoteProtocol.SERVER, "Upper", ::counting, client = "this phone") }
            assertEquals("Wrong token", failed.message, what)
            assertEquals(listOf("Refused a client with a wrong token"), said, what)
        }
    }

    @Test
    fun aHostEndsAConnectionWhoseMessagesWereChanged() = runTest {
        val said = ArrayList<String>()
        val files = Files(mapOf("/work/app/a.txt" to "a"))
        val host = RemoteHost("/work/app", files, TOKEN, emptyList(), ::counting) { said += it }
        val wire = Wire()
        backgroundScope.launch { host.serve(wire.host) }
        val (phone, welcome) = RemoteProject.handshake(wire.client, TOKEN, RemoteProtocol.FILES, null, ::counting)
        assertEquals("/work/app", welcome["root"])
        assertNull(welcome["proof"], "that the answer opens is the proof")
        // Written past the sealing, as someone on the way would.
        val write = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"write\",\"params\":{\"path\":\"/work/app/a.txt\",\"text\":\"changed\"}}"
        wire.client.send(write)
        assertNull(phone.receive())
        assertEquals("a", files.texts["/work/app/a.txt"])
        assertEquals(listOf("A client opened the files", "Ended a connection: a message did not come as the client sealed it"), said)
    }

    /** Two ends of a connection in memory, and all that went over it, in either direction. */
    private class Wire {
        val seen = ArrayList<String>()
        private val up = Channel<String>(Channel.UNLIMITED)
        private val down = Channel<String>(Channel.UNLIMITED)

        val client: LspTransport = End(up, down)
        val host: LspTransport = End(down, up)

        private inner class End(private val out: Channel<String>, private val into: Channel<String>) : LspTransport {
            override suspend fun send(message: String) {
                seen += message
                out.send(message)
            }

            override suspend fun receive(): String? = into.receiveCatching().getOrNull()

            override fun close() {
                up.close()
                down.close()
            }
        }
    }

    private fun CoroutineScope.wireTo(host: RemoteHost, opened: MutableList<Wire>): () -> LspTransport = {
        val wire = Wire()
        opened += wire
        launch { host.serve(wire.host) }
        wire.client
    }

    private class Files(initial: Map<String, String>) : ProjectFs {
        val texts = HashMap(initial)

        override suspend fun list(path: String): List<FsEntry> = emptyList()

        override suspend fun read(path: String): String = texts[path] ?: error("No file $path")

        override suspend fun write(path: String, text: String) {
            texts[path] = text
        }
    }

    // A language server that answers each message in capitals.
    private class Echo : LspTransport {
        private val queue = Channel<String>(Channel.UNLIMITED)

        override suspend fun send(message: String) {
            queue.send(message.uppercase())
        }

        override suspend fun receive(): String? = queue.receiveCatching().getOrNull()

        override fun close() {
            queue.close()
        }
    }

    private companion object {
        const val TOKEN = "k7m3pq9xw2abcdefghjk"
        var next = 0

        fun counting(size: Int): ByteArray = ByteArray(size) { (next++).toByte() }

        fun bytes(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    }
}
