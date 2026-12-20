package dev.kpui.examples.apps.messages

import dev.kpui.examples.apps.contacts.PhoneNumbers

/*
 * MMS as the network sees it (APPS-ROADMAP.md, S4): the PDUs of OMA-TS-MMS_ENC, whose headers
 * and multipart bodies use the WSP encodings of WAP-230-WSP. Android sends and fetches the
 * bytes (`SmsManager.sendMultimediaMessage` and `downloadMultimediaMessage`) but has no public
 * API to build or read them, so this file does both, in common code where the tests reach it.
 */

/**
 * One part of an MMS: a text, a picture, the SMIL layout of the slides, or any other file.
 *
 * @property charset the IANA number of a text's character set (106 for UTF-8); `0` when the
 *   message does not say, which means US-ASCII and is read as UTF-8, its superset.
 * @property name what the message calls the part (its Content-Location, or the name of its
 *   content type), which the SMIL layout refers to.
 * @property contentId the part's Content-ID, without the angle brackets.
 */
class MmsPart(
    val contentType: String,
    val data: ByteArray,
    val name: String = "",
    val contentId: String = "",
    val charset: Int = 0,
) {
    /** The part as text, decoded by its [charset]. */
    val text: String get() = MmsCharsets.decode(data, 0, data.size, charset)

    /** Whether it is the SMIL layout, which says how the slides show but holds nothing to read. */
    val layout: Boolean get() = contentType.equals(SMIL, ignoreCase = true)

    override fun toString(): String = "MmsPart($contentType, ${data.size} bytes, name=$name)"

    companion object {
        /** The content type of the SMIL layout. */
        const val SMIL = "application/smil"

        /** A text part, in UTF-8. */
        fun text(text: String, name: String = "text_0.txt"): MmsPart =
            MmsPart("text/plain", text.encodeToByteArray(), name, name.substringBeforeLast('.'), MmsCharsets.UTF_8)
    }
}

/**
 * An MMS fetched from the network (`M-Retrieve.conf`).
 *
 * @property date when the sender's network took it, in seconds since 1970; `0` when not said.
 * @property retrieveStatus the network's answer to the fetch: `0x80` is ok, anything from
 *   `0xC0` an error ([retrieved] tells).
 */
class MmsMessage(
    val from: String,
    val to: List<String>,
    val cc: List<String>,
    val date: Long,
    val subject: String?,
    val messageId: String?,
    val transactionId: String?,
    val contentType: String,
    val parts: List<MmsPart>,
    val retrieveStatus: Int = MmsPdu.STATUS_OK,
    val messageClass: String = "personal",
    val version: Int = 0,
    /** Whether the sender asked for a delivery report, which arrives as an `M-Delivery.ind`. */
    val deliveryReport: Boolean = false,
) {
    /** Whether the network handed the message over: a fetch can come back with an error instead. */
    val retrieved: Boolean get() = retrieveStatus == MmsPdu.STATUS_OK

    /** The text of the message: its text parts, joined. */
    val text: String
        get() = parts.filter { it.contentType.startsWith("text/plain", ignoreCase = true) }.joinToString("\n") { it.text }
}

/**
 * The network's answer to a sent MMS (`M-Send.conf`): [status] `0x80` is ok ([ok]); from `0xC0`
 * the error is transient, from `0xE0` permanent. [messageId] names the message in the delivery
 * reports that come later.
 */
class MmsSendConfirmation(val status: Int, val messageId: String?, val text: String?, val transactionId: String?) {
    /** Whether the network took the message. */
    val ok: Boolean get() = status == MmsPdu.STATUS_OK
}

/**
 * The recipient's network's report on a sent MMS (`M-Delivery.ind`), which arrives as a WAP
 * push like an announcement does. [status] is `0x81` when the other phone has it ([retrieved]);
 * `0x80` expired, `0x82` rejected and `0x84` unrecognised mean it will not arrive, and `0x83`
 * deferred that the network still tries.
 */
class MmsDeliveryReport(val messageId: String, val status: Int, val date: Long = 0) {
    /** Whether the message reached the other phone. */
    val retrieved: Boolean get() = status == MmsPdu.RETRIEVED

    companion object {
        /** `X-Mms-Status` of `M-Delivery.ind`: the other phone has it. */
        const val RETRIEVED = 0x81

        /**
         * Reads a delivery report from its PDU, or returns `null` when [pdu] is not an
         * `M-Delivery.ind` or breaks the encoding, as [MmsNotice.parse] does.
         */
        fun parse(pdu: ByteArray): MmsDeliveryReport? = try {
            read(pdu)
        } catch (e: IndexOutOfBoundsException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }

        private fun read(pdu: ByteArray): MmsDeliveryReport? {
            val r = WspReader(pdu)
            var type = -1
            var id: String? = null
            var status = -1
            var date = 0L
            while (r.more()) {
                val header = r.byte()
                if (header and 0x80 == 0) {
                    r.skipText(first = header)
                    r.skipValue()
                    continue
                }
                when (header and 0x7F) {
                    MmsPdu.MESSAGE_TYPE -> type = r.byte()
                    MmsPdu.MESSAGE_ID -> id = r.text()
                    MmsPdu.DATE -> date = r.longInteger()
                    MmsPdu.STATUS -> status = r.byte()
                    else -> r.skipValue()
                }
                if (type != -1 && type != MmsPdu.DELIVERY_IND) return null
            }
            if (type != MmsPdu.DELIVERY_IND || id == null || status == -1) return null
            return MmsDeliveryReport(id, status, date)
        }
    }
}

