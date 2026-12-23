package dev.kpui.keyboard.check

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import dev.kpui.*
import dev.kpui.android.setKpuiContent

/**
 * One text field of kpui's, for the keyboard under test to type into: the other end of the same
 * conversation, kpui's own `InputConnection` (roadmap M7), which reports its caret in its own
 * time. It notes its changes as [FieldActivity] does. The field takes its focus, and brings the
 * keyboard up, when it is tapped, as a user does it ([TypingCheck] taps it); with the kind
 * `kpui-auto` it takes the focus by itself as it appears, before its window has the input
 * focus, which is the other way a field comes to the keyboard.
 */
class KpuiFieldActivity : Activity(), CheckedField {
    private class Field(private val focused: Boolean) : View() {
        var text by state("")
        val changes = ArrayList<LongArray>()
        private val themes = Themes()

        override fun render(): Element = themed(themes) {
            col(); sizeFull(); p(12.px); pt((12f + SystemAppearance.safeArea.top).px); bg(theme.palette.window)
            textArea(text, minLines = 8, style = { wFull(); if (focused) autoFocus() }) {
                text = it
                synchronized(changes) { changes.add(longArrayOf(SystemClock.uptimeMillis(), it.length.toLong())) }
            }
        }
    }

    private val content by lazy { Field(intent.getStringExtra(FieldActivity.KIND) == AUTO_FOCUS) }

    override val changes: ArrayList<LongArray> get() = content.changes

    override val typed: String get() = content.text

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { content }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    companion object {
        /** The kind of field that takes the focus as it appears, without a tap. */
        const val AUTO_FOCUS = "kpui-auto"
    }
}
