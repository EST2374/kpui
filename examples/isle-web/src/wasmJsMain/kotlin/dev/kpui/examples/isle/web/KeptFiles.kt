package dev.kpui.examples.isle.web

import dev.kpui.Subscription
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.await
import java.io.File
import java.io.FileKeeper
import kotlin.js.Promise

/**
 * Keeps the files below [FOLDER] in the browser (IndexedDB), so that a note or an event is there
 * again when the page is. The apps work on the page's memory ([File]) as before and never wait:
 * [load] fills it before the first of them starts, and what they change is put away behind them,
 * the changes of one moment together.
 *
 * Other pages of the site that are open hear of a change too, and tell the app whose files they
 * are ([onOthers]). Of two that change the same file, the last one wins.
 */
internal object KeptFiles : FileKeeper {
    /** The folder whose files are kept. */
    const val FOLDER = "/home"

    private const val DATABASE = "kpui-isle-files"

    /** Says that what was written is not kept, once, with the reason. */
    var onProblem: (String) -> Unit = {}

    /** Whether there is a place to keep files in; a browser may give a page none, as some do in private windows. */
    var isOpen = false
        private set

    // What changed since it was last put away, by its path; null for a file that is gone.
    private val changed = LinkedHashMap<String, Changed?>()
    private var asked = false
    private var told = false
    private val waiting = ArrayList<CompletableDeferred<String?>>()

    // Who wants to hear of what other pages write, and the paths they wrote and nobody was told of yet.
    private val watched = ArrayList<Pair<String, () -> Unit>>()
    private val heard = LinkedHashSet<String>()

    private class Changed(val bytes: ByteArray, val modified: Long)

    /** Brings back what is kept, and keeps what changes from now on. */
    suspend fun load() {
        try {
            val kept = kpuiFilesOpen(DATABASE) { path, bytes, modified -> heard(path, bytes, modified) }.await<JsAny>()
            for (i in 0 until count(kept)) File.restore(pathAt(kept, i), bytesOf(textAt(kept, i)), modifiedAt(kept, i).toLong())
            isOpen = true
        } catch (e: Throwable) {
            // The apps run without it, on the page's memory; said when there is something to lose.
        }
        File.keeper = this
    }

    /** Calls [action] when another page of the site changed something in [folder], once for all of one moment's changes. */
    fun onOthers(folder: File, action: () -> Unit): Subscription {
        val watch = folder.path + "/" to action
        watched += watch
        return Subscription { watched -= watch }
    }

    override fun wrote(path: String, bytes: ByteArray, modified: Long) = change(path, Changed(bytes, modified))

    override fun removed(path: String) = change(path, null)

    private fun change(path: String, to: Changed?) {
        if (!path.startsWith("$FOLDER/")) return
        changed[path] = to
        ask()
    }

    /** Waits until what was written up to now is put away; answers with the reason if it was not. */
    suspend fun putAway(): String? {
        val done = CompletableDeferred<String?>()
        waiting += done
        ask()
        return done.await()
    }

    private fun ask() {
        if (asked) return
        asked = true
        // After the code that is running, which writes a file beside its place and renames it.
        soon {
            asked = false
            flush()
        }
    }

    private fun flush() {
        val waited = waiting.toList()
        waiting.clear()
        if (!isOpen) {
            val reason = "This browser gives the page no place to keep it."
            if (changed.isNotEmpty()) problem(reason)
            waited.forEach { it.complete(reason) }
            return
        }
        val list = newList()
        for ((path, file) in changed) add(list, path, file?.let { latinOf(it.bytes) }, file?.modified?.toDouble() ?: 0.0)
        changed.clear()
        kpuiFilesPut(list) { reason ->
            if (reason != null) problem(reason)
            waited.forEach { it.complete(reason) }
        }
    }

    private fun problem(reason: String) {
        if (told) return
        told = true
        onProblem(reason)
    }

