package dev.kpui.editor.native

import dev.kpui.*
import dev.kpui.editor.model.EditorStore
import dev.kpui.editor.model.FolderHistoryStore
import dev.kpui.editor.model.LocalHistory
import dev.kpui.editor.model.PosixBrowser
import dev.kpui.editor.model.PosixPowerProfile
import dev.kpui.editor.model.PosixProjectFs
import dev.kpui.editor.model.PosixShells
import dev.kpui.editor.model.ReadAhead
import dev.kpui.editor.model.RecordedFs
import dev.kpui.editor.model.StartPlan
import dev.kpui.editor.model.projectRoot
import dev.kpui.editor.model.debug.PosixLinks
import dev.kpui.editor.pdf.PopplerPdfs
import dev.kpui.editor.pdf.PosixConverters
import dev.kpui.editor.model.lsp.PosixLspTransport
import dev.kpui.editor.model.lsp.ServerCommand
import dev.kpui.editor.ui.IdeView
import dev.kpui.editor.ui.OpenedProbe
import dev.kpui.editor.ui.Workbench
import dev.kpui.native.application
import kotlin.system.exitProcess
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.coroutines.runBlocking
import platform.posix.F_OK
import platform.posix.PATH_MAX
import platform.posix.access
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.getenv
import platform.posix.mkdir
import platform.posix.realpath
import platform.posix.stat

/**
 * The editor of roadmap track E as a native program (stage E4), the same IDE as the JVM's
 * `kpui-editor`: a folder opens in the tree, a file opens with its project ([projectRoot]),
 * several paths open the first folder and every file in a tab, and nothing opens the start
 * screen with the recent projects. Open Folder (Ctrl+Shift+O) and Open File (Ctrl+O) ask for a
 * path in the editor's own prompt ([Workbench]); what was open is kept in
 * `~/.config/kpui-editor/`, shared with the JVM's program. Language servers are found and
 * chosen as there (`--lsp=`, `--lsp-log`). With `--startup` it ends once the file it was given
 * is painted and prints the memory it held then; it opens one path, the folder it was started
 * in without one, and remembers nothing.
 */
fun main(args: Array<String>) {
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    val paths = args.filter { !it.startsWith("--") }.map { absolute(it) }
    val log: (String) -> Unit = if ("--lsp-log" in args) { line -> println("[lsp] $line") } else { _ -> }
    val commands = ServerCommand.fromArguments(args.toList()) { println("Ignored $it: expected --lsp=.ext,.ext=languageId:command args") }
    val servers = commands.map { PosixLspTransport.spec(it, log) }
    if ("--startup" in args) {
        val given = paths.firstOrNull() ?: absolute(".")
        val isFolder = isDirectory(given)
        val folder = if (isFolder) given else projectRoot(given.substringBeforeLast('/').ifEmpty { "/" }) { access(it, F_OK) == 0 }
        val file = given.takeIf { !isFolder }
        // The file is read while the window and its GPU are made, and is in its first picture.
        val near = ReadAhead(PosixProjectFs, listOfNotNull(file))
        application {
            val ide = IdeView(near, folder, servers)
            window(title = "kpui Editor — ${folder.substringAfterLast('/')}", width = 1200, height = 800) {
                OpenedProbe(ide, file) { reportAndExit() }
            }
            if (file != null) ide.open(file)
        }
        return
    }
    val plan = StartPlan.of(paths, { if (isDirectory(it)) true else if (access(it, F_OK) == 0) false else null }) { access(it, F_OK) == 0 }
    val home = getenv("HOME")?.toKString()?.takeIf { it.startsWith('/') } ?: "/"
    // The same folder as the JVM's program has.
    val store = PosixStore("$home/.config/kpui-editor")
    // The files to show are read while the window and its GPU are made, and are in its first picture.
    val near = ReadAhead(PosixProjectFs, Workbench.filesAtStart(plan, store))
    val files = RecordedFs(near, LocalHistory(FolderHistoryStore("$home/.local/state/kpui-editor/history")))
    val bench = Workbench(files, servers, home, store) { access(it, F_OK) == 0 }
    bench.shells = PosixShells
    bench.links = PosixLinks
    bench.pdfs = PopplerPdfs(PosixConverters)
    bench.onOpenUrl = PosixBrowser::open
    application {
        // The title stays as it is: an SDL window of kpui cannot be given another one (FEEDBACK.md 63).
        window(title = "kpui Editor", width = 1200, height = 800) { bench }
        // While the system saves power the window draws fewer pictures, as the settings say.
        PosixPowerProfile(onChange = bench::systemSavesPower)
        bench.start(plan)
    }
    // The last window was closed: which files were open is written down for the next start.
    bench.keep()
}

/** [EditorStore] as small files in [folder], through [PosixProjectFs]; the folder is made when the first one is written. */
private class PosixStore(private val folder: String) : EditorStore {
    override fun read(name: String): String? = try {
        runBlocking { PosixProjectFs.read("$folder/$name") }
    } catch (failure: Exception) {
        null
    }

    override fun write(name: String, text: String) {
        try {
            // Its parents too: ~/.config is not there on a fresh account. 448 is 0700.
            var made = ""
            for (part in folder.split('/').filter { it.isNotEmpty() }) {
                made += "/$part"
                mkdir(made, 448u)
            }
            runBlocking { PosixProjectFs.write("$folder/$name", text) }
        } catch (failure: Exception) {
            // Not remembered this time; the editor works without.
        }
    }

    override fun pathOf(name: String): String = "$folder/$name"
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
