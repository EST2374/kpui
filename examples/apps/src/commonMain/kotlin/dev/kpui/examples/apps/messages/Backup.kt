package dev.kpui.examples.apps.messages

import dev.kpui.examples.apps.Dates
import kotlin.io.encoding.Base64

// S7 of APPS-ROADMAP.md: all of the phone's messages written into one file and read back from
// it, so that trying kpui as the default SMS app risks nothing.
//
// The file is XML in the layout of SMS Backup & Restore (SyncTech), the backup that most
// Android users who move messages between phones and apps already have: an `smses` element
// with an `sms` element per SMS and an `mms` element per MMS, the MMS carrying its parts (the
// files in Base64) and its addresses. The fields are the columns of Android's `Telephony`
// tables under their own names, so the format is open, needs no library and can be read by
// eye. A second, plain text form is for reading only.

/**
 * A message as a backup holds it: the fields of Android's `Telephony` tables that a restore
 * needs to put it back as it was. [date] is in milliseconds since 1970 for both kinds, also
 * where the MMS table keeps seconds.
 */
sealed class BackupMessage {
    abstract val date: Long
    abstract val read: Boolean

    /**
     * An SMS: [type] is the box it lies in, as `Telephony.Sms.TYPE` says it ([SmsBox]);
     * [status] the network's report (`-1` none, `0` delivered, `64` and up failed);
     * [contactName] the name the sender had when the backup was made, for a reader. A chat
     * message that kpui saw in a notification (S8) is kept as one too, with its [chat]: other
     * readers take it for an SMS, kpui puts it back among the captured chats.
     */
    data class Sms(
        val address: String,
        val body: String,
        override val date: Long,
        val type: Int,
        val dateSent: Long = 0,
        override val read: Boolean = true,
        val status: Int = -1,
        val contactName: String? = null,
        val chat: BackupChat? = null,
    ) : BackupMessage() {
        /** Whether the phone sent it, rather than received it. */
        val outgoing: Boolean get() = type != SmsBox.INBOX
    }

    /**
     * An MMS: [box] is its box as `Telephony.Mms.MESSAGE_BOX` says it ([MmsBox]); [addresses]
     * its sender and recipients with their roles; [parts] its text and files. [messageId] is
     * the network's id of the message (`m_id`), which tells two MMS of the same second apart.
     */
    data class Mms(
        val addresses: List<MmsAddress>,
        override val date: Long,
        val box: Int,
        val parts: List<BackupPart>,
        val dateSent: Long = 0,
        override val read: Boolean = true,
        val subject: String? = null,
        val messageId: String? = null,
        val contactName: String? = null,
    ) : BackupMessage() {
        /** Whether the phone sent it, rather than received it. */
        val outgoing: Boolean get() = box != MmsBox.INBOX

        /** The address that sent it, or `null` where none is named (one this phone sent). */
        val from: String? get() = addresses.firstOrNull { it.type == MmsAddress.FROM }?.address?.takeIf { it != MmsAddress.OWN_TOKEN }

        /** Its text parts, joined; the layout is no text. */
        val text: String get() = parts.filter { !it.layout }.mapNotNull { it.text }.joinToString("\n")
    }
}

/**
 * What a backup keeps of a captured chat message besides its text (S8): the [key] and [title]
 * of its conversation as the notification named them, whether that is a [group], and the
 * [sender]'s name as the notification showed it (`null` for the user's own message).
 */
data class BackupChat(val key: String, val title: String, val group: Boolean = false, val sender: String? = null)

/** The boxes of `Telephony.Sms.TYPE` that a backup keeps. */
object SmsBox {
    const val INBOX = 1
    const val SENT = 2
    const val FAILED = 5
}

/** The boxes of `Telephony.Mms.MESSAGE_BOX` that a backup keeps. */
object MmsBox {
    const val INBOX = 1
    const val SENT = 2
}

/**
 * An address of an MMS and its role in it, as the MMS headers number them ([FROM], [TO],
 * [CC], [BCC]).
 */
data class MmsAddress(val address: String, val type: Int) {
    companion object {
        const val FROM = 137
        const val TO = 151
        const val CC = 130
        const val BCC = 129

        /** What Android's MMS table writes as the sender of a message this phone sent. */
        const val OWN_TOKEN = "insert-address-token"
    }
}

