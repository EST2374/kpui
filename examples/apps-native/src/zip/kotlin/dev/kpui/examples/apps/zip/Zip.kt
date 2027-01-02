// Zip files written and read with Okio, whose own reader checks no check sums, says nothing of
// passwords, and takes the names in a zip for paths of its own. Nothing here needs a system: the
// program for Linux packs and unpacks with it, and the tests of examples/apps compile this folder
// once more for the JVM and hold it against Java's zip files.
package dev.kpui.examples.apps.zip

import dev.kpui.CalendarDate
import dev.kpui.examples.platform.Zone
import dev.kpui.examples.platform.moment
import dev.kpui.examples.platform.wall
import okio.Buffer
import okio.Deflater
import okio.DeflaterSink
import okio.FileHandle
import okio.FileSystem
import okio.ForwardingSource
import okio.IOException
import okio.Inflater
import okio.InflaterSource
import okio.Path
import okio.Sink
import okio.Source
import okio.Timeout
import okio.buffer
import okio.use

/**
 * Writes the zip file [path], which must not be there yet: [folder] and [file] for what it holds,
 * in the order it is to be listed, then [finish]. Files are made smaller with zlib's deflate,
 * which Okio brings, as every program that reads a zip expects. [close] lets go of the file, also
 * of one that was not finished, which is then no zip and for its caller to delete.
 *
 * Names are written as UTF-8 and marked so. A time is kept twice, as the readers differ: by the
 * clocks of [zone], which the zip does not name, and in seconds since 1970, which Java, Okio and
 * `unzip` prefer.
 *
 * A file of four gigabytes or more, an archive as long, or more than 65,535 entries need the wider
 * numbers of "zip64". A file gets them when its [file] call says it is that large; [wideFrom] is
 * where that begins, lower only in tests.
 */
