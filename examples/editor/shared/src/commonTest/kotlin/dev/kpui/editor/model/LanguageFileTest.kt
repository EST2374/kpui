package dev.kpui.editor.model

import dev.kpui.editor.model.language.BlockComment
import dev.kpui.editor.model.language.DescribedTokenizer
import dev.kpui.editor.model.language.Hole
import dev.kpui.editor.model.language.LanguageDescription
import dev.kpui.editor.model.language.LanguageFile
import dev.kpui.editor.model.language.Languages
import dev.kpui.editor.model.language.OwnLanguages
import dev.kpui.editor.model.language.StringRule
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.test.fail

class LanguageFileTest {
    // The languages are the program's, not a test's: every test leaves it as it found it.
    @AfterTest
    fun noOwnLanguages() = Languages.use(emptyList())

    private val oak = """
        {
          "name": "Oak",
          "endings": [".oak", "OAKS"],
          "programs": "oak",
          "lineComments": ["#"],
          "blockComments": [{"open": "/*", "close": "*/", "nests": true}, ["<!--", "-->"]],
          "strings": ["\"", {"open": "'", "escape": null}, {"open": "`", "spans": true, "holes": [{"open": "${'$'}{", "close": "}"}, "${'$'}"]}],
          "keywords": "fn let if else return",
          "types": ["int", "text"],
          "constants": "true false",
          "functions": "print",
          "declares": {"fn": "function", "let": "Property", "kind": "class"},
          "annotationMarks": "@",
          "blockTails": "then",
          "blockEnds": "end",
          "indentation": 2
        }
    """.trimIndent()

    private fun one(text: String, name: String = "oak.json"): LanguageDescription {
        val read = LanguageFile.read(text, name)
        assertEquals(emptyList(), read.problems)
        return read.languages.single()
    }

    private fun problems(text: String): List<String> = LanguageFile.read(text, "oak.json").problems

    private fun colours(tokenizer: Tokenizer, text: String): List<Pair<String, TokenKind>> {
        val out = ArrayList<Pair<String, TokenKind>>()
        val tokens = Tokens()
        var state = 0
        for (line in text.split("\n")) {
            state = tokenizer.tokenize(line, state, tokens)
            for (i in 0 until tokens.count) if (tokens.kind(i) != TokenKind.Whitespace) out += line.substring(tokens.start(i), tokens.end(i)) to tokens.kind(i)
        }
        return out
    }

    @Test
    fun aFileDescribesALanguage() {
        val language = one(oak)
        assertEquals("Oak", language.name)
        // Endings are written with or without the dot, in any letters.
        assertEquals(setOf("oak", "oaks"), language.endings)
        assertEquals(setOf("oak"), language.programs)
        assertEquals(listOf("#"), language.lineComments)
        assertEquals(listOf("/*" to "*/", "<!--" to "-->"), language.blockComments.map { it.open to it.close })
        assertTrue(language.blockComments[0].nests)
        assertFalse(language.blockComments[1].nests)
        assertEquals(listOf('\\', null, '\\'), language.strings.map { it.escape })
        assertEquals(listOf("\${" to "}", "$" to ""), language.strings[2].holes.map { it.open to it.close })
        assertEquals(setOf("fn", "let", "if", "else", "return"), language.keywords)
        assertEquals(mapOf("fn" to SymbolKind.Function, "let" to SymbolKind.Property, "kind" to SymbolKind.Class), language.declares)
        assertEquals("  ", language.indentation)
        // Words that open a block make a language whose blocks do not all stand in brackets.
        assertTrue(language.isFoldedByIndentation)
        assertFalse(language.isIndentedByBrackets)

        val read = colours(DescribedTokenizer(language), "fn add(a: int) # sum\n  let s = `a \${a} \$b` /* x /* y */ z */ @pure\n  return 'a\\' + print(true)")
        for (expected in listOf(
            "fn" to TokenKind.Keyword, "add" to TokenKind.Function, "int" to TokenKind.Keyword, "# sum" to TokenKind.Comment, "s" to TokenKind.Identifier, "\${" to TokenKind.Template,
            "\$b" to TokenKind.Template, "/* x /* y */ z */" to TokenKind.Comment, "@pure" to TokenKind.Annotation, "'a\\'" to TokenKind.String, "print" to TokenKind.Function, "true" to TokenKind.Keyword,
        )) assertTrue(expected in read, "$expected in $read")
    }

