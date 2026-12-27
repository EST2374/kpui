package dev.kpui.editor.model.debug

import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.RunPlaces
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokens

/** Where a program can be told to stop: in which files, and at which of their lines. */
object Breakpoints {
    /** Whether a debugger can stop in the file called [name]. */
    fun areIn(name: String): Boolean = isJvm(name) || NodeDebugger.takes(name) || DebugKind.entries.any { it.adapter?.takes(name) == true }

    private fun isJvm(name: String): Boolean = name.endsWith(".kt") || name.endsWith(".java")

    /** The file at [path] with the text [rope], as the program knows it. */
    fun fileOf(path: String, rope: Rope): DebugFile {
        val name = PathText.name(path)
        return if (isJvm(name)) DebugFile(name, RunPlaces.packageOf(rope)) else DebugFile(name, "", path)
    }

    /**
     * The line of the file called [name] that is meant with [line]: the first from there on that
     * does something. A comment, an import or the head of a function has no code in the program,
     * so nothing would ever stop there. `null` where there is none near.
     */
    fun lineFor(name: String, rope: Rope, lines: Highlighter, line: Int): Int? {
        val tokens = Tokens()
        for (at in line until minOf(rope.lineCount, line + NEAR)) {
            val text = lines.tokens(at, tokens)
            var first = -1
            var last = -1
            for (i in 0 until tokens.count) if (tokens.kind(i) != TokenKind.Whitespace && tokens.kind(i) != TokenKind.Comment) {
                if (first < 0) first = tokens.start(i)
                last = tokens.end(i)
            }
            if (first < 0) continue
            // Imports and heads are run like any line there; a debugger moves on by itself from the others.
            if (!isJvm(name)) return at
            val code = text.substring(first, last)
            if (NO_CODE.containsMatchIn(code)) continue
            // What is behind the head on the same line runs: `fun x() = 1`, `fun x() { y() }`.
            if (code.endsWith("{") && (HEAD.containsMatchIn(code) || METHOD.matches(code))) continue
            return at
        }
        return null
    }

    private const val NEAR = 30

    private val NO_CODE = Regex("""^(?:package|import)\b|^@[\w.:]+(?:\([^()]*\))?$""")
    private const val MODIFIERS = """^(?:@[\w.]+(?:\([^)]*\))?\s+|\w+\s+)*?"""
    private val HEAD = Regex("""$MODIFIERS(?:fun|class|interface|object|enum|record)\b""")

    // Java's: a type, a name and parentheses, which a call or an `if` with a block does not have.
    private val METHOD = Regex("""(?:(?:public|private|protected|static|final|abstract|synchronized|native|default|<[^>]+>|@\w+)\s+)*(?!(?:else|new|return|throw|do|try|case)\b)[\w.<>\[\],?]+\s+\w+\s*\([^()]*\)\s*(?:throws\s+[\w.,\s]+)?\{""")
}

/** How a program can be debugged, by what runs it. */
enum class DebugKind(internal val adapter: DebugAdapter? = null) {
    Jvm,
    Python(DebugAdapter.Python),
    Native(DebugAdapter.native(DebugCommands.PORT)),
    Node;

    /**
     * Looks for the program that waits at [port] and gives what debugs it, or `null` while there
     * is none. [isOwn] says whether a path is the project's own code.
     */
    suspend fun connect(links: ByteLinks, port: Int, isOwn: (path: String) -> Boolean): Debugger? = when (this) {
        Jvm -> links.connect(port)?.let { JvmDebugger(it) }
        Python -> links.connect(port)?.let { AdapterDebugger(FramedLink(it), DebugAdapter.Python, isOwn) }
        // Not looked for first: `gdbserver` takes whoever comes for the debugger, and gdb waits by itself.
        Native -> links.start(listOf("gdb", "-q", "-i", "dap"))?.let { AdapterDebugger(it, DebugAdapter.native(port), isOwn) }
        Node -> WebSocketLink.toNode(links, port)?.let { NodeDebugger(it, isOwn) }
    }
}

/** A [command] that starts a program so that it waits for a debugger of its [kind]. */
data class DebugStart(val command: String, val kind: DebugKind)

/** How a program is started so that it waits for a debugger. */
object DebugCommands {
    /** Where it waits: what Gradle's `--debug-jvm` and Maven's tests take. */
    const val PORT = 5005

    /** What one gives `java` so that the program runs at once and lets a debugger in at [port] at any time. */
    fun optionFor(port: Int): String = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=127.0.0.1:$port"

    private const val AGENT = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:$PORT"

