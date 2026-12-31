package dev.kpui

/**
 * A connection to a D-Bus, as bytes: a host's Unix socket, or a test's stand-in. [BusClient]
 * says over it what the protocol says.
 */
@InternalKpuiApi
interface BusSocket {
    /** Waits for bytes, puts them into [into] from its start and returns how many; 0 or less once the connection has ended. */
    fun read(into: ByteArray): Int

    /** Writes all of [bytes]; whether that worked. */
    fun write(bytes: ByteArray): Boolean

    /** Ends the connection from any thread: a [read] that waits returns. */
    fun end()

    /** Gives the connection back, once nobody reads or writes any more. */
    fun close()
}

/** A value with its type, D-Bus's `v`: [signature] is that of one complete type. */
@InternalKpuiApi
class BusVariant(val signature: String, val value: Any?) {
    override fun equals(other: Any?): Boolean = other is BusVariant && other.signature == signature && other.value == value
    override fun hashCode(): Int = signature.hashCode() * 31 + value.hashCode()
    override fun toString(): String = "$signature:$value"
}

/**
 * A message on a D-Bus. The values in [args] go by the types that [signature] names: `y` a [Byte],
 * `b` a [Boolean], `n`, `q` and `i` an [Int], `u`, `x` and `t` a [Long], `d` a [Double], `s`, `o` and
 * `g` a [String], `v` a [BusVariant], a structure and an array a [List], `ay` a [ByteArray] and an
 * array of dictionary entries a [Map].
 */
@InternalKpuiApi
class BusMessage(
    val type: Int,
    val path: String? = null,
    val face: String? = null,
    val member: String? = null,
    val error: String? = null,
    val replyTo: Long = 0L,
    val destination: String? = null,
    val sender: String? = null,
    val signature: String = "",
    val args: List<Any?> = emptyList(),
    val serial: Long = 0L,
    val wantsReply: Boolean = true,
) {
    /** The bytes of this message under the number [serial], in the order of the low byte first. */
    fun encode(serial: Long): ByteArray {
        val body = BusWriter()
        var at = 0
        for (arg in args) at = body.value(signature, at, arg)
        require(at == signature.length) { "\"$signature\" names more than ${args.size} values" }
        val fields = buildList {
            path?.let { add(listOf(1.toByte(), BusVariant("o", it))) }
            face?.let { add(listOf(2.toByte(), BusVariant("s", it))) }
            member?.let { add(listOf(3.toByte(), BusVariant("s", it))) }
            error?.let { add(listOf(4.toByte(), BusVariant("s", it))) }
            if (replyTo != 0L) add(listOf(5.toByte(), BusVariant("u", replyTo)))
            destination?.let { add(listOf(6.toByte(), BusVariant("s", it))) }
            if (signature.isNotEmpty()) add(listOf(8.toByte(), BusVariant("g", signature)))
        }
        val all = BusWriter()
        all.byte('l'.code)
        all.byte(type)
        all.byte(if (wantsReply) 0 else NO_REPLY)
        all.byte(1)
        all.number(body.size.toLong(), 4)
        all.number(serial, 4)
        all.value("a(yv)", 0, fields)
        all.align(8)
        all.bytes(body.taken())
        return all.taken()
    }

    override fun toString(): String = "BusMessage(${listOfNotNull(path, face, member, error).joinToString(" ")} $signature $args)"

    companion object {
        const val CALL: Int = 1
        const val RETURN: Int = 2
        const val ERROR: Int = 3
        const val SIGNAL: Int = 4
        private const val NO_REPLY = 1

        /** What a bus takes at most. */
        private const val MOST = 1L shl 27

        /** How long the message is that [bytes] begin with, -1 while that cannot be told yet. */
        internal fun lengthOf(bytes: ByteArray, from: Int, until: Int): Int {
            if (until - from < 16) return -1
            val reader = BusReader(bytes, from, until)
            reader.at = 4
            val body = reader.number(4)
            reader.at = 12
            val fields = reader.number(4)
            val whole = (16 + fields + 7) / 8 * 8 + body
            if (whole > MOST) throw BusFormatException("A message of $whole bytes")
            return whole.toInt()
        }

        /** The message in [bytes] from [from], all of it, until [until]. */
        internal fun decode(bytes: ByteArray, from: Int, until: Int): BusMessage {
            val reader = BusReader(bytes, from, until)
            reader.at = 1
            val type = reader.byte().toInt()
            val flags = reader.byte().toInt()
            reader.at = 8
            val serial = reader.number(4)
            val fields = HashMap<Int, Any?>()
            for (field in reader.value("a(yv)", BusReader.Place()) as List<*>) {
                val (code, value) = field as List<*>
                fields[(code as Byte).toInt()] = (value as BusVariant).value
            }
            reader.align(8)
            val signature = fields[8] as? String ?: ""
            val args = ArrayList<Any?>()
            val place = BusReader.Place()
            while (place.at < signature.length) args.add(reader.value(signature, place))
            return BusMessage(
                type, fields[1] as? String, fields[2] as? String, fields[3] as? String, fields[4] as? String, fields[5] as? Long ?: 0L,
                fields[6] as? String, fields[7] as? String, signature, args, serial, wantsReply = flags and NO_REPLY == 0,
            )
        }
    }
}

