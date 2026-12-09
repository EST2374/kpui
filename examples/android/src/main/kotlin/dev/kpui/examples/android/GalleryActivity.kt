package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView

/** The gallery of APPS-ROADMAP.md: the phone's photos and videos as a grid (G1). */
class GalleryActivity : Activity() {
    private lateinit var view: KpuiView
    private val model by lazy {
        val asker = AndroidAsker(this) { view }
        GalleryModel(asker, AndroidMedia(this, asker), AndroidDates(this))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { GalleryView(model) }
    }

    // Each time it comes to the front, since the user may have changed what it may do in the
    // system's settings meanwhile.
    override fun onResume() {
        super.onResume()
        model.resume()
    }

    override fun onDestroy() {
        model.release()
        super.onDestroy()
    }
}
