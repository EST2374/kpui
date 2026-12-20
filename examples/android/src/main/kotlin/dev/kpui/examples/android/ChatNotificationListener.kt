package dev.kpui.examples.android

import android.app.Activity
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import dev.kpui.Kpui
import dev.kpui.examples.apps.messages.ChatAccess
import dev.kpui.examples.apps.messages.ChatActions
import dev.kpui.examples.apps.messages.ChatFile
import dev.kpui.examples.apps.messages.ChatNotice
import dev.kpui.examples.apps.messages.NoticeMessage
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.launch

/**
 * Reads the chat notifications of the phone's own messages app (APPS-ROADMAP.md, S8), while
 * the user allows it (Settings, notification access). RCS chats have no API; their
 * notifications are what any app with this access sees, as a watch does. Android hands this
 * service the notifications of every app: all but those of [SYSTEM_APPS] are passed over
 * unread, and what is read stays on the phone ([Messaging.Made.store]).
 *
 * Android binds the service by itself once the access is on, also after a restart of the
 * phone, without the app being opened. It only turns a notification into a [ChatNotice] and
 * keeps its buttons for [actions]; what happens with it is common code (`ChatMessages`).
 */
class ChatNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        // What waits in the shade already: its messages are read, and its buttons work again.
        val active = try {
            activeNotifications.orEmpty()
        } catch (e: SecurityException) {
            // Access was taken back a moment ago.
            emptyArray()
        }
        for (sbn in active) posted(sbn)
    }

    override fun onListenerDisconnected() {
        live.clear()
        conversations.clear()
        val messaging = Messaging.of(applicationContext)
        Messaging.scope.launch(Kpui.uiDispatcher) { messaging.store.disconnected() }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = posted(sbn)

    private fun posted(sbn: StatusBarNotification) {
        if (sbn.packageName !in SYSTEM_APPS) return
        val read = try {
            ChatNotices.read(this, sbn)
        } catch (e: RuntimeException) {
            // A notification built in a way this code did not expect must not end the listener.
            Log.w(TAG, "Could not read a chat notification", e)
            null
        } ?: return
        live[read.notice.key] = read
        conversations[sbn.key] = read.notice.key
        val messaging = Messaging.of(applicationContext)
        Messaging.scope.launch(Kpui.uiDispatcher) {
            try {
                messaging.chatArrival.posted(read.notice)
            } catch (e: Exception) {
                Log.e(TAG, "Could not keep a chat notification", e)
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        // The app took it away itself: the user opened the chat there, answered, or read it
        // elsewhere. A swipe in the shade says nothing about reading.
        removed(sbn, readThere = reason == REASON_APP_CANCEL || reason == REASON_APP_CANCEL_ALL)
    }

    // Before Android 8 the reason is not told.
    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (Build.VERSION.SDK_INT < 26) removed(sbn, readThere = false)
    }

    private fun removed(sbn: StatusBarNotification, readThere: Boolean) {
        if (sbn.packageName !in SYSTEM_APPS) return
        val key = conversations.remove(sbn.key) ?: return
        // A conversation may have moved to another notification meanwhile; then that one counts.
        if (conversations.containsValue(key)) return
        live.remove(key)
        val messaging = Messaging.of(applicationContext)
        Messaging.scope.launch(Kpui.uiDispatcher) {
            try {
                messaging.chatArrival.removed(key, readThere)
            } catch (e: Exception) {
                Log.e(TAG, "Could not note a chat notification that went", e)
            }
        }
    }

    companion object {
        private const val TAG = "kpui-chats"

        /** The messages apps whose notifications are read: Google's and Samsung's. Nothing else is looked at. */
        val SYSTEM_APPS = setOf("com.google.android.apps.messaging", "com.samsung.android.messaging")

        // The notifications shown now, by their conversation's key, and the conversation of
        // each notification by Android's key for it.
        private val live = ConcurrentHashMap<String, ChatNotices.Read>()
        private val conversations = ConcurrentHashMap<String, String>()

        /** Presses the buttons of the notifications that are shown. */
        fun actions(context: Context): ChatActions = object : ChatActions {
            private val app = context.applicationContext

            override fun reply(key: String, text: String): Boolean {
                val action = live[key]?.reply ?: return false
                val inputs = action.remoteInputs ?: return false
                val results = Bundle()
                for (input in inputs) results.putCharSequence(input.resultKey, text)
                val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                RemoteInput.addResultsToIntent(inputs, fill, results)
                return send(action.actionIntent, fill)
            }

            override fun markRead(key: String): Boolean {
                val action = live[key]?.markRead ?: return false
                return send(action.actionIntent, null)
            }

            private fun send(intent: PendingIntent?, fill: Intent?): Boolean = try {
                intent?.send(app, 0, fill)
                intent != null
            } catch (e: PendingIntent.CanceledException) {
                // The notification went a moment ago.
                false
            }
        }

        /** Whether the user allowed this listener in the system's settings. */
        fun isAllowed(context: Context): Boolean {
            val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
            val me = ComponentName(context, ChatNotificationListener::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}

/**
 * Turns a notification of a messages app into a [ChatNotice]. Chat notifications are
 * `MessagingStyle`: the latest messages of one conversation under `EXTRA_MESSAGES`, each with
 * its text, its time and its sender as a `Person` (a name, and often a `tel:` uri or the
 * contact's), the conversation's title, and whether it is a group. The shortcut id names the
 * conversation across notifications.
 */
internal object ChatNotices {
    /** What was read: the [notice], and the buttons that answer it and mark it read. */
    class Read(val notice: ChatNotice, val reply: Notification.Action?, val markRead: Notification.Action?)

    // The first number of the contact behind each `Person` uri, looked up once.
    private val numbers = ConcurrentHashMap<String, String>()

    fun read(context: Context, sbn: StatusBarNotification): Read? {
        val notification = sbn.notification
        // The line that stands for a bundle of notifications repeats what the others say, and
        // an ongoing one ("Messages is doing work") is no chat.
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 || sbn.isOngoing) return null
        val extras = notification.extras
        @Suppress("DEPRECATION")
        val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        @Suppress("DEPRECATION")
        val me = if (Build.VERSION.SDK_INT >= 28) extras.getParcelable<Person>(Notification.EXTRA_MESSAGING_PERSON) else null
        val shownTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val messages = when {
            bundles != null -> bundles.mapNotNull { (it as? Bundle)?.let { b -> messageOf(context, b, me) } }
            // An app that does not use the messaging style: the one message the notification shows.
            notification.category == Notification.CATEGORY_MESSAGE -> {
                val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
                val at = notification.`when`.takeIf { it > 0 } ?: sbn.postTime
                if (text.isNullOrBlank() || shownTitle.isBlank()) emptyList() else listOf(NoticeMessage(text, at, shownTitle))
            }
            else -> return null
        }
        if (messages.isEmpty()) return null
        val group = Build.VERSION.SDK_INT >= 28 && extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        val conversationTitle = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        // A chat of two has no title of its own: it is the other person's name.
        val title = conversationTitle?.takeIf { it.isNotBlank() && group }
            ?: messages.firstOrNull { !it.own && !it.sender.isNullOrBlank() }?.sender
            ?: conversationTitle?.takeIf { it.isNotBlank() }
            ?: shownTitle
        val key = (if (Build.VERSION.SDK_INT >= 26) notification.shortcutId else null) ?: sbn.tag ?: sbn.key
        val actions = notification.actions.orEmpty().toList() + Notification.WearableExtender(notification).actions
        val reply = actions.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        val markRead = if (Build.VERSION.SDK_INT >= 28) {
            actions.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ }
        } else {
            null
        }
        return Read(
            ChatNotice(key, title, messages, group, canReply = reply != null, canMarkRead = markRead != null),
            reply, markRead,
        )
    }

    // One message of the style, read with the untyped getters: the typed ones need API 33.
    @Suppress("DEPRECATION")
    private fun messageOf(context: Context, bundle: Bundle, me: Person?): NoticeMessage? {
        val person = if (Build.VERSION.SDK_INT >= 28) bundle.getParcelable<Person>("sender_person") else null
        val sender = (if (Build.VERSION.SDK_INT >= 28) person?.name else null) ?: bundle.getCharSequence("sender")
        // The user's own messages have no sender, or the user as sender.
        val own = when {
            person == null && sender == null -> true
            me == null || person == null || Build.VERSION.SDK_INT < 28 -> false
            me.key != null -> person.key == me.key
            else -> person.name?.toString() == me.name?.toString()
        }
        val text = bundle.getCharSequence("text")?.toString()?.takeIf { it.isNotBlank() }
            // A picture or a sound comes as a uri that only the system's shade may open: its kind stands for it.
            ?: bundle.getString("type")?.let { type ->
                when {
                    type.startsWith("image/") -> "Picture"
                    type.startsWith("video/") -> "Video"
                    type.startsWith("audio/") -> "Voice message"
                    else -> "Attachment"
                }
            }
            ?: return null
        val number = if (own || Build.VERSION.SDK_INT < 28) null else person?.uri?.let { numberOf(context, it) }
        return NoticeMessage(text, bundle.getLong("time"), if (own) null else sender?.toString(), number, own)
    }

    // The number a `Person` uri stands for: a `tel:` uri says it, a contact's uri leads to it.
    private fun numberOf(context: Context, uri: String): String? {
        if (uri.startsWith("tel:", ignoreCase = true)) return Uri.decode(uri.substring(4)).takeIf { it.isNotBlank() }
        if (!uri.startsWith("content://" + ContactsContract.AUTHORITY)) return null
        numbers[uri]?.let { return it.ifEmpty { null } }
        val found = try {
            val contact = ContactsContract.Contacts.lookupContact(context.contentResolver, Uri.parse(uri))
            if (contact == null) null else context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                arrayOf(ContentUris.parseId(contact).toString()),
                "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC",
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        } catch (e: SecurityException) {
            // Contacts are not allowed: the chat is matched by the name instead.
            null
        } catch (e: IllegalArgumentException) {
            null
        }
        numbers[uri] = found.orEmpty()
        return found?.takeIf { it.isNotBlank() }
    }
}

/**
 * The access to notifications on Android (S8): a switch in the system's "Notification access"
 * page, which opens for [ChatNotificationListener] alone where Android can (11 and later).
 */
class AndroidChatAccess(private val activity: Activity) : ChatAccess {
    /** The phone's own messages app by its usual name: the default SMS app, or the one installed while kpui is the default. */
    override val systemApp: String
        get() {
            val default = Telephony.Sms.getDefaultSmsPackage(activity)
            val known = listOf("com.google.android.apps.messaging" to "Google Messages", "com.samsung.android.messaging" to "Samsung Messages")
            known.firstOrNull { it.first == default }?.let { return it.second }
            return known.firstOrNull { installed(it.first) }?.second ?: "Google Messages"
        }

    private fun installed(name: String): Boolean = try {
        activity.packageManager.getPackageInfo(name, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    override fun allowed(): Boolean = ChatNotificationListener.isAllowed(activity)

    override fun openSettings() {
        val all = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        val intent = if (Build.VERSION.SDK_INT >= 30) {
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(activity, ChatNotificationListener::class.java).flattenToString(),
            )
        } else {
            all
        }
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            try {
                activity.startActivity(all)
            } catch (e: ActivityNotFoundException) {
                // A phone without the page: nothing to open.
            }
        }
    }
}

/** The captured chats' file in the app's private storage: lines added at its end. */
class AndroidChatFile(private val file: File) : ChatFile {
    override fun read(): List<String> = if (file.exists()) file.readLines() else emptyList()

    override fun append(lines: List<String>) {
        if (lines.isNotEmpty()) file.appendText(lines.joinToString("\n", postfix = "\n"))
    }

    // Written beside itself and moved into place, so that a crash leaves the old file whole.
    override fun write(lines: List<String>) {
        val next = File(file.parentFile, file.name + ".new")
        next.writeText(lines.joinToString("\n", postfix = "\n"))
        if (!next.renameTo(file)) {
            file.writeText(next.readText())
            next.delete()
        }
    }
}
