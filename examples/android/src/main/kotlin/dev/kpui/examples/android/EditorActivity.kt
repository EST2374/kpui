package dev.kpui.examples.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.Settings
import dev.kpui.*
import dev.kpui.android.KpuiView
import dev.kpui.android.setKpuiContent
import dev.kpui.backend.HomeNetwork
import dev.kpui.editor.model.DocumentProjectFs
import dev.kpui.editor.model.EditorSettings
import dev.kpui.editor.model.FolderHistoryStore
import dev.kpui.editor.model.IdeSession
import dev.kpui.editor.model.LocalHistory
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectFs
import dev.kpui.editor.model.SafDocumentTree
import dev.kpui.editor.model.RecordedFs
import dev.kpui.editor.model.SafProjectFs
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.remote.RemoteException
import dev.kpui.editor.model.remote.RemoteProject
import dev.kpui.editor.model.remote.RemoteProtocol
import dev.kpui.editor.model.remote.SocketLspTransport
import dev.kpui.editor.pdf.AndroidPdfs
import dev.kpui.editor.ui.ConnectView
import dev.kpui.editor.ui.EditorView
import dev.kpui.editor.ui.IdeView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.security.SecureRandom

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
    internal val home by lazy { EditorHome(::pickFolder, ::askForComputer, ::openFolder) }
    private lateinit var view: KpuiView
    private var ide: IdeView? = null
    private var remote: RemoteProject? = null
    private val scope by lazy { CoroutineScope(Kpui.uiDispatcher + SupervisorJob()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = setKpuiContent { home }
        val handed = intent.data
        if (handed != null) {
            // A file handed over with a grant, by an app that starts this activity with one.
            home.content = EditorView(SafProjectFs(contentResolver)).also {
                it.pdfs = AndroidPdfs(cacheDir)
                it.keyboardHasCodeKeys = { home.codeKeys }
                it.open(handed.toString())
            }
            return
        }
        if (preferences.getString(REMOTE, null) != null) {
            // The computer of last time, again: the form shows while it connects, and stays if that fails.
            askForComputer(connectNow = true)
            return
        }
        openFolder()
    }

    // The folder of last time with its files, or else the last folder this app may still open.
    private fun openFolder() {
        val session = preferences.getString(SESSION, null)?.let(IdeSession::decode)
        // Before the folder was kept by itself it was the session's root.
        val last = preferences.getString(FOLDER, null) ?: session?.root?.takeIf { it.startsWith("content:") }
        if (session != null && last != null && holdsPermission(Uri.parse(last))) {
            showIfThere(Uri.parse(last)) { showFolder(it, session, histories(remote = false)) }
            return
        }
        val kept = contentResolver.persistedUriPermissions.lastOrNull { it.isReadPermission && it.isWritePermission }
        if (kept != null) return showIfThere(kept.uri) { showFolder(it) }
        home.content = null
        // Some Androids take the right to a folder back when it is deleted, others leave it.
        if (last != null) home.missing = MissingFolder(nameOf(Uri.parse(last)), mayComeBack = false)
    }

    private fun nameOf(folder: Uri): String = PathText.name(DocumentProjectFs(SafDocumentTree(contentResolver, folder)).root)

    // A folder that is gone would be an editor without files and no word about another one. It is
    // not forgotten until another is chosen: a memory card comes back, and its files with it.
    private fun showIfThere(folder: Uri, show: (Uri) -> Unit) {
        home.content = null
        home.missing = null
        val name = nameOf(folder)
        home.looking = ""
        // The phone's own storage answers at once; a folder in the cloud may take its time.
        val slow = scope.launch {
            delay(SLOW_MILLIS)
            home.looking = name
        }
        scope.launch {
            val isThere = SafDocumentTree(contentResolver, folder).isThere()
            slow.cancel()
            home.looking = null
            if (isThere) show(folder) else home.missing = MissingFolder(name, mayComeBack = true)
        }
    }

    private fun showFolder(folder: Uri, session: IdeSession? = null, histories: Map<String, String> = emptyMap()) {
        val fs = DocumentProjectFs(SafDocumentTree(contentResolver, folder))
        // Not in a backup either, as undo below.
        val recorded = RecordedFs(fs, LocalHistory(FolderHistoryStore(File(noBackupFilesDir, "editor-texts"))))
        preferences.edit().putString(FOLDER, folder.toString()).apply()
        if (session == null || session.root == fs.root) {
            show(fs.root, session, histories, recorded)
            return
        }
        // Kept by an editor whose paths were the documents' URIs.
        fun pathNow(uri: String): String? = runCatching { fs.pathOfNested(DocumentsContract.getDocumentId(Uri.parse(uri))) }.getOrNull()
        val named = histories.entries.mapNotNull { (uri, history) -> pathNow(uri)?.let { it to history } }.toMap()
        show(fs.root, session.relocated(fs.root, ::pathNow), named, recorded)
    }

    // Another keyboard can be chosen at any time, also while the editor is in front.
    private val keyboardChosen = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = readKeyboard()
    }

    private fun readKeyboard() {
        val id = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        home.codeKeys = hasCodeKeys(id)
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, keyboardChosen)
        readKeyboard()
    }

    override fun onStop() {
        super.onStop()
        contentResolver.unregisterContentObserver(keyboardChosen)
    }

    // Another app may have written to the open files; Android's folders do not tell.
    override fun onResume() {
        super.onResume()
        ide?.followDisk()
    }

    override fun onPause() {
        super.onPause()
        keep()
    }

    // Saves the open files and keeps what was open, with undo, for the next start. Nobody asked for
    // that: what another app wrote to a file meanwhile stays.
    private fun keep() {
        val current = ide ?: return
        current.saveBeforeLeaving()
        // A project on a computer keeps its session apart, so that the folder's is there again after it.
        val onComputer = remote != null
        preferences.edit().putString(if (onComputer) REMOTE_SESSION else SESSION, current.session().encode()).apply()
        // Undo outlives the process too; in a file of its own, since it can be large. Not in
        // a backup: it belongs to the files as they are on this phone.
        runCatching { historyFile(onComputer).writeText(IdeSession.encodeHistories(current.histories())) }
    }

    private fun historyFile(remote: Boolean) = File(noBackupFilesDir, if (remote) "editor-history-remote" else "editor-history")

    private fun histories(remote: Boolean): Map<String, String> =
        runCatching { IdeSession.decodeHistories(historyFile(remote).readText()) }.getOrDefault(emptyMap())

    override fun onDestroy() {
        super.onDestroy()
        remote?.close()
        scope.cancel()
    }

    private fun show(
        root: String,
        session: IdeSession?,
        histories: Map<String, String>,
        fs: ProjectFs,
        servers: List<LanguageServerSpec> = emptyList(),
    ) {
        val view = IdeView(fs, root, servers)
        view.pdfs = AndroidPdfs(cacheDir)
        view.keyboardHasCodeKeys = { home.codeKeys }
        view.onOpenFolder = ::pickFolder
        view.onConnect = ::askForComputer
        view.onOpenUrl = ::openInBrowser
        view.changeSettings(EditorSettings.decode(preferences.getString(SETTINGS, null).orEmpty()))
        view.onSettingsChange = { preferences.edit().putString(SETTINGS, it.encode()).apply() }
        session?.let { view.restore(it, histories) }
        ide = view
        home.content = view
    }

    private fun openInBrowser(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            // A phone without a browser: the address stays text.
        }
    }

    // The form for a project on a computer (EM4), filled with the one of last time.
    private fun askForComputer() = askForComputer(connectNow = false)

    private fun askForComputer(connectNow: Boolean) {
        val address = preferences.getString(REMOTE, null) ?: "127.0.0.1:${RemoteProtocol.DEFAULT_PORT}"
        // The token is a secret (K7): reading it may take the Keystore a moment.
        scope.launch {
            val form = ConnectView(address, savedToken(), ::connect) {
                // Going back from the form while connected keeps the computer for the next start.
                if (remote == null) preferences.edit().remove(REMOTE).apply()
                val shown = ide
                if (shown != null) home.content = shown else openFolder()
            }
            home.content = form
            if (connectNow) form.connectNow()
        }
    }

    // The token of last time, from the app's secrets. Before K7 it was kept in the preferences:
    // moved into the secrets the first time, and taken out of the preferences once it is there.
    private suspend fun savedToken(): String {
        val old = preferences.getString(TOKEN, null) ?: return Kpui.secrets.read(TOKEN).orEmpty()
        try {
            Kpui.secrets.write(TOKEN, old)
            preferences.edit().remove(TOKEN).apply()
        } catch (e: SecretsUnavailableException) {
            // Left where it was, to try again next time.
        }
        return old
    }

    private suspend fun connect(address: String, token: String) {
        val host = address.substringBeforeLast(':')
        val port = address.substringAfterLast(':', "").toIntOrNull() ?: RemoteProtocol.DEFAULT_PORT
        // Said at once: trying would only run into the time limit.
        if (!mayReach(host)) throw RemoteException(BARRED)
        val project = RemoteProject.connect({ SocketLspTransport(host, port) }, token, scope, ::secureBytes)
        // What was open before is kept as onPause keeps it, to come back to.
        keep()
        remote?.close()
        remote = project
        preferences.edit().putString(REMOTE, address).apply()
        try {
            Kpui.secrets.write(TOKEN, token)
        } catch (e: SecretsUnavailableException) {
            // Not kept: the form asks for it again next time.
        }
        val session = preferences.getString(REMOTE_SESSION, null)?.let(IdeSession::decode)?.takeIf { it.root == project.root }
        show(project.root, session, if (session == null) emptyMap() else histories(remote = true), project.fs, project.servers)
    }

    // Android 17 lets an app reach a computer in the user's own network only once the user allows
    // it, and ends the connection in a timeout until then. Not over a USB cable, where the
    // computer's port is one of the phone's own.
    private suspend fun mayReach(host: String): Boolean {
        val home = PhoneHomeNetwork.of(this) ?: return true
        if (home.allowed || !HomeNetwork.has("tcp://$host")) return true
        return view.ask(PermissionRequest(listOf(home.permission))).allGranted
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
        ide?.saveBeforeLeaving()
        val old = preferences.getString(FOLDER, null)?.let(Uri::parse)
        if (old != null && old != uri) runCatching { contentResolver.releasePersistableUriPermission(old, access) }
        showFolder(uri)
        remote?.close()
        remote = null
        ide?.let { preferences.edit().remove(REMOTE).putString(SESSION, IdeSession(it.root, emptyList(), null).encode()).apply() }
    }

    private companion object {
        const val REQUEST_FOLDER = 1
        const val SETTINGS = "settings"
        const val SESSION = "session"
        const val FOLDER = "folder"
        const val REMOTE = "remote"
        const val REMOTE_SESSION = "remoteSession"
        const val TOKEN = "remoteToken"
        const val SLOW_MILLIS = 400L
        const val BARRED = "The computer is in your own network. Allow this app the nearby devices: connect again, or in the phone's settings for this app under Permissions."
        private val random = SecureRandom()

        fun secureBytes(size: Int): ByteArray = ByteArray(size).also { random.nextBytes(it) }
    }
}