/** Builds and reads the PDUs of MMS. */
object MmsPdu {
    /** `X-Mms-Response-Status` and `X-Mms-Retrieve-Status` of a request that went through. */
    const val STATUS_OK = 0x80

    /** `X-Mms-Status` of `M-NotifyResp.ind` and `M-Delivery.ind`: the message was fetched and reached the other phone. */
    const val RETRIEVED = 0x81

    /** `X-Mms-Status` of `M-NotifyResp.ind`: the phone will fetch it later. */
    const val DEFERRED = 0x83

    /** `X-Mms-Status` of `M-NotifyResp.ind`: the phone cannot read what it fetched. */
    const val UNRECOGNISED = 0x84

    // X-Mms-Message-Type values.
    internal const val SEND_REQ = 0x80
    internal const val SEND_CONF = 0x81
    internal const val NOTIFICATION_IND = 0x82
    internal const val NOTIFYRESP_IND = 0x83
    internal const val RETRIEVE_CONF = 0x84
    internal const val ACKNOWLEDGE_IND = 0x85
    internal const val DELIVERY_IND = 0x86

    // Header field numbers (OMA-TS-MMS_ENC, 7.4), without their high bit.
    internal const val BCC = 0x01
    internal const val CC = 0x02
    internal const val CONTENT_LOCATION = 0x03
    internal const val CONTENT_TYPE = 0x04
    internal const val DATE = 0x05
    internal const val DELIVERY_REPORT = 0x06
    internal const val EXPIRY = 0x08
    internal const val FROM = 0x09
    internal const val MESSAGE_CLASS = 0x0A
    internal const val MESSAGE_ID = 0x0B
    internal const val MESSAGE_TYPE = 0x0C
    internal const val VERSION = 0x0D
    internal const val MESSAGE_SIZE = 0x0E
    internal const val READ_REPORT = 0x10
    internal const val REPORT_ALLOWED = 0x11
    internal const val RESPONSE_STATUS = 0x12
    internal const val RESPONSE_TEXT = 0x13
    internal const val STATUS = 0x15
    internal const val SUBJECT = 0x16
    internal const val TO = 0x17
    internal const val TRANSACTION_ID = 0x18
    internal const val RETRIEVE_STATUS = 0x19
    internal const val RETRIEVE_TEXT = 0x1A

    // MMS 1.2, as the major version in bits 4 to 6 and the minor one below.
    private const val VERSION_1_2 = 0x12

    private const val YES = 0x80
    private const val NO = 0x81

    /**
     * An `M-Send.req` for [to] (numbers, or e-mail addresses) carrying [parts], which
     * [slides] makes from a text and pictures. With more than one recipient it is a group
     * message: everyone gets it with the others in To, and the answers go to all of them.
     *
     * [deliveryReport] asks the recipient's network to say when the phone has the message
     * (`M-Delivery.ind`), as an SMS's delivery report does. The network fills in the sender.
     * [transactionId] ties the network's `M-Send.conf` to it.
     */
    fun sendRequest(
        transactionId: String,
        to: List<String>,
        parts: List<MmsPart>,
        subject: String? = null,
        date: Long = 0,
        deliveryReport: Boolean = false,
    ): ByteArray {
        require(to.isNotEmpty()) { "An MMS needs a recipient" }
        val w = WspWriter()
        w.header(MESSAGE_TYPE).byte(SEND_REQ)
        w.header(TRANSACTION_ID).text(transactionId)
        w.header(VERSION).shortInteger(VERSION_1_2)
        if (date > 0) w.header(DATE).longInteger(date)
        // From: the insert-address token, for the network to fill in.
        w.header(FROM).valueLength(1).byte(0x81)
        for (address in to) w.header(TO).encodedString(addressOf(address))
        if (!subject.isNullOrBlank()) w.header(SUBJECT).encodedString(subject)
        w.header(MESSAGE_CLASS).byte(0x80)
        w.header(DELIVERY_REPORT).byte(if (deliveryReport) YES else NO)
        w.header(READ_REPORT).byte(NO)
        // The body is related parts with a SMIL layout first, as most phones send it; without
        // a layout it is mixed parts, which every phone shows one after the other.
        val smil = parts.firstOrNull { it.layout }
        w.header(CONTENT_TYPE)
        val type = WspWriter()
        if (smil != null) {
            type.shortInteger(WELL_KNOWN_TYPES.indexOf(RELATED))
            type.byte(0x89).text(MmsPart.SMIL)
            type.byte(0x8A).text("<${smil.contentId.ifEmpty { "smil" }}>")
        } else {
            type.shortInteger(WELL_KNOWN_TYPES.indexOf(MIXED))
        }
        w.valueLength(type.size).bytes(type.toByteArray())
        w.uintvar(parts.size)
        // The layout goes first: some phones take the first part for the start.
        for (part in parts.sortedBy { if (it.layout) 0 else 1 }) w.part(part)
        return w.toByteArray()
    }

