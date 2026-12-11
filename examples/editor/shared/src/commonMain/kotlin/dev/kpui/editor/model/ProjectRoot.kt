package dev.kpui.editor.model

/**
 * The folder to open as the project when the editor is given a file in [folder]: the nearest
 * folder at or above it with a Gradle settings file, else the nearest with a build file
 * (`build.gradle(.kts)`, `pom.xml`, `CMakeLists.txt`, `compile_commands.json`), else the nearest
 * with `.git`, else [folder] itself. [exists] says whether a path names a file or folder.
 *
 * Language servers import the project from the folder the editor opens: `kotlin-lsp` given
 * `src/main/kotlin` finds no build and knows no library, so a file must open its whole project.
 * Settings files win over build files because a module's `build.gradle.kts` sits below the
 * build's root, which is the folder the server has to import.
 */
fun projectRoot(folder: String, exists: (String) -> Boolean): String {
    for (markers in ROOT_MARKERS) {
        var current: String? = folder
        while (current != null) {
            val here = current
            if (markers.any { exists(child(here, it)) }) return here
            current = parentOf(here)
        }
    }
    return folder
}

// In the order they are looked for, each group all the way up before the next.
private val ROOT_MARKERS = listOf(
    listOf("settings.gradle.kts", "settings.gradle"),
    listOf("build.gradle.kts", "build.gradle", "pom.xml", "CMakeLists.txt", "compile_commands.json"),
    listOf(".git"),
)

private fun separatorOf(path: String): Char = if ('\\' in path && '/' !in path) '\\' else '/'

private fun child(folder: String, name: String): String {
    val separator = separatorOf(folder)
    return if (folder.endsWith(separator)) folder + name else "$folder$separator$name"
}

// null above the top: "/" on Unix, a drive such as "C:\" on Windows.
private fun parentOf(path: String): String? {
    val trimmed = path.trimEnd('/', '\\')
    val index = trimmed.lastIndexOfAny(charArrayOf('/', '\\'))
    if (index < 0 || trimmed.isEmpty()) return null
    return if (index == 0 || trimmed[index - 1] == ':') trimmed.substring(0, index + 1) else trimmed.substring(0, index)
}
