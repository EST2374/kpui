package dev.kpui.examples.apps.installer.adb

import dev.kpui.examples.apps.SaidException

/** The bytes to and from a phone's `adbd`: the two bulk endpoints of its USB interface, or a socket. */
interface AdbPipe {
    /** Sends all of [bytes], as one USB transfer. */
    suspend fun send(bytes: ByteArray)

    /**
     * The next bytes, where at least [size] are still to come: fewer, more or none, as the
     * transfer had them. Throws when the phone is gone.
     */
    suspend fun receive(size: Int): ByteArray

    fun close()
}

/**
 * A connection to a phone's `adbd`, as the `adb` server on a computer holds it, for a computer
 * that has none (a web page). It does one service at a time, which is all an installer needs, and
 * reads from the phone only while one runs. After an exception it is of no use any more.
 */
class AdbConnection private constructor(private val reader: Reader, private val pipe: AdbPipe, hello: AdbPacket) {
    /** What the phone is running: `device`, or `recovery`, `sideload`, ... */
    val state: String

    /** What the phone says of itself: `ro.product.model`, ... */
    val properties: Map<String, String>

    private val maxPayload = hello.arg1.coerceIn(4096, MAX_PAYLOAD)
    private var streams = 0

    init {
        // "device::ro.product.name=e3qxeea;ro.product.model=SM-S928B;features=cmd,shell_v2"
        val banner = hello.payload.decodeToString().trimEnd('\u0000')
        state = banner.substringBefore(':')
        properties = banner.split(':', limit = 3).getOrElse(2) { "" }.split(';')
            .filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
    }

    /** Runs [command] in the phone's shell and returns what it printed, on either stream. */
    suspend fun shell(command: String): String = run("exec:$command").decodeToString()

    /**
     * Opens [service], sends it [input] and returns all that it answers until it ends.
     */
    suspend fun run(service: String, input: ByteArray = ByteArray(0)): ByteArray {
        val local = ++streams
        send(AdbPacket(AdbPacket.OPEN, local, 0, service.encodeToByteArray() + 0))
        var remote = 0
        var sent = 0
        val answer = ArrayList<ByteArray>()
        var size = 0
        while (true) {
            val packet = reader.next()
            if (packet.command == AdbPacket.CNXN || packet.command == AdbPacket.AUTH) throw SaidException("The phone started the connection anew")
            // The end of a stream that was over already.
            if (packet.arg1 != local) continue
            when (packet.command) {
                AdbPacket.OKAY -> {
                    remote = packet.arg0
                    if (sent < input.size) {
                        val end = minOf(sent + maxPayload, input.size)
                        send(AdbPacket(AdbPacket.WRTE, local, remote, input.copyOfRange(sent, end)))
                        sent = end
                    }
                }
                AdbPacket.WRTE -> {
                    size += packet.payload.size
                    if (size > MAX_ANSWER) throw SaidException("The phone answered with more than expected")
                    answer += packet.payload
                    send(AdbPacket(AdbPacket.OKAY, local, packet.arg0))
                }
                AdbPacket.CLSE -> {
                    if (remote == 0) throw SaidException("The phone does not offer \"${service.substringBefore(' ')}\"")
                    send(AdbPacket(AdbPacket.CLSE, local, remote))
                    val whole = ByteArray(size)
                    var at = 0
                    for (part in answer) { part.copyInto(whole, at); at += part.size }
                    return whole
                }
            }
        }
    }

    fun close() = pipe.close()

    private suspend fun send(packet: AdbPacket) = pipe.send(packet)

    /** Reads packets out of a pipe, whose transfers need not end where a packet does. */
    private class Reader(private val pipe: AdbPipe) {
        private var kept = ByteArray(0)

        suspend fun next(): AdbPacket {
            fill(AdbPacket.HEADER)
            // What an earlier program left unread in the phone can stand before the first answer.
            while (!AdbPacket.isHeader(kept)) {
                kept = kept.copyOfRange(1, kept.size)
                fill(AdbPacket.HEADER)
            }
            val header = kept
            val size = AdbPacket.intAt(header, 12)
            if (size !in 0..MAX_PAYLOAD) throw SaidException("The phone sent something that is not to be understood")
            fill(AdbPacket.HEADER + size)
            val payload = kept.copyOfRange(AdbPacket.HEADER, AdbPacket.HEADER + size)
            kept = kept.copyOfRange(AdbPacket.HEADER + size, kept.size)
            return AdbPacket(AdbPacket.intAt(header, 0), AdbPacket.intAt(header, 4), AdbPacket.intAt(header, 8), payload)
        }

        private suspend fun fill(size: Int) {
            while (kept.size < size) kept += pipe.receive(size - kept.size)
        }
    }

    companion object {
        /** The most bytes this side takes in one payload, and sends in one. */
        const val MAX_PAYLOAD = 256 * 1024

        private const val MAX_ANSWER = 16 * 1024 * 1024
        private const val HELLO = "host::features=cmd"

        /**
         * Connects over [pipe]. A phone that knows [key] lets the computer in at once; one that does
         * not gets its public half and asks its user, which [onAsking] hears before the wait.
         */
        suspend fun open(pipe: AdbPipe, key: AdbKey, onAsking: () -> Unit = {}): AdbConnection {
            val reader = Reader(pipe)
            pipe.send(AdbPacket(AdbPacket.CNXN, AdbPacket.VERSION, MAX_PAYLOAD, HELLO.encodeToByteArray()))
            var questions = 0
            while (true) {
                val packet = reader.next()
                when {
                    packet.command == AdbPacket.CNXN -> return AdbConnection(reader, pipe, packet)
                    packet.command != AdbPacket.AUTH || packet.arg0 != AdbPacket.TOKEN -> continue
                    questions++ == 0 -> pipe.send(AdbPacket(AdbPacket.AUTH, AdbPacket.SIGNATURE, 0, key.sign(packet.payload)))
                    // Asked again, the phone does not know the key. Once, or its user would be asked again too.
                    questions == 2 -> {
                        onAsking()
                        pipe.send(AdbPacket(AdbPacket.AUTH, AdbPacket.PUBLIC_KEY, 0, key.publicKey.encodeToByteArray() + 0))
                    }
                }
            }
        }
    }
}

/** Sends [packet] as the phone reads it: header and payload in a transfer each. */
private suspend fun AdbPipe.send(packet: AdbPacket) {
    send(packet.header())
    if (packet.payload.isNotEmpty()) send(packet.payload)
}
