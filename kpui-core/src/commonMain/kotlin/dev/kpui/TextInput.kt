package dev.kpui

import kotlin.math.max
import kotlin.math.min

private class EditState {
    var cursor = 0
    var anchor = 0

    /** Which side of a change of direction the cursor is drawn on, see [Caret.upstream]. */
    var upstream = false
    var scroll = 0f
    var blinkStart = 0L
    var initialised = false

    /** The caret moved by an edit or a selection and should be scrolled into view when painted. */
    var reveal = false

    /** Text after edits that happened since the last frame, before the owner re-rendered. */
    var pending: String? = null

    /**
     * What an input method composes, shown in place of the selection but not part of the
     * value, and where its caret is in it.
     */
    var composition = ""
    var compositionCursor = 0

    /** The caret as last painted, relative to the element, for input methods; see [Div.caretBounds]. */
    var caretX = 0f
    var caretY = 0f
    var caretHeight = 0f
}

private const val BLINK_MILLIS = 530L
private const val CARET_WIDTH = 1.5f

/**
 * A single-line text editor, the primitive behind text fields. It is controlled, like in
 * Compose: it shows the given value and reports edits through [onChange]; keep the text in a `state`
 * property and assign it there. Cursor, selection and scroll position are kept per element.
 *
 * It is a [Div], so the usual styling applies (padding, border, `focus { }`, ...).
 */
class TextInput(private val boundValue: String, private val onChange: (String) -> Unit) : Div() {
    /**
     * Several key events can arrive between two frames. Each must build on the previous edit,
     * not on the text this element was created with, or fast typing would drop characters.
     */
    private val value: String get() = edit.pending ?: boundValue

    private val composing: Boolean get() = edit.composition.isNotEmpty()

    /** What is on screen: the value, with what an input method composes in place of the selection. */
    private val shown: String
        get() = if (!composing) value else value.substring(0, selectionStart) + edit.composition + value.substring(selectionEnd)

    private var placeholder = ""
    private var placeholderColor: Color? = null
    private var selectionColor: Color = rgba(59, 130, 246, 0.35f)
    private var caretColor: Color? = null
    private var submitHandler: (() -> Unit)? = null

    private var window: Window? = null
    private var edit = EditState()
    private var textStyle = TextStyle()

    /** Distance from the left edge of this element to where the text starts. */
    private var contentInset = 0f

    init {
        style.display = Display.Flex
        style.alignItems = Align.Center
        style.cursor = Cursor.Text
        style.overflowX = Overflow.Hidden
        style.overflowY = Overflow.Hidden
        focusable()
        onTextInput { typed ->
            edit.composition = ""
            insert(singleLine(typed))
        }
        onComposition { event -> compose(event) }
        caretBounds { if (edit.caretHeight > 0f) Rect(edit.caretX, edit.caretY, 1f, edit.caretHeight) else null }
        onKeyDown { event -> handleKey(event) }
        onMouseDown { event ->
            // A click ends what an input method composes where it was composed, then moves the caret.
            if (composing) window?.endComposition()
            val caret = caretAt(event)
            val offset = caret.offset
            when {
                event.clickCount == 2 -> selectWordAt(offset)
                event.clickCount >= 3 -> select(0, value.length)
                event.modifiers.shift -> select(edit.anchor, offset, caret.upstream)
                else -> select(offset, offset, caret.upstream)
            }
        }
        onMouseMove { event ->
            if (event.isDragging) {
                val caret = caretAt(event)
                select(edit.anchor, caret.offset, caret.upstream)
            } else {
                event.propagate()
            }
        }
        onFocusChange { restartBlink() }
    }

    fun placeholder(text: String): TextInput = apply { placeholder = text }

    /** The placeholder, which a screen reader reads as the field's label when it has none. */
    internal val placeholderText: String get() = placeholder

    /** The text as the field shows it. */
    internal val currentText: String get() = value

    /** Replaces the text, as an assistive technology asks to: the caller's `onChange` decides. */
    internal fun replaceText(text: String) = onChange(text)
    fun placeholderColor(color: Color): TextInput = apply { placeholderColor = color }
    fun selectionColor(color: Color): TextInput = apply { selectionColor = color }
    fun caretColor(color: Color): TextInput = apply { caretColor = color }

    /** Called when Enter is pressed. */
    fun onSubmit(handler: () -> Unit): TextInput = apply { submitHandler = handler }

    override val kind: String get() = "textInput"

    // Its one child is its own, added while it is laid out.
    override val renderedChildren: List<Element> get() = emptyList()

    override fun describe(into: MutableList<String>) {
        into.add("value=\"$boundValue\"")
        if (placeholder.isNotEmpty()) into.add("placeholder=\"$placeholder\"")
        if (placeholderColor != null) into.add("placeholderColor=$placeholderColor")
        into.add("selectionColor=$selectionColor")
        if (caretColor != null) into.add("caretColor=$caretColor")
        if (submitHandler != null) into.add("onSubmit")
        super.describe(into)
    }

