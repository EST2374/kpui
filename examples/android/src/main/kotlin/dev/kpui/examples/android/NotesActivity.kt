package dev.kpui.examples.android

import android.app.Activity
import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.MimeTypeMap
import dev.kpui.ImageRequest
import dev.kpui.Kpui
import dev.kpui.android.ActivityResultRequest
import dev.kpui.android.ContentImage
import dev.kpui.android.KpuiView
import dev.kpui.android.drawBehindSystemBars
import dev.kpui.android.setKpuiContent
import dev.kpui.backend.FileSyncStore
import dev.kpui.examples.apps.notes.DocumentTree
import dev.kpui.examples.apps.notes.DocumentTreeFolder
import dev.kpui.examples.apps.notes.ExportFolderMemory
import dev.kpui.examples.apps.notes.FolderGrants
import dev.kpui.examples.apps.notes.FolderNoteStore
import dev.kpui.examples.apps.notes.NotesFolder
import dev.kpui.examples.apps.notes.NotesModel
import dev.kpui.examples.apps.notes.NotesPlatform
import dev.kpui.examples.apps.notes.NotesSync
import dev.kpui.examples.apps.notes.NotesView
import dev.kpui.examples.apps.notes.notesSkins
import dev.kpui.examples.platform.JavaFolder
import java.io.File
import java.io.FileNotFoundException

/**
 * The notes of APPS-ROADMAP.md (W3). The notes are Markdown files in the app's own storage
 * (`files/notes`), their pictures in `files/notes/pictures`, the pinned ones in a preferences
 * file. Text or pictures shared from another app (`ACTION_SEND`) become a new note; the activity is the single one of its task,
 * so a share lands in the same list instead of a second copy of the app writing the same files.
 * The export goes to a folder the user picks with the Storage Access Framework, which opens at
 * the folder of the last export.
 */
class NotesActivity : Activity() {
    private lateinit var view: KpuiView
    private val asker by lazy { AndroidAsker(this) { view } }
    private val exportFolders by lazy {
        ExportFolderMemory(
            Kpui.settings("notes-export"),
            object : FolderGrants {
                private val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                override fun take(uri: String) = contentResolver.takePersistableUriPermission(Uri.parse(uri), flags)
                override fun release(uri: String) = contentResolver.releasePersistableUriPermission(Uri.parse(uri), flags)
            },
        )
    }

    internal val model by lazy {
        NotesModel(
            storeIn(File(filesDir, "notes")),
            Kpui.settings("notes"),
            AndroidDates(this),
            object : NotesPlatform {
                override val canShare: Boolean get() = true

                override fun share(subject: String, text: String) {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                    if (subject.isNotEmpty()) send.putExtra(Intent.EXTRA_SUBJECT, subject)
                    startOrTell(this@NotesActivity, "No app on this device takes text", Intent.createChooser(send, null))
                }

                override fun openLink(url: String) {
                    startOrTell(this@NotesActivity, "No app on this device can open $url", Intent(Intent.ACTION_VIEW, Uri.parse(url)))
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
                        if (!on) drawBehindSystemBars()
                    }
                }

                override suspend fun pickExportFolder(): NotesFolder? {
                    val pick = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    val last = exportFolders.last
                    if (last != null && Build.VERSION.SDK_INT >= 26) pick.putExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri.parse(last))
                    val result = asker.ask(ActivityResultRequest(pick))
                    val tree = result.data?.data?.takeIf { result.ok } ?: return null
                    exportFolders.picked(tree.toString())
                    return DocumentTreeFolder(SafTree(contentResolver, tree))
                }
            },
        )
    }

    // The notes on the user's kpui-backend, once an account is signed in from the menu (B4).
    private val sync by lazy {
        NotesSync(model, phoneBackend(this), FileSyncStore(File(filesDir, "notes-sync.json")))
    }

    internal val skins by lazy { notesSkins(Kpui.settings("notes"), skinFolder(this, "notes")) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { NotesView(model, sync = sync, skins = skins) }
        // The screens come back after Android dropped the activity in the background.
        view.keepState("screens", model.stateSaver())
        model.start()
        // A share is taken once: not again when the activity is created anew after a rotation.
        if (savedInstanceState == null) receive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receive(intent, again = true)
    }

    private fun receive(intent: Intent, again: Boolean = false) {
        // A skin (docs/SKINS.md) and no note: shown to the user, who adds it or not.
        if (intent.action == Intent.ACTION_VIEW || intent.type in SKIN_TYPES) return offerSkin(intent, skins, again)
        if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) return
        model.receive(
            intent.getStringExtra(Intent.EXTRA_SUBJECT),
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
            // A text file shared as text/plain is no picture, and was never taken.
            if (intent.type?.startsWith("image/") == true) pictures(intent, again) else emptyList(),
        )
    }

    private fun pictures(intent: Intent, again: Boolean) =
        givenFiles(intent, again, sharedFiles(intent).ifEmpty { clippedFiles(intent) }).map(::picked)

    // What is typed reaches the disk before the app may be stopped and its process ended.
    override fun onPause() {
        model.saveNow()
        super.onPause()
    }

    override fun onDestroy() {
        sync.release()
        skins.release()
        model.release()
        super.onDestroy()
    }

    private companion object {
        private val stores = HashMap<File, FolderNoteStore>()

        // One for as long as the process lives: it holds what could not be written, which the next
        // activity shows and tries again.
        fun storeIn(folder: File) = stores.getOrPut(folder) { FolderNoteStore(JavaFolder(folder)) }
    }
}

/**
 * A folder the Storage Access Framework gave (`ACTION_OPEN_DOCUMENT_TREE`), through the system's
 * documents provider. [children] asks for the documents inside the folder (the children's
 * address), not for the folder's own document, which would answer with the folder alone.
 */
private class SafTree(private val resolver: ContentResolver, private val tree: Uri) : DocumentTree {
    private val folderId = DocumentsContract.getTreeDocumentId(tree)

    override fun children(): Map<String, String> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val out = HashMap<String, String>()
        resolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) out[cursor.getString(1)] = cursor.getString(0)
        } ?: throw FileNotFoundException("The folder cannot be read")
        return out
    }

    override fun create(name: String): String {
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, folderId)
        // The provider adds an ending of its own to a name that does not fit the type.
        val ending = name.substringAfterLast('.', "").lowercase()
        val mime = if (ending == "md") "text/markdown" else MimeTypeMap.getSingleton().getMimeTypeFromExtension(ending) ?: "text/plain"
        val created = DocumentsContract.createDocument(resolver, folder, mime, name)
            ?: throw FileNotFoundException("The folder does not take $name")
        return DocumentsContract.getDocumentId(created)
    }

    override fun overwrite(id: String, bytes: ByteArray) {
        // "wt" truncates: a shorter note does not keep the end of the longer one before it.
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        val out = resolver.openOutputStream(document, "wt") ?: throw FileNotFoundException("$id cannot be written")
        out.use { it.write(bytes) }
    }
}
