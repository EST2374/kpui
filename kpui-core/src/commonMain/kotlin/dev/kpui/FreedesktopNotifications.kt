package dev.kpui

import kotlin.math.roundToInt

/**
 * Shows [Kpui.notifications] on a Linux desktop: GNOME, KDE, and what shows notifications in the
 * others (a bar, dunst, mako). It speaks to them over the session's D-Bus
 * (`org.freedesktop.Notifications`), without a library or a program between them. A program
 * installs it with `DesktopNotifications.install` on the JVM and `NativeNotifications.install` in
 * a native program, which share this class.
 *
 * What a desktop has a way for:
 * - A click on a notification and its buttons come back as [NotificationResponse]s. They come
 *   only while the program runs, so [close] takes away what is still shown.
 * - A [NotificationAction.reply] is a field in the notification where the desktop has one (KDE);
 *   elsewhere that action is left out, and a click leads into the program.
 * - A conversation is its messages, one per line, with the picture of [NotificationStyle.Conversation.icon].
 * - [NotificationImportance.Low] is what a desktop may keep quiet about; a call and a
 *   [Notification.fullScreen] notification are urgent, which most desktops leave on the screen
 *   until the user has seen to it, as they do with an [ongoing][Notification.ongoing] one.
 *
 * A clock that runs ([NotificationStyle.Chronometer]) shows the notification's text only, and there
 * is no settings page for one channel. While nothing on the desktop shows notifications, just after
 * signing in for one, the latest ones wait for it.
 *
 * Posting never waits. A thread of its own, started with the first notification, listens to the bus.
 */
