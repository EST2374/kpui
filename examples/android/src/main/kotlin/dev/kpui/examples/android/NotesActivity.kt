package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import dev.kpui.android.setKpuiContent
import dev.kpui.examples.apps.SettingsStore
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
            PreferencesSettings(this, "notes"),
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

/** A [SettingsStore] in the `SharedPreferences` file [name] (APPS-ROADMAP.md, U2). */
class PreferencesSettings(context: Context, name: String) : SettingsStore {
    private val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun get(key: String): String? = preferences.getString(key, null)

    override fun set(key: String, value: String?) {
        preferences.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}
