package dev.kpui.examples.apps.weather

import java.util.zip.Inflater

/**
 * A NetCDF 4 file as weather services send them: grids of numbers by their names, packed, a
 * thirtieth of the same numbers as JSON. Such a file is an HDF5 file, of which this reads what
 * the NetCDF library of today writes: the newer file layout (superblock 2 or 3), variables
 * of whole or floating-point numbers, stored whole or in chunks that are packed with deflate
 * and shuffled, and attributes that are numbers or text. Anything else throws, and whoever
 * asked for the file takes another way.
 *
 * The format is the HDF Group's "HDF5 File Format Specification", version 3; the names in the
 * comments are its.
 */
internal class NetCdf private constructor(private val file: Hdf5, private val variables: Map<String, Long>) {
    /** A grid of numbers with its [shape], the slowest dimension first, and what the file says about it. */
    class Variable(
        val shape: IntArray,
        /** The numbers, row by row. */
        val numbers: DoubleArray,
        /** Texts as [String], numbers as [DoubleArray]; what is neither is left out. */
        val attributes: Map<String, Any>,
    ) {
        /** The number [name] says, `null` when it is not there or no number. */
        fun number(name: String): Double? = (attributes[name] as? DoubleArray)?.firstOrNull()

        /** The text [name] says, `null` when it is not there or no text. */
        fun text(name: String): String? = attributes[name] as? String
    }

    /** The names of the file's variables. */
    val names: Set<String> get() = variables.keys

    /** The variable [name]; throws when the file has none of that name or it is none of numbers. */
    fun variable(name: String): Variable = guarded { file.dataset(variables[name] ?: error("no variable $name")) }

    companion object {
        /** Whether [bytes] begin as an HDF5 file does. */
        fun isOne(bytes: ByteArray): Boolean = bytes.size > SIGNATURE.size && SIGNATURE.indices.all { bytes[it] == SIGNATURE[it] }

        /** Opens the file in [bytes]; throws for what is none, or one of a kind this does not read. */
        fun read(bytes: ByteArray): NetCdf = guarded {
            require(isOne(bytes)) { "not a NetCDF 4 file" }
            val file = Hdf5(bytes)
            NetCdf(file, file.links(file.root()))
        }

        // A file cut short or one that lies about a length reads past its end: no answer either.
        private inline fun <T> guarded(read: () -> T): T = try {
            read()
        } catch (e: IndexOutOfBoundsException) {
            throw IllegalArgumentException("not a NetCDF 4 file", e)
        }

        private val SIGNATURE = byteArrayOf(0x89.toByte(), 'H'.code.toByte(), 'D'.code.toByte(), 'F'.code.toByte(), 13, 10, 26, 10)
    }
}

private class Hdf5(private val bytes: ByteArray) {
    private fun u8(at: Long): Int = bytes[at.toInt()].toInt() and 0xFF
    private fun u16(at: Long): Int = u8(at) or (u8(at + 1) shl 8)
    private fun u32(at: Long): Long = number(at, 4)
    private fun u64(at: Long): Long = number(at, 8)

    // Little-endian, as everything is that the format itself writes.
    private fun number(at: Long, size: Int): Long {
        var value = 0L
        for (i in size - 1 downTo 0) value = (value shl 8) or u8(at + i).toLong()
        return value
    }

    private fun signed(at: Long, name: String): Boolean = name.indices.all { u8(at + it) == name[it].code }

    private fun text(at: Long, length: Int): String {
        var end = 0
        while (end < length && u8(at + end) != 0) end++
        return bytes.decodeToString(at.toInt(), at.toInt() + end)
    }

    /** Where the root group's object header lies. */
    fun root(): Long {
        val version = u8(8)
        require(version == 2 || version == 3) { "superblock $version" }
        // Addresses and lengths of eight bytes, counted from the file's start.
        require(u8(9) == 8 && u8(10) == 8 && u64(12) == 0L) { "addresses of another size" }
        return u64(36)
    }

    private class Message(val type: Int, val at: Long, val size: Int)

