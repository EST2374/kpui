package dev.kpui.examples.messenger

import androidx.room3.RoomDatabase
import de.connect2x.trixnity.client.MediaStoreModule
import de.connect2x.trixnity.client.RepositoriesModule
import de.connect2x.trixnity.client.store.repository.room.TrixnityRoomDatabase
import de.connect2x.trixnity.client.store.repository.room.room
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath

/** A [ChatStore] in one encrypted database, the file at [path], and a folder beside it for the pictures and files. */
internal abstract class DatabaseChatStore(path: String) : ChatStore {
    private val files = path.toPath().parent!! / "files"
    private val lock = lockFor(path)

    /** Whether [key] opens the file; one that is not there yet counts as open. */
    protected abstract fun opens(key: ByteArray): Boolean

    protected abstract fun database(key: ByteArray): RoomDatabase.Builder<TrixnityRoomDatabase>

    protected abstract fun remove()

    protected abstract val system: FileSystem

    private fun removeAll() {
        remove()
        system.deleteRecursively(files)
    }

    /** Keeps other programs away from the file until the answer is called, or throws [ChatStoreTaken]. */
    protected open fun claim(): () -> Unit = {}

    override suspend fun <T> use(key: ByteArray, block: suspend (RepositoriesModule, MediaStoreModule) -> T): T = lock.withLock {
        val release = claim()
        try {
            if (!opens(key)) removeAll()
            block(RepositoriesModule.room(database(key)), KeptMedia.module(system, files, key))
        } finally {
            release()
        }
    }

    override suspend fun forget() = lock.withLock {
        withContext(Dispatchers.Default) {
            val release = claim()
            try {
                removeAll()
            } finally {
                release()
            }
        }
    }

    private companion object {
        private val locks = MutableStateFlow(emptyMap<String, Mutex>())

        // Two screens of one app are two stores for one file, as when Android makes an activity anew.
        fun lockFor(path: String): Mutex {
            locks.update { if (path in it) it else it + (path to Mutex()) }
            return locks.value.getValue(path)
        }
    }
}
