package dev.kpui.examples.android

import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import dev.kpui.Kpui
import dev.kpui.android.AndroidNotifications
import dev.kpui.examples.android.shared.R
import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.messages.ChatArrival
import dev.kpui.examples.apps.messages.ChatCapture
import dev.kpui.examples.apps.messages.ChatMessages
import dev.kpui.examples.apps.messages.MessageArrival
import dev.kpui.examples.apps.messages.MessageNotifier
import dev.kpui.examples.apps.messages.SmsPart
import dev.kpui.examples.apps.reasonOf
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * What the messages app shares in its process: the store, the notifications and what a
 * notification's buttons do. Receivers start the process without any activity (S2), so it is
 * made by whoever comes first, a receiver or [MessagesActivity].
 */
@OptIn(dev.kpui.ExperimentalKpuiApi::class)
object Messaging {
    private const val TAG = "kpui-messages"

    @Volatile
    private var made: Made? = null

    class Made(context: Context) {
        /** The phone's SMS and MMS. */
        val sms = AndroidMessages(context, AndroidContacts(context))

        /** The same together with the chats seen in the notifications of the phone's own app (S8). */
        val store = ChatMessages(
            sms, ChatCapture(AndroidChatFile(File(context.filesDir, "chats.log"))), ChatNotificationListener.actions(context),
        ) { System.currentTimeMillis() }
        private val host = AppNotifications(context, MessagesActivity::class.java, smallIcon = R.drawable.ic_messages_notification, open = { MessagesActivity.intent(context) })
        val notifier = MessageNotifier(store, host)
        val arrival = MessageArrival(store, notifier) { System.currentTimeMillis() }
        val chatArrival = ChatArrival(store, notifier)

        init {
            Kpui.notifications.onResponse(MessageNotifier.channel.id) { response ->
                scope.launch(Kpui.uiDispatcher) {
                    try {
                        notifier.respond(response)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // The phone's messages can refuse to be read or marked; no reason to end the app.
                        Log.e(TAG, "Could not act on a notification", e)
                    }
                }
            }
        }
    }

    /** Work that must finish while no activity runs: a receiver's storing, a button's press. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun of(context: Context): Made = made ?: synchronized(this) {
        made ?: Made(context.applicationContext).also { made = it }
    }

    /**
     * Runs [block] for a receiver after its `onReceive` returned, holding the broadcast open
     * (`goAsync`) until it ends, so that Android does not end the process meanwhile.
     */
    fun async(receiver: BroadcastReceiver, what: String, block: suspend () -> Unit) {
        val pending = receiver.goAsync()
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                // No one can be asked: the broadcast is not sent again. A message that could not be
                // stored was shown to the user before it came to this ([MessageArrival]).
                Log.e(TAG, "Could not handle $what", e)
            } finally {
                pending.finish()
            }
        }
    }
}

/**
 * Receives the SMS that Android hands only to the default SMS app (`SMS_DELIVER`), which must
 * store it: no one else does. Storing comes first, the notification second.
 */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val subscription = intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, -1)
        val parts = messages.filterNotNull().map {
            SmsPart(it.displayOriginatingAddress.orEmpty(), it.displayMessageBody.orEmpty(), it.timestampMillis, subscription)
        }
        Messaging.async(this, "an incoming SMS") { Messaging.of(context).arrival.sms(parts) }
    }
}

/**
 * Receives the WAP pushes of MMS: the announcements of messages waiting for this phone
 * (`M-Notification.ind`, default SMS app only), which are stored and fetched, and the reports
 * on the messages this phone sent (`M-Delivery.ind`), which mark them delivered.
 */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val pdu = intent.getByteArrayExtra("data") ?: return
        Messaging.async(this, "an incoming MMS") {
            val messaging = Messaging.of(context)
            if (!messaging.arrival.mms(pdu)) messaging.sms.deliveryReport(pdu)
        }
    }
}

/**
 * The quick replies of a declined call (`RESPOND_VIA_MESSAGE`): Android hands the text to the
 * default SMS app, which sends it without showing anything.
 */
