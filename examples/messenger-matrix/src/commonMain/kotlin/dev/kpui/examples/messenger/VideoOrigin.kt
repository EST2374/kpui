package dev.kpui.examples.messenger

/** Whether [bytes] are a video as phones and cameras write them: MP4, QuickTime or 3GP, which are built alike. */
internal fun isMp4(bytes: ByteArray): Boolean = bytes.size >= 8 && Boxes(bytes).type(0) in FIRST

/**
 * Takes out of [video] ([isMp4]) where, when and with what it was taken, in place: the array itself
 * changes. Returns `false` when the file is built in a way this does not know, and then it may
 * still say so.
 *
 * Such a file is made of boxes, and its tables say at which byte each picture and each piece of
 * sound is. So nothing moves: what has to go is filled with zeros and called `free`, as unused
 * room is. Pictures and sound stay the same to the byte. Only what a player is known to need is
 * kept, as every maker has boxes of its own for the rest. Tracks go as well unless they are
 * pictures or sound: action cameras write the place into one of their own, and drones into
 * subtitles.
 */
internal fun forgetOrigin(video: ByteArray): Boolean = try {
    Boxes(video).forgetOrigin()
    true
} catch (_: UnknownVideo) {
    false
}

private class UnknownVideo : Exception()

/** One box of a file: it begins at [start], what is in it at [body], and it ends before [end]. */
private class Box(val type: String, val start: Int, val body: Int, val end: Int)

private class Boxes(private val bytes: ByteArray) {
    fun forgetOrigin() {
        val all = boxes(0, bytes.size)
        val media = all.filter { it.type == "mdat" }
        val movie = all.singleOrNull { it.type == "moov" } ?: throw UnknownVideo()
        val parts = boxes(movie.body, movie.end)
        val (kept, others) = parts.filter { it.type == "trak" }.partition { handler(it) in SEEN_OR_HEARD }
        if (kept.isEmpty()) throw UnknownVideo()
        // In a file made of fragments the samples are listed elsewhere.
        if (others.isNotEmpty() && parts.any { it.type == "mvex" }) throw UnknownVideo()

        for (track in others) emptySamples(track, media)
        val gone = others.map { number(it) }.toSet()
        for (track in kept) {
            val inside = boxes(track.body, track.end)
            for (box in inside) when (box.type) {
                "tkhd" -> forgetTimes(box)
                "mdia" -> for (one in boxes(box.body, box.end)) if (one.type == "mdhd") forgetTimes(one) else if (one.type !in IN_MEDIA) empty(one)
                "tref" -> for (one in boxes(box.body, box.end)) if ((one.body..one.end - 4 step 4).all { int(it) in gone }) empty(one)
                !in IN_TRACK -> empty(box)
            }
        }
        for (box in parts) if (box.type == "mvhd") forgetTimes(box) else if (box in others || box.type !in IN_MOVIE) empty(box)
        for (box in all) if (box.type !in IN_FILE) empty(box)
    }

    fun type(start: Int): String = buildString { for (i in start + 4 until start + 8) append((bytes[i].toInt() and 0xff).toChar()) }

    /** The boxes that fill what is between [from] and [to]. */
    private fun boxes(from: Int, to: Int): List<Box> = buildList {
        var at = from
        while (to - at >= 8) {
            val short = uint(at)
            val head = if (short == 1L) 16 else 8
            if (to - at < head) throw UnknownVideo()
            // 0 stands for all that is left, which only the last box of a file may say.
            val size = if (short == 1L) long(at + 8) else if (short == 0L && to == bytes.size) (to - at).toLong() else short
            if (size < head || size > to - at) throw UnknownVideo()
            add(Box(type(at), at, at + head, at + size.toInt()))
            at += size.toInt()
        }
        // Less than a box: some writers end a list with a zero.
        bytes.fill(0, at, to)
    }

    private fun Box.child(type: String): Box = boxes(body, end).firstOrNull { it.type == type } ?: throw UnknownVideo()

