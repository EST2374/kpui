package dev.kpui

import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A panel that a finger drags and lets go of, on a spring; [render] says where it is. */
private class SpringView : View() {
    var target by state(0f)
    var held by state(false)
    var speed by state(0f)

    override fun render(): Element = div {
        div { size(10.px); bg(Color.Black); animate(target, Spring(320), held = held, velocity = speed) { ml(it.px) } }
    }
}

/** What a finger lets go of goes on at the finger's speed and never past its target (`docs/LOOK.md`). */
class SpringTest {
    private val second = 1_000_000_000L

    @AfterTest
    fun reset() {
        SystemAppearance.motion = MotionPreference.Full
    }

    private fun glide(from: Float, to: Float, velocity: Float, millis: Int = 200) =
        SpringGlide(from).apply { go(to, Spring(millis), velocity, 0L) }

    private fun near(expected: Float, actual: Float, by: Float, what: String = "") =
        assertTrue(abs(expected - actual) <= by, "$what expected $expected, was $actual")

    @Test
    fun itSetsOutAtTheSpeedItWasLetGoWith() {
        for (velocity in listOf(-900f, 0f, 300f, 1_000f, 20_000f)) {
            val glide = glide(0f, 100f, velocity)
            glide.step(second / 10_000)
            near(velocity, glide.value * 10_000f, abs(velocity) * 0.03f + 15f, "at $velocity a second:")
        }
    }

    @Test
    fun itNeverPassesItsTargetHoweverFastTheFingerWas() {
        for (velocity in listOf(0f, 500f, 5_000f, 50_000f, 1_000_000f)) for (from in listOf(-300f, -1f, 0.01f, 300f)) {
            val glide = glide(from, 0f, if (from > 0f) -velocity else velocity)
            var last = abs(from)
            var now = 0L
            while (glide.moving) {
                now += second / 120
                glide.step(now)
                assertTrue(glide.value * from >= 0f, "from $from at $velocity it swung over to ${glide.value}")
                assertTrue(abs(glide.value) <= last, "it only comes closer")
                last = abs(glide.value)
                assertTrue(now < second, "from $from at $velocity it does not arrive")
            }
            assertEquals(0f, glide.value)
        }
    }

    @Test
    fun fromRestItArrivesWithinItsDuration() {
        for (distance in listOf(1f, 800f)) {
            val glide = glide(0f, distance, 0f, millis = 240)
            glide.step(second * 200 / 1000)
            assertTrue(glide.moving)
            near(distance, glide.value, distance * 0.01f)
            glide.step(second * 241 / 1000)
            assertFalse(glide.moving)
            assertEquals(distance, glide.value)
        }
    }

    @Test
    fun aFingerThatMovedAwayTakesItFurtherAndItComesBack() {
        val glide = glide(50f, 0f, 400f)
        glide.step(second / 500)
        assertTrue(glide.value > 50f)
        glide.step(second / 2)
        assertEquals(0f, glide.value)
    }

    @Test
    fun itTakesTheSameWayAtEveryFrameRate() {
        fun at(frames: Int): Float {
            val glide = glide(0f, 100f, 700f)
            for (i in 1..frames) glide.step(second / 20 * i / frames)
            return glide.value
        }
        near(at(3), at(6), 0.01f)
        near(at(3), at(50), 0.01f)
    }

    @Test
    fun aNewTargetOnTheWayTurnsItRoundWithoutAJerk() {
        val glide = glide(0f, 100f, 0f)
        glide.step(second / 25)
        val value = glide.value
        val speed = glide.speed
        assertTrue(speed > 0f)
        glide.go(0f, Spring(200), glide.speed, second / 25)
        glide.step(second / 25 + second / 10_000)
        near(speed, (glide.value - value) * 10_000f, speed * 0.05f)
    }

    @Test
    fun whereItAlreadyIsASpeedMovesNothing() {
        val glide = glide(10f, 10f, 5_000f)
        assertFalse(glide.moving)
        glide.step(second)
        assertEquals(10f, glide.value)
    }

