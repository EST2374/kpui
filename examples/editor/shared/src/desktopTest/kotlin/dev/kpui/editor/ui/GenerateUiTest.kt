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

/** Alt+Insert and live templates in the IDE, on the shape of an EF Core exercise. */
class GenerateUiTest {
    private val staleReads = ArrayList<StaleRead>()
    private var host: HeadlessWindow? = null
    private val clock = VirtualClock()
    private val model = "/work/plf/Plf.Application/Model"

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
        "$model/AppointmentState.cs" to """
            |namespace Plf.Model;
            |
            |public abstract class AppointmentState
            |{
            |    public int Id { get; private set; }
            |    public Appointment Appointment { get; set; }
            |    public DateTime Created { get; set; }
            |
            |    protected AppointmentState(Appointment appointment, DateTime created)
            |    {
            |        Appointment = appointment;
            |        Created = created;
            |    }
            |}
            |
        """.trimMargin(),
        "$model/ConfirmedAppointmentState.cs" to """
            |namespace Plf.Model;
            |
            |public class ConfirmedAppointmentState : AppointmentState
            |{
            |    public Doctor Doctor { get; set; }
            |    public string? Infotext { get; set; }
            |}
            |
        """.trimMargin(),
        "$model/Doctor.cs" to "namespace Plf.Model;\n\npublic class Doctor\n{\n    public int Id { get; private set; }\n}\n",
        "$model/TimeSlot.cs" to "namespace Plf.Model;\n\npublic record TimeSlot(TimeOnly Start, TimeOnly End);\n",
        "$model/Kinds.cs" to """
            |namespace Plf.Model;
            |
            |public abstract class Entity<TKey>
            |{
            |    public TKey Id { get; protected set; } = default!;
            |}
            |
            |public class Room : Entity<int>
            |{
            |    public string Name { get; set; }
            |}
            |
            |public struct Point
            |{
            |    public int X;
            |}
            |
            |public static class Rooms
            |{
            |    public static int Count;
            |}
            |
        """.trimMargin(),
        "/work/plf/kt/Kinds.kt" to "package a\n\nobject Cash {\n    val unit = 1\n}\n\nenum class State(val code: Int) {\n    Open(1);\n}\n\nclass Plain {\n    var a: Int = 0\n    val b = listOf(1)\n}\n",
        "/work/plf/java/Person.java" to """
            |package school;
            |
            |public abstract class Person {
            |    private final String name;
            |
            |    protected Person(String name) {
            |        this.name = name;
            |    }
            |
            |    @Override
            |    public boolean equals(Object o) {
            |        return o instanceof Person that && name.equals(that.name);
            |    }
            |}
            |
        """.trimMargin(),
        "/work/plf/java/Student.java" to """
            |package school;
            |
            |/** Somebody who learns. */
            |public class Student extends Person {
            |    private int number;
            |    private boolean active = true;
            |    private double[] marks;
            |}
            |
        """.trimMargin(),
        "/work/plf/Plf.Application/obj/Generated.cs" to "public class Generated { public int Id { get; set; } }\n",
        "/work/plf/Plf.Application/Infrastructure/AppointmentContext.cs" to """
            |using Microsoft.EntityFrameworkCore;
            |
            |namespace Plf.Infrastructure;
            |
            |public class AppointmentContext : DbContext
            |{
            |    // TODO: DbSets.
            |
            |    public AppointmentContext(DbContextOptions opt) : base(opt)
            |    { }
            |}
            |
        """.trimMargin(),
    )

    private fun open(path: String, theme: Theme = Theme.light(), scale: Float = 1f, width: Int = 1000, height: Int = 560): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(project(), "/work/plf", emptyList())
        val window = HeadlessWindow(width, height, scale = scale, clock = clock) { Themed(theme, ide) }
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

    // Puts the caret after [piece], with a click and the keys, as a person does.
    private fun caretAfter(ide: IdeView, window: HeadlessWindow, piece: String) {
        val code = ide.activeEditor!!.code
        code.document.setCaret(code.document.rope.toString().indexOf(piece) + piece.length)
        window.click("code")
        code.document.setCaret(code.document.rope.toString().indexOf(piece) + piece.length)
        code.refresh()
        settle(window)
    }

    private fun HeadlessWindow.key(key: String, modifiers: Modifiers = Modifiers.None) {
        window.keyDown(key, modifiers)
        settle(this)
    }

    @Test
    fun aConstructorTakesTheBaseClassesParametersFromAnotherFile() {
        val (ide, window) = open("$model/ConfirmedAppointmentState.cs")
        val code = ide.activeEditor!!.code
        caretAfter(ide, window, "Infotext { get; set; }")
        window.key("insert", Modifiers(alt = true))
        assertTrue(code.pickerOpen)
        assertEquals(listOf("Constructor", "Constructor for EF Core", "Equals and GetHashCode", "ToString"), code.pickerRows())
        window.key(Keys.Enter)
        assertEquals(listOf("[x] Doctor: Doctor", "[x] Infotext: string?"), code.pickerRows())
        // Space unticks the row, Space again ticks it; typing does not reach the code.
        window.key(Keys.Down)
        window.key(Keys.Space)
        assertEquals("[ ] Infotext: string?", code.pickerRows()[1])
        window.window.textInput("x")
        window.key(Keys.Space)
        window.key(Keys.Enter)
        settle(window, 150)
        assertFalse(code.pickerOpen)
        // DateTime needs System, which the project does not give every file: its using comes along.
        assertEquals(
            """
            |using System;
            |
            |namespace Plf.Model;
            |
            |public class ConfirmedAppointmentState : AppointmentState
            |{
            |    public Doctor Doctor { get; set; }
            |    public string? Infotext { get; set; }
            |
            |    public ConfirmedAppointmentState(Appointment appointment, DateTime created, Doctor doctor, string? infotext) : base(appointment, created)
            |    {
            |        Doctor = doctor;
            |        Infotext = infotext;
            |    }
            |}
            |
            """.trimMargin(),
            code.document.rope.toString(),
        )
        // The EF Core constructor, chosen with the mouse.
        window.key("insert", Modifiers(alt = true))
        window.click("pick-1")
        settle(window)
        assertTrue("    protected ConfirmedAppointmentState() { }\n    #pragma warning restore CS8618\n" in code.document.rope.toString())
        window.key("z", Modifiers(control = true))
        assertFalse("protected ConfirmedAppointmentState()" in code.document.rope.toString(), "one step for undo")
    }

    @Test
    fun aDbContextGetsDbSetsForTheEntities() {
        val (ide, window) = open("/work/plf/Plf.Application/Infrastructure/AppointmentContext.cs")
        val code = ide.activeEditor!!.code
        caretAfter(ide, window, "TODO: DbSets.")
        window.key("insert", Modifiers(alt = true))
        assertEquals("DbSet properties", code.pickerRows().last())
        window.key(Keys.Up)
        window.key(Keys.Enter)
        settle(window, 150)
        // Classes with an Id ticked, one inherited from a base that gets no set too (Room's from
        // Entity<TKey>); nothing from obj/, and no struct, static or generic class.
        assertEquals(listOf("[x] AppointmentState", "[ ] ConfirmedAppointmentState", "[x] Doctor", "[x] Room", "[ ] TimeSlot"), code.pickerRows())
        window.click("pick-ok")
        settle(window)
        assertTrue(
            "    // TODO: DbSets.\n    public DbSet<AppointmentState> AppointmentStates => Set<AppointmentState>();\n" +
                "    public DbSet<Doctor> Doctors => Set<Doctor>();\n    public DbSet<Room> Rooms => Set<Room>();\n\n    public AppointmentContext(" in code.document.rope.toString(),
            code.document.rope.toString(),
        )
    }

    @Test
    fun liveTemplatesExpandWithTabAndVisitTheirStops() {
        val (ide, window) = open("$model/Doctor.cs")
        val code = ide.activeEditor!!.code
        caretAfter(ide, window, "{ get; private set; }")
        window.key(Keys.Enter)
        for (c in "prop") window.window.textInput(c.toString())
        settle(window, 150)
        assertEquals("prop", code.completionChoice, "the template is proposed first")
        window.key(Keys.Tab)
        val doc = code.document
        assertEquals("string", doc.textOf(doc.primary), "the type is selected")
        window.window.textInput("Email")
        window.key(Keys.Tab)
        assertEquals("Name", doc.textOf(doc.primary))
        window.window.textInput("Mail")
        window.key(Keys.Tab)
        assertFalse(code.inTemplate)
        assertTrue("    public Email Mail { get; set; }\n}" in doc.rope.toString(), doc.rope.toString())
        // Without the list: the abbreviation and Tab; ctor knows the class.
        window.key(Keys.Enter)
        window.window.textInput("ctor")
        window.key(Keys.Escape)
        window.key(Keys.Tab)
        assertTrue("    public Doctor()\n    {\n        \n    }\n}" in doc.rope.toString(), doc.rope.toString())
    }

    // Generate's menu with the caret after [piece] of the file at [path], in an IDE of its own; empty when a note came instead.
    private fun menuAt(path: String, piece: String, then: (CodeView, HeadlessWindow) -> Unit = { _, _ -> }): List<String> {
        host?.dispose()
        val (ide, window) = open(path)
        val code = ide.activeEditor!!.code
        caretAfter(ide, window, piece)
        window.key("insert", Modifiers(alt = true))
        val rows = code.pickerRows()
        then(code, window)
        return rows
    }

    @Test
    fun theMenuOffersWhatTheKindOfClassCanHave() {
        // A struct has no protected constructor for EF Core.
        assertEquals(listOf("Constructor", "Equals and GetHashCode", "ToString"), menuAt("$model/Kinds.cs", "public int X;"))
        // A static class has no objects.
        assertEquals(emptyList(), menuAt("$model/Kinds.cs", "public static int Count;") { _, window -> assertTrue(window.shows("Nothing to generate here")) })
        // Nobody constructs an object or compares it; an enum's equals is final.
        assertEquals(listOf("toString()"), menuAt("/work/plf/kt/Kinds.kt", "val unit = 1"))
        assertEquals(listOf("toString()"), menuAt("/work/plf/kt/Kinds.kt", "Open(1);"))
        // A property whose type is not written is listed by its name alone.
        menuAt("/work/plf/kt/Kinds.kt", "val b = listOf(1)") { code, window ->
            window.key(Keys.Down)
            window.key(Keys.Enter)
            assertEquals(listOf("[x] a: Int", "[x] b"), code.pickerRows())
        }
    }

    @Test
    fun aTemplateIsAWordOfItsOwnInCode() {
        val (ide, window) = open("$model/Doctor.cs")
        val code = ide.activeEditor!!.code
        val doc = code.document
        caretAfter(ide, window, "{ get; private set; }")
        // In a comment, in a string and after a dot the same letters are no abbreviation.
        window.key(Keys.Enter)
        for (c in "// prop") window.window.textInput(c.toString())
        settle(window)
        assertFalse(code.completionOpen)
        window.key(Keys.Tab)
        assertFalse(code.inTemplate)
        assertTrue("    // prop" in doc.rope.toString() && "// public" !in doc.rope.toString(), doc.rope.toString())
        window.key(Keys.Enter)
        for (c in "Items.ctor") window.window.textInput(c.toString())
        settle(window, 150)
        assertFalse("ctor" in code.completionLabels(), code.completionLabels().toString())
        window.key(Keys.Escape)
        window.key(Keys.Tab)
        assertFalse(code.inTemplate)
        assertTrue("    Items.ctor" in doc.rope.toString(), doc.rope.toString())
    }

    @Test
    fun aTemplateBehindAValueTakesTheValueIn() {
        val (ide, window) = open("$model/Doctor.cs", Theme.dark(), scale = 2f)
        val code = ide.activeEditor!!.code
        val doc = code.document
        caretAfter(ide, window, "{ get; private set; }")
        window.key(Keys.Enter)
        for (c in "void All() { ") window.window.textInput(c.toString())
        window.key(Keys.Escape)
        window.key(Keys.Enter)
        for (c in "Load(1).Patients.fo") window.window.textInput(c.toString())
        settle(window, 150)
        assertEquals(listOf("foreach", "for"), code.completionLabels().filter { it.startsWith("fo") }, "${code.completionLabels()}")
        File("build/editor").apply { mkdirs() }.resolve("postfix-dark.png").writeBytes(window.renderPng())
        while (code.completionChoice != "foreach") window.key(Keys.Down)
        window.key(Keys.Enter)
        assertEquals("patient", doc.textOf(doc.primary), doc.rope.toString())
        assertTrue("foreach (var patient in Load(1).Patients)\n" in doc.rope.toString(), doc.rope.toString())
        // One step back to the value and what was typed behind it.
        window.key("z", Modifiers(control = true))
        assertTrue("Load(1).Patients.fo" in doc.rope.toString() && "foreach" !in doc.rope.toString(), doc.rope.toString())
        // Typed in full, Tab takes it without the list.
        for (c in "r") window.window.textInput(c.toString())
        window.key(Keys.Escape)
        window.key(Keys.Tab)
        assertTrue("for (int i = 0; i < Load(1).Patients; i++)\n" in doc.rope.toString(), doc.rope.toString())
    }

    @Test
    fun tabGoesToTheNextStopWhateverTheListProposes() {
        val (ide, window) = open("$model/Doctor.cs")
        val code = ide.activeEditor!!.code
        val doc = code.document
        caretAfter(ide, window, "{ get; private set; }")
        window.key(Keys.Enter)
        for (c in "prop") window.window.textInput(c.toString())
        settle(window, 150)
        window.key(Keys.Tab)
        // Typing the type opens the list with other names first; Tab is for the template.
        for (c in "Dat") window.window.textInput(c.toString())
        settle(window, 150)
        assertTrue(code.completionOpen && code.completionChoice != "Dat", "${code.completionLabels()}")
        window.key(Keys.Tab)
        assertFalse(code.completionOpen)
        assertEquals("Name", doc.textOf(doc.primary), "the next stop, and the type stays as typed")
        assertTrue("    public Dat Name { get; set; }" in doc.rope.toString(), doc.rope.toString())
        // A proposal picked with the arrows is taken by Tab, and the stop after it comes with the next Tab.
        window.key(Keys.Tab, Modifiers(shift = true))
        assertEquals("Dat", doc.textOf(doc.primary))
        for (c in "DateT") window.window.textInput(c.toString())
        settle(window, 150)
        assertEquals("DateTime", code.completionChoice)
        window.key(Keys.Down)
        window.key(Keys.Up)
        window.key(Keys.Tab)
        assertTrue("    public DateTime Name { get; set; }" in doc.rope.toString(), doc.rope.toString())
        assertTrue(code.inTemplate)
        window.key(Keys.Tab)
        assertEquals("Name", doc.textOf(doc.primary))
    }

    // Presses the right button on the first place that shows [text].
    private fun rightClick(window: HeadlessWindow, text: String) {
        val row = window.find { it.text?.contains(text) == true && window.boundsOf("code").contains(it.bounds.center) }.first()
        // Every character of the code is as wide as the others.
        val shown = row.text!!
        val at = Point(row.bounds.x + row.bounds.width * (shown.indexOf(text) + text.length / 2f) / shown.length, row.bounds.center.y)
        window.window.mouseDown(at.x, at.y, MouseButton.Right)
        window.window.mouseUp(at.x, at.y, MouseButton.Right)
        settle(window, 300)
    }

    @Test
    fun theRightMouseButtonOffersToGenerateAndTheDialogShowsTheCode() {
        val (ide, window) = open("$model/ConfirmedAppointmentState.cs")
        val code = ide.activeEditor!!.code
        val doc = code.document
        val before = doc.rope.toString()
        rightClick(window, "Infotext")
        assertTrue(code.codeMenuOpen)
        assertTrue(window.shows("Generate…") && window.shows("Alt+Insert") && window.shows("Paste"))
        assertEquals(5, doc.rope.lineOf(doc.primary.head), "the caret went to the press")
        // The class at the caret, without a click before.
        window.clickText("Generate…")
        settle(window, 300)
        assertFalse(code.codeMenuOpen)
        window.clickText("Constructor")
        settle(window, 300)
        assertEquals(listOf("[x] Doctor: Doctor", "[x] Infotext: string?"), code.pickerRows())
        assertTrue(window.shows("ConfirmedAppointmentState") && window.shows("OK"))
        assertTrue("Infotext = infotext;" in code.generatePreview!!, code.generatePreview!!)
        // The preview follows the ticks; the text waits for OK.
        window.click("pick-1")
        settle(window)
        assertFalse("Infotext" in code.generatePreview!!, code.generatePreview!!)
        window.click("pick-all")
        settle(window)
        assertTrue(window.shows("Select none"))
        window.click("pick-cancel")
        settle(window, 300)
        assertEquals(before, doc.rope.toString())
        // Once more, with OK; the keys are the code's again afterwards.
        code.showGenerate()
        settle(window)
        window.key(Keys.Enter)
        settle(window, 300)
        window.click("pick-ok")
        settle(window, 300)
        assertFalse(code.pickerOpen)
        assertTrue("        Infotext = infotext;\n    }" in doc.rope.toString(), doc.rope.toString())
        window.window.textInput("!")
        settle(window)
        assertTrue("    }!" in doc.rope.toString(), doc.rope.toString())
    }

    @Test
    fun theMenuOfTheCodeCutsWhatIsSelectedAndKeepsTheSelection() {
        val (ide, window) = open("$model/Doctor.cs")
        val code = ide.activeEditor!!.code
        val doc = code.document
        val at = doc.rope.toString().indexOf("Doctor")
        doc.select(at, at + 6)
        code.refresh()
        settle(window)
        rightClick(window, "Doctor")
        assertEquals("Doctor", doc.textOf(doc.primary), "a press in the selection keeps it")
        window.clickText("Cut")
        settle(window, 300)
        assertEquals("Doctor", window.window.clipboardText)
        assertTrue("public class \n" in doc.rope.toString(), doc.rope.toString())
        rightClick(window, "namespace")
        window.clickText("Paste")
        settle(window, 300)
        assertTrue("Doctor" in doc.rope.line(0), doc.rope.toString())
        // Escape closes it and nothing else happens.
        rightClick(window, "class")
        window.key(Keys.Escape)
        settle(window, 300)
        assertFalse(code.codeMenuOpen)
    }

    @Test
    fun javaClassesGetTheirConstructorAccessorsAndEquality() {
        val (ide, window) = open("/work/plf/java/Student.java")
        // The constructor's line would stay at the top with a "number" in it, which has no menu.
        ide.changeSettings(ide.settings.copy(stickyLines = false))
        val doc = ide.activeEditor!!.code.document
        fun generate(what: String) {
            rightClick(window, "number")
            window.clickText("Generate…")
            settle(window, 300)
            window.clickText(what)
            settle(window, 300)
        }
        // What the superclass takes comes first, and a field with a value is left out.
        generate("Constructor")
        window.key(Keys.Enter)
        settle(window, 300)
        assertTrue("    public Student(String name, int number, double[] marks) {\n        super(name);\n        this.number = number;\n        this.marks = marks;\n    }\n" in doc.rope.toString(), doc.rope.toString())
        // The superclass has an equals of its own, so it is asked; Arrays and Objects are imported.
        generate("equals() and hashCode()")
        window.key(Keys.Enter)
        settle(window, 300)
        val text = doc.rope.toString()
        assertTrue("if (!super.equals(o)) return false;" in text, text)
        assertTrue(text.startsWith("package school;\n\nimport java.util.Arrays;\nimport java.util.Objects;\n\n/** Somebody"), text)
        generate("Getter")
        window.click("pick-1")
        settle(window)
        window.click("pick-ok")
        settle(window, 300)
        assertTrue("public int getNumber() {" in doc.rope.toString() && "isActive()" !in doc.rope.toString(), doc.rope.toString())
        // The menu offers what is not there yet.
        rightClick(window, "number")
        window.clickText("Generate…")
        settle(window, 300)
        assertEquals(emptyList(), window.find { it.text == "equals() and hashCode()" })
        assertEquals(1, window.find { it.text == "toString()" }.size)
    }

    @Test
    fun menuPictures() {
        val out = File("build/editor").apply { mkdirs() }
        for ((name, theme) in listOf("light" to Theme.light(), "dark" to Theme.dark())) {
            host?.dispose()
            val (_, window) = open("$model/ConfirmedAppointmentState.cs", theme, scale = 2f)
            rightClick(window, "Infotext")
            window.screenshot(File(out, "ide-code-menu-$name.png"))
            window.clickText("Generate…")
            settle(window, 300)
            window.key(Keys.Enter)
            settle(window, 300)
            window.screenshot(File(out, "ide-generate-dialog-$name.png"))
        }
        host?.dispose()
        val (ide, window) = open("$model/ConfirmedAppointmentState.cs", scale = 2f, width = 390, height = 700)
        val code = ide.activeEditor!!.code
        code.document.setCaret(code.document.rope.toString().indexOf("Infotext"))
        code.showGenerate()
        settle(window, 300)
        window.screenshot(File(out, "ide-generate-phone.png"))
        window.clickText("Constructor")
        settle(window, 300)
        window.screenshot(File(out, "ide-generate-dialog-phone.png"))
    }

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
        val java = open("/work/plf/java/Student.java", Theme.dark(), scale = 2f).second
        rightClick(java, "number")
        java.clickText("Generate…")
        settle(java, 300)
        java.screenshot(File(out, "ide-generate-java-menu.png"))
        java.clickText("Getter and Setter")
        settle(java, 300)
        java.screenshot(File(out, "ide-generate-java.png"))
        host?.dispose()
        val (ide, window) = open("$model/ConfirmedAppointmentState.cs", Theme.light(), scale = 2f)
        caretAfter(ide, window, "Infotext { get; set; }")
        window.key("insert", Modifiers(alt = true))
        window.key(Keys.Enter)
        window.key(Keys.Down)
        window.key(Keys.Space)
        settle(window, 150)
        window.screenshot(File(out, "ide-generate.png"))
    }
}
