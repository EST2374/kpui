package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.Tokenizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The editor of stage E0: one file, read-only, under a bar with its name and size. [open] reads
 * a file through [fs]; [show] puts text in directly, as tests and benchmarks do. The IDE shell
 * (E2) and the phone shell (EM2) will embed the same [code] view.
 */
class EditorView(private val fs: ProjectFs? = null) : View() {
    /** The name of the file shown, or `null` before one was opened. */
    var fileName: String? by state(null)
        private set

    /** What went wrong opening the last file, shown instead of it. */
    var error: String? by state(null)
        private set

    /** Whether a file is being read. */
    var loading: Boolean by state(false)
        private set

    /**
     * Asks the user for a file, through what the platform has (the system's file picker on
     * Android), and calls [open] with it. With a handler the bar shows an Open button, and an
     * editor without a file offers it in the middle.
     */
    var onOpenFile: (() -> Unit)? by state(null)

    /** The code view, with the text and how it is coloured. */
    val code = CodeView()

    /** Shows [text] as the content of a file named [name]; its extension picks the highlighting. */
    fun show(name: String, text: String) = show(name, Rope.of(text))

    private var opened = 0

    private fun show(name: String, rope: Rope) {
        code.tokenizer = Tokenizer.forFile(name)
        code.rope = rope
        code.documentKey = ++opened
        fileName = name
        error = null
        loading = false
    }

    /** Reads the file at [path] through the [ProjectFs] this view was made with, and shows it. */
    fun open(path: String) {
        val files = checkNotNull(fs) { "This EditorView was made without a ProjectFs" }
        loading = true
        launch {
            var name = path.substringAfterLast('/').substringAfterLast('\\')
            try {
                name = files.displayName(path)
                // Building the rope of a large file takes milliseconds too: off the UI thread.
                val rope = withContext(Dispatchers.Default) { Rope.of(files.read(path)) }
                show(name, rope)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fileName = name
                error = failure.message ?: failure::class.simpleName ?: "Could not read the file"
                loading = false
            }
        }
    }

    override fun render(): Element {
        val name = fileName
        val problem = error
        val busy = loading
        val lines = code.rope.lineCount
        val pick = onOpenFile
        val palette = theme.palette
        // A surface keeps the bar and the code clear of a phone's status and navigation bars.
        val root = surface()
        root.apply {
            col()
            div {
                row(); itemsCenter(); gap(12.px); px(12.px); h(32.px); shrink0()
                bg(palette.surface); borderB(1.px); borderColor(palette.border)
                text(name ?: "No file") { medium() }
                spacer()
                val status = when {
                    busy -> "Opening…"
                    problem != null -> ""
                    name == null -> ""
                    lines == 1 -> "1 line"
                    else -> "$lines lines"
                }
                text(status) { color(palette.textMuted) }
                if (pick != null) button("Open", ButtonVariant.Ghost) { h(28.px); onClick { pick() } }
            }
            if (problem != null) {
                div { p(16.px); text(problem) { color(palette.danger) } }
            } else if (name == null && !busy && pick != null) {
                div {
                    col(); flex1(); center(); gap(12.px)
                    text("No file open") { color(palette.textMuted) }
                    button("Open a file", ButtonVariant.Primary) { onClick { pick() } }
                }
            } else {
                child(code)
            }
        }
        return root
    }
}