    @Test
    fun theNameIsTheFilesWhereItSaysNone() {
        assertEquals("oak", one("""{"endings": "oak"}""").name)
        assertEquals("Tree Script", one("""{"endings": "oak"}""", "/project/.kpui-editor/languages/Tree Script.json").name)
    }

    @Test
    fun aFileMayHoldSeveral() {
        val read = LanguageFile.read("""[{"name": "A", "endings": "a"}, {"name": "B"}, {"name": "C", "fileNames": ["Cfile"]}, 3]""", "all.json")
        assertEquals(listOf("A", "C"), read.languages.map { it.name })
        assertEquals(setOf("cfile"), read.languages[1].fileNames)
        assertEquals(2, read.problems.size)
        assertTrue(read.problems[0].startsWith("Language 2: It does not say which files are written in B"), read.problems[0])
        assertTrue(read.problems[1].startsWith("Language 4: "), read.problems[1])
    }

    @Test
    fun whatIsWrongIsSaidInWords() {
        assertEquals(listOf("It is no JSON: Unexpected 'x' in line 3"), problems("{\n  \"name\": \"Oak\",\n  \"endings\": x\n}"))
        assertEquals(listOf("\"keywrds\" is no key of a language; \"keywords\" is one."), problems("""{"endings": "oak", "keywrds": "if"}"""))
        assertEquals(listOf("\"colour\" is no key of a language."), problems("""{"endings": "oak", "colour": "red"}"""))
        assertEquals(listOf("\"keywords\" is a list of words, as [\"if\", \"else\"] or \"if else\"."), problems("""{"endings": "oak", "keywords": {"if": 1}}"""))
        assertEquals(listOf("\"ignoresCase\" is true or false, without quotes."), problems("""{"endings": "oak", "ignoresCase": "yes"}"""))
        assertEquals(listOf("\"class\" in \"declares\" declares one of namespace, class, interface, object, enum, function, property."), problems("""{"endings": "oak", "declares": {"class": "type", "fn": "function"}}"""))
        assertEquals(listOf("\"like\" names \"Oakish\", which is no language the editor knows."), problems("""{"endings": "oak", "like": "Oakish"}"""))
        assertEquals(listOf("\"indentation\" is a number of spaces, as 2, or \"tab\"."), problems("""{"endings": "oak", "indentation": "two"}"""))
        assertEquals(listOf("The comment \"/*\" in \"blockComments\" needs something that closes it."), problems("""{"endings": "oak", "blockComments": [["/*", ""]]}"""))
        assertEquals(listOf("\"«\" in \"strings\" begins with a character the editor cannot look for: only those of ASCII, and no space."), problems("""{"endings": "oak", "strings": ["«"]}"""))
        assertEquals(listOf("The \"escape\" of the string \"'\" is one character, or null for none."), problems("""{"endings": "oak", "strings": [{"open": "'", "escape": "\\\\"}]}"""))
        assertEquals(listOf("\"until\" is nothing that \"strings\" knows; it knows open, close, escape, spans, holes, kept, isCharacter, isLong."), problems("""{"endings": "oak", "strings": [{"open": "'", "until": "'"}]}"""))
        assertEquals(listOf("The \"shared\" of the hole \"{$\" counts the last characters of its \"open\" that are code already: less than all of them."), problems("""{"endings": "oak", "hereHoles": [{"open": "{$", "close": "}", "shared": 2}]}"""))
        assertEquals(listOf("A language is written between { and }."), problems("\"oak\""))
        // A slip in one key leaves the others their say.
        val read = LanguageFile.read("""{"endings": "oak", "keywords": 3, "constants": "true"}""", "oak.json")
        assertEquals(setOf("true"), read.languages.single().constants)
        assertEquals(1, read.problems.size)
    }

