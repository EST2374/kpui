package dev.kpui

import dev.kpui.desktop.DesktopNotifications
import dev.kpui.desktop.UnixSocket
import java.io.File
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

/**
 * The notifications of a Linux desktop over a real D-Bus: a `dbus-daemon` of the test's own, on
 * which it shows them itself, so the user's desktop never sees one. The bus gets a configuration
 * without the system's services, or it would start whatever shows notifications here. Skipped
 * without the program. What is said for which notification is `FreedesktopNotificationsTest`'s affair.
 */
class DesktopNotificationsTest {
    private val folder = Files.createTempDirectory("kpui-bus").toFile()
    private val socket = File(folder, "bus")
    private var daemon: Process? = null
    private val ends = ArrayList<() -> Unit>()

    @AfterTest
    fun end() {
        ends.asReversed().forEach { it() }
        daemon?.destroy()
        daemon?.waitFor(5, TimeUnit.SECONDS)
        folder.deleteRecursively()
    }

    private fun startBus() {
        assumeTrue(System.getProperty("os.name").startsWith("Linux"))
        assumeTrue(System.getenv("PATH").orEmpty().split(':').any { File(it, "dbus-daemon").canExecute() })
        val config = File(folder, "bus.conf").apply {
            writeText(
                """
                <!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN" "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
                <busconfig><type>session</type><listen>unix:path=${socket.path}</listen><auth>EXTERNAL</auth>
                <policy context="default"><allow send_destination="*"/><allow receive_sender="*"/><allow own="*"/></policy></busconfig>
                """.trimIndent(),
            )
        }
        daemon = ProcessBuilder("dbus-daemon", "--config-file=${config.path}", "--nofork", "--print-address").redirectErrorStream(true).start()
        // It prints its address once it listens.
        val line = daemon!!.inputStream.bufferedReader().readLine()
        assertTrue(line.orEmpty().startsWith("unix:"), "dbus-daemon says $line")
    }

    /** Shows notifications on the test's bus: keeps the calls and answers each `Notify` with the next number. */
    private inner class Shower {
        val calls = LinkedBlockingQueue<BusMessage>()
        private val connection = assertNotNull(UnixSocket.connect(socket.path))
        private var last = 0L
        val client = BusClient(connection::write, onCall = { call ->
            calls += call
            when (call.member) {
                "GetCapabilities" -> "as" to listOf(listOf("actions", "body"))
                "Notify" -> "u" to listOf((call.args[1] as Long).takeIf { it != 0L } ?: ++last)
                else -> "" to emptyList()
            }
        })

        init {
            client.start()
            val named = LinkedBlockingQueue<BusMessage>()
            client.call(BusClient.BUS, "/org/freedesktop/DBus", BusClient.BUS, "RequestName", "su", listOf(FreedesktopNotifications.SERVICE, 4L)) { named += it!! }
            val reader = thread(isDaemon = true) {
                val bytes = ByteArray(1000)
                while (true) {
                    val count = connection.read(bytes)
                    if (count <= 0 || !client.receive(bytes, count)) break
                }
            }
            ends += { connection.end(); reader.join(5_000) }
            assertEquals(listOf<Any?>(1L), named.poll(10, TimeUnit.SECONDS)?.args, "the name is this one's")
        }

        fun next(member: String): BusMessage {
            while (true) {
                val call = assertNotNull(calls.poll(10, TimeUnit.SECONDS), "no $member came")
                if (call.member == member) return call
            }
        }

        fun signal(member: String, signature: String, vararg args: Any?) =
            client.emit(FreedesktopNotifications.PATH, FreedesktopNotifications.SERVICE, member, signature, args.toList())
    }

    private val responses = LinkedBlockingQueue<NotificationResponse>()

    private fun host() = assertNotNull(DesktopNotifications.host("chat", "Chat", "", "unix:path=${socket.path}", null) { responses += it }).also { ends += { it.close() } }

    private fun notification(text: String) =
        Notification("one", NotificationChannel("chats", "Chats"), "Maya", text, target = "chat/1", actions = listOf(NotificationAction("read", "Mark as read")))

    @Test
    fun aNotificationGoesOverTheBusAndAClickComesBack() {
        startBus()
        val shower = Shower()
        val host = host()
        host.post(notification("Grüße 🍵"))
        assertEquals(listOf<Any?>("Chat", 0L, "", "Maya", "Grüße 🍵"), shower.next("Notify").args.take(5))
        shower.signal("ActionInvoked", "us", 1L, "read")
        assertEquals(NotificationResponse("one", "chats", "read", target = "chat/1"), responses.poll(10, TimeUnit.SECONDS))
        host.post(notification("Next"))
        assertEquals(1L, shower.next("Notify").args[1])
        host.close()
        assertEquals(listOf<Any?>(1L), shower.next("CloseNotification").args, "it was heard before the program ended")
        host.post(notification("Too late"))
        assertNull(shower.calls.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun oneThatIsPostedBeforeTheDesktopIsReadyWaits() {
        startBus()
        val host = host()
        host.post(notification("Good morning"))
        // The bus says that nobody has the name, or it is asked only after the next line; both end the same.
        Thread.sleep(200)
        val shower = Shower()
        assertEquals("Good morning", shower.next("Notify").args[4])
    }

    @Test
    fun aBusThatEndsIsNoTrouble() {
        startBus()
        val shower = Shower()
        val host = host()
        host.post(notification("One"))
        shower.next("Notify")
        daemon!!.destroy()
        daemon!!.waitFor(5, TimeUnit.SECONDS)
        for (i in 1..20) { host.post(notification("Nobody hears this")); Thread.sleep(10) }
        host.close()
        assertTrue(responses.isEmpty())
    }
}
