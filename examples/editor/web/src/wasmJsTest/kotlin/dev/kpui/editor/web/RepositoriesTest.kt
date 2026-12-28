package dev.kpui.editor.web

import dev.kpui.editor.model.FsEntry
import kotlinx.coroutines.await
import kotlinx.coroutines.test.runTest
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Repositories from servers that answer as the real ones did when they were asked, kept in the browser's real store. */
class RepositoriesTest {
    private val answers = noAnswers()
    private val web = answering(browserWeb(), answers)

    private suspend fun visit(): WebProjectFs = WebProjectFs(web = web).also { it.load() }

    private suspend fun firstVisit(): WebProjectFs = visit().also { fs -> for (project in fs.projects) fs.drop(project.root) }

    private suspend fun WebProjectFs.names(path: String) = list(path).map(FsEntry::name)

    private suspend fun failure(work: suspend () -> Unit): String = assertFailsWith<BrowserFilesException> { work() }.message!!

    private fun gitHubHas(commit: String, ref: String = "HEAD") = say(
        answers, "https://api.github.com/repos/o/notes/git/trees/$ref?recursive=1", 200,
        """{"sha":"$commit","truncated":false,"tree":[{"path":"src","mode":"040000","type":"tree"},
            {"path":"src/Main.kt","mode":"100644","type":"blob","size":3},{"path":"README.md","mode":"100644","type":"blob"},
            {"path":"link","mode":"120000","type":"blob"},{"path":"module","mode":"160000","type":"commit"}]}""",
    )

    @Test
    fun oneOnGitHub() = runTest {
        val fs = firstVisit()
        gitHubHas("c1")
        say(answers, "https://raw.githubusercontent.com/o/notes/c1/src/Main.kt", 200, "\uFEFFfun main() {} // Größe")
        assertEquals("/notes", fs.openRepository("https://github.com/o/notes").path)
        assertEquals(listOf("src", "README.md"), fs.names("/notes"), "without links and submodules")
        assertEquals(listOf(FsEntry("Main.kt", "/notes/src/Main.kt", false)), fs.list("/notes/src"))
        assertEquals(listOf(true, false, null), listOf("/notes/src", "/notes/README.md", "/notes/no").map { fs.isFolder(it) })

        // A file is asked for once, and not before it is opened.
        assertFalse(fs.isNear("/notes/src/Main.kt"))
        assertEquals("\uFEFFfun main() {} // Größe", fs.read("/notes/src/Main.kt"))
        assertTrue(fs.isNear("/notes/src/Main.kt"))
        assertEquals(2, asked(answers))
        fs.read("/notes/src/Main.kt")
        assertEquals(2, asked(answers))

        // The next visit has no network.
        clear(answers)
        val later = visit()
        assertEquals("github.com/o/notes", later.projects.single().repository?.title)
        assertTrue(later.isReady("/notes"))
        assertEquals(listOf("src", "README.md"), later.names("/notes"))
        assertEquals("\uFEFFfun main() {} // Größe", later.read("/notes/src/Main.kt"))
        assertTrue(later.isNear("/notes/src/Main.kt"))
        assertEquals("Cannot read /notes/README.md: ${NoAnswerException("github.com").message}", failure { later.read("/notes/README.md") })
        assertEquals("/notes", later.openRepository("O/Notes").path, "by its address too")

        // A newer state takes its place.
        gitHubHas("c2")
        say(answers, "https://raw.githubusercontent.com/o/notes/c2/src/Main.kt", 200, "new")
        assertEquals("/notes", later.openRepository("o/notes").path)
        assertEquals("new", later.read("/notes/src/Main.kt"))
        assertEquals(listOf("c2"), visit().projects.map { it.repository?.commit })

        later.drop("/notes")
        assertEquals(emptyList(), visit().projects)
    }

    @Test
    fun aBranchAndAFileInIt() = runTest {
        val fs = firstVisit()
        gitHubHas("c1")
        say(answers, "https://api.github.com/repos/o/notes/git/trees/feat?recursive=1", 404, "{}")
        gitHubHas("c3", "feat/x")
        fs.openRepository("o/notes")
        assertEquals("/notes (feat\u2215x)/src/Main.kt", fs.openRepository("https://github.com/o/notes/blob/feat/x/src/Main.kt").path)
        assertEquals("/notes (feat\u2215x)", fs.openRepository("https://github.com/o/notes/tree/feat/x/src").path, "a folder is shown in its project")
        assertEquals("There is no src/No.kt in notes (feat\u2215x).", fs.openRepository("https://github.com/o/notes/blob/feat/x/src/No.kt").note)
        assertEquals(listOf("github.com/o/notes", "github.com/o/notes (feat/x)"), fs.projects.map { it.repository?.title })
        clear(answers)
        assertEquals("/notes (feat\u2215x)/src/Main.kt", fs.openRepository("https://github.com/o/notes/blob/feat/x/src/Main.kt").path, "without a network")
        for (project in fs.projects) fs.drop(project.root)
    }

