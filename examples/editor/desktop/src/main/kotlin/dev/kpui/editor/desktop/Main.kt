package dev.kpui.editor.desktop

import dev.kpui.*
import dev.kpui.desktop.application
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.model.projectRoot
import dev.kpui.editor.model.lsp.ProcessLspTransport
import dev.kpui.editor.model.lsp.ServerCommand
import dev.kpui.editor.model.remote.EditorServer
import dev.kpui.editor.model.remote.RemoteHost
import dev.kpui.editor.model.remote.RemoteProject
import dev.kpui.editor.model.remote.RemoteProtocol
import dev.kpui.editor.model.remote.SocketLspTransport
import dev.kpui.editor.ui.IdeView
import dev.kpui.editor.ui.OpenedProbe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetAddress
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
 * Remote projects (stage EM4): `--serve` serves the folder to the editor on a phone instead
 * of opening a window, on port 7341 of this machine only (`--port=`, and `--listen=0.0.0.0` for
 * the network); it prints the token the phone asks for, which stays the same across starts.
 * `--remote=host:port --token=...` opens such a served project in a window here, as the phone
 * does.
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
    if ("--serve" in args) {
        // Only the servers that are there: the phone offers what it is told about.
        val installed = commands.filter { ProcessLspTransport.find(it.command.first()) != null }
        serve(folder, installed.map { ProcessLspTransport.spec(it, log) }, args)
        return
    }
    val remote = args.firstOrNull { it.startsWith("--remote=") }?.removePrefix("--remote=")
    val project = remote?.let { openRemote(it, args.firstOrNull { a -> a.startsWith("--token=") }?.removePrefix("--token=").orEmpty()) }
    application {
        val ide = if (project != null) IdeView(project.fs, project.root, project.servers) else IdeView(NioProjectFs, folder.path, servers)
        val file = given.path.takeIf { given.isFile }
        window(title = "kpui Editor — ${folder.name}", width = 1200, height = 800) {
            if (startup) OpenedProbe(ide, file) { reportAndExit() } else ide
        }
        if (file != null) ide.open(file)
    }
}

/** Serves [folder] to editors elsewhere until the program is ended. */
private fun serve(folder: File, servers: List<dev.kpui.editor.model.lsp.LanguageServerSpec>, args: Array<String>) {
    val port = args.firstOrNull { it.startsWith("--port=") }?.removePrefix("--port=")?.toIntOrNull() ?: RemoteProtocol.DEFAULT_PORT
    val listen = args.firstOrNull { it.startsWith("--listen=") }?.removePrefix("--listen=")
    val address = if (listen == null) InetAddress.getLoopbackAddress() else InetAddress.getByName(listen)
    val token = savedToken()
    val host = RemoteHost(folder.path, NioProjectFs, token, servers, EditorServer::secureBytes) { println(it) }
    val server = EditorServer(host, port, address).start()
    println("Serving ${folder.path} on ${address.hostAddress}:${server.port}")
    println("Token: $token")
    println("Language servers: ${servers.joinToString { it.name }.ifEmpty { "none installed" }}")
    if (listen == null) println("From a phone on USB: adb reverse tcp:${server.port} tcp:${server.port}, then connect to 127.0.0.1:${server.port}")
    Thread.currentThread().join()
}

// The token of this machine, made once and kept where only its user can read it.
private fun savedToken(): String {
    val file = File(System.getProperty("user.home"), ".config/kpui-editor/token")
    file.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.length >= 16 }?.let { return it }
    val token = RemoteProtocol.newToken(EditorServer::secureBytes)
    file.parentFile.mkdirs()
    file.writeText(token + "\n")
    file.setReadable(false, false)
    file.setReadable(true, true)
    file.setWritable(false, false)
    file.setWritable(true, true)
    return token
}

// Connects to a served project, or ends the program with the reason.
private fun openRemote(address: String, token: String): RemoteProject {
    val host = address.substringBeforeLast(':')
    val port = address.substringAfterLast(':', "").toIntOrNull() ?: RemoteProtocol.DEFAULT_PORT
    return try {
        runBlocking { RemoteProject.connect({ SocketLspTransport(host, port) }, token, CoroutineScope(Kpui.uiDispatcher + SupervisorJob())) }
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
