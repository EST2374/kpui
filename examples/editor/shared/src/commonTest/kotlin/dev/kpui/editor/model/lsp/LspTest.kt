package dev.kpui.editor.model.lsp

import dev.kpui.editor.model.Document
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The language server client of stage E3 against a server in memory. */
class LspTest {
    @Test
    fun jsonReadsAndWritesWhatTheProtocolSends() {
        val text = """{"a":[1,-2.5,true,false,null],"b":{"c":"x\"y\\z\n\u00e4"},"e":1e3,"empty":{},"none":[]}"""
        val value = Json.parse(text)
        assertEquals(listOf(1L, -2.5, true, false, null), value["a"])
        assertEquals("x\"y\\z\nä", value["b"]["c"])
        assertEquals(1000.0, value["e"])
        assertEquals(value, Json.parse(Json.write(value)))
        assertEquals("""{"s":"tab\there","n":3,"f":0.5}""", Json.write(mapOf("s" to "tab\there", "n" to 3, "f" to 0.5f)))
        assertFailsWith<IllegalArgumentException> { Json.parse("{\"a\":1,}") }
        assertFailsWith<IllegalArgumentException> { Json.parse("[1] 2") }
    }

    @Test
    fun bracketsWithoutEndAreNoJsonInsteadOfTheEndOfTheStack() {
        // What a connection sends before it has proved anything is read too: a hundred thousand
        // opening brackets used up the stack, which neither the host nor a client catches.
        assertFailsWith<IllegalArgumentException> { Json.parse("[".repeat(100_000)) }
        assertFailsWith<IllegalArgumentException> { Json.parse("{\"a\":".repeat(100_000)) }
        assertFailsWith<IllegalArgumentException> { Json.parse("[{\"a\":".repeat(50_000)) }
        // As deep as code nests is read as before.
        val deep = "[".repeat(200) + "1" + "]".repeat(200)
        assertEquals(deep, Json.write(Json.parse(deep)))
        // The count is of what is open, not of what was: many small arrays in a row are fine.
        assertEquals(2_000, (Json.parse("[" + "[[]],".repeat(1_999) + "[[]]]") as List<*>).size)
    }

    @Test
    fun framingCountsBytesAndTakesMessagesInAnyPieces() {
        val messages = listOf("""{"a":"äöü"}""", """{"b":"😀"}""", "{}")
        val bytes = messages.map { ContentLengthFraming.frame(it) }.reduce { a, b -> a + b }
        assertTrue(bytes.decodeToString().startsWith("Content-Length: 14\r\n\r\n"), "the length counts UTF-8 bytes")
        // Byte by byte, then all at once: the same messages.
        val decoder = ContentLengthFraming.Decoder()
        val one = ArrayList<String>()
        for (i in bytes.indices) one += decoder.feed(bytes, i, 1)
        assertEquals(messages, one)
        assertEquals(messages, ContentLengthFraming.Decoder().feed(bytes))
    }

    @Test
    fun aMessageOfTheLargestLengthIsNotThereYet() {
        val decoder = ContentLengthFraming.Decoder()
        assertEquals(emptyList(), decoder.feed("Content-Length: ${Int.MAX_VALUE}\r\n\r\n{}".encodeToByteArray()))
        assertEquals(emptyList(), decoder.feed("{}".encodeToByteArray()))
    }

    @Test
    fun fileUrisEncodeWhatAUriMayNotHold() {
        assertEquals("file:///home/me/my%20project/K%C3%A4se.kt", FileUris.uriOf("/home/me/my project/Käse.kt"))
        assertEquals("/home/me/my project/Käse.kt", FileUris.pathOf("file:///home/me/my%20project/K%C3%A4se.kt"))
        assertEquals("file:///C:/src/A.kt", FileUris.uriOf("C:\\src\\A.kt"))
        assertEquals("C:\\src\\A.kt", FileUris.pathOf("file:///C:/src/A.kt"))
        assertNull(FileUris.pathOf("jar:file:///x.jar!/A.class"))
    }

    private class Setup(val service: LanguageService, val server: FakeLanguageServer)

    private fun TestScope.setup(capabilities: Map<String, Any?>? = null, installed: Boolean = true): Setup {
        val (client, end) = MemoryTransport.pair()
        val server = if (capabilities == null) FakeLanguageServer(end) else FakeLanguageServer(end, capabilities)
        server.start(backgroundScope)
        val spec = LanguageServerSpec("Fake", mapOf(".kt" to "kotlin"), help = "Get it from somewhere") { if (installed) client else null }
        return Setup(LanguageService("/work/app", listOf(spec)) { backgroundScope }, server)
    }

