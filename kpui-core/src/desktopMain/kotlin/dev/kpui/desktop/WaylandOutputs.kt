package dev.kpui.desktop

import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.nio.file.Path
import kotlin.math.roundToInt

/**
 * A screen as the Wayland compositor describes it: its size in pixels, turned as it is shown,
 * and the scale the user gave it there (1.5 for 150 %).
 */
internal data class WaylandOutput(val pixelWidth: Int, val pixelHeight: Int, val scale: Float)

/**
 * Asks the Wayland compositor of this session for its screens; empty where there is none or it
 * does not answer within [timeoutMillis].
 *
 * AWT has no Wayland backend: on a Wayland desktop it runs under XWayland, which only knows the
 * X11 ways of telling a scale (`GDK_SCALE`, GNOME's settings). A compositor that draws XWayland
 * windows unscaled (Hyprland's `xwayland:force_zero_scaling`, KDE's "apply scaling themselves")
 * leaves them at a scale of 1 on a screen scaled by 2, so the scale has to come from the
 * compositor itself. This speaks just enough of the Wayland wire protocol over the session's
 * socket for that: the registry, `wl_output` for the mode and `zxdg_output_v1` for the logical
 * size, whose ratio is the scale, fractional ones included.
 */
internal fun queryWaylandOutputs(
    env: (String) -> String? = System::getenv,
    timeoutMillis: Long = 500,
): List<WaylandOutput> {
    val display = env("WAYLAND_DISPLAY") ?: return emptyList()
    val path = if (display.startsWith("/")) Path.of(display) else Path.of(env("XDG_RUNTIME_DIR") ?: return emptyList(), display)
    return try {
        SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
            channel.connect(UnixDomainSocketAddress.of(path))
            WaylandClient(channel, System.nanoTime() + timeoutMillis * 1_000_000).outputs()
        }
    } catch (_: Exception) {
        // No compositor, a refused socket or a protocol error: the scale stays AWT's.
        emptyList()
    }
}

private class WaylandClient(private val channel: SocketChannel, private val deadline: Long) {
    private val order = ByteOrder.nativeOrder()
    private val input = ByteBuffer.allocate(1 shl 16).order(order)
    private var nextId = 2

    private class Output(val id: Int) {
        var modeWidth = 0
        var modeHeight = 0
        var transform = 0
        var integerScale = 1
        var logicalWidth = 0
        var logicalHeight = 0
    }

    fun outputs(): List<WaylandOutput> {
        channel.configureBlocking(false)
        val registry = nextId++
        send(DISPLAY, GET_REGISTRY) { putInt(registry) }

        val outputGlobals = ArrayList<IntArray>() // name, version
        var xdgManager: IntArray? = null
        roundTrip { id, opcode, body ->
            if (id == registry && opcode == REGISTRY_GLOBAL) {
                val name = body.int
                val iface = body.string()
                val version = body.int
                when (iface) {
                    "wl_output" -> outputGlobals.add(intArrayOf(name, version))
                    "zxdg_output_manager_v1" -> xdgManager = intArrayOf(name, version)
                }
            }
        }
        if (outputGlobals.isEmpty()) return emptyList()

        val outputs = HashMap<Int, Output>()
        val xdgOutputs = HashMap<Int, Output>()
        for ((name, version) in outputGlobals.map { it[0] to it[1] }) {
            val output = Output(nextId++)
            bind(registry, name, "wl_output", minOf(version, 2), output.id)
            outputs[output.id] = output
        }
        xdgManager?.let { (name, _) ->
            val manager = nextId++
            bind(registry, name, "zxdg_output_manager_v1", 1, manager)
            for (output in outputs.values) {
                val xdg = nextId++
                send(manager, GET_XDG_OUTPUT) { putInt(xdg); putInt(output.id) }
                xdgOutputs[xdg] = output
            }
        }
        roundTrip { id, opcode, body ->
            outputs[id]?.let { output ->
                when (opcode) {
                    OUTPUT_GEOMETRY -> {
                        repeat(5) { body.int } // x, y, physical width and height, subpixel
                        body.string()
                        body.string() // make, model
                        output.transform = body.int
                    }
                    OUTPUT_MODE -> {
                        val flags = body.int
                        val width = body.int
                        val height = body.int
                        if (flags and MODE_CURRENT != 0) {
                            output.modeWidth = width
                            output.modeHeight = height
                        }
                    }
                    OUTPUT_SCALE -> output.integerScale = body.int
                }
            }
            xdgOutputs[id]?.let { output ->
                if (opcode == XDG_LOGICAL_SIZE) {
                    output.logicalWidth = body.int
                    output.logicalHeight = body.int
                }
            }
        }
        return outputs.values.sortedBy { it.id }.mapNotNull { it.toWaylandOutput() }
    }

