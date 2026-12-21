package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.gallery.GalleryView

/**
 * The component gallery. `adb shell am start -n dev.kpui.examples.gallery/dev.kpui.examples.android.MainActivity --ez rtl true`
 * starts it mirrored, as for Arabic or Hebrew, without changing the phone's language.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rightToLeft = intent.getBooleanExtra("rtl", false)
        setKpuiContent { GalleryView(rightToLeft) }
    }
}
