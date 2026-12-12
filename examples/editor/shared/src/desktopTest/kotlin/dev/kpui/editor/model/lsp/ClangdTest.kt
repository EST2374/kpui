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

/**
 * The client against a real server: clangd, over a process's standard input and output. A
 * machine without clangd skips it (CI installs none); it is what shows that the framing, the
 * handshake and the positions agree with a server written by someone else.
 */
class ClangdTest {
    // Windows names the temporary folder in its short form (C:\Users\RUNNER~1\...); clangd
    // can resolve it to the long one and then report each use twice, once under each name.
    private fun tempFolder(): File = Files.createTempDirectory("kpui-lsp").toFile().canonicalFile

    @Test
    fun clangdReportsProblemsHoversAndFindsDeclarations() {
        if (ProcessLspTransport.find("clangd") == null) {
            println("clangd is not installed; skipped")
            return
        }
        val folder = tempFolder()
        try {
            val source = "int twice(int x) { return 2 * x; }\n\nint main(void) {\n    int y = twice(3);\n    return z;\n}\n"
            File(folder, "main.c").writeText(source)
            runBlocking {
                val scope = CoroutineScope(coroutineContext + SupervisorJob())
                val service = LanguageService(folder.path, ProcessLspTransport.defaults()) { scope }
                val document = Document(source)
                val lsp = service.attach(File(folder, "main.c").path, document)!!
                withTimeout(30_000) {
                    while (lsp.diagnostics.isEmpty()) delay(50)
                }
                val undeclared = lsp.diagnostics.single { it.severity == Severity.Error }
                assertTrue("z" in undeclared.message, undeclared.message)
                assertEquals(LspPosition(4, 11), undeclared.range.start)

                val call = source.indexOf("twice(3)") + 1
                val hover = lsp.hover(call)
                assertTrue(hover != null && "twice" in hover.text, "hover: $hover")
                val declaration = lsp.definition(call).single()
                assertEquals(LspPosition(0, 4), declaration.range.start)
                assertEquals(File(folder, "main.c").canonicalPath, File(service.pathOf(declaration.uri)!!).canonicalPath)

                // Fixing the error by typing clears it.
                document.setCaret(source.indexOf("return z") + 7)
                document.deleteForward()
                document.type("y")
                withTimeout(30_000) {
                    while (lsp.diagnostics.any { it.severity == Severity.Error }) delay(50)
                }
                service.stop()
                scope.cancel()
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun clangdCompletesFindsUsagesRenamesAndColours() {
        if (ProcessLspTransport.find("clangd") == null) {
            println("clangd is not installed; skipped")
            return
        }
        val folder = tempFolder()
        try {
            val source = "int twice(int x) { return 2 * x; }\n\nint main(void) {\n    int y = twi;\n    return twice(y);\n}\n"
            File(folder, "main.c").writeText(source)
            runBlocking {
                val scope = CoroutineScope(coroutineContext + SupervisorJob())
                val service = LanguageService(folder.path, ProcessLspTransport.defaults()) { scope }
                val document = Document(source)
                val lsp = service.attach(File(folder, "main.c").path, document)!!
                withTimeout(30_000) {
                    while (lsp.diagnostics.isEmpty() || lsp.semanticTokens.count == 0) delay(50)
                }
                // clangd colours the declaration's name as a function and its parameter as one.
                val line = lsp.semanticTokens.describe(0)
                assertTrue("Function@4..9" in line && "Parameter@14..15" in line, line)

                val completion = lsp.completion(source.indexOf("twi;") + 3)
                assertTrue(completion.items.any { it.filterText == "twice" }, completion.items.take(5).toString())

                val call = source.indexOf("twice(y)") + 1
                assertEquals(listOf(0, 4), lsp.references(call).map { it.range.start.line }.sorted())

                val (range, name) = lsp.prepareRename(call)!!
                assertEquals("twice", name)
                assertEquals(source.indexOf("twice(y)"), range.first)
                val edit = lsp.rename(call, "double_it")!!
                document.applyEdits(edit.changes.values.single())
                val renamed = document.rope.toString()
                assertTrue("int double_it(int x)" in renamed && "return double_it(y)" in renamed, renamed)
                service.stop()
                scope.cancel()
            }
        } finally {
            folder.deleteRecursively()
        }
    }
}