    @Test
    fun moreStringsThanFitAreLeftOut() {
        val strings = (0 until 40).joinToString(", ") { "\"s$it\"" }
        val read = LanguageFile.read("""{"endings": "oak", "strings": [$strings], "blockComments": [${(0 until 9).joinToString(", ") { "[\"c$it\", \"x\"]" }}]}""", "oak.json")
        assertEquals(30, read.languages.single().strings.size)
        assertEquals(8, read.languages.single().blockComments.size)
        assertEquals(2, read.problems.size)
        // What reads it can be made, which fails for more.
        DescribedTokenizer(read.languages.single())
    }

    @Test
    fun likeALanguageTheEditorKnows() {
        val dialect = one("""{"name": "Oak", "like": "lua", "endings": "oak", "keywords": "fn end", "blockWithin": "fn"}""")
        assertEquals(setOf("oak"), dialect.endings)
        // Lua's scripts stay Lua's.
        assertEquals(emptySet(), dialect.programs)
        assertEquals(Languages.Lua.lineComments, dialect.lineComments)
        assertEquals(Languages.Lua.strings, dialect.strings)
        assertEquals(setOf("fn", "end"), dialect.keywords)
        assertEquals(Languages.Lua.blockEnds, dialect.blockEnds)
        assertEquals(setOf("fn"), dialect.blockWithin)
        assertTrue(dialect.isFoldedByIndentation)

        // Without files of its own it is that language, described anew.
        val more = one("""{"like": "Lua", "functions": "print log"}""", "Lua.json")
        assertEquals(Languages.Lua.endings, more.endings)
        assertEquals(Languages.Lua.programs, more.programs)
        assertEquals(setOf("print", "log"), more.functions)
        assertEquals(Languages.Swift.isIndentedByBrackets, one("""{"like": "Swift", "endings": "sw"}""").isIndentedByBrackets)
        // PHP's code is described too, though its pages have a tokenizer of their own.
        assertEquals(Languages.Php.keywords, one("""{"like": "php", "endings": "phpx"}""").keywords)
    }

    // Every value of a description, with those of its rules, to compare two of them.
    private fun valuesOf(language: LanguageDescription): List<Any?> = listOf(
        language.name, language.endings, language.fileNames, language.programs, language.lineComments, language.firstComments, language.blockComments.map { valuesOf(it) },
        language.strings.map { valuesOf(it) }, language.quotes, language.pairQuotes, language.hereDocument, language.hereHoles.map { valuesOf(it) }, language.hasPatterns, language.spansPatterns,
        language.keywords, language.types, language.constants, language.functions, language.declares, language.namedFunctions, language.assigned, language.signature, language.ignoresCase,
        language.nameCharacters, language.nameEndings, language.variableMarks, language.variableSigns, language.annotationMarks, language.hasSymbols, language.callsInBrackets,
        language.callsWithoutBrackets, language.hasCapitalTypes, language.signs, language.blockWords, language.blockWithin, language.blockTails, language.blockEnds,
        language.isFoldedByIndentation, language.isIndentedByBrackets, language.indentation,
    )

    private fun valuesOf(comment: BlockComment): List<Any?> = listOf(comment.open, comment.close, comment.nests, comment.isOwnLines, comment.isLong)

    private fun valuesOf(string: StringRule): List<Any?> = listOf(string.open, string.close, string.escape, string.spans, string.holes.map { valuesOf(it) }, string.kept, string.isCharacter, string.isLong)

    private fun valuesOf(hole: Hole): List<Any?> = listOf(hole.open, hole.close, hole.shared)

    @Test
    fun everyLanguageOfTheEditorCanBeWrittenAndReadAgain() {
        for (language in Languages.all + Languages.Php) {
            val text = LanguageFile.write(language)
            val read = LanguageFile.read(text, "${language.name}.json")
            assertEquals(emptyList(), read.problems, language.name)
            assertEquals(valuesOf(language), valuesOf(read.languages.single()), text)
            // Written as a person would: no line runs far off the window.
            assertTrue(text.lines().none { it.endsWith(' ') } && text.lines().all { it.length <= 106 || !it.startsWith("    \"") }, "lines too long or with a space at the end: $text")
        }
        assertEquals(41, LanguageFile.keys.size)
    }

