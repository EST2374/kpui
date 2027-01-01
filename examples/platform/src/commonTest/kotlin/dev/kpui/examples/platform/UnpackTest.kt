package dev.kpui.examples.platform

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class UnpackTest {
    // Python's gzip.compress and zlib.compress of "kpui " a thousand times.
    private val gzip = Base64.decode("H4sIAAAAAAAC/+3EIREAAAgEsCrU495g6E8K3CaW2a5IkiRJkiRJ+uwAbN8DcYgTAAA=")
    private val zlib = Base64.decode("eJzt0zERAAAIAzEr2OuxsOAfFWxZKuCv6dlUGw38AAMMMMAAAwwwwAADDDDAAAMMMMAgjw0Ouw84Eg==")
    private val plain = "kpui ".repeat(1000)

    @Test
    fun unpacksGzipAndZlib() {
        // A web page gets what a server packed with gzip unpacked already.
        if (unpacksGzip) assertEquals(plain, unpacked(gzip).decodeToString())
        assertEquals(plain, unpacked(zlib).decodeToString())
        assertEquals(plain, unpacked(zlib, most = plain.length).decodeToString())
    }

    @Test
    fun whatIsDamagedOrTooLargeIsAnError() {
        assertFailsWith<IOException> { unpacked(zlib, most = plain.length - 1) }
        assertFailsWith<IOException> { unpacked(gzip, most = 100) }
        assertFailsWith<IOException> { unpacked(zlib.copyOf(zlib.size - 6)) }
        assertFailsWith<IOException> { unpacked(gzip.copyOf(gzip.size - 12)) }
        assertFailsWith<IOException> { unpacked("no such thing".encodeToByteArray()) }
        assertFailsWith<IOException> { unpacked(ByteArray(0)) }
    }

    private val unpacksGzip = try {
        unpacked(gzip)
        true
    } catch (e: IOException) {
        e.message != "A page cannot unpack gzip"
    }
}
