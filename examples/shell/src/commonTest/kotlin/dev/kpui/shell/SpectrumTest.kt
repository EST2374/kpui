package dev.kpui.shell

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.*

/** What is heard as bars. */
class SpectrumTest {
    private val rate = 48_000

    /** A tone of [hertz], as loud as [loudness] of what samples can say, [from] samples into it. */
    private fun tone(hertz: Double, loudness: Double, from: Int = 0) = FloatArray(Spectrum.SIZE) { (loudness * sin(2 * PI * hertz * (from + it) / rate)).toFloat() }

    private val step = 1f / 30

    @Test
    fun aToneLiftsItsOwnBars() {
        val spectrum = Spectrum(rate)
        assertTrue(spectrum.silent)
        val heights = spectrum.heights(tone(1_000.0, 0.5), step)
        assertEquals(Spectrum.BARS, heights.size)
        // 45 Hz to 14 kHz in 32 steps that each are as many times wider: 1 kHz is in the eighteenth.
        assertEquals(17, heights.indices.maxBy { heights[it] })
        assertEquals(1f, heights[17])
        for (bar in heights.indices) if (bar < 13 || bar > 21) assertEquals(0f, heights[bar], "bar $bar")
        assertFalse(spectrum.silent)
        // A low and a high one are far apart, and the lowest bars are still each a note of their own.
        val two = Spectrum(rate).heights(FloatArray(Spectrum.SIZE) { tone(70.0, 0.4)[it] + tone(6_000.0, 0.4)[it] }, step).copyOf()
        // The high one counts for more: music has less up there, see Spectrum's lifts.
        assertTrue(two[1] > 0.3f && two[27] == 1f, two.toList().toString())
        assertEquals(0f, two[10])
        assertEquals(0f, two[4])
    }

    @Test
    fun quietMusicMovesAsLoudMusicDoesAndHissDoesNot() {
        for (loudness in listOf(1.0, 0.5, 0.02)) assertEquals(1f, Spectrum(rate).heights(tone(440.0, loudness), step).max(), "as loud as $loudness")
        val hiss = Spectrum(rate)
        assertEquals(0f, hiss.heights(tone(440.0, 0.00001), step).max())
        assertTrue(hiss.silent)
        assertEquals(0f, hiss.heights(FloatArray(Spectrum.SIZE), step).max())
        // After something loud a part that is quieter is lower at first, and comes up in a few seconds.
        val spectrum = Spectrum(rate)
        spectrum.heights(tone(440.0, 0.5), step)
        // So long after it that the bar came down by itself.
        val quieter = spectrum.heights(tone(440.0, 0.05), 1f).max()
        assertTrue(quieter in 0.3f..0.6f, "$quieter")
        var later = 0f
        repeat(300) { later = spectrum.heights(tone(440.0, 0.05, from = it * 1600), step).max() }
        assertEquals(1f, later)
    }

    @Test
    fun aBarRisesAtOnceAndFallsSlowly() {
        val spectrum = Spectrum(rate)
        assertEquals(1f, spectrum.heights(tone(2_000.0, 0.3), step).max())
        val nothing = FloatArray(Spectrum.SIZE)
        var before = 1f
        var steps = 0
        while (!spectrum.silent) {
            val now = spectrum.heights(nothing, step).max()
            assertTrue(now < before && before - now < 0.07f, "$before to $now")
            before = now
            steps++
        }
        // Half a second and a bit.
        assertTrue(steps in 15..20, "$steps")
        assertFailsWith<IllegalArgumentException> { spectrum.heights(FloatArray(100), step) }
    }
}