    override fun prepare(cx: Window) {
        window = cx
        edit = cx.state(elementId).slot("kpui.edit") { EditState() }
        edit.pending = null
        if (!edit.initialised) {
            edit.initialised = true
            edit.cursor = value.length
            edit.anchor = value.length
        }
        edit.cursor = edit.cursor.coerceIn(0, value.length)
        edit.anchor = edit.anchor.coerceIn(0, value.length)
        // This runs for every layout of the element, which a blinking caret causes twice a
        // second. The content stays the same element, so that it can keep its layout.
        if (children.isEmpty()) add(Content())
    }

    // -----------------------------------------------------------------------------------------
    // Editing
    // -----------------------------------------------------------------------------------------

    private val selectionStart get() = min(edit.cursor, edit.anchor)
    private val selectionEnd get() = max(edit.cursor, edit.anchor)
    private val hasSelection get() = edit.cursor != edit.anchor

    private fun restartBlink() {
        val cx = window ?: return
        edit.blinkStart = cx.nowNanos()
        // Caret and selection live in element state, which `render` of the view does not see.
        cx.invalidate(elementId)
    }

    private fun select(anchor: Int, cursor: Int, upstream: Boolean = false) {
        edit.anchor = anchor.coerceIn(0, value.length)
        edit.cursor = cursor.coerceIn(0, value.length)
        edit.upstream = upstream
        edit.reveal = true
        restartBlink()
    }

    /**
     * Puts [replacement] in place of the characters from [start] up to [end]. [upstream] keeps
     * the caret with the text before it, see [Caret.upstream]: after typing, next to what was
     * typed, even where that ends a run of one direction and the next run is elsewhere.
     */
    private fun replace(start: Int, end: Int, replacement: String, upstream: Boolean) {
        val updated = value.substring(0, start) + replacement + value.substring(end)
        edit.cursor = start + replacement.length
        edit.anchor = edit.cursor
        edit.upstream = upstream
        edit.reveal = true
        restartBlink()
        if (updated != value) {
            edit.pending = updated
            onChange(updated)
        }
    }

    private fun insert(typed: String) {
        if (typed.isEmpty()) return
        replace(selectionStart, selectionEnd, typed, upstream = true)
    }

    private fun singleLine(text: String): String = text.filter { it != '\n' && it != '\r' && it != '\t' }

    /**
     * What an input method composes replaces the selection on screen, not in the value: the
     * owner sees the text when it is committed, as typed text, and not every step before.
     */
    private fun compose(event: CompositionEvent) {
        val text = singleLine(event.text)
        if (event.isCommit) {
            edit.composition = ""
            if (text.isNotEmpty()) insert(text) else restartBlink()
        } else {
            edit.composition = text
            edit.compositionCursor = event.cursor.coerceIn(0, text.length)
            // Composing is typing: a field scrolled away comes back, as it does for a key.
            edit.reveal = true
            restartBlink()
        }
    }

    private fun caretAt(event: MouseEvent): Caret {
        val cx = window ?: return Caret(0)
        val layout = cx.text.layout(value, textStyle)
        // Measured from where the element is now: a cached view can have moved since it painted.
        val x = event.position.x - event.bounds.x - contentInset
        val caret = layout.caretAt(x + edit.scroll, 0f)
        return if (caret.offset in 0..value.length) caret else Caret(caret.offset.coerceIn(0, value.length))
    }

    /** Moves the cursor one character to the left or right on screen, see [TextLayout.moveCaret]. */
    private fun step(cx: Window, rightward: Boolean, extend: Boolean) {
        val next = cx.text.layout(value, textStyle).moveCaret(Caret(edit.cursor, edit.upstream), rightward)
        move(next.offset, extend, next.upstream)
    }

    /** Ends a selection at its left or right end on screen, which need not be its start or end. */
    private fun collapse(cx: Window, rightward: Boolean) {
        val layout = cx.text.layout(value, textStyle)
        val cursorX = layout.caretX(Caret(edit.cursor, edit.upstream))
        val anchorX = layout.caretX(Caret(edit.anchor))
        if ((anchorX > cursorX) == rightward) move(edit.anchor, false) else move(edit.cursor, false, edit.upstream)
    }

    /** Steps over a surrogate pair as one character. */
    private fun previousOffset(offset: Int): Int {
        if (offset <= 0) return 0
        val step = if (offset >= 2 && value[offset - 1].isLowSurrogate() && value[offset - 2].isHighSurrogate()) 2 else 1
        return offset - step
    }

