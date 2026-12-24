package java.util

import kotlin.io.encoding.Base64 as KotlinBase64

/** Java's Base64 as the apps use it: written in one line, and read from lines of any length, with or without the `=` at the end. */
object Base64 {
    class Encoder internal constructor() {
        fun encodeToString(bytes: ByteArray): String = KotlinBase64.encode(bytes)
    }

    class Decoder internal constructor() {
        fun decode(text: String): ByteArray = KotlinBase64.Mime.withPadding(KotlinBase64.PaddingOption.PRESENT_OPTIONAL).decode(text)
    }

    fun getEncoder() = Encoder()

    fun getMimeDecoder() = Decoder()
}
