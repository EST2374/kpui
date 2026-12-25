package dev.kpui.examples.apps

import dev.kpui.examples.apps.gallery.PhotoHead
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a photo's file says about itself, read by the apps where no system does it. */
class PhotoHeadTest {
    private fun picture(width: Int, height: Int, format: EncodedImageFormat = EncodedImageFormat.JPEG): ByteArray =
        Surface.makeRasterN32Premul(width, height).makeImageSnapshot().encodeToData(format)!!.bytes

    /** [this] JPEG file with [part] as its first. */
    private fun ByteArray.with(part: ByteArray) = copyOf(2) + part + copyOfRange(2, size)

    private fun clock(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int) =
        LocalDateTime.of(year, month, day, hour, minute, second).toInstant(ZoneOffset.UTC).toEpochMilli()

    // A tag's value: a text, whole numbers of 16 bits (Short) or 32 (Int), or fractions (Pair).
    private class Tiff(val little: Boolean) {
        val out = ArrayList<Byte>()
        fun short(value: Int) { val b = listOf((value shr 8).toByte(), value.toByte()); out += if (little) b.reversed() else b }
        fun int(value: Int) { if (little) { short(value and 0xffff); short(value ushr 16) } else { short(value ushr 16); short(value and 0xffff) } }

        fun data(value: Any): Triple<Int, Int, Tiff> = Tiff(little).let { t ->
            when (value) {
                is String -> { value.encodeToByteArray().forEach { b -> t.out += b }; t.out += 0; Triple(2, value.length + 1, t) }
                is Short -> { t.short(value.toInt()); Triple(3, 1, t) }
                is Int -> { t.int(value); Triple(4, 1, t) }
                else -> { val all = value as List<*>; all.forEach { it as Pair<*, *>; t.int(it.first as Int); t.int(it.second as Int) }; Triple(5, all.size, t) }
            }
        }

        /** Writes [tags] as a folder here, with what does not fit into an entry behind it. */
        fun folder(tags: List<Pair<Int, Any>>, next: Int = 0) {
            val behind = Tiff(little)
            val start = out.size + 2 + 12 * tags.size + 4
            short(tags.size)
            for ((tag, value) in tags) {
                val (type, count, data) = data(value)
                short(tag); short(type); int(count)
                if (data.out.size <= 4) { out += data.out; repeat(4 - data.out.size) { out += 0 } }
                else { int(start + behind.out.size); behind.out += data.out }
            }
            int(next)
            out += behind.out
        }
    }

    private fun exif(little: Boolean, main: List<Pair<Int, Any>>, photo: List<Pair<Int, Any>>, place: List<Pair<Int, Any>> = emptyList()): ByteArray {
        fun sized(tags: List<Pair<Int, Any>>) = Tiff(little).apply { folder(tags) }.out.size
        val start = 8 + sized(main + listOf(0x8769 to 0, 0x8825 to 0))
        val tiff = Tiff(little)
        tiff.short(if (little) 0x4949 else 0x4D4D); tiff.short(42); tiff.int(8)
        // The small picture a camera puts in: here only a place that leads out of the file.
        tiff.folder(main + listOf(0x8769 to start, 0x8825 to start + sized(photo)), next = 60_000)
        tiff.folder(photo)
        tiff.folder(place)
        val size = 2 + 6 + tiff.out.size
        return byteArrayOf(-1, 0xE1.toByte(), (size shr 8).toByte(), size.toByte()) + "Exif\u0000\u0000".encodeToByteArray() + tiff.out.toByteArray()
    }

    private val camera = listOf(0x010F to "samsung", 0x0110 to "SM-S928B", 0x0112 to 6.toShort())
    private val shot = listOf(
        0x829A to listOf(1 to 120), 0x829D to listOf(17 to 10), 0x8827 to 50.toShort(), 0x9003 to "2026:12:06 10:15:12", 0x9011 to "+01:00",
        0x920A to listOf(63 to 10), 0xA002 to 4000, 0xA003 to 3000,
    )
    private val vienna = listOf(1 to "N", 2 to listOf(48 to 1, 12 to 1, 2952 to 100), 3 to "E", 4 to listOf(16 to 1, 22 to 1, 2568 to 100))

