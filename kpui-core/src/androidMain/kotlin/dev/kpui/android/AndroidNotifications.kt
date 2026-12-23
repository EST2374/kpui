package dev.kpui.android

import android.app.NotificationChannel as AndroidChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.LocusId
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Image
import dev.kpui.Kpui
import dev.kpui.Notification
import dev.kpui.NotificationAction
import dev.kpui.NotificationChannel
import dev.kpui.NotificationHost
import dev.kpui.NotificationImportance
import dev.kpui.NotificationResponse
import dev.kpui.NotificationStyle
import dev.kpui.Notifications
import java.util.concurrent.ConcurrentHashMap

/**
 * Shows [Kpui.notifications] through Android's `NotificationManager`. `KpuiView` installs one
 * with the defaults when no other host is set; an app that needs its own icon or opens
 * different activities for different notifications installs its own first, where its process
 * starts, so that a `BroadcastReceiver` that posts (an incoming SMS) finds it too:
 *
 * ```
 * class App : Application() {
 *     override fun onCreate() {
 *         super.onCreate()
 *         AndroidNotifications.install(this, smallIcon = R.drawable.ic_notification) { notification ->
 *             Intent(this, ConversationActivity::class.java)
 *         }
 *         Kpui.notifications.onResponse("messages") { response -> ... }
 *     }
 * }
 * ```
 *
 * A tap opens the activity [open] gives for the notification, directly (Android 12 and later
 * refuse an activity started from a receiver a notification called). Its intent carries the
 * response; the activity hands it on with [handleIntent] in `onCreate` and `onNewIntent`. The
 * buttons go to kpui's own receiver, which hands the press, and a reply's text, to
 * [Notifications.respond] without starting any activity.
 *
 * The app declares `android.permission.POST_NOTIFICATIONS` in its manifest and asks for it
 * ([Notifications.permissions]) on Android 13 and later; a call's full screen needs
 * `USE_FULL_SCREEN_INTENT`. Android identifies a notification by a number: this host uses the
 * hash of [Notification.id] ([androidId]), which a foreground service passes to
 * `startForeground` along with [build].
 *
 * @param smallIcon the icon in the status bar, a drawable or mipmap resource; the app's icon by
 *   default.
 * @param open the activity a tap on [Notification] opens; the app's launcher activity by
 *   default.
 */
