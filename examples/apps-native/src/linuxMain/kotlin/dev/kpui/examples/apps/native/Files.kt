package dev.kpui.examples.apps.native

import dev.kpui.Kpui
import dev.kpui.examples.apps.ClockDates
import dev.kpui.examples.apps.files.FileItem
import dev.kpui.examples.apps.files.FilesModel
import dev.kpui.examples.apps.files.FilesPlatform
import dev.kpui.examples.apps.files.FilesView
import dev.kpui.examples.apps.files.startsWhenOpened
import dev.kpui.examples.platform.systemClock
import dev.kpui.native.application
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.posix.X_OK
import platform.posix.access
import platform.posix.mkdtemp

/**
 * The files app. Without arguments it shows a made-up phone storage, written into a folder of its
 * own that goes when the window closes; `--folder=` names a folder of the user's, under the same
 * argument as in the JVM's desktop app, whose trash it shares. It makes no zip files yet.
 */
fun files(args: Array<String>) {
    prepare()
    // From the root on, which is how the desktop is told of a file; a folder that is not there is said in the window.
    val named = argument(args, "folder")?.let { given -> runCatching { FileSystem.SYSTEM.canonicalize(given.toPath()).toString() }.getOrDefault(given) }
    val folder = named ?: madeUpFolder()
    try {
        val source = LinuxFiles(folder, if (named == null) "Internal storage" else folder.substringAfterLast('/').ifEmpty { "/" }, madeUp = named == null)
        if (named == null) source.writeSamples(systemClock.now())
        val model = FilesModel(source, Kpui.settings("files"), ClockDates(), OpensFiles(folder))
        application {
            window(title = "Files", width = 420, height = 800) { FilesView(model) }.onClosed = { model.release() }
            model.start()
        }
    } finally {
        // Also when no window could be opened: the made-up files are nobody's.
        if (named == null) runCatching { FileSystem.SYSTEM.deleteRecursively(folder.toPath()) }
    }
}

private fun madeUpFolder(): String = memScoped {
    mkdtemp("/tmp/kpui-files-XXXXXX".cstr.ptr)?.toKString() ?: error("no folder for the made-up files could be made in /tmp")
}

/** What the files app asks of a Linux desktop: a file of the folder [root] shown in the program the user has for it. */
internal class OpensFiles(private val root: String, private val show: (String) -> Boolean = ::openAddress) : FilesPlatform {
    // The desktop shows a file in its program; what it would start instead stays shut.
    override fun open(item: FileItem): Boolean {
        val path = "$root/${item.path}"
        if (startsWhenOpened(item.name, marked = !item.folder && access(path, X_OK) == 0)) return false
        return show(path)
    }
}
