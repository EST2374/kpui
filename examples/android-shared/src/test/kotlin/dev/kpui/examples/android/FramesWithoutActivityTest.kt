package dev.kpui.examples.android

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import dev.kpui.*
import dev.kpui.android.KpuiView
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * A kpui view in a window that is no activity's, such as the keyboard's or the status bar's. One
 * UI 9 runs no animation callbacks in a process whose last activity is gone (the keyboard's
 * settings, closed), so such a view must not wait for one to show what changed.
 */
@RunWith(RobolectricTestRunner::class)
class FramesWithoutActivityTest {
    private class Words : View() {
        var width by state(10)
        override fun render() = div { w(width.px); h(20.px); bg(Color.White) }
    }

    /** Moves by itself: each frame asks for the next. */
    private class Moving(private val drawn: () -> Unit) : View() {
        override fun render() = canvas({ size(20.px) }) {
            drawn()
            nextFrame()
        }
    }

    private val app: Application = RuntimeEnvironment.getApplication()
    private val windows = app.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = shadowOf(Looper.getMainLooper())
    private var view: KpuiView? = null

    private fun show(root: View): KpuiView {
        val shown = KpuiView(app).apply { isOverlay = true; setContent(root) }
        view = shown
        windows.addView(
            shown,
            WindowManager.LayoutParams(200, 200, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, 0, PixelFormat.TRANSLUCENT),
        )
        return shown
    }

    /** The simulated Android draws no windows by itself: a frame, as the system would draw it. */
    private fun frame(shown: KpuiView) {
        main.idle()
        shown.draw(Canvas(Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)))
    }

    @AfterTest
    fun close() {
        view?.let(windows::removeViewImmediate)
    }

    @Test
    fun aChangeAsksForItsFrameAtOnce() {
        val words = Words()
        val shown = show(words)
        frame(shown)
        assertFalse(shown.isDirty, "a frame shows all there is")
        words.width = 30
        assertTrue(shown.isDirty, "the next frame waits for no animation callback")
    }

    @Test
    fun aChangeOnAnotherThreadIsShownToo() {
        val words = Words()
        val shown = show(words)
        frame(shown)
        thread { words.width = 30 }.join()
        assertFalse(shown.isDirty, "a view is only touched on its own thread")
        main.idle()
        assertTrue(shown.isDirty)
    }

    @Test
    fun whatMovesByItselfLetsTheThreadsOtherMessagesThrough() {
        var asked: Boolean? = null
        val handler = Handler(Looper.getMainLooper())
        val shown = show(Moving { handler.post { asked = view?.isDirty } })
        frame(shown)
        assertFalse(shown.isDirty, "the frame that is drawn asks for the next one only afterwards")
        main.idle()
        assertEquals(false, asked, "a message that was there before the next frame was asked for runs before it")
        assertTrue(shown.isDirty, "and the next frame comes")
    }
}
