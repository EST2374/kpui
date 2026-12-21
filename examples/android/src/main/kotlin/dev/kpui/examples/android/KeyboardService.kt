package dev.kpui.examples.android

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.util.Log
import android.view.View as AndroidView
import dev.kpui.*
import dev.kpui.android.KpuiView

/**
 * The check of roadmap K15: a small soft keyboard drawn with kpui, to see that a `KpuiView`
 * works in an input method's window and to measure how long a touch takes to reach the app.
 * The keyboard of W10 (APPS-ROADMAP.md) grows from here; this one has letters, a space and a
 * backspace, nothing more.
 *
 * It runs in a process of its own (`:keyboard` in the manifest), as `KpuiView.isInputMethod`
 * asks. Each key logs the time from its touch to `commitText` under the tag `KpuiKeyboard`;
 * nothing typed is logged.
 */
class KeyboardService : InputMethodService() {
    private var view: KpuiView? = null

    override fun onCreateInputView(): AndroidView {
        val created = KpuiView(this)
        created.isInputMethod = true
        created.setContent(CheckKeyboard(::type, ::delete))
        view = created
        return created
    }

    // Shown with a hardware keyboard too (an emulator has one), as the phone's own keyboards are.
    override fun onEvaluateInputViewShown(): Boolean = true

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        view?.computeInsets(outInsets)
    }

    private fun type(text: String, touchMillis: Long) {
        val connection = currentInputConnection ?: return
        connection.commitText(text, 1)
        log(touchMillis)
    }

    private fun delete(touchMillis: Long) {
        val connection = currentInputConnection ?: return
        if (connection.getSelectedText(0).isNullOrEmpty()) connection.deleteSurroundingText(1, 0) else connection.commitText("", 1)
        log(touchMillis)
    }

    /** The touch's time is Android's `MotionEvent.getEventTime`, on the uptime clock. */
    private fun log(touchMillis: Long) {
        Log.i("KpuiKeyboard", "touch to commit ${SystemClock.uptimeMillis() - touchMillis} ms")
    }
}

/** The keys; [type] and [delete] get the time of the touch that pressed them. */
private class CheckKeyboard(
    private val type: (String, Long) -> Unit,
    private val delete: (Long) -> Unit,
) : View() {
    /** The keys that fingers hold, with where they are, for their previews. */
    private var held by state(emptyMap<Int, Pair<String, Rect>>())

    override fun render(): Element = div {
        val palette = theme.palette
        col(); wFull()
        // Room for the previews above the top row: drawn over the app, which stays where it is.
        div { h(PREVIEW.px) }
        div {
            col(); gap(6.px); px(4.px); pt(8.px)
            pb((8f + SystemAppearance.safeArea.bottom).px)
            bg(palette.window)
            inputMethodArea()
            for (row in ROWS) div {
                row(); gap(4.px)
                for (key in row) key(key.toString(), palette)
            }
            div {
                row(); gap(4.px)
                key(" ", palette, wide = true)
                key(BACKSPACE, palette)
            }
        }
        for ((label, bounds) in held.values) {
            if (label == " " || label == BACKSPACE) continue
            div {
                absolute(); left((bounds.x - 6f).px); top((bounds.y - PREVIEW).px)
                w((bounds.width + 12f).px); h((PREVIEW + 4f).px)
                rounded(12.px); bg(palette.surfacePressed); col(); center()
                text(label) { size(26.px) }
            }
        }
    }

    private fun ParentElement.key(label: String, palette: Palette, wide: Boolean = false) = div {
        h(KEY.px); flex1(); if (wide) grow(5f); col(); center()
        rounded(8.px); bg(palette.surface)
        text(if (label == " ") "space" else label) { size(if (label == " ") 14.px else 20.px) }
        onTouch { event ->
            when (event.phase) {
                TouchPhase.Down -> {
                    // Written before anything is drawn: the app sees it within this touch.
                    if (label == BACKSPACE) delete(event.timeMillis) else type(label, event.timeMillis)
                    held = held + (event.pointerId to (label to event.bounds))
                }
                TouchPhase.Up, TouchPhase.Cancel -> held = held - event.pointerId
                TouchPhase.Move -> Unit
            }
        }
        onClick { if (label == BACKSPACE) delete(SystemClock.uptimeMillis()) else type(label, SystemClock.uptimeMillis()) }
    }

    private companion object {
        const val PREVIEW = 56f
        const val KEY = 48f
        const val BACKSPACE = "⌫"
        val ROWS = listOf("qwertzuiop", "asdfghjkl", "yxcvbnm")
    }
}
