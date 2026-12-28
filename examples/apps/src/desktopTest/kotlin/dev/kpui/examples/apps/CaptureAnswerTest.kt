package dev.kpui.examples.apps

import dev.kpui.examples.apps.camera.CaptureAnswer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The small picture in the camera's answer to an app that named no place for the photo. */
class CaptureAnswerTest {
    @Test
    fun theSmallPictureFitsIntoTheAnswerWhateverTheSensor() {
        // What phones take: 12, 50 and 200 megapixels, upright too, a panorama, and a front camera of old.
        val photos = listOf(4000 to 3000, 3000 to 4000, 8160 to 6120, 16320 to 12240, 12000 to 1800, 640 to 480)
        for ((width, height) in photos) {
            val divisor = CaptureAnswer.divisor(width, height)
            val pixels = (width / divisor) * (height / divisor)
            // Four bytes a pixel: 200 KB, where Android drops an answer near a megabyte.
            assertTrue(pixels * 4 <= 205 * 1024, "$width x $height by $divisor are $pixels pixels")
            // And not smaller than it has to be.
            assertTrue(divisor == 1 || (width / (divisor / 2)) * (height / (divisor / 2)) > CaptureAnswer.MOST_PIXELS, "$width x $height by $divisor")
            assertEquals(1, Integer.bitCount(divisor), "a power of two")
        }
        // The S24's photo, which did not arrive divided by 8 (782 KB).
        assertEquals(16, CaptureAnswer.divisor(4000, 3000))
        assertEquals(1, CaptureAnswer.divisor(200, 150))
        assertEquals(1, CaptureAnswer.divisor(0, 0))
        // A picture that is one pixel high ends too.
        assertEquals(64, CaptureAnswer.divisor(3_000_000, 1))
    }
}
