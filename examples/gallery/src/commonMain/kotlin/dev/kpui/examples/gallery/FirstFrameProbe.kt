package dev.kpui.examples.gallery

import dev.kpui.Element
import dev.kpui.View
import dev.kpui.child
import dev.kpui.div
import dev.kpui.sizeFull

/**
 * Shows [content] and calls [done] once, on the UI thread, after the first frame that showed it:
 * for measuring how long a program takes from its start to its first picture. The coroutine is
 * started while the frame is rendered, and the UI thread gets to it only once that frame is
 * drawn and shown. The desktop and native examples run it with `--startup`.
 */
class FirstFrameProbe(private val content: View, private val done: () -> Unit) : View() {
    private var started = false

    override fun render(): Element {
        if (!started) {
            started = true
            launch { done() }
        }
        return div { sizeFull(); child(content) }
    }
}
