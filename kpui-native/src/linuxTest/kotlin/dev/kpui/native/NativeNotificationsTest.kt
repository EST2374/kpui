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
    private var bus: TestBus? = null

    @AfterTest
    fun tearDown() {
        bus?.stop()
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
        val path = TestBus.start(folder)?.also { bus = it }?.path ?: return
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
    }

    private companion object {
        const val NOTIFICATIONS = "org.freedesktop.Notifications"
    }
}