    /**
     * The parts of an MMS that carries [text] and [media] (each with its content type and
     * name), with a SMIL layout that shows each picture and video on a slide of its own and the
     * text below the last one, as phones lay out what they send. Sounds and other files ride
     * along as parts of their own, which phones play in their player; a message of text and
     * sounds alone has no layout at all.
     */
    fun slides(text: String, media: List<MmsPart>): List<MmsPart> {
        val out = ArrayList<MmsPart>()
        val named = media.mapIndexed { i, p ->
            val kind = when {
                p.contentType.startsWith("video/", ignoreCase = true) -> "video"
                p.contentType.startsWith("audio/", ignoreCase = true) -> "audio"
                p.contentType.startsWith("image/", ignoreCase = true) -> "image"
                else -> "file"
            }
            val name = "$kind$i.${p.name.substringAfterLast('.', "").ifEmpty { extensionOf(p.contentType) }}"
            MmsPart(p.contentType, p.data, name, "$kind$i", p.charset)
        }
        val textPart = text.takeIf { it.isNotBlank() }?.let { MmsPart.text(it) }
        val visual = named.filter { it.contentType.startsWith("image/", true) || it.contentType.startsWith("video/", true) }
        if (visual.isNotEmpty() || textPart != null) {
            val smil = StringBuilder()
            smil.append("<smil><head><layout><root-layout/>")
            smil.append("""<region id="Image" fit="meet" top="0" left="0" height="80%" width="100%"/>""")
            smil.append("""<region id="Text" top="80%" left="0" height="20%" width="100%" fit="scroll"/>""")
            smil.append("</layout></head><body>")
            if (visual.isEmpty() && textPart != null) {
                smil.append("""<par dur="5000ms"><text src="${textPart.name}" region="Text"/></par>""")
            }
            for ((i, p) in visual.withIndex()) {
                val tag = if (p.contentType.startsWith("video/", ignoreCase = true)) "video" else "img"
                smil.append("""<par dur="5000ms"><$tag src="${p.name}" region="Image"/>""")
                if (i == visual.lastIndex && textPart != null) smil.append("""<text src="${textPart.name}" region="Text"/>""")
                smil.append("</par>")
            }
            smil.append("</body></smil>")
            out += MmsPart(MmsPart.SMIL, smil.toString().encodeToByteArray(), "smil.xml", "smil", MmsCharsets.UTF_8)
        }
        out += named
        if (textPart != null) out += textPart
        return out
    }

    /**
     * The `M-NotifyResp.ind` that tells the network what became of the message it announced
     * with [transactionId]: [RETRIEVED] once fetched, [DEFERRED] to fetch it later.
     */
    fun notifyResponse(transactionId: String, status: Int = RETRIEVED, reportAllowed: Boolean = false): ByteArray {
        val w = WspWriter()
        w.header(MESSAGE_TYPE).byte(NOTIFYRESP_IND)
        w.header(TRANSACTION_ID).text(transactionId)
        w.header(VERSION).shortInteger(VERSION_1_2)
        w.header(STATUS).byte(status)
        w.header(REPORT_ALLOWED).byte(if (reportAllowed) YES else NO)
        return w.toByteArray()
    }

    /** The `M-Acknowledge.ind` that confirms a message fetched later than its announcement. */
    fun acknowledge(transactionId: String, reportAllowed: Boolean = false): ByteArray {
        val w = WspWriter()
        w.header(MESSAGE_TYPE).byte(ACKNOWLEDGE_IND)
        w.header(TRANSACTION_ID).text(transactionId)
        w.header(VERSION).shortInteger(VERSION_1_2)
        w.header(REPORT_ALLOWED).byte(if (reportAllowed) YES else NO)
        return w.toByteArray()
    }

    /**
     * Reads a fetched message, or returns `null` when [pdu] is not an `M-Retrieve.conf` or breaks
     * the encoding. Headers it does not know are skipped; a body that ends early keeps the parts
     * that came whole.
     */
    fun parseRetrieved(pdu: ByteArray): MmsMessage? = guarded { readMessage(pdu, RETRIEVE_CONF) }

    /**
     * Reads an `M-Send.req`, as this phone sent it: what [sendRequest] wrote. The tests read
     * back what they built, and a message that failed is sent again from its stored PDU.
     */
    fun parseSendRequest(pdu: ByteArray): MmsMessage? = guarded { readMessage(pdu, SEND_REQ) }

