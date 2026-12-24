// Zip archives in memory. What is written is stored as it is, not made smaller; what is read must
// be stored so too, since a page cannot unpack without waiting (its DecompressionStream answers later).
package java.util.zip

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** A file or folder in an archive; a folder's name ends in a slash. */
class ZipEntry(val name: String) {
    /** When it was last changed, or -1 where the archive does not say. The archives here do not. */
    var time: Long = -1
    val isDirectory: Boolean get() = name.endsWith("/")

    internal var size = 0
    internal var crc = 0
    internal var at = 0
}

class ZipOutputStream(private val out: OutputStream) : OutputStream() {
    private val entries = ArrayList<ZipEntry>()
    private var written = 0
    private var content: java.io.ByteArrayOutputStream? = null

    fun putNextEntry(entry: ZipEntry) {
        entries += entry
        content = java.io.ByteArrayOutputStream()
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) = content!!.write(bytes, offset, length)

    fun closeEntry() {
        val bytes = content!!.toByteArray()
        val entry = entries.last()
        entry.size = bytes.size
        entry.crc = crc32(bytes)
        entry.at = written
        put(LOCAL, 4)
        header(entry)
        put(entry.name)
        out.write(bytes)
        written += bytes.size
        content = null
    }

    override fun close() {
        val start = written
        for (entry in entries) {
            put(CENTRAL, 4)
            put(20, 2)
            header(entry)
            for (n in 0 until 3) put(0, 2) // comment, disk, inner attributes
            put(0, 4)
            put(entry.at, 4)
            put(entry.name)
        }
        val length = written - start
        put(END, 4)
        put(0, 4)
        put(entries.size, 2)
        put(entries.size, 2)
        put(length, 4)
        put(start, 4)
        put(0, 2)
        out.close()
    }

    // The part the local header and the central one share: version, flags (names in UTF-8), method,
    // time and date (1 January 1980), checksum, both sizes, the lengths of the name and the extras.
    private fun header(entry: ZipEntry) {
        put(20, 2); put(0x800, 2); put(0, 2); put(0, 2); put(0x21, 2)
        put(entry.crc, 4); put(entry.size, 4); put(entry.size, 4)
        put(entry.name.encodeToByteArray().size, 2); put(0, 2)
    }

    private fun put(value: Int, bytes: Int) {
        out.write(ByteArray(bytes) { (value ushr (8 * it)).toByte() })
        written += bytes
    }

    private fun put(text: String) {
        val bytes = text.encodeToByteArray()
        out.write(bytes)
        written += bytes.size
    }
}

class ZipInputStream(input: InputStream) : InputStream() {
    private val bytes = java.io.ByteArrayOutputStream().also { input.copyTo(it) }.toByteArray()
    private var at = 0
    private var end = 0

    /** The next entry, whose content is then read from this stream; `null` after the last. */
    val nextEntry: ZipEntry?
        get() {
            at = end
            if (at + 30 > bytes.size || number(at, 4) != LOCAL) return null
            // Bit 3: the sizes come after the content, as a program writes that does not know them yet.
            val packed = number(at + 8, 2) != 0 || number(at + 6, 2) and 8 != 0
            val size = number(at + 18, 4)
            val nameEnd = at + 30 + number(at + 26, 2)
            if (nameEnd > bytes.size) throw IOException("The archive is cut off")
            val entry = ZipEntry(bytes.decodeToString(at + 30, nameEnd))
            at = nameEnd + number(at + 28, 2)
            if (packed) throw IOException("Compressed archives cannot be opened in the browser")
            if (size < 0 || at + size > bytes.size) throw IOException("The archive is cut off")
            end = at + size
            return entry
        }

    override fun read(into: ByteArray, offset: Int, length: Int): Int {
        if (at >= end) return -1
        val n = minOf(length, end - at)
        bytes.copyInto(into, offset, at, at + n)
        at += n
        return n
    }

    private fun number(from: Int, count: Int): Int {
        var value = 0
        for (i in 0 until count) value = value or ((bytes[from + i].toInt() and 0xff) shl (8 * i))
        return value
    }
}

private const val LOCAL = 0x04034b50
private const val CENTRAL = 0x02014b50
private const val END = 0x06054b50

private val crcTable = IntArray(256) { n -> (0 until 8).fold(n) { c, _ -> if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 } }

private fun crc32(bytes: ByteArray): Int {
    var c = -1
    for (byte in bytes) c = crcTable[(c xor byte.toInt()) and 0xff] xor (c ushr 8)
    return c.inv()
}
