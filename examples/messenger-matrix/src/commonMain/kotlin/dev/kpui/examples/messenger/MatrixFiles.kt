package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.MatrixClient
import de.connect2x.trixnity.client.media
import de.connect2x.trixnity.client.room.message.MessageBuilder
import de.connect2x.trixnity.client.room.message.audio
import de.connect2x.trixnity.client.room.message.file
import de.connect2x.trixnity.client.room.message.image
import de.connect2x.trixnity.client.room.message.video
import de.connect2x.trixnity.client.store.ServerDataStore
import de.connect2x.trixnity.clientserverapi.model.media.Media
import de.connect2x.trixnity.core.model.events.m.room.EncryptedFile
import de.connect2x.trixnity.core.model.events.m.room.FileInfo
import de.connect2x.trixnity.core.model.events.m.room.ImageInfo
import de.connect2x.trixnity.core.model.events.m.room.RoomMessageEventContent.FileBased
import de.connect2x.trixnity.core.model.events.m.room.ThumbnailInfo
import de.connect2x.trixnity.core.model.events.m.room.VideoInfo
import de.connect2x.trixnity.utils.toByteArray
import de.connect2x.trixnity.utils.toByteArrayFlow
import dev.kpui.Image
import dev.kpui.PickedFile
import dev.kpui.examples.apps.chat.ChatFile
import dev.kpui.examples.apps.chat.ChatProblem
import dev.kpui.examples.apps.chat.ReadyFile
import dev.kpui.examples.apps.chat.Voice
import dev.kpui.examples.apps.files.formatSize
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The pictures and files in the messages of [client]'s user. In an encrypted room Trixnity encrypts each with a key that is in its message. */
internal class MatrixFiles(private val client: MatrixClient) {
    /** See [dev.kpui.examples.apps.chat.ChatBackend.prepare]. */
    suspend fun prepare(file: PickedFile, original: Boolean): ReadyFile = withContext(Dispatchers.Default) {
        file.size?.let { fits(file.name, it, original) }
        val bytes = read(file)
        val type = pictureType(bytes) ?: file.type ?: ChatFile.typeOf(file.name)
        // What goes as it is comes out as a file too, with its name and with nothing decided about it.
        val kind = if (original) ChatFile.Kind.Other else ChatFile.kindOf(type)
        if (kind != ChatFile.Kind.Picture) {
            fits(file.name, bytes.size.toLong(), original = true)
            // Other kinds come from programs, not from cameras.
            if (kind == ChatFile.Kind.Video && isMp4(bytes) && !forgetOrigin(bytes)) {
                throw ChatProblem("${file.name} may say where it was taken, and that can't be taken out. You can still send it as a file.")
            }
            // Made of what goes, after the place was taken out of it.
            val still = if (kind == ChatFile.Kind.Video) videoStill(bytes) else null
            val about = ChatFile(file.name, kind, type, bytes.size.toLong())
            return@withContext if (still == null) ReadyFile(about, bytes)
            else ReadyFile(about.copy(width = sideOf(still.width), height = sideOf(still.height), still = true, millis = still.millis.coerceAtLeast(0)), bytes, small(still.image))
        }
        val picture = readPicture(bytes, SIDE, SIDE) ?: throw ChatProblem("${file.name} can't be shown here. Send it as a file.")
        // One that moves would stand still. No camera makes them, so none says where it was.
        val sent = if (moves(bytes)) Encoded(bytes, type!!, picture.width, picture.height) else writePicture(picture, SIDE, exact = type == "image/png")
        fits(file.name, sent.bytes.size.toLong(), original = true)
        val name = if (sent.type == type) file.name else file.name.substringBeforeLast('.') + if (sent.type == "image/png") ".png" else ".jpg"
        ReadyFile(ChatFile(name, kind, sent.type, sent.bytes.size.toLong(), sent.width, sent.height), sent.bytes, small(picture))
    }

    private suspend fun small(picture: Image): ReadyFile.Small {
        val small = writePicture(picture, SMALL_SIDE, exact = false)
        return ReadyFile.Small(small.type, small.bytes, readPicture(small.bytes, SMALL_SIDE, SMALL_SIDE) ?: picture)
    }