    @Test
    fun theSampleColoursAtOnce() {
        val sample = one(LanguageFile.sample("Oak", "oak"))
        assertEquals("Oak", sample.name)
        assertEquals(setOf("oak"), sample.endings)
        val read = colours(DescribedTokenizer(sample), "fn main() # go\n  let x = 'a' /* b */")
        assertTrue("fn" to TokenKind.Keyword in read && "# go" to TokenKind.Comment in read && "'a'" to TokenKind.String in read && "/* b */" to TokenKind.Comment in read, read.toString())
        // A name with signs in it is still JSON.
        assertEquals("A \"b\"", one(LanguageFile.sample("A \"b\"", "a\\b")).name)
    }

    @Test
    fun theUsersLanguagesComeFirst() {
        val own = LanguageFile.read("""[{"name": "Oak", "endings": "oak", "fileNames": "Oakfile", "programs": "oak", "keywords": "fn", "declares": {"fn": "function"}},
            {"name": "My Kotlin", "endings": "kt", "keywords": "fun"}, {"name": "My C", "endings": "c h", "keywords": "int"}]""", "own.json").languages
        assertSame(PlainTokenizer, Tokenizer.forFile("a.oak"))
        Languages.use(own)
        val oak = Tokenizer.forFile("a.oak")
        assertEquals("Oak", (oak as DescribedTokenizer).description.name)
        assertSame(oak, Languages.of(own[0]))
        assertSame(oak, Tokenizer.forFile("A.OAK"))
        assertSame(oak, Tokenizer.forFile("Oakfile"))
        assertSame(oak, Tokenizer.forFile("build", "#!/usr/bin/env oak"))
        // One that the editor has itself can be described anew, also where it knows the files by more than their ending.
        assertEquals("My Kotlin", Tokenizer.forFile("Main.kt").toString())
        assertEquals("My C", Tokenizer.forFile("main.h").toString())
        assertSame(JavaTokenizer, Tokenizer.forFile("Main.java"))
        assertSame(Languages.of(Languages.Lua), Tokenizer.forFile("a.lua"))
        // It has an outline and is found by Go to Symbol as the editor's own are.
        assertEquals(listOf("go"), Outline.of(Rope.of("fn go()\n"), oak).map { it.name })
        assertTrue(ProjectSymbols.reads("a.oak"))

        Languages.use(emptyList())
        assertSame(PlainTokenizer, Tokenizer.forFile("a.oak"))
        assertSame(KotlinTokenizer, Tokenizer.forFile("Main.kt"))
        assertSame(CTokenizer, Tokenizer.forFile("main.h"))
    }

    @Test
    fun theyAreColouredBetweenTheFencesOfAText() {
        val text = "```oak\nfn a # b\n```\n\n```lua\nlocal a -- b\n```"
        fun read(): List<Pair<String, TokenKind>> = colours(MarkdownTokenizer, text)
        assertFalse("fn" to TokenKind.Keyword in read())
        Languages.use(LanguageFile.read("""{"name": "Oak", "endings": "oak", "keywords": "fn", "lineComments": "#"}""", "oak.json").languages)
        val with = read()
        assertTrue("fn" to TokenKind.Keyword in with && "# b" to TokenKind.Comment in with && "local" to TokenKind.Keyword in with && "-- b" to TokenKind.Comment in with, with.toString())
        // A state that names a language which is gone since reads as nothing rather than failing.
        val state = MarkdownTokenizer.tokenize("```oak", 0, Tokens())
        Languages.use(emptyList())
        MarkdownTokenizer.tokenize("fn a # b", state, Tokens())
        val without = read()
        assertTrue("fn" to TokenKind.Keyword !in without && "local" to TokenKind.Keyword in without, without.toString())
    }

