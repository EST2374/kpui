package dev.kpui.examples.android

import android.app.Activity
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.settings.LookView

/**
 * The page "Shape and colour" of an app that is released alone. Android's page about the app
 * leads to it ("Additional settings in the app", by the intent `APPLICATION_PREFERENCES`), and so
 * does the menu of the app's icon ([LookFollower]), so the app itself needs no button for it.
 */
class LookActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { LookView(LookFollower.current?.look, onClose = ::finish) }
    }

    override fun onStart() {
        super.onStart()
        // The launcher may have been installed since the process started.
        LookFollower.current?.ask()
    }
}
