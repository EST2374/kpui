package dev.kpui.editor.ui

import dev.kpui.*
import dev.kpui.desktop.HeadlessWindow
import dev.kpui.editor.model.MemoryFs
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pages, scripts, styles and settings in the IDE: their comments, their indentation and their colours. */
class MoreLanguagesUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

    private val page = """
        |<!DOCTYPE html>
        |<html lang="en">
        |<head>
        |  <title>Tea &amp; cups</title>
        |  <style>
        |    .cup:hover { color: #0a7; margin: 0 -2px }
        |  </style>
        |</head>
        |<body>
        |  <ul id="cups"></ul>
        |  <script>
        |    const cups = [1, 2].map(n => `cup ${'$'}{n}`) // both
        |    document.title = cups.join(", ").replace(/cup/g, "Cup")
        |  </script>
        |</body>
        |</html>
        |
    """.trimMargin()

    private val readme = """
        |# Tea
        |
        |Boil the **water**, see [the notes](notes.md) and `brew()`.
        |
        |- [x] cups
        |- [ ] a pot
        |
        |```python
        |@timer
        |def brew(cups: int = 2) -> str:
        |    # four minutes
        |    return f"{cups} cups\n"
        |```
        |
        |```sh
        |if [ -f kettle ]; then ./brew --cups "${'$'}N"; fi
        |```
        |
        |```yaml
        |tea:
        |  - name: Assam # strong
        |    minutes: 4
        |```
        |
    """.trimMargin()

    private val rust = """
        |//! Boils the water, and waits.
        |use std::{fmt, time::Duration};
        |
        |#[derive(Debug, Clone)]
        |pub struct Cup<'a> {
        |    name: &'a str,
        |    minutes: u64,
        |}
        |
        |impl fmt::Display for Cup<'_> {
        |    fn fmt(&self, out: &mut fmt::Formatter) -> fmt::Result {
        |        write!(out, "{}\t{} min", self.name, self.minutes)
        |    }
        |}
        |
        |async fn brew(cups: &[Cup<'_>]) -> Option<Duration> {
        |    let longest = cups.iter().map(|cup| cup.minutes).max()?;
        |    Some(Duration::from_secs(60 * longest)) // four, mostly
        |}
        |
    """.trimMargin()

    private val go = """
        |// Package tea boils the water, and waits.
        |package tea
        |
        |import "fmt"
        |
        |type Cup struct {
        |	Name    string `json:"name"`
        |	Minutes int
        |}
        |
        |func (c *Cup) String() string {
        |	return fmt.Sprintf("%s\t%d min", c.Name, c.Minutes)
        |}
        |
        |func Brew(cups ...Cup) (longest int, err error) {
        |	for _, cup := range cups {
        |		longest = max(longest, cup.Minutes)
        |	}
        |	return longest, nil // four, mostly
        |}
        |
    """.trimMargin()

    private val ruby = """
        |# Boils the water, and waits.
        |module Tea
        |  class Cup < Struct.new(:name, :minutes)
        |    LIMIT = 4.5
        |    attr_reader :sugar
        |
        |    def empty? = name.nil? || name =~ /\A\s*\z/
        |
        |    def self.brew(names, sugar: false)
        |      @sugar ||= %w[brown white]
        |      cups = names.map { |name| new(name, name.size / 2) }
        |      puts <<~NOTE unless cups.empty?
        |        #{cups.size} cups, "#{cups.map(&:name).join(", ")}"
        |      NOTE
        |      cups # four, mostly
        |    end
        |  end
        |end
        |
    """.trimMargin()

    private val php = """
        |<ul class="cups">
        |<?php
        |final class Cup
        |{
        |    // Four, mostly.
        |    private const LIMIT = 4;
        |
        |    public function __construct(private string ${'$'}name, public ?int ${'$'}minutes = null) {}
        |
        |    public function label(): string
        |    {
        |        return "{${'$'}this->name}\t${'$'}{this} min";
        |    }
        |}
        |foreach (${'$'}cups as ${'$'}cup): ?>
        |  <li><?= htmlspecialchars(${'$'}cup->label()) ?></li>
        |<?php endforeach ?>
        |</ul>
        |
    """.trimMargin()

    private val terraform = """
        |# Where the tea is served.
        |terraform {
        |  required_version = ">= 1.6"
        |}
        |
        |variable "cups" {
        |  type    = number
        |  default = 2
        |}
        |
        |resource "aws_instance" "kitchen" {
        |  count = var.cups > 0 ? 1 : 0
        |  ami   = data.aws_ami.kettle.id
        |  tags  = { Name = "kitchen-${'$'}{var.cups}", Hot = true }
        |
        |  user_data = <<-EOT
        |    #!/bin/sh
        |    brew --cups ${'$'}{var.cups}
        |  EOT
        |}
        |
    """.trimMargin()

    @BeforeTest
    fun setUp() {
        Kpui.staleReadCheck = { staleReads.add(it) }
    }

    @AfterTest
    fun reset() {
        host?.dispose()
        Kpui.staleReadCheck = null
        assertEquals(emptyList<String>(), staleReads.map { it.message })
    }

    private fun open(path: String, theme: Theme = Theme.light(), scale: Float = 1f): Pair<CodeView, HeadlessWindow> {
        val files = MemoryFs("/work/tea/index.html" to page, "/work/tea/README.md" to readme, "/work/tea/brew.rs" to rust, "/work/tea/brew.go" to go, "/work/tea/brew.rb" to ruby, "/work/tea/brew.php" to php, "/work/tea/kitchen.tf" to terraform,
            "/work/tea/boil" to "#!/usr/bin/env ruby\ndef boil\nend\n", "/work/tea/brew.py" to "if tea:\nbrew()\n",
            "/work/tea/Cup.java" to "class Cup {\n\tint size;\n}\n", "/work/tea/new.yml" to "")
        val ide = IdeView(files, "/work/tea", emptyList())
        val window = HeadlessWindow(900, 560, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        ide.open(path)
        settle(window)
        window.click("code")
        settle(window)
        return ide.activeEditor!!.code to window
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun settle(window: HeadlessWindow, millis: Long = 80) {
        repeat((millis / 10).toInt()) {
            clock.advance(10)
            window.renderFrame()
        }
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    private fun CodeView.line(text: String): String = document.rope.toString().lines().first { text in it }

    @Test
    fun aCommentIsWrittenInTheLanguageAtTheCaret() {
        val (code, window) = open("/work/tea/index.html")
        val doc = code.document
        val control = Modifiers(control = true)
        for ((text, commented) in listOf(
            "<title>" to "  <!-- <title>Tea &amp; cups</title> -->",
            "margin" to "    /* .cup:hover { color: #0a7; margin: 0 -2px } */",
            "document.title" to "//    document.title = cups.join(\", \").replace(/cup/g, \"Cup\")",
        )) {
            doc.setCaret(doc.rope.toString().indexOf(text))
            window.key("/", control)
            assertEquals(commented, code.line(text))
            doc.setCaret(doc.rope.toString().indexOf(text))
            window.key("/", control)
        }
        assertEquals(page, doc.rope.toString())
    }

    @Test
    fun enterAfterATagAndAColonGoesDeeper() {
        val (code, window) = open("/work/tea/index.html")
        val doc = code.document
        doc.setCaret(page.indexOf("</ul>"))
        window.key(Keys.Enter)
        assertTrue("  <ul id=\"cups\">\n    \n  </ul>\n" in doc.rope.toString(), doc.rope.toString())
        window.dispose()
        val (python, other) = open("/work/tea/brew.py")
        python.document.setCaret(7)
        other.key(Keys.Enter)
        assertEquals("if tea:\n    \nbrew()\n", python.document.rope.toString())
    }

    @Test
    fun aScriptWithoutAnEndingIsReadByItsFirstLine() {
        val (code, window) = open("/work/tea/boil")
        code.document.setCaret(code.document.rope.toString().indexOf("\nend"))
        window.key(Keys.Enter)
        assertEquals("#!/usr/bin/env ruby\ndef boil\n  \nend\n", code.document.rope.toString())
    }

    @Test
    fun aFileKeepsItsOwnIndentation() {
        val (code, window) = open("/work/tea/Cup.java")
        assertTrue(window.shows("Tabs"))
        code.document.setCaret("class Cup {".length)
        window.key(Keys.Enter)
        assertEquals("class Cup {\n\t\n\tint size;\n}\n", code.document.rope.toString())
        window.key(Keys.Tab)
        assertTrue("{\n\t\t\n" in code.document.rope.toString())
        window.dispose()
        // An empty one takes what its language is usually written with.
        val (yaml, other) = open("/work/tea/new.yml")
        assertTrue(other.shows("2 spaces"))
        other.window.textInput("tea:")
        settle(other)
        other.key(Keys.Enter)
        assertEquals("tea:\n  ", yaml.document.rope.toString())
        other.dispose()
        val (_, page) = open("/work/tea/index.html")
        assertTrue(page.shows("2 spaces"))
    }

    @Test
    fun reformattingLeavesAnIndentationWithAMeaningAlone() {
        val (code, window) = open("/work/tea/README.md")
        window.key("l", Modifiers(control = true, alt = true))
        assertEquals(readme, code.document.rope.toString())
        assertTrue(window.shows("Reformatting this file needs a language server"))
    }

    @Test
    fun proseGetsNoListOfWords() {
        val (code, window) = open("/work/tea/README.md")
        code.document.setCaret(5)
        window.window.textInput("t")
        settle(window, 600)
        assertFalse(code.completionLabels().isNotEmpty())
        // In a fenced script the names help as in a file of its own.
        code.document.setCaret(code.document.rope.toString().indexOf("    return"))
        window.window.textInput("r")
        settle(window, 600)
        assertTrue("return" in code.completionLabels(), "${code.completionLabels()}")
    }

    @Test
    fun pictures() {
        val dir = File("build/editor").apply { mkdirs() }
        val dark = Theme.dark()
        for (theme in listOf(Theme.light(), dark)) for (path in listOf("index.html", "README.md", "brew.rs", "brew.go", "brew.rb", "brew.php", "kitchen.tf")) {
            val (_, window) = open("/work/tea/$path", theme, scale = 2f)
            settle(window, 300)
            val name = "language-${path.substringAfterLast('.')}-${if (theme === dark) "dark" else "light"}.png"
            File(dir, name).writeBytes(window.renderPng())
            window.dispose()
        }
        host = null
    }
}
