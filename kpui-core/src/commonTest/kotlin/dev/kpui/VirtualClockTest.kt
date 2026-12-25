package dev.kpui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.yield

class VirtualClockTest {
    private class Early : Entity() {
        var loaded by state(false)
        var ticks by state(0)

        init {
            launch { loaded = true }
        }

        fun tick() = launch {
            while (true) {
                delay(1_000)
                ticks++
            }
        }
    }

    @Test
    fun aModelThatLaunchesInItsInitRunsOnTheClockOfTheTest() = kpuiTest { clock ->
        val model = Early()
        assertFalse(model.loaded, "nothing runs by itself")
        clock.runCurrent()
        assertTrue(model.loaded)
        model.tick()
        clock.advance(3_500)
        assertEquals(3, model.ticks)
        model.release()
        clock.advance(3_000)
        assertEquals(3, model.ticks)
    }

    @Test
    fun anEntityLaunchesOnTheDispatcherOfTheMoment() {
        val first = VirtualClock()
        val second = VirtualClock()
        lateinit var model: Early
        kpuiTest(first) { model = Early() }
        kpuiTest(second) {
            // As when a window brings its clock after the model was made.
            model.tick()
            second.advance(1_000)
            assertEquals(1, model.ticks)
            first.runCurrent()
            assertTrue(model.loaded)
        }
        model.release()
    }

    @Test
    fun theDispatcherIsAsBeforeAfterATest() {
        val before = Kpui.hostDispatcher
        val outer = VirtualClock()
        kpuiTest(outer) {
            assertSame(outer, Kpui.uiDispatcher)
            assertFailsWith<IllegalStateException> { kpuiTest { error("the test fails") } }
            assertSame(outer, Kpui.uiDispatcher)
            assertSame(outer, VirtualClock.current)
        }
        assertSame(before, Kpui.hostDispatcher)
        assertNull(VirtualClock.current)
    }

    private class Slices : Entity() {
        var done = 0
        fun start() = launch {
            repeat(3) {
                done++
                yield()
            }
        }
    }

    @Test
    fun workInSlicesRunsOneTurnAtATime() = kpuiTest { clock ->
        val work = Slices()
        assertFalse(clock.runOne())
        work.start()
        assertTrue(clock.runOne())
        assertEquals(1, work.done)
        assertTrue(clock.runOne())
        assertEquals(2, work.done)
        clock.runCurrent()
        assertEquals(3, work.done)
        assertFalse(clock.runOne())
    }
}
