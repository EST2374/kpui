package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** What the editor knows of Java without a language server: colours, classes, Generate, imports, the structure. */
class JavaTest {
    private val tokens = Tokens()

    private fun scan(line: String, state: Int = JavaTokenizer.NORMAL): Pair<List<String>, Int> {
        val end = JavaTokenizer.tokenize(line, state, tokens)
        // Without gaps: every character belongs to one token.
        assertEquals(line, (0 until tokens.count).joinToString("") { line.substring(tokens.start(it), tokens.end(it)) })
        return (0 until tokens.count).filter { tokens.kind(it) != TokenKind.Whitespace }
            .map { "${tokens.kind(it)}:${line.substring(tokens.start(it), tokens.end(it))}" } to end
    }

    private fun apply(rope: Rope, g: Generated): String = rope.toString().let { it.substring(0, g.start) + g.text + it.substring(g.end) }

    private fun apply(rope: Rope, changes: List<TextChange>): String =
        changes.sortedByDescending { it.start }.fold(rope.toString()) { text, c -> text.substring(0, c.start) + c.text + text.substring(c.end) }

    @Test
    fun aLineOfJavaIsReadIntoTokens() {
        assertSame(JavaTokenizer, Tokenizer.forFile("Main.java"))
        assertEquals(
            listOf("Keyword:private", "Keyword:final", "Type:List", "Operator:<", "Type:String", "Operator:>", "Identifier:names", "Operator:=", "Keyword:new", "Type:ArrayList", "Operator:<>", "Punctuation:();", "Comment:// all"),
            scan("private final List<String> names = new ArrayList<>(); // all").first,
        )
        assertEquals(listOf("Annotation:@Override", "Keyword:public", "Keyword:int", "Function:hashCode", "Punctuation:()", "Punctuation:{"), scan("@Override public int hashCode() {").first)
        assertEquals(listOf("Keyword:public", "Keyword:@interface", "Type:Marker", "Punctuation:{}"), scan("public @interface Marker {}").first)
        assertEquals(listOf("Identifier:c", "Operator:=", "String:'", "Template:\\'", "String:'", "Punctuation:;"), scan("c = '\\'';").first)
        assertEquals(
            listOf("Number:0x1F_FFL", "Operator:+", "Number:1.5e-3f", "Operator:-", "Number:3.", "Operator:/", "Number:.5d", "Operator:*", "Number:0x1p-3"),
            scan("0x1F_FFL + 1.5e-3f - 3. / .5d * 0x1p-3").first,
        )
        // The comment is one although an operator stands right before it.
        assertEquals(listOf("Identifier:a", "Operator:+", "Comment:/* b */", "Identifier:c"), scan("a +/* b */ c").first)
    }

    @Test
    fun someWordsAreKeywordsOnlyWhereTheyDeclare() {
        assertEquals(listOf("Keyword:record", "Function:Point", "Punctuation:(", "Keyword:int", "Identifier:x", "Punctuation:)", "Punctuation:{}"), scan("record Point(int x) {}").first)
        assertEquals(listOf("Identifier:record", "Operator:=", "Function:record", "Punctuation:(", "Identifier:var", "Punctuation:);"), scan("record = record(var);").first)
        assertEquals(listOf("Keyword:non-sealed", "Keyword:class", "Type:A"), scan("non-sealed class A").first)
        assertEquals(listOf("Identifier:non", "Operator:-", "Identifier:sealedness"), scan("non-sealedness").first)
    }

    @Test
    fun commentsAndTextBlocksGoOverLines() {
        val (first, inside) = scan("a = 1; /* one")
        assertEquals("Comment:/* one", first.last())
        assertEquals(JavaTokenizer.BLOCK_COMMENT, inside)
        assertEquals(listOf("Comment:/* two */", "Identifier:b") to JavaTokenizer.NORMAL, scan("/* two */ b", inside))
        val (open, block) = scan("String s = \"\"\"")
        assertEquals("String:\"\"\"", open.last())
        assertEquals(JavaTokenizer.TEXT_BLOCK, block)
        assertEquals(listOf("String:say \"hi\" ", "Template:\\\"", "String:\"\"") to JavaTokenizer.TEXT_BLOCK, scan("say \"hi\" \\\"\"\"", block))
        assertEquals(listOf("String:end\"\"\"", "Punctuation:;") to JavaTokenizer.NORMAL, scan("end\"\"\";", block))
    }

