package dev.kpui.examples.android

import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View as AndroidView
import android.view.inputmethod.EditorInfo
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.examples.apps.keyboard.ActionKey
import dev.kpui.examples.apps.keyboard.Capitals
import dev.kpui.examples.apps.keyboard.FieldKind
import dev.kpui.examples.apps.keyboard.KeyboardField
import dev.kpui.examples.apps.keyboard.KeyboardLanguage
import dev.kpui.examples.apps.keyboard.WordList
import dev.kpui.examples.apps.keyboard.KeyboardModel
import dev.kpui.examples.apps.keyboard.KeyboardView
import dev.kpui.examples.apps.keyboard.TextTarget

/**
 * kpui's soft keyboard (APPS-ROADMAP.md, W10): the model and keys of `examples/apps/keyboard`
 * in an input method's window (K15). Turned on in the system's settings, never by itself.
 *
 * It runs in a process of its own (`:keyboard` in the manifest), as `KpuiView.isInputMethod`
 * asks; that process opens no connection and logs nothing typed. With
 * `adb shell setprop log.tag.KpuiKeyboard DEBUG` it logs how long each key took from its press
 * to the field, without the key.
 */
class KeyboardService : InputMethodService() {
    private val model by lazy {
        KeyboardModel(Kpui.settings("keyboard"), loadWords = { language ->
            // Made by scripts/keyboard_words.py from AOSP LatinIME's lists (Apache 2.0).
            val name = if (language == KeyboardLanguage.German) "de" else "en"
            val started = SystemClock.uptimeMillis()
            val list = assets.open("keyboard/$name.txt").use { WordList.parse(it.readBytes().decodeToString()) }
            if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "$name words loaded in ${SystemClock.uptimeMillis() - started} ms")
            list
        })
    }
    private var view: KpuiView? = null

    override fun onCreateInputView(): AndroidView {
        val created = KpuiView(this)
        created.isInputMethod = true
        created.setContent(KeyboardView(model))
        view = created
        return created
    }

    // Shown with a hardware keyboard too (an emulator has one), as the phone's own keyboards are.
    override fun onEvaluateInputViewShown(): Boolean = true

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        view?.computeInsets(outInsets)
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        model.start(fieldOf(info), Target(info))
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        model.finish()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // The caret at the end of the word being typed is the keyboard's own doing; anywhere
        // else the app or a tap moved it.
        val own = model.composing.isNotEmpty() && candidatesEnd >= 0 && newSelStart == candidatesEnd && newSelEnd == candidatesEnd
        if (!own) model.selectionMoved()
    }

    override fun onDestroy() {
        model.release()
        super.onDestroy()
    }

    /** The field as the keyboard sees it, from what the app says of it. */
    private fun fieldOf(info: EditorInfo): KeyboardField {
        val type = info.inputType
        val variation = type and InputType.TYPE_MASK_VARIATION
        val kind = when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_DATETIME -> FieldKind.Number
            InputType.TYPE_CLASS_PHONE -> FieldKind.Phone
            InputType.TYPE_CLASS_TEXT -> when (variation) {
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> FieldKind.Email
                InputType.TYPE_TEXT_VARIATION_URI -> FieldKind.Url
                InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> FieldKind.Password
                else -> FieldKind.Text
            }
            else -> FieldKind.Text
        }
        val options = info.imeOptions
        val multiLine = type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        val action = if (multiLine || options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) {
            ActionKey.Enter
        } else {
            when (options and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_SEND -> ActionKey.Send
                EditorInfo.IME_ACTION_SEARCH -> ActionKey.Search
                EditorInfo.IME_ACTION_GO -> ActionKey.Go
                EditorInfo.IME_ACTION_NEXT -> ActionKey.Next
                EditorInfo.IME_ACTION_PREVIOUS -> ActionKey.Previous
                EditorInfo.IME_ACTION_DONE -> ActionKey.Done
                else -> ActionKey.Enter
            }
        }
        val capitals = when {
            kind != FieldKind.Text -> Capitals.None
            type and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0 -> Capitals.All
            type and InputType.TYPE_TEXT_FLAG_CAP_WORDS != 0 -> Capitals.Words
            type and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0 -> Capitals.Sentences
            else -> Capitals.None
        }
        val learns = kind != FieldKind.Password && options and IME_FLAG_NO_PERSONALIZED_LEARNING == 0
        val suggests = type and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0 &&
            variation != InputType.TYPE_TEXT_VARIATION_FILTER && variation != InputType.TYPE_TEXT_VARIATION_PERSON_NAME
        return KeyboardField(kind, action, capitals, learns, suggests)
    }

    /** The focused field, through the connection the system gives the keyboard for it. */
    private inner class Target(private val info: EditorInfo) : TextTarget {
        // When the finger came down on the key being handled, for the log.
        private var touchedAt = 0L

        override fun compose(text: String) {
            currentInputConnection?.setComposingText(text, 1)
            measured()
        }

        override fun finishComposing() {
            currentInputConnection?.finishComposingText()
        }

        override fun commit(text: String) {
            currentInputConnection?.commitText(text, 1)
            measured()
        }

        override fun deleteBefore(count: Int) {
            val connection = currentInputConnection ?: return
            if (!connection.getSelectedText(0).isNullOrEmpty()) connection.commitText("", 1) else connection.deleteSurroundingTextInCodePoints(count, 0)
            measured()
        }

        override fun textBefore(length: Int): String = currentInputConnection?.getTextBeforeCursor(length, 0)?.toString().orEmpty()

        override fun moveCaret(steps: Int) {
            val key = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(key) }
        }

        override fun capitalHere(): Boolean = (currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0) != 0

        override fun perform(action: ActionKey) {
            if (action == ActionKey.Enter) {
                sendKeyChar('\n')
            } else {
                currentInputConnection?.performEditorAction(info.imeOptions and EditorInfo.IME_MASK_ACTION)
            }
        }

        override fun keyFeedback() {
            touchedAt = SystemClock.uptimeMillis()
            view?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }

        private fun measured() {
            if (touchedAt != 0L && Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "key to field ${SystemClock.uptimeMillis() - touchedAt} ms")
            }
            touchedAt = 0L
        }
    }

    private companion object {
        const val TAG = "KpuiKeyboard"

        // EditorInfo's constant from API 26 on; the flag is only read, so older systems never set it.
        const val IME_FLAG_NO_PERSONALIZED_LEARNING = 0x1000000
    }
}
