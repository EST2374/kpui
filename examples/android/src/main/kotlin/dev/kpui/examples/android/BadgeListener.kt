package dev.kpui.examples.android

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Counts the notifications of each app for the launcher's badges, while the user allows it
 * (Settings, notification access). Android binds it in the launcher's process and calls it on
 * the main thread, where the launcher's model is changed.
 */
class BadgeListener : NotificationListenerService() {
    override fun onListenerConnected() {
        connected = this
        publish()
    }

    override fun onListenerDisconnected() {
        if (connected === this) connected = null
        counts = emptyMap()
        onChange?.invoke(counts)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = publish()

    override fun onNotificationRemoved(sbn: StatusBarNotification) = publish()

    private fun publish() {
        val active = try {
            activeNotifications.orEmpty()
        } catch (e: SecurityException) {
            // Access was taken back a moment ago.
            emptyArray()
        }
        val byPackage = HashMap<String, Int>()
        for (sbn in active) {
            val notification = sbn.notification
            // A chat app posts a summary over its conversations, and music or a download an
            // ongoing one: neither is something new to read.
            if (sbn.isOngoing || notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            byPackage[sbn.packageName] = (byPackage[sbn.packageName] ?: 0) + 1
        }
        counts = byPackage
        onChange?.invoke(counts)
    }

    companion object {
        /** The notifications per package, as last counted. */
        var counts: Map<String, Int> = emptyMap()
            private set

        /** Told the counts whenever they change, on the main thread. */
        var onChange: ((Map<String, Int>) -> Unit)? = null

        private var connected: BadgeListener? = null

        /** Whether the user allowed this listener in the system's settings. */
        fun isAllowed(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(context, BadgeListener::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
