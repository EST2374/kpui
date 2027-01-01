package dev.kpui.web

import dev.kpui.AnimatedImage
import dev.kpui.WebImageDecoder
import dev.kpui.decodeImage
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [decodePng] on pictures that take each way through it: filters, deflate's three kinds of block, palettes. */
class PngTest {
    /** 40 by 30 RGB, rows filtered Up and Average by turns, deflated with dynamic Huffman codes, in two IDAT chunks. */
    private val gradient = hex(
        "89504e470d0a1a0a0000000d49484452000000280000001e0802000000d1bfcb8a0000011f4944415478dac596ad6f53" +
        "6114879ff57dd79d6d5ddbb56b7bfb75fbc136c6404c110482a0a60802415053048120a8a929148a045642590241a150" +
        "28140a8542a15028fe0ade9cbb9076e57ef4635df2889bdc26bdcf3de7f77b6f0a4843060ae0810f9bb00b7b701d6ec2" +
        "6dd8873b700f1ec0013c84c7f0140ee1089ec17378013d38810ff0113ec167f8025fe11b7c871ff0137ec16ff80306c1" +
        "d80563538a51acb2a8a495254594656545595532ca9a9255724a5e59570a4a51d970a4dc1f230b88bb700f619145248d" +
        "2c21822c232bc82a9241d6902c9243f2c83a52408ac8065242ca4805f1902a5243ea480369223ed242da4807e9229790" +
        "4d640bd9462e1bf2ccd9d5d892e3028d3de6ec6a6cd97181c66de6e85a37f68dd29f83f1a922b233c83f94bb0000011f" +
        "494441546cbcc339b87ac6f694d7837335b6a2b8bbdecc8d83a12699f11eb3707536af8c3d0edbe1415763ab8ee98d83" +
        "a14eb0d53798c2b51c9bd75157636bc6b626360e14c7cdf1156417b9aac6b718dfb594a49b865d7d634fd4b5a669ae4f" +
        "605c9a28c7a333dee7dc5c9bc6be1d98eba9abb10dc758c6c5c4cd150c357aabef9278875f26736d8cecf090abbe8966" +
        "72e342e2e68acdb1dbea6b86fbcc28af4ea51fe7da35f6bd6eb83fabae6e24c8f199d3e980043d1ceb5a8974ed18fb4e" +
        "47eb2bad699a6bb0ab6373fcdfad7e44dcf91a7de6f4e35c9b675c8d6d3b628d7391c6d5f0e60a14c372ecb6fa0991df" +
        "12c713e5b5f32fafa3aec66ebb1f441b67234fa7b0e66ac79d4ec18c0f09ff46ec85f7707f7cd72dbddbd13477ff028c" +
        "0895e0f1ef8bc60000000049454e44ae426082",
    )

    /** 3 by 2 RGBA, filtered Sub and Paeth, with fixed Huffman codes. */
    private val rgba = hex(
        "89504e470d0a1a0a0000000d49484452000000030000000208060000009d74661a000000114944415478da63fccfc0f0" +
        "9ff13f432303e3ff0616e63a134b00000011494441546e1139cd13a922d72d99585a00756e0846fce0784f0000000049" +
        "454e44ae426082",
    )

    /** 5 by 2, a palette of 2 bits with transparency (tRNS), in a stored block. */
    private val palette = hex(
        "89504e470d0a1a0a0000000d4948445200000005000000020203000000ed04fece0000000c504c5445000000ffffffff" +
        "00000000ff011d334a0000000374524e5300ff8084eaba8c00000008494441547801010600f9ff005aa74f3e00000009" +
        "494441541b0000e4c0031501c06142e1340000000049454e44ae426082",
    )

    // Nothing to install for it: kpui-core reads JPEG itself.
    @Test
    fun decodeImageReadsJpeg() {
        val red = Base64.decode(
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAMCAgMCAgMDAwMEAwMEBQgFBQQEBQoHBwYIDAoMDAsKCwsNDhIQDQ4RDgsLEBYQ" +
                "ERMUFRUVDA8XGBYUGBIUFRT/2wBDAQMEBAUEBQkFBQkUDQsNFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQU" +
                "FBQUFBQUFBQUFBQUFBT/wAARCAADAAkDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAf/xAAUEAEAAAAAAAAAAAAA" +
                "AAAAAAAA/8QAFQEBAQAAAAAAAAAAAAAAAAAABwj/xAAUEQEAAAAAAAAAAAAAAAAAAAAA/9oADAMBAAIRAxEAPwCJACpbD//Z",
        )
        val image = decodeImage(red)
        assertEquals(9 to 3, image.width to image.height)
        val last = (image.platformImage as ByteArray).takeLast(4).map { it.toInt() and 0xFF }
        assertEquals(listOf(201, 40, 30, 255), last)
    }

