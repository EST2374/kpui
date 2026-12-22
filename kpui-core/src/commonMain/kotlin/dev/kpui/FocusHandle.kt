package dev.kpui

/**
 * Gives keyboard focus to an element from code and tells whether it has it, like GPUI's
 * `FocusHandle`.
 *
 * Keep the handle where it outlives a render, in a property of the view, and hand it to the
 * element with [Div.trackFocus], as a [ScrollHandle] is handed to a scroll container:
 *
 * ```
 * class SearchView : View() {
 *     private val field = FocusHandle()
 *     private var query by state("")
 *
 *     override fun render() = div {
 *         textInput(query, { query = it }) { trackFocus(field) }
 *         button("Clear") { onClick { query = ""; field.focus() } }
 *     }
 * }
 * ```
 *
 * [focus] on an element that is shown moves focus at once. On one that is not shown (a panel
 * the same handler opens, a file whose view comes with the next frame) it waits for the frame
 * that paints the element, so a handler can open something and focus into it in one go. A
 * request that waits is dropped when something else took focus before that frame: the user's
 * click wins. A handle that was never painted cannot know of such a click; its element takes
 * focus when it first appears, as with [Div.autoFocus], so a view opens with focus on a chosen
 * element by calling [focus] where it is made.
 *
 * Focus stays with the handle's element when that moves in the tree: an element that had focus
 * and comes back under another `id(...)` or another parent in the next frame keeps it, where
 * one without a handle loses it with its old place. Once another element is where its own was
 * (a tab that shows another file in the same place), the handle no longer counts as focused.
 *
 * Use it on the UI thread, as the view it belongs to. A handle follows one element; one passed
 * to two follows the one painted last.
 */
class FocusHandle {
    private var window: Window? = null
    private var id: ElementId? = null

    // Asked to focus an element that was not shown: done when it is painted, unless focus went
    // somewhere else since. [waitingSince] is the window's count of such moves when it was
    // asked, or -1 when no window was known yet.
    private var waiting = false
    private var waitingSince = -1

    /** Whether the element has keyboard focus now. A handler asks; `render` is not called again when it changes ([Div.onFocusChange] tells). */
    val isFocused: Boolean
        get() {
            val id = id ?: return false
            val window = window ?: return false
            return window.focused == id && window.tracksFocus(id, this)
        }

    /** Whether the element or something inside it has keyboard focus now: a panel asks whether the user is in it. */
    val containsFocus: Boolean
        get() {
            val id = id ?: return false
            val window = window ?: return false
            return window.isFocusWithin(id) && window.tracksFocus(id, this)
        }

    /**
     * Moves keyboard focus to the element, shows that it has it (`focusVisible { }`) and scrolls
     * it into view, as [Window.focus] does. An element that is not shown gets it when it is
     * painted next, see [FocusHandle].
     */
    fun focus() {
        val window = window
        val id = id
        if (window != null && id != null && window.tracksFocus(id, this)) {
            waiting = false
            window.focus(id)
            return
        }
        waiting = true
        waitingSince = window?.focusClaims ?: -1
    }

    /** Takes keyboard focus from the element if it has it, and drops a [focus] that still waits. */
    fun blur() {
        waiting = false
        if (isFocused) window?.blur()
    }

    /** The id of the handle's element if [window] painted it in its last frame, else `null`. */
    internal fun shownId(window: Window): ElementId? {
        val id = id ?: return null
        return if (this.window === window && window.tracksFocus(id, this)) id else null
    }

    /** Called by the element while it is painted, once its hitbox is in the frame. */
    internal fun attach(window: Window, id: ElementId) {
        // A handle moved to another window starts over: counts of two windows do not compare.
        if (this.window !== window && this.window != null) waitingSince = -1
        this.window = window
        this.id = id
        if (!waiting) return
        waiting = false
        if (waitingSince < 0 || waitingSince == window.focusClaims) window.focus(id)
    }
}
