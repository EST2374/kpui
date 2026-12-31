package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.Fold
import dev.kpui.editor.model.MemoryFs
import dev.kpui.editor.model.lsp.FakeLanguageServer
import dev.kpui.editor.model.lsp.HierarchySide
import dev.kpui.editor.model.lsp.Json
import dev.kpui.editor.model.lsp.LanguageServerSpec
import dev.kpui.editor.model.lsp.ServerOptions
import dev.kpui.editor.model.lsp.MemoryTransport
import dev.kpui.editor.model.lsp.asInt
import dev.kpui.editor.model.lsp.get
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Stage E3 in the IDE: a language server's problems, hover and declarations, against a server in memory. */
class LanguageTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()
    private val serverScope = CoroutineScope(SupervisorJob() + clock)
    private lateinit var server: FakeLanguageServer
    private lateinit var fs: MemoryFs
    private val app = "file:///work/kpui/src/main/App.kt"
    private val util = "file:///work/kpui/src/main/Util.kt"

    @BeforeTest
    fun setUp() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    // A server for each IDE: an IDE that is disposed stops its server and ends the connection.
    private fun newServer(): MemoryTransport {
        val (client, end) = MemoryTransport.pair()
        server = FakeLanguageServer(end)
        server.start(serverScope)
        server.answer = { method, params ->
            when (method) {
                "textDocument/hover" -> mapOf("contents" to mapOf("kind" to "markdown", "value" to "```kotlin\nfun twice(x: Int): Int\n```\nDoubles a number."))
                "textDocument/definition" ->
                    if (params["position"]["line"] == 1L) listOf(mapOf("uri" to util, "range" to FakeLanguageServer.range(0, 4, to = 9)))
                    else listOf(mapOf("uri" to app, "range" to FakeLanguageServer.range(0, 4, to = 8)))
                "textDocument/completion" -> mapOf("isIncomplete" to false, "items" to listOf(
                    mapOf("label" to "twice", "kind" to 3, "detail" to "(x: Int): Int", "sortText" to "1"),
                    mapOf("label" to "toString", "kind" to 2, "detail" to "(): String", "sortText" to "2"),
                    mapOf(
                        "label" to "trimIndent", "kind" to 3, "detail" to "kotlin.text", "sortText" to "3",
                        "additionalTextEdits" to listOf(mapOf("range" to FakeLanguageServer.range(0, 0, to = 0), "newText" to "import kotlin.text.trimIndent\n")),
                    ),
                ))
                "textDocument/prepareRename" -> mapOf("range" to FakeLanguageServer.range(1, 12, to = 17), "placeholder" to "twice")
                "textDocument/rename" -> mapOf("changes" to mapOf(
                    app to listOf(mapOf("range" to FakeLanguageServer.range(1, 12, to = 17), "newText" to params["newName"])),
                    util to listOf(mapOf("range" to FakeLanguageServer.range(0, 4, to = 9), "newText" to params["newName"])),
                ))
                "textDocument/references" -> listOf(
                    mapOf("uri" to app, "range" to FakeLanguageServer.range(1, 12, to = 17)),
                    mapOf("uri" to util, "range" to FakeLanguageServer.range(0, 4, to = 9)),
                )
                // The call the position is in: after an unclosed `(` on its line, its argument counted by commas.
                "textDocument/signatureHelp" -> {
                    val line = server.texts[app]!!.lines()[params["position"]["line"].asInt()!!]
                    val before = line.substring(0, params["position"]["character"].asInt()!!)
                    var depth = 0
                    var open = -1
                    for (i in before.indices.reversed()) {
                        if (before[i] == ')') depth++
                        if (before[i] == '(') if (depth == 0) { open = i; break } else depth--
                    }
                    if (open < 0) null else mapOf(
                        "activeSignature" to 0,
                        "activeParameter" to before.substring(open).count { it == ',' },
                        "signatures" to listOf(
                            mapOf(
                                "label" to "fun pair(a: Int, b: Int): Int",
                                "documentation" to mapOf("kind" to "markdown", "value" to "Adds two numbers."),
                                "parameters" to listOf(mapOf("label" to "a: Int"), mapOf("label" to "b: Int")),
                            ),
                            mapOf("label" to "fun pair(a: String): String", "parameters" to listOf(mapOf("label" to listOf(9, 18)))),
                        ),
                    )
                }
                "textDocument/codeAction" -> listOf(
                    mapOf("title" to "Explain the problem", "command" to "explain"),
                    mapOf("title" to "Replace with 0", "kind" to "quickfix", "isPreferred" to true, "edit" to mapOf("changes" to mapOf(
                        app to listOf(mapOf("range" to FakeLanguageServer.range(1, 23, to = 30), "newText" to "0")),
                    ))),
                    mapOf("title" to "Extract variable", "kind" to "refactor.extract", "edit" to mapOf("changes" to mapOf(
                        app to listOf(mapOf("range" to FakeLanguageServer.range(0, 0, to = 0), "newText" to "val u = 0\n")),
                    ))),
                )
                // Two spaces where the editor would put four: the server's style, not the editor's.
                "textDocument/formatting" -> listOf(mapOf("range" to FakeLanguageServer.range(1, 0, to = 4), "newText" to "  "))
                // "unknown" is a property, which the tokenizer cannot tell.
                "textDocument/semanticTokens/full" -> mapOf("data" to listOf(1, 23, 7, 1, 0))
                else -> null
            }
        }
        return client
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        serverScope.cancel()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun project() = MemoryFs(
        "/work/kpui/src/main/App.kt" to "fun main() {\n    println(twice(2) + unknown)\n}\n",
        "/work/kpui/src/main/Util.kt" to "fun twice(x: Int) = 2 * x\n",
    )

    private fun ide(installed: Boolean = true, options: ServerOptions = ServerOptions()): IdeView {
        val transport = newServer()
        fs = project()
        return IdeView(fs, "/work/kpui", listOf(LanguageServerSpec("Fake", mapOf(".kt" to "kotlin"), options = { options }) { if (installed) transport else null }))
    }

    private fun open(ide: IdeView, theme: Theme = Theme.light(), scale: Float = 1f, file: String = "/work/kpui/src/main/App.kt"): HeadlessWindow {
        // The colouring is asked for at once, not after a pause in typing.
        ide.languages.colourDelayMillis = 0
        val window = HeadlessWindow(1000, 560, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        ide.open(file)
        settle(window)
        return window
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    // Lets the coroutines run: the server, listing on the UI thread, reading a file on another one.
    private fun settle(window: HeadlessWindow, millis: Long = 80) {
        repeat((millis / 10).toInt()) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    private fun publishProblems(window: HeadlessWindow) {
        kotlinx.coroutines.runBlocking {
            server.publish(app,
                mapOf("range" to FakeLanguageServer.range(1, 23, to = 30), "severity" to 1, "message" to "Unresolved reference 'unknown'", "source" to "fake"),
                mapOf("range" to FakeLanguageServer.range(0, 4, to = 8), "severity" to 2, "message" to "Function 'main' could be private"),
            )
        }
        settle(window)
    }

    // Where character [index] of the first [piece] of code is (the window reads a row's texts as one line).
    private fun HeadlessWindow.pointIn(piece: String, index: Int): Point {
        val code = boundsOf("code")
        val found = find { it.text?.contains(piece) == true && it.bounds.x > code.x + 20f && it.bounds.y >= code.y }.first()
        val text = found.text!!
        val advance = found.bounds.width / text.length
        return Point(found.bounds.x + advance * (text.indexOf(piece) + index) + 1f, found.bounds.y + found.bounds.height / 2)
    }

    @Test
    fun theFileReachesTheServerAndEveryChangeFollows() {
        val ide = ide()
        val window = open(ide)
        assertEquals(listOf("initialize", "initialized", "textDocument/didOpen"), server.methods.take(3))
        assertTrue(window.shows("fake"), "the status bar names the server")
        val at = window.pointIn("twice", 0)
        window.window.click(at.x, at.y)
        window.window.textInput("2 * ")
        settle(window)
        assertEquals(ide.activeEditor!!.code.document.rope.toString(), server.texts[app])
        ide.close(0)
        settle(window)
        assertEquals("textDocument/didClose", server.methods.last())
    }

    @Test
    fun problemsAreMarkedAndCounted() {
        val ide = ide()
        val window = open(ide)
        publishProblems(window)
        assertTrue(window.shows("1 error"))
        assertTrue(window.shows("1 warning"))
        assertEquals(2, ide.activeEditor!!.code.diagnostics.size)
    }

    @Test
    fun hoverShowsWhatTheServerSaysAndTheProblemThere() {
        val ide = ide()
        val window = open(ide)
        publishProblems(window)
        // In the code, so that keys go there.
        val start = window.pointIn("fun main", 0)
        window.window.click(start.x, start.y)
        val unknown = window.pointIn("unknown", 2)
        window.window.mouseMove(unknown.x, unknown.y)
        settle(window, 200)
        assertFalse(window.shows("Doubles a number."), "not before the pause")
        settle(window, 500)
        assertTrue(window.shows("Unresolved reference 'unknown'"))
        assertTrue(window.shows("Doubles a number."))
        // A key closes the card.
        window.window.keyDown(Keys.Right)
        settle(window)
        assertFalse(window.shows("Doubles a number."))
    }

    @Test
    fun ctrlBOpensTheDeclarationInItsFile() {
        val ide = ide()
        val window = open(ide)
        val at = window.pointIn("twice", 2)
        window.window.click(at.x, at.y)
        window.window.keyDown("b", Modifiers(control = true))
        settle(window, 150)
        assertEquals("/work/kpui/src/main/Util.kt", ide.files.activePath)
        val editor = ide.activeEditor!!
        assertEquals(4, editor.code.document.primary.head, "the caret is at the declared name")
        // Ctrl+click in the same file moves the caret there.
        ide.activate(0)
        settle(window)
        val main = window.pointIn("main", 1)
        window.window.mouseDown(main.x, main.y, modifiers = Modifiers(control = true))
        window.window.mouseUp(main.x, main.y, modifiers = Modifiers(control = true))
        settle(window, 150)
        assertEquals("/work/kpui/src/main/App.kt", ide.files.activePath)
        assertEquals(4, ide.activeEditor!!.code.document.primary.head)
    }

    private fun HeadlessWindow.doubleClickText(text: String) {
        val row = find { it.text == text }.first().bounds
        window.mouseDown(row.x + 2f, row.y + row.height / 2, clickCount = 2)
        window.mouseUp(row.x + 2f, row.y + row.height / 2, clickCount = 2)
    }

    // A new line under `println`, with [typed] on it and the caret after that.
    private fun typeOnNewLine(window: HeadlessWindow, typed: String) {
        val at = window.pointIn("println", 0)
        window.window.click(at.x, at.y)
        window.window.keyDown(Keys.End)
        window.window.keyDown(Keys.Enter)
        window.window.textInput(typed)
        settle(window)
    }

    @Test
    fun completionListsFiltersAndTakesAProposal() {
        val ide = ide()
        val window = open(ide)
        val code = ide.activeEditor!!.code
        typeOnNewLine(window, "t")
        window.window.keyDown(Keys.Space, Modifiers(control = true))
        settle(window, 150)
        assertEquals(listOf("twice", "toString", "trimIndent"), code.completionLabels())
        assertTrue(window.shows("(x: Int): Int"), "with what the server says about each")
        // Typing narrows it down: those that start with it, then those that contain it.
        window.window.textInput("r")
        settle(window)
        // The live template `try` comes after the server's proposals.
        assertEquals(listOf("trimIndent", "toString", "try"), code.completionLabels())
        window.window.keyDown(Keys.Down)
        window.window.keyDown(Keys.Up)
        window.window.keyDown(Keys.Enter)
        settle(window)
        assertFalse(code.completionOpen)
        val text = code.document.rope.toString()
        assertEquals("import kotlin.text.trimIndent\nfun main() {\n    println(twice(2) + unknown)\n    trimIndent\n}\n", text, "with the import that comes with it")
        assertEquals(text.indexOf("trimIndent\n}") + "trimIndent".length, code.document.primary.head)
        assertEquals(text, server.texts[app])
        window.window.keyDown("z", Modifiers(control = true))
        settle(window)
        assertTrue(code.document.rope.toString().endsWith("\n    tr\n}\n") && "import" !in code.document.rope.toString(), "one step for undo")

        // A dot opens the list by itself; Escape closes it.
        window.window.textInput(".")
        settle(window, 150)
        assertTrue(code.completionOpen)
        window.window.keyDown(Keys.Escape)
        settle(window)
        assertFalse(code.completionOpen)
    }

    @Test
    fun aProposalsImportComesWhenItIsChosen() {
        // As TypeScript's server does: the list leaves the import out, and asked about the
        // chosen proposal it tells it.
        val (client, end) = MemoryTransport.pair()
        val capabilities = mapOf("textDocumentSync" to mapOf("openClose" to true, "change" to 2), "completionProvider" to mapOf("resolveProvider" to true))
        server = FakeLanguageServer(end, capabilities)
        server.start(serverScope)
        val item = mapOf("label" to "twice", "kind" to 3, "data" to mapOf("source" to "./lib"))
        val import = mapOf("range" to FakeLanguageServer.range(0, 0, to = 0), "newText" to "import lib.twice\n\n")
        server.answer = { method, params ->
            when (method) {
                "textDocument/completion" -> listOf(item)
                "completionItem/resolve" -> {
                    assertEquals("./lib", params["data"]["source"], "the proposal goes back as it came")
                    item + ("additionalTextEdits" to listOf(import))
                }
                else -> null
            }
        }
        fs = project()
        val ide = IdeView(fs, "/work/kpui", listOf(LanguageServerSpec("Fake", mapOf(".kt" to "kotlin")) { client }))
        val window = open(ide)
        val code = ide.activeEditor!!.code
        val document = code.document
        typeOnNewLine(window, "t")
        window.window.textInput("w")
        settle(window, 150)
        val before = document.rope.toString()
        window.window.keyDown(Keys.Enter)
        settle(window)
        val text = document.rope.toString()
        assertEquals("import lib.twice\n\n" + before.replace("    tw\n", "    twice\n"), text)
        assertEquals(text.indexOf("twice\n}") + 5, document.primary.head, "the caret stays behind the name")
        assertEquals(text, server.texts[app])
        window.window.keyDown("z", Modifiers(control = true))
        settle(window)
        assertEquals(before, document.rope.toString(), "one step for undo")

        // The name taken back before the answer came: its import does not come alone.
        server.unanswered += "completionItem/resolve"
        window.window.keyDown(Keys.Space, Modifiers(control = true))
        settle(window, 150)
        window.window.keyDown(Keys.Enter)
        settle(window)
        val id = server.messages.last { it["method"] == "completionItem/resolve" }["id"]
        window.window.keyDown("z", Modifiers(control = true))
        runBlocking { end.send(Json.write(mapOf("jsonrpc" to "2.0", "id" to id, "result" to item + ("additionalTextEdits" to listOf(import))))) }
        settle(window)
        assertEquals(before, document.rope.toString())
    }

    @Test
    fun completionOpensAtTheFirstLetterOfAName() {
        val ide = ide()
        val window = open(ide)
        val code = ide.activeEditor!!.code
        // A letter that starts a name lists what could follow, without Ctrl+Space.
        typeOnNewLine(window, "t")
        settle(window, 150)
        assertEquals(listOf("twice", "toString", "trimIndent"), code.completionLabels())
        window.window.textInput("w")
        settle(window)
        assertEquals(listOf("twice"), code.completionLabels())

        // Closed with Escape, it stays closed for the rest of the name.
        window.window.keyDown(Keys.Escape)
        window.window.textInput("i")
        settle(window, 150)
        assertFalse(code.completionOpen)

        // Not in a comment or a string, and not for a number.
        window.window.keyDown(Keys.Enter)
        window.window.textInput("// t")
        settle(window, 150)
        assertFalse(code.completionOpen, "in a comment")
        window.window.keyDown(Keys.Enter)
        window.window.textInput("\"t")
        settle(window, 150)
        assertFalse(code.completionOpen, "in a string")
        window.window.keyDown(Keys.Enter)
        window.window.textInput("1f")
        settle(window, 150)
        assertFalse(code.completionOpen, "after a digit")
    }

    @Test
    fun anIncompleteListIsAskedAgainAndStaysCalm() {
        val ide = ide()
        val window = open(ide)
        val code = ide.activeEditor!!.code
        // As kotlin-lsp answers: incomplete, so the editor asks again at every letter. Thirty
        // names for `t`, whose details get shorter down the list; `q` and `qz` know other names.
        val names = (0 until 30).map { "t" + it.toString().padStart(2, '0') }
        val plain = server.answer
        server.answer = { method, params ->
            if (method != "textDocument/completion") plain(method, params) else {
                val prefix = server.texts[app]!!.lines()[params["position"]["line"].asInt()!!].trim()
                val items = when {
                    prefix.startsWith("t") -> names.filter { it.startsWith(prefix) }.map {
                        mapOf("label" to it, "kind" to 6, "detail" to "x".repeat(29 - it.drop(1).toInt()), "sortText" to it)
                    }
                    prefix == "q" -> listOf(mapOf("label" to "quit", "kind" to 3, "sortText" to "1"))
                    prefix == "qz" -> listOf(mapOf("label" to "qzx", "kind" to 3, "sortText" to "1"))
                    else -> emptyList()
                }
                mapOf("isIncomplete" to true, "items" to items)
            }
        }
        typeOnNewLine(window, "t")
        settle(window, 150)
        assertEquals(names, code.completionLabels())
        val width = window.boundsOf("completion").width

        // Down to the thirteenth and up one: the rows scroll as far as the choice needs, no more.
        repeat(12) { window.window.keyDown(Keys.Down) }
        window.window.keyDown(Keys.Up)
        settle(window)
        assertEquals("t11", code.completionChoice)
        assertTrue(window.shows("t03") && !window.shows("t02") && window.shows("t12"), "rows t03 to t12 in view")

        // Narrowed down to rows with shorter details, the list keeps its width.
        window.window.textInput("1")
        settle(window, 150)
        assertEquals(names.filter { it.startsWith("t1") }, code.completionLabels())
        assertEquals(width, window.boundsOf("completion").width)

        // What was chosen before the server's late answer stays chosen.
        repeat(3) { window.window.keyDown(Keys.Down) }
        assertEquals("t13", code.completionChoice)
        code.showCompletion(explicit = false)
        settle(window, 150)
        assertEquals("t13", code.completionChoice)

        // Nothing of the first answer matches `qz`: asked again, the list opens with the new one.
        window.window.keyDown(Keys.Escape)
        window.window.keyDown(Keys.Enter)
        window.window.textInput("q")
        settle(window, 150)
        assertEquals(listOf("quit"), code.completionLabels())
        window.window.textInput("z")
        settle(window, 150)
        assertEquals(listOf("qzx"), code.completionLabels())
    }

    @Test
    fun completionRunsTheCommandOfAProposalAsKotlinLspWants() {
        val ide = ide()
        val window = open(ide)
        val code = ide.activeEditor!!.code
        // As kotlin-lsp answers: an empty edit at the place it was asked for, and a command that
        // makes the real edit through workspace/applyEdit, computed from the text as it was then.
        val plain = server.answer
        var asked = 0
        server.answer = { method, params ->
            when (method) {
                "textDocument/completion" -> {
                    asked = params["position"]["line"].asInt()!!
                    mapOf("isIncomplete" to true, "items" to listOf(
                        mapOf(
                            "label" to "twice", "kind" to 3, "sortText" to "1",
                            "labelDetails" to mapOf("detail" to "(x: Int)", "description" to "Int"),
                            "textEdit" to mapOf(
                                "newText" to "",
                                "insert" to FakeLanguageServer.range(asked, 5, to = 5),
                                "replace" to FakeLanguageServer.range(asked, 5, to = 5),
                            ),
                            "command" to mapOf("title" to "Apply Completion", "command" to "jetbrains.kotlin.completion.apply", "arguments" to listOf(1)),
                        ),
                    ))
                }
                "workspace/executeCommand" -> {
                    val line = server.texts[app]!!.lines()[asked]
                    // Only right when what was typed after asking was taken out first.
                    val newText = if (line == "    t") "wice()" else "<$line>"
                    // Before the answer, as kotlin-lsp sends it (the channel never makes this wait).
                    runBlocking {
                        server.applyEdit(7, mapOf("documentChanges" to listOf(mapOf(
                            "textDocument" to mapOf("uri" to app, "version" to server.versions[app]),
                            "edits" to listOf(mapOf("range" to FakeLanguageServer.range(asked, 5, to = 5), "newText" to newText)),
                        ))))
                    }
                    true
                }
                else -> plain(method, params)
            }
        }
        typeOnNewLine(window, "t")
        settle(window, 150)
        window.window.textInput("w")
        settle(window, 150)
        assertEquals(listOf("twice"), code.completionLabels())
        window.window.keyDown(Keys.Enter)
        settle(window, 150)
        assertFalse(code.completionOpen)
        assertTrue("jetbrains.kotlin.completion.apply" in server.messages.mapNotNull { it["params"]["command"] }, "the command ran")
        val text = code.document.rope.toString()
        assertEquals("fun main() {\n    println(twice(2) + unknown)\n    twice()\n}\n", text)
        assertEquals(text.indexOf("twice()\n") + "twice(".length, code.document.primary.head, "between the parentheses")
        assertEquals(text, server.texts[app])

        // Tab takes a proposal as Enter does.
        window.window.keyDown(Keys.End)
        window.window.keyDown(Keys.Enter)
        window.window.textInput("t")
        settle(window, 150)
        assertTrue(code.completionOpen)
        window.window.keyDown(Keys.Tab)
        settle(window, 150)
        assertFalse(code.completionOpen)
        assertEquals("fun main() {\n    println(twice(2) + unknown)\n    twice()\n    twice()\n}\n", code.document.rope.toString())
    }

    @Test
    fun reformatCodeTakesTheServersFormattingAndTheEditorsForASelection() {
        val ide = ide()
        val window = open(ide)
        val code = ide.activeEditor!!.code
        val at = window.pointIn("println", 2)
        window.window.click(at.x, at.y)
        window.window.keyDown("l", Modifiers(control = true, alt = true))
        settle(window, 150)
        assertTrue("textDocument/formatting" in server.methods)
        assertEquals("fun main() {\n  println(twice(2) + unknown)\n}\n", code.document.rope.toString())
        assertEquals(code.document.rope.toString(), server.texts[app], "the server hears of the change")
        // The server formats only whole files: the lines of a selection are the editor's to indent.
        code.document.select(0, code.document.rope.lineEnd(1))
        window.window.keyDown("l", Modifiers(control = true, alt = true))
        settle(window)
        assertEquals("fun main() {\n    println(twice(2) + unknown)\n}\n", code.document.rope.toString())
        assertEquals(1, server.methods.count { it == "textDocument/formatting" })
        window.window.keyDown("z", Modifiers(control = true))
        settle(window)
        assertEquals("fun main() {\n  println(twice(2) + unknown)\n}\n", code.document.rope.toString(), "undo takes back one reformat")
    }

    @Test
    fun parameterInfoOpensInACallAndFollowsTheArguments() {
        val ide = ide()
        val window = open(ide)
        val code = ide.activeEditor!!.code
        typeOnNewLine(window, "pair")
        window.window.keyDown(Keys.Escape)
        window.window.textInput("(")
        settle(window, 150)
        assertTrue(code.parameterInfoOpen, "( opens it")
        assertEquals(listOf("fun pair(a: Int, b: Int): Int", "fun pair(a: String): String"), code.parameterSignatures())
        assertEquals("a: Int", code.activeParameter)
        assertTrue(window.shows("Adds two numbers."))
        window.window.textInput("1")
        window.window.textInput(",")
        settle(window, 150)
        assertEquals("b: Int", code.activeParameter, "a comma moves on to the next parameter")
        // Back over the comma, and out of the call: it closes.
        window.window.keyDown(Keys.Left)
        window.window.keyDown(Keys.Left)
        settle(window, 150)
        assertEquals("a: Int", code.activeParameter)
        window.window.keyDown(Keys.Home)
        settle(window, 150)
        assertFalse(code.parameterInfoOpen)
        // Ctrl+P asks; Escape closes.
        window.window.keyDown(Keys.End)
        window.window.keyDown(Keys.Left)
        window.window.keyDown("p", Modifiers(control = true))
        settle(window, 150)
        assertTrue(code.parameterInfoOpen)
        window.window.keyDown(Keys.Escape)
        settle(window)
        assertFalse(code.parameterInfoOpen)
        // Outside a call Ctrl+P says so.
        window.window.keyDown(Keys.Home)
        window.window.keyDown("p", Modifiers(control = true))
        settle(window, 150)
        assertFalse(code.parameterInfoOpen)
        assertTrue(window.shows("No parameter info"))
    }

    @Test
    fun altEnterListsWhatTheServerOffersAndMakesTheChosenOne() {
        val ide = ide()
        val window = open(ide)
        publishProblems(window)
        val code = ide.activeEditor!!.code
        val at = window.pointIn("unknown", 2)
        window.window.click(at.x, at.y)
        window.window.keyDown(Keys.Enter, Modifiers(alt = true))
        settle(window, 150)
        assertTrue(code.actionsOpen)
        assertEquals(listOf("Replace with 0", "Explain the problem", "Extract variable"), code.actionTitles(), "the preferred fix first")
        assertTrue(window.shows("Replace with 0"))
        // Down and up again: Enter takes the first.
        window.window.keyDown(Keys.Down)
        window.window.keyDown(Keys.Up)
        window.window.keyDown(Keys.Enter)
        settle(window, 150)
        assertFalse(code.actionsOpen)
        assertEquals("fun main() {\n    println(twice(2) + 0)\n}\n", code.document.rope.toString())
        // A bare command goes to the server, which makes its edits itself.
        window.window.keyDown(Keys.Enter, Modifiers(alt = true))
        settle(window, 150)
        window.window.keyDown(Keys.Down)
        window.window.keyDown(Keys.Enter)
        settle(window, 150)
        assertTrue("workspace/executeCommand" in server.methods)
        // Escape closes the list and changes nothing.
        window.window.keyDown(Keys.Enter, Modifiers(alt = true))
        settle(window, 150)
        assertTrue(code.actionsOpen)
        window.window.keyDown(Keys.Escape)
        settle(window)
        assertFalse(code.actionsOpen)
        // A click on a row makes it.
        window.window.keyDown(Keys.Enter, Modifiers(alt = true))
        settle(window, 150)
        window.click("action-2")
        settle(window, 150)
        assertEquals("val u = 0\nfun main() {\n    println(twice(2) + 0)\n}\n", code.document.rope.toString())
    }

    @Test
    fun altEnterWithoutAServerSaysThereIsNothing() {
        val ide = ide(installed = false)
        val window = open(ide)
        val at = window.pointIn("println", 2)
        window.window.click(at.x, at.y)
        window.window.keyDown(Keys.Enter, Modifiers(alt = true))
        settle(window)
        assertFalse(ide.activeEditor!!.code.actionsOpen)
        assertEquals("fun main() {\n    println(twice(2) + unknown)\n}\n", ide.activeEditor!!.code.document.rope.toString(), "no new line either")
        assertTrue(window.shows("No actions here"))
    }

    @Test
    fun f2GoesFromProblemToProblemAndShowsEach() {
        val ide = ide()
        val window = open(ide)
        val code = ide.activeEditor!!.code
        val at = window.pointIn("fun", 0)
        window.window.click(at.x, at.y)
        window.window.keyDown("f2")
        settle(window)
        assertTrue(window.shows("No problems in this file"), "none yet")
        publishProblems(window)
        window.window.keyDown("f2")
        settle(window)
        assertEquals(4, code.document.primary.head, "the warning on main")
        assertTrue(window.shows("Function 'main' could be private"))
        window.window.keyDown("f2")
        settle(window)
        val text = code.document.rope.toString()
        assertEquals(text.indexOf("unknown"), code.document.primary.head)
        assertTrue(window.shows("Unresolved reference 'unknown'"))
        // Round past the end, and back with Shift+F2.
        window.window.keyDown("f2")
        settle(window)
        assertEquals(4, code.document.primary.head)
        window.window.keyDown("f2", Modifiers(shift = true))
        settle(window)
        assertEquals(text.indexOf("unknown"), code.document.primary.head)
    }

    @Test
    fun renameChangesOpenAndClosedFiles() {
        val ide = ide()
        val window = open(ide)
        val at = window.pointIn("twice", 2)
        window.window.click(at.x, at.y)
        window.window.keyDown("f6", Modifiers(shift = true))
        settle(window, 150)
        val code = ide.activeEditor!!.code
        assertTrue(code.renameOpen)
        assertTrue(window.shows("Rename twice to"))
        // The field holds the old name, selected: typing replaces it.
        for (c in "double") window.window.textInput(c.toString())
        settle(window)
        // Enter goes to the field, which has the focus, and not to the code.
        window.window.keyDown(Keys.Enter)
        settle(window, 150)
        assertFalse(code.renameOpen)
        assertEquals("fun main() {\n    println(double(2) + unknown)\n}\n", code.document.rope.toString())
        assertEquals("fun double(x: Int) = 2 * x\n", kotlinx.coroutines.runBlocking { fs.read("/work/kpui/src/main/Util.kt") }, "a file that is not open is written")
        window.window.keyDown("z", Modifiers(control = true))
        settle(window)
        assertTrue("twice(2)" in code.document.rope.toString())
    }

    @Test
    fun theProblemsToolWindowListsEveryFile() {
        val ide = ide()
        val window = open(ide)
        publishProblems(window)
        kotlinx.coroutines.runBlocking {
            server.publish(util, mapOf("range" to FakeLanguageServer.range(0, 10, to = 11), "severity" to 2, "message" to "Parameter 'x' could be named better"))
        }
        settle(window)
        val start = window.pointIn("fun main", 0)
        window.window.click(start.x, start.y)
        window.window.keyDown("6", Modifiers(alt = true))
        settle(window)
        assertEquals(BottomTool.Problems, ide.bottomTool)
        assertTrue(window.shows("1 error, 2 warnings in 2 files"))
        assertTrue(window.shows("Parameter 'x' could be named better"), "a file that is not open has its problems listed")
        window.doubleClickText("Parameter 'x' could be named better")
        settle(window, 150)
        assertEquals("/work/kpui/src/main/Util.kt", ide.files.activePath)
        assertEquals(10, ide.activeEditor!!.code.document.primary.head)
        window.window.keyDown("6", Modifiers(alt = true))
        settle(window)
        assertEquals(null, ide.bottomTool)
        // The counts in the status bar open it too.
        ide.activate(0)
        settle(window)
        window.click("problemCounts")
        settle(window)
        assertEquals(BottomTool.Problems, ide.bottomTool)
    }

    @Test
    fun aPhoneListsTheProblemsFromItsDrawer() {
        val ide = ide()
        ide.languages.colourDelayMillis = 0
        val window = HeadlessWindow(412, 892, clock = clock) { Themed(Theme.light(), ide) }
        host = window
        settle(window)
        ide.open("/work/kpui/src/main/Util.kt")
        settle(window)
        publishProblems(window)
        window.click("Project")
        window.settle()
        window.clickText("1 error, 1 warning in 1 file")
        window.settle()
        assertEquals(BottomTool.Problems, ide.bottomTool)
        assertTrue(window.shows("Problems") && window.shows("Unresolved reference 'unknown'"))
        window.screenshot(File("build/editor/places-phone-problems.png"))
        window.clickText("Unresolved reference 'unknown'")
        settle(window, 150)
        assertEquals(null, ide.bottomTool)
        assertEquals("/work/kpui/src/main/App.kt", ide.files.activePath)
        assertTrue(window.window.back())
        settle(window)
        assertEquals(BottomTool.Problems, ide.bottomTool)
    }

    @Test
    fun findUsagesListsThemWithTheirLines() {
        val ide = ide()
        val window = open(ide)
        val at = window.pointIn("twice", 2)
        window.window.click(at.x, at.y)
        window.window.keyDown("f7", Modifiers(alt = true))
        settle(window, 150)
        assertEquals(BottomTool.Usages, ide.bottomTool)
        assertEquals("twice", ide.usages?.name)
        assertTrue(window.shows("2 usages in 2 files"))
        assertTrue(window.shows("fun twice(x: Int) = 2 * x"), "the line of a file that is not open, read from disk")
        window.doubleClickText("fun twice(x: Int) = 2 * x")
        settle(window, 150)
        assertEquals("/work/kpui/src/main/Util.kt", ide.files.activePath)
        assertEquals(4, ide.activeEditor!!.code.document.primary.head)
    }

    @Test
    fun ctrlAltBGoesToTheImplementations() {
        val ide = ide()
        val window = open(ide)
        val at = window.pointIn("twice", 2)
        window.window.click(at.x, at.y)
        val both = Modifiers(control = true, alt = true)
        var places = listOf(Triple(app, 1, 12), Triple(util, 0, 4), Triple(app, 0, 4))
        val before = server.answer
        server.answer = { method, params ->
            if (method == "textDocument/implementation" || method == "textDocument/typeDefinition") places.map { (uri, line, from) -> mapOf("uri" to uri, "range" to FakeLanguageServer.range(line, from, to = from + 4)) }
            else before(method, params)
        }
        window.window.keyDown("b", both)
        settle(window, 150)
        // Where the caret is already is none of them.
        assertEquals(BottomTool.Usages, ide.bottomTool)
        assertTrue(window.shows("Implementations of twice") && window.shows("2 implementations in 2 files"))
        // The only one is gone to.
        places = places.take(2)
        window.window.keyDown("b", both)
        settle(window, 150)
        assertEquals("/work/kpui/src/main/Util.kt", ide.files.activePath)
        assertEquals(4, ide.activeEditor!!.code.document.primary.head)
        // None, and a type, which has no key of its own.
        ide.open("/work/kpui/src/main/App.kt")
        settle(window)
        places = emptyList()
        val code = ide.activeEditor!!.code
        code.goToImplementation(code.document.rope.toString().indexOf("twice"))
        settle(window, 150)
        assertTrue(window.shows("No implementations of twice"))
        places = listOf(Triple(app, 0, 4))
        code.goToType(code.document.rope.toString().indexOf("unknown"))
        settle(window, 150)
        assertEquals(4, code.document.primary.head)
    }

    @Test
    fun hintsStandBetweenTheCharacters() {
        fun hint(line: Int, character: Int, label: String, kind: Int) = mapOf("position" to mapOf("line" to line, "character" to character), "label" to label, "kind" to kind)
        val ide = ide()
        val before = server.answer
        server.answer = { method, params ->
            // Before the 2 of `println(twice(2) + unknown)`, and a type after `main()`.
            if (method == "textDocument/inlayHint") listOf(hint(1, 18, "x:", 2), hint(0, 10, ": Unit", 1), hint(1, 23, "y:", 2)) else before(method, params)
        }
        val window = open(ide)
        settle(window, 150)
        val code = ide.activeEditor!!.code
        assertEquals("[10:: Unit, 31:x:]", code.inlayHints.toString())
        assertTrue(window.shows("x:") && window.shows(": Unit"))
        File("build/editor").mkdirs()
        window.screenshot(File("build/editor/ide-hints.png"))
        // A click on what is behind a hint is on what is drawn there, one on a hint where it stands.
        val behind = window.pointIn("unknown", 0)
        window.window.click(behind.x, behind.y)
        assertEquals(code.document.rope.toString().indexOf("unknown"), code.document.primary.head)
        val label = window.find { it.text == "x:" }.first().bounds
        window.window.click(label.x + label.width / 2, label.y + label.height / 2)
        assertEquals(31, code.document.primary.head)
        // A selection begins behind a name and ends before the next one.
        code.document.select(26, 32)
        code.refresh()
        settle(window)
        window.screenshot(File("build/editor/ide-hints-selected.png"))
        code.document.setCaret(31)
        // They are not a part of the text, and move with it.
        window.window.textInput("4")
        assertEquals("    println(twice(42) + unknown)", code.document.rope.line(1))
        assertEquals("[10:: Unit, 31:x:]", code.inlayHints.toString())
        // What a fold hides has no hints; the rest of its row keeps them.
        code.document.fold(Fold(12, code.document.rope.lineStart(2)))
        code.refresh()
        settle(window)
        assertTrue(window.shows(": Unit") && !window.shows("x:"))
        val brace = window.pointIn("}", 0)
        window.window.click(brace.x, brace.y)
        assertEquals(code.document.rope.lineStart(2), code.document.primary.head)
        code.document.unfoldAll()
        code.refresh()
        ide.changeSettings(ide.settings.copy(hints = false))
        settle(window, 150)
        assertFalse(window.shows("x:"))
        ide.changeSettings(ide.settings.copy(hints = true))
        settle(window, 150)
        assertTrue(window.shows("x:"))
    }

    @Test
    fun ctrlAltHShowsWhoCallsAFunction() {
        val ide = ide()
        val window = open(ide)
        fun item(name: String, uri: String, line: Int) =
            mapOf("name" to name, "kind" to 12, "uri" to uri, "range" to FakeLanguageServer.range(line, 0, to = 9), "selectionRange" to FakeLanguageServer.range(line, 4, to = 9), "data" to name)
        val before = server.answer
        server.answer = { method, params ->
            val of = (params as? Map<*, *>)?.get("item") as? Map<*, *>
            when (method) {
                "textDocument/prepareCallHierarchy" -> listOf(item("twice", util, 0))
                "callHierarchy/incomingCalls" ->
                    // What the server said of a function goes back to it whole.
                    if (of?.get("data") == "twice") listOf(mapOf("from" to item("main", app, 0), "fromRanges" to listOf(FakeLanguageServer.range(1, 12, to = 17), FakeLanguageServer.range(1, 20, to = 25)))) else emptyList<Any>()
                "callHierarchy/outgoingCalls" -> emptyList<Any>()
                else -> before(method, params)
            }
        }
        val at = window.pointIn("twice", 2)
        window.window.click(at.x, at.y)
        window.window.keyDown("h", Modifiers(control = true, alt = true))
        settle(window, 150)
        assertEquals(BottomTool.Hierarchy, ide.bottomTool)
        assertTrue(window.shows("Calls of twice") && window.shows("1 caller") && window.shows("App.kt:2") && window.shows("2 calls"))
        window.screenshot(File("build/editor/ide-calls.png"))
        // Unfolded, main is called by nobody.
        val main = ide.hierarchy!!.rows()[1]
        assertTrue(main.canOpen)
        assertEquals("main", main.item.name)
        // The caller is gone to where it calls.
        window.doubleClickText("2 calls")
        settle(window, 150)
        assertEquals("/work/kpui/src/main/App.kt", ide.files.activePath)
        assertEquals(ide.activeEditor!!.code.document.rope.lineStart(1) + 12, ide.activeEditor!!.code.document.primary.head)
        // From the keyboard Enter unfolds and F4 goes there; the place takes one click.
        ide.activeEditor!!.code.document.setCaret(0)
        window.clickText("2 calls")
        window.window.keyDown("f4")
        settle(window, 150)
        assertEquals(1, ide.activeEditor!!.code.document.let { it.rope.lineOf(it.primary.head) })
        window.clickText("Util.kt:1")
        settle(window, 150)
        assertEquals("/work/kpui/src/main/Util.kt", ide.files.activePath)
        window.click("hierarchy-Callees")
        settle(window, 150)
        assertTrue(window.shows("It calls nothing"))
        assertEquals(HierarchySide.Callees, ide.hierarchy!!.side)
    }

    @Test
    fun ctrlHShowsWhatExtendsAType() {
        val ide = ide()
        val window = open(ide)
        fun item(name: String, uri: String, line: Int) =
            mapOf("name" to name, "kind" to 5, "uri" to uri, "range" to FakeLanguageServer.range(line, 0, to = 9), "selectionRange" to FakeLanguageServer.range(line, 4, to = 9), "data" to name)
        val before = server.answer
        server.answer = { method, params ->
            val of = ((params as? Map<*, *>)?.get("item") as? Map<*, *>)?.get("data")
            when (method) {
                "textDocument/prepareTypeHierarchy" -> listOf(item("Shape", util, 0))
                "typeHierarchy/subtypes" -> if (of == "Shape") listOf(item("Square", app, 1), item("Circle", app, 0)) else emptyList<Any>()
                "typeHierarchy/supertypes" -> listOf(item("Any", util, 0))
                else -> before(method, params)
            }
        }
        val at = window.pointIn("twice", 2)
        window.window.click(at.x, at.y)
        window.window.keyDown("h", Modifiers(control = true))
        settle(window, 150)
        assertEquals(BottomTool.Hierarchy, ide.bottomTool)
        assertTrue(window.shows("Types around Shape") && window.shows("2 subtypes") && window.shows("Subtypes") && !window.shows("Callers"))
        assertEquals(listOf("Shape", "Circle", "Square"), ide.hierarchy!!.rows().map { it.item.name })
        window.screenshot(File("build/editor/ide-type-hierarchy.png"))
        window.clickText("App.kt:2")
        settle(window, 150)
        assertEquals("/work/kpui/src/main/App.kt", ide.files.activePath)
        assertEquals(1, ide.activeEditor!!.code.document.let { it.rope.lineOf(it.primary.head) })
        window.click("hierarchy-Supertypes")
        settle(window, 150)
        assertTrue(window.shows("1 supertype"))
        // Asked again it stays on that side; the calls of a function begin with the callers.
        ide.activeEditor!!.code.showTypeHierarchy()
        settle(window, 150)
        assertEquals(HierarchySide.Supertypes, ide.hierarchy!!.side)
    }

    // Kotlin's server says that it knows what extends a type and names nothing.
    @Test
    fun whatExtendsATypeIsReadFromTheFilesWhereTheServerDoesNotFindIt() {
        val ide = ide(options = ServerOptions(findsSubtypes = false))
        kotlinx.coroutines.runBlocking { fs.write("/work/kpui/src/main/Util.kt", "open class Shape : Any()\n") }
        kotlinx.coroutines.runBlocking { fs.write("/work/kpui/src/main/App.kt", "class Circle : Shape()\n\nval round = Circle()\n") }
        val before = server.answer
        server.answer = { method, params ->
            when (method) {
                "textDocument/prepareTypeHierarchy" -> listOf(mapOf("name" to "Shape", "kind" to 5, "uri" to util, "range" to FakeLanguageServer.range(0, 0, to = 24), "selectionRange" to FakeLanguageServer.range(0, 11, to = 16)))
                "typeHierarchy/subtypes", "textDocument/implementation" -> emptyList<Any>()
                "typeHierarchy/supertypes" -> listOf(mapOf("name" to "TheServersAny", "kind" to 5, "uri" to util, "range" to FakeLanguageServer.range(0, 0, to = 24), "selectionRange" to FakeLanguageServer.range(0, 11, to = 16)))
                else -> before(method, params)
            }
        }
        val window = open(ide)
        val code = ide.activeEditor!!.code
        code.document.setCaret(17)
        code.refresh()
        code.showTypeHierarchy()
        settle(window, 150)
        assertEquals(listOf("Shape", "Circle"), ide.hierarchy!!.rows().map { it.item.name })
        window.click("hierarchy-Supertypes")
        settle(window, 150)
        assertEquals(listOf("Shape", "TheServersAny"), ide.hierarchy!!.rows().map { it.item.name }, "what the server does know is its to say")
        code.goToImplementation()
        settle(window, 150)
        assertEquals(6, code.document.primary.head)
    }

    @Test
    fun theServersColouringIsLaidOverTheTokenizers() {
        val ide = ide()
        val window = open(ide)
        settle(window, 150)
        val code = ide.activeEditor!!.code
        assertEquals("[Property@23..30]", code.semanticTokens.describe(1))
        // Typing before it on its line moves it along.
        val at = window.pointIn("println", 0)
        window.window.click(at.x, at.y)
        window.window.textInput("x")
        assertEquals("[Property@24..31]", code.semanticTokens.describe(1))
    }

    @Test
    fun aServerThatIsNotInstalledIsNamedInTheStatusBar() {
        val window = open(ide(installed = false))
        assertTrue(window.shows("Fake is not installed"))
    }

    @Test
    fun whereTheServerIsMissingTheEditorsOwnKnowledgeIsThere() {
        val ide = ide(installed = false)
        val window = open(ide)
        val code = ide.activeEditor!!.code
        typeOnNewLine(window, "t")
        settle(window, 150)
        assertTrue("twice" in code.completionLabels(), "the names of the file: ${code.completionLabels()}")
        window.window.keyDown(Keys.Escape)
        // And where it is declared, from the project's files.
        val at = window.pointIn("twice", 2)
        window.window.click(at.x, at.y)
        window.window.keyDown("b", Modifiers(control = true))
        settle(window, 300)
        assertEquals("/work/kpui/src/main/Util.kt", ide.files.activePath)
    }

    @Test
    fun aMissingServerThatIsOnlyAnExtraIsNotNamed() {
        fs = project()
        val window = open(IdeView(fs, "/work/kpui", listOf(LanguageServerSpec("Fake", mapOf(".kt" to "kotlin"), isExtra = true) { null })))
        assertFalse(window.shows("Fake is not installed"))
    }

    @Test
    fun aProposalWithPlacesToFillInIsFilledInWithTab() {
        // As the servers for HTML and CSS do: `color` brings its colon, and asks for the values.
        val (client, end) = MemoryTransport.pair()
        server = FakeLanguageServer(end, mapOf("textDocumentSync" to mapOf("openClose" to true, "change" to 2), "completionProvider" to mapOf("triggerCharacters" to listOf(":"))))
        server.start(serverScope)
        fun item(label: String, text: String, line: Long, from: Int, to: Int, suggests: Boolean = false) = mapOf(
            "label" to label, "insertTextFormat" to 2, "textEdit" to mapOf("range" to FakeLanguageServer.range(line.toInt(), from, to = to), "newText" to text),
        ) + if (suggests) mapOf("command" to mapOf("title" to "Suggest", "command" to "editor.action.triggerSuggest")) else emptyMap()
        server.answer = { method, params ->
            val line = params["position"]["line"] as? Long ?: 0
            val before = server.texts["file:///work/kpui/src/main/App.css"]?.lines()?.getOrNull(line.toInt())?.take(params["position"]["character"].asInt() ?: 0).orEmpty()
            when {
                method != "textDocument/completion" -> null
                ':' in before -> listOf(item("url", "url(\${1:where}) \${2:how}\$0", line, before.length, before.length))
                else -> listOf(
                    item("background-image", "background-image: \$0;", line, 2, before.length, suggests = true),
                    item("image-rendering", "image-rendering: \$0;", line, 2, before.length, suggests = true),
                )
            }
        }
        fs = MemoryFs("/work/kpui/src/main/App.css" to "a {\n}\n")
        val spec = LanguageServerSpec("Fake", mapOf(".css" to "css"), options = { ServerOptions(snippets = true, initialization = mapOf("provideFormatter" to true)) }) { client }
        val ide = IdeView(fs, "/work/kpui", listOf(spec))
        val window = open(ide, file = "/work/kpui/src/main/App.css")
        val asked = server.messages.first { it["method"] == "initialize" }["params"]
        assertEquals(true, asked["initializationOptions"]["provideFormatter"])
        assertEquals(true, asked["capabilities"]["textDocument"]["completion"]["completionItem"]["snippetSupport"])

        val code = ide.activeEditor!!.code
        window.window.click(window.pointIn("a {", 0).x, window.pointIn("a {", 0).y)
        window.window.keyDown(Keys.End)
        window.window.keyDown(Keys.Enter)
        for (c in "background-i") {
            window.window.textInput(c.toString())
            settle(window, 50)
        }
        settle(window, 150)
        assertEquals(listOf("background-image"), code.completionLabels(), "the name goes on after its dash")
        window.window.keyDown(Keys.Enter)
        settle(window, 150)
        fun text() = code.document.rope.toString()
        assertTrue("background-image: ;" in text(), text())
        assertEquals(text().indexOf(';'), code.document.primary.head)
        assertEquals(listOf("url"), code.completionLabels(), "the values are listed at once")
        window.window.keyDown(Keys.Enter)
        settle(window)
        assertTrue("url(where) how;" in text(), text())
        window.window.textInput("a.png")
        window.window.keyDown(Keys.Tab)
        window.window.textInput("fixed")
        window.window.keyDown(Keys.Tab)
        settle(window)
        assertTrue("background-image: url(a.png) fixed;" in text(), text())
        assertEquals(text().indexOf(';'), code.document.primary.head)
        assertFalse(server.messages.any { it["method"] == "workspace/executeCommand" }, "that command is the editor's own")
    }

    @Test
    fun theStatusBarSaysWhyAServerStoppedAndStartsItAgain() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("server-light" to Theme.light(), "server-dark" to Theme.dark())) {
            val transports = ArrayList<MemoryTransport>()
            fs = project()
            val ide = IdeView(fs, "/work/kpui", listOf(LanguageServerSpec("Kotlin LSP", mapOf(".kt" to "kotlin")) { newServer().also { transports += it } }))
            val asked = ArrayList<String>()
            ide.onOpenUrl = { asked += it }
            val window = open(ide, theme, scale = 2f)
            transports.last().words = "This build of kotlin-server has expired.\nThe IDE will now close.\n" +
                "Please download a new build from https://github.com/kotlin/kotlin-lsp"
            transports.last().close()
            settle(window)
            window.click("languageServer")
            settle(window)
            assertTrue(ide.serverOpen)
            assertTrue(window.shows("Kotlin LSP stopped"))
            assertTrue(window.find { it.text?.contains("kotlin-server has expired") == true }.isNotEmpty())
            window.screenshot(File(out, "$name.png"))
            // The page its last words name is a click away.
            window.click("serverPage")
            assertEquals(listOf("https://github.com/kotlin/kotlin-lsp"), asked)
            window.click("restartServer")
            settle(window)
            assertFalse(ide.serverOpen)
            assertTrue(window.shows("fake"))
            assertEquals(2, transports.size)
            // One that runs has the same button, and a command.
            window.window.dispatch(RestartLanguageServer)
            settle(window)
            assertEquals(3, transports.size)
            assertEquals(fs.contents["/work/kpui/src/main/App.kt"], server.texts[app])
            window.dispose()
            host = null
        }
    }

    @Test
    fun csharpIsHighlighted() {
        val program = """
            |using System;
            |using System.Collections.Generic;
            |
            |namespace Homework;
            |
            |/// <summary>Sums the even numbers of a list.</summary>
            |public static class Program
            |{
            |    #region Helpers
            |    static int SumEven(List<int> numbers)
            |    {
            |        var sum = 0;
            |        foreach (var n in numbers)
            |        {
            |            if (n % 2 == 0) sum += n; // only even ones
            |        }
            |        return sum;
            |    }
            |    #endregion
            |
            |    public static void Main(string[] args)
            |    {
            |        var numbers = new List<int> { 1, 2, 3, 4, 10 };
            |        Console.WriteLine(${'$'}"Sum: {SumEven(numbers)}\n");
            |        string path = @"C:\temp\out.txt";
            |        char c = 'x';
            |        double ratio = 2.5e3d / 0x1F;
            |    }
            |}
            |""".trimMargin()
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("editor-csharp" to Theme.light(), "editor-csharp-dark" to Theme.dark())) {
            val ide = ide(installed = false)
            val window = HeadlessWindow(1000, 640, scale = 2f, clock = clock) { Themed(theme, ide) }
            host = window
            settle(window)
            ide.show("/work/kpui/Program.cs", program)
            settle(window)
            window.screenshot(File(out, "$name.png"))
            assertTrue(window.shows("SumEven"))
            window.dispose()
            host = null
        }
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("ide-problems" to Theme.light(), "ide-problems-dark" to Theme.dark())) {
            val ide = ide()
            val window = open(ide, theme, scale = 2f)
            publishProblems(window)
            val unknown = window.pointIn("unknown", 2)
            window.window.mouseMove(unknown.x, unknown.y)
            settle(window, 700)
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        assertTrue(File(out, "ide-problems.png").length() > 0)

        for ((name, theme) in listOf("ide-completion" to Theme.light(), "ide-completion-dark" to Theme.dark())) {
            val ide = ide()
            val window = open(ide, theme, scale = 2f)
            typeOnNewLine(window, "t")
            window.window.keyDown(Keys.Space, Modifiers(control = true))
            settle(window, 150)
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        for ((name, theme) in listOf("ide-problems-tool" to Theme.light(), "ide-problems-tool-dark" to Theme.dark())) {
            val ide = ide()
            val window = open(ide, theme, scale = 2f)
            publishProblems(window)
            kotlinx.coroutines.runBlocking {
                server.publish(util, mapOf("range" to FakeLanguageServer.range(0, 10, to = 11), "severity" to 2, "message" to "Parameter 'x' could be named better"))
            }
            ide.bottomTool = BottomTool.Problems
            settle(window, 150)
            window.screenshot(File(out, "$name.png"))
            window.dispose()
            host = null
        }
        run {
            val ide = ide()
            val window = open(ide, Theme.light(), scale = 2f)
            val at = window.pointIn("twice", 2)
            window.window.click(at.x, at.y)
            window.window.keyDown("f7", Modifiers(alt = true))
            settle(window, 150)
            window.screenshot(File(out, "ide-usages.png"))
            window.window.keyDown("f6", Modifiers(shift = true))
            settle(window, 150)
            window.screenshot(File(out, "ide-rename.png"))
            window.window.keyDown(Keys.Escape)
            publishProblems(window)
            val unknown = window.pointIn("unknown", 2)
            window.window.click(unknown.x, unknown.y)
            window.window.keyDown(Keys.Enter, Modifiers(alt = true))
            settle(window, 150)
            window.screenshot(File(out, "ide-code-actions.png"))
            window.window.keyDown(Keys.Escape)
            val println = window.pointIn("println", 0)
            window.window.click(println.x, println.y)
            window.window.keyDown(Keys.End)
            window.window.keyDown(Keys.Enter)
            window.window.textInput("pair")
            window.window.keyDown(Keys.Escape)
            window.window.textInput("(")
            window.window.textInput("1")
            window.window.textInput(",")
            settle(window, 150)
            window.screenshot(File(out, "ide-parameter-info.png"))
            window.dispose()
            host = null
        }
    }
}
