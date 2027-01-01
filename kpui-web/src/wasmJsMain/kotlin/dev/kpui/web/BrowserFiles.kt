@file:OptIn(ExperimentalKpuiApi::class, InternalKpuiApi::class)

package dev.kpui.web

import dev.kpui.ExperimentalKpuiApi
import dev.kpui.InternalKpuiApi
import dev.kpui.Kpui
import dev.kpui.PickFilesAnswer
import dev.kpui.PickFilesRequest
import dev.kpui.PickedFile
import dev.kpui.ShareFilesRequest
import dev.kpui.knownExtensionsOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlin.js.Promise

// Files between a page and the computer or phone it is on. A page sees only what the user picks
// for it, and gives a file away through the browser's share sheet or as a download.

/**
 * Opens the browser's file picker for [request]. Browsers open it only shortly after a press or a
 * key, so a picker that nothing of the kind led to is answered with no file at once: the browser
 * would open none and never say so.
 */
internal fun pickFiles(request: PickFilesRequest, answer: (Any?) -> Unit) {
    if (!jsUserActive()) return answer(request.fallback)
    jsPickFiles(acceptOf(request.types), request.multiple) { files ->
        answer(PickFilesAnswer(pickedFiles(files)))
    }
}

/** An array of the browser's `File`s for the app. */
private fun pickedFiles(files: JsAny): List<PickedFile> = List(jsLength(files)) { index ->
    val file = jsItem(files, index)
    // A type the computer does not know is empty.
    PickedFile(jsFileName(file), jsFileSize(file).toLong(), jsFileType(file).ifEmpty { null }) {
        jsReadFile(file).await<JsAny>().toByteArray()
    }
}

/**
 * Hands the files in [transfer], the `DataTransfer` of a drop, to [take], those in dropped folders
 * too. Call it while the browser tells of the drop: afterwards [transfer] is empty.
 */
internal fun droppedFiles(transfer: JsAny, take: (List<PickedFile>) -> Unit) {
    val files = jsDroppedFiles(transfer, MOST_DROPPED)
    CoroutineScope(Kpui.uiDispatcher).launch { take(pickedFiles(files.await())) }
}

/** How many files a drop hands over: a folder can hold any number. */
private const val MOST_DROPPED = 1000

/**
 * What a file input takes for the MIME [types]. The endings of a kind go with it, since many a
 * computer knows no type for `.md` or `.gltf` and would show such a file greyed out.
 */
internal fun acceptOf(types: List<String>): String =
    types.flatMap { type -> listOf(type) + if (type.endsWith("/*")) emptyList() else knownExtensionsOf(type).map { ".$it" } }.distinct().joinToString(",")

/**
 * Offers the files of [request] to other apps with the browser's share sheet, or downloads them
 * where it has none or does not share files of that kind (browsers share pictures, text and a few
 * more).
 */
internal fun shareFiles(request: ShareFilesRequest, answer: (Any?) -> Unit) {
    CoroutineScope(Kpui.uiDispatcher).launch {
        try {
            val files = jsArray()
            for (file in request.files) jsAddFile(files, file.read().toUint8Array(), file.name, file.type ?: "")
            if (!jsShareFiles(files, request.subject ?: "").await<JsBoolean>().toBoolean()) jsDownload(files)
        } finally {
            answer(request.fallback)
        }
    }
}

private fun jsUserActive(): Boolean = js("!navigator.userActivation || navigator.userActivation.isActive")

private fun jsPickFiles(accept: String, multiple: Boolean, done: (JsAny) -> Unit) {
    js(
        """{
            const input = document.createElement('input');
            input.type = 'file';
            input.accept = accept;
            input.multiple = multiple;
            // In the page while it is open: Safari forgets one that is not.
            input.style.display = 'none';
            const answer = () => { input.remove(); done(Array.from(input.files)); };
            input.addEventListener('change', answer, { once: true });
            input.addEventListener('cancel', answer, { once: true });
            document.body.appendChild(input);
            input.click();
        }""",
    )
}

private fun jsItem(array: JsAny, index: Int): JsAny = js("array[index]")

private fun jsFileName(file: JsAny): String = js("file.name")

private fun jsFileSize(file: JsAny): Double = js("file.size")

private fun jsFileType(file: JsAny): String = js("file.type")

private fun jsReadFile(file: JsAny): Promise<JsAny> = js("file.arrayBuffer().then(buffer => new Uint8Array(buffer))")

/**
 * The files of a drop. A folder comes as a file that cannot be read; its entry gives what is in it,
 * a hundred at a time. Hidden files (`.DS_Store`) are no one's to open.
 */
private fun jsDroppedFiles(transfer: JsAny, most: Int): Promise<JsAny> = js(
    """(() => {
        const dropped = Array.from(transfer.items).filter(item => item.kind === 'file')
            .map(item => ({ file: item.getAsFile(), entry: item.webkitGetAsEntry ? item.webkitGetAsEntry() : null }));
        const files = [];
        const look = async folder => {
            const reader = folder.createReader();
            const inside = [];
            for (;;) {
                const some = await new Promise(done => reader.readEntries(done, () => done([])));
                if (!some.length) break;
                inside.push(...some);
            }
            inside.sort((a, b) => a.name < b.name ? -1 : 1);
            for (const entry of inside) {
                if (files.length >= most) return;
                if (entry.name.startsWith('.')) continue;
                if (entry.isDirectory) await look(entry);
                else await new Promise(done => entry.file(file => { files.push(file); done(); }, done));
            }
        };
        return (async () => {
            for (const { file, entry } of dropped) {
                if (files.length >= most) break;
                if (entry && entry.isDirectory) await look(entry); else if (file) files.push(file);
            }
            return files;
        })();
    })()""",
)

private fun jsArray(): JsAny = js("[]")

private fun jsAddFile(files: JsAny, bytes: JsAny, name: String, type: String) { js("files.push(new File([bytes], name, { type }))") }

/** Whether the share sheet took [files], or the user closed it, which is an answer too. */
private fun jsShareFiles(files: JsAny, title: String): Promise<JsBoolean> = js(
    """(async () => {
        if (!navigator.canShare || !navigator.canShare({ files })) return false;
        try {
            await navigator.share(title ? { files, title } : { files });
            return true;
        } catch (e) {
            return e.name === 'AbortError';
        }
    })()""",
)

private fun jsDownload(files: JsAny) {
    js(
        """{
            for (const file of files) {
                const link = document.createElement('a');
                link.href = URL.createObjectURL(file);
                link.download = file.name;
                link.click();
                // The browser reads it after this.
                setTimeout(() => URL.revokeObjectURL(link.href), 60000);
            }
        }""",
    )
}
