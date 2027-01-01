package dev.kpui.native

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.FreedesktopNotifications
import dev.kpui.Kpui
import dev.kpui.NotificationResponse
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Runnable

/**
 * Lets a native program show [Kpui.notifications], as `dev.kpui.desktop.DesktopNotifications` does on
 * the JVM. As with [NativeStorage] it says once at the start who it is:
 *
 * ```
 * fun main() {
 *     NativeNotifications.install("my-app", "My App")
 *     application { ... }
 * }
 * ```
 *
 * They are shown on Linux, by whatever shows notifications there ([FreedesktopNotifications]); on
 * Windows posting does nothing so far.
 */
object NativeNotifications {
    /**
     * Shows the notifications of the program [app], the name of its `.desktop` file without the
     * ending, which tells the desktop whose they are; [name] is what the user reads beside them.
     * [icon] is the name of an icon in the desktop's theme or the path of a picture; without one
     * the desktop takes that of the `.desktop` file. Answers whether this system can show any.
     *
     * What the user does with one comes to [dev.kpui.Notifications.onResponse] on the UI thread. A click
     * does not raise the program's window by itself: the handler does, if that is what it means.
     * When [application] ends its notifications go with it, since nobody would hear a click.
     */
    @OptIn(ExperimentalKpuiApi::class)
    fun install(app: String, name: String = app, icon: String = ""): Boolean {
        Kpui.notifications.host = host(app, name, icon) ?: return false
        return true
    }

    /**
     * A host as [install] sets one, for a program that shows the notifications of several apps, each
     * under its own name: `null` where this system shows none. [respond] is called on the UI
     * thread, and in a program without one on a thread of the host's. The program [closes][FreedesktopNotifications.close] it.
     */
    @ExperimentalKpuiApi
    fun host(
        app: String,
        name: String = app,
        icon: String = "",
        respond: (NotificationResponse) -> Unit = Kpui.notifications::respond,
    ): FreedesktopNotifications? = systemNotifications(app, name, icon) { response ->
        // A program without windows has no UI thread; it hears of it on the one that listens.
        val ui = try { Kpui.uiDispatcher } catch (_: IllegalStateException) { null }
        if (ui == null) respond(response) else ui.dispatch(EmptyCoroutineContext, Runnable { respond(response) })
    }

    /** Takes away what [install] has shown; [application] calls it at its end. */
    @OptIn(ExperimentalKpuiApi::class)
    internal fun end() {
        (Kpui.notifications.host as? FreedesktopNotifications)?.close()
    }
}

/** The host for the program [app] on the user's desktop, or null where this system has none kpui speaks to; [respond] runs on a thread of its own. */
@ExperimentalKpuiApi
internal expect fun systemNotifications(app: String, name: String, icon: String, respond: (NotificationResponse) -> Unit): FreedesktopNotifications?
