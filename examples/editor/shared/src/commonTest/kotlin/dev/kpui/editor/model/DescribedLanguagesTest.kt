package dev.kpui.editor.model

import dev.kpui.editor.model.TokenKind.Annotation
import dev.kpui.editor.model.TokenKind.Comment
import dev.kpui.editor.model.TokenKind.Function
import dev.kpui.editor.model.TokenKind.Identifier
import dev.kpui.editor.model.TokenKind.Keyword
import dev.kpui.editor.model.TokenKind.Number
import dev.kpui.editor.model.TokenKind.Operator
import dev.kpui.editor.model.TokenKind.Property
import dev.kpui.editor.model.TokenKind.String
import dev.kpui.editor.model.TokenKind.Template
import dev.kpui.editor.model.TokenKind.Type
import dev.kpui.editor.model.language.DescribedTokenizer
import dev.kpui.editor.model.language.DiffTokenizer
import dev.kpui.editor.model.language.LanguageDescription
import dev.kpui.editor.model.language.Languages
import dev.kpui.editor.model.language.MakeTokenizer
import dev.kpui.editor.model.language.PhpTokenizer
import dev.kpui.editor.model.language.TexTokenizer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DescribedLanguagesTest {
    /** The words of [text] with their kinds, without the spaces; checks that every character has one and that the state fits between the fences of a text. */
    private fun read(tokenizer: Tokenizer, text: String): List<Pair<String, TokenKind>> {
        val out = ArrayList<Pair<String, TokenKind>>()
        val tokens = Tokens()
        var state = 0
        for (line in text.split("\n")) {
            state = tokenizer.tokenize(line, state, tokens)
            if (tokenizer is DescribedTokenizer) assertTrue(state in 0 until (1 shl 18), "$tokenizer ends \"$line\" in $state")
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

    private fun read(language: LanguageDescription, text: String) = read(Languages.of(language), text)

    private fun state(tokenizer: Tokenizer, text: String): Int = text.split("\n").fold(0) { state, line -> tokenizer.tokenize(line, state, Tokens()) }

    private fun holds(read: List<Pair<String, TokenKind>>, vararg expected: Pair<String, TokenKind>) {
        for (token in expected) assertTrue(token in read, "$token in $read")
    }

    private fun outline(name: String, text: String): List<String> =
        Outline.of(Rope.of(text), Tokenizer.forFile(name)).map { "  ".repeat(it.depth) + it.kind + " " + it.name }

    @Test
    fun aQuoteEndsOnlyInACharacterThatALinesStateHasRoomFor() {
        // `%😀a` left a state that needs more bits than a text has for it between its fences.
        val tokens = Tokens()
        val state = Languages.of(Languages.Ruby).tokenize("x = %😀a b", 0, tokens)
        assertEquals(0, state)
        assertEquals(TokenKind.Operator, tokens.kind(4))
        assertTrue(Languages.of(Languages.Ruby).tokenize("x = %w[a", 0, tokens) > 0)
    }

    @Test
    fun lua() {
        holds(
            read(Languages.Lua, "local s = [[a\nb]] .. \"c\\n\" -- d\n--[[ e\nf ]] x = nil\nfunction M.run(a) return #a end"),
            "local" to Keyword, "[[a" to String, "b]]" to String, ".." to Operator, "\"c" to String, "\\n" to Template, "-- d" to Comment, "--[[ e" to Comment, "f ]]" to Comment,
            "nil" to Keyword, "M" to Type, "run" to Function,
        )
        holds(read(Languages.Lua, "a = [==[ b ]] ]=]\nc ]==] d --[=[ e\n]] ]=] f"), "[==[ b ]] ]=]" to String, "c ]==]" to String, "d" to Identifier, "--[=[ e" to Comment, "]] ]=]" to Comment, "f" to Identifier)
        holds(read(Languages.CMake, "#[${"=".repeat(80)}[.rst:\n#]]\n#]${"=".repeat(80)}]\nset(a b)"), "#]]" to Comment, "set" to Function)
        assertEquals(listOf("Function M.run", "Function other", "Function M.third"), outline("a.lua", "function M.run(a)\n  local function inner() end\nend\nlocal function other() end\nM.third = function(x)\nend\nlocal a = 1"))
    }

    @Test
    fun ruby() {
        val read = read(
            Languages.Ruby,
            """
            class Cart < Base
              attr_reader :items, :"a b"
              def empty? = @items.none?
              def self.load(path)
                puts "#{path.size + {a: "}"}.size} b" if path =~ /a\/[b]+/i
                x = a / b / c
                y = %w[a [b] c] + %i(d)
                sql = <<~SQL.strip
                  select #{x} # no comment
                SQL
                y ? 1 : 2
              end
            =begin
            text
            =end
            end
            """.trimIndent(),
        )
        holds(
            read, "class" to Keyword, "Cart" to Type, ":items" to Property, "empty?" to Function, "@items" to Property, "load" to Function, "#{" to Template, "\"}\"" to String,
            "/a" to String, "\\/" to Template, "[b]+/i" to String, "%w[a [b] c]" to String, "%i(d)" to String, "<<~" to Operator, "SQL" to Keyword, "text" to Comment, "=end" to Comment,
        )
        assertEquals(2, read.count { it == "/" to Operator })
        assertTrue(read.none { "no comment" in it.first && it.second == Comment })
        assertEquals("end" to Keyword, read.last())
        assertEquals(
            listOf("Namespace Shop", "  Class Cart", "    Function empty?", "    Function self.load", "  Function last"),
            outline("a.rb", "module Shop\n  class Cart < Base\n    X = 1\n    def empty? = true\n    def self.load(a)\n      b = 1\n    end\n  end\n  def last\n  end\nend"),
        )
    }

    @Test
    fun phpIsAPageWithCode() {
        val text = "<h1><?= \$title ?></h1>\n<?php\nfinal class Cart {\n  #[Pure]\n  public function total(int \$a): ?string { return \"{\$this->x} \$a\"; } // b ?>\n<p>x</p>\n<?php \$s = <<<EOT\n a \$b\n EOT;\n\$c = 1;"
        val read = read(PhpTokenizer, text)
        holds(
            read, "h1" to Keyword, "<?=" to Annotation, "\$title" to Property, "?>" to Annotation, "<?php" to Annotation, "class" to Keyword, "Cart" to Type, "total" to Function, "int" to Keyword,
            "\$this" to Property, "{" to Template, "\$a" to Template, "// b " to Comment, "EOT" to Keyword, "\$c" to Property, "1" to Number,
        )
        assertEquals(listOf("Class Cart", "  Function total"), outline("a.php", text))
        assertSame(Languages.of(Languages.Php), PhpTokenizer.languageAt(state(PhpTokenizer, "<?php")))
        assertSame(PhpTokenizer, PhpTokenizer.languageAt(state(PhpTokenizer, "<?php a(); ?>")))
        assertSame(ScriptTokenizer.JavaScript, PhpTokenizer.languageAt(state(PhpTokenizer, "<script>")))
    }

    @Test
    fun holesHoldCode() {
        holds(read(Languages.Swift, "let s = \"a \\(items.map { \"\\(\$0)\" }.count) b\" /* a /* b */ c */ #if DEBUG"), "\\(" to Template, "map" to Identifier, " b\"" to String, "/* a /* b */ c */" to Comment, "#if" to Annotation)
        holds(read(Languages.Dart, "var s = 'a \${b['c']} \$d'; final r = r'\\n\$x'; @override"), "'a " to String, "\${" to Template, "'c'" to String, "\$d" to Template, "r'\\n\$x'" to String, "@override" to Annotation)
        holds(read(Languages.Terraform, "name = \"web-\${var.name}\" # a\nb = \"\$\${c}\""), "\${" to Template, "# a" to Comment, "\"\$\${c}\"" to String)
        holds(read(Languages.Nix, "a = ''\n  b ''\${c} \${d} '''\n'';"), "\${" to Template, "d" to Identifier, "\n".trim() + "''" to String)
        // One in another in another: as deep as it goes, it ends.
        assertEquals("1" to Number, read(Languages.Swift, "\"\\(".repeat(20) + "\n1").last())
    }

    @Test
    fun signsWithTwoMeanings() {
        holds(read(Languages.Haskell, "f' x = 'a' : g x' -- b\n{- a {- b -} c -} data T = T"), "f'" to Identifier, "'a'" to String, "x'" to Identifier, "-- b" to Comment, "{- a {- b -} c -}" to Comment, "T" to Type)
        holds(read(Languages.OCaml, "let f (x : 'a list) = 'b' (* c *) (*)"), "a" to Identifier, "'b'" to String, "(* c *)" to Comment, "(*)" to Operator)
        holds(read(Languages.Julia, "A' * b' + 'c'"), "'c'" to String, "A" to Type)
        holds(read(Languages.Perl, "my %h = (a => \$x % 2, b => s/a\\/b/c/gr); print qq{a {b} c}, y => \$#a; # d"), "%h" to Property, "%" to Operator, "s/a\\/b/c/gr" to String, "qq{a {b} c}" to String, "y" to Identifier, "# d" to Comment)
        holds(read(Languages.PowerShell, "If (Test-Path \"\$a`\"b\") { Write-Host 'c' } <# d #>"), "If" to Keyword, "Test-Path" to Function, "\$a`\"" to Template, "Write-Host" to Function, "<# d #>" to Comment)
        holds(read(Languages.Batch, "REM a\nremove b\n@rem c\n:: d"), "REM a" to Comment, "remove" to Identifier, "@rem c" to Comment, ":: d" to Comment)
        holds(read(Languages.Zig, "const s = \\\\a // b\n;"), "\\\\a // b" to String)
        holds(read(Languages.CMake, "IF(NOT \${A})\n  add_library(b STATIC #[[ c\n d ]] e)"), "IF" to Keyword, "NOT" to Keyword, "add_library" to Function, "#[[ c" to Comment, "e" to Identifier)
        holds(read(Languages.Elixir, "def a?(b), do: ~r/a b/i |> c(:d, x: 1)"), "a?" to Function, "~r/a b/i" to String, ":d" to Property, "do" to Keyword)
        holds(read(Languages.Lisp, "(defun my-add (a b) ; c\n  (+ a #| d |# b))"), "defun" to Keyword, "my-add" to Function, "; c" to Comment, "#| d |#" to Comment)
    }

    @Test
    fun whatIsDeclared() {
        assertEquals(listOf("Class aws_instance.web", "Property name"), outline("a.tf", "resource \"aws_instance\" \"web\" {\n  ami = 1\n}\nvariable \"name\" {}"))
        assertEquals(listOf("Class Point", "  Function init", "Property limit", "Enum Kind"), outline("a.zig", "pub const Point = struct {\n    x: f32,\n    pub fn init() Point {\n        const a = 1;\n    }\n};\nconst limit = 3;\nconst Kind = enum { a, b };"))
        assertEquals(listOf("Namespace Shop.Cart", "  Function total", "  Function secret"), outline("a.ex", "defmodule Shop.Cart do\n  def total(a) do\n    a\n  end\n  defp secret, do: 1\nend"))
        assertEquals(listOf("Namespace Main", "Class Tree", "Function depth"), outline("a.hs", "module Main where\ndata Tree a = Leaf | Node a\ndepth :: Tree a -> Int\ndepth Leaf = 0\ndepth (Node _) = 1"))
        assertEquals(listOf("Function area", "Property pi", "Class shape"), outline("a.ml", "let area r = pi *. r\nlet pi = 3.14\ntype shape = Circle | Square"))
        assertEquals(listOf("Class Cart", "  Function init", "  Function add", "Interface Priced"), outline("a.swift", "public final class Cart: Base {\n    init(a: Int) {}\n    @discardableResult func add(_ b: Int) {\n        let c = 1\n    }\n}\nprotocol Priced {}"))
        assertEquals(listOf("Function mean.of"), outline("a.r", "mean.of <- function(x) {\n  y <- 1\n}"))
        assertEquals(listOf("Class User", "Interface Users", "  Function Get"), outline("a.proto", "message User {\n  string name = 1;\n}\nservice Users {\n  rpc Get(A) returns (B);\n}"))
        assertEquals(listOf("Namespace shop.core", "Function add-all", "Property limit"), outline("a.clj", "(ns shop.core)\n(defn add-all [a]\n  (let [b 1] b))\n(def limit 3)"))
    }

    @Test
    fun makefiles() {
        val read = read(MakeTokenizer, "CC := gcc # a\n.PHONY: all\nall: \$(OBJ) b.o\n\t@echo \"\$(CC)\" && \\\n\tls\nifeq (\$(A),b)\nendif")
        holds(read, "CC" to Property, "# a" to Comment, ".PHONY" to Annotation, "all" to Function, "\$(OBJ)" to Template, "b.o" to Identifier, "@" to Annotation, "echo" to Function, "ls" to Function, "ifeq" to Keyword, "endif" to Keyword)
        assertTrue(MakeTokenizer.opensBlock("all: a.o"))
        assertTrue(!MakeTokenizer.opensBlock("A := b"))
    }

    @Test
    fun patchesAndTex() {
        assertEquals(listOf("+++ b/a.kt" to Type, "@@ -1 +1 @@" to Annotation, " fun a()" to Function, "-old" to Template, "+new" to Keyword, " same" to Identifier), read(DiffTokenizer, "+++ b/a.kt\n@@ -1 +1 @@ fun a()\n-old\n+new\n same"))
        val read = read(TexTokenizer, "\\section{A} % b\n\$x_1 + \\alpha\$ 50\\%\n\\begin{verbatim}\n\\no % text\n\\end{verbatim} c")
        holds(read, "\\section" to Keyword, "A" to Identifier, "% b" to Comment, "x" to Property, "\\alpha" to Function, "\\%" to Template, "verbatim" to Type, "\\no % text" to String, "c" to Identifier)
        assertEquals(3, TexTokenizer.headingLevel("\\section*{A}"))
        assertEquals(0, TexTokenizer.headingLevel("\\sectionmark{A}"))
    }

    @Test
    fun linesThatOpenABlock() {
        val expected = listOf(
            Triple(Languages.Lua, "if a then", true), Triple(Languages.Lua, "local f = function(x)", true), Triple(Languages.Lua, "if a then b() end", false), Triple(Languages.Lua, "x = 1 -- then", false),
            Triple(Languages.Ruby, "def a", true), Triple(Languages.Ruby, "private def a(b)", true), Triple(Languages.Ruby, "items.each do |a|", true), Triple(Languages.Ruby, "return if a", false), Triple(Languages.Ruby, "puts 'def'", false),
            Triple(Languages.Elixir, "def a(b) do", true), Triple(Languages.Elixir, "def a, do: 1", false), Triple(Languages.Julia, "struct A", true), Triple(Languages.Haskell, "main = do", true), Triple(Languages.Haskell, "f x =", true),
            Triple(Languages.CMake, "IF(A)", true), Triple(Languages.Swift, "if a", false),
        )
        for ((language, line, opens) in expected) assertEquals(opens, Languages.of(language).opensBlock(line), "$language: $line")
        assertTrue(Languages.of(Languages.Lua).closesBlock("end)"))
        val document = Document("if a then")
        document.select(9, 9)
        document.newline(Languages.of(Languages.Lua))
        assertEquals("if a then\n    ", document.rope.toString())
    }

    @Test
    fun blocksFoldByHowFarInTheyAre() {
        val rope = Rope.of("function a()\n  -- b\n\n  return 1\nend\n")
        val fold = Blocks.at(rope, Highlighter(rope, Languages.of(Languages.Lua)), 0)!!
        assertEquals(12 to 31, fold.start to fold.end)
        // A line of nothing but a comment says nothing of how far in the code is.
        val other = Rope.of("if a then\n-- b\n  c()\nend")
        assertEquals(20, Blocks.at(other, Highlighter(other, Languages.of(Languages.Lua)), 0)!!.end)
    }

    @Test
    fun filesByNamesAndFirstLines() {
        val expected = mapOf(
            "Gemfile" to Languages.Ruby, "a.TF" to Languages.Terraform, "build.gradle" to Languages.Groovy, "Jenkinsfile" to Languages.Groovy, "CMakeLists.txt" to Languages.CMake, "x.proto" to Languages.Protobuf,
            "a.ps1" to Languages.PowerShell, "init.el" to Languages.Lisp, "a.fsx" to Languages.FSharp, "a.frag" to Languages.Shader,
        )
        for ((name, language) in expected) assertSame(Languages.of(language), Tokenizer.forFile(name), name)
        assertSame(MakeTokenizer, Tokenizer.forFile("Makefile"))
        assertSame(DiffTokenizer, Tokenizer.forFile("a.patch"))
        assertSame(KotlinTokenizer, Tokenizer.forFile("build.gradle.kts"))
        val scripts = mapOf(
            "#!/usr/bin/env python3" to PythonTokenizer, "#!/bin/sh -e" to ShellTokenizer.Posix, "#!/usr/bin/env -S node --x" to ScriptTokenizer.JavaScript, "#!/usr/bin/ruby2.7" to Languages.of(Languages.Ruby),
            "#! /usr/bin/perl -w" to Languages.of(Languages.Perl), "#!/usr/bin/env" to PlainTokenizer, "#!" to PlainTokenizer, "text" to PlainTokenizer,
        )
        for ((line, tokenizer) in scripts) assertSame(tokenizer, Tokenizer.forFile("run", line), line)
        assertSame(KotlinTokenizer, Tokenizer.forFile("a.kt", "#!/bin/sh"))
        // Each ending belongs to one language, and none to one that has a tokenizer of its own.
        val seen = HashMap<String, String>()
        for (language in Languages.all) for (ending in language.endings) {
            assertEquals(null, seen.put(ending, language.name), ending)
            val found = Tokenizer.forFile("a.$ending")
            assertTrue(found === Languages.of(language) || found === PhpTokenizer, "$ending is read as $found")
        }
    }

    @Test
    fun betweenFences() {
        fun at(text: String) = MarkdownTokenizer.languageAt(state(MarkdownTokenizer, text))
        for (language in Languages.all) assertSame(Languages.of(language), at("```${language.endings.first()}\n1"), language.name)
        assertSame(RustTokenizer, at("```rust"))
        assertSame(GoTokenizer, at("```go"))
        assertSame(MakeTokenizer, at("```makefile"))
        assertSame(DiffTokenizer, at("~~~~diff"))
        for ((name, language) in listOf("ruby" to Languages.Ruby, "powershell" to Languages.PowerShell, "haskell" to Languages.Haskell, "php" to Languages.Php)) assertSame(Languages.of(language), at("```$name"), name)
        // What a line hands on arrives, in both kinds of text.
        assertEquals("b ]]" to String, read(MarkdownTokenizer, "```lua\na = [[\nb ]]\n```")[5])
        holds(read(AsciiDocTokenizer, "[source,ruby]\n----\na = <<~X\n  b\nX\nc # d\n----"), "  b" to String, "# d" to Comment)
        holds(read(MarkdownTokenizer, "```haskell\n{- {- a\n-} b\n-} c\n```\n# d"), "-} b" to Comment, "c" to Identifier, "# d" to Keyword)
    }

    @Test
    fun anyTextIsReadToItsEnd() {
        val pieces = listOf(
            "\"", "'", "`", "\${", "#{", "\\(", "\$(", "}", "{", "(", ")", "/*", "*/", "(*", "*)", "{-", "-}", "--[[", "]]", "--[==[", "]==]", "\"\"\"", "''", "<<A", "<<~A", "A", "<<<\"A\"", "%w[", "s/", "/", "qq{", "~r/", "\\", "\n", "\n", " ", "\t",
            "é", "=", "[", "]", "#", "&", ";", ";;", "%", "a", "1.", "@", "$", "?", ":", "<?php ", "?>", "=begin\n", "=end\n", "def ", "function ", "class ", "end", "do", "then\n", "\\begin{verbatim}", "\\end{", "$$", ".", "->", "\uD83D", "all:\n\t",
        )
        val random = kotlin.random.Random(11)
        val tokenizers = Languages.all.map { Languages.of(it) } + listOf(PhpTokenizer, MakeTokenizer, DiffTokenizer, TexTokenizer)
        repeat(60) {
            val text = buildString { repeat(60) { append(pieces[random.nextInt(pieces.size)]) } }
            val rope = Rope.of(text)
            for (tokenizer in tokenizers) {
                read(tokenizer, text)
                val state = state(tokenizer, text)
                tokenizer.languageAt(state)
                tokenizer.isInside(state)
                for (line in text.split("\n")) {
                    tokenizer.opensBlock(line)
                    tokenizer.closesBlock(line)
                }
                Outline.of(rope, tokenizer)
                Blocks.all(rope, Highlighter(rope, tokenizer))
            }
        }
    }
}
