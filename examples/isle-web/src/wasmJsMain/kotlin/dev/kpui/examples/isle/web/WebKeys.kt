package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.installer.Seals
import dev.kpui.examples.apps.installer.ShelfStore
import dev.kpui.examples.apps.installer.adb.AdbKey
import dev.kpui.examples.apps.installer.adb.adbPublicKey
import dev.kpui.examples.apps.installer.adb.signedBlock
import kotlinx.coroutines.await
import kotlin.js.Promise

/**
 * This browser's key for ADB, which a phone asks its user about. It is made by WebCrypto and kept in
 * a database of its own, apart from what the page's backup saves ([KeptFiles]).
 */
internal class WebAdbKey private constructor(private val key: JsAny) : AdbKey {
    override suspend fun sign(token: ByteArray): ByteArray = bytesOf(rsaPower(key, latinOf(signedBlock(token))))

    override val publicKey: String = adbPublicKey(bytesOf(modulusOf(key)), "kpui@browser")

    companion object {
        private const val DATABASE = "kpui-adb-key"

        /** The key that is kept here, or a new one; where a browser keeps nothing for the page, as long as the page is open. */
        suspend fun load(database: String = DATABASE): WebAdbKey = WebAdbKey(adbKey(database).await<JsAny>())

        /** The private key [jwk], a JSON Web Key. */
        fun of(jwk: String): WebAdbKey = WebAdbKey(parse(jwk))
    }
}

/** WebCrypto's hashes and RSA. */
internal object WebSeals : Seals {
    override suspend fun digest(algorithm: String, bytes: ByteArray): ByteArray = bytesOf(cryptoDigest(algorithm, latinOf(bytes)).await<JsString>().toString())

    override suspend fun signedBy(publicKey: ByteArray, algorithm: String, signature: ByteArray, data: ByteArray): Boolean =
        cryptoVerify(algorithm, latinOf(publicKey), latinOf(signature), latinOf(data)).await<JsBoolean>().toBoolean()
}

/** What the installer read of its repository, in the browser's Cache Storage: it is only there to spare the network. */
internal class WebShelfStore(private val name: String = "kpui-installer") : ShelfStore {
    override suspend fun get(path: String): ByteArray? = cacheGet(name, path).await<JsString?>()?.let { bytesOf(it.toString()) }
    override suspend fun put(path: String, bytes: ByteArray) { cachePut(name, path, latinOf(bytes)).await<JsAny?>() }
    override suspend fun remove(path: String) { cacheRemove(name, path).await<JsAny?>() }
    override suspend fun paths(): Set<String> = cachePaths(name).await<JsString>().toString().split('\n').filter { it.isNotEmpty() }.toSet()
}

/** The bytes at [address], `null` where there is nothing; [progress] hears the share that is there, where the server says how much there is. */
internal suspend fun fetchFile(address: String, progress: (Float) -> Unit): ByteArray? =
    fetchParts(address, progress).await<JsString?>()?.let { bytesOf(it.toString()) }

/** Opens the database [name] and takes the key in it, or makes one there. Two pages at the same moment get the same. */
private fun adbKey(name: String): Promise<JsAny> = js(
    """(async () => {
        const make = async () => {
            const pair = await crypto.subtle.generateKey({ name: 'RSASSA-PKCS1-v1_5', modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]), hash: 'SHA-1' }, true, ['sign', 'verify']);
            const { n, d } = await crypto.subtle.exportKey('jwk', pair.privateKey);
            return { n, d };
        };
        const result = request => new Promise((resolve, reject) => { request.onsuccess = () => resolve(request.result); request.onerror = () => reject(request.error); });
        let base;
        try {
            const opening = indexedDB.open(name, 1);
            opening.onupgradeneeded = () => opening.result.createObjectStore('keys');
            base = await result(opening);
            const kept = await result(base.transaction('keys').objectStore('keys').get('adb'));
            if (kept) return kept;
            const made = await make();
            // Kept only where none came in between, and then that one is taken.
            const step = base.transaction('keys', 'readwrite').objectStore('keys');
            const other = await result(step.get('adb'));
            if (other) return other;
            await result(step.put(made, 'adb'));
            return made;
        } catch (e) {
            console.info('The key is not kept: ' + e);
            return make();
        } finally {
            base?.close();
        }
    })()""",
)

