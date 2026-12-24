package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.clock.Alarm
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The classes of Java's library that stand in the page for the ones the example apps use: they
 * have to behave as Java's do, or an app would do something else in a browser than on a phone.
 */
class JavaStandInsTest {
    private val vienna = TimeZone.getTimeZone("Europe/Vienna")

    /** Java's answers for the days on which the clocks change in Vienna in 2027: 28 March and 31 October. */
    @Test
    fun zonesKnowTheirSummerTime() {
        assertEquals(3_600_000, vienna.getOffset(1_806_195_599_999))
        assertEquals(7_200_000, vienna.getOffset(1_806_195_600_000))
        assertEquals(7_200_000, vienna.getOffset(1_824_944_399_999))
        assertEquals(3_600_000, vienna.getOffset(1_824_944_400_000))
        assertEquals(3_600_000, vienna.rawOffset)
        assertEquals(20_700_000, TimeZone.getTimeZone("Asia/Kathmandu").getOffset(1_800_000_000_000))
        assertEquals("UTC", TimeZone.getTimeZone("Nowhere/Atall").id)
        assertTrue("Europe/Vienna" in TimeZone.getAvailableIDs() && "UTC" in TimeZone.getAvailableIDs())
    }

    @Test
    fun aCalendarReadsAMomentInItsZone() {
        val calendar = Calendar.getInstance(vienna)
        calendar.timeInMillis = 1_806_195_600_000 // Sunday, 28 March 2027, 3:00.
        assertEquals(
            listOf(2027, 2, 28, 1, 3, 0),
            listOf(Calendar.YEAR, Calendar.MONTH, Calendar.DAY_OF_MONTH, Calendar.DAY_OF_WEEK, Calendar.HOUR_OF_DAY, Calendar.MINUTE).map(calendar::get),
        )
        // The day before at the same time by the clock is 23 hours earlier.
        calendar.add(Calendar.DAY_OF_MONTH, -1)
        assertEquals(1_806_195_600_000 - 23 * 3_600_000, calendar.timeInMillis)
    }

    @Test
    fun alarmsKeepToTheClockWhenItChanges() {
        val march = 1_806_195_600_000 / 86_400_000
        // 2:30 is skipped, so the alarm rings when the clock jumps to 3:00.
        assertEquals(1_806_195_600_000, Alarm.moment(march, 2, 30, vienna))
        assertEquals(1_806_195_600_000 - 60_000, Alarm.moment(march, 1, 59, vienna))
        // 2:30 comes twice; Java takes the second one, by winter time.
        assertEquals(1_824_944_400_000 + 30 * 60_000, Alarm.moment(1_824_944_400_000 / 86_400_000, 2, 30, vienna))
    }

    @Test
    fun filesAreKeptInFolders() {
        val root = File("/files-test")
        assertTrue(File(root, "a/b").mkdirs())
        val note = File(root, "a/b/note.txt")
        note.writeText("one\ntwo\n")
        note.appendText("three")
        assertEquals(listOf("one", "two", "three"), note.readLines())
        assertEquals(13, note.length())
        assertFailsWith<IOException> { File(root, "missing/note.txt").writeText("x") }
        assertFalse(File(root, "a").delete(), "a folder with something in it stays")

        assertTrue(File(root, "a").renameTo(File(root, "c")))
        assertEquals("one\ntwo\nthree", File(root, "c/b/note.txt").readText())
        assertFalse(note.exists())
        assertFalse(File(root, "c").renameTo(File(root, "c/b/c")), "no folder goes into itself")

        assertTrue(File(root, "c").copyRecursively(File(root, "d")))
        assertEquals(
            listOf("c/b/note.txt", "c/b", "c", "d/b/note.txt", "d/b", "d", ""),
            root.walkBottomUp().map { it.relativeTo(root).path }.toList(),
        )
        assertEquals("/files-test/d", File(root, "d/b/../../d/.").canonicalFile.path)
        assertEquals(File(root, "d/b").canonicalFile, File(root, "d/b/note.txt").canonicalFile.parentFile)
        assertTrue(root.deleteRecursively())
        assertNull(root.listFiles())
    }

    @Test
    fun aFileCanBeLongWithoutBeingFull() {
        val file = File("/long-test")
        RandomAccessFile(file, "rw").use { it.setLength(154_000_000) }
        assertEquals(154_000_000, file.length())
        RandomAccessFile(file, "rw").use { it.setLength(3) }
        assertContentEquals(ByteArray(3), file.readBytes())
        file.delete()
    }

    @Test
    fun anArchiveGivesBackWhatWentIn() {
        val archive = File("/test.zip")
        ZipOutputStream(archive.outputStream().buffered()).use { out ->
            out.putNextEntry(ZipEntry("Größe/"))
            out.closeEntry()
            out.putNextEntry(ZipEntry("Größe/a.txt"))
            out.write("Hallo".encodeToByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("leer"))
            out.closeEntry()
        }
        // The checksum of "Hallo", which other programs look at: in the header after the folder's.
        val second = 30 + "Größe/".encodeToByteArray().size
        assertContentEquals(byteArrayOf(-43, 30, -77, 120), archive.readBytes().copyOfRange(second + 14, second + 18))
        val found = ArrayList<Pair<String, String>>()
        ZipInputStream(archive.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val content = java.io.ByteArrayOutputStream().also { zip.copyTo(it) }.toByteArray().decodeToString()
                found += entry.name to if (entry.isDirectory) "folder" else content
            }
        }
        assertEquals(listOf("Größe/" to "folder", "Größe/a.txt" to "Hallo", "leer" to ""), found)
        archive.delete()
    }

    @Test
    fun addressesAreReadBack() {
        assertEquals("Baden bei Wien & Größe+", URLDecoder.decode(URLEncoder.encode("Baden bei Wien & Größe+", "UTF-8"), "UTF-8"))
    }
}
