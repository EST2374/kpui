package dev.kpui.examples.apps.installer.adb

/**
 * One packet of the ADB protocol, as `adb` and the `adbd` on a phone send them to each other: a
 * header of six numbers of 32 bits, the lowest byte first, and then the [payload].
 */
class AdbPacket(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray = NOTHING) {
    /** The 24 bytes that go ahead of the payload, in a USB transfer of their own. */
    fun header(): ByteArray {
        val bytes = ByteArray(HEADER)
        putInt(bytes, 0, command)
        putInt(bytes, 4, arg0)
        putInt(bytes, 8, arg1)
        putInt(bytes, 12, payload.size)
        // Phones from Android 9 on ignore the sum; older ones refuse a packet with a wrong one.
        putInt(bytes, 16, payload.sumOf { it.toInt() and 0xFF })
        putInt(bytes, 20, command.inv())
        return bytes
    }

    override fun toString(): String = "${nameOf(command)}($arg0, $arg1, ${payload.size} bytes)"

    companion object {
        /** The size of a packet's header. */
        const val HEADER = 24

        /** Opens the connection, from both sides: version, most bytes in a payload, and who one is. */
        const val CNXN = 0x4e584e43

        /** The question who the computer is ([TOKEN]) and its answers ([SIGNATURE], [PUBLIC_KEY]). */
        const val AUTH = 0x48545541

        /** Opens a stream to the service named in the payload. */
        const val OPEN = 0x4e45504f

        /** The stream is open, or the last [WRTE] has arrived. */
        const val OKAY = 0x59414b4f

        /** Bytes of a stream; the next only after an [OKAY]. */
        const val WRTE = 0x45545257

        /** The stream is over, or was not opened. */
        const val CLSE = 0x45534c43

        const val TOKEN = 1
        const val SIGNATURE = 2
        const val PUBLIC_KEY = 3

        /** The protocol's version since Android 9, whose packets need no right checksum. */
        const val VERSION = 0x01000001

        private val NOTHING = ByteArray(0)
        private val KNOWN = intArrayOf(CNXN, AUTH, OPEN, OKAY, WRTE, CLSE)

        /** Whether the 24 bytes of [bytes] from [at] on are a header: a command, and its opposite at the end. */
        fun isHeader(bytes: ByteArray, at: Int = 0): Boolean {
            val command = intAt(bytes, at)
            return command in KNOWN && intAt(bytes, at + 20) == command.inv()
        }

        /** The four letters of [command]. */
        fun nameOf(command: Int): String = CharArray(4) { (command ushr (8 * it) and 0xFF).toChar() }.concatToString()

        internal fun intAt(bytes: ByteArray, at: Int): Int =
            (0 until 4).fold(0) { value, i -> value or ((bytes[at + i].toInt() and 0xFF) shl (8 * i)) }

        internal fun putInt(bytes: ByteArray, at: Int, value: Int) {
            for (i in 0 until 4) bytes[at + i] = (value ushr (8 * i)).toByte()
        }
    }
}