    @Test
    fun theServerSeesEveryEditAsTheEditorMadeIt() = runTest {
        val (service, server) = setup().let { it.service to it.server }
        val document = Document("fun main() {\n    println(1)\n}\n")
        val lsp = service.attach("/work/app/Main.kt", document)!!
        assertEquals(ServerState.Starting::class, service.stateFor("/work/app/Main.kt")!!::class)
        runCurrent()
        assertIs<ServerState.Running>(service.stateFor("/work/app/Main.kt"))
        assertEquals(listOf("initialize", "initialized", "textDocument/didOpen"), server.methods)
        val uri = "file:///work/app/Main.kt"
        assertEquals(document.rope.toString(), server.texts[uri])

        fun check(what: String) {
            assertEquals(document.rope.toString(), server.texts[uri], "after $what")
        }
        // Typing, a line break with indentation, deleting, three carets, an input method, undo and redo.
        document.setCaret(document.rope.toString().indexOf("1)"))
        document.type("x + ")
        runCurrent(); check("typing")
        document.newline()
        runCurrent(); check("Enter")
        document.backspace(); document.backspace()
        runCurrent(); check("Backspace")
        document.setCaret(0); document.addCaretBelow(); document.addCaretBelow()
        document.type("// ")
        runCurrent(); check("three carets")
        document.setComposition("に"); document.setComposition("日本"); document.commitComposition("日本語")
        runCurrent(); check("composition")
        document.setComposition("x"); document.cancelComposition()
        runCurrent(); check("a cancelled composition")
        document.undo(); document.undo()
        runCurrent(); check("undo")
        document.redo()
        runCurrent(); check("redo")
        assertTrue(server.versions[uri]!! > 5, "every change has a version of its own")
        lsp.detach()
        runCurrent()
        assertEquals("textDocument/didClose", server.methods.last())
    }

    @Test
    fun aServerThatWantsTheWholeTextGetsIt() = runTest {
        val setup = setup(capabilities = mapOf("textDocumentSync" to 1))
        val document = Document("a\nb\n")
        setup.service.attach("/work/app/A.kt", document)
        runCurrent()
        document.setCaret(2)
        document.type("x")
        runCurrent()
        val change = setup.server.messages.last()["params"]["contentChanges"].asList()!!.single()
        assertNull(change["range"], "no range: the whole text")
        assertEquals("a\nxb\n", change["text"])
    }

    @Test
    fun diagnosticsReachTheirDocument() = runTest {
        val (service, server) = setup().let { it.service to it.server }
        val document = Document("val x: Int = \"no\"\n")
        val lsp = service.attach("/work/app/A.kt", document)!!
        var heard = 0
        lsp.onDiagnostics = { heard++ }
        runCurrent()
        server.publish("file:///work/app/A.kt",
            mapOf("range" to FakeLanguageServer.range(0, 13, to = 17), "severity" to 1, "message" to "Type mismatch", "source" to "fake"),
            mapOf("range" to FakeLanguageServer.range(0, 4, to = 5), "severity" to 2, "message" to "Unused variable"),
        )
        server.publish("file:///work/app/Other.kt", mapOf("range" to FakeLanguageServer.range(0, 0, to = 1), "message" to "elsewhere"))
        runCurrent()
        assertEquals(1, heard)
        assertEquals(listOf(Severity.Error, Severity.Warning), lsp.diagnostics.map { it.severity })
        assertEquals(listOf("Type mismatch"), lsp.diagnosticsAt(15).map { it.message })
        assertEquals(listOf("Unused variable"), lsp.diagnosticsAt(4).map { it.message })
        // A file opened after its diagnostics came gets them at once.
        val other = service.attach("/work/app/Other.kt", Document("x"))!!
        assertEquals(listOf("elsewhere"), other.diagnostics.map { it.message })
        // The project's problems: every file, open or not, by path.
        assertEquals(listOf("/work/app/A.kt" to 2, "/work/app/Other.kt" to 1), service.problems().map { it.path to it.diagnostics.size })
    }

