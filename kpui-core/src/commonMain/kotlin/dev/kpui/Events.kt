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

    fun propagate() { propagating = true }
}

class MouseEvent(
    val position: Point,
    val button: MouseButton = MouseButton.Left,
    val modifiers: Modifiers = Modifiers.None,
    val clickCount: Int = 1,
    /** `true` for move events while the left button is held, i.e. during a drag. */
    val isDragging: Boolean = false,
) : InputEvent() {
    /** Pointer position relative to the top-left corner of the handling element. */
    val localPosition: Point get() = Point(position.x - bounds.x, position.y - bounds.y)
}

typealias ClickEvent = MouseEvent

class ScrollEvent(
    val position: Point,
    /** Scroll distance in logical pixels; positive values scroll content towards the end. */
    val deltaX: Float,
    val deltaY: Float,
    val modifiers: Modifiers = Modifiers.None,
) : InputEvent()

/**
 * A key press. [key] is a lowercase name in GPUI's style: letters and digits as themselves
 * (`"a"`, `"1"`) and named keys such as `"enter"`, `"escape"`, `"backspace"`, `"left"`, `"f5"`.
 * See [Keys] for the named ones.
 */
class KeyEvent(
    val key: String,
    val modifiers: Modifiers = Modifiers.None,
    val isRepeat: Boolean = false,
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
 * key bindings are. `primary` matches Control or Command, whichever the platform uses.
 */
class Keystroke private constructor(
    val key: String,
    private val control: Boolean,
    private val shift: Boolean,
    private val alt: Boolean,
    private val meta: Boolean,
    private val primary: Boolean,
) {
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

    companion object {
        fun parse(source: String): Keystroke {
            val parts = source.lowercase().split('-').filter { it.isNotEmpty() }
            require(parts.isNotEmpty()) { "Empty keystroke" }
            var control = false
            var shift = false
            var alt = false
            var meta = false
            var primary = false
            for (part in parts.dropLast(1)) {
                when (part) {
                    "ctrl", "control" -> control = true
                    "shift" -> shift = true
                    "alt", "option" -> alt = true
                    "cmd", "meta", "super", "win" -> meta = true
                    "primary", "mod" -> primary = true
                    else -> throw IllegalArgumentException("Unknown modifier '$part' in keystroke '$source'")
                }
            }
            return Keystroke(parts.last(), control, shift, alt, meta, primary)
        }
    }
}
