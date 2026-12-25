package dev.kpui.examples.keyboard.android

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Paint
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View as AndroidView
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.examples.keyboard.ActionKey
import dev.kpui.examples.keyboard.Capitals
import dev.kpui.examples.keyboard.CaretKeys
import dev.kpui.examples.keyboard.Copied
import dev.kpui.examples.keyboard.EditKey
import dev.kpui.examples.keyboard.EmojiList
import dev.kpui.examples.keyboard.KeySound
import dev.kpui.examples.keyboard.KeyTick
import dev.kpui.examples.keyboard.FieldKind
import dev.kpui.examples.keyboard.KeyboardField
import dev.kpui.examples.keyboard.KeyboardLanguage
import dev.kpui.examples.keyboard.WordList
import dev.kpui.examples.keyboard.KeyboardModel
import dev.kpui.examples.keyboard.KeyboardView
import dev.kpui.examples.keyboard.OwnEdits
import dev.kpui.examples.keyboard.TextTarget
import dev.kpui.examples.keyboard.endsWordAt
import dev.kpui.examples.keyboard.fieldReported

/**
 * kpui's soft keyboard (APPS-ROADMAP.md, W10): the model and keys of `examples/keyboard`
 * in an input method's window (K15). Turned on in the system's settings, never by itself.
 *
 * Its app is its own package, so it runs in a process of its own, as `KpuiView.isInputMethod`
 * asks, with no activity of another app beside it; the package has no network permission and
 * logs nothing typed. With
 * `adb shell setprop log.tag.KpuiKeyboard DEBUG` it logs how long each key took from its press
 * to the field, without the key.
 */
class KeyboardService : InputMethodService() {
    private val model by lazy { keyboardModel(this) }
    private var view: KpuiView? = null

    // Where the keyboard's edits leave the caret, to know the field's late reports of them.
    private val edits = OwnEdits()

    // Whether the field last reported a selection, which a backspace deletes whole. Kept from
    // the reports, so that a backspace need not ask the app (and wait for it) every time.
    private var selected = false

    // How many of the keys pressed without a field the log was told of.
    private var reportedWithoutField = 0

    // The field typed into, while the keyboard is up.
    private var written: Target? = null

    private val clipboard by lazy { getSystemService(ClipboardManager::class.java) }

    // Something was copied while the keyboard is up. Asked for only then: what is copied while
    // it is away is looked at when it comes up, and not at all where that was long ago.
    private val clips = ClipboardManager.OnPrimaryClipChangedListener { model.copiedChanged() }

    override fun onCreateInputView(): AndroidView {
        measureScreen(resources.configuration)
        val created = KpuiView(this)
        created.isInputMethod = true
        created.setContent(KeyboardView(model))
        view = created
        return created
    }

    // Held sideways, Android would cover the app with a field of its own above the keyboard. This
    // one leaves the app's field in sight instead ([KeyboardModel.low]).
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onConfigurationChanged(newConfig: Configuration) {
        measureScreen(newConfig)
        super.onConfigurationChanged(newConfig)
        colorSystemIcons(newConfig)
    }

    override fun onWindowShown() {
        super.onWindowShown()
        colorSystemIcons(resources.configuration)
    }

    // The system draws its buttons (hide, next keyboard) below the keys, white unless it is told
    // that the keyboard is light there; it is as light or dark as the system is.
    private fun colorSystemIcons(configuration: Configuration) {
        val night = configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val light = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.window?.insetsController?.setSystemBarsAppearance(if (night) 0 else light, light)
    }

    private fun measureScreen(configuration: Configuration) =
        model.screen(configuration.screenWidthDp.toFloat(), configuration.screenHeightDp.toFloat())

