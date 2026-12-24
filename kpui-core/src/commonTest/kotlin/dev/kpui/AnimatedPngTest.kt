package dev.kpui

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The chunks of animated PNGs (K17): frames, their places, times, blending and clearing, with a
 * stand-in for the platform's decoder. A frame's data here is its ARGB pixels as they are, which
 * the stand-in reads back from the still file it is handed; real files and Skia's decoder are
 * tried in `AnimatedPngSkiaTest`.
 */
class AnimatedPngTest {
    private val decoded = ArrayList<ByteArray>()

    private fun u32(bytes: ByteArray, at: Int): Int {
        var v = 0
        for (i in 0 until 4) v = (v shl 8) or (bytes[at + i].toInt() and 0xFF)
        return v
    }

    /** The chunks of [file]: their names with where their bodies lie. Each must end with its sum. */
    private fun chunks(file: ByteArray): List<Pair<String, IntRange>> {
        val found = ArrayList<Pair<String, IntRange>>()
        var at = 8
        while (at < file.size) {
            val size = u32(file, at)
            assertEquals(PngFrames.crc32(file, at + 4, at + 8 + size), u32(file, at + 8 + size), "a chunk's sum")
            found.add(file.decodeToString(at + 4, at + 8) to (at + 8 until at + 8 + size))
            at += 12 + size
        }
        return found
    }

    private val standIn: (ByteArray) -> StillPixels = { file ->
        decoded.add(file)
        val chunks = chunks(file)
        assertEquals("IHDR", chunks.first().first)
        assertEquals("IEND", chunks.last().first)
        val data = chunks.filter { it.first == "IDAT" }.flatMap { file.slice(it.second) }.toByteArray()
        val w = u32(file, 16)
        val h = u32(file, 20)
        require(data.size == w * h * 4) { "damaged" }
        StillPixels(w, h, IntArray(w * h) { u32(data, it * 4) })
    }

    /** A PNG file written chunk by chunk. */
    private class Writer(w: Int, h: Int) {
        val out = ArrayList<Byte>()
        private var sequence = 0

        init {
            listOf(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).forEach { out.add(it.toByte()) }
            chunk("IHDR", ints(w, h) + byteArrayOf(8, 6, 0, 0, 0))
        }

        fun ints(vararg values: Int) = ByteArray(values.size * 4) { (values[it / 4] shr (24 - it % 4 * 8)).toByte() }

        fun chunk(type: String, body: ByteArray = ByteArray(0)) {
            val named = type.encodeToByteArray() + body
            (ints(body.size) + named + ints(PngFrames.crc32(named, 0, named.size))).forEach { out.add(it) }
        }

        fun animation(frames: Int, plays: Int = 0) = chunk("acTL", ints(frames, plays))

        fun control(x: Int, y: Int, w: Int, h: Int, time: Int, of: Int, after: Int = 0, blend: Int = 0) = chunk(
            "fcTL",
            ints(sequence++, w, h, x, y) + byteArrayOf((time shr 8).toByte(), time.toByte(), (of shr 8).toByte(), of.toByte(), after.toByte(), blend.toByte()),
        )

        fun image(count: Int, argb: Int) = chunk("IDAT", pixels(count, argb))
        fun more(count: Int, argb: Int) = chunk("fdAT", ints(sequence++) + pixels(count, argb))
        private fun pixels(count: Int, argb: Int) = ints(*IntArray(count) { argb })

        fun file(): ByteArray {
            chunk("IEND")
            return out.toByteArray()
        }
    }

    private fun animation(bytes: ByteArray) = AnimatedImage.png(bytes, standIn)

    private val red = 0xFFE03030.toInt()
    private val blue = 0xFF3050E0.toInt()

    // Half-clear green, premultiplied: 0x80 alpha, 0x80 green.
    private val glass = 0x80008000.toInt()

    @Test
    fun theSumOfAChunkIsTheFormats() {
        // The end of every PNG file there is.
        assertEquals(0xAE426082.toInt(), PngFrames.crc32("IEND".encodeToByteArray(), 0, 4))
    }

