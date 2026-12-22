package dev.kpui.examples.desktop

import dev.kpui.Kpui
import dev.kpui.desktop.ApplicationScope
import dev.kpui.desktop.DesktopWindow
import dev.kpui.examples.apps.toolbox.ToolboxApp
import dev.kpui.examples.apps.toolbox.ToolboxHost
import dev.kpui.examples.apps.toolbox.ToolboxModel
import dev.kpui.examples.apps.toolbox.ToolboxView
import java.awt.Frame
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import java.lang.management.ManagementFactory
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

/**
 * Opens the toolbox (`--app=toolbox`, `./gradlew :examples:desktop:runToolbox`): every example
 * app and tool on one page. Each starts as a window of this program, so it is there at once;
 * the program ends when the last window is closed, the toolbox's or an app's.
 */
internal fun ApplicationScope.openToolbox(args: Array<String>): DesktopWindow {
    val windows = ToolboxWindows(this, args)
    val model = ToolboxModel(windows)
    windows.model = model
    // Wide enough for four tiles in a row, high enough for all of them.
    return window(title = "kpui Toolbox", width = 1000, height = 700) { ToolboxView(model) }
}

/**
 * The toolbox's side of the desktop: one window per app, brought to the front when its tile is
 * clicked again. The editor is the exception. It works on a folder and starts language
 * servers, which end with their program; so the toolbox asks which folder and starts this
 * program once more for it (`--app=editor`), once for every folder.
 */
private class ToolboxWindows(private val scope: ApplicationScope, private val args: Array<String>) : ToolboxHost {
    lateinit var model: ToolboxModel

    private val open = HashMap<String, DesktopWindow>()

    override fun open(app: ToolboxApp) {
        if (app.id == EDITOR) return openEditor()
        val shown = open[app.id]
        if (shown != null) {
            val frame = shown.frame
            // A window turned into an icon comes back as the window it was.
            if (frame.extendedState and Frame.ICONIFIED != 0) frame.extendedState = frame.extendedState and Frame.ICONIFIED.inv()
            frame.toFront()
            frame.requestFocus()
            return
        }
        // Each app starts as its `run` task does. Of the toolbox's own arguments only `--sample`
        // goes on, for made-up weather and a made-up map where there is no network.
        val window = scope.openApp(app.id, args.filter { it == "--sample" }.toTypedArray())
        open[app.id] = window
        model.opened(app.id)
        window.frame.addWindowListener(object : WindowAdapter() {
            override fun windowClosed(event: WindowEvent) {
                open.remove(app.id)
                model.closed(app.id)
            }
        })
    }

    private fun openEditor() {
        val settings = Kpui.settings("toolbox")
        val chooser = JFileChooser(settings[EDITOR_FOLDER]?.let(::File)?.takeIf { it.isDirectory }).apply {
            fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            dialogTitle = "Open a folder in the editor"
        }
        if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return
        val folder = chooser.selectedFile
        settings[EDITOR_FOLDER] = folder.path
        val process = ProcessBuilder(editorCommand(folder)).inheritIO().start()
        model.opened(EDITOR)
        process.onExit().thenRun { SwingUtilities.invokeLater { model.closed(EDITOR) } }
    }

    /** This Java with this program's class path and options (the WebGPU renderer needs some of them), as the editor on [folder]. */
    private fun editorCommand(folder: File): List<String> {
        val java = ProcessHandle.current().info().command().orElse("java")
        // What a debugger or a profiler attached to this program with is not for another one.
        val options = ManagementFactory.getRuntimeMXBean().inputArguments.filterNot { it.startsWith("-agentlib:") || it.startsWith("-javaagent:") || it.startsWith("-Xrunjdwp") }
        return listOf(java) + options + listOf("-cp", System.getProperty("java.class.path"), MAIN, "--app=$EDITOR", "--folder=${folder.path}")
    }

    private companion object {
        const val EDITOR = "editor"
        const val EDITOR_FOLDER = "editor.folder"
        const val MAIN = "dev.kpui.examples.desktop.MainKt"
    }
}
