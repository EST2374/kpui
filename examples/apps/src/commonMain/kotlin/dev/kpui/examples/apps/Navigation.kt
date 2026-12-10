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

    private var slide: Job? = null

    /** The screen shown. */
    val top: S get() = stack.last()

    /** Whether back has a screen to go back to, instead of leaving the app. */
    val canPop: Boolean get() = stack.size > 1

    /** Opens [screen] over the one shown; it slides in. */
    fun push(screen: S) {
        stack = stack + screen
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
        this.forward = forward
        this.leaving = leaving
        sliding = true
        slide = launch {
            delay(NAV_SLIDE_MILLIS.toLong())
            this@Nav.leaving = null
            sliding = false
        }
    }

    private fun stopSlide() {
        slide?.cancel()
        slide = null
        leaving = null
        sliding = false
    }
}

/**
 * Shows [nav]'s top screen with [screen], filling the space it is given, and takes the system's
 * back to pop while there is a screen below. A pushed screen slides in from the right over the
 * one below, which moves a little to the left; a popped one slides out to the right. During the
 * slide both are drawn, afterwards only the top one, so a screen below the top keeps nothing
 * of its element state (where it was scrolled to) unless its model keeps it (FEEDBACK.md, apps 32).
 *
 * Back is the system's (Android's gesture, the mouse's back button) and, while focus is inside
 * the host, Escape (FEEDBACK.md, apps 31). Both call [back], which pops by default; a model
 * whose back first closes something of its own passes its back function.
 *
 * Each screen is drawn in a box that fills the host, keyed by its depth in the stack; [screen]
 * styles it further (`col()` is set).
 */
fun <S : Any> ParentElement.navHost(
    nav: Nav<S>,
    key: String = "nav",
    back: () -> Boolean = nav::pop,
    screen: Div.(S) -> Unit,
): Div = div {
    id(key)
    flex1(); minH(0.px); relative(); overflowHidden(); col()
    if (nav.canPop) {
        onBack { back() }
        focusable()
        onKeyDown { event -> if (event.key == Keys.Escape) back() else event.propagate() }
    }
    val width = windowSize().width.coerceAtLeast(1f)
    val stack = nav.stack
    val top = stack.lastIndex
    val shift = -width * 0.25f
    if (nav.sliding && nav.forward && top > 0) {
        layer(top - 1, stack[top - 1], screen) { animate(shift, NAV_SLIDE_MILLIS, Easing.EaseOut) { left(it.px) } }
    }
    layer(top, stack[top], screen) {
        when {
            nav.sliding && nav.forward -> animate(0f, NAV_SLIDE_MILLIS, Easing.EaseOut, from = width) { left(it.px) }
            nav.sliding -> animate(0f, NAV_SLIDE_MILLIS, Easing.EaseOut, from = shift) { left(it.px) }
        }
    }
    val leaving = nav.leaving
    if (nav.sliding && !nav.forward && leaving != null) {
        layer(top + 1, leaving, screen) { animate(width, NAV_SLIDE_MILLIS, Easing.EaseOut, from = 0f) { left(it.px) } }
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