    @Test
    fun framesLieAtTheirPlacesWithTheirTimesAndLoops() {
        val png = animation(
            Writer(8, 6).apply {
                animation(4, plays = 3)
                control(0, 0, 8, 6, 1, 20); image(48, red)
                control(3, 1, 2, 2, 7, 0); more(4, blue)
                control(0, 0, 1, 1, 0, 1000); more(1, blue)
                control(0, 0, 1, 1, 2, 1); more(1, blue)
            }.file(),
        )
        assertEquals(8, png.width)
        assertEquals(6, png.height)
        assertEquals(3, png.loops)
        assertEquals(listOf(50, 70, 100, 2000), (0 until 4).map { png.frameMillis(it) }, "a twentieth, hundredths, no time at all, seconds")
        val second = png.pixels(1)
        for ((x, y) in listOf(3 to 1, 4 to 1, 3 to 2, 4 to 2)) assertEquals(blue, second[y * 8 + x], "($x, $y)")
        assertEquals(4, second.count { it == blue })
        assertEquals(44, second.count { it == red }, "the first frame around it")
    }

    @Test
    fun aFrameIsBlendedOverWhatIsThereOrReplacesIt() {
        val png = animation(
            Writer(4, 1).apply {
                animation(3)
                control(0, 0, 4, 1, 1, 10); image(4, red)
                control(0, 0, 2, 1, 1, 10, blend = 1); more(2, glass)
                control(2, 0, 2, 1, 1, 10, blend = 0); more(2, glass)
            }.file(),
        )
        assertContentEquals(intArrayOf(0xFF709818.toInt(), 0xFF709818.toInt(), glass, glass), png.pixels(2), "half of red left, and none")
    }

    @Test
    fun aFrameIsClearedAwayOrTakenBackAfterItWasShown() {
        val png = animation(
            Writer(3, 1).apply {
                animation(4)
                control(0, 0, 3, 1, 1, 10); image(3, red)
                control(1, 0, 1, 1, 1, 10, after = 2); more(1, blue)
                control(2, 0, 1, 1, 1, 10, after = 1); more(1, blue)
                control(0, 0, 1, 1, 1, 10); more(1, blue)
            }.file(),
        )
        assertContentEquals(intArrayOf(red, blue, red), png.pixels(1))
        assertContentEquals(intArrayOf(red, red, blue), png.pixels(2), "the second frame taken back")
        assertContentEquals(intArrayOf(blue, red, 0), png.pixels(3), "the third cleared away")
        assertContentEquals(intArrayOf(red, red, red), png.pixels(0), "and from the start again")
    }

    @Test
    fun thePictureForViewersWithoutAnimationIsNoFrame() {
        val png = animation(
            Writer(2, 1).apply {
                animation(1)
                image(2, blue)
                control(0, 0, 2, 1, 1, 10); more(2, red)
            }.file(),
        )
        assertEquals(1, png.frameCount)
        assertEquals(red, png.pixels(0)[0])
    }

    @Test
    fun aFrameIsHandedOnAsAStillFileWithWhatHoldsForAll() {
        val palette = byteArrayOf(1, 2, 3)
        animation(
            Writer(4, 2).apply {
                chunk("PLTE", palette)
                chunk("tEXt", byteArrayOf(9))
                animation(2)
                control(0, 0, 4, 2, 1, 10); image(8, red)
                // Its data in two pieces, with something between them that is no frame's.
                control(1, 1, 2, 1, 1, 10); more(1, blue); chunk("tIME", ByteArray(7)); more(1, glass)
            }.file(),
        ).let { assertEquals(glass, it.pixels(1)[6]) }
        val still = decoded.last()
        assertTrue(PngFrames.isPng(still))
        val chunks = chunks(still)
        assertEquals(listOf("IHDR", "PLTE", "IDAT", "IDAT", "IEND"), chunks.map { it.first })
        assertEquals(listOf(2, 1), listOf(u32(still, 16), u32(still, 20)), "the frame's size")
        assertContentEquals(byteArrayOf(8, 6, 0, 0, 0), still.copyOfRange(24, 29), "the file's kind of pixels")
        assertContentEquals(palette, still.sliceArray(chunks[1].second))
    }

    @Test
    fun aStillFileIsOneFrame() {
        val still = Writer(2, 2).apply { image(3, red); image(1, blue) }.file()
        val saysNone = Writer(2, 2).apply { animation(0); control(0, 0, 2, 2, 1, 10); image(3, red); image(1, blue) }.file()
        for (file in listOf(still, saysNone)) {
            val png = animation(file)
            assertEquals(1, png.frameCount)
            assertEquals(1, png.loops)
            assertContentEquals(intArrayOf(red, red, red, blue), png.pixels(0))
        }
    }

