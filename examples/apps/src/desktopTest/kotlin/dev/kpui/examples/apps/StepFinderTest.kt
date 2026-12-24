package dev.kpui.examples.apps

import dev.kpui.examples.apps.steps.StepFinder
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The steps found in made-up accelerometer samples, 50 a second as the phone is asked for. */
class StepFinderTest {
    private val finder = StepFinder()
    private val random = Random(7)
    private var at = 1_000L

    // A phone upright in a pocket: gravity along y, and the push of each step on top of it.
    private fun feed(millis: Long, noise: Double = 0.1, push: (Double) -> Double): Int {
        var found = 0
        val end = at + millis
        val begin = at
        while (at < end) {
            val t = (at - begin) / 1000.0
            fun shake() = random.nextGaussian() * noise
            found += finder.add(at, shake().toFloat(), (9.81 + push(t) + shake()).toFloat(), shake().toFloat())
            at += 20
        }
        return found
    }

    private fun walk(steps: Int, perSecond: Double, strength: Double): Int {
        // A sine and its half: one leg pushes a phone in the pocket harder than the other.
        val found = feed((steps / perSecond * 1000).toLong()) {
            strength * (sin(2 * PI * perSecond * it) + 0.3 * sin(PI * perSecond * it))
        }
        return found + feed(3_000) { 0.0 }
    }

    private fun assertAbout(steps: Int, found: Int) =
        assertTrue(found in steps - maxOf(2, steps / 20)..steps + maxOf(2, steps / 20), "$found of $steps")

    @Test
    fun aWalkCountsAtAnyPace() {
        feed(3_000) { 0.0 }
        assertAbout(100, walk(100, 1.8, 2.0))
        assertAbout(100, walk(100, 1.1, 1.0))
        assertAbout(100, walk(100, 2.8, 6.0))
    }

    @Test
    fun aShortWalkThroughARoomCounts() {
        feed(3_000) { 0.0 }
        assertAbout(10, walk(10, 1.4, 1.2))
    }

    @Test
    fun whoStopsAndWalksOnIsBelievedSooner() {
        feed(3_000) { 0.0 }
        assertAbout(20, walk(20, 1.6, 1.5))
        val step = { t: Double -> 1.5 * sin(2 * PI * 1.6 * t) }
        assertTrue(feed(3_300, push = step) >= StepFinder.SURE_AGAIN_AFTER, "within five steps")
        feed(30_000) { 0.0 }
        assertEquals(0, feed(3_300, push = step), "another walk, later")
    }

    @Test
    fun whatIsNoWalkDoesNotCount() {
        assertEquals(0, feed(60_000) { 0.0 }, "lying on the table")
        assertEquals(0, feed(60_000, noise = 0.3) { 0.0 }, "in a car")
        assertEquals(0, feed(30_000) { if (it % 9 < 0.4) 5.0 else 0.0 }, "picked up now and then")
        assertEquals(0, feed(20_000) { 3 * sin(2 * PI * 7 * it) }, "shaking")
        assertEquals(0, feed(60_000) { 4 * sin(2 * PI * 0.25 * it) }, "turned about")
    }

    @Test
    fun aGapInTheSamplesBeginsAnew() {
        feed(3_000) { 0.0 }
        val step = { t: Double -> 2 * sin(2 * PI * 1.8 * t) }
        assertAbout(5, feed(5 * 556L, push = step) + 5)
        at += 20_000
        assertEquals(0, feed(4 * 556L, push = step))
    }

    @Test
    fun itSaysWhenTheStepsWere() {
        feed(3_000) { 0.0 }
        val began = at
        var sure = 0
        while (sure == 0) {
            sure = finder.add(at, 0f, (9.81 + 2 * sin(2 * PI * 2 * (at - began) / 1000.0)).toFloat(), 0f)
            at += 20
        }
        assertEquals(StepFinder.SURE_AFTER, sure)
        assertTrue(finder.from in began..began + 700, "from ${finder.from - began}")
        assertTrue(finder.to in began + 2_500..at, "to ${finder.to - began}")
    }
}
