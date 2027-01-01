@file:OptIn(ExperimentalKpuiApi::class)

package dev.kpui.web

import dev.kpui.*
import dev.kpui.examples.gallery.GalleryView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Files into the page and out of it. The browser's picker and its share sheet cannot be driven from
 * a page, so these stand in for what they answer: what the page asks of them and does with the
 * answer is as it is outside the test.
 */
class BrowserFilesTest {
    private suspend fun inWindow(block: suspend (Window) -> Unit) {
        makeBox("kpui-files")
        val host = BrowserWindow.open("kpui-files", machineFonts(), renderer = BrowserRenderer.Cpu) { GalleryView() }
        try {
            block(host.window)
        } finally {
            host.close()
            putBack()
        }
    }

    @Test
    fun picksFiles() = runTest {
        inWindow { window ->
            actAsUser(true)
            val bytes = ByteArray(200_003) { (it * 31).toByte() }
            answerPicker(bytes.toUint8Array(), "Größe.zip", "application/zip")
            val files = window.pickFiles(listOf("application/zip", "image/*"), multiple = true)
            assertEquals("application/zip,.zip,image/* true", askedOfPicker())
            assertEquals(listOf("Größe.zip", "empty"), files.map { it.name })
            assertEquals(listOf<Long?>(200_003, 0), files.map { it.size })
            assertEquals(listOf("application/zip", null), files.map { it.type })
            assertContentEquals(bytes, files[0].read())
            assertContentEquals(ByteArray(0), files[1].read())
            assertEquals(0, leftInputs(), "nothing stays in the page")

            // Closed without a file, and asked for while the browser would open no picker: the next one opens all the same.
            answerPicker(null, "", "")
            assertEquals(0, window.pickFiles().size)
            assertEquals(" false", askedOfPicker())
            actAsUser(false)
            assertEquals(0, window.pickFiles(listOf("text/plain")).size)
            assertEquals(" false", askedOfPicker(), "no picker was opened")
        }
    }

    @Test
    fun takesDroppedFiles() = runTest {
        makeBox("kpui-drops")
        val dropped = CompletableDeferred<FileDropEvent>()
        val over = ArrayList<Boolean>()
        val host = BrowserWindow.open("kpui-drops", machineFonts(), renderer = BrowserRenderer.Cpu) {
            object : View() {
                override fun render(): Element = div {
                    size(320.px, 240.px)
                    div { size(100.px); onFilesOver { over += it }; onFileDrop { dropped.complete(it) } }
                }
            }
        }
        try {
            host.window.draw(320f, 240f)
            val bytes = ByteArray(70_001) { (it * 7).toByte() }
            val files = transfer(bytes.toUint8Array(), "Größe.glb")
            assertEquals("copy true", drag("kpui-drops", "dragover", 40, 50, files))
            assertEquals("none true", drag("kpui-drops", "dragover", 200, 50, files), "nobody wants them here, and the browser must not open them either")
            drag("kpui-drops", "dragover", 40, 50, files)
            drag("kpui-drops", "dragleave", 40, 50, files)
            assertEquals(listOf(true, false, true, false), over)
            assertEquals("none false", drag("kpui-drops", "dragover", 40, 50, textTransfer()), "a dragged text is the browser's")

            assertEquals("true", drag("kpui-drops", "drop", 40, 50, files).substringAfter(' '))
            val event = dropped.await()
            assertEquals(emptyList(), event.paths)
            assertEquals(Point(40f, 50f), event.position)
            // The folder's files in the order of their names, the one below it and no hidden one.
            assertEquals(listOf("Größe.glb", "a.bin", "deep.png", "z.gltf"), event.files.map { it.name })
            assertContentEquals(bytes, event.files[0].read())
            assertContentEquals(ByteArray(2), event.files[2].read())
        } finally {
            host.close()
            putBack()
        }
    }

    @Test
    fun sharesFilesOrDownloadsThem() = runTest {
        inWindow { window ->
            val files = listOf(SharedFile("a.ics", "text/calendar", "Grüße".encodeToByteArray()), SharedFile("b", null, ByteArray(3)))
            answerShare("takes")
            window.shareFiles(files, "Two")
            assertEquals("share Two a.ics:text/calendar:7 b::3", handedOut().await<JsString>().toString())

            answerShare("closed")
            window.shareFiles(files)
            assertEquals("share undefined a.ics:text/calendar:7 b::3", handedOut().await<JsString>().toString(), "who closes the sheet wants no download")

            for (answer in listOf("refused", "none")) {
                answerShare(answer)
                window.shareFiles(files, "Two")
                assertEquals("download a.ics:text/calendar:7 b::3", handedOut().await<JsString>().toString(), answer)
            }
        }
    }
}

