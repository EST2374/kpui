package dev.kpui.skin

/** Why a file is no skin, in words for its designer. */
class SkinFileException(message: String) : Exception(message)

/** The bytes that [packed] was made of by "deflate", which have to be [size]. Throws a [SkinFileException] when they are not. */
internal expect suspend fun inflated(packed: ByteArray, size: Int): ByteArray

/**
 * Reads the ZIP files that skins with pictures come in. They come from strangers, so everything that a
 * file says of itself is looked at before anything is unpacked, and what a tool for archives would let
 * pass is refused: sizes that are not true, parts that lie over each other, a second file of one name,
 * an entry in the folder above. Nothing is ever written to a path that a file names.
 *
 * Only the packing itself is undone by what the system has for it ([inflated]). The directory is read
 * here, since it has to be the same on every platform: what one accepts has to go on all of them.
 */
internal object SkinZip {
    /** One file in the archive, as the directory at its end says. */
    class Entry(val name: String, val isPacked: Boolean, val checksum: Int, val packed: Int, val size: Int, val header: Int)

    /** More than any skin has: what a system adds to an archive counts too. */
    private const val MOST_ENTRIES = 200

    private const val END = 0x06054b50
    private const val DIRECTORY = 0x02014b50
    private const val LOCAL = 0x04034b50
    private const val END_SIZE = 22
    private const val DIRECTORY_SIZE = 46
    private const val LOCAL_SIZE = 30
    private const val LONGEST_COMMENT = 0xFFFF

    private const val STORED = 0
    private const val DEFLATED = 8

    /** Whether [bytes] begin as an archive does. */
    fun isZip(bytes: ByteArray): Boolean = bytes.size > 4 && bytes.int(0).let { it == LOCAL || it == END }

    /** The files in [zip], without folders. */
    fun entries(zip: ByteArray): List<Entry> {
        val end = end(zip)
        val count = zip.short(end + 10)
        if (zip.short(end + 4) != 0 || zip.short(end + 6) != 0 || zip.short(end + 8) != count) refuse("it is one part of several")
        if (count > MOST_ENTRIES) refuse("there are $count files in it, $MOST_ENTRIES are allowed")
        val long = zip.long(end + 12)
        var at = zip.long(end + 16)
        if (at + long != end.toLong()) refuse("its directory is not where it says")
        val out = ArrayList<Entry>()
        repeat(count) {
            val from = at.toInt()
            if (at + DIRECTORY_SIZE > end || zip.int(from) != DIRECTORY) refuse("its directory is damaged")
            val names = zip.short(from + 28)
            at += DIRECTORY_SIZE + names + zip.short(from + 30) + zip.short(from + 32)
            if (at > end) refuse("its directory is damaged")
            val name = zip.decodeToString(from + DIRECTORY_SIZE, from + DIRECTORY_SIZE + names)
            // A name that leads elsewhere is no slip of the pen. It would do no harm here, where no name becomes a path.
            if (name.startsWith('/') || '\\' in name || ':' in name || name.split('/').any { it == ".." } || name.any { it.isISOControl() }) refuse("a name in it leads out of it: ${told(name)}")
            val method = zip.short(from + 10)
            val packed = zip.long(from + 20)
            val size = zip.long(from + 24)
            val header = zip.long(from + 42)
            if (name.endsWith('/')) return@repeat
            if (zip.short(from + 8) and ENCRYPTED != 0) refuse("${told(name)} has a password")
            if (method != STORED && method != DEFLATED) refuse("${told(name)} is packed in a way that is not known here")
            if (packed > zip.size || header + LOCAL_SIZE + packed > end || size > Int.MAX_VALUE) refuse("${told(name)} is not as large as it says")
            if (method == STORED && packed != size) refuse("${told(name)} is not as large as it says")
            out.add(Entry(name, method == DEFLATED, zip.int(from + 16), packed.toInt(), size.toInt(), header.toInt()))
        }
        if (at != end.toLong()) refuse("its directory is damaged")
        out.groupingBy { it.name }.eachCount().entries.firstOrNull { it.value > 1 }?.let { refuse("${told(it.key)} is there ${it.value} times") }
        // Archives that unpack to a thousand times their size have many entries share the same bytes.
        var last = 0
        for (entry in out.sortedBy { it.header }) {
            if (entry.header < last) refuse("two files in it lie over each other")
            last = start(zip, entry) + entry.packed
            if (last > end) refuse("${told(entry.name)} is not as large as it says")
        }
        return out
    }

