package dev.kpui.desktop

import dev.kpui.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CopyableThrowable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettleTest {
    private class Reader(private val millis: Long) : Entity() {
        var text by state("Reading")

        init {
            launch {
                val first = withContext(Dispatchers.IO) { Thread.sleep(millis); "One" }
                val second = coroutineScope { withContext(Dispatchers.Default) { Thread.sleep(millis); "two" } }
                text = "$first and $second"
            }
        }
    }

    private class Shows(private val line: () -> String) : View() {
        override fun render() = div { text(line()) }
    }

    @Test
    fun aFileReadOnAnotherThreadIsThereOnceTheWindowSettled() = kpuiTest {
        val model = Reader(30)
        val window = HeadlessWindow(200, 100) { Shows { model.text } }
        window.settle()
        assertTrue(window.shows("One and two"))
        window.dispose()
    }

    @Test
    fun quickWorkElsewhereIsNeverMissed() = kpuiTest { clock ->
        repeat(500) {
            val model = Reader(0)
            clock.awaitBackground()
            assertEquals("One and two", model.text, "round $it")
        }
    }

    private class Broken(val number: Int) : Exception("Round $number")

    private class Fails(number: Int) : Entity() {
        var said by state("Nothing")

        init {
            launch {
                try {
                    withContext(Dispatchers.IO) { throw Broken(number) }
                } catch (e: Broken) {
                    said = "Failed"
                }
            }
        }
    }

    @Test
    fun aFailureElsewhereIsWaitedForToo() = kpuiTest { clock ->
        // Handing an exception back takes longer than a result: its stack trace is put together first.
        repeat(500) {
            val model = Fails(it)
            clock.awaitBackground()
            assertEquals("Failed", model.said, "round $it")
        }
    }

    // Coroutines copy an exception for the thread it is handed to, here for longer than a busy
    // machine keeps a thread from running.
    @OptIn(ExperimentalCoroutinesApi::class)
    private class SlowToCopy(private val millis: Long) : Exception(), CopyableThrowable<SlowToCopy> {
        override fun createCopy(): SlowToCopy {
            val end = System.nanoTime() + millis * 1_000_000
            while (System.nanoTime() < end) Thread.onSpinWait()
            return SlowToCopy(millis)
        }
    }

    private class FailsSlowly(millis: Long) : Entity() {
        var said by state("Nothing")

        init {
            launch {
                try {
                    withContext(Dispatchers.IO) { throw SlowToCopy(millis) }
                } catch (e: SlowToCopy) {
                    said = "Failed"
                }
            }
        }
    }

    @Test
    fun aResultThatIsHandedBackLateIsWaitedFor() = kpuiTest { clock ->
        repeat(200) {
            val model = FailsSlowly(8)
            clock.awaitBackground()
            assertEquals("Failed", model.said, "round $it")
        }
    }

    @Test
    fun aThreadThatIsHeldUpForLongWhileItHandsAResultBackIsWaitedFor() = kpuiTest { clock ->
        // As long as the host of a virtual machine can keep one of its processors from running.
        val model = FailsSlowly(600)
        clock.awaitBackground()
        assertEquals("Failed", model.said)
    }

    @Test
    fun aThreadThatWaitsForTheLockToHandAResultBackIsAtWork() {
        // The lock is taken for a moment at a time, but on a busy machine the thread that waits for
        // it runs again only long after, and until then nothing else tells of its coroutine.
        val worker = CompletableFuture<Thread>()
        Kpui.exclusive {
            CoroutineScope(Dispatchers.IO).launch {
                worker.complete(Thread.currentThread())
                Kpui.exclusive { }
            }
            val thread = worker.get(10, TimeUnit.SECONDS)
            val until = System.nanoTime() + 10_000_000_000
            while (thread.state != Thread.State.WAITING && System.nanoTime() < until) Thread.sleep(1)
            assertEquals(Thread.State.WAITING, thread.state)
            assertTrue(othersAtWork())
        }
    }

    private class Sliding : View() {
        var open by state(false)
        override fun render() = div {
            size(100.px)
            div {
                id("box"); absolute(); size(20.px); onClick { open = !open }
                animate(if (open) 100f else 0f, durationMillis = 600) { left(it.px) }
            }
        }
    }

    @Test
    fun settleEndsWithTheMotionAndMovesTheClockAlong() = kpuiTest { clock ->
        val view = Sliding()
        val window = HeadlessWindow(200, 100) { view }
        window.settle()
        val before = clock.nowMillis
        assertEquals(0f, window.boundsOf("box").left)
        window.click("box")
        window.settle()
        assertEquals(100f, window.boundsOf("box").left)
        assertTrue(clock.nowMillis - before in 590..700, "${clock.nowMillis - before} ms")
        assertEquals(clock.nowMillis, window.timeNanos / 1_000_000L)
        val rested = clock.nowMillis
        window.settle()
        assertEquals(rested, clock.nowMillis, "a window at rest takes no time")
        window.dispose()
    }

    private class Glides : Entity() {
        var x by state(0)
        fun go() = launch { repeat(20) { delay(16); x += 5 } }
    }

    @Test
    fun aModelThatMovesStepByStepSettlesAtItsEnd() = kpuiTest {
        val model = Glides()
        val window = HeadlessWindow(200, 100) { Shows { "at ${model.x}" } }
        model.go()
        window.settle()
        assertTrue(window.shows("at 100"))
        window.dispose()
    }

    private class Waits : Entity() {
        var said by state("Nothing")
        private val orders = Channel<String>()
        val watching = CountDownLatch(1)

        fun answerLater() = launch { delay(5_000); said = "Answer" }
        fun listen() = launch { for (order in orders) said = order }
        fun order(text: String) = launch { orders.send(text) }
        fun watch() = launch { withContext(Dispatchers.IO) { watching.await() } }
        fun thereAndBack() = launch {
            withContext(Dispatchers.IO) { withContext(Kpui.uiDispatcher) { delay(2_000); said = "Back" } }
        }
        fun apart() = launch { launch(Dispatchers.IO) { Thread.sleep(20) }; for (order in orders) said = order }
    }

    @Test
    fun aDelayIsNotSkippedAndAListenerHoldsNobodyUp() = kpuiTest {
        val model = Waits()
        val window = HeadlessWindow(200, 100) { Shows { model.said } }
        model.answerLater()
        model.listen()
        window.settle()
        assertTrue(window.shows("Nothing"))
        model.order("Tea")
        window.settle()
        assertTrue(window.shows("Tea"))
        window.advance(5_000)
        assertTrue(window.shows("Answer"))
        window.dispose()
        model.release()
    }

    @Test
    fun workApartFromAListenerEndsWithoutAReturn() = kpuiTest { clock ->
        val model = Waits()
        model.apart()
        clock.awaitBackground()
        model.order("Tea")
        clock.awaitBackground()
        assertEquals("Tea", model.said)
        model.release()
    }

    @Test
    fun workElsewhereThatWaitsForThisClockIsNotWaitedFor() = kpuiTest { clock ->
        val model = Waits()
        model.thereAndBack()
        clock.awaitBackground(timeoutMillis = 5_000)
        assertEquals("Nothing", model.said)
        clock.advance(2_000)
        assertEquals("Back", model.said)
    }

    @Test
    fun workWithoutAnEndIsNamedAndCanBeLeftOut() = kpuiTest { clock ->
        val model = Waits()
        val window = HeadlessWindow(200, 100) { Shows { model.said } }
        model.watch()
        val error = assertFailsWith<IllegalStateException> { clock.awaitBackground(timeoutMillis = 50) }
        assertTrue("other dispatchers after 50 ms" in error.message!!, error.message)
        window.settle(background = false)
        assertFalse(window.frameRequested)
        model.watching.countDown()
        window.settle()
        window.dispose()
    }

    private class Spinner : View() {
        override fun render() = div {
            canvas({ size(40.px) }) { nextFrame() }
        }
    }

    @Test
    fun aSpinnerNeverSettles() {
        val window = HeadlessWindow(200, 100) { Spinner() }
        val error = assertFailsWith<IllegalStateException> { window.settle(maxMillis = 200) }
        assertTrue("without an end" in error.message!!)
        window.dispose()
    }

    @Test
    fun whatAnotherThreadLaunchedIsRun() = kpuiTest { clock ->
        // Work handed over by a plain thread, as a player's callback does.
        val model = Waits()
        thread { model.order("Late") }.join()
        model.listen()
        clock.awaitBackground()
        assertEquals("Late", model.said)
        model.release()
    }
}
