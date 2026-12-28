package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.editor.model.EditorSettings

/**
 * Two texts that somebody put beside each other, over the editors: the clipboard and the file in
 * front, or two files of the project. Escape shows the editors again.
 */
class OwnComparison internal constructor(private val settings: () -> EditorSettings, private val onClose: () -> Unit) : View() {
    private val compared = object : DiffSource {
        override val path: String? get() = this@OwnComparison.name
        override val title: String get() = this@OwnComparison.title
        override val fontSize: Float get() = settings().fontSize
        override val tabSize: Int get() = settings().tabSize
        override fun close() = onClose()
        override fun buttons(row: Div, height: Px) {}
    }
    private val shown = DiffView(compared)
    private val focus = FocusHandle()

    // Its end says which language the texts are in.
    private var name: String by state("")

    /** What is compared with what. */
    var title: String by state("")
        private set

    internal val diff get() = shown.diff

    /** Shows what differs between [old] and [new], called [from] and [to]. */
    internal fun show(from: String, old: DiffSide, to: String, new: DiffSide) {
        name = to
        title = "$from → $to"
        focus.focus()
        launch { shown.compare(to, keepOpened = false, old, new) }
    }

    override fun render(): Element = div {
        id("ownComparison")
        col(); sizeFull(); minW(0.px); minH(0.px); trackFocus(focus)
        onKeyDown { event -> if (event.key == Keys.Escape) onClose() else event.propagate() }
        child(shown)
    }
}
