package dev.kpui.editor.model.debug

import java.time.Year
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

    private class Cup(val content: String) {
        var isFull = true
        var sips = 0
        private val secret = 7

        val label get() = "a cup of $content"

        fun drink(count: Int): Int {
            sips += count
            return sips
        }

        fun drink(kind: Kind) = kind.name.lowercase()

        fun pour(into: String = "a cup", times: Int = 2) = "$content into $into, $times"

        fun spill(): Nothing = error("all over the table")

        inner class Spoon {
            fun stir(times: Int): String {
                val turns = times * 2
                return "$content $turns" // in spoon
            }
        }
    }

    // Nothing in the program needs it, so it is loaded only when it is asked for.
    @Suppress("unused")
    private enum class Color { Red }

    @Suppress("unused")
    private fun isLeap(year: Int) = Year.of(year).isLeap

    private const val MOST = 9
    private var washed = 0

    private fun Cup.shout(end: String): String {
        val loud = content.uppercase()
        return loud + end // in extension
    }

    private fun cupboard() {
        val cup = Cup("Tea")
        val cups = arrayListOf(cup, Cup("Milk"))
        val sizes = intArrayOf(1, 2, 3)
        val prices = hashMapOf("Tea" to 2.5)
        var counted = 0
        var ratio = 1.5
        var text: String? = null
        cups.forEach { counted += it.content.length }
        println("$cups $sizes $prices $counted $ratio $text".length) // cups
        println("text is $text, counted is $counted, ratio is $ratio, washed is $washed, sizes are ${sizes.toList()}, prices are $prices") // cups after
        println(cup.label + cup.Spoon().stir(2))
        println(cup.shout("!"))
    }

    private fun fails(why: String): Int = throw IllegalStateException("no $why") // thrown

    private fun careful() {
        try {
            fails("tea")
        } catch (expected: IllegalStateException) {
            println("caught ${expected.message}") // caught
        }
        // Java's own affair: it looks for a class and has an exception for not finding it.
        println(runCatching { "x".toInt() }.isFailure)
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
        cupboard()
        careful()
        if ("fail" in args) fails("way out")
        while ("forever" in args) {
            Thread.sleep(20) // forever
        }
        println("done")
    }
}

private val Int.doubled: Int get() = this * 2

private val Int.isBig: Boolean get() = this > 100
