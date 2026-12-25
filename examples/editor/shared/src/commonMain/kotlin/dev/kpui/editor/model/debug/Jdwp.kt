package dev.kpui.editor.model.debug

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What a JVM answered to a command it could not do: [code] is one of JDWP's error constants. */
class JdwpException(val code: Int) : Exception("The program refused a debugger's command (JDWP error $code)") {
    companion object {
        /** The object is gone, or the id was none. */
        const val INVALID_OBJECT = 20

        /** The thread runs, or has ended. */
        const val THREAD_NOT_SUSPENDED = 13

        /** The class was compiled without what was asked for: its lines or its variables. */
        const val ABSENT_INFORMATION = 101
    }
}

/** The connection to the program has ended. */
class JdwpClosed : Exception("The program has ended")

/** The bytes of a command, put together in the order JDWP wants; ids have the width that the JVM said. */
internal class JdwpWriter(private val sizes: IdSizes) {
    private var bytes = ByteArray(64)
    private var size = 0

    fun byte(value: Int): JdwpWriter {
        if (size == bytes.size) bytes = bytes.copyOf(size * 2)
        bytes[size++] = value.toByte()
        return this
    }

    fun boolean(value: Boolean) = byte(if (value) 1 else 0)
    fun int(value: Int) = number(value.toLong(), 4)
    fun long(value: Long) = number(value, 8)
    fun objectId(value: Long) = number(value, sizes.objects)
    fun typeId(value: Long) = number(value, sizes.types)
    fun methodId(value: Long) = number(value, sizes.methods)
    fun fieldId(value: Long) = number(value, sizes.fields)
    fun frameId(value: Long) = number(value, sizes.frames)

    fun string(value: String): JdwpWriter {
        val text = value.encodeToByteArray()
        int(text.size)
        for (each in text) byte(each.toInt())
        return this
    }

    /** A [value] whose tag the JVM knows from the field or the array it goes to. */
    fun untagged(value: JdwpValue): JdwpWriter = when (value.tag.toChar()) {
        'V' -> this
        'Z', 'B' -> number(value.bits, 1)
        'C', 'S' -> number(value.bits, 2)
        'I', 'F' -> number(value.bits, 4)
        'J', 'D' -> number(value.bits, 8)
        else -> objectId(value.bits)
    }

    /** A [value] with its tag in front. */
    fun value(value: JdwpValue): JdwpWriter = byte(value.tag).untagged(value)

    fun location(at: JdwpLocation) = byte(at.tag).typeId(at.type).methodId(at.method).long(at.index)

    private fun number(value: Long, width: Int): JdwpWriter {
        for (i in width - 1 downTo 0) byte((value ushr (8 * i)).toInt() and 0xFF)
        return this
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)
}

/** Reads an answer or an event from front to back. */
internal class JdwpReader(private val bytes: ByteArray, private val sizes: IdSizes, private var at: Int = 0) {
    fun byte(): Int = bytes[at++].toInt() and 0xFF
    fun boolean(): Boolean = byte() != 0
    fun int(): Int = number(4).toInt()
    fun long(): Long = number(8)
    fun objectId(): Long = number(sizes.objects)
    fun typeId(): Long = number(sizes.types)
    fun methodId(): Long = number(sizes.methods)
    fun fieldId(): Long = number(sizes.fields)
    fun frameId(): Long = number(sizes.frames)

    fun string(): String {
        val length = int()
        val text = bytes.decodeToString(at, at + length)
        at += length
        return text
    }

    fun location() = JdwpLocation(byte(), typeId(), methodId(), long())

    /** A value with its tag in front. */
    fun value(): JdwpValue = untagged(byte())

    /** A value whose [tag] is known from elsewhere: an array of numbers says it once. */
    fun untagged(tag: Int): JdwpValue = JdwpValue(
        tag,
        when (tag.toChar()) {
            'V' -> 0
            'Z' -> number(1)
            'B' -> number(1).toByte().toLong()
            'C' -> number(2)
            'S' -> number(2).toShort().toLong()
            'I' -> number(4).toInt().toLong()
            'F' -> number(4)
            'J', 'D' -> number(8)
            else -> objectId()
        },
    )

    private fun number(width: Int): Long {
        var out = 0L
        repeat(width) { out = (out shl 8) or byte().toLong() }
        return out
    }
}

/** How many bytes the JVM's ids have. */
internal class IdSizes(val fields: Int = 8, val methods: Int = 8, val objects: Int = 8, val types: Int = 8, val frames: Int = 8)

/** A place in a program: an [index] into the code of a [method] of a class, whose kind is [tag]. */
internal data class JdwpLocation(val tag: Int, val type: Long, val method: Long, val index: Long)

/** A value as it goes over the connection: a number's bits, or an object's id (0 for `null`). */
internal data class JdwpValue(val tag: Int, val bits: Long) {
    val isObject: Boolean get() = tag.toChar() !in "VZBCSIFJD"
}

/** Things that happened at once, and whom the JVM stopped for them: nobody (0), their thread (1) or all threads (2). */
internal class JdwpEvents(val policy: Int, val reader: JdwpReader)

/**
 * The connection to a JVM that waits for a debugger, over JDWP, the protocol that every JVM and
 * Android speak: commands go out with a number, the answers come back with it in any order, and
 * the events in between go to [events]. It has no thread or scope of its own: [run] reads until
 * the program ends, everything else is called beside it from the same thread.
 */
internal class JdwpConnection(private val link: ByteLink) {
    /** What happens in the program, in order; closed when the connection ends. */
    val events = Channel<JdwpEvents>(Channel.UNLIMITED)

    /** The widths of the ids in this program, once [run] has asked for them. */
    var sizes = IdSizes()
        private set