/** Bytes that are no message. */
internal class BusFormatException(message: String) : Exception(message)

/** How far the values of the type [type] stand from the next even address: 1, 2, 4 or 8 bytes. */
private fun alignmentOf(type: Char): Int = when (type) {
    'y', 'g', 'v' -> 1
    'n', 'q' -> 2
    'b', 'i', 'u', 's', 'o', 'a', 'h' -> 4
    'x', 't', 'd', '(', '{' -> 8
    else -> throw BusFormatException("No type '$type'")
}

/** Where the complete type that begins at [at] ends in [signature]. */
private fun endOfType(signature: String, at: Int): Int {
    var i = at
    while (i < signature.length && signature[i] == 'a') i++
    if (i >= signature.length) throw BusFormatException("\"$signature\" ends in the middle")
    if (signature[i] != '(' && signature[i] != '{') return i + 1
    var open = 0
    while (i < signature.length) {
        when (signature[i++]) {
            '(', '{' -> open++
            ')', '}' -> if (--open == 0) return i
        }
    }
    throw BusFormatException("\"$signature\" ends in the middle")
}

private class BusWriter {
    private var kept = ByteArray(256)
    var size = 0
        private set

    fun taken(): ByteArray = kept.copyOf(size)

    fun byte(value: Int) {
        room(1)
        kept[size++] = value.toByte()
    }

    fun bytes(values: ByteArray) {
        room(values.size)
        values.copyInto(kept, size)
        size += values.size
    }

    private fun room(more: Int) {
        if (size + more > kept.size) kept = kept.copyOf(maxOf(kept.size * 2, size + more))
    }

    fun align(to: Int) { while (size % to != 0) byte(0) }

    fun number(value: Long, width: Int) {
        align(width)
        for (i in 0 until width) byte((value shr (8 * i)).toInt())
    }

    /** Writes [value] as the type that begins at [at] in [signature], and answers where the next one begins. */
    fun value(signature: String, at: Int, value: Any?): Int {
        val end = endOfType(signature, at)
        when (val type = signature[at]) {
            'y' -> byte((value as Byte).toInt())
            'b' -> number(if (value as Boolean) 1L else 0L, 4)
            'n', 'q' -> number((value as Number).toLong(), 2)
            'i', 'u' -> number((value as Number).toLong(), 4)
            'x', 't' -> number((value as Number).toLong(), 8)
            'd' -> number((value as Double).toRawBits(), 8)
            's', 'o' -> {
                // A zero byte ends a text there, so none may be in it.
                val text = (value as String).replace("\u0000", "").encodeToByteArray()
                number(text.size.toLong(), 4)
                bytes(text)
                byte(0)
            }
            'g' -> signature(value as String)
            'v' -> {
                val variant = value as BusVariant
                signature(variant.signature)
                value(variant.signature, 0, variant.value)
            }
            'a' -> array(signature, at + 1, value)
            '(', '{' -> {
                align(8)
                var inner = at + 1
                for (part in value as List<*>) inner = value(signature, inner, part)
                require(inner == end - 1) { "${value.size} values for \"${signature.substring(at, end)}\"" }
            }
            else -> throw BusFormatException("No type '$type'")
        }
        return end
    }

    private fun signature(text: String) {
        byte(text.length)
        bytes(text.encodeToByteArray())
        byte(0)
    }

    private fun array(signature: String, element: Int, value: Any?) {
        number(0L, 4)
        val length = size - 4
        // The gap before the first element is there without one too, and does not count.
        align(alignmentOf(signature[element]))
        val start = size
        when (value) {
            is ByteArray -> bytes(value)
            is Map<*, *> -> for ((key, one) in value) value(signature, element, listOf(key, one))
            else -> for (one in value as List<*>) value(signature, element, one)
        }
        val count = size - start
        for (i in 0 until 4) kept[length + i] = (count shr (8 * i)).toByte()
    }
}

/** Reads what stands in [bytes] between [from] and [until], in the order of bytes that the first one names. */
private class BusReader(private val bytes: ByteArray, private val from: Int, until: Int) {
    /** Where the next type begins in a signature. */
    class Place(var at: Int = 0)

