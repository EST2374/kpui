package dev.kpui.examples.android

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import dev.kpui.*
import dev.kpui.android.setKpuiContent
import dev.kpui.editor.model.IdeSession
import dev.kpui.editor.model.SafProjectFs
import dev.kpui.editor.ui.EditorView
import dev.kpui.editor.ui.IdeView
import java.io.File

/**
 * The editor of roadmap track E on a phone (stages EM1 and EM2). It opens a folder through the
 * system's picker and shows the IDE's phone layout: one file in full screen, the project in a
 * drawer that opens with a swipe from the left edge, the open files in a sheet. Editing is by
 * touch with the soft keyboard (a row of extra keys over it) or with a hardware keyboard.
 *
 * The folder's permission is kept (a persistable URI permission), so the next start opens the
 * same project. When the activity pauses it writes every changed file and remembers the open
 * files with their carets, which come back after Android killed the process in the background.
 * A file handed over by another app (`intent.data`) opens on its own, as in EM1.
 */
class EditorActivity : Activity() {
    private val preferences by lazy { getSharedPreferences("editor", MODE_PRIVATE) }
    private val home by lazy { EditorHome(::pickFolder) }
    private var ide: IdeView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setKpuiContent { home }
        val handed = intent.data
        if (handed != null) {
            // A file handed over with a grant, by an app that starts this activity with one.
            home.content = EditorView(SafProjectFs(contentResolver)).also { it.open(handed.toString()) }
            return
        }
        val session = preferences.getString(SESSION, null)?.let(IdeSession::decode)
        if (session != null && holdsPermission(Uri.parse(session.root))) {
            val histories = runCatching { IdeSession.decodeHistories(historyFile.readText()) }.getOrDefault(emptyMap())
            show(session.root, session, histories)
        }
    }

    override fun onPause() {
        super.onPause()
        val current = ide ?: return
        current.saveAll()
        preferences.edit().putString(SESSION, current.session().encode()).apply()
        // Undo outlives the process too; in a file of its own, since it can be large. Not in
        // a backup: it belongs to the files as they are on this phone.
        runCatching { historyFile.writeText(IdeSession.encodeHistories(current.histories())) }
    }

    private val historyFile get() = File(noBackupFilesDir, "editor-history")

    private fun show(root: String, session: IdeSession? = null, histories: Map<String, String> = emptyMap()) {
        val view = IdeView(SafProjectFs(contentResolver), root)
        view.onOpenFolder = ::pickFolder
        session?.let { view.restore(it, histories) }
        ide = view
        home.content = view
    }

    private fun holdsPermission(uri: Uri): Boolean =
        contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }

    private fun pickFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )
        startActivityForResult(intent, REQUEST_FOLDER)
    }

    // The Activity Result API that replaces this needs androidx; the examples use the platform only.
    @Deprecated("Activity results")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (requestCode != REQUEST_FOLDER || resultCode != RESULT_OK || uri == null) {
            super.onActivityResult(requestCode, resultCode, data)
            return
        }
        val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        contentResolver.takePersistableUriPermission(uri, access)
        // The folder before is let go: Android allows an app only so many kept permissions.
        ide?.let { previous ->
            previous.saveAll()
            val old = Uri.parse(previous.root)
            if (old != uri) runCatching { contentResolver.releasePersistableUriPermission(old, access) }
        }
        show(uri.toString())
        preferences.edit().putString(SESSION, IdeSession(uri.toString(), emptyList(), null).encode()).apply()
    }

    private companion object {
        const val REQUEST_FOLDER = 1
        const val SESSION = "session"
    }
}

/** What the editor shows: the [content] once there is one, else a button that asks for a folder. */
private class EditorHome(private val pickFolder: () -> Unit) : View() {
    var content: View? by state(null)

    override fun render(): Element {
        val shown = content
        if (shown != null) return div { col(); sizeFull(); child(shown) }
        return surface {
            col(); itemsCenter(); justifyCenter(); gap(12.px); px(32.px)
            val palette = theme.palette
            text("Code editor") { semibold(); textSize(20.px) }
            text("Open a folder of your project. The editor keeps it and opens it again on the next start.") {
                textColor(palette.textMuted); textCenter()
            }
            button("Open folder", ButtonVariant.Primary) { onClick { pickFolder() } }
        }
    }
}