    /**
     * Puts the picture in [file] on the server, to stand beside a name, and returns its address.
     * Such pictures are not encrypted: the server gives them to everybody who asks for them.
     */
    suspend fun uploadFace(file: PickedFile): String = withContext(Dispatchers.Default) {
        file.size?.let { fits(file.name, it, original = false) }
        val picture = readPicture(read(file), FACE_SIDE, FACE_SIDE) ?: throw ChatProblem("${file.name} can't be shown here. Choose another picture.")
        val face = writePicture(picture, FACE_SIDE, exact = false)
        val media = Media(ByteReadChannel(face.bytes), face.bytes.size.toLong(), ContentType.parse(face.type), ContentDisposition.Attachment)
        client.api.media.upload(media).getOrThrow().contentUri
    }

    /** The picture at [address], made [side] pixels wide and high by the server that has it. */
    suspend fun face(address: String, side: Int): Image? = withContext(Dispatchers.Default) {
        val asked = if (side <= FACE_SMALL) FACE_SMALL else FACE_SIDE
        // Not every server makes small ones, and not of every picture.
        val media = client.media.getThumbnail(address, asked.toLong(), asked.toLong(), MOST_SMALL).getOrNull() ?: client.media.getMedia(address, MOST_SMALL).getOrThrow()
        media.toByteArray(MOST_SMALL)?.let { readPicture(it, side, side) }
    }

    private suspend fun read(file: PickedFile): ByteArray = try {
        file.read()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw ChatProblem("${file.name} can't be read.")
    }

    // A photo is judged once it is smaller.
    private suspend fun fits(name: String, size: Long, original: Boolean) {
        val server = client.di.get<ServerDataStore>().getServerData().mediaConfig.maxUploadSize
        val most = if (original && server != null) minOf(server, MOST) else MOST
        if (size > most) throw ChatProblem("$name is too large. Files can have up to ${formatSize(most)} here.")
    }

    /** Puts [file] into a message, with [words] about it. In a voice message it is what was said. */
    suspend fun MessageBuilder.put(file: ReadyFile, words: String, voice: Voice? = null) {
        val about = file.about
        val body = words.ifEmpty { about.name }
        val type = about.type?.let { runCatching { ContentType.parse(it) }.getOrNull() }
        val content = file.bytes.toByteArrayFlow()
        val size = file.bytes.size.toLong()
        val small = file.small
        when (about.kind) {
            ChatFile.Kind.Picture -> image(
                body, content, fileName = about.name, type = type, size = size, height = about.height, width = about.width,
                thumbnail = small?.bytes?.toByteArrayFlow(), thumbnailInfo = small?.let { ThumbnailInfo(width = it.image.width, height = it.image.height, mimeType = it.type, size = it.bytes.size.toLong()) },
            )
            ChatFile.Kind.Video -> video(
                body, content, fileName = about.name, type = type, size = size, height = about.height.takeIf { it > 0 }, width = about.width.takeIf { it > 0 }, duration = about.millis.takeIf { it > 0 },
                thumbnail = small?.bytes?.toByteArrayFlow(), thumbnailInfo = small?.let { ThumbnailInfo(width = it.image.width, height = it.image.height, mimeType = it.type, size = it.bytes.size.toLong()) },
            )
            ChatFile.Kind.Sound -> audio(body, content, fileName = about.name, type = type, size = size, formattedBody = voice?.packed(), duration = voice?.millis)
            ChatFile.Kind.Other -> file(body, content, fileName = about.name, type = type, size = size)
        }
    }

    /** What is in the file of [content]. */
    suspend fun bytes(content: FileBased): ByteArray = withContext(Dispatchers.Default) {
        val size = content.info?.size
        if (size != null && size > MOST) throw ChatProblem("This file is too large to be opened here.")
        load(content.file, content.url, MOST) ?: throw ChatProblem("There is nothing in this message.")
    }

    /** The picture of [content], or the small one that came along with it. */
    suspend fun picture(content: FileBased, whole: Boolean, width: Int, height: Int): Image? = withContext(Dispatchers.Default) {
        // A video has no other picture than the small one that came along.
        if (content !is FileBased.Image) return@withContext smallBytes(content)?.let { readPicture(it, width, height) }
        val bytes = (if (whole) null else smallBytes(content))
            // Without a small one, only what doesn't take long comes without being asked for.
            ?: if (whole || (content.info?.size ?: 0) <= MOST_UNASKED) bytes(content) else return@withContext null
        // Coming closer would ask for a larger one at every step.
        if (whole) readPicture(bytes, maxOf(width, WHOLE_SIDE), maxOf(height, WHOLE_SIDE)) else readPicture(bytes, width, height)
    }

