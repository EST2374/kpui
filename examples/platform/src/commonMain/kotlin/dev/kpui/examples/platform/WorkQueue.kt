package dev.kpui.examples.platform

import kotlinx.coroutines.CoroutineDispatcher

/**
 * Work off the UI thread, done one after the other in the order it came: what an app writes to its
 * files. It has a thread of its own, called [name]; a web page has only one thread and does the work
 * at once. The thread does not keep the program from ending, so [flush] before that.
 */
expect class WorkQueue(name: String) {
    /** For what waits for its turn and suspends until then. */
    val dispatcher: CoroutineDispatcher

    /**
     * Does [task] after everything handed over before it. One that throws has failed for itself: what comes
     * after it is done all the same, unless the system ends a program for that, as Android does.
     */
    fun execute(task: () -> Unit)

    /** Waits until everything handed over so far is done. */
    fun flush()
}

/** The threads for work that waits for a disk or a server; `Dispatchers.IO` where there is one. */
expect val waitingDispatcher: CoroutineDispatcher
