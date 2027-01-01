package dev.kpui.examples.messenger.web

import dev.kpui.examples.messenger.ChatStoreTaken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WebChatStoreTest {
    private val anna = ByteArray(32) { 1 }
    private val bert = ByteArray(32) { 2 }

    /** What the page noted about whose chats the databases of [name] hold. */
    private fun mark(name: String): String? = jsKept("kpui-chat/store/$name")

    @Test
    fun theSameKeyFindsItsChatsAndAnotherBeginsAnew() = runTest {
        val name = "kpui-chat-test-keys"
        val store = WebChatStore(name)
        store.forget()
        assertNull(mark(name))

        store.use(anna) { _, _ -> }
        val first = assertNotNull(mark(name))
        // As a database of its chats would be.
        jsMakeDatabase("$name-${first.substringAfter(':')}").await<JsAny?>()
        WebChatStore(name).use(anna) { _, _ -> }
        assertEquals(first, mark(name))
        assertEquals(listOf("$name-${first.substringAfter(':')}"), databases(name))

        store.use(bert) { _, _ -> }
        val second = assertNotNull(mark(name))
        assertNotEquals(first.substringBefore(':'), second.substringBefore(':'))
        assertNotEquals(first.substringAfter(':'), second.substringAfter(':'), "an old database may still be on its way out")
        assertEquals(emptyList(), databases(name))

        store.forget()
        assertNull(mark(name))
    }

    /** The mark says whose chats they are, not what opens them. */
    @Test
    fun theKeyItselfIsNowhereInThePage() = runTest {
        val name = "kpui-chat-test-mark"
        val store = WebChatStore(name)
        val key = ByteArray(32) { (it * 7).toByte() }
        store.use(key) { _, _ -> }
        val mark = assertNotNull(mark(name))
        val hex = key.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        assertEquals(false, hex in mark)
        store.forget()
    }

    @Test
    fun onlyOneHasTheChatsAndTheNextFollowsAtOnce() = runTest {
        val name = "kpui-chat-test-lock"
        val first = WebChatStore(name)
        val inside = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val using = launch { first.use(anna) { _, _ -> inside.complete(Unit); done.await() } }
        inside.await()
        // Another tab is another store with the same name.
        assertFailsWith<ChatStoreTaken> { WebChatStore(name).use(anna) { _, _ -> } }
        assertFailsWith<ChatStoreTaken> { WebChatStore(name).forget() }
        done.complete(Unit)
        using.join()
        // The browser has a lock back a moment after it was told; nobody is turned away for that.
        repeat(5) {
            first.forget()
            first.use(anna) { _, _ -> }
            WebChatStore(name).use(anna) { _, _ -> }
        }
        first.forget()
    }

    private suspend fun databases(name: String): List<String> =
        jsDatabases("$name-").await<JsString>().toString().split('\n').filter { it.isNotEmpty() }
}

private fun jsKept(key: String): String? = js("localStorage.getItem(key)")

private fun jsMakeDatabase(name: String): Promise<JsAny?> = js(
    """new Promise((resolve, reject) => {
        const open = indexedDB.open(name);
        open.onsuccess = () => { open.result.close(); resolve(null); };
        open.onerror = () => reject(open.error);
    })""",
)

private fun jsDatabases(start: String): Promise<JsString> =
    js("indexedDB.databases().then(all => all.map(one => one.name).filter(name => name.startsWith(start)).sort().join('\\n'))")
