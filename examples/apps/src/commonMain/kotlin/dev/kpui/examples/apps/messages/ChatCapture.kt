package dev.kpui.examples.apps.messages

// S8 of APPS-ROADMAP.md. RCS chats have no API: only the phone's own messages app (Google
// Messages, Samsung Messages) reads, sends and stores them. What any app may do, with the
// user's consent, is read that app's notifications and answer through their reply action, as
// watches and cars do. This file is the half of it that knows no platform: what a chat
// notification says ([ChatNotice]), and the store of what kpui saw that way ([ChatCapture]).
// [ChatMessages] puts it together with the phone's SMS and MMS.

/**
 * One message of a chat notification: its [text], when it was sent ([at], in milliseconds
 * since 1970), and who wrote it, as the notification shows the [sender] and, where it carries
 * one, their [number]. [own] is the user's own message, which a notification repeats after a
 * reply from it.
 */
data class NoticeMessage(
    val text: String,
    val at: Long,
    val sender: String? = null,
    val number: String? = null,
    val own: Boolean = false,
)

/**
 * A chat notification of the phone's own messages app, as the platform read it: the latest
 * messages of one conversation. [key] names the conversation for as long as that app knows it
 * (on Android the shortcut id); [title] is the group's name, or the other person's. Each
 * update of a notification repeats the earlier [messages].
 *
 * [canReply] and [canMarkRead] say whether the notification has the actions for it, which
 * [ChatActions] presses while the notification is shown.
 */
data class ChatNotice(
    val key: String,
    val title: String,
    val messages: List<NoticeMessage>,
    val group: Boolean = false,
    val canReply: Boolean = false,
    val canMarkRead: Boolean = false,
)

/**
 * The actions of the chat notifications that are shown right now, which the platform presses
 * for kpui. Each answers `false` when the notification of conversation `key` is gone or has
 * no such action.
 */
interface ChatActions {
    /** Hands [text] to the reply action: the phone's own app sends it as chat, or as SMS where the other side has none. */
    fun reply(key: String, text: String): Boolean

    /** Presses "Mark as read": the phone's own app marks the conversation read and takes its notification away. */
    fun markRead(key: String): Boolean
}

/**
 * Whether kpui may read other apps' notifications (S8), which the user turns on in a page of
 * the system's settings: a special access, not a permission that a dialog grants.
 */
interface ChatAccess {
    /** What the phone's own messages app is called, for the pages that name it. */
    val systemApp: String get() = "Google Messages"

    /** Whether the access is on. */
    fun allowed(): Boolean

    /** Opens the system's page where the user turns the access on or off. */
    fun openSettings()
}

/**
 * Where [ChatCapture] keeps what it saw: lines of text that are only ever added, in a file of
 * the app's own. The phone's messages are the system app's and take no chats, and no other
 * copy of a captured chat can be read later, so nothing here is thrown away by itself.
 */
interface ChatFile {
    /** Every line written so far, the oldest first; empty when there is none yet. */
    fun read(): List<String>

    /** Adds [lines] at the end. */
    fun append(lines: List<String>)

    /** Replaces everything with [lines]: the same content without what was deleted since. */
    fun write(lines: List<String>)
}

/** A [ChatFile] in memory: the desktop, the tests and the screenshots. */
class MemoryChatFile : ChatFile {
    /** The lines as a file would hold them. */
    val lines = ArrayList<String>()

    override fun read(): List<String> = lines.toList()

    override fun append(lines: List<String>) {
        this.lines += lines
    }

    override fun write(lines: List<String>) {
        this.lines.clear()
        this.lines += lines
    }
}

/**
 * A conversation that [ChatCapture] saw in notifications. [id] is the conversation's id where
 * the phone's messages have no thread for it: below zero, and the same after a restart.
 * [number] is the other person's number where a notification said it; a group has none.
 */
data class CapturedChat(val key: String, val id: Long, val title: String, val group: Boolean, val number: String?)

/**
 * A chat message that [ChatCapture] keeps. [local] is one the user sent through kpui, which
 * the next notification may repeat with the time the system app gave it.
 */
data class CapturedMessage(
    val id: String,
    val chat: String,
    val text: String,
    val at: Long,
    val own: Boolean,
    val sender: String?,
    val number: String?,
    val read: Boolean,
    val local: Boolean = false,
)

