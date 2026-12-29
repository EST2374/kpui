package dev.kpui.native

import dev.kpui.BusClient
import dev.kpui.BusMessage
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.InternalKpuiApi
import dev.kpui.Notification
import dev.kpui.NotificationAction
import dev.kpui.NotificationChannel
import dev.kpui.NotificationResponse
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.TransferMode
import kotlin.native.concurrent.Worker
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.posix.SIGTERM
import platform.posix.X_OK
import platform.posix.access
import platform.posix.fgets
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.kill
import platform.posix.pclose
import platform.posix.popen
import platform.posix.usleep

/**
 * The notifications of a native program over a real D-Bus, as `DesktopNotificationsTest` has it on
 * the JVM: a `dbus-daemon` of the test's own, which cannot start the desktop's own programs. Skipped
 * without the program.
 */
@OptIn(ExperimentalKpuiApi::class, InternalKpuiApi::class, ObsoleteWorkersApi::class)
class NativeNotificationsTest {
    private val folder = TestFolder()
    private val lock = SynchronizedObject()
    private val calls = ArrayList<BusMessage>()
    private val responses = ArrayList<NotificationResponse>()
    private var daemon = 0

    @AfterTest
    fun tearDown() {
        if (daemon > 0) kill(daemon, SIGTERM)
        popen("rm -rf '${folder.path}'", "r")?.let(::pclose)
    }

    private fun <T : Any> waitFor(what: String, look: () -> T?): T {
        repeat(1_000) {
            synchronized(lock) { look() }?.let { return it }
            usleep(10_000u)
        }
        error("no $what came")
    }

    @Test
    fun aNotificationGoesOverTheBusAndAClickComesBack() {
        if (getenv("PATH")?.toKString().orEmpty().split(':').none { access("$it/dbus-daemon", X_OK) == 0 }) return
        val path = "/tmp/kpui-bus-${getpid()}"
        put(
            "${folder.path}/bus.conf",
            """
            <!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN" "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
            <busconfig><type>session</type><listen>unix:path=$path</listen><auth>EXTERNAL</auth>
            <policy context="default"><allow send_destination="*"/><allow receive_sender="*"/><allow own="*"/></policy></busconfig>
            """.trimIndent().encodeToByteArray(),
        )
        val started = popen("dbus-daemon --config-file='${folder.path}/bus.conf' --fork --print-pid=1", "r") ?: error("no shell")
        val said = memScoped {
            val buffer = allocArray<ByteVar>(256)
            fgets(buffer, 256, started)?.toKString().orEmpty().trim()
        }
        pclose(started)
        daemon = said.toIntOrNull() ?: error("dbus-daemon did not start: $said")

        val connection = assertNotNull(UnixSocket.connect(path))
        val shower = BusClient(connection::write, onCall = { call ->
            synchronized(lock) { calls.add(call) }
            when (call.member) {
                "GetCapabilities" -> "as" to listOf(listOf("actions", "body"))
                "Notify" -> "u" to listOf(7L)
                else -> "" to emptyList()
            }
        })
        shower.start()
        var named = false
        shower.call(BusClient.BUS, "/org/freedesktop/DBus", BusClient.BUS, "RequestName", "su", listOf(NOTIFICATIONS, 4L)) { synchronized(lock) { named = true } }
        val worker = Worker.start(name = "test-notifications")
        worker.execute(TransferMode.SAFE, { connection to shower }) { (connection, shower) ->
            val bytes = ByteArray(1000)
            while (true) {
                val count = connection.read(bytes)
                if (count <= 0 || !shower.receive(bytes, count)) break
            }
        }
        waitFor("name") { named.takeIf { it } }

        val host = assertNotNull(busNotifications("chat", "Chat", "", "unix:path=$path", null) { synchronized(lock) { responses.add(it) } })
        host.post(Notification("one", NotificationChannel("chats", "Chats"), "Maya", "Grüße 🍵", target = "chat/1", actions = listOf(NotificationAction("read", "Mark as read"))))
        val notify = waitFor("Notify") { calls.find { it.member == "Notify" } }
        assertEquals(listOf<Any?>("Chat", 0L, "", "Maya", "Grüße 🍵"), notify.args.take(5))
        shower.emit("/org/freedesktop/Notifications", NOTIFICATIONS, "ActionInvoked", "us", listOf(7L, "read"))
        assertEquals(NotificationResponse("one", "chats", "read", target = "chat/1"), waitFor("response") { responses.firstOrNull() })
        host.close()
        assertEquals(listOf<Any?>(7L), waitFor("CloseNotification") { calls.find { it.member == "CloseNotification" } }.args)

        connection.end()
        worker.requestTermination(processScheduledJobs = true).result
        popen("rm -f '$path'", "r")?.let(::pclose)
    }

    private companion object {
        const val NOTIFICATIONS = "org.freedesktop.Notifications"
    }
}
