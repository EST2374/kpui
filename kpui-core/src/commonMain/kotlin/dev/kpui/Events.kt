package dev.kpui

data class Modifiers(
    val control: Boolean = false,
    val shift: Boolean = false,
    val alt: Boolean = false,
    val meta: Boolean = false,
) {
    /** Control on Windows/Linux/Android, Command on macOS: the key used for shortcuts like copy. */
    val primary: Boolean get() = control || meta

    companion object {
        val None = Modifiers()
    }
}

enum class MouseButton { Left, Middle, Right }

/**
 * Base class of input events. Events travel from the innermost element under the pointer (or
 * the focused element) up through its ancestors. A handler consumes the event by default; call
 * [propagate] inside a handler to let ancestors see it too.
 */
abstract class InputEvent {
    internal var propagating = false

    /** Bounds of the element whose handler is currently running, in window coordinates. */
    var bounds: Rect = Rect.Zero
        internal set

    /**
     * The window that delivers the event, for what a handler asks of it: moving focus
     * ([Window.focusNext]), dispatching an [Action], the clipboard.
     */
    lateinit var window: Window
        internal set

    fun propagate() { propagating = true }

    // An element painted turned (`rotate()`) gets the pointer as it is for that element; the
    // elements around it get it as the window has it. What the host gave is kept here from the
    // first time the window changes it for an element.
    internal var windowPoint: Point? = null
    internal var windowDistanceX = Float.NaN
    internal var windowDistanceY = Float.NaN

    /** Where the pointer of this event is, for an event that has one. */
    internal open var point: Point?
        get() = null
        set(_) {}
}

class MouseEvent(
    position: Point,
    val button: MouseButton = MouseButton.Left,
    val modifiers: Modifiers = Modifiers.None,
    val clickCount: Int = 1,
    /**
     * `true` for a move while the left button is held or a finger is down, and for the release of
     * a press that moved too far to be a tap, whether or not anything took it as a drag.
     */
    val isDragging: Boolean = false,
    /**
     * What moved the pointer: a text field places its caret on a finger's tap and selects on a
     * mouse's drag. A touch's events come from [Window.touchDown] and its kin.
     */
    val pointer: PointerKind = PointerKind.Mouse,
) : InputEvent() {
    /**
     * Where the pointer is, in window coordinates. For an element that is painted turned
     * ([rotate]), where it is before the turn, so that it goes with [bounds] as it does upright.
     */
    var position: Point = position
        internal set

    /** Pointer position relative to the top-left corner of the handling element. */
    val localPosition: Point get() = Point(position.x - bounds.x, position.y - bounds.y)

    override var point: Point?
        get() = position
        set(value) { if (value != null) position = value }

    /**
     * How fast the finger moved when it lifted, in logical pixels a second, positive to the
     * right; set on the [Div.onMouseUp] that ends a touch's drag (a drag no list took as a
     * scroll, and the drag after a long press). A handler decides with it whether a short
     * flick still counts, and which way what it dragged settles: a drawer opens on a fast
     * flick up although it moved only a little. It is 0 for a mouse, a tap and a finger that
     * stopped before lifting, and below [TouchSettings.minFlingVelocity]; it is never above
     * [TouchSettings.maxFlingVelocity].
     */
    var velocityX: Float = 0f
        internal set

    /** How fast the finger moved when it lifted, positive downwards; see [velocityX]. */
    var velocityY: Float = 0f
        internal set
}

typealias ClickEvent = MouseEvent

/**
 * Files and folders that were dragged out of another program, a file manager as a rule, and let
 * go over the window: what [Div.onFileDrop] hears. The desktop hosts and the browser's send it
 * ([Window.dropFiles]), Android does not. [files] is what works on all of them.
 */
class FileDropEvent(
    position: Point,
    /**
     * The absolute paths of what was dropped, in the order the other program gave them. Empty in a
     * browser, which tells a page no paths.
     */
    val paths: List<String>,
    val modifiers: Modifiers = Modifiers.None,
    /**
     * The files among what was dropped, to be read, as [Window.pickFiles] answers them. On the
     * desktop a folder is not among them, only among the [paths]; in a browser the files in it are
     * here instead of it, with those of the folders below, up to a thousand.
     */
    val files: List<PickedFile> = emptyList(),
) : InputEvent() {
    /** Where the pointer let go, in window coordinates; for an element painted turned ([rotate]), where it is before the turn. */
    var position: Point = position
        internal set

    /** Where the pointer let go, relative to the top-left corner of the handling element. */
    val localPosition: Point get() = Point(position.x - bounds.x, position.y - bounds.y)

    override var point: Point?
        get() = position
        set(value) { if (value != null) position = value }
}

