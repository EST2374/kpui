package dev.kpui.editor.model

/**
 * What has become of the tests of a run that still goes on: how many are [done], how many of
 * them [failed] or were [skipped], and those known by name, the [results]. Those are fewer
 * where a tool names only what failed, as Gradle does.
 */
data class TestsSoFar(val results: List<TestResult> = emptyList(), val done: Int = 0, val failed: Int = 0, val skipped: Int = 0)

/**
 * Follows tests while they run by what their [tool] prints into its terminal, since the files
 * that [TestReports] reads come only at the end, or with Maven after each class. It knows the
 * words the tools use in English; with others nothing shows before the end, which is no worse
 * than before.
 */
class TestOutput(private val tool: TestTool) {
    /** What is known by now. */
    var soFar: TestsSoFar = TestsSoFar()
        private set

    /** How many classes have ended whose results stand in a file by now. */
    var reported: Int = 0
        private set

    private val results = ArrayList<TestResult>()

    // Of each task its done, failed and skipped tests: several can run at the same time.
    private val counts = HashMap<String, IntArray>()

    // The classes that Gradle said it is at, with their packages.
    private val classes = LinkedHashSet<String>()

    // What the lines after a failure belong to.
    private enum class Behind { Nothing, Calls, Message, Trace }

    private var behind = Behind.Nothing
    private var behindLines = 0
    private var changed = false

    private var line = ByteArray(256)
    private var length = 0

    private enum class Escape { None, Started, Sequence, Title }

    private var escape = Escape.None
    private var last = 0

    /** Reads the next [bytes] that were printed; whether [soFar] is another one now. */
    fun take(bytes: ByteArray): Boolean {
        changed = false
        for (byte in bytes) {
            val c = byte.toInt()
            when (escape) {
                Escape.None -> when (c) {
                    ESC -> escape = Escape.Started
                    // A terminal gets both for one line break; Gradle also goes back with the first alone.
                    NEWLINE -> if (last != RETURN) lineEnded()
                    RETURN -> lineEnded()
                    else -> if (length < LONGEST) {
                        if (length == line.size) line = line.copyOf(length * 2)
                        line[length++] = byte
                    }
                }
                Escape.Started -> escape = when (c) {
                    '['.code -> Escape.Sequence
                    ']'.code -> Escape.Title
                    else -> Escape.None
                }
                Escape.Sequence -> if (c == ESC) escape = Escape.Started else if (c in 0x40..0x7e) {
                    escape = Escape.None
                    // The cursor goes elsewhere: what comes is not of this line.
                    if (c.toChar() in "ABCDEFGHf" && length > 0) lineEnded()
                }
                Escape.Title -> if (c == BELL) escape = Escape.None else if (c == ESC) escape = Escape.Started
            }
            last = c
        }
        if (changed) {
            val named = IntArray(3)
            for (result in results) {
                named[0]++
                if (result.state == TestState.Failed) named[1]++
                if (result.state == TestState.Skipped) named[2]++
            }
            // The count and the names come one after the other.
            fun most(which: Int) = maxOf(named[which], counts.values.sumOf { it[which] })
            soFar = TestsSoFar(results.toList(), most(0), most(1), most(2))
        }
        return changed
    }

    private fun lineEnded() {
        val text = line.decodeToString(0, length)
        length = 0
        when (tool) {
            TestTool.Gradle -> gradle(text)
            TestTool.Maven -> maven(text)
            TestTool.DotNet -> dotnet(text)
        }
    }

    private fun gradle(text: String) {
        if (behind == Behind.Calls) {
            if (text.startsWith("    ")) return add(text.substring(4))
            behind = Behind.Nothing
        }
        if (text.startsWith("> ")) {
            // The lines at the bottom that say what goes on. A narrow terminal cuts off their ends.
            val count = gradleCount.find(text)
            if (count != null) {
                count(count.groupValues[1], (2..4).map { count.groupValues[it].toIntOrNull() ?: 0 })
            } else {
                gradleClass.matchEntire(text)?.let { learn(it.groupValues[1]) }
            }
            return
        }
        val state = STATES.firstOrNull { (word, _) -> text.endsWith(word) } ?: return
        val said = text.dropLast(state.first.length)
        val parts = said.split(" > ").toMutableList()
        if (parts.size == 1) {
            // Kotlin's native and browser tests: `demo.ATest.adds[linuxX64]`.
            val target = target.find(said) ?: return
            val full = said.removeSuffix(target.value)
            val name = nativeName.matchEntire(full) ?: return
            return told(name.groupValues[1], name.groupValues[2], name.groupValues[2], state.second)
        }
        // A multiplatform module has the target behind both: `ATest[desktop] > adds[desktop]`.
        val target = target.find(parts[0])?.value.orEmpty()
        var simple = parts.removeAt(0).removeSuffix(target)
        // `ATest > Inner > adds()`, but `ATest > adds(int) > [2] 3` for a run with one of several arguments.
        while (parts.size > 1 && '(' !in parts[0]) simple += "$" + parts.removeAt(0)
        val inClass = "." + simple.replace('$', '.') + "."
        val names = parts.map { part -> part.removeSuffix(target).let { it.substringAfter(inClass, it) }.replace(parameters, "") }
        told(classes.firstOrNull { it.substringAfterLast('.') == simple } ?: simple, names.last(), names.first(), state.second)
        behind = Behind.Calls
    }

