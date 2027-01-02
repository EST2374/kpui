package dev.kpui.editor.desktop

import dev.kpui.*
import dev.kpui.desktop.SkiaTextSystem
import dev.kpui.desktop.application
import dev.kpui.editor.model.Browser
import dev.kpui.editor.model.DoublePress
import dev.kpui.editor.model.EditorStore
import dev.kpui.editor.model.FolderHistoryStore
import dev.kpui.editor.model.LocalHistory
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.PowerProfileWatch
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.ReadAhead
import dev.kpui.editor.model.RecordedFs
import dev.kpui.editor.model.StartPlan
import dev.kpui.editor.model.projectRoot
import dev.kpui.editor.model.debug.DesktopLinks
import dev.kpui.editor.pdf.PopplerPdfs
import dev.kpui.editor.pdf.ProcessConverters
import dev.kpui.editor.model.lsp.ProcessLspTransport
import dev.kpui.editor.model.lsp.ServerCommand
import dev.kpui.editor.model.remote.EditorServer
import dev.kpui.editor.model.remote.RemoteHost
import dev.kpui.editor.model.remote.RemoteProject
import dev.kpui.editor.model.remote.RemoteProtocol
import dev.kpui.editor.model.remote.SocketLspTransport
import dev.kpui.editor.model.remote.SshAddress
import dev.kpui.editor.model.remote.SshProject
import dev.kpui.editor.ui.ElsewhereProject
import dev.kpui.editor.ui.IdeView
import dev.kpui.editor.ui.OpenedProbe
import dev.kpui.editor.ui.Workbench
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.awt.AWTEvent
import java.awt.Component
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import java.io.IOException
import java.net.InetAddress
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/**
 * The editor of roadmap track E in a window, as an IDE (stage E2): `kpui-editor path/to/project`
 * opens a folder in the tree, `kpui-editor path/to/File.kt` its project with that file open (the
 * folder of its build, see [projectRoot]). Several paths, as a file manager's "Open with" hands
 * them over, open the first folder as the project and every file in a tab; without a folder
 * among them, the project of the first file. Without a path it shows the start screen: the
 * projects opened lately, Open Folder and Open File.
 *
 * Open Folder (Ctrl+Shift+O, the project's name over the tree, or the command palette) puts
 * another project into the window, after asking about unsaved files; Open File (Ctrl+O) opens
 * a file from anywhere in a tab ([Workbench]). The settings, the projects opened and each one's
 * open files are kept in `~/.config/kpui-editor/` (`settings`, `recent-projects`, `session-…`),
 * next to the token; what files had before each change is in `~/.local/state/kpui-editor/history/`
 * for thirty days ([LocalHistory]).
 * Alt+F12 opens the user's shell in a terminal under the editors (on Linux, [LinuxShells]).
 * Ctrl+S saves, Ctrl+F4 closes a tab. Ctrl+Shift+I shows kpui's inspector.
 *
 * Language servers (stage E3) are started for the files they handle when they are installed:
 * `kotlin-lsp` for Kotlin, `csharp-ls` for C#, `clangd` for C and C++, `jdtls` for Java. `--lsp=.kt,.kts=kotlin:kotlin-lsp --stdio`
 * replaces or adds one: the extensions, the protocol's language id, and the command. Their logs
 * go to standard error with `--lsp-log`.
 *
 * Remote projects (stage EM4): `--serve` serves the folder (the one it was started in without a
 * path) to the editor on a phone instead of opening a window, on port 7341 of this machine only
 * (`--port=`, and `--listen=0.0.0.0` for the network); it prints the token the phone asks for.
 * Whoever has the token can change the served files and so run programs on this computer. It
 * stays the same across starts and projects, until `--new-token` replaces it, with `--serve` or
 * alone: after a phone was lost, for one. `--remote=host:port` opens such a served project in a
 * window here, as the phone does, with the token from the variable `KPUI_EDITOR_TOKEN` of the
 * environment, or from `--token=...`, which other users of this computer can read in the list of
 * its programs. The connection is sealed with keys from the
 * token (`RemoteProtocol`), so the network it crosses cannot read or change the code.
 *
 * Projects over SSH: File | Open over SSH… asks for `user@machine:/folder` and opens that folder
 * with this machine's `ssh` ([SshProject]), and `--ssh=user@machine:/folder` does so at the
 * start. Nothing of the editor runs on the other machine: its files go over SFTP, and Git, the
 * language servers that are installed there and the terminal are started there by `ssh`.
 *
 * With `--startup` (stage E4) the program ends once the file it was given is painted, and prints
 * the memory it held then (the time to it is measured from outside), for comparing with the
 * native program; it opens one path, the folder it was started in without one, and remembers nothing.
 */