    private val person = """
        |package a.b;
        |
        |@Entity
        |@Table(name = "p", indexes = { @Index(columnList = "name") })
        |public class Person extends Being implements Comparable<Person> {
        |    // private int commented;
        |    public static final int MAX = 10;
        |    private static int count;
        |    @Column(name = "n", nullable = false)
        |    private final String name;
        |    private int age, height = 2;
        |    private Map<String, List<Integer>> marks = new HashMap<>();
        |    private boolean isActive;
        |    private final int[][] grid = {{1, 2}, {3}};
        |    private Runnable task = () -> { int local = 1; };
        |    private byte raw[];
        |
        |    static {
        |        count = 0;
        |    }
        |
        |    public Person(final String name, @NonNull Map<String, Integer> by, int... all) {
        |        this.name = name;
        |    }
        |
        |    public <T extends Number> T getAge(T other) throws IOException {
        |        int local = 0;
        |        return other;
        |    }
        |
        |    abstract void open();
        |
        |    private static class Node<T> {
        |        T value;
        |    }
        |
        |    interface Greeter { String greet(); }
        |}
        |
    """.trimMargin()

    @Test
    fun aClassShowsItsFieldsConstructorsAndMethods() {
        val rope = Rope.of(person)
        val cls = JavaCode.classAt(rope, person.indexOf("int local = 0"))!!
        assertEquals("Person", cls.name)
        assertEquals("Being", cls.baseClass)
        assertEquals(
            listOf(
                "MAX: int", "count: int", "name: String", "age: int", "height: int", "marks: Map<String, List<Integer>>", "isActive: boolean",
                "grid: int[][]", "task: Runnable", "raw: byte[]",
            ),
            cls.members.map { "${it.name}: ${it.type}" },
        )
        assertEquals(listOf("MAX", "count"), cls.members.filter { it.isStatic }.map { it.name })
        assertEquals(listOf("MAX", "name", "grid"), cls.members.filter { !it.mutable }.map { it.name })
        assertEquals(listOf("MAX", "height", "marks", "grid", "task"), cls.members.filter { it.hasInitializer }.map { it.name })
        assertEquals(listOf(listOf(CsParameter("String", "name"), CsParameter("Map<String, Integer>", "by"), CsParameter("int...", "all"))), cls.constructors)
        assertEquals(setOf("getAge", "open"), cls.methods)
        assertEquals(listOf("Person", "Node"), JavaCode.classes(rope).map { it.name })
        assertEquals("Node", JavaCode.classAt(rope, person.indexOf("T value"))?.name)
        // The annotations above belong to it no more than the package does; an interface has nothing to generate.
        assertNull(JavaCode.classAt(rope, 0))
        assertNull(JavaCode.classAt(rope, person.indexOf("String greet")))
    }

    @Test
    fun aRecordHasItsComponentsAndAnEnumWhatFollowsItsEntries() {
        val rope = Rope.of("record Point(int x, List<String> names) {\n}\n\nenum Color {\n    RED(1) { int a; }, BLUE(2);\n\n    private final int code;\n}\n\nenum Bare { A, B }\n")
        val (point, color, bare) = JavaCode.classes(rope)
        assertEquals(listOf("x", "names"), point.members.map { it.name })
        assertEquals(true, point.isData)
        assertEquals(listOf("code"), color.members.map { it.name })
        assertEquals(true, color.isEnum)
        assertEquals(-1, bare.lastFieldEnd)
        val made = apply(rope, Generate.javaConstructor(rope, color, color.members, emptyList(), "    ", 0))
        assertEquals(true, "    private final int code;\n\n    Color(int code) {\n        this.code = code;\n    }\n}\n" in made, made)
    }

