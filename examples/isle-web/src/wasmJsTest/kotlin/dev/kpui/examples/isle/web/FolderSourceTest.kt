package dev.kpui.examples.isle.web

import dev.kpui.examples.apps.SaidException
import dev.kpui.examples.apps.files.FileItem
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The files app's storage on a folder the browser gives: here one of its own, which has the same functions as one of the disk. */
class FolderSourceTest {
    private lateinit var root: JsAny

    private suspend fun source(vararg files: Pair<String, String>): FolderSource {
        root = emptyFolder("files-test").await()
        for ((path, text) in files) put(root, path, text).await<JsAny?>()
        return FolderSource(root, readOnly = false)
    }

    private suspend fun FolderSource.names(path: String = "") = list(path).map { it.name }.sorted()

    private suspend fun FolderSource.text(path: String) = textOf(file(path)).await<JsString>().toString()

    @Test
    fun listsAFolderAndEverythingBelowIt() = runTest {
        val source = source("a.txt" to "12345", "photos/one.jpg" to "x", "photos/.thumbs/t.jpg" to "xy", ".hidden" to "h")
        val photos = source.list("").single { it.folder }
        assertEquals("photos", photos.path)
        assertEquals(2, photos.size, "a folder's size is what is in it")
        val file = source.list("").single { it.name == "a.txt" }
        assertEquals(5, file.size)
        assertTrue(file.modified > 0)
        assertEquals(listOf("a.txt", "photos/one.jpg"), source.all().map { it.path }.sorted(), "nothing hidden")
        assertEquals(3, source.measure("photos").bytes, "a folder's room is that of the hidden files, too")
        assertNull(source.space())
        assertTrue("no longer there" in assertFailsWith<SaidException> { source.list("gone") }.message!!)
    }

    @Test
    fun moreFilesThanAreAskedAtOnceAllCome() = runTest {
        val source = source(*Array(150) { "many/$it.txt" to "$it" })
        assertEquals(150, source.list("many").size)
        assertEquals(150, source.all().size)
    }

    @Test
    fun copiesMovesAndRenames() = runTest {
        val source = source("a.txt" to "a", "folder/b.txt" to "b", "folder/deep/c.txt" to "c", "other/a.txt" to "other")
        assertEquals("other/a (2).txt", source.transfer("a.txt", "other", move = false))
        assertEquals("a", source.text("other/a (2).txt"))
        assertEquals("other", source.text("other/a.txt"), "what was there stays")
        assertEquals("other/folder", source.transfer("folder", "other", move = true))
        assertEquals("c", source.text("other/folder/deep/c.txt"))
        assertEquals(listOf("a.txt", "other"), source.names())
        assertEquals("a.txt", source.transfer("a.txt", "", move = true), "it is there already")

        assertEquals("b.txt", source.rename("a.txt", " b.txt "))
        assertEquals("B.txt", source.rename("b.txt", "B.txt"), "only the case is another")
        assertEquals("a", source.text("B.txt"))
        assertEquals(listOf("B.txt", "other"), source.names())
        assertFailsWith<SaidException> { source.rename("B.txt", "other") }
        assertFailsWith<SaidException> { source.rename("B.txt", "../up") }
        assertFailsWith<SaidException> { source.transfer("other", "other/folder", move = true) }
        assertFailsWith<SaidException> { source.makeFolder("", "other") }
        assertEquals("other/new", source.makeFolder("other", "new"))
    }

    @Test
    fun theTrashGivesBackWhatItTook() = runTest {
        val source = source("folder/a.txt" to "a", "folder/b.txt" to "bb")
        val file = source.trash("folder/a.txt", now = 1_000)
        val folder = source.trash("folder", now = 2_000)
        assertEquals(emptyList(), source.names(), "the trash itself does not show")
        assertEquals(emptyList(), source.all())
        assertEquals(listOf(folder, file), source.trashed())
        assertEquals(2, folder.size)
        assertEquals("folder/a.txt", source.restore(file), "the folder it was in is made again")
        assertEquals("folder (2)", source.restore(folder))
        assertEquals("a", source.text("folder/a.txt"))
        assertEquals("bb", source.text("folder (2)/b.txt"))
        val gone = source.trash("folder", now = 3_000)
        source.deleteForever(gone)
        assertEquals(emptyList(), source.trashed())
        assertEquals(listOf("folder (2)"), source.names())
    }

