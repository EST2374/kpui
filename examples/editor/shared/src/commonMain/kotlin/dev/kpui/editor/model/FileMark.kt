package dev.kpui.editor.model

/**
 * What a file held, small enough to keep for every open one: its length and a hash (FNV-1a, 64
 * bits). A save that nobody asked for compares it with the file first, and leaves one alone
 * that another program has written meanwhile.
 */
data class FileMark(val length: Int, val hash: Long) {
    companion object {
        fun of(text: String): FileMark {
            var hash = -0x340d631b7bdddcdbL
            for (char in text) hash = (hash xor char.code.toLong()) * 0x100000001b3L
            return FileMark(text.length, hash)
        }
    }
}
