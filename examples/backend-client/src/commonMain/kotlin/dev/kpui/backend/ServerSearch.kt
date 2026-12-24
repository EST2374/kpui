package dev.kpui.backend

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/**
 * A server that answered a search of the network: where it is, and the [code] it gives itself.
 * Anybody in the network can answer such a search, so this is a hint where to look and no more:
 * which server it really is, its certificate says ([UnknownServer]).
 */
data class FoundServer(val address: String, val code: String)

/** Searches the user's own network for kpui servers; [ServerSearch] in the apps, a list in the tests. */
fun interface ServerFinder {
    /** The servers that answered, after a moment, or as soon as [enough] says so of one. */
    suspend fun find(enough: (FoundServer) -> Boolean): List<FoundServer>
}

/**
 * Asks the network by multicast DNS (RFC 6762) who offers `_kpui._tcp`, as printers are found. One
 * question from a port of its own, to which the servers answer directly: so neither Android's
 * multicast lock nor a permission of its own is needed, and nothing goes on once the answer is there.
 */
object ServerSearch : ServerFinder {
    private const val SERVICE = "_kpui._tcp.local"
    private const val PORT = 5353
    private const val PTR = 12
    private const val TXT = 16
    private const val SRV = 33
    private val GROUP: InetAddress = InetAddress.getByAddress(byteArrayOf(224.toByte(), 0, 0, 251.toByte()))

    override suspend fun find(enough: (FoundServer) -> Boolean): List<FoundServer> = withContext(Dispatchers.IO) {
        val found = LinkedHashSet<FoundServer>()
        try {
            MulticastSocket().use { socket ->
                val packet = DatagramPacket(ByteArray(9000), 9000)
                // Wi-Fi loses such packets now and then: the question is asked three times.
                for (wait in intArrayOf(400, 600, 800)) {
                    ask(socket)
                    val end = System.nanoTime() + wait * 1_000_000L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val left = (end - System.nanoTime()) / 1_000_000
                        if (left <= 0) break
                        socket.soTimeout = left.toInt()
                        packet.length = packet.data.size
                        try {
                            socket.receive(packet)
                        } catch (e: SocketTimeoutException) {
                            break
                        }
                        val server = serverIn(packet.data.copyOf(packet.length), packet.address) ?: continue
                        if (found.add(server) && enough(server)) return@withContext found.toList()
                    }
                }
            }
        } catch (e: IOException) {
            // No network to search in.
        }
        found.toList()
    }

    /** Sends the question into every network this device is in. */
    private fun ask(socket: MulticastSocket) {
        val question = question()
        for (network in NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()) {
            try {
                if (!network.isUp || network.isLoopback || network.isPointToPoint || !network.supportsMulticast()) continue
                if (network.inetAddresses.toList().none { it is Inet4Address }) continue
                socket.networkInterface = network
                socket.send(DatagramPacket(question, question.size, GROUP, PORT))
            } catch (e: IOException) {
                // This one went away just now, or takes no such packets (the mobile network).
            }
        }
    }

    internal fun question(): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        for (label in SERVICE.split('.')) {
            out.write(label.length)
            out.write(label.toByteArray())
        }
        out.write(byteArrayOf(0, 0, PTR.toByte(), 0, 1))
        return out.toByteArray()
    }

    /** The kpui server that [packet], sent from [sender], speaks of, or `null` when it is about something else or broken. */
    internal fun serverIn(packet: ByteArray, sender: InetAddress): FoundServer? {
        var port = 0
        var code: String? = null
        try {
            val reader = Reader(packet)
            // An answer without an error.
            if (reader.number(2) and 0x800F != 0x8000) return null
            val questions = reader.number(4)
            val records = reader.number(6) + reader.number(8) + reader.number(10)
            reader.at = 12
            repeat(questions) {
                reader.name()
                reader.at += 4
            }
            repeat(records) {
                val name = reader.name()
                val type = reader.number(reader.at)
                val size = reader.number(reader.at + 8)
                val data = reader.at + 10
                if (name.endsWith(".$SERVICE", ignoreCase = true)) {
                    if (type == SRV) port = reader.number(data + 4)
                    if (type == TXT) code = reader.texts(data, size).firstOrNull { it.startsWith("code=") }?.removePrefix("code=")
                }
                reader.at = data + size
            }
        } catch (e: IndexOutOfBoundsException) {
            return null
        }
        val said = code ?: return null
        if (port == 0 || !CODE.matches(said)) return null
        return FoundServer("https://${sender.hostAddress}:$port", said)
    }

    private val CODE = Regex("[0-9A-Z]{4}(-[0-9A-Z]{4}){3}")

    /** Reads DNS's packets; past the end, or in a name that never ends, it throws an [IndexOutOfBoundsException]. */
    private class Reader(private val packet: ByteArray) {
        var at = 0

        fun number(at: Int): Int = (packet[at].toInt() and 0xff shl 8) or (packet[at + 1].toInt() and 0xff)

        /** The name at [at], which moves behind it. */
        fun name(): String {
            val name = StringBuilder()
            var from = at
            var jumped = false
            while (true) {
                val size = packet[from].toInt() and 0xff
                if (size and 0xC0 == 0xC0) {
                    // The rest stands earlier in the packet.
                    val target = number(from) and 0x3FFF
                    if (!jumped) at = from + 2
                    jumped = true
                    if (target >= from) throw IndexOutOfBoundsException("A name that points forward")
                    from = target
                    continue
                }
                if (size == 0) {
                    if (!jumped) at = from + 1
                    return name.toString()
                }
                if (size > 63 || name.length > 255) throw IndexOutOfBoundsException("Not a name")
                if (name.isNotEmpty()) name.append('.')
                name.append(String(packet, from + 1, size, Charsets.UTF_8))
                from += size + 1
            }
        }

        /** The texts of a TXT record, each with its length before it. */
        fun texts(start: Int, size: Int): List<String> {
            val texts = ArrayList<String>()
            var from = start
            while (from < start + size) {
                val length = packet[from].toInt() and 0xff
                texts += String(packet, from + 1, length, Charsets.UTF_8)
                from += length + 1
            }
            return texts
        }
    }
}
