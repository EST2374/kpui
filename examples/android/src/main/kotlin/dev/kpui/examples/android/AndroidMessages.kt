package dev.kpui.examples.android

import android.content.Context
import android.database.ContentObserver
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import dev.kpui.Image
import dev.kpui.Subscription
import dev.kpui.examples.apps.contacts.Contact
import dev.kpui.examples.apps.messages.Conversation
import dev.kpui.examples.apps.messages.Delivery
import dev.kpui.examples.apps.messages.Message
import dev.kpui.examples.apps.messages.MessagePart
import dev.kpui.examples.apps.messages.MessageStore
import dev.kpui.examples.apps.messages.Person
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's SMS and MMS from `Telephony` (needs `READ_SMS`): the conversations from the
 * threads table, each person's name and photo from [contacts], and a conversation's messages,
 * SMS and MMS merged by time. RCS chats are not in these providers.
 */
class AndroidMessages(context: Context, private val contacts: AndroidContacts) : MessageStore {
    private val resolver = context.applicationContext.contentResolver

    // The contact of each address, looked up once, "none" included.
    private class Known(val contact: Contact?)
    private val people = ConcurrentHashMap<String, Known>()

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
                val snippet = c.getString(3).orEmpty().replace('\n', ' ').ifBlank {
                    if (c.getInt(4) != 0) "Attachment" else ""
                }
                val photo = if (who.size == 1) contactOf(who.first().number)?.photo else null
                out += Conversation(id, who, snippet, c.getLong(1), unread[id] ?: 0, photo)
            }
        }
        out
    }

    override suspend fun messages(id: Long): List<Message> = withContext(Dispatchers.IO) {
        val out = ArrayList<Message>()
        val sms = arrayOf("_id", "body", "date", "type", "status")
        resolver.query(Telephony.Sms.CONTENT_URI, sms, "thread_id = ?", arrayOf(id.toString()), "date DESC LIMIT $LIMIT")?.use { c ->
            while (c.moveToNext()) {
                val type = c.getInt(3)
                if (type == Telephony.Sms.MESSAGE_TYPE_DRAFT) continue
                val outgoing = type != Telephony.Sms.MESSAGE_TYPE_INBOX
                val delivery = when {
                    type == Telephony.Sms.MESSAGE_TYPE_FAILED -> Delivery.Failed
                    type == Telephony.Sms.MESSAGE_TYPE_OUTBOX || type == Telephony.Sms.MESSAGE_TYPE_QUEUED -> Delivery.Sending
                    c.getInt(4) == Telephony.Sms.STATUS_COMPLETE -> Delivery.Delivered
                    else -> Delivery.Sent
                }
                out += Message("sms-${c.getLong(0)}", listOf(MessagePart.Text(c.getString(1).orEmpty())), c.getLong(2), outgoing, delivery = delivery)
            }
        }
        out += mms(id)
        out.sortBy { it.at }
        if (out.size > LIMIT) out.subList(out.size - LIMIT, out.size).toList() else out
    }

    private suspend fun mms(thread: Long): List<Message> {
        class Found(val id: Long, val at: Long, val box: Int)
        val found = ArrayList<Found>()
        val projection = arrayOf("_id", "date", "msg_box")
        resolver.query(Telephony.Mms.CONTENT_URI, projection, "thread_id = ?", arrayOf(thread.toString()), "date DESC LIMIT $LIMIT")?.use { c ->
            // An MMS's date is in seconds, an SMS's in milliseconds.
            while (c.moveToNext()) found += Found(c.getLong(0), c.getLong(1) * 1000, c.getInt(2))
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
                    type.startsWith("image/") -> MessagePart.Picture("part:${c.getLong(0)}")
                    else -> MessagePart.File(kindOf(type), c.getString(4) ?: c.getString(5).orEmpty())
                }
                if (part != null) parts.getOrPut(c.getLong(1)) { ArrayList() } += part
            }
        }
        return found.map { mms ->
            val outgoing = mms.box != Telephony.Mms.MESSAGE_BOX_INBOX
            val delivery = when (mms.box) {
                Telephony.Mms.MESSAGE_BOX_FAILED -> Delivery.Failed
                Telephony.Mms.MESSAGE_BOX_OUTBOX -> Delivery.Sending
                else -> Delivery.Sent
            }
            Message(
                "mms-${mms.id}", parts[mms.id].orEmpty(), mms.at, outgoing, mms = true, delivery = delivery,
                from = if (outgoing) null else sender(mms.id),
            )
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
        val uri = Uri.parse("content://mms/part/" + key.removePrefix("part:"))
        try {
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

    override fun observe(onChange: () -> Unit): Subscription {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = onChange()
        }
        resolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer)
        return Subscription { resolver.unregisterContentObserver(observer) }
    }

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
        val CANONICAL: Uri = Uri.parse("content://mms-sms/canonical-addresses")
        val MMS_PARTS: Uri = Uri.parse("content://mms/part")

        /** The messages of a conversation that are read, the latest. */
        const val LIMIT = 500

        /** `PduHeaders.FROM`: the sender among an MMS's addresses. */
        const val PDU_FROM = 137
    }
}
