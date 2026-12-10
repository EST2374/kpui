package dev.kpui.editor.desktop

import dev.kpui.*
import dev.kpui.desktop.application
import dev.kpui.editor.model.NioProjectFs
import dev.kpui.editor.ui.EditorView
import dev.kpui.editor.ui.SampleCode
import java.io.File

/**
 * The editor of roadmap track E in a window: `kpui-editor path/to/File.kt` edits that file
 * (stage E1) and Ctrl+S saves it. Without an argument it shows a sample of Kotlin, which has
 * nowhere to be saved. Ctrl+Shift+I shows kpui's inspector.
 */
fun main(args: Array<String>) {
    Kpui.keymap.bind("ctrl-shift-i", ToggleInspector)
    val path = args.firstOrNull { !it.startsWith("--") }
    application {
        val editor = EditorView(NioProjectFs)
        window(title = "kpui Editor", width = 1000, height = 760) { editor }
        if (path != null) {
            editor.open(File(path).absolutePath)
        } else {
            editor.show("Sample.kt", SampleCode.kotlin)
        }
    }
}
