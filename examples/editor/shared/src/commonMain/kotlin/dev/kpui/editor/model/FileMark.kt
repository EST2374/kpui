package dev.kpui.editor.model

/**
 * What a file held, small enough to keep for every open one: its length and a hash (FNV-1a, 64
 * bits). A save that nobody asked for compares it with the file first, and leaves one alone
 * that another program has written meanwhile.
 */
data class FileMark(val length: Int, val hash: Long) {
    companion object {
        fun of(text: String): FileMark = FileMark(text.length, hash(BASIS, text))

        fun of(rope: Rope): FileMark {
            var hash = BASIS
            rope.forEachPiece { hash = hash(hash, it) }
            return FileMark(rope.length, hash)
        }

        private fun hash(start: Long, text: String): Long {
            var hash = start
            for (char in text) hash = (hash xor char.code.toLong()) * 0x100000001b3L
            return hash
        }

        private const val BASIS = -0x340d631b7bdddcdbL
    }
}