    @Test
    fun aServerThatWantsToBeAskedForProblemsIsAsked() = runTest {
        val (service, server) = setup(capabilities = mapOf(
            "textDocumentSync" to mapOf("openClose" to true, "change" to 2, "save" to true),
            "diagnosticProvider" to mapOf("identifier" to "fake", "interFileDependencies" to true),
        )).let { it.service to it.server }
        val asked = ArrayList<String>()
        var busy = 1
        // One problem for each "no" in the text; the answer is named by the text it is about.
        server.answer = { method, params ->
            check(method == "textDocument/diagnostic") { method }
            assertEquals("fake", params["identifier"])
            if (busy-- > 0) throw FakeLanguageServer.Refused("Still reading the project", LspException.SERVER_CANCELLED)
            val uri = params["textDocument"]["uri"].asString()!!
            val text = server.texts[uri]!!
            asked += uri.substringAfterLast('/') + " after " + params["previousResultId"]
            if (params["previousResultId"] == text) {
                mapOf("kind" to "unchanged", "resultId" to text)
            } else {
                val found = Regex("no").findAll(text).map { mapOf("range" to FakeLanguageServer.range(0, it.range.first, to = it.range.last + 1), "message" to "No", "code" to 7) }
                mapOf("kind" to "full", "resultId" to text, "items" to found.toList())
            }
        }
        service.colourDelayMillis = 250
        val document = Document("a no")
        val lsp = service.attach("/work/app/A.kt", document)!!
        val other = service.attach("/work/app/B.kt", Document("no no"))!!
        advanceTimeBy(300)
        runCurrent()
        assertEquals(listOf("B.kt after null"), asked, "the first answer was that the server is busy")
        assertEquals(2, other.diagnostics.size)
        advanceTimeBy(600)
        assertEquals(listOf("B.kt after null", "A.kt after null"), asked, "a busy server is asked again")
        assertEquals(listOf(LspPosition(0, 2)), lsp.diagnostics.map { it.range.start })
        assertEquals(listOf("/work/app/A.kt" to 1, "/work/app/B.kt" to 2), service.problems().map { it.path to it.diagnostics.size })

        // Typing asks once, after a pause.
        asked.clear()
        document.setCaret(0)
        document.type("no ")
        advanceTimeBy(100)
        document.type("x ")
        advanceTimeBy(300)
        assertEquals(listOf("A.kt after a no"), asked)
        assertEquals(listOf(0, 7), lsp.diagnostics.map { it.range.start.character })

        // Another file can depend on one that was written, so all open ones are asked about.
        asked.clear()
        lsp.saved()
        advanceTimeBy(300)
        assertEquals(listOf("A.kt after no x a no", "B.kt after no no"), asked)
        assertEquals(2, other.diagnostics.size, "the answer that nothing changed keeps them")

        // What the server says on its own comes beside it, one mistake only once.
        server.publish("file:///work/app/A.kt",
            mapOf("range" to FakeLanguageServer.range(0, 0, to = 2), "message" to "The compiler says no", "code" to 7),
            mapOf("range" to FakeLanguageServer.range(0, 3, to = 4), "message" to "Short name", "code" to 8),
        )
        runCurrent()
        assertEquals(listOf("The compiler says no", "Short name", "No"), lsp.diagnostics.map { it.message })
        server.publish("file:///work/app/A.kt")
        runCurrent()
        assertEquals(listOf("No", "No"), lsp.diagnostics.map { it.message })

        // The server read something new: it asks to be asked.
        asked.clear()
        server.request(5, "workspace/diagnostic/refresh", null)
        advanceTimeBy(300)
        assertEquals(2, asked.size)

        // Nobody asks about a closed file, so its problems go with it.
        other.detach()
        assertEquals(listOf<String?>("/work/app/A.kt"), service.problems().map { it.path })
    }

    @Test
    fun aServerThatSaysEverythingByItselfIsNotAskedAnyMore() = runTest {
        val (service, server) = setup(capabilities = mapOf(
            "textDocumentSync" to mapOf("openClose" to true, "change" to 2),
            "diagnosticProvider" to emptyMap<String, Any?>(),
        )).let { it.service to it.server }
        fun problem(from: Int) = mapOf("range" to FakeLanguageServer.range(0, from, to = from + 2), "message" to "No", "code" to 7)
        server.answer = { _, _ -> mapOf("kind" to "full", "items" to listOf(problem(0))) }
        service.colourDelayMillis = 0
        val document = Document("no")
        val lsp = service.attach("/work/app/A.kt", document)!!
        val uri = "file:///work/app/A.kt"
        runCurrent()
        assertEquals(1, server.methods.count { it == "textDocument/diagnostic" })
        server.publish(uri, problem(0))
        runCurrent()
        assertEquals(1, lsp.diagnostics.size)
        document.type("a ")
        runCurrent()
        // It moved: only the new place counts, not also the one of the last answer.
        server.publish(uri, problem(2))
        runCurrent()
        assertEquals(listOf(2), lsp.diagnostics.map { it.range.start.character })
        assertEquals(1, server.methods.count { it == "textDocument/diagnostic" })
    }

