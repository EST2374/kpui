package dev.kpui.editor.model.debug

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What [Expressions] understands and an [Evaluator] works out, with a program that only has a few variables. */
class ExpressionsTest {
    /** Strings and variables, and no functions but one that counts how often it was called. */
    private class Variables : HeldProgram {
        val strings = ArrayList<String>()
        val variables = HashMap<String, JdwpValue>()
        var calls = 0

        override suspend fun self(): JdwpValue? = null
        override suspend fun named(name: String): JdwpValue? = variables[name]
        override suspend fun member(of: JdwpValue, name: String): JdwpValue? = textIn(of)?.takeIf { name == "length" }?.let { Evaluator.int(it.length) }
        override suspend fun typeCalled(name: String): Long? = if (name == "String") 1 else null
        override suspend fun memberOfType(type: Long, name: String): JdwpValue? = null
        override suspend fun call(of: JdwpValue?, name: String, arguments: List<JdwpValue>): JdwpValue = when {
            name == "count" && of == null -> Evaluator.int(++calls + arguments.size * 10)
            name == "contains" -> Evaluator.truth(textIn(arguments[0])!! in textIn(of!!)!!)
            name == "compareTo" -> Evaluator.int(textIn(of!!)!!.compareTo(textIn(arguments[0])!!))
            name == "charAt" -> JdwpValue('C'.code, textIn(of!!)!![arguments[0].bits.toInt()].code.toLong())
            else -> throw ExpressionProblem("$name() is not known here")
        }

        override suspend fun callOfType(type: Long, name: String, arguments: List<JdwpValue>): JdwpValue = throw ExpressionProblem("$name() is not known here")
        override suspend fun isA(value: JdwpValue, type: Long): Boolean = value.tag.toChar() == 's'
        override suspend fun unboxed(value: JdwpValue): JdwpValue = value
        override suspend fun element(of: JdwpValue, index: Int): JdwpValue? = null
        override suspend fun textIn(value: JdwpValue): String? = if (value.tag.toChar() == 's') strings[value.bits.toInt() - 1] else null
        override suspend fun string(text: String): JdwpValue {
            strings += text
            return JdwpValue('s'.code, strings.size.toLong())
        }

        override suspend fun said(value: JdwpValue): String = textIn(value) ?: when (value.tag.toChar()) {
            'Z' -> (value.bits != 0L).toString()
            'C' -> value.bits.toInt().toChar().toString()
            // In the browser 7.0 would be written 7.
            'D' -> Double.fromBits(value.bits).let { if (it % 1.0 == 0.0) "${it.toLong()}.0" else it.toString() }
            'F' -> Float.fromBits(value.bits.toInt()).let { if (it % 1f == 0f) "${it.toLong()}.0" else it.toString() }
            'L' -> "null"
            else -> value.bits.toString()
        }

        override suspend fun typeOf(value: JdwpValue): String = if (value.tag.toChar() == 's') "String" else "a number"

        override suspend fun setNamed(name: String, value: JdwpValue) {
            variables[name] = value
        }

        override suspend fun setMember(of: JdwpValue, name: String, value: JdwpValue) = Unit
        override suspend fun setMemberOfType(type: Long, name: String, value: JdwpValue) = Unit
        override suspend fun setElement(of: JdwpValue, index: Int, value: JdwpValue) = Unit
    }

    private val program = Variables()

    private suspend fun worth(text: String): String = program.said(Evaluator(program).evaluate(Expressions.parse(text)))

    private suspend fun assertWorth(vararg expected: Pair<String, String>) {
        for ((text, value) in expected) assertEquals(value, worth(text), text)
    }

    private suspend fun assertProblem(vararg expected: Pair<String, String>) {
        for ((text, message) in expected) assertEquals(message, assertFailsWith<ExpressionProblem>(text) { worth(text) }.message, text)
    }

