package dev.kpui.editor.model.remote

import java.math.BigInteger
import java.security.InvalidKeyException
import java.security.KeyFactory
import java.security.spec.NamedParameterSpec
import java.security.spec.XECPrivateKeySpec
import java.security.spec.XECPublicKeySpec
import java.util.Random
import javax.crypto.KeyAgreement
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** The common code's X25519 against the JDK's (which Kotlin/Native and the browser do not have). */
class X25519JdkTest {
    private val random = Random(7748)
    private val curve = NamedParameterSpec("X25519")

    // The JDK takes a public number as a number, lowest byte first on the wire. `null` where it
    // refuses one that gives every secret the same result.
    private fun jdk(secret: ByteArray, public: ByteArray): ByteArray? {
        val keys = KeyFactory.getInstance("X25519")
        val u = BigInteger(1, public.copyOf().also { it[31] = (it[31].toInt() and 127).toByte() }.reversedArray())
        val agreement = KeyAgreement.getInstance("X25519")
        agreement.init(keys.generatePrivate(XECPrivateKeySpec(curve, secret)))
        try {
            agreement.doPhase(keys.generatePublic(XECPublicKeySpec(curve, u)), true)
        } catch (smallOrder: InvalidKeyException) {
            return null
        }
        return agreement.generateSecret()
    }

    @Test
    fun randomSecretsAndPublicNumbersGiveWhatTheJdkGives() {
        repeat(300) { round ->
            val secret = ByteArray(32).also(random::nextBytes)
            val other = ByteArray(32).also(random::nextBytes)
            // A public number as the other side makes it, and any 32 bytes, which the standard takes as well.
            val public = if (round % 2 == 0) X25519.publicKey(other) else other
            assertContentEquals(jdk(secret, public), X25519.shared(secret, public), "round $round")
        }
    }

    @Test
    fun numbersAtTheEdgesGiveWhatTheJdkGives() {
        val edges = listOf(
            ByteArray(32) { -1 },
            ByteArray(32) { -1 }.also { it[31] = 0x7f },
            ByteArray(32) { -1 }.also { it[0] = 0xec.toByte(); it[31] = 0x7f },
            ByteArray(32) { -1 }.also { it[0] = 0xee.toByte(); it[31] = 0x7f },
            ByteArray(32).also { it[0] = 2 },
            ByteArray(32).also { it[31] = 0x40 },
            ByteArray(32) { if (it % 2 == 0) -1 else 0 },
        )
        for ((index, public) in edges.withIndex()) {
            repeat(20) {
                val secret = ByteArray(32).also(random::nextBytes)
                assertContentEquals(jdk(secret, public), X25519.shared(secret, public), "edge $index")
            }
            for (secret in edges) assertContentEquals(jdk(secret, public), X25519.shared(secret, public), "edge $index with an edge")
        }
        // Two of them are refused by both: the modulus less one and plus one.
        assertEquals(2, edges.count { jdk(ByteArray(32) { 5 }, it) == null })
    }
}