fun main(args: Array<String>) {
    prepareFonts()
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    val paths = args.filter { !it.startsWith("--") }.map { File(it).absoluteFile.normalize() }
    val log: (String) -> Unit = if ("--lsp-log" in args) { line -> System.err.println("[lsp] $line") } else { _ -> }
    val commands = ServerCommand.fromArguments(args.toList()) { System.err.println("Ignored $it: expected --lsp=.ext,.ext=languageId:command args") }
    val servers = commands.map { ProcessLspTransport.spec(it, log) }
    val startup = "--startup" in args
    val remote = args.firstOrNull { it.startsWith("--remote=") }?.removePrefix("--remote=")
    val ssh = args.firstOrNull { it.startsWith("--ssh=") }?.removePrefix("--ssh=")
    if ("--new-token" in args && "--serve" !in args) {
        println("Token: ${newToken()}")
        println("The one before is refused from now on, but by an editor that already serves only once it is started again.")
        return
    }
    if ("--serve" in args || startup || remote != null) {
        // One project for the whole run: served, measured, or on another machine.
        val given = paths.firstOrNull() ?: File(".").absoluteFile.normalize()
        val folder = if (given.isDirectory) given else File(projectRoot(given.parentFile.invariantSeparatorsPath) { File(it).exists() })
        if ("--serve" in args) {
            // Only the servers that are there: the phone offers what it is told about.
            val installed = commands.filter { ProcessLspTransport.find(it.command.first()) != null }
            serve(folder, installed.map { ProcessLspTransport.spec(it, log) }, args)
            return
        }
        val project = remote?.let { openRemote(it, Serving.tokenFor(args.toList(), System::getenv)) }
        // The file is read while the window is made, and is in its first picture.
        val near = ReadAhead(NioProjectFs, listOfNotNull(given.invariantSeparatorsPath.takeIf { project == null && given.isFile }))
        application {
            val ide = if (project != null) IdeView(project.fs, project.root, project.servers) else IdeView(near, folder.invariantSeparatorsPath, servers)
            val file = given.invariantSeparatorsPath.takeIf { given.isFile }
            window(title = titleOf(project?.root ?: folder.path), width = 1200, height = 800) {
                if (startup) OpenedProbe(ide, file) { reportAndExit() } else ide
            }
            if (file != null) ide.open(file)
        }
        return
    }
    val plan = StartPlan.of(paths.map { it.invariantSeparatorsPath }, { path -> File(path).let { if (it.isDirectory) true else if (it.exists()) false else null } }) { File(it).exists() }
    val home = File(System.getProperty("user.home")).invariantSeparatorsPath
    val store = FileStore(File(home, ".config/kpui-editor"))
    // The files to show are read while the window is made, and are in its first picture.
    val near = ReadAhead(NioProjectFs, Workbench.filesAtStart(plan, store))
    application {
        val bench = Workbench(recorded(home, near), servers, home, store) { File(it).exists() }
        val window = window(title = titleOf(plan.root), width = 1200, height = 800) { bench }
        bench.onProjectChange = { root -> window.frame.title = titleOf(root) }
        // Which files were open is written down before the window goes, on the UI thread.
        window.frame.addWindowListener(object : WindowAdapter() {
            override fun windowClosing(event: WindowEvent) = bench.keep()
        })
        searchOnDoubleShift(window.frame, bench)
        if (LinuxShells.available) bench.shells = LinuxShells
        bench.openElsewhere = { address -> overSsh(address, commands, log) }
        bench.links = DesktopLinks
        bench.pdfs = PopplerPdfs(ProcessConverters)
        bench.onOpenUrl = Browser::open
        // While the system saves power the window draws fewer pictures, as the settings say.
        if (PowerProfileWatch.available) PowerProfileWatch(onChange = bench::systemSavesPower)
        bench.start(plan)
        ssh?.let { bench.openPath(SshAddress.parse(it)?.url() ?: it) }
    }
}

// A folder on another machine as the workbench opens one: its files, and what runs there.
private suspend fun overSsh(address: SshAddress, commands: List<ServerCommand>, log: (String) -> Unit): ElsewhereProject {
    val project = SshProject.open(address, commands, log)
    return ElsewhereProject(
        project.fs, project.root, address.url(project.root), address.host, project.servers,
        if (LinuxShells.available) project.shells(LinuxShells) else null, project.file, project::close,
    )
}

/**
 * Opens Search Everywhere when Shift is tapped twice in [frame], as IntelliJ does. kpui's
 * window reports a key with its modifiers, never a modifier alone, so the program listens to
 * AWT's keys itself (examples/editor/FEEDBACK.md 69); the native program cannot.
 */
