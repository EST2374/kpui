package dev.kpui.examples.apps.camera

/**
 * The small picture the camera puts into its answer when the asking app named no place for the
 * photo (Android's `ACTION_IMAGE_CAPTURE` without `EXTRA_OUTPUT`).
 *
 * It travels inside the answer itself, and Android carries about a megabyte between two apps
 * at a time: an answer that is larger is dropped, and the asking app waits for good. A photo
 * divided by a fixed number is too large as soon as the sensor has more pixels (a phone's 12
 * megapixels by 8 are 750 KB), so the divisor follows the photo.
 */
object CaptureAnswer {
    /** The most pixels of the small picture, as Android's own camera answers: 200 KB at four bytes each. */
    const val MOST_PIXELS = 50 * 1024

    /**
     * By how much to divide the sides of a photo of [width] by [height] pixels: the smallest
     * power of two (what Android's decoder takes) that leaves at most [MOST_PIXELS].
     */
    fun divisor(width: Int, height: Int): Int {
        var divisor = 1
        // As the decoder rounds: down, but never to nothing.
        while (maxOf(1L, (width / divisor).toLong()) * maxOf(1L, (height / divisor).toLong()) > MOST_PIXELS) divisor *= 2
        return divisor
    }
}
