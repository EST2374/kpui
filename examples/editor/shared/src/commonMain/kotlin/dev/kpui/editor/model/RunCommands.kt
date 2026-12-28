package dev.kpui.editor.model

/**
 * A program or tests to start: what the tab is called ([name]), and the [command] for `sh` in
 * [folder]. It was started from [file]; [tests] says how to read what became of the tests.
 * [made] is the command as the editor put it together, where the user has changed it since.
 */
data class RunTarget(
    val name: String,
    val command: String,
    val folder: String,
    val file: String = "",
    val tests: TestTask? = null,
    val made: String = command,
) {
    /** Whether [other] is the same thing to run, by whichever command. */
    fun isSame(other: RunTarget): Boolean = name == other.name && folder == other.folder && file == other.file

    /** The same with nothing but the tests in [results]: those that failed, once more. */
    fun only(results: List<TestResult>): RunTarget {
        val task = tests ?: return this
        val again = " (failed)"
        val command = task.command(results.map { TestName(it.className, it.method.ifEmpty { null }) }.distinct())
        return copy(name = name.removeSuffix(again) + again, command = command, made = command)
    }
}

/** What runs tests and writes down how they ended. */
enum class TestTool { Gradle, Maven, DotNet }

/** A test, or all of the class [className] (with its package, a class inside another one behind a `$`) when [test] is `null`. */
data class TestName(val className: String, val test: String? = null)

/** A task that runs tests: the command [base], to which the tests are added in the way of its [tool], and the folder it writes its [reports] to. */
data class TestTask(val tool: TestTool, val base: String, val reports: String) {
    /** The command that runs [only] these tests. */
    fun command(only: List<TestName>): String = when (tool) {
        // The task over all targets takes no filter.
        TestTool.Gradle -> if (base.endsWith("allTests")) base else base + only.joinToString("") { " --tests " + RunCommands.quoted(it.className + if (it.test == null) "" else ".${it.test}") }
        TestTool.Maven -> "$base -Dtest=" + RunCommands.quoted(only.joinToString(",") { it.className.substringAfterLast('.') + if (it.test == null) "" else "#${it.test}" })
        // `~` is "contains": a test with parameters has them behind its name.
        TestTool.DotNet -> "$base --filter " + RunCommands.quoted(only.joinToString("|") {
            val name = "FullyQualifiedName~" + it.className.replace('$', '+')
            // All of a class are its own and those of the classes in it.
            if (it.test == null) "$name.|$name+" else "$name.${it.test}"
        })
    }
}

/**
 * The command that starts a [RunPlace], as one would type it: with the build tool that the file
 * belongs to (Gradle, Maven, `dotnet`, CMake), or, for a file on its own, with the language's
 * compiler or interpreter. The editor does not know build files; it looks for the few words
 * that say which task it is, and what the tool answers shows in the terminal.
 */
class RunCommands(private val fs: ProjectFs) {
    /** How to start [place] of the file at [path], or `null` for a test of a file that belongs to no build. */
    suspend fun of(path: String, place: RunPlace): RunTarget? {
        val folder = PathText.parent(path) ?: return null
        val file = PathText.name(path)
        val title = when (place.kind) {
            RunKind.Program -> file
            RunKind.TestClass -> place.name
            RunKind.Test -> (place.classes.takeLast(1) + place.name).joinToString(".")
        }
        val start = when (file.substringAfterLast('.').lowercase()) {
            "kt", "java" -> gradle(path, folder, place) ?: maven(folder, file, place)
            "cs" -> dotnet(folder, place)
            "c", "cpp", "cc", "cxx" -> cmake(folder, file)
            "py" -> ((above(folder) { fs.isFolder(PathText.child(it, ".venv/bin/python")) == false }?.let { quoted(PathText.child(it, ".venv/bin/python")) } ?: "python3") + " " + quoted(file)).let { Start(it, folder) }
            // From where its package is, which its paths are relative to. TypeScript runs as it is from Node 22.18 on.
            "js", "mjs", "cjs", "ts", "mts", "cts" -> (above(folder) { has(it, "package.json") } ?: folder).let { from ->
                Start("node " + quoted(path.removePrefix(from).trimStart('/')), from)
            }
            else -> Start(script(path, file), folder)
        } ?: if (place.kind == RunKind.Program) alone(file)?.let { Start(it, folder) } else null
        return start?.let { RunTarget(title, it.command, it.folder, path, it.tests) }
    }

