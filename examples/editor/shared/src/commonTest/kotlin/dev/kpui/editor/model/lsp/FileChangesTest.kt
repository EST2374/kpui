package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Document
import dev.kpui.editor.model.MemoryFs
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What changes on the disk reaches the servers that want to hear of it. */
class FileChangesTest {
    @Test
    fun patternsAreThoseOfTheProtocol() {
        fun matches(pattern: String, path: String) = Regex(FileWish.regexOf(pattern)).matches(path)
        assertTrue(matches("**/*.go", "/work/app/main.go"))
        assertTrue(matches("**/*.go", "main.go"))
        assertFalse(matches("**/*.go", "/work/main.go.bak"))
        assertTrue(matches("*.{js,ts}", "a.ts") && matches("*.{js,ts}", "b.js"))
        assertFalse(matches("*.{js,ts}", "src/a.ts"), "a star stays within a part of the path")
        assertTrue(matches("/work/**", "/work/a/b.txt"))
        assertTrue(matches("**/{go.mod,go.sum,*.go}", "/w/go.mod"))
        assertFalse(matches("**/go.mod", "/w/goXmod"))
        assertTrue(matches("f?le[0-9].[!a-c]", "file7.d"))
        assertFalse(matches("f?le[0-9].[!a-c]", "file7.b"))
        assertTrue(matches("a+b (1)", "a+b (1)"))
        // What is written wrong is no wish, or an odd one, but no exception.
        for (odd in listOf("{a,b", "a}", "[", "[]", "[a", "[!]", "[!!]", "[z-a]", "[-]", "***", "\\", "(", "[[a]]", "")) FileWish.from(mapOf("globPattern" to odd)) { null }
        assertEquals(null, FileWish.from(mapOf("globPattern" to "[z-a]")) { null })
    }

    @Test
    fun aServerHearsOfTheFilesItAskedFor() = runTest {
        val fs = MemoryFs(
            "/work/app/src/A.kt" to "a", "/work/app/src/B.kt" to "b", "/work/app/notes.txt" to "n",
            "/work/app/build/Made.kt" to "m",
        ).apply { watchesProjects = true }
        val (client, end) = MemoryTransport.pair()
        val server = FakeLanguageServer(end)
        server.start(backgroundScope)
        val spec = LanguageServerSpec("Fake", mapOf(".kt" to "kotlin")) { client }
        val service = LanguageService("/work/app", listOf(spec), files = fs) { backgroundScope }
        service.attach("/work/app/src/A.kt", Document("a"))
        runCurrent()
        assertEquals(true, server.messages.first()["params"]["capabilities"]["workspace"]["didChangeWatchedFiles"]["dynamicRegistration"])
        assertTrue(fs.watchers.isEmpty(), "nobody asked yet")
        fun wish(id: Int, pattern: Any, kind: Int? = null) = mapOf("registrations" to listOf(mapOf(
            "id" to "w$id", "method" to "workspace/didChangeWatchedFiles",
            "registerOptions" to mapOf("watchers" to listOf(mapOf("globPattern" to pattern) + if (kind == null) emptyMap() else mapOf("kind" to kind))),
        )))
        server.request(1, "client/registerCapability", wish(1, "**/*.kt"))
        // Only when it is removed, and by its place below a folder.
        server.request(2, "client/registerCapability", wish(2, mapOf("baseUri" to "file:///work/app", "pattern" to "*.txt"), kind = 4))
        runCurrent()
        assertEquals(setOf("/work/app", "/work/app/src"), fs.watchers.keys, "not what a build writes")

        fun heard(): List<Pair<String, Int?>> {
            val told = server.messages.filter { it["method"] == "workspace/didChangeWatchedFiles" }
            server.messages.clear()
            return told.flatMap { it["params"]["changes"].asList()!! }.map { it["uri"].asString()!!.removePrefix("file:///work/app/") to it["type"].asInt() }.sortedBy { it.first }
        }
        fun wait() {
            advanceTimeBy(250)
            runCurrent()
        }
        heard()
        fs.write("/work/app/src/A.kt", "aa")
        fs.write("/work/app/src/A.kt", "aaa")
        fs.write("/work/app/src/C.kt", "c")
        fs.write("/work/app/notes.txt", "nn")
        wait()
        assertEquals(listOf("src/A.kt" to 2, "src/C.kt" to 1), heard())

        // A new folder with what is in it, a file that goes, one that came and went.
        fs.contents["/work/app/more/deep/D.kt"] = "d"
        fs.contents["/work/app/more/E.txt"] = "e"
        fs.changed("/work/app/more")
        fs.contents.remove("/work/app/src/B.kt")
        fs.changed("/work/app/src/B.kt")
        fs.changed("/work/app/src/Passing.kt")
        fs.contents.remove("/work/app/notes.txt")
        fs.changed("/work/app/notes.txt")
        wait()
        assertEquals(listOf("more/deep/D.kt" to 1, "notes.txt" to 3, "src/B.kt" to 3), heard())
        assertTrue("/work/app/more/deep" in fs.watchers)

        // The folder goes with all of its files, and nobody watches it any more.
        fs.contents.keys.removeAll { it.startsWith("/work/app/more/") }
        fs.changed("/work/app/more")
        wait()
        assertEquals(listOf("more/deep/D.kt" to 3), heard())
        assertTrue(fs.watchers["/work/app/more/deep"].isNullOrEmpty())

        // Taken back, the wish counts no more.
        server.request(3, "client/unregisterCapability", mapOf("unregisterations" to listOf(mapOf("id" to "w1", "method" to "workspace/didChangeWatchedFiles"))))
        fs.write("/work/app/src/A.kt", "x")
        wait()
        assertEquals(emptyList(), heard())
        service.stop()
        assertTrue(fs.watchers.values.all { it.isEmpty() })
    }

    @Test
    fun whereNothingIsWatchedTheServerIsNotPromisedAnything() = runTest {
        val (client, end) = MemoryTransport.pair()
        val server = FakeLanguageServer(end)
        server.start(backgroundScope)
        LanguageService("/work/app", listOf(LanguageServerSpec("Fake", mapOf(".kt" to "kotlin")) { client }), files = MemoryFs()) { backgroundScope }
            .attach("/work/app/A.kt", Document("a"))
        runCurrent()
        assertEquals(null, server.messages.first()["params"]["capabilities"]["workspace"]["didChangeWatchedFiles"])
    }
}
