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
    var grabTextX = 0f

    /** The text's left edge and the line's top and bottom, in window coordinates, as last painted. */
    var textLeft = 0f
    var lineTop = 0f
    var lineBottom = 0f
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
    private var handleStyle: (Div.() -> Unit)? = null
    private var toolbarStyle: (Div.(List<TextAction>) -> Unit)? = null
    private var magnifierStyle: (Div.() -> Unit)? = null
    private var actionLabels: Map<String, String> = emptyMap()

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
            if (edit.touch) endTouch()
            insert(singleLine(typed))
        }
        onComposition { event -> compose(event) }
        caretBounds { if (edit.caretHeight > 0f) Rect(edit.caretX, edit.caretY, 1f, edit.caretHeight) else null }
        onKeyDown { event ->
            // Typing is not touching: the handles and the toolbar go until the next touch.
            if (edit.touch) endTouch()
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
            // A tap on the caret asks for the toolbar (paste), as on Android; elsewhere it hides it.
            val again = edit.touch && !hasSelection && caret.offset == edit.cursor
            select(caret.offset, caret.offset, caret.upstream, touched = true)
            edit.toolbar = again && !edit.toolbar
        }
        onLongPress { event -> touchSelectWord(event) }
        onDoubleTap { event -> touchSelectWord(event) }
        onFocusChange { focused ->
            if (!focused && edit.touch) endTouch()
            restartBlink()
        }
    }

    fun placeholder(text: String): TextInput = apply { placeholder = text }

    /** The placeholder, which a screen reader reads as the field's label when it has none. */
    internal val placeholderText: String get() = placeholder

    /** The text as the field shows it. */
    internal val currentText: String get() = value

    /** Replaces the text, as an assistive technology asks to: the caller's `onChange` decides. */
    internal fun replaceText(text: String) = onChange(text)

    /** Selects from [anchor] to [focus], as a screen reader moves the caret or selects. */
    internal fun selectFromAccessibility(anchor: Int, focus: Int) = select(anchor, focus)

    /**
     * Selection and character edges for a screen reader, placed in [box], the field's bounds in
     * this frame: the text's place is kept relative to the field, which a reused view may have
     * moved since it was painted. Null before the field was painted.
     */
    internal fun accessibilityText(box: Rect): SemanticsText? {
        val cx = window ?: return null
        if (edit.lineBottom == 0f) return null
        val text = value
        val layout = cx.text.layout(text, textStyle)
        val left = box.x + edit.textLeft - paintedBounds.x
        val top = box.y + edit.lineTop - paintedBounds.y
        val edges = FloatArray(text.length + 1) { left + layout.caretX(it) }
        val line = Rect(left, top, layout.width, edit.lineBottom - edit.lineTop)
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

    /** What the toolbar was built for: whether there was a selection and something to paste. */
    private var toolbarFor = -1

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
        } else if (value.isNotEmpty() || edit.dragging == CARET_HANDLE) {
            list.add(caretHandle ?: handlePopover(CARET_HANDLE).also { caretHandle = it })
        }
        if (edit.dragging != NO_HANDLE) {
            list.add(magnifierPopover ?: magnifierPopover().also { magnifierPopover = it })
        } else if (edit.toolbar) {
            val canPaste = !cx.clipboardText.isNullOrEmpty()
            val key = (if (hasSelection) 1 else 0) + (if (canPaste) 2 else 0) + (if (value.isEmpty()) 4 else 0)
            var toolbar = toolbarPopover
            if (toolbar == null || key != toolbarFor) {
                toolbar = toolbarPopover(textActions(cx, canPaste))
                toolbarPopover = toolbar
                toolbarFor = key
            }
            list.add(toolbar)
        }
        return list
    }

    /** The entries of the toolbar that apply now, in Android's order. */
    private fun textActions(cx: Window, canPaste: Boolean): List<TextAction> {
        fun action(name: String, label: String, run: () -> Unit) = TextAction(name, actionLabels[name] ?: label, run)
        val actions = ArrayList<TextAction>(4)
        if (hasSelection) {
            actions.add(action("cut", "Cut") {
                cx.clipboardText = value.substring(selectionStart, selectionEnd)
                replace(selectionStart, selectionEnd, "", upstream = false)
                edit.toolbar = false
            })
            actions.add(action("copy", "Copy") {
                cx.clipboardText = value.substring(selectionStart, selectionEnd)
                // Copied, the selection has done its work: the caret goes to its end.
                select(selectionEnd, selectionEnd, touched = true)
                edit.toolbar = false
            })
        }
        if (canPaste) {
            actions.add(action("paste", "Paste") {
                cx.clipboardText?.let { insert(singleLine(it.replace("\r\n", " ").replace('\n', ' '))) }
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
        val popover = Popover(true, {}, placement, null, modal = false, scrimColor = null, takesFocus = false, dismissible = false, gap = 0f, hoverDelayMillis = -1L)
        popover.id("kpui.handle$which")
        popover.anchorAt = { handleAnchor(which) }
        val box = popover.box
        // Stable names, for tests and style rules.
        box.id(when (which) { START_HANDLE -> "selectionStart"; END_HANDLE -> "selectionEnd"; else -> "caretHandle" }).keepFocus()
        box.onMouseDown { event -> grabHandle(which, event) }
        box.onMouseMove { event -> if (event.isDragging) dragHandle(event) else event.propagate() }
        box.onMouseUp { releaseHandle() }
        val custom = handleStyle
        defaultHandle(box, which)
        if (custom != null) box.apply(custom)
        return popover
    }

    private fun magnifierPopover(): Popover {
        val popover = Popover(true, {}, Placement.AboveCenter, null, modal = false, scrimColor = null, takesFocus = false, dismissible = false, gap = 12f, hoverDelayMillis = -1L)
        popover.id("kpui.magnifier")
        popover.anchorAt = { if (edit.dragging == NO_HANDLE) null else caretRect(edit.cursor, edit.upstream) }
        val box = popover.box
        box.id("magnifier")
        val custom = magnifierStyle
        defaultMagnifier(box)
        if (custom != null) box.apply(custom)
        box.add(Magnified())
        return popover
    }

    private fun toolbarPopover(actions: List<TextAction>): Popover {
        val popover = Popover(true, { edit.toolbar = false; restartBlink() }, Placement.AboveCenter, null, modal = false, scrimColor = null, takesFocus = false, dismissible = true, gap = 8f, hoverDelayMillis = -1L)
        popover.id("kpui.toolbar")
        popover.anchorAt = { if (hasSelection) selectionRect() else caretRect(edit.cursor, edit.upstream) }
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
        val x = edit.textLeft + cx.text.layout(value, textStyle).caretX(Caret(offset, upstream))
        // A caret scrolled out of the field has no handle.
        val box = paintedBounds
        if (x < box.x - 1f || x > box.right + 1f) return null
        return Rect(x, edit.lineTop, 0f, edit.lineBottom - edit.lineTop)
    }

    private fun selectionRect(): Rect? {
        val cx = window ?: return null
        val layout = cx.text.layout(value, textStyle)
        val box = paintedBounds
        val a = (edit.textLeft + layout.caretX(Caret(selectionStart))).coerceIn(box.x, box.right)
        val b = (edit.textLeft + layout.caretX(Caret(selectionEnd, true))).coerceIn(box.x, box.right)
        return Rect(min(a, b), edit.lineTop, abs(b - a), edit.lineBottom - edit.lineTop)
    }

    private fun touchSelectWord(event: MouseEvent) {
        if (composing) window?.endComposition()
        // The long press does not wait for the lift to focus: the selection needs the keyboard.
        window?.focus(elementId)
        val offset = caretAt(event).offset
        if (value.isEmpty() || isSpaceAround(offset)) select(offset, offset, touched = true) else selectWordAt(offset)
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
                while (to < value.length && value[to].isLetterOrDigit()) to++
                select(start, to, touched = true)
            }
            offset < start -> {
                var from = offset
                while (from > 0 && value[from - 1].isLetterOrDigit()) from--
                select(end, from, touched = true)
            }
            else -> select(start, end, touched = true)
        }
        edit.toolbar = false
    }

    private fun isSpaceAround(offset: Int): Boolean =
        (offset == 0 || !value[offset - 1].isLetterOrDigit()) && (offset == value.length || !value[offset].isLetterOrDigit())

    private fun grabHandle(which: Int, event: MouseEvent) {
        val cx = window ?: return
        val layout = cx.text.layout(value, textStyle)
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
        edit.grabTextX = layout.caretX(Caret(edit.cursor, edit.upstream))
        restartBlink()
    }

    private fun dragHandle(event: MouseEvent) {
        val cx = window ?: return
        if (edit.dragging == NO_HANDLE) return
        // From where the finger took the handle: the handle's own box moves with the caret.
        val x = edit.grabTextX + (event.position.x - edit.grabX)
        val caret = cx.text.layout(value, textStyle).caretAt(x, 0f)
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
            val layout = cx.text.layout(value, style)
            val caret = layout.caretX(Caret(edit.cursor, edit.upstream))
            val textX = cx.snap(bounds.x + bounds.width / 2f - caret)
            val textY = cx.snap(bounds.y + (bounds.height - layout.height) / 2f)
            cx.pushClip(bounds)
            if (hasSelection) {
                val boxes = layout.selectionBoxes(selectionStart, selectionEnd)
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

    private fun restartBlink() {
        val cx = window ?: return
        edit.blinkStart = cx.nowNanos()
        // Caret and selection live in element state, which `render` of the view does not see.
        cx.invalidate(elementId)
    }

    private fun select(anchor: Int, cursor: Int, upstream: Boolean = false, touched: Boolean = false) {
        if (touched) edit.touch = true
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
            val line = cx.text.layout(text.ifEmpty { "Ag" }, inherited)
            val lineHeight = line.height
            // One line whatever the width, so its baseline is that of the line: what a label in
            // a row aligned by baselines (itemsBaseline) stands on.
            val firstBaseline = line.firstBaseline
            return LayoutNode(contentStyle, measure = { knownW, _, availW, _ ->
                Size(knownW ?: if (availW.isFinite()) availW else cx.text.layout(text, inherited).width, lineHeight)
            }).apply { baseline = BaselineFunction { _, _ -> firstBaseline } }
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
            if (focused && !(edit.touch && hasSelection)) {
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
