package dev.kpui.examples.android

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteFullException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.messages.Attachment
import dev.kpui.examples.apps.messages.BackupMessage
import dev.kpui.examples.apps.messages.BackupPart
import dev.kpui.examples.apps.messages.MmsAddress
import dev.kpui.examples.apps.messages.MMS_MAX_BYTES
import dev.kpui.examples.apps.messages.MMS_OVERHEAD_BYTES
import dev.kpui.examples.apps.messages.MmsMessage
import dev.kpui.examples.apps.messages.MmsPart
import dev.kpui.examples.apps.messages.MmsPdu
import dev.kpui.examples.apps.messages.OwnNumber
import dev.kpui.examples.apps.messages.mmsConversation
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID

/*
 * MMS on Android (APPS-ROADMAP.md, S4). `SmsManager` carries the bytes over the network: it
 * posts a PDU that the app wrote into a file, and fetches a message into a file the app hands
 * it. Building and reading the PDUs is common code (`Mms.kt`); this file moves them between
 * those files, the network and `Telephony.Mms`, which the default SMS app writes itself:
 * Android stores nothing for it.
 */

/**
 * Hands the PDU files of [MmsTransport] to the phone process, which sends and fetches MMS for
 * the app. `SmsManager` grants it the URI for the one call; nothing else can open them.
 */
class MmsFileProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val context = context ?: return null
        // Only a file of the folder itself, by its name: no path from outside reaches further.
        val name = uri.lastPathSegment?.takeIf { it.matches(Regex("[A-Za-z0-9._-]+")) } ?: return null
        val file = File(MmsTransport.folder(context), name)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String = "application/vnd.wap.mms-message"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 0
}

/** Sends and fetches MMS, and keeps them in `Telephony.Mms` as the default app must. */
object MmsTransport {
    private const val TAG = "kpui-mms"

    // `PduHeaders` numbers, as the MMS tables keep them.
    const val M_SEND_REQ = 128
    const val M_RETRIEVE_CONF = 132
    private const val ADDRESS_FROM = 137
    private const val ADDRESS_TO = 151
    private const val ADDRESS_CC = 130
    private const val YES = 128
    private const val NO = 129
    private const val PRIORITY_NORMAL = 129
    private const val UTF_8 = 106
    private const val VERSION_1_2 = 0x12

    /** A network that names no limit takes this much (about what every network takes). */
    private const val DEFAULT_MAX_BYTES = MMS_MAX_BYTES

    /** Room in a message for its headers and layout, besides the pictures and the text. */
    private const val OVERHEAD = MMS_OVERHEAD_BYTES

    /** The least room a picture is shrunk into. */
    private const val MIN_PICTURE_BYTES = 16 * 1024

    /** The settings key of what was learned of this phone's number from the messages it received. */
    private const val OWN_NUMBER = "own_number_seen"

    /** Where the PDUs wait for the phone process: the app's cache. */
    fun folder(context: Context): File = File(context.cacheDir, "mms").apply { mkdirs() }

    private fun uriOf(context: Context, name: String): Uri =
        Uri.Builder().scheme("content").authority(context.packageName + ".mms").appendPath(name).build()