/**
 * The chats kpui saw in the notifications of the phone's own messages app (S8), kept in a
 * [file] of the app's own. A notification repeats its earlier messages with each update, so a
 * message is kept once, by its conversation, sender, time and text.
 *
 * Not safe from several threads: [ChatMessages] takes turns.
 */
class ChatCapture(private val file: ChatFile = MemoryChatFile()) {
    private val chats = LinkedHashMap<String, CapturedChat>()
    private val messages = HashMap<String, ArrayList<CapturedMessage>>()
    private var loaded = false
    private var nextMessage = 1L

    // The messages of the phone's own store that a dropped copy repeated, the latest last.
    private val repeated = LinkedHashSet<String>()

    // Lines that no longer say anything new (a message deleted, a mark that a later one
    // covers): past some of them the file is written afresh when it is read.
    private var stale = 0

    /** The conversations seen so far, in the order they first appeared. */
    fun chats(): List<CapturedChat> {
        load()
        return chats.values.toList()
    }

    /** The conversation [key], or `null` when no notification of it was seen. */
    fun chat(key: String): CapturedChat? {
        load()
        return chats[key]
    }

    /** The messages of conversation [key], the oldest first. */
    fun messages(key: String): List<CapturedMessage> {
        load()
        return messages[key].orEmpty()
    }

    /** How many messages are kept in all. */
    fun count(): Int {
        load()
        return messages.values.sumOf { it.size }
    }

    /**
     * Keeps what [notice] says and returns the messages that are new, the oldest first:
     * incoming ones as unread. A message it repeats is left as it is, and so is the user's own
     * that went out through kpui a moment ago ([sent]).
     */
    fun take(notice: ChatNotice): List<CapturedMessage> {
        load()
        val lines = ArrayList<String>()
        val chat = chatFor(notice, lines)
        val kept = messages.getOrPut(chat.key) { ArrayList() }
        val fresh = ArrayList<CapturedMessage>()
        for (m in notice.messages.sortedBy { it.at }) {
            if (m.text.isBlank()) continue
            val sender = if (m.own) null else m.sender?.takeIf { it.isNotBlank() }
            val known = kept.any { k ->
                k.own == m.own && k.text == m.text &&
                    if (k.local) kotlin.math.abs(k.at - m.at) <= OWN_WINDOW_MILLIS else k.at == m.at && k.sender == sender
            }
            if (known) continue
            val message = CapturedMessage(
                "$ID_PREFIX${nextMessage++}", chat.key, m.text, m.at, m.own, sender,
                if (m.own) null else m.number?.takeIf { it.isNotBlank() }, read = m.own,
            )
            kept += message
            fresh += message
            lines += lineOf(message)
        }
        if (fresh.isNotEmpty()) kept.sortBy { it.at }
        if (lines.isNotEmpty()) file.append(lines)
        return fresh
    }

    // The conversation of [notice], made or brought up to date: a notification that names the
    // number at last, or a group that was renamed.
    private fun chatFor(notice: ChatNotice, lines: MutableList<String>): CapturedChat {
        val number = if (notice.group) null else numberOf(notice)
        val old = chats[notice.key]
        val title = notice.title.ifBlank { old?.title ?: number ?: "Chat" }
        val chat = when {
            old == null -> CapturedChat(notice.key, -(chats.size + 1L), title, notice.group, number)
            else -> old.copy(title = title, group = notice.group || old.group, number = number ?: old.number)
        }
        if (chat != old) {
            chats[chat.key] = chat
            lines += lineOf(chat)
            if (old != null) stale++
        }
        return chat
    }

    // The other person's number: what a message of theirs carries, or the title when the
    // notification shows a number in place of a name.
    private fun numberOf(notice: ChatNotice): String? =
        notice.messages.firstOrNull { !it.own && !it.number.isNullOrBlank() }?.number
            ?: notice.title.takeIf { looksLikeNumber(it) }

    /**
     * Keeps [text] as the user's own message in conversation [key], sent at [at] through the
     * notification's reply action; `null` when no such conversation was seen.
     */
    fun sent(key: String, text: String, at: Long): CapturedMessage? {
        load()
        val chat = chats[key] ?: return null
        val message = CapturedMessage("$ID_PREFIX${nextMessage++}", chat.key, text, at, own = true, sender = null, number = null, read = true, local = true)
        val kept = messages.getOrPut(key) { ArrayList() }
        kept += message
        kept.sortBy { it.at }
        file.append(listOf(lineOf(message)))
        return message
    }

