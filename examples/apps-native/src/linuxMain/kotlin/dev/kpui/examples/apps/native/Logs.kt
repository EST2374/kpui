package dev.kpui.examples.apps.native

import dev.kpui.examples.apps.logs.LogFile
import dev.kpui.examples.apps.logs.LogModel
import dev.kpui.examples.apps.logs.LogsView
import dev.kpui.examples.apps.logs.SampleLogs
import dev.kpui.examples.platform.PosixFolder
import dev.kpui.native.application

/**
 * The log viewer. Without arguments it shows a made-up service log; `--file=` names a log, under
 * the same argument as in the JVM's desktop app: it is read where it lies, so one of gigabytes
 * opens as fast as a small one, and followed as it grows, as `tail -f` does.
 */
fun logs(args: Array<String>) {
    prepare()
    val file = argument(args, "file")
    val name = file?.substringAfterLast('/')
    application {
        // Made in here: the model reads on the UI thread's dispatcher, which is there from now on.
        val model = LogModel(name ?: "service.log (made-up)")
        if (file != null && name != null) {
            // The file's folder, for one named without any the one the program was started in.
            val folder = PosixFolder(file.substringBeforeLast('/', "."))
            model.openFile(name, follow = true) { LogFile.Seekable(folder.open(name)) }
        } else {
            model.append(SampleLogs.text(20_000))
        }
        window(title = "Logs", width = 1200, height = 780) { LogsView(model) }.onClosed = { model.release() }
    }
}
