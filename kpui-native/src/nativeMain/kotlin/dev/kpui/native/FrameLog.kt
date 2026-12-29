package dev.kpui.native

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.toKString
import platform.posix.FILE
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fputs
import platform.posix.getenv

/**
 * Writes down when each window was asked for a frame and when it drew one, into the file
 * `KPUI_FRAME_LOG` names: for a picture that stands still although it should move, where nobody
 * can tell afterwards whether no frame was asked for or one was asked for and never drawn.
 * Without that variable nothing is opened and a call costs one comparison.
 *
 * A line is the time in milliseconds of the windows' clock, the window's title, and what
 * happened: `ask` (a frame as soon as there can be one), `after N` (one in N milliseconds),
 * `due` (that time has come), `draw`, `waits` (wanted, but the compositor has not yet said that
 * the last one was shown) and `lost` (the surface gave no picture to draw into).
 */
internal object FrameLog {
    private val file: CPointer<FILE>? = getenv("KPUI_FRAME_LOG")?.toKString()?.takeIf { it.isNotEmpty() }?.let { fopen(it, "ae") }

    val on: Boolean get() = file != null

    fun note(now: Long, window: String, what: String) {
        val to = file ?: return
        fputs("$now $window $what\n", to)
        // A program that is looked at this way may be killed at any time.
        fflush(to)
    }
}
