package dev.kpui.examples.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import dev.kpui.examples.android.shared.R

/**
 * Keeps the app running and connected to the user's server where no other app wakes it
 * (MESSENGER-ROADMAP C8), and for the moments an answer from a notification needs. Android
 * wants a notification for that, a silent one, which the user can put away or turn off.
 */
class ChatLink : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    // Also when Android starts it again by itself, after it had ended the process for want of memory.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID, note())
        } catch (e: RuntimeException) {
            // Android refuses it now. The next time the app is opened it is asked again.
            Log.w("kpui-chat", "The connection can't be kept open", e)
            stopSelf()
            return START_NOT_STICKY
        }
        running = this
        val chats = ServerChats.of(this)
        chats.hold(this)
        // Before the chats are read nobody knows whether there is a reason to stay.
        if (!chats.linked && chats.settled) finish()
        return START_STICKY
    }

    private fun finish() {
        running = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (running === this) running = null
        ServerChats.of(this).release(this)
        super.onDestroy()
    }

    private fun note(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Connection", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while the chats stay connected. You can turn it off, messages still come."
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setPriority(Notification.PRIORITY_MIN)
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, ServerChatActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return builder.setSmallIcon(R.drawable.ic_new_message)
            .setContentTitle("Connected to your chats")
            .setContentText("New messages come at once")
            .setContentIntent(open)
            .setShowWhen(false)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "chat-connection"
        private const val ID = 0x6368_6174

        private var running: ChatLink? = null

        /** Starts it where it is [needed], and ends it where it is not. */
        internal fun follow(context: Context, needed: Boolean) {
            val now = running
            if (!needed) {
                // One that is still starting looks for itself.
                now?.finish()
            } else if (now == null) {
                try {
                    val intent = Intent(context, ChatLink::class.java)
                    if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
                } catch (e: RuntimeException) {
                    // Not from the background, says Android 12; the next start of the app tries again.
                    Log.w("kpui-chat", "The connection can't be opened now", e)
                }
            }
        }
    }
}

/** The connection is there again after the phone was restarted, or the app updated. */
class ChatLinkStart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) ServerChats.startIfConnected(context)
    }
}
