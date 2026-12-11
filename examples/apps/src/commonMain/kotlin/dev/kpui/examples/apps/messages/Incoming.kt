package dev.kpui.examples.apps.messages

/**
 * One part of an SMS as the radio hands it over: a long message comes as several parts of the
 * same sender, in order, which [joinParts] puts together.
 *
 * @property sentAt when the sender's service centre took it, in milliseconds since 1970.
 * @property subscription the SIM it came in on, `-1` when the platform does not say.
 */
class SmsPart(val from: String, val body: String, val sentAt: Long, val subscription: Int = -1)

/** A text message that arrived, its parts joined. */
data class IncomingSms(val from: String, val body: String, val sentAt: Long, val subscription: Int = -1)

/**
 * The messages that [parts] make up. Android delivers the parts of one long message together,
 * in order; consecutive parts of the same sender are one message.
 */
fun joinParts(parts: List<SmsPart>): List<IncomingSms> {
    val out = ArrayList<IncomingSms>()
    var current: IncomingSms? = null
    val body = StringBuilder()
    for (part in parts) {
        val open = current
        if (open != null && open.from == part.from) {
            body.append(part.body)
            continue
        }
        if (open != null) out += open.copy(body = body.toString())
        current = IncomingSms(part.from, "", part.sentAt, part.subscription)
        body.setLength(0)
        body.append(part.body)
    }
    current?.let { out += it.copy(body = body.toString()) }
    return out
}

/**
 * What arrives first of an MMS: the network's notice (`M-Notification.ind`) that a message waits
 * for this phone at [contentLocation]. Fetching it (S4) needs that address and, to acknowledge
 * it, the [transactionId].
 *
 * @property size the message's size in bytes, `0` when not given.
 * @property expiry until when the network keeps it: an absolute time in seconds since 1970 when
 *   [expiryIsAbsolute], otherwise seconds from its arrival; `0` when not given.
 */
data class MmsNotice(
    val from: String,
    val contentLocation: String,
    val transactionId: String,
    val subject: String? = null,
    val size: Long = 0,
    val expiry: Long = 0,
    val expiryIsAbsolute: Boolean = false,
    val messageClass: String = "personal",
    val version: Int = 0,
) {
    /** Until when the network keeps it, in milliseconds since 1970, for one that arrived at [receivedAt]; `0` when not given. */
    fun expiresAt(receivedAt: Long): Long = when {
        expiry <= 0 -> 0
        expiryIsAbsolute -> expiry * 1000
        else -> receivedAt + expiry * 1000
    }

    companion object {
        private const val MESSAGE_TYPE = 0x0C
        private const val NOTIFICATION_IND = 0x82
        private const val TRANSACTION_ID = 0x18
        private const val VERSION = 0x0D
        private const val FROM = 0x09
        private const val SUBJECT = 0x16
        private const val MESSAGE_CLASS = 0x0A
        private const val MESSAGE_SIZE = 0x0E
        private const val EXPIRY = 0x08
        private const val CONTENT_LOCATION = 0x03

        /**
         * Reads a notice from its PDU, as `WAP_PUSH_DELIVER` hands it over, or returns `null`
         * when [pdu] is not an `M-Notification.ind` or lacks what fetching needs. Written from
         * OMA-TS-MMS_ENC (headers as WSP encodes them); headers it does not know are skipped.
         * A PDU that ends early or breaks the encoding is not a notice.
         */
        fun parse(pdu: ByteArray): MmsNotice? = try {
            read(pdu)
        } catch (e: IndexOutOfBoundsException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }

        private fun read(pdu: ByteArray): MmsNotice? {
            val r = WspReader(pdu)
            var type = -1
            var from: String? = null
            var location: String? = null
            var transaction: String? = null
            var subject: String? = null
            var size = 0L
            var expiry = 0L
            var absolute = false
            var messageClass = "personal"
            var version = 0
            while (r.more()) {
                val header = r.byte()
                // A header whose name is text, not a known number: skip its name and value.
                if (header and 0x80 == 0) {
                    r.skipText(first = header)
                    r.skipValue()
                    continue
                }
                when (header and 0x7F) {
                    MESSAGE_TYPE -> type = r.byte()
                    TRANSACTION_ID -> transaction = r.text()
                    VERSION -> version = r.shortInteger() ?: 0
                    FROM -> from = r.from()
                    SUBJECT -> subject = r.encodedString()
                    MESSAGE_CLASS -> messageClass = r.messageClass()
                    MESSAGE_SIZE -> size = r.longInteger()
                    EXPIRY -> {
                        val end = r.valueLength() + r.at
                        absolute = r.byte() == 0x80
                        expiry = r.longInteger()
                        r.at = end
                    }
                    CONTENT_LOCATION -> location = r.text()
                    else -> r.skipValue()
                }
                if (type != -1 && type != NOTIFICATION_IND) return null
            }
            if (type != NOTIFICATION_IND || location.isNullOrEmpty()) return null
            return MmsNotice(
                from = from.orEmpty(), contentLocation = location, transactionId = transaction.orEmpty(),
                subject = subject?.takeIf { it.isNotBlank() }, size = size, expiry = expiry, expiryIsAbsolute = absolute,
                messageClass = messageClass, version = version,
            )
        }
    }
}

