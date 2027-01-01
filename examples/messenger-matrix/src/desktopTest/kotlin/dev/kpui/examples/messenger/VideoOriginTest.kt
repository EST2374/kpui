package dev.kpui.examples.messenger

import java.nio.ByteBuffer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun box(type: String, vararg parts: ByteArray): ByteArray {
    val body = parts.fold(ByteArray(0), ByteArray::plus)
    return ints(8 + body.size) + type.toByteArray(Charsets.ISO_8859_1) + body
}

private fun ints(vararg values: Int): ByteArray = ByteBuffer.allocate(values.size * 4).also { to -> values.forEach(to::putInt) }.array()

private const val TAKEN = 0x7A11C0DE

/** What a video of [aVideo] says about where, when and with what it was taken, each in another place. */
internal val SAID = listOf(
    "+48.2082+016.3738/", "Phone 12", "N48 12.492", "GPS 48.2082 16.3738", "GPS 48.2083 16.3739", "lat: 48.2082", "exif:GPSLatitude", "Maker's own", "left over 48.2",
)

/** The samples of a track: [chunks] of pieces, and at which byte of the file each chunk is. */
private class Track(val handler: String, val chunks: List<List<ByteArray>>, val wide: Boolean = false, val alike: Boolean = false, val refers: Pair<String, Int>? = null)

private fun trackBox(number: Int, track: Track, offsets: List<Int>): ByteArray {
    val pieces = track.chunks.flatten()
    val stsz = if (track.alike) ints(0, pieces.first().size, pieces.size) else ints(0, 0, pieces.size) + ints(*pieces.map { it.size }.toIntArray())
    // A run for every chunk that differs from the one before it.
    val runs = track.chunks.withIndex().filter { (i, chunk) -> i == 0 || track.chunks[i - 1].size != chunk.size }.map { (i, chunk) -> ints(i + 1, chunk.size, 1) }
    val where = if (track.wide) box("co64", ints(0, offsets.size), *offsets.map { ints(0, it) }.toTypedArray()) else box("stco", ints(0, offsets.size), ints(*offsets.toIntArray()))
    return box(
        "trak",
        box("tkhd", if (track.wide) ints(0x01000007, 0, TAKEN, 0, TAKEN, number, 0, 0, 99) else ints(7, TAKEN, TAKEN, number, 0, 99)),
        *listOfNotNull(track.refers?.let { (type, to) -> box("tref", box(type, ints(to))) }).toTypedArray(),
        box(
            "mdia", box("mdhd", ints(0, TAKEN, TAKEN, 1000, 99)), box("hdlr", ints(0, 0), track.handler.toByteArray(), ints(0, 0, 0)),
            box("minf", box("stbl", box("stsz", stsz), box("stsc", ints(0, runs.size), *runs.toTypedArray()), where)),
        ),
        box("udta", box("name", SAID[2].toByteArray())),
    )
}

/** A video as cameras write them, reduced to what counts here: the pictures and the sound are [seen] and [heard]. */
internal fun aVideo(seen: ByteArray, heard: ByteArray, moovFirst: Boolean = false, more: List<ByteArray> = emptyList()): ByteArray {
    fun of(text: String) = text.toByteArray()
    val tracks = listOf(
        Track("vide", listOf(listOf(seen)), refers = "tmcd" to 3),
        Track("soun", listOf(listOf(heard)), wide = true),
        Track("tmcd", listOf(listOf(ints(TAKEN))), alike = true),
        Track("meta", listOf(listOf(of(SAID[3]), of("")), listOf(of(SAID[4]))), wide = true),
        Track("text", listOf(listOf(of(SAID[5].take(6)), of(SAID[5].drop(6))))),
    )
    fun file(start: Int): ByteArray {
        var at = start
        val boxes = tracks.map { track -> track.chunks.map { chunk -> at.also { at += chunk.sumOf { it.size } } } }.mapIndexed { i, offsets -> trackBox(i + 1, tracks[i], offsets) }
        val moov = box(
            "moov", box("mvhd", ints(0, TAKEN, TAKEN, 1000, 99)), *boxes.toTypedArray(),
            box("udta", box("\u00a9xyz", of(SAID[0])), ints(0)), box("meta", of(SAID[1])), *more.toTypedArray(),
        )
        val mdat = box("mdat", *tracks.flatMap { it.chunks.flatten() }.toTypedArray())
        val head = box("ftyp", of("isom"), ints(0)) + box("uuid", of(SAID[6])) + box("free", of(SAID[8]))
        return head + (if (moovFirst) moov + mdat else mdat + moov) + box("sefd", of(SAID[7]))
    }
    // How long everything before the samples is doesn't depend on where they are.
    val start = file(0).indexOf(seen)
    return file(start)
}