    // The messages of a version 2 object header, with those of its continuation blocks.
    private fun messages(header: Long): List<Message> {
        require(signed(header, "OHDR") && u8(header + 4) == 2) { "object header" }
        val flags = u8(header + 5)
        var at = header + 6
        if (flags and 0x20 != 0) at += 16 // times
        if (flags and 0x10 != 0) at += 4 // when attributes are stored apart
        val sizeBytes = 1 shl (flags and 3)
        val first = number(at, sizeBytes)
        at += sizeBytes
        val order = if (flags and 0x04 != 0) 2 else 0
        val found = ArrayList<Message>()
        val blocks = ArrayList<LongArray>()
        blocks.add(longArrayOf(at, at + first))
        var block = 0
        while (block < blocks.size) {
            require(block < MOST_BLOCKS) { "object header without end" }
            var here = blocks[block][0]
            val end = blocks[block][1]
            block++
            while (here + 4 + order <= end) {
                val type = u8(here)
                val size = u16(here + 1)
                val shared = u8(here + 3) and 0x02 != 0
                here += 4 + order
                if (type == CONTINUATION) {
                    val next = u64(here)
                    require(signed(next, "OCHK")) { "object header continuation" }
                    // Between the block's signature and its checksum.
                    blocks.add(longArrayOf(next + 4, next + u64(here + 8) - 4))
                } else if (!shared) {
                    found.add(Message(type, here, size))
                }
                here += size
            }
        }
        return found
    }

    /** The objects of the group whose header lies at [group], by their names. */
    fun links(group: Long): Map<String, Long> {
        val found = LinkedHashMap<String, Long>()
        fun link(at: Long) {
            require(u8(at) == 1) { "link" }
            val flags = u8(at + 1)
            var here = at + 2
            val hard = if (flags and 0x08 != 0) u8(here++) == 0 else true
            if (flags and 0x04 != 0) here += 8 // creation order
            if (flags and 0x10 != 0) here += 1 // character set
            val lengthBytes = 1 shl (flags and 3)
            val length = number(here, lengthBytes).toInt()
            here += lengthBytes
            if (hard) found[text(here, length)] = u64(here + length)
        }
        for (message in messages(group)) {
            when (message.type) {
                LINK -> link(message.at)
                // A group of many: its links lie in a heap, found through an index of their names.
                LINK_INFO -> {
                    val at = message.at + 2 + if (u8(message.at + 1) and 0x01 != 0) 8 else 0
                    val heap = u64(at)
                    if (heap != UNDEFINED) for (id in records(u64(at + 8), LINK_NAMES)) managed(heap, id + 4)?.let { link(it) }
                }
            }
        }
        return found
    }

    // Where the records of a version 2 B-tree lie, of the type [type]: those of its root, which
    // is a leaf, or of the leaves below it.
    private fun records(tree: Long, type: Int): List<Long> {
        require(signed(tree, "BTHD") && u8(tree + 5) == type) { "index" }
        val nodeSize = u32(tree + 6)
        val recordSize = u16(tree + 10)
        val depth = u16(tree + 12)
        val root = u64(tree + 16)
        val count = u16(tree + 24)
        val found = ArrayList<Long>()
        if (root == UNDEFINED) return found
        fun leaf(at: Long, records: Int) {
            require(signed(at, "BTLF")) { "index leaf" }
            for (i in 0 until records) found.add(at + 6 + i.toLong() * recordSize)
        }
        when (depth) {
            0 -> leaf(root, count)
            1 -> {
                require(signed(root, "BTIN")) { "index node" }
                // Each child with the number of its records, in as many bytes as a full leaf's count takes.
                val most = (nodeSize - 10) / recordSize
                val countBytes = bytesFor(most)
                var at = root + 6
                for (i in 0 until count) found.add(at + i.toLong() * recordSize)
                at += count.toLong() * recordSize
                for (child in 0..count) {
                    leaf(u64(at), number(at + 8, countBytes).toInt())
                    at += 8 + countBytes
                }
            }
            else -> error("an index $depth deep")
        }
        return found
    }

    private fun bytesFor(value: Long): Int {
        var bytes = 1
        while (bytes < 8 && value ushr (bytes * 8) != 0L) bytes++
        return bytes
    }

    // Where the object lies that the heap ID at [id] names in the fractal heap at [heap];
    // `null` for one kept outside of the heap's blocks, which none of what is read here is.
    private fun managed(heap: Long, id: Long): Long? {
        require(signed(heap, "FRHP")) { "heap" }
        require(u16(heap + 7) == 0) { "a packed heap" }
        val kind = (u8(id) shr 4) and 3
        // A tiny object is its ID.
        if (kind == 2) return id + 1
        if (kind != 0) return null
        val width = u16(heap + 110)
        val starting = u64(heap + 112)
        val largest = u64(heap + 120)
        val offsetBytes = (u16(heap + 128) + 7) / 8
        val root = u64(heap + 132)
        val rows = u16(heap + 140)
        val offset = number(id + 1, offsetBytes)
        if (rows == 0) return root + offset
        // The root is a table of blocks: two rows of the starting size, each row after them twice the one before.
        require(signed(root, "FHIB")) { "heap table" }
        var entry = root + 13 + offsetBytes
        var begins = 0L
        for (row in 0 until rows) {
            val size = if (row == 0) starting else starting shl (row - 1)
            require(size <= largest) { "a heap of tables in tables" }
            for (column in 0 until width) {
                if (offset >= begins && offset < begins + size) {
                    val block = u64(entry)
                    require(block != UNDEFINED) { "heap block" }
                    return block + (offset - begins)
                }
                begins += size
                entry += 8
            }
        }
        error("heap offset")
    }

