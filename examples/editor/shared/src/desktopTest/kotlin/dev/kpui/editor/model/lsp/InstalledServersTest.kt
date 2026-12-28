package dev.kpui.editor.model.lsp

import com.sun.net.httpserver.HttpServer
import dev.kpui.editor.model.Document
import dev.kpui.editor.model.NioProjectFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The client against the servers for TypeScript, Python, Rust, Go, C#, and those for pages,
 * settings and shell scripts. A machine without one of
 * them skips its test, as [ClangdTest] does without clangd.
 */
class InstalledServersTest {
    @Test
    fun typescriptSaysWhatIsWrongAndImportsAName() {
        val source = "const n: number = \"no\";\ntwi\n"
        withServer("TypeScript 7", "main.ts", mapOf("main.ts" to source, "lib.ts" to LIB, "tsconfig.json" to """{"compilerOptions":{"strict":true}}""")) { lsp ->
            lsp.waitForError("not assignable")
            val list = lsp.completion(source.indexOf("twi") + 3)
            val twice = list.items.first { it.label == "twice" }
            assertEquals("import { twice } from \"./lib\";", lsp.resolve(twice).additionalEdits.single().newText.trim())
            // What was wrong goes once it is right.
            lsp.document.setCaret(source.indexOf("\"no\"") + 4)
            repeat(4) { lsp.document.backspace() }
            lsp.document.type("1")
            withTimeout(20_000) { while (lsp.diagnostics.any { "not assignable" in it.message }) delay(50) }
        }
    }

    @Test
    fun aFileAnotherProgramWritesChangesTheProblems() {
        // The library is not open here, and what it exports comes and goes, as with another branch.
        val source = "import { twice } from \"./lib\";\n\ntwice(3);\n"
        withServer("TypeScript 7", "main.ts", mapOf("main.ts" to source, "tsconfig.json" to "{}")) { lsp ->
            lsp.waitForError("./lib")
            val lib = File(File(lsp.path).parentFile, "lib.ts")
            lib.writeText(LIB)
            withTimeout(20_000) { while (lsp.diagnostics.isNotEmpty()) delay(50) }
            lib.writeText(LIB.replace("twice", "thrice"))
            lsp.waitForError("twice")
        }
        val main = "package main\n\nfunc main() {\n\ttwice(3)\n}\n"
        withServer("gopls", "main.go", mapOf("go.mod" to "module x\n\ngo 1.22\n", "main.go" to main)) { lsp ->
            lsp.waitForError("twice")
            File(File(lsp.path).parentFile, "lib.go").writeText("package main\n\nfunc twice(x int) int { return 2 * x }\n")
            withTimeout(20_000) { while (lsp.diagnostics.isNotEmpty()) delay(50) }
        }
    }

    @Test
    fun javascriptUsesTheSameServer() {
        withServer("TypeScript 7", "main.js", mapOf("main.js" to "const text = \"a\";\ntext.\n")) { lsp ->
            withTimeout(20_000) { while (!lsp.isReady) delay(50) }
            assertTrue(lsp.completion(lsp.document.rope.toString().indexOf("text.") + 5).items.any { it.label == "toUpperCase" })
        }
    }

    @Test
    fun pythonKnowsThePackagesOfTheProject() {
        val source = "import only_here\n\nnumber: int = \"no\"\nonly_here.\n"
        val files = mapOf("main.py" to source, ".venv/lib/python3.12/site-packages/only_here.py" to "def twice(x: int) -> int:\n    return 2 * x\n")
        withServer("pyright", "main.py", files) { lsp ->
            lsp.waitForError("\"int\"")
            assertTrue(lsp.diagnostics.none { "could not be resolved" in it.message }, lsp.diagnostics.toString())
            assertTrue(lsp.completion(source.indexOf("only_here.\n") + 10).items.any { it.label == "twice" })
        }
    }