    private fun heard(path: String, bytes: String?, modified: Double) {
        // What this page is about to write is newer.
        if (path in changed) return
        if (bytes == null) File.forget(path) else File.restore(path, bytesOf(bytes), modified.toLong())
        // The message holds more files perhaps: they are all here once the code that is running is done.
        if (heard.isEmpty()) soon {
            val paths = heard.toList()
            heard.clear()
            for ((folder, action) in watched.toList()) if (paths.any { it.startsWith(folder) }) action()
        }
        heard += path
    }
}

/** [bytes] as a string with a character for each: that crosses into JavaScript in one step. */
internal fun latinOf(bytes: ByteArray): String = CharArray(bytes.size) { (bytes[it].toInt() and 0xFF).toChar() }.concatToString()

/** The bytes [latinOf] made a string of. */
internal fun bytesOf(latin: String): ByteArray = ByteArray(latin.length) { latin[it].code.toByte() }

/** Opens the database [name] and hands over all files in it; [heard] is called for each that another page changes. */
private fun kpuiFilesOpen(name: String, heard: (String, String?, Double) -> Unit): Promise<JsAny> = js(
    """new Promise((resolve, reject) => {
        // Opened before, as in the tests: the page would hear of what it writes itself.
        if (globalThis.kpuiFiles) { globalThis.kpuiFiles.base.close(); globalThis.kpuiFiles.others?.close(); }
        const asked = indexedDB.open(name, 1);
        asked.onupgradeneeded = () => asked.result.createObjectStore('files', { keyPath: 'path' });
        asked.onerror = () => reject(asked.error);
        asked.onsuccess = () => {
            const base = asked.result;
            const files = globalThis.kpuiFiles = { base };
            // A later version of the page may want another layout: it must not wait for this one.
            base.onversionchange = () => base.close();
            if (globalThis.BroadcastChannel) {
                files.others = new BroadcastChannel(name);
                files.others.onmessage = e => { for (const f of e.data) heard(f.path, f.text, f.modified); };
            }
            const all = base.transaction('files').objectStore('files').getAll();
            all.onerror = () => reject(all.error);
            all.onsuccess = () => resolve(all.result.map(f => {
                const parts = [];
                for (let i = 0; i < f.bytes.length; i += 32768) parts.push(String.fromCharCode.apply(null, f.bytes.subarray(i, i + 32768)));
                return { path: f.path, text: parts.join(''), modified: f.modified };
            }));
        };
    })""",
)

/** Writes the files of [list] in one step, or takes them away where they have no text; then calls [done], with the reason when none was written. */
private fun kpuiFilesPut(list: JsAny, done: (String?) -> Unit) {
    js(
        """{
            const files = globalThis.kpuiFiles;
            try {
                const step = files.base.transaction('files', 'readwrite');
                const store = step.objectStore('files');
                for (const f of list) {
                    if (f.text === null) store.delete(f.path);
                    else store.put({ path: f.path, bytes: Uint8Array.from(f.text, c => c.charCodeAt(0)), modified: f.modified });
                }
                step.oncomplete = () => done(null);
                step.onabort = () => done(String(step.error && step.error.message || step.error));
                // Not waiting for more, so that it is done though the page is being left.
                if (step.commit) step.commit();
                if (files.others) files.others.postMessage(list);
            } catch (e) {
                done(String(e.message || e));
            }
        }""",
    )
}

private fun soon(action: () -> Unit) { js("queueMicrotask(() => action())") }

private fun newList(): JsAny = js("[]")

private fun add(list: JsAny, path: String, text: String?, modified: Double) { js("list.push({ path, text: text ?? null, modified })") }

private fun count(list: JsAny): Int = js("list.length")

private fun pathAt(list: JsAny, index: Int): String = js("list[index].path")

private fun textAt(list: JsAny, index: Int): String = js("list[index].text")

private fun modifiedAt(list: JsAny, index: Int): Double = js("list[index].modified")