    @Test
    fun itIsOnlyToBeRead() = runTest {
        val fs = firstVisit()
        fs.create("own", mapOf("a.txt" to "a"))
        gitHubHas("c1")
        fs.openRepository("o/notes")
        assertTrue(fs.isReadOnly("/notes") && fs.isReadOnly("/notes/src/Main.kt"))
        assertFalse(fs.isReadOnly("/own") || fs.isReadOnly("/own/a.txt"))
        assertTrue(fs.isNear("/own/a.txt"))
        val why = "a repository from github.com is only to be read here"
        assertEquals("Cannot write /notes/README.md: $why", failure { fs.write("/notes/README.md", "") })
        assertEquals("Cannot make /notes/new: $why", failure { fs.createFile("/notes/new") })
        assertEquals("Cannot make /notes/new: $why", failure { fs.createFolder("/notes/new") })
        assertEquals("Cannot rename /notes/src: $why", failure { fs.rename("/notes/src", "/notes/other") })
        assertEquals("Cannot delete /notes/src: $why", failure { fs.delete("/notes/src") })
        assertNull(fs.watch("/notes") {})
        for (project in fs.projects) fs.drop(project.root)
    }

    @Test
    fun oneOnGitLab() = runTest {
        val fs = firstVisit()
        val project = "https://gitlab.com/api/v4/projects/group%2Fsub%2Fnotes/repository"
        fun page(number: Int, entries: List<String>) = say(answers, "$project/tree?ref=abc&recursive=true&per_page=100&page=$number", 200, entries.toString())
        fun file(path: String) = """{"type":"blob","mode":"100644","path":"$path"}"""
        say(answers, "$project/commits/HEAD", 200, """{"id":"abc"}""")
        page(1, List(99) { file("many/$it.txt") } + """{"type":"tree","mode":"040000","path":"src"}""")
        page(2, listOf(file("src/a b.kt"), """{"type":"blob","mode":"120000","path":"link"}"""))
        for (more in 3..6) page(more, emptyList())
        assertEquals("/notes", fs.openRepository("https://gitlab.com/group/sub/notes").path)
        assertEquals(listOf("many", "src"), fs.names("/notes"))
        assertEquals(99, fs.names("/notes/many").size)
        assertFalse(fs.isNear("/notes/src/a b.kt"))
        say(answers, "$project/files/src%2Fa%20b.kt/raw?ref=abc", 200, "a")
        assertEquals("a", fs.read("/notes/src/a b.kt"))

        // The same commit is not listed twice, and the next visit asks nobody.
        assertEquals(8, asked(answers))
        fs.openRepository("https://gitlab.com/group/sub/notes")
        assertEquals(9, asked(answers))
        clear(answers)
        val later = visit()
        assertEquals("a", later.read("/notes/src/a b.kt"))
        later.drop("/notes")
    }

    @Test
    fun oneOnAServerNobodyKnows() = runTest {
        val fs = firstVisit()
        val project = "https://git.example.org/api/v1/repos/o/notes"
        val long = "deep/".repeat(40) + "Größe.txt"
        say(answers, "https://git.example.org/api/v4/projects/o%2Fnotes/repository/commits/HEAD", 404, "Not found")
        say(answers, "$project/git/commits/HEAD?stat=false&verification=false&files=false", 200, """{"sha":"abc"}""")
        sayBytes(answers, "$project/archive/abc.tar.gz", tarOf("notes", long).await())
        assertEquals("/notes", fs.openRepository("https://git.example.org/o/notes").path)
        assertEquals(RepositoryHost.Forgejo, fs.projects.single().repository?.host)
        assertEquals(setOf("deep", "src", "empty", "README.md"), fs.names("/notes").toSet())
        assertEquals("hello", fs.read("/notes/README.md"))
        assertEquals("fun main() {}", fs.read("/notes/src/Main.kt"))
        assertEquals("", fs.read("/notes/empty"))
        assertEquals("far down", fs.read("/notes/$long"))
        assertTrue(fs.isNear("/notes/src/Main.kt"), "all of it is here")
        clear(answers)
        val later = visit()
        assertEquals("hello", later.read("/notes/README.md"))
        later.drop("/notes")
    }