    @Test
    fun requestsGoByOffsetAndComeBackAsLocations() = runTest {
        val (service, server) = setup().let { it.service to it.server }
        val document = Document("fun twice(x: Int) = 2 * x\nval y = twice(3)\n")
        val lsp = service.attach("/work/app/A.kt", document)!!
        runCurrent()
        server.answer = { method, params ->
            when (method) {
                "textDocument/hover" -> mapOf("contents" to mapOf("kind" to "markdown", "value" to "```kotlin\nfun twice(x: Int): Int\n```"))
                // A LocationLink, as servers with linkSupport answer.
                "textDocument/definition" -> listOf(mapOf(
                    "targetUri" to params["textDocument"]["uri"],
                    "targetRange" to FakeLanguageServer.range(0, 0, to = 25),
                    "targetSelectionRange" to FakeLanguageServer.range(0, 4, to = 9),
                ))
                "textDocument/references" -> listOf(
                    mapOf("uri" to "file:///work/app/A.kt", "range" to FakeLanguageServer.range(0, 4, to = 9)),
                    mapOf("uri" to "file:///work/app/A.kt", "range" to FakeLanguageServer.range(1, 8, to = 13)),
                )
                "textDocument/completion" -> mapOf("isIncomplete" to true, "items" to listOf(
                    mapOf(
                        "label" to "twice", "kind" to 3, "detail" to "(x: Int): Int", "insertTextFormat" to 2, "insertText" to "twice(\${1:x})",
                        "additionalTextEdits" to listOf(mapOf("range" to FakeLanguageServer.range(0, 0, to = 0), "newText" to "import a.b\n")),
                    ),
                ))
                else -> null
            }
        }
        val call = document.rope.toString().indexOf("twice(3)") + 2
        val hover = async { lsp.hover(call) }
        runCurrent()
        assertEquals("fun twice(x: Int): Int", hover.await()?.text)
        val asked = server.messages.last { it["method"] == "textDocument/hover" }
        assertEquals(LspPosition(1, 10), LspPosition.from(asked["params"]["position"]))

        val definition = async { lsp.definition(call) }
        runCurrent()
        assertEquals(listOf(LspLocation("file:///work/app/A.kt", LspRange(LspPosition(0, 4), LspPosition(0, 9)))), definition.await())
        val usages = async { lsp.references(call) }
        runCurrent()
        assertEquals(2, usages.await().size)
        val completion = async { lsp.completion(call) }
        runCurrent()
        val list = completion.await()
        assertTrue(list.isIncomplete)
        assertEquals("twice(x)", list.items.single().insertText, "a snippet's placeholders become their names")
        assertEquals("import a.b\n", list.items.single().additionalEdits.single().newText)
    }

    @Test
    fun aLargeCompletionListArrivesSorted() = runTest {
        val (service, server) = setup().let { it.service to it.server }
        val document = Document("val y = t\n")
        val lsp = service.attach("/work/app/A.kt", document)!!
        runCurrent()
        // Large enough to be parsed and sorted on another thread (about 60 KB), in reverse order.
        server.answer = { method, _ ->
            if (method != "textDocument/completion") null
            else mapOf("isIncomplete" to true, "items" to (0 until 400).map {
                val key = it.toString().padStart(3, '0')
                mapOf("label" to "t$key", "kind" to 6, "detail" to "a detail long enough to make the message large", "sortText" to (999 - it).toString())
            })
        }
        val completion = async { lsp.completion(document.rope.length - 1) }
        runCurrent()
        val list = completion.await()
        assertTrue(list.isIncomplete)
        assertEquals((399 downTo 0).map { "t" + it.toString().padStart(3, '0') }, list.items.map { it.label })
    }

    @Test
    fun renameAsksFirstAndEditsEveryFile() = runTest {
        val (service, server) = setup().let { it.service to it.server }
        val document = Document("fun twice(x: Int) = 2 * x\nval y = twice(3)\n")
        val lsp = service.attach("/work/app/A.kt", document)!!
        runCurrent()
        server.answer = { method, params ->
            when (method) {
                "textDocument/prepareRename" ->
                    if (params["position"]["line"] == 0L) mapOf("range" to FakeLanguageServer.range(0, 4, to = 9), "placeholder" to "twice")
                    else throw FakeLanguageServer.Refused("Cannot rename a number")
                "textDocument/rename" -> mapOf("documentChanges" to listOf(
                    mapOf("textDocument" to mapOf("uri" to "file:///work/app/A.kt", "version" to 1), "edits" to listOf(
                        // Not in the order of the text: the editor sorts them.
                        mapOf("range" to FakeLanguageServer.range(1, 8, to = 13), "newText" to params["newName"]),
                        mapOf("range" to FakeLanguageServer.range(0, 4, to = 9), "newText" to params["newName"]),
                    )),
                    mapOf("textDocument" to mapOf("uri" to "file:///work/app/B.kt", "version" to null), "edits" to listOf(
                        mapOf("range" to FakeLanguageServer.range(0, 8, to = 13), "newText" to params["newName"]),
                    )),
                    mapOf("kind" to "create", "uri" to "file:///work/app/C.kt"),
                ))
                else -> null
            }
        }
        val prepared = async { lsp.prepareRename(6) }
        runCurrent()
        val (range, name) = prepared.await()!!
        assertEquals(4 until 9, range)
        assertEquals("twice", name)
        val refused = async { runCatching { lsp.prepareRename(document.rope.toString().indexOf("3)")) } }
        runCurrent()
        assertEquals("Cannot rename a number", (refused.await().exceptionOrNull() as LspException).message)

        val renamed = async { lsp.rename(6, "double") }
        runCurrent()
        val edit = renamed.await()!!
        assertEquals(1, edit.skipped, "creating a file is not asked for")
        document.applyEdits(edit.changes["file:///work/app/A.kt"]!!)
        assertEquals("fun double(x: Int) = 2 * x\nval y = double(3)\n", document.rope.toString())
        document.undo()
        assertEquals("fun twice(x: Int) = 2 * x\nval y = twice(3)\n", document.rope.toString(), "one step for undo")
        assertEquals("val z = double(2)\n", applyEdits("val z = twice(2)\n", edit.changes["file:///work/app/B.kt"]!!))
    }

