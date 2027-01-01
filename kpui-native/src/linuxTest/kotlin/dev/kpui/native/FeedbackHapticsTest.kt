package dev.kpui.native

import dev.kpui.BusClient
import dev.kpui.BusMessage
import dev.kpui.BusSocket
import dev.kpui.BusVariant
import dev.kpui.Haptic
import dev.kpui.InternalKpuiApi
import kotlin.concurrent.Volatile
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import platform.posix.pclose
import platform.posix.popen
import platform.posix.usleep

/** What a phone's feedbackd is asked for, over a real D-Bus with a stand-in for the service. */
@OptIn(InternalKpuiApi::class)
class FeedbackHapticsTest {
    private val folder = TestFolder()
    private val lock = SynchronizedObject()
    private val calls = ArrayList<BusMessage>()
    private var bus: TestBus? = null

    /** Counts the connections, and tells when the last one was given back. */
    private inner class Counted(private val socket: BusSocket) : BusSocket by socket {
        override fun close() {
            socket.close()
            closed++
        }
    }

    private var opened = 0
    private var closed = 0

    @AfterTest
    fun tearDown() {
        bus?.stop()
        popen("rm -rf '${folder.path}'", "r")?.let(::pclose)
    }

    private fun waitFor(what: String, look: () -> Boolean) {
        repeat(1_000) {
            if (synchronized(lock) { look() }) return
            usleep(10_000u)
        }
        error("no $what came")
    }

    private fun haptics(path: String) = FeedbackHaptics("notes") {
        opened++
        UnixSocket.connect(path)?.let(::Counted)
    }

    @Test
    fun eachKindIsAnEventThatIsFeltAndNotHeard() {
        val path = TestBus.start(folder)?.also { bus = it }?.path ?: return
        val connection = assertNotNull(UnixSocket.connect(path))
        val service = BusClient(connection::write, onCall = { call ->
            synchronized(lock) { calls.add(call) }
            "u" to listOf(1L)
        })
        service.start()
        val named = Flag()
        service.call(BusClient.BUS, "/org/freedesktop/DBus", BusClient.BUS, "RequestName", "su", listOf(FeedbackHaptics.SERVICE, 4L)) { named.set = true }
        val join = startListener("test-feedbackd") {
            val bytes = ByteArray(1000)
            while (true) {
                val count = connection.read(bytes)
                if (count <= 0 || !service.receive(bytes, count)) break
            }
        }
        waitFor("name") { named.set }

        val haptics = haptics(path)
        for (kind in Haptic.entries) haptics.play(kind)
        waitFor("calls") { calls.size == Haptic.entries.size }
        assertTrue(calls.all { it.member == "TriggerFeedback" && it.path == "/org/sigxcpu/Feedback" && it.signature == "ssa{sv}i" })
        assertEquals(listOf<Any?>("notes", "key-pressed", mapOf("profile" to BusVariant("s", "quiet")), -1), calls.first().args)
        assertEquals(Haptic.entries.map(FeedbackHaptics::eventOf), calls.map { it.args[1] })
        assertEquals(1, opened)

        haptics.close()
        assertEquals(1, closed)
        haptics.play(Haptic.Tick)
        assertEquals(1, opened, "nothing is opened after the end")
        connection.end()
        join(1_000)
        connection.close()
    }

    @Test
    fun aDesktopWithoutTheServiceIsAskedOnce() {
        val path = TestBus.start(folder)?.also { bus = it }?.path ?: return
        val haptics = haptics(path)
        haptics.play(Haptic.LongPress)
        // The bus says that nobody is there; the next one gives the connection back.
        waitFor("end") {
            haptics.play(Haptic.Tick)
            closed == 1
        }
        haptics.play(Haptic.Tick)
        assertEquals(1, opened)
        haptics.close()
        assertEquals(1, closed)
    }

    @Test
    fun withoutABusNothingHappens() {
        val haptics = FeedbackHaptics("notes") {
            opened++
            null
        }
        repeat(3) { haptics.play(Haptic.KeyPress) }
        haptics.close()
        assertEquals(1, opened)
    }

    private class Flag {
        @Volatile var set = false
    }
}