    private class Type(val kind: Int, val size: Int, val bigEndian: Boolean, val signed: Boolean)

    // A datatype message: whole numbers, floating-point numbers and text of a fixed length; `null` for the rest.
    private fun type(at: Long): Type? {
        val kind = u8(at) and 0x0F
        val bits = u8(at + 1)
        val size = u32(at + 4).toInt()
        return when (kind) {
            INTEGER -> if (size == 1 || size == 2 || size == 4 || size == 8) Type(kind, size, bits and 1 != 0, bits and 8 != 0) else null
            FLOAT -> if (size == 4 || size == 8) Type(kind, size, bits and 1 != 0, true) else null
            STRING -> Type(kind, size, false, false)
            else -> null
        }
    }

    // A dataspace message's dimensions; `null` for the space of nothing.
    private fun shape(at: Long): IntArray? {
        val version = u8(at)
        val rank = u8(at + 1)
        require(version == 1 || version == 2) { "dataspace $version" }
        if (version == 2 && u8(at + 3) == 2) return null
        val first = at + if (version == 1) 8 else 4
        return IntArray(rank) { u64(first + it * 8L).toInt() }
    }

    private fun count(shape: IntArray): Int {
        var count = 1L
        for (size in shape) {
            require(size >= 0) { "dimension" }
            count *= size
            require(count <= MOST_VALUES) { "too many values" }
        }
        return count.toInt()
    }

    private fun numbers(type: Type, data: ByteArray, from: Int, count: Int): DoubleArray = DoubleArray(count) { index ->
        var value = 0L
        val at = from + index * type.size
        for (i in 0 until type.size) {
            val byte = data[at + if (type.bigEndian) i else type.size - 1 - i].toLong() and 0xFF
            value = (value shl 8) or byte
        }
        when {
            type.kind == FLOAT -> if (type.size == 4) Float.fromBits(value.toInt()).toDouble() else Double.fromBits(value)
            // The sign reaches up from the number's own highest bit.
            type.signed -> (value shl (64 - type.size * 8) shr (64 - type.size * 8)).toDouble()
            type.size == 8 -> value.toULong().toDouble()
            else -> value.toDouble()
        }
    }

    // An attribute message: its name and its value, `null` for a value of a kind not read here.
    private fun attribute(at: Long): Pair<String, Any?> {
        val version = u8(at)
        require(version in 1..3) { "attribute $version" }
        val nameSize = u16(at + 2)
        val typeSize = u16(at + 4)
        val spaceSize = u16(at + 6)
        // The first version pads each part to eight bytes; the third names a character set first.
        fun padded(size: Int) = if (version == 1) (size + 7) / 8 * 8 else size
        val name = at + if (version == 3) 9 else 8
        val typeAt = name + padded(nameSize)
        val spaceAt = typeAt + padded(typeSize)
        val data = spaceAt + padded(spaceSize)
        val called = text(name, nameSize)
        // Flags: the type or the space is kept elsewhere, shared with others.
        if (version > 1 && u8(at + 1) and 0x03 != 0) return called to null
        val type = type(typeAt) ?: return called to null
        val shape = shape(spaceAt) ?: return called to null
        val count = count(shape)
        return called to when (type.kind) {
            STRING -> if (count == 1) text(data, type.size) else null
            else -> numbers(type, bytes, data.toInt(), count)
        }
    }