    @Test
    fun codeActionsComeWithTheirProblemsFixesFirstAndResolveWhenChosen() = runTest {
        val (service, server) = setup().let { it.service to it.server }
        val document = Document("val x = unknown\n")
        val lsp = service.attach("/work/app/A.kt", document)!!
        runCurrent()
        server.publish("file:///work/app/A.kt",
            mapOf("range" to FakeLanguageServer.range(0, 8, to = 15), "severity" to 1, "message" to "Unresolved reference", "data" to mapOf("id" to 7)),
            mapOf("range" to FakeLanguageServer.range(0, 4, to = 5), "severity" to 2, "message" to "Unused variable"),
        )
        runCurrent()
        var asked: Any? = null
        server.answer = { method, params ->
            when (method) {
                "textDocument/codeAction" -> {
                    asked = params
                    listOf(
                        mapOf("title" to "Inline variable", "kind" to "refactor.inline", "data" to 1),
                        mapOf("title" to "Organize imports", "command" to "organize", "arguments" to listOf("A.kt")),
                        mapOf("title" to "Create property 'unknown'", "kind" to "quickfix", "edit" to mapOf("changes" to mapOf(
                            "file:///work/app/A.kt" to listOf(mapOf("range" to FakeLanguageServer.range(0, 0, to = 0), "newText" to "val unknown = 0\n")),
                        ))),
                        mapOf("title" to "Import unknown", "kind" to "quickfix", "isPreferred" to true, "edit" to mapOf("changes" to emptyMap<String, Any?>())),
                        mapOf("title" to "Not now", "kind" to "refactor", "disabled" to mapOf("reason" to "no")),
                    )
                }
                "codeAction/resolve" -> params.asObject()!! + ("edit" to mapOf("changes" to mapOf(
                    "file:///work/app/A.kt" to listOf(mapOf("range" to FakeLanguageServer.range(0, 0, to = 15), "newText" to "unknown")),
                )))
                else -> null
            }
        }
        val listed = async { lsp.codeActions(10) }
        runCurrent()
        val actions = listed.await()
        assertEquals(listOf("Import unknown", "Create property 'unknown'", "Inline variable", "Organize imports"), actions.map { it.title })
        assertEquals(listOf("Unresolved reference"), asked["context"]["diagnostics"].asList()!!.map { it["message"] }, "only the problems at the caret")
        assertEquals(7L, asked["context"]["diagnostics"].asList()!![0]["data"]["id"], "with what the server put in them")
        assertEquals(LspCommand("Organize imports", "organize", listOf("A.kt")), actions[3].command)
        val inline = actions[2]
        assertTrue(inline.needsResolve)
        val resolved = async { lsp.resolve(inline) }
        runCurrent()
        document.applyEdits(resolved.await().edit!!.changes["file:///work/app/A.kt"]!!)
        assertEquals("unknown\n", document.rope.toString())
    }

    @Test
    fun signatureHelpFindsEachParameterInItsLabel() {
        val help = SignatureHelp.from(Json.parse("""
            {"activeSignature": 1, "activeParameter": 1, "signatures": [
              {"label": "fun f(x: Int, x2: Int)", "parameters": [{"label": "x"}, {"label": "x"}]},
              {"label": "fun f(s: String)", "documentation": {"kind": "markdown", "value": "```kotlin\nf\n```\nDoes f."},
               "parameters": [{"label": [6, 15]}], "activeParameter": 0}
            ]}
        """.trimIndent()))!!
        assertEquals(1, help.active)
        // The second "x" is looked for after the first, so it is the one of `x2`.
        assertEquals(listOf(6..6, 14..14), help.signatures[0].parameters)
        assertEquals(1, help.signatures[0].activeParameter)
        assertEquals(listOf(6..14), help.signatures[1].parameters)
        assertEquals(0, help.signatures[1].activeParameter, "a signature's own active parameter wins")
        assertEquals("f\nDoes f.", help.signatures[1].documentation)
        assertNull(SignatureHelp.from(Json.parse("""{"signatures": []}""")))
    }