    /** Marks every message of conversation [key] read; answers whether any was unread. */
    fun markRead(key: String): Boolean {
        load()
        val kept = messages[key] ?: return false
        if (kept.none { !it.read }) return false
        val upTo = kept.maxOf { it.at }
        for (i in kept.indices) if (!kept[i].read) kept[i] = kept[i].copy(read = true)
        file.append(listOf(fields("r", key, upTo.toString())))
        stale++
        return true
    }

    /** Deletes the messages [ids], which the user no longer wants. */
    fun drop(ids: Collection<String>) = dropCopies(ids.associateWith { null })

    /**
     * Deletes the messages that are copies of what the phone's messages hold: [copies] names
     * each with the id of the message it repeats, which is remembered ([repeated]) so that
     * the same SMS does not stand for a second captured message later.
     */
    fun dropCopies(copies: Map<String, String?>) {
        load()
        if (copies.isEmpty()) return
        val lines = ArrayList<String>()
        for (kept in messages.values) {
            for (m in kept) {
                if (m.id !in copies) continue
                val of = copies[m.id]
                lines += if (of == null) fields("x", m.id.removePrefix(ID_PREFIX)) else fields("x", m.id.removePrefix(ID_PREFIX), of)
                if (of != null) repeated += of
            }
            kept.removeAll { it.id in copies }
        }
        if (lines.isEmpty()) return
        stale += 2 * lines.size
        file.append(lines)
    }

    /** Whether the message [id] of the phone's messages already stood for a captured one that was dropped. */
    fun isRepeated(id: String): Boolean {
        load()
        return id in repeated
    }

    /**
     * Puts back [message] of a backup, in the conversation its [chat][BackupMessage.Sms.chat]
     * names; answers `false` when it is here already or is no captured chat.
     */
    fun restore(message: BackupMessage.Sms): Boolean {
        load()
        val origin = message.chat ?: return false
        val own = message.outgoing
        val known = messages[origin.key].orEmpty().any { it.own == own && it.at == message.date && it.text == message.body }
        if (known) return false
        val lines = ArrayList<String>()
        val number = message.address.takeIf { !origin.group && looksLikeNumber(it) }
        val chat = chats[origin.key] ?: CapturedChat(origin.key, -(chats.size + 1L), origin.title, origin.group, number).also {
            chats[it.key] = it
            lines += lineOf(it)
        }
        val restored = CapturedMessage(
            "$ID_PREFIX${nextMessage++}", chat.key, message.body, message.date, own,
            if (own) null else origin.sender, if (own || origin.group) null else number, read = message.read || own,
        )
        val kept = messages.getOrPut(chat.key) { ArrayList() }
        kept += restored
        kept.sortBy { it.at }
        lines += lineOf(restored)
        file.append(lines)
        return true
    }

    // -----------------------------------------------------------------------------------------
    // The file: a line per thing that happened, its fields apart by tabs
    // -----------------------------------------------------------------------------------------