    // Shown with a hardware keyboard too (an emulator has one), as the phone's own keyboards are.
    override fun onEvaluateInputViewShown(): Boolean = true

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        view?.computeInsets(outInsets)
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        edits.start(if (info.initialSelStart == info.initialSelEnd) info.initialSelStart else -1)
        selected = info.initialSelStart != info.initialSelEnd
        if (model.keysWithoutField != reportedWithoutField) {
            Log.w(TAG, "${model.keysWithoutField - reportedWithoutField} keys pressed with no field to write to")
            reportedWithoutField = model.keysWithoutField
        }
        val created = Target(info)
        if (written == null) clipboard.addPrimaryClipChangedListener(clips)
        written = created
        model.start(fieldOf(info), created)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        if (written != null) clipboard.removePrimaryClipChangedListener(clips)
        written = null
        model.finish()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selected = newSelStart != newSelEnd
        // Its own edits' reports are told from a caret the app or a tap moved, however late
        // they come (typing fast, a space's report comes after the next letter).
        model.fieldReported(edits, newSelStart, newSelEnd, candidatesStart, candidatesEnd, SystemClock.uptimeMillis())
        written?.carets?.moved(newSelStart - oldSelStart, SystemClock.uptimeMillis())
    }

    // The model stays for the process (the settings share it), so it is not released here.

    /** The field as the keyboard sees it, from what the app says of it. */
    private fun fieldOf(info: EditorInfo): KeyboardField {
        val type = info.inputType
        val variation = type and InputType.TYPE_MASK_VARIATION
        val kind = when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_DATETIME -> FieldKind.Number
            InputType.TYPE_CLASS_PHONE -> FieldKind.Phone
            // Code, as kpui's editor describes it (TextKind.Code): several lines of web text that
            // asks for no corrections. Other apps' code fields look like any text.
            InputType.TYPE_CLASS_TEXT if variation == InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT &&
                type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 && type and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT == 0 -> FieldKind.Code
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
        /** The space bar's arrows, which wait for the field's reports ([onUpdateSelection]). */
        val carets = CaretKeys(object : CaretKeys.Field {
            override fun before(length: Int): CharSequence? = currentInputConnection?.getTextBeforeCursor(length, 0)

            override fun after(length: Int): CharSequence? = currentInputConnection?.getTextAfterCursor(length, 0)

            override fun press(key: EditKey) {
                sendDownUpKeyEvents(codeOf(key))
                edits.lost()
            }
        })

        // When the finger came down on the key being handled, for the log.
        private var touchedAt = 0L

        override fun compose(text: String) {
            carets.stop()
            currentInputConnection?.setComposingText(text, 1)
            edits.composed(text.length, SystemClock.uptimeMillis())
            measured()
        }

        override fun finishComposing() {
            currentInputConnection?.finishComposingText()
            edits.finished(SystemClock.uptimeMillis())
        }

        override fun commit(text: String) {
            carets.stop()
            currentInputConnection?.commitText(text, 1)
            edits.committed(text.length, SystemClock.uptimeMillis())
            measured()
        }

        override fun deleteBefore(count: Int) {
            carets.stop()
            val connection = currentInputConnection ?: return
            if (selected) {
                connection.commitText("", 1)
                // Where the selection began is not known here.
                edits.lost()
            } else {
                connection.deleteSurroundingTextInCodePoints(count, 0)
                // In code points, where the field counts UTF-16 units: an emoji deleted is
                // reported two further back, and that report tells the place again.
                edits.deleted(count, SystemClock.uptimeMillis())
            }
            measured()
        }

        override fun textBefore(length: Int): String = currentInputConnection?.getTextBeforeCursor(length, 0)?.toString().orEmpty()

        override fun textAfter(length: Int): String = currentInputConnection?.getTextAfterCursor(length, 0)?.toString().orEmpty()

        override fun takeUp(word: String): Boolean {
            val connection = currentInputConnection ?: return false
            // The region is told in places of the whole text, and one that is off would have the
            // next letter written over other words. So the field says where it is, after every
            // edit so far, and what is there; without that the word stays as it is.
            val end = if (Build.VERSION.SDK_INT >= 31) {
                val around = connection.getSurroundingText(word.length, 1, 0) ?: return false
                if (around.offset < 0 || !endsWordAt(around.text, around.selectionStart, around.selectionEnd, word)) return false
                around.offset + around.selectionStart
            } else {
                val all = connection.getExtractedText(ExtractedTextRequest(), 0) ?: return false
                if (!endsWordAt(all.text ?: return false, all.selectionStart, all.selectionEnd, word)) return false
                all.startOffset + all.selectionStart
            }
            carets.stop()
            if (!connection.setComposingRegion(end - word.length, end)) return false
            edits.takenUp(word.length, end, SystemClock.uptimeMillis())
            return true
        }

        override fun moveCaret(steps: Int) = carets.columns(steps, SystemClock.uptimeMillis())

        override fun moveCaretLines(steps: Int) = carets.lines(steps, SystemClock.uptimeMillis())

        override fun capitalHere(): Boolean = (currentInputConnection?.getCursorCapsMode(info.inputType) ?: 0) != 0

        override fun perform(action: ActionKey) {
            carets.stop()
            // A new line, or a field left: the app says where the caret is then.
            edits.lost()
            if (action == ActionKey.Enter) {
                sendKeyChar('\n')
            } else {
                currentInputConnection?.performEditorAction(info.imeOptions and EditorInfo.IME_MASK_ACTION)
            }
        }

        override fun press(key: EditKey, control: Boolean) {
            carets.stop()
            sendKey(codeOf(key), if (control) KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON else 0)
            edits.lost()
            measured()
        }

        private fun codeOf(key: EditKey): Int = when (key) {
            EditKey.Tab -> KeyEvent.KEYCODE_TAB
            EditKey.Escape -> KeyEvent.KEYCODE_ESCAPE
            EditKey.Left -> KeyEvent.KEYCODE_DPAD_LEFT
            EditKey.Up -> KeyEvent.KEYCODE_DPAD_UP
            EditKey.Down -> KeyEvent.KEYCODE_DPAD_DOWN
            EditKey.Right -> KeyEvent.KEYCODE_DPAD_RIGHT
        }

        override fun pressWithControl(letter: Char) {
            if (letter !in 'a'..'z') return
            carets.stop()
            edits.lost()
            sendKey(KeyEvent.KEYCODE_A + (letter - 'a'), KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)
        }

        /**
         * A key down and up with [meta] held, as a hardware keyboard sends it, but said to come
         * from a soft one, as [sendDownUpKeyEvents] does: an arrow from a hardware keyboard ends
         * the app's touch mode, and some apps move their focus with that arrow instead of the caret.
         */
        private fun sendKey(code: Int, meta: Int) {
            val connection = currentInputConnection ?: return
            val now = SystemClock.uptimeMillis()
            val flags = KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE
            for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                connection.sendKeyEvent(KeyEvent(now, now, action, code, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags))
            }
        }

        override fun copied(): Copied? {
            // Android says when something was copied from version 8 on.
            if (Build.VERSION.SDK_INT < 26) return null
            // What it is comes first: the text itself is read only where it will be offered.
            val about = clipboard.primaryClipDescription ?: return null
            val age = System.currentTimeMillis() - about.timestamp
            if (age !in 0 until Copied.OFFERED_MILLIS || !about.hasMimeType("text/*")) return null
            val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text ?: return null
            // One call to the app takes a megabyte at most, together with all others under way.
            if (text.length > MOST_COPIED) return null
            return Copied(text.toString(), about.timestamp, age, secret = about.extras?.getBoolean(IS_SENSITIVE) == true)
        }

        override fun openSettings() {
            requestHideSelf(0)
            startActivity(Intent(this@KeyboardService, KeyboardSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        override fun keyFeedback(tick: KeyTick) {
            touchedAt = SystemClock.uptimeMillis()
            view?.playTick(tick)
        }

        override fun keySound(sound: KeySound) = playKeySound(sound)

        override fun caretFeedback() {
            view?.performHapticFeedback(
                if (Build.VERSION.SDK_INT >= 27) HapticFeedbackConstants.TEXT_HANDLE_MOVE else HapticFeedbackConstants.CLOCK_TICK,
            )
        }

        private fun measured() {
            if (touchedAt != 0L && Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "key to field ${SystemClock.uptimeMillis() - touchedAt} ms")
            }
            touchedAt = 0L
        }
    }

    companion object {
        private const val TAG = "KpuiKeyboard"
        private var shared: KeyboardModel? = null

        /** Where the keys' look comes from, once there is a [keyboardModel]. */
        internal var appsLook: AppsLook? = null
            private set

        /**
         * The keyboard's model, one for its process: the keys and the settings
         * ([KeyboardSettingsActivity], in the same process) see the same height and learned
         * words, which a second model would overwrite.
         */
        fun keyboardModel(context: Context): KeyboardModel = shared ?: run {
            val assets = context.applicationContext.assets
            KeyboardModel(Kpui.settings("keyboard"), loadWords = { language ->
                // Made by scripts/keyboard_words.py from AOSP LatinIME's lists (Apache 2.0).
                val name = if (language == KeyboardLanguage.German) "de" else "en"
                val started = SystemClock.uptimeMillis()
                val list = assets.open("keyboard/$name.txt").use { WordList.parse(it.readBytes().decodeToString()) }
                if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "$name words loaded in ${SystemClock.uptimeMillis() - started} ms")
                list
            }, loadEmoji = {
                // Made by scripts/keyboard_emoji.py from emojibase-data (MIT; Unicode's names).
                // Only what this phone's font can draw: a newer emoji would be an empty box here
                // and in the app it is written into.
                val started = SystemClock.uptimeMillis()
                val paint = Paint()
                val list = assets.open("keyboard/emoji.txt").use { EmojiList.parse(it.readBytes().decodeToString()) }.only(paint::hasGlyph)
                if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "${list.all.size} emoji loaded in ${SystemClock.uptimeMillis() - started} ms")
                list
            }, phoneLanguage = phoneLanguage(context)).also {
                shared = it
                appsLook = AppsLook(context, it.look).also(AppsLook::ask)
            }
        }

        /** The first of the phone's languages that the keyboard has letters for; else English. */
        private fun phoneLanguage(context: Context): KeyboardLanguage {
            val locales = context.resources.configuration.locales
            for (i in 0 until locales.size()) when (locales[i].language) {
                "de" -> return KeyboardLanguage.German
                "en" -> return KeyboardLanguage.English
            }
            return KeyboardLanguage.English
        }

        private const val MOST_COPIED = 100_000

        // ClipDescription's constant from API 33 on; password managers set it on older systems too.
        private const val IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

        // EditorInfo's constant from API 26 on; the flag is only read, so older systems never set it.
        private const val IME_FLAG_NO_PERSONALIZED_LEARNING = 0x1000000
    }
}