/** Reads the WSP encodings that MMS headers use (WAP-230-WSP, section 8.4.2). */
private class WspReader(private val bytes: ByteArray) {
    var at = 0

    fun more(): Boolean = at < bytes.size

    fun byte(): Int {
        if (at >= bytes.size) throw IndexOutOfBoundsException("The PDU ends early")
        return bytes[at++].toInt() and 0xFF
    }

    private fun peek(): Int = if (at < bytes.size) bytes[at].toInt() and 0xFF else 0

    /** A Text-string: an optional quote, then characters up to a zero. */
    fun text(): String {
        if (peek() == 0x7F) at++
        val start = at
        while (at < bytes.size && bytes[at].toInt() != 0) at++
        val s = bytes.decodeToString(start, at)
        if (at < bytes.size) at++
        return s
    }

    /** Skips a Text-string whose first byte [first] is read already. */
    fun skipText(first: Int) {
        if (first == 0) return
        while (at < bytes.size && bytes[at++].toInt() != 0) Unit
    }

    /** A Value-length: a Short-length (0 to 30), or 31 and a Uintvar. */
    fun valueLength(): Int {
        val b = byte()
        return when {
            b <= 30 -> b
            b == 31 -> uintvar()
            else -> throw IllegalArgumentException("Not a value length: $b")
        }
    }

    private fun uintvar(): Int {
        var value = 0
        while (true) {
            val b = byte()
            value = (value shl 7) or (b and 0x7F)
            if (b and 0x80 == 0) return value
        }
    }

    fun shortInteger(): Int? {
        val b = byte()
        return if (b and 0x80 != 0) b and 0x7F else null
    }

    /** A Long-integer: a Short-length, then that many bytes, the highest first. */
    fun longInteger(): Long {
        val b = peek()
        // Some networks send a Short-integer where a Long-integer belongs.
        if (b and 0x80 != 0) return (byte() and 0x7F).toLong()
        val length = byte()
        var value = 0L
        repeat(length) { value = (value shl 8) or byte().toLong() }
        return value
    }

    /**
     * An Encoded-string-value: a Text-string, or a Value-length, a charset and a Text-string.
     * Only UTF-8 and its subsets are told apart; other charsets are read as UTF-8 too.
     */
    fun encodedString(): String {
        val b = peek()
        if (b > 31) return text()
        val end = valueLength() + at
        // The charset: a Short-integer or a Long-integer.
        if (peek() and 0x80 != 0) byte() else longInteger()
        val s = text()
        at = end
        return s
    }

    /** The From header: a Value-length, then the address, or a token that the network fills in. */
    fun from(): String {
        val end = valueLength() + at
        val token = byte()
        val address = if (token == 0x80) encodedString() else ""
        at = end
        // "+436641234567/TYPE=PLMN": the number is before the type.
        return address.substringBefore("/TYPE=")
    }

    fun messageClass(): String = when (peek()) {
        0x80 -> "personal".also { at++ }
        0x81 -> "advertisement".also { at++ }
        0x82 -> "informational".also { at++ }
        0x83 -> "auto".also { at++ }
        else -> text()
    }

    /** Skips any value by its first byte, as WSP lets a reader skip a header it does not know. */
    fun skipValue() {
        val b = byte()
        when {
            b <= 30 -> at += b
            b == 31 -> at += uintvar()
            b < 128 -> skipText(first = b)
            // A Short-integer: one byte, read already.
        }
    }
}
