package dev.kpui.examples.apps

import dev.kpui.examples.apps.files.DiskFiles
import dev.kpui.examples.apps.zip.ZipDamagedException
import dev.kpui.examples.apps.zip.ZipListed
import dev.kpui.examples.apps.zip.ZipWriter
import dev.kpui.examples.apps.zip.startsAsZip
import dev.kpui.examples.apps.zip.unpack
import dev.kpui.examples.apps.zip.zipEnd
import dev.kpui.examples.apps.zip.zipListed
import dev.kpui.examples.platform.JavaFolder
import dev.kpui.examples.platform.OpenFile
import dev.kpui.examples.platform.utcZone
import dev.kpui.examples.platform.zoneNamed
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * The zip files of the programs for Linux (`examples/apps-native/src/zip`), which pack and unpack
 * without Java, against Java's own: each reads here what the other has written.
 */
class ZipTest {
    private val folder = File("build/tmp/zip-test-${System.nanoTime()}").apply { mkdirs() }
    private val vienna = zoneNamed("Europe/Vienna")
    private val noon = SampleDates.DEC_6_2026_NOON

    // What packs well, what does not at all, nothing, and more than is read at a time.
    private val contents = linkedMapOf(
        "Reise/Grüße aus Wien.txt" to "Grüße aus Wien\n".repeat(400).toByteArray(),
        "Reise/日本/東京.bin" to Random(7).nextBytes(200_000),
        "Reise/leer" to ByteArray(0),
        "Reise/long.log" to ByteArray(1_000_000) { (it / 1000).toByte() },
    )

    @AfterTest
    fun clean() {
        folder.deleteRecursively()
    }

    private val disk = JavaFolder(folder)

    private fun file(name: String) = File(folder, name)

    private fun write(name: String, wideFrom: Long? = null, fill: ZipWriter.() -> Unit): File {
        val made = disk.create(name)
        val out = if (wideFrom == null) ZipWriter(made, vienna) else ZipWriter(made, vienna, wideFrom)
        try {
            out.fill()
            out.finish()
        } finally {
            out.close()
        }
        return file(name)
    }

    // [bytes] as a file, which says at first that it is [said] long.
    private class InMemory(private val bytes: ByteArray, said: Int = bytes.size) : OpenFile {
        override val size = said.toLong()
        override fun read(at: Long, into: ByteArray, length: Int): Int {
            val count = minOf(length, bytes.size - at.toInt())
            bytes.copyInto(into, 0, at.toInt(), at.toInt() + count)
            return count
        }
        override fun close() {}
    }

    private fun ZipWriter.add(name: String, bytes: ByteArray, modified: Long? = noon) = file(name, modified, InMemory(bytes))

    private fun ZipWriter.addAll() {
        folder("Reise", noon)
        folder("Reise/日本/", noon)
        for ((name, bytes) in contents) add(name, bytes)
    }

    private fun <T> opened(zip: File, read: (OpenFile) -> T): T = disk.open(zip.name).run { try { read(this) } finally { close() } }

    private fun listed(zip: File): List<ZipListed> = opened(zip) { zipListed(it, assertNotNull(zipEnd(it))) }

    private fun unpacked(zip: File, entry: ZipListed): ByteArray =
        ByteArrayOutputStream().also { into -> opened(zip) { unpack(it, entry) { bytes, count -> into.write(bytes, 0, count) } } }.toByteArray()

    // By the list at the zip's end and by going through it from its start, which are two readers in Java.
    private fun javaReads(zip: File) {
        val names = listOf("Reise/", "Reise/日本/") + contents.keys
        ZipFile(zip).use { java ->
            assertEquals(names, java.entries().toList().map { it.name })
            for ((name, bytes) in contents) {
                val entry = java.getEntry(name)
                assertEquals(CRC32().apply { update(bytes) }.value, entry.crc, name)
                assertEquals(noon / 1000 * 1000, entry.time, name)
                assertContentEquals(bytes, java.getInputStream(entry).readBytes(), name)
            }
        }
        ZipInputStream(zip.inputStream().buffered()).use { java ->
            for (name in names) {
                assertEquals(name, java.nextEntry.name)
                contents[name]?.let { assertContentEquals(it, java.readBytes(), name) }
            }
            assertNull(java.nextEntry)
        }
    }

