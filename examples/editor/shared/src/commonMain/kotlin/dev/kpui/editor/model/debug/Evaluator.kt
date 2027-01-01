package dev.kpui.editor.model.debug

/** What an [Evaluator] asks of the program that is held: its variables, and to call its functions. */
internal interface HeldProgram {
    /** `this`, or `null` in a static method. */
    suspend fun self(): JdwpValue?

    /** The variable, the field of `this` or the property that [name] means where the program is held; `null` if there is none. */
    suspend fun named(name: String): JdwpValue?

    /** The property or field of [of] that is called [name], or `null`. */
    suspend fun member(of: JdwpValue, name: String): JdwpValue?

    /** The class called [name], by its id, or `null`. */
    suspend fun typeCalled(name: String): Long?

    /** What [name] is in the class [type]: a static field, a constant of an enum, or something of its object. */
    suspend fun memberOfType(type: Long, name: String): JdwpValue?

    /** Calls the function [name] of [of], or where that is `null` one that can be called by its name alone, a constructor too. */
    suspend fun call(of: JdwpValue?, name: String, arguments: List<JdwpValue>): JdwpValue

    /** Calls the static function [name] of the class [type], or one of its object. */
    suspend fun callOfType(type: Long, name: String, arguments: List<JdwpValue>): JdwpValue

    suspend fun isA(value: JdwpValue, type: Long): Boolean

    /** The number or the truth value in an object that is only a box around one, else [value] itself. */
    suspend fun unboxed(value: JdwpValue): JdwpValue

    /** The element at [index] of an array, or `null` where [of] is none. */
    suspend fun element(of: JdwpValue, index: Int): JdwpValue?

    /** The text of a string in the program, or `null` where [value] is none. */
    suspend fun textIn(value: JdwpValue): String?

    /** A string in the program with [text]. */
    suspend fun string(text: String): JdwpValue

    /** What `toString()` of [value] says. */
    suspend fun said(value: JdwpValue): String

    /** What [value] is, for a message: its class, or the type of a number. */
    suspend fun typeOf(value: JdwpValue): String

    suspend fun setNamed(name: String, value: JdwpValue)
    suspend fun setMember(of: JdwpValue, name: String, value: JdwpValue)
    suspend fun setMemberOfType(type: Long, name: String, value: JdwpValue)
    suspend fun setElement(of: JdwpValue, index: Int, value: JdwpValue)
}

/**
 * Works out an [Expression] in a program that is held. Numbers are calculated here, as Kotlin and
 * Java do; `==` compares by `equals`, as in Kotlin.
 */
internal class Evaluator(private val program: HeldProgram) {
    // A value, or a class that is only named to say whose something is.
    private sealed interface Found
    private class Value(val value: JdwpValue) : Found
    private class Type(val id: Long, val name: String) : Found

    /** The value of [expression]; throws an [ExpressionProblem] where it has none. */
    suspend fun evaluate(expression: Expression): JdwpValue = when (val found = find(expression)) {
        is Value -> found.value
        is Type -> throw ExpressionProblem("${found.name} is a class, not a value")
    }

    /** Whether [expression], which has to be true or false, is true. */
    suspend fun isTrue(expression: Expression): Boolean {
        val value = program.unboxed(evaluate(expression))
        if (value.tag.toChar() != 'Z') throw ExpressionProblem("It is neither true nor false")
        return value.bits != 0L
    }

    private suspend fun find(expression: Expression): Found = when (expression) {
        is Expression.Literal -> Value(expression.value)
        is Expression.Text -> Value(program.string(expression.text))
        is Expression.This -> Value(program.self() ?: throw ExpressionProblem("There is no this here"))
        is Expression.Name -> program.named(expression.name)?.let { Value(it) }
            ?: program.typeCalled(expression.name)?.let { Type(it, expression.name) }
            ?: throw ExpressionProblem("${expression.name} is not known here")
        is Expression.Member -> member(expression)
        is Expression.Call -> Value(call(expression))
        is Expression.Element -> Value(element(expression))
        is Expression.Unary -> Value(unary(expression))
        is Expression.Binary -> Value(binary(expression))
        is Expression.Is -> {
            val value = evaluate(expression.of)
            val type = expression.type.substringAfterLast('.')
            val id = program.typeCalled(type) ?: throw ExpressionProblem("The class $type is not known, or not loaded yet")
            Value(truth((!isNull(value) && program.isA(value, id)) != expression.isNot))
        }
        is Expression.Assign -> Value(assign(expression))
    }

