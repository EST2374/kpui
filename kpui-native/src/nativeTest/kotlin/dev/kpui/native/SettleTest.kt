package dev.kpui.native

import dev.kpui.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.posix.usleep

class SettleTest {
    private class Reader : Entity() {
        var text by state("Reading")

        init {
            launch { text = withContext(Dispatchers.Default) { usleep(30_000u); "Read" } }
        }
    }

    private class Slides(private val reader: Reader) : View() {
        var open by state(false)
        override fun render() = div {
            col(); size(200.px)
            text(reader.text)
            div {
                id("box"); absolute(); size(20.px); onClick { open = !open }
                animate(if (open) 100f else 0f, durationMillis = 300) { left(it.px) }
            }
        }
    }

    @Test
    fun aNativeWindowSettlesOnceTheOtherThreadAndTheMotionAreDone() = kpuiTest { clock ->
        val reader = Reader()
        val window = HeadlessWindow(200, 200) { Slides(reader) }
        window.settle()
        assertTrue(window.shows("Read"))
        window.click("box")
        window.settle()
        assertEquals(100f, window.boundsOf("box").left)
        assertEquals(clock.nowMillis, window.timeNanos / 1_000_000L)
        window.dispose()
    }
}
