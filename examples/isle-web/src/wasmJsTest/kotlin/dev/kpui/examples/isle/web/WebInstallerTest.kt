package dev.kpui.examples.isle.web

import dev.kpui.*
import dev.kpui.examples.apps.installer.*
import dev.kpui.examples.apps.installer.adb.DirectBridge
import java.io.File
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.await
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

/** The installer as a page (R12): WebCrypto's key and checks, WebUSB with a made-up phone behind it, and the model on both. */
class WebInstallerTest {
    private val recorded = WebAdbKey.of("""{"n":"${RecordedAdb.MODULUS}","d":"${RecordedAdb.EXPONENT}"}""")

    @Test
    fun everyByteIsAsAdbSentIt() = runTest { checkAgainstRecordedAdb(recorded) }

    @Test
    fun theKeyIsMadeOnceAndKept() = runTest {
        val name = "kpui-adb-key-test"
        deleteDatabase(name).await<JsAny?>()
        val first = WebAdbKey.load(name)
        assertEquals(first.publicKey, WebAdbKey.load(name).publicKey)
        val token = ByteArray(20) { 7 }
        assertEquals(256, first.sign(token).size)
        assertTrue(first.sign(token).contentEquals(WebAdbKey.load(name).sign(token)))
        deleteDatabase(name).await<JsAny?>()
        assertFalse(first.publicKey == WebAdbKey.load(name).publicKey)
    }

    @Test
    fun aRepositoryIsCheckedWithWebCrypto() = runTest {
        val store = WebShelfStore("kpui-installer-test")
        store.paths().forEach { store.remove(it) }
        checkRecordedRepository(WebSeals, store, File("/tmp/installer-test"))
        store.paths().forEach { store.remove(it) }
    }

    @Test
    fun onlyAPageFromThisComputerTakesAnotherRepository() {
        val query = "?app=installer&repo=https://example.org/repo&fingerprint=ab"
        assertEquals("https://example.org/repo" to "ab", installerRepository("http://localhost:8080/$query"))
        for (site in listOf("https://est2374.github.io/kpui/try/", "https://localhost.example.org/kpui/try/", "https://localhost@example.org/kpui/try/"))
            assertEquals(site.replace("/try/", "/fdroid/repo") to PROJECT_REPOSITORY_KEY, installerRepository(site + query))
        assertEquals("https://est2374.github.io/kpui/fdroid/repo", installerRepository("https://est2374.github.io/kpui/try/index.html?app=installer").first)
        // The program on the desktop reads the same.
        assertEquals(PROJECT_REPOSITORY, installerRepository("https://est2374.github.io/kpui/try/").first)
    }

    /** From the plugged-in phone to the installed app, over a `navigator.usb` that plays the recorded phone. */
    @Test
    fun anAppGoesOntoThePhone() = runTest {
        // The test's own time runs ahead of the promises the page waits for.
        withContext(Dispatchers.Default) {
            playUsb(RecordedAdb.TOKEN, RecordedAdb.PHONES_HELLO, "")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val model = InstallerModel(TestShelf, DirectBridge(WebUsbPhones, { recorded }, scope))
            try {
                assertTrue(model.inBrowser)
                model.start()
                until("the phone is ready") { model.info != null && model.apps.isNotEmpty() }
                assertEquals("SM-S928B", model.chosen?.title)
                assertEquals("PLAYED", model.chosen?.serial)
                assertEquals(PhoneInfo("Samsung", "17"), model.info)
                val clock = model.apps.single()
                assertEquals(AppStanding.Older, model.standing(clock))

                model.install(clock)
                until("the app is installed") { model.working.isEmpty() && model.news.isNotEmpty() }
                assertEquals(AppNews.Installed("0.1.0"), model.news[clock.id])
                assertEquals(AppStanding.Current, model.standing(clock))
                // A payload of whole USB packets has an empty transfer behind it, or the phone would wait for more.
                assertEquals("exec:cmd package install -r -S 1024 | 1024 bytes, 1 empty", playedInstall())
            } finally {
                model.release()
                scope.cancel()
                until("the phone is let go") { playedClosed() }
                stopUsb()
            }
        }
    }

    @Test
    fun aPhoneThatAdbHoldsIsSaidToBeInUse() = runTest {
        withContext(Dispatchers.Default) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val bridge = DirectBridge(WebUsbPhones, { recorded }, scope)
                playUsb(RecordedAdb.TOKEN, RecordedAdb.PHONES_HELLO, "NetworkError")
                assertEquals(PhoneState.InUse, bridge.phones().single().state)
                playUsb(RecordedAdb.TOKEN, RecordedAdb.PHONES_HELLO, "")
                assertEquals(PhoneState.Ready, bridge.phones().single().state)
                bridge.close()
            } finally {
                scope.cancel()
                stopUsb()
            }
        }
    }

    private suspend fun until(what: String, done: () -> Boolean) {
        repeat(500) { if (done()) return; delay(10) }
        error("Waited in vain until $what")
    }

    private object TestShelf : AppShelf {
        override val title = "a test shelf"
        override suspend fun apps() = listOf(OfferedApp("dev.kpui.clock", "kpui Clock", "Alarms", "0.1.0", 1000, null, 1024))
        override suspend fun apk(app: OfferedApp, progress: (Float) -> Unit) = File("/tmp/${app.id}.apk").also { it.writeBytes(ByteArray(1024) { at -> at.toByte() }) }
    }
}