    private fun three() = Writer(2, 1).apply {
        animation(3)
        control(0, 0, 2, 1, 1, 10); image(2, red)
        control(0, 0, 2, 1, 1, 10); more(2, blue)
        control(0, 0, 2, 1, 1, 10); more(2, glass)
    }

    @Test
    fun aFileCutOffAnywhereIsRefusedOrPlaysItsWholeFrames() {
        val whole = three().file()
        val seen = HashSet<Int>()
        for (size in 0 until whole.size) {
            val png = try {
                animation(whole.copyOf(size))
            } catch (refused: IllegalArgumentException) {
                assertTrue("PNG" in refused.message!! || refused.message == "damaged", refused.message)
                continue
            }
            seen.add(png.frameCount)
            for (frame in 0 until png.frameCount) assertEquals(listOf(red, blue, glass)[frame], png.pixels(frame)[0], "cut to $size, frame $frame")
        }
        assertEquals(setOf(1, 2), seen)
    }

    @Test
    fun aDamagedFileIsRefusedOrPlayedAndNothingElse() {
        val whole = three().file()
        var refused = 0
        var read = 0
        // The stand-in checks the sums, which are made anew here, and reads whatever it is given.
        for (at in whole.indices) for (value in intArrayOf(0, 1, 0x7F, 0xFF)) {
            val damaged = whole.copyOf().also { it[at] = value.toByte() }
            try {
                val png = animation(damaged)
                for (frame in 0 until png.frameCount) png.pixels(frame)
                read++
            } catch (e: IllegalArgumentException) {
                refused++
            }
        }
        assertTrue(refused > 100 && read > 100, "$refused refused, $read read")
    }

    @Test
    fun framesOutOfOrderOrOutsideThePictureEndTheAnimation() {
        fun frames(second: Writer.() -> Unit) = animation(
            Writer(2, 1).apply {
                animation(3)
                control(0, 0, 2, 1, 1, 10); image(2, red)
                second()
            }.file(),
        ).frameCount
        assertEquals(2, frames { control(0, 0, 2, 1, 1, 10); more(2, blue) }, "fewer than it says")
        assertEquals(1, frames { control(1, 0, 2, 1, 1, 10); more(2, blue) }, "over its edge")
        assertEquals(1, frames { chunk("fcTL", ints(7, 2, 1, 0, 0) + ByteArray(6)); more(2, blue) }, "a number left out")
        assertEquals(
            3,
            frames { repeat(4) { control(0, 0, 2, 1, 1, 10); more(2, blue) } },
            "no more than it says",
        )
    }

    /** What a request reads of a file before it reads all of it: only a file that says it moves is worth that. */
    @Test
    fun itsStartSaysWhetherItMoves() {
        fun file(before: Int, frames: Int) = Writer(2, 1).apply {
            chunk("iCCP", ByteArray(before))
            if (frames > 0) animation(frames)
            image(2, red)
        }.file()
        fun mayMove(file: ByteArray) = AnimatedImage.mayMove(file.copyOf(minOf(file.size, AnimatedImage.HEAD_BYTES)))
        assertFalse(mayMove(file(before = 600, frames = 0)))
        assertFalse(mayMove(file(before = 600, frames = 1)))
        assertTrue(mayMove(file(before = 600, frames = 2)))
        assertTrue(mayMove(file(before = 5000, frames = 0)), "its start does not say, so it has to be read")
        // Also where the start ends between two chunks, or in the middle of the one that says it.
        val moving = file(before = 600, frames = 2)
        for (size in 8..moving.size) assertTrue(AnimatedImage.mayMove(moving.copyOf(size)), "$size bytes")
        assertFalse(AnimatedImage.mayMove(moving.copyOf(7)))
        // A size that cannot be.
        assertTrue(AnimatedImage.mayMove(moving.copyOf().also { it[33] = -1 }))
    }

    @Test
    fun whatCannotBeReadIsRefusedInWords() {
        fun refusal(bytes: ByteArray) = assertFailsWith<IllegalArgumentException> { animation(bytes) }.message!!
        assertTrue("does not start" in refusal("GIF89a".encodeToByteArray()))
        assertTrue("4096" in refusal(Writer(5000, 1).file()))
        assertTrue("no size" in refusal(Writer(0, 1).file()))
        assertTrue("no picture" in refusal(Writer(1, 1).file()))
        assertTrue("first frame" in refusal(Writer(1, 1).apply { animation(1); control(1, 0, 1, 1, 1, 10); image(1, red) }.file()))
    }
}
