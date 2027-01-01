package dev.kpui.examples.messenger

import org.jetbrains.skia.Bitmap
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Image as SkImage

/** The picture of a video on the desktop, which `ffmpeg` makes. Where there is none, only what holds without it is checked. */
class VideoStillTest {
    private val program = VideoTool.program

    @AfterTest
    fun back() {
        VideoTool.program = program
    }

    @Test
    fun aVideoShowsWhatIsInItNearItsStart() = runBlocking<Unit> {
        // Red for the first second and a half, then blue.
        val film = filmed("-f", "lavfi", "-i", "color=red:s=320x240:d=1.5:r=10", "-f", "lavfi", "-i", "color=blue:s=320x240:d=1.5:r=10", "-filter_complex", "concat=n=2", "-c:v", "mpeg4", "-g", "5", "film.mp4") ?: return@runBlocking
        val still = assertNotNull(videoStill(film))
        assertEquals(listOf(320, 240), listOf(still.width, still.height))
        assertEquals(3_000, still.millis)
        assertEquals(listOf(320, 240), listOf(still.image.width, still.image.height))
        val (red, _, blue) = still.image.middle()
        assertTrue(red > 200 && blue < 60, "red at one second, not $red and $blue")
    }

    @Test
    fun aVideoIsShownAsItWasHeld() = runBlocking<Unit> {
        // Phones write what the camera saw and how to turn it.
        val film = filmed("-f", "lavfi", "-i", "testsrc=s=1920x1080:d=2:r=5", "-c:v", "mpeg4", "lying.mp4", then = listOf("-display_rotation", "90", "-i", "lying.mp4", "-c", "copy", "upright.mp4")) ?: return@runBlocking
        val still = assertNotNull(videoStill(film))
        assertEquals(listOf(1080, 1920), listOf(still.width, still.height))
        // No larger than the small one that is made of it needs.
        assertEquals(listOf(MatrixFiles.SMALL_SIDE, MatrixFiles.SMALL_SIDE * 1920 / 1080), listOf(still.image.width, still.image.height))
    }

    @Test
    fun aShortVideoShowsItsFirstPicture() = runBlocking<Unit> {
        val film = filmed("-f", "lavfi", "-i", "color=green:s=160x120:d=0.4:r=10", "-c:v", "mpeg4", "short.mp4") ?: return@runBlocking
        val still = assertNotNull(videoStill(film))
        assertEquals(400, still.millis)
        val (red, green, _) = still.image.middle()
        assertTrue(green > 100 && red < 60)
    }

    @Test
    fun otherKindsOfVideo() = runBlocking<Unit> {
        val film = filmed("-f", "lavfi", "-i", "testsrc=s=200x100:d=2:r=5", "-c:v", "mpeg4", "film.mkv") ?: return@runBlocking
        assertEquals(listOf(200, 100, 2_000), assertNotNull(videoStill(film)).let { listOf(it.width, it.height, it.millis.toInt()) })
        // One whose table of contents is at its end, as cameras write them.
        val late = assertNotNull(filmed("-f", "lavfi", "-i", "testsrc=s=200x100:d=2:r=5", "-c:v", "mpeg4", "-movflags", "-faststart", "late.mov"))
        assertEquals(listOf(200, 100), assertNotNull(videoStill(late)).let { listOf(it.width, it.height) })
    }

    @Test
    fun whatIsNoVideoIsNotLookedInto() = runBlocking<Unit> {
        // Lists of files and addresses, which ffmpeg would follow if it were asked what they are.
        val list = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:10.0,\nfile:///etc/hostname\n#EXT-X-ENDLIST\n".toByteArray()
        assertNull(videoStill(list))
        assertNull(videoStill("ffconcat version 1.0\nfile /etc/hostname\n".toByteArray()))
        assertNull(videoStill(ByteArray(0)))
        assertNull(videoStill(Random(1).nextBytes(10_000)))
        // What only looks like a video from outside.
        assertNull(videoStill(aVideo(Random(2).nextBytes(5_000), Random(3).nextBytes(500))))
        val cut = filmed("-f", "lavfi", "-i", "testsrc=s=200x100:d=2:r=5", "-c:v", "mpeg4", "-movflags", "-faststart", "cut.mp4") ?: return@runBlocking
        assertNull(videoStill(cut.copyOf(cut.size / 3)))
        assertEquals(emptyList(), leftBehind())
    }

    @Test
    fun withoutFfmpegAVideoHasNoPicture() = runBlocking<Unit> {
        val film = filmed("-f", "lavfi", "-i", "testsrc=s=200x100:d=2:r=5", "-c:v", "mpeg4", "film.mp4")
        VideoTool.program = null
        assertNull(videoStill(film ?: aVideo(Random(2).nextBytes(5_000), Random(3).nextBytes(500))))
        VideoTool.program = "/nowhere/ffmpeg"
        assertNull(videoStill(film ?: return@runBlocking))
        assertEquals(emptyList(), leftBehind())
    }

    // The folders in which pictures were made: none stays.
    private fun leftBehind(): List<String> = File(System.getProperty("java.io.tmpdir")).list().orEmpty().filter { it.startsWith("kpui-video") }

    // The colour in the middle of a picture.
    private fun dev.kpui.Image.middle(): List<Int> {
        val bitmap = Bitmap.makeFromImage(platformImage as SkImage)
        val color = bitmap.getColor(width / 2, height / 2)
        return listOf(color shr 16 and 0xFF, color shr 8 and 0xFF, color and 0xFF)
    }
}

/** A video that ffmpeg makes of [arguments], and [then] of what that made; the last word is its name. `null` where there is no ffmpeg. */
internal fun filmed(vararg arguments: String, then: List<String>? = null): ByteArray? {
    val folder = File.createTempFile("film", "").apply { delete(); mkdirs() }
    try {
        for (asked in listOfNotNull(arguments.toList(), then)) {
            val process = try {
                ProcessBuilder(listOf("ffmpeg", "-v", "error", "-y") + asked).directory(folder).redirectErrorStream(true).start()
            } catch (_: IOException) {
                return null
            }
            val said = process.inputStream.readBytes().decodeToString()
            assertTrue(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0, said)
        }
        return File(folder, (then ?: arguments.toList()).last()).readBytes()
    } finally {
        folder.deleteRecursively()
    }
}
