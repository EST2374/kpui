package dev.kpui.editor.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** How a test ended. */
enum class TestState { Passed, Failed, Skipped }

/**
 * What became of one test: the class it is in ([className] with its package, a class inside
 * another one behind a `$`), its [name] with the arguments of this run of it if it has any, and
 * the [method] alone, empty where the tool does not say it. A failed one has the exception's [message] and in [details] what the tool
 * says about it, usually the stack trace.
 */
data class TestResult(
    val className: String,
    val name: String,
    val method: String,
    val state: TestState,
    val seconds: Double = 0.0,
    val message: String = "",
    val details: String = "",
) {
    /** The class without its package. */
    val simpleClass: String get() = className.substringAfterLast('.')

    /**
     * What to show of a failure, line by line: the message, then the calls that led to it
     * without those of the test library, the build tool and the runtime, which say nothing
     * about the code under test.
     */
    fun report(): List<String> {
        val said = if (message.isEmpty() || message in details) emptyList() else message.trim().lines()
        return (said + details.trim('\n', '\r').lines()).map { it.trimEnd().replace("\t", "    ") }.filterNot { line ->
            val call = line.trimStart()
            call.startsWith("at ") && foreign.any { call.startsWith(it, 3) } || moreCalls.matches(call)
        }.dropLastWhile { it.isEmpty() }
    }

    private companion object {
        val foreign = listOf(
            "java.", "javax.", "jdk.", "sun.", "org.junit.", "junit.", "org.testng.", "org.gradle.", "org.apache.maven.",
            "worker.org.gradle.", "kotlin.", "kotlinx.coroutines.", "app//org.junit.", "app//kotlin.", "app//junit.",
            "System.", "Xunit.", "NUnit.", "Microsoft.",
        )
        val moreCalls = Regex("""\.\.\. \d+ (?:more|common frames omitted)""")
    }
}

/**
 * Reads the files in which the build tools write down how each test ended: JUnit's XML, which
 * Gradle and Maven write, and the `trx` of `dotnet test`.
 *
 * The folder of a [task] keeps the files of earlier runs, and a run whose code does not compile
 * writes none. So [remember] looks at them before the start, and [read] leaves out what is still
 * the same afterwards: each file has the time in it, and a new one never equals the old one.
 */
class TestReports(private val fs: ProjectFs, private val task: TestTask) {
    private var before: Map<String, Int> = emptyMap()

    /** Notes what is there before the tests start. */
    suspend fun remember() {
        val found = HashMap<String, Int>()
        each { path, text -> found[path] = text.hashCode() }
        before = found
    }

    /**
     * How the tests ended. After a [success] Gradle's folder holds this run's only, since the
     * command empties it first; the files can be the old ones to the letter, from its build cache.
     */
    suspend fun read(success: Boolean): List<TestResult> {
        val out = ArrayList<TestResult>()
        val all = success && task.tool == TestTool.Gradle
        each { path, text -> if (all || before[path] != text.hashCode()) out += parse(path, text) }
        return out
    }

    private suspend fun each(action: suspend (path: String, text: String) -> Unit) {
        for (entry in list(task.reports)) {
            // With all targets of a module at once there is a folder for each.
            for (file in if (entry.isDirectory) list(entry.path) else listOf(entry)) {
                if (file.isDirectory || !(file.name.endsWith(".xml") || file.name.endsWith(".trx"))) continue
                val text = try {
                    fs.read(file.path)
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    continue
                }
                withContext(Dispatchers.Default) { action(file.path, text) }
            }
        }
    }

    private suspend fun list(folder: String): List<FsEntry> = try {
        fs.list(folder)
    } catch (failure: Exception) {
        if (failure is CancellationException) throw failure
        // Not there before the first run.
        emptyList()
    }