@ExperimentalKpuiApi
class FreedesktopNotifications internal constructor(
    private val app: String,
    private val name: String,
    private val icon: String,
    private val connect: () -> BusSocket?,
    private val startThread: (() -> Unit) -> ((Long) -> Unit),
    private val respond: (NotificationResponse) -> Unit,
) : NotificationHost {
    /** A notification of the program by its id. At most one call for it is on its way at a time. */
    private class Entry(val id: String) {
        /** Its number on the desktop, 0 while it is not shown. */
        var number = 0L
        var shown: Notification? = null

        /** What is to be shown next. Of several posts in a row only the last one goes out. */
        var next: Notification? = null
        var gone = false
        var underWay = false
    }

    // Everything below is used by the threads that post and by the one that listens. Nothing
    // of the app is called while it is held.
    private val lock = ThreadLock()
    private val entries = LinkedHashMap<String, Entry>()
    private var join: ((Long) -> Unit)? = null
    private var socket: BusSocket? = null
    private var client: BusClient? = null

    /** What the desktop says it can do; `null` until it has, and while nobody there shows notifications. */
    private var abilities: Set<String>? = null
    private var asking = false

    /** Counts whom the desktop has had to show them, for answers of one that is gone. */
    private var owner = 0
    private var closed = false
    private var leaving = false

    override fun post(notification: Notification) = lock.locked {
        if (closed) return@locked
        val entry = entries.getOrPut(notification.id) { Entry(notification.id) }
        entry.next = notification
        entry.gone = false
        if (join == null) join = startThread(::listen)
        if (abilities != null) advance(entry) else {
            // Nobody took them so far; those that wait longest are news no more.
            val waiting = entries.values.filter { it.number == 0L && !it.underWay }
            if (waiting.size > MOST_WAITING) entries.remove(waiting.first().id)
            if (client != null) askForAbilities()
        }
    }

    override fun cancel(id: String) = lock.locked {
        val entry = entries[id] ?: return@locked
        entry.next = null
        entry.gone = true
        if (entry.number == 0L && !entry.underWay) entries.remove(id) else advance(entry)
    }

    /**
     * Takes away what is shown, unless [keep] leaves it there, where a click then does nothing
     * any more, and ends the connection. It waits for that a moment, since the program may end
     * now. Nothing is shown afterwards.
     */
    fun close(keep: Boolean = false) {
        val wait = lock.locked {
            if (closed) return
            closed = true
            if (!keep) for (id in entries.keys.toList()) {
                val entry = entries.getValue(id)
                entry.next = null
                entry.gone = true
                if (entry.number == 0L && !entry.underWay) entries.remove(id) else advance(entry)
            }
            leaveIfDone()
            join
        }
        wait?.invoke(CLOSE_MILLIS)
        lock.locked { socket?.end() }
    }

    // ---------------------------------------------------------------------------------------
    // The thread that listens
    // ---------------------------------------------------------------------------------------

    private fun listen() {
        val socket = connect()
        if (socket != null) {
            val client = BusClient(socket::write, ::signal)
            client.start()
            client.match("type='signal',sender='$SERVICE',interface='$SERVICE'")
            client.match("type='signal',sender='${BusClient.BUS}',member='NameOwnerChanged',arg0='$SERVICE'")
            lock.locked {
                this.socket = socket
                this.client = client
                askForAbilities()
            }
            val bytes = ByteArray(4096)
            while (true) {
                val count = socket.read(bytes)
                if (count <= 0 || !client.receive(bytes, count)) break
            }
            // From here on nobody writes, nor ends it under its reader's hands.
            client.end()
            lock.locked { this.socket = null }
            socket.close()
        }
        // The session has ended, or there is none. The next post tries again.
        lock.locked {
            this.client = null
            abilities = null
            asking = false
            entries.clear()
            if (!closed) join = null
        }
    }

    private fun askForAbilities() {
        val client = client ?: return
        if (asking || abilities != null) return
        asking = true
        val asked = owner
        client.call(SERVICE, PATH, SERVICE, "GetCapabilities") { answer ->
            lock.locked {
                if (asked != owner) return@locked
                asking = false
                if (answer?.type == BusMessage.RETURN) {
                    abilities = (answer.args.firstOrNull() as? List<*>).orEmpty().filterIsInstance<String>().toSet()
                    entries.values.toList().forEach(::advance)
                }
                leaveIfDone()
            }
        }
    }

    /** Sends what is to be done for [entry] now, if anything; for the holder of the lock. */
    private fun advance(entry: Entry) {
        val client = client ?: return
        val abilities = abilities ?: return
        if (entry.underWay) return
        val next = entry.next
        if (next == null) {
            if (!entry.gone) return
            if (entry.number != 0L) client.call(SERVICE, PATH, SERVICE, "CloseNotification", "u", listOf(entry.number))
            entries.remove(entry.id)
            return
        }
        entry.next = null
        entry.underWay = true
        val sentTo = owner
        client.call(SERVICE, PATH, SERVICE, "Notify", "susssasa{sv}i", notifyArguments(next, entry.number, abilities)) { answer ->
            lock.locked {
                entry.underWay = false
                val number = answer?.args?.firstOrNull() as? Long
                if (answer?.type == BusMessage.RETURN && number != null && sentTo == owner) {
                    entry.number = number
                    entry.shown = next
                } else {
                    entry.number = 0L
                    entry.shown = null
                    // Whoever shows them now has not heard of it; a refusal stays one.
                    if (sentTo != owner && entry.next == null && !entry.gone) entry.next = next
                }
                if (entry.next == null && entry.number == 0L) entries.remove(entry.id) else advance(entry)
                leaveIfDone()
            }
        }
    }

    private fun signal(message: BusMessage) {
        val response = lock.locked {
            if (message.face == BusClient.BUS) {
                if (message.member == "NameOwnerChanged" && message.args.firstOrNull() == SERVICE) ownerChanged(there = message.args.getOrNull(2) != "")
                return@locked null
            }
            if (message.face != SERVICE) return@locked null
            val number = message.args.firstOrNull() as? Long ?: return@locked null
            val entry = entries.values.find { it.number == number } ?: return@locked null
            when (message.member) {
                "NotificationClosed" -> {
                    entry.number = 0L
                    entry.shown = null
                    if (entry.next == null && !entry.underWay) entries.remove(entry.id)
                    null
                }
                "ActionInvoked" -> {
                    val key = message.args.getOrNull(1) as? String
                    // What it was when the user pressed; its answer for a newer one has not come yet.
                    entry.shown?.let { shown ->
                        val action = shown.actions.find { keyOf(it.id) == key }
                        if (action == null && key != OPEN) null
                        else NotificationResponse(shown.id, shown.channel.id, action?.id, target = shown.target)
                    }
                }
                "NotificationReplied" -> entry.shown?.let { shown ->
                    val action = shown.actions.find { it.reply != null } ?: return@let null
                    NotificationResponse(shown.id, shown.channel.id, action.id, message.args.getOrNull(1) as? String, shown.target)
                }
                else -> null
            }
        }
        if (response != null) respond(response)
    }

    // Whoever comes next knows none of what the one before has shown.
    private fun ownerChanged(there: Boolean) {
        owner++
        abilities = null
        asking = false
        for (entry in entries.values.toList()) {
            entry.number = 0L
            entry.shown = null
            if (entry.next == null && !entry.underWay) entries.remove(entry.id)
        }
        if (there) askForAbilities()
    }

    /** Ends the connection once everything has gone out after [close]. */
    private fun leaveIfDone() {
        val client = client ?: return
        if (!closed || leaving || asking || entries.values.any { it.underWay } || abilities != null && entries.values.any { it.next != null }) return
        leaving = true
        // The bus takes the messages in their order: with this answer it has passed on the others.
        client.call(BusClient.BUS, "/org/freedesktop/DBus", BusClient.BUS, "GetId") { lock.locked { socket?.end() } }
    }

    // ---------------------------------------------------------------------------------------
    // What a notification is on a desktop
    // ---------------------------------------------------------------------------------------

    private fun notifyArguments(notification: Notification, replaces: Long, abilities: Set<String>): List<Any?> {
        val style = notification.style
        val answers = "inline-reply" in abilities
        val actions = ArrayList<String>()
        if ("actions" in abilities) {
            actions += listOf(OPEN, "Open")
            // A desktop with a field has one for each notification.
            val reply = notification.actions.find { it.reply != null }
            for (action in notification.actions) when {
                action.reply == null -> actions += listOf(keyOf(action.id), action.label)
                answers && action === reply -> actions += listOf(REPLY, action.label)
            }
        }
        val urgent = notification.fullScreen || style is NotificationStyle.Call && style.incoming
        val hints = LinkedHashMap<String, BusVariant>()
        hints["desktop-entry"] = BusVariant("s", app)
        hints["urgency"] = BusVariant("y", (if (urgent) 2 else if (notification.channel.importance == NotificationImportance.Low) 0 else 1).toByte())
        when (style) {
            is NotificationStyle.Conversation -> hints["category"] = BusVariant("s", "im.received")
            is NotificationStyle.Call -> hints["category"] = BusVariant("s", if (style.incoming) "call.incoming" else "call")
            else -> {}
        }
        if (notification.alertOnce && replaces != 0L || !notification.channel.sound) hints["suppress-sound"] = BusVariant("b", true)
        // A press on a button does not end what goes on.
        if (notification.ongoing) hints["resident"] = BusVariant("b", true)
        if (answers) notification.actions.firstNotNullOfOrNull { it.reply }?.let { hints["x-kde-reply-placeholder-text"] = BusVariant("s", it) }
        if (style is NotificationStyle.Conversation) {
            val picture = style.icon ?: style.messages.lastOrNull()?.senderIcon
            picture?.let(::pictureHint)?.let { hints["image-data"] = it }
        }
        val stays = notification.ongoing || notification.fullScreen || style is NotificationStyle.Call
        // The text may hold marks of a simple HTML where a desktop reads them; the title never does.
        val text = textOf(notification).let { if ("body-markup" in abilities) escaped(it) else it }
        return listOf(name, replaces, icon, notification.title, text, actions, hints, if (stays) 0 else -1)
    }

    internal companion object {
        const val SERVICE = "org.freedesktop.Notifications"
        const val PATH = "/org/freedesktop/Notifications"

        /** What a click beside the buttons is called: the desktops' own word for it. */
        const val OPEN = "default"

        /** KDE's word for the button that opens a field. */
        const val REPLY = "inline-reply"
        const val MOST_WAITING = 32
        private const val CLOSE_MILLIS = 1_000L

        /** No desktop shows them larger, and each is sent anew with every message. */
        const val PICTURE = 128

        private fun keyOf(action: String) = if (action == OPEN || action == REPLY) "kpui-$action" else action

        private fun escaped(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

        private fun textOf(notification: Notification): String {
            val style = notification.style as? NotificationStyle.Conversation ?: return notification.text
            if (style.messages.isEmpty()) return notification.text
            return style.messages.joinToString("\n") {
                when {
                    it.sender == null -> "${style.me}: ${it.text}"
                    style.conversationTitle != null -> "${it.sender}: ${it.text}"
                    // The title says who it is.
                    else -> it.text
                }
            }
        }

        /** [image] as the hint wants it: width, height, bytes per row, alpha, bits, channels, RGBA; at most [PICTURE] on a side. */
        internal fun pictureHint(image: Image): BusVariant? {
            val pixels = imagePixels(image) ?: return null
            if (image.width <= 0 || image.height <= 0 || pixels.size < image.width * image.height) return null
            val scale = minOf(1f, PICTURE.toFloat() / maxOf(image.width, image.height))
            val width = (image.width * scale).roundToInt().coerceAtLeast(1)
            val height = (image.height * scale).roundToInt().coerceAtLeast(1)
            val bytes = ByteArray(width * height * 4)
            for (y in 0 until height) for (x in 0 until width) {
                // The mean of the pixels that fall into this one, each counting by its alpha.
                val left = x * image.width / width
                val right = maxOf(left + 1, (x + 1) * image.width / width)
                val top = y * image.height / height
                val bottom = maxOf(top + 1, (y + 1) * image.height / height)
                var alpha = 0L
                var red = 0L
                var green = 0L
                var blue = 0L
                for (row in top until bottom) for (column in left until right) {
                    val pixel = pixels[row * image.width + column]
                    val a = pixel ushr 24
                    alpha += a
                    red += a * (pixel shr 16 and 0xff)
                    green += a * (pixel shr 8 and 0xff)
                    blue += a * (pixel and 0xff)
                }
                val at = (y * width + x) * 4
                if (alpha > 0) {
                    bytes[at] = (red / alpha).toByte()
                    bytes[at + 1] = (green / alpha).toByte()
                    bytes[at + 2] = (blue / alpha).toByte()
                }
                bytes[at + 3] = (alpha / ((right - left) * (bottom - top))).toByte()
            }
            return BusVariant("(iiibiiay)", listOf(width, height, width * 4, true, 8, 4, bytes))
        }
    }
}

/**
 * A [FreedesktopNotifications] for a platform's host. [connect] opens the session's bus, on the
 * thread that then listens to it: [startThread] runs its block on one of its own, and what it
 * returns waits for the end of that, so many milliseconds at most. [respond] runs on that thread.
 */
@InternalKpuiApi
@ExperimentalKpuiApi
fun freedesktopNotifications(
    app: String,
    name: String,
    icon: String,
    connect: () -> BusSocket?,
    startThread: (() -> Unit) -> ((Long) -> Unit),
    respond: (NotificationResponse) -> Unit,
): FreedesktopNotifications = FreedesktopNotifications(app, name, icon, connect, startThread, respond)
