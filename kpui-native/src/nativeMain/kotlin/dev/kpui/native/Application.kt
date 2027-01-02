package dev.kpui.native

import dev.kpui.Color
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Haptic
import dev.kpui.Kpui
import dev.kpui.SystemAppearance
import dev.kpui.View
import dev.kpui.native.sdl.*
import kotlinx.cinterop.*
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.channels.Channel
import platform.posix.memset
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Starts a native desktop application, as `dev.kpui.desktop.application` does on the JVM. Open
 * windows inside the block:
 *
 * ```
 * fun main() = application {
 *     window(title = "Counter", width = 420, height = 300) { CounterView() }
 * }
 * ```
 *
 * The windows are SDL3's; the function returns when the last one is closed. Without
 * [quitWithLastWindow] it goes on until [ApplicationScope.quit] or the system ends it, as a bar
 * does whose screen may be unplugged and come back.
 */
fun application(quitWithLastWindow: Boolean = true, block: ApplicationScope.() -> Unit) {
    if (!quitWithLastWindow) SDL_SetHint(SDL_HINT_QUIT_ON_LAST_WINDOW_CLOSE, "0")
    val loop = EventLoop.start()
    loop.staysWithoutWindows = !quitWithLastWindow
    ApplicationScope(loop).block()
    loop.run()
    NativeNotifications.end()
    loop.shutdown()
}

/** What [application] runs its block in. */
class ApplicationScope internal constructor(private val loop: EventLoop) {
    /**
     * Opens a window showing the view created by [root]. Sizes are in logical pixels.
     * [background] is what shows behind a transparent root.
     */
    fun window(
        title: String = "kpui",
        width: Int = 960,
        height: Int = 640,
        resizable: Boolean = true,
        background: Color = Color.White,
        root: () -> View,
    ): SdlWindow = SdlWindow(loop, title, width, height, resizable, background, root())

    /**
     * Opens a window that is part of the desktop instead of standing on it, such as a bar along
     * the top edge or the wallpaper; [options] say where. [background] is what shows behind the
     * root, by default the desktop. Fails where the desktop has no such layers: they take
     * Wayland and a compositor with wlr-layer-shell (Hyprland, Sway, KDE; not GNOME), and where
     * the [screen][LayerOptions.screen] it names is not there.
     */
    @ExperimentalKpuiApi
    fun layer(options: LayerOptions, background: Color = Color.Transparent, root: () -> View): SdlWindow =
        SdlWindow(
            loop, options.name, options.width.coerceAtLeast(1), options.height.coerceAtLeast(1), false, background, root(),
            SurfaceRole("This desktop has no layers for a window, or no such screen: it takes Wayland and a compositor with wlr-layer-shell (Hyprland, Sway, KDE)") { layerSurface(it, options) },
        )

    /**
     * The desktop's screens as they are now, to open a [layer] on each; empty where the system
     * does not tell them (it takes Wayland). [onScreensChange] says when one comes or goes.
     */
    @ExperimentalKpuiApi
    val screens: List<DesktopScreen> get() = desktopScreens()

    /** Calls [block] on the UI thread whenever [screens] changed. The layers on a screen that goes are closed with it. */
    @ExperimentalKpuiApi
    fun onScreensChange(block: () -> Unit) { loop.screenListeners.add(block) }

    /**
     * Locks the session: from now on the compositor shows nothing but the views [root] makes, one
     * for each screen, and gives them all input until [SessionLock.unlock]. It stays locked if
     * the program ends without that, so that no crash opens it. Null where the compositor cannot
     * (it takes ext-session-lock: Hyprland, Sway, not GNOME) or this program has locked it already.
     */
    @ExperimentalKpuiApi
    fun lockSession(background: Color = Color.Black, root: (DesktopScreen) -> View): SessionLock? {
        if (!beginSessionLock()) return null
        return SessionLock { screen ->
            SdlWindow(
                loop, "Lock screen", screen.width.coerceAtLeast(1), screen.height.coerceAtLeast(1), false, background, root(screen),
                SurfaceRole("The lock got no surface on ${screen.name}") { sessionLockSurface(it, screen.name) },
            )
        }.also { loop.sessionLock = it }
    }