    companion object {
        /** The tests in [text], the file at [path]. */
        fun parse(path: String, text: String): List<TestResult> =
            if (path.endsWith(".trx")) trx(text) else junit(text, PathText.name(PathText.parent(path) ?: ""))

        // Kotlin's native and browser tests have the [task] before the class, and every
        // multiplatform test the target behind its name: `linuxX64Test.demo.ATest`, `adds[linuxX64]`.
        private fun junit(text: String, task: String): List<TestResult> {
            val out = ArrayList<TestResult>()
            val content = StringBuilder()
            var case: Map<String, String>? = null
            var state = TestState.Passed
            var message = ""
            var inside: String? = null
            Xml.scan(text, object : Xml.Handler {
                override val takesText: Boolean get() = inside != null

                override fun start(name: String, attributes: Map<String, String>) {
                    if (name == "testcase") {
                        case = attributes
                        state = TestState.Passed
                        message = ""
                        content.clear()
                    } else if (case != null && inside == null) when (name) {
                        "failure", "error" -> {
                            // Of several failures of one test the first is the cause.
                            if (state != TestState.Failed) message = attributes["message"].orEmpty()
                            state = TestState.Failed
                            if (content.isNotEmpty()) content.append('\n')
                            inside = name
                        }
                        "skipped" -> if (state == TestState.Passed) {
                            state = TestState.Skipped
                            message = attributes["message"].orEmpty()
                        }
                    }
                }

                override fun text(text: String) {
                    content.append(text)
                }

                override fun end(name: String) {
                    if (name == inside) inside = null
                    val done = case
                    if (name != "testcase" || done == null) return
                    case = null
                    val full = done["name"].orEmpty()
                    out += TestResult(
                        done["classname"].orEmpty().removePrefix("$task."), full, full, state,
                        done["time"]?.replace(",", "")?.toDoubleOrNull() ?: 0.0, message, content.toString(),
                    )
                }
            })
            val target = out.firstOrNull()?.let { targetName.find(it.name)?.value }?.takeIf { end -> out.all { it.name.endsWith(end) } }.orEmpty()
            return out.map { result ->
                val name = result.name.removeSuffix(target)
                // JUnit 5 writes a method with its parentheses, and behind them which run of it this is.
                val call = parameters.matchEntire(name)
                result.copy(name = call?.let { it.groupValues[1] + it.groupValues[2] } ?: name, method = methodOf(result, call?.groupValues?.get(1) ?: name))
            }
        }

        // Gradle writes only what a test shows: its `@DisplayName`, or `[2] Tea, 3` for one that runs
        // with several arguments. Where it failed, the method is the outermost call in its class.
        private fun methodOf(result: TestResult, name: String): String {
            if (name.all { it.isLetterOrDigit() || it == '_' } || "${result.className}.$name(" in result.details) return name
            val call = "at ${result.className}."
            val line = result.details.lineSequence().lastOrNull { call in it && '(' in it }
            return line?.substringAfter(call)?.substringBefore('(') ?: if (name.startsWith("[")) "" else name
        }

        private val targetName = Regex("""\[[A-Za-z][^\[\]]*]$""")
        private val parameters = Regex("""(.*\S)\([\w.$\[\], ]*\)(\[\d+])?""")

        private fun trx(text: String): List<TestResult> {
            class Run(val id: String, val name: String, val state: TestState, val seconds: Double, var message: String = "", var details: String = "")

            val runs = ArrayList<Run>()
            val methods = HashMap<String, Pair<String, String>>()
            val content = StringBuilder()
            var definition = ""
            var inside: String? = null
            Xml.scan(text, object : Xml.Handler {
                override val takesText: Boolean get() = inside != null

                override fun start(name: String, attributes: Map<String, String>) {
                    when (name) {
                        "UnitTestResult" -> runs += Run(
                            attributes["testId"].orEmpty(), attributes["testName"].orEmpty(),
                            when (attributes["outcome"]) {
                                "Passed" -> TestState.Passed
                                "NotExecuted", "Inconclusive" -> TestState.Skipped
                                else -> TestState.Failed
                            },
                            seconds(attributes["duration"].orEmpty()),
                        )
                        "Message", "StackTrace" -> {
                            inside = name
                            content.clear()
                        }
                        "UnitTest" -> definition = attributes["id"].orEmpty()
                        "TestMethod" -> methods[definition] = attributes["className"].orEmpty().substringBefore(',') to attributes["name"].orEmpty()
                    }
                }

                override fun text(text: String) {
                    content.append(text)
                }

                override fun end(name: String) {
                    if (name != inside) return
                    inside = null
                    val run = runs.lastOrNull() ?: return
                    if (name == "Message") run.message = content.toString() else run.details = content.toString()
                }
            })
            // They stand there in the order they happened to end, another one each time.
            return runs.sortedBy { it.name }.map { run ->
                val method = methods[run.id]
                val className = method?.first ?: run.name.substringBefore('(').substringBeforeLast('.', "")
                val name = run.name.removePrefix("$className.")
                TestResult(className.replace('+', '$'), name, (method?.second ?: name).substringBefore('(').substringAfterLast('.'), run.state, run.seconds, run.message, run.details)
            }
        }

        // 00:00:01.2345678
        private fun seconds(duration: String): Double =
            duration.split(':').fold(0.0) { sum, part -> sum * 60 + (part.toDoubleOrNull() ?: 0.0) }
    }
}