/**
 * A part of an MMS in a backup: its [contentType], the [name] it was sent under, and either its
 * [text] (a text part, or the SMIL layout) or its [data] (a picture, a sound, a file). A part
 * whose file could not be read has neither.
 */
class BackupPart(
    val contentType: String,
    val name: String = "",
    val contentId: String = "",
    val text: String? = null,
    val data: ByteArray? = null,
) {
    /** Whether it is the SMIL layout, which a reader skips. */
    val layout: Boolean get() = contentType.equals(MmsPart.SMIL, ignoreCase = true)

    override fun toString(): String = "BackupPart($contentType, $name, text=${text != null}, ${data?.size ?: 0} bytes)"
}

/**
 * The messages of a [MessageStore] as a whole, for a backup and a restore (S7). Its calls run
 * the store's queries off the UI thread themselves; the callbacks they make are called on that
 * thread too, where a file may be written without holding up the screen.
 */
interface MessageArchive {
    /** About how many messages [backUp] hands over, for the progress shown meanwhile. */
    suspend fun backupCount(): Int

    /**
     * Hands every SMS and MMS of the phone to [each], conversation by conversation, each
     * conversation's oldest first. Drafts, messages still being sent and MMS that were
     * announced but never fetched are left out.
     */
    suspend fun backUp(each: (Conversation, BackupMessage) -> Unit)

    /**
     * Puts messages from a backup back: [read] reads the backup and hands each message to the
     * function it is given, which stores it unless the phone has it already and answers
     * whether it did. Only the default SMS app may write the messages. Returns how many were
     * stored.
     */
    suspend fun restore(read: (keep: (BackupMessage) -> Boolean) -> Unit): Int
}

/** A file a backup is written into, a piece at a time; its calls block, off the UI thread. */
interface BackupSink {
    fun write(text: String)

    /** Ends the file: what is buffered reaches the disk. */
    fun close()
}

/** A file a backup is read from, a piece at a time; its calls block, off the UI thread. */
interface BackupSource {
    /** Reads up to [buffer]`.size` characters into [buffer]; `-1` at the end of the file. */
    fun read(buffer: CharArray): Int

    fun close()
}

/**
 * What the platform does for the backup page: asking where a backup goes and which one to
 * restore (on Android the system's document pickers, `ACTION_CREATE_DOCUMENT` and
 * `ACTION_OPEN_DOCUMENT`), and showing the system's page of default apps, where the user
 * switches back to another messages app.
 */
interface BackupPlatform {
    /** Asks where to save a file named [name] of [type]; `null` when the user cancelled. */
    suspend fun create(name: String, type: String): BackupSink?

    /** Asks for a backup to restore; `null` when the user cancelled. */
    suspend fun open(): BackupSource?

    /** Opens the system's page of default apps. */
    fun openDefaultApps()
}

/** A backup file that is not one: no `smses` element, or one that ends too early. */
class BackupFormatException(message: String) : Exception(message)

// ---------------------------------------------------------------------------------------------
// The XML
// ---------------------------------------------------------------------------------------------

/**
 * Writes and reads backups in the XML layout of SMS Backup & Restore: an `smses` element whose
 * `count` says how many messages follow, an `sms` element per SMS and an `mms` element per
 * MMS with its `parts` and `addrs`. Values that a field does not have are written as `null`,
 * as that app writes them; `readable_date` and `contact_name` are for people and are not read.
 */
object SmsBackupXml {
    /** The beginning of a backup of [count] messages, made at [madeAt]. */
    fun header(count: Int, madeAt: Long): String =
        "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n" +
            "<smses count=\"$count\" backup_date=\"$madeAt\" type=\"full\">\n"

    /** The end of a backup. */
    const val FOOTER: String = "</smses>\n"

    /** [message] as its element, on lines of its own; [dates] writes the readable date. */
    fun element(message: BackupMessage, dates: Dates): String = when (message) {
        is BackupMessage.Sms -> sms(message, dates)
        is BackupMessage.Mms -> mms(message, dates)
    }