    /** An archive of [files] by their names, which are of plain letters. Nothing is packed: pictures are already, and the rest is small. */
    fun write(files: Map<String, ByteArray>): ByteArray {
        val out = ByteArray(files.entries.sumOf { (name, bytes) -> LOCAL_SIZE + DIRECTORY_SIZE + 2 * name.length + bytes.size } + END_SIZE)
        var at = 0
        fun short(value: Int) { out[at++] = value.toByte(); out[at++] = (value shr 8).toByte() }
        fun int(value: Int) { short(value); short(value shr 16) }
        fun all(bytes: ByteArray) { bytes.copyInto(out, at); at += bytes.size }
        // What both headers of a file have: version 1.0, no flags, stored, 1 January 1980, which is as far back as it goes.
        fun common(name: String, bytes: ByteArray) {
            short(10); short(0); short(STORED); short(0); short(0x21)
            int(checksum(bytes)); int(bytes.size); int(bytes.size); short(name.length); short(0)
        }
        val headers = files.map { (name, bytes) -> at.also { int(LOCAL); common(name, bytes); all(name.encodeToByteArray()); all(bytes) } }
        val directory = at
        for ((i, file) in files.entries.withIndex()) {
            int(DIRECTORY); short(10); common(file.key, file.value)
            short(0); short(0); short(0); int(0); int(headers[i])
            all(file.key.encodeToByteArray())
        }
        val end = at
        int(END); short(0); short(0); short(files.size); short(files.size); int(end - directory); int(directory); short(0)
        return out
    }

    /** The bytes of [entry], checked against its checksum. */
    suspend fun read(zip: ByteArray, entry: Entry): ByteArray {
        val from = start(zip, entry)
        val packed = zip.copyOfRange(from, from + entry.packed)
        val bytes = if (!entry.isPacked) packed else try {
            inflated(packed, entry.size)
        } catch (e: SkinFileException) {
            refuse("${told(entry.name)} cannot be unpacked: ${e.message}")
        }
        if (checksum(bytes) != entry.checksum) refuse("${told(entry.name)} is damaged")
        return bytes
    }

    /** Where the bytes of [entry] begin: behind a header of its own, which has to be of the same file. */
    private fun start(zip: ByteArray, entry: Entry): Int {
        val at = entry.header
        if (zip.int(at) != LOCAL) refuse("${told(entry.name)} is not where the directory says")
        val names = zip.short(at + 26)
        val from = at + LOCAL_SIZE + names
        if (from > zip.size || zip.decodeToString(at + LOCAL_SIZE, from) != entry.name) refuse("${told(entry.name)} is not where the directory says")
        return from + zip.short(at + 28)
    }

    /** The place of the record at the end, behind which only a comment may be. */
    private fun end(zip: ByteArray): Int {
        var at = zip.size - END_SIZE
        while (at >= 0 && at >= zip.size - END_SIZE - LONGEST_COMMENT) {
            if (zip.int(at) == END && at + END_SIZE + zip.short(at + 20) == zip.size) return at
            at--
        }
        refuse("it is cut short, or no ZIP file")
    }

    private fun refuse(why: String): Nothing = throw SkinFileException(why)

    /** A name from the file, as it can be shown. */
    fun told(name: String): String = "\"" + name.map { if (it.isISOControl()) '?' else it }.joinToString("").let { if (it.length > 60) it.take(59) + "…" else it } + "\""

    private fun ByteArray.short(at: Int): Int = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

    private fun ByteArray.int(at: Int): Int = short(at) or (short(at + 2) shl 16)

    private fun ByteArray.long(at: Int): Long = int(at).toLong() and 0xFFFFFFFFL

    private const val ENCRYPTED = 1

    private val CHECKSUMS = IntArray(256) { n -> (0 until 8).fold(n) { c, _ -> if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 } }

    /** The CRC-32 of [bytes], which a ZIP file has of everything in it. */
    fun checksum(bytes: ByteArray): Int {
        var sum = -1
        for (byte in bytes) sum = CHECKSUMS[(sum xor byte.toInt()) and 0xFF] xor (sum ushr 8)
        return sum.inv()
    }
}
