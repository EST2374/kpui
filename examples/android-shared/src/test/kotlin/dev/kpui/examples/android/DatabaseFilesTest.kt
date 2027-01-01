package dev.kpui.examples.android

import android.app.Application
import dev.kpui.examples.apps.SaidException
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Which files the database client opens, and what becomes of those it cannot read
 * (DatabaseActivity.kt). Left to itself Android deletes a file that it cannot read as a database,
 * and the client is handed files of the shared storage: photos, other apps' stores.
 * That another app cannot start the door for opening in place is the emulator's to show
 * (docs/ANDROID-TESTING.md); here only that the manifest keeps it shut.
 */
@RunWith(RobolectricTestRunner::class)
class DatabaseFilesTest {
    private val app: Application = RuntimeEnvironment.getApplication()

    private fun file(name: String, bytes: ByteArray) = File(app.cacheDir, name).also { it.writeBytes(bytes) }

    @Test
    fun aFileThatIsNoDatabaseIsRefusedAndStays() {
        val bytes = Random(7).nextBytes(100_000)
        val photo = file("photo.jpg", bytes)
        assertFailsWith<SaidException> { openKeeping(photo.path) }
        assertContentEquals(bytes, photo.readBytes())
    }

    @Test
    fun aDamagedDatabaseStaysToo() {
        // SQLite's first words, and nothing of a database after them.
        val bytes = "SQLite format 3\u0000".toByteArray(Charsets.ISO_8859_1) + Random(7).nextBytes(8_000)
        val damaged = file("damaged.db", bytes)
        runCatching { openKeeping(damaged.path).use { db -> db.rawQuery("SELECT name FROM sqlite_master", null).use { it.moveToFirst() } } }
        assertTrue(damaged.exists(), "a file that cannot be read is not the client's to delete")
        assertContentEquals(bytes, damaged.readBytes())
    }

    @Test
    fun aDatabaseIsOpened() {
        val made = File(app.cacheDir, "made.db")
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(made, null).use { it.execSQL("CREATE TABLE things (name)") }
        openKeeping(made.path).use { db ->
            db.execSQL("INSERT INTO things VALUES ('one')")
            assertEquals(1, android.database.DatabaseUtils.queryNumEntries(db, "things"))
        }
    }

    @Test
    fun onlyThisAppsOwnDoorOpensAFileWhereItLies() {
        val own = "${app.packageName}.files"
        assertTrue(opensInPlace(DatabaseActivity.IN_PLACE, own, app.packageName))
        // Any app can start the client by its own name and write this app's address into the intent.
        assertFalse(opensInPlace(DatabaseActivity::class.java.name, own, app.packageName))
        assertFalse(opensInPlace(null, own, app.packageName))
        assertFalse(opensInPlace(DatabaseActivity.IN_PLACE, "org.example.files", app.packageName), "another app's file is copied")
        assertFalse(opensInPlace(DatabaseActivity.IN_PLACE, null, app.packageName))
    }

    @Test
    fun theDoorIsShutToOtherApps() {
        // The simulated Android knows only this library's manifest, so the app's own is read as a file.
        val manifest = File("../android/src/main/AndroidManifest.xml")
        assertTrue(manifest.isFile, "the tests run in examples/android-shared")
        val aliases = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(manifest).getElementsByTagName("activity-alias")
        val android = "http://schemas.android.com/apk/res/android"
        val door = (0 until aliases.length).map { aliases.item(it) as org.w3c.dom.Element }
            .single { it.getAttributeNS(android, "name") == "." + DatabaseActivity.IN_PLACE.substringAfterLast('.') }
        assertEquals("false", door.getAttributeNS(android, "exported"))
        assertEquals(".DatabaseActivity", door.getAttributeNS(android, "targetActivity"))
        assertEquals(0, door.getElementsByTagName("intent-filter").length, "a filter would open it to other apps' intents")
    }
}
