package dev.kpui.editor.model.debug

import dev.kpui.editor.model.lsp.Json
import dev.kpui.editor.model.lsp.LspTransport
import dev.kpui.editor.model.lsp.asList
import dev.kpui.editor.model.lsp.asString
import dev.kpui.editor.model.lsp.get
import kotlin.io.encoding.Base64
import kotlin.random.Random

/**
 * Messages over a WebSocket on this machine, which is what Node.js lets a debugger in by: the
 * client's side of the protocol, for text, and no more of it than that needs.
 */
internal class WebSocketLink private constructor(private val link: ByteLink, private var rest: ByteArray) : LspTransport {
    override suspend fun send(message: String) = link.send(frame(TEXT, message.encodeToByteArray()))

    override suspend fun receive(): String? {
        var whole = ByteArray(0)
        while (true) {
            val head = take(2) ?: return null
            val isLast = head[0].toInt() and 0x80 != 0
            val kind = head[0].toInt() and 0x0F
            val short = head[1].toInt() and 0x7F
            val length = when (short) {
                126 -> number(take(2) ?: return null)
                127 -> number(take(8) ?: return null)
                else -> short.toLong()
            }
            // More than a debugger ever says at once: it would only fill the memory.
            if (length > LONGEST) return null
            val body = take(length.toInt()) ?: return null
            when (kind) {
                CLOSE -> return null
                PING -> link.send(frame(PONG, body))
                PONG -> {}
                else -> {
                    whole = if (whole.isEmpty()) body else whole + body
                    if (isLast) return whole.decodeToString()
                }
            }
        }
    }

    override fun close() = link.close(frame(CLOSE, ByteArray(0)))

    private suspend fun take(count: Int): ByteArray? {
        if (rest.size < count) {
            // A long message comes in many pieces: put together once.
            val pieces = arrayListOf(rest)
            var size = rest.size
            while (size < count) {
                val more = link.receive() ?: return null
                pieces += more
                size += more.size
            }
            val all = ByteArray(size)
            var at = 0
            for (piece in pieces) {
                piece.copyInto(all, at)
                at += piece.size
            }
            rest = all
        }
        val out = rest.copyOf(count)
        rest = rest.copyOfRange(count, rest.size)
        return out
    }

    private fun number(bytes: ByteArray): Long = bytes.fold(0L) { sum, byte -> (sum shl 8) or (byte.toLong() and 0xFF) }

    companion object {
        private const val TEXT = 1
        private const val CLOSE = 8
        private const val PING = 9
        private const val PONG = 10
        private const val LONGEST = 256L * 1024 * 1024

        /** Connects to the program that Node.js holds at [port]; `null` where there is none. */
        suspend fun toNode(links: ByteLinks, port: Int): WebSocketLink? {
            val address = "127.0.0.1:$port"
            val asking = links.connect(port) ?: return null
            val all = try {
                asking.send("GET /json/list HTTP/1.1\r\nHost: $address\r\nConnection: close\r\n\r\n".encodeToByteArray())
                val (head, body) = answer(asking) ?: return null
                // Node leaves the connection open, whatever was asked for: the end is where the head says.
                val length = head.lineSequence().firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }?.substringAfter(':')?.trim()?.toIntOrNull()
                var text = body
                while (length == null || text.size < length) text += asking.receive() ?: break
                Json.parse(text.decodeToString().let { it.substring(it.indexOf('[').coerceAtLeast(0), it.lastIndexOf(']') + 1) })
            } catch (other: IllegalArgumentException) {
                null
            } catch (other: IndexOutOfBoundsException) {
                null
            } finally {
                asking.close()
            }
            val path = all.asList()?.firstOrNull()["webSocketDebuggerUrl"].asString()?.substringAfter("://")?.substringAfter('/') ?: return null
            val link = links.connect(port) ?: return null
            val key = Base64.encode(Random.nextBytes(16))
            link.send("GET /$path HTTP/1.1\r\nHost: $address\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n".encodeToByteArray())
            val (head, rest) = answer(link) ?: return null
            if (" 101 " !in head.lineSequence().first()) {
                link.close()
                return null
            }
            return WebSocketLink(link, rest)
        }

        // The head of an HTTP answer, and what came behind it already.
        private suspend fun answer(link: ByteLink): Pair<String, ByteArray>? {
            var bytes = ByteArray(0)
            while (bytes.size < 64 * 1024) {
                bytes += link.receive() ?: return null
                for (i in 0..bytes.size - 4) {
                    if (bytes[i] == 13.toByte() && bytes[i + 1] == 10.toByte() && bytes[i + 2] == 13.toByte() && bytes[i + 3] == 10.toByte()) {
                        return bytes.decodeToString(0, i) to bytes.copyOfRange(i + 4, bytes.size)
                    }
                }
            }
            return null
        }

        /** [body] as a client sends it: whole, and masked, which the protocol asks of clients. */
        internal fun frame(kind: Int, body: ByteArray): ByteArray {
            val length = when {
                body.size < 126 -> 0
                body.size < 65536 -> 2
                else -> 8
            }
            val out = ByteArray(2 + length + 4 + body.size)
            out[0] = (0x80 or kind).toByte()
            out[1] = (0x80 or when (length) { 0 -> body.size; 2 -> 126; else -> 127 }).toByte()
            for (i in 0 until length) out[2 + i] = (body.size.toLong() shr (8 * (length - 1 - i))).toByte()
            val mask = Random.nextBytes(4)
            mask.copyInto(out, 2 + length)
            for (i in body.indices) out[6 + length + i] = (body[i].toInt() xor mask[i and 3].toInt()).toByte()
            return out
        }
    }
}
