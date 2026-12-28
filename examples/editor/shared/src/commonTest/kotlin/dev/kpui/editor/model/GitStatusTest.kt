package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class GitStatusTest {
    private val hashes = "100644 100644 100644 78981922613b2afb6025042ff6bd878ac1994e85 78981922613b2afb6025042ff6bd878ac1994e85"
    private val printed = listOf(
        "# branch.oid 0b2e38c4dfe6060978eaf65908cd8d7db2425bc2", "# branch.head feat/git",
        "1 .M N... $hashes app/src/Main File.kt", "1 A. N... $hashes app/New.kt", "1 M. N... $hashes other/Else.kt",
        "2 R. N... $hashes R97 app/Now.kt", "app/Was.kt",
        "u UU N... 100644 $hashes 78981922613b2afb6025042ff6bd878ac1994e85 app/Both.kt",
        "? app/notes/", "? app/todo.txt", "",
    ).joinToString("\u0000")

    @Test
    fun readsWhatChangedInTheProjectsFolder() {
        val status = GitStatus.parse(printed, "/work/app", "app/", "/work/.git")!!
        assertEquals("feat/git", status.branch)
        assertEquals("0b2e38c4dfe6060978eaf65908cd8d7db2425bc2", status.commit)
        assertEquals(
            mapOf(
                "/work/app/src/Main File.kt" to GitChange.Modified, "/work/app/New.kt" to GitChange.Added,
                "/work/app/Now.kt" to GitChange.Modified, "/work/app/Both.kt" to GitChange.Conflicted,
                "/work/app/notes" to GitChange.Untracked, "/work/app/todo.txt" to GitChange.Untracked,
            ),
            status.changes,
        )
        assertEquals(mapOf("/work/app/Now.kt" to "app/Was.kt"), status.renamedFrom)
        assertEquals(GitChange.Untracked, status.of("/work/app/notes/deep/One.md"), "what is in a new folder is new")
        assertNull(status.of("/work/app/src"))
        assertNull(status.of("/work/app/src/Other.kt"))
    }

    @Test
    fun aProjectThatIsNewToTheRepositoryAroundItHasNoStatus() {
        val around = "# branch.oid (initial)\u0000# branch.head main\u0000? app/\u0000"
        assertNull(GitStatus.parse(around, "/home/me/app", "app/", "/home/me/.git"))
        val status = GitStatus.parse(around, "/home/me", "", "/home/me/.git")!!
        assertNull(status.commit)
        assertEquals(GitChange.Untracked, status.of("/home/me/app/Main.kt"))
    }

    @Test
    fun aCommitWithoutABranchIsNamedByItsStart() {
        val status = GitStatus.parse("# branch.oid 0b2e38c4dfe6060978eaf65908cd8d7db2425bc2\u0000# branch.head (detached)\u0000", "/a", "", "/a/.git")!!
        assertEquals("0b2e38c4", status.branch)
    }

    @Test
    fun knowsWhatIsGoneAndWhatIsNotPushed() {
        val status = GitStatus.parse(
            listOf(
                "# branch.oid 0b2e38c4dfe6060978eaf65908cd8d7db2425bc2", "# branch.head main", "# branch.upstream origin/main", "# branch.ab +2 -1",
                "1 .D N... $hashes Gone.kt", "1 D. N... $hashes Removed.kt", "1 AD N... $hashes Never.kt", "",
            ).joinToString("\u0000"), "/a", "", "/a/.git",
        )!!
        assertEquals(setOf("/a/Gone.kt", "/a/Removed.kt", "/a/Never.kt"), status.changes.filterValues { it == GitChange.Deleted }.keys)
        assertEquals(Triple("origin/main", 2, 1), Triple(status.upstream, status.ahead, status.behind))
        // The branch it was pushed to is not there any more: no counts.
        val gone = GitStatus.parse("# branch.oid 0b2e\u0000# branch.head x\u0000# branch.upstream origin/x\u0000", "/a", "", "/a/.git")!!
        assertEquals(Triple("origin/x", 0, 0), Triple(gone.upstream, gone.ahead, gone.behind))
    }

    @Test
    fun anAnswerThatWasCutOffGivesTheFilesBeforeThat() = runTest {
        for ((printed, files) in listOf(
            "M\u0000a.kt\u0000A" to listOf(GitCommitFile("/a/a.kt", GitChange.Modified)),
            "M\u0000a.kt\u0000R100\u0000b.kt" to listOf(GitCommitFile("/a/a.kt", GitChange.Modified)),
            "D" to emptyList(),
        )) {
            val git = GitProgram(remove = {}) { GitAnswer(true, printed) }
            assertEquals(files, git.changes("/a", GitCommit("0b2e")), printed)
        }
    }
}