class RespondViaMessageService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val address = intent?.data?.let(::addressOf)
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        if (!address.isNullOrBlank() && !text.isNullOrBlank()) {
            try {
                SmsSending.send(this, address, text)
            } catch (e: Exception) {
                // The caller waits for an answer that does not come, and no app shows it.
                Log.e("kpui-messages", "Could not send a quick reply", e)
                Messaging.of(this).notifier.unsent(address, text, reasonOf(e), System.currentTimeMillis())
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}

/** The number of an `sms:`, `smsto:`, `mms:` or `mmsto:` link, several separated by commas. */
fun addressOf(uri: Uri): String? =
    uri.schemeSpecificPart?.substringBefore('?')?.split(',', ';')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

/**
 * Sends an SMS as the default app must: the message goes into the outbox first, moves to
 * "sent" or "failed" when the radio says ([SmsSentReceiver]), and gets its delivery status when
 * the network reports that the other phone has it ([SmsDeliveredReceiver]).
 */
object SmsSending {
    /**
     * Puts [text] for [address] into the outbox and sends it with SIM [subscription] (S6; -1
     * for the phone's default); returns its row, or `null` beside the phone's own messages app,
     * where Android keeps the message. Throws when nothing took it: then nothing was sent and
     * the text is nowhere but with the caller.
     */
    fun send(context: Context, address: String, text: String, subscription: Int = -1): Uri? {
        val app = context.applicationContext
        // Beside the phone's own messages app (S8) kpui may not write the messages: it hands
        // the text to the radio, and Android itself puts it into the sent box.
        if (!isSmsApp(app)) {
            try {
                val manager = MmsTransport.manager(app, subscription)
                manager.sendMultipartTextMessage(address, null, manager.divideMessage(text), null, null)
            } catch (e: RuntimeException) {
                // SEND_SMS was taken back, or the radio refused the number.
                throw SaidException("The phone refused the message. Check the number, and that kpui may send SMS", e)
            }
            return null
        }
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, text)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
            put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_PENDING)
            // The SIM it goes with, so that a retry takes the same one.
            if (subscription >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, subscription)
        }
        val row = MmsTransport.storing { app.contentResolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values) }
        transmit(app, row, address, text, subscription)
        return row
    }

    /** Sends the failed message in [row] again, as it was. */
    fun retry(context: Context, row: Uri) {
        val app = context.applicationContext
        var subscription = -1
        val (address, text) = app.contentResolver.query(
            row, arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.SUBSCRIPTION_ID), null, null, null,
        )?.use { c ->
            if (!c.moveToFirst()) return@use null
            if (!c.isNull(2)) subscription = c.getInt(2)
            c.getString(0).orEmpty() to c.getString(1).orEmpty()
        } ?: return
        if (address.isEmpty()) return
        val values = ContentValues().apply {
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX)
            put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_PENDING)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
        }
        app.contentResolver.update(row, values, null, null)
        transmit(app, row, address, text, subscription)
    }

    // From here on the row in the outbox has the text: a failure is the row's, not the caller's.
    private fun transmit(app: Context, row: Uri, address: String, text: String, subscription: Int) {
        try {
            val manager = MmsTransport.manager(app, subscription)
            val parts = manager.divideMessage(text)
            val sent = ArrayList<PendingIntent>(parts.size)
            val delivered = ArrayList<PendingIntent>(parts.size)
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            for (i in parts.indices) {
                val last = i == parts.lastIndex
                val report = Intent(app, SmsSentReceiver::class.java).setData(row).putExtra(SmsSentReceiver.LAST, last)
                sent += PendingIntent.getBroadcast(app, row.hashCode() * 31 + i, report, flags)
                // The delivery report must be mutable: the radio adds the network's report (its PDU).
                val delivery = Intent(app, SmsDeliveredReceiver::class.java).setData(row).putExtra(SmsSentReceiver.LAST, last)
                delivered += PendingIntent.getBroadcast(app, row.hashCode() * 31 + i + DELIVERY, delivery, mutable())
            }
            manager.sendMultipartTextMessage(address, null, parts, sent, delivered)
        } catch (e: RuntimeException) {
            Log.e("kpui-messages", "Could not send $row", e)
            try {
                SmsSentReceiver.move(app, row, Telephony.Sms.MESSAGE_TYPE_FAILED)
            } catch (second: RuntimeException) {
                Log.e("kpui-messages", "Could not mark $row as failed", second)
            }
        }
    }

    private fun mutable(): Int =
        PendingIntent.FLAG_UPDATE_CURRENT or if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0

    // Request codes of delivery reports, apart from those of the sent reports.
    private const val DELIVERY = 7919
}

/** Moves a sent message out of the outbox when the radio reports on it. */
class SmsSentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val row = intent.data ?: return
        val type = when {
            resultCode != Activity.RESULT_OK -> Telephony.Sms.MESSAGE_TYPE_FAILED
            // A long message is sent when its last part is.
            intent.getBooleanExtra(LAST, true) -> Telephony.Sms.MESSAGE_TYPE_SENT
            else -> return
        }
        move(context, row, type)
    }

    companion object {
        const val LAST = "dev.kpui.examples.messages.LAST"

        fun move(context: Context, row: Uri, type: Int) {
            val values = ContentValues().apply { put(Telephony.Sms.TYPE, type) }
            // A failed part wins over a later sent one: the message did not arrive whole.
            context.contentResolver.update(row, values, "type != ${Telephony.Sms.MESSAGE_TYPE_FAILED}", null)
        }
    }
}

/**
 * Writes the network's delivery report of a sent message into its row: delivered, or failed
 * for good. A long message counts as delivered when its last part is.
 */
class SmsDeliveredReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val row = intent.data ?: return
        val pdu = intent.getByteArrayExtra("pdu") ?: return
        val format = intent.getStringExtra("format")
        val report = try {
            android.telephony.SmsMessage.createFromPdu(pdu, format)
        } catch (e: RuntimeException) {
            null
        } ?: return
        val status = statusOf(report.status, format)
        if (status == Telephony.Sms.STATUS_COMPLETE && !intent.getBooleanExtra(SmsSentReceiver.LAST, true)) return
        val values = ContentValues().apply { put(Telephony.Sms.STATUS, status) }
        // A part that failed wins over a later one that arrived.
        context.contentResolver.update(row, values, "${Telephony.Sms.STATUS} != ${Telephony.Sms.STATUS_FAILED}", null)
    }

    private fun statusOf(status: Int, format: String?): Int = when {
        // CDMA: 0 is delivered; the error class in the upper bits says pending (2) or failed.
        format == "3gpp2" -> when {
            status == 0 -> Telephony.Sms.STATUS_COMPLETE
            status shr 24 == 2 -> Telephony.Sms.STATUS_PENDING
            else -> Telephony.Sms.STATUS_FAILED
        }
        // GSM's TP-Status: below 0x20 it arrived, below 0x40 the network still tries.
        status < 0x20 -> Telephony.Sms.STATUS_COMPLETE
        status < 0x40 -> Telephony.Sms.STATUS_PENDING
        else -> Telephony.Sms.STATUS_FAILED
    }
}