/**
 * The user asked for the window to close, with its close button or the desktop's key for it:
 * what [Div.onCloseRequest] hears. The window closes unless a handler calls [keepOpen], to
 * ask about unsaved work for instance; that handler closes it later with [Window.close].
 */
class CloseRequestEvent : InputEvent() {
    /** Whether a handler asked for the window to stay. */
    var isKeptOpen: Boolean = false
        private set

    /** Keeps the window open. Handlers painted before this one do not hear of the request. */
    fun keepOpen() { isKeptOpen = true }
}

class ScrollEvent(
    position: Point,
    deltaX: Float,
    deltaY: Float,
    val modifiers: Modifiers = Modifiers.None,
) : InputEvent() {
    /** Where the pointer is; for an element painted turned ([rotate]), where it is before the turn. */
    var position: Point = position
        internal set

    /**
     * Scroll distance in logical pixels; positive values scroll content towards the end. For an
     * element painted turned ([rotate]) it is turned back with it: along the element's own axes.
     */
    var deltaX: Float = deltaX
        internal set

    /** See [deltaX]. */
    var deltaY: Float = deltaY
        internal set

    /** The element that took the first step of the gesture this is a step of; `null` for the first. */
    internal var takenBy: ElementId? = null

    override var point: Point?
        get() = position
        set(value) { if (value != null) position = value }
}

/**
 * A key press. [key] is a lowercase name in GPUI's style: letters and digits as themselves
 * (`"a"`, `"1"`) and named keys such as `"enter"`, `"escape"`, `"backspace"`, `"left"`, `"f5"`.
 * See [Keys] for the named ones.
 */
class KeyEvent(
    val key: String,
    val modifiers: Modifiers = Modifiers.None,
    val isRepeat: Boolean = false,
    /**
     * The character the key types with its [modifiers] in the user's layout, where [key] names
     * the key alone: Shift+8 is the key `"8"` and types `"*"` on a US keyboard, `"("` on a German
     * one. `null` for a key that types nothing (an arrow, a shortcut with Ctrl, a dead key) and
     * where the host does not know. For an element with keys of its own, such as a calculator;
     * one that takes text hears what is typed, input methods included, in [Div.onTextInput].
     */
    val text: String? = null,
) : InputEvent()

/**
 * What an input method (IME) composes: kana not yet converted to kanji, pinyin before a
 * character is chosen, a letter waiting for its accent. A text field shows [text] at its caret,
 * underlined, without making it part of its value until the input method commits it.
 * Hosts send these through [Window.setComposition] and [Window.commitComposition].
 */
class CompositionEvent(
    /** What the input method shows; empty when the composition ends with nothing to insert. */
    val text: String,
    /** Where the input method's caret is in [text], from 0 to its length. */
    val cursor: Int,
    /** `true` when the input method is done: [text] is inserted like typed text and the composition ends. */
    val isCommit: Boolean,
) : InputEvent()

/**
 * Enter in a text area, given to [TextInput.onEnter] before it becomes a line break: a list
 * editor continues its list here, replacing the selection with the break and the next entry's
 * marker. The handler takes the Enter, as any handler takes its event: the field then adds no
 * break of its own. A handler that calls [propagate] leaves the break to the field, which
 * inserts it after any [replace].
 *
 * The offsets count UTF-16 code units of [text], the field's text when Enter was pressed; the
 * selection runs from [selectionStart] to [selectionEnd], the same offset twice for a caret.
 */
class EnterEvent internal constructor(
    /** The field's text as Enter found it, without what an input method still composes. */
    val text: String,
    /** Where the selection starts; the caret's offset when nothing is selected. */
    val selectionStart: Int,
    /** Where the selection ends, never before [selectionStart]. */
    val selectionEnd: Int,
    private val edit: (start: Int, end: Int, replacement: String) -> Unit,
) : InputEvent() {
    internal var open = true
    private var replaced = false

    /**
     * Replaces [text] from [start] to [end] with [replacement] and puts the caret after it, as
     * the field's own edits do; the field's owner hears of it through its `onChange`, as with
     * typing. It works only while the handler runs, and once per Enter, since the offsets of
     * this event no longer fit the text after it.
     */
    fun replace(start: Int, end: Int, replacement: String) {
        check(open) { "EnterEvent.replace works only inside the onEnter handler" }
        check(!replaced) { "EnterEvent.replace works once per Enter" }
        require(start in 0..end && end <= text.length) { "$start..$end is not within the text (0..${text.length})" }
        replaced = true
        edit(start, end, replacement)
    }
}

