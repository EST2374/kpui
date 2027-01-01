package dev.kpui.editor.model

/**
 * Tells from the bytes of a file, before they are made a text, that a [SearchQuery] has no match
 * in it. A search through a project finds its text in a few files of thousands; making strings
 * of all the others was most of its work, and with this it only reads them. The scan looks for
 * the bytes of the query as [TextScan] looks for its characters, jumping on by what stands under
 * the end of the query. What cannot be told from bytes has no scan ([of] gives `null`), and
 * every file is read as text: a regular expression, and letters beyond ASCII without their case.
 *
 * It may say yes where the text has no match (whole words are not looked at), never no where it
 * has one: the text is searched as before once it is read.
 */
class ByteScan private constructor(private val wanted: ByteArray, foldsCase: Boolean) {
    // Each byte as it is compared: a capital of ASCII as its small letter where the case is not told apart.
    private val same = ByteArray(256) { if (foldsCase && it in 'A'.code..'Z'.code) (it + 32).toByte() else it.toByte() }

    // How far to go on when a byte stands under the end of [wanted], by the byte as the file has it.
    private val steps = IntArray(256) { wanted.size }.also { steps ->
        for (byte in 0 until 256) {
            for (i in 0 until wanted.size - 1) if (wanted[i] == same[byte]) steps[byte] = wanted.size - 1 - i
        }
    }

    // Four characters beyond ASCII are the same letter as an i, an s or a k once their case is
    // left out (İ, ı, ſ and the Kelvin sign), and take more bytes than it. Only a query with one
    // of these letters can match them.
    private val mindsOthers = foldsCase && wanted.any { it == 'i'.code.toByte() || it == 's'.code.toByte() || it == 'k'.code.toByte() }

    /** Whether the first [size] of [bytes], a text in UTF-8, may have a match: `false` only where they have none. */
    fun mayBeIn(bytes: ByteArray, size: Int): Boolean {
        val last = wanted.size - 1
        val end = wanted[last]
        var at = last
        while (at < size) {
            val byte = bytes[at].toInt() and 0xff
            if (same[byte] == end) {
                val start = at - last
                var i = 0
                if (!mindsOthers) {
                    while (i < last && same[bytes[start + i].toInt() and 0xff] == wanted[i]) i++
                } else {
                    // A match with one of the four characters in it ends here too, and the bytes
                    // before its end then hold a part of that character: the text decides.
                    var differs = false
                    while (i < last) {
                        val before = bytes[start + i]
                        if (before < 0) {
                            if (isOther(bytes, size, start + i)) return true
                            differs = true
                        } else if (same[before.toInt()] != wanted[i]) {
                            differs = true
                        }
                        i++
                    }
                    if (differs) i = 0
                }
                if (i == last) return true
            } else if (mindsOthers && byte >= 0x80 && isOther(bytes, size, at)) {
                // Every step is at most as long as the query and a match with such a character is
                // longer, so one step lands in it: on a letter, which leads on inside the match to
                // its end or to the character, or on the character itself.
                return true
            }
            at += steps[byte]
        }
        return false
    }

    // Whether the byte at [at] is a part of İ (C4 B0), ı (C4 B1), ſ (C5 BF) or the Kelvin sign (E2 84 AA).
    private fun isOther(bytes: ByteArray, size: Int, at: Int): Boolean {
        fun byte(index: Int): Int = if (index in 0 until size) bytes[index].toInt() and 0xff else -1
        return when (byte(at)) {
            0xc4 -> byte(at + 1) == 0xb0 || byte(at + 1) == 0xb1
            0xb0, 0xb1 -> byte(at - 1) == 0xc4
            0xc5 -> byte(at + 1) == 0xbf
            0xbf -> byte(at - 1) == 0xc5
            0xe2 -> byte(at + 1) == 0x84 && byte(at + 2) == 0xaa
            0x84 -> byte(at - 1) == 0xe2 && byte(at + 1) == 0xaa
            0xaa -> byte(at - 1) == 0x84 && byte(at - 2) == 0xe2
            else -> false
        }
    }

    companion object {
        /** The scan for [query], or `null` where its matches cannot be told from a file's bytes. */
        fun of(query: SearchQuery): ByteScan? {
            val text = query.text
            if (query.regex || text.isEmpty()) return null
            // Where a file is no UTF-8, the text has this character for what could not be read.
            if ('\uFFFD' in text) return null
            if (!query.matchCase && text.any { it.code >= 128 }) return null
            val bytes = text.encodeToByteArray()
            // Half of a character outside the first 65,536 has no bytes of its own.
            if (bytes.decodeToString() != text) return null
            if (!query.matchCase) for (i in bytes.indices) if (bytes[i].toInt() in 'A'.code..'Z'.code) bytes[i] = (bytes[i] + 32).toByte()
            return ByteScan(bytes, foldsCase = !query.matchCase)
        }
    }
}