    /** Reads the network's answer to a sent message, or returns `null` when [pdu] is not one. */
    fun parseSendConfirmation(pdu: ByteArray): MmsSendConfirmation? = guarded {
        val r = WspReader(pdu)
        var type = -1
        var status = -1
        var id: String? = null
        var text: String? = null
        var transaction: String? = null
        while (r.more()) {
            val header = r.byte()
            if (header and 0x80 == 0) {
                r.skipText(first = header)
                r.skipValue()
                continue
            }
            when (header and 0x7F) {
                MESSAGE_TYPE -> type = r.byte()
                TRANSACTION_ID -> transaction = r.text()
                RESPONSE_STATUS -> status = r.byte()
                RESPONSE_TEXT -> text = r.encodedString()
                MESSAGE_ID -> id = r.text()
                else -> r.skipValue()
            }
            if (type != -1 && type != SEND_CONF) return@guarded null
        }
        if (type != SEND_CONF || status == -1) null else MmsSendConfirmation(status, id, text, transaction)
    }

    /** The type of [pdu] (its first header), or `-1` when it does not start with one. */
    fun typeOf(pdu: ByteArray): Int =
        if (pdu.size >= 2 && (pdu[0].toInt() and 0xFF) == (0x80 or MESSAGE_TYPE)) pdu[1].toInt() and 0xFF else -1

    private inline fun <T> guarded(block: () -> T?): T? = try {
        block()
    } catch (e: IndexOutOfBoundsException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun readMessage(pdu: ByteArray, expected: Int): MmsMessage? {
        val r = WspReader(pdu)
        var type = -1
        var from = ""
        val to = ArrayList<String>()
        val cc = ArrayList<String>()
        var date = 0L
        var subject: String? = null
        var id: String? = null
        var transaction: String? = null
        var status = STATUS_OK
        var messageClass = "personal"
        var version = 0
        var report = false
        var contentType: WspContentType? = null
        while (r.more() && contentType == null) {
            val header = r.byte()
            if (header and 0x80 == 0) {
                r.skipText(first = header)
                r.skipValue()
                continue
            }
            when (header and 0x7F) {
                MESSAGE_TYPE -> type = r.byte()
                TRANSACTION_ID -> transaction = r.text()
                VERSION -> version = r.shortInteger() ?: 0
                MESSAGE_ID -> id = r.text()
                DATE -> date = r.longInteger()
                FROM -> from = r.from()
                TO -> to += addressFrom(r.encodedString())
                CC -> cc += addressFrom(r.encodedString())
                SUBJECT -> subject = r.encodedString()
                MESSAGE_CLASS -> messageClass = r.messageClass()
                RETRIEVE_STATUS -> status = r.byte()
                DELIVERY_REPORT -> report = r.byte() == YES
                // The last header: the body follows.
                CONTENT_TYPE -> contentType = r.contentType()
                else -> r.skipValue()
            }
            if (type != -1 && type != expected) return null
        }
        if (type != expected) return null
        val body = contentType ?: WspContentType("text/plain", emptyMap())
        val parts = if (body.type.startsWith("application/vnd.wap.multipart", ignoreCase = true)) {
            r.multipart()
        } else if (r.more()) {
            listOf(MmsPart(body.type, r.rest(), body.name, charset = body.charset))
        } else {
            emptyList()
        }
        return MmsMessage(
            from, to, cc, date, subject?.takeIf { it.isNotBlank() }, id, transaction, body.type, parts,
            status, messageClass, version, report,
        )
    }

    // A number goes to the network as "+436641234567/TYPE=PLMN", an e-mail address as it is.
    private fun addressOf(address: String): String =
        if ('@' in address) address.trim() else PhoneNumbers.digits(address) + "/TYPE=PLMN"

    internal fun addressFrom(encoded: String): String = encoded.substringBefore("/TYPE=")

    private fun extensionOf(type: String): String = when (type.lowercase()) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/heic", "image/heif" -> "heic"
        "video/mp4" -> "mp4"
        "video/3gpp" -> "3gp"
        "video/webm" -> "webm"
        "audio/mp4", "audio/mpeg4-generic" -> "m4a"
        "audio/aac" -> "aac"
        "audio/amr" -> "amr"
        "audio/ogg" -> "ogg"
        "audio/mpeg" -> "mp3"
        "audio/3gpp" -> "3gp"
        "application/pdf" -> "pdf"
        "text/x-vcard" -> "vcf"
        else -> "bin"
    }

    internal const val MIXED = "application/vnd.wap.multipart.mixed"
    internal const val RELATED = "application/vnd.wap.multipart.related"