    /** The variable whose object header lies at [header]. */
    fun dataset(header: Long): NetCdf.Variable {
        var type: Type? = null
        var shape: IntArray? = null
        var layout: Message? = null
        val filters = ArrayList<Int>()
        val attributes = LinkedHashMap<String, Any>()
        for (message in messages(header)) {
            when (message.type) {
                DATASPACE -> shape = shape(message.at)
                DATATYPE -> type = type(message.at)
                LAYOUT -> layout = message
                FILTERS -> filters(message.at, filters)
                ATTRIBUTE -> attribute(message.at).let { (name, value) -> if (value != null) attributes[name] = value }
                // Many attributes lie in a heap, as a group's many links do.
                ATTRIBUTE_INFO -> {
                    val at = message.at + 2 + if (u8(message.at + 1) and 0x01 != 0) 2 else 0
                    val heap = u64(at)
                    if (heap != UNDEFINED) {
                        for (id in records(u64(at + 8), ATTRIBUTE_NAMES)) {
                            val (name, value) = attribute(managed(heap, id) ?: continue)
                            if (value != null) attributes[name] = value
                        }
                    }
                }
            }
        }
        val known = type?.takeIf { it.kind != STRING } ?: error("no numbers")
        val dimensions = shape ?: error("no shape")
        val count = count(dimensions)
        val data = ByteArray(count * known.size)
        stored(layout ?: error("no data"), dimensions, known.size, filters, data)
        return NetCdf.Variable(dimensions, numbers(known, data, 0, count), attributes)
    }

    // The IDs of a filter pipeline's filters, in the order they were applied when writing.
    private fun filters(at: Long, into: MutableList<Int>) {
        val version = u8(at)
        require(version == 1 || version == 2) { "filters $version" }
        var here = at + if (version == 1) 8 else 2
        repeat(u8(at + 1)) {
            val id = u16(here)
            here += 2
            val named = version == 1 || id >= 256
            val nameLength = if (named) u16(here) else 0
            if (named) here += 2
            val values = u16(here + 2)
            here += 4 + nameLength + values * 4
            if (version == 1 && values % 2 == 1) here += 4
            into.add(id)
        }
    }

    // Fills [data] with a dataset's bytes, from wherever its layout message says they are.
    private fun stored(layout: Message, shape: IntArray, elementSize: Int, filters: List<Int>, data: ByteArray) {
        val at = layout.at
        val version = u8(at)
        require(version == 3 || version == 4) { "layout $version" }
        when (u8(at + 1)) {
            COMPACT -> bytes.copyInto(data, 0, (at + 4).toInt(), (at + 4).toInt() + data.size)
            CONTIGUOUS -> {
                val address = u64(at + 2)
                // Without an address nothing was written yet: zeros.
                if (address != UNDEFINED) bytes.copyInto(data, 0, address.toInt(), address.toInt() + data.size)
            }
            CHUNKED -> {
                val rank = shape.size
                if (version == 3) {
                    require(u8(at + 2) == rank + 1) { "chunks of another shape" }
                    val chunk = IntArray(rank) { u32(at + 11 + it * 4L).toInt() }
                    val tree = u64(at + 3)
                    if (tree != UNDEFINED) chunks(tree, 0, shape, chunk, elementSize, filters, data)
                } else {
                    val flags = u8(at + 2)
                    require(u8(at + 3) == rank + 1) { "chunks of another shape" }
                    val sizeBytes = u8(at + 4)
                    val chunk = IntArray(rank) { number(at + 5 + it.toLong() * sizeBytes, sizeBytes).toInt() }
                    var here = at + 5 + (rank + 1L) * sizeBytes
                    // The only chunk, as a variable of a fixed size has it; an index of many is not read here.
                    require(u8(here) == 1) { "a chunk index of the kind ${u8(here)}" }
                    here++
                    val filtered = flags and 0x02 != 0
                    val size = if (filtered) u64(here) else chunk.fold(elementSize.toLong()) { all, one -> all * one }
                    val mask = if (filtered) u32(here + 8).toInt() else 0
                    val address = u64(here + if (filtered) 12 else 0)
                    if (address != UNDEFINED) chunk(address, size.toInt(), mask, IntArray(rank), shape, chunk, elementSize, filters, data)
                }
            }
            else -> error("layout of the kind ${u8(at + 1)}")
        }
    }

    private var nodes = 0

    // A node of the version 1 B-tree that lists a dataset's chunks, each by where it begins in the grid.
    private fun chunks(node: Long, depth: Int, shape: IntArray, chunk: IntArray, elementSize: Int, filters: List<Int>, data: ByteArray) {
        require(signed(node, "TREE") && u8(node + 4) == 1 && depth < MOST_DEPTH && nodes++ < MOST_NODES) { "chunk index" }
        val level = u8(node + 5)
        val keySize = 8 + (shape.size + 1) * 8L
        for (entry in 0 until u16(node + 6)) {
            val key = node + 24 + entry * (keySize + 8)
            val child = u64(key + keySize)
            if (level > 0) {
                chunks(child, depth + 1, shape, chunk, elementSize, filters, data)
            } else {
                val begins = IntArray(shape.size) { u64(key + 8 + it * 8L).toInt() }
                chunk(child, u32(key).toInt(), u32(key + 4).toInt(), begins, shape, chunk, elementSize, filters, data)
            }
        }
    }