/**
 * A picture pasted into a text field, given to [TextInput.onPastePicture]: one from the clipboard
 * (a screenshot, a picture copied in a browser or a file manager), or one that a soft keyboard
 * offers from its own clipboard. Its bytes are read with [PickedFile.read], which suspends.
 *
 * The offsets count UTF-16 code units of [text], the field's text when the picture came; the
 * selection runs from [selectionStart] to [selectionEnd], the same offset twice for a caret. The
 * field changes nothing itself. A handler that does not want the picture calls [propagate], and
 * the clipboard's text is pasted, if it has any.
 */
class PictureEvent internal constructor(
    /** The picture; its [PickedFile.type] says which format it has, `image/png` for example. */
    val picture: PickedFile,
    /** The field's text as the picture found it, without what an input method still composes. */
    val text: String,
    /** Where the selection starts; the caret's offset when nothing is selected. */
    val selectionStart: Int,
    /** Where the selection ends, never before [selectionStart]. */
    val selectionEnd: Int,
) : InputEvent()

/**
 * The focused text field as an input method reads it, from [Window.imeText]: its text with
 * what is being composed in place, the selection, and where the composition is. Offsets count
 * UTF-16 code units, as Kotlin's strings and Android's input methods do. An input method uses
 * the words before the caret for suggestions and corrections, and the caps mode at the caret.
 *
 * A long text (a code editor's file) gives only the part around the selection: [text] then
 * starts at [offset] in the whole, and the other offsets here are within [text].
 */
data class ImeText(
    /** The field's text, including what the input method composes, where it shows. */
    val text: String,
    /** Where the selection starts in [text]; the caret when nothing is selected. */
    val selectionStart: Int,
    /** Where the selection ends in [text], at least [selectionStart]. */
    val selectionEnd: Int,
    /** Where the composition starts in [text], `-1` when nothing is composed. */
    val compositionStart: Int = -1,
    /** Where the composition ends in [text], `-1` when nothing is composed. */
    val compositionEnd: Int = -1,
    /** Where [text] starts in the whole text: 0 when it is all of it. */
    val offset: Int = 0,
) {
    /** [text] without what is composed, as input methods that keep the composition to themselves read it (AWT's). */
    val committedText: String
        get() = if (compositionStart < 0) text else text.substring(0, compositionStart) + text.substring(compositionEnd)

    /**
     * Up to [count] characters of [text] before the selection, as an input method asks for them.
     * Input methods ask for "all of it" with `Int.MAX_VALUE`, which added to an offset would
     * wrap around, so the count is cut to what there is first.
     */
    internal fun textBefore(count: Int): String =
        text.substring(selectionStart - count.coerceIn(0, selectionStart), selectionStart)

    /** Up to [count] characters of [text] after the selection; see [textBefore]. */
    internal fun textAfter(count: Int): String =
        text.substring(selectionEnd, selectionEnd + count.coerceIn(0, text.length - selectionEnd))
}

/** Where a back gesture is in its course, see [BackGestureEvent]. */
enum class BackGesturePhase {
    /** The finger left the screen's edge: the gesture began, at [BackGestureEvent.progress]. */
    Started,

    /** The finger moved; [BackGestureEvent.progress] says how far. */
    Moved,

    /** The user went back on it: the screen should return to where it was. Back does not happen. */
    Cancelled,
}

/** The edge of the screen a back gesture started from. */
enum class BackEdge { Left, Right, None }

/**
 * A step of the system's back gesture while the user performs it, before back happens or not:
 * Android 14's predictive back. See [Div.onBackProgress]; that it completes is [Div.onBack].
 */
class BackGestureEvent(
    /** Whether the gesture started, moved or was cancelled. */
    val phase: BackGesturePhase,
    /**
     * How far the gesture went, from 0 (just started) to 1 (as far as it goes). The platform
     * eases it already, so a screen can move by it directly, e.g. by `progress * width / 8`.
     */
    val progress: Float,
    /** The edge the finger came from, so that the screen moves away from it; [BackEdge.None] for a key or a button. */
    val edge: BackEdge,
)

