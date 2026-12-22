package dev.kpui.native

import dev.kpui.Color
import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.SystemAppearance
import dev.kpui.View
import dev.kpui.native.sdl.*
import kotlinx.cinterop.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.channels.Channel
import platform.posix.memset
import kotlin.coroutines.CoroutineContext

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
 * The windows are SDL3's; the function returns when the last one is closed.
 */
fun application(block: ApplicationScope.() -> Unit) {
    val loop = EventLoop.start()
    ApplicationScope(loop).block()
    loop.run()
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
     * Wayland and a compositor with wlr-layer-shell (Hyprland, Sway, KDE; not GNOME).
     */
    @ExperimentalKpuiApi
    fun layer(options: LayerOptions, background: Color = Color.Transparent, root: () -> View): SdlWindow =
        SdlWindow(loop, options.name, options.width.coerceAtLeast(1), options.height.coerceAtLeast(1), false, background, root(), options)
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

    /** Turns until the last window is closed. */
    fun run() {
        while (windows.isNotEmpty()) step(-1)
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
                val until = window.layerWaitsUntil()
                if (until <= nowMillis()) return 0
                if (until < deadline) deadline = until
            }
            if (window.deadline < deadline) deadline = window.deadline
        }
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
            SDL_EVENT_QUIT -> for (window in windows.values.toList()) window.close()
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
        current = null
        SDL_Quit()
    }

    companion object {
        private var current: EventLoop? = null

        /** Wakes the loop that runs, if one does; for callbacks from C, which know none. */
        fun wakeCurrent() { current?.wake() }

        /**
         * Starts SDL and the loop, or returns the one that runs. [videoDriver] picks SDL's video
         * driver, "offscreen" for tests without a screen; null lets SDL choose.
         */
        fun start(videoDriver: String? = null): EventLoop {
            current?.let { return it }
            if (videoDriver != null) SDL_SetHint(SDL_HINT_VIDEO_DRIVER, videoDriver)
            // Text fields show what an input method composes themselves, underlined at the caret;
            // without this, SDL asks input methods to show it in a window of their own.
            SDL_SetHint(SDL_HINT_IME_IMPLEMENTED_UI, "composition")
            check(SDL_Init(SDL_INIT_VIDEO)) { "SDL could not start: ${sdlError()}" }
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
        )
    }
}

/**
 * The UI thread's dispatcher: tasks wait in a queue until the [EventLoop] runs them between
 * events. Dispatching from another thread wakes the loop.
 */
internal class UiDispatcher(private val loop: EventLoop) : CoroutineDispatcher() {
    private val queue = Channel<Runnable>(Channel.UNLIMITED)

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        queue.trySend(block)
        loop.wake()
    }

    /** Runs what is queued, including what those tasks queue in turn. */
    fun runAll() {
        while (true) {
            val task = queue.tryReceive().getOrNull() ?: return
            task.run()
        }
    }
}

internal fun sdlError(): String = SDL_GetError()?.toKString() ?: "unknown error"

internal fun nowMillis(): Long = SDL_GetTicks().toLong()