private fun deleteDatabase(name: String): Promise<JsAny?> =
    js("new Promise(done => { const r = indexedDB.deleteDatabase(name); r.onsuccess = r.onerror = r.onblocked = () => done(null); })")

private fun playedInstall(): String = js("globalThis.kpuiPlayed.installed")

private fun playedClosed(): Boolean = js("globalThis.kpuiPlayed.closed")

private fun stopUsb() { js("{ delete navigator.usb; }") }

/**
 * Puts a phone behind `navigator.usb` that asks with [token], greets with [hello], and has the
 * clock in version 900 until another one is installed; claiming it fails with [refusal] where
 * that is not empty.
 */
private fun playUsb(token: String, hello: String, refusal: String) {
    js(
        """{
            const bytes = hex => Uint8Array.from(hex.match(/../g), two => parseInt(two, 16));
            const played = globalThis.kpuiPlayed = { installed: '', closed: false };
            const out = [], waiting = [];
            let header = null, version = 900, service = '', taken = 0, empty = 0;
            const give = data => { waiting.length ? waiting.shift()({ status: 'ok', data: new DataView(data.buffer) }) : out.push(data); };
            const packet = (command, a, b, text) => {
                const head = new DataView(new ArrayBuffer(24));
                const code = [...command].reduce((sum, c, i) => sum + c.charCodeAt(0) * 2 ** (8 * i), 0);
                [code, a, b, text.length, 0, ~code].forEach((n, i) => head.setUint32(i * 4, n, true));
                give(new Uint8Array(head.buffer));
                if (text) give(new TextEncoder().encode(text));
            };
            const recorded = hex => { const all = bytes(hex); give(all.slice(0, 24)); give(all.slice(24)); };
            const print = (local, text) => { packet('WRTE', 5, local, text); packet('CLSE', 5, local, ''); };
            const took = (command, local, body) => {
                const text = String.fromCharCode(...body.subarray(0, 200));
                if (command === 'CNXN') recorded(token);
                if (command === 'AUTH') recorded(hello);
                if (command === 'OPEN') {
                    service = text.slice(0, -1);
                    taken = empty = 0;
                    packet('OKAY', 5, local, '');
                    if (service.includes('getprop')) print(local, 'samsung\n17\n');
                    if (service.includes('pm list')) print(local, 'package:dev.kpui.clock versionCode:' + version + '\n');
                    if (service.includes('dumpsys')) print(local, 'mCallState=0\n');
                }
                if (command === 'WRTE') {
                    taken += body.length;
                    packet('OKAY', 5, local, '');
                    // The empty transfer comes right after this one.
                    setTimeout(() => { version = 1000; played.installed = service + ' | ' + taken + ' bytes, ' + empty + ' empty'; print(local, 'Success\n'); }, 20);
                }
            };
            const alternate = { alternateSetting: 0, interfaceClass: 255, interfaceSubclass: 66, interfaceProtocol: 1, endpoints: [
                { direction: 'in', type: 'bulk', endpointNumber: 1, packetSize: 512 }, { direction: 'out', type: 'bulk', endpointNumber: 2, packetSize: 512 }] };
            const face = { interfaceNumber: 3, alternate, alternates: [alternate] };
            const configuration = { configurationValue: 1, interfaces: [face] };
            const device = {
                serialNumber: 'PLAYED', configuration, configurations: [configuration],
                open: async () => {}, close: async () => { played.closed = true; waiting.splice(0).forEach(done => done({ status: 'stall' })); },
                selectConfiguration: async () => {}, selectAlternateInterface: async () => {},
                claimInterface: async () => { if (refusal) throw new DOMException('Unable to claim interface.', refusal); },
                transferIn: async (endpoint, length) => {
                    if (length % 512) throw new Error('babble');
                    return out.length ? { status: 'ok', data: new DataView(out.shift().buffer) } : new Promise(done => waiting.push(done));
                },
                transferOut: async (endpoint, body) => {
                    if (!body.length) empty++;
                    else if (header) { const h = header; header = null; took(h.command, h.local, body); }
                    else {
                        const view = new DataView(body.buffer);
                        const next = { command: String.fromCharCode(...body.subarray(0, 4)), local: view.getUint32(4, true) };
                        if (view.getUint32(12, true)) header = next; else took(next.command, next.local, new Uint8Array(0));
                    }
                    return { status: 'ok' };
                },
            };
            Object.defineProperty(navigator, 'usb', { configurable: true, value: { getDevices: async () => [device], requestDevice: async () => device } });
        }""",
    )
}
