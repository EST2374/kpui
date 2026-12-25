package dev.kpui.examples.messenger

import androidx.room3.RoomDatabase
import de.connect2x.trixnity.client.RepositoriesModule
import de.connect2x.trixnity.client.store.repository.inMemory
import de.connect2x.trixnity.client.store.repository.room.TrixnityRoomDatabase
import de.connect2x.trixnity.client.store.repository.room.room
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Where [MatrixChats] keeps the chats between two starts: the rooms, what was read of them, the
 * messages that wait for a network, and the device's encryption keys.
 */
interface ChatStore {
    /**
     * Runs [block] with what is kept, which only [key] opens. What another key closed, or what is
     * damaged, is forgotten and begins anew. Only one can have it at a time: this waits for
     * somebody else in this program, and throws [ChatStoreTaken] where another program has it.
     * [block] returns once nothing uses it any more.
     */
    suspend fun <T> use(key: ByteArray, block: suspend (RepositoriesModule) -> T): T

    /** Removes everything from this device. */
    suspend fun forget()
}

/** Another program has the [ChatStore], such as this app started a second time. */
class ChatStoreTaken : Exception("Another program uses the chats on this device")

/** Keeps nothing: every start gets the chats from the server again. For tests, and where no secrets are kept. */
object NoChatStore : ChatStore {
    override suspend fun <T> use(key: ByteArray, block: suspend (RepositoriesModule) -> T): T = block(RepositoriesModule.inMemory())
    override suspend fun forget() = Unit
}

/** A [ChatStore] in one encrypted database, the file at [path]. */
internal abstract class DatabaseChatStore(path: String) : ChatStore {
    private val lock = lockFor(path)

    /** Whether [key] opens the file; one that is not there yet counts as open. */
    protected abstract fun opens(key: ByteArray): Boolean

    protected abstract fun database(key: ByteArray): RoomDatabase.Builder<TrixnityRoomDatabase>

    protected abstract fun remove()

    /** Keeps other programs away from the file until the answer is called, or throws [ChatStoreTaken]. */
    protected open fun claim(): () -> Unit = {}

    override suspend fun <T> use(key: ByteArray, block: suspend (RepositoriesModule) -> T): T = lock.withLock {
        val release = claim()
        try {
            if (!opens(key)) remove()
            block(RepositoriesModule.room(database(key)))
        } finally {
            release()
        }
    }

    override suspend fun forget() = lock.withLock {
        withContext(Dispatchers.Default) {
            val release = claim()
            try {
                remove()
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