class ZipWriter(
    files: FileSystem,
    path: Path,
    private val zone: Zone,
    private val wideFrom: Long = WIDE_FROM,
) {
    private class Entry(
        val name: ByteArray,
        val folder: Boolean,
        /** Date and time as the header has them; seconds since 1970 where they fit the extra field for them. */
        val clock: Int,
        val seconds: Int?,
        val at: Long,
        val wide: Boolean,
    ) {
        var crc = 0
        var packed = 0L
        var size = 0L
    }

    private val handle: FileHandle = files.openReadWrite(path, mustCreate = true)
    private val entries = ArrayList<Entry>()
    private var at = 0L
    private var open = true

    /** How many files and folders were added. */
    val count: Int get() = entries.size

    /** Adds the folder [name], with `/` between its parts; [modified] in milliseconds, `null` where nobody knows. */
    fun folder(name: String, modified: Long?) {
        val entry = entry(if (name.endsWith("/")) name else "$name/", true, modified, wide = false)
        put(local(entry))
        entries += entry
    }

    /**
     * Adds the file [name] with what [content] gives, which is read to its end but not closed.
     * [expected] is how long the file is said to be, which decides the width of its numbers: one
     * that turns out to need wider ones than it was given is an [IOException]. [step] is called
     * before each piece, and ends the writing by throwing.
     */
    fun file(name: String, modified: Long?, expected: Long, content: Source, step: () -> Unit = {}) {
        val entry = entry(name, false, modified, wide = expected >= wideFrom)
        val head = local(entry)
        val length = head.size
        put(head)
        val start = at
        val counted = Counted(handle.sink(start))
        var crc = -1
        val piece = ByteArray(PIECE)
        val from = content.buffer()
        DeflaterSink(counted, Deflater(DEFAULT_LEVEL, true)).buffer().use { packed ->
            while (true) {
                step()
                val count = from.read(piece, 0, PIECE)
                if (count < 0) break
                crc = crc32(piece, count, crc)
                entry.size += count
                packed.write(piece, 0, count)
            }
        }
        entry.crc = crc.inv()
        entry.packed = counted.bytes
        if (!entry.wide && (entry.size >= wideFrom || entry.packed >= WIDE)) throw IOException("$name is larger than it was said to be")
        // The header once more, now that the sizes and the check sum in it are known.
        handle.write(entry.at, local(entry), length)
        at = start + entry.packed
        entries += entry
    }

    /** Leaves [bytes] of the file unused before what comes next, as an archive may; the tests reach four gigabytes so. */
    internal fun leave(bytes: Long) {
        at += bytes
        handle.resize(at)
    }

    /** Writes the list of all that was added, which makes the file a zip, and closes it. */
    fun finish() {
        val start = at
        for (entry in entries) put(central(entry))
        val length = at - start
        val wide = entries.size >= MANY || length >= WIDE || start >= WIDE
        val end = Buffer()
        if (wide) {
            val record = at
            end.writeIntLe(END_WIDE).writeLongLe(44).writeShortLe(45).writeShortLe(45).writeIntLe(0).writeIntLe(0)
            end.writeLongLe(entries.size.toLong()).writeLongLe(entries.size.toLong()).writeLongLe(length).writeLongLe(start)
            end.writeIntLe(END_WIDE_AT).writeIntLe(0).writeLongLe(record).writeIntLe(1)
        }
        end.writeIntLe(END).writeShortLe(0).writeShortLe(0)
        end.writeShortLe(minOf(entries.size, MANY)).writeShortLe(minOf(entries.size, MANY))
        end.writeIntLe(minOf(length, WIDE).toInt()).writeIntLe(minOf(start, WIDE).toInt()).writeShortLe(0)
        put(end)
        handle.flush()
        close()
    }

    /** Lets go of the file. */
    fun close() {
        if (!open) return
        open = false
        handle.close()
    }

    private fun entry(name: String, folder: Boolean, modified: Long?, wide: Boolean): Entry {
        val bytes = name.encodeToByteArray()
        if (bytes.isEmpty() || bytes.size > MANY) throw IOException("A zip takes no name of ${bytes.size} bytes")
        val seconds = modified?.let { it.floorDiv(1000) }?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
        return Entry(bytes, folder, clock(modified), seconds, at, wide)
    }

    private fun put(bytes: Buffer) {
        val count = bytes.size
        handle.write(at, bytes, count)
        at += count
    }

    // What stands before a file's content. The sizes of a wide one are in its extra field, both, as a
    // program needs them that reads the zip from its start.
    private fun local(entry: Entry): Buffer {
        val extra = Buffer()
        if (entry.wide) extra.writeShortLe(WIDE_FIELD).writeShortLe(16).writeLongLe(entry.size).writeLongLe(entry.packed)
        times(entry, extra)
        return Buffer().writeIntLe(LOCAL).writeShortLe(if (entry.wide) 45 else 20).also { shared(entry, it, entry.wide) }
            .writeShortLe(entry.name.size).writeShortLe(extra.size.toInt()).write(entry.name).also { it.writeAll(extra) }
    }

    // An entry of the list at the end, where the extra field holds only the numbers that did not fit.
    private fun central(entry: Entry): Buffer {
        val far = entry.at >= WIDE
        val extra = Buffer()
        if (entry.wide || far) {
            extra.writeShortLe(WIDE_FIELD).writeShortLe((if (entry.wide) 16 else 0) + (if (far) 8 else 0))
            if (entry.wide) extra.writeLongLe(entry.size).writeLongLe(entry.packed)
            if (far) extra.writeLongLe(entry.at)
        }
        times(entry, extra)
        val version = if (entry.wide || far) 45 else 20
        return Buffer().writeIntLe(CENTRAL).writeShortLe(version).writeShortLe(version).also { shared(entry, it, entry.wide) }
            .writeShortLe(entry.name.size).writeShortLe(extra.size.toInt()).writeShortLe(0).writeShortLe(0).writeShortLe(0)
            // Of all a system can say of a file, only that it is a folder.
            .writeIntLe(if (entry.folder) 0x10 else 0)
            .writeIntLe(if (far) -1 else entry.at.toInt()).write(entry.name).also { it.writeAll(extra) }
    }

    // What both headers say alike: the name is UTF-8, how the content is packed, when it was changed, its check sum and sizes.
    private fun shared(entry: Entry, into: Buffer, wide: Boolean) {
        into.writeShortLe(UTF8_NAMES).writeShortLe(if (entry.folder) STORED else DEFLATED).writeIntLe(entry.clock).writeIntLe(entry.crc)
        into.writeIntLe(if (wide) -1 else entry.packed.toInt()).writeIntLe(if (wide) -1 else entry.size.toInt())
    }

    private fun times(entry: Entry, extra: Buffer) {
        if (entry.seconds != null) extra.writeShortLe(TIMES_FIELD).writeShortLe(5).writeByte(1).writeIntLe(entry.seconds)
    }

    // Date and time in 32 bits, the wall clock's: years from 1980, seconds halved. The first day of
    // 1980 stands for none and for what the field cannot hold.
    private fun clock(millis: Long?): Int {
        val none = NO_DATE shl 16
        if (millis == null) return none
        val wall = zone.wall(millis).floorDiv(1000L)
        val date = CalendarDate.ofEpochDay(wall.floorDiv(86_400))
        if (date.year !in 1980..2107) return none
        val second = wall.mod(86_400)
        return ((date.year - 1980) shl 25) or (date.month shl 21) or (date.day shl 16) or
            ((second / 3600) shl 11) or (second / 60 % 60 shl 5) or (second % 60 / 2)
    }

    // How many bytes went into the file, which is what the packed content takes there.
    private class Counted(private val sink: Sink) : Sink {
        var bytes = 0L

        override fun write(source: Buffer, byteCount: Long) {
            sink.write(source, byteCount)
            bytes += byteCount
        }

        override fun flush() = sink.flush()
        override fun timeout(): Timeout = sink.timeout()
        override fun close() = sink.close()
    }

    private companion object {
        // zlib's own choice between fast and small.
        const val DEFAULT_LEVEL = -1

        // A little under four gigabytes: content that cannot be made smaller grows by a few bytes when packed.
        const val WIDE_FROM = 0xFFF0_0000L
    }
}

