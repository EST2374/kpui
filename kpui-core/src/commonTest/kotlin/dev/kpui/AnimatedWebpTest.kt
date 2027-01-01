package dev.kpui

import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The WebP container of animated WebPs (K17): frames, their places, times, blending and
 * clearing, with a stand-in for the platform's decoder. A frame's "image" here is a VP8L chunk
 * whose body is its size and its ARGB pixels, which the stand-in reads back; the real codecs
 * are tried in `AnimatedWebpFilesTest`.
 */
class AnimatedWebpTest {
    private val decoded = ArrayList<ByteArray>()

    private val standIn: (ByteArray) -> StillPixels = { file ->
        decoded.add(file)
        // RIFF, size, WEBP; then either VP8X, ALPH, "VP8 " or the one image chunk.
        var at = 12
        var image = -1
        while (at + 8 <= file.size) {
            val tag = file.decodeToString(at, at + 4)
            val size = le(file, at + 4, 4)
            if (tag == "VP8L" || tag == "VP8 ") image = at + 8
            at += 8 + size + (size and 1)
        }
        require(image >= 0) { "no image" }
        val w = le(file, image, 2)
        val h = le(file, image + 2, 2)
        StillPixels(w, h, IntArray(w * h) { le(file, image + 4 + it * 4, 4) })
    }

    private fun le(bytes: ByteArray, at: Int, n: Int): Int {
        var v = 0
        for (i in n - 1 downTo 0) v = (v shl 8) or (bytes[at + i].toInt() and 0xFF)
        return v
    }

    /** A WebP file written chunk by chunk. */
    private class Writer {
        val out = ArrayList<Byte>()

        fun bytes(vararg values: Int) = values.forEach { out.add(it.toByte()) }
        fun u16(v: Int) = bytes(v, v shr 8)
        fun u24(v: Int) = bytes(v, v shr 8, v shr 16)
        fun u32(v: Int) = bytes(v, v shr 8, v shr 16, v shr 24)
        fun tag(t: String) = t.forEach { out.add(it.code.toByte()) }

        fun chunk(t: String, body: Writer.() -> Unit) {
            tag(t)
            val sizeAt = out.size
            u32(0)
            val start = out.size
            body()
            val size = out.size - start
            for (i in 0 until 4) out[sizeAt + i] = (size shr (8 * i)).toByte()
            if (size and 1 == 1) out.add(0)
        }

        fun file(): ByteArray {
            val body = out.toByteArray()
            val w = Writer()
            w.tag("RIFF"); w.u32(body.size + 4); w.tag("WEBP")
            return w.out.toByteArray() + body
        }
    }

    // A frame's pixels as the stand-in reads them.
    private fun Writer.image(w: Int, h: Int, argb: (Int, Int) -> Int) = chunk("VP8L") {
        u16(w); u16(h)
        for (y in 0 until h) for (x in 0 until w) u32(argb(x, y))
    }

    private fun Writer.header(w: Int, h: Int, loops: Int = 0) {
        chunk("VP8X") { bytes(0x02, 0, 0, 0); u24(w - 1); u24(h - 1) }
        chunk("ANIM") { u32(0); u16(loops) }
    }

    private fun Writer.frame(x: Int, y: Int, w: Int, h: Int, millis: Int, blend: Boolean, clear: Boolean, argb: (Int, Int) -> Int) =
        chunk("ANMF") {
            u24(x / 2); u24(y / 2); u24(w - 1); u24(h - 1); u24(millis)
            bytes((if (blend) 0 else 2) or (if (clear) 1 else 0))
            image(w, h, argb)
        }

    private fun animation(bytes: ByteArray) = AnimatedImage.webp(bytes, standIn)

    private val red = 0xFFE03030.toInt()
    private val blue = 0xFF3050E0.toInt()

    // Half-clear green, premultiplied: 0x80 alpha, 0x80 green.
    private val glass = 0x80008000.toInt()

    @Test
    fun framesLieAtTheirPlacesWithTheirTimesAndLoops() {
        val bytes = Writer().apply {
            header(8, 6, loops = 3)
            frame(0, 0, 8, 6, 50, blend = false, clear = false) { _, _ -> red }
            frame(4, 2, 2, 2, 0, blend = true, clear = false) { _, _ -> blue }
        }.file()
        val webp = animation(bytes)
        assertEquals(8, webp.width)
        assertEquals(6, webp.height)
        assertEquals(3, webp.loops)
        assertEquals(2, webp.frameCount)
        assertEquals(50, webp.frameMillis(0))
        assertEquals(100, webp.frameMillis(1), "no time at all is shown for a tenth, as browsers do")
        val second = webp.pixels(1)
        assertEquals(blue, second[2 * 8 + 4], "the second frame at its place, its offsets counted in twos")
        assertEquals(blue, second[3 * 8 + 5])
        assertEquals(red, second[2 * 8 + 3], "the first frame around it")
        assertEquals(red, second[5 * 8 + 7])
    }

