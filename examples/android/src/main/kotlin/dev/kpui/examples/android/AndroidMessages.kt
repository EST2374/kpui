package dev.kpui.examples.android

import android.content.ContentValues
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.util.Log
import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.Subscription
import dev.kpui.android.ContentImage
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.BackupMessage
import dev.kpui.examples.apps.messages.Conversation
import dev.kpui.examples.apps.messages.Delivery
import dev.kpui.examples.apps.messages.Fetch
import dev.kpui.examples.apps.messages.IncomingSms
import dev.kpui.examples.apps.messages.MESSAGES_PAGE
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessageArchive
import dev.kpui.examples.apps.messages.MessageHit
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessageStore
import dev.kpui.examples.apps.messages.MmsDeliveryReport
import dev.kpui.examples.apps.messages.MmsNotice
import dev.kpui.examples.apps.messages.MmsPdu
import dev.kpui.examples.apps.messages.Person
import dev.kpui.examples.apps.messages.Sim
import dev.kpui.examples.apps.messages.conversationTime
import dev.kpui.examples.apps.messages.mayMove
import dev.kpui.examples.apps.messages.simFor
import dev.kpui.examples.apps.messages.snippetOf
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * The phone's SMS and MMS from `Telephony` (needs `READ_SMS`): the conversations from the
 * threads table, each person's name and photo from [contacts], and a conversation's messages,
 * SMS and MMS merged by time. RCS chats are not in these providers.
 *
 * Writing (S2) works only while kpui is the default SMS app; Android drops the writes of any
 * other app without an error.
 */
class AndroidMessages(context: Context, private val contacts: AndroidContacts) : MessageStore, MessageArchive {
    private val app = context.applicationContext
    private val resolver = app.contentResolver

    // The contact of each address, looked up once, "none" included.
    private class Known(val contact: Contact?)
    private val people = ConcurrentHashMap<String, Known>()

    // How fetching each announced MMS goes, by its row (S4). Only this process fetches, so the
    // state lives here; after a restart an unfinished fetch shows as waiting for a tap.
    private val fetches = ConcurrentHashMap<Long, Fetch>()

    // How long the sound of each MMS part runs, by its row: read from the file once.
    private val durations = ConcurrentHashMap<Long, Long>()

    // The sent MMS the network reported as delivered (S4), by their row. The tables keep no
    // delivery state, so it lives in the app's own settings, across starts of the process.
    // Reports arrive on the receivers' threads while the messages are read on others: the set
    // is never changed, only replaced under the lock.
    @Volatile
    private var delivered: Set<String>
    private val deliveredLock = Any()
    private val settings = app.getSharedPreferences("messages", Context.MODE_PRIVATE)

    init {
        delivered = settings.getStringSet(DELIVERED, null)?.toHashSet().orEmpty()
    }

    // Who hears of changes that are not in the tables (a fetch starting or failing).
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    private fun changed() {
        main.post { for (listener in listeners) listener() }
    }

    override suspend fun conversations(): List<Conversation> = withContext(Dispatchers.IO) {
        val addresses = HashMap<Long, String>()
        resolver.query(CANONICAL, arrayOf("_id", "address"), null, null, null)?.use { c ->
            while (c.moveToNext()) addresses[c.getLong(0)] = c.getString(1).orEmpty()
        }
        val unread = HashMap<Long, Int>()
        fun countUnread(uri: Uri, selection: String) {
            resolver.query(uri, arrayOf("thread_id"), selection, null, null)?.use { c ->
                while (c.moveToNext()) unread.merge(c.getLong(0), 1, Int::plus)
            }
        }
        countUnread(Telephony.Sms.CONTENT_URI, "read = 0")
        countUnread(Telephony.Mms.CONTENT_URI, "read = 0 AND msg_box = ${Telephony.Mms.MESSAGE_BOX_INBOX}")

        val drafts = HashMap<Long, String>()
        resolver.query(Telephony.Sms.Draft.CONTENT_URI, arrayOf("thread_id", "body"), null, null, "date ASC")?.use { c ->
            while (c.moveToNext()) drafts[c.getLong(0)] = c.getString(1).orEmpty()
        }

        val newest = newestMessages()
        val restored = marks(RESTORED)
        val out = ArrayList<Conversation>()
        val projection = arrayOf("_id", "date", "recipient_ids", "snippet", "has_attachment", "message_count")
        resolver.query(THREADS, projection, null, null, "date DESC")?.use { c ->
            while (c.moveToNext()) {
                // Threads that lost their last message stay in the table, empty.
                if (c.getInt(5) == 0) continue
                val id = c.getLong(0)
                val who = c.getString(2).orEmpty().split(' ').mapNotNull { it.toLongOrNull()?.let(addresses::get) }
                    .filter { it.isNotEmpty() }
                    .map { person(it) }
                val last = newest[id]
                val snippetOfThread = c.getString(3).orEmpty()
                val at = conversationTime(c.getLong(1), last?.at, snippetOfThread, restored[id])
                // The thread's snippet is of the row written last, which after a restore, or with a
                // draft, need not be the newest message. Where that message is here, it has the word.
                val words = if (last != null && at == last.at) last.words else snippetOfThread
                // An MMS's snippet is its subject, which most have none of: say what it carries.
                val snippet = words.replace('\n', ' ').ifBlank {
                    mmsSnippet(id) ?: if (c.getInt(4) != 0) "Attachment" else ""
                }
                val photo = if (who.size == 1) contactOf(who.first().number)?.photo else null
                out += Conversation(id, who, snippet, at, unread[id] ?: 0, photo, drafts[id].orEmpty())
            }
        }
        out.sortByDescending { it.at }
        out
    }

