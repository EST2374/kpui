package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What types say they extend, read without a language server. */
class TypeHeadersTest {
    // "Low: Middle, Shape" for each type that extends something.
    private fun headers(tokenizer: Tokenizer, code: String): List<String> = TypeHeaders.of(Rope.of(code), tokenizer).filter { it.supers.isNotEmpty() }.map { type ->
        for ((name, offset) in type.supers.map { it.name to it.offset } + (type.name to type.offset)) assertTrue(code.startsWith(name, offset), "where $name is")
        type.name + ": " + type.supers.joinToString { it.name }
    }

    @Test
    fun kotlin() = assertEquals(
        listOf("Low: Middle, Shape", "Inner: Low", "Wide: Base, Shape", "Only: Shape", "Kind: Shape", "Late: Base", "Last: Base"),
        headers(
            KotlinTokenizer,
            """
            open class Base
            class Plain
            val x: Base = Base()
            class Low<T : Any>(val a: Int, b: Map<String, Int>) : Middle<Map<A, B>>(a), Shape {
                val y: Base = Base()
                class Inner : Low()
            }
            class Wide private constructor(
                val a: Int,
            ) :
                shop.Base(),
                Shape by other(a), // why
            {
            }
            object Only : Shape
            fun f(b: Base): Shape = b
            enum class Kind : Shape { A, B }
            class Late
                : Base() where T : Shape
            interface None<T : Base>
            class Last(a: Int) : Base(a)
            """.trimIndent().replace(", // why\n{", " // why\n{"),
        ),
    )

    @Test
    fun javaAndCSharp() {
        assertEquals(
            listOf("Low: Middle, Shape, Item", "Wide: Shape, Base", "Point: Shape"),
            headers(JavaTokenizer, "public class Low<T extends Any> extends Middle<A, B> implements Shape, shop.Item permits X { Base b; }\ninterface Wide extends Shape, Base {}\nrecord Point(int x) implements Shape {}\nclass None {}\n"),
        )
        assertEquals(
            listOf("Low: Middle, IShape", "Point: Base"),
            headers(CSharpTokenizer, "namespace A;\npublic class Low<T> : Middle<A, B>, Shop.IShape where T : Any { Base b; }\npublic record Point(int X) : Base(X);\nclass None { }\n"),
        )
    }

    @Test
    fun cppAndScripts() {
        assertEquals(
            listOf("Low: Middle, Shape", "Wide: Base"),
            headers(CTokenizer, "struct Base {};\nclass Low final : public shop::Middle<A, B>, private virtual Shape {\npublic:\n  int x;\n};\nstruct Wide : Base {};\n"),
        )
        assertEquals(
            listOf("Low: Middle, Shape", "Wide: Shape, Item"),
            headers(ScriptTokenizer.TypeScript, "class Low<T extends { a: Any }> extends Middle<{ b: 1 }> implements Shape { x: Base = 1 }\ninterface Wide extends Shape, shop.Item { a: Base }\ntype Not = Base\nclass None {}\n"),
        )
    }

    @Test
    fun pythonAndRust() {
        assertEquals(
            listOf("Low: Middle, Base, Generic", "Wide: Low"),
            headers(PythonTokenizer, "class None: pass\nclass Low(Middle, tea.Base,\n          Generic[T], metaclass=Meta):\n    class Wide(Low): pass\nclass Empty(): pass\n"),
        )
        assertEquals(
            listOf("Brew: Send, Shape", "Cup: Brew", "Cup: Display", "Low: Brew"),
            headers(RustTokenizer, "struct Cup;\ntrait Brew: Send + 'static + tea::Shape { type Out: Any; }\nimpl Cup { }\nimpl<T: Into<Any>> Brew for Cup<T> { fn a() { for x in y {} } }\nimpl fmt::Display for shop::Cup where T: Any {}\nmod m { impl Brew for &Low {} }\n"),
        )
        assertTrue(headers(GoTokenizer, "package a\ntype A struct { B }\n").isEmpty())
    }

    // What is being typed has no end yet, and there is an answer soon.
    @Test
    fun codeWithoutItsEnd() {
        val pieces = listOf("class A ", ": ", "B<", "(", "{", ">", ", ", "extends ", "impl ", "for ", "by ", "=", "\n", "::", "where ")
        for (tokenizer in listOf(KotlinTokenizer, JavaTokenizer, CSharpTokenizer, CTokenizer, ScriptTokenizer.TypeScript, PythonTokenizer, RustTokenizer)) {
            for (piece in pieces) TypeHeaders.of(Rope.of(piece.repeat(2000)), tokenizer)
            for (seed in 1..200) {
                val random = kotlin.random.Random(seed)
                TypeHeaders.of(Rope.of(List(40) { pieces.random(random) }.joinToString("")), tokenizer)
            }
        }
    }
}
