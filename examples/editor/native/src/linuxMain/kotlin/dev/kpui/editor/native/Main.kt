package dev.kpui.editor.native

import dev.kpui.*
import dev.kpui.editor.model.PosixProjectFs
import dev.kpui.editor.model.projectRoot
import dev.kpui.editor.model.lsp.PosixLspTransport
import dev.kpui.editor.model.lsp.ServerCommand
import dev.kpui.editor.ui.IdeView
import dev.kpui.editor.ui.OpenedProbe
import dev.kpui.native.application
import kotlin.system.exitProcess
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.posix.F_OK
import platform.posix.PATH_MAX
import platform.posix.access
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.realpath
import platform.posix.stat

/**
 * The editor of roadmap track E as a native program (stage E4), the same IDE as the JVM's
 * `kpui-editor`: a folder opens in the tree, a file opens with its project ([projectRoot]),
 * nothing opens the folder it was started in. Language servers are found and chosen as there (`--lsp=`,
 * `--lsp-log`). With `--startup` it ends once the file it was given is painted and prints the
 * memory it held then.
 */
fun main(args: Array<String>) {
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    val given = absolute(args.firstOrNull { !it.startsWith("--") } ?: ".")
    val isFolder = isDirectory(given)
    val folder = if (isFolder) given else projectRoot(given.substringBeforeLast('/').ifEmpty { "/" }) { access(it, F_OK) == 0 }
    val log: (String) -> Unit = if ("--lsp-log" in args) { line -> println("[lsp] $line") } else { _ -> }
    val commands = ServerCommand.fromArguments(args.toList()) { println("Ignored $it: expected --lsp=.ext,.ext=languageId:command args") }
    val servers = commands.map { PosixLspTransport.spec(it, log) }
    val startup = "--startup" in args
    application {
        val ide = IdeView(PosixProjectFs, folder, servers)
        val file = given.takeIf { !isFolder }
        window(title = "kpui Editor — ${folder.substringAfterLast('/')}", width = 1200, height = 800) {
            if (startup) OpenedProbe(ide, file) { reportAndExit() } else ide
        }
        if (file != null) ide.open(file)
    }
}

// The path with links and dots resolved, as the JVM's File.absoluteFile.normalize() gives it;
// a path that does not exist is made absolute against the working directory.
private fun absolute(path: String): String = memScoped {
    val resolved = allocArray<ByteVar>(PATH_MAX)
    realpath(path, resolved)?.toKString() ?: run {
        if (path.startsWith('/')) path else (realpath(".", resolved)?.toKString() ?: ".") + "/" + path
    }
}

private fun isDirectory(path: String): Boolean = memScoped {
    val info = alloc<stat>()
    stat(path, info.ptr) == 0 && (info.st_mode.toInt() and S_IFMT) == S_IFDIR
}

/** Prints the resident memory now and at most so far, and ends the program; the time is measured from outside. */
private fun reportAndExit() {
    val file = fopen("/proc/self/status", "r")
    val memory = ArrayList<String>()
    if (file != null) {
        memScoped {
            val line = allocArray<ByteVar>(256)
            while (fgets(line, 256, file) != null) {
                val text = line.toKString().trim()
                if (text.startsWith("VmRSS") || text.startsWith("VmHWM")) memory.add(text.replace(Regex("\\s+"), " "))
            }
        }
        fclose(file)
    }
    println("file painted: ${memory.joinToString(", ")}")
    exitProcess(0)
}