    private val size = until - from
    private val lowFirst = when (bytes[from].toInt().toChar()) {
        'l' -> true
        'B' -> false
        else -> throw BusFormatException("No message begins with ${bytes[from]}")
    }
    private var depth = 0
    var at = 0

    private fun need(count: Int) {
        if (count < 0 || count > size - at) throw BusFormatException("A value ends after the message")
    }

    fun align(to: Int) { at = (at + to - 1) / to * to }

    fun byte(): Byte {
        need(1)
        return bytes[from + at++]
    }

    /** The number of [width] bytes, without a sign unless it takes eight. */
    fun number(width: Int): Long {
        align(width)
        need(width)
        var value = 0L
        for (i in 0 until width) {
            val one = bytes[from + at + if (lowFirst) width - 1 - i else i].toLong() and 0xff
            value = value shl 8 or one
        }
        at += width
        return value
    }

    private fun text(length: Int): String {
        need(length)
        val text = bytes.decodeToString(from + at, from + at + length)
        at += length
        byte()
        return text
    }

    fun value(signature: String, place: Place): Any? {
        val start = place.at
        val end = endOfType(signature, start)
        place.at = end
        // Variants may hold variants; what is meant to be read does so a few times at most.
        if (++depth > MOST_DEPTH) throw BusFormatException("Values in values without an end")
        try {
            return when (signature[start]) {
                'y' -> byte()
                'b' -> number(4) != 0L
                'n' -> number(2).toShort().toInt()
                'q' -> number(2).toInt()
                'i', 'h' -> number(4).toInt()
                'u' -> number(4)
                'x', 't' -> number(8)
                'd' -> Double.fromBits(number(8))
                's', 'o' -> text(number(4).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                'g' -> text(byte().toInt() and 0xff)
                'v' -> {
                    val inner = text(byte().toInt() and 0xff)
                    val inside = Place()
                    val value = value(inner, inside)
                    if (inside.at != inner.length) throw BusFormatException("A variant of \"$inner\"")
                    BusVariant(inner, value)
                }
                'a' -> array(signature, start + 1)
                '(', '{' -> {
                    align(8)
                    val parts = ArrayList<Any?>()
                    val inside = Place(start + 1)
                    while (inside.at < end - 1) parts.add(value(signature, inside))
                    parts
                }
                else -> throw BusFormatException("No type '${signature[start]}'")
            }
        } finally {
            depth--
        }
    }

    private fun array(signature: String, element: Int): Any {
        val length = number(4).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        align(alignmentOf(signature[element]))
        need(length)
        val end = at + length
        if (signature[element] == 'y') {
            at = end
            return bytes.copyOfRange(from + end - length, from + end)
        }
        val list = ArrayList<Any?>()
        while (at < end) list.add(value(signature, Place(element)))
        if (at != end) throw BusFormatException("An array ends in the middle of a value")
        if (signature[element] != '{') return list
        val map = LinkedHashMap<Any?, Any?>()
        for (entry in list) (entry as List<*>).let { map[it.getOrNull(0)] = it.getOrNull(1) }
        return map
    }

    private companion object {
        const val MOST_DEPTH = 64
    }
}

/**
 * This program on a D-Bus, over a connection that [write] writes to: it says who it is, makes
 * calls and hears signals. What arrives is handed to [receive] by whoever reads the connection;
 * [onSignal], [onCall] and the answers of [call] run there, never two at a time. Calls may come from any
 * thread and never wait.
 */
@InternalKpuiApi
class BusClient(
    private val write: (ByteArray) -> Boolean,
    private val onSignal: (BusMessage) -> Unit = {},
    /** Answers a call to this program with a [BusMessage.RETURN]'s signature and values; `null` for one it does not know. */
    private val onCall: (BusMessage) -> Pair<String, List<Any?>>? = { null },
) {
    private val lock = ThreadLock()
    private val waiting = HashMap<Long, (BusMessage?) -> Unit>()
    private var serial = 0L
    private var ended = false

    // Only [receive] touches these.
    private var buffer = ByteArray(4096)
    private var filled = 0
    private var signedIn = false

    /**
     * Signs in and takes a name on the bus. Everything is sent at once, before the bus has said
     * anything, as systemd's client does; the bus knows the user from the socket.
     */
    fun start() {
        write("\u0000AUTH EXTERNAL\r\nDATA\r\nBEGIN\r\n".encodeToByteArray())
        call(BUS, "/org/freedesktop/DBus", BUS, "Hello")
    }

    /** Hears of the signals that [rule] describes, in the bus's words. */
    fun match(rule: String) = call(BUS, "/org/freedesktop/DBus", BUS, "AddMatch", "s", listOf(rule))

    /** Calls [member] of [face]; [onReply] gets the answer, a [BusMessage.ERROR] among them, or `null` when the connection ends before. */
    fun call(
        destination: String, path: String, face: String, member: String, signature: String = "", args: List<Any?> = emptyList(),
        onReply: ((BusMessage?) -> Unit)? = null,
    ) {
        val message = BusMessage(
            BusMessage.CALL, path, face, member, destination = destination, signature = signature, args = args,
            // The bus wants to be asked for a name with an answer.
            wantsReply = onReply != null || member == "Hello",
        )
        val sent = lock.locked {
            if (ended) return@locked false
            val number = next()
            if (onReply != null) waiting[number] = onReply
            write(message.encode(number))
            true
        }
        if (!sent) onReply?.invoke(null)
    }

    /** Sends a signal of the object [path]. */
    fun emit(path: String, face: String, member: String, signature: String, args: List<Any?>) =
        send(BusMessage(BusMessage.SIGNAL, path, face, member, signature = signature, args = args, wantsReply = false))

    private fun send(message: BusMessage) = lock.locked {
        if (!ended) write(message.encode(next()))
        Unit
    }

    private fun next(): Long {
        serial = if (serial >= 0xffffffffL) 1L else serial + 1L
        return serial
    }

    /** Takes the first [count] of [bytes], which came next; whether the connection is still good. */
    fun receive(bytes: ByteArray, count: Int): Boolean {
        if (filled + count > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, filled + count))
        bytes.copyInto(buffer, filled, 0, count)
        filled += count
        var at = 0
        try {
            while (!signedIn) {
                val end = (at until filled - 1).firstOrNull { buffer[it] == '\r'.code.toByte() && buffer[it + 1] == '\n'.code.toByte() } ?: break
                val line = buffer.decodeToString(at, end)
                at = end + 2
                if (line.startsWith("OK")) signedIn = true
                else if (!line.startsWith("DATA")) return false
            }
            while (signedIn) {
                val length = BusMessage.lengthOf(buffer, at, filled)
                if (length < 0 || filled - at < length) break
                val message = BusMessage.decode(buffer, at, at + length)
                at += length
                take(message)
            }
        } catch (_: BusFormatException) {
            return false
        }
        buffer.copyInto(buffer, 0, at, filled)
        filled -= at
        return true
    }

