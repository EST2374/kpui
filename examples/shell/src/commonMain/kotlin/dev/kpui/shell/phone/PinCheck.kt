package dev.kpui.shell.phone

import dev.kpui.shell.Verdict
import kotlin.time.TimeSource

/** How few digits a PIN may have. */
const val SHORTEST_PIN = 4

/**
 * Whether a PIN is right, as [matches] tells, but not as often as somebody likes who only tries:
 * there are ten thousand of four digits. After [FREE_TRIES] wrong ones in a row every further one
 * has to wait, twice as long each time. [passed] is the time in seconds since any moment.
 */
class PinCheck(
    private val passed: () -> Long = TimeSource.Monotonic.markNow().let { start -> { start.elapsedNow().inWholeSeconds } },
    private val matches: suspend (String) -> Boolean,
) {
    private var wrong = 0
    private var next = 0L

    suspend fun check(pin: String): Verdict {
        val left = next - passed()
        // Not looked at, and so not counted either: nobody learns whether it was the right one.
        if (left > 0) return Verdict(false, "Too many tries. Wait ${if (left < 60) "$left seconds" else "${(left + 59) / 60} minutes"}.")
        if (matches(pin)) { wrong = 0; return Verdict(true) }
        wrong++
        if (wrong < FREE_TRIES) return Verdict(false, "Wrong PIN")
        val wait = (FIRST_WAIT shl (wrong - FREE_TRIES).coerceAtMost(10)).coerceAtMost(LONGEST_WAIT)
        next = passed() + wait
        return Verdict(false, "Wrong PIN. Wait ${if (wait < 60) "$wait seconds" else "${wait / 60} minutes"}.")
    }

    internal companion object {
        const val FREE_TRIES = 5
        const val FIRST_WAIT = 30L
        const val LONGEST_WAIT = 3_600L
    }
}
