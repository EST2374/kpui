package dev.kpui.examples.apps.chat

import dev.kpui.Image
import dev.kpui.ImageRequest
import dev.kpui.examples.apps.files.formatSize

/** A file in a message, as far as the message says. What is in it comes from [ChatBackend.file]. */
data class ChatFile(
    val name: String,
    val kind: Kind,
    /** Its MIME type, where that is known. */
    val type: String? = null,
    /** How large it is, in bytes. */
    val size: Long? = null,
    /** How large a [Kind.Picture] is, or what a [Kind.Video] shows, in pixels; 0 where nobody said. */
    val width: Int = 0,
    val height: Int = 0,
    /** Whether a picture of a [Kind.Video] came along with it, which [ChatBackend.picture] has. */
    val still: Boolean = false,
    /** How long a [Kind.Video] plays, in milliseconds; 0 where nobody said. */
    val millis: Long = 0,
) {
    enum class Kind(val label: String) { Picture("Picture"), Video("Video"), Sound("Sound"), Other("File") }

    /** What it is and how large: "Video, 12 MB". */
    val details: String get() = if (size == null) kind.label else "${kind.label}, ${formatSize(size)}"

    companion object {
        /** What a file of [type] is to a chat. Not every picture can be shown: a drawing in SVG is a file like others. */
        fun kindOf(type: String?): Kind {
            val low = type?.lowercase() ?: return Kind.Other
            return when {
                low in PICTURES -> Kind.Picture
                low.startsWith("video/") -> Kind.Video
                low.startsWith("audio/") -> Kind.Sound
                else -> Kind.Other
            }
        }

        /** The type of a file called [name], for a platform that did not say. */
        fun typeOf(name: String): String? = TYPES[name.substringAfterLast('.', "").lowercase()]

        private val PICTURES = setOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/heic", "image/heif", "image/avif", "image/bmp")
        private val TYPES = mapOf(
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "webp" to "image/webp", "gif" to "image/gif", "heic" to "image/heic",
            "mp4" to "video/mp4", "webm" to "video/webm", "mov" to "video/quicktime", "mkv" to "video/x-matroska",
            "mp3" to "audio/mpeg", "ogg" to "audio/ogg", "opus" to "audio/ogg", "m4a" to "audio/mp4", "wav" to "audio/wav", "flac" to "audio/flac",
            "pdf" to "application/pdf", "txt" to "text/plain", "zip" to "application/zip",
        )
    }
}

/** A file as it goes into a chat; [ChatBackend.prepare] makes one. */
class ReadyFile(
    val about: ChatFile,
    val bytes: ByteArray,
    /** The picture small, for the chats it goes to and for the user before it is sent. */
    val small: Small? = null,
) {
    class Small(val type: String, val bytes: ByteArray, val image: Image)
}

/** The [picture] of a person or a group. [missing] hears when it can't be had. */
class FacePicture internal constructor(private val backend: ChatBackend, private val picture: String, private val missing: (Any) -> Unit) : ImageRequest() {
    override val key: Key = Key(picture)

    override suspend fun load(width: Int, height: Int): Image? {
        val image = try {
            backend.face(picture, maxOf(width, height))
        } catch (_: ChatProblem) {
            null
        }
        if (image == null) missing(key)
        return image
    }

    data class Key(val picture: String)
}

/** The picture of a [message]: small as in its bubble, or [whole]. [missing] hears when it can't be had. */
class ChatPicture internal constructor(
    private val backend: ChatBackend, private val chatId: String, private val message: String, private val whole: Boolean, private val missing: (Any) -> Unit,
) : ImageRequest() {
    override val key: Key = Key(message, whole)

    override suspend fun load(width: Int, height: Int): Image? {
        val image = try {
            backend.picture(chatId, message, whole, width, height)
        } catch (_: ChatProblem) {
            null
        }
        if (image == null) missing(key)
        return image
    }

    data class Key(val message: String, val whole: Boolean)
}