    /**
     * The content types WSP numbers (WAP-230-WSP, table 40), by their number: a part's type is
     * sent as its number where it has one.
     */
    internal val WELL_KNOWN_TYPES = listOf(
        "*/*", "text/*", "text/html", "text/plain", "text/x-hdml", "text/x-ttml", "text/x-vCalendar",
        "text/x-vCard", "text/vnd.wap.wml", "text/vnd.wap.wmlscript", "text/vnd.wap.wta-event",
        "multipart/*", "multipart/mixed", "multipart/form-data", "multipart/byterantes",
        "multipart/alternative", "application/*", "application/java-vm",
        "application/x-www-form-urlencoded", "application/x-hdmlc", "application/vnd.wap.wmlc",
        "application/vnd.wap.wmlscriptc", "application/vnd.wap.wta-eventc",
        "application/vnd.wap.uaprof", "application/vnd.wap.wtls-ca-certificate",
        "application/vnd.wap.wtls-user-certificate", "application/x-x509-ca-cert",
        "application/x-x509-user-cert", "image/*", "image/gif", "image/jpeg", "image/tiff",
        "image/png", "image/vnd.wap.wbmp", "application/vnd.wap.multipart.*", MIXED,
        "application/vnd.wap.multipart.form-data", "application/vnd.wap.multipart.byteranges",
        "application/vnd.wap.multipart.alternative", "application/xml", "text/xml",
        "application/vnd.wap.wbxml", "application/x-x968-cross-cert", "application/x-x968-ca-cert",
        "application/x-x968-user-cert", "text/vnd.wap.si", "application/vnd.wap.sic",
        "text/vnd.wap.sl", "application/vnd.wap.slc", "text/vnd.wap.co", "application/vnd.wap.coc",
        RELATED, "application/vnd.wap.sia", "text/vnd.wap.connectivity-xml",
        "application/vnd.wap.connectivity-wbxml", "application/pkcs7-mime",
        "application/vnd.wap.hashed-certificate", "application/vnd.wap.signed-certificate",
        "application/vnd.wap.cert-response", "application/xhtml+xml", "application/wml+xml",
        "text/css", "application/vnd.wap.mms-message",
    )
}

/**
 * The people of the conversation an MMS belongs to: whoever sent it and everyone it went to,
 * without this phone's own numbers ([self]) and without one person twice.
 *
 * The phone does not always know its own number (many SIMs do not carry it). Then a message to
 * exactly one address went to this phone alone, and the conversation is with the sender; to
 * several, the one that is this phone cannot be told and everyone stays in.
 */
fun mmsConversation(from: String, to: List<String>, cc: List<String>, self: List<String>): List<String> {
    val recipients = (to + cc).filter { it.isNotBlank() }
    val others = when {
        self.isNotEmpty() -> recipients.filter { r -> self.none { PhoneNumbers.sameAnywhere(it, r) } }
        recipients.size == 1 -> emptyList()
        else -> recipients
    }
    val out = ArrayList<String>()
    for (address in listOf(from) + others) {
        if (address.isBlank() || out.any { same(it, address) }) continue
        if (self.any { PhoneNumbers.sameAnywhere(it, address) }) continue
        out += address
    }
    return out
}

private fun same(a: String, b: String): Boolean =
    if ('@' in a || '@' in b) a.equals(b, ignoreCase = true) else PhoneNumbers.sameAnywhere(a, b)

/**
 * What this phone has gathered about its own number from the MMS it received (S4), for the
 * many SIMs that carry none: a message that came for this phone alone names it in To, but one
 * it got as Bcc, or through a list or a forwarding, names someone else there. So a number is
 * only taken once [OWN_NUMBER_WITNESSES] different senders named it, and one that more senders
 * named later takes over (a new SIM, or a first guess that was wrong).
 *
 * [number] is the number taken, `null` while none is; [seen] holds each candidate with the
 * senders that named it.
 */
data class OwnNumber(val number: String? = null, val seen: Map<String, Set<String>> = emptyMap()) {
    /**
     * What a message from [from] to [to] and [cc] adds. Only a message to exactly one phone
     * number that is not its sender's counts: a group's To is everyone, any of whom could be
     * this phone; an e-mail address or a short code is never this phone's number.
     */
    fun learn(from: String, to: List<String>, cc: List<String>): OwnNumber {
        val one = (to + cc).map { it.substringBefore("/TYPE=").trim() }.filter { it.isNotBlank() }.distinct()
        if (one.size != 1) return this
        val address = one[0]
        if ('@' in address || '@' in from || PhoneNumbers.digits(address).trimStart('+').length < MIN_DIGITS) return this
        if (PhoneNumbers.sameAnywhere(address, from)) return this
        val key = seen.keys.firstOrNull { PhoneNumbers.sameAnywhere(it, address) } ?: address
        val sender = PhoneNumbers.digits(from)
        val witnesses = seen[key].orEmpty()
        if (sender in witnesses || witnesses.size >= MAX_WITNESSES) return this
        var next = seen + (key to (witnesses + sender))
        if (next.size > MAX_CANDIDATES) {
            // The candidate fewest senders named goes, never the one just named.
            val weakest = next.entries.filter { it.key != key }.minByOrNull { it.value.size }!!.key
            next = next - weakest
        }
        val count = next.getValue(key).size
        val current = number?.let { n -> next.entries.firstOrNull { PhoneNumbers.sameAnywhere(it.key, n) }?.value?.size } ?: 0
        val taken = if (count >= OWN_NUMBER_WITNESSES && count > current) key else number
        return OwnNumber(taken, next)
    }

