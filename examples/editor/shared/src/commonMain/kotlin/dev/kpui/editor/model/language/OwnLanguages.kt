package dev.kpui.editor.model.language

import dev.kpui.editor.model.PathText
import dev.kpui.editor.model.ProjectFs
import kotlin.coroutines.cancellation.CancellationException

/**
 * The languages a user described in files ([LanguageFile]): those of the project, one file each in
 * its folder `.kpui-editor/languages`, so that they come along with the project to everyone who
 * opens it, and those the user keeps for every project. Where both describe the same files, the
 * project's count.
 */
object OwnLanguages {
    /** The project's folder for what the editor keeps there. */
    const val FOLDER = ".kpui-editor"

    /** The folder in it with a file for each language. */
    const val LANGUAGES = "languages"

    /** The name the user's languages for every project are kept under in an [dev.kpui.editor.model.EditorStore]: one file with a list of them. */
    const val STORE = "languages.json"

    /** The path of the project's folder of languages below [root], as it is written out for the user. */
    const val SHOWN = "$FOLDER/$LANGUAGES"

    /** What is wrong in the file called [file], in a sentence. */
    data class Problem(val file: String, val text: String)

    /**
     * What was read: the [languages] in the order they count, what their files say wrongly, and
     * the project's [files] by their paths, each with the languages it gave.
     */
    class Found(val languages: List<LanguageDescription>, val problems: List<Problem>, val files: Map<String, List<LanguageDescription>> = emptyMap()) {
        /** The file of the project that describes the language for files ending in [ending], or `null`. */
        fun fileFor(ending: String): String? = files.entries.firstOrNull { (_, described) -> described.any { ending in it.endings } }?.key

        /** The problems as one text for a note, at most [most] of them written out. */
        fun told(most: Int = 3): String? {
            if (problems.isEmpty()) return null
            val shown = problems.take(most).joinToString(" ") { "${it.file}: ${it.text}" }
            return if (problems.size > most) "$shown And ${problems.size - most} more." else shown
        }
    }

    /**
     * Reads the languages of the project at [root] and, from [user], those kept for every
     * project (the text under [STORE], or `null`). A folder that is not there gives none.
     */
    suspend fun read(fs: ProjectFs, root: String, user: String? = null): Found {
        val languages = ArrayList<LanguageDescription>()
        val problems = ArrayList<Problem>()
        val files = LinkedHashMap<String, List<LanguageDescription>>()
        for (file in files(fs, root)) {
            val text = try {
                fs.read(file)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                problems += Problem(PathText.name(file), "It cannot be read.")
                files[file] = emptyList()
                continue
            }
            val read = LanguageFile.read(text, PathText.name(file))
            files[file] = read.languages
            take(read, PathText.name(file), languages, problems)
        }
        if (!user.isNullOrBlank()) take(LanguageFile.read(user, "My languages"), "Your own languages", languages, problems)
        return Found(languages, problems, files)
    }

    private fun take(read: LanguageFile.Read, file: String, languages: MutableList<LanguageDescription>, problems: MutableList<Problem>) {
        for (problem in read.problems) problems += Problem(file, problem)
        for (language in read.languages) {
            // The first one that claims files has them: the user should know of the other.
            val taken = languages.firstOrNull { it.endings.any { ending -> ending in language.endings } || it.fileNames.any { name -> name in language.fileNames } }
            if (taken != null) problems += Problem(file, "${taken.name} reads some of ${language.name}'s files already.")
            languages += language
        }
    }

    /**
     * The files of the languages of the project at [root], by name. Found by listing, for a
     * path cannot be put together everywhere: Android's documents are addresses.
     */
    suspend fun files(fs: ProjectFs, root: String): List<String> = try {
        val folder = fs.list(root).firstOrNull { it.isDirectory && it.name == FOLDER }
        val languages = folder?.let { fs.list(it.path).firstOrNull { each -> each.isDirectory && each.name == LANGUAGES } }
        languages?.let { fs.list(it.path) }.orEmpty().filter { !it.isDirectory && it.name.endsWith(LanguageFile.ENDING, ignoreCase = true) }.sortedBy { it.name.lowercase() }.map { it.path }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        emptyList()
    }

    /** Whether the file at [path] of the project at [root] describes a language, where paths can be read: saving it changes how files are coloured. */
    fun isOne(root: String, path: String): Boolean {
        if (!path.endsWith(LanguageFile.ENDING, ignoreCase = true)) return false
        val folder = PathText.parent(path) ?: return false
        return PathText.name(folder) == LANGUAGES && PathText.parent(folder)?.let { PathText.name(it) == FOLDER && PathText.parent(it)?.trimEnd('/', '\\') == root.trimEnd('/', '\\') } == true
    }
}