    private val waiting = HashMap<Int, CompletableDeferred<JdwpReader>>()
    private val sending = Mutex()
    private var lastId = 0
    private var isOpen = true
    private var isJvm = false

    // What came and is not a whole packet yet.
    private var pending = ByteArray(0)

    // Until the widths are known an event cannot be read.
    private var early: ArrayList<ByteArray>? = ArrayList()

    /** Says hello; false when who answers is no JVM that waits for a debugger. */
    suspend fun greet(): Boolean {
        link.send(HELLO)
        while (pending.size < HELLO.size) pending += link.receive() ?: return false
        if (!pending.copyOf(HELLO.size).contentEquals(HELLO)) return false
        pending = pending.copyOfRange(HELLO.size, pending.size)
        isJvm = true
        return true
    }

    /** Reads what the program says until it ends. */
    suspend fun run() {
        try {
            while (true) {
                var at = 0
                while (pending.size - at >= HEADER) {
                    val length = intAt(pending, at)
                    // Nothing a debugger asks for is that long; it is not JDWP any more.
                    if (length < HEADER || length > LONGEST) return
                    if (pending.size - at < length) break
                    take(pending.copyOfRange(at, at + length))
                    at += length
                }
                if (at > 0) pending = pending.copyOfRange(at, pending.size)
                // Large answers come in many parts: they are put together at once, not one after the other.
                val parts = arrayListOf(pending)
                var have = pending.size
                val need = if (have >= HEADER) intAt(pending, 0) else HEADER
                while (have < need) {
                    val more = link.receive() ?: return
                    parts += more
                    have += more.size
                }
                val all = ByteArray(have)
                var to = 0
                for (part in parts) {
                    part.copyInto(all, to)
                    to += part.size
                }
                pending = all
            }
        } finally {
            close()
        }
    }

    private fun take(packet: ByteArray) {
        val id = intAt(packet, 4)
        if (packet[8].toInt() and REPLY == 0) {
            // The only command a program sends is "this happened".
            if (packet[9].toInt() != EVENT_SET || packet[10].toInt() != COMPOSITE) return
            early?.add(packet) ?: happened(packet)
            return
        }
        val answer = waiting.remove(id) ?: return
        val error = ((packet[9].toInt() and 0xFF) shl 8) or (packet[10].toInt() and 0xFF)
        if (error != 0) answer.completeExceptionally(JdwpException(error)) else answer.complete(JdwpReader(packet, sizes, HEADER))
    }

    private fun happened(packet: ByteArray) {
        val reader = JdwpReader(packet, sizes, HEADER)
        events.trySend(JdwpEvents(reader.byte(), reader))
    }

    /** Asks how wide the ids are; before anything else. */
    suspend fun learnSizes() {
        val answer = command(1, 7)
        sizes = IdSizes(answer.int(), answer.int(), answer.int(), answer.int(), answer.int())
        val before = early.orEmpty()
        early = null
        for (packet in before) happened(packet)
    }

    /** Sends the command [number] of [set] with what [write] puts in, and waits for the answer. */
    suspend fun command(set: Int, number: Int, write: JdwpWriter.() -> Unit = {}): JdwpReader = start(set, number, write).await()

    /** As [command], but does not wait: a program that calls a method for the debugger takes its time. */
    suspend fun start(set: Int, number: Int, write: JdwpWriter.() -> Unit = {}): CompletableDeferred<JdwpReader> {
        if (!isOpen) throw JdwpClosed()
        val packet = packet(set, number, JdwpWriter(sizes).apply(write).toByteArray())
        val id = lastId
        val answer = CompletableDeferred<JdwpReader>()
        waiting[id] = answer
        try {
            sending.withLock { link.send(packet) }
        } catch (failure: Exception) {
            waiting.remove(id)
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            close()
            throw JdwpClosed()
        }
        return answer
    }

    private fun packet(set: Int, number: Int, data: ByteArray): ByteArray {
        val packet = ByteArray(HEADER + data.size)
        putInt(packet, 0, packet.size)
        putInt(packet, 4, ++lastId)
        packet[9] = set.toByte()
        packet[10] = number.toByte()
        data.copyInto(packet, HEADER)
        return packet
    }

    /**
     * Ends the connection, which lets the program go on by itself, also when it is held for
     * [stops] events. A JVM would do so for the end alone. Android has to be told: it leaves the
     * thread where it is, and as long as an event was not answered by going on it tells the next
     * debugger of none.
     */
    fun close(stops: Int = 0) {
        if (!isOpen) return
        isOpen = false
        val nothing = ByteArray(0)
        // No breakpoint any more, on for each stop, and goodbye.
        if (isJvm) link.close(packet(15, 3, nothing) + (0 until stops).map { packet(1, 9, nothing) }.fold(nothing) { all, each -> all + each } + packet(1, 6, nothing)) else link.close()
        for (answer in waiting.values) answer.completeExceptionally(JdwpClosed())
        waiting.clear()
        events.close()
    }

    private companion object {
        val HELLO = "JDWP-Handshake".encodeToByteArray()
        const val HEADER = 11
        const val REPLY = 0x80
        const val EVENT_SET = 64
        const val COMPOSITE = 100
        const val LONGEST = 256 * 1024 * 1024

        fun intAt(bytes: ByteArray, at: Int): Int =
            (bytes[at].toInt() and 0xFF shl 24) or (bytes[at + 1].toInt() and 0xFF shl 16) or (bytes[at + 2].toInt() and 0xFF shl 8) or (bytes[at + 3].toInt() and 0xFF)

        fun putInt(bytes: ByteArray, at: Int, value: Int) {
            for (i in 0 until 4) bytes[at + i] = (value ushr (24 - 8 * i)).toByte()
        }
    }
}