    /** The lines [parse] reads back, for a settings store that keeps sets of text. */
    fun lines(): Set<String> = buildSet {
        number?.let { add("=$it") }
        for ((candidate, senders) in seen) for (sender in senders) add("$candidate\t$sender")
    }

    companion object {
        /** How many different senders must name a number before it is taken as this phone's. */
        const val OWN_NUMBER_WITNESSES = 2

        private const val MAX_WITNESSES = 4
        private const val MAX_CANDIDATES = 4

        // Fewer digits are a short code (a service), not a phone.
        private const val MIN_DIGITS = 7

        /** Reads what [lines] wrote. */
        fun parse(lines: Set<String>): OwnNumber {
            var number: String? = null
            val seen = LinkedHashMap<String, Set<String>>()
            for (line in lines) {
                if (line.startsWith("=")) {
                    number = line.substring(1).takeIf { it.isNotBlank() }
                    continue
                }
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val candidate = line.substring(0, tab)
                seen[candidate] = seen[candidate].orEmpty() + line.substring(tab + 1)
            }
            return OwnNumber(number, seen)
        }
    }
}

/** A content type with its parameters, as a WSP header or a multipart entry carries it. */
internal class WspContentType(val type: String, val parameters: Map<String, Any>) {
    val charset: Int get() = (parameters["charset"] as? Long)?.toInt() ?: 0
    val name: String get() = (parameters["name"] as? String) ?: (parameters["filename"] as? String).orEmpty()
}

/** The character sets of MMS texts, by their IANA numbers. */
internal object MmsCharsets {
    const val US_ASCII = 3
    const val LATIN_1 = 4
    const val UTF_8 = 106
    const val UCS_2 = 1000
    const val UTF_16BE = 1013
    const val UTF_16LE = 1014
    const val UTF_16 = 1015

    /** The bytes from [start] to [end] as text of [charset]; unknown ones are read as UTF-8. */
    fun decode(bytes: ByteArray, start: Int, end: Int, charset: Int): String = when (charset) {
        LATIN_1 -> buildString(end - start) { for (i in start until end) append((bytes[i].toInt() and 0xFF).toChar()) }
        UCS_2, UTF_16BE -> utf16(bytes, start, end, bigEndian = true)
        UTF_16LE -> utf16(bytes, start, end, bigEndian = false)
        UTF_16 -> when {
            end - start >= 2 && bytes[start] == 0xFF.toByte() && bytes[start + 1] == 0xFE.toByte() ->
                utf16(bytes, start + 2, end, bigEndian = false)
            end - start >= 2 && bytes[start] == 0xFE.toByte() && bytes[start + 1] == 0xFF.toByte() ->
                utf16(bytes, start + 2, end, bigEndian = true)
            else -> utf16(bytes, start, end, bigEndian = true)
        }
        else -> bytes.decodeToString(start, end)
    }

    private fun utf16(bytes: ByteArray, start: Int, end: Int, bigEndian: Boolean): String = buildString((end - start) / 2) {
        var i = start
        while (i + 1 < end) {
            val a = bytes[i].toInt() and 0xFF
            val b = bytes[i + 1].toInt() and 0xFF
            append((if (bigEndian) (a shl 8) or b else (b shl 8) or a).toChar())
            i += 2
        }
    }
}

/** Reads the WSP encodings that MMS headers and bodies use (WAP-230-WSP, section 8.4.2). */
internal class WspReader(private val bytes: ByteArray) {
    var at = 0

    fun more(): Boolean = at < bytes.size

    fun byte(): Int {
        if (at >= bytes.size) throw IndexOutOfBoundsException("The PDU ends early")
        return bytes[at++].toInt() and 0xFF
    }

    private fun peek(): Int = if (at < bytes.size) bytes[at].toInt() and 0xFF else 0

    /** What is left, from here to the end. */
    fun rest(): ByteArray = bytes.copyOfRange(at, bytes.size).also { at = bytes.size }

    /** A Text-string: an optional quote, then characters up to a zero. */
    fun text(charset: Int = MmsCharsets.UTF_8): String {
        // The quote before a text that starts with a high byte, or a Quoted-string's quote.
        if (peek() == 0x7F || peek() == 0x22) at++
        val start = at
        while (at < bytes.size && bytes[at].toInt() != 0) at++
        val s = MmsCharsets.decode(bytes, start, at, charset)
        if (at < bytes.size) at++
        return s
    }

    /** Skips a Text-string whose first byte [first] is read already. */
    fun skipText(first: Int) {
        if (first == 0) return
        while (at < bytes.size && bytes[at++].toInt() != 0) Unit
    }