    /** What kind of track [track] is, such as `vide` and `soun`. */
    private fun handler(track: Box): String = type(at(track.child("mdia").child("hdlr"), 4, 8))

    private fun number(track: Box): Int = track.child("tkhd").let { int(at(it, if (version(it) == 1) 20 else 12, 4)) }

    private fun empty(box: Box) {
        "free".forEachIndexed { i, letter -> bytes[box.start + 4 + i] = letter.code.toByte() }
        bytes.fill(0, box.body, box.end)
    }

    /** When it was made and changed stands first in the heads of a movie, a track and its media. */
    private fun forgetTimes(head: Box) {
        val size = if (version(head) == 1) 16 else 8
        val from = at(head, 4, size)
        bytes.fill(0, from, from + size)
    }

    private fun version(box: Box): Int = bytes[at(box, 0, 4)].toInt()

    /** Fills what [track] has in the [media] of the file with zeros. */
    private fun emptySamples(track: Box, media: List<Box>) {
        val tables = track.child("mdia").child("minf").child("stbl")
        val table = boxes(tables.body, tables.end)
        fun part(type: String): Box? = table.firstOrNull { it.type == type }
        val sizes = part("stsz") ?: throw UnknownVideo()
        val alike = uint(at(sizes, 4, 4))
        val samples = uint(at(sizes, 8, 4))
        if (alike == 0L) at(sizes, 12, samples * 4)
        val wide = part("co64")
        val chunks = wide ?: part("stco") ?: throw UnknownVideo()
        val chunkCount = uint(at(chunks, 4, 4))
        val offsets = at(chunks, 8, chunkCount * if (wide != null) 8 else 4)
        val runs = part("stsc") ?: throw UnknownVideo()
        val runCount = uint(at(runs, 4, 4)).toInt()
        val run = at(runs, 8, runCount * 12L)

        var sample = 0L
        var now = -1
        for (chunk in 0 until chunkCount.toInt()) {
            while (now + 1 < runCount && uint(run + (now + 1) * 12) <= chunk + 1L) now++
            if (now < 0) throw UnknownVideo()
            val count = minOf(uint(run + now * 12 + 4), samples - sample)
            var size = alike * count
            if (alike == 0L) for (i in sample until sample + count) size += uint(sizes.body + 12 + i.toInt() * 4)
            sample += count
            val from = if (wide != null) long(offsets + chunk * 8) else uint(offsets + chunk * 4)
            if (size == 0L) continue
            if (media.none { from >= it.body && size <= it.end - from }) throw UnknownVideo()
            bytes.fill(0, from.toInt(), (from + size).toInt())
        }
        if (sample < samples) throw UnknownVideo()
    }

    /** Where in [box] what is [offset] bytes into it stands, once it is known to have [size] bytes there. */
    private fun at(box: Box, offset: Int, size: Long): Int {
        if (offset + size > box.end - box.body) throw UnknownVideo()
        return box.body + offset
    }

    private fun at(box: Box, offset: Int, size: Int): Int = at(box, offset, size.toLong())

    private fun int(at: Int): Int = (0..3).fold(0) { sum, i -> (sum shl 8) or (bytes[at + i].toInt() and 0xff) }

    private fun uint(at: Int): Long = int(at).toLong() and 0xffffffffL

    private fun long(at: Int): Long = (uint(at) shl 32) or uint(at + 4)
}

/** What such a file can begin with; the old ones have no `ftyp`. */
private val FIRST = setOf("ftyp", "moov", "mdat", "wide", "free", "skip", "pnot")

private val SEEN_OR_HEARD = setOf("vide", "soun")

// What a player needs. Not `free` and `skip`: programs leave what they took out there.
private val IN_FILE = setOf("ftyp", "styp", "moov", "mdat", "moof", "mfra", "sidx", "ssix", "wide", "pdin")
private val IN_MOVIE = setOf("mvhd", "trak", "mvex", "iods")
private val IN_TRACK = setOf("tkhd", "mdia", "edts", "tref", "trgr", "tapt")
private val IN_MEDIA = setOf("mdhd", "hdlr", "minf", "elng")
