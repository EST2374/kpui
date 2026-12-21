package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import java.io.FileNotFoundException
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.logs.LogFile
import dev.kpui.examples.apps.logs.LogModel
import dev.kpui.examples.apps.logs.LogsView

/**
 * The log viewer on the phone: this app's own log, read from `logcat` as it is written. An app
 * may read only its own lines without READ_LOGS, which is what a developer wants here anyway:
 * what the example apps said, with their errors in red.
 *
 * A text file another app hands over ("open with", as Files does for a `.log`) or one picked
 * with the viewer's Open button is shown instead, read once from its start.
 */
class LogsActivity : Activity() {
    private val model = LogModel("logcat")
    private var process: Process? = null
    private var reader: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "Log viewer opened")
        // A file opened in the viewer takes the place of logcat for good.
        model.onOpen = ::stopLogcat
        setKpuiContent { LogsView(model) }
        open(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open(intent)
    }

    // The file of an "open with": read through its provider, which granted this activity the one
    // URI. A provider that hands over a file's descriptor (Files, the downloads) lets the viewer
    // read lines where they lie; a pipe is a stream, kept in memory as it comes.
    private fun open(intent: Intent?) {
        val uri = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        model.openFile(nameOf(uri)) {
            val descriptor = contentResolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException(uri.toString())
            val input = ParcelFileDescriptor.AutoCloseInputStream(descriptor)
            if (descriptor.statSize >= 0) LogFile.Seekable(input.channel) else LogFile.Stream(input)
        }
    }

    private fun nameOf(uri: Uri): String {
        val named = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return named ?: uri.lastPathSegment?.substringAfterLast('/') ?: "log"
    }

    override fun onStart() {
        super.onStart()
        if (model.fromFile) return
        // From the start of what logcat still holds; the model's lines are those up to now, so
        // a restart begins empty and reads it all again.
        model.clear()
        val logcat = runCatching { ProcessBuilder("logcat", "-v", "threadtime").redirectErrorStream(true).start() }
            .getOrElse { e ->
                model.addLines(listOf("logcat could not be started: ${e.message}"))
                return
            }
        process = logcat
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
        // What logcat still sent after a file was opened does not belong to the file.
        runOnUiThread { if (!model.fromFile) model.addLines(lines) }
    }

    private fun stopLogcat() {
        process?.destroy()
        process = null
        reader = null
    }

    override fun onStop() {
        stopLogcat()
        super.onStop()
    }

    private companion object {
        const val TAG = "kpui.logs"
        const val BATCH = 500
    }
}