    /** Closes every window and ends the application. */
    @ExperimentalKpuiApi
    fun quit() = loop.quit()
}

/**
 * The thread that owns SDL and its windows: it waits for events, hands them to the windows,
 * runs what was dispatched to the UI thread ([dispatcher], which becomes
 * [Kpui.uiDispatcher]) and draws the windows that asked for a frame. One per process.
 */
internal class EventLoop private constructor() {
    val dispatcher = UiDispatcher(this)

    private val windows = LinkedHashMap<UInt, SdlWindow>()
    // SDL's thread id rather than pthread's: the same on Linux, Windows and macOS.
    private val thread = SDL_GetCurrentThreadID()

    /** An event of kpui's own that only wakes the loop: something was dispatched or a frame wanted. */
    private val wakeType: UInt = SDL_RegisterEvents(1)

    /** An event of kpui's own for a window: a screen reader asked for something (see [NativeAccessibility]). */
    val accessibilityType: UInt = SDL_RegisterEvents(1)

    val isEmpty: Boolean get() = windows.isEmpty()

    var staysWithoutWindows = false
    private var quitting = false
    val screenListeners = ArrayList<() -> Unit>()
    var sessionLock: SessionLock? = null

    private var haptics: SystemHaptics? = null
    private var hapticsWanted = false

    /** Plays [kind]; the first one looks for what can. */
    fun performHaptic(kind: Haptic) {
        if (!hapticsWanted) {
            hapticsWanted = true
            haptics = systemHaptics()
        }
        haptics?.play(kind)
    }

    val isLoopThread: Boolean get() = SDL_GetCurrentThreadID() == thread

    fun register(window: SdlWindow) { windows[window.id] = window }

    fun unregister(window: SdlWindow) { windows.remove(window.id) }

    /** Makes the loop look at its windows and tasks again. Callable from any thread. */
    fun wake() = memScoped {
        val event = alloc<SDL_Event>()
        memset(event.ptr, 0, sizeOf<SDL_Event>().convert())
        event.type = wakeType
        SDL_PushEvent(event.ptr)
    }

    /** Turns until the last window is closed, or until told to end if it [staysWithoutWindows]. */
    fun run() {
        while (!quitting && (staysWithoutWindows || windows.isNotEmpty())) step(-1)
    }

    fun quit() {
        quitting = true
        for (window in windows.values.toList()) window.close()
        if (!isLoopThread) wake()
    }

    /**
     * One turn: waits for an event, at most [maxWaitMillis] (-1: as long as nothing needs the
     * loop), handles what came, runs the dispatched tasks and draws the windows that want it.
     */
    fun step(maxWaitMillis: Int) = memScoped {
        val event = alloc<SDL_Event>()
        if (SDL_WaitEventTimeout(event.ptr, waitMillis(maxWaitMillis))) {
            handle(event)
            while (SDL_PollEvent(event.ptr)) handle(event)
        }
        dispatcher.runAll()
        if (screenListeners.isNotEmpty() || sessionLock != null) {
            val changed = desktopScreensChanged()
            sessionLock?.follow(changed)
            if (changed) for (listener in screenListeners.toList()) listener()
        }
        val now = nowMillis()
        for (window in windows.values.toList()) {
            window.followLayer()
            window.drawIfWanted(now)
        }
    }

    /** How long the loop may sleep: not at all if a frame is wanted, until the next timer otherwise. */
    private fun waitMillis(max: Int): Int {
        var deadline = Long.MAX_VALUE
        for (window in windows.values) {
            if (window.frameRequested) {
                val until = window.waitsUntil
                if (until <= nowMillis()) return 0
                if (until < deadline) deadline = until
            }
            if (window.deadline < deadline) deadline = window.deadline
        }
        if (dispatcher.nextDue < deadline) deadline = dispatcher.nextDue
        val untilTimer = if (deadline == Long.MAX_VALUE) -1 else (deadline - nowMillis()).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        return when {
            max < 0 -> untilTimer
            untilTimer < 0 -> max
            else -> minOf(max, untilTimer)
        }
    }