private fun makeBox(id: String) {
    js(
        """{
            const box = document.createElement('div');
            box.id = id + '-box';
            box.style.cssText = 'position: fixed; left: 0; top: 0; width: 320px; height: 240px;';
            const canvas = document.createElement('canvas');
            canvas.id = id;
            canvas.style.cssText = 'display: block; width: 100%; height: 100%;';
            box.appendChild(canvas);
            document.body.appendChild(box);
            globalThis.kpuiFilesTest = { box, picker: '', out: [] };
        }""",
    )
}

private fun putBack() {
    js(
        """{
            delete HTMLInputElement.prototype.click;
            delete HTMLAnchorElement.prototype.click;
            for (const name of ['userActivation', 'canShare', 'share']) delete navigator[name];
            globalThis.kpuiFilesTest.box.remove();
        }""",
    )
}

private fun stand(name: String, value: JsAny?) { js("Object.defineProperty(navigator, name, { value: value ?? undefined, configurable: true })") }

private fun actAsUser(active: Boolean) = stand("userActivation", activation(active))

private fun activation(isActive: Boolean): JsAny = js("({ isActive })")

/** Answers the next picker with a file of [bytes] and an empty one, or closes it without a file. */
private fun answerPicker(bytes: JsAny?, name: String, type: String) {
    js(
        """{
            const test = globalThis.kpuiFilesTest;
            HTMLInputElement.prototype.click = function () {
                test.picker = this.accept + ' ' + this.multiple;
                if (bytes) {
                    const chosen = new DataTransfer();
                    chosen.items.add(new File([bytes], name, { type }));
                    chosen.items.add(new File([], 'empty'));
                    this.files = chosen.files;
                }
                setTimeout(() => this.dispatchEvent(new Event(bytes ? 'change' : 'cancel')), 10);
            };
        }""",
    )
}

private fun askedOfPicker(): String = js("globalThis.kpuiFilesTest.picker")

private fun leftInputs(): Int = js("document.querySelectorAll('input[type=file]').length")

/** Has the share sheet take the files, be closed or refuse, or be missing; downloads are written down too. */
private fun answerShare(how: String) {
    js(
        """{
            const test = globalThis.kpuiFilesTest;
            test.out = [];
            const put = (name, value) => Object.defineProperty(navigator, name, { value, configurable: true });
            put('canShare', how === 'none' ? undefined : () => true);
            put('share', async data => {
                if (how === 'refused') throw new DOMException('', 'NotAllowedError');
                test.out = ['share ' + data.title, ...data.files];
                if (how === 'closed') throw new DOMException('', 'AbortError');
            });
            HTMLAnchorElement.prototype.click = function () {
                if (!test.out.length) test.out.push('download');
                test.out.push(fetch(this.href).then(r => r.blob()).then(blob => new File([blob], this.download, { type: blob.type })));
            };
        }""",
    )
}

/** A drop of a file and of a folder, which a page cannot make: its entry stands in. */
private fun transfer(bytes: JsAny, name: String): JsAny = js(
    """(() => {
        const data = new DataTransfer();
        data.items.add(new File([bytes], name));
        data.items.add(new File([], 'folder'));
        const file = (name, size) => ({ name, isDirectory: false, file: done => done(new File([new Uint8Array(size)], name)) });
        const folder = (name, ...inside) => ({ name, isDirectory: true, createReader: () => ({
            // One at a time, as a browser hands over a large folder in parts.
            readEntries: done => setTimeout(() => done(inside.splice(0, 1))),
        }) });
        const entry = folder('folder', file('z.gltf', 1), file('.hidden', 1), folder('textures', file('deep.png', 2)), file('a.bin', 3));
        const items = [
            { kind: 'file', getAsFile: () => data.files[0], webkitGetAsEntry: () => ({ isDirectory: false }) },
            { kind: 'file', getAsFile: () => data.files[1], webkitGetAsEntry: () => entry },
        ];
        return { types: ['Files'], items, dropEffect: 'none' };
    })()""",
)

private fun textTransfer(): JsAny = js("({ types: ['text/plain'], items: [], dropEffect: 'none' })")

/** Sends the canvas a drag's event and answers with the effect it chose and whether it took the event. */
private fun drag(canvas: String, type: String, x: Int, y: Int, data: JsAny): String = js(
    """(() => {
        const target = document.getElementById(canvas);
        const box = target.getBoundingClientRect();
        const event = new DragEvent(type, { bubbles: true, cancelable: true, clientX: box.left + x, clientY: box.top + y });
        Object.defineProperty(event, 'dataTransfer', { value: data });
        target.dispatchEvent(event);
        return data.dropEffect + ' ' + event.defaultPrevented;
    })()""",
)

private fun handedOut(): Promise<JsString> = js(
    "Promise.all(globalThis.kpuiFilesTest.out).then(all => all.map(it => typeof it === 'string' ? it : it.name + ':' + it.type + ':' + it.size).join(' '))",
)