    @Test
    fun theConstructorHandsOnWhatTheSuperclassTakes() {
        val text = "public abstract class Student extends Person {\n    private int number;\n    private String name;\n}\n"
        val rope = Rope.of(text)
        val cls = JavaCode.classes(rope).single()
        val base = listOf(CsParameter("String", "name"), CsParameter("int...", "marks"))
        assertEquals(
            """
            |public abstract class Student extends Person {
            |    private int number;
            |    private String name;
            |
            |    protected Student(String name, int[] marks, int number, String name2) {
            |        super(name, marks);
            |        this.number = number;
            |        this.name = name2;
            |    }
            |}
            |
            """.trimMargin(),
            apply(rope, Generate.javaConstructor(rope, cls, cls.members, base, "    ", 0)),
        )
        val empty = Rope.of("class A {\n}\n")
        assertEquals("class A {\n    public A() {\n    }\n}\n", apply(empty, Generate.javaConstructor(empty, JavaCode.classes(empty).single(), emptyList(), emptyList(), "    ", 0)))
    }

    @Test
    fun gettersAndSettersFollowTheNamesOfTheBeans() {
        val names = { type: String, name: String ->
            CsMember(name, type, false, false, false, 0).let { Generate.javaGetterName(it) to Generate.javaSetterName(it) }
        }
        assertEquals("getName" to "setName", names("String", "name"))
        assertEquals("isOpen" to "setOpen", names("boolean", "open"))
        assertEquals("isOpen" to "setOpen", names("boolean", "isOpen"))
        assertEquals("isIssue" to "setIssue", names("boolean", "issue"))
        assertEquals("getOpen" to "setOpen", names("Boolean", "open"))
        assertEquals("getxAxis" to "setxAxis", names("int", "xAxis"))

        val rope = Rope.of("class A {\n    private final int id = 1;\n    static int count;\n    String name;\n\n    public String getName() { return name; }\n}\n")
        val cls = JavaCode.classes(rope).single()
        assertEquals(
            """
            |class A {
            |    private final int id = 1;
            |    static int count;
            |    String name;
            |
            |    public String getName() { return name; }
            |
            |    public int getId() {
            |        return id;
            |    }
            |
            |    public static int getCount() {
            |        return count;
            |    }
            |
            |    public static void setCount(int count) {
            |        A.count = count;
            |    }
            |
            |    public void setName(String name) {
            |        this.name = name;
            |    }
            |}
            |
            """.trimMargin(),
            apply(rope, Generate.javaAccessors(rope, cls, cls.members, getters = true, setters = true, indentUnit = "    ", caret = 0)),
        )
    }

    @Test
    fun equalityComparesEachTypeTheWayItHasToBe() {
        val rope = Rope.of("class Box<K, V> {\n    int a;\n    double d;\n    K that;\n    int[] list;\n    String o;\n}\n")
        val cls = JavaCode.classes(rope).single()
        assertEquals(
            """
            |    @Override
            |    public boolean equals(Object o2) {
            |        if (this == o2) return true;
            |        if (o2 == null || getClass() != o2.getClass()) return false;
            |        if (!super.equals(o2)) return false;
            |        Box<?, ?> that2 = (Box<?, ?>) o2;
            |        return a == that2.a && Double.compare(d, that2.d) == 0 && Objects.equals(that, that2.that) && Arrays.equals(list, that2.list) && Objects.equals(o, that2.o);
            |    }
            |
            |    @Override
            |    public int hashCode() {
            |        return Objects.hash(super.hashCode(), a, d, that, Arrays.hashCode(list), o);
            |    }
            """.trimMargin(),
            Generate.javaEquality(rope, cls, cls.members, callSuper = true, indentUnit = "    ", caret = 0).text.trim('\n'),
        )
        assertEquals(
            """
            |    @Override
            |    public String toString() {
            |        return "Box{" +
            |                "a=" + a +
            |                ", list=" + Arrays.toString(list) +
            |                ", o='" + o + '\'' +
            |                '}';
            |    }
            """.trimMargin(),
            Generate.javaToString(rope, cls, cls.members.filter { it.name in listOf("a", "list", "o") }, "    ", 0).text.trim('\n'),
        )
    }