    /**
     * [command], which starts a program or tests as [dev.kpui.editor.model.RunCommands] puts it
     * together or a user has changed it, as one that waits for a debugger; `null` where nobody
     * knows how.
     */
    fun of(command: String): DebugStart? {
        val words = command.trim().split(' ').filter { it.isNotEmpty() }
        val program = words.firstOrNull { '=' !in it }?.trim('\'')?.substringAfterLast('/') ?: return null
        val last = command.lastIndexOf(" && ") + 4
        return when {
            PYTHON.matches(program) -> python(command, words)?.let { DebugStart(it, DebugKind.Python) }
            program == "node" -> DebugStart(command.replaceFirst(NODE, "$0 --inspect-brk=127.0.0.1:$PORT"), DebugKind.Node)
            // What was built is started last, by itself.
            (program == "cmake" || C_ALONE in command) && last > 4 -> DebugStart(
                needs("command -v gdb && command -v gdbserver", "Debugging C and C++ takes gdb (14 or newer) and gdbserver. Your distribution has them as packages.") +
                    // Without it CMake leaves out where each line went.
                    command.substring(0, last).replaceFirst("cmake -S . -B build ", "cmake -S . -B build -DCMAKE_BUILD_TYPE=Debug ") +
                    "gdbserver --once 127.0.0.1:$PORT " + command.substring(last),
                DebugKind.Native,
            )
            else -> jvm(command, words, program)?.let { DebugStart(it, DebugKind.Jvm) }
        }
    }

    // Says what is missing, where one looks when nothing starts, instead of an error that names a module.
    private fun needs(test: String, what: String) = "{ $test; } > /dev/null 2>&1 || { echo \"$what\"; exit 1; }; "

    private fun python(command: String, words: List<String>): String? {
        val at = words.indexOfFirst { '=' !in it }
        val python = words.subList(0, at + 1).joinToString(" ")
        // Python's own options come before the module, the program and what it is given behind it.
        var from = at + 1
        while (from < words.size && words[from].startsWith("-") && words[from] != "-m") from += if (words[from] in WITH_VALUE) 2 else 1
        if (from >= words.size || words.subList(at + 1, from).any { it == "-c" }) return null
        val options = words.subList(at + 1, from).joinToString("") { " $it" }
        // As it was written: there may be quotes with spaces in it.
        val program = command.trim().split(Regex(" +"), limit = from + 1).last()
        return needs("$python -c 'import debugpy'", "Debugging Python takes debugpy. Install it with: ${words[at].replace("\"", "\\\"")} -m pip install debugpy") +
            "$python -Xfrozen_modules=off$options -m debugpy --listen 127.0.0.1:$PORT --wait-for-client $program"
    }

    private fun jvm(command: String, words: List<String>, program: String): String? {
        return when {
            program == "gradlew" || program == "gradle" -> if (words.any { NATIVE.containsMatchIn(it) }) null else "$command --debug-jvm"
            program == "mvnw" || program == "mvn" ->
                // Tests have a JVM of their own; `exec:java` runs in Maven's.
                if ("exec:java" in command) "MAVEN_OPTS=\"\$MAVEN_OPTS $AGENT\" $command" else "$command -Dmaven.surefire.debug"
            program == "java" -> alone(command, words)
            // Compiled to a folder that goes afterwards, and then run.
            JAR in command -> command.replace(JAR, "java $AGENT ${JAR.removePrefix("java ")}")
            else -> null
        }
    }

    // `java File.java` compiles in memory and leaves the variables' names out.
    private fun alone(command: String, words: List<String>): String? {
        val at = words.indexOfFirst { it.trim('\'').endsWith(".java") }
        if (at < 0) return command.replaceFirst("java ", "java $AGENT ")
        val file = words[at]
        val options = words.subList(1, at).joinToString("") { "$it " }
        val arguments = words.drop(at + 1).joinToString("") { " $it" }
        val name = file.trim('\'').substringAfterLast('/').removeSuffix(".java")
        return "out=\$(mktemp -d); trap 'rm -rf \"\$out\"' EXIT; javac -g -d \"\$out\" $file && java $AGENT $options-cp \"\$out\" \"\$(cd \"\$out\" && find . -name '$name.class' | sed 's|^\\./||; s|\\.class\$||; s|/|.|g')\"$arguments"
    }

    private val PYTHON = Regex("""python[\d.]*""")
    private val WITH_VALUE = setOf("-W", "-X")
    private val NODE = Regex("""(?<=^|/|\s)node(?=\s)""")

    // How RunCommands starts a file of C or C++ that belongs to no build.
    private const val C_ALONE = " && \"\$out/run\""

    private const val JAR = "java -jar \"\$out/run.jar\""

    // Tasks of a multiplatform module that run no JVM.
    private val NATIVE = Regex("""(?:^|:)(?:linux|macos|mingw|ios|watchos|tvos|js|wasm|androidNative)\w*(?:Test|Run)$|(?:^|:)allTests$""", RegexOption.IGNORE_CASE)
}
