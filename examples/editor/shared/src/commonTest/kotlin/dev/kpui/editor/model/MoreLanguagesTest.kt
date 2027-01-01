package dev.kpui.editor.model

import dev.kpui.editor.model.TokenKind.Annotation
import dev.kpui.editor.model.TokenKind.Comment
import dev.kpui.editor.model.TokenKind.Function
import dev.kpui.editor.model.TokenKind.Identifier
import dev.kpui.editor.model.TokenKind.Keyword
import dev.kpui.editor.model.TokenKind.Number
import dev.kpui.editor.model.TokenKind.Operator
import dev.kpui.editor.model.TokenKind.Parameter
import dev.kpui.editor.model.TokenKind.Property
import dev.kpui.editor.model.TokenKind.Punctuation
import dev.kpui.editor.model.TokenKind.String
import dev.kpui.editor.model.TokenKind.Template
import dev.kpui.editor.model.TokenKind.Type
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MoreLanguagesTest {
    private val js = ScriptTokenizer.JavaScript
    private val ts = ScriptTokenizer.TypeScript
    private val html = MarkupTokenizer.Html

    /** The words of [text] with their kinds, without the spaces; checks that every character has one. */
    private fun read(tokenizer: Tokenizer, text: String): List<Pair<String, TokenKind>> {
        val out = ArrayList<Pair<String, TokenKind>>()
        val tokens = Tokens()
        var state = 0
        for (line in text.split("\n")) {
            state = tokenizer.tokenize(line, state, tokens)
            var at = 0
            for (i in 0 until tokens.count) {
                assertEquals(at, tokens.start(i), "a gap in \"$line\": $tokens")
                at = tokens.end(i)
                if (tokens.kind(i) != TokenKind.Whitespace) out += line.substring(tokens.start(i), at) to tokens.kind(i)
            }
            assertEquals(line.length, at, "the end of \"$line\": $tokens")
        }
        return out
    }

    private fun kind(tokenizer: Tokenizer, text: String, word: String): TokenKind? = read(tokenizer, text).firstOrNull { it.first == word }?.second

    private fun state(tokenizer: Tokenizer, text: String): Int = text.split("\n").fold(0) { state, line -> tokenizer.tokenize(line, state, Tokens()) }

    @Test
    fun scripts() {
        assertEquals(
            listOf("const" to Keyword, "a" to Identifier, "=" to Operator, "load" to Function, "(" to Punctuation, "0xFFn" to Number, ");" to Punctuation, "// b" to Comment),
            read(js, "const a = load(0xFFn); // b"),
        )
        assertEquals(Identifier, kind(js, "type = 1", "type"))
        assertEquals(Keyword, kind(ts, "type Id = string", "type"))
        assertEquals(Keyword, kind(ts, "type Id = string", "string"))
        assertEquals(Identifier, kind(js, "x.delete", "delete"))
        assertEquals(Identifier, kind(js, "{ default1: 1, class: 2 }", "class"))
        assertEquals(Annotation, kind(ts, "@Component({})", "@Component"))
        assertEquals(listOf("/* a" to Comment, "b */" to Comment, "c" to Identifier), read(js, "/* a\nb */ c"))
    }

    @Test
    fun aSlashIsARegularExpressionWhereNoValueStandsBefore() {
        assertEquals(String, kind(js, "x = /a[/]b/gi.test(y)", "/a[/]b/gi"))
        assertEquals(String, kind(js, "return /'/", "/'/"))
        assertEquals(Operator, kind(js, "a / b / c", "/"))
        assertEquals(Operator, kind(js, "(a) / 2", "/"))
    }

    @Test
    fun templatesGoOnOverLinesAndHoldCode() {
        val text = "`a \${x.map(i => { return `<\${i}>` })} b\n\${1} c` + d"
        val read = read(js, text)
        assertEquals("`a " to String, read[0])
        assertTrue("return" to Keyword in read)
        assertTrue("i" to Identifier in read)
        assertTrue(" b" to String in read, "$read")
        assertTrue("1" to Number in read)
        assertTrue(" c`" to String in read)
        assertEquals("d" to Identifier, read.last())
        assertEquals(0, state(js, text))
        // Deeper than the state can count, it still comes to an end.
        assertEquals(0, state(js, "`\${".repeat(6) + "1" + "}`".repeat(6) + "`".repeat(2)) and 1)
    }

    @Test
    fun tagsInScripts() {
        val read = read(js, "return <Box id=\"a\" on={() => f(1)} b>Don't</Box>")
        assertTrue("Box" to Type in read)
        assertTrue("id" to Property in read)
        assertTrue("f" to Function in read)
        assertTrue("b" to Property in read, "$read")
        assertEquals(">" to Punctuation, read.last())
        assertEquals(Operator, kind(js, "if (a < b) c", "<"))
        // Without tags `<` is one of a type.
        assertEquals(Type, kind(ts, "const a = <Foo>b", "Foo"))
    }

    @Test
    fun python() {
        val read = read(PythonTokenizer, "@cached\nclass Box(Base):\n    def run(self, n=0x1F): # do\n        return f'{n:>3} {{x}}\\n' + r'\\d'")
        for (token in listOf("@cached" to Annotation, "Box" to Type, "run" to Function, "self" to Parameter, "0x1F" to Number, "# do" to Comment, "{n:>3}" to Template, "}}\\n" to Template, "r'\\d'" to String)) {
            assertTrue(token in read, "$token in $read")
        }
        assertEquals(Keyword, kind(PythonTokenizer, "match x:", "match"))
        assertEquals(Identifier, kind(PythonTokenizer, "match = 1", "match"))
        assertEquals(Function, kind(PythonTokenizer, "match(a)", "match"))
        // A raw string shows no escapes, but `\'` is no end of it either.
        assertEquals(listOf("r'[^\\'\"{]'" to String, "+" to Operator, "rf'\\'" to String, "{n}" to Template, "'" to String), read(PythonTokenizer, "r'[^\\'\"{]' + rf'\\'{n}'"))
        val doc = "x = \"\"\"a\nb ' \" \"\"\" + c"
        assertEquals("c" to Identifier, read(PythonTokenizer, doc).last())
        assertEquals(0, state(PythonTokenizer, doc))
        assertTrue(state(PythonTokenizer, "'''") != state(PythonTokenizer, "\"\"\""))
    }

    // Since Python 3.12 a value in a string is code of any kind, also with the quotes of the string around it.
    @Test
    fun pythonStringsInTheValuesOfStrings() {
        val values = listOf(
            "{x[\"a\"]}", "{\", \".join(a)}", "{x[\"}\"]}", "{x[\"{\"]}", "{f\"{x}\"}", "{f\"{f\"{f\"{1 + 1}\"}\"}\"}", "{f\" {a}\\n\" if a else \"\"}",
            "{f'{x[\"}\"]}'}", "{rf\"\\{x}\"}", "{f\"{{\"}", "{\"\"\"}\"\"\"}", "{ {\"a\": {1}}[\"a\"]}", "{x[1:2]!r:>{w[\"}\"]}}", "{x:'>4}", "{x:%H:%M}", "{(lambda a: \"}\")(1)}",
        )
        for (value in values) {
            assertEquals(
                listOf("f\"a " to String, value to Template, " b\"" to String, "+" to Operator, "c" to Identifier),
                read(PythonTokenizer, "f\"a $value b\" + c"), value,
            )
        }
        // From Python's own dataclasses.py.
        val line = "self.src.append(f'{f' {decorator}\\n' if decorator else ''} def {name}({args}):\\n{body}')"
        assertEquals(listOf("{body}" to Template, "'" to String, ")" to Punctuation), read(PythonTokenizer, line).takeLast(3).map { (word, kind) -> word.removePrefix("\\n") to kind })
        assertTrue("{f' {decorator}\\n' if decorator else ''}" to Template in read(PythonTokenizer, line))
        // A backslash keeps no brace from being one.
        assertEquals(listOf("rf'\\" to String, "{{" to Template, "'" to String, "+" to Operator, "'}'" to String), read(PythonTokenizer, "rf'\\{{' + '}'"))
        // Where a value does not end, the string still does.
        for (open in listOf("{", "{x[", "{x:>4")) {
            assertEquals(listOf("f\"a $open\"" to String, "+" to Operator, "c" to Identifier), read(PythonTokenizer, "f\"a $open\" + c"), open)
        }
        // Over several lines the string goes on behind a value with quotes in it.
        val text = "f\"\"\"a\n{x[\"a\"]} {f\"{x[\"}\"]}\"}\n\"\"\" + c"
        assertEquals(listOf("{f\"{x[\"}\"]}\"}" to Template, "\"\"\"" to String, "+" to Operator, "c" to Identifier), read(PythonTokenizer, text).takeLast(4))
        assertEquals(0, state(PythonTokenizer, text))
    }

    @Test
    fun rust() {
        val code = "#[derive(Debug)]\npub struct Cup<'a> { name: &'a str }\nfn fill(c: char) -> u8 {\n    println!(\"a\\n{}\", b'x'); // b\n    let n = r#type.0 != 1..2_u8 && 'a' == '\\'' && s.parse::<i32>().await; Vec::<u8>::new()\n}"
        val read = read(RustTokenizer, code)
        for (token in listOf(
            "#" to Annotation, "derive" to Annotation, "pub" to Keyword, "Cup" to Type, "'a" to Annotation, "str" to Keyword, "fill" to Function, "u8" to Keyword, "println!" to Function,
            "\\n" to Template, "b'x'" to String, "// b" to Comment, "r#type" to Identifier, "0" to Number, "2_u8" to Number, "'a'" to String, "\\'" to Template, "parse" to Function, "await" to Keyword, "Vec" to Type,
        )) assertTrue(token in read, "$token in $read")
        assertEquals(0, state(RustTokenizer, code))
        // Comments are in each other, strings go on, and a raw one ends with as many # as it began.
        assertEquals(0, state(RustTokenizer, "/* a /* b\n */ c\n*/"))
        assertEquals("d" to Identifier, read(RustTokenizer, "/* a /* b\n */ c\n*/ d").last())
        assertEquals(listOf("\"a" to String, "b\"" to String, ";" to Punctuation), read(RustTokenizer, "\"a\nb\";"))
        assertEquals(listOf("br##\"a\"#" to String, "\\\"##" to String, ";" to Punctuation), read(RustTokenizer, "br##\"a\"#\n\\\"##;"))
        assertEquals(listOf("'outer" to Annotation, ":" to Operator, "loop" to Keyword), read(RustTokenizer, "'outer: loop"))
    }

    @Test
    fun go() {
        val code = "//go:embed a.txt\npackage main\n\ntype Cup[T any] struct {\n\tName string `json:\"name\n\"`\n}\n\nfunc (c *Cup) Fill(n int) (rune, error) {\n\tc.type_ = len(c.Name) /* a\n*/\n\treturn '\\n', nil // b\n}"
        val read = read(GoTokenizer, code)
        for (token in listOf(
            "//go:embed a.txt" to Annotation, "package" to Keyword, "Cup" to Type, "any" to Keyword, "string" to Keyword, "`json:\"name" to String, "\"`" to String, "Fill" to Function, "error" to Keyword,
            "len" to Function, "/* a" to Comment, "*/" to Comment, "\\n" to Template, "nil" to Keyword, "// b" to Comment,
        )) assertTrue(token in read, "$token in $read")
        assertEquals(0, state(GoTokenizer, code))
        assertEquals("\t", GoTokenizer.indentation)
    }

    @Test
    fun aNewLineGoesDeeperWhereABlockBegins() {
        for (line in listOf("if x:", "def f(a: int) -> str:  # why", "else:")) assertTrue(PythonTokenizer.opensBlock(line), line)
        for (line in listOf("x = {'a':", "x = 'a:'", "return x", "# a:")) assertFalse(PythonTokenizer.opensBlock(line), line)
        for (line in listOf("key:", "  - run: |", "a: >-")) assertTrue(YamlTokenizer.opensBlock(line), line)
        for (line in listOf("key: a", "# a:", "- a")) assertFalse(YamlTokenizer.opensBlock(line), line)
        assertTrue(ShellTokenizer.Posix.opensBlock("if a; then"))
        assertTrue(ShellTokenizer.Fish.opensBlock("for a in b"))
        assertFalse(ShellTokenizer.Posix.opensBlock("echo todo"))
        for (line in listOf("<div>", "<p class=\"a\">", "a <b>")) assertTrue(html.opensBlock(line), line)
        for (line in listOf("<br>", "</div>", "<img/>", "a > b", "<!-- a -->", "<div")) assertFalse(html.opensBlock(line), line)
        assertTrue(MarkupTokenizer.Xml.opensBlock("<link>"))

        val document = Document("<ul></ul>")
        document.select(4, 4)
        document.newline(html)
        assertEquals("<ul>\n    \n</ul>", document.rope.toString())
        assertEquals(9, document.primary.head)
        val python = Document("if x:")
        python.select(5, 5)
        python.newline(PythonTokenizer)
        assertEquals("if x:\n    ", python.rope.toString())
    }

    @Test
    fun shell() {
        val sh = ShellTokenizer.Posix
        val read = read(sh, "NAME=\"a \$b\" # x\nif [ -f \$1 ]; then git commit --all; fi\necho a#b 'c\nd' \${X:-y}")
        for (token in listOf("NAME" to Property, "\$b" to Template, "# x" to Comment, "if" to Keyword, "\$1" to Property, "then" to Keyword, "git" to Function, "commit" to Identifier, "--all" to Parameter, "fi" to Keyword, "echo" to Function, "\${X:-y}" to Property)) {
            assertTrue(token in read, "$token in $read")
        }
        assertFalse(read.any { it.first.startsWith("#b") && it.second == Comment })
        val here = "cat <<-'END' > a\nif \$x\n\tEND\nls"
        assertEquals(listOf("if \$x" to String, "END" to Keyword, "ls" to Function), read(sh, here).takeLast(3))
        assertTrue("\$x" to Template in read(sh, "cat <<END\nif \$x\nEND"))
        assertEquals(0, state(sh, "a <<< b"))
        assertEquals(0, state(sh, "a=\$((1 << n))"))
        assertTrue(state(sh, "a=\$((1 << n)); cat << END") != 0)
        assertEquals(Keyword, kind(ShellTokenizer.Fish, "function f", "function"))
    }

    @Test
    fun sql() {
        val read = read(SqlTokenizer, "SELECT t.name, count(*) FROM \"order\" t WHERE a = :id AND b = 'it''s' -- x\n/* a\n*/ and")
        for (token in listOf("SELECT" to Keyword, "name" to Identifier, "count" to Function, "\"order\"" to Property, ":id" to Parameter, "'it''s'" to String, "-- x" to Comment, "and" to Keyword)) {
            assertTrue(token in read, "$token in $read")
        }
    }

    @Test
    fun json() {
        assertEquals(
            listOf("{" to Punctuation, "\"a\"" to Property, ":" to Punctuation, "\"b" to String, "\\n" to Template, "\"" to String, "," to Punctuation, "\"c\"" to Property, ":[" to Punctuation, "-1.5e+3" to Number, "," to Punctuation, "true" to Keyword, "]}" to Punctuation, "// d" to Comment),
            read(JsonTokenizer, "{ \"a\" : \"b\\n\", \"c\":[-1.5e+3, true]} // d"),
        )
    }

    @Test
    fun yaml() {
        val text = """
            ---
            name: Build it # why
            "on": [push, {a: 1}]
            url: http://a.b/c#d
            base: &x yes
            steps:
              - run: |
                  if a: b

                  # no comment
                with: 3
        """.trimIndent()
        val read = read(YamlTokenizer, text)
        for (token in listOf("---" to Keyword, "name" to Property, "Build it" to Identifier, "# why" to Comment, "\"on\"" to Property, "push" to Identifier, "a" to Property, "http://a.b/c#d" to Identifier, "&x" to Annotation, "yes" to Keyword, "run" to Property, "if a: b" to String, "# no comment" to String, "with" to Property, "3" to Number)) {
            assertTrue(token in read, "$token in $read")
        }
        assertEquals(listOf("a" to Property, ":" to Operator, "'b" to String, "  c'" to String, "d" to Property, ":" to Operator), read(YamlTokenizer, "a: 'b\n  c'\nd:"))
    }

    @Test
    fun settingsFiles() {
        val toml = read(ConfigTokenizer.Toml, "[a.b] # c\nx.y = \"d\" # e\nz = [\n  1979-05-27T07:32:00Z,\n]\nt = '''a\nb''' # f\n[[p]]")
        for (token in listOf("[a.b]" to Keyword, "# c" to Comment, "x.y" to Property, "\"d\"" to String, "1979-05-27T07:32:00Z" to Number, "# f" to Comment, "[[p]]" to Keyword)) {
            assertTrue(token in toml, "$token in $toml")
        }
        val lines = read(ConfigTokenizer.Lines, "# a\n[Desktop Entry]\nExec=run \${HOME} # b\nbuild/")
        assertEquals(
            listOf("# a" to Comment, "[Desktop Entry]" to Keyword, "Exec" to Property, "=" to Operator, "run " to String, "\${HOME}" to Template, " # b" to String, "build/" to Identifier),
            lines,
        )
        assertEquals("b=c" to String, read(ConfigTokenizer.Properties, "a=x\\\n  b=c").last())
        val docker = read(DockerTokenizer, "FROM jdk AS a\nRUN apt-get \\\n  # why\n  install \$X")
        for (token in listOf("FROM" to Keyword, "RUN" to Keyword, "# why" to Comment, "\$X" to Property)) assertTrue(token in docker, "$token in $docker")
    }

    @Test
    fun markup() {
        val read = read(html, "<!DOCTYPE html>\n<a href=\"x&amp;y\n z\" data-b='1' c=d>T &lt; &x</a><!-- a\n b --> <br/>")
        for (token in listOf("a" to Keyword, "href" to Property, "\"x" to String, "&amp;" to Template, " z\"" to String, "data-b" to Property, "d" to String, "T" to Identifier, "&lt;" to Template, "&x" to Identifier, "<!-- a" to Comment, " b -->" to Comment, "br" to Keyword)) {
            assertTrue(token in read, "$token in $read")
        }
        assertEquals(String, kind(MarkupTokenizer.Xml, "<a><![CDATA[<b>]]></a>", "<![CDATA[<b>]]>"))
    }

    @Test
    fun scriptsAndStylesInAPage() {
        val text = "<style>\n.a { color: red }\n</style>\n<script src=\"a\">\nif (a < b) `x\n\${y}`</script><p>if</p>"
        val read = read(html, text)
        for (token in listOf(".a" to Type, "color" to Property, "\${" to Template, "p" to Keyword)) assertTrue(token in read, "$token in $read")
        assertEquals(listOf("if" to Keyword, "if" to Identifier), read.filter { it.first == "if" })
        assertEquals(0, state(html, text))
        assertSame(ScriptTokenizer.JavaScript, html.languageAt(state(html, "<script>\nlet a = `")))
        assertSame(StyleTokenizer.Css, html.languageAt(state(html, "<style>")))
        assertSame(html, html.languageAt(state(html, "<script src='a'></script>")))
        assertSame(MarkupTokenizer.Xml, MarkupTokenizer.Xml.languageAt(state(MarkupTokenizer.Xml, "<script>")))
    }

    @Test
    fun styles() {
        val css = read(StyleTokenizer.Css, "@media (min-width: 10px) {\n  a:hover, #b .c { --x: 1; margin: -2px auto !important; background: url(a.png) #ff0 }\n}")
        for (token in listOf("@media" to Keyword, "a" to Keyword, ":hover" to Function, "#b" to Type, ".c" to Type, "--x" to Property, "margin" to Property, "-2px" to Number, "auto" to Identifier, "!important" to Keyword, "url" to Function, "#ff0" to Number)) {
            assertTrue(token in css, "$token in $css")
        }
        val scss = read(StyleTokenizer.Scss, "\$a: 1px; // b\n.c { a:hover { color: \$a } }")
        for (token in listOf("\$a" to Property, "// b" to Comment, "a" to Keyword, ":hover" to Function, "color" to Property)) assertTrue(token in scss, "$token in $scss")
        assertFalse(StyleTokenizer.Css.isInside(state(StyleTokenizer.Css, "a {")))
        assertTrue(StyleTokenizer.Css.isInside(state(StyleTokenizer.Css, "a { /*")))
    }

    @Test
    fun markdown() {
        val md = MarkdownTokenizer
        val read = read(md, "# A `b`\n> - see [the docs](http://a) and `x*y` **bold** \\*\n\n<!-- a\nb --> snake_case_name")
        for (token in listOf("# A `b`" to Keyword, ">" to Operator, "the docs" to Function, "http://a" to String, "`x*y`" to String, "\\*" to Template, "<!-- a" to Comment, "b -->" to Comment, "snake_case_name" to Identifier)) {
            assertTrue(token in read, "$token in $read")
        }
        val fenced = "```kotlin\n/* a\nval b */ val c\n```\nval"
        val code = read(md, fenced)
        assertTrue("val b */" to Comment in code, "$code")
        assertTrue("val" to Keyword in code)
        assertEquals("val" to Identifier, code.last())
        // Kotlin's raw strings count below zero, and a long fence is not closed by a short one.
        assertEquals(listOf("b" to String, "```" to String), read(md, "````kt\n\"\"\"\nb\n```").takeLast(2))
        assertEquals(0, state(md, "~~~html\n<script>\n`\n~~~"))
        assertSame(ScriptTokenizer.JavaScript, md.languageAt(state(md, "```html\n<script>")))
        assertSame(PythonTokenizer, md.languageAt(state(md, "```python")))
        assertSame(PlainTokenizer, md.languageAt(state(md, "```mermaid")))
        assertSame(md, md.languageAt(0))
    }

    @Test
    fun asciiDoc() {
        val doc = AsciiDocTokenizer
        val read = read(doc, "= Title\n:name: x\n// no\n* See link:a.adoc[the a], {name} and `x*y` snake_case\nNOTE: b")
        for (token in listOf("= Title" to Keyword, ":name:" to Annotation, "x" to String, "// no" to Comment, "*" to Operator, "link" to Function, ":a.adoc" to String, "{name}" to Template, "`x*y`" to String, "NOTE:" to Keyword)) {
            assertTrue(token in read, "$token in $read")
        }
        val code = read(doc, "[source,kotlin]\n.Name\n----\nval a = \"--\"\n\n----\nval")
        assertTrue("val" to Keyword in code, "$code")
        assertEquals("val" to Identifier, code.last())
        assertSame(KotlinTokenizer, doc.languageAt(state(doc, "[source,kotlin]\n----")))
        assertSame(PythonTokenizer, doc.languageAt(state(doc, "```python")))
        assertSame(PlainTokenizer, doc.languageAt(state(doc, "[source,kotlin]\n\n....")))
        assertSame(doc, doc.languageAt(state(doc, "[source,kotlin]")))
        assertEquals(0, state(doc, "////\n----\n////"))
        assertEquals(0, state(doc, "[quote]\n____\na\n____"))
    }

    @Test
    fun filesByTheirNames() {
        val expected = mapOf(
            "a.JS" to js, "a.d.ts" to ts, "a.tsx" to ScriptTokenizer.TypeScriptTags, "x.py" to PythonTokenizer, "main.rs" to RustTokenizer, "main.go" to GoTokenizer, ".bashrc" to ShellTokenizer.Posix,
            "PKGBUILD" to ShellTokenizer.Posix, "config.fish" to ShellTokenizer.Fish, "package.json" to JsonTokenizer, "ci.yml" to YamlTokenizer,
            "libs.versions.toml" to ConfigTokenizer.Toml, "gradle.properties" to ConfigTokenizer.Properties, ".env.local" to ConfigTokenizer.Lines,
            ".gitignore" to ConfigTokenizer.Lines, "Dockerfile" to DockerTokenizer, "Dockerfile.dev" to DockerTokenizer, "pom.xml" to MarkupTokenizer.Xml,
            "App.csproj" to MarkupTokenizer.Xml, "index.html" to html, "README.md" to MarkdownTokenizer, "a.adoc" to AsciiDocTokenizer, "a.txt" to PlainTokenizer, "LICENSE" to PlainTokenizer,
        )
        for ((name, tokenizer) in expected) assertSame(tokenizer, Tokenizer.forFile(name), name)
    }

    @Test
    fun commentsThatHaveAnEnd() {
        val document = Document("<a>\n\n    <b/>\n<!-- c -->")
        document.select(0, 13)
        document.toggleLineComment("<!--", "-->")
        assertEquals("<!-- <a> -->\n\n    <!-- <b/> -->\n<!-- c -->", document.rope.toString())
        document.toggleLineComment("<!--", "-->")
        assertEquals("<a>\n\n    <b/>\n<!-- c -->", document.rope.toString())
        // One in a line that has one already would end too early.
        val mixed = Document("a <!-- b -->\nc")
        mixed.select(0, mixed.rope.length)
        mixed.toggleLineComment("<!--", "-->")
        assertEquals("a <!-- b -->\n<!-- c -->", mixed.rope.toString())
        // A caret keeps its place in the code and goes on to the next line.
        val single = Document("a{}\nb{}")
        single.select(1, 1)
        single.toggleLineComment("/*", "*/")
        assertEquals("/* a{} */\nb{}", single.rope.toString())
        assertEquals(1, single.rope.lineOf(single.primary.head))
    }

    @Test
    fun reformattingLeavesTheTextOfATemplateAlone() {
        val list = Rope.of("f(`\n    * a\n`)")
        assertEquals(emptyList(), Reformat.edits(list, Highlighter(list, js), "  ").second)
        val css = Rope.of("a {\ncolor: red;\n/* b\n* c */\n}")
        assertEquals(listOf("  color: red;", "  /* b", "   * c */"), Reformat.edits(css, Highlighter(css, StyleTokenizer.Css), "  ").second)
    }

    // Whatever stands in a file, every character has a kind, and no state breaks the next line.
    @Test
    fun anyTextIsReadToItsEnd() {
        val pieces = listOf("\"", "'", "`", "\${", "}", "{", "<", ">", "</script>", "<script>", "<style>", "</style>", "/*", "*/", "<!--", "-->", "\"\"\"", "'''", "<<A", "A", "|", ":", "- ", "```", "~~~js", "```html", "\\", "\n", "\n", " ", "\t", "é", "=", "[", "]", "#", "&", ";", "a", "1.", "@", "$", "f'", "----", "[source,js]\n", "::")
        val random = kotlin.random.Random(7)
        val names = listOf("a.js", "a.tsx", "a.css", "a.scss", "a.html", "a.xml", "a.py", "a.rs", "a.go", "a.sh", "a.fish", "a.sql", "a.json", "a.yml", "a.toml", "a.properties", "a.env", "Dockerfile", "a.md", "a.adoc")
        repeat(400) {
            val text = buildString { repeat(60) { append(pieces[random.nextInt(pieces.size)]) } }
            for (name in names) {
                val tokenizer = Tokenizer.forFile(name)
                read(tokenizer, text)
                val state = state(tokenizer, text)
                tokenizer.languageAt(state)
                tokenizer.isInside(state)
                for (line in text.split("\n")) tokenizer.opensBlock(line)
            }
        }
    }
}