    /** The file of [content], to go into another chat. */
    suspend fun again(content: FileBased): ReadyFile = withContext(Dispatchers.Default) {
        val bytes = bytes(content)
        val about = about(content).copy(size = bytes.size.toLong())
        val small = when {
            about.kind == ChatFile.Kind.Picture -> readPicture(bytes, SMALL_SIDE, SMALL_SIDE)?.let { small(it) }
            // Written anew: whoever made it may have left more in it than the picture.
            about.still -> smallBytes(content)?.let { readPicture(it, SMALL_SIDE, SMALL_SIDE) }?.let { small(it) }
            else -> null
        }
        ReadyFile(if (small == null) about.copy(still = false) else about, bytes, small)
    }

    private suspend fun smallBytes(content: FileBased): ByteArray? {
        val (file, url) = when (val info = content.info) {
            is ImageInfo -> info.thumbnailFile to info.thumbnailUrl
            is VideoInfo -> info.thumbnailFile to info.thumbnailUrl
            is FileInfo -> info.thumbnailFile to info.thumbnailUrl
            else -> return null
        }
        return load(file, url, MOST_SMALL)
    }

    private suspend fun load(file: EncryptedFile?, url: String?, most: Long): ByteArray? {
        val media = when {
            file != null -> client.media.getEncryptedMedia(file, most)
            url != null -> client.media.getMedia(url, most)
            else -> return null
        }.getOrThrow()
        return media.toByteArray(most) ?: throw ChatProblem("This file is too large to be opened here.")
    }

    companion object {
        /** The longest side of a picture that is sent, and of the small one beside it. */
        const val SIDE = 2048
        const val SMALL_SIDE = 800

        /** The side of a picture that stands beside a name, and of the one a list needs. */
        const val FACE_SIDE = 640
        private const val FACE_SMALL = 192

        /** At least this large a picture is opened for a look at it. */
        private const val WHOLE_SIDE = 2500

        /** Files are held in memory whole, which a phone has only so much of. */
        private const val MOST = 100_000_000L
        private const val MOST_SMALL = 5_000_000L
        private const val MOST_UNASKED = 10_000_000L

        /** No video is longer than a week, whatever its message says. */
        private const val MOST_MILLIS = 7 * 86_400_000L

        /** What [content] says of its file. */
        fun about(content: FileBased): ChatFile {
            val info = content.info
            val picture = info as? ImageInfo
            val type = info?.mimeType
            val kind = when (content) {
                // A drawing in SVG calls itself a picture too, and nobody here can show it.
                is FileBased.Image -> if (type == null) ChatFile.Kind.Picture else ChatFile.kindOf(type)
                is FileBased.Video -> ChatFile.Kind.Video
                is FileBased.Audio -> ChatFile.Kind.Sound
                else -> ChatFile.Kind.Other
            }
            val video = (info as? VideoInfo)?.takeIf { kind == ChatFile.Kind.Video }
            return ChatFile(
                nameOf(content.fileName ?: content.body, kind), kind, type, info?.size?.takeIf { it >= 0 }, sideOf(picture?.width ?: video?.width), sideOf(picture?.height ?: video?.height),
                still = video != null && (video.thumbnailFile != null || video.thumbnailUrl != null), millis = video?.duration?.takeIf { it in 1..MOST_MILLIS } ?: 0,
            )
        }

        private fun sideOf(said: Int?): Int = said?.takeIf { it in 1..100_000 } ?: 0

        /** [said] as the name of a file. Others choose it: no folders, and no signs that turn it around so that it ends otherwise. */
        fun nameOf(said: String, kind: ChatFile.Kind): String =
            said.substringAfterLast('/').substringAfterLast('\\').filter { it >= ' ' && it != '\u007F' && it !in '\u202A'..'\u202E' && it !in '\u2066'..'\u2069' && it != '\u200E' && it != '\u200F' }
                .trim { it == ' ' || it == '.' }.let { if (it.length <= 120) it else it.take(100) + it.takeLast(20) }.ifEmpty { kind.label }

        /** The words beside a file; without any the message repeats its name. */
        fun words(content: FileBased): String = if (content.fileName == null || content.fileName == content.body) "" else content.body
    }
}