    private fun handle(event: SDL_Event) {
        when (val type = event.type) {
            wakeType -> {}
            accessibilityType -> windows[event.user.windowID]?.handleAccessibility()
            SDL_EVENT_QUIT -> quit()
            SDL_EVENT_SYSTEM_THEME_CHANGED -> SystemAppearance.isDark = isDarkTheme()
            // A finger's window id sits elsewhere in the event; a touch screen that names no
            // window (0) goes to the only one there is.
            in FINGER_EVENTS -> (windows[event.tfinger.windowID] ?: windows.values.singleOrNull())?.handle(event)
            else -> if (type in WINDOW_EVENTS || type in INPUT_EVENTS) {
                // These events all carry the window's id at the same place.
                windows[event.window.windowID]?.handle(event)
            }
        }
    }

    fun shutdown() {
        for (window in windows.values.toList()) window.close()
        haptics?.close()
        haptics = null
        current = null
        SDL_Quit()
    }

    companion object {
        private var current: EventLoop? = null

        /** Wakes the loop that runs, if one does; for callbacks from C, which know none. */
        fun wakeCurrent() { current?.wake() }

        /**
         * Starts SDL and the loop, or returns the one that runs. [videoDriver] picks SDL's video
         * driver, "offscreen" for tests without a screen; null takes Wayland where there is one,
         * then what SDL would choose.
         */
        fun start(videoDriver: String? = null): EventLoop {
            current?.let { return it }
            if (videoDriver != null) SDL_SetHint(SDL_HINT_VIDEO_DRIVER, videoDriver)
            // SDL 3.4 takes X11 where XWayland runs and the compositor lacks fifo-v1 and
            // commit-timing-v1 (Sway, labwc, Wayfire, Phosh's phoc). There fields could not tell
            // an on-screen keyboard what they take (text-input-v3) and layers would not open, and
            // kpui paces its frames by the compositor's callbacks itself. SDL_VIDEO_DRIVER in the
            // environment still wins over this hint.
            else if (platform.posix.getenv("WAYLAND_DISPLAY") != null) SDL_SetHint(SDL_HINT_VIDEO_DRIVER, "wayland,x11")
            // Text fields show what an input method composes themselves, underlined at the caret;
            // without this, SDL asks input methods to show it in a window of their own.
            SDL_SetHint(SDL_HINT_IME_IMPLEMENTED_UI, "composition")
            // Without "hide_numpad" the number pad's keys have codes of their own: its digits and signs
            // would be nobody's keys, and neither would its arrows with NumLock off. The other two
            // are what SDL does when not told: digits and Latin letters by their place where
            // the layout has none.
            SDL_SetHint(SDL_HINT_KEYCODE_OPTIONS, "hide_numpad,french_numbers,latin_letters")
            // A window that is asked to close may stay open (Div.onCloseRequest), so SDL must not
            // end the program for it; the loop ends when the last window is gone.
            SDL_SetHint(SDL_HINT_QUIT_ON_LAST_WINDOW_CLOSE, "0")
            check(SDL_Init(SDL_INIT_VIDEO)) { "SDL could not start: ${sdlError()}" }
            // SDL is made for games and keeps the screen from going dark for as long as it runs.
            SDL_EnableScreenSaver()
            installNativeImageDecoder()
            val loop = EventLoop()
            Kpui.uiDispatcher = loop.dispatcher
            SystemAppearance.isDark = isDarkTheme()
            current = loop
            return loop
        }

        private fun isDarkTheme() = SDL_GetSystemTheme() == SDL_SystemTheme.SDL_SYSTEM_THEME_DARK

        private val FINGER_EVENTS = setOf(
            SDL_EVENT_FINGER_DOWN, SDL_EVENT_FINGER_MOTION, SDL_EVENT_FINGER_UP, SDL_EVENT_FINGER_CANCELED,
        )
        private val WINDOW_EVENTS = SDL_EVENT_WINDOW_FIRST..SDL_EVENT_WINDOW_LAST
        private val INPUT_EVENTS = setOf(
            SDL_EVENT_KEY_DOWN, SDL_EVENT_KEY_UP, SDL_EVENT_TEXT_INPUT, SDL_EVENT_TEXT_EDITING,
            SDL_EVENT_MOUSE_MOTION, SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP, SDL_EVENT_MOUSE_WHEEL,
            SDL_EVENT_DROP_BEGIN, SDL_EVENT_DROP_POSITION, SDL_EVENT_DROP_FILE, SDL_EVENT_DROP_COMPLETE,
        )
    }
}