/**
 * Whether the keyboard with this [id], as `Settings.Secure.DEFAULT_INPUT_METHOD` names it, is
 * kpui's, which has a row of Esc, Tab, Ctrl, the arrows and the brackets over a field of code.
 * No keyboard says that of itself, so of any other the editor thinks it has none.
 */
internal fun hasCodeKeys(id: String?): Boolean {
    val app = id?.substringBefore('/') ?: return false
    return app == "dev.kpui.keyboard" || app.startsWith("dev.kpui.keyboard.")
}

/** The folder of last time, which cannot be opened now; [mayComeBack] is whether the editor still has the right to it. */
internal data class MissingFolder(val name: String, val mayComeBack: Boolean)

/**
 * What the editor shows: the [content] once there is one, else a button that asks for a folder
 * and one for a project on a computer. Where the folder of last time cannot be opened ([missing]),
 * it says so, and offers to look again ([tryAgain]) while that can help.
 */
internal class EditorHome(
    private val pickFolder: () -> Unit,
    private val askForComputer: () -> Unit,
    private val tryAgain: () -> Unit,
) : View() {
    var content: View? by state(null)

    /** Whether the keyboard in use has the keys for code itself ([hasCodeKeys]). */
    var codeKeys: Boolean by state(false)

    /** The folder of last time while it is not there. */
    var missing: MissingFolder? by state(null)

    /** The name of the folder of last time while it is looked for, empty for the first moment, in which nothing shows. */
    var looking: String? by state(null)

    override fun render(): Element {
        val shown = content
        if (shown != null) return div { col(); sizeFull(); child(shown) }
        val gone = missing
        val sought = looking
        return surface {
            col(); itemsCenter(); justifyCenter(); gap(12.px); px(32.px)
            val palette = theme.palette
            if (sought != null) {
                if (sought.isNotEmpty()) text("Opening $sought…") { textColor(palette.textMuted) }
                return@surface
            }
            text("Code editor") { semibold(); textSize(20.px) }
            val words = when {
                gone == null -> "Open a folder of your project. The editor keeps it and opens it again on the next start."
                gone.mayComeBack -> "The folder “${gone.name}” cannot be opened. It was deleted or renamed, or what it is stored on is not connected."
                else -> "The folder “${gone.name}” cannot be opened any more. It was probably deleted, moved or renamed."
            }
            text(words) { textColor(palette.textMuted); textCenter() }
            button("Open folder", ButtonVariant.Primary) { onClick { pickFolder() } }
            if (gone?.mayComeBack == true) button("Try again", ButtonVariant.Ghost) { onClick { tryAgain() } }
            button("Connect to a computer", ButtonVariant.Ghost) { onClick { askForComputer() } }
        }
    }
}