/** What a zip file's end says of its list: how many entries, and where in the file it is. */
class ZipEnd(val entries: Long, val length: Long, val at: Long)

/** The zip file is not what it says of itself: a part of it is missing or was changed. */
class ZipDamagedException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * One line of a zip file's own list: the [name] as it was written, usually with `/` between its
 * parts and at the end of a folder's, how the content is packed ([method]: 0 as it is, 8 deflated),
 * its check sum [crc], how long it is [packed] and its [size] unpacked.
 */
class ZipListed internal constructor(
    val name: String,
    private val flags: Int,
    val method: Int,
    internal val crc: Int,
    val packed: Long,
    val size: Long,
    internal val at: Long,
    private val clock: Int,
    private val seconds: Int?,
) {
    /** Whether the content is locked with a password. */
    val locked: Boolean get() = flags and 1 != 0

    /** Whether the content is packed in a way [unpack] knows, which are the two that nearly all programs use. */
    val known: Boolean get() = method == STORED || method == DEFLATED

    /**
     * When the file was changed, in milliseconds since 1970, or `null` where the zip does not say.
     * Many say only what a clock showed: it is taken for one in [zone].
     */
    fun modified(zone: Zone): Long? {
        if (seconds != null) return seconds * 1000L
        val month = clock shr 21 and 15
        val day = clock shr 16 and 31
        // No date at all, or the day that stands for none.
        if (month !in 1..12 || day == 0 || clock ushr 16 == NO_DATE) return null
        val date = CalendarDate(1980 + (clock ushr 25), month, 1).epochDay + day - 1
        val wall = (date * 86_400L + (clock shr 11 and 31) * 3600 + (clock shr 5 and 63) * 60 + (clock and 31) * 2) * 1000
        return zone.moment(wall)
    }
}

/**
 * The end of the zip file [archive], or `null` where it has none: then it is no zip, or one that
 * was cut short ([startsAsZip] tells which).
 */
fun zipEnd(files: FileSystem, archive: Path): ZipEnd? = files.openReadOnly(archive).use { file ->
    val length = file.size()
    // Behind the end only a comment may stand, of 65,535 bytes at most.
    val tail = ByteArray(minOf(length, END_LENGTH + 0xFFFFL).toInt())
    val from = length - tail.size
    read(file, from, tail)
    val end = (tail.size - END_LENGTH downTo 0).firstOrNull { number(tail, it, 4) == END.toLong() } ?: return null
    val entries = number(tail, end + 10, 2)
    val size = number(tail, end + 12, 4)
    val at = number(tail, end + 16, 4)
    val said = ZipEnd(entries, size, at)
    if (entries.toInt() != MANY && size != WIDE && at != WIDE) return said
    // Numbers that did not fit are in a record before it, which a short one points to.
    val pointer = ByteArray(20)
    if (from + end < pointer.size) return said
    read(file, from + end - pointer.size, pointer)
    if (number(pointer, 0, 4) != END_WIDE_AT.toLong()) return said
    val record = ByteArray(56)
    val recordAt = number(pointer, 8, 8)
    if (recordAt < 0 || recordAt > length - record.size) throw ZipDamagedException("The end points outside the file")
    read(file, recordAt, record)
    if (number(record, 0, 4) != END_WIDE.toLong()) throw ZipDamagedException("The end points to something else")
    ZipEnd(number(record, 32, 8), number(record, 40, 8), number(record, 48, 8))
}

