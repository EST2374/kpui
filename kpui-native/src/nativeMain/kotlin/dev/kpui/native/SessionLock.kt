package dev.kpui.native

import dev.kpui.ExperimentalKpuiApi

/**
 * The session while it is locked by this program, from [ApplicationScope.lockSession]: a window on
 * each screen, following those that come and go. Whoever locks asks for the password; this only
 * keeps the desktop shut until [unlock].
 */
@ExperimentalKpuiApi
class SessionLock internal constructor(private val open: (DesktopScreen) -> SdlWindow) {
    private val windows = HashMap<String, SdlWindow>()
    /** The [DesktopScreen.output] each of the [windows] is on. */
    private val outputs = HashMap<String, UInt>()
    private var state = LockState.Asked
    private var opening = false
    private var ended = false

    /** Whether the compositor said that nothing of the desktop shows any more. */
    val isLocked: Boolean get() = state == LockState.Locked && !ended

    /** Called once [isLocked]: only now may the machine go to sleep. */
    var onLocked: (() -> Unit)? = null

    /** Called when the lock is over: by [unlock], with true, or since the compositor refused it, as while another program has it. */
    var onEnded: ((unlocked: Boolean) -> Unit)? = null

    init { followScreens() }

    /** Opens the session. While the lock was only asked for, it does so as soon as it is there. */
    fun unlock() {
        opening = true
        if (state == LockState.Locked) end(unlocked = true)
    }

    /** Looks at what the compositor said; the loop calls it after each turn's events. */
    internal fun follow(screensChanged: Boolean) {
        if (ended) return
        val now = sessionLockState()
        if (now != state) {
            state = now
            if (now == LockState.Over) return end(unlocked = false)
            if (now == LockState.Locked) {
                onLocked?.invoke()
                if (opening) return end(unlocked = true)
            }
        }
        if (screensChanged) followScreens()
    }

    private fun followScreens() {
        val screens = desktopScreens()
        for (gone in goneScreens(outputs, screens)) {
            outputs.remove(gone)
            windows.remove(gone)?.close()
        }
        for (screen in screens) if (screen.name !in windows) {
            // A screen can go again before it has its window; the compositor keeps such a one covered itself.
            windows[screen.name] = try { open(screen) } catch (_: IllegalStateException) { continue }
            outputs[screen.name] = screen.output
        }
    }

    private fun end(unlocked: Boolean) {
        if (ended) return
        ended = true
        // Before the windows go: without them a locked screen is only blank.
        endSessionLock()
        for (window in windows.values.toList()) window.close()
        windows.clear()
        outputs.clear()
        onEnded?.invoke(unlocked)
    }
}

/**
 * Of the screens that have a window, by their names and what [DesktopScreen.output] was then, those
 * that are not among [screens] any more. One that went and came back between two looks has its name
 * again, but its window went with the output it was made for.
 */
internal fun goneScreens(outputs: Map<String, UInt>, screens: List<DesktopScreen>): List<String> =
    outputs.filter { (name, output) -> screens.none { it.name == name && it.output == output } }.keys.toList()