object Keys {
    const val Enter = "enter"
    const val Escape = "escape"
    const val Backspace = "backspace"
    const val Delete = "delete"
    const val Tab = "tab"
    const val Space = "space"
    const val Left = "left"
    const val Right = "right"
    const val Up = "up"
    const val Down = "down"
    const val Home = "home"
    const val End = "end"
    const val PageUp = "pageup"
    const val PageDown = "pagedown"
}

/**
 * A key combination such as `"ctrl-s"`, `"cmd-shift-p"` or `"escape"`, written the way GPUI
 * key bindings are. `primary` matches Control or Command, whichever the platform uses. Several
 * typed one after another make a [KeySequence].
 */
class Keystroke private constructor(
    val key: String,
    private val control: Boolean,
    private val shift: Boolean,
    private val alt: Boolean,
    private val meta: Boolean,
    private val primary: Boolean,
) {
    /** Whether [event] is this keystroke: the same key with exactly these modifiers. */
    fun matches(event: KeyEvent): Boolean {
        if (event.key != key) return false
        val m = event.modifiers
        if (primary) {
            if (!m.primary) return false
        } else if (m.control != control || m.meta != meta) {
            return false
        }
        return m.shift == shift && m.alt == alt
    }

    /** The keystroke as a keymap writes it, modifiers in a fixed order: `"ctrl-shift-p"`. */
    override fun toString(): String = buildString {
        if (primary) append("primary-")
        if (control) append("ctrl-")
        if (alt) append("alt-")
        if (shift) append("shift-")
        if (meta) append("cmd-")
        append(key)
    }

    /**
     * The keystroke as a menu shows it to people: `"Ctrl+Shift+P"`, or with [mac] in the
     * symbols of macOS, `"⇧⌘P"`. `primary` is Ctrl, or ⌘ with [mac].
     */
    fun label(mac: Boolean = false): String = buildString {
        if (mac) {
            if (control) append('⌃')
            if (alt) append('⌥')
            if (shift) append('⇧')
            if (meta || primary) append('⌘')
        } else {
            if (control || primary) append("Ctrl+")
            if (alt) append("Alt+")
            if (shift) append("Shift+")
            if (meta) append("Super+")
        }
        append(keyLabel(key, mac))
    }

    companion object {
        /**
         * Reads modifiers and a key joined by `-`, e.g. `"ctrl-shift-p"`; the minus key is
         * written as itself (`"ctrl--"`). Throws [IllegalArgumentException] on an unknown modifier.
         */
        fun parse(source: String): Keystroke {
            val text = source.trim().lowercase()
            require(text.isNotEmpty()) { "Empty keystroke" }
            // The minus key is written as itself: "-", "ctrl--".
            val split = when {
                text == "-" -> -1
                text.endsWith("--") -> text.length - 2
                else -> text.lastIndexOf('-')
            }
            val key = text.substring(split + 1)
            require(key.isNotEmpty()) { "No key in keystroke '$source'" }
            var control = false
            var shift = false
            var alt = false
            var meta = false
            var primary = false
            if (split > 0) {
                for (part in text.substring(0, split).split('-')) {
                    when (part) {
                        "ctrl", "control" -> control = true
                        "shift" -> shift = true
                        "alt", "option" -> alt = true
                        "cmd", "meta", "super", "win" -> meta = true
                        "primary", "mod" -> primary = true
                        else -> throw IllegalArgumentException("Unknown modifier '$part' in keystroke '$source'")
                    }
                }
            }
            return Keystroke(key, control, shift, alt, meta, primary)
        }
    }
}

/** How [Keystroke.label] writes [key]: letters in capitals, named keys short or as symbols. */
private fun keyLabel(key: String, mac: Boolean): String = when (key) {
    Keys.Escape -> "Esc"
    Keys.Enter -> if (mac) "↩" else "Enter"
    Keys.Tab -> if (mac) "⇥" else "Tab"
    Keys.Backspace -> if (mac) "⌫" else "Backspace"
    Keys.Delete -> if (mac) "⌦" else "Del"
    Keys.Space -> "Space"
    Keys.Up -> "↑"
    Keys.Down -> "↓"
    Keys.Left -> "←"
    Keys.Right -> "→"
    Keys.PageUp -> "PgUp"
    Keys.PageDown -> "PgDn"
    Keys.Home -> "Home"
    Keys.End -> "End"
    else -> if (key.length == 1) key.uppercase() else key.replaceFirstChar { it.uppercase() }
}
