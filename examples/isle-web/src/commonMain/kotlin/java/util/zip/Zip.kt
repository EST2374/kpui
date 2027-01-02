// Zip archives in memory. What is written is stored as it is, not made smaller; what is read must
// be stored so too, since a page cannot unpack without waiting (its DecompressionStream answers later).
package java.util.zip

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.TimeZone
import dev.kpui.CalendarDate

/** What is wrong with an archive itself, by Java's name. */
class ZipException(message: String? = null) : IOException(message)

/** A file or folder in an archive; a folder's name ends in a slash. */
class ZipEntry(val name: String) {
    /** When it was last changed, or -1 where the archive does not say. */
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
        extra(entry)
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
            extra(entry)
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
    // time and date (1 January 1980 for none), checksum, both sizes, the lengths of the name and the extras.
    private fun header(entry: ZipEntry) {
        put(20, 2); put(0x800, 2); put(0, 2); put(clockTime(entry.time), 4)
        put(entry.crc, 4); put(entry.size, 4); put(entry.size, 4)
        put(entry.name.encodeToByteArray().size, 2); put(if (entry.time < 0) 0 else 9, 2)
    }

    // The header's time has no zone and only every other second; this one is counted from 1970.
    private fun extra(entry: ZipEntry) {
        if (entry.time < 0) return
        put(TIMES, 2); put(5, 2); put(1, 1); put((entry.time / 1000).toInt(), 4)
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
            if (nameEnd > bytes.size) throw EOFException("The archive is cut off")
            val entry = ZipEntry(bytes.decodeToString(at + 30, nameEnd))
            entry.time = timeIn(bytes, number(at + 10, 4), nameEnd, nameEnd + number(at + 28, 2))
            at = nameEnd + number(at + 28, 2)
            if (packed) throw IOException("Compressed archives cannot be opened in the browser")
            if (size < 0 || at + size > bytes.size) throw EOFException("The archive is cut off")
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

    private fun number(from: Int, count: Int): Int = numberIn(bytes, from, count)
}

internal const val LOCAL = 0x04034b50
internal const val CENTRAL = 0x02014b50
internal const val END = 0x06054b50

// The extra field that Unix programs keep a file's times in.
private const val TIMES = 0x5455

/** The number in the [count] bytes from [from], the lowest first as everywhere in an archive. */
internal fun numberIn(bytes: ByteArray, from: Int, count: Int): Int {
    var value = 0
    for (i in 0 until count) value = value or ((bytes[from + i].toInt() and 0xff) shl (8 * i))
    return value
}

/** When an entry was changed, by the extras between [from] and [to] or else its header's [clock], as the wall clock here. */
internal fun timeIn(bytes: ByteArray, clock: Int, from: Int, to: Int): Long {
    var at = from
    while (at + 4 <= to && to <= bytes.size) {
        val size = numberIn(bytes, at + 2, 2)
        if (numberIn(bytes, at, 2) == TIMES && size >= 5 && at + 9 <= to && bytes[at + 4].toInt() and 1 != 0) return numberIn(bytes, at + 5, 4) * 1000L
        at += 4 + size
    }
    val date = clock ushr 16
    val month = (date shr 5) and 15
    val day = date and 31
    if (month !in 1..12 || day == 0 || clock == clockTime(-1)) return -1
    val seconds = ((clock ushr 11) and 31) * 3600L + ((clock ushr 5) and 63) * 60 + (clock and 31) * 2
    val wall = (CalendarDate(1980 + (date shr 9), month, day).epochDay * 86_400 + seconds) * 1000
    // The zone's offset is asked for by the time that is looked for; an hour off once a year at most.
    return wall - TimeZone.getDefault().getOffset(wall)
}

// Date and time in 32 bits, the wall clock's: years from 1980, seconds halved.
private fun clockTime(millis: Long): Int {
    val none = 0x21 shl 16
    if (millis < 0) return none
    val wall = (millis + TimeZone.getDefault().getOffset(millis)) / 1000
    val date = CalendarDate.ofEpochDay(wall / 86_400)
    if (date.year !in 1980..2107) return none
    val second = (wall % 86_400).toInt()
    return ((date.year - 1980) shl 25) or (date.month shl 21) or (date.day shl 16) or
        ((second / 3600) shl 11) or (second / 60 % 60 shl 5) or (second % 60 / 2)
}

private val crcTable = IntArray(256) { n -> (0 until 8).fold(n) { c, _ -> if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 } }

internal fun crc32(bytes: ByteArray): Int {
    var c = -1
    for (byte in bytes) c = crcTable[(c xor byte.toInt()) and 0xff] xor (c ushr 8)
    return c.inv()
}
