package dev.kpui.editor.model.lsp

/**
 * How messages reach a language server and come back: whole JSON-RPC messages as text, in
 * both directions. On the desktop that is a process the host starts, speaking over its standard
 * input and output ([ContentLengthFraming] does the framing there); in EM4 it is a connection
 * to another machine. The client knows nothing more about where the server runs, so it works
 * the same over either.
 */
interface LspTransport : AutoCloseable {
    /**
     * The other side has shown who it is and may send as much as it likes. A transport that
     * anyone can reach takes only little before, and then ends the connection: one long message
     * could otherwise fill this machine's memory. One to a process trusts it from the start.
     */
    fun trust() {}

    /** Sends one message. */
    suspend fun send(message: String)

    /** Waits for the next message from the server; `null` once the connection has ended. */
    suspend fun receive(): String?

    /** Ends the connection (for a process: stops it); [receive] gives `null` from then on. */
    override fun close()
}

/**
 * The framing of the language server protocol over a byte stream: each message is
 * `Content-Length: n\r\n\r\n` followed by n bytes of UTF-8. [frame] makes those bytes; a
 * [Decoder] takes bytes as they arrive, in pieces of any size, and gives back whole messages.
 */
object ContentLengthFraming {
    /** The bytes that carry [message]. */
    fun frame(message: String): ByteArray {
        val body = message.encodeToByteArray()
        val header = "Content-Length: ${body.size}\r\n\r\n".encodeToByteArray()
        return header + body
    }

    /** Collects bytes until a message is complete. */
    class Decoder {
        private var buffer = ByteArray(8192)
        private var size = 0

        /** Takes [count] bytes of [bytes] from [offset] and returns the messages they complete, often none. */
        fun feed(bytes: ByteArray, offset: Int = 0, count: Int = bytes.size - offset): List<String> {
            if (size + count > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + count))
            bytes.copyInto(buffer, size, offset, offset + count)
            size += count
            var messages: ArrayList<String>? = null
            while (true) {
                val message = next() ?: break
                (messages ?: ArrayList<String>().also { messages = it }).add(message)
            }
            return messages ?: emptyList()
        }

        // Takes one message off the front of the buffer, if it is all there.
        private fun next(): String? {
            val headerEnd = indexOfBlankLine()
            if (headerEnd < 0) return null
            val header = buffer.decodeToString(0, headerEnd)
            var length = -1
            for (line in header.split("\r\n")) {
                val colon = line.indexOf(':')
                if (colon > 0 && line.substring(0, colon).trim().equals("Content-Length", ignoreCase = true)) {
                    length = line.substring(colon + 1).trim().toIntOrNull() ?: -1
                }
            }
            val bodyStart = headerEnd + 4
            require(length >= 0) { "A message without Content-Length: $header" }
            // Not `size < bodyStart + length`, which a length near the largest number turns around.
            if (size - bodyStart < length) return null
            val message = buffer.decodeToString(bodyStart, bodyStart + length)
            buffer.copyInto(buffer, 0, bodyStart + length, size)
            size -= bodyStart + length
            return message
        }

        private fun indexOfBlankLine(): Int {
            for (i in 0..size - 4) {
                if (buffer[i] == CR && buffer[i + 1] == LF && buffer[i + 2] == CR && buffer[i + 3] == LF) return i
            }
            return -1
        }

        private companion object {
            const val CR = '\r'.code.toByte()
            const val LF = '\n'.code.toByte()
        }
    }
}
