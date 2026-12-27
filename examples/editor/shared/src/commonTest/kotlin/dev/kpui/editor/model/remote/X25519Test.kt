package dev.kpui.editor.model.remote

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The key exchange of a remote project's connection, against the standard's own numbers (RFC 7748). */
class X25519Test {
    private fun bytes(hex: String): ByteArray = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    @Test
    fun aSecretAndAPublicNumberGiveTheStandardsResult() {
        // Section 5.2, both vectors.
        assertEquals(
            "c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552",
            Sha256.hex(X25519.shared(bytes("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4"), bytes("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c"))!!),
        )
        assertEquals(
            "95cbde9476e8907d7aade45cb4b873f88b595a68799fa152e6f8f7647aac7957",
            Sha256.hex(X25519.shared(bytes("4b66e9d4d1b4673c5ad22691957d6af5c11b6421e0ea01d42ca4169e7918ba0d"), bytes("e5210f12786811d3f4b7959d0538ae2c31dbe7106fc03c3efc4cd549c715a493"))!!),
        )
    }

    @Test
    fun twoSidesArriveAtTheSameSecret() {
        // Section 6.1.
        val alice = bytes("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val bob = bytes("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val alicePublic = X25519.publicKey(alice)
        val bobPublic = X25519.publicKey(bob)
        assertEquals("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", Sha256.hex(alicePublic))
        assertEquals("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f", Sha256.hex(bobPublic))
        val shared = X25519.shared(alice, bobPublic)
        assertNotNull(shared)
        assertEquals("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742", Sha256.hex(shared))
        assertContentEquals(shared, X25519.shared(bob, alicePublic))
    }

    @Test
    fun aPublicNumberThatGivesEveryoneTheSameSecretIsRefused() {
        val secret = ByteArray(32) { (it * 7 + 1).toByte() }
        // Zero, one, and the modulus itself, which is zero again.
        assertNull(X25519.shared(secret, ByteArray(32)))
        assertNull(X25519.shared(secret, ByteArray(32).also { it[0] = 1 }))
        assertNull(X25519.shared(secret, bytes("edffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff7f")))
        assertNotNull(X25519.shared(secret, X25519.publicKey(ByteArray(32) { it.toByte() })))
    }
}