    @Test
    fun javaReadsWhatIsPacked() = runBlocking {
        val zip = write("trip.zip") { addAll() }
        javaReads(zip)
        assertTrue(zip.length() < 220_000, "what can be made smaller is: ${zip.length()}")
        // The files app of the other desktops and of the phone too.
        assertEquals("trip", DiskFiles(folder, io = Dispatchers.Unconfined).extract("trip.zip"))
        for ((name, bytes) in contents) {
            assertContentEquals(bytes, file("trip/$name").readBytes(), name)
            assertEquals(noon / 1000 * 1000, file("trip/$name").lastModified(), name)
        }
        // And what wrote it.
        val entries = listed(zip)
        assertEquals(listOf("Reise/", "Reise/日本/") + contents.keys, entries.map { it.name })
        for (entry in entries) {
            assertContentEquals(contents[entry.name] ?: ByteArray(0), unpacked(zip, entry), entry.name)
            assertEquals(noon / 1000 * 1000, entry.modified(utcZone), entry.name)
        }
    }

    @Test
    fun javaReadsTheWiderNumbersOfLargeZips() {
        // Every file as if it were larger than four gigabytes.
        val zip = write("wide.zip", wideFrom = 0) { addAll() }
        javaReads(zip)
        for (entry in listed(zip)) assertContentEquals(contents[entry.name] ?: ByteArray(0), unpacked(zip, entry), entry.name)
    }

    @Test
    fun javaReadsAZipOfMoreThanFourGigabytes() {
        // The bytes in between are a hole of which nothing is on the disk.
        val zip = write("far.zip") {
            add("near.txt", "near".toByteArray())
            leave(4_400_000_000L)
            add("far.txt", "far".toByteArray())
        }
        assertTrue(zip.length() > 0xFFFF_FFFFL)
        ZipFile(zip).use { java ->
            assertEquals("near", java.getInputStream(java.getEntry("near.txt")).readBytes().decodeToString())
            assertEquals("far", java.getInputStream(java.getEntry("far.txt")).readBytes().decodeToString())
        }
        assertEquals(listOf("near", "far"), listed(zip).map { unpacked(zip, it).decodeToString() })
    }

    @Test
    fun javaReadsAZipOfMoreFilesThanItsEndCanCount() {
        val zip = write("many.zip") { for (n in 0 until 70_000) folder("$n", null) }
        ZipFile(zip).use { assertEquals(70_000, it.size()) }
        assertEquals(70_000L, opened(zip, ::zipEnd)?.entries)
        assertEquals("69999/", listed(zip).last().name)
    }

    @Test
    fun aFileThatGrewWhileItWasPackedIsRefusedWhereItsNumbersAreTooNarrow() {
        // Said to be small when its header was written, and then as long as one that needs wider numbers.
        val failure = assertFailsWith<java.io.IOException> {
            write("grown.zip", wideFrom = 1000) { file("grown.log", noon, InMemory(ByteArray(2000), said = 10)) }
        }
        assertTrue("grown.log" in failure.message!!, failure.message)
    }

    @Test
    fun whatJavaPackedIsRead() {
        val stored = "as it is".toByteArray()
        ZipOutputStream(file("java.zip").outputStream()).use { out ->
            out.setComment("PK at the end of a zip, where a comment may stand")
            out.putNextEntry(ZipEntry("Reise/"))
            for ((name, bytes) in contents) {
                out.putNextEntry(ZipEntry(name).apply { time = noon })
                out.write(bytes)
            }
            out.putNextEntry(
                ZipEntry("stored.txt").apply {
                    method = ZipEntry.STORED
                    size = stored.size.toLong()
                    crc = CRC32().apply { update(stored) }.value
                },
            )
            out.write(stored)
        }
        val zip = file("java.zip")
        val entries = listed(zip)
        assertEquals(listOf("Reise/") + contents.keys + "stored.txt", entries.map { it.name })
        for ((name, bytes) in contents) assertContentEquals(bytes, unpacked(zip, entries.first { it.name == name }), name)
        assertContentEquals(stored, unpacked(zip, entries.last()))
        // Java writes only what a clock showed, here the one of this machine.
        assertEquals(noon / 2000 * 2000, entries[1].modified(zoneNamed(java.util.TimeZone.getDefault().id)))
        assertTrue(entries.all { it.known && !it.locked })
    }

    @Test
    fun namesOfOldProgramsForWindowsAreRead() {
        val name = "Übergröße/Fähre für Ænne.txt"
        ZipOutputStream(file("old.zip").outputStream(), Charset.forName("IBM437")).use { out ->
            out.putNextEntry(ZipEntry(name))
            out.write(1)
        }
        assertEquals(name, listed(file("old.zip")).single().name)
        val upper = ByteArray(128) { (it + 128).toByte() }.toString(Charset.forName("IBM437"))
        ZipOutputStream(file("upper.zip").outputStream(), Charset.forName("IBM437")).use { it.putNextEntry(ZipEntry(upper)) }
        assertEquals(upper, listed(file("upper.zip")).single().name)
    }

