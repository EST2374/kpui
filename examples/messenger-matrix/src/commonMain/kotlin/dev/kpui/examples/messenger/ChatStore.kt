package dev.kpui.examples.messenger

import de.connect2x.trixnity.client.MediaStoreModule
import de.connect2x.trixnity.client.RepositoriesModule
import de.connect2x.trixnity.client.media.inMemory
import de.connect2x.trixnity.client.store.repository.inMemory

/**
 * Where [MatrixChats] keeps the chats between two starts: the rooms, what was read of them, the
 * messages that wait for a network, their pictures and files, and the device's encryption keys.
 */
interface ChatStore {
    /**
     * Runs [block] with what is kept, which only [key] opens. What another key closed, or what is
     * damaged, is forgotten and begins anew. Only one can have it at a time: this waits for
     * somebody else in this program, and throws [ChatStoreTaken] where another program has it.
     * [block] returns once nothing uses it any more.
     */
    suspend fun <T> use(key: ByteArray, block: suspend (RepositoriesModule, MediaStoreModule) -> T): T

    /** Removes everything from this device. */
    suspend fun forget()
}

/** Another program has the [ChatStore], such as this app started a second time. */
class ChatStoreTaken : Exception("Another program uses the chats on this device")

/** Keeps nothing: every start gets the chats from the server again. For tests, and where no secrets are kept. */
object NoChatStore : ChatStore {
    override suspend fun <T> use(key: ByteArray, block: suspend (RepositoriesModule, MediaStoreModule) -> T): T =
        block(RepositoriesModule.inMemory(), MediaStoreModule.inMemory())

    override suspend fun forget() = Unit
}