    @Test
    fun rustAnalyzerSaysWhatIsWrong() {
        val files = mapOf(
            "Cargo.toml" to "[package]\nname = \"x\"\nversion = \"0.1.0\"\nedition = \"2021\"\n",
            "src/main.rs" to "fn twice(x: i32) -> i32 { 2 * x }\n\nfn main() {\n    let n: i32 = \"no\";\n    println!(\"{}\", twice(3) + n);\n}\n",
        )
        withServer("rust-analyzer", "src/main.rs", files) { lsp ->
            lsp.waitForError("i32")
            assertEquals(1, lsp.diagnostics.count { it.severity == Severity.Error }, "the compiler's and its own word on one mistake: ${lsp.diagnostics}")
        }
    }

    @Test
    fun goplsSaysWhatIsWrong() {
        val source = "package main\n\nimport \"fmt\"\n\nfunc main() {\n\tvar n int = \"no\"\n\tfmt.Println(n)\n}\n"
        withServer("gopls", "main.go", mapOf("go.mod" to "module x\n\ngo 1.22\n", "main.go" to source)) { lsp ->
            lsp.waitForError("\"no\"")
            assertTrue(lsp.completion(source.indexOf("Println") + 5).items.any { it.label.startsWith("Println") })
        }
    }

    @Test
    fun implementationsAndTypesAreFound() {
        val source = "package main\n\ntype Shape interface{ Area() int }\n\ntype Box struct{}\n\nfunc (b Box) Area() int { return 1 }\n\nvar one Shape = Box{}\n"
        withServer("gopls", "main.go", mapOf("go.mod" to "module x\n\ngo 1.22\n", "main.go" to source)) { lsp ->
            withTimeout(60_000) { while (!lsp.isReady) delay(50) }
            assertEquals(listOf(4), withTimeout(60_000) { lsp.implementation(source.indexOf("Shape")) }.map { it.range.start.line })
            assertEquals(listOf(2), lsp.typeDefinition(source.indexOf("one")).map { it.range.start.line })
        }
        val script = "interface Shape { area(): number }\nclass Box implements Shape { area() { return 1 } }\nconst one: Shape = new Box();\n"
        withServer("TypeScript 7", "main.ts", mapOf("main.ts" to script)) { lsp ->
            withTimeout(60_000) { while (!lsp.isReady) delay(50) }
            assertTrue(lsp.implementation(script.indexOf("Shape")).any { it.range.start.line == 1 })
            assertEquals(listOf(0), lsp.typeDefinition(script.indexOf("one")).map { it.range.start.line })
        }
    }

    @Test
    fun namesOfParametersComeAsHints() {
        // A variable says itself what it is, so only the literals have a name before them.
        val go = "package main\n\nfunc add(a int, name string) int { return a }\n\nfunc main() {\n\tx := add(1, \"b\")\n\tadd(x, \"c\")\n}\n"
        withServer("gopls", "main.go", mapOf("go.mod" to "module x\n\ngo 1.22\n", "main.go" to go)) { lsp -> hasHints(lsp, "a:", "name:", "name:") }
        val script = "function add(a: number, name: string) { return a }\nconst x = add(1, \"b\");\nadd(x, \"c\");\n"
        withServer("TypeScript 7", "main.ts", mapOf("main.ts" to script, "tsconfig.json" to "{}")) { lsp -> hasHints(lsp, "a:", "name:", "name:") }
        val python = "def add(a: int, name: str): return a\nx = add(1, \"b\")\nadd(x, \"c\")\n"
        withServer("pyright", "main.py", mapOf("main.py" to python)) { lsp -> if (lsp.capabilities.inlayHints) hasHints(lsp, "a=", "name=", "name=") }
    }

    private suspend fun hasHints(lsp: LspDocument, vararg labels: String) {
        lsp.wantsHints = true
        withTimeout(60_000) { while (lsp.inlayHints.count < labels.size) delay(50) }
        assertEquals(labels.toList(), (0 until lsp.inlayHints.count).map { lsp.inlayHints.label(it) })
    }