    private suspend fun member(expression: Expression.Member): Found {
        when (val of = find(expression.of)) {
            is Type -> {
                program.memberOfType(of.id, expression.name)?.let { return Value(it) }
                // A class in a class.
                program.typeCalled("${of.name}.${expression.name}")?.let { return Type(it, "${of.name}.${expression.name}") }
                throw ExpressionProblem("${of.name} has no ${expression.name}")
            }
            is Value -> {
                if (isNull(of.value)) return if (expression.isSafe) Value(of.value) else throw ExpressionProblem("${expression.name} is asked of null")
                return Value(program.member(of.value, expression.name) ?: throw ExpressionProblem("${program.typeOf(of.value)} has no ${expression.name}"))
            }
        }
    }

    private suspend fun call(expression: Expression.Call): JdwpValue {
        val of = expression.of?.let { find(it) }
        if (of is Value && isNull(of.value)) {
            if (expression.isSafe) return of.value
            throw ExpressionProblem("${expression.name}() is called on null")
        }
        val arguments = expression.arguments.map { evaluate(it) }
        return if (of is Type) program.callOfType(of.id, expression.name, arguments) else program.call((of as Value?)?.value, expression.name, arguments)
    }

    private suspend fun element(expression: Expression.Element): JdwpValue {
        val of = evaluate(expression.of)
        if (isNull(of)) throw ExpressionProblem("An element of null is asked for")
        val index = evaluate(expression.index)
        val number = program.unboxed(index)
        if (number.tag.toChar() in WHOLE) program.element(of, number.bits.toInt())?.let { return it }
        // A string has its characters under another name.
        if (number.tag.toChar() in WHOLE && program.textIn(of) != null) return program.call(of, "charAt", listOf(number))
        return program.call(of, "get", listOf(index))
    }

    private suspend fun unary(expression: Expression.Unary): JdwpValue {
        val value = program.unboxed(evaluate(expression.of))
        val tag = value.tag.toChar()
        if (expression.operator == "!") {
            if (tag != 'Z') throw ExpressionProblem("! is for true and false")
            return truth(value.bits == 0L)
        }
        if (tag !in NUMBERS) throw ExpressionProblem("${expression.operator} is for numbers")
        return if (expression.operator == "+") value else when (tag) {
            'D' -> double(-Double.fromBits(value.bits))
            'F' -> float(-Float.fromBits(value.bits.toInt()))
            'J' -> long(-value.bits)
            else -> int((-value.bits).toInt())
        }
    }

    private suspend fun binary(expression: Expression.Binary): JdwpValue {
        val operator = expression.operator
        when (operator) {
            "&&" -> return truth(isTrue(expression.left) && isTrue(expression.right))
            "||" -> return truth(isTrue(expression.left) || isTrue(expression.right))
            "?:" -> return evaluate(expression.left).let { if (isNull(it)) evaluate(expression.right) else it }
        }
        val left = evaluate(expression.left)
        val right = evaluate(expression.right)
        when (operator) {
            "==" -> return truth(isEqual(left, right))
            "!=" -> return truth(!isEqual(left, right))
            "===" -> return truth(left.bits == right.bits && left.isObject == right.isObject)
            "!==" -> return truth(left.bits != right.bits || left.isObject != right.isObject)
        }
        val a = program.unboxed(left)
        val b = program.unboxed(right)
        if (operator == "+" && (program.textIn(left) != null || program.textIn(right) != null)) return program.string(program.said(left) + program.said(right))
        val one = a.tag.toChar()
        val other = b.tag.toChar()
        if (one == 'C' && other in WHOLE && (operator == "+" || operator == "-")) {
            return JdwpValue('C'.code, (if (operator == "+") a.bits + b.bits else a.bits - b.bits) and 0xFFFF)
        }
        if (one == 'C' && other == 'C' && operator != "+" || one in NUMBERS && other in NUMBERS) return calculate(operator, a, b)
        if (operator in COMPARISONS) {
            if (isNull(left) || isNull(right)) throw ExpressionProblem("null cannot be compared by $operator")
            val order = program.call(left, "compareTo", listOf(right))
            return calculate(operator, order, int(0))
        }
        throw ExpressionProblem("$operator does not go with ${program.said(left)} and ${program.said(right)}")
    }

