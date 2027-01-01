package dev.kpui.examples.messenger.web

import de.connect2x.trixnity.client.MediaStoreModule
import de.connect2x.trixnity.client.RepositoriesModule
import de.connect2x.trixnity.client.media.indexeddb.indexedDB
import de.connect2x.trixnity.client.store.repository.indexeddb.indexedDB
import dev.kpui.examples.messenger.ChatStore
import dev.kpui.examples.messenger.ChatStoreTaken
import kotlinx.coroutines.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.js.Promise

/**
 * The [ChatStore] of a page: two databases in the browser's IndexedDB, one for the rooms, the
 * messages and the device's keys, and one beside it for the pictures and files. Their names begin
 * with [name].
 *
 * The browser keeps them as it keeps everything of a site, readable for whoever has its files.
 * What `use` gets as a key closes nothing here; it only says whose chats these are, and those of
 * another session are removed. Only one tab has them at a time (the browser's own lock, which a
 * closed or crashed tab lets go of).
 *
 * A browser removes a database only once nobody has it open, and the library lets go of one some
 * time after its client has ended. So every beginning has databases of a new name, and nothing
 * waits for the old ones to be gone.
 */
internal class WebChatStore(private val name: String = "kpui-chat") : ChatStore {
    // Two models of one page, as in a test.
    private val turn = Mutex()

    override suspend fun <T> use(key: ByteArray, block: suspend (RepositoriesModule, MediaStoreModule) -> T): T = claimed {
        val whose = jsDigest(arrayOf(key)).await<JsString>().toString()
        var mark = jsKept(MARK + name)
        if (mark?.substringBefore(':') != whose) {
            removeAll()
            mark = "$whose:${jsRandomWord()}"
            jsKeep(MARK + name, mark)
        }
        val at = "$name-${mark.substringAfter(':')}"
        block(RepositoriesModule.indexedDB(at), MediaStoreModule.indexedDB("$at-media"))
    }

    override suspend fun forget() = claimed { removeAll() }

    private suspend fun removeAll() {
        jsForget(MARK + name)
        jsRemoveDatabases("$name-").await<JsAny?>()
    }

    private suspend fun <T> claimed(block: suspend () -> T): T = turn.withLock {
        // The browser has a lock back a moment after it was told: who asks again at once, as the
        // next use of the store does, would find it taken by itself.
        letGo.remove(name)?.await<JsAny?>()
        val release = jsClaim(LOCK + name).await<JsAny?>() ?: throw ChatStoreTaken()
        try {
            block()
        } finally {
            letGo[name] = jsRelease(release)
        }
    }

    private companion object {
        // By name, each ends when the browser has taken back the lock that this page had last.
        val letGo = HashMap<String, Promise<JsAny?>>()

        /** Where the page notes whose chats the databases hold. */
        const val MARK = "kpui-chat/store/"
        const val LOCK = "kpui-chat/"
    }
}

/** The SHA-256 of [bytes] in hex. */
private fun jsDigest(bytes: JsAny): Promise<JsString> = js(
    "crypto.subtle.digest('SHA-256', bytes).then(sum => Array.from(new Uint8Array(sum), byte => byte.toString(16).padStart(2, '0')).join(''))",
)

private fun jsKept(key: String): String? = js("(() => { try { return localStorage.getItem(key); } catch (e) { return null; } })()")

private fun jsKeep(key: String, value: String) { js("{ try { localStorage.setItem(key, value); } catch (e) {} }") }

private fun jsForget(key: String) { js("{ try { localStorage.removeItem(key); } catch (e) {} }") }

private fun jsRandomWord(): String = js("Array.from(crypto.getRandomValues(new Uint8Array(8)), byte => byte.toString(16).padStart(2, '0')).join('')")

/**
 * Asks the browser to remove the databases whose names begin with [start]. One that somebody
 * still has open goes when it is closed, with the page at the latest; this does not wait for that.
 */
private fun jsRemoveDatabases(start: String): Promise<JsAny?> = js(
    """(async () => {
        // Firefox has known this list since 126; an older one keeps what it can't name until the site's data is cleared.
        const all = indexedDB.databases ? await indexedDB.databases() : [];
        await Promise.all(all.filter(one => one.name && one.name.startsWith(start)).map(one => new Promise((resolve, reject) => {
            const remove = indexedDB.deleteDatabase(one.name);
            remove.onsuccess = () => resolve(null);
            remove.onblocked = () => resolve(null);
            remove.onerror = () => reject(remove.error);
        })));
        return null;
    })()""",
)

/**
 * Takes the browser's lock [name] if no other tab has it, and answers a function that lets go of
 * it, or null. A browser without such locks has none to take: there two tabs can write at once.
 * The function's promise ends when the browser has the lock back.
 */
private fun jsClaim(name: String): Promise<JsAny?> = js(
    """new Promise(resolve => {
        const none = () => Promise.resolve(null);
        if (!navigator.locks) return resolve(none);
        const over = navigator.locks.request(name, { ifAvailable: true }, lock => {
            if (!lock) return resolve(null);
            return new Promise(release => resolve(() => { release(null); return over.then(() => null, () => null); }));
        });
        over.catch(() => resolve(none));
    })""",
)

private fun jsRelease(release: JsAny): Promise<JsAny?> = js("release()")
