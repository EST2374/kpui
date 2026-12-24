package java.security

/** Java's digests, of which the apps use one: SHA-1, for names that are the same every time. */
class MessageDigest private constructor() {
    fun digest(input: ByteArray): ByteArray {
        val whole = ByteArray((input.size + 9 + 63) / 64 * 64)
        input.copyInto(whole)
        whole[input.size] = 0x80.toByte()
        val bits = input.size * 8L
        for (i in 0 until 8) whole[whole.size - 1 - i] = (bits ushr (8 * i)).toByte()

        val state = intArrayOf(0x67452301, 0xEFCDAB89.toInt(), 0x98BADCFE.toInt(), 0x10325476, 0xC3D2E1F0.toInt())
        val words = IntArray(80)
        for (block in whole.indices step 64) {
            for (i in 0 until 16) words[i] = (0 until 4).fold(0) { word, at -> (word shl 8) or (whole[block + i * 4 + at].toInt() and 0xFF) }
            for (i in 16 until 80) words[i] = (words[i - 3] xor words[i - 8] xor words[i - 14] xor words[i - 16]).rotateLeft(1)
            var (a, b, c, d, e) = state
            for (i in 0 until 80) {
                val mixed = when (i / 20) {
                    0 -> ((b and c) or (b.inv() and d)) + 0x5A827999
                    1 -> (b xor c xor d) + 0x6ED9EBA1
                    2 -> ((b and c) or (b and d) or (c and d)) + 0x8F1BBCDC.toInt()
                    else -> (b xor c xor d) + 0xCA62C1D6.toInt()
                }
                val next = a.rotateLeft(5) + mixed + e + words[i]
                e = d
                d = c
                c = b.rotateLeft(30)
                b = a
                a = next
            }
            state[0] += a
            state[1] += b
            state[2] += c
            state[3] += d
            state[4] += e
        }
        return ByteArray(20) { (state[it / 4] ushr (24 - it % 4 * 8)).toByte() }
    }

    companion object {
        fun getInstance(algorithm: String): MessageDigest {
            require(algorithm == "SHA-1") { "Only SHA-1, not $algorithm" }
            return MessageDigest()
        }
    }
}