    private class Start(val command: String, val folder: String, val tests: TestTask? = null)

    private fun tests(tool: TestTool, base: String, reports: String, folder: String, place: RunPlace): Start =
        TestTask(tool, base, reports).let { Start(it.command(listOf(testName(place))), folder, it) }

    private suspend fun gradle(path: String, folder: String, place: RunPlace): Start? {
        val module = above(folder) { has(it, "build.gradle.kts") || has(it, "build.gradle") } ?: return null
        val root = above(module) { has(it, "settings.gradle.kts") || has(it, "settings.gradle") } ?: module
        val build = read(PathText.child(module, "build.gradle.kts")) ?: read(PathText.child(module, "build.gradle")) ?: ""
        val project = module.removePrefix(root).trim('/').replace('/', ':').let { if (it.isEmpty()) ":" else ":$it:" }
        val gradle = above(root) { has(it, "gradlew") }?.let { if (it == root) "./gradlew" else quoted(PathText.child(it, "gradlew")) } ?: "gradle"
        // `src/desktopTest/kotlin/...`: the source set says which of a multiplatform module's tasks it is.
        val set = path.removePrefix(module).trimStart('/').split('/').let { parts -> if (parts.firstOrNull() == "src") parts.getOrNull(1) else null }
        val several = "multiplatform" in build
        if (place.kind == RunKind.Program) {
            val own = "application" in build || "mainClass" in build
            val task = when {
                own || !several -> "run"
                set != null && set.endsWith("Main") -> "${set.removeSuffix("Main")}Run -DmainClass=${quoted(jvmClass(PathText.name(path), place))}"
                else -> "run"
            }
            return Start("$gradle $project$task", root)
        }
        val name = when {
            !several || set == null || set == "test" -> "test"
            set == "commonTest" -> jvmTarget.find(build)?.let { it.groupValues[1].ifEmpty { "jvm" } + "Test" } ?: hostTarget.find(build)?.let { it.value + "Test" } ?: "allTests"
            else -> set
        }
        val results = PathText.child(module, "build/test-results")
        if (name == "allTests") return tests(TestTool.Gradle, "$gradle $project$name", results, root, place)
        // Tests that passed count as done until something changes; whoever presses Run wants them to run.
        val clean = "clean${name.replaceFirstChar { it.uppercase() }}"
        return tests(TestTool.Gradle, "$gradle $project$clean $project$name", PathText.child(results, name), root, place)
    }

    private suspend fun maven(folder: String, file: String, place: RunPlace): Start? {
        val module = above(folder) { has(it, "pom.xml") } ?: return null
        val maven = above(module) { has(it, "mvnw") }?.let { if (it == module) "./mvnw" else quoted(PathText.child(it, "mvnw")) } ?: "mvn"
        if (place.kind == RunKind.Program) return Start("$maven -q compile exec:java -Dexec.mainClass=${quoted(jvmClass(file, place))}", module)
        return tests(TestTool.Maven, "$maven test", PathText.child(module, "target/surefire-reports"), module, place)
    }

    private suspend fun dotnet(folder: String, place: RunPlace): Start? {
        var project: String? = null
        val module = above(folder) { here -> names(here).firstOrNull { it.endsWith(".csproj") }?.also { project = it } != null } ?: return null
        val file = quoted(project ?: return null)
        if (place.kind == RunKind.Program) return Start("dotnet run --project $file", module)
        // `obj` is where a project's leftovers go, and no repository takes it. By itself the console
        // hears only of tests that failed, and nothing would move while the others run.
        val base = "dotnet test $file --logger 'trx;LogFileName=tests.trx' --logger 'console;verbosity=normal' --results-directory obj/kpui-editor"
        return tests(TestTool.DotNet, base, PathText.child(module, "obj/kpui-editor"), module, place)
    }

