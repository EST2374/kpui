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
import dev.kpui.examples.apps.messages.MessageArrival
import dev.kpui.examples.apps.messages.MessageNotifier
import dev.kpui.examples.apps.messages.SmsPart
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
        val store = AndroidMessages(context, AndroidContacts(context))
        private val host = AndroidNotifications(context, smallIcon = R.mipmap.ic_messages, open = { MessagesActivity.intent(context) })
        val notifier = MessageNotifier(store, host)
        val arrival = MessageArrival(store, notifier) { System.currentTimeMillis() }

        init {
            Kpui.notifications.onResponse(MessageNotifier.channel.id) { response ->
                scope.launch(Kpui.uiDispatcher) { notifier.respond(response) }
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
                // No one can be asked: the broadcast is not sent again. Say so in the log.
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
 * Receives the announcements of MMS (`WAP_PUSH_DELIVER`, default SMS app only) and stores them;
 * fetching the message itself comes with S4.
 */
class MmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        val pdu = intent.getByteArrayExtra("data") ?: return
        Messaging.async(this, "an incoming MMS") { Messaging.of(context).arrival.mms(pdu) }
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
        if (!address.isNullOrBlank() && !text.isNullOrBlank()) SmsSending.send(this, address, text)
        stopSelf(startId)
        return START_NOT_STICKY
    }
}

/** The number of an `sms:`, `smsto:`, `mms:` or `mmsto:` link, several separated by commas. */
fun addressOf(uri: Uri): String? =
    uri.schemeSpecificPart?.substringBefore('?')?.split(',', ';')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

/**
 * Sends an SMS as the default app must: the message goes into the outbox first, and moves to
 * "sent" or "failed" when the radio says ([SmsSentReceiver]). The composer of S3 builds on it.
 */
object SmsSending {
    fun send(context: Context, address: String, text: String) {
        val app = context.applicationContext
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, text)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.SEEN, 1)
        }
        val row = app.contentResolver.insert(Telephony.Sms.Outbox.CONTENT_URI, values) ?: return
        val manager = app.getSystemService(SmsManager::class.java)
        val parts = manager.divideMessage(text)
        val sent = ArrayList<PendingIntent>(parts.size)
        for (i in parts.indices) {
            val report = Intent(app, SmsSentReceiver::class.java).setData(row).putExtra(SmsSentReceiver.LAST, i == parts.lastIndex)
            sent += PendingIntent.getBroadcast(app, row.hashCode() * 31 + i, report, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        try {
            manager.sendMultipartTextMessage(address, null, parts, sent, null)
        } catch (e: RuntimeException) {
            SmsSentReceiver.move(app, row, Telephony.Sms.MESSAGE_TYPE_FAILED)
        }
    }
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
