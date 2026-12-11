package dev.kpui.editor.desktop

import dev.kpui.*
import dev.kpui.desktop.application
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.ProcessLspTransport
import dev.kpui.editor.ui.IdeView
import java.io.File

/**
 * The editor of roadmap track E in a window, as an IDE (stage E2): `kpui-editor path/to/project`
 * opens a folder in the tree, `kpui-editor path/to/File.kt` the folder it is in with that file
 * open; without an argument the folder it was started in. Ctrl+S saves, Ctrl+W closes a tab.
 * Ctrl+Shift+I shows kpui's inspector.
 *
 * Language servers (stage E3) are started for the files they handle when they are installed:
 * `kotlin-lsp` for Kotlin, `clangd` for C and C++. `--lsp=.kt,.kts=kotlin:kotlin-lsp --stdio`
 * replaces or adds one: the extensions, the protocol's language id, and the command. Their logs
 * go to standard error with `--lsp-log`.
 */
fun main(args: Array<String>) {
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    val given = File(args.firstOrNull { !it.startsWith("--") } ?: ".").absoluteFile.normalize()
    val folder = if (given.isDirectory) given else given.parentFile
    val log: (String) -> Unit = if ("--lsp-log" in args) { line -> System.err.println("[lsp] $line") } else { _ -> }
    val chosen = args.filter { it.startsWith("--lsp=") }.mapNotNull { parseServer(it.removePrefix("--lsp="), log) }
    // A server given on the command line takes the extensions it names from the defaults.
    val taken = chosen.flatMap { it.languages.keys }.toSet()
    val servers = chosen + ProcessLspTransport.defaults(log).filter { spec -> spec.languages.keys.none { it in taken } }
    application {
        val ide = IdeView(NioProjectFs, folder.path, servers)
        window(title = "kpui Editor — ${folder.name}", width = 1200, height = 800) { ide }
        if (given.isFile) ide.open(given.path)
    }
}

// ".kt,.kts=kotlin:kotlin-lsp --stdio" -> a server for those extensions.
private fun parseServer(text: String, log: (String) -> Unit): LanguageServerSpec? {
    val equals = text.indexOf('=')
    val colon = text.indexOf(':', equals + 1)
    if (equals <= 0 || colon <= equals + 1) {
        System.err.println("Ignored --lsp=$text: expected --lsp=.ext,.ext=languageId:command args")
        return null
    }
    val extensions = text.substring(0, equals).split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val languageId = text.substring(equals + 1, colon)
    val command = text.substring(colon + 1).trim().split(Regex("\\s+"))
    return ProcessLspTransport.spec(command.first().substringAfterLast('/'), extensions.associateWith { languageId }, command, log)
}
