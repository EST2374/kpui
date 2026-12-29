package dev.kpui.examples.android

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Files that come from other apps and go to them (SharedFiles.kt, FilesProvider.kt): which
 * files an intent brings, whose they are, what the picker tells of one, and what kpui Files
 * hands out. That another app really gets the grant is the emulator's to show
 * (docs/ANDROID-TESTING.md).
 */
@RunWith(RobolectricTestRunner::class)
class SharedFilesTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val photo = Uri.parse("content://org.example.photos/1")
    private val second = Uri.parse("content://org.example.photos/2")

    @Test
    fun anIntentBringsOneFileOrSeveral() {
        assertEquals(listOf(photo), sharedFiles(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, photo)))
        assertEquals(
            listOf(photo, second),
            sharedFiles(Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(photo, second))),
        )
        assertEquals(emptyList(), sharedFiles(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "only words")))
        assertEquals(emptyList(), sharedFiles(Intent(Intent.ACTION_VIEW).putExtra(Intent.EXTRA_STREAM, photo)), "not shared, so not taken")
    }

    @Test
    fun onlyAnotherAppsFileIsTaken() {
        assertTrue(app.isGiven(photo))
        assertFalse(app.isGiven(Uri.parse("file:///data/data/${app.packageName}/files/notes.db")), "a path would be read with this app's rights")
        assertFalse(app.isGiven(Uri.parse("content://${app.packageName}.files/Documents/a.txt")), "this app's own provider")
        assertFalse(app.isGiven(Uri.parse("content://10@${app.packageName}.files/Documents/a.txt")), "nor with a user in front")
    }

    @Test
    fun aPickedFileTellsItsNameSizeAndBytes() = runBlocking {
        Robolectric.buildContentProvider(OtherApp::class.java).create("org.example.photos")
        val picked = app.picked(photo)
        assertEquals("beach.jpg", picked.name)
        assertEquals(5L, picked.size)
        assertEquals("image/jpeg", picked.type)
        assertContentEquals(byteArrayOf(1, 2, 3, 4, 5), picked.read())

        // An app that tells nothing about its file: the name is the URI's end, the size unknown.
        val silent = app.picked(Uri.parse("content://org.example.unknown/folder/report.pdf"))
        assertEquals("report.pdf", silent.name)
        assertNull(silent.size)
    }

    @Test
    fun filesHandsOutOnlyFilesOfTheSharedStorageToRead() {
        val root = Environment.getExternalStorageDirectory()
        File(root, "Documents").mkdirs()
        File(root, "Documents/list.md").writeText("- milk")
        val outside = File(root.parentFile, "secret.txt").apply { writeText("no") }
        val provider = Robolectric.buildContentProvider(FilesProvider::class.java).create("${app.packageName}.files").get()

        val uri = FilesProvider.uriOf(app, "Documents/list.md")
        assertEquals("content://${app.packageName}.files/Documents/list.md", uri.toString())
        assertEquals("text/markdown", provider.getType(uri))
        provider.query(uri, null, null, null, null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("list.md", cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
            assertEquals(6L, cursor.getLong(cursor.getColumnIndexOrThrow(OpenableColumns.SIZE)))
        }
        ParcelFileDescriptor.AutoCloseInputStream(provider.openFile(uri, "r")).use { assertEquals("- milk", it.readBytes().decodeToString()) }

        assertFailsWith<SecurityException>("shared to read, never to write") { provider.openFile(uri, "rw") }
        assertFailsWith<FileNotFoundException>("a folder is no file") { provider.openFile(FilesProvider.uriOf(app, "Documents"), "r") }
        assertTrue(outside.isFile)
        assertFailsWith<FileNotFoundException>("\"..\" does not lead out of the storage") {
            provider.openFile(FilesProvider.uriOf(app, "../secret.txt"), "r")
        }
    }

    @Test
    fun aFilesTypeIsKnownByItsEnding() {
        assertEquals("application/vnd.sqlite3", FilesProvider.mimeOf("notes.DB"))
        assertEquals("model/gltf-binary", FilesProvider.mimeOf("island.glb"))
        assertEquals("text/plain", FilesProvider.mimeOf("app.log"))
        assertEquals("application/octet-stream", FilesProvider.mimeOf("no-ending"))
    }

    /** Another app's provider with one picture. */
    class OtherApp : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any>("beach.jpg", 5L)) }

        override fun getType(uri: Uri): String = "image/jpeg"

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = File(context!!.cacheDir, "beach.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4, 5)) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0
    }
}