/**
 * Plays the tick of a key as strong as [tick]. The strengths are the phone's own feedback for a
 * light click, a key and a long press, which its maker tuned to its motor: a strength in numbers
 * (`VibrationEffect`) needs the VIBRATE permission, and this keyboard asks for none.
 */
internal fun AndroidView.playTick(tick: KeyTick) {
    val kind = when (tick) {
        KeyTick.Off -> return
        KeyTick.Light -> HapticFeedbackConstants.CONTEXT_CLICK
        KeyTick.Normal -> HapticFeedbackConstants.KEYBOARD_TAP
        KeyTick.Strong -> HapticFeedbackConstants.LONG_PRESS
    }
    performHapticFeedback(kind)
}

/**
 * Plays the phone's own sound for a key. With a volume named, Android plays it whether or not taps
 * sound in the phone's settings, since the keyboard has its own switch; -1 is the volume the phone's
 * maker chose. It stays quiet while the phone is silent, and playing it needs no permission.
 */
internal fun Context.playKeySound(sound: KeySound) {
    val effect = when (sound) {
        KeySound.Key -> AudioManager.FX_KEYPRESS_STANDARD
        KeySound.Space -> AudioManager.FX_KEYPRESS_SPACEBAR
        KeySound.Delete -> AudioManager.FX_KEYPRESS_DELETE
        KeySound.Enter -> AudioManager.FX_KEYPRESS_RETURN
    }
    getSystemService(AudioManager::class.java)?.playSoundEffect(effect, -1f)
}