    private fun nextOffset(offset: Int): Int {
        if (offset >= value.length) return value.length
        val step = if (offset + 1 < value.length && value[offset].isHighSurrogate() && value[offset + 1].isLowSurrogate()) 2 else 1
        return offset + step
    }

    private fun wordStart(offset: Int): Int {
        var i = offset
        while (i > 0 && !value[i - 1].isLetterOrDigit()) i--
        while (i > 0 && value[i - 1].isLetterOrDigit()) i--
        return i
    }

    private fun wordEnd(offset: Int): Int {
        var i = offset
        while (i < value.length && !value[i].isLetterOrDigit()) i++
        while (i < value.length && value[i].isLetterOrDigit()) i++
        return i
    }

    private fun selectWordAt(offset: Int) {
        var start = offset
        var end = offset
        while (start > 0 && value[start - 1].isLetterOrDigit()) start--
        while (end < value.length && value[end].isLetterOrDigit()) end++
        select(start, end)
    }

    private fun move(target: Int, extend: Boolean, upstream: Boolean = false) {
        if (extend) select(edit.anchor, target, upstream) else select(target, target, upstream)
    }

    private fun handleKey(event: KeyEvent) {
        val cx = window ?: return
        // Input methods take the keys while they compose; one that comes through anyway would
        // edit the text around a composition that is not part of it yet.
        if (composing) return event.propagate()
        val mods = event.modifiers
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
            Keys.Home -> move(0, mods.shift, upstream = true)
            Keys.End -> move(value.length, mods.shift)
            Keys.Enter -> {
                val submit = submitHandler
                if (submit != null) submit() else event.propagate()
            }
            "a" -> if (mods.primary) select(0, value.length) else event.propagate()
            "c" -> if (mods.primary) {
                if (hasSelection) cx.clipboardText = value.substring(selectionStart, selectionEnd)
            } else event.propagate()
            "x" -> if (mods.primary) {
                if (hasSelection) {
                    cx.clipboardText = value.substring(selectionStart, selectionEnd)
                    replace(selectionStart, selectionEnd, "", upstream = false)
                }
            } else event.propagate()
            "v" -> if (mods.primary) {
                cx.clipboardText?.let { pasted -> insert(pasted.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')) }
            } else event.propagate()
            else -> event.propagate()
        }
    }

    // -----------------------------------------------------------------------------------------
    // Content
    // -----------------------------------------------------------------------------------------

    /** The text itself with selection and caret; the surrounding [Div] provides the box. */
    private inner class Content : Element() {
        private val contentStyle = Style(grow = 1f, shrink = 1f, basis = Px.Zero)

        // What the kept node was made for; its size depends on nothing else.
        private var laidOutValue: String? = null
        private var laidOutStyle: TextStyle? = null

        override fun buildLayout(cx: Window): LayoutNode {
            val inherited = cx.textStyle
            val text = shown
            val kept = keptNode
            if (kept != null && text == laidOutValue && inherited == laidOutStyle) return kept
            laidOutValue = text
            laidOutStyle = inherited
            textStyle = inherited
            val lineHeight = cx.text.layout(text.ifEmpty { "Ag" }, inherited).height
            return LayoutNode(contentStyle, measure = { knownW, _, availW, _ ->
                Size(knownW ?: if (availW.isFinite()) availW else cx.text.layout(text, inherited).width, lineHeight)
            })
        }

        override fun paint(origin: Point, cx: Window) {
            val bounds = boundsAt(origin, cx)
            contentInset = bounds.x - paintedBounds.x
            val focused = cx.isFocused(elementId)
            val text = shown
            val layout = cx.text.layout(text, textStyle)
            // While an input method composes, its caret is the one to show, inside the composition.
            val composed = selectionStart
            val caret = if (composing) layout.caretX(Caret(composed + edit.compositionCursor, upstream = true))
            else layout.caretX(Caret(edit.cursor, edit.upstream))
            if (caret - edit.scroll > bounds.width - 1f) edit.scroll = caret - bounds.width + 1f
            if (caret - edit.scroll < 0f) edit.scroll = caret
            edit.scroll = edit.scroll.coerceIn(0f, max(0f, layout.width - bounds.width + 1f))
            val textX = cx.snap(bounds.x - edit.scroll)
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
            if (focused) {
                val elapsed = max(0L, (cx.frameTimeNanos - edit.blinkStart) / 1_000_000L)
                if ((elapsed / BLINK_MILLIS) % 2L == 0L) {
                    cx.scene.quad(
                        Rect(cx.snap(textX + caret), bounds.y, CARET_WIDTH, bounds.height),
                        Corners.Zero, caretColor ?: textStyle.color,
                    )
                }
                cx.requestFrameAfter(BLINK_MILLIS - elapsed % BLINK_MILLIS)
            }
            cx.popClip()
        }
    }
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
