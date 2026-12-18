package dev.kpui.desktop

import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopScaleTest {
    private val laptop = WaylandOutput(3072, 1920, 2f)
    private val monitor = WaylandOutput(2560, 1440, 1.25f)

    @Test
    fun anUnscaledXWaylandScreenTakesTheCompositorsScale() {
        assertEquals(2f, screenScale(1f, 3072, 1920, listOf(monitor, laptop)))
        assertEquals(1.25f, screenScale(1f, 2560, 1440, listOf(monitor, laptop)))
    }

    @Test
    fun aScreenTheCompositorScalesItselfKeepsAwtsScale() {
        // XWayland's screen is the logical size there, 1536 × 960, and matches no mode.
        assertEquals(1f, screenScale(1f, 1536, 960, listOf(laptop)))
        assertEquals(1f, screenScale(1f, 3072, 1920, emptyList()))
    }

    @Test
    fun aScaleAwtReportsIsKept() {
        // GDK_SCALE=2: AWT scales already, the compositor's 2 must not double it.
        assertEquals(2f, screenScale(2f, 1536, 960, listOf(laptop)))
        assertEquals(3f, screenScale(3f, 3072, 1920, listOf(laptop)))
    }

    @Test
    fun kpuiScaleIsANumberInRange() {
        assertEquals(1.5f, parseScale(" 1.5 "))
        assertEquals(2f, parseScale("2"))
        assertNull(parseScale("0"))
        assertNull(parseScale("-1"))
        assertNull(parseScale("big"))
        assertNull(parseScale(null))
    }

    @Test
    fun theCompositorIsAskedForModesAndLogicalSizes() {
        val dir = Files.createTempDirectory("kpui-wayland")
        val socket = dir.resolve("wayland-test")
        ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
            server.bind(UnixDomainSocketAddress.of(socket))
            val compositor = thread { server.accept().use { FakeCompositor(it).serve() } }
            // The 500 ms a window waits for a real compositor also covers the first selector this
            // test JVM opens and the start of the thread above. On Windows that once stalled for
            // seconds, the deadline ran out before a message was exchanged, and the timeout
            // looked like a protocol failure (no outputs). The exchange checked is the same.
            val env = mapOf("WAYLAND_DISPLAY" to "wayland-test", "XDG_RUNTIME_DIR" to dir.toString())
            val outputs = queryWaylandOutputs(env = env::get, timeoutMillis = 30_000)
            compositor.join(2000)
            // A 3072 × 1920 laptop at 2 and a 2560 × 1440 monitor turned upright at 1.25.
            assertEquals(listOf(WaylandOutput(3072, 1920, 2f), WaylandOutput(1440, 2560, 1.25f)), outputs)
        }
        Files.deleteIfExists(socket)
        Files.delete(dir)
    }

    @Test
    fun withoutACompositorThereAreNoOutputs() {
        assertTrue(queryWaylandOutputs(env = { null }).isEmpty())
        assertTrue(queryWaylandOutputs(env = mapOf("WAYLAND_DISPLAY" to "/nonexistent/wayland-0")::get).isEmpty())
    }
}

/**
 * Answers a client as a compositor with two screens does: the registry's globals, then for
 * each output its geometry, mode, scale and (through xdg-output) logical size.
 */
private class FakeCompositor(private val channel: SocketChannel) {
    private val order = ByteOrder.nativeOrder()
    private val input = ByteBuffer.allocate(4096).order(order)

    // name, interface
    private val globals = listOf(1 to "wl_compositor", 2 to "wl_output", 3 to "wl_output", 4 to "zxdg_output_manager_v1")

    // per wl_output global: mode width, height, transform, integer scale, logical width, height
    private val screens = mapOf(2 to intArrayOf(3072, 1920, 0, 2, 1536, 960), 3 to intArrayOf(2560, 1440, 1, 2, 1152, 2048))

    private val outputScreen = HashMap<Int, Int>() // object id -> global name
    private var registry = 0
    private var manager = 0

    fun serve() {
        var syncs = 0
        while (syncs < 2) {
            val (id, opcode, body) = read() ?: return
            when {
                id == 1 && opcode == 1 -> {
                    registry = body.int
                    for ((name, iface) in globals) event(registry, 0) { putInt(name); string(iface); putInt(4) }
                }
                id == 1 && opcode == 0 -> {
                    event(body.int, 0) { putInt(0) }
                    syncs++
                }
                id == registry && opcode == 0 -> {
                    val name = body.int
                    val iface = string(body)
                    body.int // version
                    val newId = body.int
                    if (iface == "wl_output") {
                        outputScreen[newId] = name
                        val s = screens.getValue(name)
                        event(newId, 0) { repeat(5) { putInt(0) }; string("Make"); string("Model"); putInt(s[2]) }
                        event(newId, 1) { putInt(0); putInt(640); putInt(480); putInt(60000) } // an older mode
                        event(newId, 1) { putInt(3); putInt(s[0]); putInt(s[1]); putInt(120000) }
                        event(newId, 3) { putInt(s[3]) }
                        event(newId, 2) {}
                    } else if (iface == "zxdg_output_manager_v1") {
                        manager = newId
                    }
                }
                id == manager && opcode == 1 -> {
                    val xdg = body.int
                    val s = screens.getValue(outputScreen.getValue(body.int))
                    event(xdg, 0) { putInt(0); putInt(0) }
                    event(xdg, 1) { putInt(s[4]); putInt(s[5]) }
                    event(xdg, 2) {}
                }
            }
        }
    }

    private fun read(): Triple<Int, Int, ByteBuffer>? {
        while (input.position() < 8 || input.position() < (input.getInt(4) ushr 16)) {
            if (channel.read(input) < 0) return null
        }
        val size = input.getInt(4) ushr 16
        val message = Triple(input.getInt(0), input.getInt(4) and 0xffff, ByteBuffer.wrap(input.array().copyOfRange(8, size)).order(order))
        input.flip()
        input.position(size)
        input.compact()
        return message
    }

    private fun event(id: Int, opcode: Int, args: ByteBuffer.() -> Unit) {
        val message = ByteBuffer.allocate(256).order(order)
        message.putInt(id)
        message.putInt(0)
        message.args()
        message.putInt(4, (message.position() shl 16) or opcode)
        message.flip()
        while (message.hasRemaining()) channel.write(message)
    }

    private fun ByteBuffer.string(value: String) {
        val bytes = value.encodeToByteArray()
        putInt(bytes.size + 1)
        put(bytes)
        put(0)
        while (position() % 4 != 0) put(0)
    }

    private fun string(body: ByteBuffer): String {
        val length = body.int
        val bytes = ByteArray(length - 1)
        body.get(bytes)
        body.position(body.position() + 1 + (4 - length % 4) % 4)
        return bytes.decodeToString()
    }
}
