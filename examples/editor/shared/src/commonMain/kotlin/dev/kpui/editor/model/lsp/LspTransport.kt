package dev.kpui.editor.model.lsp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile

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

    /**
     * What the server wrote for people before the connection ended (a process's last lines of
     * error output), or why it could not be reached; `null` when it said nothing. For after the end.
     */
    suspend fun lastWords(): String? = null

    /**
     * How many bytes went over it so far, either way, where it counts them: so that a large
     * message on a slow network is not taken for silence.
     */
    val moved: Long get() = 0

    /**
     * Whether it ended because the way to the server broke, not because the server stopped: a
     * new transport may well reach one. Never so for a process on this machine.
     */
    val isLost: Boolean get() = false

    /** Ends the connection (for a process: stops it); [receive] gives `null` from then on. */
    override fun close()
}

/** Keeps the last lines a server's process writes to its error output, for [LspTransport.lastWords]. */
internal class LastWords {
    // Only the thread that reads the error output writes it.
    @Volatile private var lines: List<String> = emptyList()
    private val ended = CompletableDeferred<Unit>()
    private val outputEnded = CompletableDeferred<Unit>()

    /**
     * What came where messages belong but is none: some programs write there why they stop. All
     * of it is there after [endOutput].
     */
    @Volatile var stray: String = ""

    fun add(line: String) {
        if (line.isNotBlank()) lines = (lines + shown(line)).takeLast(MOST)
    }

    /** No line comes after this. */
    fun end() {
        ended.complete(Unit)
    }

    /** Nothing [stray] comes after this. */
    fun endOutput() {
        outputEnded.complete(Unit)
    }

    /**
     * The lines, once all of them are there, or what is [stray] where there are none: the end of
     * the messages can be seen before the last of either. Waits a moment only, as a program of the
     * server's can keep the output open.
     */
    suspend fun text(): String? {
        // On the wall clock, whatever the caller's dispatcher runs on.
        withContext(Dispatchers.Default) {
            withTimeoutOrNull(WAIT_MILLIS) {
                ended.await()
                if (lines.isEmpty()) outputEnded.await()
            }
        }
        val said = lines.ifEmpty { stray.lines().filter { it.isNotBlank() }.map(::shown).takeLast(MOST) }
        return said.joinToString("\n").ifEmpty { null }
    }

    // A stack trace sets its lines in with tabs, which a text on the screen has no glyph for.
    private fun shown(line: String): String = line.trimEnd().replace("\t", "    ").take(LONGEST)

    private companion object {
        const val MOST = 12
        const val LONGEST = 400
        const val WAIT_MILLIS = 1000L
    }
}

/**
 * What a server's process writes to its standard output, as it comes: whole messages go to
 * [messages]. A program that writes something else there is no server, and nobody waits for a
 * message of it any longer; but it may only have begun to say why, so the rest is still read,
 * and goes to [words].
 */
internal class ServerOutput(private val messages: Channel<String>, private val words: LastWords) {
    private val decoder = ContentLengthFraming.Decoder()

    // The end of what is no message, once something was none.
    private var stray: ByteArray? = null

    /** Takes the first [count] of [bytes]. */
    fun feed(bytes: ByteArray, count: Int) {
        val before = stray
        if (before != null) return keep(before + bytes.copyOf(count))
        try {
            for (message in decoder.feed(bytes, 0, count)) messages.trySend(message)
        } catch (malformed: IllegalArgumentException) {
            keep(decoder.rest().encodeToByteArray())
            messages.close()
        }
    }

    /** Nothing comes after this. */
    fun end() {
        if (stray == null) words.stray = decoder.rest()
        words.endOutput()
        messages.close()
    }

    // Set each time and not only at the end, which a program that goes on running does not come to.
    private fun keep(all: ByteArray) {
        val kept = if (all.size <= MOST) all else all.copyOfRange(all.size - MOST, all.size)
        stray = kept
        words.stray = kept.decodeToString()
    }

    private companion object {
        /** More than the last words are, however much a program writes. */
        const val MOST = 16 * 1024
    }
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

        /** The bytes that have come and are no whole message, as text. */
        fun rest(): String = buffer.decodeToString(0, size)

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
