package dev.kpui.examples.apps.gallery

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Makes sound play [speed] times as fast without making voices higher or lower: a player only
 * has it for listening, and a saved video needs the samples themselves. The sound is taken in
 * pieces of some 40 ms that overlap by a half; each is laid where the new speed wants it, moved
 * by a few milliseconds to where its waves run on from the piece before (WSOLA, "waveform
 * similarity overlap-add"), and faded over into it.
 *
 * Give it interleaved 16 bit samples of [channels] channels with [feed], in pieces of any size,
 * and call [end] after the last; what is ready goes to [out], which must not keep the array.
 */
class Tempo(private val channels: Int, rate: Int, private val speed: Float, private val out: (ShortArray, Int) -> Unit) {
    // In frames, a frame being one sample of every channel.
    private val half = max(16, rate / 50)
    private val reach = max(4, rate / 130)

    // The steps the best place is searched in, first coarse and then to the frame.
    private val coarse = max(1, rate / 6000)

    private var waiting = ShortArray(0)
    private var frames = 0

    // Where in the whole sound [waiting] begins, and where the next piece should be taken from.
    private var start = 0L
    private var next = 0.0

    // The second half of the piece before, which the next one is faded into.
    private val tail = ShortArray(half * channels)
    private var hasTail = false
    private val made = ShortArray(half * channels)

    fun feed(samples: ShortArray, count: Int = samples.size) {
        val held = frames * channels
        if (waiting.size < held + count) waiting = waiting.copyOf(max(held + count, waiting.size * 2))
        samples.copyInto(waiting, held, 0, count)
        frames += count / channels
        while (next.toLong() - start + reach + 2 * half <= frames) piece()
        drop()
    }

    /** The sound is over: what is left of it, faded out. */
    fun end() {
        // Silence after it, so that the last pieces have something to be searched in.
        val last = start + frames
        val silence = ShortArray((reach + 2 * half) * channels)
        val held = frames * channels
        waiting = waiting.copyOf(max(waiting.size, held + silence.size))
        silence.copyInto(waiting, held)
        frames += reach + 2 * half
        while (next < last && next.toLong() - start + reach + 2 * half <= frames) piece()
        if (hasTail) out(tail, tail.size)
        hasTail = false
        frames = 0
    }

    private fun piece() {
        val wanted = (next.toLong() - start).toInt()
        val at = if (hasTail) best(wanted) else wanted
        val from = at * channels
        if (hasTail) {
            for (i in 0 until half) {
                // Two halves of a raised cosine would add up the same way; for halves as alike as these a straight fade does.
                val share = (i + 0.5f) / half
                for (c in 0 until channels) {
                    val k = i * channels + c
                    made[k] = (tail[k] * (1f - share) + waiting[from + k] * share).roundToInt().toShort()
                }
            }
        } else {
            waiting.copyInto(made, 0, from, from + made.size)
        }
        out(made, made.size)
        waiting.copyInto(tail, 0, from + made.size, from + 2 * made.size)
        hasTail = true
        next += half * speed.toDouble()
    }

    // The place near [wanted] whose sound is most like what followed the piece before.
    private fun best(wanted: Int): Int {
        val lowest = max(0, wanted - reach)
        val highest = wanted + reach
        var place = wanted.coerceIn(lowest, highest)
        var most = likeness(place, coarse)
        var at = lowest
        while (at <= highest) {
            val like = likeness(at, coarse)
            if (like > most) {
                most = like
                place = at
            }
            at += coarse
        }
        if (coarse == 1) return place
        val middle = place
        for (near in max(lowest, middle - coarse + 1)..min(highest, middle + coarse - 1)) {
            val like = likeness(near, coarse)
            if (like > most) {
                most = like
                place = near
            }
        }
        return place
    }

    // How well the first channel's waves from [at] on run together with the tail's, −1 to 1.
    private fun likeness(at: Int, step: Int): Float {
        var together = 0f
        var alone = 1f
        var tailAlone = 1f
        var i = 0
        while (i < half) {
            val a = waiting[(at + i) * channels].toFloat()
            val b = tail[i * channels].toFloat()
            together += a * b
            alone += a * a
            tailAlone += b * b
            i += step
        }
        return together / kotlin.math.sqrt(alone * tailAlone)
    }

    // Forgets what no later piece can come from.
    private fun drop() {
        val gone = min(frames.toLong(), next.toLong() - reach - start).toInt()
        if (gone <= 0) return
        waiting.copyInto(waiting, 0, gone * channels, frames * channels)
        frames -= gone
        start += gone
    }
}