    // Its frames go through the same decoder; a WebP's would not, kpui-core reads those itself.
    @Test
    fun anAnimatedPngPlays() {
        if (WebImageDecoder.decode == null) WebImageDecoder.decode = ::decodePngImage
        val moving = AnimatedImage.read(
            Base64.decode(
                "iVBORw0KGgoAAAANSUhEUgAAABQAAAAQAgMAAABrdreIAAAACVBMVEUAAADcKCgoWsiRHT6EAAAAAXRSTlMAQObYZgAAAAhhY1RM" +
                    "AAAAAwAAAADO7brAAAAAGmZjVEwAAAAAAAAAFAAAABAAAAAAAAAAAAADADIAANqWJY8AAAAXSURBVHicY2DAAKyhDgwMTGAm8SQu" +
                    "AAAxDQCrzZ+jNgAAABpmY1RMAAAAAQAAAAoAAAAJAAAAAgAAAAMAAwAyAACdTsm7AAAAFmZkQVQAAAACeJxjZFrxjYmBgQEfBgA3" +
                    "tAGyYr5tkAAAABpmY1RMAAAAAwAAAAoAAAAJAAAABQAAAAMAAwAyAABZ4w/RAAAAFmZkQVQAAAAEeJxjZAz5zcTAwIAPAwAtDgFi" +
                    "Nro71wAAAABJRU5ErkJggg==",
            ),
        )
        assertEquals(3, moving.frameCount)
        for (frame in 0 until 3) {
            val pixels = (moving.frame(frame).platformImage as ByteArray).asList().chunked(4) { p -> p.map { it.toInt() and 0xFF } }
            // A rectangle of 7 by 9, red, blue and red again, on nothing.
            val colour = if (frame == 1) listOf(40, 90, 200, 255) else listOf(220, 40, 40, 255)
            assertEquals(mapOf(colour to 63, listOf(0, 0, 0, 0) to 20 * 16 - 63), pixels.groupingBy { it }.eachCount(), "frame $frame")
        }
    }

    @Test
    fun rgbWithDynamicCodes() {
        val pixels = assertNotNull(decodePng(gradient))
        assertEquals(40, pixels.width)
        assertEquals(30, pixels.height)
        for (y in 0 until 30) for (x in 0 until 40) {
            val expected = (0xFF shl 24) or ((x * 6) shl 16) or ((y * 8) shl 8) or (x * y % 251)
            assertEquals(expected, pixels.argb[y * 40 + x], "pixel ($x, $y)")
        }
    }

    @Test
    fun rgbaIsPremultiplied() {
        val pixels = assertNotNull(decodePng(rgba))
        assertContentEquals(
            intArrayOf(
                0xFFFF0000.toInt(), 0x80008000.toInt(), 0x00000000,
                0x28020305, 0xFFC86432.toInt(), 0x04000000,
            ),
            pixels.argb,
        )
    }

    @Test
    fun palettesOfFewerBits() {
        val pixels = assertNotNull(decodePng(palette))
        val transparent = 0x00000000
        val white = 0xFFFFFFFF.toInt()
        val halfRed = 0x80800000.toInt()
        val blue = 0xFF0000FF.toInt()
        assertContentEquals(
            intArrayOf(transparent, white, halfRed, blue, transparent, blue, halfRed, white, transparent, blue),
            pixels.argb,
        )
    }

    /** A PNG of 8 bits a channel with [raw], its rows with a filter byte before each, in a stored block. */
    private fun png(width: Int, height: Int, type: Int, raw: ByteArray, transparency: ByteArray? = null): ByteArray {
        // Neither the check of a chunk nor that of the data is looked at.
        fun chunk(name: String, body: ByteArray) = ByteArray(4).with32(0, body.size) + name.encodeToByteArray() + body + ByteArray(4)
        val head = ByteArray(13).with32(0, width).with32(4, height).also { it[8] = 8; it[9] = type.toByte() }
        val stored = byteArrayOf(0x78, 1, 1, raw.size.toByte(), (raw.size shr 8).toByte(), raw.size.inv().toByte(), (raw.size.inv() shr 8).toByte()) + raw + ByteArray(4)
        return gradient.copyOf(8) + chunk("IHDR", head) + (transparency?.let { chunk("tRNS", it) } ?: ByteArray(0)) + chunk("IDAT", stored) + chunk("IEND", ByteArray(0))
    }

