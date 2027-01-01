package dev.kpui.editor.model.remote

import java.util.Random
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

/** The common code's ChaCha20-Poly1305 against the JDK's (which Kotlin/Native and the browser do not have). */
class SealedJdkTest {
    private val random = Random(8439)

    private fun bytes(size: Int) = ByteArray(size).also(random::nextBytes)

    private fun jdk(key: ByteArray, nonce: ByteArray, plain: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("ChaCha20-Poly1305")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(plain)
    }

    @Test
    fun everyLengthSealsAsTheJdkSealsIt() {
        for (size in (0..300) + listOf(1023, 1024, 1025, 65_536, 1_000_003)) {
            val key = bytes(32)
            val nonce = bytes(12)
            val plain = bytes(size)
            val aad = bytes(size % 37)
            val sealed = ChaCha20Poly1305.seal(key, nonce, plain, aad)
            assertContentEquals(jdk(key, nonce, plain, aad), sealed, "$size bytes")
            assertContentEquals(plain, ChaCha20Poly1305.open(key, nonce, sealed, aad), "$size bytes")
        }
    }

    @Test
    fun theTagsArithmeticCarriesAsTheJdks() {
        // Sealed texts of all ones, all zeros and single bits make the tag's sum as large and as
        // small as it gets; the text that seals to them is the key stream with them taken out.
        val shapes = listOf<(Int) -> Byte>({ -1 }, { 0 }, { if (it % 16 == 15) 0x80.toByte() else 0 }, { if (it % 16 == 0) 1 else -1 })
        repeat(3000) { round ->
            val key = bytes(32)
            val nonce = bytes(12)
            val size = 16 * (1 + round % 5) + if (round % 3 == 0) round % 16 else 0
            val stream = ChaCha20Poly1305.seal(key, nonce, ByteArray(size))
            val shape = shapes[round % shapes.size]
            val plain = ByteArray(size) { (stream[it].toInt() xor shape(it).toInt()).toByte() }
            val sealed = ChaCha20Poly1305.seal(key, nonce, plain)
            assertTrue((0 until size).all { sealed[it] == shape(it) })
            assertContentEquals(jdk(key, nonce, plain, ByteArray(0)), sealed, "round $round")
        }
    }
}
