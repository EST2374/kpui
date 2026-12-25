package dev.kpui.editor.web

import dev.kpui.editor.model.FsEntry
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The editor's files in the browser's own storage, whose folders answer as those of the disk do. */
class WebProjectFsTest {
    /** A project with a file in a folder; what earlier tests left is deleted first. */
    private suspend fun project(): Pair<WebProjectFs, String> {
        val fs = WebProjectFs()
        fs.load()
        for (project in fs.projects) fs.drop(project.root)
        return fs to fs.create("notes", mapOf("src/Main.kt" to "fun main() {}\n", "README.md" to "Größe\n"))
    }

    private suspend fun WebProjectFs.names(path: String) = list(path).map(FsEntry::name)

    @Test
    fun aProjectIsThereAtTheNextVisit() = runTest {
        val (before, root) = project()
        assertEquals("/notes", root)
        before.write("/notes/README.md", "changed")
        val fs = WebProjectFs()
        fs.load()
        assertEquals(listOf("/notes" to true), fs.projects.map { it.root to it.inBrowser })
        assertTrue(fs.isReady("/notes"))
        assertEquals("changed", fs.read("/notes/README.md"))
        assertEquals(listOf(FsEntry("src", "/notes/src", true), FsEntry("README.md", "/notes/README.md", false)), fs.list("/notes"))
        assertEquals(listOf("notes"), fs.names("/"))
    }

    @Test
    fun aTextComesBackAsItWas() = runTest {
        val (fs, _) = project()
        for (text in listOf("", "Größe 東京 😀\r\nzweite\n", "\uFEFFwith a mark")) {
            fs.write("/notes/README.md", text)
            assertEquals(text, fs.read("/notes/README.md"))
        }
        fs.write("/notes/new.txt", "made by writing")
        assertEquals("made by writing", fs.read("/notes/new.txt"))
    }

    @Test
    fun aFileIsReadAsItIs() = runTest {
        val (fs, _) = project()
        // A length that is no multiple of four, and bytes beyond 127.
        val bytes = "Größe\n!".encodeToByteArray()
        fs.write("/notes/README.md", "Größe\n!")
        assertContentEquals(bytes, fs.readBytes("/notes/README.md", bytes.size))
        val refused = assertFailsWith<BrowserFilesException> { fs.readBytes("/notes/README.md", bytes.size - 1) }
        assertEquals("Cannot read /notes/README.md: it is larger than 8 B", refused.message)
    }

    @Test
    fun whatIsAtAPath() = runTest {
        val (fs, _) = project()
        assertEquals(listOf<Boolean?>(true, true, true, false), listOf("/", "/notes", "/notes/src", "/notes/src/Main.kt").map { fs.isFolder(it) })
        assertNull(fs.isFolder("/notes/gone.kt"))
        assertNull(fs.isFolder("/other"))
        assertEquals("Cannot read /notes/gone.kt: it is not there", assertFailsWith<BrowserFilesException> { fs.read("/notes/gone.kt") }.message)
        assertFailsWith<BrowserFilesException> { fs.write("/notes/no/such/folder.kt", "") }
        assertFalse(fs.isReady("/other"))
    }

    @Test
    fun filesAndFoldersAreMadeRenamedAndDeleted() = runTest {
        val (fs, _) = project()
        fs.createFile("/notes/a/b/C.kt")
        assertEquals("", fs.read("/notes/a/b/C.kt"))
        assertFailsWith<BrowserFilesException> { fs.createFile("/notes/a/b/C.kt") }
        assertFailsWith<BrowserFilesException> { fs.createFolder("/notes/src") }
        fs.write("/notes/a/b/C.kt", "class C")

        fs.rename("/notes/a", "/notes/z")
        assertEquals("class C", fs.read("/notes/z/b/C.kt"))
        assertNull(fs.isFolder("/notes/a"))
        fs.rename("/notes/z/b/C.kt", "/notes/z/b/c.kt")
        assertEquals(listOf("c.kt"), fs.names("/notes/z/b"))

        val taken = assertFailsWith<BrowserFilesException> { fs.rename("/notes/README.md", "/notes/src") }
        assertEquals("Cannot rename /notes/README.md: it is already there", taken.message)
        assertFailsWith<BrowserFilesException> { fs.rename("/notes/z", "/notes/z/inside") }
        assertEquals("Größe\n", fs.read("/notes/README.md"))

        fs.delete("/notes/z")
        assertEquals(listOf("src", "README.md"), fs.names("/notes"))
        assertFailsWith<BrowserFilesException> { fs.delete("/notes") }
    }

    @Test
    fun projectsOfOneNameGetTwo() = runTest {
        val (fs, _) = project()
        assertEquals("/Notes 2", fs.create("Notes", mapOf("a.txt" to "a")))
        fs.drop("/notes")
        assertEquals(listOf("/Notes 2"), fs.projects.map { it.root })
        assertNull(fs.isFolder("/notes"))
    }

    @Test
    fun aProjectAsAnArchive() = runTest {
        project()
        val files = browserFiles()
        val root = valueIn(files.storage().await<JsAny>())
        val archive = valueIn(files.zip(root, "notes").await<JsAny>())
        // The browser unpacks no archive, so by hand: from the end to the index, from there to each entry.
        assertEquals("README.md=Größe\n|src/=|src/Main.kt=fun main() {}\n", entriesOf(archive).toString())
        assertEquals("cbf43926", crcOf(files, root).await<JsString>().toString())
    }

    @Test
    fun theSampleIsWhole() = runTest {
        val (fs, _) = project()
        val root = fs.create(SampleProject.NAME, SampleProject.files)
        for ((path, text) in SampleProject.files) assertEquals(text, fs.read("$root/$path"))
        assertTrue(SampleProject.FRONT in SampleProject.files)
    }
}

private fun valueIn(answer: JsAny): JsAny = js("answer.value")

private fun entriesOf(archive: JsAny): JsString = js(
    """(() => {
        const view = new DataView(archive.buffer), text = new TextDecoder(), found = [];
        let at = view.getUint32(archive.length - 6, true);
        for (let n = view.getUint16(archive.length - 12, true); n > 0; n--) {
            const name = view.getUint16(at + 28, true), start = view.getUint32(at + 42, true), size = view.getUint32(at + 24, true);
            const title = text.decode(archive.subarray(at + 46, at + 46 + name));
            if (view.getUint32(at, true) !== 0x02014b50 || view.getUint32(start, true) !== 0x04034b50) throw new Error('No entry at ' + at);
            if (title !== text.decode(archive.subarray(start + 30, start + 30 + name))) throw new Error('Two names for ' + title);
            found.push(title + '=' + text.decode(archive.subarray(start + 30 + name, start + 30 + name + size)));
            at += 46 + name;
        }
        return found.sort().join('|');
    })()""",
)

/** The sum the archive has for a file of "123456789", for which the algorithm's papers give cbf43926. */
private fun crcOf(files: BrowserFiles, root: JsAny): Promise<JsString> = js(
    """(async () => {
        await files.makeFolder(root, 'sum');
        await files.write(root, 'sum/digits', '123456789');
        const one = (await files.zip(root, 'sum')).value;
        await files.remove(root, 'sum');
        return new DataView(one.buffer).getUint32(14, true).toString(16);
    })()""",
)