private fun searchOnDoubleShift(frame: Window, bench: Workbench) {
    val taps = DoublePress()
    val others = InputEvent.CTRL_DOWN_MASK or InputEvent.ALT_DOWN_MASK or InputEvent.META_DOWN_MASK or InputEvent.ALT_GRAPH_DOWN_MASK
    bench.doubleShift = true
    Toolkit.getDefaultToolkit().addAWTEventListener({ event ->
        val inside = (event.source as? Component)?.let { it === frame || SwingUtilities.getWindowAncestor(it) === frame } == true
        when {
            !inside -> Unit
            event is KeyEvent && event.keyCode == KeyEvent.VK_SHIFT && event.modifiersEx and others == 0 -> when (event.id) {
                KeyEvent.KEY_PRESSED -> if (taps.down(event.`when`)) bench.searchEverywhere()
                KeyEvent.KEY_RELEASED -> taps.up(event.`when`)
            }
            event is KeyEvent && event.id == KeyEvent.KEY_PRESSED -> taps.other()
            event is MouseEvent && event.id == MouseEvent.MOUSE_PRESSED -> taps.other()
        }
    }, AWTEvent.KEY_EVENT_MASK or AWTEvent.MOUSE_EVENT_MASK)
}

// The families of the first picture, the code's and the tool windows', looked up while the
// window is made: fontconfig goes through every installed font for each, which on a desktop
// with two thousand of them held the first picture up by tens of milliseconds.
private fun prepareFonts() {
    val work = Runnable {
        try {
            val text = SkiaTextSystem()
            for (family in listOf("monospace", "sans-serif")) text.layout("kpui", TextStyle(fontFamily = family))
        } catch (failure: Throwable) {
            // The window meets the same and says so where it is seen.
        }
    }
    Thread(work, "editor-fonts").apply { isDaemon = true }.start()
}

private fun titleOf(root: String?): String = if (root == null) "kpui Editor" else "kpui Editor — ${File(root).name.ifEmpty { root }}"

// The computer's files, whose earlier texts are kept where programs keep what is theirs alone.
private fun recorded(home: String, fs: ProjectFs = NioProjectFs): RecordedFs = RecordedFs(fs, LocalHistory(FolderHistoryStore(File(home, HISTORY))))

private const val HISTORY = ".local/state/kpui-editor/history"

/** [EditorStore] as small files in [folder], which is made when the first one is written. */
private class FileStore(private val folder: File) : EditorStore {
    override fun read(name: String): String? = try {
        File(folder, name).takeIf { it.isFile }?.readText()
    } catch (failure: IOException) {
        null
    }

    override fun write(name: String, text: String) {
        try {
            folder.mkdirs()
            File(folder, name).writeText(text)
        } catch (failure: IOException) {
            // Not remembered this time; the editor works without.
        }
    }

    override fun pathOf(name: String): String = File(folder, name).invariantSeparatorsPath
}

/** Serves [folder] to editors elsewhere until the program is ended. */
private fun serve(folder: File, servers: List<dev.kpui.editor.model.lsp.LanguageServerSpec>, args: Array<String>) {
    val port = args.firstOrNull { it.startsWith("--port=") }?.removePrefix("--port=")?.toIntOrNull() ?: RemoteProtocol.DEFAULT_PORT
    val listen = args.firstOrNull { it.startsWith("--listen=") }?.removePrefix("--listen=")
    val address = if (listen == null) InetAddress.getLoopbackAddress() else InetAddress.getByName(listen)
    val token = if ("--new-token" in args) newToken() else savedToken()
    val host = RemoteHost(folder.invariantSeparatorsPath, recorded(System.getProperty("user.home")), token, servers, EditorServer::secureBytes) { println(it) }
    val server = EditorServer(host, port, address).start()
    Serving.words(folder.path, address, server.port, token, servers.map { it.name }).forEach(::println)
    Thread.currentThread().join()
}

// Where the token of this machine is, for its user alone to read.
private val tokenFile: File get() = File(System.getProperty("user.home"), ".config/kpui-editor/token")

// Made once, and kept.
private fun savedToken(): String = TokenFile.read(tokenFile) { RemoteProtocol.newToken(EditorServer::secureBytes) }

private fun newToken(): String = TokenFile.renew(tokenFile) { RemoteProtocol.newToken(EditorServer::secureBytes) }

// Connects to a served project, or ends the program with the reason.
private fun openRemote(address: String, token: String): RemoteProject {
    val host = address.substringBeforeLast(':')
    val port = address.substringAfterLast(':', "").toIntOrNull() ?: RemoteProtocol.DEFAULT_PORT
    return try {
        runBlocking {
            RemoteProject.connect({ SocketLspTransport(host, port) }, token, CoroutineScope(Kpui.uiDispatcher + SupervisorJob()), EditorServer::secureBytes)
        }
    } catch (failure: Exception) {
        System.err.println("Could not open $address: ${failure.message}")
        exitProcess(1)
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
