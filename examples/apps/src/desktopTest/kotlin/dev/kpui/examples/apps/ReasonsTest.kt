package dev.kpui.examples.apps

import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What the apps say of a failure ([reasonOf]). */
class ReasonsTest {
    private fun assertSays(start: String, failure: Throwable) {
        val said = reasonOf(failure)
        assertTrue(said.startsWith(start), said)
    }

    @Test
    fun theSystemsErrorsAreSaidInPlainWords() {
        val room = "There is not enough free space."
        // As Android, Linux, Windows and SQLite say it.
        assertSays(room, IOException("write failed: ENOSPC (No space left on device)"))
        assertSays(room, IOException("No space left on device"))
        assertSays(room, IOException("There is not enough space on the disk"))
        assertSays(room, RuntimeException("database or disk is full (code 13 SQLITE_FULL)"))
        assertSays("It is no longer there.", FileNotFoundException("/storage/emulated/0/a.txt: open failed: ENOENT (No such file or directory)"))
        assertSays("It is no longer there.", FileNotFoundException())
        assertSays("The app is not allowed in there.", FileNotFoundException("/data/a.txt: open failed: EACCES (Permission denied)"))
        assertSays("The app is not allowed in there.", SecurityException("Permission Denial: reading com.android.providers"))
        assertSays("There is no internet connection.", UnknownHostException("api.example.org"))
        assertSays("The other side does not answer.", SocketTimeoutException("Read timed out"))
        assertSays("The storage does not answer.", IOException("read failed: EIO (I/O error)"))
        assertSays("It is too large", OutOfMemoryError())
    }

    @Test
    fun theCauseCounts() {
        assertSays("There is not enough free space.", RuntimeException("export", IOException("ENOSPC (No space left on device)")))
        // A failure that names itself as its cause's cause ends the search.
        val first = RuntimeException("first")
        first.initCause(RuntimeException("second", first))
        assertEquals("Something unexpected went wrong (first).", reasonOf(first))
    }

    @Test
    fun theAppsOwnWordsStayAsTheyAre() {
        assertEquals("\"a\" is there already.", reasonOf(SaidException("\"a\" is there already")))
        assertEquals("Not here. Try there.", reasonOf(IOException("copy", SaidException("Not here. Try there."))))
    }

    @Test
    fun anUnknownFailureKeepsItsTextInBrackets() {
        assertEquals("Something unexpected went wrong (no grant).", reasonOf(IOException("no grant.")))
        assertEquals("Something unexpected went wrong (IllegalStateException).", reasonOf(IllegalStateException()))
        // Names of errors only as whole words: "EIO" is in no other one.
        assertEquals("Something unexpected went wrong (the FEIOX file).", reasonOf(IOException("the FEIOX file")))
    }
}
