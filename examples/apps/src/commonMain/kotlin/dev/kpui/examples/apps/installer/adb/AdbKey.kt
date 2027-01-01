package dev.kpui.examples.apps.installer.adb

import kotlin.io.encoding.Base64

/** The key a computer shows a phone; "Always allow from this computer" is about it. */
interface AdbKey {
    /** [token], signed with the private half: [signedBlock] to the power of the private exponent. */
    suspend fun sign(token: ByteArray): ByteArray

    /** The public half as [adbPublicKey] writes it. */
    val publicKey: String
}

/** How many bytes an ADB key's modulus has: RSA with 2048 bits, no other. */
const val ADB_KEY_BYTES = 256

/**
 * What RSA is applied to for a signature of [token]: PKCS #1's padding around the token, which
 * ADB takes for a SHA-1 as it is, without hashing it.
 */
fun signedBlock(token: ByteArray): ByteArray {
    require(token.size == 20) { "A token has 20 bytes, not ${token.size}" }
    val block = ByteArray(ADB_KEY_BYTES) { 0xFF.toByte() }
    block[0] = 0
    block[1] = 1
    val start = block.size - SHA1_PREFIX.size - token.size
    block[start - 1] = 0
    SHA1_PREFIX.copyInto(block, start)
    token.copyInto(block, start + SHA1_PREFIX.size)
    return block
}

// "This is a SHA-1", in ASN.1.
private val SHA1_PREFIX = byteArrayOf(0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14)

/**
 * The public key with [modulus] (the highest byte first) and the exponent 65537 as a phone keeps
 * it in its `adb_keys` and as `adb keygen` writes it: the structure of Android's old mincrypt
 * library in Base64, with what it needs for Montgomery's multiplication worked out before, and the
 * [name] of the computer.
 */
fun adbPublicKey(modulus: ByteArray, name: String): String {
    require(modulus.size == ADB_KEY_BYTES && modulus[0] < 0) { "An ADB key has 2048 bits" }
    val words = ADB_KEY_BYTES / 4
    // The lowest word first, as the structure has them.
    val n = IntArray(words) { word -> (0 until 4).fold(0) { value, i -> value or ((modulus[modulus.size - 1 - word * 4 - i].toInt() and 0xFF) shl (8 * i)) } }

    // -1 / n modulo 2^32; each step doubles the bits that are right, from three at the start.
    var inverse = n[0]
    repeat(4) { inverse *= 2 - n[0] * inverse }

    // 2^4096 modulo n: 2^2048 - n, doubled 2048 times.
    val r = IntArray(words)
    subtract(r, n)
    repeat(ADB_KEY_BYTES * 8) {
        val carry = r[words - 1] < 0
        for (i in words - 1 downTo 1) r[i] = (r[i] shl 1) or (r[i - 1] ushr 31)
        r[0] = r[0] shl 1
        if (carry || !less(r, n)) subtract(r, n)
    }

    val key = ByteArray(4 + 4 + ADB_KEY_BYTES + ADB_KEY_BYTES + 4)
    AdbPacket.putInt(key, 0, words)
    AdbPacket.putInt(key, 4, -inverse)
    for (i in 0 until words) {
        AdbPacket.putInt(key, 8 + i * 4, n[i])
        AdbPacket.putInt(key, 8 + ADB_KEY_BYTES + i * 4, r[i])
    }
    AdbPacket.putInt(key, key.size - 4, 65537)
    return Base64.encode(key) + " " + name
}

private fun less(a: IntArray, b: IntArray): Boolean {
    for (i in a.indices.reversed()) if (a[i] != b[i]) return a[i].toUInt() < b[i].toUInt()
    return false
}

private fun subtract(from: IntArray, what: IntArray) {
    var borrow = 0L
    for (i in from.indices) {
        val difference = (from[i].toLong() and 0xFFFFFFFFL) - (what[i].toLong() and 0xFFFFFFFFL) - borrow
        from[i] = difference.toInt()
        borrow = if (difference < 0) 1 else 0
    }
}