    @Test
    fun aFrameIsBlendedOverWhatIsThereOrReplacesIt() {
        val bytes = Writer().apply {
            header(4, 2)
            frame(0, 0, 4, 2, 100, blend = false, clear = false) { _, _ -> red }
            frame(0, 0, 2, 2, 100, blend = true, clear = false) { _, _ -> glass }
            frame(2, 0, 2, 2, 100, blend = false, clear = false) { _, _ -> glass }
        }.file()
        val pixels = animation(bytes).pixels(2)
        // Half green over red: half of red is left under it.
        assertEquals(0xFF709818.toInt(), pixels[0], "blended")
        assertEquals(glass, pixels[2], "replaced, red gone under it")
    }

    @Test
    fun aFrameCanBeClearedAwayAfterItWasShown() {
        val bytes = Writer().apply {
            header(4, 4)
            frame(0, 0, 4, 4, 100, blend = false, clear = false) { _, _ -> red }
            frame(2, 2, 2, 2, 100, blend = true, clear = true) { _, _ -> blue }
            frame(0, 0, 2, 2, 100, blend = true, clear = false) { _, _ -> 0 }
        }.file()
        val webp = animation(bytes)
        assertEquals(blue, webp.pixels(1)[15])
        val third = webp.pixels(2)
        assertEquals(0, third[15], "the second frame's rectangle is clear after it")
        assertEquals(red, third[0], "a clear frame blended over red leaves red")
        // Back to the start: composed again from the first frame.
        assertEquals(red, webp.pixels(0)[15])
    }

    @Test
    fun aLossyFrameWithAlphaIsHandedOnAsAStillFileWithItsSize() {
        val bytes = Writer().apply {
            header(4, 4)
            chunk("ANMF") {
                u24(0); u24(0); u24(3); u24(3); u24(100); bytes(2)
                chunk("ALPH") { bytes(1, 2, 3) }
                // The stand-in reads a "VP8 " chunk as it reads VP8L.
                chunk("VP8 ") { u16(4); u16(4); repeat(16) { u32(red) } }
            }
        }.file()
        animation(bytes).pixels(0)
        val still = decoded.single()
        assertEquals("VP8X", still.decodeToString(12, 16), "an alpha chunk needs the extended header")
        assertEquals(0x10, still[20].toInt(), "which says there is alpha")
        assertEquals(3, le(still, 24, 3), "and the frame's size, less one")
        assertEquals("ALPH", still.decodeToString(30, 34))
        assertContentEquals(byteArrayOf(1, 2, 3), still.copyOfRange(38, 41))
        assertEquals("VP8 ", still.decodeToString(42, 46), "after the alpha's pad byte")
        assertEquals(still.size - 8, le(still, 4, 4), "the RIFF size")
    }

    @Test
    fun aStillFileIsOneFrame() {
        val bytes = Writer().apply { image(3, 2) { x, _ -> if (x == 0) red else blue } }.file()
        val webp = animation(bytes)
        assertEquals(1, webp.frameCount)
        assertEquals(3, webp.width)
        assertEquals(2, webp.height)
        assertEquals(1, webp.loops)
        assertEquals(blue, webp.pixels(0)[1])
        assertEquals(1, decoded.size, "decoded once, for its size and its frame")
    }

    @Test
    fun aFileCutOffAfterWholeFramesPlaysThem() {
        val whole = Writer().apply {
            header(2, 2)
            frame(0, 0, 2, 2, 100, blend = false, clear = false) { _, _ -> red }
            frame(0, 0, 2, 2, 100, blend = false, clear = false) { _, _ -> blue }
        }.file()
        val cut = whole.copyOf(whole.size - 10)
        assertEquals(1, animation(cut).frameCount)
    }

