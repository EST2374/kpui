package dev.kpui.examples.messenger

import androidx.room3.Room
import androidx.room3.RoomDatabase
import de.connect2x.trixnity.client.store.repository.room.TrixnityRoomDatabase
import okio.FileSystem
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.OverlappingFileLockException

/** The [ChatStore] of a desktop app: an encrypted SQLite file in [folder], which only the user can read. */
fun FileChatStore(folder: File): ChatStore = DesktopChatStore(folder.absoluteFile)

private class DesktopChatStore(private val folder: File) : DatabaseChatStore(File(folder, NAME).path) {
    private val file = File(folder, NAME)

    override val system get() = FileSystem.SYSTEM

    override fun claim(): () -> Unit {
        folder.mkdirs()
        folder.setReadable(false, false)
        folder.setReadable(true, true)
        folder.setExecutable(false, false)
        folder.setExecutable(true, true)
        // The system takes it back when this program ends, however it ends.
        val guard = RandomAccessFile(File(folder, "chats.lock"), "rw")
        val claimed = try {
            guard.channel.tryLock()
        } catch (_: OverlappingFileLockException) {
            null
        }
        if (claimed == null) {
            guard.close()
            throw ChatStoreTaken()
        }
        return { guard.close() }
    }

    override fun opens(key: ByteArray): Boolean = !file.exists() || EncryptedSqlite(key).opens(file.path)

    override fun database(key: ByteArray): RoomDatabase.Builder<TrixnityRoomDatabase> =
        Room.databaseBuilder<TrixnityRoomDatabase>(file.path).setDriver(EncryptedSqlite(key))

    override fun remove() {
        // The last one is Room's, for the time it opens the file.
        for (part in listOf("", "-wal", "-shm", "-journal", ".lck")) File(folder, NAME + part).delete()
    }

    private companion object {
        const val NAME = "chats.db"
    }
}
