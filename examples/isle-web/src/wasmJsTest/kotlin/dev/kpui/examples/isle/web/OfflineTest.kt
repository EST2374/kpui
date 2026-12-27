package dev.kpui.examples.isle.web

import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The page's service worker (`offline.js`) in the browser, on a small site that can go away (`karma.config.d/offline.js`). */
class OfflineTest {
    // Not in functions that run before and after each test, whose promises nobody waits for here.
    private fun onSite(test: suspend () -> Unit) = runTest {
        remove().await<JsAny?>()
        site("1", "up")
        install().await<JsAny?>()
        try {
            test()
        } finally {
            remove().await<JsAny?>()
        }
    }

    private suspend fun site(version: String, mode: String) { serve(version, mode).await<JsAny?>() }

    private suspend fun shown(query: String = ""): String = open(query).await<JsString>().toString()

    /** Says to the worker which files the page has, as the page does once it runs. */
    private suspend fun keep(version: String): Boolean = keepFiles(version.repeat(20) + ".wasm").await<JsBoolean>().toBoolean()

    @Test
    fun opensWithoutTheNetworkInTheVersionThatRan() = onSite {
        assertEquals("shows 1", shown())
        assertTrue(keep("1"))
        site("1", "down")
        assertEquals("shows 1", shown())
        assertEquals("shows 1", shown("?app=notes"))

        // A new version shows at once, and is there without the network only after it ran.
        site("2", "up")
        assertEquals("shows 2", shown("?app=notes"))
        site("2", "down")
        assertEquals("shows 1", shown())
        site("2", "up")
        assertTrue(keep("2"))
        site("2", "down")
        assertEquals("shows 2", shown())
        assertEquals("page.js, ${"2".repeat(20)}.wasm", keptFiles().await<JsString>().toString())
    }

    @Test
    fun keepsOnlyWhatBelongsTogether() = onSite {
        assertTrue(keep("1"))
        // Published anew between the page's loading and its telling: its files are no version any more.
        site("2", "up")
        assertFalse(keep("1"))
        // The server gives up in the middle of it.
        site("2", "down")
        assertFalse(keep("2"))
        assertEquals("shows 1", shown())
    }

    @Test
    fun doesNotWaitForeverForAServerThatIsSilent() = onSite {
        assertTrue(keep("1"))
        site("1", "silent")
        val start = now()
        assertEquals("shows 1", shown())
        // Once for all the files of the page, not for each.
        assertTrue(now() - start in 3_500..7_000, "${now() - start} ms")
    }
}

private fun serve(version: String, mode: String): Promise<JsAny?> = js("fetch('/kpui-offline-server?version=' + version + '&mode=' + mode).then(() => null)")

private fun install(): Promise<JsAny?> = js(
    """navigator.serviceWorker.register('/kpui-offline/offline.js').then(registration => new Promise(done => {
        const worker = registration.installing || registration.waiting || registration.active;
        const look = () => { if (worker.state === 'activated') done(null); };
        worker.onstatechange = look;
        look();
    }))""",
)

private fun remove(): Promise<JsAny?> = js(
    """navigator.serviceWorker.getRegistration('/kpui-offline/').then(r => r && r.unregister()).then(() => caches.delete('kpui-page ' + location.origin + '/kpui-offline/')).then(() => {
        document.querySelectorAll('iframe.offline').forEach(frame => frame.remove());
        return null;
    })""",
)

/** Opens the site's page in a frame of its own and answers what it shows. */
private fun open(query: String): Promise<JsString> = js(
    """new Promise((done, failed) => {
        document.querySelectorAll('iframe.offline').forEach(frame => frame.remove());
        const frame = document.createElement('iframe');
        frame.className = 'offline';
        const late = setTimeout(() => failed(new Error('The page shows nothing')), 20000);
        const heard = e => {
            if (e.source !== frame.contentWindow) return;
            removeEventListener('message', heard);
            clearTimeout(late);
            done(e.data);
        };
        addEventListener('message', heard);
        frame.src = '/kpui-offline/' + query;
        document.body.append(frame);
    })""",
)

private fun keepFiles(hashed: String): Promise<JsBoolean> = js(
    """navigator.serviceWorker.getRegistration('/kpui-offline/').then(r => new Promise(done => {
        const channel = new MessageChannel();
        channel.port1.onmessage = e => done(e.data);
        const files = ['page.js', hashed].map(name => location.origin + '/kpui-offline/' + name);
        r.active.postMessage({ keep: [...files, 'https://example.org/elsewhere.js'] }, [channel.port2]);
    }))""",
)

private fun keptFiles(): Promise<JsString> = js(
    """caches.open('kpui-page ' + location.origin + '/kpui-offline/').then(c => c.keys()).then(keys => keys.map(k => k.url.split('/kpui-offline/')[1]).filter(name => name).sort().reverse().join(', '))""",
)
