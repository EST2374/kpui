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