    @Test
    fun calculatesAsKotlinDoes() = runTest {
        assertWorth(
            "1 + 2 * 3" to "7",
            "(1 + 2) * 3" to "9",
            "10 - 3 - 2" to "5",
            "7 / 2" to "3",
            "-7 % 3" to "-1",
            "7 / 2.0" to "3.5",
            "- -3" to "3",
            "2147483647 + 1" to "-2147483648",
            "2147483647 + 1L" to "2147483648",
            "0xFF" to "255",
            "0b101" to "5",
            "1_000_000" to "1000000",
            ".5 + 1e2" to "100.5",
            "1.5f * 2" to "3.0",
            "'a' + 1" to "b",
            "'c' - 'a'" to "2",
            "1 / 0.0 > 5" to "true",
        )
        assertProblem("1 / 0" to "Division by zero", "1 + true" to "+ does not go with 1 and true", "-true" to "- is for numbers", "99999999999999999999" to "99999999999999999999 is too large")
    }

    @Test
    fun comparesAndDecides() = runTest {
        program.variables["name"] = program.string("Tea")
        program.variables["nothing"] = Expressions.NULL
        assertWorth(
            "1 < 2 && 2 <= 2" to "true",
            "1 > 2 || !(3 != 3)" to "true",
            "1 == 1.0" to "true",
            "0.0 / 0 == 0.0 / 0" to "false",
            "name == \"Tea\"" to "true",
            "name === \"Tea\"" to "false",
            "name != nothing" to "true",
            "nothing == null" to "true",
            "name < \"Water\"" to "true",
            "nothing ?: \"none\"" to "none",
            "nothing?.length ?: 0" to "0",
            "name?.length" to "3",
            "name!!.length + 1" to "4",
            "\"ea\" in name" to "true",
            "\"ea\" !in name" to "false",
            "name is String" to "true",
            "name !is String" to "false",
            "nothing instanceof String" to "false",
            "name[1]" to "e",
            "name + 1 + 'x' + null + true" to "Tea1xnulltrue",
            "1 + 2 + name" to "3Tea",
            "\"a\\tb\\u0041\\\"\"" to "a\tbA\"",
        )
        // What decides already leaves the rest alone.
        assertWorth("false && count() > 0" to "false", "true || count() > 0" to "true", "1 ?: count()" to "1", "count(1, 2)" to "21")
        assertTrue(Evaluator(program).isTrue(Expressions.parse("name.length > 2")))
        assertEquals("It is neither true nor false", assertFailsWith<ExpressionProblem> { Evaluator(program).isTrue(Expressions.parse("name.length")) }.message)
    }

    @Test
    fun saysWhatIsWrong() = runTest {
        program.variables["name"] = program.string("Tea")
        program.variables["nothing"] = Expressions.NULL
        assertProblem(
            "" to "Nothing to evaluate",
            "1 +" to "Something is missing at the end",
            "(1 + 2" to "A ) is missing",
            "f(1" to "A ) is missing",
            "1 2" to "2 is not expected here",
            "name." to "A name is missing",
            "\"open" to "A \" is missing",
            "'ab'" to "'ab' is no single character",
            "\"\${name}\"" to "Templates in a text are not understood here, use +",
            "12x" to "12x is no number",
            "a # b" to "# is not understood here",
            "other" to "other is not known here",
            "nothing.length" to "length is asked of null",
            "nothing.size()" to "size() is called on null",
            "name.size" to "String has no size",
            "String" to "String is a class, not a value",
            "name is Cup" to "The class Cup is not known, or not loaded yet",
            "1 = 2" to "Only a variable, a field or an element can be changed",
            "(".repeat(5_000) to "Too many brackets",
            "-".repeat(5_000) + "1" to "Too many signs",
        )
    }

    @Test
    fun changesAVariable() = runTest {
        assertWorth("i = 2 + 3" to "5", "i * 2" to "10", "i == 5" to "true")
    }

    @Test
    fun knowsWhatOnlyNamesSomething() {
        for (path in listOf("a", "this", "a.b", "this.a?.b", "größe_1.x")) assertTrue(Expressions.isPath(path), path)
        for (other in listOf("", "1", "a.", "a()", "a.b()", "a + b", "a[1]", "a b", ".a")) assertFalse(Expressions.isPath(other), other)
    }
}