    // Failures are told with the class's name alone, and before or after this.
    private fun learn(className: String) {
        if (!classes.add(className)) return
        val simple = className.substringAfterLast('.')
        for ((index, result) in results.withIndex()) if (result.className == simple && simple != className) {
            results[index] = result.copy(className = className)
            changed = true
        }
    }

    private fun maven(text: String) {
        val ended = mavenClass.find(text) ?: return
        val (tests, failures, errors, skipped, name) = ended.destructured
        count(name, listOf(tests.toInt(), failures.toInt() + errors.toInt(), skipped.toInt()))
        reported++
        changed = true
    }

    private fun dotnet(text: String) {
        val result = dotnetTest.matchEntire(text)
        if (result != null) {
            val (word, full, duration) = result.destructured
            // MSTest and NUnit say only the method.
            val call = full.substringBefore('(')
            val className = call.substringBeforeLast('.', "")
            val name = if (className.isEmpty()) full else full.substring(className.length + 1)
            val state = when (word) {
                "Passed" -> TestState.Passed
                "Failed" -> TestState.Failed
                else -> TestState.Skipped
            }
            told(className.replace('+', '$'), name, call.substringAfterLast('.'), state, seconds(duration))
            behind = Behind.Nothing
            return
        }
        when {
            text == "  Error Message:" -> behind = Behind.Message
            text == "  Stack Trace:" -> behind = Behind.Trace
            behind == Behind.Nothing -> {}
            dotnetOther.any { text.startsWith(it) } -> behind = Behind.Nothing
            else -> add(text)
        }
    }

    private fun count(task: String, now: List<Int>) {
        val before = counts.getOrPut(task) { IntArray(3) }
        for (which in 0..2) if (now[which] > before[which]) {
            before[which] = now[which]
            changed = true
        }
    }

    private fun told(className: String, name: String, method: String, state: TestState, seconds: Double = 0.0) {
        results += TestResult(className, name, method, state, seconds)
        behindLines = 0
        changed = true
    }

    // One more line to the failure that was told last.
    private fun add(text: String) {
        val last = results.lastOrNull() ?: return
        if (behindLines++ >= MOST_LINES) return
        fun String.and(more: String) = if (isEmpty()) more else "$this\n$more"
        results[results.lastIndex] = if (behind == Behind.Message) last.copy(message = last.message.and(text.removePrefix("   "))) else last.copy(details = last.details.and(text))
        changed = true
    }

    private companion object {
        const val ESC = 27
        const val BELL = 7
        const val NEWLINE = 10
        const val RETURN = 13
        const val LONGEST = 4096
        const val MOST_LINES = 200

        // Passed and skipped ones where the build is set up to log them.
        val STATES = listOf(" FAILED" to TestState.Failed, " PASSED" to TestState.Passed, " SKIPPED" to TestState.Skipped)
        val parameters = Regex("""\([\w.$\[\], ]*\)$""")
        val target = Regex("""\[[A-Za-z][^\[\]]*]$""")
        val nativeName = Regex("""((?:[\w$]+\.)*[A-Z][\w$]*)\.(.+)""")
        val gradleCount = Regex("""^> (\S+) > (\d+) tests? comp(?:leted(?:, (\d+) failed)?(?:, (\d+) skipped)?)?""")
        val gradleClass = Regex("""> \S+ > Executing test ([\w$.]+)""")
        val mavenClass = Regex("""Tests run: (\d+), Failures: (\d+), Errors: (\d+), Skipped: (\d+), Time elapsed: .* in (\S+)$""")
        val dotnetTest = Regex("""  (Passed|Failed|Skipped) (.+) \[([^\[\]]*)]""")
        val dotnetOther = listOf("[xUnit.net", "  Standard ", "Results File:", "Test Run ", "Total tests:", "Attachments:")

        // `< 1 ms`, `701 ms`, `2 s`, `1 m 5 s`
        fun seconds(duration: String): Double {
            if (duration.startsWith("<")) return 0.0
            var sum = 0.0
            for ((number, unit) in duration.split(' ').chunked(2).filter { it.size == 2 }) sum += (number.toDoubleOrNull() ?: 0.0) * when (unit) {
                "ms" -> 0.001
                "m" -> 60.0
                "h" -> 3600.0
                else -> 1.0
            }
            return sum
        }
    }
}
