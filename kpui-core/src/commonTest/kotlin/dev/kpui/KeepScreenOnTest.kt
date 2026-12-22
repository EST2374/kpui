package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [Div.keepScreenOn]: the screen stays on while an element that asks for it is shown. */
class KeepScreenOnTest {
    private class Journey : View() {
        var going by state(false)
        var hidden by state(false)

        override fun render(): Element = div {
            col()
            text("Route")
            if (going) div {
                keepScreenOn()
                if (hidden) hidden()
                text("Next stop")
            }
        }
    }

    /** A view that never changes, around one that does, so that its picture is kept. */
    private class Screen(val journey: Journey, val clock: Clock) : View() {
        override fun render(): Element = div { col(); child(journey); child(clock) }
    }

    private class Clock : View() {
        var time by state(0)
        override fun render(): Element = text("$time")
    }

    @Test
    fun theScreenStaysOnWhileTheElementIsShownAndGoesWhenItGoes() {
        val host = FakeHost()
        val journey = Journey()
        val window = Window(host, journey)
        window.draw(200f, 200f)
        assertFalse(window.keepsScreenOn)
        assertEquals(0, host.screenOnReports, "nothing to say until something asks")
        journey.going = true
        window.draw(200f, 200f)
        assertTrue(host.screenOn)
        assertTrue(window.keepsScreenOn)
        window.draw(200f, 200f)
        assertEquals(1, host.screenOnReports, "said once, not in every frame")
        journey.hidden = true
        window.draw(200f, 200f)
        assertFalse(host.screenOn, "a hidden element lets the screen go dark")
        journey.hidden = false
        window.draw(200f, 200f)
        assertTrue(host.screenOn)
        journey.going = false
        window.draw(200f, 200f)
        assertFalse(host.screenOn)
        assertEquals(4, host.screenOnReports)
    }

    @Test
    fun aViewKeptFromTheLastFrameStillHoldsTheScreen() {
        val host = FakeHost()
        val journey = Journey().apply { going = true }
        val clock = Clock()
        val window = Window(host, Screen(journey, clock))
        window.draw(200f, 200f)
        assertTrue(host.screenOn)
        // Only the clock renders again; the journey's elements and hitboxes come from its cache.
        clock.time = 1
        window.draw(200f, 200f)
        assertTrue(host.screenOn)
        assertEquals(1, host.screenOnReports)
    }
}
