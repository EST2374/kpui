package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import dev.kpui.PickedFile
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.viewer.VIEWER_SAMPLES
import dev.kpui.examples.apps.viewer.ViewerFile
import dev.kpui.examples.apps.viewer.ViewerModel
import dev.kpui.examples.apps.viewer.ViewerView
import java.io.FileNotFoundException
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
        open(intent)
    }

    override fun onDestroy() {
        if (isFinishing) model.release()
        super.onDestroy()
    }

    /** Opens the files [intent] brings; `false` when it brings none, as from the app's icon. */
    private fun open(intent: Intent?): Boolean {
        val uris = when (intent?.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> shared(intent)
            else -> emptyList()
        }
        if (uris.isEmpty()) return false
        model.openPicked(uris.map(::picked))
        return true
    }

    @Suppress("DEPRECATION")
    private fun shared(intent: Intent): List<Uri> = when {
        intent.action == Intent.ACTION_SEND_MULTIPLE && Build.VERSION.SDK_INT >= 33 -> intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        intent.action == Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        Build.VERSION.SDK_INT >= 33 -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        else -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM))
    }

    // As the system's picker answers with a file (FEEDBACK.md, 234).
    private fun picked(uri: Uri): PickedFile {
        var name: String? = null
        var size: Long? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    name = cursor.getString(0)
                    if (!cursor.isNull(1)) size = cursor.getLong(1)
                }
            }
        } catch (e: Exception) {
            // A provider that tells nothing, or a grant that ran out: reading the file says so.
        }
        return PickedFile(name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "File", size, contentResolver.getType(uri)) {
            withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw FileNotFoundException(uri.toString())
            }
        }
    }
}
