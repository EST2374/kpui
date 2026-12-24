package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Alt+Insert for C#: reading a class's members, and the constructors and methods made from them. */
class GenerateTest {
    private val patient = """
        |namespace Plf.Model;
        |
        |public class Patient
        |{
        |    public int Id { get; private set; }
        |    [MaxLength(255)]
        |    public string Firstname { get; set; }
        |    public string Lastname { get; set; } // "{ not a brace"
        |    public InsuranceNumber InsuranceNumber { get; set; }
        |    public PhoneNumber? Mobile { get; set; }
        |    public List<Appointment> Appointments { get; } = new();
        |    public string FullName => ${'$'}"{Firstname} {Lastname}";
        |    public int Age { get { return 1; } }
        |    private static int _count;
        |    private const int Max = 3;
        |}
    """.trimMargin()

    private fun apply(rope: Rope, generated: Generated): String {
        val text = rope.toString()
        return text.substring(0, generated.start) + generated.text + text.substring(generated.end)
    }

    @Test
    fun membersAreTheAssignableFieldsAndProperties() {
        val cls = assertNotNull(CSharpCode.classAt(Rope.of(patient), patient.indexOf("Firstname")))
        assertEquals("Patient", cls.name)
        assertNull(cls.baseClass)
        assertEquals(listOf("Id", "Firstname", "Lastname", "InsuranceNumber", "Mobile", "Appointments", "_count"), cls.members.map { it.name })
        assertEquals("PhoneNumber?", cls.members[4].type)
        assertEquals(listOf(false, true, true, true, true, false, false), Generate.preselected(cls.members))
    }

    @Test
    fun aConstructorSetsTheChosenMembersAfterTheLastOne() {
        val rope = Rope.of(patient)
        val cls = CSharpCode.classAt(rope, patient.indexOf("Firstname"))!!
        val chosen = cls.members.filterIndexed { i, _ -> Generate.preselected(cls.members)[i] }
        val after = apply(rope, Generate.constructor(rope, cls, chosen, emptyList(), "    ", 0))
        val expected = """
            |    private const int Max = 3;
            |
            |    public Patient(string firstname, string lastname, InsuranceNumber insuranceNumber, PhoneNumber? mobile)
            |    {
            |        Firstname = firstname;
            |        Lastname = lastname;
            |        InsuranceNumber = insuranceNumber;
            |        Mobile = mobile;
            |    }
            |}
        """.trimMargin()
        assertEquals(true, after.endsWith(expected), after)
    }

