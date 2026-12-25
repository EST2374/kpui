package dev.kpui.editor.model.debug

import kotlin.concurrent.thread

/**
 * The program that [JvmDebuggerTest] debugs in a JVM of its own. The test finds its lines by the
 * names in the comments at their ends.
 */
object Debuggee {
    private class Point(val x: Int, val y: Int)

    private data class Tea(val name: String, val minutes: Int?, val kind: Kind)

    private enum class Kind { Green, Black }

    private class Slow {
        override fun toString(): String {
            Thread.sleep(2_500)
            return "at last"
        }
    }

    private inline fun twice(what: (Int) -> Unit) {
        what(1) // inline first
        what(2)
    }

    private fun add(a: Int, b: Int): Int {
        val sum = a + b // in add
        return sum // add's end
    }

    private fun several(count: Int) {
        var total = 0
        for (i in 0 until count) {
            total += i // in loop
        }
        println(
            add( // call over lines
                total,
                add(1, 2),
            ),
        )
    }

    private fun values() {
        val nothing: String? = null
        val text = "two\nlines"
        val letter = 'k'
        val half = 0.5
        val point = Point(3, 4)
        val tea = Tea("Sencha", 2, Kind.Green)
        val numbers = intArrayOf(1, 2, 3)
        val many = List(250) { it * 2 }
        val byName = mapOf("one" to 1, "two" to 2)
        val boxed: Any = 42L
        println(listOf(nothing, text, letter, half, point, tea, numbers, many, byName, boxed).size) // values
    }

    private fun slow() {
        val lazybones = Slow()
        val after = Point(1, 2)
        println("$after ${lazybones.hashCode() == 0}") // slow
        println("and on") // after slow
    }

    @JvmStatic
    fun main(args: Array<String>) {
        println("started") // first
        val sum = add(20, 22) // before add
        println(sum) // after add
        several(3)
        values()
        listOf("a", "b").forEach { each ->
            println(each) // in lambda
        }
        twice { println("inline $it") } // calls twice
        println("inlined") // after twice
        sequenceOf(5).map { it + 1 }.toList().also { println(it) } // sequence
        val other = thread(name = "other", start = false) {
            println("in a thread") // in thread
        }
        other.start()
        other.join()
        slow()
        while (args.isNotEmpty()) {
            Thread.sleep(20) // forever
        }
        println("done")
    }
}
