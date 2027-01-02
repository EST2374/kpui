package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.clock.Alarm
import dev.kpui.examples.apps.files.DiskFiles
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Base64
import java.util.Calendar
import java.util.Formatter
import java.util.Locale
import java.util.RecentMap
import java.util.TimeZone
import java.util.zip.DataFormatException
import java.util.zip.Inflater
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
import kotlinx.coroutines.test.runTest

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
    fun aFileIsReadFromAnyPlace() {
        val file = File("/places-test")
        assertFailsWith<IOException> { RandomAccessFile(file, "r") }
        file.writeText("0123456789")
        RandomAccessFile(file, "r").use {
            assertEquals(10, it.length())
            val three = ByteArray(3)
            it.seek(4)
            it.readFully(three)
            assertEquals("456", three.decodeToString())
            it.readFully(three)
            assertEquals("789", three.decodeToString(), "it goes on behind what was read")
            assertFailsWith<EOFException> { it.readFully(three) }
            assertFailsWith<IOException> { it.setLength(3) }
        }
        assertEquals(10, file.length())
        file.delete()
    }

    /** The files app tells a zip that was cut short from one that is none at all. */
    @Test
    fun aZipThatCannotBeUnpackedSaysWhatIsWrongWithItHereToo() = runTest {
        val root = File("/zip-test")
        val disk = DiskFiles(root)
        root.mkdirs()
        ZipOutputStream(File(root, "good.zip").outputStream()).use { out ->
            for (name in listOf("a.txt", "b.txt")) {
                out.putNextEntry(ZipEntry(name))
                out.write(ByteArray(500) { 'x'.code.toByte() })
                out.closeEntry()
            }
        }
        val good = File(root, "good.zip").readBytes()
        File(root, "half.zip").writeBytes(good.copyOf(700))
        File(root, "first.zip").writeBytes(good.copyOf(30 + 5 + 500))
        File(root, "none.zip").writeText("no archive at all, only a text that is long enough")
        assertEquals("good", disk.extract("good.zip"))
        assertEquals(500, File(root, "good/b.txt").length())
        for ((name, said) in listOf("half" to "ends too early", "first" to "ends too early", "none" to "is no zip file")) {
            val message = assertFailsWith<SaidException>(name) { disk.extract("$name.zip") }.message!!
            assertTrue(said in message, message)
            assertFalse(File(root, name).exists(), "$name leaves nothing behind")
        }
        root.deleteRecursively()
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

    /** What Java writes for these. */
    @Test
    fun patternsAreFilledIn() {
        assertEquals("47.07080° N, 15.43950° E", Formatter.format("%.5f° %s, %.5f° %s", 47.0708, "N", 15.4395, "E"))
        assertEquals("-0.000000,180.000000", Formatter.format("%.6f,%.6f", -0.0000004, 179.9999995))
        assertEquals("0.3 km, 1.3 km", Formatter.format("%.1f km, %.1f km", 0.25, 1.25))
        assertEquals("12345678.01 0.00000", Formatter.format("%.2f %.5f", 12345678.005, 1e-7))
        assertEquals("07:05 0000e3 100% x", Formatter.format("%02d:%02d %06x 100%% %s", 7, 5, 0xE3, "x"))
        assertEquals("  -42|-0042", Formatter.format("%5d|%05d", -42, -42))
        assertFailsWith<IllegalStateException> { Formatter.format("%,d", 1000) }
    }

    @Test
    fun momentsAreWrittenAndReadAsJavaDoes() {
        val zone = ZoneId.of("Europe/Vienna")
        val pattern = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        fun told(millis: Long) = Instant.ofEpochMilli(millis).let { "$it ${pattern.format(it.atZone(zone))} ${it.atZone(zone).toLocalDate().toEpochDay()}" }
        assertEquals("2027-03-28T00:59:59.999Z 2027-03-28 01:59:59 20905", told(1_806_195_599_999))
        assertEquals("2027-03-28T01:00:00Z 2027-03-28 03:00:00 20905", told(1_806_195_600_000))
        assertEquals("1969-12-31T23:59:59.999Z 1970-01-01 00:59:59 0", told(-1))

        assertEquals(1_798_128_840_000, Instant.parse("2026-12-24T17:14:00+01:00").toEpochMilli())
        assertEquals(1_798_128_840_500, Instant.parse("2026-12-24T16:14:00.5Z").toEpochMilli())
        for (none in listOf("2026-12-24T16:14Z", "2026-12-24", "2026-13-24T16:14:00Z", "2026-02-30T16:14:00Z")) {
            assertFailsWith<DateTimeParseException>(none) { Instant.parse(none) }
        }

        val sunday = Instant.ofEpochMilli(1_806_195_600_000).atZone(zone).toLocalDate()
        assertEquals(1_806_111_000_000, sunday.plusDays(-1).atTime(LocalTime.of(2, 30)).atZone(zone).toInstant().toEpochMilli())
        // 2:30 is skipped that night; Java goes on as if the clock had not been set: 3:30.
        assertEquals(1_806_197_400_000, sunday.atTime(LocalTime.of(2, 30)).atZone(zone).toInstant().toEpochMilli())
        assertEquals(21_205, sunday.plusDays(300).toEpochDay())
    }

    @Test
    fun aWebServersDateIsRead() {
        val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
        assertEquals(784_111_777_000, format.parse("Sun, 06 Nov 1994 08:49:37 GMT")?.time)
        assertFailsWith<IllegalArgumentException> { format.parse("0") }
    }

    @Test
    fun accentsAreTakenFromTheirLetters() {
        val apart = Normalizer.normalize("Łódź Größe", Normalizer.Form.NFD)
        assertEquals("Ło\u0301dz\u0301 Gro\u0308ße", apart)
        assertEquals("Łódź Größe", Normalizer.normalize(apart, Normalizer.Form.NFC))
    }

    @Test
    fun aMapKeepsTheOrderOfUse() {
        val map = RecentMap<String, Int>()
        map["a"] = 1
        map["b"] = 2
        map["c"] = 3
        assertEquals(1, map["a"])
        assertEquals(2, map.put("b", 4))
        assertTrue("c" in map)
        assertNull(map["d"])
        assertEquals("{c=3, a=1, b=4}", map.toString())
    }

    /** Java's own answers: a digest of nothing, of one block, and of a text whose length needs a block more. */
    @Test
    fun digestsAndBase64AreAsJavasAre() {
        fun sha1(text: String) = MessageDigest.getInstance("SHA-1").digest(text.encodeToByteArray())
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", sha1("").toHexString())
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", sha1("abc").toHexString())
        assertEquals("84983e441c3bd26ebaae4aa1f95129e5e54670f1", sha1("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq").toHexString())
        assertEquals(-0x5666c1c9b8f97e96L, ByteBuffer.wrap(sha1("abc")).long)

        val bytes = ByteArray(100) { (it * 37).toByte() }
        val text = Base64.getEncoder().encodeToString(bytes)
        assertContentEquals(bytes, Base64.getMimeDecoder().decode(text.chunked(20).joinToString("\r\n ")))
        assertContentEquals(bytes, Base64.getMimeDecoder().decode(text.trimEnd('=')))
    }

    /**
     * A zlib stream is unpacked as Java does: streams that Java's `Deflater` wrote, one for each kind of block
     * (with codes of its own, with the fixed codes, stored as it is), and what Java says to a damaged one.
     */
    @Test
    fun anInflaterUnpacksWhatJavasDoes() {
        fun unpacked(base64: String, size: Int, damage: (ByteArray) -> ByteArray = { it }): String {
            val packed = damage(Base64.getMimeDecoder().decode(base64))
            val out = ByteArray(size)
            val inflater = Inflater()
            inflater.setInput(packed, 0, packed.size)
            // In two parts, as a caller with a small buffer asks.
            val first = inflater.inflate(out, 0, size / 2)
            val second = inflater.inflate(out, first, size - first)
            assertEquals(0, inflater.inflate(out, 0, size))
            assertTrue(inflater.finished())
            inflater.end()
            return out.decodeToString(0, first + second)
        }
        val rain = "Rain here from 14:45. ".repeat(3)
        val mixed = rain + (0 until 60).joinToString("") { ('A' + it * 7 % 26).toString() + it * it % 97 }
        assertEquals(mixed, unpacked("eNqVzDsSwQAQANCr5AQm+9/VRYSITyQiCZ2CocCM+xdcQfuK114er+R+/VyT2+f9TICnLJOk/UOztISa+8hBK5SGdOQolDcOBzojL9l2hkecEawU9yED0dzSNWArdApdMG8DOqYsuJS09l4lR6vcG+ERsfDY6K+SM8DSdad6ZJ8RrsD3OgTNXdYWrcnJaGG0NeksMpcyqNYePCes2BvV0fULtGg82A==", mixed.length))
        assertEquals(rain, unpacked("eAELSszMU8hILUpVSCvKz1UwNLEyMdVTCCJBFACy8BPJ", rain.length))
        assertEquals("No rain here until 17:00", unpacked("eAEBGADn/05vIHJhaW4gaGVyZSB1bnRpbCAxNzowMGdwB7o=", 24))
        // Its checksum does not fit, it is no such stream.
        assertFailsWith<DataFormatException> { unpacked("eAELSszMU8hILUpVSCvKz1UwNLEyMdVTCCJBFACy8BPJ", rain.length) { it.also { bytes -> bytes[bytes.size - 1]++ } } }
        assertFailsWith<DataFormatException> { unpacked("eAEBGADn/05vIHJhaW4gaGVyZSB1bnRpbCAxNzowMGdwB7o=", 24) { "No rain here until 17:00".encodeToByteArray() } }
        // Cut short, it gives what was unpacked up to there and is not finished.
        val cut = Base64.getMimeDecoder().decode("eAELSszMU8hILUpVSCvKz1UwNLEyMdVTCCJBFACy8BPJ").copyOf(12)
        val inflater = Inflater()
        inflater.setInput(cut, 0, cut.size)
        val out = ByteArray(rain.length)
        val some = inflater.inflate(out, 0, out.size)
        assertTrue(some in 1 until rain.length && rain.startsWith(out.decodeToString(0, some)), "$some")
        assertEquals(0, inflater.inflate(out, some, out.size - some))
        assertFalse(inflater.finished())
    }
}
