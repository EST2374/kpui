package dev.kpui.examples.android

import android.app.BroadcastOptions
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import dev.kpui.Kpui
import dev.kpui.examples.apps.chat.AlertWay
import dev.kpui.examples.apps.chat.PhoneAlerts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What this app says to one that wakes others, a "distributor" of
 * [UnifiedPush](https://unifiedpush.org/spec/android/): broadcasts both ways, which need no
 * library. The answers come to [UnifiedPushReceiver].
 */
internal class UnifiedPush(private val context: Context) {
    /** The distributors on this phone. */
    fun apps(): List<AlertWay.Through> {
        val packages = context.packageManager
        @Suppress("DEPRECATION") // The one that takes flags as an object is Android 13's.
        return packages.queryBroadcastReceivers(Intent(REGISTER), PackageManager.GET_RESOLVED_FILTER)
            .mapNotNull { it.activityInfo }
            .filter { it.exported && it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .map { AlertWay.Through(it.packageName, it.applicationInfo.loadLabel(packages).toString()) }
            .sortedBy { it.name.lowercase() }
    }

    fun register(app: String, word: String) = say(app, REGISTER, word) {
        // Only the fact that a message came counts, not what is in it. This asks for the form
        // of the newer versions all the same: the older one is on its way out.
        putExtra("features", arrayOf("org.unifiedpush.android.distributor.feature.BYTES_MESSAGE"))
        putExtra("message", "Chats")
    }

    fun unregister(app: String, word: String) = say(app, UNREGISTER, word)

    /** Tells [app] that its message came. */
    fun thank(app: String, word: String, id: String) = say(app, ACK, word) { putExtra("id", id) }

    private fun say(app: String, action: String, word: String, extras: Intent.() -> Unit = {}) {
        val intent = Intent(action).setPackage(app).putExtra("token", word).apply(extras)
        // Who this is: by the pending intent, which nobody else can make in its name, from
        // Android 14 on by the broadcast itself, and by a plain name for distributors that are old.
        intent.putExtra("application", context.packageName)
        intent.putExtra("pi", PendingIntent.getBroadcast(context, 0, Intent().setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE))
        if (Build.VERSION.SDK_INT >= 34) {
            context.sendBroadcast(intent, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
        } else {
            context.sendBroadcast(intent)
        }
    }

    private companion object {
        const val REGISTER = "org.unifiedpush.android.distributor.REGISTER"
        const val UNREGISTER = "org.unifiedpush.android.distributor.UNREGISTER"
        const val ACK = "org.unifiedpush.android.distributor.MESSAGE_ACK"
    }
}

/**
 * Hears what a distributor says. Every app can send this, and what one says counts only with
 * the word the chosen one was given; a message then has the app look at the user's server,
 * whatever it says.
 */
class UnifiedPushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val word = intent.getStringExtra("token") ?: return
        val chats = ServerChats.of(context)
        val alerts = chats.alerts
        if (!alerts.knows(word)) return
        val id = intent.getStringExtra("id")
        val app = (alerts.state.value.way as? AlertWay.Through)?.app
        if (id != null && app != null) UnifiedPush(context).thank(app, word, id)
        when (intent.action) {
            MESSAGE -> work { chats.wake() }
            NEW_ENDPOINT -> intent.getStringExtra("endpoint")?.let { address -> work { alerts.gave(word, address) } }
            UNREGISTERED -> work { alerts.ended(word) }
            TEMP_UNAVAILABLE -> alerts.paused(word)
            REGISTRATION_FAILED -> alerts.refused(
                word,
                when (intent.getStringExtra("reason")) {
                    "ACTION_REQUIRED" -> PhoneAlerts.Refusal.NeedsUser
                    "NETWORK" -> PhoneAlerts.Refusal.NoConnection
                    else -> PhoneAlerts.Refusal.Other
                },
            )
        }
    }

    // Holds the broadcast open while [block] works, so that Android does not end the process.
    // Not for longer than a broadcast may take; what is left has the time the distributor
    // gives with [RaiseToForeground], and the next message or start does what was not done.
    private fun work(block: suspend () -> Unit) {
        val pending = goAsync()
        scope.launch {
            val job = scope.launch { block() }
            withTimeoutOrNull(HELD_MILLIS) { job.join() }
            pending.finish()
        }
    }

    private companion object {
        const val MESSAGE = "org.unifiedpush.android.connector.MESSAGE"
        const val NEW_ENDPOINT = "org.unifiedpush.android.connector.NEW_ENDPOINT"
        const val REGISTRATION_FAILED = "org.unifiedpush.android.connector.REGISTRATION_FAILED"
        const val UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED"
        const val TEMP_UNAVAILABLE = "org.unifiedpush.android.connector.TEMP_UNAVAILABLE"

        /** Android gives a broadcast ten seconds when it is one for the foreground. */
        const val HELD_MILLIS = 9_000L

        val scope = CoroutineScope(SupervisorJob() + Kpui.uiDispatcher)
    }
}

/**
 * Does nothing itself. A distributor binds to it for a few seconds before it sends a message:
 * as long as it does, this app counts as one in the foreground, and has the network while the
 * phone sleeps.
 */
class RaiseToForeground : Service() {
    override fun onBind(intent: Intent?): IBinder = Binder()
}
