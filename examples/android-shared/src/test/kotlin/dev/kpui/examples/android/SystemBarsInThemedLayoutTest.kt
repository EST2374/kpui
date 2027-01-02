package dev.kpui.examples.android

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.ContextThemeWrapper
import android.widget.FrameLayout
import dev.kpui.*
import dev.kpui.android.KpuiView
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * A layout's `android:theme` hands its views the activity wrapped in a context of its own: a kpui view
 * in it takes care of the system's bars like one that got the activity itself.
 */
@RunWith(RobolectricTestRunner::class)
class SystemBarsInThemedLayoutTest {
    private class Page : View() {
        override fun render() = div { sizeFull(); bg(Color.White) }
    }

    @Test
    fun aViewInAThemedLayoutTakesTheScrimFromTheButtons() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue(activity.window.isNavigationBarContrastEnforced, "the system's own way")
        val themed = ContextThemeWrapper(activity, android.R.style.Theme_Material_Light)
        val view = KpuiView(themed).apply { setContent(Page()) }
        activity.setContentView(FrameLayout(themed).apply { addView(view) })
        val main = shadowOf(Looper.getMainLooper())
        main.idle()
        view.draw(Canvas(Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)))
        main.idle()
        assertFalse(activity.window.isNavigationBarContrastEnforced)
    }
}
