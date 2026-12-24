package dev.kpui

import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/** A value on a spring costs no memory per frame of its own: no more than one on a glide of a fixed length. */
class SpringAllocationTest {
    private class Page(private val springs: Boolean) : View() {
        var target by state(0f)

        override fun render(): Element = div {
            for (i in 0 until 50) div {
                size(10.px)
                // Slow enough that every measured frame is in the middle of it.
                if (springs) animate(target, SLOW) { ml(it.px) } else animate(target, 100_000) { ml(it.px) }
            }
        }
    }

    private fun allocatedBytes(): Long {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return bean.getThreadAllocatedBytes(Thread.currentThread().id)
    }

    /** What a frame in the middle of the motion allocates, the median of some. */
    private fun frameBytes(springs: Boolean): Long {
        val view = Page(springs)
        val window = Window(FakeHost(), view)
        var now = 1_000_000_000L
        fun frame() {
            now += 16_000_000L
            window.testNanos = now
            window.draw(300f, 300f, 1f, now)
        }
        frame()
        view.target = 10_000f
        val samples = LongArray(21)
        // The first rounds run in the interpreter, which allocates what the compiled code does not.
        repeat(20) {
            for (i in samples.indices) {
                val before = allocatedBytes()
                frame()
                samples[i] = allocatedBytes() - before
            }
        }
        window.dispose()
        samples.sort()
        return samples[samples.size / 2]
    }

    @Test
    fun aFrameOfASpringAllocatesNoMoreThanOneOfAGlide() {
        val glide = frameBytes(springs = false)
        val spring = frameBytes(springs = true)
        // Fifty of them move: one object each would show.
        assertTrue(spring <= glide + 400, "a frame of 50 springs allocated $spring bytes, one of 50 glides $glide")
        println("50 values moving: glides $glide, springs $spring bytes a frame")
    }

    private companion object {
        val SLOW = Spring(100_000)
    }
}
