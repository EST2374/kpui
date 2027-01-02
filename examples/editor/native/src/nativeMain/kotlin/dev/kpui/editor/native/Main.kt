package dev.kpui.editor.native

import dev.kpui.*
import dev.kpui.editor.model.EditorStore
import dev.kpui.editor.model.LocalHistory
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ReadAhead
import dev.kpui.editor.model.RecordedFs
import dev.kpui.editor.model.StartPlan
import dev.kpui.editor.model.projectRoot
import dev.kpui.editor.model.lsp.ServerCommand
import dev.kpui.editor.ui.IdeView
import dev.kpui.editor.ui.OpenedProbe
import dev.kpui.editor.ui.Workbench
import dev.kpui.native.application
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

/**
 * The editor of roadmap track E as a native program (stage E4), the same IDE as the JVM's
 * `kpui-editor`: a folder opens in the tree, a file opens with its project ([projectRoot]),
 * several paths open the first folder and every file in a tab, and nothing opens the start
 * screen with the recent projects. Open Folder (Ctrl+Shift+O) and Open File (Ctrl+O) ask for a
 * path in the editor's own prompt ([Workbench]); what was open is kept in
 * `~/.config/kpui-editor/`, shared with the JVM's program. Language servers are found and
 * chosen as there (`--lsp=`, `--lsp-log`). With `--startup` it ends once the file it was given
 * is painted and prints the memory it held then; it opens one path, the folder it was started
 * in without one, and remembers nothing. What differs between Linux and Windows is in [System].
 */
fun main(args: Array<String>) {
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    val paths = args.filter { !it.startsWith("--") }.map { System.absolute(it) }
    val log: (String) -> Unit = if ("--lsp-log" in args) { line -> println("[lsp] $line") } else { _ -> }
    val commands = ServerCommand.fromArguments(args.toList()) { println("Ignored $it: expected --lsp=.ext,.ext=languageId:command args") }
    val servers = commands.map { System.server(it, log) }
    if ("--startup" in args) {
        val given = paths.firstOrNull() ?: System.absolute(".")
        val isFolder = System.isDirectory(given)
        val folder = if (isFolder) given else projectRoot(PathText.parent(given) ?: given) { System.exists(it) }
        val file = given.takeIf { !isFolder }
        // The file is read while the window and its GPU are made, and is in its first picture.
        val near = ReadAhead(System.fs, listOfNotNull(file))
        application {
            val ide = IdeView(near, folder, servers)
            window(title = "kpui Editor — ${PathText.name(folder)}", width = 1200, height = 800) {
                OpenedProbe(ide, file) { reportAndExit() }
            }
            if (file != null) ide.open(file)
        }
        return
    }
    val plan = StartPlan.of(paths, { if (System.isDirectory(it)) true else if (System.exists(it)) false else null }) { System.exists(it) }
    val home = System.home
    val store = FolderStore(PathText.child(home, ".config/kpui-editor"))
    // The files to show are read while the window and its GPU are made, and are in its first picture.
    val near = ReadAhead(System.fs, Workbench.filesAtStart(plan, store))
    val files = System.history?.let { RecordedFs(near, LocalHistory(it)) } ?: near
    val bench = Workbench(files, servers, home, store) { System.exists(it) }
    bench.shells = System.shells
    bench.links = System.links
    bench.pdfs = System.pdfs
    bench.onOpenUrl = System::openUrl
    application {
        // The title stays as it is: an SDL window of kpui cannot be given another one (FEEDBACK.md 63).
        window(title = "kpui Editor", width = 1200, height = 800) { bench }
        // While the system saves power the window draws fewer pictures, as the settings say.
        System.watchPower(bench::systemSavesPower)
        bench.start(plan)
    }
    // The last window was closed: which files were open is written down for the next start.
    bench.keep()
}

/** [EditorStore] as small files in [folder], through the system's file system; the folder is made when the first one is written. */
private class FolderStore(private val folder: String) : EditorStore {
    override fun read(name: String): String? = try {
        runBlocking { System.fs.read(PathText.child(folder, name)) }
    } catch (failure: Exception) {
        null
    }

    override fun write(name: String, text: String) {
        try {
            // Its parents too: ~/.config is not there on a fresh account.
            System.makeFolders(folder)
            runBlocking { System.fs.write(PathText.child(folder, name), text) }
        } catch (failure: Exception) {
            // Not remembered this time; the editor works without.
        }
    }

    override fun pathOf(name: String): String = PathText.child(folder, name)
}

/** Prints the memory held now and at most so far, and ends the program; the time is measured from outside. */
private fun reportAndExit() {
    println("file painted: ${System.memory()}")
    exitProcess(0)
}