    private suspend fun cmake(folder: String, file: String): Start? {
        val module = above(folder) { has(it, "CMakeLists.txt") } ?: return null
        val lists = read(PathText.child(module, "CMakeLists.txt")) ?: return null
        val target = executable.findAll(lists).firstOrNull { made ->
            made.groupValues[2].split(Regex("""\s+""")).any { it.trim('"').substringAfterLast('/') == file }
        }?.groupValues?.get(1) ?: return null
        // A file further down belongs to a CMakeLists.txt that the one on top adds.
        val top = above(module) { here -> read(PathText.child(here, "CMakeLists.txt"))?.let { projectCall.containsMatchIn(it) } == true } ?: module
        val within = module.removePrefix(top).trim('/').let { if (it.isEmpty()) "" else "$it/" }
        return Start("cmake -S . -B build && cmake --build build --target ${quoted(target)} && ${quoted("./build/$within$target")}", top)
    }

    // A script says in its first line what runs it, whether or not it may be executed itself.
    private suspend fun script(path: String, file: String): String {
        val first = read(path)?.lineSequence()?.firstOrNull().orEmpty().trim()
        val interpreter = if (first.startsWith("#!")) first.substring(2).trim() else file.substringAfterLast('.')
        return "$interpreter ${quoted(file)}"
    }

    // A file without a build: compiled to a folder that is gone afterwards.
    private fun alone(file: String): String? {
        val name = quoted(file)
        return when (file.substringAfterLast('.').lowercase()) {
            "java" -> "java $name"
            "kt" -> compiled("kotlinc $name -include-runtime -d \"\$out/run.jar\"", "java -jar \"\$out/run.jar\"")
            "c" -> compiled("cc -Wall -g $name -o \"\$out/run\" -lm", "\"\$out/run\"")
            "cpp", "cc", "cxx" -> compiled("c++ -std=c++20 -Wall -g $name -o \"\$out/run\"", "\"\$out/run\"")
            else -> null
        }
    }

    private fun compiled(compile: String, run: String) = "out=\$(mktemp -d); trap 'rm -rf \"\$out\"' EXIT; $compile && $run"

    // The class that Kotlin makes of a file's functions, or the one that has the `main`.
    private fun jvmClass(file: String, place: RunPlace): String {
        val name = if (place.classes.isNotEmpty()) place.classes.joinToString("$") else {
            val bare = file.substringBeforeLast('.').replace('-', '_').replace('.', '_')
            if (file.endsWith(".kt")) bare.replaceFirstChar { it.uppercase() } + "Kt" else bare
        }
        return if (place.inPackage.isEmpty()) name else "${place.inPackage}.$name"
    }

    private fun testName(place: RunPlace): TestName {
        val inClass = place.kind == RunKind.TestClass
        val name = (if (inClass) place.classes + place.name else place.classes).joinToString("$")
        return TestName(if (place.inPackage.isEmpty()) name else "${place.inPackage}.$name", if (inClass) null else place.name)
    }

    // The first folder from [folder] upwards that [test] says yes to.
    private suspend fun above(folder: String, test: suspend (String) -> Boolean): String? {
        var here: String? = folder
        while (here != null) {
            if (test(here)) return here
            here = PathText.parent(here)
        }
        return null
    }

    private val listed = HashMap<String, List<String>>()

    private suspend fun names(folder: String): List<String> = listed.getOrPut(folder) {
        try {
            fs.list(folder).map { it.name }
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            // A folder above that is not ours to read has no build file for us either.
            emptyList()
        }
    }

    private suspend fun has(folder: String, name: String): Boolean = name in names(folder)

    private suspend fun read(path: String): String? {
        if (!has(PathText.parent(path) ?: return null, PathText.name(path))) return null
        return try {
            fs.read(path)
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            null
        }
    }

    companion object {
        private val jvmTarget = Regex("""\bjvm\s*(?:\(\s*"(\w+)"\s*\)|\(\s*\)|\{)""")
        private val hostTarget = Regex("""\b(?:linuxX64|macosArm64|macosX64|mingwX64)\b""")
        private val executable = Regex("""add_executable\s*\(\s*(\w[\w.+-]*)\s+([^)]*)\)""", RegexOption.IGNORE_CASE)
        private val projectCall = Regex("""^\s*project\s*\(""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

        /** [text] as one word for a shell; as it is where nothing in it means anything there. */
        fun quoted(text: String): String =
            if (text.isNotEmpty() && text.all { it.isLetterOrDigit() && it.code < 128 || it in "_./:+=@%-," }) text else "'" + text.replace("'", "'\\''") + "'"
    }
}
