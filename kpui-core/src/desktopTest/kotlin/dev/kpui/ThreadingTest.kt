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

    @Test
    fun observersAndSubscribersAddedFromManyThreadsAreAllKept() {
        val model = Counter()
        val start = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val events = java.util.concurrent.atomic.AtomicInteger()
        val kept = java.util.concurrent.ConcurrentLinkedQueue<Subscription>()
        val threads = List(8) {
            thread {
                start.await()
                repeat(200) {
                    model.observe { calls.incrementAndGet() }
                    // Every second one is cancelled at once, while the others add theirs.
                    val gone = model.observe { calls.incrementAndGet() }
                    gone.cancel()
                    kept.add(model.subscribe(String::class) { events.incrementAndGet() })
                }
            }
        }
        start.countDown()
        threads.forEach { it.join() }

        model.notify()
        model.emit("x")
        // A list replaced by two threads at once loses one of their changes.
        assertEquals(8 * 200, calls.get())
        assertEquals(8 * 200, events.get())
        kept.forEach { it.cancel() }
        model.emit("y")
        assertEquals(8 * 200, events.get())
    }

    @Test
    fun aThreadThatWaitsForALockSleepsUntilItIsFree() {
        val lock = ThreadLock()
        val holding = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val holder = thread {
            lock.locked {
                holding.countDown()
                release.await()
            }
        }
        holding.await()
        var took = false
        val waiter = thread { lock.locked { took = true } }
        // A spinning thread is RUNNABLE all the while; one that sleeps is WAITING.
        val deadline = System.nanoTime() + 5_000_000_000L
        while (waiter.state != Thread.State.WAITING && System.nanoTime() < deadline) Thread.sleep(1)
        assertEquals(Thread.State.WAITING, waiter.state)
        release.countDown()
        holder.join()
        waiter.join()
        assertTrue(took)
    }

    @Test
    fun readingASavedValueKeepsNoOtherThreadWaiting() {
        val shown = Counter()
        var waited = false
        val entity = object : Entity() {
            val text by saved("text", "", SettingsStore.inMemory(mapOf("text" to "kept")), encode = { it }, decode = { saved ->
                // As a decoder that takes its time: a window draws on its own thread meanwhile.
                val drawn = java.util.concurrent.CountDownLatch(1)
                thread { Window(FakeHost(), CounterView(shown, shown)).draw(200f, 200f); drawn.countDown() }
                waited = !drawn.await(5, java.util.concurrent.TimeUnit.SECONDS)
                saved
            })
        }
        assertEquals("kept", entity.text)
        assertTrue(!waited, "the other window was drawn while the value was decoded")
    }
}
