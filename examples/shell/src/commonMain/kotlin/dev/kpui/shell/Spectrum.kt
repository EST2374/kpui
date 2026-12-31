package dev.kpui.shell

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * What is heard as the heights of a row of bars, the low sounds first: each bar is a band of
 * frequencies, and the bands grow as hearing does, each as many times wider than the one before.
 *
 * How loud something is played says little about how it looks: the loudest band of the last
 * seconds reaches the top and what is [RANGE] decibels below it shows nothing, so quiet music
 * moves as much as loud music does, and the noise of a silent input not at all. A bar rises at
 * once and falls slowly, as such rows do everywhere.
 *
 * One object is for one stream: it keeps its arrays, and [heights] gives the same one each time.
 *
 * @param rate samples in a second.
 * @param bars how many bars there are.
 */
internal class Spectrum(private val rate: Int, val bars: Int = BARS) {
    private val window = FloatArray(SIZE) { (0.5 - 0.5 * cos(2 * PI * it / (SIZE - 1))).toFloat() }
    private val cosines = FloatArray(SIZE / 2) { cos(2 * PI * it / SIZE).toFloat() }
    private val sines = FloatArray(SIZE / 2) { sin(2 * PI * it / SIZE).toFloat() }
    private val reversed = IntArray(SIZE).also { for (i in 0 until SIZE) it[i] = (it[i shr 1] shr 1) or (if (i and 1 == 1) SIZE shr 1 else 0) }
    private val real = FloatArray(SIZE)
    private val imaginary = FloatArray(SIZE)

    /** The first part of the transform that belongs to each bar, and after the last one. */
    private val starts = IntArray(bars + 1)

    /** What is added to each bar's decibels: music has less in its high bands than in its low ones. */
    private val lifts = FloatArray(bars)
    private val loud = FloatArray(bars)
    private val shown = FloatArray(bars)
    private var top = QUIETEST_TOP

    init {
        val width = rate.toDouble() / SIZE
        val highest = minOf(HIGHEST, rate * 0.45)
        var before = 0
        for (bar in 0..bars) {
            val frequency = LOWEST * (highest / LOWEST).pow(bar.toDouble() / bars)
            // Down there a band is narrower than one part of the transform: each bar still gets a part of its own.
            before = max(before + 1, (frequency / width).roundToInt()).coerceAtMost(SIZE / 2 - (bars - bar))
            starts[bar] = before
        }
        for (bar in 0 until bars) lifts[bar] = (LIFT * log2((starts[bar] + starts[bar + 1]) / 2.0 * width / LOWEST)).toFloat().coerceAtLeast(0f)
    }

    /** Nothing shows: every bar is down. */
    var silent = true
        private set

    /**
     * The bars after the [SIZE] newest [samples], each from -1 to 1 and the oldest first, which came
     * [seconds] after those of the call before. Each height is from 0 to 1.
     */
    fun heights(samples: FloatArray, seconds: Float): FloatArray {
        require(samples.size == SIZE) { "A spectrum takes $SIZE samples at a time, not ${samples.size}" }
        for (i in 0 until SIZE) { real[reversed[i]] = samples[i] * window[i]; imaginary[reversed[i]] = 0f }
        transform()
        var loudest = SILENCE
        for (bar in 0 until bars) {
            var power = 0f
            for (i in starts[bar] until starts[bar + 1]) power += real[i] * real[i] + imaginary[i] * imaginary[i]
            // A sine as loud as the samples can say is 0 dB here.
            val decibels = if (power <= 0f) SILENCE else 10f * log10(power / FULL) + lifts[bar]
            loud[bar] = decibels
            if (decibels > loudest) loudest = decibels
        }
        top = max(max(loudest, top - TOP_FALLS * seconds), QUIETEST_TOP)
        var any = false
        for (bar in 0 until bars) {
            val now = ((loud[bar] - (top - RANGE)) / RANGE).coerceIn(0f, 1f)
            val before = shown[bar] - FALLS * seconds
            shown[bar] = if (now >= before) now else if (before < SHOWS_NOTHING) 0f else before
            if (shown[bar] > 0f) any = true
        }
        silent = !any
        return shown
    }

    /** Fourier's transform of [real] and [imaginary], whose numbers are in the order [reversed] put them in. */
    private fun transform() {
        var half = 1
        while (half < SIZE) {
            val step = SIZE / (half * 2)
            var from = 0
            while (from < SIZE) {
                for (k in 0 until half) {
                    val c = cosines[k * step]
                    val s = -sines[k * step]
                    val a = from + k
                    val b = a + half
                    val re = real[b] * c - imaginary[b] * s
                    val im = real[b] * s + imaginary[b] * c
                    real[b] = real[a] - re; imaginary[b] = imaginary[a] - im
                    real[a] += re; imaginary[a] += im
                }
                from += half * 2
            }
            half *= 2
        }
    }

    companion object {
        /** Samples in one look at the sound: 43 ms at 48 kHz, short enough to follow a beat and long enough to tell the low notes apart. */
        const val SIZE = 2048
        const val BARS = 32

        /** The bands are between these, in hertz: below there is little in music and less in what plays it, above nearly nothing. */
        private const val LOWEST = 45.0
        private const val HIGHEST = 14_000.0

        /** Decibels added for each octave above [LOWEST]. */
        private const val LIFT = 3.0

        /** What a sine of full loudness gives in the sum of a band: the window halves it, and the transform has it in two halves. */
        private const val FULL = (SIZE / 4f) * (SIZE / 4f)
        private const val SILENCE = -200f

        /** Decibels between a bar at its top and one that shows nothing. */
        const val RANGE = 36f

        /** The top never is below this, or the hiss of an input nobody plays into would dance. */
        private const val QUIETEST_TOP = -45f

        /** Decibels in a second by which the top comes down after something loud. */
        private const val TOP_FALLS = 2f

        /** A bar comes down from the top in a bit more than half a second. */
        private const val FALLS = 1.8f
        private const val SHOWS_NOTHING = 0.004f
    }
}
