package dev.kpui.editor.model

/** A program or tests to start: what the tab is called ([name]), and the [command] for `sh` in [folder]. */
data class RunTarget(val name: String, val command: String, val folder: String)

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
        val command = when (file.substringAfterLast('.').lowercase()) {
            "kt", "java" -> gradle(path, folder, place) ?: maven(folder, file, place)
            "cs" -> dotnet(folder, place)
            "c", "cpp", "cc", "cxx" -> cmake(folder, file)
            "py" -> (above(folder) { fs.isFolder(PathText.child(it, ".venv/bin/python")) == false }?.let { quoted(PathText.child(it, ".venv/bin/python")) } ?: "python3") + " " + quoted(file) to folder
            else -> script(path, file) to folder
        } ?: if (place.kind == RunKind.Program) alone(file)?.let { it to folder } else null
        return command?.let { (line, where) -> RunTarget(title, line, where) }
    }

    private suspend fun gradle(path: String, folder: String, place: RunPlace): Pair<String, String>? {
        val module = above(folder) { has(it, "build.gradle.kts") || has(it, "build.gradle") } ?: return null
        val root = above(module) { has(it, "settings.gradle.kts") || has(it, "settings.gradle") } ?: module
        val build = read(PathText.child(module, "build.gradle.kts")) ?: read(PathText.child(module, "build.gradle")) ?: ""
        val project = module.removePrefix(root).trim('/').replace('/', ':').let { if (it.isEmpty()) ":" else ":$it:" }
        val gradle = above(root) { has(it, "gradlew") }?.let { if (it == root) "./gradlew" else quoted(PathText.child(it, "gradlew")) } ?: "gradle"
        // `src/desktopTest/kotlin/...`: the source set says which of a multiplatform module's tasks it is.
        val set = path.removePrefix(module).trimStart('/').split('/').let { parts -> if (parts.firstOrNull() == "src") parts.getOrNull(1) else null }
        val several = "multiplatform" in build
        val task = if (place.kind == RunKind.Program) {
            val own = "application" in build || "mainClass" in build
            when {
                own || !several -> "run"
                set != null && set.endsWith("Main") -> "${set.removeSuffix("Main")}Run -DmainClass=${quoted(jvmClass(PathText.name(path), place))}"
                else -> "run"
            }
        } else {
            val name = when {
                !several || set == null || set == "test" -> "test"
                set == "commonTest" -> jvmTarget.find(build)?.let { it.groupValues[1].ifEmpty { "jvm" } + "Test" } ?: "allTests"
                else -> set
            }
            // Tests that passed count as done until something changes; whoever presses Run wants them to run.
            val clean = if (name == "allTests") "" else "clean${name.replaceFirstChar { it.uppercase() }} $project"
            "$clean$name --tests ${quoted(testName(place))}"
        }
        return "$gradle $project$task" to root
    }

    private suspend fun maven(folder: String, file: String, place: RunPlace): Pair<String, String>? {
        val module = above(folder) { has(it, "pom.xml") } ?: return null
        val maven = above(module) { has(it, "mvnw") }?.let { if (it == module) "./mvnw" else quoted(PathText.child(it, "mvnw")) } ?: "mvn"
        val task = if (place.kind == RunKind.Program) {
            "-q compile exec:java -Dexec.mainClass=${quoted(jvmClass(file, place))}"
        } else {
            val classes = if (place.kind == RunKind.Test) place.classes else place.classes + place.name
            "test -Dtest=${quoted(classes.joinToString("$") + if (place.kind == RunKind.Test) "#${place.name}" else "")}"
        }
        return "$maven $task" to module
    }

    private suspend fun dotnet(folder: String, place: RunPlace): Pair<String, String>? {
        var project: String? = null
        val module = above(folder) { here -> names(here).firstOrNull { it.endsWith(".csproj") }?.also { project = it } != null } ?: return null
        val file = quoted(project ?: return null)
        if (place.kind == RunKind.Program) return "dotnet run --project $file" to module
        val name = (listOf(place.inPackage).filter { it.isNotEmpty() } + place.classes.joinToString("+").let { if (it.isEmpty()) emptyList() else listOf(it) }).joinToString(".")
        // `~` is "contains": a test with parameters has them behind its name.
        val filter = when {
            place.kind == RunKind.Test -> "$name.${place.name}"
            place.classes.isEmpty() -> listOf(place.inPackage, place.name).filter { it.isNotEmpty() }.joinToString(".") + "."
            else -> "$name+${place.name}."
        }
        return "dotnet test $file --filter ${quoted("FullyQualifiedName~$filter")}" to module
    }

    private suspend fun cmake(folder: String, file: String): Pair<String, String>? {
        val module = above(folder) { has(it, "CMakeLists.txt") } ?: return null
        val lists = read(PathText.child(module, "CMakeLists.txt")) ?: return null
        val target = executable.findAll(lists).firstOrNull { made ->
            made.groupValues[2].split(Regex("""\s+""")).any { it.trim('"').substringAfterLast('/') == file }
        }?.groupValues?.get(1) ?: return null
        // A file further down belongs to a CMakeLists.txt that the one on top adds.
        val top = above(module) { here -> read(PathText.child(here, "CMakeLists.txt"))?.let { projectCall.containsMatchIn(it) } == true } ?: module
        val within = module.removePrefix(top).trim('/').let { if (it.isEmpty()) "" else "$it/" }
        return "cmake -S . -B build && cmake --build build --target ${quoted(target)} && ${quoted("./build/$within$target")}" to top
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

    private fun testName(place: RunPlace): String {
        val classes = if (place.kind == RunKind.TestClass) place.classes + place.name else place.classes
        val name = classes.joinToString("$") + if (place.kind == RunKind.Test) ".${place.name}" else ""
        return if (place.inPackage.isEmpty()) name else "${place.inPackage}.$name"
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
        private val executable = Regex("""add_executable\s*\(\s*(\w[\w.+-]*)\s+([^)]*)\)""", RegexOption.IGNORE_CASE)
        private val projectCall = Regex("""^\s*project\s*\(""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))

        /** [text] as one word for a shell; as it is where nothing in it means anything there. */
        fun quoted(text: String): String =
            if (text.isNotEmpty() && text.all { it.isLetterOrDigit() && it.code < 128 || it in "_./:+=@%-," }) text else "'" + text.replace("'", "'\\''") + "'"
    }
}
