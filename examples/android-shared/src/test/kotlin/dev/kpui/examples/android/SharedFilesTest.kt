package dev.kpui.examples.android

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import dev.kpui.android.AndroidFiles
import dev.kpui.android.KpuiInitProvider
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
import org.robolectric.shadows.ShadowToast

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
    fun whereAndroidTellsItTheSenderMustBeAbleToReadTheFileItself() {
        val own = Uri.parse("content://${app.packageName}.files/Documents/a.txt")
        val messages = Uri.parse("content://sms/12")
        assertTrue(app.isGiven(photo, senderMayRead = true))
        assertFalse(app.isGiven(messages, senderMayRead = false), "this app may read it, the sender may not")
        // From kpui Files to the notes, both in this app: the sender is this app, or was given the file by it.
        assertTrue(app.isGiven(own, senderMayRead = true))
        assertFalse(app.isGiven(own, senderMayRead = false))
        assertFalse(app.isGiven(Uri.parse("file:///data/data/${app.packageName}/files/notes.db"), senderMayRead = true), "never a path")
        // Before Android 15 nobody says it, and the rule is whose address it is.
        assertTrue(app.isGiven(photo, senderMayRead = null))
        assertFalse(app.isGiven(own, senderMayRead = null))
    }

    @Test
    fun aShareToTheActivityIsHeldAgainstWhatItsSenderMayRead() {
        // The simulated system says yes to every sender; what the real one says is a device's to show.
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        val share = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, photo)
        assertEquals(listOf(photo), activity.givenFiles(share))
        assertNull(ShadowToast.getLatestToast())
        // Outside onNewIntent there is no sender of a later intent: without an answer the file is not taken, and the user is told.
        assertEquals(emptyList(), activity.givenFiles(share, again = true))
        assertEquals("A shared file was not taken: the other app has no access to it itself", ShadowToast.getTextOfLatestToast())
        ShadowToast.reset()
        assertEquals(emptyList(), activity.givenFiles(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "only words")))
        assertNull(ShadowToast.getLatestToast(), "nothing shared, nothing to say")
    }

    @Test
    fun aShareInTheClipDataAloneIsFoundToo() {
        val clip = ClipData.newRawUri("", photo).apply { addItem(ClipData.Item(second)); addItem(ClipData.Item("words")) }
        assertEquals(listOf(photo, second), clippedFiles(Intent(Intent.ACTION_SEND).apply { clipData = clip }))
        assertEquals(emptyList(), clippedFiles(Intent(Intent.ACTION_SEND)))
    }

    /** What the framework itself answers an app that asks for the files of a share. */
    @Test
    fun theFrameworkHandsOutNoPathAndNothingOfTheAppsOwn() {
        // Android starts it with the process, before anything else; it is where the framework has its context from.
        Robolectric.buildContentProvider(KpuiInitProvider::class.java).create()
        fun send(vararg uris: Uri) = AndroidFiles.received(
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(*uris)),
        ).size
        val staged = Uri.parse("content://${app.packageName}.kpui-share/token/a.png")
        val path = Uri.parse("file:///data/data/${app.packageName}/files/notes.db")
        assertEquals(2, send(photo, second))
        assertEquals(1, send(path, photo, staged, Uri.parse("content://0@${app.packageName}.kpui-share/token/a.png")))
        assertEquals(0, AndroidFiles.received(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, staged)).size)
        // An "open with" is about any file the user tapped, by its path too.
        assertEquals(1, AndroidFiles.received(Intent(Intent.ACTION_VIEW, path)).size)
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
