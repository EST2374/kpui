package dev.kpui.editor.desktop

import dev.kpui.*
import dev.kpui.desktop.application
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.ui.IdeView
import java.io.File

/**
 * The editor of roadmap track E in a window, as an IDE (stage E2): `kpui-editor path/to/project`
 * opens a folder in the tree, `kpui-editor path/to/File.kt` the folder it is in with that file
 * open; without an argument the folder it was started in. Ctrl+S saves, Ctrl+W closes a tab.
 * Ctrl+Shift+I shows kpui's inspector.
 */
fun main(args: Array<String>) {
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    val given = File(args.firstOrNull { !it.startsWith("--") } ?: ".").absoluteFile.normalize()
    val folder = if (given.isDirectory) given else given.parentFile
    application {
        val ide = IdeView(NioProjectFs, folder.path)
        window(title = "kpui Editor — ${folder.name}", width = 1200, height = 800) { ide }
        if (given.isFile) ide.open(given.path)
    }
}