private fun parse(json: String): JsAny = js("JSON.parse(json)")

/** The modulus of [key] in its 256 bytes. */
private fun modulusOf(key: JsAny): String = js("atob(key.n.replace(/-/g, '+').replace(/_/g, '/'))")

/**
 * [block] to the power of [key]'s private exponent: what RSA is. WebCrypto signs only what it has
 * hashed itself, and ADB wants its token signed as it is.
 */
private fun rsaPower(key: JsAny, block: String): String = js(
    """(() => {
        const number = latin => { let hex = '0x'; for (let i = 0; i < latin.length; i++) hex += latin.charCodeAt(i).toString(16).padStart(2, '0'); return BigInt(hex); };
        const decode = text => number(atob(text.replace(/-/g, '+').replace(/_/g, '/')));
        const n = decode(key.n);
        let exponent = decode(key.d), base = number(block), power = 1n;
        for (; exponent > 0n; exponent >>= 1n) {
            if (exponent & 1n) power = power * base % n;
            base = base * base % n;
        }
        return power.toString(16).padStart(512, '0').replace(/../g, two => String.fromCharCode(parseInt(two, 16)));
    })()""",
)

private fun cryptoDigest(algorithm: String, bytes: String): Promise<JsString> = js(
    """crypto.subtle.digest(algorithm, Uint8Array.from(bytes, c => c.charCodeAt(0)))
        .then(hash => String.fromCharCode.apply(null, new Uint8Array(hash)))""",
)

private fun cryptoVerify(algorithm: String, key: String, signature: String, data: String): Promise<JsBoolean> = js(
    """(async () => {
        const bytes = latin => Uint8Array.from(latin, c => c.charCodeAt(0));
        const open = await crypto.subtle.importKey('spki', bytes(key), { name: 'RSASSA-PKCS1-v1_5', hash: algorithm }, false, ['verify']);
        return crypto.subtle.verify('RSASSA-PKCS1-v1_5', open, bytes(signature), bytes(data));
    })()""",
)

// A cache's names are addresses, so a path gets one that no server has.
private fun cacheGet(name: String, path: String): Promise<JsString?> = js(
    """(async () => {
        const kept = await (await caches.open(name)).match('https://installer.invalid' + path);
        if (!kept) return null;
        const bytes = new Uint8Array(await kept.arrayBuffer());
        const parts = [];
        for (let i = 0; i < bytes.length; i += 32768) parts.push(String.fromCharCode.apply(null, bytes.subarray(i, i + 32768)));
        return parts.join('');
    })().catch(() => null)""",
)

private fun cachePut(name: String, path: String, bytes: String): Promise<JsAny?> = js(
    """caches.open(name).then(cache => cache.put('https://installer.invalid' + path, new Response(Uint8Array.from(bytes, c => c.charCodeAt(0)))))
        .then(() => null, e => { console.info('Not kept: ' + e); return null; })""",
)

private fun cacheRemove(name: String, path: String): Promise<JsAny?> =
    js("caches.open(name).then(cache => cache.delete('https://installer.invalid' + path)).then(() => null, () => null)")

private fun cachePaths(name: String): Promise<JsString> =
    js("caches.open(name).then(cache => cache.keys()).then(keys => keys.map(k => decodeURI(new URL(k.url).pathname)).join('\\n'), () => '')")

private fun fetchParts(address: String, progress: (Float) -> Unit): Promise<JsString?> = js(
    """(async () => {
        // Not from the browser's own cache: an entry and an index of two ages do not fit together.
        const response = await fetch(address, { cache: 'no-cache' });
        if (response.status === 404) return null;
        if (!response.ok) throw new Error('The repository answered ' + response.status);
        const total = Number(response.headers.get('Content-Length')) || 0;
        const parts = [];
        let done = 0;
        for (const reader = response.body.getReader(); ;) {
            const { done: over, value } = await reader.read();
            if (over) break;
            done += value.length;
            for (let i = 0; i < value.length; i += 32768) parts.push(String.fromCharCode.apply(null, value.subarray(i, i + 32768)));
            if (total) progress(Math.min(1, done / total));
        }
        return parts.join('');
    })()""",
)
