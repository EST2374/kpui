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
 * From then on frames are few and do not wait for the screen. Now and then two do, to find out
 * whether the window is seen again; focus and the pointer say so at once ([seen]).
 *
 * It takes two because a frame waits for the one before it to be shown, not for itself: the first
 * is always quick, and only the second tells. That one comes shortly before Xwayland would let the
 * first go anyway, so that it does not wait long if nobody looks. For the same reason the frame
 * after one that waited is a while away, even if it does not wait for the screen itself.
 *
 * Times are in milliseconds, of one clock that only goes forward.
 */
internal class UnseenWindow {
    private var waited = 0
    private var quick = 0
    private var lastFrame = 0L
    private var nextTry = 0L
    private var pause = 0L

    // When the last frame that waits for the screen was shown, and whether it was the first of the two that try.
    private var lastWaiting = -STEP_MILLIS
    private var asked = false

    /** Whether the window is taken for unseen. */
    var isUnseen = false
        private set

    /** A frame that waits for the screen was shown at [now], [took] after it was drawn. */
    fun shown(now: Long, took: Long) {
        val sinceLast = now - took - lastWaiting
        lastWaiting = now
        lastFrame = now
        if (isUnseen) {
            when {
                took >= ANSWER_MILLIS -> unseen(now)
                // The frame before had not been let go for its age, so somebody has seen it.
                sinceLast < STEP_MILLIS -> {
                    isUnseen = false
                    asked = false
                }
                else -> asked = true
            }
        } else if (took < WAITS_MILLIS) {
            waited = 0
            if (++quick >= STEADY) pause = 0L
        } else {
            quick = 0
            // One long frame can be a machine that is busy, above all while the program starts.
            if (++waited >= WAITS) unseen(now)
        }
    }

    private fun unseen(now: Long) {
        isUnseen = true
        asked = false
        waited = 0
        quick = 0
        pause = if (pause == 0L) FIRST_PAUSE else (pause * 2).coerceAtMost(LONGEST_PAUSE)
        nextTry = now + pause
    }

    /** A frame that did not wait was drawn at [now]. */
    fun drawn(now: Long) {
        lastFrame = now
    }

    /** The window is seen, or takes input, which comes to the same. */
    fun seen() {
        waited = 0
        pause = 0L
        isUnseen = false
        asked = false
    }

    /** How long after [now] the next frame of an unseen window is due. */
    fun wait(now: Long): Long {
        val due = if (asked) lastWaiting + ASK_MILLIS else maxOf(lastFrame + FRAME_MILLIS, lastWaiting + CLEAR_MILLIS)
        return (due - now).coerceIn(0L, CLEAR_MILLIS)
    }

    /** Whether the frame at [now] shall wait for the screen, to find out if there is one again. */
    fun triesScreen(now: Long): Boolean = asked || now >= nextTry

    companion object {
        /** So long no frame waits for a screen that shows the window, not for the slowest one. */
        const val WAITS_MILLIS = 500L

        /** So many frames in a row have to wait. */
        const val WAITS = 2

        /** The time between two frames that nobody sees. */
        const val FRAME_MILLIS = 250L

        /** Xwayland lets a frame that nobody sees go after a second; earlier than this it never does. */
        const val STEP_MILLIS = 950L

        /** The second frame that tries comes so long after the first: it waits for the rest of that second. */
        const val ASK_MILLIS = 850L

        /** A second frame that waited this long found no screen; one of a screen's steps is shorter. */
        const val ANSWER_MILLIS = 75L

        /** So long after a frame that waits for the screen the next one finds nothing in its way. */
        const val CLEAR_MILLIS = 1_250L

        /** The time until the first try, which then doubles up to [LONGEST_PAUSE]. */
        const val FIRST_PAUSE = 2_000L
        const val LONGEST_PAUSE = 8_000L

        /** After so many quick frames the window is seen beyond doubt, and the pauses start anew. */
        const val STEADY = 10
    }
}

/**
 * When the frames that a window asks for are drawn: at once while it is seen, few and one at a time
 * while it is not. It knows no Skiko and no clock of its own, for the tests.
 *
 * [render] asks for a frame that waits for the screen, which comes a little later and is reported
 * with [drawn] and [shown]; [renderNow] draws one that does not. [later] calls back after a time.
 */
internal class FrameRequests(
    private val now: () -> Long,
    private val render: () -> Unit,
    private val renderNow: () -> Unit,
    private val later: (millis: Long, then: () -> Unit) -> Unit,
) {
    val window = UnseenWindow()

    // Whether [later] will call, a frame that waits for the screen is on its way, and something changed since that was drawn.
    private var planned = false
    private var coming = false
    private var again = false

    /** Something changed: the window needs a frame. */
    fun request() {
        when {
            // Another frame asked for now would be drawn right behind this one, and wait for it.
            coming -> again = true
            window.isUnseen -> plan()
            else -> render()
        }
    }

    private fun plan() {
        if (planned) return
        planned = true
        later(window.wait(now())) {
            planned = false
            val time = now()
            when {
                !window.isUnseen -> render()
                // A frame Skiko drew by itself came between.
                window.wait(time) > 0 -> plan()
                window.triesScreen(time) -> {
                    coming = true
                    render()
                }
                else -> {
                    renderNow()
                    window.drawn(now())
                }
            }
        }
    }

    /** A frame that waits for the screen has its picture; showing it is what is left. */
    fun drawn() {
        coming = true
        again = false
    }

    /** That frame was shown, [took] after it was drawn. */
    fun shown(took: Long) {
        coming = false
        window.shown(now(), took)
        if (again) {
            again = false
            request()
        }
    }
}

/**
 * Asks [layer] for frames, on the event thread, so that they do not hold it up while nobody sees
 * the window; see [UnseenWindow]. Elsewhere than on Wayland it only passes the requests on.
 */
internal class SkiaFrames(private val layer: SkiaLayer) {
    private val underWayland = hostOs == OS.Linux && !System.getenv("WAYLAND_DISPLAY").isNullOrEmpty()

    // The next frame of an unseen window, and whether the one being drawn waits for the screen.
    private var next: Timer? = null
    private var waits = true

    // Where [comesBack] listens, while the window is unseen.
    private var watched: java.awt.Window? = null

    private val requests = FrameRequests(
        now = ::now,
        render = { if (layer.isDisplayable) layer.needRender() },
        renderNow = { if (layer.isDisplayable) drawUnseen() },
        later = { millis, then ->
            next = Timer(millis.toInt()) { then() }.apply {
                isRepeats = false
                start()
            }
        },
    )

    fun request() = requests.request()

    /** The layer's picture is drawn; what is left is to show it. */
    fun drawn() {
        if (!underWayland || !waits) return
        val drawn = now()
        requests.drawn()
        // Skiko shows the picture before the event thread comes to anything else.
        SwingUtilities.invokeLater {
            requests.shown(now() - drawn)
            if (requests.window.isUnseen) watch() else unwatch()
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
            requests.window.seen()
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
