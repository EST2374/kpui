package dev.kpui.desktop

import dev.kpui.BusClient
import dev.kpui.BusSocket
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.FreedesktopNotifications
import dev.kpui.InternalKpuiApi
import dev.kpui.freedesktopNotifications
import dev.kpui.Kpui
import dev.kpui.NotificationResponse
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Runnable

/**
 * Lets a desktop program show [Kpui.notifications]. As with [DesktopStorage] it says once at the
 * start who it is:
 *
 * ```
 * fun main() {
 *     DesktopNotifications.install("my-app", "My App")
 *     application { ... }
 * }
 * ```
 *
 * They are shown on Linux, by whatever shows notifications there ([FreedesktopNotifications]); on
 * Windows and macOS posting does nothing so far.
 */
object DesktopNotifications {
    /**
     * Shows the notifications of the program [app], the name of its `.desktop` file without the
     * ending, which tells the desktop whose they are; [name] is what the user reads beside them.
     * [icon] is the name of an icon in the desktop's theme or the path of a picture; without one
     * the desktop takes that of the `.desktop` file. Answers whether this system can show any.
     *
     * What the user does with one comes to [dev.kpui.Notifications.onResponse] on the UI thread. A click
     * does not raise the program's window by itself: the handler does, if that is what it means.
     * When the program ends its notifications go with it, since nobody would hear a click.
     */
    @OptIn(ExperimentalKpuiApi::class)
    fun install(app: String, name: String = app, icon: String = ""): Boolean {
        val host = host(app, name, icon) ?: return false
        Kpui.notifications.host = host
        Runtime.getRuntime().addShutdownHook(Thread({ host.close() }, "kpui-notifications-end"))
        return true
    }

    /**
     * A host as [install] sets one, for a program that shows the notifications of several apps, each
     * under its own name: `null` where this system shows none. [respond] is called on the UI
     * thread. The program [closes][FreedesktopNotifications.close] it.
     */
    @ExperimentalKpuiApi
    fun host(
        app: String,
        name: String = app,
        icon: String = "",
        respond: (NotificationResponse) -> Unit = Kpui.notifications::respond,
    ): FreedesktopNotifications? {
        if (!System.getProperty("os.name").orEmpty().lowercase().startsWith("linux")) return null
        return host(app, name, icon, System.getenv("DBUS_SESSION_BUS_ADDRESS"), System.getenv("XDG_RUNTIME_DIR")) { response ->
            Kpui.uiDispatcher.dispatch(EmptyCoroutineContext, Runnable { respond(response) })
        }
    }

    /** The same on the bus at [address], or in the folder [runtime] without one; [respond] runs on the thread that listens. */
    @OptIn(ExperimentalKpuiApi::class, InternalKpuiApi::class)
    internal fun host(
        app: String, name: String, icon: String, address: String?, runtime: String?, respond: (NotificationResponse) -> Unit,
    ): FreedesktopNotifications? {
        // Java reaches sockets with a path only. The ones without are what a bus had before systemd.
        val paths = BusClient.socketsOf(address, runtime).filter { !it.startsWith("\u0000") }
        if (paths.isEmpty()) return null
        return freedesktopNotifications(
            app, name, icon,
            connect = { paths.firstNotNullOfOrNull(UnixSocket::connect) },
            startThread = { listen ->
                val thread = Thread(listen, "kpui-notifications").apply { isDaemon = true; start() };
                { millis -> thread.join(millis) }
            },
            respond = respond,
        )
    }
}

/** A connection to the Unix socket of a bus. */
@OptIn(InternalKpuiApi::class)
internal class UnixSocket private constructor(private val channel: SocketChannel) : BusSocket {
    override fun read(into: ByteArray): Int = try {
        channel.read(ByteBuffer.wrap(into))
    } catch (_: IOException) {
        -1
    }

    override fun write(bytes: ByteArray): Boolean = try {
        val left = ByteBuffer.wrap(bytes)
        while (left.hasRemaining()) channel.write(left)
        true
    } catch (_: IOException) {
        false
    }

    override fun end() = close()

    override fun close() {
        try {
            channel.close()
        } catch (_: IOException) {
            // Then it is closed as well as it can be.
        }
    }

    companion object {
        fun connect(path: String): UnixSocket? = try {
            val channel = SocketChannel.open(StandardProtocolFamily.UNIX)
            try {
                channel.connect(UnixDomainSocketAddress.of(path))
                UnixSocket(channel)
            } catch (e: IOException) {
                channel.close()
                null
            }
        } catch (_: IOException) {
            null
        }
    }
}
