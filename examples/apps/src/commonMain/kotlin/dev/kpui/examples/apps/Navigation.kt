package dev.kpui.examples.apps

import dev.kpui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/** How long a screen takes to slide in or out. */
const val NAV_SLIDE_MILLIS = 260

/**
 * The screens of one app as a stack (APPS-ROADMAP.md, U4): what the user opened, each screen
 * plain data (an enum entry, or a data class with its arguments, such as a conversation's
 * id). The top one shows; back pops it, and only at the first screen does back leave the app.
 *
 * A model holds one and changes it with [push], [pop], [replace] and [reset]; a view shows it
 * with [navHost], which slides screens in and out and takes the system's back while there is
 * something to pop. What lies over a screen and closes first (a sheet, a menu, a selection,
 * the gallery's viewer) is the screen's own business: an element painted inside it with its own
 * `onBack` is asked before the stack is.
 */
class Nav<S : Any>(first: S) : Entity() {
    /** The screens, the first at index 0 and the one shown last. Never empty. */
    var stack: List<S> by state(listOf(first))
        private set

    /**
     * The screen that was on top before the last [pop], drawn above the new top while it slides
     * out; `null` once it is gone and after anything else.
     */
    var leaving: S? by state(null)
        private set

    /** Whether the last change was a [push] or a [pop] whose slide is still running. */
    var sliding: Boolean by state(false)
        private set

    /** Whether the last change went forward ([push]) rather than back ([pop]). */
    var forward: Boolean by state(true)
        private set

    /**
     * How far the system's back gesture has gone, from 0 to 1, while the user performs it
     * (Android 14's predictive back); `null` when no gesture is running. [navHost] moves the top
     * screen with it and shows the one below.
     */
    var gesture: Float? by state(null)
        private set

    /**
     * Which way the top screen leaves: 1 to the right, -1 to the left. A back gesture from the
     * right edge pushes the screen to the left, and the [pop] that completes it carries on that
     * way; anything else leaves to the right.
     */
    var exitSign: Float by state(1f)
        private set

    private var slide: Job? = null

    /** The screen shown. */
    val top: S get() = stack.last()

    /** Whether back has a screen to go back to, instead of leaving the app. */
    val canPop: Boolean get() = stack.size > 1

    /** Opens [screen] over the one shown; it slides in. */
    fun push(screen: S) {
        stack = stack + screen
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
        stack = stack.dropLast(1)
        startSlide(forward = false, leaving = gone)
        return true
    }

    /**
     * The system's back gesture began from [edge] (see `Div.onBackProgress`): the top screen
     * follows [progress] until [pop] completes the gesture or [backCancelled] takes it back.
     * Ignored at the first screen, where back is the platform's.
     */
    fun backStarted(progress: Float, edge: BackEdge) {
        if (!canPop) return
        slide?.cancel()
        slide = null
        leaving = null
        sliding = false
        exitSign = if (edge == BackEdge.Right) -1f else 1f
        gesture = progress.coerceIn(0f, 1f)
    }

    /** The back gesture that [backStarted] began went on to [progress]. */
    fun backMoved(progress: Float) {
        if (gesture != null) gesture = progress.coerceIn(0f, 1f)
    }

    /** The user took the back gesture back: the top screen glides back into place. */
    fun backCancelled() {
        if (gesture == null) return
        // Settling back is a slide towards the top screen, as after a push: both screens are
        // drawn until it is in place.
        startSlide(forward = true, leaving = null)
    }

    /**
     * Ends a back gesture that went somewhere other than [pop], when the model's back closed
     * something of its own instead: the top screen glides back as after [backCancelled].
     */
    fun backEnded() {
        backCancelled()
    }

    /** Goes back to the first screen that [where] accepts, popping the ones above it. */
    fun popTo(where: (S) -> Boolean): Boolean {
        val index = stack.indexOfLast(where)
        if (index < 0 || index == stack.lastIndex) return false
        val gone = top
        stack = stack.subList(0, index + 1).toList()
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
        stopSlide()
    }

