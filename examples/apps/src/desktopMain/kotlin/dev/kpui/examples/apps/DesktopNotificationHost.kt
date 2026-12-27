package dev.kpui.examples.apps

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Notification
import dev.kpui.NotificationHost
import dev.kpui.NotificationResponse
import dev.kpui.NotificationStyle
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * The notifications of a program that runs on a Linux desktop, through libnotify's `notify-send`,
 * which waits for a click and prints it. That goes to [respond], on a thread of this class: a
 * notification is only good for as long as the program runs, so [close] takes them all away.
 *
 * What a desktop has no common way for is left out: a field for an answer in the notification (an
 * action with a `reply`), pictures, and the system's settings for one channel.
 *
 * @param appName what the desktop calls the program beside its notifications.
 * @param tool the command of `notify-send`, or in a test of something in its place.
 * @param closer tells the desktop to take the notification with that number away.
 */
@OptIn(ExperimentalKpuiApi::class)
class DesktopNotificationHost(
    private val appName: String,
    private val tool: List<String> = notifySend,
    private val closer: (Long) -> Unit = ::closeOnTheBus,
    private val respond: (NotificationResponse) -> Unit,
) : NotificationHost {
    /** One that is shown: what waits for a click on it, and its number on the desktop, `null` if that never came. */
    private class Shown(val waiting: Process) {
        private val given = CompletableFuture<Long?>()
        fun give(number: Long?) = given.complete(number)

        /** Known as soon as the desktop has taken the notification. Without it no other one takes its place, but a click still counts. */
        val number: Long? get() = try {
            given.get(NUMBER_MILLIS, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            null
        }
    }

    // Used by [worker] and by the threads that wait, hence the lock.
    private val shown = HashMap<String, Shown>()

    // One after the other, and not on the UI thread: a desktop may take its time to answer.
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "kpui-notifications").apply { isDaemon = true } }

    override fun post(notification: Notification) = later { show(notification) }

    override fun cancel(id: String) = later { take(id) }

    /** Takes away what is shown and shows nothing more. It waits a moment for that, since the program may end now. */
    fun close() {
        later { synchronized(shown) { shown.keys.toList() }.forEach(::take) }
        worker.shutdown()
        worker.awaitTermination(CLOSE_MILLIS, TimeUnit.MILLISECONDS)
    }

    private fun later(task: () -> Unit) {
        if (!worker.isShutdown) worker.execute(task)
    }

    private fun show(notification: Notification) {
        val before = synchronized(shown) { shown[notification.id] }
        val process = try {
            ProcessBuilder(tool + arguments(notification, appName, before?.number)).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        } catch (e: IOException) {
            System.err.println("kpui: could not show a notification: ${e.message}")
            return
        }
        process.outputStream.close()
        val now = Shown(process)
        synchronized(shown) { shown[notification.id] = now }
        Thread({
            // The number first, and the click whenever there is one. It ends without one when the user
            // puts the notification away, when another one takes its place, and where none can be shown.
            val action = runCatching {
                process.inputStream.bufferedReader().use {
                    now.give(it.readLine()?.trim()?.toLongOrNull())
                    it.readLine()?.trim()
                }
            }.getOrNull()
            now.give(null)
            synchronized(shown) { if (shown[notification.id] === now) shown.remove(notification.id) }
            if (!action.isNullOrEmpty()) {
                respond(NotificationResponse(notification.id, notification.channel.id, action.takeIf { it != OPEN }, target = notification.target))
            }
        }, "kpui-notification").apply { isDaemon = true }.start()
        if (before != null) {
            // The number is the new one's by then, so nobody clicks on the one before any more.
            now.number
            before.waiting.destroy()
        }
    }

    private fun take(id: String) {
        val gone = synchronized(shown) { shown.remove(id) } ?: return
        gone.number?.let(closer)
        gone.waiting.destroy()
    }

    companion object {
        /** Whether this desktop shows notifications: Linux with libnotify's tool. */
        val available: Boolean by lazy { System.getProperty("os.name").orEmpty().startsWith("Linux") && onPath("notify-send") }

        // notify-send keeps the number to itself until it ends, unless it writes to a terminal or is told to write by the line.
        private val notifySend: List<String> by lazy { if (onPath("stdbuf")) listOf("stdbuf", "-oL", "notify-send") else listOf("notify-send") }

        private fun onPath(tool: String) =
            System.getenv("PATH").orEmpty().split(File.pathSeparatorChar).any { it.isNotEmpty() && File(it, tool).canExecute() }

        /** What a click beside the buttons is called. "default" is the desktops' own word for it. */
        private const val OPEN = "default"
        private const val CLOSE_MILLIS = 1_000L
        private const val NUMBER_MILLIS = 2_000L

        /** What `notify-send` is told, to show [notification] in the place of the one with the number [replaces]. */
        internal fun arguments(notification: Notification, appName: String, replaces: Long?): List<String> = buildList {
            add("--print-id")
            add("--app-name=$appName")
            if (notification.style is NotificationStyle.Conversation) add("--category=im.received")
            if (replaces != null) add("--replace-id=$replaces")
            if (notification.alertOnce && replaces != null || !notification.channel.sound) add("--hint=boolean:suppress-sound:true")
            if (notification.ongoing) add("--expire-time=0")
            add("--action=$OPEN=Open")
            for (action in notification.actions) if (action.reply == null) add("--action=${action.id}=${action.label}")
            add("--")
            add(notification.title)
            // The text may hold marks of a simple HTML, so its own signs are written as such; the title may not.
            add(text(notification).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
        }

        private fun text(notification: Notification): String {
            val style = notification.style as? NotificationStyle.Conversation ?: return notification.text
            return style.messages.joinToString("\n") {
                when {
                    it.sender == null -> "${style.me}: ${it.text}"
                    style.conversationTitle != null -> "${it.sender}: ${it.text}"
                    // The title says who it is.
                    else -> it.text
                }
            }
        }

        private fun closeOnTheBus(number: Long) {
            try {
                ProcessBuilder(
                    "gdbus", "call", "--session", "--dest", "org.freedesktop.Notifications", "--object-path", "/org/freedesktop/Notifications",
                    "--method", "org.freedesktop.Notifications.CloseNotification", number.toString(),
                ).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor(CLOSE_MILLIS, TimeUnit.MILLISECONDS)
            } catch (_: IOException) {
                // Without gdbus it goes when the desktop takes it away, or the user.
            }
        }
    }
}
