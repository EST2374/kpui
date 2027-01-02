package dev.kpui.examples.android

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import dev.kpui.examples.apps.notes.NotesScreen
import dev.kpui.skin.SkinHost
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowEnvironment

/** A skin that another app opens with the calculator, the phone, the notes or the launcher, or shares with it (SkinFiles.kt). */
@RunWith(RobolectricTestRunner::class)
class SkinFileTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val file: Uri = Uri.parse("content://org.example.chat/harbour.json")

    private fun started(intent: Intent, saved: Bundle? = null): CalculatorActivity {
        Robolectric.setupContentProvider(Chat::class.java, "org.example.chat")
        return Robolectric.buildActivity(CalculatorActivity::class.java, intent).create(saved).get()
    }

    private fun SkinHost.awaitOffer() {
        val end = System.currentTimeMillis() + 10_000
        while (offer == null) {
            assertTrue(System.currentTimeMillis() < end, "no skin was offered: $problem")
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun aSkinOpenedOrSharedIsShownAndNotYetAdded() {
        for (intent in listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(file, "application/json"),
            Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, file),
        )) {
            val skins = started(intent).skins.apply { awaitOffer() }
            assertTrue(skins.isOpen)
            assertEquals("Harbour", skins.offer?.check?.skin?.name)
            assertEquals("harbour.json", skins.offer?.file)
            assertTrue(skins.own.isEmpty(), "only its user adds it")
            assertTrue(skins.current.isDefault)
        }
    }

    /** With pictures it is a ZIP file, which is taken when it is shared: an app that opened every ZIP file would be in the way. */
    @Test
    fun aSkinWithPicturesIsShared() {
        val zip = Uri.parse("content://org.example.chat/harbour.zip")
        for (type in listOf("application/zip", "application/x-zip-compressed")) {
            val skins = started(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, zip)).skins.apply { awaitOffer() }
            assertEquals("Harbour", skins.offer?.check?.skin?.name)
            assertEquals("harbour.zip", skins.offer?.file)
        }
    }

    @Test
    fun nothingIsOfferedWithoutAFileOfAnotherApp() {
        for (intent in listOf(
            Intent(Intent.ACTION_MAIN),
            Intent(Intent.ACTION_VIEW, Uri.parse("file:///data/data/${app.packageName}/shared_prefs/calculator.xml")),
            Intent(Intent.ACTION_VIEW, Uri.parse("content://${app.packageName}.files/Documents/a.json")),
        )) assertFalse(started(intent).skins.isOpen, "$intent")
        // Brought back by Android, the calculator does not ask once more.
        val again = started(Intent(Intent.ACTION_VIEW).setDataAndType(file, "application/json"), Bundle())
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(again.skins.isOpen)
        assertNull(again.skins.offer)
    }

    /** The phone's skins outlive its page, since a call has them too: what was not answered goes with the page. */
    @Test
    fun thePhoneIsOfferedOneToo() {
        Robolectric.setupContentProvider(Chat::class.java, "org.example.chat")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://org.example.chat/phone.json"), "application/json")
        val phone = Robolectric.buildActivity(PhoneActivity::class.java, intent).create()
        val skins = PhoneCalls.skins
        skins.awaitOffer()
        assertEquals("Harbour", skins.offer?.check?.skin?.name)
        phone.get().finish()
        phone.destroy()
        assertFalse(skins.isOpen)
        assertNull(skins.offer)
    }

    /** The notes take texts and pictures from other apps as new notes, and a skin as a skin. */
    @Test
    fun aSkinSharedWithTheNotesIsNoNote() {
        Robolectric.setupContentProvider(Chat::class.java, "org.example.chat")
        val file = Uri.parse("content://org.example.chat/notes.json")
        val intent = Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, file)
        val notes = Robolectric.buildActivity(NotesActivity::class.java, intent).create()
        val skins = notes.get().skins
        skins.awaitOffer()
        assertEquals("Harbour", skins.offer?.check?.skin?.name)
        assertEquals(NotesScreen.List, notes.get().model.nav.top)
        notes.destroy()
        val words = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Buy milk")
        val note = Robolectric.buildActivity(NotesActivity::class.java, words).create()
        assertFalse(note.get().skins.isOpen)
        assertNotEquals(NotesScreen.List, note.get().model.nav.top)
        note.destroy()
    }

    @Test
    fun theLauncherIsOfferedOneToo() {
        Robolectric.setupContentProvider(Chat::class.java, "org.example.chat")
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://org.example.chat/launcher.json"), "application/json")
        // The launcher asks whether it may read the wallpaper, and the simulated phone has no storage to ask about.
        ShadowEnvironment.addExternalDir("storage")
        val launcher = Robolectric.buildActivity(LauncherActivity::class.java, intent).create()
        val skins = launcher.get().skins
        skins.awaitOffer()
        assertEquals("Harbour", skins.offer?.check?.skin?.name)
        launcher.destroy()
    }

    /** A chat with a skin somebody sent. */
    class Chat : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? = null

        override fun getType(uri: Uri): String = "application/json"

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val app = when (uri.lastPathSegment) {
                "phone.json" -> "phone"
                "notes.json" -> "notes"
                "launcher.json" -> "launcher"
                else -> "calculator"
            }
            val skin = """{ "format": 1, "app": "$app", "contract": 1, "id": "com.example.harbour", "name": "Harbour", "tokens": { "corners": "round" } }"""
            val isZip = uri.lastPathSegment!!.endsWith(".zip")
            val file = File(context!!.cacheDir, "harbour").apply {
                if (!isZip) writeText(skin)
                else ZipOutputStream(outputStream()).use { zip ->
                    zip.putNextEntry(ZipEntry("manifest.json"))
                    zip.write(skin.encodeToByteArray())
                    zip.closeEntry()
                }
            }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0
    }
}
