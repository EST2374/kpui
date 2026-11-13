package dev.kpui

import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class Counter : Entity() {
    var value by state(0)
}

/** Shows two models: one of its own and one it shares with other views. */
private class CounterView(val own: Counter, val shared: Counter) : View() {
    var renders = 0

    override fun render(): Element {
        renders++
        return div { text("own ${own.value} shared ${shared.value}") }
    }
}

/**
 * What the common tests cannot do without threads: state changed off the UI thread, and windows
 * that are drawn on threads of their own, as headless windows in a server or in parallel tests
 * are.
 */
class ThreadingTest {
    private fun Scene.texts() = ops.filterIsInstance<DrawOp.Text>().map { it.layout.text }

    @Test
    fun stateAssignedOnAnotherThreadIsDrawn() {
        val model = Counter()
        val view = CounterView(model, Counter())
        val host = FakeHost()
        val window = Window(host, view)
        window.draw(200f, 200f)

        val frames = host.frames
        thread { model.value = 7 }.join()
        assertTrue(host.frames > frames)
        assertEquals(listOf("own 7 shared 0"), window.draw(200f, 200f).texts())
        assertEquals(2, view.renders)
        window.dispose()
    }

    @Test
    fun windowsDrawnOnDifferentThreadsKeepTheirOwnDependencies() {
        val shared = Counter()
        val failures = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val hosts = List(4) { FakeHost() }
        val windows = arrayOfNulls<Window>(hosts.size)
        val start = java.util.concurrent.CountDownLatch(1)

        val threads = hosts.mapIndexed { index, host ->
            thread {
                val own = Counter()
                val window = Window(host, CounterView(own, shared))
                windows[index] = window
                start.await()
                // Every change must reach the picture: a read that another thread's window took
                // for its own would leave this view without its model.
                for (step in 1..500) {
                    own.value = step
                    val texts = window.draw(200f, 200f).texts()
                    if (texts.none { it.startsWith("own $step ") }) {
                        failures.add("window $index, step $step: $texts")
                        break
                    }
                }
            }
        }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(emptyList(), failures.toList())

        // The model all of them read knows every window, although they took hold of it at once.
        val frames = hosts.map { it.frames }
        shared.value = 1
        hosts.forEachIndexed { index, host -> assertTrue(host.frames > frames[index], "window $index was not asked") }
        windows.forEach { it?.dispose() }
        shared.value = 2
    }
}
