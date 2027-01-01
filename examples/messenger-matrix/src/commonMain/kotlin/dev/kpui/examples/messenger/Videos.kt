package dev.kpui.examples.messenger

import dev.kpui.Image

/** What a video shows near its start, and what it says of itself: how large it plays, turned as it was held, and for how long. */
internal class VideoStill(val image: Image, val width: Int, val height: Int, val millis: Long)

/**
 * A picture out of the video in [bytes], for the chats it goes to. `null` where this device can't
 * look into it: the video goes without one then, as a file with a name.
 */
internal expect suspend fun videoStill(bytes: ByteArray): VideoStill?

/** Whether [bytes] begin as a Matroska or WebM file does. */
internal fun isMatroska(bytes: ByteArray): Boolean =
    bytes.size > 4 && bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() && bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()

/** Where in a video its picture is taken: the very first one is often black. */
internal const val STILL_AT_MILLIS = 1_000L
