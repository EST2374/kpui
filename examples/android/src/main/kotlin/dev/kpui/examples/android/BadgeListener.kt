package dev.kpui.examples.android

import android.app.Notification
import android.app.NotificationManager
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.UserManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.kpui.examples.apps.launcher.PostedNotification
import dev.kpui.examples.apps.launcher.countBadges

/**
 * Counts what is new in each app for the launcher's badges ([countBadges] has the rules), while the user allows it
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
        onPosted?.invoke()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = publish()

    override fun onNotificationRemoved(sbn: StatusBarNotification) = publish()

    /** The user muted a channel or turned its badges off, which posts nothing by itself. */
    override fun onNotificationRankingUpdate(rankingMap: RankingMap) = publish()

    private fun publish() {
        val active = try {
            activeNotifications.orEmpty()
        } catch (e: SecurityException) {
            // Access was taken back a moment ago.
            emptyArray()
        }
        val ranking = Ranking()
        val me = Process.myUserHandle()
        val users = getSystemService(UserManager::class.java)
        val rankings = try { currentRanking } catch (e: SecurityException) { null }
        val posted = active.map { sbn ->
            val notification = sbn.notification
            val extras = notification.extras
            val ranked = rankings?.getRanking(sbn.key, ranking) == true
            PostedNotification(
                // Another profile's app has an icon of its own, whose id ends the same way.
                packageName = if (sbn.user == me) sbn.packageName else "${sbn.packageName}$PROFILE${users.getSerialNumberForUser(sbn.user)}",
                ongoing = sbn.isOngoing || notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
                groupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
                // A paused player is no longer ongoing but keeps its controls in the shade.
                media = extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                    extras.getString(Notification.EXTRA_TEMPLATE)?.endsWith("MediaStyle") == true,
                category = notification.category,
                silent = ranked && ranking.importance <= NotificationManager.IMPORTANCE_LOW,
                empty = extras.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() &&
                    extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank(),
                canShowBadge = Build.VERSION.SDK_INT < 26 || !ranked || ranking.canShowBadge(),
                number = notification.number,
                messages = messagesFromOthers(extras),
            )
        }
        counts = countBadges(posted)
        onChange?.invoke(counts)
        onPosted?.invoke()
    }

    /**
     * The messages of a conversation (`MessagingStyle`) that others sent, or null when the
     * notification is not one. The user's own replies have no sender, or the user as sender.
     * It uses the untyped getters: the typed ones need API 33.
     */
    @Suppress("DEPRECATION")
    private fun messagesFromOthers(extras: Bundle): Int? {
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        val me = if (Build.VERSION.SDK_INT >= 28) extras.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON) else null
        return messages.count { message ->
            if (message !is Bundle) return@count false
            val person = if (Build.VERSION.SDK_INT >= 28) message.getParcelable<Person>("sender_person") else null
            val sender = message.getCharSequence("sender")
            when {
                person == null && sender == null -> false
                me == null || person == null -> true
                me.key != null -> person.key != me.key
                else -> person.name?.toString() != me.name?.toString()
            }
        }
    }

    companion object {
        /** What is new per package, as last counted. */
        var counts: Map<String, Int> = emptyMap()
            private set

        /** Told the counts whenever they change, on the main thread. */
        var onChange: ((Map<String, Int>) -> Unit)? = null

        // Read by the status bar's worker too ([posted]).
        @Volatile
        private var connected: BadgeListener? = null

        /** Told that the notifications changed, on the main thread: the status bar reads them with [posted]. */
        var onPosted: (() -> Unit)? = null

        /**
         * What is posted now, in the order the system ranks it; empty without the user's leave. The
         * system sends every one with all its pictures: not for the main thread.
         */
        fun posted(): List<StatusBarNotification> {
            val listener = connected ?: return emptyList()
            return try {
                val order = listener.currentRanking.orderedKeys
                val rank = HashMap<String, Int>(order.size)
                order.forEachIndexed { i, key -> rank[key] = i }
                listener.activeNotifications.orEmpty().sortedBy { rank[it.key] ?: Int.MAX_VALUE }
            } catch (e: SecurityException) {
                emptyList()
            }
        }

        /** Takes the notification [key] away, as a swipe in the system's shade does. */
        fun dismiss(key: String) {
            try {
                connected?.cancelNotification(key)
            } catch (e: SecurityException) {
                // Access was taken back a moment ago.
            }
        }

        /** Whether the user allowed this listener in the system's settings. */
        fun isAllowed(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(context, BadgeListener::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