    @Test
    fun aCamerasPhotoSaysWhenWhereAndHow() {
        for (little in listOf(true, false)) {
            val head = PhotoHead.of(picture(40, 30).with(exif(little, camera, shot, vienna)))
            assertEquals(clock(2026, 12, 6, 10, 15, 12), head.takenByClock)
            assertEquals(60, head.clockOffset)
            assertEquals("samsung SM-S928B", head.info.camera)
            assertEquals("f/1.7 · 1/120 s · ISO 50 · 6.3 mm", head.info.exposure)
            assertEquals(48.2082, head.info.latitude!!, 1e-6)
            assertEquals(16.37380, head.info.longitude!!, 1e-6)
            assertEquals(30 to 40, head.width to head.height, "lying in the file, shown upright")
        }
    }

    @Test
    fun whatAPhotoDoesNotSayIsLeftOut() {
        val plain = PhotoHead.of(picture(40, 30))
        assertEquals(40 to 30, plain.width to plain.height)
        assertNull(plain.takenByClock)
        assertEquals("", plain.info.camera)
        assertNull(plain.info.latitude)
        val png = PhotoHead.of(picture(41, 31, EncodedImageFormat.PNG))
        assertEquals(41 to 31, png.width to png.height)
        assertEquals(0, PhotoHead.of("no picture at all".encodeToByteArray()).width)
        assertEquals(0, PhotoHead.of(ByteArray(0)).width)

        // A phone without a fix, and a clock that was never set.
        val nowhere = listOf(1 to "N", 2 to listOf(0 to 1, 0 to 1, 0 to 1), 3 to "E", 4 to listOf(0 to 1, 0 to 1, 0 to 1))
        val unset = PhotoHead.of(picture(4, 3).with(exif(true, emptyList(), listOf(0x9003 to "0000:00:00 00:00:00", 0x829D to listOf(0 to 0)), nowhere)))
        assertNull(unset.info.latitude)
        assertNull(unset.takenByClock)
        assertEquals("", unset.info.exposure)
        val whole = PhotoHead.of(picture(4, 3).with(exif(true, emptyList(), listOf(0x829D to 8, 0x829A to listOf(1 to 60)))))
        assertEquals("1/60 s", whole.info.exposure, "an aperture that is no fraction, as some programs write it")
        val south = listOf(1 to "S", 2 to listOf(33 to 1, 30 to 1, 0 to 1), 3 to "W", 4 to listOf(70 to 1, 0 to 1, 0 to 1))
        val chile = PhotoHead.of(picture(4, 3).with(exif(false, emptyList(), emptyList(), south))).info
        assertEquals(-33.5 to -70.0, chile.latitude to chile.longitude)
    }

    @Test
    fun aDamagedFileDoesNoHarm() {
        val whole = picture(40, 30).with(exif(true, camera, shot, vienna))
        for (length in 0..minOf(whole.size, 700)) PhotoHead.of(whole.copyOf(length))
        val random = Random(1)
        repeat(20_000) {
            val broken = whole.copyOf()
            repeat(1 + random.nextInt(6)) { broken[random.nextInt(600)] = random.nextInt().toByte() }
            PhotoHead.of(broken)
            PhotoHead.exifFor(broken, 0, 10, 10)
        }
    }

    @Test
    fun anEditedCopyKeepsWhatThePhotoSaid() {
        for (little in listOf(true, false)) {
            val original = picture(40, 30).with(exif(little, camera, shot, vienna))
            val before = original.copyOf()
            val copy = PhotoHead.of(picture(20, 10).with(PhotoHead.exifFor(original, 0, 20, 10)))
            assertContentEquals(before, original)
            assertEquals(clock(2026, 12, 6, 10, 15, 12), copy.takenByClock)
            assertEquals("samsung SM-S928B", copy.info.camera)
            assertNotNull(copy.info.latitude)
            assertEquals(20 to 10, copy.width to copy.height, "upright now, so not turned again")
        }
    }

    @Test
    fun aCopyOfAPhotoWithoutATimeGetsOne() {
        val times = listOf(clock(2026, 12, 6, 10, 15, 12), clock(2024, 2, 29, 23, 59, 59), clock(2000, 1, 1, 0, 0, 0), clock(1999, 12, 31, 12, 0, 1), clock(1968, 3, 1, 5, 6, 7))
        for (time in times) for (original in listOf(null, picture(40, 30), picture(40, 30).with(exif(true, camera, emptyList())))) {
            val bytes = picture(20, 10).with(PhotoHead.exifFor(original, time, 20, 10))
            assertEquals(time, PhotoHead.of(bytes).takenByClock)
            assertTrue(org.jetbrains.skia.Image.makeFromEncoded(bytes).width == 20, "still a picture")
        }
    }
}
