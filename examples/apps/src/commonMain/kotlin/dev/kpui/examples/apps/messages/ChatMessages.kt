package dev.kpui.examples.apps.messages

import dev.kpui.Subscription
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The phone's messages together with the chats seen in notifications (APPS-ROADMAP.md, S8):
 * what the app shows while it runs beside the phone's own messages app, which keeps RCS on.
 * [inner] holds the SMS and MMS, [capture] the chats; a conversation shows both by time.
 *
 * A captured chat belongs to the thread of the sender's number, or, where the notification
 * names no number, of the one contact that has its title as name. A group, and a sender that
 * matches no thread, is a conversation of its own, below zero in its id and marked as a chat.
 *
 * The system app notifies of SMS too, and those are in the phone's messages already: a
 * captured message that a message of the thread repeats is dropped, when it arrives and again
 * whenever the conversation is read.
 *
 * Sending goes through the notification's reply action while the system app shows one for the
 * conversation ([ChatActions]), and as SMS otherwise. What the chats have no part in (MMS,
 * SIMs, spam, pictures) goes to [inner] as it is.
 */
class ChatMessages(
    private val inner: MessageStore,
    private val capture: ChatCapture,
    private val actions: ChatActions? = null,
    private val now: () -> Long,
) : MessageStore by inner, MessageArchive {
    // One caller at a time works on the capture: the listener, the notifications and the
    // screen come from different threads on a phone.
    private val turn = Mutex()

    // The notifications shown right now, by conversation: whether a reply or "Mark as read"
    // can be pressed.
    private val shown = HashMap<String, ChatNotice>()

    // The notifications whose "Mark as read" was pressed, until they say something new: the
    // screen asks to mark a conversation read more than once while it opens.
    private val readPressed = HashSet<String>()

    // The phone's conversations as last read, to find a chat's thread without asking again.
    @Volatile
    private var threads: List<Conversation>? = null

    // The drafts of the conversations the phone's messages have no thread for.
    private val drafts = HashMap<Long, String>()

    @Volatile
    private var listeners = emptyList<() -> Unit>()

    private fun changed() {
        for (listener in listeners) listener()
    }

    // -----------------------------------------------------------------------------------------
    // What the notifications say
    // -----------------------------------------------------------------------------------------

    /**
     * Keeps what [notice] says. Returns the conversation it belongs to when it brought anything
     * new, for the notification kpui posts; `null` when it only repeated what is known.
     */
    suspend fun take(notice: ChatNotice): Long? {
        var buttons = false
        val thread = turn.withLock {
            val before = shown.put(notice.key, notice)
            buttons = before?.canReply != notice.canReply
            val fresh = capture.take(notice)
            if (fresh.isEmpty()) return@withLock null
            // Read anew: the message may have opened a thread that was not there a moment ago.
            val conversations = inner.conversations().also { threads = it }
            val thread = threadOf(capture.chat(notice.key) ?: return@withLock null, conversations)
            // An SMS the system app notified of is in the phone's messages by now.
            if (thread >= 0) capture.dropCopies(copies(inner.messages(thread), fresh.map { toMessage(it, group = false) }))
            readPressed -= notice.key
            thread
        }
        // Whether the conversation can be answered as chat may change without a new message.
        if (thread != null || buttons) changed()
        return thread
    }

    /**
     * The system app took the notification of conversation [key] away. When it did so itself
     * ([readThere]: the user opened the chat there, or answered), the captured messages count
     * as read. Returns the conversation when anything changed for kpui's own notification.
     */
    suspend fun removed(key: String, readThere: Boolean): Long? {
        val thread = turn.withLock {
            shown.remove(key)
            readPressed -= key
            val chat = capture.chat(key) ?: return@withLock null
            val read = readThere && capture.markRead(key)
            if (readThere || read) threadOf(chat, known()) else null
        }
        changed()
        return thread
    }

    /** Forgets which notifications are shown: the access was taken away, and no action can be pressed. */
    suspend fun disconnected() {
        turn.withLock {
            shown.clear()
            readPressed.clear()
        }
        changed()
    }

    // -----------------------------------------------------------------------------------------
    // The conversations
    // -----------------------------------------------------------------------------------------

    private suspend fun known(): List<Conversation> = threads ?: inner.conversations().also { threads = it }

    // The thread a chat belongs to: the phone's, or its own id below zero.
    private fun threadOf(chat: CapturedChat, conversations: List<Conversation>): Long {
        if (chat.group) return chat.id
        val number = chat.number
        if (number != null) {
            conversations.firstOrNull { !it.group && it.people.size == 1 && sameSender(it.people[0].number, number) }?.let { return it.id }
        }
        // No number, or none that has a thread: the one contact of that name, if there is just one.
        val named = conversations.filter { !it.group && it.people.size == 1 && it.people[0].name.equals(chat.title, ignoreCase = true) }
        return named.singleOrNull()?.id ?: chat.id
    }

    private fun chatsOf(thread: Long, conversations: List<Conversation>): List<CapturedChat> =
        capture.chats().filter { threadOf(it, conversations) == thread }

    override suspend fun conversations(): List<Conversation> {
        val base = inner.conversations()
        threads = base
        return turn.withLock { merged(base) }
    }

    private fun merged(base: List<Conversation>): List<Conversation> {
        val chats = capture.chats()
        if (chats.isEmpty()) return base
        val byThread = chats.groupBy { threadOf(it, base) }
        val out = ArrayList<Conversation>(base.size + chats.size)
        for (conversation in base) {
            val captured = byThread[conversation.id]?.flatMap { capture.messages(it.key) }.orEmpty()
            val last = captured.maxByOrNull { it.at }
            if (last == null) {
                out += conversation
                continue
            }
            val unread = conversation.unread + captured.count { !it.read && !it.own }
            // The phone's thread moves on with a chat that kpui did not see: then it stays
            // without its last words, as before.
            out += if (last.at + LATER_MILLIS >= conversation.at) {
                conversation.copy(snippet = snippetOf(toMessage(last, group = false)), at = maxOf(conversation.at, last.at), unread = unread)
            } else {
                conversation.copy(unread = unread)
            }
        }
        for (chat in chats) {
            if (threadOf(chat, base) >= 0) continue
            val captured = capture.messages(chat.key)
            val last = captured.lastOrNull() ?: continue
            val people = if (chat.group) {
                captured.filter { !it.own && it.sender != null }.distinctBy { it.sender }.map { Person(it.number.orEmpty(), it.sender) }
            } else {
                listOf(Person(chat.number.orEmpty(), chat.title.takeIf { !ChatCapture.looksLikeNumber(it) }, chat.number ?: chat.title))
            }
            out += Conversation(
                chat.id, people, snippetOf(toMessage(last, chat.group)), last.at, captured.count { !it.read && !it.own },
                draft = drafts[chat.id].orEmpty(), chat = ChatInfo(chat.title, chat.group),
            )
        }
        out.sortByDescending { it.at }
        return out
    }

    override suspend fun conversation(id: Long): Conversation? = conversations().firstOrNull { it.id == id }

    // -----------------------------------------------------------------------------------------
    // The messages of one
    // -----------------------------------------------------------------------------------------

    private fun toMessage(m: CapturedMessage, group: Boolean): Message = Message(
        m.id, listOf(MessagePart.Text(m.text)), m.at, outgoing = m.own,
        from = if (group && !m.own) Person(m.number.orEmpty(), m.sender) else null,
        read = m.read || m.own, chat = true,
    )

    override suspend fun messages(id: Long): List<Message> {
        val base = if (id >= 0) inner.messages(id) else emptyList()
        return withCaptured(id, base, Long.MAX_VALUE)
    }

    override suspend fun messagesBefore(id: Long, before: Long): List<Message> {
        val base = if (id >= 0) inner.messagesBefore(id, before) else emptyList()
        return withCaptured(id, base, before)
    }

    // The stored messages [base] with the captured ones of their time, up to [until].
    private suspend fun withCaptured(id: Long, base: List<Message>, until: Long): List<Message> = turn.withLock {
        val chats = chatsOf(id, known())
        if (chats.isEmpty()) return@withLock base
        val captured = chats.flatMap { chat -> capture.messages(chat.key).map { toMessage(it, chat.group) } }.filter { it.at <= until }
        val twice = copies(base, captured)
        if (twice.isNotEmpty()) capture.dropCopies(twice)
        // Older stored messages may follow: captured ones from before these wait for them, or
        // the messages between the two would never be asked for.
        val since = if (base.size >= MESSAGES_PAGE / 2) base.first().at else Long.MIN_VALUE
        (base + captured.filter { it.id !in twice && it.at >= since }).sortedBy { it.at }
    }

    /**
     * The [captured] messages that [stored] ones repeat, each with the id of the stored one:
     * the same words in the same direction within a few minutes. A stored message stands for
     * one captured at most, now or earlier, so that a chat with the words of an SMS stays.
     */
    private fun copies(stored: List<Message>, captured: List<Message>): Map<String, String> {
        if (stored.isEmpty() || captured.isEmpty()) return emptyMap()
        val taken = HashSet<String>()
        val out = HashMap<String, String>()
        for (c in captured) {
            val text = c.text.trim()
            val match = stored.firstOrNull { s ->
                s.id !in taken && s.outgoing == c.outgoing && kotlin.math.abs(s.at - c.at) <= COPY_WINDOW_MILLIS &&
                    s.text.trim() == text && !capture.isRepeated(s.id)
            } ?: continue
            taken += match.id
            out[c.id] = match.id
        }
        return out
    }

    override suspend fun markRead(id: Long) {
        if (id >= 0) inner.markRead(id)
        val changed = turn.withLock {
            var any = false
            for (chat in chatsOf(id, known())) {
                if (capture.markRead(chat.key)) any = true
                // The system app marks its own copy, SMS of the phone's messages included, and
                // takes its notification away.
                if (shown[chat.key]?.canMarkRead == true && readPressed.add(chat.key)) actions?.markRead(chat.key)
            }
            any
        }
        if (changed) changed()
    }

    override suspend fun sendsChat(thread: Long): Boolean {
        if (actions == null) return false
        return turn.withLock { chatsOf(thread, known()).any { shown[it.key]?.canReply == true } }
    }

    /**
     * Sends [text]: through the reply action of the conversation's notification where the
     * system app shows one, which makes it a chat message, and as SMS to [to] otherwise. It
     * throws when neither is possible: a group, or a sender without a number, whose
     * notification is gone.
     */
    override suspend fun send(thread: Long, to: String, text: String) {
        val replied = turn.withLock {
            val chat = chatsOf(thread, known()).firstOrNull { shown[it.key]?.canReply == true } ?: return@withLock false
            if (actions?.reply(chat.key, text) != true) return@withLock false
            // It is on its way: what cannot be written down of it now is no reason to send it again.
            afterSending { capture.sent(chat.key, text, now()) }
            if (thread < 0) drafts.remove(thread)
            true
        }
        if (replied) {
            afterSending { if (thread >= 0 && inner.draft(thread).isNotEmpty()) inner.saveDraft(thread, "") }
            changed()
            return
        }
        check(to.isNotBlank()) { "The notification of this chat is gone, and it has no number for an SMS." }
        if (thread >= 0) {
            inner.send(thread, to, text)
        } else {
            drafts.remove(thread)
            inner.send(inner.conversationWith(to).id, to, text)
        }
    }

    private inline fun afterSending(work: () -> Unit) = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
    }

    override suspend fun delete(id: String) {
        if (!id.startsWith(ChatCapture.ID_PREFIX)) return inner.delete(id)
        turn.withLock { capture.drop(listOf(id)) }
        changed()
    }

    override suspend fun draft(thread: Long): String = if (thread >= 0) inner.draft(thread) else turn.withLock { drafts[thread].orEmpty() }

    override suspend fun saveDraft(thread: Long, text: String) {
        if (thread >= 0) return inner.saveDraft(thread, text)
        turn.withLock { if (text.isEmpty()) drafts.remove(thread) else drafts[thread] = text }
        changed()
    }

    override suspend fun search(query: String, limit: Int): List<MessageHit> {
        val wanted = query.trim()
        if (wanted.isEmpty()) return emptyList()
        val stored = inner.search(query, limit)
        val captured = turn.withLock {
            val conversations = known()
            capture.chats().flatMap { chat ->
                val thread = threadOf(chat, conversations)
                capture.messages(chat.key).filter { it.text.contains(wanted, ignoreCase = true) }
                    .map { MessageHit(thread, it.id, it.text, it.at, it.own) }
            }
        }
        if (captured.isEmpty()) return stored
        return (stored + captured).sortedByDescending { it.at }.take(limit)
    }

    // Everything else (MMS, SIMs, spam, pictures) is the phone's messages' own, handed on as it is.

    override fun observe(onChange: () -> Unit): Subscription {
        // The phone's conversations are read again before a chat is matched to one of them.
        val forget = { threads = null; onChange() }
        val below = inner.observe(forget)
        listeners = listeners + onChange
        return Subscription {
            listeners = listeners - onChange
            below.cancel()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Backup and restore (S7): the captured chats go along, as no other copy of them exists
    // -----------------------------------------------------------------------------------------

    private val archive: MessageArchive? get() = inner as? MessageArchive

    override suspend fun backupCount(): Int = (archive?.backupCount() ?: 0) + turn.withLock { capture.count() }

    override suspend fun backUp(each: (Conversation, BackupMessage) -> Unit) {
        val base = inner.conversations()
        threads = base
        val (all, byThread) = turn.withLock {
            val all = merged(base)
            all to capture.chats().groupBy { threadOf(it, base) }.mapValues { (_, chats) ->
                chats.flatMap { chat -> capture.messages(chat.key).map { chat to it } }.sortedBy { it.second.at }
            }
        }
        // A thread's chats follow its SMS and MMS, under the same conversation.
        val written = HashSet<Long>()
        fun chatsOf(conversation: Conversation) {
            if (!written.add(conversation.id)) return
            for ((chat, m) in byThread[conversation.id].orEmpty()) {
                each(
                    conversation,
                    BackupMessage.Sms(
                        address = chat.number ?: m.number ?: chat.title, body = m.text, date = m.at,
                        type = if (m.own) SmsBox.SENT else SmsBox.INBOX, read = m.read, contactName = chat.title,
                        chat = BackupChat(chat.key, chat.title, chat.group, m.sender),
                    ),
                )
            }
        }
        var current: Conversation? = null
        archive?.backUp { conversation, message ->
            if (current?.id != conversation.id) {
                current?.let(::chatsOf)
                current = conversation
            }
            each(conversation, message)
        }
        current?.let(::chatsOf)
        for (conversation in all) if (conversation.id in byThread) chatsOf(conversation)
    }

    override suspend fun restore(read: (keep: (BackupMessage) -> Boolean) -> Unit): Int {
        val chats = ArrayList<BackupMessage.Sms>()
        val below = archive
        val stored = if (below != null) {
            below.restore { keep ->
                read { message -> if (message is BackupMessage.Sms && message.chat != null) chats.add(message) else keep(message) }
            }
        } else {
            read { message -> message is BackupMessage.Sms && message.chat != null && chats.add(message) }
            0
        }
        val restored = turn.withLock { chats.count { capture.restore(it) } }
        if (restored > 0) changed()
        return stored + restored
    }

    private companion object {
        /** How far apart an SMS of the phone's messages and its copy from a notification may lie. */
        const val COPY_WINDOW_MILLIS = 3 * 60_000L

        /** A captured message this close to the thread's own time is its latest. */
        const val LATER_MILLIS = 60_000L
    }
}

/**
 * What the app does when the phone's own messages app posts, updates or takes away a chat
 * notification (S8): keep what it says in [store], then show kpui's own notification for the
 * conversation, as for an SMS that arrives ([MessageArrival]). The system app's notification
 * stays: a message shown twice is better than one missed.
 */
class ChatArrival(private val store: ChatMessages, private val notifier: MessageNotifier?) {
    /** A chat notification was posted or changed. */
    suspend fun posted(notice: ChatNotice) {
        val thread = store.take(notice) ?: return
        notifier?.update(thread)
    }

    /** The chat notification of conversation [key] went away; [readThere] when the system app took it away itself. */
    suspend fun removed(key: String, readThere: Boolean) {
        val thread = store.removed(key, readThere) ?: return
        notifier?.update(thread)
    }
}