/** Whether [archive] begins as a zip file does, with a file's header: one without an end was a zip, then. */
fun startsAsZip(files: FileSystem, archive: Path): Boolean = files.openReadOnly(archive).use { file ->
    if (file.size() < 4) return false
    val start = ByteArray(4)
    read(file, 0, start)
    number(start, 0, 4) == LOCAL.toLong()
}

/** The list the zip file [archive] keeps of what it holds, which [end] says where to find; [ZipDamagedException] where it is not. */
fun zipListed(files: FileSystem, archive: Path, end: ZipEnd): List<ZipListed> = files.openReadOnly(archive).use { file ->
    if (end.at < 0 || end.length !in 0..MOST_LIST || end.entries < 0 || end.at > file.size() - end.length) {
        throw ZipDamagedException("The list is not where the end says")
    }
    val list = ByteArray(end.length.toInt())
    read(file, end.at, list)
    val out = ArrayList<ZipListed>()
    var at = 0
    for (n in 0 until end.entries) {
        if (at + CENTRAL_LENGTH > list.size || number(list, at, 4) != CENTRAL.toLong()) throw ZipDamagedException("The list ends after $n of ${end.entries}")
        val nameEnd = at + CENTRAL_LENGTH + number(list, at + 28, 2).toInt()
        val extraEnd = nameEnd + number(list, at + 30, 2).toInt()
        val next = extraEnd + number(list, at + 32, 2).toInt()
        if (next > list.size) throw ZipDamagedException("The list ends within an entry")
        var packed = number(list, at + 20, 4)
        var size = number(list, at + 24, 4)
        var start = number(list, at + 42, 4)
        var seconds: Int? = null
        // The extra fields: each its kind, its length and so many bytes.
        var field = nameEnd
        while (field + 4 <= extraEnd) {
            val kind = number(list, field, 2).toInt()
            var value = field + 4
            val valueEnd = value + number(list, field + 2, 2).toInt()
            if (valueEnd > extraEnd) break
            // Of the numbers that did not fit, those that did not, in this order.
            fun wide(short: Long): Long = if (short == WIDE && value + 8 <= valueEnd) number(list, value, 8).also { value += 8 } else short
            if (kind == WIDE_FIELD) {
                size = wide(size)
                packed = wide(packed)
                start = wide(start)
            } else if (kind == TIMES_FIELD && valueEnd - value >= 5 && list[value].toInt() and 1 != 0) {
                seconds = number(list, value + 1, 4).toInt()
            }
            field = valueEnd
        }
        if (size < 0 || packed < 0 || start < 0) throw ZipDamagedException("An entry of the list says impossible sizes")
        out += ZipListed(
            nameIn(list, at + CENTRAL_LENGTH, nameEnd), number(list, at + 8, 2).toInt(), number(list, at + 10, 2).toInt(),
            number(list, at + 16, 4).toInt(), packed, size, start, number(list, at + 12, 4).toInt(), seconds,
        )
        at = next
    }
    out
}

/**
 * Unpacks [entry] of the zip file that is open as [file] into [into], which is not closed.
 * [step] is told before each piece how many bytes the one before had, and ends the work by
 * throwing. Content that is not what the list says, in its size or its check sum, is a
 * [ZipDamagedException]; what was written until then is for the caller to delete.
 */
fun unpack(file: FileHandle, entry: ZipListed, into: Sink, step: (bytes: Int) -> Unit = {}) {
    val head = ByteArray(LOCAL_LENGTH)
    read(file, entry.at, head)
    if (number(head, 0, 4) != LOCAL.toLong()) throw ZipDamagedException("${entry.name} is not where the list says")
    // The name and the extra field stand here once more, the field often not as long as in the list.
    val start = entry.at + LOCAL_LENGTH + number(head, 26, 2) + number(head, 28, 2)
    val packed = Packed(file.source(start), entry.packed)
    val piece = Buffer()
    val bytes = ByteArray(PIECE)
    var crc = -1
    var size = 0L
    var count = 0
    (if (entry.method == STORED) packed else InflaterSource(packed, Inflater(true))).use { content ->
        while (true) {
            step(count)
            val came = try {
                content.read(piece, PIECE.toLong())
            } catch (e: IOException) {
                // Only the disk's own failure is not the zip's.
                throw if (packed.failed) e else ZipDamagedException("${entry.name} cannot be unpacked", e)
            }
            if (came < 0) break
            count = came.toInt()
            size += count
            if (size > entry.size) throw ZipDamagedException("${entry.name} is longer than the list says")
            var read = 0
            while (read < count) read += piece.read(bytes, read, count - read)
            crc = crc32(bytes, count, crc)
            piece.write(bytes, 0, count)
            into.write(piece, count.toLong())
        }
    }
    if (size != entry.size) throw ZipDamagedException("${entry.name} is shorter than the list says")
    if (crc.inv() != entry.crc) throw ZipDamagedException("${entry.name} has another check sum than the list says")
}