    @Test
    fun newNamesOfFilesAreFollowed() {
        val main = "import { twice } from \"./lib\";\nimport { far } from \"./deep/far\";\n\ntwice(far);\n"
        val files = mapOf("main.ts" to main, "lib.ts" to "import { far } from \"./deep/far\";\n$LIB", "deep/far.ts" to "export const far = 1;\n", "tsconfig.json" to "{}")
        withService("TypeScript 7", "main.ts", files) { service, lsp ->
            val folder = File(lsp.path).parent
            withTimeout(60_000) { while (!lsp.isReady) delay(50) }
            assertTrue(service.tellsRenames(listOf("$folder/lib.ts")) && !service.tellsRenames(listOf("$folder/notes.txt")))
            suspend fun after(from: String, to: String, vararg moved: String): Map<String, String> {
                val edit = withTimeout(60_000) { service.willRename(listOf("$folder/$from" to "$folder/$to"), moved.map { "$folder/$it" }) }
                return edit.changes.entries.associate { (uri, edits) -> uri.substringAfterLast('/') to applyEdits(files.entries.first { it.key.endsWith(uri.substringAfterLast('/')) }.value, edits).lines().first { "import" in it && "./" in it && it !in files.values.joinToString("\n") } }
            }
            assertEquals(mapOf("main.ts" to "import { twice } from \"./deep/twice\";", "lib.ts" to "import { far } from \"./far\";"), after("lib.ts", "deep/twice.ts", "lib.ts"))
            assertEquals(mapOf("main.ts" to "import { far } from \"./near/far\";", "lib.ts" to "import { far } from \"./near/far\";"), after("deep", "near", "deep/far.ts"))
        }
        val rust = mapOf("Cargo.toml" to "[package]\nname = \"x\"\nversion = \"0.1.0\"\nedition = \"2021\"\n", "src/main.rs" to "mod tea;\n\nfn main() {\n    tea::brew();\n}\n", "src/tea.rs" to "pub fn brew() {}\n")
        withService("rust-analyzer", "src/main.rs", rust) { service, lsp ->
            val folder = File(lsp.path).parent
            // It answers with nothing until it has read the project.
            withTimeout(60_000) {
                while (true) {
                    val edits = service.willRename(listOf("$folder/tea.rs" to "$folder/cup.rs"), listOf("$folder/tea.rs")).changes[lsp.uri]
                    if (edits != null && edits.size == 2) return@withTimeout assertEquals("mod cup;\n\nfn main() {\n    cup::brew();\n}\n", applyEdits(rust.getValue("src/main.rs"), edits))
                    delay(200)
                }
            }
        }
    }

    @Test
    fun callsAreFound() {
        val go = "package main\n\nfunc low() int { return 1 }\n\nfunc mid() int { return low() + low() }\n\nfunc main() { mid() }\n"
        withServer("gopls", "main.go", mapOf("go.mod" to "module x\n\ngo 1.22\n", "main.go" to go)) { lsp -> findsCalls(lsp, go) }
        val script = "function low() { return 1 }\n\nfunction mid() { return low() + low() }\n\nfunction main() { mid() }\n"
        withServer("TypeScript 7", "main.ts", mapOf("main.ts" to script)) { lsp -> findsCalls(lsp, script) }
        val python = "def low():\n    return 1\n\ndef mid():\n    return low() + low()\n\ndef main():\n    mid()\n"
        withServer("pyright", "main.py", mapOf("main.py" to python)) { lsp -> findsCalls(lsp, python) }
    }

    private suspend fun findsCalls(lsp: LspDocument, source: String) {
        withTimeout(60_000) { while (!lsp.isReady) delay(50) }
        val low = withTimeout(60_000) { lsp.callHierarchy(source.indexOf("low")) }.single()
        assertEquals("low", low.name)
        val callers = HierarchyTree(low, HierarchySide.Callers, lsp::around)
        callers.open(callers.top)
        val mid = callers.rows()[1]
        assertEquals("mid" to 2, mid.item.name to mid.call!!.places.size)
        callers.open(mid)
        assertEquals(listOf("low", "mid", "main"), callers.rows().map { it.item.name })
        val callees = HierarchyTree(mid.item, HierarchySide.Callees, lsp::around)
        callees.open(callees.top)
        assertEquals(listOf("mid", "low"), callees.rows().map { it.item.name })
    }