    // Unpacks the chunk of [size] bytes at [address] and puts what of it lies in the grid into [data].
    private fun chunk(
        address: Long, size: Int, mask: Int, begins: IntArray, shape: IntArray, chunk: IntArray, elementSize: Int, filters: List<Int>, data: ByteArray,
    ) {
        val cells = count(chunk)
        var raw = bytes.copyOfRange(address.toInt(), address.toInt() + size)
        // Backwards through what was done to it when it was written; the mask names what was left out.
        for (index in filters.indices.reversed()) {
            if (mask and (1 shl index) != 0) continue
            raw = when (filters[index]) {
                DEFLATE -> inflated(raw, cells * elementSize)
                SHUFFLE -> unshuffled(raw, elementSize)
                // A checksum behind the data.
                FLETCHER -> raw.copyOf((raw.size - 4).coerceAtLeast(0))
                else -> error("a filter of the kind ${filters[index]}")
            }
        }
        require(raw.size >= cells * elementSize) { "a short chunk" }
        val rank = shape.size
        if (rank == 0) {
            raw.copyInto(data, 0, 0, elementSize)
            return
        }
        // Row by row of the last dimension; a chunk at the grid's edge reaches past it.
        val last = rank - 1
        val length = minOf(chunk[last], shape[last] - begins[last])
        if (length <= 0) return
        val at = IntArray(rank)
        rows@ while (true) {
            var inside = true
            var target = 0
            var source = 0
            for (d in 0 until rank) {
                val place = begins[d] + at[d]
                if (d < last && place >= shape[d]) inside = false
                target = target * shape[d] + place
                source = source * chunk[d] + at[d]
            }
            if (inside) raw.copyInto(data, target * elementSize, source * elementSize, (source + length) * elementSize)
            var d = last - 1
            while (d >= 0) {
                if (++at[d] < chunk[d]) continue@rows
                at[d] = 0
                d--
            }
            return
        }
    }

    private fun inflated(packed: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        val inflater = Inflater()
        try {
            inflater.setInput(packed, 0, packed.size)
            var written = 0
            while (written < size) {
                val more = inflater.inflate(out, written, size - written)
                require(more > 0) { "a chunk that does not unpack" }
                written += more
            }
        } catch (e: java.util.zip.DataFormatException) {
            throw IllegalArgumentException("a chunk that does not unpack", e)
        } finally {
            inflater.end()
        }
        return out
    }

    // Shuffled, the first bytes of all values come first, then their second ones, and so on.
    private fun unshuffled(shuffled: ByteArray, elementSize: Int): ByteArray {
        if (elementSize < 2) return shuffled
        val count = shuffled.size / elementSize
        val out = shuffled.copyOf()
        for (byte in 0 until elementSize) {
            for (index in 0 until count) out[index * elementSize + byte] = shuffled[byte * count + index]
        }
        return out
    }

    private companion object {
        const val UNDEFINED = -1L

        // Object header messages.
        const val DATASPACE = 0x01
        const val LINK_INFO = 0x02
        const val DATATYPE = 0x03
        const val LINK = 0x06
        const val LAYOUT = 0x08
        const val FILTERS = 0x0B
        const val ATTRIBUTE = 0x0C
        const val CONTINUATION = 0x10
        const val ATTRIBUTE_INFO = 0x15

        // Datatype classes.
        const val INTEGER = 0
        const val FLOAT = 1
        const val STRING = 3

        // Layout classes.
        const val COMPACT = 0
        const val CONTIGUOUS = 1
        const val CHUNKED = 2

        // Filters.
        const val DEFLATE = 1
        const val SHUFFLE = 2
        const val FLETCHER = 3

        // Version 2 B-trees: the index of a group's links by name, and of an object's attributes by name.
        const val LINK_NAMES = 5
        const val ATTRIBUTE_NAMES = 8

        // Bounds for a file that is broken or made to trap its reader.
        const val MOST_BLOCKS = 256
        const val MOST_DEPTH = 16
        const val MOST_VALUES = 2_000_000L
        const val MOST_NODES = 4096
    }
}