    /** A Text-string whose first byte [first] is read already. */
    private fun textFrom(first: Int): String {
        if (first == 0) return ""
        val start = at - 1
        while (at < bytes.size && bytes[at].toInt() != 0) at++
        val s = bytes.decodeToString(start, at)
        if (at < bytes.size) at++
        return s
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

    /**
     * A Uintvar: seven bits a byte, the highest first. One that does not fit an `Int` breaks the
     * encoding here: every Uintvar of a PDU is a length or a count, and one that came out
     * negative would send the reader backwards, into the same bytes again and again.
     */
    fun uintvar(): Int {
        var value = 0
        repeat(5) {
            val b = byte()
            if (value > (Int.MAX_VALUE shr 7)) throw IllegalArgumentException("A uintvar longer than 31 bits")
            value = (value shl 7) or (b and 0x7F)
            if (b and 0x80 == 0) return value
        }
        throw IllegalArgumentException("A uintvar longer than 31 bits")
    }

    /** Where a value of [length] bytes from here ends: the PDU's end for one cut short. */
    private fun endOf(length: Int): Int = if (length > bytes.size - at) bytes.size else at + length

    /** Goes [length] bytes on, to the PDU's end at the most. */
    private fun skip(length: Int) {
        at = endOf(length)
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
        if (length > 8) throw IllegalArgumentException("A long integer of $length bytes")
        var value = 0L
        repeat(length) { value = (value shl 8) or byte().toLong() }
        return value
    }

    /** An Integer-value: a Short-integer or a Long-integer. */
    private fun integer(): Long = if (peek() and 0x80 != 0) (byte() and 0x7F).toLong() else longInteger()

    /** An Encoded-string-value: a Text-string, or a Value-length, a charset and a Text-string. */
    fun encodedString(): String {
        val b = peek()
        if (b > 31) return text()
        val end = endOf(valueLength())
        val charset = integer().toInt()
        val s = text(charset)
        at = end
        return s
    }

    /** The From header: a Value-length, then the address, or a token that the network fills in. */
    fun from(): String {
        val end = endOf(valueLength())
        val token = byte()
        val address = if (token == 0x80) encodedString() else ""
        at = end
        // "+436641234567/TYPE=PLMN": the number is before the type.
        return MmsPdu.addressFrom(address)
    }

    fun messageClass(): String = when (peek()) {
        0x80 -> "personal".also { at++ }
        0x81 -> "advertisement".also { at++ }
        0x82 -> "informational".also { at++ }
        0x83 -> "auto".also { at++ }
        else -> text()
    }

    /**
     * A Content-type-value: a well-known type's number, a type as text, or a Value-length with
     * the type and its parameters.
     */
    fun contentType(): WspContentType {
        val b = peek()
        if (b >= 0x80) return WspContentType(wellKnown(byte() and 0x7F), emptyMap())
        if (b > 31) return WspContentType(text(), emptyMap())
        val end = endOf(valueLength())
        val type = if (peek() >= 0x80) wellKnown(byte() and 0x7F) else text()
        val parameters = HashMap<String, Any>()
        while (at < end) {
            val p = byte()
            if (p and 0x80 != 0) {
                val name = PARAMETERS[p and 0x7F]
                val value = typedValue()
                if (name != null) parameters[name] = value
            } else {
                // An untyped parameter: its name as text, then an integer or a text.
                parameters[textFrom(p).lowercase()] = typedValue()
            }
        }
        at = end
        return WspContentType(type, parameters)
    }

    // An integer, a text or nothing, as a parameter's value comes.
    private fun typedValue(): Any {
        val b = peek()
        return when {
            b == 0 -> "".also { at++ }
            b >= 0x80 -> (byte() and 0x7F).toLong()
            b <= 30 -> longInteger()
            b == 31 -> {
                at += 1
                skip(uintvar())
                ""
            }
            else -> text()
        }
    }

    private fun wellKnown(number: Int): String = MmsPdu.WELL_KNOWN_TYPES.getOrNull(number) ?: "application/octet-stream"

    /**
     * A multipart body (WAP-230-WSP, 8.5): the number of entries, then each with the lengths of
     * its headers and its data, its content type, its other headers and its data. An entry that
     * runs past the end ends the list.
     */
    fun multipart(): List<MmsPart> {
        val out = ArrayList<MmsPart>()
        if (!more()) return out
        val count = uintvar()
        repeat(count) {
            if (!more()) return out
            val headersLength = uintvar()
            val dataLength = uintvar()
            // Compared with what is left, not added up first: two large lengths would add up
            // to a small number again.
            if (headersLength > bytes.size - at || dataLength > bytes.size - at - headersLength) return out
            val headersEnd = at + headersLength
            val dataEnd = headersEnd + dataLength
            val type = contentType()
            var location = ""
            var id = ""
            while (at < headersEnd) {
                val header = byte()
                if (header and 0x80 != 0) {
                    when (header and 0x7F) {
                        CONTENT_LOCATION -> location = text()
                        CONTENT_ID -> id = text().removePrefix("<").removeSuffix(">")
                        else -> skipValue()
                    }
                } else {
                    val name = textFrom(header)
                    val value = text()
                    when (name.lowercase()) {
                        "content-location" -> location = value
                        "content-id" -> id = value.removePrefix("<").removeSuffix(">")
                    }
                }
            }
            at = headersEnd
            val data = bytes.copyOfRange(at, dataEnd)
            at = dataEnd
            out += MmsPart(type.type, data, location.ifEmpty { type.name }, id, type.charset)
        }
        return out
    }

    /** Skips any value by its first byte, as WSP lets a reader skip a header it does not know. */
    fun skipValue() {
        val b = byte()
        when {
            b <= 30 -> skip(b)
            b == 31 -> skip(uintvar())
            b < 128 -> skipText(first = b)
            // A Short-integer: one byte, read already.
        }
    }

    private companion object {
        // Part headers of WSP (table 39), without their high bit.
        const val CONTENT_LOCATION = 0x0E
        const val CONTENT_ID = 0x40

        // The parameters of a content type (WAP-230-WSP table 38, with WSP 1.4's numbers).
        val PARAMETERS = mapOf(
            0x01 to "charset", 0x03 to "type", 0x05 to "name", 0x06 to "filename", 0x09 to "type",
            0x0A to "start", 0x0B to "start-info", 0x17 to "name", 0x18 to "filename", 0x19 to "start",
            0x1A to "start-info",
        )
    }
}

/** Writes the WSP encodings, for the PDUs this phone sends. */
internal class WspWriter {
    private var bytes = ByteArray(256)
    var size = 0
        private set