    private fun sms(m: BackupMessage.Sms, dates: Dates): String = buildString {
        append("  <sms")
        attr("protocol", "0")
        attr("address", m.address)
        attr("date", m.date.toString())
        attr("type", m.type.toString())
        attr("subject", null)
        attr("body", m.body)
        attr("toa", null)
        attr("sc_toa", null)
        attr("service_center", null)
        attr("read", if (m.read) "1" else "0")
        attr("status", m.status.toString())
        attr("locked", "0")
        attr("date_sent", m.dateSent.toString())
        attr("sub_id", "-1")
        attr("readable_date", readableDate(m.date, dates))
        attr("contact_name", m.contactName ?: "(Unknown)")
        // kpui's own attributes for a captured chat (S8); other readers pass over them.
        m.chat?.let { chat ->
            attr("kpui_chat", chat.key)
            attr("kpui_chat_title", chat.title)
            attr("kpui_chat_group", if (chat.group) "1" else "0")
            attr("kpui_chat_sender", chat.sender)
        }
        append(" />\n")
    }

    private fun mms(m: BackupMessage.Mms, dates: Dates): String = buildString {
        // The conversation's people, joined as that app joins a group's.
        val people = m.addresses.map { it.address }.filter { it.isNotBlank() && it != MmsAddress.OWN_TOKEN }.distinct()
        append("  <mms")
        attr("date", m.date.toString())
        attr("date_sent", m.dateSent.toString())
        attr("msg_box", m.box.toString())
        attr("m_type", (if (m.outgoing) MmsPdu.SEND_REQ else MmsPdu.RETRIEVE_CONF).toString())
        attr("ct_t", "application/vnd.wap.multipart.related")
        attr("address", people.joinToString("~"))
        attr("read", if (m.read) "1" else "0")
        attr("seen", "1")
        attr("sub", m.subject)
        attr("sub_cs", if (m.subject != null) MmsCharsets.UTF_8.toString() else null)
        attr("m_id", m.messageId)
        attr("text_only", if (m.parts.all { it.layout || it.contentType.startsWith("text/", ignoreCase = true) }) "1" else "0")
        attr("locked", "0")
        attr("sub_id", "-1")
        attr("readable_date", readableDate(m.date, dates))
        attr("contact_name", m.contactName ?: "(Unknown)")
        append(">\n    <parts>\n")
        for ((seq, part) in m.parts.withIndex()) {
            append("      <part")
            attr("seq", if (part.layout) "-1" else seq.toString())
            attr("ct", part.contentType)
            attr("name", part.name.ifEmpty { null })
            attr("chset", if (part.text != null) MmsCharsets.UTF_8.toString() else null)
            attr("cd", null)
            attr("fn", null)
            attr("cid", part.contentId.ifEmpty { null }?.let { "<$it>" })
            attr("cl", part.name.ifEmpty { null })
            attr("ctt_s", null)
            attr("ctt_t", null)
            attr("text", part.text)
            part.data?.let { attr("data", Base64.encode(it)) }
            append(" />\n")
        }
        append("    </parts>\n    <addrs>\n")
        for (a in m.addresses) {
            append("      <addr")
            attr("address", a.address)
            attr("type", a.type.toString())
            attr("charset", MmsCharsets.UTF_8.toString())
            append(" />\n")
        }
        append("    </addrs>\n  </mms>\n")
    }

    private fun StringBuilder.attr(name: String, value: String?) {
        append(' ').append(name).append("=\"")
        if (value == null) append("null") else escape(value)
        append('"')
    }

