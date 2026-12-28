package dev.kpui.examples.messenger

import io.github.jaredmdobson.concentus.OpusApplication
import io.github.jaredmdobson.concentus.OpusDecoder
import io.github.jaredmdobson.concentus.OpusEncoder
import io.github.jaredmdobson.concentus.OpusException
import io.github.jaredmdobson.concentus.OpusPacketInfo
import io.github.jaredmdobson.concentus.OpusSignal
import kotlin.math.abs

/**
 * Speech in Opus, as it is in an Ogg file (RFC 7845), the format of voice messages. Opus counts in
 * samples at 48 kHz whatever was recorded, and so does everything here.
 */
internal class OpusSound(
    val packets: List<ByteArray>,
    /** What the decoder needs to get going, and nobody hears. */
    val preSkip: Int,
    /** How long it is without [preSkip]. */
    val samples: Long,
    /** How much louder it is to be played, in 1/256 dB. */
    val gain: Int = 0,
) {
    val millis: Long get() = samples / PER_MILLI

    /** The Ogg file. */
    fun file(): ByteArray {
        val out = Bytes()
        var number = 0
        fun page(packets: List<ByteArray>, position: Long, flags: Int) {
            // A packet is cut into pieces of 255 bytes, and the first shorter one ends it.
            val pieces = Bytes()
            for (packet in packets) {
                repeat(packet.size / 255) { pieces.byte(255) }
                pieces.byte(packet.size % 255)
            }
            val from = out.size
            out.put(OGG)
            out.byte(0)
            out.byte(flags)
            out.number(position, 8)
            out.number(SERIAL, 4)
            out.number(number++.toLong(), 4)
            out.number(0, 4)
            out.byte(pieces.size)
            out.put(pieces.toByteArray())
            packets.forEach(out::put)
            out.setNumber(from + 22, checksum(out, from))
        }
        val head = Bytes().apply {
            put(HEAD)
            byte(1)
            byte(1)
            number(preSkip.toLong(), 2)
            number(RATE.toLong(), 4)
            number(gain.toLong(), 2)
            byte(0)
        }
        val tags = Bytes().apply {
            put(TAGS)
            // Who made it is nobody's business.
            number(0, 4)
            number(0, 4)
        }
        page(listOf(head.toByteArray()), 0, FIRST)
        page(listOf(tags.toByteArray()), 0, 0)
        var position = 0L
        val pages = packets.chunked(PER_PAGE)
        for ((i, some) in pages.withIndex()) {
            position += some.sumOf(::samplesIn)
            val last = i == pages.lastIndex
            page(some, if (last) preSkip + samples else position, if (last) LAST else 0)
        }
        return out.toByteArray()
    }

    /** Turns the packets back into sound, from [start] on, in samples. */
    inner class Reader(start: Long) {
        private val decoder = OpusDecoder(RATE, 1).also { it.gain = gain }
        private var next = 0
        private var skip: Long

        /** Where the next samples of [read] are. */
        var position = start.coerceIn(0, samples)
            private set

        init {
            // It needs a moment before it sounds right.
            var at = 0L
            val from = position + preSkip
            while (next < packets.size && at + samplesIn(packets[next]) <= from - ROLL) at += samplesIn(packets[next++])
            skip = from - at
        }

        /** Puts the next samples into [into], which has room for [MOST_IN_PACKET], and returns how many; 0 at the end. */
        fun read(into: ShortArray): Int {
            while (next < packets.size && position < samples) {
                val packet = packets[next++]
                val got = try {
                    decoder.decode(packet, 0, packet.size, into, 0, MOST_IN_PACKET, false)
                } catch (_: OpusException) {
                    0
                } catch (_: RuntimeException) {
                    // Anybody can send anything, and not all of it is caught in there.
                    0
                }
                val leave = minOf(skip, got.toLong()).toInt()
                skip -= leave
                val here = minOf(got - leave.toLong(), samples - position).toInt()
                if (here <= 0) continue
                into.copyInto(into, 0, leave, leave + here)
                position += here
                return here
            }
            return 0
        }
    }

    companion object {
        const val RATE = 48_000
        const val PER_MILLI = RATE / 1_000

        /** 120 ms. */
        const val MOST_IN_PACKET = 5_760

        /** 80 ms, as the RFC asks for after a jump. */
        private const val ROLL = 3_840L

        /** A second in a page. */
        private const val PER_PAGE = 50
        private const val SERIAL = 1L
        private const val FIRST = 2
        private const val LAST = 4
        private val OGG = "OggS".encodeToByteArray()
        private val HEAD = "OpusHead".encodeToByteArray()
        private val TAGS = "OpusTags".encodeToByteArray()

        private fun samplesIn(packet: ByteArray): Int =
            if (packet.isEmpty()) 0 else OpusPacketInfo.getNumSamples(packet, 0, packet.size, RATE).coerceIn(0, MOST_IN_PACKET)

        /** The sound in the Ogg file [bytes], or `null` where that is something else. */
        fun read(bytes: ByteArray): OpusSound? {
            val packets = ArrayList<ByteArray>()
            var end = 0L
            var serial = -1L
            var packet = Bytes()
            var at = 0
            // What comes after something broken is left out.
            while (at + 27 <= bytes.size && bytes.startsWith(OGG, at)) {
                val pieces = bytes[at + 26].toInt() and 0xFF
                var from = at + 27 + pieces
                if (from > bytes.size) break
                val stream = bytes.number(at + 14, 4)
                if (serial == -1L) serial = stream
                val mine = stream == serial
                for (i in 0 until pieces) {
                    val size = bytes[at + 27 + i].toInt() and 0xFF
                    if (from + size > bytes.size) break
                    if (mine) {
                        packet.put(bytes, from, size)
                        if (size < 255) {
                            packets += packet.toByteArray()
                            packet = Bytes()
                        }
                    }
                    from += size
                }
                val position = bytes.number(at + 6, 8)
                if (mine && position > 0) end = position
                at = from
            }
            val head = packets.firstOrNull() ?: return null
            // Other mappings are for more than two channels.
            if (head.size < 19 || !head.startsWith(HEAD, 0) || head[18].toInt() != 0) return null
            val sound = packets.drop(2)
            val preSkip = head.number(10, 2).toInt()
            val all = sound.sumOf { samplesIn(it).toLong() } - preSkip
            if (all <= 0) return null
            // The end says how much of the last packet counts.
            val samples = if (end - preSkip in 1..all) end - preSkip else all
            return OpusSound(sound, preSkip, samples, gain = head.number(16, 2).toShort().toInt())
        }

        private fun ByteArray.startsWith(what: ByteArray, at: Int): Boolean = at + what.size <= size && what.indices.all { this[at + it] == what[it] }

        private fun ByteArray.number(at: Int, size: Int): Long = (size - 1 downTo 0).fold(0L) { sum, i -> sum shl 8 or (this[at + i].toLong() and 0xFF) }

        // Ogg's own CRC-32: that of ZIP files, but from the highest bit down.
        private val SUMS = IntArray(256) { i -> (0 until 8).fold(i shl 24) { sum, _ -> if (sum < 0) sum shl 1 xor 0x04C11DB7 else sum shl 1 } }

        private fun checksum(of: Bytes, from: Int): Long {
            var sum = 0
            for (i in from until of.size) sum = sum shl 8 xor SUMS[(sum ushr 24) xor (of[i].toInt() and 0xFF)]
            return sum.toLong() and 0xFFFFFFFFL
        }
    }

    /** Bytes that grow. Numbers in Ogg have their lowest byte first. */
    private class Bytes {
        private var bytes = ByteArray(256)
        var size = 0
            private set

        operator fun get(at: Int): Byte = bytes[at]

        fun byte(value: Int) = put(byteArrayOf(value.toByte()))

        fun put(from: ByteArray) = put(from, 0, from.size)

        fun put(from: ByteArray, at: Int, count: Int) {
            if (size + count > bytes.size) bytes = bytes.copyOf(maxOf(bytes.size * 2, size + count))
            from.copyInto(bytes, size, at, at + count)
            size += count
        }

        fun number(value: Long, size: Int) = repeat(size) { byte((value ushr 8 * it).toInt()) }

        fun setNumber(at: Int, value: Long) = repeat(4) { bytes[at + it] = (value ushr 8 * it).toByte() }

        fun toByteArray(): ByteArray = bytes.copyOf(size)
    }
}

