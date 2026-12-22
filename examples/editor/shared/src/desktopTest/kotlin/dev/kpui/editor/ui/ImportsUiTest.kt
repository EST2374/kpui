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

/** Imports added while typing, with Alt+Enter and from the completion list, and Ctrl+Alt+O, without a language server. */
class ImportsUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()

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

    private fun project() = MemoryFs(
        "/work/p/App/App.csproj" to "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><Nullable>enable</Nullable></PropertyGroup></Project>\n",
        "/work/p/App/Model/Patient.cs" to "\uFEFFnamespace Plf.Model;\r\n\r\npublic class Patient\r\n{\r\n    public int Id { get; set; }\r\n    \r\n}\r\n",
        "/work/p/App/Infrastructure/AppContext.cs" to
            "using Microsoft.EntityFrameworkCore;\n\nnamespace Plf.Infrastructure;\n\npublic class AppContext : DbContext\n{\n    \n}\n",
        "/work/p/src/main/kotlin/a/Report.kt" to "package a\n\nimport kotlin.math.max\n\nclass Report {\n    \n}\n",
        "/work/p/src/main/kotlin/a/model/Shape.kt" to "package a.model\n\nclass Shape\n",
        "/work/p/cpp/include/shape.h" to "#pragma once\n\nstruct Shape { double w; };\n",
        "/work/p/cpp/include/person.h" to "#pragma once\n#include <string>\n\nclass Person {\nprivate:\n    std::string name;\n    int age;\n};\n",
        "/work/p/cpp/src/main.cpp" to "#include <iostream>\n\nint main() {\n    \n}\n",
        "/work/p/cpp/src/shape.cpp" to "#include \"../include/shape.h\"\n\ndouble area(const Shape &s) {\n    \n}\n",
        // A second C# project beside the first, with implicit usings, which the first has not.
        "/work/p/Web/Web.csproj" to "<Project Sdk=\"Microsoft.NET.Sdk\"><PropertyGroup><ImplicitUsings>enable</ImplicitUsings></PropertyGroup></Project>\n",
        "/work/p/Web/GlobalUsings.cs" to "global using System.Text;\n",
        "/work/p/Web/Home.cs" to "namespace Web;\n\npublic class Home\n{\n    \n}\n",
        "/work/p/src/main/kotlin/a/Long.kt" to "package a\n\n" + (1..80).joinToString("") { "// line $it\n" } + "class Long {\n    \n}\n" + (1..40).joinToString("") { "// after $it\n" },
    )

    private fun open(path: String, theme: Theme = Theme.light(), scale: Float = 1f): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(project(), "/work/p", emptyList())
        val window = HeadlessWindow(1000, 560, scale = scale, clock = clock) { Themed(theme, ide) }
        host = window
        settle(window)
        ide.open(path)
        settle(window)
        return ide to window
    }

    private class Themed(private val theme: Theme, private val inner: View) : View() {
        override fun render() = themed(theme) { col(); sizeFull(); child(inner) }
    }

    private fun settle(window: HeadlessWindow, millis: Long = 80) {
        repeat((millis / 10).toInt()) {
            clock.advance(10)
            window.renderFrame()
            Thread.sleep(2)
        }
    }

    // Puts the caret at the end of the first blank line in the body, and types [text] there key by key.
    private fun typeInBody(ide: IdeView, window: HeadlessWindow, text: String) {
        val code = ide.activeEditor!!.code
        val at = code.document.rope.toString().indexOf("    \n").let { if (it < 0) code.document.rope.toString().indexOf("    \r\n") else it } + 4
        window.click("code")
        code.document.setCaret(at)
        code.refresh()
        settle(window)
        for (c in text) {
            window.window.textInput(c.toString())
            settle(window, 20)
        }
        window.window.keyDown(Keys.Escape, Modifiers.None)
        settle(window, 600)
    }

    @Test
    fun csharpGetsItsUsingsWhileTyping() {
        val (ide, window) = open("/work/p/App/Model/Patient.cs")
        val code = ide.activeEditor!!.code
        typeInBody(ide, window, "public DateTime Born { get; set; }")
        assertEquals(
            "\uFEFFusing System;\r\n\r\nnamespace Plf.Model;\r\n\r\npublic class Patient\r\n{\r\n    public int Id { get; set; }\r\n    public DateTime Born { get; set; }\r\n}\r\n",
            code.document.rope.toString(),
        )
        // One step for undo, apart from the typing.
        window.window.keyDown("z", Modifiers(control = true))
        settle(window)
        assertFalse("using System;" in code.document.rope.toString())
        assertTrue("DateTime Born" in code.document.rope.toString())
    }

    @Test
    fun aDbContextGetsTheNamespaceOfTheProjectsEntities() {
        val (ide, window) = open("/work/p/App/Infrastructure/AppContext.cs")
        val code = ide.activeEditor!!.code
        typeInBody(ide, window, "public DbSet<Patient> Patients => Set<Patient>();")
        assertTrue(code.document.rope.toString().startsWith("using Microsoft.EntityFrameworkCore;\nusing Plf.Model;\n\nnamespace"), code.document.rope.toString())
    }

    @Test
    fun kotlinImportsClassesAndAsksWhenTwoFit() {
        val (ide, window) = open("/work/p/src/main/kotlin/a/Report.kt")
        val code = ide.activeEditor!!.code
        typeInBody(ide, window, "val f = File(\"x\"); val s = Shape(); val d: Duration? = null")
        val text = code.document.rope.toString()
        assertTrue(text.startsWith("package a\n\nimport a.model.Shape\nimport java.io.File\nimport kotlin.math.max\n\nclass"), text)
        // Duration is java.time's and kotlin.time's: Alt+Enter on it asks which.
        code.document.setCaret(text.indexOf("Duration") + 2)
        code.refresh()
        window.window.keyDown(Keys.Enter, Modifiers(alt = true))
        settle(window, 150)
        assertEquals(listOf("Import java.time.Duration", "Import kotlin.time.Duration"), code.actionTitles())
        window.window.keyDown(Keys.Down, Modifiers.None)
        window.window.keyDown(Keys.Enter, Modifiers.None)
        settle(window)
        assertTrue("import kotlin.math.max\nimport kotlin.time.Duration\n" in code.document.rope.toString(), code.document.rope.toString())
        // Ctrl+Alt+O takes out max, which nothing uses.
        window.window.keyDown("o", Modifiers(control = true, alt = true))
        settle(window)
        assertTrue(
            code.document.rope.toString().startsWith("package a\n\nimport a.model.Shape\nimport java.io.File\nimport kotlin.time.Duration\n\nclass"),
            code.document.rope.toString(),
        )
    }

    @Test
    fun cppGetsItsHeaders() {
        val (ide, window) = open("/work/p/cpp/src/main.cpp")
        val code = ide.activeEditor!!.code
        typeInBody(ide, window, "std::vector<Shape> all; std::cout << all.size();")
        assertEquals(
            "#include <iostream>\n#include <vector>\n#include \"../include/shape.h\"\n\nint main() {\n    std::vector<Shape> all; std::cout << all.size();\n}\n",
            code.document.rope.toString(),
        )
    }

    @Test
    fun theCompletionListOffersNamesToImport() {
        val (ide, window) = open("/work/p/src/main/kotlin/a/Report.kt")
        val code = ide.activeEditor!!.code
        val at = code.document.rope.toString().indexOf("    \n") + 4
        window.click("code")
        code.document.setCaret(at)
        for (c in "LocalDa") {
            window.window.textInput(c.toString())
            settle(window, 30)
        }
        settle(window, 100)
        assertEquals("LocalDate", code.completionChoice)
        window.window.keyDown(Keys.Enter, Modifiers.None)
        settle(window)
        assertTrue(code.document.rope.toString().startsWith("package a\n\nimport java.time.LocalDate\nimport kotlin.math.max\n"), code.document.rope.toString())
    }

    @Test
    fun generateWorksInKotlinAndCppAndImportsWhatItUses() {
        val (ide, window) = open("/work/p/src/main/kotlin/a/model/Shape.kt")
        val code = ide.activeEditor!!.code
        window.click("code")
        code.document.setCaret(code.document.rope.toString().indexOf("Shape") + 2)
        code.refresh()
        window.window.keyDown("insert", Modifiers(alt = true))
        settle(window)
        assertEquals(listOf("Secondary constructor", "equals() and hashCode()", "toString()"), code.pickerRows())
        window.window.keyDown(Keys.Down, Modifiers.None)
        window.window.keyDown(Keys.Down, Modifiers.None)
        window.window.keyDown(Keys.Enter, Modifiers.None)
        settle(window, 150)
        assertEquals("package a.model\n\nclass Shape {\n    override fun toString(): String = \"Shape()\"\n}\n", code.document.rope.toString())

        ide.open("/work/p/cpp/include/person.h")
        settle(window)
        val cpp = ide.activeEditor!!.code
        window.click("code")
        cpp.document.setCaret(cpp.document.rope.toString().indexOf("int age"))
        cpp.refresh()
        window.window.keyDown("insert", Modifiers(alt = true))
        settle(window)
        assertEquals(listOf("Constructor", "Getter", "Setter", "Getter and Setter", "Equality operators", "Stream output operator"), cpp.pickerRows())
        cpp.pickRow(5)
        settle(window)
        cpp.confirmPicker()
        settle(window, 150)
        val text = cpp.document.rope.toString()
        // What the code uses comes with it.
        assertTrue(text.startsWith("#pragma once\n#include <ostream>\n#include <string>\n\nclass Person {"), text)
        assertTrue("\npublic:\n    friend std::ostream& operator<<(std::ostream& os, const Person& value) {\n" in text, text)
    }

    @Test
    fun implicitUsingsAreThoseOfTheFilesOwnProject() {
        // Web has implicit usings and a global one; App, beside it, has neither.
        val (ide, window) = open("/work/p/Web/Home.cs")
        val web = ide.activeEditor!!.code
        typeInBody(ide, window, "List<DateTime> days = new(); StringBuilder sb = new(); Regex r;")
        assertTrue(web.document.rope.toString().startsWith("using System.Text.RegularExpressions;\n\nnamespace Web;"), web.document.rope.toString())
        ide.open("/work/p/App/Model/Patient.cs")
        settle(window)
        val app = ide.activeEditor!!.code
        typeInBody(ide, window, "List<DateTime> days = new(); StringBuilder sb = new();")
        assertTrue(
            app.document.rope.toString().startsWith("\uFEFFusing System;\r\nusing System.Collections.Generic;\r\nusing System.Text;\r\n\r\nnamespace Plf.Model;"),
            app.document.rope.toString(),
        )
    }

    @Test
    fun attributesAreProposedBetweenTheirBracketsOnly() {
        val (ide, window) = open("/work/p/App/Model/Patient.cs")
        val code = ide.activeEditor!!.code
        val at = code.document.rope.toString().indexOf("    \r\n") + 4
        window.click("code")
        code.document.setCaret(at)
        for (c in "[Ke") {
            window.window.textInput(c.toString())
            settle(window, 30)
        }
        settle(window, 100)
        assertEquals("Key", code.completionChoice)
        window.window.keyDown(Keys.Enter, Modifiers.None)
        settle(window)
        assertTrue(code.document.rope.toString().startsWith("\uFEFFusing System.ComponentModel.DataAnnotations;\r\n\r\nnamespace"), code.document.rope.toString())
        // Where a type stands, `Ke` proposes no attribute, and `Dat` no DatabaseGenerated before DateTime.
        window.window.keyDown(Keys.End, Modifiers.None)
        window.window.keyDown(Keys.Enter, Modifiers.None)
        for (c in "public Dat") {
            window.window.textInput(c.toString())
            settle(window, 30)
        }
        settle(window, 100)
        assertFalse("DatabaseGenerated" in code.completionLabels(), code.completionLabels().toString())
        assertTrue("DateTime" in code.completionLabels(), code.completionLabels().toString())
    }

    @Test
    fun aSourceFilesOwnHeaderStaysFirstAndARawStringIsNoTrouble() {
        val (ide, window) = open("/work/p/cpp/src/shape.cpp")
        val code = ide.activeEditor!!.code
        typeInBody(ide, window, "std::string s = std::to_string(s.w); printf(R\"(%s std::map)")
        val text = code.document.rope.toString()
        assertTrue(text.startsWith("#include \"../include/shape.h\"\n\n#include <cstdio>\n#include <string>\n\ndouble area("), text)
        assertFalse("<map>" in text, "a name in a raw string is no name")
    }

    @Test
    fun theLineTypedOnStaysWhereItIsWhenAnImportArrives() {
        val (ide, window) = open("/work/p/src/main/kotlin/a/Long.kt")
        val code = ide.activeEditor!!.code
        val at = code.document.rope.toString().indexOf("    \n") + 4
        window.click("code")
        code.document.setCaret(at)
        code.refresh(reveal = true)
        settle(window)
        for (c in "val f = File(\"x\")") {
            window.window.textInput(c.toString())
            settle(window, 20)
        }
        window.window.keyDown(Keys.Escape, Modifiers.None)
        settle(window, 40)
        fun lineY() = window.find { it.text?.contains("val f = File") == true }.single().bounds.y
        val before = lineY()
        settle(window, 600)
        assertTrue(code.document.rope.toString().startsWith("package a\n\nimport java.io.File\n\n// line 1\n"), "the import arrived")
        assertEquals(before, lineY(), "the two new lines above scrolled away instead of pushing the text down")
        // Undo takes the import back and leaves the caret where it was typing.
        window.window.keyDown("z", Modifiers(control = true))
        settle(window)
        assertFalse("import java.io.File" in code.document.rope.toString())
        assertEquals(code.document.rope.toString().indexOf("File(\"x\")") + 9, code.document.primary.head)
    }

    @Test
    fun aTemplatesStopsMoveWithAnImportThatArrivesWhileItIsFilledIn() {
        val (ide, window) = open("/work/p/App/Model/Patient.cs")
        val code = ide.activeEditor!!.code
        val doc = code.document
        window.click("code")
        doc.setCaret(doc.rope.toString().indexOf("    \r\n") + 4)
        for (c in "prop") window.window.textInput(c.toString())
        settle(window)
        window.window.keyDown(Keys.Tab, Modifiers.None)
        settle(window)
        assertEquals("string", doc.textOf(doc.primary))
        for (c in "DateTime") window.window.textInput(c.toString())
        if (code.completionOpen) window.window.keyDown(Keys.Escape, Modifiers.None)
        settle(window)
        window.window.keyDown(Keys.Tab, Modifiers.None)
        settle(window)
        assertEquals("Name", doc.textOf(doc.primary))
        // The pause in which `using System;` arrives, two lines above.
        settle(window, 600)
        assertTrue("using System;" in doc.rope.toString(), doc.rope.toString())
        assertEquals("Name", doc.textOf(doc.primary), "the stop is still selected")
        for (c in "Born") window.window.textInput(c.toString())
        if (code.completionOpen) window.window.keyDown(Keys.Escape, Modifiers.None)
        settle(window)
        // Back to the type, which is where it was typed, and on to the end.
        window.window.keyDown(Keys.Tab, Modifiers(shift = true))
        settle(window)
        assertEquals("DateTime", doc.textOf(doc.primary))
        window.window.keyDown(Keys.Tab, Modifiers.None)
        window.window.keyDown(Keys.Tab, Modifiers.None)
        settle(window)
        assertFalse(code.inTemplate)
        assertEquals(doc.rope.toString().indexOf("{ get; set; }\r\n}") + 13, doc.primary.head)
        assertTrue("    public DateTime Born { get; set; }\r\n}" in doc.rope.toString(), doc.rope.toString())
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        val (ide, window) = open("/work/p/src/main/kotlin/a/Report.kt", scale = 2f)
        val code = ide.activeEditor!!.code
        typeInBody(ide, window, "val d: Duration? = null")
        code.document.setCaret(code.document.rope.toString().indexOf("Duration") + 2)
        code.refresh()
        window.window.keyDown(Keys.Enter, Modifiers(alt = true))
        settle(window, 150)
        window.screenshot(File(out, "ide-imports.png"))
    }
}
