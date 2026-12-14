package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import dev.kpui.Kpui
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.gallery.GalleryModel
import dev.kpui.examples.apps.gallery.GalleryView

/**
 * kpui Photos as the viewer other apps open a picture with (APPS-ROADMAP.md, G6): `ACTION_VIEW`
 * from a file manager or a chat, `ACTION_REVIEW` from the camera. It shows the picture at once,
 * and among its neighbours once it is found in the library (when the app may read it; it asks
 * for nothing here). Back returns to the app that opened it.
 */
class PhotoViewerActivity : Activity() {
    private lateinit var view: KpuiView
    private val model by lazy {
        val asker = AndroidAsker(this) { view }
        GalleryModel(asker, AndroidMedia(this, asker) { view }, AndroidDates(this), settings = Kpui.settings("gallery")).also { it.onLeave = ::finish }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { GalleryView(model) }
        if (!show(intent)) finish()
    }

    // A second picture while this one shows (an app that reuses the activity).
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        show(intent)
    }

    private fun show(intent: Intent): Boolean {
        val uri = intent.data ?: return false
        val mime = intent.type ?: contentResolver.getType(uri) ?: "image/*"
        model.openExternal(uri.toString(), mime)
        return true
    }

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
