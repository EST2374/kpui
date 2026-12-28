package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.MediaStoreModule
import de.connect2x.trixnity.client.media.MediaStore
import de.connect2x.trixnity.client.media.PlatformMedia
import de.connect2x.trixnity.crypto.core.SecureRandom
import de.connect2x.trixnity.crypto.core.decryptAes256Ctr
import de.connect2x.trixnity.crypto.core.encryptAes256Ctr
import de.connect2x.trixnity.utils.ByteArrayFlow
import de.connect2x.trixnity.utils.toByteArray
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.buffer
import okio.use
import org.koin.dsl.module

/**
 * The pictures and files of the chats in [folder], each encrypted with [key] under a name that
 * says nothing. What waits to be sent is here too, so it survives the end of the app; the rest can
 * be had from the server again, and the oldest of it goes when all takes more than [room] bytes.
 */
internal class KeptMedia(private val files: FileSystem, private val folder: Path, private val key: ByteArray, private val room: Long = ROOM) : MediaStore {
    override suspend fun init(coroutineScope: CoroutineScope) = withContext(Dispatchers.Default) {
        files.createDirectories(folder)
        // Half of a file, from a program that was ended.
        for (path in files.list(folder)) if (path.name.endsWith(HALF)) files.delete(path)
        makeRoom()
    }

    // Many pictures come at once when somebody looks through a chat, so this is done at a start and not with each.
    private fun makeRoom() {
        val kept = files.list(folder).filter { !it.name.startsWith(WAITS) }.map { it to files.metadata(it) }
        var size = kept.sumOf { it.second.size ?: 0L }
        for ((path, about) in kept.sortedBy { it.second.lastModifiedAtMillis ?: 0L }) {
            if (size <= room) return
            files.delete(path)
            size -= about.size ?: 0L
        }
    }

    override suspend fun addMedia(url: String, content: ByteArrayFlow): Unit = withContext(Dispatchers.Default) {
        val path = pathOf(url)
        val half = folder / (path.name + HALF)
        // Eight of its bytes count the blocks. A nonce of its own for each file, as they share the key.
        val vector = SecureRandom.nextBytes(8) + ByteArray(8)
        try {
            files.sink(half).buffer().use { out ->
                out.write(vector)
                content.encryptAes256Ctr(key, vector).collect { out.write(it) }
            }
            files.atomicMove(half, path)
        } finally {
            files.delete(half)
        }
    }

    override suspend fun getMedia(url: String): PlatformMedia? {
        val path = pathOf(url)
        return if (withContext(Dispatchers.Default) { files.exists(path) }) Kept(read(path)) else null
    }

    private fun read(path: Path): ByteArrayFlow {
        return flow {
            files.source(path).buffer().use { from ->
                val vector = from.readByteArray(16)
                emitAll(
                    flow {
                        while (true) {
                            val part = ByteArray(PART)
                            val read = from.read(part)
                            if (read < 0) break
                            emit(if (read == PART) part else part.copyOf(read))
                        }
                    }.decryptAes256Ctr(key, vector),
                )
            }
        }.flowOn(Dispatchers.Default)
    }

    override suspend fun deleteMedia(url: String) = withContext(Dispatchers.Default) { files.delete(pathOf(url)) }

    override suspend fun changeMediaUrl(oldUrl: String, newUrl: String): Unit = withContext(Dispatchers.Default) {
        val old = pathOf(oldUrl)
        if (files.exists(old)) files.atomicMove(old, pathOf(newUrl))
    }

    override suspend fun deleteAll() = withContext(Dispatchers.Default) {
        for (path in files.list(folder)) files.delete(path)
    }

    /** Not asked for: what does not fit is an [IOException] of the write. */
    override suspend fun getAvailableSpace(): Long? = null

    // The server's address of a file would say which one this is. With the key in it nobody can try them out.
    private fun pathOf(url: String): Path =
        folder / ((if (url.startsWith("upload://")) WAITS else "") + url.encodeUtf8().hmacSha256(key.toByteString()).hex())

    private class Kept(private val content: ByteArrayFlow) : PlatformMedia, ByteArrayFlow by content {
        override fun transformByteArrayFlow(transformer: (ByteArrayFlow) -> ByteArrayFlow): PlatformMedia = Kept(transformer(content))

        override suspend fun toByteArray(coroutineScope: CoroutineScope?, expectedSize: Long?, maxSize: Long?): ByteArray? =
            if (maxSize != null) content.toByteArray(maxSize) else content.toByteArray()

        // It would lie there for everybody to read.
        override suspend fun getTemporaryFile(): Result<PlatformMedia.TemporaryFile> = Result.failure(IOException("Files are not kept in the open"))
    }

    companion object {
        /** 500 MB: some thousand pictures. */
        const val ROOM = 500_000_000L
        private const val PART = 64 * 1024
        private const val WAITS = "waits-"
        private const val HALF = ".half"

        fun module(files: FileSystem, folder: Path, key: ByteArray) = MediaStoreModule { module { single<MediaStore> { KeptMedia(files, folder, key) } } }
    }
}
