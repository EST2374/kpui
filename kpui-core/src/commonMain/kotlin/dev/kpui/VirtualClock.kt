package dev.kpui

import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Runnable

/**
 * Time for tests: a UI dispatcher on which `delay` waits for [advance] instead of the wall
 * clock. A model that waits two seconds for a reply is then tested in no time and the same way
 * every run:
 *
 * ```
 * val window = HeadlessWindow(1200, 780, clock = VirtualClock()) { ChatView(model) }
 * window.clickText("Send")
 * window.advance(2_000)        // the reply's `delay(2_000)` is over, the frame shows it
 * ```
 *
 * The headless windows install it as [Kpui.uiDispatcher] when they are given one, so that what
 * entities [Entity.launch] runs on it, and move it with their frame clock. Elsewhere, assign it
 * yourself before the first entity launches anything: an entity keeps the dispatcher it started
 * its first coroutine on.
 *
 * Coroutines run when [runCurrent] or [advance] is called, on the calling thread, in the order
 * they became ready; nothing runs by itself. `withTimeout` follows this clock as well.
 */
@OptIn(InternalCoroutinesApi::class)
class VirtualClock : CoroutineDispatcher(), Delay {
    // kotlinx.coroutines marks Delay as internal, and it is how a dispatcher takes over `delay`;
    // kotlinx-coroutines-test does it the same way. The version is pinned in the build, and the
    // tests of this class would show a change.

    /** Milliseconds since the clock was made, as [advance] moved them. */
    var nowMillis = 0L
        private set

    private val ready = ArrayDeque<Runnable>()
    private val timers = ArrayList<Timer>()
    private var order = 0L

    private inner class Timer(val due: Long, val sequence: Long, val block: Runnable) : DisposableHandle {
        override fun dispose() {
            Kpui.exclusive { timers.remove(this) }
        }
    }

    /** Whether coroutines are ready to run or waiting for time to pass. */
    val isIdle: Boolean get() = Kpui.exclusive { ready.isEmpty() && timers.isEmpty() }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        // Another thread may hand work back, as `withContext(Dispatchers.Default)` does at its end.
        Kpui.exclusive { ready.addLast(block) }
    }

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        // Resuming dispatches the coroutine here, so it runs with what is ready at that time.
        val timer = schedule(timeMillis, Runnable { continuation.resume(Unit) })
        continuation.invokeOnCancellation { timer.dispose() }
    }

    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle =
        schedule(timeMillis, block)

    private fun schedule(timeMillis: Long, block: Runnable): Timer = Kpui.exclusive {
        // A wait without an end (`withTimeout(Long.MAX_VALUE)`) must not wrap around into the past.
        val wait = maxOf(0L, timeMillis)
        val due = if (wait > Long.MAX_VALUE - nowMillis) Long.MAX_VALUE else nowMillis + wait
        val timer = Timer(due, order++, block)
        timers.add(timer)
        timer
    }

    /** Runs the coroutines that are ready now, and those they make ready, without moving time. */
    fun runCurrent() {
        while (true) {
            val next = Kpui.exclusive { ready.removeFirstOrNull() } ?: return
            next.run()
        }
    }

    /**
     * Moves time forward by [millis], running what becomes due on the way at the time it is due,
     * so a coroutine that waits 300 ms and then 500 ms more sees both, in order.
     */
    fun advance(millis: Long) {
        require(millis >= 0) { "Time does not go back: $millis ms" }
        val target = nowMillis + millis
        runCurrent()
        while (true) {
            val timer = Kpui.exclusive {
                val due = timers.filter { it.due <= target }.minWithOrNull(compareBy<Timer>({ it.due }, { it.sequence }))
                if (due != null) timers.remove(due)
                due
            } ?: break
            nowMillis = timer.due
            timer.block.run()
            runCurrent()
        }
        nowMillis = target
    }
}