    @Test
    fun aDerivedClassHandsTheBaseParametersOn() {
        val base = """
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
        """.trimMargin()
        val baseClass = CSharpCode.classes(Rope.of(base)).single()
        assertEquals(true, baseClass.isAbstract)
        assertEquals(listOf(listOf(CsParameter("Appointment", "appointment"), CsParameter("DateTime", "created"))), baseClass.constructors)

        val derived = "public class ConfirmedAppointmentState : AppointmentState, IComparable\n{\n    public Doctor Doctor { get; set; }\n    public string? Infotext { get; set; }\n}\n"
        val rope = Rope.of(derived)
        val cls = CSharpCode.classAt(rope, derived.indexOf("Doctor"))!!
        assertEquals("AppointmentState", cls.baseClass)
        val after = apply(rope, Generate.constructor(rope, cls, cls.members, baseClass.constructors.single(), "    ", 0))
        assertEquals(
            """
            |public class ConfirmedAppointmentState : AppointmentState, IComparable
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
            after,
        )
    }

    @Test
    fun theEfConstructorGoesOnTheBlankLineOfTheCaretAndKeepsCrlf() {
        val text = "\uFEFFpublic class Doctor\r\n{\r\n    public string Email { get; set; }\r\n\r\n}\r\n"
        val rope = Rope.of(text)
        val cls = CSharpCode.classAt(rope, text.indexOf("Email"))!!
        val caret = text.indexOf("\r\n\r\n}") + 2
        val after = apply(rope, Generate.efConstructor(rope, cls, "    ", caret))
        assertEquals(
            "\uFEFFpublic class Doctor\r\n{\r\n    public string Email { get; set; }\r\n" +
                "    #pragma warning disable CS8618 // Non-nullable field must contain a non-null value when exiting constructor.\r\n" +
                "    protected Doctor() { }\r\n    #pragma warning restore CS8618\r\n}\r\n",
            after,
        )
    }

    @Test
    fun anEmptyBodyGetsItsCodeAfterTheComment() {
        val text = "namespace X;\n\npublic class AppointmentContext : DbContext\n{\n    // TODO: DbSets.\n\n    public AppointmentContext(DbContextOptions opt) : base(opt)\n    { }\n}\n"
        val rope = Rope.of(text)
        val cls = CSharpCode.classAt(rope, text.indexOf("TODO"))!!
        assertEquals("DbContext", cls.baseClass)
        assertEquals(listOf(listOf(CsParameter("DbContextOptions", "opt"))), cls.constructors)
        val after = apply(rope, Generate.dbSets(rope, cls, listOf("Patient", "Doctor", "AppointmentState", "Address"), "    ", 0))
        assertEquals(
            "namespace X;\n\npublic class AppointmentContext : DbContext\n{\n    // TODO: DbSets.\n" +
                "    public DbSet<Patient> Patients => Set<Patient>();\n    public DbSet<Doctor> Doctors => Set<Doctor>();\n" +
                "    public DbSet<AppointmentState> AppointmentStates => Set<AppointmentState>();\n" +
                "    public DbSet<Address> Addresses => Set<Address>();\n\n" +
                "    public AppointmentContext(DbContextOptions opt) : base(opt)\n    { }\n}\n",
            after,
        )
    }

    @Test
    fun equalityAndToStringGoToTheEnd() {
        val text = "public class TimeSlot\n{\n    public TimeOnly Start { get; private set; }\n    public TimeOnly End { get; private set; }\n}"
        val rope = Rope.of(text)
        val cls = CSharpCode.classAt(rope, 30)!!
        val equality = apply(rope, Generate.equality(rope, cls, cls.members, "    ", 0))
        assertEquals(
            "public class TimeSlot\n{\n    public TimeOnly Start { get; private set; }\n    public TimeOnly End { get; private set; }\n\n" +
                "    public override bool Equals(object? obj) => obj is TimeSlot other && Start == other.Start && End == other.End;\n\n" +
                "    public override int GetHashCode() => HashCode.Combine(Start, End);\n}",
            equality,
        )
        val string = apply(rope, Generate.toStringOf(rope, cls, cls.members, "    ", 0))
        assertEquals(true, string.contains("    public override string ToString() => \$\"TimeSlot {{ Start = {Start}, End = {End} }}\";\n}"), string)
    }

    @Test
    fun aSecondConstructorGoesAfterTheFirst() {
        val text = "public class A\n{\n    public int X { get; set; }\n\n    public A(int x)\n    {\n        X = x;\n    }\n\n    public void Run() { }\n}\n"
        val rope = Rope.of(text)
        val cls = CSharpCode.classAt(rope, 20)!!
        val after = apply(rope, Generate.efConstructor(rope, cls, "    ", 0))
        assertEquals(true, after.contains("        X = x;\n    }\n\n    #pragma warning disable CS8618"), after)
        assertEquals(true, after.contains("#pragma warning restore CS8618\n\n    public void Run()"), after)
    }

    @Test
    fun parameterNamesAndPlurals() {
        assertEquals("firstname", Generate.parameterName("Firstname"))
        assertEquals("count", Generate.parameterName("_count"))
        assertEquals("id", Generate.parameterName("ID"))
        assertEquals("xmlFile", Generate.parameterName("XMLFile"))
        assertEquals("@event", Generate.parameterName("Event"))
        assertEquals("value", Generate.parameterName("Value"))
        assertEquals(listOf("Doctors", "Categories", "Days", "Addresses", "Boxes"), listOf("Doctor", "Category", "Day", "Address", "Box").map { Generate.plural(it) })
    }

    @Test
    fun aClassOnOneLineOpensUp() {
        val text = "public class InsuranceNumber { }"
        val rope = Rope.of(text)
        val cls = CSharpCode.classAt(rope, text.indexOf('{'))!!
        assertEquals(
            "public class InsuranceNumber\n{\n    #pragma warning disable CS8618 // Non-nullable field must contain a non-null value when exiting constructor.\n" +
                "    protected InsuranceNumber() { }\n    #pragma warning restore CS8618\n}",
            apply(rope, Generate.efConstructor(rope, cls, "    ", 0)),
        )
    }

    // What compiling the generated code showed (sprint 4, with `dotnet build` and warnings as errors).

    private val shop = """
        |namespace Shop.Model;
        |
        |public abstract class Entity<TKey>
        |{
        |    public TKey Id { get; protected set; } = default!;
        |}
        |
        |public class Order : Entity<int>
        |{
        |    public Customer Customer { get; set; }
        |    public decimal Total { get; set; }
        |    public Point Where { get; set; }
        |    public DateTime? Paid { get; set; }
        |}
        |
        |public struct Point
        |{
        |    public int X;
        |}
        |
        |public sealed class Address
        |{
        |    public class Builder
        |    {
        |    }
        |    public string City { get; init; } = "";
        |}
        |
        |public static class Orders
        |{
        |}
    """.trimMargin()

    @Test
    fun equalsNamesAGenericClassInFullAndComparesWhatHasNoOperatorWithEquals() {
        val rope = Rope.of(shop)
        val entity = CSharpCode.classes(rope).first { it.name == "Entity" }
        assertEquals("<TKey>", entity.typeParameters)
        // `Id == other.Id` does not compile for a type parameter, nor `==` for a struct without the operator.
        assertEquals(
            true,
            "    public override bool Equals(object? obj) => obj is Entity<TKey> other && Equals(Id, other.Id);\n" in
                apply(rope, Generate.equality(rope, entity, entity.members, "    ", 0)),
        )
        val order = CSharpCode.classes(rope).first { it.name == "Order" }
        assertEquals(
            true,
            "obj is Order other && Equals(Customer, other.Customer) && Total == other.Total && Equals(Where, other.Where) && Paid == other.Paid;" in
                apply(rope, Generate.equality(rope, order, order.members, "    ", 0)),
        )
    }

    @Test
    fun theKindsOfClassesAreTold() {
        val classes = CSharpCode.classes(Rope.of(shop)).associateBy { it.name }
        assertEquals(listOf("Point"), classes.values.filter { it.isStruct }.map { it.name })
        assertEquals(listOf("Orders"), classes.values.filter { it.isStatic }.map { it.name })
        assertEquals(listOf("Builder"), classes.values.filter { it.isNested }.map { it.name })
        assertEquals(listOf("Address"), classes.values.filter { it.isSealed }.map { it.name })
        // Nothing can be protected in a sealed class: its constructor for EF Core is private.
        val rope = Rope.of(shop)
        assertEquals(true, "    private Address() { }\n" in apply(rope, Generate.efConstructor(rope, classes.getValue("Address"), "    ", 0)))
    }

    @Test
    fun aConstructorAfterTheOneForEfCoreStaysOutOfItsPragmas() {
        var rope = Rope.of("namespace A;\n\npublic class P\n{\n    public string Name { get; set; }\n}\n")
        fun cls() = CSharpCode.classes(rope).single()
        rope = Rope.of(apply(rope, Generate.efConstructor(rope, cls(), "    ", 0)))
        val after = apply(rope, Generate.constructor(rope, cls(), cls().members, emptyList(), "    ", 0))
        assertEquals(
            true,
            after.contains("    protected P() { }\n    #pragma warning restore CS8618\n\n    public P(string name)\n    {\n        Name = name;\n    }\n}"),
            after,
        )
    }

    @Test
    fun fieldsGetPropertiesThatReadAndWriteThem() {
        val rope = Rope.of(
            """
            |public class Counter
            |{
            |    private int _count;
            |    private readonly List<string> m_names = new();
            |    private static bool verbose;
            |    private string _title;
            |    public int Limit;
            |    public string Title => _title;
            |    public const int Most = 3;
            |
            |    public Counter() { }
            |}
            |
            """.trimMargin(),
        )
        val cls = CSharpCode.classes(rope).single()
        // Title is there already, and Limit has the name itself.
        val fields = cls.members.filter { Generate.propertyName(it, cls) != null }
        assertEquals(listOf("_count", "m_names", "verbose"), fields.map { it.name })
        val both = apply(rope, Generate.properties(rope, cls, fields, false, "    ", 0))
        assertEquals(
            true,
            (
                "    public const int Most = 3;\n\n    public int Count { get => _count; set => _count = value; }\n" +
                    "    public List<string> Names => m_names;\n" +
                    "    public static bool Verbose { get => verbose; set => verbose = value; }\n\n    public Counter() { }\n"
                ) in both,
            both,
        )
        assertEquals(true, "    public int Count => _count;\n" in apply(rope, Generate.properties(rope, cls, fields, true, "    ", 0)))
    }
}