/**
 * The UI thread's dispatcher: tasks wait in a queue until the [EventLoop] runs them between
 * events. Dispatching from another thread wakes the loop.
 *
 * It keeps the time of `delay` and `withTimeout` itself: the loop sleeps until the next of them
 * is due and runs it. Left to kotlinx.coroutines, each waits on a thread that wakes ten times a
 * second for as long as it is pending, so a clock that waits for the next minute would keep the
 * processor from sleeping.
 */
@OptIn(InternalCoroutinesApi::class, ExperimentalCoroutinesApi::class)
internal class UiDispatcher(private val loop: EventLoop) : CoroutineDispatcher(), Delay {
    // kotlinx.coroutines marks Delay as internal, and it is how a dispatcher takes over `delay`,
    // as its own dispatchers for Swing and Android do and VirtualClock in kpui-core. The version
    // is pinned in the build, and SdlWindowTest would show a change.
    private val queue = Channel<Runnable>(Channel.UNLIMITED)

    /** What waits for its time, the soonest first; only the loop's thread touches the list. */
    private val timers = ArrayList<Timer>()

    private inner class Timer(val due: Long, @kotlin.concurrent.Volatile var block: Runnable?) : DisposableHandle {
        override fun dispose() {
            // What it holds on to is let go at once, the entry when the loop's thread gets to it.
            block = null
            if (loop.isLoopThread) timers.remove(this) else dispatch(EmptyCoroutineContext, Runnable { timers.remove(this) })
        }
    }

    /** When the next `delay` or timeout is due, in [nowMillis]; `Long.MAX_VALUE` while none waits. */
    val nextDue: Long get() = timers.firstOrNull()?.due ?: Long.MAX_VALUE

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queue.trySend(block)
        loop.wake()
    }

    override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
        // It is due on the loop's thread, where the coroutine runs: no need to queue it again.
        val timer = schedule(timeMillis, Runnable { with(continuation) { resumeUndispatched(Unit) } })
        continuation.invokeOnCancellation { timer.dispose() }
    }

    override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle =
        schedule(timeMillis, block)

    private fun schedule(timeMillis: Long, block: Runnable): Timer {
        val now = nowMillis()
        // A wait without an end (`withTimeout(Long.MAX_VALUE)`) must not wrap around into the past.
        val wait = maxOf(0L, timeMillis)
        val timer = Timer(if (wait > Long.MAX_VALUE - now) Long.MAX_VALUE else now + wait, block)
        if (loop.isLoopThread) add(timer) else dispatch(EmptyCoroutineContext, Runnable { add(timer) })
        return timer
    }

    private fun add(timer: Timer) {
        if (timer.block == null) return
        // Behind those due at the same time, which were asked for first.
        var at = timers.size
        while (at > 0 && timers[at - 1].due > timer.due) at--
        timers.add(at, timer)
    }

    /** Runs what is queued and what is due, including what those tasks queue in turn. */
    fun runAll() {
        while (true) {
            val task = queue.tryReceive().getOrNull()
            if (task != null) {
                task.run()
                continue
            }
            val timer = timers.firstOrNull()?.takeIf { it.due <= nowMillis() } ?: return
            timers.removeAt(0)
            timer.block?.run()
        }
    }
}

internal fun sdlError(): String = SDL_GetError()?.toKString() ?: "unknown error"

internal fun nowMillis(): Long = SDL_GetTicks().toLong()
