package dev.kpui.shell

import kotlin.concurrent.AtomicInt
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * What failed in the shell without ending it.
 *
 * A native program ends with the first exception that nobody catches, also one in a coroutine,
 * and the shell does dozens of small things for other programs: a notification, a tray icon, a
 * look at what plays. One of them failing took the bar off the screen, with the notifications it
 * showed, until the start script had it back; three within a minute and the script gives up. So
 * the shell's scopes carry [handler], which writes the failure down and lets everything else go
 * on, and what runs round and round does each round in [tried], so that a round that failed is
 * followed by the next.
 *
 * Only an [Exception] is taken this way. Anything else (no memory left, a failed assertion) says
 * that the program itself is not well: it goes to [giveUp], which ends it, and a new one starts.
 *
 * @param most how many failures of one run are written with all they have; of the others only
 *   the count is kept, so that one that comes back every second does not fill the disk.
 * @param write gets each report, from whichever thread it failed on.
 */
class Faults(private val most: Int = 20, private val giveUp: (Throwable) -> Unit = { throw it }, private val write: (String) -> Unit) {
    private val seen = AtomicInt(0)

    /** How many failures were reported since the program started. */
    val count: Int get() = seen.value

    /** For a scope's context: what one of its coroutines throws is reported, and the others go on. */
    val handler = CoroutineExceptionHandler { _, error -> report(error) }

    /** Writes [error] down, or hands it to `giveUp` when it is no [Exception]. */
    fun report(error: Throwable) {
        val number = seen.incrementAndGet()
        if (number <= most) write("kpui-shell: this failed, the rest goes on ($number)\n${error.stackTraceToString().trimEnd()}")
        else if (number == most + 1) write("kpui-shell: more failed, which is not written down any more")
        if (error !is Exception) giveUp(error)
    }

    /** Does [work]; what it throws is reported instead of ending the loop around it. */
    suspend fun tried(work: suspend () -> Unit) {
        try {
            work()
        } catch (stopped: CancellationException) {
            // The scope ends, or a timeout around the loop: not a failure.
            throw stopped
        } catch (error: Exception) {
            report(error)
        }
    }
}