    private suspend fun isEqual(left: JdwpValue, right: JdwpValue): Boolean {
        if (isNull(left) || isNull(right)) return isNull(left) && isNull(right)
        val a = program.unboxed(left)
        val b = program.unboxed(right)
        if (a.tag.toChar() in NUMBERS && b.tag.toChar() in NUMBERS) return calculate("==", a, b).bits != 0L
        if (!a.isObject || !b.isObject) return a == b
        if (a.bits == b.bits) return true
        val text = program.textIn(a)
        if (text != null) return text == program.textIn(b)
        return program.unboxed(program.call(a, "equals", listOf(b))).bits != 0L
    }

    private fun calculate(operator: String, a: JdwpValue, b: JdwpValue): JdwpValue {
        val tags = "" + a.tag.toChar() + b.tag.toChar()
        if ('D' in tags || 'F' in tags) {
            val x = floating(a)
            val y = floating(b)
            // Two floats make a float, with its rounding.
            fun number(value: Double) = if ('D' in tags) double(value) else float(value.toFloat())
            return when (operator) {
                "+" -> number(x + y)
                "-" -> number(x - y)
                "*" -> number(x * y)
                "/" -> number(x / y)
                "%" -> number(x % y)
                else -> compare(operator, if (x == y) 0 else if (x < y) -1 else 1, x.isNaN() || y.isNaN())
            }
        }
        val x = a.bits
        val y = b.bits
        if ((operator == "/" || operator == "%") && y == 0L) throw ExpressionProblem("Division by zero")
        fun number(value: Long) = if ('J' in tags) long(value) else int(value.toInt())
        return when (operator) {
            "+" -> number(x + y)
            "-" -> number(x - y)
            "*" -> number(x * y)
            "/" -> number(x / y)
            "%" -> number(x % y)
            else -> compare(operator, x.compareTo(y), false)
        }
    }

    private fun compare(operator: String, order: Int, isUnordered: Boolean) = truth(
        !isUnordered && when (operator) {
            "<" -> order < 0
            ">" -> order > 0
            "<=" -> order <= 0
            ">=" -> order >= 0
            else -> order == 0
        },
    )

    private fun floating(value: JdwpValue): Double = when (value.tag.toChar()) {
        'D' -> Double.fromBits(value.bits)
        'F' -> Float.fromBits(value.bits.toInt()).toDouble()
        else -> value.bits.toDouble()
    }

    private suspend fun assign(expression: Expression.Assign): JdwpValue {
        val value = evaluate(expression.value)
        when (val to = expression.to) {
            is Expression.Name -> program.setNamed(to.name, value)
            is Expression.Member -> when (val of = find(to.of)) {
                is Type -> program.setMemberOfType(of.id, to.name, value)
                is Value -> if (isNull(of.value)) throw ExpressionProblem("${to.name} is asked of null") else program.setMember(of.value, to.name, value)
            }
            is Expression.Element -> {
                val of = evaluate(to.of)
                val index = evaluate(to.index)
                val number = program.unboxed(index)
                if (isNull(of)) throw ExpressionProblem("An element of null is asked for")
                if (number.tag.toChar() in WHOLE && program.element(of, number.bits.toInt()) != null) program.setElement(of, number.bits.toInt(), value)
                // Kotlin writes a map's entry like an element, too.
                else program.call(of, if (program.member(of, "keys") != null) "put" else "set", listOf(index, value))
            }
            else -> throw ExpressionProblem("Only a variable, a field or an element can be changed")
        }
        return value
    }

    companion object {
        private const val WHOLE = "IJSB"
        private const val NUMBERS = "IJSBFD"
        private val COMPARISONS = setOf("<", ">", "<=", ">=")

        fun isNull(value: JdwpValue) = value.isObject && value.bits == 0L
        fun truth(value: Boolean) = JdwpValue('Z'.code, if (value) 1 else 0)
        fun int(value: Int) = JdwpValue('I'.code, value.toLong())
        fun long(value: Long) = JdwpValue('J'.code, value)
        fun float(value: Float) = JdwpValue('F'.code, value.toRawBits().toLong())
        fun double(value: Double) = JdwpValue('D'.code, value.toRawBits())
    }
}