    // What an attribute in double quotes must not hold as it is. Line breaks are written as
    // references, since a reader turns a plain one in an attribute into a space.
    private fun StringBuilder.escape(value: String) {
        for (c in value) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\n' -> append("&#10;")
                '\r' -> append("&#13;")
                '\t' -> append("&#9;")
                else -> if (c < ' ') append("&#").append(c.code).append(';') else append(c)
            }
        }
    }

    /**
     * Reads the backup in [source] and hands each message to [each], in the order of the file;
     * returns how many there were. Elements it does not know (call logs, a newer version's
     * extras) are skipped. Throws [BackupFormatException] when [source] is no backup of
     * messages.
     */
    fun read(source: BackupSource, each: (BackupMessage) -> Unit): Int {
        val xml = XmlTags(source)
        var root = false
        var count = 0
        while (true) {
            val tag = xml.nextTag() ?: break
            if (!root) {
                if (tag.end || tag.name != "smses") throw BackupFormatException("This file is not a backup of messages.")
                root = true
                continue
            }
            if (tag.end) {
                if (tag.name == "smses") break
                continue
            }
            when (tag.name) {
                "sms" -> {
                    smsOf(tag.attributes)?.let {
                        each(it)
                        count++
                    }
                    if (!tag.selfClosing) xml.skipTo("sms")
                }
                "mms" -> {
                    val parts = ArrayList<BackupPart>()
                    val addresses = ArrayList<MmsAddress>()
                    if (!tag.selfClosing) {
                        while (true) {
                            val inner = xml.nextTag() ?: throw BackupFormatException("The backup ends inside a message.")
                            if (inner.end && inner.name == "mms") break
                            if (inner.end) continue
                            when (inner.name) {
                                "part" -> partOf(inner.attributes)?.let { parts += it }
                                "addr" -> inner.attributes["address"].orNull()?.let { a ->
                                    addresses += MmsAddress(a, inner.attributes["type"]?.toIntOrNull() ?: MmsAddress.TO)
                                }
                            }
                        }
                    }
                    mmsOf(tag.attributes, parts, addresses)?.let {
                        each(it)
                        count++
                    }
                }
            }
        }
        if (!root) throw BackupFormatException("This file is not a backup of messages.")
        return count
    }

    private fun smsOf(a: Map<String, String>): BackupMessage.Sms? {
        val type = a["type"]?.toIntOrNull() ?: return null
        // Drafts, the outbox and the queue are moments, not messages to keep.
        if (type != SmsBox.INBOX && type != SmsBox.SENT && type != SmsBox.FAILED) return null
        return BackupMessage.Sms(
            address = a["address"].orNull().orEmpty(),
            body = a["body"].orNull().orEmpty(),
            date = millisOf(a["date"]) ?: return null,
            type = type,
            dateSent = millisOf(a["date_sent"]) ?: 0,
            read = a["read"] != "0",
            status = a["status"]?.toIntOrNull() ?: -1,
            contactName = a["contact_name"].orNull(),
            chat = a["kpui_chat"].orNull()?.let { key ->
                BackupChat(key, a["kpui_chat_title"].orNull() ?: key, a["kpui_chat_group"] == "1", a["kpui_chat_sender"].orNull())
            },
        )
    }

    private fun mmsOf(a: Map<String, String>, parts: List<BackupPart>, listed: List<MmsAddress>): BackupMessage.Mms? {
        val box = a["msg_box"]?.toIntOrNull() ?: return null
        if (box != MmsBox.INBOX && box != MmsBox.SENT) return null
        // A notification of an MMS that was never fetched holds nothing to restore.
        if (a["m_type"]?.toIntOrNull() == MmsPdu.NOTIFICATION_IND) return null
        // Older backups name the people in "address" only, joined by "~".
        val addresses = listed.ifEmpty {
            a["address"].orNull().orEmpty().split('~').filter { it.isNotBlank() }.map {
                MmsAddress(it, if (box == MmsBox.INBOX) MmsAddress.FROM else MmsAddress.TO)
            }
        }
        return BackupMessage.Mms(
            addresses = addresses,
            date = millisOf(a["date"]) ?: return null,
            box = box,
            parts = parts,
            dateSent = millisOf(a["date_sent"]) ?: 0,
            read = a["read"] != "0",
            subject = a["sub"].orNull(),
            messageId = a["m_id"].orNull(),
            contactName = a["contact_name"].orNull(),
        )
    }

    private fun partOf(a: Map<String, String>): BackupPart? {
        val type = a["ct"].orNull() ?: return null
        val data = a["data"].orNull()?.let {
            try {
                Base64.decode(it.filterNot(Char::isWhitespace))
            } catch (e: IllegalArgumentException) {
                null
            }
        }
        return BackupPart(
            contentType = type,
            name = a["cl"].orNull() ?: a["name"].orNull() ?: a["fn"].orNull().orEmpty(),
            contentId = a["cid"].orNull().orEmpty().removePrefix("<").removeSuffix(">"),
            text = if (data == null) a["text"].orNull() else null,
            data = data,
        )
    }

    // The tables keep an MMS's times in seconds and an SMS's in milliseconds, and backups
    // copy what they found: a number too small to be milliseconds of this century is seconds.
    private fun millisOf(value: String?): Long? {
        val n = value?.toLongOrNull() ?: return null
        return if (n in 1 until 100_000_000_000L) n * 1000 else n
    }

    private fun String?.orNull(): String? = this?.takeIf { it != "null" }
}

/** [millis] as people read a date in a backup: `2026-12-06 12:00`, in the phone's time zone. */
fun readableDate(millis: Long, dates: Dates): String = isoDay(dates.day(millis)) + " " + dates.time(millis)

