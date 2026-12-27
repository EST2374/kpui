package dev.kpui.editor.model.remote

import dev.kpui.editor.model.lsp.LspTransport
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.io.encoding.Base64

/**
 * ChaCha20-Poly1305 (RFC 8439) in common code: what keeps a remote project's messages from
 * being read or changed on the way. As with [Sha256], the platforms' own are not there on
 * Kotlin/Native or in the browser, and TLS would need certificates or a dependency.
 *
 * A key of [KEY] bytes may seal each [NONCE] once only: two messages under the same pair show
 * the difference of their texts to whoever reads both. [SealedTransport] counts them.
 */
internal object ChaCha20Poly1305 {
    const val KEY = 32
    const val NONCE = 12
    const val TAG = 16

    /** [plain] made unreadable, followed by the [TAG] bytes that show nothing was changed, [aad] included. */
    fun seal(key: ByteArray, nonce: ByteArray, plain: ByteArray, aad: ByteArray = NONE): ByteArray {
        val state = state(key, nonce)
        val sealed = ByteArray(plain.size + TAG)
        xor(state, plain, plain.size, sealed)
        tag(state, aad, sealed, plain.size).copyInto(sealed, plain.size)
        return sealed
    }

    /** What [seal] was given, or `null` when [sealed] or [aad] is not what was sealed with [key] and [nonce]. */
    fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray, aad: ByteArray = NONE): ByteArray? {
        val size = sealed.size - TAG
        if (size < 0) return null
        val state = state(key, nonce)
        val tag = tag(state, aad, sealed, size)
        // All of the tag is compared, so that the time does not say where it differs.
        var difference = 0
        for (i in 0 until TAG) difference = difference or (tag[i].toInt() xor sealed[size + i].toInt())
        if (difference != 0) return null
        val plain = ByteArray(size)
        xor(state, sealed, size, plain)
        return plain
    }

    // The cipher's sixteen words: four constants ("expand 32-byte k"), the key, the block's number, the nonce.
    private fun state(key: ByteArray, nonce: ByteArray): IntArray {
        require(key.size == KEY && nonce.size == NONCE) { "A key of $KEY and a nonce of $NONCE bytes" }
        val state = IntArray(16)
        state[0] = 0x61707865
        state[1] = 0x3320646e
        state[2] = 0x79622d32
        state[3] = 0x6b206574
        for (i in 0 until 8) state[4 + i] = int(key, 4 * i)
        for (i in 0 until 3) state[13 + i] = int(nonce, 4 * i)
        return state
    }

    // Block 0 of the key stream is the key of the tag; the text starts at block 1.
    private fun xor(state: IntArray, from: ByteArray, size: Int, into: ByteArray) {
        val block = ByteArray(64)
        val work = IntArray(16)
        var counter = 1
        var at = 0
        while (at < size) {
            block(state, counter++, work, block)
            val count = minOf(64, size - at)
            for (i in 0 until count) into[at + i] = (from[at + i].toInt() xor block[i].toInt()).toByte()
            at += count
        }
    }

    private fun block(state: IntArray, counter: Int, x: IntArray, out: ByteArray) {
        state.copyInto(x)
        x[12] = counter
        repeat(10) {
            quarter(x, 0, 4, 8, 12)
            quarter(x, 1, 5, 9, 13)
            quarter(x, 2, 6, 10, 14)
            quarter(x, 3, 7, 11, 15)
            quarter(x, 0, 5, 10, 15)
            quarter(x, 1, 6, 11, 12)
            quarter(x, 2, 7, 8, 13)
            quarter(x, 3, 4, 9, 14)
        }
        for (i in 0 until 16) {
            val word = x[i] + if (i == 12) counter else state[i]
            out[4 * i] = word.toByte()
            out[4 * i + 1] = (word ushr 8).toByte()
            out[4 * i + 2] = (word ushr 16).toByte()
            out[4 * i + 3] = (word ushr 24).toByte()
        }
    }

    private fun quarter(x: IntArray, a: Int, b: Int, c: Int, d: Int) {
        x[a] += x[b]
        x[d] = (x[d] xor x[a]).rotateLeft(16)
        x[c] += x[d]
        x[b] = (x[b] xor x[c]).rotateLeft(12)
        x[a] += x[b]
        x[d] = (x[d] xor x[a]).rotateLeft(8)
        x[c] += x[d]
        x[b] = (x[b] xor x[c]).rotateLeft(7)
    }

    // Poly1305 over the additional data, the sealed text (each filled up to whole blocks with
    // zeros) and the two lengths, with the one-time key from block 0.
    private fun tag(state: IntArray, aad: ByteArray, sealed: ByteArray, size: Int): ByteArray {
        val key = ByteArray(64)
        block(state, 0, IntArray(16), key)
        val mac = Poly1305(key)
        mac.blocks(aad, aad.size)
        mac.blocks(sealed, size)
        val lengths = ByteArray(16)
        for (i in 0 until 8) {
            lengths[i] = (aad.size.toLong() ushr (8 * i)).toByte()
            lengths[8 + i] = (size.toLong() ushr (8 * i)).toByte()
        }
        mac.blocks(lengths, 16)
        return mac.finish()
    }

    /**
     * The sum of 16-byte blocks as a polynomial in `r`, modulo 2^130 - 5, plus `s` (the first and
     * second half of [key]). The number is kept in five parts of 26 bits, so that the products fit
     * a `Long`. Only whole blocks come here, the last of a text filled up with zeros, which is
     * what the combination with ChaCha20 hashes.
     */
    private class Poly1305(private val key: ByteArray) {
        private val r0 = long(key, 0) and 0x3ffffff
        private val r1 = (long(key, 3) ushr 2) and 0x3ffff03
        private val r2 = (long(key, 6) ushr 4) and 0x3ffc0ff
        private val r3 = (long(key, 9) ushr 6) and 0x3f03fff
        private val r4 = (long(key, 12) ushr 8) and 0x00fffff
        private val s1 = r1 * 5
        private val s2 = r2 * 5
        private val s3 = r3 * 5
        private val s4 = r4 * 5
        private var h0 = 0L
        private var h1 = 0L
        private var h2 = 0L
        private var h3 = 0L
        private var h4 = 0L
        private val last = ByteArray(16)

        fun blocks(data: ByteArray, size: Int) {
            var at = 0
            while (size - at >= 16) {
                block(data, at)
                at += 16
            }
            if (at < size) {
                last.fill(0)
                data.copyInto(last, 0, at, size)
                block(last, 0)
            }
        }

        private fun block(m: ByteArray, at: Int) {
            h0 += long(m, at) and MASK
            h1 += (long(m, at + 3) ushr 2) and MASK
            h2 += (long(m, at + 6) ushr 4) and MASK
            h3 += (long(m, at + 9) ushr 6) and MASK
            // The bit above a block's 128.
            h4 += (long(m, at + 12) ushr 8) or (1L shl 24)
            val d0 = h0 * r0 + h1 * s4 + h2 * s3 + h3 * s2 + h4 * s1
            var d1 = h0 * r1 + h1 * r0 + h2 * s4 + h3 * s3 + h4 * s2
            var d2 = h0 * r2 + h1 * r1 + h2 * r0 + h3 * s4 + h4 * s3
            var d3 = h0 * r3 + h1 * r2 + h2 * r1 + h3 * r0 + h4 * s4
            var d4 = h0 * r4 + h1 * r3 + h2 * r2 + h3 * r1 + h4 * r0
            d1 += d0 ushr 26
            d2 += d1 ushr 26
            d3 += d2 ushr 26
            d4 += d3 ushr 26
            // What is above 2^130 comes back in five times, as 2^130 is 5 there.
            h0 = (d0 and MASK) + (d4 ushr 26) * 5
            h1 = (d1 and MASK) + (h0 ushr 26)
            h0 = h0 and MASK
            h2 = d2 and MASK
            h3 = d3 and MASK
            h4 = d4 and MASK
        }

        fun finish(): ByteArray {
            var carry = h1 ushr 26
            h1 = h1 and MASK
            h2 += carry
            carry = h2 ushr 26
            h2 = h2 and MASK
            h3 += carry
            carry = h3 ushr 26
            h3 = h3 and MASK
            h4 += carry
            carry = h4 ushr 26
            h4 = h4 and MASK
            h0 += carry * 5
            carry = h0 ushr 26
            h0 = h0 and MASK
            h1 += carry
            // The number minus 2^130 - 5: that one is the result where it is not below zero.
            var g0 = h0 + 5
            carry = g0 ushr 26
            g0 = g0 and MASK
            var g1 = h1 + carry
            carry = g1 ushr 26
            g1 = g1 and MASK
            var g2 = h2 + carry
            carry = g2 ushr 26
            g2 = g2 and MASK
            var g3 = h3 + carry
            carry = g3 ushr 26
            g3 = g3 and MASK
            val g4 = h4 + carry - (1L shl 26)
            // All ones where the first is to be kept, without a branch that takes longer one way.
            val keep = g4 shr 63
            val take = keep.inv()
            h0 = (h0 and keep) or (g0 and take)
            h1 = (h1 and keep) or (g1 and take)
            h2 = (h2 and keep) or (g2 and take)
            h3 = (h3 and keep) or (g3 and take)
            h4 = (h4 and keep) or (g4 and take)
            val words = longArrayOf(
                (h0 or (h1 shl 26)) and WORD,
                ((h1 ushr 6) or (h2 shl 20)) and WORD,
                ((h2 ushr 12) or (h3 shl 14)) and WORD,
                ((h3 ushr 18) or (h4 shl 8)) and WORD,
            )
            val tag = ByteArray(TAG)
            carry = 0
            for (i in 0 until 4) {
                val sum = words[i] + long(key, 16 + 4 * i) + carry
                carry = sum ushr 32
                for (b in 0 until 4) tag[4 * i + b] = (sum ushr (8 * b)).toByte()
            }
            return tag
        }

        private companion object {
            const val MASK = 0x3ffffffL
            const val WORD = 0xffffffffL
        }
    }

    private fun int(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8) or
            ((bytes[at + 2].toInt() and 0xFF) shl 16) or ((bytes[at + 3].toInt() and 0xFF) shl 24)

    // Four bytes, lowest first, as a number that is not negative.
    private fun long(bytes: ByteArray, at: Int): Long = int(bytes, at).toLong() and 0xffffffffL

    private val NONE = ByteArray(0)
}