    @Test
    fun whatGoesWrongIsSaid() = runTest {
        val fs = firstVisit()
        val trees = "https://api.github.com/repos/o/notes/git/trees"
        assertEquals("\"kpui\" is not the address of a repository. One looks like github.com/owner/name.", failure { fs.openRepository(" kpui") })
        assertEquals(NoAnswerException("github.com").message, failure { fs.openRepository("o/notes") })
        say(answers, "$trees/HEAD?recursive=1", 404, "{}")
        assertEquals("There is no public repository at github.com/o/notes.", failure { fs.openRepository("o/notes") })
        say(answers, "$trees/HEAD?recursive=1", 409, "{}")
        assertEquals("There is nothing in github.com/o/notes yet.", failure { fs.openRepository("o/notes") })
        say(answers, "$trees/HEAD?recursive=1", 403, "{}", left = "0", again = "1798200000")
        assertTrue("used up. It goes on at" in failure { fs.openRepository("o/notes") })
        say(answers, "$trees/HEAD?recursive=1", 500, "{}")
        assertEquals("github.com answered with the error 500.", failure { fs.openRepository("o/notes") })
        say(answers, "$trees/HEAD?recursive=1", 200, "<html>")
        assertEquals("github.com gave an answer that the editor does not understand.", failure { fs.openRepository("o/notes") })
        assertTrue("Bitbucket does not" in failure { fs.openRepository("bitbucket.org/o/notes") })
        say(answers, "https://codeberg.org/api/v1/repos/o/notes/git/commits/HEAD?stat=false&verification=false&files=false", 200, """{"sha":"abc"}""")
        say(answers, "https://codeberg.org/api/v1/repos/o/notes/archive/abc.tar.gz", 200, "no archive".padEnd(600, 'x'))
        assertEquals("codeberg.org gave an archive that the editor cannot read.", failure { fs.openRepository("codeberg.org/o/notes") })
        assertEquals(emptyList(), fs.projects)
    }

    @Test
    fun theBrowsersOwnRequestsAndStore() = runTest {
        val real = browserWeb()
        val packed = tarOf("x", "a/b").await<JsAny>()
        assertEquals("TooLarge", assertFailsWith<BrowserFilesException> { real.unpack(packed, 100).value() }.name)
        assertEquals("TypeError", assertFailsWith<BrowserFilesException> { real.get("http://localhost:1/", 100).value() }.name)
        val page = pageAddress()
        assertEquals("TooLarge", assertFailsWith<BrowserFilesException> { real.get(page, 10).value() }.name)
        real.put("a b", "file/ä #?.kt", bytesOf("text")).value()
        assertEquals("text", textOf(real.take("a b", "file/ä #?.kt").value()!!))
        assertEquals(listOf("file/ä #?.kt"), elements(real.keys("a b").value()!!).map(::asText))
        real.clear("a b").value()
        assertFalse("a b" in elements(real.shelves().value()!!).map(::asText))
    }
}

private fun pageAddress(): String = js("location.href")

private fun noAnswers(): JsAny = js("({ of: new Map(), asked: 0 })")

private fun clear(answers: JsAny) { js("answers.of.clear()") }

private fun asked(answers: JsAny): Int = js("answers.asked")

private fun say(answers: JsAny, url: String, status: Int, text: String, left: String? = null, again: String? = null) {
    js("answers.of.set(url, { status, bytes: new TextEncoder().encode(text), left, again })")
}

private fun sayBytes(answers: JsAny, url: String, bytes: JsAny) { js("answers.of.set(url, { status: 200, bytes, left: null, again: null })") }

/** [real] with nobody on the network but [answers]. */
private fun answering(real: BrowserWeb, answers: JsAny): BrowserWeb = js(
    """({ ...real, get: async url => {
        const value = answers.of.get(url);
        if (!value) return { error: 'TypeError', message: 'Failed to fetch ' + url };
        answers.asked++;
        return { value };
    } })""",
)

/** An archive as `git archive` makes them, of a few files in [folder], one of them at a [long] path. */
private fun tarOf(folder: String, long: String): Promise<JsAny> = js(
    """(async () => {
        const text = new TextEncoder(), blocks = [];
        const add = (name, kind, body) => {
            const header = new Uint8Array(512), content = text.encode(body);
            const put = (at, value) => header.set(text.encode(value), at);
            put(0, name);
            put(124, content.length.toString(8).padStart(11, '0'));
            put(156, kind);
            put(257, 'ustar\0' + '00');
            const room = new Uint8Array(Math.ceil(content.length / 512) * 512);
            room.set(content);
            blocks.push(header, room);
        };
        const record = (key, value) => {
            const rest = ' ' + key + '=' + value + '\n', size = text.encode(rest).length;
            let all = size + 1;
            while (String(all).length + size !== all) all++;
            return all + rest;
        };
        add('pax_global_header', 'g', record('comment', 'abc'));
        add(folder + '/', '5', '');
        add(folder + '/README.md', '0', 'hello');
        add(folder + '/empty', '0', '');
        add(folder + '/link', '2', '');
        add(folder + '/src/', '5', '');
        add(folder + '/src/Main.kt', '0', 'fun main() {}');
        add('abc.paxheader', 'x', record('path', folder + '/' + long));
        add('abc.data', '0', 'far down');
        blocks.push(new Uint8Array(1024));
        const stream = new Blob(blocks).stream().pipeThrough(new CompressionStream('gzip'));
        return new Uint8Array(await new Response(stream).arrayBuffer());
    })()""",
)