    /** The SMS manager of SIM [subscription] (S6), or the phone's default one for -1; SMS use it too. */
    fun manager(context: Context, subscription: Int = -1): SmsManager {
        val default = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION")
            SmsManager.getDefault()
        }
        return if (subscription >= 0 && Build.VERSION.SDK_INT >= 31) {
            default.createForSubscriptionId(subscription)
        } else if (subscription >= 0) {
            @Suppress("DEPRECATION")
            SmsManager.getSmsManagerForSubscriptionId(subscription)
        } else {
            default
        }
    }

    private fun flags(mutable: Boolean): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or
            if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (!mutable) PendingIntent.FLAG_IMMUTABLE else 0

    // -----------------------------------------------------------------------------------------
    // Sending
    // -----------------------------------------------------------------------------------------

    /**
     * Puts an MMS with [text] and [attachments] (pictures, videos, sounds, files) for [to] into
     * the outbox of conversation [thread] and sends it. Videos, sounds and files go as they are
     * and take their room first; the pictures share what is left, each shrunk to its share.
     *
     * Returns the attachments that do not fit in what the network takes, or could not be read:
     * then nothing was sent, so that the user can take them out rather than have them vanish.
     * Throws when the phone's messages do not take it: then nothing was sent either.
     */
    fun send(
        context: Context,
        thread: Long,
        to: List<String>,
        text: String,
        attachments: List<Attachment>,
        subscription: Int = -1,
    ): List<Attachment> {
        val app = context.applicationContext
        val limits = limits(app)
        val room = limits.maxBytes - OVERHEAD - text.length * 4
        val leftOut = ArrayList<Attachment>()
        val asIs = HashMap<Attachment, MmsPart>()
        var used = 0
        for (attachment in attachments) {
            val uri = Uri.parse(attachment.key)
            val type = (app.contentResolver.getType(uri) ?: attachment.type).lowercase()
            if (type.startsWith("image/")) continue
            val part = passThrough(app, uri, type, attachment.name, room - used)
            if (part == null) leftOut += attachment else {
                asIs[attachment] = part
                used += part.data.size
            }
        }
        val pictures = attachments.filter { it !in asIs && it !in leftOut }
        val share = if (pictures.isEmpty()) 0 else (room - used) / pictures.size
        val parts = ArrayList<MmsPart>()
        for (attachment in attachments) {
            asIs[attachment]?.let { parts += it; continue }
            if (attachment in leftOut) continue
            // A share too small for any picture is not tried: the picture would only be mush.
            val shrunk = if (share >= MIN_PICTURE_BYTES) shrink(app, attachment, share, limits.maxSide) else null
            if (shrunk == null) leftOut += attachment else parts += shrunk
        }
        if (leftOut.isNotEmpty()) {
            Log.w(TAG, "Not sent: ${leftOut.size} of ${attachments.size} attachments do not fit in ${limits.maxBytes} bytes")
            return leftOut
        }
        if (parts.isEmpty() && text.isBlank()) return emptyList()
        val message = MmsPdu.slides(text, parts)
        val row = store(app, thread, to, message, Telephony.Mms.MESSAGE_BOX_OUTBOX, subscription)
        transmit(app, row, to, message, subscription)
        return emptyList()
    }

    /** The most a message of [context]'s carrier takes, in bytes. */
    fun maxBytes(context: Context): Int = limits(context.applicationContext).maxBytes

    /**
     * The file at [uri] as an MMS part, when it fits in [maxBytes]: a video, a recording or a
     * file goes as it is. One that does not fit is left out (no network takes a minute of
     * video, and there is no public API to encode a smaller one), and is never read whole:
     * a video of a gigabyte must not fill the memory to be refused.
     */
    private fun passThrough(app: Context, uri: Uri, type: String, name: String, maxBytes: Int): MmsPart? = try {
        readAtMost(app, uri, maxBytes)?.let { MmsPart(type, it, name) }
    } catch (e: Exception) {
        Log.w(TAG, "Could not read the attachment $uri", e)
        null
    }

    /**
     * The bytes of [uri], or `null` when there are more than [max] of them: the size the
     * provider states is looked at first, and the reading stops as soon as it passes [max].
     */
    private fun readAtMost(app: Context, uri: Uri, max: Int): ByteArray? {
        if (max <= 0) return null
        val stated = if (uri.scheme == "file") {
            uri.path?.let { File(it).length() } ?: -1L
        } else {
            try {
                app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
                } ?: -1L
            } catch (e: Exception) {
                -1L
            }
        }
        if (stated > max) return null
        return app.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream(if (stated in 1..max) stated.toInt() else 64 * 1024)
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (out.size() + n > max) return null
                out.write(buffer, 0, n)
            }
            out.toByteArray()
        }
    }

    /** Sends the failed MMS in [row] again, built anew from what the table keeps of it. */
    fun retry(context: Context, row: Uri) {
        val app = context.applicationContext
        val id = row.lastPathSegment ?: return
        val to = addresses(app, id).filter { it.second == ADDRESS_TO }.map { it.first }
        val parts = partsOf(app, id)
        if (to.isEmpty() || parts.isEmpty()) return
        val values = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_OUTBOX)
            put(Telephony.Mms.DATE, System.currentTimeMillis() / 1000)
        }
        app.contentResolver.update(row, values, null, null)
        transmit(app, row, to, parts, subscriptionOf(app, row))
    }

    /** The SIM the message in [row] went with (S6), or -1 for the phone's default. */
    fun subscriptionOf(app: Context, row: Uri): Int = try {
        app.contentResolver.query(row, arrayOf(Telephony.Mms.SUBSCRIPTION_ID), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getInt(0) else -1
        } ?: -1
    } catch (e: IllegalArgumentException) {
        -1
    }

    private fun transmit(app: Context, row: Uri, to: List<String>, parts: List<MmsPart>, subscription: Int) {
        val transaction = "T" + UUID.randomUUID().toString().replace("-", "").take(16)
        // A delivery report is asked for, as an SMS's is: the network's M-Delivery.ind says the
        // other phone has the message, and the bubble shows it as delivered (S4).
        val pdu = MmsPdu.sendRequest(transaction, to, parts, date = System.currentTimeMillis() / 1000, deliveryReport = true)
        val name = "send-${row.lastPathSegment}-$transaction.pdu"
        try {
            File(folder(app), name).writeBytes(pdu)
            val report = Intent(app, MmsSentReceiver::class.java).setData(row).putExtra(MmsSentReceiver.FILE, name)
            // Mutable: the phone process adds the network's answer (EXTRA_MMS_DATA).
            val sent = PendingIntent.getBroadcast(app, row.hashCode(), report, flags(mutable = true))
            manager(app, subscription).sendMultimediaMessage(app, uriOf(app, name), null, null, sent)
        } catch (e: Exception) {
            Log.e(TAG, "Could not send $row", e)
            File(folder(app), name).delete()
            moveTo(app, row, Telephony.Mms.MESSAGE_BOX_FAILED)
        }
    }

    /** Moves the MMS in [row] to [box] (sent, failed). */
    fun moveTo(context: Context, row: Uri, box: Int, values: ContentValues = ContentValues()) {
        values.put(Telephony.Mms.MESSAGE_BOX, box)
        context.contentResolver.update(row, values, null, null)
    }

    // -----------------------------------------------------------------------------------------
    // Fetching
    // -----------------------------------------------------------------------------------------

    /**
     * Asks the network for the MMS announced in [row] (a row of type `M-Notification.ind`), from
     * [location]. [MmsDownloadedReceiver] hears how it went and calls [onFetched].
     */
    fun fetch(context: Context, row: Long, location: String, subscription: Int = -1): Boolean {
        val app = context.applicationContext
        val name = "fetch-$row.pdu"
        return try {
            File(folder(app), name).apply { delete() }.createNewFile()
            val done = Intent(app, MmsDownloadedReceiver::class.java)
                .putExtra(MmsDownloadedReceiver.ROW, row)
                .putExtra(MmsDownloadedReceiver.FILE, name)
            val pending = PendingIntent.getBroadcast(app, row.toInt(), done, flags(mutable = true))
            manager(app, subscription).downloadMultimediaMessage(app, location, uriOf(app, name), null, pending)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Could not fetch MMS $row", e)
            File(folder(app), name).delete()
            false
        }
    }

    /**
     * Stores the [message] fetched for the announcement in row [notice]: as a message of its
     * own in the conversation of everyone in it, the announcement deleted. Then tells the
     * network it arrived. Returns the conversations that changed (the announcement's and the
     * message's, when they differ), or `null` when the announcement is gone.
     */
    fun store(context: Context, notice: Long, message: MmsMessage): List<Long>? {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val noticeUri = Uri.withAppendedPath(Telephony.Mms.CONTENT_URI, notice.toString())
        class Notice(val thread: Long, val date: Long, val transaction: String)
        val found = resolver.query(noticeUri, arrayOf("thread_id", "date", "tr_id"), null, null, null)?.use { c ->
            if (c.moveToFirst()) Notice(c.getLong(0), c.getLong(1), c.getString(2).orEmpty()) else null
        } ?: return null
        // A message that came for this phone alone names it in To: learn the number the SIM does
        // not carry, so that the phone's part in a group can be told from now on.
        learnOwnNumber(app, message)
        val people = mmsConversation(message.from, message.to, message.cc, ownNumbers(app))
        val thread = if (people.isEmpty()) found.thread else Telephony.Threads.getOrCreateThreadId(app, people.toSet())
        val values = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, thread)
            // Where the announcement was in the conversation: when it arrived.
            put(Telephony.Mms.DATE, found.date)
            if (message.date > 0) put(Telephony.Mms.DATE_SENT, message.date)
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_INBOX)
            put(Telephony.Mms.MESSAGE_TYPE, M_RETRIEVE_CONF)
            put(Telephony.Mms.READ, 0)
            put(Telephony.Mms.SEEN, 0)
            put(Telephony.Mms.CONTENT_TYPE, message.contentType)
            put(Telephony.Mms.MESSAGE_CLASS, message.messageClass)
            put(Telephony.Mms.MMS_VERSION, if (message.version > 0) message.version else VERSION_1_2)
            message.messageId?.let { put(Telephony.Mms.MESSAGE_ID, it) }
            put(Telephony.Mms.TRANSACTION_ID, message.transactionId ?: found.transaction)
            message.subject?.let {
                put(Telephony.Mms.SUBJECT, it)
                put(Telephony.Mms.SUBJECT_CHARSET, UTF_8)
            }
            put(Telephony.Mms.MESSAGE_SIZE, message.parts.sumOf { it.data.size })
        }
        val row = resolver.insert(Telephony.Mms.Inbox.CONTENT_URI, values) ?: return null
        val id = row.lastPathSegment!!
        writeParts(app, id, message.parts)
        writeAddress(app, id, message.from, ADDRESS_FROM)
        for (a in message.to) writeAddress(app, id, a, ADDRESS_TO)
        for (a in message.cc) writeAddress(app, id, a, ADDRESS_CC)
        resolver.delete(noticeUri, null, null)
        acknowledge(app, found.transaction)
        return listOf(found.thread, thread).distinct()
    }

    // The network keeps announcing a message until the phone says it has it.
    private fun acknowledge(app: Context, transaction: String) {
        if (transaction.isEmpty()) return
        val name = "ack-$transaction.pdu".replace(Regex("[^A-Za-z0-9._-]"), "_")
        try {
            File(folder(app), name).writeBytes(MmsPdu.notifyResponse(transaction))
            val done = Intent(app, MmsSentReceiver::class.java).putExtra(MmsSentReceiver.FILE, name)
            val pending = PendingIntent.getBroadcast(app, name.hashCode(), done, flags(mutable = true))
            manager(app).sendMultimediaMessage(app, uriOf(app, name), null, null, pending)
        } catch (e: Exception) {
            Log.w(TAG, "Could not acknowledge $transaction", e)
            File(folder(app), name).delete()
        }
    }

    // -----------------------------------------------------------------------------------------
    // The table
    // -----------------------------------------------------------------------------------------

    /**
     * The row that [insert] made in the phone's messages. Throws, in words for the user, when
     * they did not take it: `null` from another app than the default one, or a provider's error.
     */
    inline fun storing(insert: () -> Uri?): Uri {
        val failure = try {
            insert()?.let { return it }
            null
        } catch (e: SQLiteFullException) {
            throw e
        } catch (e: RuntimeException) {
            e
        }
        throw SaidException("The phone's messages did not take it. Check that kpui is still the default SMS app, and try again", failure)
    }

    private fun store(app: Context, thread: Long, to: List<String>, parts: List<MmsPart>, box: Int, subscription: Int): Uri {
        val values = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, thread)
            // The SIM it goes with (S6), so that a retry takes the same one.
            if (subscription >= 0) put(Telephony.Mms.SUBSCRIPTION_ID, subscription)
            put(Telephony.Mms.DATE, System.currentTimeMillis() / 1000)
            put(Telephony.Mms.MESSAGE_BOX, box)
            put(Telephony.Mms.MESSAGE_TYPE, M_SEND_REQ)
            put(Telephony.Mms.READ, 1)
            put(Telephony.Mms.SEEN, 1)
            put(Telephony.Mms.CONTENT_TYPE, if (parts.any { it.layout }) "application/vnd.wap.multipart.related" else "application/vnd.wap.multipart.mixed")
            put(Telephony.Mms.MESSAGE_CLASS, "personal")
            put(Telephony.Mms.MMS_VERSION, VERSION_1_2)
            put(Telephony.Mms.PRIORITY, PRIORITY_NORMAL)
            // A delivery report is asked for in the PDU as well.
            put(Telephony.Mms.DELIVERY_REPORT, YES)
            put(Telephony.Mms.READ_REPORT, NO)
            put(Telephony.Mms.MESSAGE_SIZE, parts.sumOf { it.data.size })
        }
        val row = storing { app.contentResolver.insert(Telephony.Mms.Outbox.CONTENT_URI, values) }
        val id = row.lastPathSegment!!
        try {
            writeParts(app, id, parts, whole = true)
            writeAddress(app, id, "insert-address-token", ADDRESS_FROM)
            for (a in to) writeAddress(app, id, a, ADDRESS_TO)
        } catch (e: Exception) {
            // Half a message would stand in the conversation as one being sent.
            try {
                app.contentResolver.delete(row, null, null)
            } catch (second: RuntimeException) {
                Log.w(TAG, "Could not take back $row", second)
            }
            throw e
        }
        return row
    }

    // -----------------------------------------------------------------------------------------
    // Backups (S7)
    // -----------------------------------------------------------------------------------------

    /**
     * The stored MMS [id] as a backup holds it, its files read whole; `null` when it is gone.
     * [contactName] is the name of the conversation's person, for people reading the backup.
     */
    fun backupOf(context: Context, id: Long, contactName: String?): BackupMessage.Mms? {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val row = Uri.withAppendedPath(Telephony.Mms.CONTENT_URI, id.toString())
        val columns = arrayOf("date", "date_sent", "msg_box", "read", "sub", "m_id")
        return resolver.query(row, columns, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val parts = ArrayList<BackupPart>()
            resolver.query(Uri.parse("content://mms/$id/part"), arrayOf("_id", "ct", "name", "cl", "cid", "text"), null, null, "seq")?.use { p ->
                while (p.moveToNext()) {
                    val type = p.getString(1).orEmpty()
                    val name = p.getString(3) ?: p.getString(2).orEmpty()
                    val cid = p.getString(4).orEmpty().removePrefix("<").removeSuffix(">")
                    val textual = type.equals(MmsPart.SMIL, ignoreCase = true) || type.startsWith("text/", ignoreCase = true)
                    val part = Uri.parse("content://mms/part/${p.getLong(0)}")
                    parts += if (textual) {
                        val text = p.getString(5) ?: try {
                            resolver.openInputStream(part)?.use { it.readBytes().decodeToString() }
                        } catch (e: Exception) {
                            null
                        }
                        BackupPart(type, name, cid, text = text.orEmpty())
                    } else {
                        // A file that went missing is named in the backup without its bytes.
                        val data = try {
                            resolver.openInputStream(part)?.use { it.readBytes() }
                        } catch (e: Exception) {
                            Log.w(TAG, "Could not read part ${p.getLong(0)} of MMS $id", e)
                            null
                        }
                        BackupPart(type, name, cid, data = data)
                    }
                }
            }
            val addresses = addresses(app, id.toString()).map { (address, type) -> MmsAddress(address, type) }
            BackupMessage.Mms(
                addresses = addresses,
                // The table keeps an MMS's times in seconds.
                date = c.getLong(0) * 1000,
                box = c.getInt(2),
                parts = parts,
                dateSent = c.getLong(1) * 1000,
                read = c.getInt(3) != 0,
                subject = c.getString(4)?.takeIf { it.isNotBlank() },
                messageId = c.getString(5)?.takeIf { it.isNotBlank() },
                contactName = contactName,
            )
        }
    }

    /**
     * Stores [message] from a backup in the conversation of its people (only the default SMS
     * app may); `false` when it has no one to be with or the table refused it.
     */
    fun restore(context: Context, message: BackupMessage.Mms): Boolean {
        val app = context.applicationContext
        val resolver = app.contentResolver
        val to = message.addresses.filter { it.type == MmsAddress.TO }.map { it.address }
        val cc = message.addresses.filter { it.type == MmsAddress.CC }.map { it.address }
        val people = if (message.outgoing) {
            (to + cc).filter { it.isNotBlank() && it != MmsAddress.OWN_TOKEN }.distinct()
        } else {
            mmsConversation(message.from.orEmpty(), to, cc, ownNumbers(app))
        }
        if (people.isEmpty()) return false
        val thread = Telephony.Threads.getOrCreateThreadId(app, people.toSet())
        val values = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, thread)
            put(Telephony.Mms.DATE, message.date / 1000)
            if (message.dateSent > 0) put(Telephony.Mms.DATE_SENT, message.dateSent / 1000)
            put(Telephony.Mms.MESSAGE_BOX, message.box)
            put(Telephony.Mms.MESSAGE_TYPE, if (message.outgoing) M_SEND_REQ else M_RETRIEVE_CONF)
            put(Telephony.Mms.READ, if (message.read || message.outgoing) 1 else 0)
            put(Telephony.Mms.SEEN, 1)
            put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.related")
            put(Telephony.Mms.MESSAGE_CLASS, "personal")
            put(Telephony.Mms.MMS_VERSION, VERSION_1_2)
            message.messageId?.let { put(Telephony.Mms.MESSAGE_ID, it) }
            message.subject?.let {
                put(Telephony.Mms.SUBJECT, it)
                put(Telephony.Mms.SUBJECT_CHARSET, UTF_8)
            }
            put(Telephony.Mms.MESSAGE_SIZE, message.parts.sumOf { it.data?.size ?: it.text?.length ?: 0 })
        }
        val box = if (message.outgoing) Telephony.Mms.Sent.CONTENT_URI else Telephony.Mms.Inbox.CONTENT_URI
        val row = resolver.insert(box, values) ?: return false
        val id = row.lastPathSegment ?: return false
        writeParts(app, id, message.parts.map { part ->
            val text = part.text
            if (text != null) MmsPart(part.contentType, text.encodeToByteArray(), part.name, part.contentId, UTF_8)
            else MmsPart(part.contentType, part.data ?: ByteArray(0), part.name, part.contentId)
        })
        for (a in message.addresses) writeAddress(app, id, a.address, a.type)
        return true
    }

    // With [whole], a part that the table does not take is an error: what is sent is all there. Of
    // a message that came in, the rest is worth having.
    private fun writeParts(app: Context, id: String, parts: List<MmsPart>, whole: Boolean = false) {
        val resolver = app.contentResolver
        for ((seq, part) in parts.withIndex()) {
            val textual = part.layout || part.contentType.startsWith("text/", ignoreCase = true)
            val values = ContentValues().apply {
                put(Telephony.Mms.Part.SEQ, if (part.layout) -1 else seq)
                put(Telephony.Mms.Part.CONTENT_TYPE, part.contentType)
                if (part.name.isNotEmpty()) {
                    put(Telephony.Mms.Part.NAME, part.name)
                    put(Telephony.Mms.Part.CONTENT_LOCATION, part.name)
                }
                if (part.contentId.isNotEmpty()) put(Telephony.Mms.Part.CONTENT_ID, "<${part.contentId}>")
                if (textual) {
                    // The table keeps texts as text, in UTF-8 whatever they came in.
                    put(Telephony.Mms.Part.CHARSET, UTF_8)
                    put(Telephony.Mms.Part.TEXT, part.text)
                }
            }
            val uri = resolver.insert(Uri.parse("content://mms/$id/part"), values)
                ?: if (whole) throw IOException("the part ${part.contentType} was not stored") else continue
            if (textual) continue
            val out = resolver.openOutputStream(uri)
            if (out != null) out.use { it.write(part.data) } else if (whole) throw IOException("the part ${part.contentType} has no file")
        }
    }

    private fun writeAddress(app: Context, id: String, address: String, type: Int) {
        val values = ContentValues().apply {
            put(Telephony.Mms.Addr.ADDRESS, address)
            put(Telephony.Mms.Addr.TYPE, type)
            put(Telephony.Mms.Addr.CHARSET, UTF_8)
        }
        app.contentResolver.insert(Uri.parse("content://mms/$id/addr"), values)
    }

    private fun addresses(app: Context, id: String): List<Pair<String, Int>> =
        app.contentResolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address", "type"), null, null, null)?.use { c ->
            val out = ArrayList<Pair<String, Int>>()
            while (c.moveToNext()) out += c.getString(0).orEmpty() to c.getInt(1)
            out
        }.orEmpty()

    // The parts of a stored MMS, as they were sent.
    private fun partsOf(app: Context, id: String): List<MmsPart> {
        val resolver = app.contentResolver
        val out = ArrayList<MmsPart>()
        resolver.query(Uri.parse("content://mms/$id/part"), arrayOf("_id", "ct", "name", "cl", "cid", "text"), null, null, "seq")?.use { c ->
            while (c.moveToNext()) {
                val type = c.getString(1).orEmpty()
                val name = c.getString(3) ?: c.getString(2).orEmpty()
                val cid = c.getString(4).orEmpty().removePrefix("<").removeSuffix(">")
                val text = c.getString(5)
                val data = text?.encodeToByteArray()
                    ?: resolver.openInputStream(Uri.parse("content://mms/part/${c.getLong(0)}"))?.use { it.readBytes() }
                    ?: continue
                out += MmsPart(type, data, name, cid, if (text != null) UTF_8 else 0)
            }
        }
        return out
    }

    /**
     * This phone's own numbers, as far as it knows them: the SIMs' where they carry one, else
     * what [learnOwnNumber] learned from the To of the messages that came for this phone alone
     * (many SIMs carry none).
     */
    private fun ownNumbers(app: Context): List<String> {
        val out = ArrayList<String>()
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                val subscriptions = app.getSystemService(SubscriptionManager::class.java)
                for (info in subscriptions.activeSubscriptionInfoList.orEmpty()) {
                    subscriptions.getPhoneNumber(info.subscriptionId).takeIf { it.isNotBlank() }?.let { out += it }
                }
            }
        } catch (e: SecurityException) {
            // Not allowed to read them: go on without.
        }
        try {
            @Suppress("DEPRECATION")
            app.getSystemService(TelephonyManager::class.java).line1Number?.takeIf { it.isNotBlank() }?.let { out += it }
        } catch (e: SecurityException) {
            // The same.
        }
        if (out.isEmpty()) ownNumber(app).number?.let { out += it }
        return out.distinct()
    }

    private fun ownNumber(app: Context): OwnNumber =
        OwnNumber.parse(settings(app).getStringSet(OWN_NUMBER, null).orEmpty())

    // Fetches run one after the other on the transport's thread, but a lock keeps two from
    // reading and writing what was learned over each other.
    private val ownNumberLock = Any()

    /** Adds what [message] says of this phone's number to what the app's settings keep. */
    private fun learnOwnNumber(app: Context, message: MmsMessage) = synchronized(ownNumberLock) {
        val known = ownNumber(app)
        val learned = known.learn(message.from, message.to, message.cc)
        // A copy: the settings keep the set they are given, and must not see it change.
        // "own_number" held the first guess of an earlier build, taken from a single message.
        if (learned != known) settings(app).edit().putStringSet(OWN_NUMBER, HashSet(learned.lines())).remove("own_number").apply()
    }

    /** The app's own settings, where what the platform does not keep lives. */
    private fun settings(app: Context) = app.getSharedPreferences("messages", Context.MODE_PRIVATE)

    // -----------------------------------------------------------------------------------------
    // Pictures
    // -----------------------------------------------------------------------------------------

    private class Limits(val maxBytes: Int, val maxSide: Int)

    // What the network takes, as the carrier's configuration says.
    private fun limits(app: Context): Limits = try {
        val config = manager(app).carrierConfigValues
        val bytes = config.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, DEFAULT_MAX_BYTES).takeIf { it > 0 } ?: DEFAULT_MAX_BYTES
        val side = maxOf(config.getInt(SmsManager.MMS_CONFIG_MAX_IMAGE_WIDTH, 0), config.getInt(SmsManager.MMS_CONFIG_MAX_IMAGE_HEIGHT, 0))
        Limits(bytes, if (side > 0) minOf(side, 1600) else 1600)
    } catch (e: Exception) {
        Limits(DEFAULT_MAX_BYTES, 1600)
    }

    /**
     * The picture [attachment] as an MMS part of at most [maxBytes]: a GIF or JPEG that fits goes
     * as it is (a GIF keeps its animation), anything else is drawn upright at most [maxSide]
     * pixels wide and high and saved as JPEG, smaller and smaller until it fits.
     */
    private fun shrink(app: Context, attachment: Attachment, maxBytes: Int, maxSide: Int): MmsPart? {
        val uri = Uri.parse(attachment.key)
        val resolver = app.contentResolver
        val type = (resolver.getType(uri) ?: attachment.type).lowercase()
        try {
            if (type == "image/gif") {
                val bytes = readAtMost(app, uri, maxBytes)
                if (bytes != null) return MmsPart("image/gif", bytes, attachment.name.ifEmpty { "image.gif" })
            }
            var side = maxSide
            repeat(4) {
                val bitmap = decode(app, uri, side) ?: return null
                val opaque = if (bitmap.hasAlpha()) onWhite(bitmap) else bitmap
                for (quality in intArrayOf(85, 75, 65, 55)) {
                    val out = ByteArrayOutputStream()
                    opaque.compress(Bitmap.CompressFormat.JPEG, quality, out)
                    if (out.size() <= maxBytes) return MmsPart("image/jpeg", out.toByteArray(), "image.jpg")
                }
                side = side * 3 / 4
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read the picture $uri", e)
        }
        return null
    }

    // Decoded upright, its longer side at most [maxSide].
    private fun decode(app: Context, uri: Uri, maxSide: Int): Bitmap? {
        val resolver = app.contentResolver
        return if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val scale = minOf(1f, maxSide.toFloat() / maxOf(w, h))
                decoder.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        }
    }

    // A JPEG has no transparency: what was transparent becomes white, not black.
    private fun onWhite(bitmap: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        return out
    }
}