    @Test
    fun theClientMakesTheEditsAServerAsksFor() = runTest {
        val setup = setup()
        setup.service.attach("/work/app/A.kt", Document("x"))
        var made: WorkspaceEdit? = null
        setup.service.onApplyEdit = { made = it; true }
        runCurrent()
        setup.server.applyEdit(7, mapOf("changes" to mapOf("file:///work/app/A.kt" to listOf(
            mapOf("range" to FakeLanguageServer.range(0, 0, to = 1), "newText" to "y"),
        ))))
        runCurrent()
        assertEquals("y", made!!.changes.values.single().single().newText)
        assertEquals(true, setup.server.replyTo(7)["result"]["applied"])
    }

    @Test
    fun semanticTokensColourOverTheTokenizerAndMoveWithEdits() = runTest {
        val (service, server) = setup().let { it.service to it.server }
        service.colourDelayMillis = 0
        // Legend of the fake: class, property, parameter, function, variable.
        var data = listOf(
            0, 4, 5, 3, 0, // twice: function
            0, 6, 1, 2, 0, // x: parameter
            1, 4, 1, 1, 0, // y: property
            0, 4, 5, 3, 0, // twice: function
        )
        server.answer = { method, _ -> if (method == "textDocument/semanticTokens/full") mapOf("data" to data) else null }
        val document = Document("fun twice(x: Int) = 2 * x\nval y = twice(3)\n")
        val lsp = service.attach("/work/app/A.kt", document)!!
        var heard = 0
        lsp.onSemanticTokens = { heard++ }
        runCurrent()
        assertEquals(1, heard)
        assertEquals("[Function@4..9, Parameter@10..11]", lsp.semanticTokens.describe(0))
        assertEquals("[Property@4..5, Function@8..13]", lsp.semanticTokens.describe(1))

        // Laid over the tokenizer's tokens: the server's kind wins where it says one.
        val base = dev.kpui.editor.model.Tokens()
        base.add(0, 3, dev.kpui.editor.model.TokenKind.Keyword)
        base.add(4, 5, dev.kpui.editor.model.TokenKind.Identifier)
        base.add(5, 8, dev.kpui.editor.model.TokenKind.Whitespace)
        base.add(8, 16, dev.kpui.editor.model.TokenKind.Identifier)
        val out = dev.kpui.editor.model.Tokens()
        lsp.semanticTokens.overlay(1, base, out)
        assertEquals("[Keyword@0..3, Property@4..5, Whitespace@5..8, Function@8..13, Identifier@13..16]", out.toString())

        // An edit moves what is after it; the server is asked again and its answer replaces them.
        data = emptyList()
        server.unanswered += "textDocument/semanticTokens/full"
        document.setCaret(0)
        document.type("\n")
        assertEquals("[]", lsp.semanticTokens.describe(0))
        assertEquals("[Function@4..9, Parameter@10..11]", lsp.semanticTokens.describe(1))
        document.setCaret(document.rope.toString().indexOf("y ="))
        document.type("yy")
        assertEquals("[Property@6..7, Function@10..15]", lsp.semanticTokens.describe(2), "what is after the edit moves with it")
        document.setCaret(document.rope.toString().indexOf("2 *"))
        document.type("1")
        assertEquals("[Function@4..9, Parameter@10..11]", lsp.semanticTokens.describe(1), "before the edit on its line, a token stays")
        // Typing into a name drops its token until the server answers; the lines after keep theirs.
        document.setCaret(document.rope.toString().indexOf("wice("))
        document.type("w")
        assertEquals("[Parameter@11..12]", lsp.semanticTokens.describe(1))
        assertEquals("[Property@6..7, Function@10..15]", lsp.semanticTokens.describe(2))
        assertEquals(3, lsp.semanticTokens.count)
        runCurrent()
        assertEquals("textDocument/semanticTokens/full", server.methods.last())
    }

    @Test
    fun aCancelledRequestIsCancelledAtTheServer() = runTest {
        val setup = setup()
        val lsp = setup.service.attach("/work/app/A.kt", Document("x"))!!
        runCurrent()
        setup.server.unanswered += "textDocument/definition"
        val slow = async { lsp.definition(0) }
        runCurrent()
        assertEquals("textDocument/definition", setup.server.methods.last())
        slow.cancel()
        runCurrent()
        assertEquals("$/cancelRequest", setup.server.methods.last())
        assertEquals(setup.server.messages.last { it["method"] == "textDocument/definition" }["id"], setup.server.messages.last()["params"]["id"])
    }

