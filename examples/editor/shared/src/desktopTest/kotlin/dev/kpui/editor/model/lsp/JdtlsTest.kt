package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Document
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

/** The client against Eclipse's Java server; a machine without `jdtls` skips it, as [ClangdTest] does without clangd. */
class JdtlsTest {
    @Test
    fun jdtlsReportsProblemsCompletesAndRenames() {
        if (ProcessLspTransport.find("jdtls") == null) {
            println("jdtls is not installed; skipped")
            return
        }
        // A folder of sources alone, without a build file, as one starts at school.
        val folder = Files.createTempDirectory("kpui-java").toFile().canonicalFile
        try {
            val source = "import java.util.List;\n\npublic class Main {\n    static int twice(int x) { return 2 * x; }\n\n" +
                "    public static void main(String[] args) {\n        Person p = new Person(\"Ada\");\n        int y = twice(3);\n        System.out.println(p.);\n        int z = \"no\";\n    }\n}\n"
            File(folder, "Main.java").writeText(source)
            File(folder, "Person.java").writeText("public class Person {\n    private final String name;\n\n    public Person(String name) { this.name = name; }\n\n    public String getName() { return name; }\n}\n")
            runBlocking {
                val scope = CoroutineScope(coroutineContext + SupervisorJob())
                val service = LanguageService(folder.path, ProcessLspTransport.defaults(::println)) { scope }
                val document = Document(source)
                val lsp = service.attach(File(folder, "Main.java").path, document)!!
                withTimeout(120_000) {
                    while (lsp.diagnostics.none { "String" in it.message && it.severity == Severity.Error }) delay(100)
                }
                val completion = lsp.completion(source.indexOf("p.)") + 2)
                assertTrue(completion.items.any { it.filterText.startsWith("getName") || it.label.startsWith("getName") }, completion.items.take(5).toString())
                // It renames only in code without syntax errors, so the call is typed to its end first.
                document.setCaret(source.indexOf("p.)") + 2)
                document.type("getName()")
                val call = document.rope.toString().indexOf("twice(3)") + 1
                assertTrue("getName" in (lsp.hover(document.rope.toString().indexOf("getName") + 1)?.text ?: ""))
                assertEquals(LspPosition(3, 15), lsp.definition(call).single().range.start)
                val edit = lsp.rename(call, "doubled")!!
                document.applyEdits(edit.changes.values.single())
                val renamed = document.rope.toString()
                assertTrue("static int doubled(int x)" in renamed && "int y = doubled(3)" in renamed, renamed)
                service.stop()
                scope.cancel()
            }
        } finally {
            folder.deleteRecursively()
        }
    }
}
