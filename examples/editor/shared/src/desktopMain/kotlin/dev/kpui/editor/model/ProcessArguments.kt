package dev.kpui.editor.model

import java.io.File

/**
 * What a program is started with, as `ProcessBuilder` has to be given it. On Linux and macOS each
 * argument arrives as it is. Windows hands a program one line, and Java puts quotation marks around
 * an argument with a space but leaves those inside it alone: `git commit --message=Say "hi"` would
 * lose them. They get the backslash that the programs' C library takes away again.
 */
internal object ProcessArguments {
    fun of(arguments: List<String>, isWindows: Boolean = File.separatorChar == '\\'): List<String> =
        if (isWindows) arguments.map(::quoted) else arguments

    // Java leaves what begins and ends with a quotation mark as it is, unless a backslash is before
    // the last one. So an argument with a mark in it that ends with a backslash is still not right.
    private fun quoted(argument: String): String {
        if ('"' !in argument) return argument
        val out = StringBuilder("\"")
        var backslashes = 0
        for (char in argument) {
            // Backslashes count only before a mark, where each stands for half of one.
            if (char == '"') repeat(backslashes + 1) { out.append('\\') }
            backslashes = if (char == '\\') backslashes + 1 else 0
            out.append(char)
        }
        repeat(backslashes) { out.append('\\') }
        return out.append('"').toString()
    }
}
