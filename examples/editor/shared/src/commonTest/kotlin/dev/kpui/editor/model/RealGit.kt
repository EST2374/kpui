package dev.kpui.editor.model

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Asks a real `git` through [fs] about a repository in the empty folder [root], whose commands
 * [shell] runs there; the same for the JVM's disk and the native one.
 */
internal suspend fun checkGit(fs: ProjectFs, root: String, shell: (String) -> Unit) {
    val git = assertNotNull(fs.git)
    assertNull(git.status(root), "no repository")
    // Nothing of the machine's settings: they may sign commits or name another first branch.
    fun run(command: String) = shell("export GIT_CONFIG_GLOBAL=/dev/null GIT_CONFIG_SYSTEM=/dev/null; $command")
    run("git init -q -b main && git config user.name T && git config user.email t@example.org && git config core.autocrlf false")
    val empty = assertNotNull(git.status(root))
    assertEquals("main" to null, empty.branch to empty.commit)
    fs.createFile("$root/app/Grüße 1.kt")
    fs.write("$root/app/Grüße 1.kt", "one\ntwo\n")
    fs.write("$root/app/Old.kt", "a\nb\nc\nd\ne\nf\n")
    assertEquals(GitChange.Untracked, git.status(root)!!.of("$root/app/Old.kt"))
    run("git add . && git commit -q -m first && git switch -q -c 'feat/x'")
    fs.write("$root/app/Grüße 1.kt", "one\n2\n")
    run("git mv app/Old.kt app/New.kt")
    fs.write("$root/app/New.kt", "a\nb\nc\nd\ne\nF\n")
    fs.createFile("$root/app/more/Loose.kt")

    // The project is a folder of the repository.
    val app = "$root/app"
    val status = assertNotNull(git.status(app))
    assertEquals("feat/x", status.branch)
    assertEquals(true, fs.isFolder(status.folder))
    assertEquals(mapOf("$app/Grüße 1.kt" to GitChange.Modified, "$app/New.kt" to GitChange.Modified, "$app/more" to GitChange.Untracked), status.changes)
    assertEquals("one\ntwo\n", git.committed("$app/Grüße 1.kt", status))
    assertEquals("a\nb\nc\nd\ne\nf\n", git.committed("$app/New.kt", status), "under the name it had")
    assertNull(git.committed("$app/more/Loose.kt", status))
    assertNull(git.committed("$app/Gone.kt", status))
}