    // A conversation's newest message: when it came, and its text, or its subject for an MMS.
    private class Newest(val at: Long, val words: String)

    /**
     * The newest message of every conversation, SMS or MMS, drafts left out. The provider picks
     * them in one query, one row for each conversation, so the messages themselves are not read.
     */
    private fun newestMessages(): Map<Long, Newest> = try {
        val out = HashMap<Long, Newest>()
        resolver.query(NEWEST, arrayOf("thread_id", "normalized_date", "body", "sub"), null, null, null)?.use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = Newest(c.getLong(1), c.getString(2) ?: c.getString(3).orEmpty())
        }
        out
    } catch (e: RuntimeException) {
        // Makers change this provider. Without the answer the threads' own dates have to do.
        Log.w("kpui-messages", "The phone does not say which messages are the newest", e)
        emptyMap()
    }

    override suspend fun messages(id: Long): List<Message> = messagesBefore(id, Long.MAX_VALUE)

    override suspend fun messagesBefore(id: Long, before: Long): List<Message> = withContext(Dispatchers.IO) {
        val out = ArrayList<Message>()
        val sms = arrayOf("_id", "body", "date", "type", "status", "read", Telephony.Sms.SUBSCRIPTION_ID)
        resolver.query(Telephony.Sms.CONTENT_URI, sms, "thread_id = ? AND date <= ?", arrayOf(id.toString(), before.toString()), "date DESC LIMIT $MESSAGES_PAGE")?.use { c ->
            while (c.moveToNext()) {
                val type = c.getInt(3)
                if (type == Telephony.Sms.MESSAGE_TYPE_DRAFT) continue
                val outgoing = type != Telephony.Sms.MESSAGE_TYPE_INBOX
                val delivery = when {
                    // Failed to send, or the network reported that it will not arrive.
                    type == Telephony.Sms.MESSAGE_TYPE_FAILED || c.getInt(4) >= Telephony.Sms.STATUS_FAILED -> Delivery.Failed
                    type == Telephony.Sms.MESSAGE_TYPE_OUTBOX || type == Telephony.Sms.MESSAGE_TYPE_QUEUED -> Delivery.Sending
                    c.getInt(4) == Telephony.Sms.STATUS_COMPLETE -> Delivery.Delivered
                    else -> Delivery.Sent
                }
                out += Message(
                    "sms-${c.getLong(0)}", listOf(MessagePart.Text(c.getString(1).orEmpty())), c.getLong(2), outgoing,
                    delivery = delivery, read = outgoing || c.getInt(5) != 0, sim = simIn(c, 6),
                )
            }
        }
        out += mms(id, before)
        out.sortBy { it.at }
        if (out.size > MESSAGES_PAGE) out.subList(out.size - MESSAGES_PAGE, out.size).toList() else out
    }

    private suspend fun mms(thread: Long, before: Long): List<Message> {
        val subjects = HashMap<Long, String>()
        class Found(val id: Long, val at: Long, val box: Int, val read: Boolean, val notice: MessagePart.NotFetched?, val sim: Int?)
        val found = ArrayList<Found>()
        val projection = arrayOf("_id", "date", "msg_box", "read", "m_type", "m_size", "exp", "sub", Telephony.Mms.SUBSCRIPTION_ID)
        // Messages only: delivery and read reports have rows of their own, which show nothing.
        val types = "$M_SEND_REQ, $M_NOTIFICATION_IND, $M_RETRIEVE_CONF"
        val where = "thread_id = ? AND m_type IN ($types) AND date <= ?"
        resolver.query(Telephony.Mms.CONTENT_URI, projection, where, arrayOf(thread.toString(), (before / 1000).toString()), "date DESC LIMIT $MESSAGES_PAGE")?.use { c ->
            while (c.moveToNext()) {
                // An announcement that is not fetched yet has no parts, only its size and expiry.
                val notice = if (c.getInt(4) == M_NOTIFICATION_IND) {
                    MessagePart.NotFetched(c.getLong(5), c.getLong(6) * 1000, fetches[c.getLong(0)] ?: Fetch.Waiting)
                } else {
                    null
                }
                // An MMS's date is in seconds, an SMS's in milliseconds.
                found += Found(c.getLong(0), c.getLong(1) * 1000, c.getInt(2), c.getInt(3) != 0, notice, simIn(c, 8))
                if (notice != null) c.getString(7)?.takeIf { it.isNotBlank() }?.let { subjects[c.getLong(0)] = it }
            }
        }
        if (found.isEmpty()) return emptyList()
        val parts = HashMap<Long, MutableList<MessagePart>>()
        val ids = found.joinToString(",") { it.id.toString() }
        resolver.query(MMS_PARTS, arrayOf("_id", "mid", "ct", "text", "name", "cl"), "mid IN ($ids)", null, "seq")?.use { c ->
            while (c.moveToNext()) {
                val type = c.getString(2).orEmpty().lowercase()
                val part = when {
                    // The layout of the slides, not content.
                    type == "application/smil" -> null
                    type.startsWith("text/plain") -> MessagePart.Text(c.getString(3) ?: readText(c.getLong(0)))
                    type.startsWith("image/") -> MessagePart.Picture("part:${c.getLong(0)}", mayMove = mayMove(type))
                    type.startsWith("video/") -> MessagePart.Video("part:${c.getLong(0)}", c.getString(4) ?: c.getString(5).orEmpty(), durationOf(c.getLong(0)))
                    type.startsWith("audio/") -> MessagePart.Audio("part:${c.getLong(0)}", c.getString(4) ?: c.getString(5).orEmpty(), durationOf(c.getLong(0)))
                    else -> MessagePart.File(kindOf(type), c.getString(4) ?: c.getString(5).orEmpty())
                }
                if (part != null) parts.getOrPut(c.getLong(1)) { ArrayList() } += part
            }
        }
        return found.map { mms ->
            val outgoing = mms.box != Telephony.Mms.MESSAGE_BOX_INBOX
            val delivery = when {
                mms.box == Telephony.Mms.MESSAGE_BOX_FAILED -> Delivery.Failed
                mms.box == Telephony.Mms.MESSAGE_BOX_OUTBOX -> Delivery.Sending
                // The network said the other phone has it (M-Delivery.ind), which the tables
                // keep nowhere: it is remembered here.
                mms.box == Telephony.Mms.MESSAGE_BOX_SENT && delivered.contains(mms.id.toString()) -> Delivery.Delivered
                else -> Delivery.Sent
            }
            val content = mms.notice?.let { listOfNotNull(subjects[mms.id]?.let { MessagePart.Text(it) }, it) } ?: parts[mms.id].orEmpty()
            Message(
                "mms-${mms.id}", content, mms.at, outgoing, mms = true, delivery = delivery,
                from = if (outgoing) null else sender(mms.id), read = outgoing || mms.read, sim = mms.sim,
            )
        }
    }

    /**
     * What the list shows of conversation [thread] when its last message is an MMS: the text it
     * carries, or that it is a picture; `null` when the last message is no MMS.
     */
    private fun mmsSnippet(thread: Long): String? {
        val types = "$M_SEND_REQ, $M_NOTIFICATION_IND, $M_RETRIEVE_CONF"
        val (id, outgoing, type) = resolver.query(
            Telephony.Mms.CONTENT_URI, arrayOf("_id", "msg_box", "m_type"),
            "thread_id = ? AND m_type IN ($types)", arrayOf(thread.toString()), "date DESC LIMIT 1",
        )?.use { c ->
            if (c.moveToFirst()) Triple(c.getLong(0), c.getInt(1) != Telephony.Mms.MESSAGE_BOX_INBOX, c.getInt(2)) else null
        } ?: return null
        val parts = ArrayList<MessagePart>()
        if (type == M_NOTIFICATION_IND) {
            parts += MessagePart.NotFetched()
        } else {
            resolver.query(MMS_PARTS, arrayOf("ct", "text"), "mid = ?", arrayOf(id.toString()), "seq")?.use { c ->
                while (c.moveToNext()) {
                    val ct = c.getString(0).orEmpty().lowercase()
                    when {
                        ct.startsWith("text/plain") -> parts += MessagePart.Text(c.getString(1).orEmpty())
                        ct.startsWith("image/") -> parts += MessagePart.Picture("")
                        ct.startsWith("video/") -> parts += MessagePart.Video("")
                        ct.startsWith("audio/") -> parts += MessagePart.Audio("")
                        ct != "application/smil" -> parts += MessagePart.File(kindOf(ct))
                    }
                }
            }
        }
        return snippetOf(Message("", parts, 0, outgoing, mms = true))
    }

    /**
     * How long the sound in MMS part [part] runs, in milliseconds, for its bubble before it
     * plays; 0 where the file does not say. A part never changes, so each is read once.
     */
    private fun durationOf(part: Long): Long = durations.getOrPut(part) {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            retriever.setDataSource(app, Uri.parse("content://mms/part/$part"))
            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: RuntimeException) {
            0L
        } finally {
            retriever.release()
        }
    }

    /** The sender of an incoming MMS: its address of type "from". */
    private suspend fun sender(mms: Long): Person? {
        val uri = Uri.parse("content://mms/$mms/addr")
        val address = resolver.query(uri, arrayOf("address"), "type = $PDU_FROM", null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
        return address?.takeIf { it.isNotEmpty() }?.let { person(it) }
    }

    private fun readText(part: Long): String = try {
        resolver.openInputStream(Uri.parse("content://mms/part/$part"))?.use { it.readBytes().decodeToString() }.orEmpty()
    } catch (e: Exception) {
        ""
    }

    override suspend fun picture(key: String, maxSide: Int): Image? = withContext(Dispatchers.IO) {
        // A part of a stored MMS, or a picture or video the user picked to send (its own URI).
        val uri = uriOf(key)
        try {
            if (kindOf(uri)?.startsWith("video/") == true) return@withContext frameOf(uri, maxSide)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                ?.let { Image(it.width, it.height, it) }
        } catch (e: Exception) {
            // A part that went away or that the decoder cannot read: the placeholder stays.
            null
        }
    }

    override fun movingPicture(key: String): ImageRequest = ContentImage(app, uriOf(key))

    private fun uriOf(key: String): Uri =
        if (key.startsWith("part:")) Uri.parse("content://mms/part/" + key.removePrefix("part:")) else Uri.parse(key)

    /** The content type of [uri]: a part's own, or what the store says of a picked one. */
    private fun kindOf(uri: Uri): String? {
        if (uri.host == "mms" && uri.path?.startsWith("/part/") == true) {
            resolver.query(uri, arrayOf("ct"), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0)
            }
            return null
        }
        return resolver.getType(uri)
    }

    /** A frame of the video at [uri], its longer side at most [maxSide] pixels. */
    private fun frameOf(uri: Uri, maxSide: Int): Image? {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(app, uri)
            val frame = retriever.getFrameAtTime(0) ?: return null
            val longer = maxOf(frame.width, frame.height)
            val bitmap = if (longer > maxSide) {
                val scale = maxSide.toFloat() / longer
                Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true)
            } else {
                frame
            }
            Image(bitmap.width, bitmap.height, bitmap)
        } catch (e: RuntimeException) {
            null
        } finally {
            retriever.release()
        }
    }

    override suspend fun conversationWith(address: String): Conversation = withContext(Dispatchers.IO) {
        val id = Telephony.Threads.getOrCreateThreadId(app, address)
        conversations().firstOrNull { it.id == id }
            ?: Conversation(id, listOf(person(address)), "", 0L, photo = contactOf(address)?.photo)
    }

    override suspend fun storeIncoming(sms: IncomingSms, receivedAt: Long): Long = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, sms.from)
            put(Telephony.Sms.BODY, sms.body)
            put(Telephony.Sms.DATE, receivedAt)
            put(Telephony.Sms.DATE_SENT, sms.sentAt)
            put(Telephony.Sms.READ, 0)
            put(Telephony.Sms.SEEN, 0)
            if (sms.subscription >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, sms.subscription)
        }
        val uri = resolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
            ?: error("The SMS provider did not store the message (is kpui the default SMS app?)")
        threadOfRow(uri) ?: Telephony.Threads.getOrCreateThreadId(app, sms.from)
    }

    override suspend fun storeMmsNotice(notice: MmsNotice, receivedAt: Long): Long = withContext(Dispatchers.IO) {
        val thread = Telephony.Threads.getOrCreateThreadId(app, notice.from.ifEmpty { "Unknown" })
        val values = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, thread)
            put(Telephony.Mms.DATE, receivedAt / 1000)
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_INBOX)
            put(Telephony.Mms.MESSAGE_TYPE, M_NOTIFICATION_IND)
            put(Telephony.Mms.READ, 0)
            put(Telephony.Mms.SEEN, 0)
            put(Telephony.Mms.CONTENT_LOCATION, notice.contentLocation)
            put(Telephony.Mms.TRANSACTION_ID, notice.transactionId)
            put(Telephony.Mms.MESSAGE_SIZE, notice.size)
            put(Telephony.Mms.EXPIRY, notice.expiresAt(receivedAt) / 1000)
            put(Telephony.Mms.MESSAGE_CLASS, notice.messageClass)
            if (notice.version > 0) put(Telephony.Mms.MMS_VERSION, notice.version)
            notice.subject?.let {
                put(Telephony.Mms.SUBJECT, it)
                put(Telephony.Mms.SUBJECT_CHARSET, UTF_8)
            }
        }
        val uri = resolver.insert(Telephony.Mms.Inbox.CONTENT_URI, values)
            ?: error("The MMS provider did not store the notice (is kpui the default SMS app?)")
        if (notice.from.isNotEmpty()) {
            val address = ContentValues().apply {
                put(Telephony.Mms.Addr.ADDRESS, notice.from)
                put(Telephony.Mms.Addr.TYPE, PDU_FROM)
                put(Telephony.Mms.Addr.CHARSET, UTF_8)
            }
            resolver.insert(Uri.parse("content://mms/${uri.lastPathSegment}/addr"), address)
        }
        // A new message is fetched at once, as every messages app does.
        uri.lastPathSegment?.toLongOrNull()?.let { startFetch(it, notice.contentLocation) }
        thread
    }

    override suspend fun sendMms(thread: Long, to: List<String>, text: String, attachments: List<Attachment>): List<Attachment> =
        withContext(Dispatchers.IO) {
            val leftOut = MmsTransport.send(app, thread, to, text, attachments, simOf(thread) ?: -1)
            // Nothing went: the draft stays where the composer gets it back.
            if (leftOut.isEmpty()) forgetDraft(thread)
            leftOut
        }

    override val mmsMaxBytes: Int get() = MmsTransport.maxBytes(app)

    override suspend fun fetch(id: String) {
        val row = id.removePrefix("mms-").toLongOrNull()?.takeIf { id.startsWith("mms-") } ?: return
        withContext(Dispatchers.IO) {
            val uri = Uri.withAppendedPath(Telephony.Mms.CONTENT_URI, row.toString())
            val location = resolver.query(uri, arrayOf("ct_l", "m_type"), null, null, null)?.use { c ->
                if (c.moveToFirst() && c.getInt(1) == M_NOTIFICATION_IND) c.getString(0) else null
            }
            if (location.isNullOrEmpty()) return@withContext
            startFetch(row, location)
        }
    }

    private fun startFetch(row: Long, location: String) {
        if (fetches[row] == Fetch.Fetching) return
        fetches[row] = Fetch.Fetching
        changed()
        if (!MmsTransport.fetch(app, row, location)) {
            fetches[row] = Fetch.Failed
            changed()
        }
    }

    /**
     * What fetching the MMS announced in [row] brought: the PDU the network handed over, or
     * `null` when it failed. Stores the message and returns the conversations that changed.
     */
    suspend fun fetched(row: Long, pdu: ByteArray?): List<Long> = withContext(Dispatchers.IO) {
        val message = pdu?.let { MmsPdu.parseRetrieved(it) }?.takeIf { it.retrieved }
        val threads = message?.let { MmsTransport.store(app, row, it) }
        if (threads == null) {
            fetches[row] = Fetch.Failed
        } else {
            fetches.remove(row)
        }
        changed()
        threads.orEmpty()
    }

    /**
     * A WAP push that is not an announcement: the network's report on a message this phone
     * sent (`M-Delivery.ind`, S4). It says the other phone has the message, which the bubble
     * shows as delivered; nothing the tables keep says it, so it is remembered here.
     */
    suspend fun deliveryReport(pdu: ByteArray) = withContext(Dispatchers.IO) {
        val report = MmsDeliveryReport.parse(pdu)?.takeIf { it.retrieved } ?: return@withContext
        val rows = resolver.query(
            Telephony.Mms.CONTENT_URI, arrayOf("_id"),
            "m_id = ? AND msg_box = ${Telephony.Mms.MESSAGE_BOX_SENT}", arrayOf(report.messageId), null,
        )?.use { c ->
            val out = ArrayList<String>()
            while (c.moveToNext()) out += c.getLong(0).toString()
            out
        } ?: return@withContext
        if (rows.isEmpty()) return@withContext
        synchronized(deliveredLock) {
            var next = delivered + rows
            // The list holds what came: the oldest go when it grows past a screen of history's worth.
            if (next.size > DELIVERED_KEPT) next = next.sortedBy { it.toLongOrNull() ?: 0L }.takeLast(DELIVERED_KEPT).toSet()
            delivered = next
            // A copy of its own: the settings keep the set they are given and write it later.
            settings.edit().putStringSet(DELIVERED, HashSet(next)).apply()
        }
        changed()
    }

    override suspend fun markRead(id: Long) {
        withContext(Dispatchers.IO) {
            val read = ContentValues().apply {
                put("read", 1)
                put("seen", 1)
            }
            val where = "thread_id = ? AND (read = 0 OR seen = 0)"
            resolver.update(Telephony.Sms.CONTENT_URI, read, where, arrayOf(id.toString()))
            resolver.update(Telephony.Mms.CONTENT_URI, read, where, arrayOf(id.toString()))
        }
    }

    override suspend fun send(thread: Long, to: String, text: String) {
        withContext(Dispatchers.IO) {
            SmsSending.send(app, to, text, simOf(thread) ?: -1)
            forgetDraft(thread)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Two SIMs (S6)
    // -----------------------------------------------------------------------------------------

    override suspend fun sims(): List<Sim> = withContext(Dispatchers.IO) { AndroidSims.list(app) }

    override suspend fun simOf(thread: Long): Int? = withContext(Dispatchers.IO) {
        val sims = AndroidSims.list(app)
        if (sims.size < 2) return@withContext null
        val chosen = settings.getInt(SIM_PREFIX + thread, -1).takeIf { it >= 0 }
        simFor(thread, sims, if (chosen != null) mapOf(thread to chosen) else emptyMap(), receivedOn(thread))
    }

    override suspend fun chooseSim(thread: Long, sim: Int) {
        withContext(Dispatchers.IO) { settings.edit().putInt(SIM_PREFIX + thread, sim).apply() }
    }

    // -----------------------------------------------------------------------------------------
    // Spam (S6): the app's own mark, as the provider has no column for it
    // -----------------------------------------------------------------------------------------

    private val spamLock = Any()
    private val archiveLock = Any()

    override suspend fun spam(): Set<Long> = withContext(Dispatchers.IO) {
        settings.getStringSet(SPAM, null).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()
    }

    override suspend fun markSpam(thread: Long, spam: Boolean) {
        withContext(Dispatchers.IO) {
            synchronized(spamLock) {
                val now = settings.getStringSet(SPAM, null).orEmpty()
                val next = if (spam) now + thread.toString() else now - thread.toString()
                // A copy of its own: the settings keep the set they are given and write it later.
                settings.edit().putStringSet(SPAM, HashSet(next)).apply()
            }
        }
        changed()
    }

    // -----------------------------------------------------------------------------------------
    // Archived (S1): the app's own mark, as "<thread>:<time of its latest message>"; the
    // phone's messages are not touched
    // -----------------------------------------------------------------------------------------

    override suspend fun archived(): Map<Long, Long> = withContext(Dispatchers.IO) {
        marks(ARCHIVED)
    }

    // The times kept for conversations under [key], by their thread.
    private fun marks(key: String): Map<Long, Long> = settings.getStringSet(key, null).orEmpty().mapNotNull { entry ->
        val thread = entry.substringBefore(':').toLongOrNull()
        val at = entry.substringAfter(':', "").toLongOrNull()
        if (thread == null || at == null) null else thread to at
    }.toMap()

    override suspend fun markArchived(thread: Long, at: Long?) {
        withContext(Dispatchers.IO) {
            synchronized(archiveLock) {
                val others = settings.getStringSet(ARCHIVED, null).orEmpty().filter { it.substringBefore(':') != thread.toString() }
                val next = if (at != null) others + "$thread:$at" else others
                // A copy of its own: the settings keep the set they are given and write it later.
                settings.edit().putStringSet(ARCHIVED, HashSet(next)).apply()
            }
        }
        changed()
    }

    // The subscription in column [index], or null for none (-1, or a provider that left it empty).
    private fun simIn(c: android.database.Cursor, index: Int): Int? =
        if (c.isNull(index)) null else c.getInt(index).takeIf { it >= 0 }

    // The SIM the latest message that came into [thread] arrived on, SMS or MMS: where the
    // other side writes to, which is where they expect the answer from.
    private fun receivedOn(thread: Long): Int? {
        fun latest(uri: Uri, box: String, dateScale: Long): Pair<Long, Int>? = try {
            resolver.query(
                uri, arrayOf("date", "sub_id"), "thread_id = ? AND $box AND sub_id >= 0", arrayOf(thread.toString()), "date DESC",
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) * dateScale to c.getInt(1) else null }
        } catch (e: IllegalArgumentException) {
            // A provider without the column: one SIM only.
            null
        }
        val sms = latest(Telephony.Sms.CONTENT_URI, "type = ${Telephony.Sms.MESSAGE_TYPE_INBOX}", 1)
        val mms = latest(Telephony.Mms.CONTENT_URI, "msg_box = ${Telephony.Mms.MESSAGE_BOX_INBOX}", 1000)
        return listOfNotNull(sms, mms).maxByOrNull { it.first }?.second
    }

    override suspend fun retry(id: String) {
        if (id.startsWith("mms-")) {
            val mms = id.removePrefix("mms-").toLongOrNull() ?: return
            withContext(Dispatchers.IO) { MmsTransport.retry(app, Uri.withAppendedPath(Telephony.Mms.CONTENT_URI, mms.toString())) }
            return
        }
        val row = id.removePrefix("sms-").toLongOrNull()?.takeIf { id.startsWith("sms-") } ?: return
        withContext(Dispatchers.IO) { SmsSending.retry(app, Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, row.toString())) }
    }

    override suspend fun delete(id: String) {
        val uri = when {
            id.startsWith("sms-") -> Telephony.Sms.CONTENT_URI
            id.startsWith("mms-") -> Telephony.Mms.CONTENT_URI
            else -> return
        }
        val row = id.substringAfter('-').toLongOrNull() ?: return
        withContext(Dispatchers.IO) { resolver.delete(Uri.withAppendedPath(uri, row.toString()), null, null) }
    }

    override suspend fun draft(thread: Long): String = withContext(Dispatchers.IO) {
        resolver.query(Telephony.Sms.Draft.CONTENT_URI, arrayOf(Telephony.Sms.BODY), "thread_id = ?", arrayOf(thread.toString()), "date DESC")
            ?.use { c -> if (c.moveToFirst()) c.getString(0).orEmpty() else "" }.orEmpty()
    }

    override suspend fun saveDraft(thread: Long, text: String) {
        withContext(Dispatchers.IO) {
            deleteDraft(thread)
            if (text.isNotEmpty()) {
                val values = ContentValues().apply {
                    put(Telephony.Sms.THREAD_ID, thread)
                    put(Telephony.Sms.BODY, text)
                    put(Telephony.Sms.DATE, System.currentTimeMillis())
                    put(Telephony.Sms.READ, 1)
                    put(Telephony.Sms.SEEN, 1)
                }
                resolver.insert(Telephony.Sms.Draft.CONTENT_URI, values)
            }
        }
    }

    // After sending: the message is on its way, and a draft that stays is no reason to say otherwise.
    private fun forgetDraft(thread: Long) = try {
        deleteDraft(thread)
    } catch (e: RuntimeException) {
        Log.w("kpui-messages", "Could not delete the draft of a sent message", e)
        Unit
    }

    private fun deleteDraft(thread: Long) {
        resolver.delete(Telephony.Sms.CONTENT_URI, "thread_id = ? AND type = ${Telephony.Sms.MESSAGE_TYPE_DRAFT}", arrayOf(thread.toString()))
    }

    private fun threadOfRow(uri: Uri): Long? =
        resolver.query(uri, arrayOf("thread_id"), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else null }

    override fun observe(onChange: () -> Unit): Subscription {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = onChange()
        }
        resolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer)
        listeners += onChange
        return Subscription {
            resolver.unregisterContentObserver(observer)
            listeners -= onChange
        }
    }

    // -----------------------------------------------------------------------------------------
    // Search (S6)
    // -----------------------------------------------------------------------------------------

    override suspend fun search(query: String, limit: Int): List<MessageHit> = withContext(Dispatchers.IO) {
        val wanted = query.trim()
        if (wanted.isEmpty()) return@withContext emptyList()
        // SQLite's LIKE ignores the case of ASCII letters only; "%" and "_" in the query are
        // meant as themselves.
        val like = "%" + wanted.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val out = ArrayList<MessageHit>()
        resolver.query(
            Telephony.Sms.CONTENT_URI, arrayOf("_id", "thread_id", "body", "date", "type"),
            "body LIKE ? ESCAPE '\\' AND type != ${Telephony.Sms.MESSAGE_TYPE_DRAFT}", arrayOf(like), "date DESC LIMIT $limit",
        )?.use { c ->
            while (c.moveToNext()) {
                out += MessageHit(c.getLong(1), "sms-${c.getLong(0)}", c.getString(2).orEmpty(), c.getLong(3), c.getInt(4) != Telephony.Sms.MESSAGE_TYPE_INBOX)
            }
        }
        // An MMS's text is in its parts: the parts that match, then their messages.
        val texts = HashMap<Long, String>()
        resolver.query(MMS_PARTS, arrayOf("mid", "text"), "ct = 'text/plain' AND text LIKE ? ESCAPE '\\'", arrayOf(like), null)?.use { c ->
            while (c.moveToNext() && texts.size < limit) texts.merge(c.getLong(0), c.getString(1).orEmpty()) { a, b -> "$a\n$b" }
        }
        if (texts.isNotEmpty()) {
            val ids = texts.keys.joinToString(",")
            resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "thread_id", "date", "msg_box"), "_id IN ($ids)", null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    out += MessageHit(c.getLong(1), "mms-$id", texts[id].orEmpty(), c.getLong(2) * 1000, c.getInt(3) != Telephony.Mms.MESSAGE_BOX_INBOX)
                }
            }
        }
        out.sortByDescending { it.at }
        if (out.size > limit) out.subList(0, limit).toList() else out
    }

    // -----------------------------------------------------------------------------------------
    // Backup and restore (S7)
    // -----------------------------------------------------------------------------------------

    override suspend fun backupCount(): Int = withContext(Dispatchers.IO) {
        val sms = resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), "type IN ($SMS_KEPT)", null, null)?.use { it.count } ?: 0
        val mms = resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), MMS_KEPT, null, null)?.use { it.count } ?: 0
        sms + mms
    }

    override suspend fun backUp(each: (Conversation, BackupMessage) -> Unit) {
        val all = conversations()
        withContext(Dispatchers.IO) {
            for (conversation in all) {
                ensureActive()
                val thread = arrayOf(conversation.id.toString())
                val name = if (conversation.group) null else conversation.people.firstOrNull()?.name
                // The conversation's SMS as they are, its MMS by their row, read one at a time
                // below so that only one message's files are in memory at once.
                class Row(val date: Long, val sms: BackupMessage.Sms?, val mms: Long)
                val rows = ArrayList<Row>()
                val columns = arrayOf("address", "body", "date", "date_sent", "type", "read", "status")
                resolver.query(Telephony.Sms.CONTENT_URI, columns, "thread_id = ? AND type IN ($SMS_KEPT)", thread, "date")?.use { c ->
                    while (c.moveToNext()) {
                        val sms = BackupMessage.Sms(
                            address = c.getString(0).orEmpty(),
                            body = c.getString(1).orEmpty(),
                            date = c.getLong(2),
                            type = c.getInt(4),
                            dateSent = c.getLong(3),
                            read = c.getInt(5) != 0,
                            status = if (c.isNull(6)) -1 else c.getInt(6),
                            contactName = name,
                        )
                        rows += Row(sms.date, sms, -1)
                    }
                }
                resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "date"), "thread_id = ? AND $MMS_KEPT", thread, "date")?.use { c ->
                    while (c.moveToNext()) rows += Row(c.getLong(1) * 1000, null, c.getLong(0))
                }
                rows.sortBy { it.date }
                for (row in rows) {
                    val message = row.sms ?: MmsTransport.backupOf(app, row.mms, name) ?: continue
                    each(conversation, message)
                }
            }
        }
    }

    override suspend fun restore(read: (keep: (BackupMessage) -> Boolean) -> Unit): Int = withContext(Dispatchers.IO) {
        // What the phone has, so that a message it has already is not stored twice.
        val known = HashSet<String>()
        resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("type", "date", "body"), null, null, null)?.use { c ->
            while (c.moveToNext()) known += smsKey(c.getInt(0), c.getLong(1), c.getString(2).orEmpty())
        }
        resolver.query(Telephony.Mms.CONTENT_URI, arrayOf("msg_box", "date", "m_id"), MMS_KEPT, null, null)?.use { c ->
            while (c.moveToNext()) known += mmsKey(c.getInt(0), c.getLong(1), c.getString(2))
        }
        val before = threadDates()
        var stored = 0
        // SMS go in batches: one call to the provider for many rows.
        val batch = ArrayList<ContentValues>()
        fun flush() {
            if (batch.isEmpty()) return
            resolver.bulkInsert(Telephony.Sms.CONTENT_URI, batch.toTypedArray())
            batch.clear()
        }
        fun store(message: BackupMessage): Boolean = when (message) {
            is BackupMessage.Sms -> if (!known.add(smsKey(message.type, message.date, message.body))) {
                false
            } else {
                batch += ContentValues().apply {
                    put(Telephony.Sms.ADDRESS, message.address)
                    put(Telephony.Sms.BODY, message.body)
                    put(Telephony.Sms.DATE, message.date)
                    if (message.dateSent > 0) put(Telephony.Sms.DATE_SENT, message.dateSent)
                    put(Telephony.Sms.TYPE, message.type)
                    put(Telephony.Sms.READ, if (message.read || message.outgoing) 1 else 0)
                    put(Telephony.Sms.SEEN, 1)
                    put(Telephony.Sms.STATUS, message.status)
                }
                if (batch.size >= RESTORE_BATCH) flush()
                true
            }
            is BackupMessage.Mms ->
                known.add(mmsKey(message.box, message.date / 1000, message.messageId)) && MmsTransport.restore(app, message)
        }
        try {
            read { message -> store(message).also { if (it) stored++ } }
            flush()
        } finally {
            // Also where the file ends in the middle: what was stored until then is there.
            markRestored(before)
        }
        changed()
        stored
    }

    // The date the phone keeps for each thread: when something was last written into it.
    private fun threadDates(): Map<Long, Long> {
        val out = HashMap<Long, Long>()
        resolver.query(THREADS, arrayOf("_id", "date"), null, null, null)?.use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = c.getLong(1)
        }
        return out
    }

    /**
     * Notes the date that a restore left on each thread it wrote into, those whose date was another
     * one [before]. It is the time of the restore and no message's; from what the thread says
     * alone it could not be told from a chat message that came then ([conversationTime]).
     */
    private fun markRestored(before: Map<Long, Long>) {
        val earlier = marks(RESTORED)
        // A mark that the thread has moved on from says nothing any more.
        val marks = threadDates().filter { (thread, date) -> before[thread] != date || earlier[thread] == date }
        settings.edit().putStringSet(RESTORED, marks.mapTo(HashSet()) { (thread, date) -> "$thread:$date" }).apply()
    }

    private fun smsKey(type: Int, date: Long, body: String) = "sms|$type|$date|$body"

    // The network's id tells two MMS apart; without one, the box and the second do.
    private fun mmsKey(box: Int, dateSeconds: Long, messageId: String?) =
        if (!messageId.isNullOrBlank()) "mms|$messageId" else "mms|$box|$dateSeconds"

    private suspend fun person(address: String): Person =
        Person(address, contactOf(address)?.name, if (address.any { it.isLetter() }) address else contacts.format(address))

    private suspend fun contactOf(address: String): Contact? {
        people[address]?.let { return it.contact }
        // Senders such as "DHL" are not numbers and have no contact.
        val contact = if (address.any { it.isDigit() }) contacts.lookup(address) else null
        people[address] = Known(contact)
        return contact
    }

    private fun kindOf(type: String): String = when {
        type.startsWith("audio/") -> "Audio"
        type.startsWith("video/") -> "Video"
        type.contains("vcard") -> "Contact card"
        else -> "Attachment"
    }

    private companion object {
        val THREADS: Uri = Uri.parse("content://mms-sms/conversations?simple=true")

        /** The newest message of each conversation, where [THREADS] has the conversations. */
        val NEWEST: Uri = Telephony.MmsSms.CONTENT_CONVERSATIONS_URI
        val CANONICAL: Uri = Uri.parse("content://mms-sms/canonical-addresses")
        val MMS_PARTS: Uri = Uri.parse("content://mms/part")

        /** The SMS a backup keeps: received, sent and failed ones; not drafts or the outbox. */
        val SMS_KEPT = "${Telephony.Sms.MESSAGE_TYPE_INBOX}, ${Telephony.Sms.MESSAGE_TYPE_SENT}, ${Telephony.Sms.MESSAGE_TYPE_FAILED}"

        /** The MMS a backup keeps: received and sent messages, not reports or unfetched ones. */
        val MMS_KEPT = "m_type IN (${MmsTransport.M_SEND_REQ}, ${MmsTransport.M_RETRIEVE_CONF}) AND " +
            "msg_box IN (${Telephony.Mms.MESSAGE_BOX_INBOX}, ${Telephony.Mms.MESSAGE_BOX_SENT})"

        /** How many SMS a restore hands to the provider at once. */
        const val RESTORE_BATCH = 200

        /** The settings key of the sent MMS reported delivered, and how many are kept. */
        const val DELIVERED = "delivered"

        // The SIM chosen for a conversation (S6), as "sim-<thread>".
        const val SIM_PREFIX = "sim-"

        // The conversations reported as spam (S6), as a set of thread ids.
        const val SPAM = "spam"

        // The archived conversations (S1), as a set of "<thread>:<millis>".
        const val ARCHIVED = "archived"

        // The threads a restore wrote into, as a set of "<thread>:<the date it left there>".
        const val RESTORED = "restored"
        const val DELIVERED_KEPT = 400

        /** `PduHeaders.FROM`: the sender among an MMS's addresses. */
        const val PDU_FROM = 137

        /** `PduHeaders.MESSAGE_TYPE_NOTIFICATION_IND`: an MMS announced but not fetched. */
        const val M_NOTIFICATION_IND = 130

        /** An MMS this phone sent, and one it fetched. */
        const val M_SEND_REQ = MmsTransport.M_SEND_REQ
        const val M_RETRIEVE_CONF = MmsTransport.M_RETRIEVE_CONF

        /** The IANA number of UTF-8, as the MMS tables keep charsets. */
        const val UTF_8 = 106
    }
}