    private fun Output.toWaylandOutput(): WaylandOutput? {
        if (modeWidth <= 0 || modeHeight <= 0) return null
        // Turned by a quarter, the mode's width is the screen's height.
        val turned = transform % 2 == 1
        val width = if (turned) modeHeight else modeWidth
        val height = if (turned) modeWidth else modeHeight
        val scale = if (logicalWidth > 0) {
            // Rounded to the 120ths that fractional scaling counts in, past the logical size's rounding.
            (width.toFloat() / logicalWidth * 120f).roundToInt() / 120f
        } else {
            integerScale.toFloat()
        }
        return WaylandOutput(width, height, scale.coerceAtLeast(1f))
    }

    private fun bind(registry: Int, name: Int, iface: String, version: Int, id: Int) =
        send(registry, REGISTRY_BIND) { putInt(name); putString(iface); putInt(version); putInt(id) }

    /** Sends a `wl_display.sync` and hands every event to [onEvent] until its callback is done. */
    private fun roundTrip(onEvent: (id: Int, opcode: Int, body: ByteBuffer) -> Unit) {
        val callback = nextId++
        send(DISPLAY, SYNC) { putInt(callback) }
        Selector.open().use { selector ->
            channel.register(selector, SelectionKey.OP_READ)
            while (true) {
                while (input.position() >= 8) {
                    val size = input.getInt(4) ushr 16
                    if (size < 8 || size > input.capacity()) error("bad Wayland message")
                    if (input.position() < size) break
                    val id = input.getInt(0)
                    val opcode = input.getInt(4) and 0xffff
                    val body = ByteBuffer.wrap(input.array(), 8, size - 8).slice().order(order)
                    if (id == DISPLAY && opcode == DISPLAY_ERROR) error("Wayland error")
                    val done = id == callback && opcode == CALLBACK_DONE
                    if (!done) onEvent(id, opcode, body)
                    input.flip()
                    input.position(size)
                    input.compact()
                    if (done) return
                }
                val left = (deadline - System.nanoTime()) / 1_000_000
                if (left <= 0 || selector.select(left) == 0) error("Wayland timeout")
                selector.selectedKeys().clear()
                if (channel.read(input) < 0) error("Wayland closed")
            }
        }
    }

    private fun send(id: Int, opcode: Int, args: ByteBuffer.() -> Unit) {
        val message = ByteBuffer.allocate(512).order(order)
        message.putInt(id)
        message.putInt(0)
        message.args()
        message.putInt(4, (message.position() shl 16) or opcode)
        message.flip()
        val until = deadline
        while (message.hasRemaining()) {
            if (channel.write(message) == 0 && System.nanoTime() > until) error("Wayland timeout")
        }
    }

    private fun ByteBuffer.putString(value: String) {
        val bytes = value.encodeToByteArray()
        putInt(bytes.size + 1)
        put(bytes)
        put(0)
        while (position() % 4 != 0) put(0)
    }

    private fun ByteBuffer.string(): String {
        val length = int
        val bytes = ByteArray(maxOf(0, length - 1))
        get(bytes)
        position(position() + (length - bytes.size) + (4 - length % 4) % 4)
        return bytes.decodeToString()
    }

    private companion object {
        const val DISPLAY = 1
        const val SYNC = 0
        const val GET_REGISTRY = 1
        const val DISPLAY_ERROR = 0
        const val REGISTRY_BIND = 0
        const val REGISTRY_GLOBAL = 0
        const val CALLBACK_DONE = 0
        const val OUTPUT_GEOMETRY = 0
        const val OUTPUT_MODE = 1
        const val OUTPUT_SCALE = 3
        const val MODE_CURRENT = 1
        const val GET_XDG_OUTPUT = 1
        const val XDG_LOGICAL_SIZE = 1
    }
}
