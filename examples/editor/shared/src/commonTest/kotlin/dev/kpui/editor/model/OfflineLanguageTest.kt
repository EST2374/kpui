package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** What works without a language server (stage EM3): words, the outline and brackets. */
class OfflineLanguageTest {
    @Test
    fun wordsComeFromNearTheCaretThenFromOtherFilesThenKeywords() {
        val text = "val counter = 1\nfun count() = counter + coverage\n// co\nval cobalt = 2\n"
        val rope = Rope.of(text)
        val at = text.indexOf("// co") + 3
        val other = Rope.of("compose(); compose(); column(); co; 10co counter")
        val words = Words.complete("co", rope, at, listOf(other, rope), keywords = setOf("const", "continue", "val"))
        // The name being typed is left out, and so is the prefix itself; `coverage` is nearest.
        assertEquals(listOf("coverage", "cobalt", "counter", "count", "compose", "column", "const", "continue"), words)
        assertEquals(listOf("Counter"), Words.complete("C", Rope.of("Counter c"), 9))
    }

    @Test
    fun aStyleSheetsNamesHaveDashes() {
        val rope = Rope.of(".btn-primary { color: var(--btn-back) }\n.btn-\n")
        val at = rope.toString().lastIndexOf("btn-")
        assertEquals(listOf("btn-primary"), Words.complete("btn-", rope, at, dashes = true))
        assertEquals(listOf("--btn-back"), Words.complete("--b", rope, at, dashes = true))
        // Elsewhere a dash takes away.
        val code = Rope.of("total-tax")
        assertEquals(listOf("tax"), Words.complete("ta", Rope.of("ta"), 0, listOf(code)))
        assertEquals(listOf("total-tax"), Words.complete("to", Rope.of("to"), 0, listOf(code), dashes = true))
    }

    @Test
    fun theOutlineOfAKotlinFile() {
        val code = """
            package demo

            import kotlin.math.max

            /** A class. */
            data class Point(val x: Int, val y: Int) : Comparable<Point> {
                val length: Int get() = max(x, y)
                override fun compareTo(other: Point): Int {
                    val local = 1
                    fun helper() = local
                    return helper()
                }

                companion object {
                    const val ZERO = 0
                    fun origin() = Point(0, 0)
                }
            }

            enum class Color { Red, Green }

            fun interface Action { fun run() }

            object Registry {
                private val items = listOf(1).map { val inner = it; inner }
            }

            class Plain(val name: String)
            val String.shout: String get() = uppercase()
            fun <T> List<T>.second(): T = this[1]
            typealias Names = List<String>
            val after = object : Runnable { override fun run() {} }
        """.trimIndent()
        val outline = Outline.of(Rope.of(code), KotlinTokenizer)
        assertEquals(
            listOf(
                "Class Point 0", "Property length 1", "Function compareTo 1", "Object companion object 1",
                "Property ZERO 2", "Function origin 2", "Enum Color 0", "Interface Action 0", "Function run 1",
                "Object Registry 0", "Property items 1", "Class Plain 0", "Property shout 0", "Function second 0",
                "Class Names 0", "Property after 0",
            ),
            outline.map { "${it.kind} ${it.name} ${it.depth}" },
        )
        val point = outline.first()
        assertEquals("Point", code.substring(point.offset, point.offset + 5))
    }

    @Test
    fun bracesInAConstructorsDefaultsAreNotTheClasssBody() {
        val code = """
            class Keymap(block: Keymap.() -> Unit = {}) {
                private val bindings = ArrayList<KeyBinding>()
                fun bind(keys: String) { val local = 1 }
                fun context(name: String, block: Keymap.() -> Unit = {}) { fun helper() = 1 }
            }

            class Timer(
                val clock: Clock = object : Clock {
                    override fun now(): Long { return 0 }
                },
                onEnd: () -> Unit = { class Local { val a = 1 } },
            ) : Base({ 1 }) {
                fun start() {}
            }

            class Plain(block: () -> Unit = {})
            fun after() { val local = 1 }
        """.trimIndent()
        assertEquals(
            listOf(
                "Class Keymap 0", "Property bindings 1", "Function bind 1", "Function context 1",
                "Class Timer 0", "Function start 1", "Class Plain 0", "Function after 0",
            ),
            Outline.of(Rope.of(code), KotlinTokenizer).map { "${it.kind} ${it.name} ${it.depth}" },
        )
    }

    @Test
    fun theOutlineOfACSharpFile() {
        val code = """
            using System;

            namespace Shop.Orders
            {
                public interface IOrder { decimal Total { get; } }

                public sealed class Order : IOrder
                {
                    private readonly List<Item> items = new List<Item>();
                    public decimal Total { get { return Sum(items); } }
                    public string Name => "order";

                    public Order(string id) { Console.WriteLine(id); }

                    public static List<Item> Find(int count)
                    {
                        var found = Load(count);
                        return found;
                    }

                    private int[] Numbers() => new int[0];
                }

                public enum State { Open, Closed }
                public record struct Item(string Name, decimal Price);
            }
        """.trimIndent()
        val outline = Outline.of(Rope.of(code), CSharpTokenizer)
        assertEquals(
            listOf(
                "Namespace Orders 0", "Interface IOrder 1", "Property Total 2", "Class Order 1", "Property Total 2",
                "Property Name 2", "Function Order 2", "Function Find 2", "Function Numbers 2", "Enum State 1",
                "Class Item 1",
            ),
            outline.map { "${it.kind} ${it.name} ${it.depth}" },
        )
        assertEquals(emptyList(), Outline.of(Rope.of("class A {}"), PlainTokenizer))
    }

    @Test
    fun bracketsJumpToTheirPartnerAndBack() {
        val text = "fun f(a: Int) {\n    val s = \"}\"\n    g(a)\n}\n"
        val rope = Rope.of(text)
        val highlighter = Highlighter(rope, KotlinTokenizer)
        val open = text.indexOf('{')
        val close = text.lastIndexOf('}')
        // Before the brace: past its partner, the brace in the string not counted; and back.
        assertEquals(close + 1, Brackets.jump(rope, open, highlighter))
        assertEquals(open, Brackets.jump(rope, close + 1, highlighter))
        // Inside the body, away from brackets: to the brace that opens it.
        assertEquals(open, Brackets.jump(rope, text.indexOf("val"), highlighter))
        assertEquals(text.indexOf('('), Brackets.jump(rope, text.indexOf("Int"), highlighter))
        // Right after a bracket counts as at it.
        assertEquals(text.indexOf("(a)") + 3, Brackets.jump(rope, text.indexOf("a)\n"), highlighter))
        assertEquals(null, Brackets.jump(rope, 1, highlighter))
    }
}