    @Test
    fun theColourThatAPictureWithoutAlphaNamesIsClear() {
        // Red, green, and a red that is one off.
        val rgb = byteArrayOf(0, -1, 0, 0, 0, -1, 0, -2, 0, 0)
        val red = byteArrayOf(0, -1, 0, 0, 0, 0)
        val opaque = intArrayOf(0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFFFE0000.toInt())
        assertContentEquals(intArrayOf(0) + opaque.drop(1), assertNotNull(decodePng(png(3, 1, 2, rgb, red))).argb)
        assertContentEquals(opaque, assertNotNull(decodePng(png(3, 1, 2, rgb))).argb)
        val grey = byteArrayOf(0, 0x10, 0x20, 0x10)
        val greys = intArrayOf(0xFF101010.toInt(), 0xFF202020.toInt(), 0xFF101010.toInt())
        assertContentEquals(intArrayOf(0, greys[1], 0), assertNotNull(decodePng(png(3, 1, 0, grey, byteArrayOf(0, 0x10)))).argb)
        assertContentEquals(greys, assertNotNull(decodePng(png(3, 1, 0, grey))).argb)
        // Too short to be a colour: nothing is clear, as with libpng.
        assertContentEquals(opaque, assertNotNull(decodePng(png(3, 1, 2, rgb, byteArrayOf(0, -1)))).argb)
        assertContentEquals(greys, assertNotNull(decodePng(png(3, 1, 0, grey, byteArrayOf(0x10)))).argb)
    }

    @Test
    fun whatIsNoPngIsRefusedInWords() {
        val message = assertFailsWith<IllegalArgumentException> { decodePngImage(ByteArray(10)) }.message!!
        assertTrue("PNG, JPEG and WebP" in message, message)
    }

    // Rows of more bits than an Int counts, and more pixels than a Long does once they are bytes,
    // with enough data to be believed.
    @Test
    fun aSizeBeyondWhatNumbersHoldIsNoPicture() {
        val small = png(1, 1, 6, ByteArray(65_000))
        val data = small.copyOfRange(33, small.size - 12)
        var much = small.copyOf(33)
        repeat(9) { much += data }
        for ((width, height) in listOf((1 shl 26) + 8 to 1, (1 shl 27) to 1, Int.MAX_VALUE to Int.MAX_VALUE)) {
            assertNull(decodePng(much.with32(16, width).with32(20, height)), "$width by $height")
        }
    }

    @Test
    fun brokenDataIsNoPicture() {
        assertNull(decodePng(ByteArray(10)))
        // The gradient with its data cut short.
        assertNull(decodePng(gradient.copyOf(gradient.size - 200)))
    }

    private fun ByteArray.with32(at: Int, value: Int): ByteArray = copyOf().also { for (i in 0 until 4) it[at + i] = (value ushr (24 - 8 * i)).toByte() }

    // The header's word is not taken: a page that asked for the memory of such a picture ended for good.
    @Test
    fun aHeaderThatClaimsMoreThanTheDataHoldsIsNoPicture() {
        for ((width, height) in listOf(30_000 to 30_000, 20_000 to 20_000, Int.MAX_VALUE to 1, 1 to Int.MAX_VALUE, 0x10000 to 0x10000, 40 to 2_000_000, -1 to 30)) {
            assertNull(decodePng(gradient.with32(16, width).with32(20, height)), "$width by $height")
        }
    }

    // A length of minus twelve had the next chunk begin where this one does, without end.
    @Test
    fun aChunkWithALengthThatCannotBeIsNoPicture() {
        for (length in listOf(-12, -1, -8, Int.MIN_VALUE, Int.MAX_VALUE, 1 shl 30)) {
            val text = ByteArray(12).with32(0, length).also { "tEXt".forEachIndexed { i, c -> it[4 + i] = c.code.toByte() } }
            assertNull(decodePng(gradient.copyOfRange(0, 33) + text + gradient.copyOfRange(33, gradient.size)), "a chunk of $length bytes")
            assertNull(decodePng(gradient.with32(33, length)), "data of $length bytes")
        }
        // A header shorter than a header, at the file's end.
        assertNull(decodePng(gradient.copyOfRange(0, 8) + ByteArray(12).with32(0, 4).also { "IHDR".forEachIndexed { i, c -> it[4 + i] = c.code.toByte() } }))
    }
}
