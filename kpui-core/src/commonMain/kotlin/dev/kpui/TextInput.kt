package dev.kpui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private class EditState {
    var cursor = 0
    var anchor = 0

    /** Which side of a change of direction the cursor is drawn on, see [Caret.upstream]. */
    var upstream = false
    var scroll = 0f

    /** What a single line read from the right leaves free at its left: where it starts unscrolled. */
    var room = 0f
    var blinkStart = 0L

    /** The caret was last painted in a window that was not active, where it does not blink. */
    var rested = false
    var initialised = false

    /** The text at the last layout: what the caret's place refers to when the owner changes it. */
    var known = ""

    /** The caret moved by an edit or a selection and should be scrolled into view when painted. */
    var reveal = false

    /**
     * Focus selected all of the text ([TextInput.selectAllOnFocus]) and nothing moved the caret
     * since: the next layout selects all of the text it is given, which may be other text than
     * the field had when it took focus (a handler that fills the field and focuses it).
     */
    var selectAll = false

    /** Text after edits that happened since the last frame, before the owner re-rendered. */
    var pending: String? = null

    /**
     * What an input method composes, shown in place of the selection but not part of the
     * value, and where its caret is in it. The caret is outside, below zero or past the end, while
     * the input method marked a word that the caret had already left ([TextInput.imeCompose]).
     */
    var composition = ""
    var compositionCursor = 0

    /**
     * With [TextInput.includeComposition]: the text last reported to the owner with the
     * composition in it, and the value it stands for, which has the selection the composition
     * replaces. Null while the owner holds the value itself.
     */
    var liveShown: String? = null
    var liveValue: String? = null

    /** What `onChange` was last called with since the last frame. */
    var sent: String? = null

    /** The caret as last painted, relative to the element, for input methods; see [Div.caretBounds]. */
    var caretX = 0f
    var caretY = 0f
    var caretHeight = 0f

    /**
     * A finger placed the caret or chose the selection, so it has handles and, after a long
     * press, a double tap or a tap on the caret, the toolbar (roadmap I5). A mouse or a key ends it.
     */
    var touch = false
    var toolbar = false

    /**
     * A finger is down and may still be a tap: it has not moved past the slop or been long
     * pressed. Not a click handler, which would make the field a button for Space and screen readers.
     */
    var tapping = false
    var tapX = 0f
    var tapY = 0f

    /** The word a long press chose, which a drag after it extends by whole words. */
    var wordStart = -1
    var wordEnd = -1

    /** Which handle a finger drags: [NO_HANDLE], [CARET_HANDLE], [START_HANDLE] or [END_HANDLE]. */
    var dragging = NO_HANDLE

    /** Where the finger took the handle, and where in the text the caret was then. */
    var grabX = 0f
    var grabY = 0f
    var grabTextX = 0f
    var grabTextY = 0f

    /** The text's left edge and the line's top and bottom, in window coordinates, as last painted. */
    var textLeft = 0f
    var lineTop = 0f
    var lineBottom = 0f

    /** The top edge of the text, in window coordinates, as last painted; a text area scrolls it. */
    var textTop = 0f

    /**
     * Where Up and Down aim on the next line, from the text's left edge: the x the caret had
     * before the first of them, so that it comes back after a short line. NaN until one is pressed.
     */
    var goalX = Float.NaN
}

private const val NO_HANDLE = 0
private const val CARET_HANDLE = 1
private const val START_HANDLE = 2
private const val END_HANDLE = 3

/** How much larger the magnifier shows the text under the finger. */
private const val MAGNIFICATION = 1.25f

/**
 * One entry of a text field's selection toolbar, which a finger opens (roadmap I5): cut, copy,
 * paste or select all. [run] does it; see [TextInput.selectionToolbar].
 */
class TextAction(
    /** A stable name for tests and style rules: `cut`, `copy`, `paste` or `selectAll`. */
    val name: String,
    /** What the toolbar shows. */
    val label: String,
    val run: () -> Unit,
)

private const val BLINK_MILLIS = 530L
private const val CARET_WIDTH = 1.5f

/**
 * A text editor, the primitive behind text fields: a single line, or several from [textArea].
 * It is controlled, like in Compose: it shows the given value and reports edits through
 * [onChange]; keep the text in a `state` property and assign it there. Cursor, selection and
 * scroll position are kept per element.
 *
 * It is a [Div], so the usual styling applies (padding, border, `focus { }`, ...).
 */
