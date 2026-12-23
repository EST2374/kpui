package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Generate for Kotlin and C++: what is read of a class, and what is written into it. */
class GenerateOtherTest {
    private fun apply(rope: Rope, g: Generated): String = rope.toString().let { it.substring(0, g.start) + g.text + it.substring(g.end) }

    @Test
    fun kotlinClassesShowTheirProperties() {
        val rope = Rope.of(
            """
            |class Point(val x: Int, var y: Int?, label: String) : Shape() {
            |    var name: String = ""
            |    lateinit var owner: Owner
            |    val area: Double get() = 0.0
            |
            |    fun move() {
            |        val local = 1
            |    }
            |}
            |
            |data class Size(val w: Int, val h: Int)
            |
            """.trimMargin(),
        )
        val point = KotlinCode.classAt(rope, rope.toString().indexOf("fun move"))!!
        assertEquals(listOf("x: Int", "y: Int?", "name: String", "owner: Owner"), point.members.map { "${it.name}: ${it.type}" })
        assertEquals(listOf(false, true, true, true), point.members.map { it.mutable })
        assertEquals(true, point.hasPrimaryParameters)
        val size = KotlinCode.classAt(rope, rope.toString().indexOf("Size"))!!
        assertEquals(true, size.isData)
        assertEquals(-1, size.openBrace)
        assertNull(KotlinCode.classAt(rope, rope.length))
    }

    @Test
    fun kotlinEqualityAndToStringGoToTheEnd() {
        val rope = Rope.of("class Point(val x: Int, val label: String?) {\n    fun move() {}\n}\n")
        val cls = KotlinCode.classAt(rope, 20)!!
        val eq = apply(rope, Generate.kotlinEquality(rope, cls, cls.members, "    ", 0))
        assertEquals(
            """
            |class Point(val x: Int, val label: String?) {
            |    fun move() {}
            |
            |    override fun equals(other: Any?): Boolean {
            |        if (this === other) return true
            |        if (other !is Point) return false
            |        return x == other.x && label == other.label
            |    }
            |
            |    override fun hashCode(): Int {
            |        var result = x.hashCode()
            |        result = 31 * result + (label?.hashCode() ?: 0)
            |        return result
            |    }
            |}
            |
            """.trimMargin(),
            eq,
        )
        // A class without a body gets one.
        val bare = Rope.of("class Size(val w: Int, val h: Int)\n")
        val size = KotlinCode.classAt(bare, 3)!!
        assertEquals(
            "class Size(val w: Int, val h: Int) {\n    override fun toString(): String = \"Size(w=\$w, h=\$h)\"\n}\n",
            apply(bare, Generate.kotlinToString(bare, size, size.members, "    ", 0)),
        )
    }

    @Test
    fun aKotlinSecondaryConstructorSetsTheVars() {
        val rope = Rope.of("class Form {\n    var name: String = \"\"\n    var age: Int = 0\n\n    fun send() {}\n}\n")
        val cls = KotlinCode.classAt(rope, 8)!!
        assertEquals(false, cls.hasPrimaryParameters)
        assertEquals(
            "class Form {\n    var name: String = \"\"\n    var age: Int = 0\n\n    constructor(name: String, age: Int) {\n        this.name = name\n        this.age = age\n    }\n\n    fun send() {}\n}\n",
            apply(rope, Generate.kotlinConstructor(rope, cls, cls.members, "    ", 0)),
        )
    }

    @Test
    fun cppClassesShowTheirFieldsAndWhatIsPublic() {
        val rope = Rope.of(
            """
            |class Person {
            |public:
            |    Person() = default;
            |    void greet() const { std::cout << name; }
            |private:
            |    std::string name;
            |    int age{0}, height = 180;
            |    static int count;
            |    const double ratio = 1.5;
            |};
            |
            |struct Point { double x; double y; };
            |
            """.trimMargin(),
        )
        val person = CppCode.classAt(rope, rope.toString().indexOf("greet"))!!
        assertEquals(listOf("name: std::string", "age: int", "height: int", "count: int", "ratio: const double"), person.members.map { "${it.name}: ${it.type}" })
        assertEquals(false, person.publicAtEnd)
        assertEquals(listOf(emptyList()), person.constructors)
        val point = CppCode.classAt(rope, rope.toString().indexOf("double x"))!!
        assertEquals(true, point.publicAtEnd)
        assertEquals(listOf("x", "y"), point.members.map { it.name })
    }

    @Test
    fun cppConstructorAccessorsAndOperatorsArePublic() {
        val rope = Rope.of("class Person {\npublic:\n    void greet();\nprivate:\n    std::string m_name;\n    int age;\n};\n")
        val cls = CppCode.classAt(rope, 20)!!
        val made = apply(rope, Generate.cppConstructor(rope, cls, cls.members, "    ", 0))
        assertEquals(
            "class Person {\npublic:\n    void greet();\nprivate:\n    std::string m_name;\n    int age;\n\npublic:\n" +
                "    Person(const std::string& name, int age) : m_name(name), age(age) {}\n};\n",
            made,
        )
        val accessors = Generate.cppAccessors(rope, cls, cls.members, true, true, "    ", 0).text
        assertEquals(
            "\n\npublic:\n    const std::string& getName() const { return m_name; }\n    void setName(const std::string& name) { m_name = name; }\n" +
                "    int getAge() const { return age; }\n    void setAge(int age) { this->age = age; }",
            accessors,
        )
        val point = Rope.of("struct Point { double x; double y; };\n")
        val p = CppCode.classAt(point, 15)!!
        assertEquals(
            "struct Point {\n    double x; double y;\n\n    friend std::ostream& operator<<(std::ostream& os, const Point& value) {\n" +
                "        os << \"Point{x: \" << value.x << \", y: \" << value.y << \"}\";\n        return os;\n    }\n};\n",
            apply(point, Generate.cppStreamOutput(point, p, p.members, "    ", 0)),
        )
        assertEquals(
            "bool operator==(const Point& other) const { return x == other.x && y == other.y; }",
            Generate.cppEquality(point, p, p.members, "    ", 0).text.lines().first { it.contains("==(") }.trim(),
        )
    }

    @Test
    fun cAndCppHaveTemplates() {
        assertEquals("int main() {\n    \n    return 0;\n}", Templates.expand(Templates.find(CTokenizer, "main")!!, "", "    ").text)
        assertEquals("#include <stdio.h>", Templates.expand(Templates.find(CTokenizer, "inc")!!, "", "    ").text)
    }

    @Test
    fun kotlinKnowsObjectsEnumsAndGenericClasses() {
        val text = "package a\n\nabstract class Base<T : Any, R> {\n    var value: T? = null\n}\n\nobject Cash\n\nenum class State(val code: Int) { Open(1) }\n"
        val rope = Rope.of(text)
        val classes = KotlinCode.classes(rope).associateBy { it.name }
        assertEquals(true, classes.getValue("Cash").isObject)
        assertEquals(true, classes.getValue("State").isEnum)
        val base = classes.getValue("Base")
        assertEquals("<T : Any, R>", base.typeParameters)
        // `other !is Base` does not compile for a generic class.
        val made = Generate.kotlinEquality(rope, base, base.members, "    ", 0)
        assertEquals(true, "        if (other !is Base<*, *>) return false\n" in made.text, made.text)
    }
}
