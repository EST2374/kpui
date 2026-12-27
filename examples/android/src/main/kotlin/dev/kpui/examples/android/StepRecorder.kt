package dev.kpui.examples.android

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Writes down what the step sensors say, to find out later why a drive counted or a walk did not.
 *
 * It is a tool for whoever works on [MotionSteps] and off for everybody else: only
 * `adb shell setprop log.tag.kpui-steps DEBUG` turns it on, until the phone restarts. The file
 * stays on the phone, in the app's folder that adb can read
 * (`Android/data/<package>/files/steps.txt`). It begins anew after [MOST_BYTES], and the one before
 * stays beside it.
 *
 * A line is a letter and numbers, times in milliseconds since the phone started: `a` time x y z
 * (acceleration in cm/s²), `c` time count (the phone's counter), `f` from to steps 1|0 (found, and
 * whether they counted at once), `b` time clock (the accelerometer goes on, and the time since
 * 1970), `e` time (it goes off).
 */
internal class StepRecorder(private val context: Context) {
    private var out: BufferedWriter? = null
    private var written = 0L

    /** Asked anew each time the accelerometer goes on. */
    private val wanted: Boolean get() = Log.isLoggable("kpui-steps", Log.DEBUG)

    /** The accelerometer goes on. */
    fun begin() {
        if (!wanted) return
        guarded {
            val folder = context.getExternalFilesDir(null) ?: return
            val file = File(folder, "steps.txt")
            if (file.length() > MOST_BYTES) file.renameTo(File(folder, "steps-before.txt"))
            out?.close()
            written = file.length()
            out = file.appendingWriter()
        }
        line("b ${SystemClock.elapsedRealtime()} ${System.currentTimeMillis()}")
    }

    /** One sample of the accelerometer, in m/s². */
    fun sample(at: Long, x: Float, y: Float, z: Float) {
        if (out != null) line("a $at ${(x * 100).toInt()} ${(y * 100).toInt()} ${(z * 100).toInt()}")
    }

    /** The phone's counter said [count]. */
    fun counter(at: Long, count: Long) {
        if (out != null) line("c $at $count")
    }

    /** The finder saw [steps], and they [counted] at once or wait. */
    fun found(from: Long, to: Long, steps: Int, counted: Boolean) {
        if (out != null) line("f $from $to $steps ${if (counted) 1 else 0}")
    }

    /** The accelerometer goes off. */
    fun end() {
        if (out == null) return
        line("e ${SystemClock.elapsedRealtime()}")
        guarded { out?.close() }
        out = null
    }

    private fun line(text: String) {
        // A walk that never ends shall not fill the phone.
        if (written > 2 * MOST_BYTES) return
        guarded { out?.append(text)?.append('\n') }
        written += text.length + 1
    }

    private fun File.appendingWriter() = FileOutputStream(this, true).bufferedWriter()

    // A tool that cannot write must not stop the counting.
    private inline fun guarded(write: () -> Unit) {
        try {
            write()
        } catch (e: IOException) {
            Log.w("kpui-steps", "Nothing is recorded: ${e.message}")
            out = null
        }
    }

    private companion object {
        /** About an hour and a half of samples. */
        const val MOST_BYTES = 8_000_000L
    }
}