    @Test
    fun aFileKeepsItsTimeWhereTheBrowserCanMoveIt() = runTest {
        val source = source("folder/a.txt" to "a")
        val before = source.all().single().modified
        withMoves(after = 1100, failing = 0) {
            source.restore(source.trash("folder", now = 1_000))
        }
        assertEquals(before, source.all().single().modified)
    }

    @Test
    fun aMoveThatFailsHalfwayIsMadeByCopying() = runTest {
        for (failing in listOf(1, 3)) {
            val source = source("folder/a.txt" to "a", "folder/deep/b.txt" to "b", "folder/deep/c.txt" to "c", "other/x" to "x")
            withMoves(after = 0, failing = failing) { source.transfer("folder", "other", move = true) }
            assertEquals(listOf("other"), source.names())
            assertEquals(listOf("a", "b", "c"), listOf("a.txt", "deep/b.txt", "deep/c.txt").map { source.text("other/folder/$it") })
        }
    }

    @Test
    fun whatCanNeitherGoOnNorBackIsNotDeleted() = runTest {
        val source = source("folder/a.txt" to "a", "folder/b.txt" to "b", "other/x" to "x")
        withMoves(after = 0, failing = -2) {
            assertTrue("Only some" in assertFailsWith<SaidException> { source.transfer("folder", "other", move = true) }.message!!)
        }
        assertEquals(listOf("a.txt", "b.txt"), (source.names("folder") + source.names("other/folder")).sorted())
    }

    /** Runs [work] some milliseconds later, with a browser whose [failing]th move of a file fails, or from the one on that [failing] says below zero all. */
    private suspend fun withMoves(after: Int, failing: Int, work: suspend () -> Unit) {
        moment(after).await<JsAny?>()
        failMoves(failing)
        try {
            work()
        } finally {
            healMoves()
        }
    }

    @Test
    fun packsAndUnpacks() = runTest {
        val long = "kpui ".repeat(20_000)
        val source = source("in/über.txt" to "ü", "in/deep/long.txt" to long, "in/empty.txt" to "", "one.txt" to "1")
        source.makeFolder("in", "nothing")
        assertEquals("both.zip", source.compress(listOf("in", "one.txt"), "", "both.zip"))
        assertTrue(source.list("").single { it.name == "both.zip" }.size < 5_000, "it is packed")
        assertEquals("both", source.extract("both.zip"))
        assertEquals("ü", source.text("both/in/über.txt"))
        assertEquals(long, source.text("both/in/deep/long.txt"))
        assertEquals("", source.text("both/in/empty.txt"))
        assertEquals(emptyList(), source.list("both/in/nothing"))
        assertEquals("both (2)", source.extract("both.zip"))
    }

    @Test
    fun anArchiveThatIsNoneOrLeadsOutLeavesNothingBehind() = runTest {
        val source = source("no.zip" to "this is no archive, only a text that is long enough", "one.txt" to "1234567890")
        assertTrue("no zip file" in assertFailsWith<SaidException> { source.extract("no.zip") }.message!!)
        source.compress(listOf("one.txt"), "", "bad.zip")
        // The name in the archive, in the entry and in the index, and one of its bytes.
        changed(root, "bad.zip", "one.txt", "../.txt").await<JsAny?>()
        assertTrue("outside its folder" in assertFailsWith<SaidException> { source.extract("bad.zip") }.message!!)
        source.compress(listOf("one.txt"), "", "hurt.zip")
        broken(root, "hurt.zip", at = 40).await<JsAny?>()
        assertTrue("damaged" in assertFailsWith<SaidException> { source.extract("hurt.zip") }.message!!)
        assertEquals(listOf("bad.zip", "hurt.zip", "no.zip", "one.txt"), source.names())
    }

