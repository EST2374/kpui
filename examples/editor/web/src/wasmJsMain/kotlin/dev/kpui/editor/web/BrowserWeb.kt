// What the page asks other servers for, and where it keeps the answers.
package dev.kpui.editor.web

import kotlin.js.Promise

/**
 * What the page does with other servers and with the browser's store for their answers (the Cache
 * API). Its promises are kept as [BrowserFiles] keeps them: with `{ value }` or `{ error, message }`.
 */
internal external interface BrowserWeb : JsAny {
    /**
     * Asks for [url], without telling the server who the user is or which page asks. As
     * `{ status, bytes, left, again }`: the last two are how many more questions GitHub answers and
     * when it does again, in seconds since 1970, or null. The error `TooLarge` where there are more
     * than [limit] bytes, `TypeError` where no answer came or the server lets no page have it.
     */
    fun get(url: String, limit: Int): Promise<JsAny>

    /** The names of the shelves there are. */
    fun shelves(): Promise<JsAny>

    /** Puts [bytes] on the [shelf] under [key]; the shelf is made where it is missing. */
    fun put(shelf: String, key: String, bytes: JsAny): Promise<JsAny>

    /** What is on the [shelf] under [key], or null. */
    fun take(shelf: String, key: String): Promise<JsAny>

    /** The keys of what is on the [shelf]. */
    fun keys(shelf: String): Promise<JsAny>

    /** Takes the [shelf] away with everything on it. */
    fun clear(shelf: String): Promise<JsAny>

    /** What is packed in the gzip archive [bytes]; the error `TooLarge` where that is more than [limit] bytes. */
    fun unpack(bytes: JsAny, limit: Int): Promise<JsAny>
}

// A key is an address to the Cache API, so it stands behind one that no page of the site has.
internal fun browserWeb(): BrowserWeb = js(
    """(() => {
        const prefix = 'kpui-editor repository ', place = location.origin + '/kpui-editor-repository/';
        const kept = promise => promise.then(
            value => ({ value }),
            e => ({ error: e && e.name || 'Error', message: String(e && e.message || e) }),
        );
        const all = async (stream, limit) => {
            const parts = [], reader = stream.getReader();
            let size = 0;
            for (;;) {
                const { done, value } = await reader.read();
                if (done) break;
                size += value.length;
                if (size > limit) {
                    reader.cancel().catch(() => {});
                    throw Object.assign(new Error('It is larger than ' + limit + ' bytes'), { name: 'TooLarge' });
                }
                parts.push(value);
            }
            const bytes = new Uint8Array(size);
            let at = 0;
            for (const part of parts) { bytes.set(part, at); at += part.length; }
            return bytes;
        };
        const store = () => {
            if (!('caches' in window)) throw new DOMException('This browser gives the page no place for them', 'NotSupportedError');
            return caches;
        };
        return {
            get: (url, limit) => kept((async () => {
                const response = await fetch(url, { credentials: 'omit', referrerPolicy: 'no-referrer' });
                return {
                    status: response.status,
                    bytes: response.body ? await all(response.body, limit) : new Uint8Array(0),
                    left: response.headers.get('x-ratelimit-remaining'),
                    again: response.headers.get('x-ratelimit-reset'),
                };
            })()),
            shelves: () => kept((async () => (await store().keys()).filter(name => name.startsWith(prefix)).map(name => name.slice(prefix.length)))()),
            put: (shelf, key, bytes) => kept((async () => {
                await (await store().open(prefix + shelf)).put(place + encodeURIComponent(key), new Response(bytes));
                return null;
            })()),
            take: (shelf, key) => kept((async () => {
                const found = await (await store().open(prefix + shelf)).match(place + encodeURIComponent(key));
                return found ? new Uint8Array(await found.arrayBuffer()) : null;
            })()),
            keys: shelf => kept((async () => (await (await store().open(prefix + shelf)).keys()).map(asked => decodeURIComponent(asked.url.slice(place.length))))()),
            clear: shelf => kept((async () => store().delete(prefix + shelf))()),
            unpack: (bytes, limit) => kept((async () => {
                // A server may name the packing as that of the answer, and the browser has undone it then.
                if (bytes[0] !== 0x1f || bytes[1] !== 0x8b) return bytes;
                return all(new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip')), limit);
            })()),
        };
    })()""",
)

/** The text of [bytes]; a byte order mark stays in it, as when a file is read from a folder. */
internal fun textOf(bytes: JsAny): String = js("new TextDecoder('utf-8', { ignoreBOM: true }).decode(bytes)")

internal fun bytesOf(text: String): JsAny = js("new TextEncoder().encode(text)")

internal fun sizeOf(bytes: JsAny): Int = js("bytes.length")

/** Those of [bytes] from [from] until before [to], without copying them. */
internal fun partOf(bytes: JsAny, from: Int, to: Int): JsAny = js("bytes.subarray(from, to)")
