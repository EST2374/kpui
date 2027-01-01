package dev.kpui.native

import dev.kpui.BusClient
import dev.kpui.BusMessage
import dev.kpui.BusSocket
import dev.kpui.BusVariant
import dev.kpui.Haptic
import dev.kpui.InternalKpuiApi
import kotlin.concurrent.Volatile
import kotlin.experimental.ExperimentalNativeApi
import kotlinx.cinterop.toKString
import platform.posix.getenv

@OptIn(ExperimentalNativeApi::class, InternalKpuiApi::class)
internal actual fun systemHaptics(): SystemHaptics? {
    val program = Platform.programName.orEmpty().substringAfterLast('/').removeSuffix(".kexe")
    return FeedbackHaptics(program.ifEmpty { "kpui" }) {
        sessionBus(getenv("DBUS_SESSION_BUS_ADDRESS")?.toKString(), getenv("XDG_RUNTIME_DIR")?.toKString())
    }
}

/**
 * Has a Linux phone vibrate through feedbackd, the service Phosh and others have for it, over the
 * session's D-Bus. A program asks for an event and not for a vibration: how it feels is the
 * phone's theme's business, and whether it is felt at all the user's, who may have turned it off.
 *
 * [connect] is called for the first one. On a desktop nobody has that service; the bus then says so
 * and the connection is given back, for good. Asking never waits.
 */
@OptIn(InternalKpuiApi::class)
internal class FeedbackHaptics(private val app: String, private val connect: () -> BusSocket?) : SystemHaptics {
    private class Connection(val socket: BusSocket, val client: BusClient, val join: (Long) -> Unit)

    private var connection: Connection? = null
    private var tried = false
    private var asked = false

    /** Set by the thread that listens as the last thing it does. */
    @Volatile private var ended = false

    override fun play(kind: Haptic) {
        if (ended) letGo()
        val client = (connection ?: open() ?: return).client
        val args = listOf(app, eventOf(kind), HINTS, ONCE)
        if (asked) return client.call(SERVICE, PATH, SERVICE, "TriggerFeedback", "ssa{sv}i", args)
        asked = true
        client.call(SERVICE, PATH, SERVICE, "TriggerFeedback", "ssa{sv}i", args) { answer ->
            if (answer?.type == BusMessage.ERROR && answer.error in NOBODY) connection?.socket?.end()
        }
    }

    private fun open(): Connection? {
        if (tried) return null
        tried = true
        val socket = connect() ?: return null
        val client = BusClient(socket::write)
        client.start()
        val join = startListener("kpui-haptics") {
            val bytes = ByteArray(1024)
            while (true) {
                val count = socket.read(bytes)
                if (count <= 0 || !client.receive(bytes, count)) break
            }
            client.end()
            ended = true
        }
        return Connection(socket, client, join).also { connection = it }
    }

    /** Only once nobody reads any more: another file could get the socket's number. */
    private fun letGo() {
        connection?.socket?.close()
        connection = null
    }

    override fun close() {
        tried = true
        val open = connection ?: return
        open.socket.end()
        open.join(CLOSE_MILLIS)
        if (ended) letGo()
    }

    companion object {
        const val SERVICE = "org.sigxcpu.Feedback"
        const val PATH = "/org/sigxcpu/Feedback"

        /** The time an event's feedback may take: played once, however long that is. */
        private const val ONCE = -1
        private const val CLOSE_MILLIS = 500L

        /** Felt and not heard, also where the user has the phone play a sound for such events. */
        private val HINTS = mapOf("profile" to BusVariant("s", "quiet"))

        /** The bus's answers where no such service is installed. */
        private val NOBODY = setOf("org.freedesktop.DBus.Error.ServiceUnknown", "org.freedesktop.DBus.Error.NameHasNoOwner")

        /**
         * The event of the freedesktop's sound naming, which feedbackd goes by, that feels most like
         * [kind]: its themes know no others for what a finger does. The bell is a terminal's no.
         */
        fun eventOf(kind: Haptic): String = when (kind) {
            Haptic.KeyPress -> "key-pressed"
            Haptic.LongPress, Haptic.Tick, Haptic.TextHandleMove -> "button-pressed"
            Haptic.Drop, Haptic.Confirm -> "button-released"
            Haptic.Reject -> "bell-terminal"
        }
    }
}
