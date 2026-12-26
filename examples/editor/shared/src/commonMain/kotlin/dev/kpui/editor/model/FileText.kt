package dev.kpui.editor.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** The text of a file, and whether characters are missing in it because the file is not UTF-8. */
class FileText(val rope: Rope, val isDamaged: Boolean) {
    constructor(text: String) : this(Rope.of(text), REPLACED in text)

    companion object {
        private const val REPLACED = '\uFFFD'

        /** A file of fewer bytes is read as a whole: that is quicker than sharing out the work. */
        internal const val LARGE = 1 shl 20

        /**
         * The text of a file of [size] bytes, read and decoded in several places at the same time:
         * [read] fills so many bytes of an array with those from a place in the file on, and tells
         * how many there were. The text goes into the rope in the pieces it keeps, so that a log of
         * a hundred megabytes is never in one string. `null` where the file became shorter
         * meanwhile or does not fit into a rope.
         */
        internal suspend fun readInParts(size: Long, read: (at: Long, into: ByteArray, count: Int) -> Int): FileText? {
            if (size !in 1..Int.MAX_VALUE) return null
            val count = ((size + PART - 1) / PART).toInt()
            val parts = arrayOfNulls<FileText>(count)
            coroutineScope {
                List(minOf(READERS, count)) { first ->
                    async(Dispatchers.Default) {
                        val bytes = ByteArray(minOf(PART + SPARE, size.toInt()))
                        for (at in first until count step READERS) parts[at] = part(at, size, bytes, read) ?: break
                    }
                }.awaitAll()
            }
            if (parts.any { it == null }) return null
            return FileText(Rope.joined(parts.map { it!!.rope }), parts.any { it!!.isDamaged })
        }

        // The characters that begin in part [index]: the last of them may end in the next one.
        private fun part(index: Int, size: Long, bytes: ByteArray, read: (Long, ByteArray, Int) -> Int): FileText? {
            val at = index.toLong() * PART
            val count = minOf(bytes.size.toLong(), size - at).toInt()
            if (read(at, bytes, count) != count) return null
            var from = 0
            if (index > 0) while (from < SPARE && from < count && isInside(bytes[from])) from++
            var until = minOf(PART, count)
            while (until < count && until < PART + SPARE && isInside(bytes[until])) until++
            val pieces = ArrayList<String>(count / Rope.CHUNK + 1)
            var damaged = false
            while (from < until) {
                var end = minOf(from + Rope.CHUNK, until)
                if (end < until) for (back in 0 until SPARE) if (isInside(bytes[end])) end-- else break
                val piece = bytes.decodeToString(from, end)
                if (!damaged && REPLACED in piece) damaged = true
                pieces.add(piece)
                from = end
            }
            return FileText(Rope.ofPieces(pieces), damaged)
        }

        // Whether [byte] goes on with a character that began before it.
        private fun isInside(byte: Byte): Boolean = byte.toInt() and 0xc0 == 0x80

        private const val READERS = 8
        private const val PART = 1 shl 20

        // A character has at most three bytes after its first.
        private const val SPARE = 3
    }
}