class TextInput internal constructor(
    private val boundValue: String,
    private val onChange: (String) -> Unit,
    /**
     * Whether it holds several lines, from [textArea]: Enter breaks the line, Up and Down move
     * between lines, and a box of fixed or limited height scrolls the text.
     */
    val isMultiLine: Boolean,
    /**
     * Whether it only shows its text, from [readOnlyText]: a mouse or a finger selects and
     * copies, but nothing edits it, it shows no caret, Tab passes it by and a soft keyboard does
     * not open for it. Screen readers read it as text.
     */
    val isReadOnly: Boolean,
) : Div() {
    /** A single-line editor showing [boundValue]. */
    constructor(boundValue: String, onChange: (String) -> Unit) : this(boundValue, onChange, false, false)

    internal constructor(boundValue: String, onChange: (String) -> Unit, isMultiLine: Boolean) : this(boundValue, onChange, isMultiLine, false)

    /**
     * Several key events can arrive between two frames. Each must build on the previous edit,
     * not on the text this element was created with, or fast typing would drop characters.
     */
    private val value: String
        get() = edit.pending ?: edit.liveValue?.takeIf { boundValue == edit.liveShown } ?: boundValue

    private var includesComposition = false
    private var selectsAllOnFocus = false

    private val composing: Boolean get() = edit.composition.isNotEmpty()

    /** Where the caret is in [shown] while something is composed. */
    private val composedCaret: Int
        get() = (selectionStart + edit.compositionCursor).coerceIn(0, value.length - (selectionEnd - selectionStart) + edit.composition.length)

    /** What is on screen: the value, with what an input method composes in place of the selection. */
    private val shown: String
        get() = if (!composing) value else value.substring(0, selectionStart) + edit.composition + value.substring(selectionEnd)

    /** Whether it hides its text, from [password]. */
    var isPassword: Boolean = false
        private set

    private var isLiteral = false

    private var placeholder = ""
    private var placeholderColor: Color? = null
    private var selectionColor: Color = rgba(59, 130, 246, 0.35f)
    private var caretColor: Color? = null
    private var submitHandler: (() -> Unit)? = null

    // What the view asked to hear of, beside the field's own handling: see [onKeyDown] and
    // [onFocusChange].
    private var callerKeyDown: ((KeyEvent) -> Unit)? = null
    private var callerFocusChange: ((Boolean) -> Unit)? = null
    private var enterHandler: ((EnterEvent) -> Unit)? = null
    private var pictureHandler: ((PictureEvent) -> Unit)? = null
    private var handleStyle: (Div.() -> Unit)? = null
    private var toolbarStyle: (Div.(List<TextAction>) -> Unit)? = null
    private var magnifierStyle: (Div.() -> Unit)? = null
    private var actionLabels: Map<String, String> = emptyMap()

    private var window: Window? = null
    private var edit = EditState()
    private var textStyle = TextStyle()

    /** Distance from the left and top edges of this element to where the text starts, scrolled. */
    private var contentInset = 0f
    private var contentInsetY = 0f

    /** A text area's least height, in lines; see [minLines]. */
    private var minLineCount = 1

    /** Whether a text area breaks lines at its width; see [wrap]. */
    private var wraps = true

    /** The width the text is laid out at: unbounded on one line, the content's width in a text area that wraps. */
    private var wrapWidth = Float.POSITIVE_INFINITY

    init {
        style.display = Display.Flex
        style.cursor = Cursor.Text
        style.overflowX = Overflow.Hidden
        if (isReadOnly) {
            // As tall as its lines, like a text; nothing to scroll.
            style.direction = FlexDirection.Column
            style.alignItems = Align.Stretch
            style.overflowY = Overflow.Visible
            style.overflowX = Overflow.Visible
        } else if (isMultiLine) {
            // The text is as tall as its lines; a box of fixed or limited height scrolls it as
            // any container does, by wheel, finger and scrollbar, and keeps the caret in view.
            style.direction = FlexDirection.Column
            style.alignItems = Align.Stretch
            style.overflowY = Overflow.Scroll
        } else {
            style.alignItems = Align.Center
            style.overflowY = Overflow.Hidden
        }
        focusable()
        // Text it shows only takes no text: without these handlers no soft keyboard opens for it.
        if (!isReadOnly) {
            onTextInput { typed ->
                edit.composition = ""
                if (edit.touch) endTouch()
                insert(typedText(typed))
                reportComposition()
            }
            onComposition { event -> compose(event) }
            caretBounds { if (edit.caretHeight > 0f) Rect(edit.caretX, edit.caretY, 1f, edit.caretHeight) else null }
            val input = this
            imeEditable(object : ImeEditable {
                override val textKind: TextKind get() = when {
                    isPassword -> TextKind.Password
                    isMultiLine -> TextKind.Prose
                    isLiteral -> TextKind.Literal
                    else -> TextKind.Line
                }
                override fun imeText(): ImeText = input.imeText()
                override fun imeSelect(start: Int, end: Int) = input.imeSelect(start, end)
                override fun imeCompose(start: Int, end: Int): String = input.imeCompose(start, end)
                override fun imeDelete(before: Int, after: Int) = input.imeDelete(before, after)
            })
        }
        // The field's own handlers go to `Div` itself: its `onKeyDown` and `onFocusChange`
        // are the caller's here, kept beside these and never in place of them.
        super.onKeyDown { event ->
            // Typing is not touching: the handles and the toolbar go until the next touch.
            if (edit.touch) endTouch()
            val caller = callerKeyDown
            if (caller != null) {
                caller(event)
                // A key the caller took is not the field's; one it passed on is.
                if (!event.propagating) return@onKeyDown
                event.propagating = false
            }
            handleKey(event)
        }
        onMouseDown { event ->
            // A click ends what an input method composes where it was composed, then moves the caret.
            if (composing) window?.endComposition()
            // A finger acts when it lifts (a touch can still turn into a scroll), a long press or
            // a double tap; see the handlers below.
            if (event.pointer == PointerKind.Touch) {
                edit.wordStart = -1
                edit.tapping = event.clickCount == 1
                edit.tapX = event.position.x
                edit.tapY = event.position.y
                return@onMouseDown
            }
            if (edit.touch) endTouch()
            val caret = caretAt(event)
            val offset = caret.offset
            when {
                // The right button asks for a menu: on the selection it is that text's, to copy or
                // cut, and elsewhere the caret goes there, for Paste.
                event.button != MouseButton.Left -> if (!hasSelection || offset !in selectionStart..selectionEnd) select(offset, offset, caret.upstream)
                event.clickCount == 2 -> selectWordAt(offset)
                event.clickCount >= 3 -> select(0, value.length)
                event.modifiers.shift -> select(edit.anchor, offset, caret.upstream)
                else -> select(offset, offset, caret.upstream)
            }
        }
        onMouseMove { event ->
            if (event.isDragging && event.pointer == PointerKind.Touch) {
                val slop = window?.touchSettings?.slop ?: 8f
                if (edit.tapping && (abs(event.position.x - edit.tapX) > slop || abs(event.position.y - edit.tapY) > slop)) edit.tapping = false
                // After a long press the finger extends the word it chose by whole words, once it
                // has moved: the lift's own move must not change the selection.
                if (edit.wordStart >= 0 && edit.dragging == NO_HANDLE) {
                    if (edit.tapping) return@onMouseMove
                    extendByWords(caretAt(event).offset)
                } else {
                    event.propagate()
                }
            } else if (event.isDragging) {
                val caret = caretAt(event)
                select(edit.anchor, caret.offset, caret.upstream)
            } else {
                event.propagate()
            }
        }
        onMouseUp { event ->
            if (event.pointer == PointerKind.Touch && edit.wordStart >= 0) {
                // The end of a long press, extended or not: the toolbar shows for what it chose.
                edit.wordStart = -1
                edit.tapping = false
                edit.toolbar = true
                restartBlink()
                return@onMouseUp
            }
            if (event.pointer != PointerKind.Touch || !edit.tapping) return@onMouseUp event.propagate()
            edit.tapping = false
            // The second tap of a double tap is the double tap's; see onDoubleTap.
            val caret = caretAt(event)
            if (isReadOnly) {
                // A tap on text that only shows ends its selection and is left to what is around it.
                if (edit.touch || hasSelection) {
                    select(caret.offset, caret.offset)
                    endTouch()
                }
                return@onMouseUp event.propagate()
            }
            // A tap on the caret asks for the toolbar (paste), as on Android; elsewhere it hides it.
            val again = edit.touch && !hasSelection && caret.offset == edit.cursor
            select(caret.offset, caret.offset, caret.upstream, touched = true)
            edit.toolbar = again && !edit.toolbar
        }
        onLongPress { event -> touchSelectWord(event) }
        onDoubleTap { event -> touchSelectWord(event) }
        super.onFocusChange { focused ->
            if (!focused && edit.touch) endTouch()
            // Text that only shows keeps no selection once something else has the focus.
            if (!focused && isReadOnly && hasSelection) edit.anchor = edit.cursor
            if (!focused) edit.selectAll = false
            // Not for a press, which is still down when it brings the focus: the mouse puts the
            // caret where it pressed, a finger where it tapped or on the word it held.
            if (focused && selectsAllOnFocus && window?.isActive(elementId) != true) {
                select(0, value.length)
                edit.selectAll = true
            }
            restartBlink()
            callerFocusChange?.invoke(focused)
        }
    }

    /**
     * Called for a key before the field uses it. As with any handler the key is the handler's
     * unless it calls [InputEvent.propagate]; a key it passes on is the field's as if there were
     * no handler (the caret, deleting, the clipboard, Enter), and what the field does not use
     * either goes on to the elements around it. So a field above a list hands Down to the list
     * and keeps the rest of its keyboard:
     *
     * ```
     * textInput(query, { query = it }) {
     *     onKeyDown { event -> if (event.key == Keys.Down) list.focus() else event.propagate() }
     * }
     * ```
     *
     * Typed characters do not come here but through the field's text input. A second call
     * replaces the first handler, never the field's own.
     */
    override fun onKeyDown(handler: (KeyEvent) -> Unit): TextInput = apply { callerKeyDown = handler }

    /**
     * Called when the field takes or loses focus, after the field has done its own part (the
     * caret's blink, [selectAllOnFocus], a finger's handles going). A second call replaces the
     * first handler, never the field's own.
     */
    override fun onFocusChange(handler: (Boolean) -> Unit): TextInput = apply { callerFocusChange = handler }

    fun placeholder(text: String): TextInput = apply { placeholder = text }

    /**
     * Hides the text, as a field for a password or a token does: every character shows as a dot,
     * nothing of it can be copied or cut, a double click selects all of it and a word step goes
     * to its start or end, since words would tell its shape. Input methods are told it is a
     * password: Android's keyboards then neither suggest nor learn what is typed. Screen readers
     * read the dots. The value itself is the text typed, as always.
     */
    fun password(): TextInput = apply { isPassword = true }

    /**
     * Says that the text is meant to the letter: a command, an address, a user name. A phone's
     * keyboard then neither corrects nor capitalises it, as it does with words
     * ([TextKind.Literal]). For a field of one line; it may change while the field has the focus.
     */
    fun literal(literal: Boolean = true): TextInput = apply { isLiteral = literal }

    /**
     * [text] as shown: a dot for every character of a [password], the text itself otherwise.
     * The last dots are kept, so that a blinking caret's frames make no new string.
     */
    private fun displayed(text: String): String {
        if (!isPassword) return text
        if (text != maskedFor) {
            maskedFor = text
            maskedText = masked(text)
        }
        return maskedText
    }

    private var maskedFor = ""
    private var maskedText = ""

    /** The placeholder, which a screen reader reads as the field's label when it has none. */
    internal val placeholderText: String get() = placeholder

    /** The text as the field shows it: dots for a [password]. */
    internal val currentText: String get() = displayed(value)

    /** Replaces the text, as an assistive technology asks to: the caller's `onChange` decides. */
    internal fun replaceText(text: String) = change(text)

    /** Selects from [anchor] to [focus], as a screen reader moves the caret or selects. */
    internal fun selectFromAccessibility(anchor: Int, focus: Int) = select(anchor, focus)

    // Input methods that read and edit the text around the caret (Android's), see Window.imeText.
    // A composition shows in place of the selection, so around it the shown text is the value's.

    /** The text as shown, with the selection, or the input method's caret inside the composition. */
    internal fun imeText(): ImeText {
        val v = value
        val start = selectionStart.coerceIn(0, v.length)
        val end = selectionEnd.coerceIn(start, v.length)
        if (!composing) return ImeText(v, start, end)
        val text = v.substring(0, start) + edit.composition + v.substring(end)
        val caret = composedCaret
        return ImeText(text, caret, caret, start, start + edit.composition.length)
    }

    /** Selects from [start] to [end] in the text, which composes nothing. */
    internal fun imeSelect(start: Int, end: Int) = select(start, end)

    /**
     * Makes the text from [start] to [end] the composition, without changing the value, and
     * returns it. The caret stays where it is, outside the range too: a keyboard marks the word
     * it saw, and by then the next letter can be typed. Nothing is composed.
     */
    internal fun imeCompose(start: Int, end: Int): String {
        val v = value
        val from = min(start, end).coerceIn(0, v.length)
        val to = max(start, end).coerceIn(0, v.length)
        val caret = edit.cursor
        select(from, to)
        edit.composition = v.substring(from, to)
        edit.compositionCursor = caret - from
        reportComposition()
        return edit.composition
    }

    /**
     * Deletes [before] characters before the selection and [after] after it; the selection,
     * and a composition in its place, stay.
     */
    internal fun imeDelete(before: Int, after: Int) {
        val v = value
        val start = selectionStart.coerceIn(0, v.length)
        val end = selectionEnd.coerceIn(start, v.length)
        val from = (start - before).coerceIn(0, start)
        val to = (end + after).coerceIn(end, v.length)
        if (from == start && to == end) return
        val updated = v.substring(0, from) + v.substring(start, end) + v.substring(to)
        val shift = start - from
        edit.cursor -= shift
        edit.anchor -= shift
        edit.upstream = true
        edit.reveal = true
        edit.goalX = Float.NaN
        if (edit.touch) endTouch()
        restartBlink()
        edit.pending = updated
        change(updated)
    }

    /**
     * Selection and character edges for a screen reader, placed in [box], the field's bounds in
     * this frame: the text's place is kept relative to the field, which a reused view may have
     * moved since it was painted. Null before the field was painted.
     */
    internal fun semanticsText(box: Rect): SemanticsText? {
        val cx = window ?: return null
        if (edit.lineBottom == 0f) return null
        val text = value
        val layout = layoutOf(cx)
        val left = box.x + edit.textLeft - paintedBounds.x
        val edges = FloatArray(text.length + 1) { left + layout.caretX(it) }
        // A text area's lines are one box here, which holds them all.
        val line = if (isMultiLine) Rect(left, box.y + edit.textTop - paintedBounds.y, layout.width, layout.height)
        else Rect(left, box.y + edit.lineTop - paintedBounds.y, layout.width, edit.lineBottom - edit.lineTop)
        return SemanticsText(edit.anchor.coerceIn(0, text.length), edit.cursor.coerceIn(0, text.length), edges, line)
    }
    fun placeholderColor(color: Color): TextInput = apply { placeholderColor = color }
    fun selectionColor(color: Color): TextInput = apply { selectionColor = color }
    fun caretColor(color: Color): TextInput = apply { caretColor = color }

    /**
     * Styles the handles a finger drags to move the caret or either end of the selection. Each
     * handle is a [Div] below the line, its top edge at the caret: the start handle ends there
     * on its right, the end handle starts there on its left, the caret's handle is centred.
     * [block] runs after the default look, a drop of 20 px in the caret's colour whose square
     * corner points at the caret, and can change its colour or size.
     */
    fun selectionHandle(block: Div.() -> Unit): TextInput = apply { handleStyle = block }

    /**
     * Builds the toolbar above the selection that a long press, a double tap or a tap on the
     * caret opens: [block] gets the box and the [TextAction]s that apply now, and adds an
     * entry for each, calling [TextAction.run] on click. Entries should `keepFocus()`, so the
     * field keeps the keyboard.
     */
    fun selectionToolbar(block: Div.(List<TextAction>) -> Unit): TextInput = apply { toolbarStyle = block }

    /**
     * Styles the magnifier that shows the text under a finger which drags a handle, larger, above
     * it. The text is painted into the box; [block] runs after the default look (a white pill of
     * 110 × 44 px) and can change it.
     */
    fun magnifier(block: Div.() -> Unit): TextInput = apply { magnifierStyle = block }

    /** Replaces the toolbar's labels, by [TextAction.name]: `actionLabels("copy" to "Kopieren")`. */
    fun actionLabels(vararg labels: Pair<String, String>): TextInput = apply { actionLabels = labels.toMap() }

    /**
     * Reports what an input method is still composing through `onChange` too, with the text as
     * shown, so that a search filters while a soft keyboard composes a word (Android's keyboards
     * compose every word until a space or a suggestion commits it). Without it, the value only
     * changes when the composition is committed, as desktop input methods for Chinese or
     * Japanese want. The owner keeps the text it gets; one that changes it ends the composition.
     */
    fun includeComposition(): TextInput = apply { includesComposition = true }

    /**
     * Selects all of the text whenever the field takes focus by a key or from code (Tab, a
     * popover that opens with focus in it, [Div.autoFocus], a [FocusHandle]), so that typing
     * replaces it: a field that opens with a name to change or a number to overwrite, as a
     * rename field or "go to line" does. A press that brings the focus puts the caret where it
     * pressed, as in any field.
     */
    fun selectAllOnFocus(): TextInput = apply { selectsAllOnFocus = true }

    /**
     * Called when Enter is pressed; in a text area, where Enter breaks the line, Ctrl+Enter
     * (Cmd+Enter on a Mac). The handler is made in `render` and can run before the next frame,
     * right after a key that changed the text: a value `render` copied into a local is then
     * the one of the frame before. Read the state in the handler, not around it.
     */
    fun onSubmit(handler: () -> Unit): TextInput = apply { submitHandler = handler }

    /**
     * Hands Enter in a text area to [handler] before it becomes a line break, with the text and
     * the selection; the handler edits with [EnterEvent.replace]. Like any handler it takes
     * the event, and the field adds no break of its own, unless it calls
     * [EnterEvent.propagate]. A soft keyboard's Enter, which commits a line break, arrives the
     * same way. Nothing happens on a single line, where Enter calls [onSubmit], nor for
     * Ctrl+Enter (Cmd+Enter on a Mac).
     */
    fun onEnter(handler: (EnterEvent) -> Unit): TextInput = apply { enterHandler = handler }

    /**
     * Takes the pictures pasted into the field: from the clipboard, with Ctrl+V (Cmd+V on a Mac)
     * or the "Paste" of a finger's toolbar, and those a soft keyboard sends, whose clipboard
     * offers them only to a field with this handler. The field shows no picture itself, so the
     * app keeps it and shows it beside the text:
     *
     * ```
     * textArea(note, { note = it }) {
     *     onPastePicture { event -> launch { attach(event.picture.type, event.picture.read()) } }
     * }
     * ```
     *
     * Android and the desktop paste pictures; elsewhere only text comes from the clipboard.
     */
    fun onPastePicture(handler: (PictureEvent) -> Unit): TextInput = apply { pictureHandler = handler }

    /** Whether a picture pasted now has somewhere to go. */
    internal val takesPictures: Boolean get() = pictureHandler != null && !isReadOnly && !isPassword

    /** Gives [picture] to the [onPastePicture] handler; `false` when there is none or it passed. */
    internal fun takePicture(picture: PickedFile, cx: Window): Boolean {
        val handler = pictureHandler?.takeIf { takesPictures } ?: return false
        val event = PictureEvent(picture, value, selectionStart, selectionEnd)
        event.window = cx
        event.bounds = cx.textTargetBounds()
        handler(event)
        return !event.propagating
    }

    /** Pastes what the clipboard holds: a picture where the field takes one, or its text. */
    private fun paste(cx: Window) {
        if (takesPictures) cx.clipboardPicture()?.let { if (takePicture(it, cx)) return }
        cx.clipboardText?.let { insert(pastedText(it)) }
    }

    /**
     * A text area is at least [count] lines tall, and taller as its text grows, up to a height
     * or maximum height the box is given; beyond that it scrolls. No effect on a single line.
     */
    fun minLines(count: Int): TextInput = apply { minLineCount = count.coerceAtLeast(1) }

    /**
     * Whether a text area breaks its lines at its width, which it does unless told otherwise.
     * Without wrapping, lines run on and the area scrolls sideways. No effect on a single line.
     */
    fun wrap(enabled: Boolean): TextInput = apply {
        wraps = enabled
        if (isMultiLine) style.overflowX = if (enabled) Overflow.Hidden else Overflow.Scroll
    }

    override val kind: String get() = when {
        isReadOnly -> "readOnlyText"
        isMultiLine -> "textArea"
        else -> "textInput"
    }

    // Its one child is its own, added while it is laid out.
    override val renderedChildren: List<Element> get() = emptyList()

    override fun describe(into: MutableList<String>) {
        into.add("value=\"${displayed(boundValue)}\"")
        if (isReadOnly) into.add("readOnly")
        if (isPassword) into.add("password")
        if (placeholder.isNotEmpty()) into.add("placeholder=\"$placeholder\"")
        if (placeholderColor != null) into.add("placeholderColor=$placeholderColor")
        if (isMultiLine) {
            if (minLineCount != 1) into.add("minLines=$minLineCount")
            if (!wraps) into.add("wrap=false")
        }
        into.add("selectionColor=$selectionColor")
        if (caretColor != null) into.add("caretColor=$caretColor")
        if (submitHandler != null) into.add("onSubmit")
        if (enterHandler != null) into.add("onEnter")
        if (pictureHandler != null) into.add("onPastePicture")
        if (includesComposition) into.add("includeComposition")
        if (selectsAllOnFocus) into.add("selectAllOnFocus")
        super.describe(into)
    }

    override fun prepare(cx: Window) {
        window = cx
        edit = cx.state(elementId).slot("kpui.edit") { EditState() }
        val before = edit.pending ?: edit.known
        edit.pending = null
        edit.sent = null
        val live = edit.liveShown
        if (live != null && (!composing || boundValue != live)) {
            // The owner put other text in place of the composed one, or the composition ended
            // without this field reporting it: its value counts, and nothing is composed in it.
            edit.liveShown = null
            edit.liveValue = null
            if (composing) {
                edit.composition = ""
                cx.dropComposition()
            }
        }
        if (!edit.initialised) {
            edit.initialised = true
            edit.cursor = value.length
            edit.anchor = value.length
        } else if (value != before && !composing && edit.cursor == before.length && edit.anchor == edit.cursor) {
            // Other text than was typed here: the owner formatted it, or it was typed in another
            // field for the same value. A caret at the end stays there, where the next letter goes.
            edit.cursor = value.length
            edit.anchor = value.length
        }
        edit.known = value
        if (edit.selectAll) {
            // What focus selected is all of the text shown now, once; the owner may have put
            // other text into the field in the handler that focused it.
            edit.selectAll = false
            edit.anchor = 0
            edit.cursor = value.length
        }
        edit.cursor = edit.cursor.coerceIn(0, value.length)
        edit.anchor = edit.anchor.coerceIn(0, value.length)
        // This runs for every layout of the element, which a blinking caret causes twice a
        // second. The content stays the same element, so that it can keep its layout.
        val wanted = touchChildren(cx)
        if (children.size != wanted.size || wanted.indices.any { children[it] !== wanted[it] }) {
            clearChildren()
            for (child in wanted) add(child)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Touch (roadmap I5)
    // -----------------------------------------------------------------------------------------

    private var content: Content? = null
    private var caretHandle: Popover? = null
    private var startHandle: Popover? = null
    private var endHandle: Popover? = null
    private var magnifierPopover: Popover? = null
    private var toolbarPopover: Popover? = null

    /** What the toolbar was built for: whether there was a selection, all of the text, and something to paste. */
    private var toolbarFor = -1
    private var toolbarEmpty = false

    /**
     * The content and the popovers a finger's selection shows now. The popovers are kept while
     * they show, so that their layout is kept too; only the toolbar is made again when its
     * entries change.
     */
    private fun touchChildren(cx: Window): List<Element> {
        val content = content ?: Content().also { content = it }
        val focused = cx.isFocused(elementId)
        if (!edit.touch || !focused || composing) return listOf(content)
        val list = ArrayList<Element>(5)
        list.add(content)
        if (hasSelection) {
            list.add(startHandle ?: handlePopover(START_HANDLE).also { startHandle = it })
            list.add(endHandle ?: handlePopover(END_HANDLE).also { endHandle = it })
        } else if (!isReadOnly && (value.isNotEmpty() || edit.dragging == CARET_HANDLE)) {
            list.add(caretHandle ?: handlePopover(CARET_HANDLE).also { caretHandle = it })
        }
        if (edit.dragging != NO_HANDLE) {
            list.add(magnifierPopover ?: magnifierPopover().also { magnifierPopover = it })
        } else if (edit.toolbar) {
            val canPaste = !isReadOnly && ((takesPictures && cx.clipboardHasPicture) || !cx.clipboardText.isNullOrEmpty())
            val all = selectionStart == 0 && selectionEnd == value.length
            val key = (if (hasSelection) 1 else 0) + (if (canPaste) 2 else 0) + (if (value.isEmpty()) 4 else 0) + (if (all) 8 else 0)
            var toolbar = toolbarPopover
            if (toolbar == null || key != toolbarFor) {
                val actions = textActions(cx, canPaste)
                toolbarEmpty = actions.isEmpty()
                toolbar = toolbarPopover(actions)
                toolbarPopover = toolbar
                toolbarFor = key
            }
            // A password all selected, with nothing to paste, has no entry to show.
            if (!toolbarEmpty) list.add(toolbar)
        }
        return list
    }

    /** The entries of the toolbar that apply now, in Android's order. */
    private fun textActions(cx: Window, canPaste: Boolean): List<TextAction> {
        fun action(name: String, label: String, run: () -> Unit) = TextAction(name, actionLabels[name] ?: label, run)
        val actions = ArrayList<TextAction>(4)
        // A password's text never leaves the field.
        if (hasSelection && !isReadOnly && !isPassword) {
            actions.add(action("cut", "Cut") {
                cx.clipboardText = value.substring(selectionStart, selectionEnd)
                replace(selectionStart, selectionEnd, "", upstream = false)
                edit.toolbar = false
            })
        }
        if (hasSelection && !isPassword) {
            actions.add(action("copy", "Copy") {
                cx.clipboardText = value.substring(selectionStart, selectionEnd)
                // Copied, the selection has done its work: the caret goes to its end, and text
                // that only shows has no caret to keep.
                select(selectionEnd, selectionEnd, touched = !isReadOnly)
                if (isReadOnly) endTouch() else edit.toolbar = false
            })
        }
        if (canPaste) {
            actions.add(action("paste", "Paste") {
                paste(cx)
                edit.toolbar = false
            })
        }
        if (value.isNotEmpty() && (selectionStart > 0 || selectionEnd < value.length)) {
            actions.add(action("selectAll", "Select all") {
                select(0, value.length, touched = true)
                edit.toolbar = true
            })
        }
        return actions
    }

    private fun handlePopover(which: Int): Popover {
        val placement = when (which) {
            START_HANDLE -> Placement.BelowEnd
            END_HANDLE -> Placement.BelowStart
            else -> Placement.BelowCenter
        }
        val popover = Popover(true, {}, placement, null, modal = false, scrimColor = null, takesFocus = false, dismissible = false, gap = 0f, hoverDelayMillis = -1L, lingerMillis = 0L)
        popover.id("kpui.handle$which")
        // A handle belongs to the caret, which does not fade in either, and follows it.
        popover.motion(PopoverMotion.None)
        popover.anchorAt = { _ -> handleAnchor(which) }
        val box = popover.box
        // Stable names, for tests and style rules.
        box.id(when (which) { START_HANDLE -> "selectionStart"; END_HANDLE -> "selectionEnd"; else -> "caretHandle" }).keepFocus()
        box.onMouseDown { event -> if (event.button == MouseButton.Left) grabHandle(which, event) else event.propagate() }
        box.onMouseMove { event -> if (event.isDragging) dragHandle(event) else event.propagate() }
        box.onMouseUp { releaseHandle() }
        val custom = handleStyle
        defaultHandle(box, which)
        if (custom != null) box.apply(custom)
        return popover
    }

    private fun magnifierPopover(): Popover {
        val popover = Popover(true, {}, Placement.AboveCenter, null, modal = false, scrimColor = null, takesFocus = false, dismissible = false, gap = 12f, hoverDelayMillis = -1L, lingerMillis = 0L)
        popover.id("kpui.magnifier")
        // It is there while a finger drags, and moves with it.
        popover.motion(PopoverMotion.None)
        popover.anchorAt = { _ -> if (edit.dragging == NO_HANDLE) null else caretRect(edit.cursor, edit.upstream) }
        val box = popover.box
        box.id("magnifier")
        val custom = magnifierStyle
        defaultMagnifier(box)
        if (custom != null) box.apply(custom)
        box.add(Magnified())
        return popover
    }

    private fun toolbarPopover(actions: List<TextAction>): Popover {
        val popover = Popover(true, { edit.toolbar = false; restartBlink() }, Placement.AboveCenter, null, modal = false, scrimColor = null, takesFocus = false, dismissible = true, gap = 8f, hoverDelayMillis = -1L, lingerMillis = 0L)
        popover.id("kpui.toolbar")
        popover.anchorAt = { _ -> if (hasSelection) selectionRect() else caretRect(edit.cursor, edit.upstream) }
        val box = popover.box
        box.id("toolbar").keepFocus()
        val custom = toolbarStyle
        if (custom != null) box.custom(actions) else defaultToolbar(box, actions)
        return popover
    }

    /** Where a handle hangs: the caret of its end, in window coordinates; `null` when scrolled out. */
    private fun handleAnchor(which: Int): Rect? {
        return when (which) {
            START_HANDLE -> caretRect(selectionStart, false)
            END_HANDLE -> caretRect(selectionEnd, true)
            else -> caretRect(edit.cursor, edit.upstream)
        }
    }

    private fun caretRect(offset: Int, upstream: Boolean): Rect? {
        val cx = window ?: return null
        val layout = layoutOf(cx)
        val caret = Caret(offset, upstream)
        val x = edit.textLeft + layout.caretX(caret)
        // A caret scrolled out of the field has no handle.
        val box = paintedBounds
        if (x < box.x - 1f || x > box.right + 1f) return null
        if (!isMultiLine) return Rect(x, edit.lineTop, 0f, edit.lineBottom - edit.lineTop)
        val line = layout.lineAt(caret)
        val top = edit.textTop + layout.lineTop(line)
        val height = layout.lineHeight(line)
        if (top + height < box.y - 1f || top > box.bottom + 1f) return null
        return Rect(x, top, 0f, height)
    }

    private fun selectionRect(): Rect? {
        val cx = window ?: return null
        val layout = layoutOf(cx)
        val box = paintedBounds
        if (!isMultiLine) {
            val a = (edit.textLeft + layout.caretX(Caret(selectionStart))).coerceIn(box.x, box.right)
            val b = (edit.textLeft + layout.caretX(Caret(selectionEnd, true))).coerceIn(box.x, box.right)
            return Rect(min(a, b), edit.lineTop, abs(b - a), edit.lineBottom - edit.lineTop)
        }
        // Around the boxes of every line it covers, within the part of the area that shows.
        val boxes = layout.selectionBoxes(selectionStart, selectionEnd)
        if (boxes.isEmpty()) return caretRect(edit.cursor, edit.upstream)
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        var i = 0
        while (i + 3 < boxes.size) {
            left = min(left, boxes[i])
            top = min(top, boxes[i + 1])
            right = max(right, boxes[i] + boxes[i + 2])
            bottom = max(bottom, boxes[i + 1] + boxes[i + 3])
            i += 4
        }
        val x0 = (edit.textLeft + left).coerceIn(box.x, box.right)
        val x1 = (edit.textLeft + right).coerceIn(box.x, box.right)
        val y0 = (edit.textTop + top).coerceIn(box.y, box.bottom)
        val y1 = (edit.textTop + bottom).coerceIn(box.y, box.bottom)
        if (y1 <= y0) return null
        return Rect(x0, y0, x1 - x0, y1 - y0)
    }

    private fun touchSelectWord(event: MouseEvent) {
        if (composing) window?.endComposition()
        // The long press does not wait for the lift to focus: the selection needs the keyboard.
        window?.focus(elementId)
        val offset = caretAt(event).offset
        if (value.isEmpty() || (!isPassword && isSpaceAround(offset))) {
            // Text that only shows has no caret to place: nothing to select there.
            if (isReadOnly) {
                select(offset, offset)
                endTouch()
                return
            }
            select(offset, offset, touched = true)
        } else {
            selectWordAt(offset)
        }
        edit.touch = true
        edit.toolbar = true
        // A long press's finger is still down and may extend the word; the slop counts from here.
        edit.tapping = event.clickCount == 1 && hasSelection
        edit.tapX = event.position.x
        edit.tapY = event.position.y
        edit.wordStart = if (edit.tapping) selectionStart else -1
        edit.wordEnd = selectionEnd
    }

    /** From the long-pressed word to the whole word under [offset], on whichever side it is. */
    private fun extendByWords(offset: Int) {
        val start = edit.wordStart
        val end = edit.wordEnd
        when {
            offset > end -> {
                var to = offset
                while (to < value.length && isWordChar(value[to])) to++
                select(start, if (Graphemes.isBoundary(value, to)) to else Graphemes.next(value, to), touched = true)
            }
            offset < start -> {
                var from = offset
                while (from > 0 && isWordChar(value[from - 1])) from--
                select(end, Graphemes.floor(value, from), touched = true)
            }
            else -> select(start, end, touched = true)
        }
        edit.toolbar = false
    }

    private fun isSpaceAround(offset: Int): Boolean =
        (offset == 0 || !isWordChar(value[offset - 1])) && (offset == value.length || !isWordChar(value[offset]))

    private fun grabHandle(which: Int, event: MouseEvent) {
        val cx = window ?: return
        val layout = layoutOf(cx)
        // The dragged end becomes the cursor, which the field keeps in view while it moves.
        when (which) {
            START_HANDLE -> { edit.anchor = selectionEnd.also { edit.cursor = selectionStart } }
            END_HANDLE -> { edit.anchor = selectionStart.also { edit.cursor = selectionEnd } }
        }
        edit.dragging = which
        edit.toolbar = false
        // What follows is this handle's drag, never a scroll of what is below it.
        if (event.pointer == PointerKind.Touch) cx.holdPress()
        edit.grabX = event.position.x
        edit.grabY = event.position.y
        val caret = Caret(edit.cursor, edit.upstream)
        edit.grabTextX = layout.caretX(caret)
        // The middle of the caret's line: the handle hangs below it, and the finger's way down
        // or up from there picks the line.
        val line = layout.lineAt(caret)
        edit.grabTextY = layout.lineTop(line) + layout.lineHeight(line) / 2f
        restartBlink()
    }

    private fun dragHandle(event: MouseEvent) {
        val cx = window ?: return
        if (edit.dragging == NO_HANDLE) return
        // From where the finger took the handle: the handle's own box moves with the caret.
        val x = edit.grabTextX + (event.position.x - edit.grabX)
        val y = edit.grabTextY + (event.position.y - edit.grabY)
        val caret = layoutOf(cx).caretAt(x, y)
        val offset = caret.offset.coerceIn(0, value.length)
        if (edit.dragging == CARET_HANDLE) {
            select(offset, offset, caret.upstream, touched = true)
        } else if (offset != edit.anchor) {
            // A selection keeps a character at least; its ends may cross.
            select(edit.anchor, offset, caret.upstream, touched = true)
        }
    }

    private fun releaseHandle() {
        if (edit.dragging == NO_HANDLE) return
        edit.dragging = NO_HANDLE
        // Android shows the toolbar again when a selection's handle is let go.
        edit.toolbar = hasSelection
        restartBlink()
    }

    private fun endTouch() {
        edit.touch = false
        edit.toolbar = false
        edit.dragging = NO_HANDLE
        restartBlink()
    }

    /** The text under the dragged handle, larger, for the magnifier's box. */
    private inner class Magnified : Element() {
        override fun buildLayout(cx: Window): LayoutNode {
            val kept = keptNode
            if (kept != null) return kept
            return LayoutNode(Style(grow = 1f, shrink = 1f))
        }

        override fun paint(origin: Point, cx: Window) {
            val bounds = boundsAt(origin, cx)
            val style = textStyle.copy(fontSize = textStyle.fontSize * MAGNIFICATION)
            // The line the caret is on, as one line: in a text area the others are not needed.
            val full = layoutOf(cx)
            val at = Caret(edit.cursor, edit.upstream)
            val line = full.lineAt(at)
            val start = full.lineStart(line)
            val end = max(start, full.lineEnd(line))
            val layout = cx.text.layout(displayed(value.substring(start, end)), style)
            val caret = layout.caretX(Caret(edit.cursor - start, edit.upstream))
            val textX = cx.snap(bounds.x + bounds.width / 2f - caret)
            val textY = cx.snap(bounds.y + (bounds.height - layout.height) / 2f)
            cx.pushClip(bounds)
            if (hasSelection && selectionStart < end && selectionEnd > start) {
                val boxes = layout.selectionBoxes(max(selectionStart, start) - start, min(selectionEnd, end) - start)
                var i = 0
                while (i + 3 < boxes.size) {
                    cx.scene.quad(Rect(textX + boxes[i], textY + boxes[i + 1], boxes[i + 2], boxes[i + 3]), Corners.all(2f), selectionColor)
                    i += 4
                }
            }
            cx.scene.text(layout, textX, textY)
            cx.scene.quad(Rect(cx.snap(textX + caret), textY, CARET_WIDTH, layout.height), Corners.Zero, caretColor ?: textStyle.color)
            cx.popClip()
        }
    }

    private fun defaultHandle(box: Div, which: Int) {
        val style = box.style
        style.width = Px(20f)
        style.height = Px(20f)
        style.background = caretColor ?: rgb(0x3B82F6)
        // A drop whose point touches the caret.
        style.radii = when (which) {
            START_HANDLE -> Corners(10f, 0f, 10f, 10f)
            END_HANDLE -> Corners(0f, 10f, 10f, 10f)
            else -> Corners(0f, 10f, 10f, 10f)
        }
    }

    private fun defaultToolbar(box: Div, actions: List<TextAction>) {
        val style = box.style
        style.display = Display.Flex
        style.direction = FlexDirection.Row
        style.background = rgb(0x262626)
        style.radii = Corners.all(8f)
        for (action in actions) {
            val item = Div()
            item.id(action.name).keepFocus()
            item.style.padding = Edges(10f, 14f, 10f, 14f)
            item.style.cursor = Cursor.Pointer
            item.add(Text(action.label).apply { style.textColor = rgb(0xFAFAFA) })
            item.onClick { action.run() }
            box.add(item)
        }
    }

    private fun defaultMagnifier(box: Div) {
        val style = box.style
        style.width = Px(110f)
        style.height = Px(44f)
        style.background = rgb(0xFFFFFF)
        style.radii = Corners.all(22f)
        style.overflowX = Overflow.Hidden
        style.overflowY = Overflow.Hidden
        style.display = Display.Flex
    }

    // -----------------------------------------------------------------------------------------
    // Editing
    // -----------------------------------------------------------------------------------------

    private val selectionStart get() = min(edit.cursor, edit.anchor)
    private val selectionEnd get() = max(edit.cursor, edit.anchor)
    private val hasSelection get() = edit.cursor != edit.anchor

    /**
     * Whether the caret of the focused field is lit in this frame; asks for the frame in which
     * that changes. In a window the user is not working in ([Window.isWindowActive]) there is
     * no caret and no such frame: a field left focused in a window behind another one would
     * otherwise wake its program twice a second for as long as it runs. Back in front, the
     * caret starts lit.
     */
    private fun caretLit(cx: Window): Boolean {
        if (!cx.isWindowActive) {
            edit.rested = true
            return false
        }
        if (edit.rested) {
            edit.rested = false
            edit.blinkStart = cx.frameTimeNanos
        }
        val elapsed = max(0L, (cx.frameTimeNanos - edit.blinkStart) / 1_000_000L)
        cx.requestFrameAfter(BLINK_MILLIS - elapsed % BLINK_MILLIS)
        return (elapsed / BLINK_MILLIS) % 2L == 0L
    }

    private fun restartBlink() {
        val cx = window ?: return
        edit.blinkStart = cx.nowNanos()
        // Caret and selection live in element state, which `render` of the view does not see.
        cx.invalidate(elementId)
    }

    private fun select(anchor: Int, cursor: Int, upstream: Boolean = false, touched: Boolean = false) {
        if (touched) edit.touch = true
        edit.selectAll = false
        edit.anchor = anchor.coerceIn(0, value.length)
        edit.cursor = cursor.coerceIn(0, value.length)
        edit.upstream = upstream
        edit.reveal = true
        edit.goalX = Float.NaN
        restartBlink()
    }

    /**
     * Puts [replacement] in place of the characters from [start] up to [end]. [upstream] keeps
     * the caret with the text before it, see [Caret.upstream]: after typing, next to what was
     * typed, even where that ends a run of one direction and the next run is elsewhere.
     */
    private fun replace(start: Int, end: Int, replacement: String, upstream: Boolean) {
        val updated = value.substring(0, start) + replacement + value.substring(end)
        edit.selectAll = false
        edit.cursor = start + replacement.length
        edit.anchor = edit.cursor
        edit.upstream = upstream
        edit.reveal = true
        edit.goalX = Float.NaN
        restartBlink()
        if (updated != value) {
            edit.pending = updated
            change(updated)
        }
    }

    private fun insert(typed: String) {
        if (typed.isEmpty()) return
        replace(selectionStart, selectionEnd, typed, upstream = true)
    }

    /**
     * Gives the Enter of a text area to its [onEnter] handler; `true` when the handler took it,
     * `false` when there is none or it called [InputEvent.propagate], and the field breaks the
     * line itself.
     */
    private fun takeEnter(source: InputEvent): Boolean {
        val handler = enterHandler ?: return false
        val event = EnterEvent(value, selectionStart, selectionEnd) { start, end, text -> replace(start, end, text, upstream = false) }
        event.window = source.window
        event.bounds = source.bounds
        try {
            handler(event)
        } finally {
            event.open = false
        }
        return !event.propagating
    }

    /**
     * What typing adds to a single line. A break at an end is an Enter and goes with nothing in
     * its place; one between words comes from more than a key, such as a keyboard's clipboard or
     * its suggestions, and becomes a space as in [pastedText].
     */
    private fun singleLine(text: String): String {
        if (text.none { it == '\n' || it == '\r' || it == '\t' }) return text
        val words = text.trim { it == '\n' || it == '\r' || it == '\t' }
        return joinedLines(words).replace('\t', ' ')
    }

    /** Line breaks as one line feed, as a text area keeps them, whatever the platform sends. */
    private fun lineFeeds(text: String): String =
        if (text.indexOf('\r') < 0) text else text.replace("\r\n", "\n").replace('\r', '\n')

    /** What typing or an input method adds: a line break only in a text area, where Enter makes it too. */
    private fun typedText(text: String): String = if (isMultiLine) lineFeeds(text) else singleLine(text)

    /** What pasting adds: on a single line, the lines of the pasted text with spaces between them. */
    private fun pastedText(text: String): String =
        if (isMultiLine) lineFeeds(text) else joinedLines(text)

    private fun joinedLines(text: String): String = text.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')

    /**
     * What an input method composes replaces the selection on screen, not in the value: the
     * owner sees the text when it is committed, as typed text, and not every step before.
     */
    private fun compose(event: CompositionEvent) {
        // A soft keyboard types through compositions and commits: the handles and the toolbar
        // go until the next touch, as for a key.
        if (edit.touch) endTouch()
        val text = typedText(event.text)
        if (event.isCommit) {
            edit.composition = ""
            when {
                // A soft keyboard's Enter on a text area commits a line break: it meets the same
                // hook as the key.
                isMultiLine && text == "\n" && takeEnter(event) -> {}
                text.isNotEmpty() -> insert(text)
                // Nothing committed in place of a selection removes it, as Android's input
                // methods mean when they compose a word away; a line break filtered from a
                // single line does not.
                event.text.isEmpty() && hasSelection -> replace(selectionStart, selectionEnd, "", upstream = false)
                else -> restartBlink()
            }
        } else {
            edit.composition = text
            edit.compositionCursor = event.cursor.coerceIn(0, text.length)
            // Composing is typing: a field scrolled away comes back, as it does for a key.
            edit.reveal = true
            restartBlink()
        }
        reportComposition()
    }

    /** Reports [text] to the owner, who decides what the value becomes. */
    private fun change(text: String) {
        // A committed composition is what the owner already got while it was composed.
        if (includesComposition && text == (edit.sent ?: boundValue)) return
        edit.sent = text
        onChange(text)
    }

    /**
     * With [includeComposition], tells the owner the text as shown once what is composed
     * changed, and remembers which value that text stands for until the composition ends.
     */
    private fun reportComposition() {
        if (!includesComposition) return
        val v = value
        val s = shown
        if (composing) {
            edit.liveValue = v
            edit.liveShown = s
        } else {
            edit.liveValue = null
            edit.liveShown = null
        }
        // Until the owner renders again, the value is known here and not from it.
        edit.pending = v
        if (s != (edit.sent ?: boundValue)) change(s)
    }

    private fun caretAt(event: MouseEvent): Caret {
        val cx = window ?: return Caret(0)
        val layout = layoutOf(cx)
        // Measured from where the element is now: a cached view can have moved since it painted.
        val x = event.position.x - event.bounds.x - contentInset - edit.room
        val y = event.position.y - event.bounds.y - contentInsetY
        val caret = layout.caretAt(x + edit.scroll, if (isMultiLine) y else 0f)
        if (caret.offset !in 0..value.length) return Caret(caret.offset.coerceIn(0, value.length))
        // A text system of the host's own may know nothing of accents and emoji: the caret
        // still goes to an end of the character that was hit, the nearer one.
        val shown = layout.text
        if (shown.length != value.length || Graphemes.isBoundary(shown, caret.offset)) return caret
        val before = Graphemes.floor(shown, caret.offset)
        val after = Graphemes.next(shown, caret.offset)
        val at = x + edit.scroll
        return Caret(if (abs(layout.caretX(Caret(after)) - at) < abs(layout.caretX(Caret(before)) - at)) after else before)
    }

    /** Moves the cursor one character to the left or right on screen, see [TextLayout.moveCaret]. */
    private fun step(cx: Window, rightward: Boolean, extend: Boolean) {
        val next = layoutOf(cx).moveCaret(Caret(edit.cursor, edit.upstream), rightward)
        move(next.offset, extend, next.upstream)
    }

    /** Ends a selection at its left or right end on screen, which need not be its start or end. */
    private fun collapse(cx: Window, rightward: Boolean) {
        val layout = layoutOf(cx)
        // Across lines, the end of the selection on that side is the one further along the text.
        if (isMultiLine && layout.lineAt(Caret(edit.cursor, edit.upstream)) != layout.lineAt(Caret(edit.anchor))) {
            return if (rightward) move(selectionEnd, false) else move(selectionStart, false)
        }
        val cursorX = layout.caretX(Caret(edit.cursor, edit.upstream))
        val anchorX = layout.caretX(Caret(edit.anchor))
        if ((anchorX > cursorX) == rightward) move(edit.anchor, false) else move(edit.cursor, false, edit.upstream)
    }

    /**
     * Where Backspace at [offset] deletes from: a whole emoji, but only the last mark of a
     * letter with several ([Graphemes.backspace]). A password shows a dot for every code point
     * and loses one at a time.
     */
    private fun previousOffset(offset: Int): Int {
        if (offset <= 0) return 0
        if (!isPassword) return Graphemes.backspace(value, offset)
        val step = if (offset >= 2 && value[offset - 1].isLowSurrogate() && value[offset - 2].isHighSurrogate()) 2 else 1
        return offset - step
    }

    /** Where Delete at [offset] deletes up to: the whole character after it, as a reader counts them. */
    private fun nextOffset(offset: Int): Int {
        if (offset >= value.length) return value.length
        if (!isPassword) return Graphemes.next(value, offset)
        val step = if (offset + 1 < value.length && value[offset].isHighSurrogate() && value[offset + 1].isLowSurrogate()) 2 else 1
        return offset + step
    }

    // A password has no words to show: a word step, or a double click, takes all of it.

    private fun wordStart(offset: Int): Int {
        if (isPassword) return 0
        var i = offset
        while (i > 0 && !isWordChar(value[i - 1])) i--
        while (i > 0 && isWordChar(value[i - 1])) i--
        return Graphemes.floor(value, i)
    }

    private fun wordEnd(offset: Int): Int {
        if (isPassword) return value.length
        var i = offset
        while (i < value.length && !isWordChar(value[i])) i++
        while (i < value.length && isWordChar(value[i])) i++
        return if (Graphemes.isBoundary(value, i)) i else Graphemes.next(value, i)
    }

    private fun selectWordAt(offset: Int) {
        if (isPassword) return select(0, value.length)
        var start = offset
        var end = offset
        while (start > 0 && isWordChar(value[start - 1])) start--
        while (end < value.length && isWordChar(value[end])) end++
        select(Graphemes.floor(value, start), if (Graphemes.isBoundary(value, end)) end else Graphemes.next(value, end))
    }

    private fun move(target: Int, extend: Boolean, upstream: Boolean = false) {
        if (extend) select(edit.anchor, target, upstream) else select(target, target, upstream)
    }

    /** The text laid out as shown, dots for a [password]: carets and hit tests go by it. */
    private fun layoutOf(cx: Window): TextLayout = cx.text.layout(displayed(value), textStyle, wrapWidth)

    /**
     * Moves the caret [distance] down (up when negative) in a text area: to the line there, as
     * near to [EditState.goalX] as it has characters. Past the first or last line it goes to
     * the start or end of the text, as in other editors.
     */
    private fun moveVertically(cx: Window, distance: Float, extend: Boolean) {
        val layout = layoutOf(cx)
        val caret = Caret(edit.cursor, edit.upstream)
        val goal = if (edit.goalX.isNaN()) layout.caretX(caret) else edit.goalX
        val line = layout.lineAt(caret)
        val y = layout.lineTop(line) + layout.lineHeight(line) / 2f + distance
        val target = when {
            y < 0f -> Caret(0, upstream = true)
            y >= layout.height -> Caret(value.length)
            else -> layout.caretAt(goal, y)
        }
        move(target.offset.coerceIn(0, value.length), extend, target.upstream)
        edit.goalX = goal
    }

    /** The height of a line of the text area, which Up and Down move by: the caret's own. */
    private fun caretLineHeight(cx: Window): Float {
        val layout = layoutOf(cx)
        return layout.lineHeight(layout.lineAt(Caret(edit.cursor, edit.upstream)))
    }

    /**
     * Page Up and Page Down: the caret moves by what the area shows, and the text scrolls by as
     * much, so that the caret stays where it was in the box.
     */
    private fun movePage(cx: Window, down: Boolean, extend: Boolean) {
        val viewport = paintedBounds.height - style.padding.vertical - style.borderWidths.vertical
        val page = max(caretLineHeight(cx), viewport)
        val state = cx.state(elementId)
        state.scrollY = (state.scrollY + if (down) page else -page).coerceIn(0f, state.maxScrollY)
        moveVertically(cx, if (down) page else -page, extend)
    }

    /** Home and End in a text area: the start or end of the line on screen, not of the text. */
    private fun moveToLineEdge(cx: Window, end: Boolean, extend: Boolean) {
        val layout = layoutOf(cx)
        val line = layout.lineAt(Caret(edit.cursor, edit.upstream))
        if (end) {
            // Upstream: where the line was wrapped, its end is the next one's start as well.
            move(layout.lineEnd(line), extend, upstream = true)
        } else {
            val start = layout.lineStart(line)
            // At the start of a paragraph upstream means its left edge (see [Caret]); at the
            // start of a wrapped line it would mean the end of the line before.
            move(start, extend, upstream = start == 0 || value[start - 1] == '\n')
        }
    }

    private fun handleKey(event: KeyEvent) {
        val cx = window ?: return
        // Input methods take the keys while they compose; one that comes through anyway would
        // edit the text around a composition that is not part of it yet.
        if (composing) return event.propagate()
        val mods = event.modifiers
        if (isReadOnly) return readOnlyKey(event)
        when (event.key) {
            // Deleting backwards leaves the caret with the text before it, forwards where it was.
            Keys.Backspace -> when {
                hasSelection -> replace(selectionStart, selectionEnd, "", upstream = false)
                mods.primary -> replace(wordStart(edit.cursor), edit.cursor, "", upstream = true)
                else -> replace(previousOffset(edit.cursor), edit.cursor, "", upstream = true)
            }
            Keys.Delete -> when {
                hasSelection -> replace(selectionStart, selectionEnd, "", upstream = false)
                mods.primary -> replace(edit.cursor, wordEnd(edit.cursor), "", edit.upstream)
                else -> replace(edit.cursor, nextOffset(edit.cursor), "", edit.upstream)
            }
            // The arrows move by what is on screen, also through text that reads right to left.
            // By words they move through the text, which is the same in text of one direction.
            Keys.Left -> when {
                mods.primary -> move(wordStart(edit.cursor), mods.shift)
                hasSelection && !mods.shift -> collapse(cx, rightward = false)
                else -> step(cx, rightward = false, extend = mods.shift)
            }
            Keys.Right -> when {
                mods.primary -> move(wordEnd(edit.cursor), mods.shift)
                hasSelection && !mods.shift -> collapse(cx, rightward = true)
                else -> step(cx, rightward = true, extend = mods.shift)
            }
            // The start of the line on its left, also when a word that reads right to left begins it.
            Keys.Home -> if (isMultiLine && !mods.primary) moveToLineEdge(cx, end = false, mods.shift) else move(0, mods.shift, upstream = true)
            Keys.End -> if (isMultiLine && !mods.primary) moveToLineEdge(cx, end = true, mods.shift) else move(value.length, mods.shift)
            Keys.Up -> if (isMultiLine) moveVertically(cx, -caretLineHeight(cx), mods.shift) else event.propagate()
            Keys.Down -> if (isMultiLine) moveVertically(cx, caretLineHeight(cx), mods.shift) else event.propagate()
            Keys.PageUp -> if (isMultiLine) movePage(cx, down = false, mods.shift) else event.propagate()
            Keys.PageDown -> if (isMultiLine) movePage(cx, down = true, mods.shift) else event.propagate()
            Keys.Enter -> {
                val submit = submitHandler
                when {
                    isMultiLine && !mods.primary -> if (!takeEnter(event)) insert("\n")
                    submit != null -> submit()
                    else -> event.propagate()
                }
            }
            "a" -> if (mods.shortcut) select(0, value.length) else event.propagate()
            // A password's text never leaves the field: copy and cut do nothing there.
            "c" -> if (mods.shortcut) {
                if (hasSelection && !isPassword) cx.clipboardText = value.substring(selectionStart, selectionEnd)
            } else event.propagate()
            "x" -> if (mods.shortcut) {
                if (hasSelection && !isPassword) {
                    cx.clipboardText = value.substring(selectionStart, selectionEnd)
                    replace(selectionStart, selectionEnd, "", upstream = false)
                }
            } else event.propagate()
            "v" -> if (mods.shortcut) {
                paste(cx)
            } else event.propagate()
            else -> event.propagate()
        }
    }

    /** What keys do in text that only shows: select and copy; the rest goes to what is around it. */
    private fun readOnlyKey(event: KeyEvent) {
        val mods = event.modifiers
        when {
            mods.shortcut && event.key == "a" -> select(0, value.length)
            mods.shortcut && event.key == "c" -> if (hasSelection) cx().clipboardText = value.substring(selectionStart, selectionEnd)
            // Shift and the arrows extend the selection; without Shift they are the page's.
            mods.shift && event.key == Keys.Left -> step(cx(), rightward = false, extend = true)
            mods.shift && event.key == Keys.Right -> step(cx(), rightward = true, extend = true)
            mods.shift && event.key == Keys.Home -> move(0, true, upstream = true)
            mods.shift && event.key == Keys.End -> move(value.length, true)
            mods.shift && event.key == Keys.Up -> moveVertically(cx(), -caretLineHeight(cx()), true)
            mods.shift && event.key == Keys.Down -> moveVertically(cx(), caretLineHeight(cx()), true)
            else -> event.propagate()
        }
    }

    private fun cx(): Window = window!!

    /**
     * Whether a letter with these modifiers is a shortcut (select all, copy, cut, paste) and not
     * a character: Control or Command without Alt. Windows reports AltGr as Control and Alt, and
     * AltGr with A, C, X or V types a letter on many layouts (Polish ą, ć and ź, Czech @, & and
     * #), which then arrives as typed text.
     */
    private val Modifiers.shortcut: Boolean get() = primary && !alt

    // -----------------------------------------------------------------------------------------
    // Content
    // -----------------------------------------------------------------------------------------

    /** The text itself with selection and caret; the surrounding [Div] provides the box. */
    private inner class Content : Element() {
        // On one line it takes the field's width; in a text area its height is that of its
        // lines, which the area scrolls through when it is not as tall.
        // Lines that do not wrap make it as wide as the longest, which the area scrolls sideways.
        private val contentStyle = when {
            isReadOnly -> Style(grow = 1f, shrink = 1f)
            !isMultiLine -> Style(grow = 1f, shrink = 1f, basis = Px.Zero)
            wraps -> Style(grow = 1f, shrink = 0f)
            else -> Style(grow = 1f, shrink = 0f, alignSelf = Align.Start)
        }
        private var laidOutLines = 0
        private var laidOutWraps = true

        // What the kept node was made for; its size depends on nothing else.
        private var laidOutValue: String? = null
        private var laidOutStyle: TextStyle? = null

        override fun buildLayout(cx: Window): LayoutNode {
            val inherited = cx.textStyle
            val text = displayed(shown)
            val kept = keptNode
            if (kept != null && text == laidOutValue && inherited == laidOutStyle && minLineCount == laidOutLines && wraps == laidOutWraps) return kept
            laidOutValue = text
            laidOutStyle = inherited
            laidOutLines = minLineCount
            laidOutWraps = wraps
            textStyle = inherited
            if (isMultiLine) return areaNode(cx, text, inherited)
            val line = cx.text.layout(text.ifEmpty { "Ag" }, inherited)
            val lineHeight = line.height
            // One line whatever the width, so its baseline is that of the line: what a label in
            // a row aligned by baselines (itemsBaseline) stands on.
            val firstBaseline = line.firstBaseline
            return LayoutNode(contentStyle, measure = { knownW, _, availW, _ ->
                Size(knownW ?: if (availW.isFinite()) availW else cx.text.layout(text, inherited).width, lineHeight)
            }).apply { baseline = BaselineFunction { _, _ -> firstBaseline } }
        }

        /**
         * A text area's lines: as wide as the area, or as the longest line where they do not
         * wrap, and as tall as they are, [minLines] at least.
         */
        private fun areaNode(cx: Window, text: String, inherited: TextStyle): LayoutNode {
            val sample = cx.text.layout("Ag", inherited)
            val least = sample.height * minLineCount
            val firstBaseline = sample.firstBaseline
            val wrapping = wraps
            val readOnly = isReadOnly
            return LayoutNode(contentStyle, measure = { knownW, knownH, availW, _ ->
                val natural = cx.text.layout(text, inherited)
                val width = when {
                    // Text that only shows is as wide as its longest line, like a text, up to
                    // the width it has; one pixel more keeps that line from breaking by rounding.
                    readOnly && knownW == null -> if (availW.isFinite()) min(availW, natural.width + 1f) else natural.width + 1f
                    !wrapping -> max(knownW ?: if (availW.isFinite()) availW else 0f, natural.width + CARET_WIDTH)
                    else -> knownW ?: if (availW.isFinite()) availW else natural.width
                }
                val lines = if (wrapping) cx.text.layout(text, inherited, width) else natural
                Size(width, knownH ?: max(least, lines.height))
            }).apply { baseline = BaselineFunction { _, _ -> firstBaseline } }
        }

        override fun paint(origin: Point, cx: Window) {
            val bounds = boundsAt(origin, cx)
            contentInset = bounds.x - paintedBounds.x
            contentInsetY = bounds.y - paintedBounds.y
            if (isMultiLine) {
                wrapWidth = if (wraps) bounds.width else Float.POSITIVE_INFINITY
                return paintArea(bounds, cx)
            }
            val focused = cx.isFocused(elementId)
            val text = displayed(shown)
            val layout = cx.text.layout(text, textStyle)
            // While an input method composes, its caret is the one to show, inside the composition.
            val composed = selectionStart
            val caret = if (composing) layout.caretX(Caret(composedCaret, upstream = true))
            else layout.caretX(Caret(edit.cursor, edit.upstream))
            // A line read from the right starts at the field's right edge, with room for the
            // caret before its first character; one too long for the field scrolls as any other.
            val startsRight = (layout as? ShapedTextLayout)?.lines?.get(0)?.isRtl == true
            val maxScroll = max(0f, layout.width - bounds.width + 1f)
            if (focused || composing) {
                if (caret - edit.scroll > bounds.width - 1f) edit.scroll = caret - bounds.width + 1f
                if (caret - edit.scroll < 0f) edit.scroll = caret
            } else {
                // A field nobody is in shows where its text starts, as Android's and a browser's
                // do: a long title reads from its first word. The caret, wherever it is, comes
                // back into view with the focus; a tap puts it where the finger is.
                edit.scroll = if (startsRight) maxScroll else 0f
            }
            edit.scroll = edit.scroll.coerceIn(0f, maxScroll)
            edit.room = if (startsRight) max(0f, bounds.width - 1f - layout.width) else 0f
            val textX = cx.snap(bounds.x + edit.room - edit.scroll)
            edit.textLeft = textX
            edit.lineTop = bounds.y
            edit.lineBottom = bounds.bottom
            edit.caretX = textX + caret - paintedBounds.x
            edit.caretY = bounds.y - paintedBounds.y
            edit.caretHeight = bounds.height
            if (edit.reveal && focused) {
                // The caret over the field's whole height, so that a field scrolled into view
                // shows whole. Only when it moved: scrolling the field away is left alone. A tap
                // focuses when the finger lifts, so the request waits for the focus.
                edit.reveal = false
                cx.scrollIntoView(elementId, Rect(edit.caretX, 0f, CARET_WIDTH, paintedBounds.height))
            }

            cx.pushClip(Rect(bounds.x - 1f, bounds.y - 1f, bounds.width + 2f, bounds.height + 2f))
            if (text.isEmpty() && placeholder.isNotEmpty()) {
                val hint = textStyle.copy(color = placeholderColor ?: textStyle.color.withAlpha(0.45f))
                cx.scene.text(cx.text.layout(placeholder, hint, bounds.width, 1, true), bounds.x, bounds.y)
            }
            if (composing) {
                // Underlined as input methods expect, in one piece per run of one direction.
                val boxes = layout.selectionBoxes(composed, composed + edit.composition.length)
                val thickness = max(1f, cx.snap(textStyle.fontSize / 14f))
                var i = 0
                while (i + 3 < boxes.size) {
                    cx.scene.quad(
                        Rect(textX + boxes[i], bounds.y + boxes[i + 1] + boxes[i + 3] - thickness, boxes[i + 2], thickness),
                        Corners.Zero, textStyle.color,
                    )
                    i += 4
                }
            } else if (focused && hasSelection) {
                // More than one box where the selection crosses a change of direction.
                val boxes = layout.selectionBoxes(selectionStart, selectionEnd)
                var i = 0
                while (i + 3 < boxes.size) {
                    cx.scene.quad(
                        Rect(textX + boxes[i], bounds.y + boxes[i + 1], boxes[i + 2], boxes[i + 3]),
                        Corners.all(2f), selectionColor,
                    )
                    i += 4
                }
            }
            if (text.isNotEmpty()) cx.scene.text(layout, textX, bounds.y)
            // A finger's selection shows its handles instead of a caret, as on Android.
            if (focused && !(edit.touch && hasSelection) && caretLit(cx)) {
                cx.scene.quad(
                    Rect(cx.snap(textX + caret), bounds.y, CARET_WIDTH, bounds.height),
                    Corners.Zero, caretColor ?: textStyle.color,
                )
            }
            cx.popClip()
        }

        /**
         * A text area's lines, all of them: the area around clips them to what shows, scrolled
         * by its offset, which has already moved [bounds].
         */
        private fun paintArea(bounds: Rect, cx: Window) {
            val focused = cx.isFocused(elementId)
            val text = displayed(shown)
            val layout = cx.text.layout(text, textStyle, wrapWidth)
            val composed = selectionStart
            val at = if (composing) Caret(composedCaret, upstream = true) else Caret(edit.cursor, edit.upstream)
            val caretX = layout.caretX(at)
            val line = layout.lineAt(at)
            val caretTop = layout.lineTop(line)
            val caretHeight = layout.lineHeight(line)
            edit.scroll = 0f
            edit.room = 0f
            val textX = cx.snap(bounds.x)
            val textY = cx.snap(bounds.y)
            edit.textLeft = textX
            edit.textTop = textY
            edit.lineTop = bounds.y
            edit.lineBottom = bounds.bottom
            edit.caretX = textX + caretX - paintedBounds.x
            edit.caretY = textY + caretTop - paintedBounds.y
            edit.caretHeight = caretHeight
            if (edit.reveal && focused && !isReadOnly) {
                // The caret's line, in the area, which scrolls itself, and in the containers around it.
                edit.reveal = false
                cx.scrollContentIntoView(elementId, Rect(edit.caretX, edit.caretY, CARET_WIDTH, caretHeight))
            }

            cx.pushClip(Rect(bounds.x - 1f, bounds.y - 1f, bounds.width + 2f, bounds.height + 2f))
            if (text.isEmpty() && placeholder.isNotEmpty()) {
                val hint = textStyle.copy(color = placeholderColor ?: textStyle.color.withAlpha(0.45f))
                cx.scene.text(cx.text.layout(placeholder, hint, bounds.width), bounds.x, bounds.y)
            }
            if (composing) {
                val boxes = layout.selectionBoxes(composed, composed + edit.composition.length)
                val thickness = max(1f, cx.snap(textStyle.fontSize / 14f))
                var i = 0
                while (i + 3 < boxes.size) {
                    cx.scene.quad(
                        Rect(textX + boxes[i], textY + boxes[i + 1] + boxes[i + 3] - thickness, boxes[i + 2], thickness),
                        Corners.Zero, textStyle.color,
                    )
                    i += 4
                }
            } else if (focused && hasSelection) {
                // A box per line it covers, and more where it crosses a change of direction.
                val boxes = layout.selectionBoxes(selectionStart, selectionEnd)
                var i = 0
                while (i + 3 < boxes.size) {
                    cx.scene.quad(Rect(textX + boxes[i], textY + boxes[i + 1], boxes[i + 2], boxes[i + 3]), Corners.all(2f), selectionColor)
                    i += 4
                }
            }
            if (text.isNotEmpty()) cx.scene.text(layout, textX, textY)
            if (focused && !isReadOnly && !(edit.touch && hasSelection) && caretLit(cx)) {
                cx.scene.quad(Rect(cx.snap(textX + caretX), textY + caretTop, CARET_WIDTH, caretHeight), Corners.Zero, caretColor ?: textStyle.color)
            }
            cx.popClip()
        }
    }
}

/** A letter, a digit or a mark on one: what a word step and a double click take together. */
private fun isWordChar(char: Char): Boolean {
    if (char.isLetterOrDigit()) return true
    if (char.code < 0x300) return false
    val category = char.category
    return category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK ||
        category == CharCategory.ENCLOSING_MARK
}

private const val MASK = '\u2022'

/** A combining grapheme joiner: invisible, it keeps the dot of a surrogate pair one character. */
private const val MASK_JOINER = '\u034F'

/**
 * A dot for every character of [text], of the same length, so that offsets into the text are
 * offsets into the dots: the second half of a surrogate pair joins its dot.
 */
internal fun masked(text: String): String {
    if (text.isEmpty()) return text
    val out = CharArray(text.length)
    for (i in text.indices) {
        out[i] = if (i > 0 && text[i].isLowSurrogate() && text[i - 1].isHighSurrogate()) MASK_JOINER else MASK
    }
    return out.concatToString()
}

/** Creates a standalone single-line text editor, see [ParentElement.textInput]. */
fun textInput(value: String, onChange: (String) -> Unit, block: TextInput.() -> Unit = {}): TextInput =
    TextInput(value, onChange).apply(block)

/**
 * Adds a single-line text editor showing [value]. Assign the edited text in [onChange]:
 *
 * ```
 * var name by state("")
 * textInput(name, { name = it }) { placeholder("Your name") }
 * ```
 */
fun ParentElement.textInput(value: String, onChange: (String) -> Unit, block: TextInput.() -> Unit = {}): TextInput =
    add(TextInput(value, onChange).apply(block))

/** Creates a standalone multi-line text editor, see [ParentElement.textArea]. */
fun textArea(value: String, onChange: (String) -> Unit, block: TextInput.() -> Unit = {}): TextInput =
    TextInput(value, onChange, isMultiLine = true).apply(block)

/** Creates text that can be selected and copied but not edited, see [ParentElement.readOnlyText]. */
fun readOnlyText(text: String, block: TextInput.() -> Unit = {}): TextInput =
    TextInput(text, {}, isMultiLine = true, isReadOnly = true).apply(block)

/**
 * Adds [text] that a mouse or a finger can select and copy, but nothing edits: it wraps at its
 * width like a text, shows no caret, and on a phone a long press selects a word, with handles,
 * the magnifier and a toolbar to copy or select all, as in a text field (roadmap I5). The
 * themed version is `selectableText` in kpui-components.
 *
 * ```
 * readOnlyText("Order 4711, shipped today") { textColor(rgb(0x404040)) }
 * ```
 */
fun ParentElement.readOnlyText(text: String, block: TextInput.() -> Unit = {}): TextInput =
    add(TextInput(text, {}, isMultiLine = true, isReadOnly = true).apply(block))

/**
 * Adds a multi-line text editor showing [value]: Enter breaks the line, Up and Down move between
 * lines, Home and End go to the ends of the line on screen. It is as tall as its lines
 * ([TextInput.minLines] at least); give it a height or a maximum height and it scrolls.
 *
 * ```
 * var notes by state("")
 * textArea(notes, { notes = it }) { minLines(3); maxH(160.px) }
 * ```
 */
fun ParentElement.textArea(value: String, onChange: (String) -> Unit, block: TextInput.() -> Unit = {}): TextInput =
    add(TextInput(value, onChange, isMultiLine = true).apply(block))