    fun toByteArray(): ByteArray = bytes.copyOf(size)

    fun byte(b: Int): WspWriter {
        if (size == bytes.size) bytes = bytes.copyOf(bytes.size * 2)
        bytes[size++] = b.toByte()
        return this
    }

    fun bytes(b: ByteArray): WspWriter {
        if (size + b.size > bytes.size) bytes = bytes.copyOf(maxOf(bytes.size * 2, size + b.size))
        b.copyInto(bytes, size)
        size += b.size
        return this
    }

    /** A header's number with its high bit set. */
    fun header(number: Int): WspWriter = byte(number or 0x80)

    fun shortInteger(value: Int): WspWriter {
        require(value in 0..127) { "Not a short integer: $value" }
        return byte(value or 0x80)
    }

    /** A Long-integer: its length, then its bytes, the highest first. */
    fun longInteger(value: Long): WspWriter {
        var length = 1
        while (length < 8 && value ushr (length * 8) != 0L) length++
        byte(length)
        for (i in length - 1 downTo 0) byte((value ushr (i * 8)).toInt() and 0xFF)
        return this
    }

    fun uintvar(value: Int): WspWriter {
        var shift = 28
        while (shift > 0 && value ushr shift == 0) shift -= 7
        while (shift > 0) {
            byte(((value ushr shift) and 0x7F) or 0x80)
            shift -= 7
        }
        return byte(value and 0x7F)
    }

    fun valueLength(length: Int): WspWriter = if (length <= 30) byte(length) else byte(31).uintvar(length)

    /** A Text-string: quoted when it starts with a high byte, then a zero. */
    fun text(s: String): WspWriter {
        val b = s.encodeToByteArray()
        if (b.isNotEmpty() && b[0].toInt() and 0x80 != 0) byte(0x7F)
        return bytes(b).byte(0)
    }

    /** A Quoted-string, as a part's Content-ID is written. */
    fun quoted(s: String): WspWriter = byte(0x22).bytes(s.encodeToByteArray()).byte(0)

    /** An Encoded-string-value: plain text when it is ASCII, else UTF-8 with its charset. */
    fun encodedString(s: String): WspWriter {
        if (s.all { it.code < 0x80 }) return text(s)
        val b = s.encodeToByteArray()
        valueLength(1 + b.size + 1)
        shortInteger(MmsCharsets.UTF_8)
        return bytes(b).byte(0)
    }

    /** One entry of a multipart body: its content type and headers, then its data. */
    fun part(part: MmsPart) {
        val headers = WspWriter()
        val type = WspWriter()
        val number = MmsPdu.WELL_KNOWN_TYPES.indexOfFirst { it.equals(part.contentType, ignoreCase = true) }
        if (number >= 0) type.shortInteger(number) else type.text(part.contentType)
        if (part.charset != 0) {
            type.byte(0x81)
            if (part.charset < 128) type.shortInteger(part.charset) else type.longInteger(part.charset.toLong())
        }
        if (part.name.isNotEmpty()) type.byte(0x85).text(part.name)
        headers.valueLength(type.size).bytes(type.toByteArray())
        if (part.name.isNotEmpty()) headers.byte(0x8E).text(part.name)
        if (part.contentId.isNotEmpty()) headers.byte(0xC0).quoted("<${part.contentId}>")
        uintvar(headers.size)
        uintvar(part.data.size)
        bytes(headers.toByteArray())
        bytes(part.data)
    }
}
