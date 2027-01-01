package dev.kpui.web

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.SecretsHost
import dev.kpui.SecretsUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.await
import kotlin.js.Promise

/**
 * Keeps [dev.kpui.Secrets] in a page, for the program [app]: each value encrypted with AES-GCM
 * under a key that the browser made and hands out to no script, key and values in the site's
 * IndexedDB. A page chooses it with [BrowserStorage.keepSecrets].
 *
 * What that is good for, and what not. A script can have a value opened but never gets the key,
 * so nothing it sends away opens what is kept later, and no value lies readable in the storage
 * that the browser's tools and its backups show. But every script of the site can ask the same,
 * and whoever copies all of the browser's files has the key with them. So this is for a site that
 * serves no scripts but its own (a content security policy says so), and no replacement for a
 * password that only the user knows.
 *
 * Everything is gone when the user clears the site's data, and with a private window when it
 * closes. A browser that gives a page neither IndexedDB nor WebCrypto (a page not served over
 * https, some private windows) keeps nothing: [available] is false and [write] throws.
 */
@ExperimentalKpuiApi
class BrowserSecrets(app: String) : SecretsHost {
    private val store: JsAny? = if (jsCanKeepSecrets()) jsSecretStore("kpui-secrets/$app") else null

    override val available: Boolean get() = store != null

    override suspend fun read(key: String): String? {
        val store = store ?: return null
        return try {
            jsReadSecret(store, key).await<JsString?>()?.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // The browser refuses its storage, or the value is not of this key: there is none then.
            null
        }
    }

    override suspend fun write(key: String, value: String) {
        val store = store ?: throw SecretsUnavailableException("This page has no place for secrets: it needs https and the browser's storage")
        try {
            jsWriteSecret(store, key, value).await<JsAny?>()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw SecretsUnavailableException("The browser did not keep the secret: ${e.message}", e)
        }
    }

    override suspend fun delete(key: String) {
        val store = store ?: return
        try {
            jsDeleteSecret(store, key).await<JsAny?>()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // What can't be reached can't be read either.
        }
    }
}

private fun jsCanKeepSecrets(): Boolean = js("typeof indexedDB !== 'undefined' && typeof crypto !== 'undefined' && !!crypto.subtle")

/**
 * The secrets in the database [name]: the key under `key`, each value under `value/` and its
 * name. The key is made with the first value, and by one tab only: a second one that made its own
 * meanwhile takes the first.
 */
private fun jsSecretStore(name: String): JsAny = js(
    """(() => {
        const STORE = 'secrets';
        let opened = null, key = null;
        const database = () => opened || (opened = new Promise((resolve, reject) => {
            const open = indexedDB.open(name, 1);
            open.onupgradeneeded = () => open.result.createObjectStore(STORE);
            open.onsuccess = () => {
                const db = open.result;
                // Another page wants to remove the database, as when the site's data is cleared.
                db.onversionchange = db.onclose = () => { db.close(); opened = key = null; };
                resolve(db);
            };
            open.onerror = () => { opened = null; reject(open.error); };
        }));
        const run = (mode, work) => database().then(db => new Promise((resolve, reject) => {
            const transaction = db.transaction(STORE, mode);
            let result;
            work(transaction.objectStore(STORE), value => { result = value; });
            transaction.oncomplete = () => resolve(result);
            transaction.onerror = transaction.onabort = () => reject(transaction.error);
        }));
        const stored = id => run('readonly', (store, answer) => { const get = store.get(id); get.onsuccess = () => answer(get.result); });
        const keyOf = async make => {
            if (key) return key;
            let found = await stored('key');
            if (!found && make) {
                const made = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
                found = await run('readwrite', (store, answer) => {
                    const get = store.get('key');
                    get.onsuccess = () => { if (get.result) answer(get.result); else { store.put(made, 'key'); answer(made); } };
                });
            }
            return key = found || null;
        };
        return {
            async read(id) {
                const kept = await stored('value/' + id);
                const with_ = kept && await keyOf(false);
                if (!with_) return null;
                return new TextDecoder().decode(await crypto.subtle.decrypt({ name: 'AES-GCM', iv: kept.iv }, with_, kept.data));
            },
            async write(id, value) {
                const with_ = await keyOf(true);
                const iv = crypto.getRandomValues(new Uint8Array(12));
                const data = await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, with_, new TextEncoder().encode(value));
                await run('readwrite', store => { store.put({ iv, data }, 'value/' + id); });
                return null;
            },
            async remove(id) {
                await run('readwrite', store => { store.delete('value/' + id); });
                return null;
            },
        };
    })()""",
)

private fun jsReadSecret(store: JsAny, key: String): Promise<JsString?> = js("store.read(key)")

private fun jsWriteSecret(store: JsAny, key: String, value: String): Promise<JsAny?> = js("store.write(key, value)")

private fun jsDeleteSecret(store: JsAny, key: String): Promise<JsAny?> = js("store.remove(key)")
