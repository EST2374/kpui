package dev.kpui.editor.native

import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.Shells
import dev.kpui.editor.model.WindowsBrowser
import dev.kpui.editor.model.WindowsProjectFs
import dev.kpui.editor.model.WindowsShells
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.ServerCommand
import dev.kpui.editor.model.lsp.WindowsLspTransport
import dev.kpui.editor.model.windowsVariable
import dev.kpui.editor.native.memory.kpui_working_set
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.value
import kotlinx.coroutines.runBlocking
import platform.windows.CreateDirectoryW
import platform.windows.GetFullPathNameW

internal actual val System: EditorSystem = object : EditorSystem {
    override val fs: ProjectFs get() = WindowsProjectFs

    // Without a pseudo-console (Windows 10 before 1809) the terminal says it has no shell.
    override val shells: Shells? get() = WindowsShells.takeIf { it.available }

    override val home: String get() =
        PathText.normalize(windowsVariable("USERPROFILE") ?: ((windowsVariable("HOMEDRIVE") ?: "C:") + (windowsVariable("HOMEPATH") ?: "\\")))

    // Against the working directory, with dots resolved; links stay, as Explorer shows them.
    override fun absolute(path: String): String = memScoped {
        val size = 32_768
        val buffer = allocArray<UShortVar>(size)
        val length = GetFullPathNameW(path.replace('/', '\\'), size.toUInt(), buffer, null)
        PathText.normalize(if (length in 1u..<size.toUInt()) buffer.toKStringFromUtf16() else path)
    }

    override fun isDirectory(path: String): Boolean = runBlocking { WindowsProjectFs.isFolder(path) } == true

    override fun exists(path: String): Boolean = runBlocking { WindowsProjectFs.isFolder(path) } != null

    // The user's profile is only the user's already: nothing else to say about who may read it.
    override fun makeFolders(folder: String) {
        var parent: String? = PathText.normalize(folder)
        val missing = ArrayList<String>()
        while (parent != null && !exists(parent)) {
            missing += parent
            parent = PathText.parent(parent)
        }
        for (made in missing.asReversed()) CreateDirectoryW(made.replace('/', '\\'), null)
    }

    // The working set now and at its peak, Windows' counterparts of VmRSS and VmHWM.
    override fun memory(): String = memScoped {
        val now = alloc<ULongVar>()
        val peak = alloc<ULongVar>()
        if (kpui_working_set(now.ptr, peak.ptr) == 0) return@memScoped ""
        "WorkingSet: ${now.value / 1024u} kB, PeakWorkingSet: ${peak.value / 1024u} kB"
    }

    override fun openUrl(url: String) = WindowsBrowser.open(url)

    override fun server(command: ServerCommand, log: (String) -> Unit): LanguageServerSpec = WindowsLspTransport.spec(command, log)
}
