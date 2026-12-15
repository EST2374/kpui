package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import dev.kpui.ImageRequest
import dev.kpui.Kpui
import dev.kpui.android.ContentImage
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesPlatform
import dev.kpui.examples.apps.notes.NotesView
import java.io.File

/**
 * The notes of APPS-ROADMAP.md (W3). The notes are Markdown files in the app's own storage
 * (`files/notes`), the pinned ones in a preferences file. Text shared from another app
 * (`ACTION_SEND`, `text/plain`) becomes a new note; the activity is the single one of its task,
 * so a share lands in the same list instead of a second copy of the app writing the same files.
 */
class NotesActivity : Activity() {
    private val model by lazy {
        NotesModel(
            FolderNoteStore(File(filesDir, "notes")),
            Kpui.settings("notes"),
            AndroidDates(this),
            object : NotesPlatform {
                override fun share(subject: String, text: String) {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                    if (subject.isNotEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, subject)
                    try {
                        startActivity(Intent.createChooser(send, null))
                    } catch (e: ActivityNotFoundException) {
                        // Nothing takes text: there is nothing to share with.
                    }
                }

                override fun openLink(url: String) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (e: ActivityNotFoundException) {
                        // No app opens such an address: the link stays text.
                    }
                }

                // An address of the phone's own (content://), or a file beside the notes.
                override fun image(source: String): ImageRequest? {
                    val uri = when {
                        source.startsWith("content://") || source.startsWith("file://") -> Uri.parse(source)
                        source.contains("://") -> return null
                        else -> {
                            val folder = File(filesDir, "notes").canonicalFile
                            val file = File(folder, source).canonicalFile
                            // A path that leads out of the notes' folder is not followed.
                            if (!file.path.startsWith(folder.path + File.separator) || !file.isFile) return null
                            Uri.fromFile(file)
                        }
                    }
                    return ContentImage(this@NotesActivity, uri)
                }

                // The slides fill the screen: the bars go until a swipe from the edge, and the
                // screen stays on while a talk is given.
                override fun presenting(on: Boolean) {
                    if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    if (Build.VERSION.SDK_INT >= 30) {
                        val controller = window.insetsController ?: return
                        if (on) {
                            controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                            controller.hide(WindowInsets.Type.systemBars())
                        } else {
                            controller.show(WindowInsets.Type.systemBars())
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        window.decorView.systemUiVisibility = if (!on) 0 else
                            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    }
                }
            },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { NotesView(model) }
        model.start()
        // A share is taken once: not again when the activity is created anew after a rotation.
        if (savedInstanceState == null) receive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent)
    }

    private fun receive(intent: Intent) {
        if (intent.action != Intent.ACTION_SEND) return
        model.receive(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString())
    }

    // What is typed reaches the disk before the app may be stopped and its process ended.
    override fun onPause() {
        model.saveNow()
        super.onPause()
    }

    override fun onDestroy() {
        model.release()
        super.onDestroy()
    }
}
