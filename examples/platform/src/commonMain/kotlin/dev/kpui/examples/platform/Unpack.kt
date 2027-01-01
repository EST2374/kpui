package dev.kpui.examples.platform

/**
 * Unpacks [bytes], which are a gzip file or a zlib stream (whose first bytes tell which). Throws an
 * [IOException] for anything else, for a stream that is damaged or cut short, and for one of more than
 * [most] bytes: a few packed ones can claim to be gigabytes.
 */
expect fun unpacked(bytes: ByteArray, most: Int = 64 * 1024 * 1024): ByteArray

/** Whether [bytes] begin as a gzip file does. */
fun isGzip(bytes: ByteArray): Boolean = bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
