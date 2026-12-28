package dev.kpui.shell

import kotlin.coroutines.CoroutineContext
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.Worker
import kotlinx.coroutines.*

/**
 * The threads behind the shell. kotlinx.coroutines' own (`Dispatchers.IO` and `Default`, and
 * `newSingleThreadContext` as well) are left alone: on Kotlin/Native each of their threads wakes
 * ten times a second for as long as the program runs, and so does every `delay` that waits on
 * one. A bar sits in its corner all day and should sleep until something happens. So what waits
 * (`delay`, a timeout) runs on the UI thread, whose loop keeps the time itself, and what blocks
 * goes to one of these, which sleep until there is work.
 */
internal object Threads {
    /** Reads the machine's state, one thing after another; each takes milliseconds. */
    val reads: CoroutineDispatcher = Sleeper("kpui-shell-reads")

    /**
     * Reads what somebody needs first, the windows and the applications, from the compositor and
     * from files. Apart from [reads], where a service that is only starting, as after the
     * machine did, can keep everything behind it waiting for seconds.
     */
    val desk: CoroutineDispatcher = Sleeper("kpui-shell-desk")

    /** Sets what was asked for, in that order. */
    val sets: CoroutineDispatcher = Sleeper("kpui-shell-sets")

    private val pictures = List(3) { Sleeper("kpui-shell-picture-$it") }
    private var next = 0

    /** Where a picture is found, shrunk and decoded: the first page of a launcher is many at once. Asked for on the UI thread. */
    fun picture(): CoroutineDispatcher = pictures[next++ % pictures.size]

    /**
     * Runs [block] on a thread of its own that ends with it: for what may take long, such as
     * looking for networks or somebody dragging out a part of the screen, and must not hold up
     * the rest.
     */
    suspend fun <T> aside(block: suspend () -> T): T {
        val thread = Sleeper("kpui-shell-aside")
        try {
            return withContext(thread) { block() }
        } finally {
            thread.end()
        }
    }

    /** A thread that [block] keeps for good: it follows something until the program ends. */
    fun forever(name: String, block: () -> Unit) {
        CoroutineScope(Sleeper(name)).launch { block() }
    }

    /** A thread that runs what is dispatched to it and is not woken for anything else. */
    @OptIn(ObsoleteWorkersApi::class)
    private class Sleeper(name: String) : CoroutineDispatcher() {
        // Kotlin's workers are what kotlinx.coroutines builds its threads on, too; there is no newer way to start one.
        private val worker = Worker.start(name = name)

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            worker.executeAfter(0L) { block.run() }
        }

        /** Ends the thread once it has done what it was given. */
        fun end() { worker.requestTermination(processScheduledJobs = true) }
    }
}