    @Test
    fun theClientAnswersWhatTheServerAsks() = runTest {
        val setup = setup()
        setup.service.attach("/work/app/A.kt", Document("x"))
        runCurrent()
        setup.server.request(77, "workspace/configuration", mapOf("items" to listOf(mapOf("section" to "kotlin"), mapOf("section" to "x"))))
        setup.server.request(78, "unknown/method", null)
        runCurrent()
        val answers = setup.server.messages.filter { it["id"] != null && it["method"] == null }
        assertEquals(listOf(null, null), answers.single { it["id"] == 77L }["result"])
        assertEquals(LspException.METHOD_NOT_FOUND.toLong(), answers.single { it["id"] == 78L }["error"]["code"])
    }

    @Test
    fun aServerHearsTheSettingsItIsFor() = runTest {
        val (client, end) = MemoryTransport.pair()
        val server = FakeLanguageServer(end)
        server.start(backgroundScope)
        val analysis = mapOf("extraPaths" to listOf("/work/app/lib"))
        val spec = LanguageServerSpec("Fake", mapOf(".py" to "python"), options = { ServerOptions(mapOf("python" to mapOf("analysis" to mapOf("extraPaths" to listOf("$it/lib"))))) }) { client }
        LanguageService("/work/app", listOf(spec)) { backgroundScope }.attach("/work/app/a.py", Document("x"))
        runCurrent()
        server.request(77, "workspace/configuration", mapOf("items" to listOf("python", "python.analysis", "pyright", "python.x.y").map { mapOf("section" to it) }))
        runCurrent()
        assertEquals(listOf(mapOf("analysis" to analysis), analysis, null, null), server.replyTo(77)["result"])
    }

    @Test
    fun aServerThatIsNotThereSaysSo() = runTest {
        val setup = setup(installed = false)
        val lsp = setup.service.attach("/work/app/A.kt", Document("x"))!!
        runCurrent()
        val state = setup.service.stateFor("/work/app/A.kt")
        assertIs<ServerState.Failed>(state)
        assertEquals("Fake is not installed", state.reason)
        assertTrue(state.isMissing)
        assertEquals("Get it from somewhere", state.details)
        assertNull(setup.service.attach("/work/app/README.md", Document("x")), "no server for Markdown")
        val hover = async { lsp.hover(0) }
        runCurrent()
        assertNull(hover.await())
    }

    @Test
    fun aServerThatStoppedSaysWhyAndStartsAgain() = runTest {
        val servers = ArrayList<FakeLanguageServer>()
        val clients = ArrayList<MemoryTransport>()
        val spec = LanguageServerSpec("Fake", mapOf(".kt" to "kotlin")) {
            val (client, end) = MemoryTransport.pair()
            clients += client
            servers += FakeLanguageServer(end).also { it.start(backgroundScope) }
            client
        }
        val service = LanguageService("/work/app", listOf(spec)) { backgroundScope }
        service.restart("/work/app/A.kt")
        assertEquals(0, servers.size, "nothing to start again yet")
        val document = Document("one")
        val lsp = service.attach("/work/app/A.kt", document)!!
        runCurrent()
        servers[0].publish(lsp.uri, mapOf("range" to FakeLanguageServer.range(0, 0, to = 3), "message" to "wrong"))
        runCurrent()
        assertEquals(1, lsp.diagnostics.size)
        clients[0].words = "This build has expired."
        clients[0].close()
        runCurrent()
        val state = assertIs<ServerState.Failed>(service.stateFor("/work/app/A.kt"))
        assertEquals("Fake stopped" to "This build has expired.", state.reason to state.details)
        assertEquals(false, state.isMissing)
        // The new one gets the text as it is by then; what the old one found is gone.
        document.replaceRanges(listOf(3..2), listOf(" two"))
        service.restart("/work/app/A.kt")
        assertIs<ServerState.Starting>(service.stateFor("/work/app/A.kt"))
        assertEquals(0, lsp.diagnostics.size + service.problems().size)
        runCurrent()
        assertIs<ServerState.Running>(service.stateFor("/work/app/A.kt"))
        assertEquals("one two", servers[1].texts[lsp.uri])
        // One that runs is told to stop first, and nothing it says at its end counts any more.
        service.restart("/work/app/A.kt")
        service.restart("/work/app/A.kt")
        runCurrent()
        assertTrue(servers[1].exited)
        assertEquals(3, servers.size, "asked twice, started once")
        assertIs<ServerState.Running>(service.stateFor("/work/app/A.kt"))
        document.replaceRanges(listOf(0..2), listOf("1"))
        runCurrent()
        assertEquals("1 two", servers[2].texts[lsp.uri])
    }