    @Test
    fun aProjectsFolderAndTheUsersOwn() = runTest {
        val disk = TestDisk(
            "/p/.kpui-editor/languages/oak.json" to """{"endings": "oak", "keywords": "fn"}""",
            "/p/.kpui-editor/languages/Birch.JSON" to """{"endings": "birch", "keywrds": "fn"}""",
            "/p/.kpui-editor/languages/notes.txt" to "not one",
            "/p/.kpui-editor/languages/broken.json" to "{",
            "/p/.kpui-editor/languages/more/pine.json" to """{"endings": "pine"}""",
            "/p/.kpui-editor/other.json" to """{"endings": "other"}""",
            "/p/src/languages/elm.json" to """{"endings": "elm"}""",
        )
        val found = OwnLanguages.read(disk, "/p", """[{"name": "Mine", "endings": "oak mine"}, {"name": "Fir", "endings": "fir"}]""")
        // The project's by their files' names, then the user's.
        assertEquals(listOf("Birch", "oak", "Mine", "Fir"), found.languages.map { it.name })
        assertEquals(
            listOf("Birch.JSON" to "\"keywrds\" is no key of a language; \"keywords\" is one.", "broken.json" to "It is no JSON: Expected a key", "Your own languages" to "oak reads some of Mine's files already."),
            found.problems.map { it.file to it.text.substringBefore(" in line") },
        )
        assertEquals("Birch.JSON: \"keywrds\" is no key of a language; \"keywords\" is one. And 2 more.", found.told(1))
        Languages.use(found.languages)
        // Where two claim a file, the project's has it.
        assertEquals("oak", Tokenizer.forFile("a.oak").toString())
        assertEquals("Mine", Tokenizer.forFile("a.mine").toString())

        val none = OwnLanguages.read(TestDisk("/q/a.txt" to ""), "/q")
        assertEquals(emptyList(), none.languages)
        assertNull(none.told())
        assertEquals(emptyList(), OwnLanguages.read(TestDisk("/q/a.txt" to ""), "/gone").languages)

        assertTrue(OwnLanguages.isOne("/p", "/p/.kpui-editor/languages/oak.json"))
        assertTrue(OwnLanguages.isOne("/p/", "/p/.kpui-editor/languages/Birch.JSON"))
        assertFalse(OwnLanguages.isOne("/p", "/p/.kpui-editor/languages/notes.txt"))
        assertFalse(OwnLanguages.isOne("/p", "/p/.kpui-editor/other.json"))
        assertFalse(OwnLanguages.isOne("/p", "/p/src/.kpui-editor/languages/oak.json"))
        assertFalse(OwnLanguages.isOne("/p", "/p/src/languages/elm.json"))
    }

    // Signs and words that descriptions and code are thrown together from: what begins and ends things in real languages, and what is close to it.
    private val pieces = listOf(
        "#", "//", "/*", "*/", "--", "--[[", "]]", "[[", "\"", "'", "`", "\"\"\"", "<<", "<<<", "%", "%w", "q", "s", "r\"", "\${", "}", "{", "$", "@", ":", "=", "==", "]", "[", "(", ")", "<", ">", "\\", "/", "|", "~", "!",
        "?", "a", "if", "end", "do", "fn", "END", "é", "«", "»", "😀", "0", "1.5", ".", ",", ";", "-", "+", "_", "rem", "=begin", "=end", "\t", " ", "  ",
    )

    private fun Random.piece(): String = pieces[nextInt(pieces.size)]

    private fun Random.some(most: Int): List<String> = List(nextInt(most + 1)) { piece() + if (nextInt(4) == 0) piece() else "" }

