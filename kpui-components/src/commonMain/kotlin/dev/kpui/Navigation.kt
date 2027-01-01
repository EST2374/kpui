package dev.kpui

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * The screens of one app as a stack: what the user opened, each screen plain data (an enum
 * entry, or a data class with its arguments, such as a conversation's id). The top one shows;
 * back pops it, and only at the first screen does back leave the app.
 *
 * A model holds one and changes it with [push], [pop], [popTo], [replace] and [reset]; a view
 * shows it with [navHost], which slides screens in and out and takes the system's back while
 * there is something to pop. What lies over a screen and closes first (a sheet, a menu, a
 * selection, a photo viewer) is the screen's own business: an element painted inside it with
 * its own `onBack` is asked before the stack is.
 *
 * ```
 * sealed interface Screen {
 *     data object Inbox : Screen
 *     data class Conversation(val id: Long) : Screen
 * }
 *
 * class MailModel : Entity() {
 *     val nav = Nav<Screen>(Screen.Inbox)
 *     fun open(id: Long) = nav.push(Screen.Conversation(id))
 * }
 * ```
 *
 * The stack lives as long as the entity that holds it. To keep it across an Android activity's
 * recreation and the process ending in the background, register its [saver] with the window
 * (`KpuiView.keepState`, [Window.keepState]); it saves each screen as text that the app chooses,
 * and the window's own state keeps where the screens shown were scrolled to.
 */
class Nav<S : Any>(first: S) : Entity() {
    /** The screens, the first at index 0 and the one shown last. Never empty. */
    var stack: List<S> by state(listOf(first))
        private set

    // One key per screen of the stack, given when it was pushed: the screen's element state is
    // kept under it, so a screen pushed or put in place of another does not find the one of a
    // screen that was at its place before.
    internal var keys: List<Int> by state(listOf(0))
        private set

    private var nextKey = 1

    // The key of [leaving].
    internal var leavingKey: Int = 0
        private set

    /**
     * How far the system's back gesture has gone, from 0 to 1, while the user performs it
     * (Android 14's predictive back); `null` when no gesture is running. [navHost] moves the top
     * screen with it and shows the one below.
     */
    var gesture: Float? by state(null)
        private set

    // The screen that was on top before the last pop, drawn above the new top while it slides
    // out; null once it is gone and after anything else.
    internal var leaving: S? by state(null)
        private set

    // Whether the last push or pop is still sliding.
    internal var sliding: Boolean by state(false)
        private set

    // Whether the last change went forward (a push) rather than back (a pop).
    internal var forward: Boolean by state(true)
        private set

    // Which way the top screen leaves: 1 to the right, -1 to the left. A back gesture from the
    // right edge pushes the screen to the left, and the pop that completes it carries on that
    // way; anything else leaves to the right.
    internal var exitSign: Float by state(1f)
        private set

    private var slide: Job? = null

    /** The screen shown. */
    val top: S get() = stack.last()

    /** Whether back has a screen to go back to, instead of leaving the app. */
    val canPop: Boolean get() = stack.size > 1

    /** Opens [screen] over the one shown; it slides in. */
    fun push(screen: S) {
        stack = stack + screen
        keys = keys + nextKey++
        exitSign = 1f
        startSlide(forward = true, leaving = null)
    }

    /**
     * Closes the screen shown and returns `true`, or returns `false` at the first screen, where
     * back is the platform's (on Android it closes the activity).
     */
    fun pop(): Boolean {
        if (!canPop) return false
        val gone = top
        leavingKey = keys.last()
        stack = stack.dropLast(1)
        keys = keys.dropLast(1)
        startSlide(forward = false, leaving = gone)
        return true
    }

    /**
     * Goes back to the topmost screen that [where] accepts, popping the ones above it, and
     * returns `true`; `false` when no screen below the top one matches.
     */
    fun popTo(where: (S) -> Boolean): Boolean {
        val index = stack.indexOfLast(where)
        if (index < 0 || index == stack.lastIndex) return false
        val gone = top
        leavingKey = keys.last()
        stack = stack.subList(0, index + 1).toList()
        keys = keys.subList(0, index + 1).toList()
        startSlide(forward = false, leaving = gone)
        return true
    }

    /**
     * Puts [screen] in place of the one shown, without a slide: a tab chosen, or the same
     * screen with other arguments (the next photo).
     */
    fun replace(screen: S) {
        if (top == screen) return
        stack = stack.dropLast(1) + screen
        keys = keys.dropLast(1) + nextKey++
        stopSlide()
    }

    /**
     * Shows [screens], the last on top, at once: where a deep link lands with the screens a
     * user would have come through below it (a notification's conversation over the list).
     */
    fun reset(screens: List<S>) {
        require(screens.isNotEmpty()) { "A stack has at least one screen" }
        if (stack == screens) return
        stack = screens.toList()
        keys = List(screens.size) { nextKey++ }
        stopSlide()
    }

    // The system's back gesture began from [edge]: the top screen follows the progress until a
    // pop completes the gesture or backCancelled takes it back. Ignored at the first screen,
    // where back is the platform's.
    internal fun backStarted(progress: Float, edge: BackEdge) {
        if (!canPop) return
        slide?.cancel()
        slide = null
        leaving = null
        sliding = false
        exitSign = if (edge == BackEdge.Right) -1f else 1f
        gesture = progress.coerceIn(0f, 1f)
    }

    internal fun backMoved(progress: Float) {
        if (gesture != null) gesture = progress.coerceIn(0f, 1f)
    }

    // The user took the gesture back, or the host's back closed something of the model's own
    // instead of popping: the top screen glides back into place. Settling back is a slide
    // towards the top screen, as after a push, so both screens are drawn until it is in place.
    internal fun backCancelled() {
        if (gesture == null) return
        startSlide(forward = true, leaving = null)
    }

    private fun startSlide(forward: Boolean, leaving: S?) {
        slide?.cancel()
        gesture = null
        this.forward = forward
        this.leaving = leaving
        sliding = true
        slide = launch {
            delay(SLIDE_MILLIS.toLong())
            this@Nav.leaving = null
            sliding = false
            exitSign = 1f
        }
    }

    private fun stopSlide() {
        slide?.cancel()
        slide = null
        leaving = null
        sliding = false
        gesture = null
        exitSign = 1f
    }

    /**
     * Keeps this stack across the platform dropping the window: register it with
     * [Window.keepState] (on Android `KpuiView.keepState`). [encode] turns a screen into text,
     * such as an enum entry's name or `"thread:42"`, or `null` for a screen that cannot come
     * back (one whose content lived only in memory, such as a form not yet saved); [decode]
     * turns the text back into the screen, or `null` when it no longer exists. Screens that do
     * not come back are left out of the stack; when none does, the stack stays as it is.
     *
     * [restore] puts the screens back; by default it shows them as [reset] does. A model whose
     * screens need more than that (loading a conversation's messages) passes its own, which
     * opens them as a deep link would.
     *
     * ```
     * view.keepState("nav", model.nav.saver(
     *     encode = { screen -> when (screen) {
     *         Screen.Inbox -> "inbox"
     *         is Screen.Conversation -> "conversation:${screen.id}"
     *     } },
     *     decode = { text -> when {
     *         text == "inbox" -> Screen.Inbox
     *         text.startsWith("conversation:") -> text.substringAfter(':').toLongOrNull()?.let(Screen::Conversation)
     *         else -> null
     *     } },
     * ))
     * ```
     */
    fun saver(
        encode: (S) -> String?,
        decode: (String) -> S?,
        restore: (List<S>) -> Unit = ::reset,
    ): StateSaver = NavSaver(this, encode, decode, restore)

    /** Constants of every stack. */
    companion object {
        /**
         * How long a screen takes to slide in or out, in milliseconds. A test that pushes or
         * pops advances its `VirtualClock` by this much before it looks at the new screen,
         * which is outside the window until it has slid in.
         */
        const val SLIDE_MILLIS: Int = 260
    }
}

// Saves a stack as the texts of its screens, the first at index 0.
private class NavSaver<S : Any>(
    private val nav: Nav<S>,
    private val encode: (S) -> String?,
    private val decode: (String) -> S?,
    private val restore: (List<S>) -> Unit,
) : StateSaver {
    override fun save(into: SavedState) {
        into.putStrings(SCREENS, nav.stack.mapNotNull(encode))
    }

    override fun restore(from: SavedState) {
        val screens = from.getStrings(SCREENS)?.mapNotNull(decode) ?: return
        if (screens.isNotEmpty()) restore(screens)
    }

    private companion object {
        const val SCREENS = "screens"
    }
}

/**
 * Shows [nav]'s top screen with [screen], filling the space it is given (it grows with
 * `flex1()`, so its parent is a column: `col()`), and takes back to pop
 * while there is a screen below. A pushed screen slides in from the right over the one below,
 * which moves a little to the left; a popped one slides out to the right. During the slide both
 * are drawn, afterwards only the top one. A screen below the top is neither rendered nor laid
 * out, but its element state stays (where it was scrolled to, the text in a field), so it shows
 * as it was left when the screens above it close. A screen that is replaced, or pushed again
 * after it was closed, starts afresh.
 *
 * Back is the system's: Android's button and gesture, the mouse's back button, and Escape that
 * no element used. All of them call [back], which pops by default; a model whose back first
 * closes something of its own passes its back function, which returns whether it did anything.
 * [takesBack] says when back comes here at all: while there is a screen below. On the first
 * screen back is the platform's, which leaves the app; a model with something of its own open
 * over that one (a search, a card) says so:
 *
 * ```
 * navHost(model.nav, back = model::back, takesBack = model.nav.canPop || model.searching) { ... }
 * ```
 *
 * While the user performs Android 14's back gesture, the top screen follows the finger and the
 * one below shows (predictive back); letting go pops from where the screens are, taking the
 * gesture back lets the top one glide back. A gesture from the right edge moves the screen to
 * the left, and it leaves that way.
 *
 * Each screen is drawn into a column that fills the host; [screen] adds its content and may
 * style that column as it likes (`relative()` for a floating button, padding, a background).
 * The box around it, which moves and casts the shadow, belongs to the host: style rule
 * `navhost.screen`; the host itself is `navhost`, then [style].
 *
 * Back that comes here is consumed, whatever [back] does with it. So [takesBack] is `false` where
 * it would do nothing although there is a screen below, as in a viewer another app opened over an
 * album, or the system's back never reaches that app.
 *
 * ```
 * override fun render() = surface {
 *     col()
 *     navHost(model.nav) { screen ->
 *         when (screen) {
 *             Screen.Inbox -> inbox()
 *             is Screen.Conversation -> conversation(screen.id)
 *         }
 *     }
 * }
 * ```
 */
fun <S : Any> navHost(
    nav: Nav<S>,
    key: String = "nav",
    back: () -> Boolean = nav::pop,
    takesBack: Boolean = nav.canPop,
    style: Div.() -> Unit = {},
    screen: Div.(S) -> Unit,
): Div = buildNavHost(nav, key, back, takesBack, style, screen)

/** Adds a [navHost]. */
fun <S : Any> ParentElement.navHost(
    nav: Nav<S>,
    key: String = "nav",
    back: () -> Boolean = nav::pop,
    takesBack: Boolean = nav.canPop,
    style: Div.() -> Unit = {},
    screen: Div.(S) -> Unit,
): Div = add(buildNavHost(nav, key, back, takesBack, style, screen))

// How far the top screen moves when a back gesture has gone all the way, as part of the width.
private const val GESTURE_SHIFT = 0.3f

private fun <S : Any> buildNavHost(
    nav: Nav<S>,
    key: String,
    back: () -> Boolean,
    takesBack: Boolean,
    style: Div.() -> Unit,
    screen: Div.(S) -> Unit,
): Div {
    val current = theme
    val host = Div()
    host.apply {
        id(key)
        flex1(); minH(0.px); relative(); overflowHidden(); col()
        if (takesBack) {
            onBack {
                back()
                // A back that closed something of the model's own instead of popping leaves the
                // screen where the gesture moved it; it glides back.
                if (nav.gesture != null) nav.backCancelled()
            }
            // Without a screen below nothing slides while the finger does.
            if (nav.canPop) onBackProgress { event ->
                when (event.phase) {
                    BackGesturePhase.Started -> nav.backStarted(event.progress, event.edge)
                    BackGesturePhase.Moved -> nav.backMoved(event.progress)
                    BackGesturePhase.Cancelled -> nav.backCancelled()
                }
            }
        }
        layers(nav, current, screen)
        current.styles.apply(this, "navhost")
        style()
    }
    return host
}

private fun <S : Any> Div.layers(nav: Nav<S>, current: Theme, screen: Div.(S) -> Unit) {
    val width = windowSize().width.coerceAtLeast(1f)
    val stack = nav.stack
    val keys = nav.keys
    val top = stack.lastIndex
    val sign = nav.exitSign
    // The screen below rests a quarter of the width away, on the side the top one leaves from.
    val shift = -width * 0.25f * sign
    val gesture = nav.gesture
    // The screens that are not drawn keep their element state in an empty hidden box under
    // their key, so that each finds where it was scrolled to when it is on top again.
    val drawnFrom = if (top > 0 && (gesture != null || nav.sliding && nav.forward)) top - 1 else top
    for (i in 0 until drawnFrom) {
        val kept = Div()
        kept.id(screenKey(keys[i]))
        kept.hidden()
        add(kept)
    }
    if (gesture != null && top > 0) {
        // Each step jumps: the platform eases the progress already. The values each layer keeps
        // under its id are where a pop or a cancel glides on from.
        val below = shift * (1f - gesture)
        navLayer(keys[top - 1], stack[top - 1], current, screen) { animate(below, 0, Easing.Linear, from = below) { left(it.px) } }
        navLayer(keys[top], stack[top], current, screen) { navShadow(); animate(width * GESTURE_SHIFT * gesture * sign, 0, Easing.Linear) { left(it.px) } }
        return
    }
    val millis = Nav.SLIDE_MILLIS
    if (nav.sliding && nav.forward && top > 0) {
        navLayer(keys[top - 1], stack[top - 1], current, screen) { animate(shift, millis, Easing.EaseOut) { left(it.px) } }
    }
    navLayer(keys[top], stack[top], current, screen) {
        when {
            nav.sliding && nav.forward -> { navShadow(); animate(0f, millis, Easing.EaseOut, from = width) { left(it.px) } }
            nav.sliding -> animate(0f, millis, Easing.EaseOut, from = shift) { left(it.px) }
        }
    }
    val leaving = nav.leaving
    if (nav.sliding && !nav.forward && leaving != null) {
        navLayer(nav.leavingKey, leaving, current, screen) { navShadow(); animate(width * sign, millis, Easing.EaseOut, from = 0f) { left(it.px) } }
    }
}

// The id of the box of the screen with [key]; a string, as the inspector shows it.
private fun screenKey(key: Int): String = "screen-$key"

// One screen's box. Absolute, because `left` moves nothing laid out in the flow; keyed by the
// screen's key in the stack, so that the screen keeps its element state while it is there. The screen draws into a column
// inside it, so that its own styles (relative() for a floating button, say) cannot undo the
// positioning that the slide depends on.
private fun <S : Any> Div.navLayer(
    key: Int,
    screen: S,
    current: Theme,
    content: Div.(S) -> Unit,
    motion: Div.() -> Unit,
) {
    val box = Div()
    box.apply {
        id(screenKey(key))
        absolute(); top(0.px); bottom(0.px); left(0.px); w(100.percent); col()
        bg(current.palette.window)
        motion()
        current.styles.apply(this, "navhost.screen")
    }
    val column = Div()
    column.apply {
        flex1(); minH(0.px); col()
        content(screen)
    }
    box.add(column)
    add(box)
}

// The screen that moves over another casts a shadow on it, so that the edge between two screens
// of the same background shows while they slide.
private fun Div.navShadow() {
    shadow(rgba(0, 0, 0, 0.35f), 16.px)
}
