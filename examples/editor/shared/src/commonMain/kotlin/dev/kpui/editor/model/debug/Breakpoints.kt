package dev.kpui.editor.model.debug

import dev.kpui.editor.model.Highlighter
import dev.kpui.editor.model.Rope
import dev.kpui.editor.model.RunPlaces
import dev.kpui.editor.model.TokenKind
import dev.kpui.editor.model.Tokens

/** Where a program can be told to stop: in which files, and at which of their lines. */
object Breakpoints {
    /** Whether a debugger can stop in the file called [name]. */
    fun areIn(name: String): Boolean = name.endsWith(".kt") || name.endsWith(".java")

    /** The file called [name] with the text [rope], as the program knows it. */
    fun fileOf(name: String, rope: Rope): DebugFile = DebugFile(name, RunPlaces.packageOf(rope))

    /**
     * The line that is meant with [line]: the first from there on that does something. A comment,
     * an import or the head of a function has no code in the program, so nothing would ever stop
     * there. `null` where there is none near.
     */
    fun lineFor(rope: Rope, lines: Highlighter, line: Int): Int? {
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

/** How a program is started so that it waits for a debugger. */
object DebugCommands {
    /** Where it waits: what Gradle's `--debug-jvm` and Maven's tests take. */
    const val PORT = 5005

    /** What one gives `java` so that the program runs at once and lets a debugger in at [port] at any time. */
    fun optionFor(port: Int): String = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=127.0.0.1:$port"

    private const val AGENT = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=127.0.0.1:$PORT"

    /**
     * [command], which starts a program or tests as [dev.kpui.editor.model.RunCommands] puts it
     * together or a user has changed it, as one that waits for a debugger; `null` where that is
     * nothing on a JVM, or nobody knows how.
     */
    fun of(command: String): String? {
        val words = command.trim().split(' ').filter { it.isNotEmpty() }
        val program = words.firstOrNull { '=' !in it }?.trim('\'')?.substringAfterLast('/') ?: return null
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

    private const val JAR = "java -jar \"\$out/run.jar\""

    // Tasks of a multiplatform module that run no JVM.
    private val NATIVE = Regex("""(?:^|:)(?:linux|macos|mingw|ios|watchos|tvos|js|wasm|androidNative)\w*(?:Test|Run)$|(?:^|:)allTests$""", RegexOption.IGNORE_CASE)
}