    @Test
    fun aServerWhoseConnectionWasLostComesBack() = runTest {
        val servers = ArrayList<FakeLanguageServer>()
        val clients = ArrayList<MemoryTransport>()
        var reachable = true
        val spec = LanguageServerSpec("Fake", mapOf(".kt" to "kotlin")) {
            val (client, end) = MemoryTransport.pair()
            clients += client
            if (reachable) servers += FakeLanguageServer(end).also { it.start(backgroundScope) } else client.lose()
            client
        }
        var time = 0L
        val service = LanguageService("/work/app", listOf(spec)) { backgroundScope }.also { it.now = { time } }
        val document = Document("one")
        val lsp = service.attach("/work/app/A.kt", document)!!
        fun reason() = (service.stateFor("/work/app/A.kt") as? ServerState.Failed)?.reason
        fun type(text: String) {
            document.replaceRanges(listOf(document.rope.length until document.rope.length), listOf(text))
            runCurrent()
        }
        runCurrent()
        // One that ran for a while is connected again at once, and gets the text as it is.
        time += 60_000
        type(" two")
        clients.last().lose()
        runCurrent()
        assertIs<ServerState.Running>(service.stateFor("/work/app/A.kt"))
        assertEquals(2, clients.size)
        assertEquals("one two", servers.last().texts[lsp.uri])
        // Lost again right away: not in a circle, but when there is use for it a little later.
        clients.last().lose()
        runCurrent()
        assertEquals("Fake: connection lost", reason())
        type(" three")
        assertEquals(2, clients.size)
        time += 5_000
        type(" four")
        assertIs<ServerState.Running>(service.stateFor("/work/app/A.kt"))
        assertEquals("one two three four", servers.last().texts[lsp.uri])
        // No way to it: each try that fails leaves it alone for longer, and nothing tries on its own.
        reachable = false
        time += 60_000
        clients.last().lose()
        runCurrent()
        assertEquals(4, clients.size)
        time += 9_999
        type(".")
        assertEquals(4, clients.size)
        time += 1
        type(".")
        assertEquals(5, clients.size)
        time += 19_999
        type(".")
        assertEquals("Fake: connection lost" to 5, reason() to clients.size)
        // The editor comes back to the front, in the network again.
        reachable = true
        service.comeBack()
        runCurrent()
        assertIs<ServerState.Running>(service.stateFor("/work/app/A.kt"))
        assertEquals("one two three four...", servers.last().texts[lsp.uri])
        // One that runs, or that stopped by itself, is left alone.
        service.comeBack()
        clients.last().close()
        runCurrent()
        time += 60_000
        service.comeBack()
        type("!")
        assertEquals("Fake stopped" to 6, reason() to clients.size)
    }

    @Test
    fun anErrorTheServerShowedIsItsLastWord() = runTest {
        val setup = setup()
        setup.service.attach("/work/app/A.kt", Document("x"))
        runCurrent()
        setup.server.notify("window/showMessage", mapOf("type" to 3, "message" to "Hello"))
        setup.server.notify("window/showMessage", mapOf("type" to 1, "message" to "No licence"))
        runCurrent()
        setup.server.end()
        runCurrent()
        assertEquals("No licence", assertIs<ServerState.Failed>(setup.service.stateFor("/work/app/A.kt")).details)
    }

    @Test
    fun lastWordsAreTheLastLines() = runTest {
        val words = LastWords()
        for (i in 1..20) words.add("line $i")
        words.add("  ")
        words.add("\tat Main.kt")
        words.add("x".repeat(5000))
        words.end()
        val lines = words.text()!!.lines()
        assertEquals(listOf(12, 400), listOf(lines.size, lines.last().length))
        assertEquals(listOf("line 11", "    at Main.kt"), listOf(lines.first(), lines[10]))
        val other = LastWords().apply { stray = "Usage: server\n\n"; end(); endOutput() }
        assertEquals("Usage: server", other.text())
        assertNull(LastWords().apply { end(); endOutput() }.text())
    }

    @Test
    fun whatIsNoMessageEndsThemAndIsKept() = runTest {
        val messages = Channel<String>(Channel.UNLIMITED)
        val words = LastWords().apply { end() }
        val output = ServerOutput(messages, words)
        fun feed(text: String) = text.encodeToByteArray().let { output.feed(it, it.size) }
        feed("Content-Length: 2\r\n\r\n{}")
        feed("Usage: tool\r\n\r\n")
        assertEquals("{}", messages.receiveCatching().getOrNull())
        // It may go on running: nobody waits for a message of it, or for its end.
        assertTrue(messages.receiveCatching().isClosed)
        assertEquals("Usage: tool", words.text())
        // However much comes, the last of it is there.
        for (i in 1..5000) feed("line $i\n")
        output.end()
        assertEquals((4989..5000).map { "line $it" }, words.text()!!.lines())
    }

    @Test
    fun stoppingSaysGoodbye() = runTest {
        val setup = setup()
        setup.service.attach("/work/app/A.kt", Document("x"))
        runCurrent()
        val stop = async { setup.service.stop() }
        runCurrent()
        stop.await()
        assertEquals(listOf("shutdown", "exit"), setup.server.methods.takeLast(2))
        assertTrue(setup.server.exited)
    }
}
