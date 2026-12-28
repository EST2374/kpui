package dev.kpui.editor.model

/**
 * Several commits of a log, the last one first, as if they were one: [Git.changes] and the texts
 * of its two sides then say what they changed together, from before the first of them to the last.
 * That needs each to be made on the next. Two that are not so say how the upper one differs from
 * the lower one. `null` for others, whose changes lie apart.
 */
fun List<GitCommit>.asOne(): GitCommit? = when {
    isEmpty() -> null
    size == 1 -> single()
    isOneLine -> GitCommit(first().id, listOf(last().parents.firstOrNull() ?: emptyTree(last().id)))
    size == 2 -> GitCommit(first().id, listOf(last().id))
    else -> null
}

/** Whether each of these commits, the last one first, was made on the next one. */
val List<GitCommit>.isOneLine: Boolean
    get() = (1..lastIndex).all { this[it - 1].parents.firstOrNull() == this[it].id }

// What is there before the first commit of all: a tree without a file, which Git knows by its name
// in every repository, a longer one where [id]s are SHA-256.
private fun emptyTree(id: String): String =
    if (id.length > 40) "6ef19b41225c5369f1c104d45d8d85efa9b057b53b14b4b9b939dd74decc5321" else "4b825dc642cb6eb9a060e54bf8d69288fbee4904"
