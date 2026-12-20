package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView

/** The gallery of APPS-ROADMAP.md: the phone's photos and videos as a grid (G1). */
class GalleryActivity : Activity() {
    private lateinit var view: KpuiView
    private val model by lazy {
        val asker = AndroidAsker(this) { view }
        GalleryModel(
            asker, AndroidMedia(this, asker) { view }, AndroidDates(this),
            settings = Kpui.settings("gallery"),
            // Positions and towns found once (G8); out of backups, since they are found again.
            placesFile = java.io.File(noBackupFilesDir, "gallery-places.txt"),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { GalleryView(model) }
        // The screens come back after Android dropped the activity in the background.
        view.keepState("screens", model.stateSaver())
    }

    // Each time it comes to the front, since the user may have changed what it may do in the
    // system's settings meanwhile.
    override fun onResume() {
        super.onResume()
        model.resume()
    }

    // A video does not play on in the background, nor with the screen off, and frees its
    // decoder there; it waits where it was when the app comes back. In onStop, not onPause:
    // beside another app in split screen it plays on.
    override fun onStart() {
        super.onStart()
        model.startVideo()
    }

    override fun onStop() {
        model.stopVideo()
        super.onStop()
    }

    override fun onDestroy() {
        model.release()
        super.onDestroy()
    }
}
