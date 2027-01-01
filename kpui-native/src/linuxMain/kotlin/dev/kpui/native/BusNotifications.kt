package dev.kpui.native

import dev.kpui.BusClient
import dev.kpui.BusSocket
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.FreedesktopNotifications
import dev.kpui.InternalKpuiApi
import dev.kpui.freedesktopNotifications
import dev.kpui.NotificationResponse
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.TransferMode
import kotlin.native.concurrent.Worker
import kotlin.native.concurrent.waitForMultipleFutures
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.linux.sockaddr_un
import platform.posix.AF_UNIX
import platform.posix.EINTR
import platform.posix.MSG_NOSIGNAL
import platform.posix.SHUT_RDWR
import platform.posix.SOCK_CLOEXEC
import platform.posix.SOCK_STREAM
import platform.posix.close
import platform.posix.connect
import platform.posix.errno
import platform.posix.getenv
import platform.posix.recv
import platform.posix.send
import platform.posix.shutdown
import platform.posix.socket

@ExperimentalKpuiApi
internal actual fun systemNotifications(app: String, name: String, icon: String, respond: (NotificationResponse) -> Unit): FreedesktopNotifications? =
    busNotifications(app, name, icon, getenv("DBUS_SESSION_BUS_ADDRESS")?.toKString(), getenv("XDG_RUNTIME_DIR")?.toKString(), respond)

/** The host on the bus at [address], or in the folder [runtime] without one. */
@OptIn(InternalKpuiApi::class)
@ExperimentalKpuiApi
internal fun busNotifications(
    app: String, name: String, icon: String, address: String?, runtime: String?, respond: (NotificationResponse) -> Unit,
): FreedesktopNotifications? {
    if (BusClient.socketsOf(address, runtime).isEmpty()) return null
    return freedesktopNotifications(
        app, name, icon,
        connect = { sessionBus(address, runtime) },
        startThread = { listen -> startListener("kpui-notifications", listen) },
        respond = respond,
    )
}

/** A connection to the session's bus at [address], or in the folder [runtime] without one; null where there is none. */
@OptIn(InternalKpuiApi::class)
internal fun sessionBus(address: String?, runtime: String?): BusSocket? =
    BusClient.socketsOf(address, runtime).firstNotNullOfOrNull(UnixSocket::connect)

/** Runs [listen] on a thread called [name]; what comes back waits for its end, that many milliseconds at most. */
@OptIn(ObsoleteWorkersApi::class)
internal fun startListener(name: String, listen: () -> Unit): (Long) -> Unit {
    // Not one of kotlinx.coroutines' threads, which wake ten times a second: this one sleeps until the bus says something.
    val worker = Worker.start(name = name)
    val done = worker.execute(TransferMode.SAFE, { listen }) { it() }
    worker.requestTermination(processScheduledJobs = true)
    return { millis -> waitForMultipleFutures(listOf(done), millis.toInt()) }
}

/** A connection to the Unix socket of a bus. */
@OptIn(InternalKpuiApi::class)
internal class UnixSocket private constructor(private val fd: Int) : BusSocket {
    override fun read(into: ByteArray): Int = into.usePinned {
        var count: Int
        do count = recv(fd, it.addressOf(0), into.size.convert(), 0).toInt() while (count < 0 && errno == EINTR)
        count
    }

    override fun write(bytes: ByteArray): Boolean {
        var at = 0
        bytes.usePinned {
            while (at < bytes.size) {
                // A bus that has ended is an answer, not a signal that ends the program.
                val count = send(fd, it.addressOf(at), (bytes.size - at).convert(), MSG_NOSIGNAL).toInt()
                if (count < 0 && errno == EINTR) continue
                if (count <= 0) return false
                at += count
            }
        }
        return true
    }

    // Closing the number under a thread that reads would not wake it, and another file could get
    // the number meanwhile.
    override fun end() {
        shutdown(fd, SHUT_RDWR)
    }

    override fun close() {
        close(fd)
    }

    companion object {
        /** [path] begins with a zero character for a socket without a file. */
        fun connect(path: String): UnixSocket? = memScoped {
            val name = path.encodeToByteArray()
            val address = alloc<sockaddr_un>()
            val room = sizeOf<sockaddr_un>().toInt() - 2
            if (name.size >= room) return null
            address.sun_family = AF_UNIX.convert()
            for (i in 0 until room) address.sun_path[i] = if (i < name.size) name[i] else 0
            val fd = socket(AF_UNIX, SOCK_STREAM or SOCK_CLOEXEC, 0)
            if (fd < 0) return null
            // The length counts for a name without a file, whose zeros are part of it.
            if (connect(fd, address.ptr.reinterpret(), (2 + name.size + if (path.startsWith("\u0000")) 0 else 1).convert()) != 0) {
                close(fd)
                return null
            }
            UnixSocket(fd)
        }
    }
}
