package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Document
import dev.kpui.editor.model.NioProjectFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The client against the servers for TypeScript, Python, Rust, Go and C#. A machine without one of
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
    fun csharpSaysWhatIsWrong() {
        val project = "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><OutputType>Exe</OutputType><TargetFramework>net8.0</TargetFramework></PropertyGroup></Project>\n"
        withServer("csharp-ls", "Main.cs", mapOf("x.csproj" to project, "Main.cs" to "class Program { static void Main() { int n = \"no\"; } }\n")) { lsp ->
            lsp.waitForError("int")
            assertEquals(1, lsp.diagnostics.count { it.severity == Severity.Error }, lsp.diagnostics.toString())
        }
    }

    private suspend fun LspDocument.waitForError(text: String) = withTimeout(120_000) {
        while (diagnostics.none { it.severity == Severity.Error && text in it.message }) delay(50)
    }

    // The [files] in a folder of their own and [open] of them with the default server called [name].
    private fun withServer(name: String, open: String, files: Map<String, String>, test: suspend (LspDocument) -> Unit) {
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
                    if (state is ServerState.Failed && state.isMissing) println("$name is not installed; skipped")
                    else if (state is ServerState.Failed) error("${state.reason}: ${state.details}")
                    else test(lsp)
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