    @Test
    fun aFirstFrameThatCannotBeDecodedRefusesTheFileALaterOneIsLeftOut() {
        var calls = 0
        val failing: (ByteArray) -> StillPixels = { file ->
            if (++calls == 2) throw IllegalArgumentException("damaged") else standIn(file)
        }
        val bytes = Writer().apply {
            header(2, 2)
            frame(0, 0, 2, 2, 100, blend = false, clear = false) { _, _ -> red }
            frame(0, 0, 2, 2, 100, blend = false, clear = false) { _, _ -> blue }
        }.file()
        val webp = AnimatedImage.webp(bytes, failing)
        assertEquals(1, calls, "the first frame is decoded as the file is read")
        assertEquals(red, webp.pixels(1)[0], "the damaged second frame leaves the first")
        calls = 1
        assertFailsWith<IllegalArgumentException> { AnimatedImage.webp(bytes) { throw IllegalArgumentException("no WebP here") } }
    }

    // The tag, a size of nearly two thousand million, and hardly a byte of that.
    private fun Writer.lyingChunk(t: String) { tag(t); u32(0x7FFFFFF0); u32(0) }

    @Test
    fun aChunkThatSaysItIsLargerThanTheFileEndsIt() {
        val first = Writer().apply { header(2, 2); lyingChunk("ANMF") }.file()
        assertTrue("ANMF" in assertFailsWith<IllegalArgumentException> { animation(first) }.message!!)
        val still = Writer().apply { lyingChunk("VP8L") }.file()
        assertFailsWith<IllegalArgumentException> { animation(still) }
        // After a whole frame it is a file that was cut off there.
        val later = Writer().apply {
            header(2, 2)
            frame(0, 0, 2, 2, 100, blend = false, clear = false) { _, _ -> red }
            lyingChunk("ANMF")
        }.file()
        assertEquals(1, animation(later).frameCount)
    }

    @Test
    fun aFrameWhoseImageSaysItIsLargerThanTheFrameIsLeftOut() {
        fun Writer.lyingFrame() = chunk("ANMF") {
            u24(0); u24(0); u24(1); u24(1); u24(100); bytes(2)
            lyingChunk("VP8L")
        }
        val bytes = Writer().apply {
            header(2, 2)
            frame(0, 0, 2, 2, 100, blend = false, clear = false) { _, _ -> red }
            lyingFrame()
        }.file()
        // It is decoded while it is painted, where nothing may be thrown.
        assertEquals(red, animation(bytes).pixels(1)[0], "the picture before it stays")
        val alone = Writer().apply { header(2, 2); lyingFrame() }.file()
        assertFailsWith<IllegalArgumentException> { animation(alone) }
    }

    @Test
    fun aDamagedFileIsRefusedOrPlaysAndNothingElse() {
        val random = Random(29)
        var refused = 0
        var played = 0
        for (sample in listOf(WebpSamples.bounce, WebpSamples.fade)) {
            val whole = Base64.decode(sample)
            repeat(200) { round ->
                val bytes = if (round % 5 == 0) whole.copyOf(random.nextInt(12, whole.size)) else whole.copyOf()
                repeat(1 + round % 3) { bytes[random.nextInt(12, bytes.size)] = random.nextInt().toByte() }
                // A chunk's size near 2^31, which single bytes seldom make.
                val tags = (12 until bytes.size - 8).filter { bytes.decodeToString(it, it + 4) in setOf("ANMF", "VP8L", "VP8 ", "ALPH") }
                if (round % 2 == 0 && tags.isNotEmpty()) {
                    val size = tags[random.nextInt(tags.size)] + 4
                    for (i in 0 until 4) bytes[size + i] = if (i == 3) 0x7F else -1
                }
                val webp = try {
                    AnimatedImage.webp(bytes, ::webpPixels)
                } catch (_: IllegalArgumentException) {
                    refused++
                    return@repeat
                }
                for (frame in 0 until webp.frameCount) webp.pixels(frame)
                played++
            }
        }
        assertTrue(refused > 20 && played > 20, "$refused refused, $played played")
    }

    @Test
    fun whatCannotBeReadIsRefusedInWords() {
        fun refusal(bytes: ByteArray) = assertFailsWith<IllegalArgumentException> { animation(bytes) }.message!!
        assertTrue("WebP" in refusal("RIFF\u0000\u0000\u0000\u0000WAVEfmt ".encodeToByteArray()))
        assertTrue("no frame" in refusal(Writer().apply { header(2, 2) }.file()))
        assertTrue("4096" in refusal(Writer().apply { header(5000, 2) }.file()))
        val gif = assertFailsWith<IllegalArgumentException> { AnimatedImage.read(byteArrayOf(1, 2, 3)) }
        assertTrue("neither" in gif.message!!)
    }
}
