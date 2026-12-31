package dev.kpui.examples.android

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.Settings
import dev.kpui.editor.model.IdeSession
import dev.kpui.editor.ui.IdeView
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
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
    }

    private fun start(): EditorActivity {
        val activity = Robolectric.buildActivity(EditorActivity::class.java).create().get()
        val end = System.currentTimeMillis() + 10_000
        while (activity.home.looking != null) {
            assertTrue(System.currentTimeMillis() < end, "still looks for the folder")
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
        return activity
    }

    @Test
    fun theFolderOfLastTimeOpensAgain() {
        val home = start().home
        assertEquals("/shop", (home.content as IdeView).root)
        assertNull(home.missing)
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

    /** The phone's storage with one folder in it, which can be deleted. */
    class Storage : ContentProvider() {
        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? {
            // What a query of a DocumentsProvider for a missing file comes back as.
            if (!isThere) return null
            val rows = MatrixCursor(projection ?: arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE))
            if (uri.lastPathSegment != "children") rows.addRow(arrayOf("primary:shop", "shop", Document.MIME_TYPE_DIR))
            return rows
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?) = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?) = 0

        companion object {
            const val AUTHORITY = "org.example.storage"
            var isThere = true
        }
    }
}