    private fun Random.written(): String {
        fun list(items: List<String>): String = items.joinToString(", ", "[", "]") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"").replace("\t", "\\t") + "\"" }
        fun text(value: String): String = list(listOf(value)).removePrefix("[").removeSuffix("]")
        fun flag(): String = nextBoolean().toString()
        fun holes(): String = some(2).joinToString(", ", "[", "]") { if (nextBoolean()) text(it) else "{\"open\": ${text(it)}, \"close\": ${text(piece())}, \"shared\": ${nextInt(3)}}" }
        val fields = ArrayList<String>()
        fields += "\"endings\": \"x\""
        if (nextBoolean()) fields += "\"lineComments\": ${list(some(3))}"
        if (nextInt(3) == 0) fields += "\"firstComments\": ${list(some(2))}"
        if (nextBoolean()) fields += "\"blockComments\": " + some(3).joinToString(", ", "[", "]") { "{\"open\": ${text(it)}, \"close\": ${text(piece())}, \"nests\": ${flag()}, \"isOwnLines\": ${nextInt(4) == 0}, \"isLong\": ${nextInt(4) == 0}}" }
        if (nextBoolean()) {
            fields += "\"strings\": " + some(4).joinToString(", ", "[", "]") {
                "{\"open\": ${text(it)}, \"close\": ${text(if (nextBoolean()) it else if (nextInt(4) == 0) "" else piece())}, \"escape\": ${if (nextBoolean()) "null" else text(piece().take(1))}, \"spans\": ${flag()}, \"holes\": ${holes()}, " +
                    "\"kept\": ${list(some(2))}, \"isCharacter\": ${nextInt(4) == 0}, \"isLong\": ${nextInt(4) == 0}}"
            }
        }
        if (nextBoolean()) fields += "\"quotes\": ${list(some(3))}"
        if (nextBoolean()) fields += "\"pairQuotes\": ${list(some(2))}"
        if (nextBoolean()) fields += "\"hereDocument\": ${text(piece())}"
        if (nextBoolean()) fields += "\"hereHoles\": ${holes()}"
        for (flag in listOf("hasPatterns", "spansPatterns", "ignoresCase", "hasSymbols", "callsInBrackets", "callsWithoutBrackets", "hasCapitalTypes", "isFoldedByIndentation", "isIndentedByBrackets")) if (nextBoolean()) fields += "\"$flag\": ${flag()}"
        for (words in listOf("keywords", "types", "constants", "functions", "namedFunctions", "signs", "blockWords", "blockWithin", "blockTails", "blockEnds")) if (nextBoolean()) fields += "\"$words\": ${list(some(4))}"
        for (signs in listOf("nameCharacters", "nameEndings", "variableMarks", "variableSigns", "annotationMarks")) if (nextBoolean()) fields += "\"$signs\": ${text(piece() + piece())}"
        for (kinds in listOf("declares", "assigned")) if (nextBoolean()) fields += "\"$kinds\": {${text(piece())}: \"function\", \"fn\": \"class\"}"
        if (nextBoolean()) fields += "\"signature\": ${text(piece())}"
        return fields.joinToString(", ", "{", "}")
    }

    @Test
    fun whateverAFileSaysTheCodeIsReadToTheEnd() {
        for (seed in 0 until 3_000) {
            val random = Random(seed)
            val file = random.written()
            val lines = List(1 + random.nextInt(6)) { List(random.nextInt(12)) { random.piece() + if (random.nextBoolean()) " " else "" }.joinToString("") }
            try {
                val language = LanguageFile.read(file, "x.json").languages.single()
                val tokenizer = DescribedTokenizer(language)
                val tokens = Tokens()
                var state = 0
                for (line in lines) {
                    state = tokenizer.tokenize(line, state, tokens)
                    assertTrue(state in 0 until (1 shl 18), "\"$line\" ends in $state")
                    var at = 0
                    for (i in 0 until tokens.count) {
                        assertEquals(at, tokens.start(i), "a gap in \"$line\": $tokens")
                        assertTrue(tokens.end(i) > at, "an empty token in \"$line\": $tokens")
                        at = tokens.end(i)
                    }
                    assertEquals(line.length, at, "the end of \"$line\": $tokens")
                    tokenizer.opensBlock(line)
                    tokenizer.closesBlock(line)
                }
                val rope = Rope.of(lines.joinToString("\n"))
                Outline.of(rope, tokenizer)
                // What it wrote back is the same language.
                assertEquals(valuesOf(language), valuesOf(LanguageFile.read(LanguageFile.write(language), "x.json").languages.single()))
            } catch (wrong: Throwable) {
                fail("Seed $seed: ${wrong.message}\n$file\n${lines.joinToString("\n")}", wrong)
            }
        }
    }

    @Test
    fun aFileThatIsTooLongIsNotRead() {
        val read = LanguageFile.read("[" + " ".repeat(LanguageFile.LONGEST) + "]", "x.json")
        assertEquals(emptyList(), read.languages)
        assertNotNull(read.problems.singleOrNull())
    }
}
