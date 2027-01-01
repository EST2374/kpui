package dev.kpui.examples.android

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.Settings
import dev.kpui.editor.model.IdeSession
import dev.kpui.editor.ui.IdeView
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The editor starts with the folder of last time, or says that it is not there any more (EditorActivity.kt). */
@RunWith(RobolectricTestRunner::class)
class EditorFolderTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val folder: Uri = DocumentsContract.buildTreeDocumentUri(Storage.AUTHORITY, "primary:shop")
    private val preferences get() = app.getSharedPreferences("editor", Activity.MODE_PRIVATE)

    @BeforeTest
    fun openedLastTime() {
        Storage.isThere = true
        Robolectric.setupContentProvider(Storage::class.java, Storage.AUTHORITY)
        app.contentResolver.takePersistableUriPermission(
            folder,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        preferences.edit().putString("folder", folder.toString()).putString("session", IdeSession("/shop", emptyList(), null).encode()).commit()
    }

    @AfterTest
    fun reset() {
        Storage.isThere = true
        Storage.files.clear()
    }

    private fun start(): EditorActivity {
        val activity = Robolectric.buildActivity(EditorActivity::class.java).create().get()
        until("the folder") { activity.home.looking == null }
        return activity
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            assertTrue(System.currentTimeMillis() < end, "waited in vain: $what")
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun theFolderOfLastTimeOpensAgain() {
        val home = start().home
        assertEquals("/shop", (home.content as IdeView).root)
        assertNull(home.missing)
    }

    /** Nobody pressed Save: what cannot be written without losing something stays as it is. */
    @Test
    fun goingToTheBackgroundForcesNothing() {
        // An ö that is no UTF-8, and a file that a sync program writes while it has changes here.
        val old = "gr\u00F6sse\n".toByteArray(Charsets.ISO_8859_1)
        Storage.files["Old.txt"] = old
        Storage.files["Synced.txt"] = "one\n".toByteArray()
        Storage.files["Plain.txt"] = "one\n".toByteArray()
        val controller = Robolectric.buildActivity(EditorActivity::class.java).create().start().resume()
        until("the folder") { controller.get().home.content != null }
        val ide = controller.get().home.content as IdeView
        ide.changeSettings(ide.settings.copy(autoSave = false))
        val editors = Storage.files.keys.sorted().associateWith { name ->
            ide.open("/shop/$name")
            val editor = ide.editorOf("/shop/$name")!!
            until(name) { !editor.loading }
            assertNull(editor.error)
            editor.code.document.type("mine ")
            editor
        }
        Storage.files["Synced.txt"] = "two\n".toByteArray()
        controller.pause()
        until("the saves") { editors.values.none { it.isSaving } && Storage.files.getValue("Plain.txt").decodeToString() == "mine one\n" }
        assertEquals("two\n", Storage.files.getValue("Synced.txt").decodeToString())
        assertContentEquals(old, Storage.files.getValue("Old.txt"))
        assertEquals(listOf("Old.txt", "Synced.txt"), editors.filterValues { it.isModified }.keys.toList())
        assertTrue(editors.getValue("Synced.txt").changedOnDisk)
    }

    @Test
    fun theKeyboardThatIsChosenSaysWhetherItHasKeysForCode() {
        fun choose(id: String) = Settings.Secure.putString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, id)
        choose("com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME")
        val controller = Robolectric.buildActivity(EditorActivity::class.java).create().start()
        val home = controller.get().home
        assertFalse(home.codeKeys)
        choose("dev.kpui.keyboard/dev.kpui.examples.keyboard.android.KeyboardService")
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(home.codeKeys, "chosen while the editor is in front")
        controller.stop()
        choose("com.samsung.android.honeyboard/.service.HoneyBoardService")
        shadowOf(Looper.getMainLooper()).idle()
        controller.start()
        assertFalse(home.codeKeys, "and while it was not")
        assertTrue(hasCodeKeys("dev.kpui.keyboard.dev/dev.kpui.examples.keyboard.android.KeyboardService"))
        assertFalse(hasCodeKeys(null))
        assertFalse(hasCodeKeys("dev.kpui.keyboards/.A"))
    }

    @Test
    fun aFolderThatIsGoneIsSaidAndLookedForAgain() {
        Storage.isThere = false
        val activity = start()
        assertNull(activity.home.content, "no editor without files")
        assertEquals(MissingFolder("shop", mayComeBack = true), activity.home.missing)
        // Kept, for a memory card that comes back.
        assertNotNull(preferences.getString("session", null))
        assertEquals(1, app.contentResolver.persistedUriPermissions.size)
        Storage.isThere = true
        assertEquals("/shop", (start().home.content as IdeView).root)
    }

    @Test
    fun aFolderWhoseRightIsGoneToo() {
        app.contentResolver.releasePersistableUriPermission(
            folder,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        val home = start().home
        assertNull(home.content)
        assertEquals(MissingFolder("shop", mayComeBack = false), home.missing)
    }

    @Test
    fun theFirstStartMissesNothing() {
        preferences.edit().clear().commit()
        app.contentResolver.releasePersistableUriPermission(
            folder,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        val home = start().home
        assertNull(home.content)
        assertNull(home.missing)
    }

    /** The phone's storage with one folder in it, which can be deleted, and the [files] in that. */
    class Storage : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
            // What a query of a DocumentsProvider for a missing file comes back as.
            if (!isThere) return null
            val rows = MatrixCursor(projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE))
            if (uri.lastPathSegment != "children") rows.addRow(arrayOf("primary:shop", "shop", Document.MIME_TYPE_DIR))
            else for (name in files.keys) rows.addRow(arrayOf("primary:shop/$name", name, "text/plain"))
            return rows
        }

        // Each time in a file of its own, whose text is the document's once it is closed.
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val name = DocumentsContract.getDocumentId(uri).substringAfterLast('/')
            val file = File.createTempFile("storage", null).apply { deleteOnExit() }
            if ('w' !in mode) {
                file.writeBytes(files.getValue(name))
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode), Handler(Looper.getMainLooper())) { files[name] = file.readBytes() }
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0

        companion object {
            const val AUTHORITY = "org.example.storage"
            var isThere = true
            val files = ConcurrentHashMap<String, ByteArray>()
        }
    }
}