    @Test
    fun importsAreFoundAddedAndTidied() {
        val java = ImportLanguage.Java
        val rope = Rope.of("package a.b;\n\nimport com.x.Y;\nimport static org.junit.Assert.*;\n\n@Entity\nclass A {\n    List<Map.Entry<String, Integer>> all = Stream.of(1).toList();\n    String s = String.valueOf(1);\n    Helper h;\n    Y y;\n}\n")
        val project = ProjectImports(ImportSymbols.scan("H.java", Rope.of("package a.b;\nclass Helper {\n    static class Inner {}\n}\n")))
        assertEquals(listOf("Helper" to "a.b.Helper"), project.symbols.map { it.name to it.target })
        val missing = Imports.missing(rope, java, { project.targets(java, it, "A.java") }, knownPackage = project::knowsPackage)
        assertEquals(listOf("jakarta.persistence.Entity", "java.util.List", "java.util.Map", "java.util.stream.Stream"), missing.flatMap { it.targets })
        val added = apply(rope, Imports.add(rope, java, missing.flatMap { it.targets }))
        assertEquals(
            "package a.b;\n\nimport com.x.Y;\nimport jakarta.persistence.Entity;\nimport java.util.List;\nimport java.util.Map;\nimport java.util.stream.Stream;\nimport static org.junit.Assert.*;\n",
            added.substringBefore("\n@Entity"),
        )
        val untidy = Rope.of("import static a.B.c;\nimport java.util.Set;\nimport java.util.List;\n\nimport com.x.Y;\n\nclass A { List<Y> y = c(); }\n")
        assertEquals(
            "import com.x.Y;\n\nimport java.util.List;\n\nimport static a.B.c;\n\nclass A { List<Y> y = c(); }\n",
            apply(untidy, listOf(Imports.optimize(untidy, java)!!)),
        )
        val first = Rope.of("package a;\n\nclass A {}\n")
        assertEquals("package a;\n\nimport java.util.List;\n\nclass A {}\n", apply(first, Imports.add(first, java, listOf("java.util.List"))))
    }

    @Test
    fun aClassWithoutAPackageIsTheOneMeantBesideIt() {
        val java = ImportLanguage.Java
        val project = ProjectImports(ImportSymbols.scan("Scanner.java", Rope.of("public class Scanner {\n}\n")))
        val beside = Rope.of("class Main {\n    Scanner s;\n}\n")
        assertEquals(emptyList(), Imports.missing(beside, java, { project.targets(java, it, "Main.java") }))
        // From a package it cannot be imported: there the JDK's is the only one.
        val elsewhere = Rope.of("package a;\nclass Main {\n    Scanner s;\n}\n")
        assertEquals(listOf(listOf("java.util.Scanner")), Imports.missing(elsewhere, java, { project.targets(java, it, "Main.java") }).map { it.targets })
        assertEquals(emptyList(), Imports.add(elsewhere, java, listOf("Scanner")))
    }

    @Test
    fun theStructureListsClassesFieldsAndMethods() {
        val outline = Outline.of(Rope.of(person), JavaTokenizer)
        assertEquals(
            listOf(
                "Class Person 0", "Property MAX 1", "Property count 1", "Property name 1", "Property age 1", "Property marks 1", "Property isActive 1",
                "Property grid 1", "Property task 1", "Function Person 1", "Function getAge 1", "Function open 1", "Class Node 1", "Property value 2",
                "Interface Greeter 1", "Function greet 2",
            ),
            outline.map { "${it.kind} ${it.name} ${it.depth}" },
        )
        assertEquals(listOf("Class Point", "Enum Color", "Property code"), Outline.of(Rope.of("record Point(int x) {}\nenum Color {\n    RED(1);\n    int code;\n}\n"), JavaTokenizer).map { "${it.kind} ${it.name}" })
    }
}
