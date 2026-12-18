package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import android.util.Log
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.logs.LogModel
import dev.kpui.examples.apps.logs.LogsView

/**
 * The log viewer on the phone: this app's own log, read from `logcat` as it is written. An app
 * may read only its own lines without READ_LOGS, which is what a developer wants here anyway:
 * what the example apps said, with their errors in red.
 */
class LogsActivity : Activity() {
    private val model = LogModel("logcat")
    private var process: Process? = null
    private var reader: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "Log viewer opened")
        setKpuiContent { LogsView(model) }
    }

    override fun onStart() {
        super.onStart()
        // From the start of what logcat still holds; the model's lines are those up to now, so
        // a restart begins empty and reads it all again.
        model.clear()
        val logcat = runCatching { ProcessBuilder("logcat", "-v", "threadtime").redirectErrorStream(true).start() }
            .getOrElse { e ->
                model.addLines(listOf("logcat could not be started: ${e.message}"))
                return
            }
        process = logcat
        // Lines are handed over in batches, so that a burst of thousands is one frame, not thousands.
        // Lines are handed over in batches, so that a burst of thousands is one frame, not
        // thousands; a batch ends when nothing more waits to be read.
        reader = Thread({
            val pending = ArrayList<String>()
            try {
                val input = logcat.inputStream.bufferedReader()
                while (true) {
                    val line = input.readLine() ?: break
                    pending.add(line)
                    if (pending.size >= BATCH || !input.ready()) {
                        hand(ArrayList(pending))
                        pending.clear()
                    }
                }
            } catch (_: Exception) {
                // The process was stopped.
            }
            if (pending.isNotEmpty()) hand(pending)
        }, "kpui-logcat").apply { isDaemon = true; start() }
    }

    private fun hand(lines: List<String>) {
        runOnUiThread { model.addLines(lines) }
    }

    override fun onStop() {
        process?.destroy()
        process = null
        reader = null
        super.onStop()
    }

    private companion object {
        const val TAG = "kpui.logs"
        const val BATCH = 500
    }
}
