package dev.kpui.editor.desktop

import dev.kpui.*
import dev.kpui.desktop.application
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.projectRoot
import dev.kpui.editor.model.lsp.ProcessLspTransport
import dev.kpui.editor.model.lsp.ServerCommand
import dev.kpui.editor.ui.IdeView
import dev.kpui.editor.ui.OpenedProbe
import java.io.File
import kotlin.system.exitProcess

/**
 * The editor of roadmap track E in a window, as an IDE (stage E2): `kpui-editor path/to/project`
 * opens a folder in the tree, `kpui-editor path/to/File.kt` its project with that file open (the
 * folder of its build, see [projectRoot]); without an argument the folder it was started in.
 * Ctrl+S saves, Ctrl+W closes a tab. Ctrl+Shift+I shows kpui's inspector.
 *
 * Language servers (stage E3) are started for the files they handle when they are installed:
 * `kotlin-lsp` for Kotlin, `csharp-ls` for C#, `clangd` for C and C++. `--lsp=.kt,.kts=kotlin:kotlin-lsp --stdio`
 * replaces or adds one: the extensions, the protocol's language id, and the command. Their logs
 * go to standard error with `--lsp-log`.
 *
 * With `--startup` (stage E4) the program ends once the file it was given is painted, and prints
 * the memory it held then (the time to it is measured from outside), for comparing with the native program.
 */
fun main(args: Array<String>) {
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    val given = File(args.firstOrNull { !it.startsWith("--") } ?: ".").absoluteFile.normalize()
    val folder = if (given.isDirectory) given else File(projectRoot(given.parentFile.path) { File(it).exists() })
    val log: (String) -> Unit = if ("--lsp-log" in args) { line -> System.err.println("[lsp] $line") } else { _ -> }
    val commands = ServerCommand.fromArguments(args.toList()) { System.err.println("Ignored $it: expected --lsp=.ext,.ext=languageId:command args") }
    val servers = commands.map { ProcessLspTransport.spec(it, log) }
    val startup = "--startup" in args
    application {
        val ide = IdeView(NioProjectFs, folder.path, servers)
        val file = given.path.takeIf { given.isFile }
        window(title = "kpui Editor — ${folder.name}", width = 1200, height = 800) {
            if (startup) OpenedProbe(ide, file) { reportAndExit() } else ide
        }
        if (file != null) ide.open(file)
    }
}

/** Prints the resident memory now and at most so far, and ends the program; the time is measured from outside. */
private fun reportAndExit() {
    val memory = File("/proc/self/status").takeIf { it.exists() }?.readLines().orEmpty()
        .filter { it.startsWith("VmRSS") || it.startsWith("VmHWM") }
        .map { it.replace(Regex("\\s+"), " ") }
    println("file painted: ${memory.joinToString(", ")}")
    exitProcess(0)
}
