package dev.kpui

import kotlin.concurrent.Volatile

/**
 * A notification the system shows outside the app's windows: in the status bar and the shade on
 * Android. Post it with [Kpui.notifications]:
 *
 * ```
 * val messages = NotificationChannel("messages", "Messages", NotificationImportance.High)
 * Kpui.notifications.post(
 *     Notification(
 *         id = "conversation-42", channel = messages, title = "Anna", text = "See you at eight",
 *         target = "conversation/42",
 *         actions = listOf(NotificationAction("reply", "Reply", reply = "Message"), NotificationAction("read", "Mark as read")),
 *     ),
 * )
 * Kpui.notifications.onResponse("messages") { response -> /* response.action, response.reply */ }
 * ```
 *
 * Posting one with the [id] of a notification that is shown replaces it.
 *
 * @property id names the notification within the app; posting the same id again replaces it, and
 *   [Notifications.cancel] takes it away.
 * @property channel what kind of notification this is. On Android each channel is one the user can
 *   mute or change in the system's settings.
 * @property title the first line: a sender, a caller, what happened.
 * @property text the line below it.
 * @property target where a tap on it leads within the app, given back in
 *   [NotificationResponse.target]; `null` opens the app as it is.
 * @property actions the buttons under it.
 * @property style how the system lays it out: plain text, a conversation, a call or a running
 *   clock.
 * @property group notifications with the same group are shown together where the platform bundles
 *   them.
 * @property time when it happened, in milliseconds since 1970 (UTC); `0` means when it is posted.
 * @property alertOnce only the first post of it makes a sound or vibrates; posting it again
 *   with the same id updates it quietly: a reply sent, a count that went down, a call's state.
 * @property ongoing the user cannot swipe it away: a call, a timer that runs.
 * @property fullScreen shows the app's screen at once, over the lock screen, instead of a banner,
 *   where the platform allows it (Android: a full-screen intent, which needs
 *   `USE_FULL_SCREEN_INTENT`): an incoming call, a ringing alarm.
 */
class Notification(
    val id: String,
    val channel: NotificationChannel,
    val title: String,
    val text: String = "",
    val target: String? = null,
    val actions: List<NotificationAction> = emptyList(),
    val style: NotificationStyle = NotificationStyle.Text,
    val group: String? = null,
    val time: Long = 0L,
    val alertOnce: Boolean = false,
    val ongoing: Boolean = false,
    val fullScreen: Boolean = false,
) {
    init {
        require(id.isNotEmpty()) { "A Notification needs an id" }
        val ids = actions.map { it.id }
        require(ids.size == ids.toSet().size) { "Two actions of notification '$id' have the same id: $ids" }
        if (style is NotificationStyle.Call) {
            for (action in listOfNotNull(style.answer, style.decline, style.hangUp)) {
                require(action in ids) { "The call of notification '$id' names action '$action', which it does not have" }
            }
        }
    }

    override fun toString(): String = "Notification($id, ${channel.id}, \"$title\", \"$text\", actions=${actions.map { it.id }}, $style)"
}

/**
 * A kind of notification, which the user can turn off or change on its own (Android's
 * notification channels, created the first time one of its notifications is posted). Keep the
 * [id] for good: Android remembers what the user chose per id, and an app cannot change a
 * channel's [importance], [sound] or [vibrate] once it exists.
 *
 * @property id names the channel within the app.
 * @property name what the system's settings call it ("Messages", "Incoming calls").
 * @property importance how much it may interrupt.
 * @property description a sentence under its name in the system's settings.
 * @property sound whether its notifications make the system's notification sound. A phone app
 *   leaves ringing to the system, which rings as its own settings say, and turns this off.
 * @property vibrate whether they vibrate.
 */
class NotificationChannel(
    val id: String,
    val name: String,
    val importance: NotificationImportance = NotificationImportance.Default,
    val description: String = "",
    val sound: Boolean = true,
    val vibrate: Boolean = true,
) {
    init {
        require(id.isNotEmpty()) { "A NotificationChannel needs an id" }
    }

    override fun equals(other: Any?): Boolean = other is NotificationChannel && other.id == id && other.name == name &&
        other.importance == importance && other.description == description && other.sound == sound && other.vibrate == vibrate

    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = "NotificationChannel($id, \"$name\", $importance)"
}

/** How much the notifications of a [NotificationChannel] may interrupt. */
enum class NotificationImportance {
    /** In the shade only, without a sound or an icon in the status bar: a download that runs. */
    Low,

    /** In the status bar and the shade, with a sound: most notifications. */
    Default,

    /** Also shown as a banner over what is on screen: a message, a call. */
    High,
}

/**
 * A button under a notification. The user's press comes back as a [NotificationResponse] with
 * this [id] in [NotificationResponse.action].
 *
 * @property id names the action within its notification.
 * @property label the button's text.
 * @property reply where not `null`, the button opens a text field with this hint (Android's
 *   `RemoteInput`), and the text comes back in [NotificationResponse.reply].
 */
class NotificationAction(val id: String, val label: String, val reply: String? = null) {
    init {
        require(id.isNotEmpty()) { "A NotificationAction needs an id" }
    }

    override fun equals(other: Any?): Boolean = other is NotificationAction && other.id == id && other.label == label && other.reply == reply
    override fun hashCode(): Int = id.hashCode()
    override fun toString(): String = "NotificationAction($id, \"$label\"${if (reply != null) ", reply" else ""})"
}

/** How the system lays out a [Notification]. */
sealed class NotificationStyle {
    /** The title and the text. */
    data object Text : NotificationStyle()

    /**
     * A conversation: the latest [messages], oldest first, each with its sender (Android's
     * `MessagingStyle`). The notification's title and text are what platforms without the style
     * show.
     *
     * @property me how the user is named where their own messages show (a reply just sent).
     * @property conversationTitle the name of a group conversation; `null` for one with a single
     *   person, whose name the messages carry.
     * @property key names the conversation for good (a thread's id), so that the system knows it
     *   as one: Android 11 and later show it among the conversations at the top of the shade,
     *   and the user can make it a priority, silence it or turn it off on its own in the
     *   system's settings, which keep a channel for it that the app does not have to create.
     *   It is published as a long-lived conversation shortcut that opens what a tap opens.
     *   `null` leaves the notification an ordinary one of its channel.
     * @property icon the picture of the conversation: the contact's photo, a group's picture.
     *   Android shows it beside the notification and on the conversation's shortcut.
     */
    class Conversation(
        val messages: List<NotificationMessage>,
        val me: String = "You",
        val conversationTitle: String? = null,
        val key: String? = null,
        val icon: Image? = null,
    ) : NotificationStyle() {
        init {
            require(key == null || key.isNotEmpty()) { "The key of a conversation must not be empty" }
        }

        override fun toString(): String = "Conversation(${messages.size} messages)"
    }

    /**
     * A phone call (Android's `CallStyle` from version 12 on, plain buttons before): an incoming
     * call has [answer] and [decline], an ongoing one [hangUp], each the id of one of the
     * notification's [Notification.actions], which the platform draws in its own way.
     *
     * @property caller the name or number of the other side.
     * @property since when the call was answered, in milliseconds since 1970 (UTC), for a timer
     *   that counts up; `null` before.
     */
    class Call(
        val caller: String,
        val answer: String? = null,
        val decline: String? = null,
        val hangUp: String? = null,
        val since: Long? = null,
    ) : NotificationStyle() {
        /** Whether the call is still ringing: it has an [answer]. */
        val incoming: Boolean get() = answer != null

        override fun toString(): String = "Call(\"$caller\", ${if (incoming) "incoming" else "ongoing"})"
    }

    /**
     * A clock that the system counts, without the app posting again: the time since [base]
     * (a stopwatch), or with [countDown] the time left until it (a timer). Android shows it in
     * place of the notification's time (`setUsesChronometer`).
     *
     * @property base milliseconds since 1970 (UTC) that it counts from, or to.
     */
    class Chronometer(val base: Long, val countDown: Boolean = false) : NotificationStyle() {
        override fun equals(other: Any?): Boolean = other is Chronometer && base == other.base && countDown == other.countDown
        override fun hashCode(): Int = base.hashCode() * 31 + countDown.hashCode()
        override fun toString(): String = "Chronometer($base${if (countDown) ", countDown" else ""})"
    }
}

/**
 * One message of a [NotificationStyle.Conversation].
 *
 * @property sender who wrote it; `null` for the user's own message.
 * @property time when, in milliseconds since 1970 (UTC).
 * @property senderIcon the sender's picture (a contact's photo), shown beside their messages
 *   where the platform does; `null` shows their initial.
 */
class NotificationMessage(val text: String, val time: Long, val sender: String?, val senderIcon: Image? = null) {
    override fun equals(other: Any?): Boolean = other is NotificationMessage && other.text == text && other.time == time &&
        other.sender == sender && other.senderIcon === senderIcon
    override fun hashCode(): Int = text.hashCode() * 31 + time.hashCode()
    override fun toString(): String = "NotificationMessage(\"$text\", $time, $sender)"
}

/**
 * What the user did with a notification: tapped it ([action] `null`) or pressed one of its
 * buttons, with the text they wrote if the button takes a [reply][NotificationAction.reply].
 *
 * @property id the [Notification.id].
 * @property channel the id of its [NotificationChannel].
 * @property action the [NotificationAction.id] pressed, or `null` for a tap on the notification.
 * @property reply the text written into a reply action's field.
 * @property target the notification's [Notification.target].
 */
class NotificationResponse(
    val id: String,
    val channel: String,
    val action: String? = null,
    val reply: String? = null,
    val target: String? = null,
) {
    override fun equals(other: Any?): Boolean = other is NotificationResponse && other.id == id && other.channel == channel &&
        other.action == action && other.reply == reply && other.target == target

    override fun hashCode(): Int = id.hashCode() * 31 + (action?.hashCode() ?: 0)
    override fun toString(): String = "NotificationResponse($id, $channel, action=$action, reply=$reply, target=$target)"
}

/**
 * Shows notifications for [Notifications]: on Android `dev.kpui.android.AndroidNotifications`, on a
 * Linux desktop [FreedesktopNotifications], in tests a [RecordedNotifications]. Hosts are called on any thread; what they post must be
 * safe to post from there.
 */
@ExperimentalKpuiApi
interface NotificationHost {
    /** Shows [notification], replacing one with the same id. */
    fun post(notification: Notification)

    /** Takes away the notification with this id, if it is shown. */
    fun cancel(id: String)

    /**
     * Opens the system's settings for [channel], or for one conversation of it, named by its
     * [NotificationStyle.Conversation.key] ([conversationKey]) and called [conversationName]
     * there; answers whether a page opened. See [Notifications.openSettings].
     */
    fun openSettings(channel: NotificationChannel, conversationKey: String?, conversationName: String?): Boolean = false

    /**
     * The runtime permissions the app needs before notifications show, by their platform names
     * (Android 13+: `android.permission.POST_NOTIFICATIONS`); ask for them with [Window.ask] and a
     * [PermissionRequest]. Empty where none is needed.
     */
    val permissions: List<String> get() = emptyList()
}

/**
 * The notifications of the whole app: [Kpui.notifications]. A platform host shows them
 * ([host]): on Android by itself, on a Linux desktop once the program has said its name with
 * `DesktopNotifications.install` (JVM) or `NativeNotifications.install` (native). Where there is
 * none (Windows, macOS and the browser, so far) posting does nothing.
 *
 * What the user does with one comes back through [onResponse], per channel. A response that
 * arrives before its channel has a handler waits for it: on Android a reply can start the
 * app's process anew, without any window, so register the handlers where the process starts
 * (an `Application`'s `onCreate`), not only in an activity.
 */
class Notifications internal constructor() {
    private val lock = ThreadLock()
    private val handlers = HashMap<String, (NotificationResponse) -> Unit>()
    private val waiting = ArrayList<NotificationResponse>()

    /**
     * Shows the notifications. Android's `KpuiView` installs `AndroidNotifications` when it is
     * still [None]; a test sets a [RecordedNotifications].
     */
    @ExperimentalKpuiApi
    @Volatile
    var host: NotificationHost = None

    /** The runtime permissions the [host] needs before anything shows ([NotificationHost.permissions]). */
    @OptIn(ExperimentalKpuiApi::class)
    val permissions: List<String> get() = host.permissions

    /** Shows [notification], or replaces the one shown with its id. Safe from any thread. */
    @OptIn(ExperimentalKpuiApi::class)
    fun post(notification: Notification) = host.post(notification)

    /** Takes away the notification with [id], if it is shown. Safe from any thread. */
    @OptIn(ExperimentalKpuiApi::class)
    fun cancel(id: String) = host.cancel(id)

    /**
     * Opens the system's settings for [channel], where the user turns its notifications off or
     * changes their sound, and answers whether a page opened (`false` where the platform has
     * none). With a [conversationKey], the [NotificationStyle.Conversation.key] of a
     * conversation, it opens that conversation's own settings instead: on Android 11 and later
     * the conversation gets a channel of its own under [channel], called [conversationName],
     * which its notifications use from then on. A menu entry such as "Notifications" in a
     * conversation calls it, since not every phone offers the conversation's settings from the
     * notification itself (Samsung's One UI does not).
     */
    @OptIn(ExperimentalKpuiApi::class)
    fun openSettings(channel: NotificationChannel, conversationKey: String? = null, conversationName: String? = null): Boolean =
        host.openSettings(channel, conversationKey, conversationName)

    /**
     * Handles what the user does with the notifications of [channel] (its
     * [NotificationChannel.id]), replacing the handler it had; `null` removes it. Responses that
     * waited for the channel are handed over at once, in the order they came.
     *
     * The handler runs on the thread the platform answers on (Android's main thread, a desktop
     * program's UI thread). After a
     * reply the platform shows the notification as busy until the app posts it again (with the
     * reply among its messages, say) or cancels it.
     */
    fun onResponse(channel: String, handler: ((NotificationResponse) -> Unit)?) {
        if (handler == null) {
            lock.locked { handlers.remove(channel) }
            return
        }
        val ready = lock.locked {
            handlers[channel] = handler
            val mine = waiting.filter { it.channel == channel }
            waiting.removeAll { it.channel == channel }
            mine
        }
        for (response in ready) handler(response)
    }

    /**
     * Hands [response] to its channel's handler, or keeps it until there is one. Hosts call this
     * when the user taps a notification or presses one of its buttons; tests may call it to act
     * as the user.
     */
    fun respond(response: NotificationResponse) {
        val handler = lock.locked {
            handlers[response.channel] ?: run {
                waiting.add(response)
                null
            }
        }
        handler?.invoke(response)
    }

    /** The host of platforms without notifications: posting does nothing. */
    @ExperimentalKpuiApi
    object None : NotificationHost {
        override fun post(notification: Notification) {}
        override fun cancel(id: String) {}
    }
}

/**
 * A [NotificationHost] that only remembers what is shown, for tests and the desktop examples:
 * set it as [Notifications.host] and look at [shown].
 */
@ExperimentalKpuiApi
class RecordedNotifications : NotificationHost {
    private val lock = ThreadLock()
    private val current = LinkedHashMap<String, Notification>()
    private val all = ArrayList<Notification>()

    /** The notifications shown now, in the order they were first posted. */
    val shown: List<Notification> get() = lock.locked { current.values.toList() }

    /** Every notification posted, updates included, oldest first. */
    val posted: List<Notification> get() = lock.locked { all.toList() }

    /** The notification shown with [id], or `null`. */
    operator fun get(id: String): Notification? = lock.locked { current[id] }

    /**
     * The settings pages asked for with [openSettings], oldest first: the channel's id and the
     * conversation's key, `null` for the channel's own page.
     */
    val settingsOpened: List<Pair<String, String?>> get() = lock.locked { settings.toList() }

    private val settings = ArrayList<Pair<String, String?>>()

    override fun openSettings(channel: NotificationChannel, conversationKey: String?, conversationName: String?): Boolean = lock.locked {
        settings.add(channel.id to conversationKey)
        true
    }

    override fun post(notification: Notification) = lock.locked {
        current[notification.id] = notification
        all.add(notification)
        Unit
    }

    override fun cancel(id: String) = lock.locked {
        current.remove(id)
        Unit
    }
}
