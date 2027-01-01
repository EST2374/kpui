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
    fun aDroppedFolderIsCopiedWhereThePageCannotHaveIt() = runTest {
        project()
        val fs = droppedOn(disk = false)
        var copies = 0
        drop(folderEntry())
        assertEquals(listOf("/work"), fs.takeDropped { copies++ })
        assertEquals(1, copies)
        assertEquals(listOf("src", ".gitignore"), fs.names("/work"), "without .git, and with the files beside it")
        assertEquals("fun a() {}", fs.read("/work/src/a.kt"))
        assertEquals(emptyList(), fs.takeDropped { copies++ }, "it was taken")

        // Files go into one folder, each beside an older one of its name.
        repeat(2) { drop(fileEntry("a.kt", "one"), fileEntry("b", "two")) }
        assertEquals(listOf("/Dropped files/a.kt", "/Dropped files/b"), fs.takeDropped { copies++ })
        fs.write("/Dropped files/a.kt", "changed")
        val later = droppedOn(disk = false)
        drop(fileEntry("a.kt", "new"))
        assertEquals(listOf("/Dropped files/a 2.kt"), later.takeDropped { copies++ })
        assertEquals("changed new", later.read("/Dropped files/a.kt") + " " + later.read("/Dropped files/a 2.kt"))
    }

    @Test
    fun whatIsDroppedFromTheDiskStaysThere() = runTest {
        // The browser's own storage stands in for the disk: its folders answer alike.
        val (own, _) = project()
        own.create("disk", mapOf("src/a.kt" to "a", "other/a.kt" to "b"))
        val place = valueIn(browserFiles().storage().await<JsAny>())
        val fs = droppedOn(disk = true)
        fun noCopy(): Nothing = error("nothing is copied")
        suspend fun drop(vararg paths: String) = run { drop(*Array(paths.size) { handleAt(place, paths[it]).await<JsAny>() }); fs.takeDropped(::noCopy) }

        // Files that belong to no project here are a folder of their own, and are written where they are.
        assertEquals(listOf("/Dropped files/a.kt", "/Dropped files/a 2.kt"), drop("disk/src/a.kt", "disk/other/a.kt"))
        assertEquals(listOf("/Dropped files/a 2.kt"), drop("disk/other/a.kt"))
        assertEquals(listOf("a 2.kt", "a.kt"), fs.names("/Dropped files"))
        assertEquals(false, fs.isFolder("/Dropped files/a.kt"))
        fs.write("/Dropped files/a 2.kt", "changed")
        assertEquals("changed", own.read("/disk/other/a.kt"))
        assertFailsWith<BrowserFilesException> { fs.createFile("/Dropped files/new.kt") }
        assertFailsWith<BrowserFilesException> { fs.delete("/Dropped files/a.kt") }
        assertEquals("a", own.read("/disk/src/a.kt"))

        // A folder is a project, once; then its files are found in it.
        val folder = drop("disk/src/a.kt", "disk/other").single()
        assertEquals("changed", fs.read("$folder/a.kt"))
        assertEquals(listOf(folder), drop("disk/other"))
        assertEquals(listOf("$folder/a.kt"), drop("disk/other/a.kt"))
        fs.drop(folder)
    }

    @Test
    fun whatThePageIsOpenedWithIsTheDisks() = runTest {
        val (own, _) = project()
        own.create("disk", mapOf("a.kt" to "a", "b.kt" to "b"))
        val place = valueIn(browserFiles().storage().await<JsAny>())
        val a = handleAt(place, "disk/a.kt").await<JsAny>()
        val b = handleAt(place, "disk/b.kt").await<JsAny>()
        val disk = handleAt(place, "disk").await<JsAny>()
        val fs = droppedOn(disk = true)
        drop(disk)
        val folder = fs.takeDropped {}.single()

        var arrived = 0
        val before = withLaunches()
        try {
            launch(a)
            fs.followLaunches { arrived++ }
            assertEquals(1, arrived, "with what it was started with")
            assertEquals(listOf("$folder/a.kt"), fs.takeDropped {})
            launch()
            assertEquals(1, arrived, "a start without files")
            launch(a, b)
            assertEquals(listOf("$folder/a.kt", "$folder/b.kt"), fs.takeDropped {})

            // Its folder is known but not free to use, and nobody clicked, so the browser does not ask.
            withoutPermission(disk)
            launch(b)
            assertEquals(listOf("/Dropped files/b.kt"), fs.takeDropped {})
            assertEquals("b", fs.read("/Dropped files/b.kt"))
            assertEquals(3, arrived)
        } finally {
            putBack(before)
        }
        fs.drop(folder)
    }

    @Test
    fun theSampleIsWhole() = runTest {
        val (fs, _) = project()
        val root = fs.create(SampleProject.NAME, SampleProject.files)
        for ((path, text) in SampleProject.files) assertEquals(text, fs.read("$root/$path"))
        assertTrue(SampleProject.FRONT in SampleProject.files)
    }
}

