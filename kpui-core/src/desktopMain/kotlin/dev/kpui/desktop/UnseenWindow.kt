package dev.kpui.desktop

import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import javax.swing.SwingUtilities
import javax.swing.Timer
import org.jetbrains.skiko.OS
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.hostOs

/**
 * Whether a window's frames wait for a screen that nobody looks at, and when the next one is due.
 *
 * Skiko shows a frame in step with the screen, on the event thread, and waits for that. A desktop on
 * Wayland gives an unseen window (another workspace, behind a window that fills the screen) no such
 * step: Xwayland then lets a program without Wayland of its own go on once a second. Every frame
 * would hold the event thread that long, and with it all that is not drawing: a file that was read
 * waits for a second at each of its steps. Nothing tells the program that it is unseen, so it is
 * taken from how long the frames wait.
 *
 * From then on frames are few and do not wait for the screen. Now and then one does, to find out
 * whether the window is seen again; focus and the pointer say so at once ([seen]).
 *
 * Times are in milliseconds, of one clock that only goes forward.
 */
internal class UnseenWindow {
    private var waited = 0
    private var lastFrame = 0L
    private var nextTry = 0L
    private var pause = 0L

    /** Whether the window is taken for unseen. */
    var isUnseen = false
        private set

    /** A frame that waits for the screen was shown at [now], [took] after it was drawn. */
    fun shown(now: Long, took: Long) {
        if (took < WAITS_MILLIS) {
            seen()
            return
        }
        waited++
        lastFrame = now
        // One long frame can be a machine that is busy, above all while the program starts.
        if (waited < WAITS) return
        pause = if (isUnseen) (pause * 2).coerceAtMost(LONGEST_PAUSE) else FIRST_PAUSE
        isUnseen = true
        nextTry = now + pause
    }

    /** A frame that did not wait was drawn at [now]. */
    fun drawn(now: Long) {
        lastFrame = now
    }

    /** The window is seen, or takes input, which comes to the same. */
    fun seen() {
        waited = 0
        isUnseen = false
    }

    /** How long after [now] the next frame of an unseen window is due. */
    fun wait(now: Long): Long = (lastFrame + FRAME_MILLIS - now).coerceIn(0L, FRAME_MILLIS)

    /** Whether the frame at [now] shall wait for the screen, to find out if there is one again. */
    fun triesScreen(now: Long): Boolean = now >= nextTry

    companion object {
        /** So long no frame waits for a screen that shows the window, not for the slowest one. */
        const val WAITS_MILLIS = 500L

        /** So many frames in a row have to wait. */
        const val WAITS = 2

        /** The time between two frames that nobody sees. */
        const val FRAME_MILLIS = 250L

        /** The time until the first try, which then doubles up to [LONGEST_PAUSE]. */
        const val FIRST_PAUSE = 2_000L
        const val LONGEST_PAUSE = 16_000L
    }
}

/**
 * Asks [layer] for frames, on the event thread, so that they do not hold it up while nobody sees
 * the window; see [UnseenWindow]. Elsewhere than on Wayland it only passes the requests on.
 */
internal class SkiaFrames(private val layer: SkiaLayer) {
    private val underWayland = hostOs == OS.Linux && !System.getenv("WAYLAND_DISPLAY").isNullOrEmpty()
    private val unseen = UnseenWindow()

    // The next frame of an unseen window, and whether the one being drawn waits for the screen.
    private var next: Timer? = null
    private var waits = true

    // Where [comesBack] listens, while the window is unseen.
    private var watched: java.awt.Window? = null

    fun request() {
        if (!unseen.isUnseen) return layer.needRender()
        if (next != null) return
        next = Timer(unseen.wait(now()).toInt()) {
            next = null
            if (layer.isDisplayable) {
                if (!unseen.isUnseen || unseen.triesScreen(now())) layer.needRender() else drawUnseen()
            }
        }.apply {
            isRepeats = false
            start()
        }
    }

    /** The layer's picture is drawn; what is left is to show it. */
    fun drawn() {
        if (!underWayland || !waits) return
        val drawn = now()
        // Skiko shows the picture before the event thread comes to anything else.
        SwingUtilities.invokeLater {
            val shown = now()
            unseen.shown(shown, shown - drawn)
            if (unseen.isUnseen) watch() else unwatch()
        }
    }

    fun dispose() {
        next?.stop()
        unwatch()
    }

    private fun drawUnseen() {
        waits = false
        try {
            // Skiko does not wait for the screen in this one, which is for windows being resized.
            layer.renderImmediately()
        } finally {
            waits = true
        }
        unseen.drawn(now())
    }

    private fun now() = System.nanoTime() / 1_000_000

    // Who comes back to the window does not wait for the next try.
    private val comesBack = object : MouseAdapter(), WindowFocusListener {
        override fun mouseEntered(e: MouseEvent) = seen()
        override fun mouseMoved(e: MouseEvent) = seen()
        override fun mousePressed(e: MouseEvent) = seen()
        override fun windowGainedFocus(e: WindowEvent) = seen()
        override fun windowLostFocus(e: WindowEvent) {}

        private fun seen() {
            unseen.seen()
            unwatch()
            if (layer.isDisplayable) request()
        }
    }

    private fun watch() {
        if (watched != null) return
        val window = SwingUtilities.getWindowAncestor(layer) ?: return
        watched = window
        window.addWindowFocusListener(comesBack)
        layer.canvas.addMouseListener(comesBack)
        layer.canvas.addMouseMotionListener(comesBack)
    }

    private fun unwatch() {
        val window = watched ?: return
        watched = null
        window.removeWindowFocusListener(comesBack)
        layer.canvas.removeMouseListener(comesBack)
        layer.canvas.removeMouseMotionListener(comesBack)
    }
}