    private fun take(message: BusMessage) {
        when (message.type) {
            BusMessage.RETURN, BusMessage.ERROR -> lock.locked { waiting.remove(message.replyTo) }?.invoke(message)
            BusMessage.SIGNAL -> onSignal(message)
            BusMessage.CALL -> {
                val answer = onCall(message)
                if (message.wantsReply) send(
                    if (answer != null) BusMessage(BusMessage.RETURN, replyTo = message.serial, destination = message.sender, signature = answer.first, args = answer.second)
                    else BusMessage(BusMessage.ERROR, error = "org.freedesktop.DBus.Error.UnknownMethod", replyTo = message.serial, destination = message.sender),
                )
            }
        }
    }

    /** The connection has ended: whoever waits for an answer hears that none will come. */
    fun end() {
        val left = lock.locked {
            ended = true
            waiting.values.toList().also { waiting.clear() }
        }
        for (one in left) one(null)
    }

    companion object {
        const val BUS: String = "org.freedesktop.DBus"

        /**
         * The Unix sockets an address of a bus names, in their order: paths, or names behind a zero
         * character for sockets without a file. [address] is `DBUS_SESSION_BUS_ADDRESS`, and without it
         * the bus is where systemd puts it, in the folder [runtime] (`XDG_RUNTIME_DIR`).
         */
        fun socketsOf(address: String?, runtime: String?): List<String> {
            if (address.isNullOrEmpty()) return listOfNotNull(runtime?.takeIf { it.isNotEmpty() }?.let { "$it/bus" })
            return address.split(';').filter { it.startsWith("unix:") }.mapNotNull { one ->
                val given = one.removePrefix("unix:").split(',').associate { it.substringBefore('=') to unescaped(it.substringAfter('=', "")) }
                given["path"] ?: given["abstract"]?.let { "\u0000$it" }
            }
        }

        private fun unescaped(text: String): String {
            if ('%' !in text) return text
            val bytes = ArrayList<Byte>()
            var i = 0
            while (i < text.length) {
                val code = if (text[i] == '%' && i + 2 < text.length) text.substring(i + 1, i + 3).toIntOrNull(16) else null
                if (code != null) bytes.add(code.toByte()) else text[i].toString().encodeToByteArray().forEach(bytes::add)
                i += if (code != null) 3 else 1
            }
            return bytes.toByteArray().decodeToString()
        }
    }
}