    private fun load() {
        if (loaded) return
        loaded = true
        val lines = file.read()
        // A mark and a delete speak of the messages before their line. Going through those for each
        // of them made a file of 100,000 messages and 5,000 such lines take eight seconds to read,
        // at every start. So they are kept until the end, or until a line needs them done first:
        // which ids are gone, and for a conversation how many messages each mark saw and up to when.
        val gone = HashSet<String>()
        val marks = HashMap<String, ArrayList<LongArray>>()
        fun settle() {
            for ((key, seen) in marks) {
                val kept = messages[key] ?: continue
                var next = seen.lastIndex
                var any = false
                var upTo = 0L
                for (i in kept.indices.reversed()) {
                    while (next >= 0 && seen[next][0] > i) {
                        upTo = if (any) maxOf(upTo, seen[next][1]) else seen[next][1]
                        any = true
                        next--
                    }
                    if (any && !kept[i].read && kept[i].at <= upTo) kept[i] = kept[i].copy(read = true)
                }
            }
            marks.clear()
            if (gone.isNotEmpty()) for (kept in messages.values) kept.removeAll { it.id in gone }
            gone.clear()
        }
        for (line in lines) {
            val f = line.split('\t').map(::unescape)
            try {
                when (f[0]) {
                    "c" -> {
                        if (f[2] in chats) stale++
                        chats[f[2]] = CapturedChat(f[2], f[1].toLong(), f[5], f[3] == "1", f[4].ifEmpty { null })
                    }
                    "m" -> {
                        val flags = f[4].toInt()
                        val n = f[1].toLong()
                        nextMessage = maxOf(nextMessage, n + 1)
                        // An id that was deleted and is used again: the delete was for the one before.
                        if ("$ID_PREFIX$n" in gone) settle()
                        messages.getOrPut(f[2]) { ArrayList() } += CapturedMessage(
                            "$ID_PREFIX$n", f[2], f[7], f[3].toLong(), own = flags and OWN != 0,
                            sender = f[6].ifEmpty { null }, number = f[5].ifEmpty { null },
                            read = flags and READ != 0, local = flags and LOCAL != 0,
                        )
                    }
                    "r" -> {
                        val upTo = f[2].toLong()
                        val kept = messages[f[1]] ?: continue
                        marks.getOrPut(f[1]) { ArrayList() } += longArrayOf(kept.size.toLong(), upTo)
                        stale++
                    }
                    "x" -> {
                        gone += ID_PREFIX + f[1]
                        f.getOrNull(2)?.let { repeated += it }
                        // Message 0 is none: a line that only carries what it repeated.
                        if (f[1] != "0") stale += 2
                    }
                }
            } catch (e: RuntimeException) {
                // A line cut short when the phone lost power, or one of a later version: the
                // rest is still good.
            }
        }
        settle()
        for (kept in messages.values) kept.sortBy { it.at }
        // A file that a newer app began (another version on its first line) holds lines this one
        // skips; writing it afresh would drop them, so it is only added to (UPDATES-ROADMAP.md,
        // rule 5). Lines of this version are ones a newer app reads too.
        val foreign = lines.isNotEmpty() && lines.first() != HEADER
        if (stale > STALE_LINES && !foreign) {
            stale = 0
            // Only a message of the last days can still meet its copy: the oldest are let go.
            val recent = repeated.toList().takeLast(REPEATED_KEPT)
            repeated.clear()
            repeated += recent
            file.write(
                listOf(HEADER) + chats.values.map(::lineOf) + messages.values.flatMap { it.map(::lineOf) } +
                    recent.map { fields("x", "0", it) },
            )
        } else if (lines.isEmpty()) {
            file.append(listOf(HEADER))
        }
    }

    private fun lineOf(chat: CapturedChat): String =
        fields("c", chat.id.toString(), chat.key, if (chat.group) "1" else "0", chat.number.orEmpty(), chat.title)

    private fun lineOf(m: CapturedMessage): String {
        val flags = (if (m.own) OWN else 0) or (if (m.local) LOCAL else 0) or (if (m.read) READ else 0)
        return fields("m", m.id.removePrefix(ID_PREFIX), m.chat, m.at.toString(), flags.toString(), m.number.orEmpty(), m.sender.orEmpty(), m.text)
    }

    private fun fields(vararg values: String): String = values.joinToString("\t") { escape(it) }

    private fun escape(value: String): String {
        if (value.none { it == '\\' || it == '\t' || it == '\n' || it == '\r' }) return value
        val out = StringBuilder(value.length + 8)
        for (c in value) {
            when (c) {
                '\\' -> out.append("\\\\")
                '\t' -> out.append("\\t")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    private fun unescape(value: String): String {
        if ('\\' !in value) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i++]
            if (c != '\\' || i == value.length) {
                out.append(c)
                continue
            }
            when (val next = value[i++]) {
                't' -> out.append('\t')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                else -> out.append(next)
            }
        }
        return out.toString()
    }

    companion object {
        /** What the ids of captured messages start with, apart from those of the phone's messages. */
        const val ID_PREFIX = "chat:"

        /**
         * How far the time a notification gives the user's own message may lie from the moment
         * kpui handed it over, for the two to be one message.
         */
        const val OWN_WINDOW_MILLIS = 2 * 60_000L

        private const val HEADER = "kpui-chats\t1"
        private const val OWN = 1
        private const val LOCAL = 2
        private const val READ = 4
        private const val STALE_LINES = 400
        private const val REPEATED_KEPT = 200

        /** Whether [text] is a phone number rather than a name: digits, with the signs numbers are written with. */
        fun looksLikeNumber(text: String): Boolean {
            val trimmed = text.trim()
            return trimmed.count { it.isDigit() } >= 3 && trimmed.all { it.isDigit() || it in "+ -/()." }
        }
    }
}