/** The page's files at a visit of a browser that gives folders of the [disk], or none. */
private suspend fun droppedOn(disk: Boolean): WebProjectFs {
    val before = withPicker(disk)
    val fs = WebProjectFs()
    putBack(before)
    fs.load()
    fs.followDrops()
    return fs
}

private fun withPicker(there: Boolean): JsAny = js(
    """(() => {
        const before = [window, DataTransferItem.prototype].map((of, i) => [of, ['showDirectoryPicker', 'getAsFileSystemHandle'][i]])
            .map(([of, name]) => [of, name, Object.getOwnPropertyDescriptor(of, name)]);
        for (const [of, name] of before) {
            delete of[name];
            if (there) Object.defineProperty(of, name, { value: () => {}, configurable: true });
        }
        return before;
    })()""",
)

private fun putBack(before: JsAny) {
    js("{ for (const [of, name, was] of before) { delete of[name]; if (was) Object.defineProperty(of, name, was); } }")
}

/** Stands in for the queue of an installed page, which holds back what comes before somebody listens. */
private fun withLaunches(): JsAny = js(
    """(() => {
        const before = [[window, 'launchQueue', Object.getOwnPropertyDescriptor(window, 'launchQueue')]];
        const waiting = [];
        let consumer = params => waiting.push(params);
        Object.defineProperty(window, 'launchQueue', { configurable: true, value: {
            launch: params => consumer(params),
            setConsumer: given => { consumer = given; waiting.splice(0).forEach(given); },
        } });
        return before;
    })()""",
)

/** Opens the installed page with [handles], as the system does. */
private fun launch(vararg handles: JsAny) {
    val list = noItems()
    for (handle in handles) add(list, handle)
    openWith(list)
}

private fun openWith(files: JsAny) { js("window.launchQueue.launch({ files })") }

private fun withoutPermission(handle: JsAny) {
    js(
        """{
            handle.queryPermission = async () => 'prompt';
            handle.requestPermission = async () => { throw new DOMException('User activation is required', 'SecurityError'); };
        }""",
    )
}

/** Lets go of [items], entries of a drop or handles, over the page. */
private fun drop(vararg items: JsAny) {
    val list = noItems()
    for (item in items) add(list, item)
    letGo(list)
}

private fun noItems(): JsAny = js("[]")

private fun add(list: JsAny, item: JsAny) { js("list.push(item)") }

private fun letGo(items: JsAny) {
    js(
        """{
            const event = new Event('drop');
            event.dataTransfer = { items: items.map(it => ({
                kind: 'file',
                getAsFile: () => it.content || new File([], it.name),
                webkitGetAsEntry: () => it.kind ? null : it,
                getAsFileSystemHandle: async () => it,
            })) };
            window.dispatchEvent(event);
        }""",
    )
}

private fun fileEntry(name: String, text: String): JsAny = js(
    "({ name, isDirectory: false, content: new File([text], name), file(done) { done(this.content); } })",
)

/** A folder `work` as a drop's entry, which tells what is in it one at a time. */
private fun folderEntry(): JsAny = js(
    """(() => {
        const file = (name, text) => ({ name, isDirectory: false, file: done => done(new File([text], name)) });
        const folder = (name, ...inside) => ({ name, isDirectory: true, createReader: () => {
            const left = [...inside];
            return { readEntries: done => setTimeout(() => done(left.splice(0, 1))) };
        } });
        return folder('work', file('.gitignore', 'build'), folder('.git', file('HEAD', '')), folder('src', file('a.kt', 'fun a() {}')));
    })()""",
)

private fun handleAt(place: JsAny, path: String): Promise<JsAny> = js(
    """(async () => {
        const names = path.split('/'), name = names.pop();
        let folder = place;
        for (const part of names) folder = await folder.getDirectoryHandle(part);
        return name.includes('.') ? folder.getFileHandle(name) : folder.getDirectoryHandle(name);
    })()""",
)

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