/** Makes an [OpusSound] of speech that comes in at [rate] samples a second, one of 8, 12, 16, 24 and 48 thousand. */
internal class OpusWriter(rate: Int) {
    private val encoder = OpusEncoder(rate, 1, OpusApplication.OPUS_APPLICATION_VOIP).apply {
        // What the proposal for voice messages asks for: a minute takes some 180 KB.
        bitrate = 24_000
        signalType = OpusSignal.OPUS_SIGNAL_VOICE
        complexity = 5
    }
    private val times = OpusSound.RATE / rate
    private val packets = ArrayList<ByteArray>()
    private val packet = ByteArray(1_275)

    /** So many samples [add] takes: 20 ms. */
    val frame = rate / 50

    fun add(samples: ShortArray) {
        val size = encoder.encode(samples, 0, frame, packet, 0, packet.size)
        packets += packet.copyOf(size)
    }

    fun end(): OpusSound {
        val samples = packets.size.toLong() * frame * times
        // The encoder is late by this much, and its last words are still in there.
        val late = encoder.lookahead
        repeat((late + frame - 1) / frame) { add(ShortArray(frame)) }
        return OpusSound(packets, late * times, samples)
    }
}

/** How loud the first [count] of these samples get, 0 to 1. */
internal fun ShortArray.peak(count: Int = size): Float {
    var most = 0
    for (i in 0 until count) most = maxOf(most, abs(this[i].toInt()))
    return most / 32_768f
}