// The [left] bytes of one entry, and whether reading them failed.
private class Packed(source: Source, private var left: Long) : ForwardingSource(source) {
    var failed = false
        private set

    override fun read(sink: Buffer, byteCount: Long): Long {
        if (left == 0L) return -1
        val count = try {
            super.read(sink, minOf(byteCount, left))
        } catch (e: IOException) {
            failed = true
            throw e
        }
        if (count > 0) left -= count
        return count
    }
}

private fun read(file: FileHandle, at: Long, into: ByteArray) {
    var done = 0
    while (done < into.size) {
        val count = file.read(at + done, into, done, into.size - done)
        if (count <= 0) throw ZipDamagedException("The file ends at ${at + done}")
        done += count
    }
}

// A name is UTF-8 in nearly every zip, marked so or not. The others have it as zip files began, in
// the characters of the first PCs, which Windows still writes: the letters of Western Europe are
// where they were in the code pages that came after.
private fun nameIn(list: ByteArray, from: Int, to: Int): String = try {
    list.decodeToString(from, to, throwOnInvalidSequence = true)
} catch (_: CharacterCodingException) {
    CharArray(to - from) { i -> (list[from + i].toInt() and 0xFF).let { if (it < 0x80) it.toChar() else FIRST_PC[it - 0x80] } }.concatToString()
}

// The number in the [count] bytes from [from], the lowest first as everywhere in a zip.
private fun number(bytes: ByteArray, from: Int, count: Int): Long {
    var value = 0L
    for (i in 0 until count) value = value or ((bytes[from + i].toLong() and 0xFF) shl (8 * i))
    return value
}

private val crcTable = IntArray(256) { n -> (0 until 8).fold(n) { c, _ -> if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 } }

/**
 * The zip's check sum (CRC-32) of the first [count] of [bytes], carried on from [before]: begin
 * with -1 and turn every bit of the last result over (`inv()`).
 */
fun crc32(bytes: ByteArray, count: Int = bytes.size, before: Int = -1): Int {
    var c = before
    for (i in 0 until count) c = crcTable[(c xor bytes[i].toInt()) and 0xFF] xor (c ushr 8)
    return c
}

private const val LOCAL = 0x04034b50
private const val CENTRAL = 0x02014b50
private const val END = 0x06054b50
private const val END_WIDE = 0x06064b50
private const val END_WIDE_AT = 0x07064b50

// How long a file's header and an entry of the list are before the name, and the end without its comment.
private const val LOCAL_LENGTH = 30
private const val CENTRAL_LENGTH = 46
private const val END_LENGTH = 22

// What a header's four bytes and two bytes say of a number that does not fit them.
private const val WIDE = 0xFFFF_FFFFL
private const val MANY = 0xFFFF

// The extra fields for numbers that did not fit, and for the time in seconds since 1970.
private const val WIDE_FIELD = 0x0001
private const val TIMES_FIELD = 0x5455

// The first day of 1980, which stands for no date.
private const val NO_DATE = 0x21

private const val UTF8_NAMES = 0x800
private const val STORED = 0
private const val DEFLATED = 8

// How much is read and packed at a time.
private const val PIECE = 1 shl 16

// More than any list of files a person packs: a list said to be longer is not read into memory.
private const val MOST_LIST = 256L * 1024 * 1024

// The upper half of code page 437, the one a zip's names are in unless they say otherwise.
private const val FIRST_PC =
    "ÇüéâäàåçêëèïîìÄÅÉæÆôöòûùÿÖÜ¢£¥₧ƒáíóúñÑªº¿⌐¬½¼¡«»░▒▓│┤╡╢╖╕╣║╗╝╜╛┐" +
        "└┴┬├─┼╞╟╚╔╩╦╠═╬╧╨╤╥╙╘╒╓╫╪┘┌█▄▌▐▀αßΓπΣσµτΦΘΩδ∞φε∩≡±≥≤⌠⌡÷≈°∙·√ⁿ²■\u00A0"