/** Day [day] since 1970 as `2026-12-06` (Howard Hinnant's civil_from_days). */
fun isoDay(day: Long): String {
    val z = day + 719_468
    val era = (if (z >= 0) z else z - 146_096) / 146_097
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
    val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
    val y = yoe + era * 400 + if (m <= 2) 1 else 0
    return "$y-${if (m < 10) "0" else ""}$m-${if (d < 10) "0" else ""}$d"
}

/**
 * The tags of an XML file, read a piece at a time so that a backup of any size fits in
 * memory: start tags with their attributes, end tags, nothing else. Text between tags, the
 * declaration, comments and a doctype are skipped; a backup carries everything in attributes.
 */
private class XmlTags(private val source: BackupSource) {
    class Tag(val name: String, val attributes: Map<String, String>, val end: Boolean, val selfClosing: Boolean)

    private val buffer = CharArray(64 * 1024)
    private var length = 0
    private var at = 0
    private var ended = false

    private fun peek(): Int {
        if (at >= length) {
            if (ended) return -1
            length = source.read(buffer)
            at = 0
            if (length <= 0) {
                length = 0
                ended = true
                return -1
            }
        }
        return buffer[at].code
    }

    private fun take(): Int = peek().also { if (it >= 0) at++ }

    /** The next tag, or `null` at the end of the file. */
    fun nextTag(): Tag? {
        while (true) {
            var c = take()
            while (c >= 0 && c != '<'.code) c = take()
            if (c < 0) return null
            when (peek()) {
                '?'.code -> skipPast("?>")
                '!'.code -> {
                    take()
                    when (peek()) {
                        '-'.code -> skipPast("-->")
                        '['.code -> skipPast("]]>")
                        else -> skipPast(">")
                    }
                }
                '/'.code -> {
                    take()
                    val name = name()
                    skipPast(">")
                    return Tag(name, emptyMap(), end = true, selfClosing = false)
                }
                else -> return start()
            }
        }
    }

    /** Skips past the end tag of [name], over everything inside it. */
    fun skipTo(name: String) {
        var depth = 0
        while (true) {
            val tag = nextTag() ?: return
            if (tag.name != name) continue
            if (!tag.end && !tag.selfClosing) depth++
            if (tag.end && depth-- == 0) return
        }
    }

    private fun start(): Tag {
        val name = name()
        val attributes = LinkedHashMap<String, String>()
        while (true) {
            skipSpace()
            when (val c = peek()) {
                -1 -> throw BackupFormatException("The backup ends inside a tag.")
                '/'.code -> {
                    take()
                    skipPast(">")
                    return Tag(name, attributes, end = false, selfClosing = true)
                }
                '>'.code -> {
                    take()
                    return Tag(name, attributes, end = false, selfClosing = false)
                }
                else -> {
                    if (c == '='.code || c == '"'.code || c == '\''.code) throw BackupFormatException("The backup has a broken tag <$name>.")
                    val key = name()
                    skipSpace()
                    if (take() != '='.code) throw BackupFormatException("The backup has a broken tag <$name>.")
                    skipSpace()
                    attributes[key] = value()
                }
            }
        }
    }

    private fun name(): String {
        val out = StringBuilder()
        while (true) {
            val c = peek()
            if (c < 0 || c == '>'.code || c == '/'.code || c == '='.code || c.toChar().isWhitespace()) break
            out.append(take().toChar())
        }
        return out.toString()
    }

    private fun value(): String {
        val quote = take()
        if (quote != '"'.code && quote != '\''.code) throw BackupFormatException("The backup has a value without quotes.")
        val out = StringBuilder()
        while (true) {
            val c = take()
            when {
                c < 0 -> throw BackupFormatException("The backup ends inside a value.")
                c == quote -> return out.toString()
                c == '&'.code -> reference(out)
                // A reader turns line breaks and tabs in an attribute into spaces (XML 1.0, 3.3.3).
                c == '\n'.code || c == '\r'.code || c == '\t'.code -> out.append(' ')
                else -> out.append(c.toChar())
            }
        }
    }