    @Test
    fun timesAreKeptAsTheClockShowedThem() {
        // Before 1980 a zip's clock did not run, and its seconds count from 1970.
        val times = listOf(noon, 1_750_000_000_000L, 0L, -86_400_000L, null)
        val zip = write("times.zip") { times.forEachIndexed { n, time -> add("$n", ByteArray(0), time) } }
        assertEquals(listOf(noon / 1000 * 1000, 1_750_000_000_000L, 0L, null, null), listed(zip).map { it.modified(vienna) })
        // The same without the seconds, as programs write it that know no more: Java, by the clocks in Vienna.
        val before = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Vienna"))
            ZipOutputStream(file("clock.zip").outputStream()).use { out ->
                for ((n, time) in times.take(2).withIndex()) out.putNextEntry(ZipEntry("$n").apply { this.time = time!! })
            }
        } finally {
            java.util.TimeZone.setDefault(before)
        }
        assertEquals(times.take(2).map { it!! / 2000 * 2000 }, listed(file("clock.zip")).map { it.modified(vienna) })
    }

    @Test
    fun aZipThatIsNotWhatItSaysIsFoundOut() {
        val good = write("good.zip") { addAll() }.readBytes()
        fun changed(name: String, change: (ByteArray) -> ByteArray) = file(name).apply { writeBytes(change(good.copyOf())) }

        // Random bytes are packed as they are, so that only the check sum tells of a change among them.
        val at = good.toString(Charsets.ISO_8859_1).indexOf("東京.bin".toByteArray().toString(Charsets.ISO_8859_1)) + 100_000
        val one = changed("one.zip") { it.also { bytes -> bytes[at] = (bytes[at] + 1).toByte() } }
        val entry = listed(one).first { it.name.endsWith("東京.bin") }
        assertTrue("check sum" in assertFailsWith<ZipDamagedException> { unpacked(one, entry) }.message!!)
        // The others are as they were.
        for (other in listed(one)) if (other.name != entry.name) assertContentEquals(contents[other.name] ?: ByteArray(0), unpacked(one, other))

        // Without a piece of it, the list is not where the end says.
        assertFailsWith<ZipDamagedException> { listed(changed("hole.zip") { it.copyOfRange(0, 50_000) + it.copyOfRange(60_000, it.size) }) }
        // Cut short it has no end, but begins as a zip; a letter does neither.
        val cut = changed("cut.zip") { it.copyOf(it.size - 30) }
        assertNull(opened(cut, ::zipEnd))
        assertTrue(opened(cut, ::startsAsZip))
        for (text in listOf("", "PK", "Dear Anna, this is no zip at all")) {
            val letter = file("letter.zip").apply { writeText(text) }
            assertNull(opened(letter, ::zipEnd))
            assertFalse(opened(letter, ::startsAsZip))
        }
    }

    @Test
    fun aPasswordAndAnotherPackingAreSeenInTheList() {
        val bytes = write("plain.zip") { add("a.txt", "a".toByteArray()) }.readBytes()
        val list = bytes.toString(Charsets.ISO_8859_1).lastIndexOf("PK\u0001\u0002")
        fun with(at: Int, value: Int) = listed(file("other.zip").apply { writeBytes(bytes.copyOf().also { it[list + at] = value.toByte() }) }).single()
        assertTrue(with(8, 1).locked)
        // Twelve is bzip2.
        assertFalse(with(10, 12).known)
    }

    @Test
    fun aListThatLiesAboutItsSizeIsNoReasonToFillTheDisk() {
        // The same content, said to be one byte long: a small zip that unpacks to much more than it says.
        val bytes = write("zeros.zip") { add("zeros.bin", ByteArray(10_000_000)) }.readBytes()
        val list = bytes.toString(Charsets.ISO_8859_1).lastIndexOf("PK\u0001\u0002")
        for (n in 0 until 4) bytes[list + 24 + n] = if (n == 0) 1 else 0
        file("lies.zip").writeBytes(bytes)
        val out = ByteArrayOutputStream()
        assertFailsWith<ZipDamagedException> {
            opened(file("lies.zip")) { unpack(it, listed(file("lies.zip")).single()) { piece, count -> out.write(piece, 0, count) } }
        }
        assertTrue(out.size() < 100_000, "stopped after ${out.size()} bytes")
    }

    @Test
    fun whatPacksAtTheHighestLevelIsReadToo() {
        ZipOutputStream(file("best.zip").outputStream()).use { out ->
            out.setLevel(Deflater.BEST_COMPRESSION)
            out.putNextEntry(ZipEntry("long.log"))
            out.write(contents.getValue("Reise/long.log"))
        }
        assertContentEquals(contents.getValue("Reise/long.log"), unpacked(file("best.zip"), listed(file("best.zip")).single()))
    }
}
