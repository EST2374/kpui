package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import dev.kpui.android.AndroidFiles
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.viewer.VIEWER_SAMPLES
import dev.kpui.examples.apps.viewer.ViewerFile
import dev.kpui.examples.apps.viewer.ViewerModel
import dev.kpui.examples.apps.viewer.ViewerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The animation viewer on the phone: glTF models, Lottie, GIFs and animated WebPs that another
 * app opens with it (`ACTION_VIEW`) or shares to it, one or several at a time, that its own
 * button picks, or the samples in the APK's assets.
 */
class ViewerActivity : Activity() {
    private val model by lazy {
        ViewerModel(VIEWER_SAMPLES.map { name ->
            ViewerFile(name) { withContext(Dispatchers.IO) { applicationContext.assets.open(name).use { it.readBytes() } } }
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { ViewerView(model) }
        // After the system ended the app, its intent comes once more; the URIs' grants came with it.
        if (!open(intent)) model.start()
    }

    // More files while it shows others: they join its list.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        open(intent, again = true)
    }

    override fun onDestroy() {
        if (isFinishing) model.release()
        super.onDestroy()
    }

    /** Opens the files [intent] brings; `false` when it brings none, as from the app's icon. */
    private fun open(intent: Intent?, again: Boolean = false): Boolean {
        intent ?: return false
        val files = if (intent.action == Intent.ACTION_VIEW) AndroidFiles.received(intent)
        else givenFiles(intent, again, sharedFiles(intent).ifEmpty { clippedFiles(intent) }).map(::picked)
        if (files.isEmpty()) return false
        model.openPicked(files)
        return true
    }
}
