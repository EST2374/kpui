package dev.kpui.android

import android.annotation.TargetApi
import android.content.Context
import android.graphics.Matrix
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.SurroundingText
import android.view.inputmethod.TextAttribute
import dev.kpui.ImeText
import dev.kpui.Keys
import dev.kpui.Modifiers
import dev.kpui.PickedFile
import dev.kpui.Rect
import dev.kpui.TextKind
import dev.kpui.Window

/**
 * What Android's input methods talk to while a text field has focus (roadmap M7, part 2): they
 * compose words, commit them, read the text around the caret and edit it. This only translates
 * their calls to the window's ([Window.setComposition], [Window.imeText] and the calls after
 * it), and tells them when the field changes: its selection after every edit, and a restart
 * when the app replaced the text.
 *
 * A connection belongs to one [KpuiView.onCreateInputConnection]; Android makes a new one when
 * input restarts, and calls that reach one it has closed are ignored. Asking for a connection
 * does not mean that Android uses it, though: while a window gets the focus it may ask for one,
 * drop it unheard and go on with the one before. So a connection that still hears something
 * and was never closed is the one in use ([live]).
 *
 * Positions the input method sends and hears are in the whole text; a long text gives only the
 * part around the selection ([ImeText.offset]), and the selection's offsets are turned into the
 * whole text's here.
 */