    @Test
    fun typesAreFound() {
        withServer("clangd", "main.cpp", mapOf("main.cpp" to "struct Base {};\nstruct Middle : Base {};\nstruct Low : Middle {};\n")) { lsp ->
            findsTypes(lsp, "struct Base {};\nstruct ".length, listOf("Low"), listOf("Base"))
        }
        val go = "package main\n\ntype Base interface{ A() }\n\ntype Middle interface {\n\tBase\n\tB()\n}\n\ntype Low struct{}\n\nfunc (Low) A() {}\nfunc (Low) B() {}\n\nfunc main() {}\n"
        withServer("gopls", "main.go", mapOf("go.mod" to "module x\n\ngo 1.22\n", "main.go" to go)) { lsp -> findsTypes(lsp, go.indexOf("Middle"), listOf("Low"), listOf("Base")) }
        val project = "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><TargetFramework>net8.0</TargetFramework></PropertyGroup></Project>\n"
        val sharp = "class Base { }\nclass Middle : Base { }\nclass Low : Middle { }\n"
        withServer("csharp-ls", "Main.cs", mapOf("x.csproj" to project, "Main.cs" to sharp)) { lsp -> findsTypes(lsp, sharp.indexOf("Middle"), listOf("Low"), listOf("Base")) }
    }

    private suspend fun findsTypes(lsp: LspDocument, middle: Int, below: List<String>, above: List<String>) {
        withTimeout(60_000) { while (!lsp.isReady) delay(50) }
        // A server that still reads the project knows of no type.
        var item: HierarchyItem? = null
        withTimeout(60_000) {
            while (item == null) {
                item = lsp.typeHierarchy(middle).firstOrNull()
                if (item == null) delay(200)
            }
        }
        assertEquals("Middle", item!!.name)
        for ((side, names) in listOf(HierarchySide.Subtypes to below, HierarchySide.Supertypes to above)) {
            val tree = HierarchyTree(item, side, lsp::around)
            tree.open(tree.top)
            assertEquals(names, tree.top.calls!!.map { it.item.name }, "$side")
        }
    }

    @Test
    fun csharpSaysWhatIsWrong() {
        val project = "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net8.0</TargetFramework></PropertyGroup></Project>\n"
        withServer("csharp-ls", "Main.cs", mapOf("x.csproj" to project, "Main.cs" to "class Program { static void Main() { int n = \"no\"; } }\n")) { lsp ->
            lsp.waitForError("int")
            assertEquals(1, lsp.diagnostics.count { it.severity == Severity.Error }, lsp.diagnostics.toString())
        }
    }

    @Test
    fun pagesAndStylesHaveTheirServers() {
        val style = "a {\n  colr: red;\n  background-c\n}\n"
        withServer("CSS", "a.css", mapOf("a.css" to style)) { lsp ->
            withTimeout(20_000) { while (lsp.diagnostics.none { "colr" in it.message }) delay(50) }
            val color = lsp.completion(style.indexOf("background-c") + 12).items.first { it.label == "background-color" }
            assertEquals("background-color: ;", color.edit!!.newText)
            assertTrue("$" in color.snippet!!, color.snippet)
            assertEquals("editor.action.triggerSuggest", color.command?.command)
        }
        val page = "<body>\n<a hr></a>\n<style>a { colr: red }</style>\n<p>one</p></body>\n"
        withServer("HTML", "a.html", mapOf("a.html" to page)) { lsp ->
            withTimeout(20_000) { while (!lsp.isReady) delay(50) }
            val href = lsp.completion(page.indexOf("hr") + 2).items.first { it.label == "href" }
            assertEquals("href=\"\"", href.edit!!.newText)
            withTimeout(20_000) { while (lsp.diagnostics.none { "colr" in it.message }) delay(50) }
            assertTrue(lsp.capabilities.formatting, "the server formats when told to")
        }
    }

