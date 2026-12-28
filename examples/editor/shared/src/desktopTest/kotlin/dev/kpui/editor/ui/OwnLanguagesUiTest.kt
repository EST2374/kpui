package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.EditorStore
import dev.kpui.editor.model.KotlinTokenizer
import dev.kpui.editor.model.MemoryStore
import dev.kpui.editor.model.PlainTokenizer
import dev.kpui.editor.model.StartPlan
import dev.kpui.editor.model.TestDisk
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokens
import dev.kpui.editor.model.language.LanguageFile
import dev.kpui.editor.model.language.Languages
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Languages that the user describes in files: in the project, for every project, and what the IDE makes of them. */
class OwnLanguagesUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    @BeforeTest
    fun checkStaleReads() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Languages.use(emptyList())
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private val root = "/home/me/Work/grove"
    private val described = "$root/.kpui-editor/languages/oak.json"
    private val code = "$root/src/tree.oak"
    private val own = "/home/me/.config/kpui-editor/languages.json"

    private val oak = """
        |{
        |  "name": "Oak",
        |  "endings": ["oak"],
        |  "lineComments": ["#"],
        |  "strings": ["\"", {"open": "`", "spans": true, "holes": [{"open": "${'$'}{", "close": "}"}]}],
        |  "keywords": "kind grow let if else return",
        |  "types": "rings leaf",
        |  "constants": "true false none",
        |  "functions": "print",
        |  "declares": {"grow": "function", "kind": "class", "let": "property"},
        |  "annotationMarks": "@"
        |}
        |
    """.trimMargin()

    private val tree = """
        |# How an oak grows, a year at a time.
        |kind Tree {
        |  let age: rings = 0
        |
        |  @yearly
        |  grow ring(rain: rings) {
        |    if rain > 40 { age = age + 1 }
        |    print(`now ${'$'}{age} rings`)
        |    return true
        |  }
        |}
        |
    """.trimMargin()

    private lateinit var disk: TestDisk

    private fun disk(vararg more: Pair<String, String>) = TestDisk(
        "$root/README.md" to "# Grove\n\n```oak\ngrow a() # b\n```\n",
        code to tree,
        "$root/src/notes.lua" to "local a = 1\n",
        "$root/src/Main.kt" to "fun main() = Unit\n",
        *more,
    ).also { disk = it }

    // A store whose texts are files of the disk, as the desktop program's are.
    private class DiskStore(val fs: TestDisk, val folder: String) : EditorStore {
        override fun read(name: String): String? = fs.contents["$folder/$name"]

        override fun write(name: String, text: String) {
            fs.contents["$folder/$name"] = text
        }

        override fun pathOf(name: String): String = "$folder/$name"
    }

    private fun open(fs: TestDisk, vararg files: String, store: EditorStore = MemoryStore(), theme: Theme = Theme.light(), scale: Float = 1f, width: Int = 1000, height: Int = 640): Pair<Workbench, HeadlessWindow> {
        val bench = Workbench(fs, emptyList(), "/home/me", store, fs::exists)
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, bench) }
        host = window
        bench.start(StartPlan(root, files.toList(), emptyList(), emptyList()))
        settle(window)
        return bench to window
    }

    // Lets the coroutines run: listing on the UI thread, reading a file on another one.
    private fun settle(window: HeadlessWindow, millis: Int = 80) {
        repeat(millis / 10) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    private fun HeadlessWindow.type(text: String) {
        for (c in text) window.textInput(c.toString())
        settle(this)
    }

    private fun HeadlessWindow.choose(menu: String, item: String) {
        click(menu)
        settle(this)
        clickText(item)
        settle(this)
    }

    private val ctrl = Modifiers(control = true)

    private fun languageOf(bench: Workbench, path: String): String = bench.ide!!.editorOf(path)!!.code.tokenizer.toString()

    // The words of the file's first lines with their kinds, as the editor colours them.
    private fun colours(bench: Workbench, path: String): List<Pair<String, TokenKind>> {
        val view = bench.ide!!.editorOf(path)!!.code
        val out = ArrayList<Pair<String, TokenKind>>()
        val tokens = Tokens()
        var state = 0
        for (line in view.document.rope.toString().split("\n")) {
            state = view.tokenizer.tokenize(line, state, tokens)
            for (i in 0 until tokens.count) if (tokens.kind(i) != TokenKind.Whitespace) out += line.substring(tokens.start(i), tokens.end(i)) to tokens.kind(i)
        }
        return out
    }

    // Writes [text] in place of the file in front and saves it.
    private fun rewrite(bench: Workbench, window: HeadlessWindow, text: String) {
        val path = bench.ide!!.files.activePath!!
        window.key("a", ctrl)
        // All at once, as pasted: nothing is indented or closed for it.
        window.window.textInput(text)
        settle(window)
        window.key("s", ctrl)
        settle(window)
        assertEquals(text, disk.contents[path])
    }

    @Test
    fun aLanguageOfTheProjectsColoursItsFilesAndListsThem() {
        val fs = disk(described to oak)
        val (bench, window) = open(fs, code)
        val ide = bench.ide!!
        assertEquals(listOf("Oak"), ide.ownLanguages.map { it.name })
        assertEquals(emptyList(), ide.languageProblems)
        assertEquals("Oak", languageOf(bench, code))
        val read = colours(bench, code)
        for (expected in listOf(
            "# How an oak grows, a year at a time." to TokenKind.Comment, "kind" to TokenKind.Keyword, "Tree" to TokenKind.Type, "rings" to TokenKind.Keyword, "@yearly" to TokenKind.Annotation,
            "ring" to TokenKind.Function, "print" to TokenKind.Function, "\${" to TokenKind.Template, "true" to TokenKind.Keyword,
        )) assertTrue(expected in read, "$expected in $read")
        // Its declarations are in the structure, and Ctrl+/ writes its comment.
        window.key("f12", ctrl)
        assertTrue(window.shows("Tree") && window.shows("ring"), "the file's structure")
        window.key(Keys.Escape)
        ide.activeEditor!!.code.document.setCaret(tree.indexOf("  let age"))
        window.key("/", ctrl)
        assertTrue("\n#  let age" in ide.activeEditor!!.code.document.rope.toString(), ide.activeEditor!!.code.document.rope.toString())
        // The languages of the editor stay as they are.
        ide.open("$root/src/Main.kt")
        ide.open("$root/src/notes.lua")
        settle(window)
        assertEquals(KotlinTokenizer, ide.editorOf("$root/src/Main.kt")!!.code.tokenizer)
        assertEquals("Lua", languageOf(bench, "$root/src/notes.lua"))
        // They are the project's: closed, nothing is left of them.
        bench.closeProject()
        settle(window)
        assertEquals(emptyList(), Languages.own.languages)
    }

    @Test
    fun savingADescriptionColoursTheOpenFilesAtOnce() {
        val fs = disk(described to oak)
        val (bench, window) = open(fs, code, "$root/README.md", described)
        val ide = bench.ide!!
        assertFalse("age" to TokenKind.Keyword in colours(bench, code))
        val before = ide.editorOf(code)!!.code.tokenizer
        rewrite(bench, window, oak.replace("grow let if", "grow let age if"))
        assertTrue(ide.editorOf(code)!!.code.tokenizer !== before)
        assertTrue("age" to TokenKind.Keyword in colours(bench, code))
        assertTrue(window.shows("1 language of your own: Oak"), "a note says what was read")
        // What is wrong is said, and the rest of the file still counts.
        rewrite(bench, window, oak.replace("\"keywords\"", "\"keywrds\""))
        assertEquals(listOf("oak.json" to "\"keywrds\" is no key of a language; \"keywords\" is one."), ide.languageProblems.map { it.file to it.text })
        assertTrue(window.shows("oak.json: \"keywrds\" is no key of a language; \"keywords\" is one."))
        assertEquals("Oak", languageOf(bench, code))
        assertTrue("grow" to TokenKind.Keyword !in colours(bench, code) && "# How an oak grows, a year at a time." to TokenKind.Comment in colours(bench, code))
        // A file that is no JSON at all takes the language away, until it is one again.
        rewrite(bench, window, "{\n  \"name\": Oak\n}\n")
        assertEquals(PlainTokenizer, ide.editorOf(code)!!.code.tokenizer)
        assertTrue(window.shows("oak.json: It is no JSON: Unexpected 'O' in line 2"), ide.languageProblems.toString())
        rewrite(bench, window, oak)
        assertEquals("Oak", languageOf(bench, code))
        assertEquals(emptyList(), ide.languageProblems)
    }

    @Test
    fun aDescriptionThatIsDeletedTakesItsLanguageAlong() {
        val fs = disk(described to oak)
        val (bench, window) = open(fs, code)
        val ide = bench.ide!!
        assertEquals("Oak", languageOf(bench, code))
        ide.select(described)
        ide.openDeleteFile()
        settle(window)
        window.click("deleteConfirm")
        settle(window, 200)
        assertNull(fs.contents[described])
        assertEquals(PlainTokenizer, ide.editorOf(code)!!.code.tokenizer)
        assertEquals(emptyList(), ide.ownLanguages)
        assertEquals(emptyList(), Languages.own.languages)
    }

    @Test
    fun describeALanguageAsksForItsFilesAndMakesTheDescription() {
        val fs = disk()
        val (bench, window) = open(fs, code)
        val ide = bench.ide!!
        assertEquals(PlainTokenizer, ide.editorOf(code)!!.code.tokenizer)
        window.choose("File", "Describe a language…")
        assertEquals(IdeView.FilePrompt.Language, ide.filePrompt)
        assertTrue(window.shows("Describe a language for files that end in"))
        assertTrue(window.shows("Its colours, comments and outline are described in grove/.kpui-editor/languages"))
        // The ending of the file in front is proposed, and typing takes its place.
        window.type("a b")
        window.key(Keys.Enter)
        assertTrue(window.shows("An ending has no dot or space in it"))
        window.key("a", ctrl)
        window.type(".OAK")
        window.key(Keys.Enter)
        settle(window)
        assertNull(ide.filePrompt)
        assertEquals(LanguageFile.sample("Oak", "oak"), fs.contents[described])
        assertEquals(described, ide.files.activePath)
        assertTrue(ide.tree.indexOf(described) >= 0, "it shows in the tree")
        // The file in the back is coloured by it at once.
        assertEquals("Oak", languageOf(bench, code))
        assertEquals(listOf("Oak"), ide.ownLanguages.map { it.name })

        // Asked again, the same file opens, whatever it is called.
        fs.contents["$root/.kpui-editor/languages/trees.json"] = fs.contents.remove(described)!!
        ide.open(code)
        settle(window)
        window.choose("File", "Describe a language…")
        window.key(Keys.Enter)
        settle(window)
        assertEquals("$root/.kpui-editor/languages/trees.json", ide.files.activePath)
        assertNull(fs.contents[described])

        // In a Kotlin file nothing is proposed: Enter alone would not take its colours away.
        ide.open("$root/src/Main.kt")
        settle(window)
        window.choose("File", "Describe a language…")
        window.key(Keys.Enter)
        assertTrue(window.shows("The end of the files' names, as oak for tree.oak"))
        window.key(Keys.Escape)
        assertNull(ide.filePrompt)

        // A language of the editor's own starts with all that the editor knows of it.
        ide.open("$root/src/notes.lua")
        settle(window)
        window.choose("File", "Describe a language…")
        window.key(Keys.Enter)
        settle(window)
        val lua = assertNotNull(fs.contents["$root/.kpui-editor/languages/lua.json"])
        assertEquals(LanguageFile.write(Languages.Lua), lua)
        assertEquals("Lua", languageOf(bench, "$root/src/notes.lua"))
        assertTrue(ide.editorOf("$root/src/notes.lua")!!.code.tokenizer !== Languages.of(Languages.Lua), "the project's description reads it now")
    }

    @Test
    fun languagesForEveryProjectAreAFileOfTheUsers() {
        val fs = disk()
        val (bench, window) = open(fs, code, store = DiskStore(fs, "/home/me/.config/kpui-editor"))
        val ide = bench.ide!!
        window.choose("File", "Languages for every project…")
        settle(window)
        assertEquals(own, ide.files.activePath)
        val made = assertNotNull(fs.contents[own])
        assertEquals(listOf("Oak"), LanguageFile.read(made, "own.json").languages.map { it.name })
        assertEquals(PlainTokenizer, ide.editorOf(code)!!.code.tokenizer, "nothing counts before it is saved")
        rewrite(bench, window, made.replace("\"if else", "\"kind grow if else"))
        assertEquals("Oak", languageOf(bench, code))
        assertTrue("grow" to TokenKind.Keyword in colours(bench, code))
        // The project's own description of the same files comes first.
        fs.contents[described] = oak.replace("\"Oak\"", "\"Oak of the grove\"")
        ide.readLanguages()
        settle(window)
        assertEquals("Oak of the grove", languageOf(bench, code))
        assertEquals(listOf("Your own languages" to "Oak of the grove reads some of Oak's files already."), ide.languageProblems.map { it.file to it.text })
    }

    @Test
    fun aStoreWithoutFilesStillGivesTheUsersLanguages() {
        val fs = disk()
        val store = MemoryStore()
        store.texts["languages.json"] = "[$oak]"
        val (bench, window) = open(fs, code, "$root/README.md", store = store)
        assertEquals("Oak", languageOf(bench, code))
        // Between the fences of a text, too.
        assertTrue("grow" to TokenKind.Keyword in colours(bench, "$root/README.md") && "# b" to TokenKind.Comment in colours(bench, "$root/README.md"))
        // There is no file to open, so nothing offers one.
        window.click("File")
        settle(window)
        assertTrue(window.shows("Describe a language…"))
        assertFalse(window.shows("Languages for every project…"))
    }

    @Test
    fun pictures() {
        val dir = File("build/editor").apply { mkdirs() }
        val dark = Theme.dark()
        for (theme in listOf(Theme.light(), dark)) {
            val name = if (theme === dark) "dark" else "light"
            val fs = disk(described to oak)
            val (bench, window) = open(fs, described, code, theme = theme, scale = 2f)
            settle(window, 300)
            File(dir, "own-language-code-$name.png").writeBytes(window.renderPng())
            bench.ide!!.open(described)
            settle(window, 300)
            File(dir, "own-language-file-$name.png").writeBytes(window.renderPng())
            rewrite(bench, window, oak.replace("\"keywords\"", "\"keywrds\""))
            File(dir, "own-language-problem-$name.png").writeBytes(window.renderPng())
            bench.ide!!.open(code)
            settle(window)
            window.choose("File", "Describe a language…")
            settle(window, 300)
            File(dir, "own-language-prompt-$name.png").writeBytes(window.renderPng())
            window.dispose()
        }
        host = null
    }
}
