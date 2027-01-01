@file:OptIn(ExperimentalKpuiApi::class)

package dev.kpui.web

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.Kpui
import dev.kpui.MemorySecrets
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Secrets in a page: kept from one visit to the next, and nowhere in a form that reads as what they are. */
class BrowserSecretsTest {
    // A database of its own for each run: the browser of a test keeps what an earlier one wrote.
    private val app = "secrets-test-${Random.nextInt().toUInt()}"

    @Test
    fun keepsWhatIsWrittenForTheNextVisit() = runTest {
        val secrets = BrowserSecrets(app)
        assertTrue(secrets.available)
        assertNull(secrets.read("token"))
        secrets.delete("token")

        secrets.write("token", "Sesam, öffne dich")
        secrets.write("key", "c2VjcmV0")
        assertEquals("Sesam, öffne dich", secrets.read("token"))
        // As a page that is loaded again finds it.
        val again = BrowserSecrets(app)
        assertEquals("Sesam, öffne dich", again.read("token"))
        assertEquals("c2VjcmV0", again.read("key"))

        again.write("token", "another")
        assertEquals("another", secrets.read("token"))
        secrets.delete("token")
        assertNull(again.read("token"))
        assertEquals("c2VjcmV0", again.read("key"), "the other one stays")
        assertNull(BrowserSecrets("$app-other").read("key"), "each program has its own")
    }

    @Test
    fun nothingReadableIsKeptAndTheKeyStaysWithTheBrowser() = runTest {
        val secrets = BrowserSecrets(app)
        secrets.write("token", "Sesam, öffne dich")
        secrets.write("token", "Sesam, öffne dich")
        val kept = jsKept("kpui-secrets/$app").await<JsString>().toString()
        assertFalse("Sesam" in kept, kept)
        assertTrue("key: AES-GCM, extractable false" in kept, kept)
        assertTrue("value/token" in kept, kept)
        // The same words twice are not the same bytes twice.
        secrets.write("again", "Sesam, öffne dich")
        val both = jsKept("kpui-secrets/$app").await<JsString>().toString().lines().filter { it.startsWith("value/") }.map { it.substringAfter(": ") }
        assertEquals(2, both.distinct().size, both.toString())
    }

    @Test
    fun aPageChoosesIt() = runTest {
        val before = Kpui.secrets.host
        try {
            Kpui.secrets.host = MemorySecrets()
            BrowserStorage.keepSecrets(app)
            assertTrue(Kpui.secrets.available)
            Kpui.secrets.write("chosen", "yes")
            assertEquals("yes", BrowserSecrets(app).read("chosen"))
        } finally {
            Kpui.secrets.host = before
        }
    }
}

/** What the database [name] holds, a line each: the key as what it is, a value as its bytes read as text. */
private fun jsKept(name: String): Promise<JsString> = js(
    """new Promise((resolve, reject) => {
        const open = indexedDB.open(name);
        open.onerror = () => reject(open.error);
        open.onsuccess = () => {
            const lines = [], cursor = open.result.transaction('secrets').objectStore('secrets').openCursor();
            cursor.onerror = () => reject(cursor.error);
            cursor.onsuccess = () => {
                const at = cursor.result;
                if (!at) { open.result.close(); return resolve(lines.join('\n')); }
                const value = at.value;
                lines.push(at.key + ': ' + (value instanceof CryptoKey
                    ? value.algorithm.name + ', extractable ' + value.extractable
                    : Array.from(value.iv).join(',') + ' ' + new TextDecoder('latin1').decode(value.data)));
                at.continue();
            };
        };
    })""",
)
