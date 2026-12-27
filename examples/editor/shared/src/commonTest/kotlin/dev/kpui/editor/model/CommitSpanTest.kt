package dev.kpui.editor.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Several commits that are looked at as one. */
class CommitSpanTest {
    private fun commit(id: String, vararg parents: String) = GitCommit(id, parents.toList(), subject = "Say $id")

    @Test
    fun commitsMadeOnEachOtherSayWhatTheyChangedTogether() {
        val line = listOf(commit("d", "c"), commit("c", "b", "x"), commit("b", "a"))
        assertEquals(true, line.isOneLine)
        assertEquals(GitCommit("d", listOf("a")), line.asOne())
        assertEquals(line[1], listOf(line[1]).asOne())
        assertNull(emptyList<GitCommit>().asOne())
    }

    @Test
    fun theFirstCommitOfAllBeginsWithNothing() {
        assertEquals("4b825dc642cb6eb9a060e54bf8d69288fbee4904", listOf(commit("b", "a"), commit("a")).asOne()?.parents?.single())
        val long = "a".repeat(64)
        assertEquals(64, listOf(commit("b", long), commit(long)).asOne()?.parents?.single()?.length)
    }

    @Test
    fun onlyTwoThatLieApartAreCompared() {
        val apart = listOf(commit("d", "c"), commit("b", "a"))
        assertEquals(false, apart.isOneLine)
        assertEquals(GitCommit("d", listOf("b")), apart.asOne())
        // c is what was merged, not what it was merged into.
        assertEquals(false, listOf(commit("m", "b", "c"), commit("c", "a")).isOneLine)
        assertNull((apart + commit("0")).asOne())
    }
}
