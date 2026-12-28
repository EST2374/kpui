package dev.kpui.editor.model.remote

/**
 * X25519 (RFC 7748) in common code: how two sides that each make a secret number of their own
 * and show the other only a public one arrive at the same shared secret, which nobody who
 * watched can work out. A remote project's connection takes fresh numbers every time and
 * forgets them with the connection, so what was recorded stays closed even to someone who
 * learns the token later. As with [Sha256], the platforms' own are not there on Kotlin/Native
 * or in the browser.
 *
 * Numbers modulo 2^255 - 19 are kept in sixteen parts of 16 bits in `Long`s, as TweetNaCl does;
 * every step takes the same time whatever the secret is.
 */
internal object X25519 {
    /** How long a secret number, a public one and the shared secret are, in bytes. */
    const val SIZE = 32

    /** The public number that belongs to [secret], to be shown to the other side. */
    fun publicKey(secret: ByteArray): ByteArray = multiply(secret, BASE)

    /**
     * The secret that the owner of [secret] and the owner of [theirPublic] share, or `null` when
     * that public number is one of the few that give the same result for every secret: nobody
     * who made a number of their own sends one.
     */
    fun shared(secret: ByteArray, theirPublic: ByteArray): ByteArray? {
        val shared = multiply(secret, theirPublic)
        var any = 0
        for (byte in shared) any = any or byte.toInt()
        return if (any == 0) null else shared
    }

    // The Montgomery ladder: one step per bit of the secret, the same steps for a one and a zero.
    private fun multiply(secret: ByteArray, point: ByteArray): ByteArray {
        require(secret.size == SIZE && point.size == SIZE) { "A secret and a public number of $SIZE bytes" }
        val z = secret.copyOf()
        z[31] = ((z[31].toInt() and 127) or 64).toByte()
        z[0] = (z[0].toInt() and 248).toByte()
        val x = LongArray(16)
        for (i in 0 until 16) x[i] = (point[2 * i].toLong() and 0xff) or ((point[2 * i + 1].toLong() and 0xff) shl 8)
        x[15] = x[15] and 0x7fff
        val a = LongArray(16)
        val b = x.copyOf()
        val c = LongArray(16)
        val d = LongArray(16)
        val e = LongArray(16)
        val f = LongArray(16)
        a[0] = 1
        d[0] = 1
        for (i in 254 downTo 0) {
            val bit = (z[i ushr 3].toInt() ushr (i and 7)) and 1
            swap(a, b, bit)
            swap(c, d, bit)
            add(e, a, c)
            subtract(a, a, c)
            add(c, b, d)
            subtract(b, b, d)
            times(d, e, e)
            times(f, a, a)
            times(a, c, a)
            times(c, b, e)
            add(e, a, c)
            subtract(a, a, c)
            times(b, a, a)
            subtract(c, d, f)
            times(a, c, A24)
            add(a, a, d)
            times(c, c, a)
            times(a, d, f)
            times(d, b, x)
            times(b, e, e)
            swap(a, b, bit)
            swap(c, d, bit)
        }
        // a / c, the division as a power: c^(p - 2).
        val inverse = c.copyOf()
        for (i in 253 downTo 0) {
            times(inverse, inverse, inverse)
            if (i != 2 && i != 4) times(inverse, inverse, c)
        }
        times(a, a, inverse)
        return pack(a)
    }

    private fun add(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] + b[i]
    }

    private fun subtract(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] - b[i]
    }

    private fun times(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0 until 16) for (j in 0 until 16) t[i + j] += a[i] * b[j]
        // 2^256 is 38 modulo 2^255 - 19.
        for (i in 0 until 15) t[i] += 38 * t[i + 16]
        for (i in 0 until 16) o[i] = t[i]
        carry(o)
        carry(o)
    }

    private fun carry(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) o[i + 1] += c - 1 else o[0] += 38 * (c - 1)
            o[i] -= c shl 16
        }
    }

    // Exchanges p and q where bit is 1, without a branch.
    private fun swap(p: LongArray, q: LongArray, bit: Int) {
        val mask = -bit.toLong()
        for (i in 0 until 16) {
            val t = mask and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    // The number as 32 bytes, lowest first, brought below 2^255 - 19 first.
    private fun pack(n: LongArray): ByteArray {
        val t = n.copyOf()
        carry(t)
        carry(t)
        carry(t)
        val m = LongArray(16)
        repeat(2) {
            m[0] = t[0] - 0xffed
            for (i in 1 until 15) {
                m[i] = t[i] - 0xffff - ((m[i - 1] shr 16) and 1)
                m[i - 1] = m[i - 1] and 0xffff
            }
            m[15] = t[15] - 0x7fff - ((m[14] shr 16) and 1)
            val below = ((m[15] shr 16) and 1).toInt()
            m[14] = m[14] and 0xffff
            swap(t, m, 1 - below)
        }
        val out = ByteArray(SIZE)
        for (i in 0 until 16) {
            out[2 * i] = t[i].toByte()
            out[2 * i + 1] = (t[i] shr 8).toByte()
        }
        return out
    }

    // The curve's point everybody starts from: 9.
    private val BASE = ByteArray(SIZE).also { it[0] = 9 }

    // (486662 - 2) / 4 = 121665, the curve's constant in the ladder.
    private val A24 = LongArray(16).also {
        it[0] = 0xDB41
        it[1] = 1
    }
}