    @Test
    fun aPictureIsDrawnForItsTile() = runTest {
        val source = source("no.png" to "no picture")
        putPicture(root, "wide.png").await<JsAny?>()
        val items = source.list("").associateBy { it.name }
        val picture = assertNotNull(source.preview(items.getValue("wide.png"))!!.load(20, 20))
        assertEquals(40 to 20, picture.width to picture.height, "it covers the tile and keeps its shape")
        assertNull(source.preview(items.getValue("no.png"))!!.load(20, 20))
        assertNull(source.preview(FileItem("a.svg", folder = false, size = 1, modified = 1)))
    }

    @Test
    fun nothingThatCanHoldAProgramOpensAsWhatItIs() {
        fun type(name: String) = shownAs(FileItem(name, folder = false, size = 1, modified = 1))
        for (name in listOf("page.html", "page.HTM", "drawing.svg", "data.xml", "tool.js")) assertEquals("text/plain;charset=utf-8", type(name), name)
        for (name in listOf("page.xhtml", "page.mhtml", "setup.exe", "letter.docx", "README")) assertNull(type(name), name)
        assertEquals("image/jpeg", type("photo.JPG"))
        assertEquals("application/pdf", type("bill.pdf"))
    }
}

internal fun emptyFolder(name: String): Promise<JsAny> = js(
    """(async () => {
        const all = await navigator.storage.getDirectory();
        await all.removeEntry(name, { recursive: true }).catch(() => {});
        return all.getDirectoryHandle(name, { create: true });
    })()""",
)

private fun put(root: JsAny, path: String, text: String): Promise<JsAny?> = js(
    """(async () => {
        const names = path.split('/'), name = names.pop();
        let folder = root;
        for (const part of names) folder = await folder.getDirectoryHandle(part, { create: true });
        const out = await (await folder.getFileHandle(name, { create: true })).createWritable();
        await out.write(text);
        await out.close();
        return null;
    })()""",
)

private fun moment(millis: Int): Promise<JsAny?> = js("new Promise(done => setTimeout(() => done(null), millis))")

private fun failMoves(failing: Int) {
    js(
        """{
            const files = FileSystemFileHandle.prototype, move = globalThis.kpuiMove = files.move;
            let count = 0;
            files.move = async function(...where) {
                count++;
                if (count === failing || failing < 0 && count >= -failing) throw new DOMException('', 'NoModificationAllowedError');
                return move.apply(this, where);
            };
        }""",
    )
}

private fun healMoves() { js("{ FileSystemFileHandle.prototype.move = globalThis.kpuiMove; }") }

private fun textOf(file: JsAny): Promise<JsString> = js("file.text()")

/** Has [from] read [to], which is as long, wherever it is in the file. */
private fun changed(root: JsAny, name: String, from: String, to: String): Promise<JsAny?> = js(
    """(async () => {
        const handle = await root.getFileHandle(name);
        const latin = new TextDecoder('latin1').decode(await (await handle.getFile()).arrayBuffer()).replaceAll(from, to);
        const out = await handle.createWritable();
        await out.write(Uint8Array.from(latin, c => c.charCodeAt(0)));
        await out.close();
        return null;
    })()""",
)

private fun broken(root: JsAny, name: String, at: Int): Promise<JsAny?> = js(
    """(async () => {
        const handle = await root.getFileHandle(name);
        const bytes = new Uint8Array(await (await handle.getFile()).arrayBuffer());
        bytes[at] ^= 0x55;
        const out = await handle.createWritable();
        await out.write(bytes);
        await out.close();
        return null;
    })()""",
)

private fun putPicture(root: JsAny, name: String): Promise<JsAny?> = js(
    """(async () => {
        const paper = new OffscreenCanvas(400, 200);
        paper.getContext('2d').fillRect(0, 0, 400, 200);
        const out = await (await root.getFileHandle(name, { create: true })).createWritable();
        await out.write(await paper.convertToBlob());
        await out.close();
        return null;
    })()""",
)
