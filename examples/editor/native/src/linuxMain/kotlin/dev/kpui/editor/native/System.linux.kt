package dev.kpui.editor.native

import dev.kpui.editor.model.FolderHistoryStore
import dev.kpui.editor.model.HistoryStore
import dev.kpui.editor.model.PosixBrowser
import dev.kpui.editor.model.PosixPowerProfile
import dev.kpui.editor.model.PosixProjectFs
import dev.kpui.editor.model.PosixShells
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.debug.ByteLinks
import dev.kpui.editor.model.debug.PosixLinks
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.PosixLspTransport
import dev.kpui.editor.model.lsp.ServerCommand
import dev.kpui.editor.pdf.Pdfs
import dev.kpui.editor.pdf.PopplerPdfs
import dev.kpui.editor.pdf.PosixConverters
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.posix.F_OK
import platform.posix.PATH_MAX
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.access
import platform.posix.fclose
import platform.posix.fgets
import platform.posix.fopen
import platform.posix.getenv
import platform.posix.mkdir
import platform.posix.realpath
import platform.posix.stat

internal actual val System: EditorSystem = object : EditorSystem {
    override val fs: ProjectFs get() = PosixProjectFs
    override val shells: Shells get() = PosixShells
    override val links: ByteLinks get() = PosixLinks
    override val pdfs: Pdfs = PopplerPdfs(PosixConverters)
    override val home: String get() = getenv("HOME")?.toKString()?.takeIf { it.startsWith('/') } ?: "/"

    // The same folder as the JVM's program has.
    override val history: HistoryStore get() = FolderHistoryStore("$home/.local/state/kpui-editor/history")

    // The path with links and dots resolved, as the JVM's File.absoluteFile.normalize() gives it;
    // a path that does not exist is made absolute against the working directory.
    override fun absolute(path: String): String = memScoped {
        val resolved = allocArray<ByteVar>(PATH_MAX)
        realpath(path, resolved)?.toKString() ?: run {
            if (path.startsWith('/')) path else (realpath(".", resolved)?.toKString() ?: ".") + "/" + path
        }
    }

    override fun isDirectory(path: String): Boolean = memScoped {
        val info = alloc<stat>()
        stat(path, info.ptr) == 0 && (info.st_mode.toInt() and S_IFMT) == S_IFDIR
    }

    override fun exists(path: String): Boolean = access(path, F_OK) == 0

    override fun makeFolders(folder: String) {
        // 448 is 0700.
        var made = ""
        for (part in folder.split('/').filter { it.isNotEmpty() }) {
            made += "/$part"
            mkdir(made, 448u)
        }
    }

    // VmRSS and VmHWM from the kernel's account of the process.
    override fun memory(): String {
        val file = fopen("/proc/self/status", "r") ?: return ""
        val memory = ArrayList<String>()
        memScoped {
            val line = allocArray<ByteVar>(256)
            while (fgets(line, 256, file) != null) {
                val text = line.toKString().trim()
                if (text.startsWith("VmRSS") || text.startsWith("VmHWM")) memory.add(text.replace(Regex("\\s+"), " "))
            }
        }
        fclose(file)
        return memory.joinToString(", ")
    }

    override fun watchPower(onChange: (saving: Boolean) -> Unit) {
        PosixPowerProfile(onChange = onChange)
    }

    override fun openUrl(url: String) = PosixBrowser.open(url)

    override fun server(command: ServerCommand, log: (String) -> Unit): LanguageServerSpec = PosixLspTransport.spec(command, log)
}
