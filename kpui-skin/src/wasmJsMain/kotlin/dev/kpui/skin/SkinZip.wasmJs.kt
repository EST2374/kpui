package dev.kpui.skin

import kotlin.js.Promise
import kotlinx.coroutines.await

internal actual suspend fun inflated(packed: ByteArray, size: Int): ByteArray {
    // A string with a character for each byte crosses into JavaScript and back in one step.
    val latin = CharArray(packed.size) { (packed[it].toInt() and 0xFF).toChar() }.concatToString()
    val out = unpack(latin, size).await<JsString?>()?.toString() ?: throw SkinFileException("it is damaged, or not as large as it says")
    return ByteArray(out.length) { out[it].code.toByte() }
}

/** What the browser unpacks [latin] to, as such a string again; `null` if it is no stream, or not one of [size] bytes. It stops reading at the first byte too many. */
private fun unpack(latin: String, size: Int): Promise<JsString?> = js(
    """(async () => {
        const packed = new Uint8Array(latin.length);
        for (let i = 0; i < latin.length; i++) packed[i] = latin.charCodeAt(i);
        const reader = new Blob([packed]).stream().pipeThrough(new DecompressionStream('deflate-raw')).getReader();
        const parts = [];
        let all = 0;
        try {
            while (true) {
                const { done, value } = await reader.read();
                if (done) break;
                all += value.length;
                if (all > size) { reader.cancel().catch(() => {}); return null; }
                for (let i = 0; i < value.length; i += 8192) parts.push(String.fromCharCode.apply(null, value.subarray(i, i + 8192)));
            }
        } catch (e) { return null; }
        return all === size ? parts.join('') : null;
    })()""",
)