    private fun startSlide(forward: Boolean, leaving: S?) {
        slide?.cancel()
        gesture = null
        this.forward = forward
        this.leaving = leaving
        sliding = true
        slide = launch {
            delay(NAV_SLIDE_MILLIS.toLong())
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
}

/** How far the top screen moves when a back gesture has gone all the way, as part of the width. */
private const val GESTURE_SHIFT = 0.3f

/**
 * Shows [nav]'s top screen with [screen], filling the space it is given, and takes back to pop
 * while there is a screen below. A pushed screen slides in from the right over the one below,
 * which moves a little to the left; a popped one slides out to the right. During the slide both
 * are drawn, afterwards only the top one, so a screen below the top keeps nothing of its element
 * state (where it was scrolled to) unless its model keeps it (FEEDBACK.md, apps 32).
 *
 * Back is the system's: Android's button and gesture, the mouse's back button, and Escape that
 * no element used. All of them call [back], which pops by default; a model whose back first
 * closes something of its own passes its back function. While the user performs Android 14's
 * back gesture, the top screen follows the finger and the one below shows (predictive back);
 * letting go pops from where the screens are, taking the gesture back lets the top one glide
 * back. A gesture from the right edge moves the screen to the left, and it leaves that way.
 *
 * Each screen is drawn in a box that fills the host, keyed by its depth in the stack; [screen]
 * styles it further (`col()` is set).
 *
 * [takesBack] false leaves back to the system although there is a screen below: an `onBack`
 * always consumes back (FEEDBACK.md, gallery 18), so a host whose back would do nothing, such
 * as a viewer another app opened over an album, must not register one, or the system's back
 * never reaches that app.
 */
fun <S : Any> ParentElement.navHost(
    nav: Nav<S>,
    key: String = "nav",
    back: () -> Boolean = nav::pop,
    takesBack: Boolean = true,
    screen: Div.(S) -> Unit,
): Div = div {
    id(key)
    flex1(); minH(0.px); relative(); overflowHidden(); col()
    if (nav.canPop && takesBack) {
        onBack {
            back()
            // A back that closed something of the model's own instead of popping leaves the
            // screen where the gesture moved it; it glides back.
            if (nav.gesture != null) nav.backEnded()
        }
        onBackProgress { event ->
            when (event.phase) {
                BackGesturePhase.Started -> nav.backStarted(event.progress, event.edge)
                BackGesturePhase.Moved -> nav.backMoved(event.progress)
                BackGesturePhase.Cancelled -> nav.backCancelled()
            }
        }
    }
    val width = windowSize().width.coerceAtLeast(1f)
    val stack = nav.stack
    val top = stack.lastIndex
    val sign = nav.exitSign
    // The screen below rests a quarter of the width away, on the side the top one leaves from.
    val shift = -width * 0.25f * sign
    val gesture = nav.gesture
    if (gesture != null && top > 0) {
        // Each step jumps: the platform eases the progress already. The values each layer keeps
        // under its id are where a pop or a cancel glides on from.
        val below = shift * (1f - gesture)
        layer(top - 1, stack[top - 1], screen) { animate(below, 0, Easing.Linear, from = below) { left(it.px) } }
        layer(top, stack[top], screen) { raised(); animate(width * GESTURE_SHIFT * gesture * sign, 0, Easing.Linear) { left(it.px) } }
        return@div
    }
    if (nav.sliding && nav.forward && top > 0) {
        layer(top - 1, stack[top - 1], screen) { animate(shift, NAV_SLIDE_MILLIS, Easing.EaseOut) { left(it.px) } }
    }
    layer(top, stack[top], screen) {
        when {
            nav.sliding && nav.forward -> { raised(); animate(0f, NAV_SLIDE_MILLIS, Easing.EaseOut, from = width) { left(it.px) } }
            nav.sliding -> animate(0f, NAV_SLIDE_MILLIS, Easing.EaseOut, from = shift) { left(it.px) }
        }
    }
    val leaving = nav.leaving
    if (nav.sliding && !nav.forward && leaving != null) {
        layer(top + 1, leaving, screen) { raised(); animate(width * sign, NAV_SLIDE_MILLIS, Easing.EaseOut, from = 0f) { left(it.px) } }
    }
}
// One screen's box. Absolute, because `left` moves nothing laid out in the flow (FEEDBACK.md,
// launcher 10); keyed by depth, so that the screen keeps its element state while it is on top.
private fun <S : Any> Div.layer(depth: Int, screen: S, content: Div.(S) -> Unit, motion: Div.() -> Unit) {
    val box = Div()
    box.apply {
        id("screen-$depth")
        absolute(); top(0.px); bottom(0.px); left(0.px); w(100.percent); col()
        bg(theme.palette.window)
        motion()
        content(screen)
    }
    add(box)
}

// The screen that moves over another casts a shadow on it, so that the edge between two screens
// of the same background shows while they slide.
private fun Div.raised() {
    shadow(rgba(0, 0, 0, 0.35f), 16.px)
}