    // A reference after "&": a named one of XML's five, or a character's number. Characters
    // beyond the first plane come as one number, or as the two halves that Java writers make.
    private fun reference(out: StringBuilder) {
        val name = StringBuilder()
        while (name.length < 12) {
            val c = peek()
            if (c < 0 || c == ';'.code || c == '"'.code || c == '\''.code) break
            name.append(take().toChar())
        }
        if (peek() != ';'.code) {
            out.append('&').append(name)
            return
        }
        take()
        val text = name.toString()
        val code = when {
            text.startsWith("#x") || text.startsWith("#X") -> text.substring(2).toIntOrNull(16)
            text.startsWith("#") -> text.substring(1).toIntOrNull()
            else -> null
        }
        when {
            text == "amp" -> out.append('&')
            text == "lt" -> out.append('<')
            text == "gt" -> out.append('>')
            text == "quot" -> out.append('"')
            text == "apos" -> out.append('\'')
            code != null && code in 0..0xFFFF -> out.append(code.toChar())
            code != null && code in 0x10000..0x10FFFF -> {
                val v = code - 0x10000
                out.append((0xD800 + (v shr 10)).toChar()).append((0xDC00 + (v and 0x3FF)).toChar())
            }
            else -> out.append('&').append(text).append(';')
        }
    }

    private fun skipSpace() {
        while (true) {
            val c = peek()
            if (c < 0 || !c.toChar().isWhitespace()) return
            take()
        }
    }

    // Skips up to and past [end], comparing the last characters read with it.
    private fun skipPast(end: String) {
        val last = CharArray(end.length)
        var seen = 0
        while (true) {
            val c = take()
            if (c < 0) return
            for (i in 0 until last.size - 1) last[i] = last[i + 1]
            last[last.size - 1] = c.toChar()
            seen++
            if (seen >= end.length && last.concatToString() == end) return
        }
    }
}

// ---------------------------------------------------------------------------------------------
// The text to read
// ---------------------------------------------------------------------------------------------

/**
 * Writes messages as text to read: a heading per conversation, then a line per message with
 * its time, who wrote it and what it says; pictures and other files are named, not included.
 * It cannot be restored.
 */
class BackupText(private val dates: Dates) {
    private var current = Long.MIN_VALUE

    /** The first lines of the file, made at [madeAt]. */
    fun header(madeAt: Long): String = "Messages, saved by kpui on ${readableDate(madeAt, dates)}\n"

    /** [message] of [conversation] as lines, after a heading where the conversation changes. */
    fun lines(conversation: Conversation, message: BackupMessage): String = buildString {
        if (conversation.id != current) {
            current = conversation.id
            append('\n')
            val numbers = conversation.people.filter { it.name != null }.joinToString(", ") { it.formatted }
            val title = "== ${conversation.title}" + if (numbers.isNotEmpty()) " ($numbers) ==" else " =="
            append(title).append('\n')
        }
        append(readableDate(message.date, dates)).append("  ")
        when (message) {
            is BackupMessage.Sms -> {
                append(if (message.outgoing) "You" else message.chat?.sender ?: conversation.people.firstOrNull()?.shown ?: message.address)
                if (message.type == SmsBox.FAILED) append(" (not sent)")
                if (message.chat != null) append(" (chat)")
                append(": ").append(indented(message.body))
            }
            is BackupMessage.Mms -> {
                val from = message.from
                append(
                    when {
                        message.outgoing -> "You"
                        from == null -> conversation.people.firstOrNull()?.shown ?: "Unknown"
                        else -> conversation.people.firstOrNull { it.number == from }?.shown ?: from
                    },
                )
                append(": ")
                val pieces = ArrayList<String>()
                message.subject?.takeIf { it.isNotBlank() }?.let { pieces += "($it)" }
                for (part in message.parts) {
                    if (part.layout) continue
                    val type = part.contentType.lowercase()
                    pieces += when {
                        part.text != null && type.startsWith("text/plain") -> indented(part.text)
                        type.startsWith("image/") -> "[Picture${named(part)}]"
                        type.startsWith("video/") -> "[Video${named(part)}]"
                        type.startsWith("audio/") -> "[Voice message${named(part)}]"
                        type.contains("vcard") -> "[Contact card${named(part)}]"
                        else -> "[Attachment${named(part)}]"
                    }
                }
                append(pieces.joinToString(" "))
            }
        }
        append('\n')
    }

    private fun named(part: BackupPart): String = if (part.name.isNotBlank()) ": ${part.name}" else ""

    // The following lines of a message start under its first, so that a message reads as one.
    private fun indented(text: String): String = text.replace("\n", "\n" + " ".repeat(20))
}