/** Reads the XML that tools write: elements, attributes and text; no namespaces, no own entities. */
internal object Xml {
    interface Handler {
        /** Whether [text] is wanted here: a report can hold megabytes of what the tests printed. */
        val takesText: Boolean
        fun start(name: String, attributes: Map<String, String>)
        fun text(text: String)
        fun end(name: String)
    }

    /** Goes through [xml] and tells [handler]; what comes behind something broken is left out. */
    fun scan(xml: String, handler: Handler) {
        var at = 0
        while (at < xml.length) {
            val open = xml.indexOf('<', at)
            if (open > at && handler.takesText) handler.text(decoded(xml.substring(at, open)))
            if (open < 0) return
            at = when {
                xml.startsWith("<![CDATA[", open) -> {
                    val end = xml.indexOf("]]>", open)
                    if (end < 0) return
                    if (handler.takesText) handler.text(xml.substring(open + 9, end))
                    end + 3
                }
                xml.startsWith("<!--", open) -> behind(xml, "-->", open)
                xml.startsWith("<?", open) || xml.startsWith("<!", open) -> behind(xml, ">", open)
                xml.startsWith("</", open) -> {
                    val end = xml.indexOf('>', open)
                    if (end < 0) return
                    handler.end(xml.substring(open + 2, end).trim())
                    end + 1
                }
                else -> element(xml, open, handler)
            }
        }
    }

    private fun behind(xml: String, mark: String, from: Int): Int = xml.indexOf(mark, from).let { if (it < 0) xml.length else it + mark.length }

    private fun element(xml: String, open: Int, handler: Handler): Int {
        var at = open + 1
        while (at < xml.length && !xml[at].isWhitespace() && xml[at] != '>' && xml[at] != '/') at++
        val name = xml.substring(open + 1, at)
        val attributes = LinkedHashMap<String, String>()
        while (at < xml.length) {
            val c = xml[at]
            if (c == '>') {
                handler.start(name, attributes)
                return at + 1
            }
            if (c == '/' && xml.startsWith("/>", at)) {
                handler.start(name, attributes)
                handler.end(name)
                return at + 2
            }
            if (c.isWhitespace() || c == '/') {
                at++
                continue
            }
            var named = at
            while (named < xml.length && !xml[named].isWhitespace() && xml[named] != '=' && xml[named] != '>') named++
            var equals = named
            while (equals < xml.length && xml[equals].isWhitespace()) equals++
            // A name without a value, as HTML has them.
            if (equals >= xml.length || xml[equals] != '=') {
                at = named
                continue
            }
            // A `>` may stand in a value as it is.
            var quote = equals + 1
            while (quote < xml.length && xml[quote].isWhitespace()) quote++
            if (quote >= xml.length || xml[quote] != '"' && xml[quote] != '\'') return xml.length
            val end = xml.indexOf(xml[quote], quote + 1)
            if (end < 0) return xml.length
            attributes[xml.substring(at, named)] = decoded(xml.substring(quote + 1, end))
            at = end + 1
        }
        return at
    }

    private fun decoded(text: String): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var at = 0
        while (at < text.length) {
            val end = if (text[at] == '&') (at + 1..minOf(at + LONGEST_NAME, text.length - 1)).firstOrNull { text[it] == ';' } ?: -1 else -1
            val character = if (end < 0) null else when (val name = text.substring(at + 1, end)) {
                "lt" -> "<"
                "gt" -> ">"
                "amp" -> "&"
                "quot" -> "\""
                "apos" -> "'"
                else -> when {
                    name.startsWith("#x") -> name.substring(2).toIntOrNull(16)
                    name.startsWith("#") -> name.substring(1).toIntOrNull()
                    else -> null
                }?.let { characters(it) }
            }
            if (character == null) {
                out.append(text[at++])
            } else {
                out.append(character)
                at = end + 1
            }
        }
        return out.toString()
    }

    // Of a character written as `&amp;` or `&#x1F600;`.
    private const val LONGEST_NAME = 12

    private fun characters(code: Int): String? = when (code) {
        in 0..0xFFFF -> code.toChar().toString()
        in 0x10000..0x10FFFF -> charArrayOf((0xD800 + ((code - 0x10000) shr 10)).toChar(), (0xDC00 + ((code - 0x10000) and 0x3FF)).toChar()).concatToString()
        else -> null
    }
}
