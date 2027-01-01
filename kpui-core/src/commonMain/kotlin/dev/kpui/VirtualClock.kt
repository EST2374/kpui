package dev.kpui

import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Job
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
 * entities [Entity.launch] runs on it, and move it with their frame clock. A model that is made
 * before its window and launches something at once needs the clock earlier than that: [kpuiTest]
 * has it in place from the start.
 *
 * Coroutines run when [runCurrent] or [advance] is called, on the calling thread, in the order
 * they became ready; nothing runs by itself. `withTimeout` follows this clock as well. Work that
 * a coroutine hands to another dispatcher (`withContext(Dispatchers.IO)`) takes real time, which
 * [awaitBackground] waits for.
 */
@OptIn(InternalCoroutinesApi::class)
class VirtualClock : CoroutineDispatcher(), Delay {
    // kotlinx.coroutines marks Delay as internal, and it is how a dispatcher takes over `delay`;
    // kotlinx-coroutines-test does it the same way. The version is pinned in the build, and the
    // tests of this class would show a change.

    companion object {
        /** The clock of the [kpuiTest] that is running, which headless windows made in it use. */
        var current: VirtualClock? = null
            internal set
    }

    /** Milliseconds since the clock was made, as [advance] moved them. */
    var nowMillis = 0L
        private set

    private class Turn(val job: Job?, val block: Runnable)

    private val ready = ArrayDeque<Turn>()
    private val timers = ArrayList<Timer>()
    private var order = 0L

    // The coroutines that ran here, to look for what they left to other dispatchers. The finished
    // ones are dropped when there are twice as many as were alive the last time.
    private val seen = LinkedHashSet<Job>()
    private var seenLimit = SEEN_LIMIT

    // Those found waiting for another dispatcher and not back yet. A coroutine's work elsewhere
    // is over a moment before the coroutine is handed back here; in between nothing else tells
    // that it is still to come.
    private val away = HashSet<Job>()

    // Whether a coroutine ran since [awaitBackground] last found everything done.
    private var ran = false

    private inner class Timer(val due: Long, val sequence: Long, val block: Runnable) : DisposableHandle {
        override fun dispose() {
            Kpui.exclusive { timers.remove(this) }
        }
    }

    /** Whether coroutines are ready to run or waiting for time to pass. */
    val isIdle: Boolean get() = Kpui.exclusive { ready.isEmpty() && timers.isEmpty() }

    /** Whether a coroutine waits for a time no more than [millis] away. */
    internal fun isDueWithin(millis: Long): Boolean = Kpui.exclusive { timers.any { it.due - nowMillis <= millis } }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        // Another thread may hand work back, as `withContext(Dispatchers.Default)` does at its end.
        val job = context[Job]
        Kpui.exclusive {
            ready.addLast(Turn(job, block))
            if (job != null) {
                away.remove(job)
                if (seen.add(job) && seen.size > seenLimit) {
                    seen.removeAll { it.isCompleted }
                    seenLimit = maxOf(SEEN_LIMIT, seen.size * 2)
                }
            }
        }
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
        while (runOne()) { /* the next */ }
    }

    /**
     * Runs one turn of the coroutine that became ready first, up to where it waits or calls
     * `yield()`, and returns whether there was one. For work done in slices, of which
     * [runCurrent] would run all.
     */
    fun runOne(): Boolean {
        val next = Kpui.exclusive { ready.removeFirstOrNull() } ?: return false
        next.block.run()
        // Looked at at once, since the work it may have left elsewhere can be over in no time.
        if (next.job != null && !next.job.isCompleted) Kpui.exclusive { findElsewhere(next.job, null) }
        ran = true
        return true
    }

    /**
     * Runs what is ready and waits for what the coroutines left to other dispatchers, until
     * neither is left: a model that reads a file with `withContext(Dispatchers.IO)` has read it
     * then. It waits in real time; the time of this clock stands still, so a coroutine in a
     * `delay` stays there. It cannot see work that is no coroutine, such as a thread that calls
     * back.
     *
     * Work that is not done after [timeoutMillis] is an error that names it: a coroutine that
     * watches something on another dispatcher for as long as the app lives never is.
     *
     * In a browser there is one thread, which cannot wait for itself: there this is [runCurrent].
     */
    fun awaitBackground(timeoutMillis: Long = 10_000) {
        val start = TimeSource.Monotonic.markNow()
        var lastBusy = 0L
        var calm = 0
        while (true) {
            var moved = false
            while (runOne()) moved = true
            val busy = ArrayList<Job>()
            val alive = Kpui.exclusive {
                seen.removeAll { it.isCompleted }
                away.removeAll { it.isCompleted }
                for (job in seen) findElsewhere(job, busy)
                seen.isNotEmpty()
            }
            val now = start.elapsedNow().inWholeMilliseconds
            if (moved) {
                lastBusy = now
                calm = 0
            }
            if (busy.isNotEmpty()) {
                lastBusy = now
                calm = 0
                check(now < timeoutMillis) {
                    "Still at work on other dispatchers after $timeoutMillis ms: ${busy.joinToString()}"
                }
            } else if (Kpui.exclusive { ready.isNotEmpty() }) {
                calm = 0
                continue
            } else if (!alive) {
                break
            } else if (Kpui.exclusive { away.isEmpty() } || now - lastBusy > RETURN_MILLIS &&
                // One is known to come back, and the thread that is to hand it back may be held up.
                (now - lastBusy > HELD_UP_MILLIS || !othersAtWork())
            ) {
                // Something may have ended elsewhere before the first look at it, and its coroutine
                // is not back while the thread that hands it back still runs. Look again after that.
                if (!ran || calm == CALM_LOOKS) break
                if (now - lastBusy > RETURN_MILLIS || !othersAtWork()) calm++
            }
            if (!restThread(1)) return
        }
        Kpui.exclusive { away.clear() }
        ran = false
    }

    // Collects what other dispatchers run for [job] and for the scopes inside it (`coroutineScope`
    // has a job of its own), and notes who waits for it in [away]. A coroutine is the scope of
    // its children, which is how to learn its dispatcher.
    private fun findElsewhere(job: Job, into: ArrayList<Job>?) {
        for (child in job.children) {
            if (child.isCompleted) continue
            val dispatcher = (child as? CoroutineScope)?.coroutineContext?.get(ContinuationInterceptor)
            if (dispatcher == null || dispatcher === this) {
                // One that ran here itself is looked at for itself.
                if (child !in seen) findElsewhere(child, into)
            } else if (!comesBack(child)) {
                // One that waits for a coroutine of this clock has to wait for its time as well.
                into?.add(child)
                away.add(job)
            }
        }
    }

    private fun comesBack(job: Job): Boolean = job.children.any { child ->
        !child.isCompleted &&
            ((child as? CoroutineScope)?.coroutineContext?.get(ContinuationInterceptor) === this || comesBack(child))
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

private const val SEEN_LIMIT = 64
private const val CALM_LOOKS = 2

/** How long [VirtualClock.awaitBackground] waits for a coroutine to be handed back once its work is over. */
private const val RETURN_MILLIS = 200L

/** How long it waits for that at most, while a thread that may be handing it back still runs. */
private const val HELD_UP_MILLIS = 2_000L

/** Lets the calling thread rest while others work, or returns `false` where it is the only one. */
internal expect fun restThread(millis: Long): Boolean

/**
 * Whether a thread of the shared dispatchers is running just now, which on a busy machine can last
 * long after the coroutine's work is done; `false` where threads cannot be looked at.
 */
internal expect fun othersAtWork(): Boolean
