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

    private fun open(path: String, theme: Theme = Theme.light(), scale: Float = 1f): Pair<IdeView, HeadlessWindow> {
        val ide = IdeView(project(), "/work/plf", emptyList())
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
        // Classes with an Id ticked; nothing from obj/.
        assertEquals(listOf("[x] AppointmentState", "[ ] ConfirmedAppointmentState", "[x] Doctor", "[ ] TimeSlot"), code.pickerRows())
        window.click("pick-ok")
        settle(window)
        assertTrue(
            "    // TODO: DbSets.\n    public DbSet<AppointmentState> AppointmentStates => Set<AppointmentState>();\n" +
                "    public DbSet<Doctor> Doctors => Set<Doctor>();\n\n    public AppointmentContext(" in code.document.rope.toString(),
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

    @Test
    fun pictures() {
        val out = File("build/editor").apply { mkdirs() }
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