/**
 * Hears how a sent MMS went: the network's answer moves it to sent or failed. Also deletes the
 * PDU file of an acknowledgement, which has no row.
 */
class MmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(FILE)?.let { File(MmsTransport.folder(context), it).delete() }
        val row = intent.data ?: return
        val answer = intent.getByteArrayExtra(SmsManager.EXTRA_MMS_DATA)?.let { MmsPdu.parseSendConfirmation(it) }
        val values = ContentValues()
        answer?.messageId?.let { values.put(Telephony.Mms.MESSAGE_ID, it) }
        answer?.let { values.put(Telephony.Mms.RESPONSE_STATUS, it.status) }
        // Without an answer to read, the radio's result decides.
        val ok = resultCode == Activity.RESULT_OK && (answer == null || answer.ok)
        MmsTransport.moveTo(context, row, if (ok) Telephony.Mms.MESSAGE_BOX_SENT else Telephony.Mms.MESSAGE_BOX_FAILED, values)
    }

    companion object {
        const val FILE = "dev.kpui.examples.messages.FILE"
    }
}

/** Hears how fetching an announced MMS went, and stores the message or marks it failed. */
class MmsDownloadedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val row = intent.getLongExtra(ROW, -1)
        val name = intent.getStringExtra(FILE) ?: return
        val ok = resultCode == Activity.RESULT_OK
        Messaging.async(this, "a fetched MMS") {
            val file = File(MmsTransport.folder(context), name)
            val bytes = if (ok && file.exists()) file.readBytes() else null
            file.delete()
            val messaging = Messaging.of(context)
            for (thread in messaging.sms.fetched(row, bytes)) messaging.notifier.update(thread)
        }
    }

    companion object {
        const val ROW = "dev.kpui.examples.messages.ROW"
        const val FILE = "dev.kpui.examples.messages.FILE"
    }
}