/**
 * [inner] with every message sealed: the one who sends seals it with [sendKey] and the message's
 * number in its direction, and writes it in Base64; the one who receives opens it with the same.
 * So whoever carries the connection can neither read a message nor change one, leave one out,
 * repeat one or put them in another order without it being seen. Then the connection ends
 * ([receive] gives `null`) and [changed] hears of it.
 *
 * The two keys come from [RemoteProtocol.keys], which makes them for one connection and one
 * direction each: a key must never seal two messages with the same number. [received] is how
 * many messages of the other side were opened before (the client's handshake opens the first).
 */
internal class SealedTransport(
    private val inner: LspTransport,
    private val sendKey: ByteArray,
    private val receiveKey: ByteArray,
    private var received: Long = 0,
    private val changed: () -> Unit = {},
) : LspTransport {
    // The order on the wire must be the order of the numbers, whoever sends at the same time.
    private val sending = Mutex()
    private val receiving = Mutex()
    private var sent = 0L

    override fun trust() = inner.trust()

    override val moved: Long get() = inner.moved

    override suspend fun send(message: String) = sending.withLock {
        val sealed = ChaCha20Poly1305.seal(sendKey, nonce(sent++), message.encodeToByteArray())
        inner.send(Base64.encode(sealed))
    }

    override suspend fun receive(): String? = receiving.withLock {
        val text = inner.receive() ?: return@withLock null
        val plain = open(receiveKey, received, text)
        if (plain == null) {
            inner.close()
            changed()
            return@withLock null
        }
        received++
        plain
    }

    override suspend fun lastWords(): String? = inner.lastWords()

    override fun close() = inner.close()

    companion object {
        // The first four bytes stay zero: a key is one connection's and one direction's already.
        private fun nonce(number: Long): ByteArray {
            val nonce = ByteArray(ChaCha20Poly1305.NONCE)
            for (i in 0 until 8) nonce[4 + i] = (number ushr (8 * i)).toByte()
            return nonce
        }

        /** The message number [number] that [text] carries sealed with [key], or `null` when it is not that. */
        fun open(key: ByteArray, number: Long, text: String): String? {
            val sealed = try {
                Base64.decode(text)
            } catch (noBase64: IllegalArgumentException) {
                return null
            }
            return ChaCha20Poly1305.open(key, nonce(number), sealed)?.decodeToString()
        }
    }
}