internal fun ByteArray.indexOf(part: ByteArray): Int = (0..size - part.size).firstOrNull { from -> part.indices.all { this[from + it] == part[it] } } ?: -1

class VideoOriginTest {
    private val seen = Random(1).nextBytes(5_000)
    private val heard = Random(2).nextBytes(700)

    @Test
    fun nothingSaysWhereWhenAndWithWhatItWasTaken() {
        for (moovFirst in listOf(false, true)) {
            val before = aVideo(seen, heard, moovFirst)
            for (word in SAID) assertTrue(before.indexOf(word.toByteArray()) > 0, word)
            val after = before.copyOf()
            assertTrue(isMp4(after) && forgetOrigin(after))
            for (word in SAID) assertEquals(-1, after.indexOf(word.toByteArray()), word)
            assertEquals(-1, after.indexOf(ints(TAKEN)))
            // Everything else is where it was, so the tables still say where.
            assertEquals(before.size, after.size)
            for (kept in listOf(seen, heard)) assertEquals(before.indexOf(kept), after.indexOf(kept))
            for (one in listOf("mvhd", "tkhd", "stco", "co64")) assertTrue(after.indexOf(one.toByteArray()) > 0, one)
            // The reference to the clock's track went with it.
            assertEquals(-1, after.indexOf("tmcd".toByteArray()))
            assertEquals(2, (0 until after.size - 4).count { String(after, it, 4, Charsets.ISO_8859_1) == "trak" })

            val again = after.copyOf()
            assertTrue(forgetOrigin(again))
            assertContentEquals(after, again)
        }
    }

    @Test
    fun whatIsNotUnderstoodIsNotSaidToBeClean() {
        val video = aVideo(seen, heard)
        // Cut off, as by a phone that ran out of power, or with something behind the last box.
        assertFalse(forgetOrigin(video.copyOf(video.size / 2)))
        assertFalse(forgetOrigin(video + "GPS 48.2082 and more".toByteArray()))
        // Made of fragments, which list their samples elsewhere.
        assertFalse(forgetOrigin(aVideo(seen, heard, more = listOf(box("mvex")))))
        assertFalse(forgetOrigin(box("ftyp", ints(0, 0)) + box("moov", box("mvhd", ints(0, 0, 0)))))
        // A table that leads out of the media, or out of itself.
        val at = video.indexOf("GPS 48.2082 16.3738".toByteArray())
        val table = video.indexOf(ints(0, at))
        assertTrue(table > 0)
        assertFalse(forgetOrigin(video.copyOf().also { ints(0, video.size - 4).copyInto(it, table) }))
        assertFalse(forgetOrigin(video.copyOf().also { ints(-1, -1).copyInto(it, table) }))
        val count = video.indexOf("co64".toByteArray(), 2) + 8
        assertFalse(forgetOrigin(video.copyOf().also { ints(Int.MAX_VALUE).copyInto(it, count) }))
    }

    @Test
    fun aBrokenFileEndsInAnAnswer() {
        val video = aVideo(seen.copyOf(64), heard.copyOf(32))
        val random = Random(7)
        repeat(20_000) {
            val broken = video.copyOf()
            repeat(1 + random.nextInt(3)) { broken[random.nextInt(broken.size)] = random.nextInt().toByte() }
            forgetOrigin(broken)
        }
    }

    @Test
    fun onlyTheKindsThatCamerasWriteAreTouched() {
        assertTrue(isMp4(aVideo(seen, heard)))
        assertTrue(isMp4(box("wide") + box("mdat")))
        assertFalse(isMp4(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0, 0, 0, 0)))
        assertFalse(isMp4(ByteArray(3)))
    }
}

/** Where [part] is for the [time]th time. */
private fun ByteArray.indexOf(part: ByteArray, time: Int): Int = (0..size - part.size).filter { from -> part.indices.all { this[from + it] == part[it] } }[time - 1]