internal class KpuiInputConnection(
    private val view: KpuiView,
    private val window: Window,
) : BaseInputConnection(view, false) {
    /** Until Android asks for the next connection or closes this one; [live] can bring it back. */
    var active = true

    /** Android is done with this connection: nothing it still hears counts. */
    private var closed = false

    /**
     * Whether a call of the input method's counts. One that reaches a connection which another
     * has followed but which Android never closed says that Android stayed with this one.
     */
    private fun live(): Boolean {
        if (!active && !closed) view.keepConnection(this, window)
        return active
    }

    /** Nested batch edits: the input method is told of changes only after the outermost ends. */
    private var batchDepth = 0

    /** The field as the input method last heard of it. */
    private var reported: ImeText = EMPTY

    /** The token of an extracted-text request that asked to hear of changes, or -1. */
    private var extractedToken = -1

    /** Whether the input method asked to hear where the caret is after every change. */
    private var monitorsCursor = false
    private var reportedCursor: Rect? = null
    private var reportedDensity = 0f

    private val manager: InputMethodManager
        get() = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private val state: ImeText get() = window.imeText ?: EMPTY

    /** The kind of text the field holds, from when the input method started on it. */
    private var kind = TextKind.Line

    /** Fills in what the keyboard should offer for the focused field, and what it holds. */
    fun describe(outAttrs: EditorInfo) {
        // A normal text field: suggestions, gesture typing and the keyboards of every language,
        // which a password type would have turned off. Keyboards correct a single line only
        // when asked to (Compose's fields ask by default too).
        var type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        var options = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        kind = window.focusedTextKind ?: TextKind.Line
        when (kind) {
            TextKind.Line -> {}
            // Said as for code below, on one line.
            TextKind.Literal -> type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
            // A text area holds prose (a message, a note): sentences start with a capital, and
            // the keyboard's Enter key breaks the line instead of finishing.
            TextKind.Prose -> {
                type = type or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                options = options or EditorInfo.IME_FLAG_NO_ENTER_ACTION
            }
            // Code: no corrections and no capitals, but suggestions, gesture typing and
            // composing stay, which NO_SUGGESTIONS or a password type would turn off. Keyboards
            // built on AOSP's LatinIME correct a multi-line field unless it is web text without
            // AUTO_CORRECT; that variation changes nothing else they do.
            TextKind.Code -> {
                type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
                options = options or EditorInfo.IME_FLAG_NO_ENTER_ACTION
            }
            // A password or a token: keyboards hide their suggestion strip and keep what is typed
            // out of their dictionaries, as for an EditText of this type.
            TextKind.Password -> {
                type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                if (Build.VERSION.SDK_INT >= 26) options = options or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            }
        }
        outAttrs.inputType = type
        outAttrs.imeOptions = options
        // The keyboard's clipboard then offers its pictures, and commits them (commitContent).
        if (Build.VERSION.SDK_INT >= 25 && window.acceptsPictures) outAttrs.contentMimeTypes = arrayOf("image/*")
        val current = state
        outAttrs.initialSelStart = current.offset + current.selectionStart
        outAttrs.initialSelEnd = current.offset + current.selectionEnd
        outAttrs.initialCapsMode = capsMode(current, type)
        if (Build.VERSION.SDK_INT >= 30) outAttrs.setInitialSurroundingSubText(current.text, current.offset)
        reported = current
    }

    /**
     * Tells the input method what changed since it last heard: called after its own calls,
     * after touches and keys ([external] false) and after every frame ([external] true). Text
     * that changed in a frame was replaced by the app, as `EditText.setText` replaces it: the
     * input method starts over with it, and what it composed is dropped.
     */
    fun sync(external: Boolean) {
        if (!active || batchDepth > 0 || !window.acceptsTextInput) return
        // The field takes another kind of text now (TextInput.literal): keyboards ask only when they start.
        if (external && window.focusedTextKind.let { it != null && it != kind }) {
            window.finishComposition()
            manager.restartInput(view)
            return
        }
        val current = state
        val last = reported
        if (current == last) {
            if (monitorsCursor) sendCursor(current, force = false)
            return
        }
        reported = current
        if (external && (current.text != last.text || current.offset != last.offset)) {
            if (window.composition != null) window.cancelComposition()
            manager.restartInput(view)
            return
        }
        val at = current.offset
        manager.updateSelection(
            view, at + current.selectionStart, at + current.selectionEnd,
            if (current.compositionStart < 0) -1 else at + current.compositionStart,
            if (current.compositionEnd < 0) -1 else at + current.compositionEnd,
        )
        if (extractedToken >= 0) manager.updateExtractedText(view, extractedToken, extracted(current))
        if (monitorsCursor) sendCursor(current, force = true)
    }

    /** Runs one of the input method's calls, unless this connection is no longer the current one. */
    private inline fun edit(block: () -> Boolean): Boolean {
        if (!live()) return false
        val done = block()
        sync(external = false)
        return done
    }

    // -----------------------------------------------------------------------------------------
    // Composing and committing
    // -----------------------------------------------------------------------------------------

    override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean = edit {
        // Composing nothing removes what was composed, or the selection it stood for.
        if (text.isEmpty()) window.commitComposition("")
        else window.setComposition(text.toString(), cursorIn(text.length, newCursorPosition))
    }

    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean = edit {
        val before = state
        val start = if (before.compositionStart >= 0) before.compositionStart else before.selectionStart
        val done = window.commitComposition(text.toString())
        // Rarely anywhere but after the text; where the input method wants it, it goes there.
        if (done && newCursorPosition != 1) {
            // What was inserted ends at the caret: fields may change it (a text field drops
            // line breaks), so it is measured rather than taken from the input method's text.
            val after = state
            val inserted = (after.offset + after.selectionStart) - (before.offset + start)
            val caret = (before.offset + start + cursorIn(inserted, newCursorPosition)).coerceIn(after.offset, after.offset + after.text.length)
            window.setImeSelection(caret, caret)
        }
        done
    }

    override fun finishComposingText(): Boolean = edit { window.finishComposition() }

    override fun setComposingRegion(start: Int, end: Int): Boolean = edit { window.setCompositionRange(start, end) }

    override fun setSelection(start: Int, end: Int): Boolean = edit { window.setImeSelection(start, end) }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
        edit { window.deleteSurroundingText(beforeLength, afterLength) }

    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
        edit { window.deleteSurroundingText(beforeLength, afterLength, codePoints = true) }

    /** Android 14's way to replace any range at once, for corrections the keyboard offers later. */
    override fun replaceText(start: Int, end: Int, text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean =
        edit {
            window.finishComposition()
            window.setImeSelection(minOf(start, end), maxOf(start, end)) && window.commitComposition(text.toString())
        }

    override fun sendKeyEvent(event: KeyEvent): Boolean = edit {
        if (event.action == KeyEvent.ACTION_DOWN) view.onKeyDown(event.keyCode, event)
        else if (event.action == KeyEvent.ACTION_UP) view.onKeyUp(event.keyCode, event)
        true
    }

    override fun performEditorAction(actionCode: Int): Boolean = edit {
        // Keyboards built on AOSP's LatinIME send Done with the last word still composed, which an
        // EditText counts as its text. A field has it only once it is committed, and would
        // submit what was there before the word.
        window.finishComposition()
        window.keyDown(Keys.Enter)
        window.keyUp(Keys.Enter)
        // The keyboard's Done ends the typing: it goes away and the field keeps its focus, as
        // with an EditText (TextView.onEditorAction); a tap on the field brings it back.
        if (actionCode == EditorInfo.IME_ACTION_DONE && kind != TextKind.Prose && kind != TextKind.Code) {
            manager.hideSoftInputFromWindow(view.windowToken, 0)
        }
        true
    }

    /** A picture from the keyboard's clipboard, a sticker or a GIF: for a field that takes pictures. */
    @TargetApi(25)
    override fun commitContent(inputContentInfo: InputContentInfo, flags: Int, opts: Bundle?): Boolean = edit {
        if (!window.acceptsPictures || !inputContentInfo.description.hasMimeType("image/*")) return@edit false
        try {
            if (flags and INPUT_CONTENT_GRANT_READ_URI_PERMISSION != 0) inputContentInfo.requestPermission()
        } catch (e: RuntimeException) {
            // The keyboard's process has ended, and its grant with it.
            return@edit false
        }
        val resolver = view.context.contentResolver
        val file = pickedFile(resolver, inputContentInfo.contentUri)
        window.finishComposition()
        // The grant ends when nothing holds the content's info any more, so the file does as long
        // as somebody may read it.
        window.pastePicture(
            PickedFile(file.name, file.size, file.type ?: inputContentInfo.description.getMimeType(0)) {
                pickedFile(resolver, inputContentInfo.contentUri).read()
            },
        )
    }

    /** The keyboard's own buttons for these, as in its clipboard bar: the field's shortcuts do them. */
    override fun performContextMenuAction(id: Int): Boolean = edit {
        val key = when (id) {
            android.R.id.selectAll -> "a"
            android.R.id.cut -> "x"
            android.R.id.copy -> "c"
            android.R.id.paste -> "v"
            else -> null
        }
        key != null && window.keyDown(key, Modifiers(control = true))
    }

    override fun beginBatchEdit(): Boolean {
        if (!live()) return false
        batchDepth++
        return true
    }

    override fun endBatchEdit(): Boolean {
        if (!live()) return false
        if (batchDepth > 0) batchDepth--
        sync(external = false)
        return batchDepth > 0
    }

    override fun closeConnection() {
        closed = true
        if (active) {
            active = false
            // The keyboard went away while composing: what it showed stays in the field.
            window.finishComposition()
        }
        super.closeConnection()
    }

    // -----------------------------------------------------------------------------------------
    // Reading the field
    // -----------------------------------------------------------------------------------------

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? {
        if (!live()) return null
        return state.textBefore(n)
    }

    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? {
        if (!live()) return null
        // Asked for everything with Int.MAX_VALUE, the end once wrapped around and threw.
        return state.textAfter(n)
    }

    override fun getSelectedText(flags: Int): CharSequence? {
        if (!live()) return null
        val current = state
        if (current.selectionStart == current.selectionEnd) return null
        return current.text.substring(current.selectionStart, current.selectionEnd)
    }

    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? {
        if (!live()) return null
        val current = state
        val from = current.selectionStart - current.textBefore(beforeLength).length
        val to = current.selectionEnd + current.textAfter(afterLength).length
        return SurroundingText(current.text.substring(from, to), current.selectionStart - from, current.selectionEnd - from, current.offset + from)
    }

    // Code starts no word with a capital, wherever the caret is.
    override fun getCursorCapsMode(reqModes: Int): Int =
        if (live() && (kind == TextKind.Line || kind == TextKind.Prose)) capsMode(state, reqModes) else 0

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? {
        if (!live()) return null
        if (flags and InputConnection.GET_EXTRACTED_TEXT_MONITOR != 0) extractedToken = request?.token ?: 0
        return extracted(state)
    }

    private fun extracted(current: ImeText) = ExtractedText().apply {
        text = current.text
        startOffset = current.offset
        partialStartOffset = -1
        partialEndOffset = -1
        selectionStart = current.selectionStart
        selectionEnd = current.selectionEnd
        flags = if (window.acceptsMultiLineText) 0 else ExtractedText.FLAG_SINGLE_LINE
    }

    // -----------------------------------------------------------------------------------------
    // Where the caret is, for floating keyboards and candidate windows
    // -----------------------------------------------------------------------------------------

    override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean {
        if (!live()) return false
        monitorsCursor = cursorUpdateMode and InputConnection.CURSOR_UPDATE_MONITOR != 0
        if (cursorUpdateMode and InputConnection.CURSOR_UPDATE_IMMEDIATE != 0) sendCursor(state, force = true)
        return true
    }

    /** Sends the caret's place, from [Window.imeCursorRect], when it moved or [force] says so. */
    private fun sendCursor(current: ImeText, force: Boolean) {
        val caret = window.imeCursorRect
        val density = view.density
        if (!force && caret == reportedCursor && density == reportedDensity) return
        reportedCursor = caret
        reportedDensity = density
        val info = CursorAnchorInfo.Builder()
        info.setSelectionRange(current.offset + current.selectionStart, current.offset + current.selectionEnd)
        if (current.compositionStart >= 0) {
            info.setComposingText(current.offset + current.compositionStart, current.text.substring(current.compositionStart, current.compositionEnd))
        }
        if (caret != null) {
            val top = caret.y * density
            val bottom = (caret.y + caret.height) * density
            info.setInsertionMarkerLocation(caret.x * density, top, bottom, bottom, CursorAnchorInfo.FLAG_HAS_VISIBLE_REGION)
        }
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        info.setMatrix(Matrix().apply { setTranslate(location[0].toFloat(), location[1].toFloat()) })
        manager.updateCursorAnchorInfo(view, info.build())
    }

    private companion object {
        val EMPTY = ImeText("", 0, 0)

        /**
         * Where Android's `newCursorPosition` puts the caret, from the start of [length]
         * characters: above zero counted from their end (1 is right after them), else from
         * their start; kpui keeps it inside them.
         */
        fun cursorIn(length: Int, newCursorPosition: Int): Int =
            (if (newCursorPosition > 0) length + newCursorPosition - 1 else newCursorPosition).coerceIn(0, length)

        fun capsMode(current: ImeText, reqModes: Int): Int =
            TextUtils.getCapsMode(current.text, current.selectionStart, reqModes)
    }
}