@ExperimentalKpuiApi
class AndroidNotifications(
    context: Context,
    private val smallIcon: Int = context.applicationInfo.icon,
    private val open: ((Notification) -> Intent?)? = null,
) : NotificationHost {
    private val context: Context = context.applicationContext
    private val manager: NotificationManager = this.context.getSystemService(NotificationManager::class.java)

    // Channels already created by this process, by id: creating one again is cheap for Android
    // but not free, and a notification that updates every second would do it each time.
    private val created = ConcurrentHashMap<String, NotificationChannel>()

    // The conversation shortcuts published by this process, by key, with what they showed: a
    // conversation's notification is posted again for every message, and its shortcut only
    // changes with its name or picture.
    private val shortcuts = ConcurrentHashMap<String, Pair<String, Image?>>()

    override val permissions: List<String>
        get() = if (Build.VERSION.SDK_INT >= 33) listOf("android.permission.POST_NOTIFICATIONS") else emptyList()

    override fun post(notification: Notification) {
        // A notification Android refuses (no permission, a channel the user blocked, a full
        // screen without its permission) must not take the app down with it.
        try {
            manager.notify(androidId(notification.id), build(notification))
        } catch (e: RuntimeException) {
        }
    }

    override fun cancel(id: String) = manager.cancel(androidId(id))

    override fun openSettings(channel: NotificationChannel, conversationKey: String?, conversationName: String?): Boolean {
        val intent = when {
            Build.VERSION.SDK_INT >= 30 && conversationKey != null -> {
                ensureChannel(channel)
                val shortcut = SHORTCUT_PREFIX + conversationKey
                conversationChannel(channel, shortcut, conversationName ?: conversationKey)
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, channel.id)
                    .putExtra(Settings.EXTRA_CONVERSATION_ID, shortcut)
            }
            Build.VERSION.SDK_INT >= 26 -> {
                ensureChannel(channel)
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, channel.id)
            }
            else -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }

    /**
     * Makes the channel of conversation [shortcut] under [parent], unless Android has one
     * already (the user changed the conversation in the shade). Android's own settings make
     * one only when the user changes the conversation from its notification, which Samsung's
     * One UI does not offer; Google's Messages makes them itself the same way.
     */
    @android.annotation.TargetApi(30)
    private fun conversationChannel(parent: NotificationChannel, shortcut: String, name: String) {
        val existing = manager.getNotificationChannel(parent.id, shortcut)
        if (existing != null && existing.conversationId == shortcut) return
        val channel = androidChannel(parent, id = parent.id + ":" + shortcut, name = name)
        channel.setConversationId(parent.id, shortcut)
        manager.createNotificationChannel(channel)
    }

    private fun ensureChannel(channel: NotificationChannel) {
        if (Build.VERSION.SDK_INT >= 26 && created[channel.id] != channel) {
            manager.createNotificationChannel(androidChannel(channel))
            created[channel.id] = channel
        }
    }

    /**
     * Builds the Android notification for [notification] without posting it, creating its
     * channel: for a foreground service's `startForeground(androidId(id), build(notification))`.
     */
    fun build(notification: Notification): android.app.Notification {
        val channel = notification.channel
        ensureChannel(channel)
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(context, channel.id)
        } else {
            @Suppress("DEPRECATION")
            android.app.Notification.Builder(context).setPriority(priority(channel.importance))
        }
        val tap = tapIntent(notification)
        builder.setSmallIcon(smallIcon)
            .setContentTitle(notification.title)
            .setContentText(notification.text)
            .setAutoCancel(!notification.ongoing)
            .setOngoing(notification.ongoing)
            .setOnlyAlertOnce(notification.alertOnce)
        if (tap != null) builder.setContentIntent(tap)
        if (notification.time > 0) builder.setWhen(notification.time).setShowWhen(true)
        notification.group?.let { builder.setGroup(it) }
        if (notification.fullScreen && tap != null) builder.setFullScreenIntent(tap, true)
        when (val style = notification.style) {
            NotificationStyle.Text -> {
                builder.addActions(notification, notification.actions)
            }
            is NotificationStyle.Conversation -> {
                builder.setCategory(android.app.Notification.CATEGORY_MESSAGE)
                conversation(style)?.let { builder.setStyle(it) }
                val key = style.key
                val shortcut = if (key != null && Build.VERSION.SDK_INT >= 30) shortcut(notification, style, key) else null
                if (shortcut != null && Build.VERSION.SDK_INT >= 30) {
                    builder.setShortcutId(shortcut).setLocusId(LocusId(shortcut))
                } else {
                    // A conversation with a shortcut shows the shortcut's picture; others show it here.
                    iconOf(style.icon)?.let { builder.setLargeIcon(it) }
                }
                builder.addActions(notification, notification.actions)
            }
            is NotificationStyle.Call -> {
                builder.setCategory(android.app.Notification.CATEGORY_CALL)
                    .setVisibility(android.app.Notification.VISIBILITY_PUBLIC)
                val since = style.since
                if (since != null) builder.setUsesChronometer(true).setWhen(since).setShowWhen(true)
                val drawn = if (Build.VERSION.SDK_INT >= 31) call(builder, notification, style) else emptySet()
                builder.addActions(notification, notification.actions.filter { it.id !in drawn })
            }
            is NotificationStyle.Chronometer -> {
                builder.setUsesChronometer(true).setWhen(style.base).setShowWhen(true)
                builder.setChronometerCountDown(style.countDown)
                builder.addActions(notification, notification.actions)
            }
        }
        return builder.build()
    }

    private fun android.app.Notification.Builder.addActions(notification: Notification, actions: List<NotificationAction>) {
        for (action in actions) addAction(androidAction(notification, action))
    }

    private fun androidAction(notification: Notification, action: NotificationAction): android.app.Notification.Action {
        val reply = action.reply
        val pending = actionIntent(notification, action.id, mutable = reply != null)
        val builder = android.app.Notification.Action.Builder(null as android.graphics.drawable.Icon?, action.label, pending)
        if (reply != null) {
            builder.addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel(reply).build())
            if (Build.VERSION.SDK_INT >= 28) builder.setSemanticAction(android.app.Notification.Action.SEMANTIC_ACTION_REPLY)
        }
        builder.setAllowGeneratedReplies(reply != null)
        return builder.build()
    }

    private fun conversation(style: NotificationStyle.Conversation): android.app.Notification.Style? {
        if (Build.VERSION.SDK_INT >= 28) {
            val me = Person.Builder().setName(style.me).build()
            val messaging = android.app.Notification.MessagingStyle(me)
            style.conversationTitle?.let { messaging.setConversationTitle(it).setGroupConversation(true) }
            for (message in style.messages) {
                val sender = message.sender?.let { name ->
                    Person.Builder().setName(name).setKey(name).setIcon(iconOf(message.senderIcon)).build()
                }
                messaging.addMessage(android.app.Notification.MessagingStyle.Message(message.text, message.time, sender))
            }
            return messaging
        }
        @Suppress("DEPRECATION")
        val messaging = android.app.Notification.MessagingStyle(style.me)
        style.conversationTitle?.let { messaging.setConversationTitle(it) }
        for (message in style.messages) {
            @Suppress("DEPRECATION")
            messaging.addMessage(message.text, message.time, message.sender)
        }
        return messaging
    }

    /**
     * Publishes the long-lived shortcut that makes [style] a conversation for Android 11 and
     * later (its own place in the shade and its own settings), and answers its id, or `null`
     * when Android refused it. The shortcut opens what a tap on [notification] opens.
     */
    @android.annotation.TargetApi(30)
    private fun shortcut(notification: Notification, style: NotificationStyle.Conversation, key: String): String? {
        val id = SHORTCUT_PREFIX + key
        val label = style.conversationTitle ?: notification.title.ifEmpty { key }
        val shown = label to style.icon
        if (shortcuts[key] == shown) return id
        val intent = openIntent(notification) ?: return null
        // A shortcut's intent needs an action; Android starts it in a task of its own.
        if (intent.action == null) intent.action = Intent.ACTION_VIEW
        val people = style.messages.mapNotNull { m -> m.sender?.let { it to m.senderIcon } }.distinctBy { it.first }
            .map { (name, icon) -> Person.Builder().setName(name).setKey(name).setIcon(iconOf(icon)).build() }
        val builder = ShortcutInfo.Builder(context, id)
            .setShortLabel(label)
            .setLongLived(true)
            .setIntent(intent)
            .setLocusId(LocusId(id))
            .setCategories(setOf(ShortcutInfo.SHORTCUT_CATEGORY_CONVERSATION))
        if (people.isNotEmpty()) builder.setPersons(people.toTypedArray())
        iconOf(style.icon)?.let { builder.setIcon(it) }
        return try {
            context.getSystemService(ShortcutManager::class.java).pushDynamicShortcut(builder.build())
            shortcuts[key] = shown
            id
        } catch (e: RuntimeException) {
            // Too many shortcuts, a launcher that refuses them: the notification shows without.
            null
        }
    }

    private fun iconOf(image: Image?): Icon? {
        var bitmap = image?.platformImage as? Bitmap ?: return null
        // A bitmap that lives on the GPU cannot travel to the system's process with the notification.
        if (Build.VERSION.SDK_INT >= 26 && bitmap.config == Bitmap.Config.HARDWARE) {
            bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        }
        return Icon.createWithBitmap(bitmap)
    }

    /** Sets Android 12's `CallStyle` and answers the ids of the actions it draws itself. */
    private fun call(builder: android.app.Notification.Builder, notification: Notification, style: NotificationStyle.Call): Set<String> {
        val person = Person.Builder().setName(style.caller).setImportant(true).build()
        val answer = style.answer
        val decline = style.decline
        val hangUp = style.hangUp
        return when {
            answer != null && decline != null -> {
                builder.setStyle(
                    android.app.Notification.CallStyle.forIncomingCall(
                        person, actionIntent(notification, decline, false), actionIntent(notification, answer, false),
                    ),
                )
                setOf(answer, decline)
            }
            hangUp != null -> {
                builder.setStyle(android.app.Notification.CallStyle.forOngoingCall(person, actionIntent(notification, hangUp, false)))
                setOf(hangUp)
            }
            // Android's CallStyle needs both buttons of a ringing call; with one, plain buttons.
            else -> emptySet()
        }
    }

    /** The activity a tap on [notification] opens, with the response in its extras ([handleIntent]). */
    private fun openIntent(notification: Notification): Intent? {
        val intent = (open?.invoke(notification) ?: context.packageManager.getLaunchIntentForPackage(context.packageName))
            ?: return null
        intent.putExtra(EXTRA_ID, notification.id)
            .putExtra(EXTRA_CHANNEL, notification.channel.id)
            .putExtra(EXTRA_TARGET, notification.target)
        if (intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK == 0) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent
    }

    private fun tapIntent(notification: Notification): PendingIntent? {
        val intent = openIntent(notification) ?: return null
        // One pending intent per notification: Android keeps one per request code and intent,
        // so two notifications for the same activity would otherwise share their extras.
        return PendingIntent.getActivity(
            context, androidId(notification.id), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun actionIntent(notification: Notification, action: String, mutable: Boolean): PendingIntent {
        val intent = Intent(context, KpuiNotificationReceiver::class.java)
            // The action makes each button's intent distinct for Android's matching (extras do not).
            .setAction("dev.kpui.NOTIFICATION:${notification.id}:$action")
            .putExtra(EXTRA_ID, notification.id)
            .putExtra(EXTRA_CHANNEL, notification.channel.id)
            .putExtra(EXTRA_TARGET, notification.target)
            .putExtra(EXTRA_ACTION, action)
        // A reply's text is filled in by the system, so its intent must be mutable; it is
        // explicit (kpui's own receiver), which Android 14 requires of mutable ones.
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (mutable) 0 else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, (notification.id + ":" + action).hashCode(), intent, flags)
    }

    private fun androidChannel(channel: NotificationChannel, id: String = channel.id, name: String = channel.name): AndroidChannel {
        val importance = when (channel.importance) {
            NotificationImportance.Low -> NotificationManager.IMPORTANCE_LOW
            NotificationImportance.Default -> NotificationManager.IMPORTANCE_DEFAULT
            NotificationImportance.High -> NotificationManager.IMPORTANCE_HIGH
        }
        return AndroidChannel(id, name, importance).apply {
            if (channel.description.isNotEmpty()) description = channel.description
            if (!channel.sound) setSound(null, null)
            enableVibration(channel.vibrate)
        }
    }

    @Suppress("DEPRECATION")
    private fun priority(importance: NotificationImportance): Int = when (importance) {
        NotificationImportance.Low -> android.app.Notification.PRIORITY_LOW
        NotificationImportance.Default -> android.app.Notification.PRIORITY_DEFAULT
        NotificationImportance.High -> android.app.Notification.PRIORITY_HIGH
    }

    companion object {
        internal const val EXTRA_ID = "dev.kpui.notification.ID"
        internal const val EXTRA_CHANNEL = "dev.kpui.notification.CHANNEL"
        internal const val EXTRA_TARGET = "dev.kpui.notification.TARGET"
        internal const val EXTRA_ACTION = "dev.kpui.notification.ACTION"
        internal const val KEY_REPLY = "dev.kpui.notification.REPLY"
        private const val SHORTCUT_PREFIX = "dev.kpui.conversation:"

        /** The number Android knows the notification with this [id] by. */
        fun androidId(id: String): Int = id.hashCode()

        /**
         * Makes a host for [context] the one [Kpui.notifications] uses and answers it, replacing
         * the one it had. Call it where the process starts.
         */
        fun install(context: Context, smallIcon: Int = context.applicationInfo.icon, open: ((Notification) -> Intent?)? = null): AndroidNotifications =
            AndroidNotifications(context, smallIcon, open).also { Kpui.notifications.host = it }

        /** Installs a host with the defaults unless one is set; what `KpuiView` does. */
        internal fun installIfNone(context: Context) {
            if (Kpui.notifications.host === Notifications.None) {
                synchronized(this) {
                    if (Kpui.notifications.host === Notifications.None) Kpui.notifications.host = AndroidNotifications(context)
                }
            }
        }

        /**
         * Hands the response of a tapped notification to [Kpui.notifications] if [intent] is one
         * that a notification of this host opened, and answers whether it was. Call it in the
         * activity's `onCreate` and `onNewIntent`; it takes the response out of the intent, so an
         * activity that is created again does not see the tap twice.
         *
         * An intent the system started again from the recent apps is answered as one, but its
         * tap is not handed on: Android keeps a task's first intent as it came, extras and all,
         * and an app the user had left with back would open the notification's conversation
         * again, long after it was read.
         */
        fun handleIntent(intent: Intent?): Boolean {
            val id = intent?.getStringExtra(EXTRA_ID) ?: return false
            val channel = intent.getStringExtra(EXTRA_CHANNEL) ?: return false
            val target = intent.getStringExtra(EXTRA_TARGET)
            intent.removeExtra(EXTRA_ID)
            intent.removeExtra(EXTRA_CHANNEL)
            intent.removeExtra(EXTRA_TARGET)
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return true
            Kpui.notifications.respond(NotificationResponse(id, channel, target = target))
            return true
        }

        internal fun response(intent: Intent): NotificationResponse? {
            val id = intent.getStringExtra(EXTRA_ID) ?: return null
            val channel = intent.getStringExtra(EXTRA_CHANNEL) ?: return null
            val reply = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
            return NotificationResponse(id, channel, intent.getStringExtra(EXTRA_ACTION), reply, intent.getStringExtra(EXTRA_TARGET))
        }
    }
}

/**
 * Receives the presses of notification buttons that [AndroidNotifications] posted and hands
 * them to [Kpui.notifications]. Declared in kpui-core's manifest; not exported, since only
 * pending intents of the app itself reach it.
 */
@OptIn(ExperimentalKpuiApi::class)
class KpuiNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AndroidNotifications.installIfNone(context)
        val response = AndroidNotifications.response(intent) ?: return
        Kpui.notifications.respond(response)
    }
}
