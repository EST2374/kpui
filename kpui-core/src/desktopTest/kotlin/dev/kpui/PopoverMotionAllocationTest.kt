package dev.kpui

import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A popover's way in and out costs no memory per frame (`docs/LOOK.md`, "Cheap"): a frame in
 * the middle of either allocates no more than the same frame without motion.
 */
class PopoverMotionAllocationTest {
    private class Page(private val motion: PopoverMotion) : View() {
        var open by state(false)

        override fun render(): Element = div {
            sizeFull()
            div {
                w(60.px); h(20.px)
                popover(open, onClose = {}) {
                    w(120.px); bg(rgb(0x00AA00))
                    for (i in 0 until 6) div { h(16.px); onClick {}; text("Item $i") }
                }.motion(motion)
            }
        }
    }

    private fun allocatedBytes(): Long {
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        return bean.getThreadAllocatedBytes(Thread.currentThread().id)
    }

    @Test
    fun aFrameInTheMiddleOfTheMotionAllocatesNoMoreThanOneAtRest() {
        // Slow enough that every measured frame is in the middle of it.
        val view = Page(PopoverMotion.shift(100_000, 100_000, 6f))
        val window = Window(FakeHost(), view)
        var now = 1_000_000_000L

        fun frame() {
            now += 16_000_000L
            window.testNanos = now
            window.draw(300f, 300f, 1f, now)
        }

        /** What a frame allocates now, the median of some. */
        fun measure(): Long {
            val samples = LongArray(21)
            for (i in samples.indices) {
                val before = allocatedBytes()
                frame()
                samples[i] = allocatedBytes() - before
            }
            samples.sort()
            return samples[samples.size / 2]
        }

        var closed = 0L
        var entering = 0L
        var resting = 0L
        var leaving = 0L
        // More than once: the first rounds run in the interpreter, which allocates what the
        // compiled code does not.
        repeat(4) {
            closed = measure()
            view.open = true
            frame(); frame()
            entering = measure()
            now += 200_000_000_000L
            frame(); frame()
            resting = measure()
            view.open = false
            frame(); frame()
            leaving = measure()
            now += 200_000_000_000L
            frame(); frame()
        }
        window.dispose()
        assertTrue(entering <= resting, "a frame on the way in allocated $entering bytes, one at rest $resting")
        assertTrue(leaving <= closed, "a frame on the way out allocated $leaving bytes, one with nothing open $closed")
        println("popover frames: closed $closed, entering $entering, resting $resting, leaving $leaving bytes")
    }
}