    @Test
    fun aSpringNeedsATime() {
        assertFailsWith<IllegalArgumentException> { Spring(0) }
        assertEquals(Spring(200), Spring(200))
    }

    // --- In a window ------------------------------------------------------------------------

    private val host = FakeHost()
    private val view = SpringView()
    private val window = Window(host, view)

    /** Where the panel is painted [millis] after the start, unrounded to within a device pixel. */
    private fun x(millis: Long): Float =
        window.draw(200f, 200f, 8f, millis * 1_000_000L).ops.filterIsInstance<DrawOp.Quad>().single().bounds.x

    private fun hold(at: Float, millis: Long): Float {
        view.held = true
        view.target = at
        return x(millis)
    }

    private fun letGo(to: Float, speed: Float) {
        view.held = false
        view.speed = speed
        view.target = to
    }

    @Test
    fun aPanelFollowsTheFingerAndGoesOnAtItsSpeed() {
        assertEquals(0f, x(0))
        assertEquals(20f, hold(20f, 16))
        assertEquals(30f, hold(30f, 32))
        letGo(to = 130f, speed = 625f)
        // The finger made 10 px in a frame. The panel does not stand still for the next one.
        val first = x(48)
        near(42f, first, 5f, "the frame after the finger lifted:")
        assertTrue(x(64) > first + 5f)
        assertEquals(130f, x(400))
    }

    @Test
    fun aPanelLetGoAfterARestCountsAFrameAtMost() {
        hold(20f, 16)
        // A finger that keeps still draws nothing for a second and then lifts.
        letGo(to = 120f, speed = 0f)
        assertTrue(x(1016) < 45f)
    }

    @Test
    fun theFingersSpeedCountsOnce() {
        hold(20f, 16)
        letGo(to = 0f, speed = -300f)
        x(32)
        assertEquals(0f, x(500))
        // Opened by a button later on, with the release's speed still in the view.
        view.target = 100f
        val opened = x(516)
        assertTrue(opened > 0f, "$opened: it sets out from rest, not backwards at the finger's speed")
        assertEquals(100f, x(900))
        // Turned round on its way it keeps its own speed.
        view.target = 0f
        x(916)
        val before = x(932)
        val step = before - x(948)
        view.target = 100f
        near(before - 2 * step, x(964), step * 0.6f, "it does not turn on the spot:")
    }

    @Test
    fun aPanelAsksForFramesOnlyWhileItMoves() {
        hold(20f, 16)
        letGo(to = 0f, speed = 0f)
        x(32)
        val asked = host.frames
        x(48)
        assertTrue(host.frames > asked)
        x(600)
        val arrived = host.frames
        x(616)
        assertEquals(arrived, host.frames)
    }

    @Test
    fun withoutMotionItIsThereAtOnce() {
        SystemAppearance.motion = MotionPreference.None
        hold(20f, 16)
        letGo(to = 100f, speed = 300f)
        assertEquals(100f, x(32))
    }

    @Test
    fun aGlideOfAFixedLengthGoesOnFromWhereASpringHadIt() {
        var springs = true
        val view = object : View() {
            var target by state(0f)
            override fun render(): Element = div {
                div {
                    size(10.px); bg(Color.Black)
                    if (springs) animate(target, Spring(200)) { ml(it.px) } else animate(target, 100) { ml(it.px) }
                }
            }
        }
        val window = Window(FakeHost(), view)
        fun x(millis: Long) = window.draw(200f, 200f, 8f, millis * 1_000_000L).ops.filterIsInstance<DrawOp.Quad>().single().bounds.x
        x(0)
        view.target = 100f
        x(16)
        val midway = x(48)
        assertTrue(midway > 0f && midway < 100f)
        springs = false
        view.target = 0f
        near(midway, x(56), 0.01f)
        assertEquals(0f, x(200))
        springs = true
        view.target = 50f
        assertTrue(x(216) < 25f)
        assertEquals(50f, x(600))
    }
}