    @Test
    fun settingsAndScriptsHaveTheirServers() {
        withServer("JSON", "a.json", mapOf("a.json" to "{\n  // why\n  \"a\": 1,\n}\n")) { lsp ->
            withTimeout(20_000) { while (lsp.diagnostics.none { "Comments" in it.message }) delay(50) }
        }
        // Where comments are allowed nothing is wrong with one; the missing value still is.
        withServer("JSON", "tsconfig.json", mapOf("tsconfig.json" to "{\n  // why\n  \"a\": \n}\n")) { lsp ->
            withTimeout(20_000) { while (lsp.diagnostics.isEmpty()) delay(50) }
            assertTrue(lsp.diagnostics.none { "Comments" in it.message }, lsp.diagnostics.toString())
        }
        withServer("YAML", "a.yaml", mapOf("a.yaml" to "a: 1\na: 2\n")) { lsp -> lsp.waitForError("unique") }
        val script = "greet() { echo hi; }\ngre\n"
        withServer("bash-language-server", "a.sh", mapOf("a.sh" to script)) { lsp ->
            withTimeout(20_000) { while (!lsp.isReady) delay(50) }
            withTimeout(20_000) { while (lsp.completion(script.length - 1).items.none { it.label == "greet" }) delay(200) }
        }
    }

    @Test
    fun whatAFileNamesOnTheWebIsNotLoaded() {
        val asked = AtomicInteger()
        val web = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        web.createContext("/") { exchange ->
            asked.incrementAndGet()
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        web.start()
        try {
            val schema = "http://127.0.0.1:${web.address.port}/schema.json"
            // A mistake of its own shows that the server is through with the file.
            withServer("JSON", "a.json", mapOf("a.json" to "{\n  \"\$schema\": \"$schema\",\n  \"a\": 1,,\n}\n")) { lsp ->
                withTimeout(20_000) { while (lsp.diagnostics.isEmpty()) delay(50) }
                assertTrue(lsp.diagnostics.none { "schema" in it.message }, lsp.diagnostics.toString())
            }
            withServer("YAML", "a.yaml", mapOf("a.yaml" to "# yaml-language-server: \$schema=$schema\na: 1\na: 2\n")) { lsp ->
                lsp.waitForError("unique")
                assertTrue(lsp.diagnostics.none { "schema" in it.message }, lsp.diagnostics.toString())
            }
            assertEquals(0, asked.get())
        } finally {
            web.stop(0)
        }
    }

    private suspend fun LspDocument.waitForError(text: String) = withTimeout(120_000) {
        while (diagnostics.none { it.severity == Severity.Error && text in it.message }) delay(50)
    }

    // The [files] in a folder of their own and [open] of them with the default server called [name].
    private fun withServer(name: String, open: String, files: Map<String, String>, test: suspend (LspDocument) -> Unit) = withService(name, open, files) { _, lsp -> test(lsp) }

    // rustup puts a rust-analyzer on the path that only says that there is none until the component is added.
    private fun isOnlyRustups(name: String): Boolean {
        val asked = runCatching { ProcessBuilder(name, "--version").redirectErrorStream(true).start() }.getOrNull() ?: return false
        asked.inputStream.readAllBytes()
        return asked.waitFor() != 0
    }

    private fun withService(name: String, open: String, files: Map<String, String>, test: suspend (LanguageService, LspDocument) -> Unit) {
        if (name == "rust-analyzer" && isOnlyRustups(name)) return println("$name is not installed; skipped")
        val folder = Files.createTempDirectory("kpui-server").toFile().canonicalFile
        try {
            for ((path, text) in files) File(folder, path).apply { parentFile.mkdirs() }.writeText(text)
            runBlocking {
                val scope = CoroutineScope(coroutineContext + SupervisorJob())
                val service = LanguageService(folder.path, ProcessLspTransport.defaults { }, files = NioProjectFs) { scope }
                try {
                    val path = File(folder, open).path
                    val lsp = service.attach(path, Document(files.getValue(open)))!!
                    withTimeout(60_000) { while (service.stateFor(path) is ServerState.Starting) delay(20) }
                    val state = service.stateFor(path)
                    // Nothing is said of an extra one that is missing.
                    val isMissing = state == null || state is ServerState.Failed && state.isMissing
                    if (isMissing) println("$name is not installed; skipped")
                    else if (state is ServerState.Failed) error("${state.reason}: ${state.details}")
                    else test(service, lsp)
                    service.stop()
                } finally {
                    scope.cancel()
                }
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    private companion object {
        const val LIB = "export function twice(x: number): number { return 2 * x; }\n"
    }
}
